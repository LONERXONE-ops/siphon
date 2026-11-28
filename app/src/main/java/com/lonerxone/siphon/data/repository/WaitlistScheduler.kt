package com.lonerxone.siphon.data.repository

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.lonerxone.siphon.data.datastore.UserPreferencesRepository
import com.lonerxone.siphon.data.db.dao.DownloadDao
import com.lonerxone.siphon.data.db.dao.WaitlistRuleDao
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.data.db.entity.DownloadStatus
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkMonitor
import com.lonerxone.siphon.data.network.NetworkState
import com.lonerxone.siphon.data.storage.StorageManager
import com.lonerxone.siphon.data.storage.StorageStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WaitlistScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val waitlistRuleDao: WaitlistRuleDao,
    private val storageManager: StorageManager,
    private val preferencesRepository: UserPreferencesRepository,
    private val networkMonitor: NetworkMonitor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val evalMutex = Mutex()
    private var listening = false

    // Callbacks wired by DownloadRepositoryImpl
    var onDispatchItem: ((DownloadItem) -> Unit)? = null
    var onPauseItemForNoWifi: ((String) -> Unit)? = null

    fun startListening() {
        if (listening) return
        listening = true

        // Re-evaluate whenever network, rules, saved networks, or user preferences change
        scope.launch {
            combine(
                networkMonitor.networkState,
                waitlistRuleDao.getAllRules(),
                waitlistRuleDao.getSavedNetworks(),
                preferencesRepository.userPreferencesFlow
            ) { networkState, _, _, _ ->
                networkState
            }.collect { networkState ->
                evaluateQueue(networkState)
            }
        }

        // Periodic check every 60s for time-window rules and charging state changes
        scope.launch {
            while (true) {
                delay(60_000L)
                try {
                    evaluateQueue(networkMonitor.getCurrentState())
                } catch (_: Exception) {
                }
            }
        }
    }

    fun requestEvaluation() {
        scope.launch {
            evaluateQueue(networkMonitor.getCurrentState())
        }
    }

    private fun isDeviceCharging(): Boolean {
        return try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            if (bm != null) {
                bm.isCharging
            } else {
                val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun currentMinutesOfDay(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    suspend fun evaluateQueue(networkState: NetworkState) = evalMutex.withLock {
        val prefs = preferencesRepository.userPreferencesFlow.first()
        val rulesById: Map<String, WaitlistRule> = waitlistRuleDao.getAllRules().first().associateBy { it.id }
        val savedNetworks = waitlistRuleDao.getSavedNetworks().first()
        val isCharging = isDeviceCharging()
        val nowMinutes = currentMinutesOfDay()

        fun resolveRule(item: DownloadItem): WaitlistRule? {
            val targetId = item.ruleId ?: prefs.defaultWaitlistRuleId
            return if (targetId != null) rulesById[targetId] else null
        }

        // 1. Check active downloads: if a non-mobile-approved item's rule is no longer satisfied, pause it.
        // CRITICAL INVARIANT: Never touch items with pausedByUser = true.
        val activeItems = downloadDao.getActiveDownloads().first()
        for (item in activeItems) {
            if (!item.pausedByUser && !item.mobileDataApproved && item.status == DownloadStatus.DOWNLOADING) {
                val eval = RuleEvaluator.evaluate(
                    rule = resolveRule(item),
                    network = networkState,
                    savedNetworks = savedNetworks,
                    isCharging = isCharging,
                    currentMinutesOfDay = nowMinutes,
                    globalAllowMeteredWifi = prefs.allowMeteredWifi
                )
                if (!eval.canStart) {
                    downloadDao.updateStatus(
                        id = item.id,
                        status = DownloadStatus.PAUSED_NO_WIFI,
                        pausedByUser = false,
                        errorMessage = eval.waitingReason ?: "Waiting for Wi-Fi"
                    )
                    onPauseItemForNoWifi?.invoke(item.id)
                }
            }
        }

        // 2. Check waitlist items (strictly excluding pausedByUser = 1 via DAO query)
        val activeCount = downloadDao.getActiveDownloadCount()
        var availableSlots = (prefs.concurrencyLimit - activeCount).coerceAtLeast(0)

        /**
         * CRITICAL INVARIANT:
         * getSchedulableItems() returns items where pausedByUser = 0.
         * Any item paused by the user is NEVER returned and will NOT start.
         */
        val schedulable = downloadDao.getSchedulableItems()
        for (item in schedulable) {
            val eval = RuleEvaluator.evaluate(
                rule = resolveRule(item),
                network = networkState,
                savedNetworks = savedNetworks,
                isCharging = isCharging,
                currentMinutesOfDay = nowMinutes,
                globalAllowMeteredWifi = prefs.allowMeteredWifi
            )

            if (!eval.canStart) {
                // Keep item waiting with an accurate, non-intrusive reason if it was previously paused for Wi-Fi
                if (item.status == DownloadStatus.PAUSED_NO_WIFI && item.errorMessage != eval.waitingReason) {
                    downloadDao.updateStatus(
                        id = item.id,
                        status = DownloadStatus.PAUSED_NO_WIFI,
                        pausedByUser = false,
                        errorMessage = eval.waitingReason
                    )
                }
                continue
            }

            if (availableSlots <= 0) break

            // Pre-flight storage space check
            val storageCheck = storageManager.checkStorageStatus(item.totalBytes)
            when (storageCheck) {
                is StorageStatus.InsufficientSpace -> {
                    val mbReq = storageCheck.requiredBytes / (1024 * 1024)
                    val mbFree = storageCheck.freeBytes / (1024 * 1024)
                    downloadDao.updateStatus(
                        id = item.id,
                        status = DownloadStatus.PAUSED_NO_STORAGE,
                        pausedByUser = false,
                        errorMessage = "Need about ${mbReq}MB of free storage. Only ${mbFree}MB available."
                    )
                }
                is StorageStatus.NoSdCardDetected -> {
                    downloadDao.updateStatus(
                        id = item.id,
                        status = DownloadStatus.PAUSED_NO_STORAGE,
                        pausedByUser = false,
                        errorMessage = "Storage is not available right now."
                    )
                }
                is StorageStatus.Ok -> {
                    downloadDao.updateStatus(
                        id = item.id,
                        status = DownloadStatus.QUEUED,
                        pausedByUser = false,
                        errorMessage = null
                    )
                    availableSlots--
                    onDispatchItem?.invoke(item.copy(status = DownloadStatus.QUEUED))
                }
                else -> {
                }
            }
        }
    }
}
