package com.auvalys.music.core.seal

import com.auvalys.engine.net.BrowserAgents
import com.auvalys.engine.net.Clients
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.about.CrashAdminData
import com.auvalys.music.feature.about.CrashHttp
import com.auvalys.music.feature.about.CrashSender
import com.auvalys.music.feature.account.auvalys.AccountApi
import com.auvalys.music.feature.account.auvalys.AccountException
import com.auvalys.music.feature.account.auvalys.AccountMessages
import com.auvalys.music.feature.account.auvalys.AccountProblem
import com.auvalys.music.feature.account.auvalys.AuvalysLogin
import com.auvalys.music.feature.live.LiveConnection
import com.auvalys.music.feature.live.RoomCodes
import com.auvalys.music.feature.social.Avatars
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.temu.TemuCodes
import com.auvalys.music.feature.update.CheckResult
import com.auvalys.music.feature.update.UpdateApi
import com.auvalys.music.feature.update.UpdateManifestParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * A copy of the app that is not recognised (docs/spec/SEAL.md): the APK was re-signed, so the key opens nothing. Every
 * component that uses the server must find that out by itself, send nothing, change nothing on the phone and not
 * crash or loop. The graph given to these calls is an object that was never built: any call that touches it fails the test.
 */
class SealFailureTest {
    private val code = "K7P2QX9M"

    @Before
    fun closed() = SealTestVault.closed()

    @After
    fun reset() {
        SealTestVault.reset()
        BrowserAgents.source = { null }
    }

