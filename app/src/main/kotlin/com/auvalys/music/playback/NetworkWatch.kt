package com.auvalys.music.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The default network as the player needs it: online at all, validated (really reaches the internet), metered. */
data class NetState(val online: Boolean, val validated: Boolean, val metered: Boolean)

/** Watches the default network once per process. Values are cheap to read from any thread. */
object NetworkWatch {
    private val state = MutableStateFlow(NetState(online = true, validated = true, metered = false))
    val flow: StateFlow<NetState> = state.asStateFlow()

    @Volatile private var started = false

    val online: Boolean get() = state.value.online
    val validated: Boolean get() = state.value.validated
    val metered: Boolean get() = state.value.metered

    fun start(context: Context) {
        if (started) return
        started = true
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            state.value = from(caps)
        }
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        state.value = from(caps)
                    }

                    override fun onLost(network: Network) {
                        state.value = NetState(online = false, validated = false, metered = state.value.metered)
                    }
                },
            )
        }
    }

    private fun from(caps: NetworkCapabilities?): NetState {
        if (caps == null) return NetState(online = false, validated = false, metered = false)
        val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = internet && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val unmetered =
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                (android.os.Build.VERSION.SDK_INT >= 30 && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))
        return NetState(online = internet, validated = validated, metered = !unmetered)
    }
}
