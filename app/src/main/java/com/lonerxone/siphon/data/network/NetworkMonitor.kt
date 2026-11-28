package com.lonerxone.siphon.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.lonerxone.siphon.data.datastore.UserPreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class NetworkState(
    val isConnected: Boolean = false,
    val isWifi: Boolean = false,
    val isValidated: Boolean = false,
    val isMetered: Boolean = true,
    val isUsableForDownload: Boolean = false, // True if usable Wi-Fi (or metered allowed)
    val ssid: String? = null
)

interface NetworkMonitor {
    val networkState: Flow<NetworkState>
    fun getCurrentState(): NetworkState
    fun refresh() {}
}

@Singleton
class NetworkMonitorImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: UserPreferencesRepository
) : NetworkMonitor {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshTick = MutableStateFlow(0L)

    @Volatile
    private var allowMeteredWifiCache: Boolean = false

    init {
        scope.launch {
            preferencesRepository.userPreferencesFlow.collect { prefs ->
                allowMeteredWifiCache = prefs.allowMeteredWifi
            }
        }
    }

    private val rawNetworkFlow = callbackFlow {
        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) {
                    trySend(checkCurrentCapabilities(network))
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    trySend(mapCapabilitiesToState(networkCapabilities, allowMeteredWifiCache))
                }

                override fun onLost(network: Network) {
                    val active = connectivityManager.activeNetwork
                    if (active != null && active != network) {
                        trySend(checkCurrentCapabilities(active))
                    } else {
                        trySend(NetworkState(isConnected = false))
                    }
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    trySend(checkCurrentCapabilities(network))
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    trySend(mapCapabilitiesToState(networkCapabilities, allowMeteredWifiCache))
                }

                override fun onLost(network: Network) {
                    val active = connectivityManager.activeNetwork
                    if (active != null && active != network) {
                        trySend(checkCurrentCapabilities(active))
                    } else {
                        trySend(NetworkState(isConnected = false))
                    }
                }
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        connectivityManager.registerNetworkCallback(request, callback)

        // Send initial state immediately
        trySend(getCurrentState())

        awaitClose {
            try {
                connectivityManager.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
    }

    // Short debounce handles Android's transient unvalidated flag on Wi-Fi connection
    @OptIn(FlowPreview::class)
    override val networkState: Flow<NetworkState> = combine(
        rawNetworkFlow.debounce(1200L),
        preferencesRepository.userPreferencesFlow,
        refreshTick
    ) { state, prefs, _ ->
        allowMeteredWifiCache = prefs.allowMeteredWifi
        val refreshedSsid = if (state.isWifi && state.ssid.isNullOrBlank()) {
            readFallbackSsid()
        } else {
            state.ssid
        }
        val usable = state.isConnected &&
            state.isWifi &&
            state.isValidated &&
            (!state.isMetered || prefs.allowMeteredWifi)

        state.copy(
            ssid = refreshedSsid,
            isUsableForDownload = usable
        )
    }.distinctUntilChanged()

    override fun refresh() {
        refreshTick.value = System.currentTimeMillis()
    }

    private fun checkCurrentCapabilities(network: Network): NetworkState {
        val capabilities = connectivityManager.getNetworkCapabilities(network)
        return mapCapabilitiesToState(capabilities, allowMeteredWifiCache)
    }

    private fun mapCapabilitiesToState(
        capabilities: NetworkCapabilities?,
        allowMetered: Boolean
    ): NetworkState {
        if (capabilities == null) return NetworkState(isConnected = false)

        val isConnected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isMetered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val ssid = if (isWifi) extractSsid(capabilities) else null
        val usable = isConnected && isWifi && isValidated && (!isMetered || allowMetered)

        return NetworkState(
            isConnected = isConnected,
            isWifi = isWifi,
            isValidated = isValidated,
            isMetered = isMetered,
            isUsableForDownload = usable,
            ssid = ssid
        )
    }

    private fun extractSsid(capabilities: NetworkCapabilities): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = capabilities.transportInfo as? WifiInfo
            val cleaned = cleanSsid(info?.ssid)
            if (cleaned != null) return cleaned
        }
        return readFallbackSsid()
    }

    @Suppress("DEPRECATION")
    private fun readFallbackSsid(): String? {
        return try {
            cleanSsid(wifiManager?.connectionInfo?.ssid)
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanSsid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().removePrefix("\"").removeSuffix("\"").trim()
        if (trimmed.isBlank()) return null
        if (trimmed.equals("<unknown ssid>", ignoreCase = true)) return null
        if (trimmed.equals("0x", ignoreCase = true)) return null
        return trimmed
    }

    override fun getCurrentState(): NetworkState {
        val activeNetwork = connectivityManager.activeNetwork ?: return NetworkState(isConnected = false)
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
        return mapCapabilitiesToState(capabilities, allowMeteredWifiCache)
    }
}
