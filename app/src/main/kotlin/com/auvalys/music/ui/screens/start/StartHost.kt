package com.auvalys.music.ui.screens.start

import com.auvalys.music.core.SafeIntent
import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.auvalys.music.MainActivity
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.AccountPrefs
import com.auvalys.music.feature.account.YtSession
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.say
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Intents the activity received (links, shared text, NFC, shortcuts); [StartHost] handles them. */
object IncomingLinks {
    const val ACTION_SEARCH = "com.auvalys.music.action.SEARCH"
    const val ACTION_LIBRARY = "com.auvalys.music.action.LIBRARY"

    val pending = MutableStateFlow<Intent?>(null)

    /** Call from the activity's onCreate (first creation only) and onNewIntent. */
    fun offer(intent: Intent?) {
        if (intent == null) return
        val a = intent.action
        if (a == Intent.ACTION_VIEW || a == Intent.ACTION_SEND || a == NfcAdapter.ACTION_NDEF_DISCOVERED || a == ACTION_SEARCH || a == ACTION_LIBRARY) {
            pending.value = intent
        }
    }
}

/** Process-wide start-up state: the splash plays once per process (not again on rotation). */
private object StartOnce {
    var splashDone = false
    var startedJobs = false
}

/** The one-time "Auvalys gratis" notice (b67). */
internal object FreeNotice {
    val Seen = com.auvalys.music.core.settings.Pref.bool("start_free_notice_seen", false)
}

/**
 * The start-up layer above every screen (section 2): the brand splash, the welcome screen on first launch ([Welcome]),
 * incoming links, the launcher shortcuts, and the hosts of Akun Auvalys (the restore and the gate). AppRoot draws it
 * last, with the current screen's scope.
 */
@Composable
fun StartHost(scope: ScreenScope) {
    val context = scope.graph.app
    LaunchedEffect(Unit) {
        if (!StartOnce.startedJobs) {
            StartOnce.startedJobs = true
            publishShortcuts(context)
            // warm the YouTube engine (visitor id) a little after start
            scope.graph.scope.launch {
                delay(2500)
                runCatching { scope.graph.youtube.innerTube.visitorData() }
            }
        }
    }

    val pending by IncomingLinks.pending.collectAsState()
    // links and the welcome wait until the splash has gone: the page is built under its last hold, unseen
    val shown = com.auvalys.music.ui.components.Splash.gone
    LaunchedEffect(pending, shown) {
        if (!shown) return@LaunchedEffect
        val intent = pending ?: return@LaunchedEffect
        IncomingLinks.pending.value = null
        handle(intent, scope)
    }

    val welcomeDone by scope.graph.prefs.state(AccountPrefs.WelcomeDone)
    val session by YtSession.state.collectAsState()
    var showWelcome by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(welcomeDone, session) {
        // read the stored value, not the first default the state shows; once shown, the welcome stays until it is
        // finished (a restore that brings the setting back must not cut its onboarding off)
        if (session == null && !scope.graph.prefs.now(AccountPrefs.WelcomeDone)) showWelcome = true
    }
    if (showWelcome && shown) Welcome(scope) { scope.graph.prefs.put(AccountPrefs.WelcomeDone, true); showWelcome = false }

    // "Auvalys gratis" (b67, a tester's idea against people selling the APK): once per install, right after the splash,
    // so it is the first thing a new user reads; people who update see it once too
    var showFreeNotice by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(shown) {
        if (shown && !scope.graph.prefs.now(FreeNotice.Seen)) {
            delay(350)
            showFreeNotice = true
        }
    }
    if (showFreeNotice) {
        val close = {
            scope.graph.prefs.put(FreeNotice.Seen, true)
            showFreeNotice = false
        }
        com.auvalys.music.ui.settings.AuAlert(
            title = androidx.compose.ui.res.stringResource(R.string.free_notice_title),
            message = androidx.compose.ui.res.stringResource(R.string.free_notice_text),
            actions = listOf(com.auvalys.music.ui.settings.DialogAction(androidx.compose.ui.res.stringResource(R.string.free_notice_ok), main = true) { close() }),
            onDismiss = close,
            icon = com.auvalys.music.ui.icons.AuIcons.Info,
            dismissible = false,
        )
    }

    // Akun Auvalys: the restore offer after a Google sign-in, its progress and its result (FEATURES 42)
    com.auvalys.music.feature.account.auvalys.AuvalysAccountHost(scope.graph)
    // Dengar Bersama and Titik Temu need Akun Auvalys: "Masuk dulu", and the username right after a sign-in (SATU-AKUN.md)
    com.auvalys.music.feature.account.auvalys.AccountGateHost(scope.graph)
    // the share menu of an own playlist and its "Berhenti bagikan?" question (FEATURES 44)
    com.auvalys.music.feature.playlists.PlaylistShareHost(scope.graph)

    // the brand splash is drawn once by the theme layer (ui/components/Splash.Overlay in AppRoot), so not here too
}

