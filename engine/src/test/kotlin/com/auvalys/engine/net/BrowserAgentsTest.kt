package com.auvalys.engine.net

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The browser user agents come from the app's sealed strings (docs/spec/SEAL.md in the app) and fall back to a plain prefix. */
class BrowserAgentsTest {
    @After
    fun reset() {
        BrowserAgents.source = { null }
    }

    @Test
    fun `without a source the plain prefix is sent`() {
        BrowserAgents.source = { null }
        assertEquals(BrowserAgents.GENERIC, BrowserAgents.chrome140)
        assertEquals(BrowserAgents.GENERIC, BrowserAgents.chrome142)
        assertEquals(BrowserAgents.GENERIC, Clients.WEB_MUSIC.userAgent)
        assertEquals("Mozilla/5.0", BrowserAgents.GENERIC)
    }

    @Test
    fun `a blank answer is not an agent`() {
        BrowserAgents.source = { "  " }
        assertEquals(BrowserAgents.GENERIC, BrowserAgents.chrome140)
    }

    @Test
    fun `the source is read at the moment of the request`() {
        // the profile object exists before the app installs its source: it must still see the real string afterwards
        val profile = Clients.WEB_MUSIC
        assertEquals(BrowserAgents.GENERIC, profile.userAgent)
        BrowserAgents.source = { name -> "agent for $name" }
        assertEquals("agent for ua.chrome140", profile.userAgent)
        assertEquals("agent for ua.chrome140", Clients.WEB.userAgent)
        assertEquals("agent for ua.chrome142", BrowserAgents.chrome142)
        BrowserAgents.source = { null }
        assertEquals(BrowserAgents.GENERIC, profile.userAgent)
    }

    @Test
    fun `the clients with their own agents are not sealed`() {
        BrowserAgents.source = { null }
        assertTrue(Clients.IOS_PRODUCER.userAgent.startsWith("com.google.ios.youtubeproducer/"))
        assertTrue(Clients.VISION_OS.userAgent.contains("Macintosh"))
    }

    @Test
    fun `the names are the ones the app seals`() {
        assertEquals(listOf("ua.chrome140", "ua.chrome142"), BrowserAgents.NAMES)
    }
}
