package com.lonerxone.siphon.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.lonerxone.siphon.data.datastore.UserPreferencesRepository
import com.lonerxone.siphon.data.db.dao.DownloadDao
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.data.db.entity.DownloadStatus
import com.lonerxone.siphon.data.engine.DownloadEngineRouter
import com.lonerxone.siphon.data.engine.model.DownloadRequest
import com.lonerxone.siphon.data.network.NetworkMonitor
import com.lonerxone.siphon.data.repository.WaitlistScheduler
import com.lonerxone.siphon.data.storage.StorageManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@AndroidEntryPoint
class DownloadService : Service() {

    @Inject lateinit var downloadDao: DownloadDao
    @Inject lateinit var engineRouter: DownloadEngineRouter
    @Inject lateinit var storageManager: StorageManager
    @Inject lateinit var notificationHelper: NotificationHelper
    @Inject lateinit var preferencesRepository: UserPreferencesRepository
    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var scheduler: WaitlistScheduler

    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        const val ACTION_START_DOWNLOAD = "com.lonerxone.siphon.action.START_DOWNLOAD"
        const val ACTION_PAUSE = "com.lonerxone.siphon.action.PAUSE"
        const val ACTION_RESUME = "com.lonerxone.siphon.action.RESUME"
        const val ACTION_CANCEL = "com.lonerxone.siphon.action.CANCEL"
        const val EXTRA_DOWNLOAD_ID = "extra_download_id"
        const val ACTION_HALO_SYNC = "com.lonerxone.halo.SIPHON_SYNC"
        const val HALO_PACKAGE = "com.lonerxone.halo"
    }

    private fun pingHaloSync() {
        try {
            sendBroadcast(
                Intent(ACTION_HALO_SYNC).apply {
                    setPackage(HALO_PACKAGE)
                }
            )
        } catch (_: Exception) {
        }
    }

    override fun onCreate() {
        super.onCreate()
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "siphon:download_wakelock")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val downloadId = intent.getStringExtra(EXTRA_DOWNLOAD_ID)

        when (action) {
            ACTION_START_DOWNLOAD -> {
                if (downloadId != null) {
                    startDownloadJob(downloadId)
                }
            }
            ACTION_PAUSE -> {
                if (downloadId != null) {
                    pauseDownloadJob(downloadId)
                }
            }
            ACTION_RESUME -> {
                if (downloadId != null) {
                    serviceScope.launch {
                        downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED, pausedByUser = false)
                        startDownloadJob(downloadId)
                    }
                }
            }
            ACTION_CANCEL -> {
                if (downloadId != null) {
                    cancelDownloadJob(downloadId)
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun startDownloadJob(downloadId: String) {
        if (activeJobs.containsKey(downloadId)) return

        val job = serviceScope.launch {
            val item = downloadDao.getById(downloadId) ?: return@launch
            promoteToForeground(activeJobs.size.coerceAtLeast(1))
            notificationHelper.updateProgressNotification(
                item = item,
                speedFormatted = "Starting",
                etaFormatted = ""
            )
            pingHaloSync()
            acquireWakeLock()

            downloadDao.updateStatus(downloadId, DownloadStatus.DOWNLOADING, pausedByUser = false)

            val stagingDir = File(storageManager.getStagingDirectory(), item.id).also { it.mkdirs() }
            val prefs = preferencesRepository.userPreferencesFlow.first()
            val engine = engineRouter.selectEngine(item.url)

            val request = DownloadRequest(
                id = item.id,
                url = item.url,
                formatId = item.formatId,
                outputDir = stagingDir,
                speedLimitKbps = prefs.speedLimitKbps,
                segmentCount = prefs.segmentCount
            )

            // Single sequential conflated progress writer guarantees zero out-of-order DB/UI progress flickers
            val progressChannel = Channel<com.lonerxone.siphon.data.engine.model.DownloadProgress>(Channel.CONFLATED)
            var knownTotalBytes = item.totalBytes
            var highestPct = item.progress.coerceIn(0f, 96f)
            var lastNotificationAt = 0L
            var lastHaloSyncAt = 0L
            var lastWrittenPct = -1f
            var lastWrittenDone = -1L
            var lastWrittenSpeed = -1L

            val progressWriter = serviceScope.launch {
                for (p in progressChannel) {
                    val safePct = maxOf(highestPct, p.progressPercent.coerceIn(0f, 98f))
                    highestPct = safePct
                    if (p.totalBytes > 0L) knownTotalBytes = maxOf(knownTotalBytes, p.totalBytes)
                    val safeDone = if (knownTotalBytes > 0L) {
                        p.bytesDownloaded.coerceIn(0L, knownTotalBytes)
                    } else {
                        p.bytesDownloaded.coerceAtLeast(0L)
                    }
                    val safeSpeed = p.speedBps.coerceAtLeast(0L)
                    val changed = kotlin.math.abs(safePct - lastWrittenPct) >= 0.2f ||
                        safeDone != lastWrittenDone ||
                        safeSpeed != lastWrittenSpeed
                    if (changed) {
                        lastWrittenPct = safePct
                        lastWrittenDone = safeDone
                        lastWrittenSpeed = safeSpeed
                        downloadDao.updateProgress(
                            id = item.id,
                            bytes = safeDone,
                            total = knownTotalBytes,
                            progress = safePct,
                            speed = safeSpeed,
                            eta = p.etaSeconds.coerceAtLeast(0L)
                        )
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastHaloSyncAt >= 320L || safePct >= 96f) {
                        lastHaloSyncAt = now
                        pingHaloSync()
                    }
                    // Keep notification updates <= ~1/sec so Samsung/Android never rate-limits them
                    if (now - lastNotificationAt >= 900L || safePct >= 96f) {
                        lastNotificationAt = now
                        notificationHelper.updateProgressNotification(
                            item = item.copy(progress = safePct),
                            speedFormatted = p.formattedSpeed,
                            etaFormatted = p.formattedEta
                        )
                    }
                    delay(100L)
                }
            }

            var lastSpaceCheckAt = 0L
            val downloadResult = try {
                engine.startDownload(request) { progress ->
                    val nowMs = System.currentTimeMillis()
                    // Periodically guard against running out of storage mid-download
                    if (nowMs - lastSpaceCheckAt > 4000L) {
                        lastSpaceCheckAt = nowMs
                        if (stagingDir.usableSpace < 50L * 1024 * 1024) {
                            serviceScope.launch {
                                downloadDao.updateStatus(
                                    downloadId,
                                    DownloadStatus.PAUSED_NO_STORAGE,
                                    pausedByUser = false,
                                    errorMessage = "Paused because storage space dropped below 50 MB."
                                )
                                engine.pause(downloadId)
                                com.lonerxone.siphon.data.logging.AppLogger.log("STORAGE", "Low space mid-download for ${item.title}")
                            }
                            return@startDownload
                        }
                    }
                    if (progress.progressPercent >= 0f) {
                        progressChannel.trySend(progress)
                    }
                }
            } finally {
                progressChannel.close()
                progressWriter.join()
            }

            downloadResult.fold(
                onSuccess = { stagedFile ->
                    // Transition to MOVING state and smoothly track 96% -> 100% during file save
                    downloadDao.updateStatus(downloadId, DownloadStatus.MOVING, pausedByUser = false)
                    val finalFileSize = stagedFile.length().coerceAtLeast(knownTotalBytes)
                    val latestItem = downloadDao.getById(downloadId) ?: item

                    val targetUriStr = prefs.sdFolderUri ?: "siphon://phone"
                    val targetUri = Uri.parse(targetUriStr)
                    val subfolder = when (prefs.subfolderOrganizeMode) {
                        "BY_SITE" -> latestItem.site.takeIf { it.isNotBlank() }
                        "BY_TYPE" -> when (com.lonerxone.siphon.ui.components.mediaKindOf(latestItem.formatLabel, stagedFile.name)) {
                            "VIDEO" -> "Videos"
                            "AUDIO" -> "Audio"
                            "IMAGE" -> "Images"
                            else -> "Files"
                        }
                        else -> null // FLAT
                    }

                    val moveProgressChannel = Channel<Pair<Long, Long>>(Channel.CONFLATED)
                    val moveBasePct = highestPct.coerceIn(94f, 98f)
                    val moveWriter = serviceScope.launch {
                        for ((copied, total) in moveProgressChannel) {
                            val ratio = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f
                            val pct = (moveBasePct + ratio * (99.8f - moveBasePct)).coerceAtMost(99.8f)
                            downloadDao.updateProgress(
                                id = item.id,
                                bytes = finalFileSize,
                                total = finalFileSize,
                                progress = pct,
                                speed = 0L,
                                eta = 0L
                            )
                            delay(140L)
                        }
                    }

                    val moveResult = try {
                        storageManager.moveToTargetSaf(
                            stagingFile = stagedFile,
                            targetTreeUri = targetUri,
                            subfolderName = subfolder,
                            onProgress = { copied, total -> moveProgressChannel.trySend(copied to total) }
                        )
                    } finally {
                        moveProgressChannel.close()
                        moveWriter.join()
                    }

                    moveResult.fold(
                        onSuccess = { finalUri ->
                            val completedItem = latestItem.copy(
                                status = DownloadStatus.COMPLETED,
                                stagingPath = null,
                                finalUri = finalUri.toString(),
                                bytesDownloaded = finalFileSize,
                                totalBytes = finalFileSize,
                                speedBps = 0L,
                                etaSeconds = 0L,
                                completedAt = System.currentTimeMillis(),
                                progress = 100f,
                                errorMessage = null
                            )
                            downloadDao.update(completedItem)
                            File(storageManager.getStagingDirectory(), downloadId).deleteRecursively()
                            pingHaloSync()
                            notificationHelper.updateProgressNotification(
                                item = completedItem.copy(progress = 100f),
                                speedFormatted = "Saving",
                                etaFormatted = ""
                            )
                            delay(80L)
                            notificationHelper.cancelProgressNotification(downloadId)
                            notificationHelper.showDownloadCompletedNotification(
                                item = completedItem,
                                sizeFormatted = com.lonerxone.siphon.ui.components.formatFileSize(finalFileSize)
                            )
                        },
                        onFailure = { err ->
                            com.lonerxone.siphon.data.logging.AppLogger.log("SAVE", "Failed saving ${item.title}: ${err.message}")
                            notificationHelper.cancelProgressNotification(downloadId)
                            downloadDao.updateStatus(
                                downloadId,
                                DownloadStatus.FAILED,
                                pausedByUser = false,
                                errorMessage = "Could not save the file: ${err.message}"
                            )
                        }
                    )
                },
                onFailure = { err ->
                    val latest = downloadDao.getById(downloadId)
                    val st = latest?.status
                    val isPaused = st == DownloadStatus.PAUSED_BY_USER ||
                        st == DownloadStatus.PAUSED_NO_WIFI ||
                        st == DownloadStatus.PAUSED_NO_STORAGE
                    notificationHelper.cancelProgressNotification(downloadId)
                    if (st == DownloadStatus.PAUSED_BY_USER && latest != null) {
                        notificationHelper.showPausedNotification(latest)
                    } else if (!isPaused) {
                        com.lonerxone.siphon.data.logging.AppLogger.log("DOWNLOAD", "Failed ${item.title}: ${err.message}")
                        downloadDao.updateStatus(
                            downloadId,
                            DownloadStatus.FAILED,
                            pausedByUser = false,
                            errorMessage = err.message
                        )
                    }
                }
            )

            activeJobs.remove(downloadId)
            checkAllJobsFinished()
        }

        activeJobs[downloadId] = job
        if (activeJobs.size > 1) {
            notificationHelper.updateForegroundSummary(activeJobs.size)
        }
    }

    private fun pauseDownloadJob(downloadId: String) {
        serviceScope.launch {
            downloadDao.updateStatus(downloadId, DownloadStatus.PAUSED_BY_USER, pausedByUser = true)
            val engine = downloadDao.getById(downloadId)?.let { engineRouter.selectEngine(it.url) } ?: engineRouter.selectEngine("")
            engine.pause(downloadId)
            activeJobs[downloadId]?.cancel()
            activeJobs.remove(downloadId)
            notificationHelper.cancelProgressNotification(downloadId)
            pingHaloSync()
            checkAllJobsFinished()
        }
    }

    private fun cancelDownloadJob(downloadId: String) {
        serviceScope.launch {
            val engine = downloadDao.getById(downloadId)?.let { engineRouter.selectEngine(it.url) } ?: engineRouter.selectEngine("")
            engine.cancel(downloadId)
            activeJobs[downloadId]?.cancel()
            activeJobs.remove(downloadId)
            notificationHelper.cancelProgressNotification(downloadId)
            downloadDao.deleteById(downloadId)
            File(storageManager.getStagingDirectory(), downloadId).deleteRecursively()
            pingHaloSync()
            checkAllJobsFinished()
        }
    }

    private fun promoteToForeground(activeCount: Int) {
        val notification = notificationHelper.buildForegroundSummaryNotification(activeCount)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationHelper.DOWNLOAD_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.DOWNLOAD_NOTIFICATION_ID, notification)
        }
    }

    private fun checkAllJobsFinished() {
        if (activeJobs.isEmpty()) {
            // Trigger scheduler on its own persistent scope BEFORE stopSelf() cancels serviceScope
            scheduler.requestEvaluation()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            notificationHelper.updateForegroundSummary(activeJobs.size)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(2 * 60 * 60 * 1000L) // 2 hour max safety timeout
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
    }

    /**
     * Android 15 (API 35) 6-Hour Timeout Safety Net.
     * Not an @Override since we target SDK 34; this method is a no-op on older SDKs.
     * On API 35+ the system will call this via reflection when the FGS dataSync limit is hit.
     */
    @Suppress("unused")
    override fun onTimeout(startId: Int, fgsType: Int) {
        activeJobs.forEach { (id, job) ->
            job.cancel()
            notificationHelper.cancelProgressNotification(id)
        }
        activeJobs.clear()
        releaseWakeLock()
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseWakeLock()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
