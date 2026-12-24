package com.auvalys.engine.lyrics.translate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A translation request goes to an https address only (security audit SEC-08). */
class TranslateEndpointTest {
    @Test
    fun httpsAddressesPass() {
        assertEquals("https://api.example.com/v1/chat/completions", TranslateEndpoint.secure("https://api.example.com/v1/chat/completions"))
        assertEquals("https://my-llm.example.org:8443/v1", TranslateEndpoint.secure("  https://my-llm.example.org:8443/v1  "))
        assertEquals("HTTPS://api.example.com/v1", TranslateEndpoint.secure("HTTPS://api.example.com/v1"))
    }

    @Test
    fun everythingElseIsRefused() {
        assertNull(TranslateEndpoint.secure("http://192.168.1.5:11434/v1"))
        assertNull(TranslateEndpoint.secure("http://api.example.com/v1"))
        assertNull(TranslateEndpoint.secure(""))
        assertNull(TranslateEndpoint.secure("https://"))
        assertNull(TranslateEndpoint.secure("api.example.com/v1"))
        assertNull(TranslateEndpoint.secure("ftp://api.example.com"))
        assertNull(TranslateEndpoint.secure("javascript:alert(1)"))
        assertNull(TranslateEndpoint.secure("https://api.example.com/a b"))
        assertNull(TranslateEndpoint.secure("//api.example.com"))
    }

    @Test
    fun everyBuiltInProviderStaysOnHttps() {
        for (p in TranslateProvider.entries) {
            if (p == TranslateProvider.CUSTOM) continue
            assertEquals(p.endpoint, TranslateEndpoint.secure(p.endpoint), p.name)
        }
    }
}
