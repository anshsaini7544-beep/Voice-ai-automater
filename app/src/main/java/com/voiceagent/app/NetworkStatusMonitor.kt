package com.voiceagent.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log

class NetworkStatusMonitor(
    context: Context,
    private val onModeChanged: (NetworkMode) -> Unit
) {
    private val appContext = context.applicationContext
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    @Volatile
    private var isRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshNow()
        }

        override fun onLost(network: Network) {
            refreshNow()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            refreshNow()
        }
    }

    fun start() {
        if (isRegistered) {
            refreshNow()
            return
        }
        val cm = connectivityManager ?: run {
            onModeChanged(NetworkMode.OFFLINE)
            return
        }
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
            isRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register NetworkCallback", e)
        } finally {
            refreshNow()
        }
    }

    fun stop() {
        if (!isRegistered) return
        try {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering NetworkCallback", e)
        } finally {
            isRegistered = false
        }
    }

    fun refreshNow(): NetworkMode {
        val mode = if (isOnlineNow()) NetworkMode.ONLINE else NetworkMode.OFFLINE
        onModeChanged(mode)
        return mode
    }

    fun isOnlineNow(): Boolean {
        val cm = connectivityManager ?: return false
        return try {
            val activeNetwork = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } catch (e: Exception) {
            Log.w(TAG, "Error checking network capabilities", e)
            false
        }
    }

    companion object {
        private const val TAG = "NetworkStatusMonitor"
    }
}