    /** An [AppGraph] that was never constructed: its fields are null, so touching one throws. */
    private fun untouchedGraph(): AppGraph {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, AppGraph::class.java) as AppGraph
    }

    @Test
    fun `the social client sends nothing and wipes nothing`() {
        val graph = untouchedGraph()
        for (auth in listOf(true, false)) {
            val e =
                try {
                    runBlocking { SocialClient.call(graph, "GET", "/v1/users/me", auth = auth) }
                    null
                } catch (e: SocialException) {
                    e
                }
            assertNotNull("auth=$auth", e)
            assertEquals(SocialProblem.UNKNOWN_COPY, e!!.problem)
            assertEquals("no HTTP status: nothing was sent", 0, e.status)
        }
        // the same for a photo upload
        try {
            runBlocking { SocialClient.callBytes(graph, "PUT", "/v1/users/me/avatar", ByteArray(3), "image/jpeg") }
            fail("a closed vault sends nothing")
        } catch (e: SocialException) {
            assertEquals(SocialProblem.UNKNOWN_COPY, e.problem)
        }
        assertEquals("a calm one-line message", R.string.seal_short, SocialErrors.message(SocialProblem.UNKNOWN_COPY))
        assertEquals("no quiet period is started", 0L, SocialClient.quietUntilMs)
    }

    @Test
    fun `the account calls stop before the identity is read`() {
        try {
            runBlocking { AccountApi.me(untouchedGraph()) }
            fail("a closed vault sends nothing")
        } catch (e: AccountException) {
            assertEquals(AccountProblem.UNKNOWN_COPY, e.problem)
        }
        assertEquals(R.string.seal_short, AccountMessages.of(AccountProblem.UNKNOWN_COPY))
        assertEquals(R.string.seal_short, AccountMessages.signIn(AccountProblem.UNKNOWN_COPY))
        assertFalse("no sign-in button without the Google client id", AuvalysLogin.enabled)
    }

    @Test
    fun `the live socket stops once and does not try again`() {
        val graph = untouchedGraph()
        repeat(3) { LiveConnection.hold(graph, "seal-test-$it") }
        val stop = runBlocking { withTimeout(5_000) { LiveConnection.stopped.first { it != null } } }
        assertEquals(LiveConnection.Stop.UNKNOWN_COPY, stop)
        assertEquals("no connection attempt, no retry", LiveConnection.Status.OFF, LiveConnection.status.value)
        repeat(3) { LiveConnection.release("seal-test-$it") }
    }

    @Test
    fun `the update check asks nothing`() {
        val asked = ArrayList<String>()
        val client = Call.Factory { request -> asked += request.url.toString(); error("a closed vault must not reach the network") }
        val api = UpdateApi(client, "https://example.invalid", "com.auvalys.music.preview", "agent")
        assertEquals(CheckResult.Unavailable, api.check())
        assertEquals(CheckResult.Unavailable, api.check("\"etag\""))
        assertNull(api.latestUrl())
        assertTrue(asked.isEmpty())
        assertNull(UpdateManifestParser.apkUrl("https://example.invalid", "com.auvalys.music.preview", 549))
        assertNull("a manifest cannot be trusted without the route of its APK", UpdateManifestParser.parse("""{"code":549,"name":"x","size":10,"sha256":"${"a".repeat(64)}"}""", "https://example.invalid", "com.auvalys.music.preview"))
    }

    @Test
    fun `the crash report has no address`() {
        assertNull(CrashHttp.transport())
        assertNull(CrashSender.url("https://example.invalid"))
        assertNull(CrashAdminData.listPath(null))
        assertNull(CrashAdminData.listPath(12L, 30))
        assertNull(CrashAdminData.deletePath(7L))
    }

    @Test
    fun `no profile photo is loaded from a server nobody can name`() {
        assertNull(Avatars.clean("/v1/avatars/u_1.jpg"))
        assertNull(Avatars.clean("https://srv.auvalys.id/v1/avatars/u_1.jpg?v=3"))
        assertNull(Avatars.clean(null))
    }

    @Test
    fun `invite links keep the app link and drop the server's`() {
        assertEquals("auvalys://temu/$code", TemuCodes.link(code))
        assertEquals("auvalys://room/$code", RoomCodes.link(code))
        assertEquals(code, TemuCodes.fromLink("auvalys://temu/$code"))
        assertEquals(code, RoomCodes.fromLink("AUVALYS://room/${code.lowercase()}"))
        assertNull(TemuCodes.fromLink("https://srv.auvalys.id/t/$code"))
        assertNull(RoomCodes.fromLink("https://srv.auvalys.id/r/$code"))
        assertEquals(code, TemuCodes.findIn("Gabung ke Titik Temu: auvalys://temu/$code"))
        assertNull(TemuCodes.findIn("Gabung ke Titik Temu: https://srv.auvalys.id/t/$code"))
        assertEquals(code, RoomCodes.findIn("Dengar bersama: auvalys://room/$code"))
        assertNull(RoomCodes.findIn("Dengar bersama: https://srv.auvalys.id/r/$code"))
        // the bare code still works: it needs no server to be read
        assertEquals(code, TemuCodes.parse(" k7p2-qx9m "))
    }

    @Test
    fun `the engine falls back to a plain browser prefix and keeps working`() {
        BrowserAgents.source = Sealed::get
        assertEquals(BrowserAgents.GENERIC, Clients.WEB_MUSIC.userAgent)
        assertEquals(BrowserAgents.GENERIC, Clients.WEB.userAgent)
        assertEquals(BrowserAgents.GENERIC, com.auvalys.engine.spotify.SpotifyClient.DESKTOP_UA)
        // the playback clients carry their own user agents, which are not sealed
        assertTrue(Clients.IOS_PRODUCER.userAgent.startsWith("com.google.ios"))
        // and the open vault gives the real strings, read at the moment of the request
        SealTestVault.open()
        assertTrue(Clients.WEB_MUSIC.userAgent.contains("Chrome/140.0.0.0"))
        assertTrue(com.auvalys.engine.spotify.SpotifyClient.DESKTOP_UA.contains("Chrome/142.0.0.0"))
    }

    @Test
    fun `every component together raise one notice`() {
        runBlocking { runCatching { SocialClient.call(untouchedGraph(), "GET", "/v1/users/me") } }
        assertTrue(SealNotice.visible.value)
        SealNotice.answer()
        runBlocking { runCatching { SocialClient.call(untouchedGraph(), "GET", "/v1/users/me") } }
        CrashHttp.transport()
        assertFalse("one alert per process", SealNotice.visible.value)
    }
}
