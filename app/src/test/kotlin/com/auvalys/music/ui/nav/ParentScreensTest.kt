package com.auvalys.music.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Dengar Bersama room always opens on the Dengar Bersama page, so its back arrow lands there. */
class ParentScreensTest {
    private val parents = mapOf("live.room" to "live")
    private val room = Route.Feature("live.room")

    @Test
    fun theParentGoesUnderneathWhenItIsMissing() {
        assertEquals("from the Kamu tab", Route.Feature("live"), ParentScreens.missing(Route.You, room, parents))
        assertEquals("from an album (the pill)", Route.Feature("live"), ParentScreens.missing(Route.Album("a"), room, parents))
        assertEquals("from another feature screen", Route.Feature("live"), ParentScreens.missing(Route.Feature("temu"), room, parents))
    }

    @Test
    fun nothingWhenTheParentIsThereOrThereIsNone() {
        assertNull("opened from Dengar Bersama", ParentScreens.missing(Route.Feature("live", mapOf("join" to "ABC")), room, parents))
        assertNull("a screen without a parent", ParentScreens.missing(Route.You, Route.Feature("live"), parents))
        assertNull("not a feature screen", ParentScreens.missing(Route.You, Route.Album("a"), parents))
    }
}
