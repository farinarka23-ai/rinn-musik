package com.auvalys.music.ui.components

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import com.auvalys.music.ui.findActivity
import java.util.WeakHashMap

/**
 * How many secure screens are on show in one window (security audit SEC-15). The window keeps FLAG_SECURE from the first
 * one that appears until the last one that is on show goes away, so two screens that overlap for a moment (a page that
 * opens while the old one fades out) never clear it too early. Pure: the unit tests count with it.
 */
internal class SecureCounter {
    private var n = 0

    /** A secure screen appeared; true when it is the first, so the flag has to be set. */
    fun enter(): Boolean = ++n == 1

    /** A secure screen went away; true when it was the last one, so the flag has to be cleared. */
    fun leave(): Boolean {
        if (n > 0) n--
        return n == 0
    }
}

internal object SecureWindows {
    private val counters = WeakHashMap<Window, SecureCounter>()

    fun acquire(window: Window) {
        val first = synchronized(counters) { counters.getOrPut(window) { SecureCounter() }.enter() }
        if (first) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun release(window: Window) {
        val last = synchronized(counters) { counters[window]?.leave() ?: false }
        if (last) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/**
 * While this is on screen the window cannot be captured: no screenshot, no screen recording, no picture of it in the
 * recent apps. Put at the top of the screens that show a sign-in page, a session token or an account (the YouTube
 * sign-in, the token entry, the account pages), never on the player. The pop-ups on those screens are windows of their
 * own and are not covered.
 */
@Composable
fun SecureScreen() {
    val window = LocalView.current.context.findActivity()?.window ?: return
    DisposableEffect(window) {
        SecureWindows.acquire(window)
        onDispose { SecureWindows.release(window) }
    }
}
