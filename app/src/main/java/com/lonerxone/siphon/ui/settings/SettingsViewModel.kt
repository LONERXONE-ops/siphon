package com.lonerxone.siphon.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lonerxone.siphon.data.datastore.UserPreferences
import com.lonerxone.siphon.data.datastore.UserPreferencesRepository
import com.lonerxone.siphon.data.db.dao.WaitlistRuleDao
import com.lonerxone.siphon.data.db.entity.SavedNetwork
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkMonitor
import com.lonerxone.siphon.data.network.NetworkState
import com.lonerxone.siphon.data.repository.DownloadRepository
import com.lonerxone.siphon.data.storage.StorageManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface EngineUpdateState {
    object Idle : EngineUpdateState
    object Checking : EngineUpdateState
    data class Success(val message: String) : EngineUpdateState
    data class Error(val error: String) : EngineUpdateState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository,
    private val repository: DownloadRepository,
    private val storageManager: StorageManager,
    private val waitlistRuleDao: WaitlistRuleDao,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {

    val userPreferences: StateFlow<UserPreferences> = preferencesRepository.userPreferencesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    /** False until the saved settings have really been read, so the screen never shows placeholder values. */
    val preferencesLoaded: StateFlow<Boolean> = preferencesRepository.userPreferencesFlow
        .map { true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val rules: StateFlow<List<WaitlistRule>> = waitlistRuleDao.getAllRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedNetworks: StateFlow<List<SavedNetwork>> = waitlistRuleDao.getSavedNetworks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val networkState: StateFlow<NetworkState> = networkMonitor.networkState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NetworkState())

    private val _engineUpdateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)
    val engineUpdateState: StateFlow<EngineUpdateState> = _engineUpdateState.asStateFlow()

    val isSdCardMounted: Boolean
        get() = storageManager.isSdCardMounted()

    val sdCardFreeBytes: Long?
        get() = storageManager.getSdCardFreeBytes()

    val phoneFreeBytes: Long
        get() = storageManager.getPhoneFreeBytes()

    fun setSdFolderUri(uri: Uri) {
        viewModelScope.launch {
            preferencesRepository.setSdFolderUri(uri.toString())
        }
    }

    fun setOrganizeMode(mode: String) {
        viewModelScope.launch {
            preferencesRepository.setOrganizeMode(mode)
        }
    }

    fun setConcurrency(limit: Int) {
        viewModelScope.launch {
            preferencesRepository.setConcurrencyLimit(limit)
        }
    }

    fun setAllowMeteredWifi(allow: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAllowMeteredWifi(allow)
        }
    }

    fun setAutoAllowMobileMb(mb: Long?) {
        viewModelScope.launch {
            preferencesRepository.setAutoAllowMobileMb(mb)
        }
    }

    fun setSpeedLimit(kbps: Long) {
        viewModelScope.launch {
            preferencesRepository.setSpeedLimit(kbps)
        }
    }

    fun setSegmentCount(count: Int) {
        viewModelScope.launch {
            preferencesRepository.setSegmentCount(count)
        }
    }

    fun setDefaultRule(ruleId: String?) {
        viewModelScope.launch {
            preferencesRepository.setDefaultWaitlistRuleId(ruleId)
        }
    }

    fun saveRule(rule: WaitlistRule) {
        viewModelScope.launch {
            waitlistRuleDao.insertRule(rule)
        }
    }

    fun deleteRule(id: String) {
        viewModelScope.launch {
            if (userPreferences.value.defaultWaitlistRuleId == id) {
                preferencesRepository.setDefaultWaitlistRuleId(null)
            }
            waitlistRuleDao.deleteRule(id)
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

    fun updateEngine() {
        _engineUpdateState.value = EngineUpdateState.Checking
        viewModelScope.launch {
            repository.updateEngine().fold(
                onSuccess = { msg ->
                    _engineUpdateState.value = EngineUpdateState.Success(msg)
                },
                onFailure = { err ->
                    _engineUpdateState.value = EngineUpdateState.Error(err.message ?: "Update failed")
                }
            )
        }
    }

    fun clearEngineState() {
        _engineUpdateState.value = EngineUpdateState.Idle
    }
}
