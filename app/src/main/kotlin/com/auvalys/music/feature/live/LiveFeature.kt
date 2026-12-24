package com.auvalys.music.feature.live

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.PlayerAction
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.nav.Navigator
import com.auvalys.music.ui.nav.Route
import kotlinx.coroutines.launch

/**
 * Dengar Bersama and Obrolan umum (FEATURES.md section 41, contract docs/spec/DENGAR-BERSAMA.md): the screen [SCREEN]
 * (also from links with [ARG_JOIN] and from the Panel kontrol with [ARG_START]), the room [ROOM] and the admins'
 * reports [REPORTS]. The live connection, the room and the following start with the app and run beside the playback
 * service; the identity comes from feature/social.
 */
object LiveFeature : Feature {
    override val id: String = "live"

    const val SCREEN = "live"
    const val ROOM = "live.room"
    const val REPORTS = "live.reports"
    const val ARG_JOIN = "join"

    /** The room's name, when the code was looked up first (the join question shows it). */
    const val ARG_JOIN_NAME = "joinName"
    const val ARG_START = "start"

    override fun onAppStart(context: Context, graph: AppGraph) {
        // the room screen exists once: the pill, the Kamu row and the Panel kontrol bring an open one back
        Navigator.singleScreens += ROOM
        // back from the room always lands on Dengar Bersama, also when the room was opened from the Kamu tab or a pill
        Navigator.parentScreens[ROOM] = SCREEN
        LiveRoom.start(graph)
        LiveChat.start(graph)
        LivePlayback.start(graph)
        SocialIdentity.onWipe { ctx ->
            LiveRoom.leave()
            LiveStore.wipe(ctx)
        }
        graph.scope.launch { LiveStore.load(graph.app) }
        // a Google sign-in (a new token) starts a connection again that stopped for the identity or the missing account
        graph.scope.launch { SocialIdentity.state.collect { if (it != null) LiveConnection.restart(graph) } }
        // the service stopping ends the room on this phone (the socket closes unless a chat screen is open)
        graph.scope.launch {
            var was = false
            PlaybackHub.serviceReady.collect { ready ->
                if (was && !ready) LiveRoom.leave()
                was = ready
            }
        }
        graph.scope.launch {
            LiveRoom.events.collect { e ->
                val text =
                    when (e) {
                        LiveRoom.Event.Kicked -> context.getString(R.string.live_kicked)
                        LiveRoom.Event.Ended -> context.getString(R.string.live_room_ended)
                        is LiveRoom.Event.Decided -> context.getString(if (e.accepted) R.string.live_usulan_taken else R.string.live_usulan_declined, e.title)
                    }
                Toasts.show(text)
            }
        }
    }

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            SCREEN to FeatureScreen { LiveScreen(it) },
            ROOM to FeatureScreen { LiveRoomScreen(it) },
            REPORTS to FeatureScreen { LiveReportsScreen(it) },
        )

    /** "Dengar bersama" in the Panel kontrol: a room with the current song and queue (or the room the user is in). */
    override fun playerActions(): List<PlayerAction> =
        listOf(
            PlayerAction("listen_together", LiveIcons.Listen, R.string.live_action) { ctx ->
                val route = if (LiveRoom.room.value != null) Route.Feature(ROOM) else Route.Feature(SCREEN, mapOf(ARG_START to "1"))
                // Akun Auvalys first ("Masuk dulu" over the player), then the screen (SATU-AKUN.md 3.2)
                AccountGate.open(ctx.graph, toLive = true) { ctx.open(route) }
            },
        )

    fun joinRoute(code: String, name: String? = null): Route =
        Route.Feature(SCREEN, if (name.isNullOrBlank()) mapOf(ARG_JOIN to code) else mapOf(ARG_JOIN to code, ARG_JOIN_NAME to name))
}

/** Room invites coming into the app (StartHost): `https://srv.auvalys.id/r/<CODE>`, `auvalys://room/<CODE>`, or text with one. */
object LiveLinks {
    fun routeFor(uri: String?): Route? = RoomCodes.fromLink(uri)?.let { LiveFeature.joinRoute(it) }

    fun routeForText(text: String?): Route? = RoomCodes.findIn(text)?.let { LiveFeature.joinRoute(it) }
}
