package com.auvalys.music.feature.account

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether a validated internet connection exists, and whether it is metered. Started once from the account feature. */
object Connectivity {
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online

    @Volatile var metered: Boolean = false
        private set

    @Volatile private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            _online.value = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            metered = cm.isActiveNetworkMetered
        }
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        _online.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    }

                    override fun onLost(network: Network) {
                        _online.value = false
                    }
                },
            )
        }
    }
}