private fun handle(intent: Intent, scope: ScreenScope) {
    when (intent.action) {
        IncomingLinks.ACTION_SEARCH -> scope.open(Route.Search)
        IncomingLinks.ACTION_LIBRARY -> scope.open(if (YtScreens.exists("library")) Route.Feature("library") else Route.Library)
        Intent.ACTION_SEND -> {
            // the shared text of another app: read without ever throwing on a hostile Bundle (SEC-12)
            val text = SafeIntent.text(intent, Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (text.isEmpty()) return
            // a shared Titik Temu invite: only its confirm sheet opens (FEATURES 40); Akun Auvalys first (SATU-AKUN.md 3.2)
            com.auvalys.music.feature.temu.TemuLinks.routeForText(text)?.let { r -> gated(scope, r, toLive = false); return }
            // a shared Dengar Bersama room invite: the room's join question opens (FEATURES 41)
            com.auvalys.music.feature.live.LiveLinks.routeForText(text)?.let { r -> gated(scope, r, toLive = true); return }
            // a shared playlist link: its page opens, no account needed (FEATURES 44)
            com.auvalys.music.feature.playlists.PlaylistLinks.routeForText(text)?.let { r -> scope.open(r); return }
            val link = YtLinks.findIn(text)?.let { YtLinks.parse(it, allowBareId = false) }
            // text without a YouTube link becomes a search for that text
            if (link != null) YtLinks.open(link, scope) else scope.open(YtScreens.search(text.take(200)))
        }
        else -> {
            val uri = intent.dataString ?: return
            // Titik Temu invite links (srv.auvalys.id/t/CODE, auvalys://temu/CODE): nothing joins before "Gabung"
            com.auvalys.music.feature.temu.TemuLinks.routeFor(uri)?.let { r -> gated(scope, r, toLive = false); return }
            // Dengar Bersama room links (srv.auvalys.id/r/CODE, auvalys://room/CODE): joining waits for "Gabung"
            com.auvalys.music.feature.live.LiveLinks.routeFor(uri)?.let { r -> gated(scope, r, toLive = true); return }
            // shared playlist links (srv.auvalys.id/p/CODE): the page opens, no account needed (FEATURES 44)
            com.auvalys.music.feature.playlists.PlaylistLinks.routeFor(uri)?.let { r -> scope.open(r); return }
            val link = YtLinks.parse(uri, allowBareId = false)
            if (link != null) YtLinks.open(link, scope) else scope.graph.app.say(R.string.start_link_unknown)
        }
    }
}

/** A Titik Temu or Dengar Bersama link: opened at once with Akun Auvalys, else after "Masuk dulu" (SATU-AKUN.md 3.2). */
private fun gated(scope: ScreenScope, route: Route, toLive: Boolean) {
    val open = scope.open
    com.auvalys.music.feature.account.auvalys.AccountGate.open(scope.graph, toLive) { open(route) }
}

private fun publishShortcuts(context: Context) {
    runCatching {
        fun shortcut(id: String, action: String, label: Int) =
            ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(context.getString(label))
                .setIcon(IconCompat.createWithResource(context, if (id == "search") R.drawable.look_shortcut_search else R.drawable.look_shortcut_library))
                .setIntent(Intent(context, MainActivity::class.java).setAction(action))
                .build()
        ShortcutManagerCompat.setDynamicShortcuts(
            context,
            listOf(
                shortcut("search", IncomingLinks.ACTION_SEARCH, R.string.start_shortcut_search),
                shortcut("library", IncomingLinks.ACTION_LIBRARY, R.string.start_shortcut_library),
            ),
        )
    }
}
