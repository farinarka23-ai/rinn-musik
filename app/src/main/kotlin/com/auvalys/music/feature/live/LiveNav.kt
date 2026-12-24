package com.auvalys.music.feature.live

import com.auvalys.music.ui.nav.Navigator
import com.auvalys.music.ui.nav.Route

/**
 * Opening the Dengar Bersama room screen (DENGAR-BERSAMA-2.md 1.5 and 3.2): it exists once. The room screen is one of
 * the navigator's single screens ([Navigator.singleScreens], registered by [LiveFeature]), so when it is on a back
 * stack already (under other pages, or in another tab) the app goes back to it instead of opening a second one.
 * Every place that opens the room (the players' pill, the Kamu row, the Panel kontrol, the chat's invite card) can use
 * these.
 */
object LiveNav {
    val roomRoute: Route get() = Route.Feature(LiveFeature.ROOM)

    /** With the app's navigator (pages, the mini player, chat cards). */
    fun openRoom(nav: Navigator) = nav.open(roomRoute)

    /** With a page's or the full player's own way to open a page ([com.auvalys.music.core.feature.ScreenScope.open]). */
    fun openRoom(open: (Route) -> Unit) = open(roomRoute)
}
