package com.lonerxone.siphon.ui.waitlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lonerxone.siphon.data.datastore.UserPreferencesRepository
import com.lonerxone.siphon.data.db.dao.WaitlistRuleDao
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.data.db.entity.SavedNetwork
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkMonitor
import com.lonerxone.siphon.data.network.NetworkState
import com.lonerxone.siphon.data.repository.DownloadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WaitlistSummary(
    val itemCount: Int = 0,
    val totalBytesApprox: Long = 0L
) {
    val formattedTotalSize: String
        get() {
            if (totalBytesApprox <= 0) return "calculating..."
            val mb = totalBytesApprox / (1024.0 * 1024.0)
            return if (mb >= 1000) {
                String.format("%.1f GB", mb / 1024.0)
            } else {
                String.format("%.0f MB", mb)
            }
        }
}

@HiltViewModel
class WaitlistViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val networkMonitor: NetworkMonitor,
    private val waitlistRuleDao: WaitlistRuleDao,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    val waitlistItems: StateFlow<List<DownloadItem>> = repository.waitlistDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloads: StateFlow<List<DownloadItem>> = repository.activeDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val networkState: StateFlow<NetworkState> = networkMonitor.networkState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NetworkState())

    val rules: StateFlow<List<WaitlistRule>> = waitlistRuleDao.getAllRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedNetworks: StateFlow<List<SavedNetwork>> = waitlistRuleDao.getSavedNetworks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val defaultRuleId: StateFlow<String?> = preferencesRepository.userPreferencesFlow
        .map { it.defaultWaitlistRuleId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val summary: StateFlow<WaitlistSummary> = waitlistItems.map { items ->
        val totalBytes = items.sumOf { it.totalBytes }
        WaitlistSummary(itemCount = items.size, totalBytesApprox = totalBytes)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WaitlistSummary())

    fun pauseAll() {
        viewModelScope.launch { repository.pauseAll() }
    }

    fun resumeAll() {
        viewModelScope.launch { repository.resumeAll() }
    }

    fun startNow(item: DownloadItem) {
        viewModelScope.launch {
            repository.startNowFromWaitlist(item.id, allowMobileData = true)
        }
    }

    fun pauseItem(id: String) {
        viewModelScope.launch { repository.pauseDownload(id) }
    }

    fun resumeItem(id: String) {
        viewModelScope.launch { repository.resumeDownload(id) }
    }

    fun removeItem(id: String) {
        viewModelScope.launch { repository.cancelDownload(id) }
    }

    fun setItemRule(itemId: String, ruleId: String?) {
        viewModelScope.launch { repository.updateItemRule(itemId, ruleId) }
    }

    fun moveItem(shownList: List<DownloadItem>, index: Int, delta: Int) {
        val target = index + delta
        if (target !in shownList.indices) return
        val reordered = shownList.toMutableList()
        val moved = reordered.removeAt(index)
        reordered.add(target, moved)
        viewModelScope.launch {
            repository.reorderWaitlist(reordered.map { it.id })
        }
    }

    fun addBatchLinks(rawText: String, ruleId: String? = null) {
        val urls = rawText.lines()
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
        if (urls.isNotEmpty()) {
            viewModelScope.launch {
                repository.addBatchLinks(urls, ruleId = ruleId)
            }
        }
    }

    fun saveRule(rule: WaitlistRule) {
        viewModelScope.launch {
            waitlistRuleDao.insertRule(rule)
        }
    }

    fun deleteRule(id: String) {
        viewModelScope.launch {
            if (defaultRuleId.value == id) {
                preferencesRepository.setDefaultWaitlistRuleId(null)
            }
            waitlistRuleDao.deleteRule(id)
        }
    }

    fun setDefaultRule(ruleId: String?) {
        viewModelScope.launch {
            preferencesRepository.setDefaultWaitlistRuleId(ruleId)
        }
    }

    fun addSavedNetwork(ssid: String, label: String) {
        viewModelScope.launch {
            val existing = savedNetworks.value.any { it.ssid.equals(ssid.trim(), ignoreCase = true) }
            if (!existing && ssid.isNotBlank()) {
                waitlistRuleDao.insertNetwork(SavedNetwork(ssid = ssid.trim(), label = label.trim().ifBlank { ssid.trim() }))
            }
        }
    }

    fun deleteSavedNetwork(id: String) {
        viewModelScope.launch {
            waitlistRuleDao.deleteNetwork(id)
        }
    }

    fun refreshNetwork() {
        networkMonitor.refresh()
    }
}
