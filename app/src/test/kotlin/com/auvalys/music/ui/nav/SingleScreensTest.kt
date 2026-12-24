package com.auvalys.music.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A screen that exists once (the Dengar Bersama room, DENGAR-BERSAMA-2.md 3.2): opening it again goes back to it. */
class SingleScreensTest {
    private val room = Route.Feature("live.room")

    @Test
    fun theCurrentTabIsLookedAtFirst() {
        val stacks = listOf(listOf(Route.Home, room), listOf(Route.Search), listOf(Route.Library), listOf(Route.You, Route.Feature("live"), room, Route.Album("a")))
        assertEquals("in the You tab, under an album", 3 to 2, SingleScreens.find(stacks, tab = 3, screenId = "live.room"))
        assertEquals("the Home tab has one too", 0 to 1, SingleScreens.find(stacks, tab = 0, screenId = "live.room"))
        assertEquals("from the Search tab: the first tab that has it", 0 to 1, SingleScreens.find(stacks, tab = 1, screenId = "live.room"))
    }

    @Test
    fun theTopmostCopyAndNoneAtAll() {
        val stacks = listOf(listOf(Route.Home, room, Route.Album("a"), room))
        assertEquals("topmost", 0 to 3, SingleScreens.find(stacks, 0, "live.room"))
        assertNull("not open anywhere", SingleScreens.find(listOf(listOf(Route.Home), listOf(Route.You)), 1, "live.room"))
        assertNull("another screen of the feature does not count", SingleScreens.find(listOf(listOf(Route.Home, Route.Feature("live"))), 0, "live.room"))
    }
}
