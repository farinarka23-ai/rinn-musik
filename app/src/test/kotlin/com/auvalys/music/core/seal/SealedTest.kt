package com.auvalys.music.core.seal

import com.auvalys.engine.net.BrowserAgents
import com.auvalys.music.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.util.Base64

/** The vault: every string of `app/seal/strings.txt` opens, the accessors give what the app needs, and a closed vault gives null. */
class SealedTest {
    @After
    fun after() = SealTestVault.reset()

    private val plain: Map<String, String> get() = SealTestVault.plain()

    @Test
    fun `every name in strings txt opens with the key its blobs were sealed with`() {
        SealTestVault.open()
        val file = SealTestVault.parse(SealTestVault.file().readText(Charsets.UTF_8))
        assertTrue("the file lists strings", file.size >= 10)
        for ((name, value) in file) assertEquals(name, value, Sealed.get(name))
        assertEquals("the build's own entry", SealTestVault.GOOGLE_CLIENT, Sealed.googleClientId())
    }

    @Test
    fun `every name the code asks for is in the file and every line of the file is asked for`() {
        val file = SealTestVault.parse(SealTestVault.file().readText(Charsets.UTF_8)).keys
        val asked = SealNames::class.java.declaredFields.filter { it.type == String::class.java }.map { it.get(null) as String }.toSet() + BrowserAgents.NAMES
        // the Google client id is added by the build from a property, never listed in the file
        assertEquals("a name without a line, or a line nobody reads", asked - SealNames.GOOGLE_CLIENT - SealNames.API_KEY, file)
    }

    @Test
    fun `the typed accessors give the server's address and routes`() {
        SealTestVault.open()
        assertEquals("https://srv.auvalys.id", Sealed.serverBase())
        assertEquals("srv.auvalys.id", Sealed.serverHost())
        assertEquals("wss://srv.auvalys.id/v1/live", Sealed.liveUrl())
        assertEquals("/v1/crash", Sealed.crashRoute())
        assertEquals("/v1/update/latest?pkg=", Sealed.updateLatestRoute())
        assertEquals("/v1/update/apk/", Sealed.updateApkRoute())
        assertEquals("/v1/admin/crashes", Sealed.adminCrashesRoute())
        assertEquals("https://srv.auvalys.id/t/", Sealed.temuLinkPrefix())
        assertEquals("https://srv.auvalys.id/r/", Sealed.roomLinkPrefix())
        assertEquals("/p/", Sealed.playlistRoute())
        assertEquals("https://srv.auvalys.id/p/", Sealed.playlistLinkPrefix())
        assertEquals("Auvalys/5.0.0-beta.51 Android", Sealed.appAgent("5.0.0-beta.51"))
        assertEquals("Auvalys Android", Sealed.plainAgent())
        assertTrue(Sealed.mobileChromeAgent()!!.contains("Chrome/124"))
    }

    @Test
    fun `the engine's browser agents are in the vault`() {
        SealTestVault.open()
        assertTrue(Sealed.get(BrowserAgents.CHROME_140)!!.contains("Chrome/140.0.0.0"))
        assertTrue(Sealed.get(BrowserAgents.CHROME_142)!!.contains("Chrome/142.0.0.0"))
    }

    @Test
    fun `a closed vault gives null for every name and raises the notice`() {
        SealTestVault.closed()
        assertFalse(SealNotice.visible.value)
        assertNull(Sealed.serverBase())
        assertTrue("the first null raises it", SealNotice.visible.value)
        for (name in plain.keys) assertNull(name, Sealed.get(name))
        assertNull(Sealed.serverHost())
        assertNull(Sealed.liveUrl())
        assertNull(Sealed.appAgent("1"))
        assertNull(Sealed.googleClientId())
        assertFalse(Sealed.available())
    }

    @Test
    fun `the notice comes once and not again after the answer`() {
        SealTestVault.closed()
        Sealed.serverBase()
        assertTrue(SealNotice.visible.value)
        SealNotice.answer()
        assertFalse(SealNotice.visible.value)
        Sealed.serverBase()
        Sealed.get("server.crash")
        assertFalse("not again in this process", SealNotice.visible.value)
    }

