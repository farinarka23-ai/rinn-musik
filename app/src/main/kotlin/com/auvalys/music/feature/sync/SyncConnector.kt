package com.auvalys.music.feature.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/** No host of the QR code answered. */
class ConnectFailedException : IOException("no host answered")

/**
 * Opens the TCP connection to the PC: every host of the QR code at once, each also through a socket bound to the
 * Wi-Fi/Ethernet network (so a VPN or a Wi-Fi without internet does not send it over mobile data). The first connection
 * wins; the others are closed.
 */
internal object SyncConnector {
    private const val CONNECT_TIMEOUT_MS = 3_000

    suspend fun connect(context: Context, code: SyncCode): Socket =
        coroutineScope {
            val winner = CompletableDeferred<Socket>()
            val won = AtomicReference<Socket?>(null)
            val attempts = Collections.synchronizedList(ArrayList<Socket>())
            val networks: List<Network?> = listOf<Network?>(null) + lanNetworks(context)
            // never a public address, even when the code says so (SEC-01): checked here again, and again after resolving
            val hosts = SyncHosts.onlyLocal(code.hosts)
            if (hosts.isEmpty()) throw ConnectFailedException()
            val jobs =
                hosts.flatMap { host ->
                    networks.map { network ->
                        launch(Dispatchers.IO) {
                            val socket = runCatching { network?.socketFactory?.createSocket() ?: Socket() }.getOrNull() ?: return@launch
                            attempts += socket
                            try {
                                if (!isActive) throw IOException("stopped")
                                // the address that is connected to is the one that was checked: a name that resolves to a
                                // public address (or to both kinds) never gets there
                                val resolved = if (network != null) runCatching { network.getAllByName(host) }.getOrElse { InetAddress.getAllByName(host) } else InetAddress.getAllByName(host)
                                val checked = resolved.firstOrNull { SyncHosts.isLocalAddress(it.address) } ?: throw IOException("not a local address")
                                val address = InetSocketAddress(checked, code.port)
                                socket.tcpNoDelay = true
                                socket.connect(address, CONNECT_TIMEOUT_MS)
                                // remembered before the waiter wakes up, so the winner is never closed by mistake
                                if (won.compareAndSet(null, socket)) winner.complete(socket) else runCatching { socket.close() }
                            } catch (_: Throwable) {
                                runCatching { socket.close() }
                            }
                        }
                    }
                }
            val watcher =
                launch {
                    jobs.joinAll()
                    winner.completeExceptionally(ConnectFailedException())
                }
            var delivered = false
            try {
                val socket = winner.await()
                delivered = true
                socket
            } finally {
                watcher.cancel()
                jobs.forEach { it.cancel() }
                val keep = if (delivered) won.get() else null
                // closing the others also wakes attempts still blocked in connect()
                synchronized(attempts) { attempts.filter { it !== keep }.forEach { runCatching { it.close() } } }
            }
        }

    @Suppress("DEPRECATION")
    private fun lanNetworks(context: Context): List<Network> {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        return runCatching {
            cm.allNetworks.filter { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@filter false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
        }.getOrDefault(emptyList())
    }
}
