package com.auvalys.music.feature.temu

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.nav.Route
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Titik Temu (FEATURES.md section 40, contract docs/spec/TITIK-TEMU.md): 2 to 10 friends share one daily mix of their
 * tastes, a match percentage and the song that connects them. The list screen [LIST] (from the Kamu tab, and from
 * invite links with [ARG_JOIN]) and the page [PAGE]. The identity and the server client live in feature/social, so
 * Listen Together can use them later.
 */
object TemuFeature : Feature {
    override val id: String = "temu"

    const val LIST = "temu"
    const val PAGE = "temu.page"
    const val ARG_ID = "id"
    const val ARG_INVITE = "invite"
    const val ARG_JOIN = "join"

    override fun onAppStart(context: Context, graph: AppGraph) {
        SocialIdentity.onWipe { ctx -> TemuRepo.clearLocal(ctx) }
        // the taste of a member, refreshed about 20 s after the start (only in a Titik Temu, at most every 20 hours)
        graph.scope.launch {
            delay(20_000)
            runCatching { TasteSync.run(graph, UploadReason.START) }.onFailure { android.util.Log.w("AuvalysTemu", "start upload failed: ${it.javaClass.simpleName}") }
        }
    }

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            LIST to FeatureScreen { TemuListScreen(it) },
            PAGE to FeatureScreen { TemuPage(it) },
        )

    fun pageRoute(id: String, invite: Boolean = false): Route =
        Route.Feature(PAGE, if (invite) mapOf(ARG_ID to id, ARG_INVITE to "1") else mapOf(ARG_ID to id))

    /** The list with the join flow of [code] started (invite links); nothing joins before "Gabung". */
    fun joinRoute(code: String): Route = Route.Feature(LIST, mapOf(ARG_JOIN to code))
}

/**
 * Invite links coming into the app (StartHost): `https://srv.auvalys.id/t/<CODE>`, `auvalys://temu/<CODE>`, or shared
 * text that holds such a link.
 */
object TemuLinks {
    fun routeFor(uri: String?): Route? = TemuCodes.fromLink(uri)?.let { TemuFeature.joinRoute(it) }

    fun routeForText(text: String?): Route? = TemuCodes.findIn(text)?.let { TemuFeature.joinRoute(it) }
}