    @Test
    fun `an open vault raises nothing and a name the build lacks is no failure`() {
        SealTestVault.open()
        assertTrue(Sealed.available())
        assertNull(Sealed.get("no.such.name"))
        assertFalse(SealNotice.visible.value)
    }

    @Test
    fun `a vault whose blobs belong to another key is closed`() {
        // the APK was re-signed: the key of this phone is not the key the blobs were sealed with
        val otherKey = SealCodec.deriveKey(SealTestVault.SALT, "another signer".toByteArray())
        Sealed.useForTest(SealTestVault.blobs(otherKey), SealTestVault.KEY)
        assertNull(Sealed.serverBase())
        assertNull(Sealed.liveUrl())
        assertTrue(SealNotice.visible.value)
    }

    @Test
    fun `a blob that was changed in the APK does not open`() {
        val blobs = SealTestVault.blobs().toMutableMap()
        val bytes = Base64.getDecoder().decode(blobs.getValue("server.base"))
        bytes[14] = (bytes[14].toInt() xor 0x20).toByte()
        blobs["server.base"] = Base64.getEncoder().encodeToString(bytes)
        Sealed.useForTest(blobs, SealTestVault.KEY)
        assertNull(Sealed.serverBase())
        assertEquals("the others are not affected", "/v1/crash", Sealed.crashRoute())
    }

    @Test
    fun `before the application context there is no verdict`() {
        // a read before Application.onCreate is not a failure: nothing is raised
        Sealed.resetForTest()
        assertNull(Sealed.serverBase())
        assertFalse(SealNotice.visible.value)
    }

    // ---- the blobs the build generated (SealedBlobs.kt), for the debug variant these tests run on ----------------------

    @Test
    fun `the generated blobs are the strings of the file and nothing else`() {
        val names = SealedBlobs.data.keys
        val file = SealTestVault.parse(SealTestVault.file().readText(Charsets.UTF_8)).keys
        assertTrue("every line of the file is sealed", names.containsAll(file))
        assertTrue("only the Google client id and the API key are added", (names - file).all { it == SealNames.GOOGLE_CLIENT || it == SealNames.API_KEY })
        for ((name, blob) in SealedBlobs.data) {
            val raw = Base64.getDecoder().decode(blob)
            assertTrue("$name is IV + tag at least", raw.size >= 12 + 16 + 1)
            assertFalse("$name is not readable", blob.contains("auvalys", ignoreCase = true) || blob.contains("https"))
        }
    }

    @Test
    fun `the generated blobs open with the key the app derives from the signing certificate`() {
        // what the phone does at run time, with the debug keystore the build signed with (the debug variant's own):
        // the build's derivation and the runtime's are the same
        val keyStore = File(System.getProperty("user.home"), ".android/debug.keystore")
        assumeTrue("no debug keystore on this machine", keyStore.isFile && !SealedBlobs.FIXED_TEST_KEY)
        val store = KeyStore.getInstance(keyStore, "android".toCharArray())
        val cert = store.getCertificate("androiddebugkey").encoded
        val key = SealCodec.deriveKey(BuildConfig.SEAL_SALT, cert)
        val file = SealTestVault.parse(SealTestVault.file().readText(Charsets.UTF_8))
        for ((name, value) in file) assertEquals(name, value, SealCodec.open(SealedBlobs.data.getValue(name), name, key))
        // and the wrong certificate (a re-signed copy) opens none of them
        val wrong = SealCodec.deriveKey(BuildConfig.SEAL_SALT, cert.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() })
        for (name in file.keys) assertNull(name, SealCodec.open(SealedBlobs.data.getValue(name), name, wrong))
    }

    @Test
    fun `the salt of the build is a fixed hex value`() {
        assertTrue(Regex("[0-9a-f]{32}").matches(BuildConfig.SEAL_SALT))
    }
}
