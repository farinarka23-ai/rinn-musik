package com.auvalys.music.feature.account.auvalys

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.MainThread
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsService
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import com.auvalys.music.core.seal.Sealed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The browser behind "Masuk dengan Google", connected ahead (FEATURES 42.2): while a sign-in button is on screen the
 * app binds the default browser's Custom Tabs service, warms it up (on a weak phone a cold browser showed a black page
 * for over a second) and lets it connect to the server and to Google early (no page is loaded ahead). The tab is then
 * opened with this session, which is also what makes the browser trust the app for the sheet from the bottom (a tab
 * without it opened full screen on the owner's phone, 29 Nov 2026). Everything here runs on the main thread.
 */
internal object LoginTab {
    private const val TAG = "AuvalysAccount"

    /** How long a tap waits for a browser that was not connected yet before it opens the tab without a session. */
    private const val WAIT_MS = 900L

    private val session = MutableStateFlow<CustomTabsSession?>(null)
    private var connection: CustomTabsServiceConnection? = null
    private var app: Context? = null
    private var holders = 0

    /** A sign-in button came on screen. */
    @MainThread
    fun hold(context: Context) {
        holders++
        bind(context.applicationContext)
    }

    /** The button left the screen; the browser is let go once nothing needs it (not while a sign-in runs). */
    @MainThread
    fun release() {
        holders = (holders - 1).coerceAtLeast(0)
        idle()
    }

    /** A sign-in ended (or never started): the connection goes when no button holds it. */
    @MainThread
    fun idle() {
        if (holders > 0 || AuvalysLogin.state.value.let { it is AuvalysLogin.State.Waiting || it is AuvalysLogin.State.Working }) return
        val c = connection ?: return
        connection = null
        session.value = null
        runCatching { app?.unbindService(c) }
    }

    /** The session to open the tab with; waits a moment for a browser that is still connecting (null = none). */
    suspend fun sessionFor(context: Context): CustomTabsSession? {
        session.value?.let { return it }
        withContext(Dispatchers.Main) { bind(context.applicationContext) }
        return withTimeoutOrNull(WAIT_MS) { session.filterNotNull().first() }
    }

    @MainThread
    private fun bind(context: Context) {
        if (connection != null) return
        app = context
        // the default browser when it has Custom Tabs, else the first browser that has them
        val pkg = runCatching { CustomTabsClient.getPackageName(context, null) }.getOrNull() ?: return
        val c =
            object : CustomTabsServiceConnection() {
                override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
                    runCatching { client.warmup(0L) }
                    val s = runCatching { client.newSession(null) }.getOrNull() ?: return
                    // connect to both sites early; nothing is loaded ahead (the start link is made only at the tap)
                    val early =
                        listOfNotNull(Sealed.serverBase(), "https://accounts.google.com").map { url ->
                            Bundle().apply { putParcelable(CustomTabsService.KEY_URL, Uri.parse(url)) }
                        }
                    runCatching { s.mayLaunchUrl(null, null, early) }
                    session.value = s
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    session.value = null
                    connection = null
                }
            }
        val bound = runCatching { CustomTabsClient.bindCustomTabsService(context, pkg, c) }.getOrElse { false }
        if (bound) connection = c else Log.i(TAG, "browser service not bound")
    }
}
