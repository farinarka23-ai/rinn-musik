package com.auvalys.music.core.seal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

/** The cryptography of the sealed strings (docs/spec/SEAL.md): a golden vector, the round trip and every way it must fail. */
class SealCodecTest {
    // The golden vector was computed once with an independent implementation (Python: hashlib, hmac and the
    // `cryptography` package's AES-GCM), not with this code. The Gradle task SealTask pins itself to the same values.
    private val salt = "00112233445566778899aabbccddeeff"
    private val cert = ByteArray(64) { it.toByte() }
    private val goldenKey = "5563e19358e9ac3c76132fbb853955bc7d17d70087c3f1929ccc94abdc9e6350"
    private val goldenName = "golden.name"
    private val goldenValue = "golden value ✓ https://example.invalid/a?b=c&d=e"
    private val goldenBlob = "sHKx0AyPpsLmCebqYHfHtsXysnx0b5qk1XNrUDdHiraMJf8MlbV7u/vMp91zG6qkjgMtF84Sv0HgKqDGCqacD+/6z0az2pQ/Z8Bikgrv"

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private val key = SealCodec.deriveKey(salt, cert)

    @Test
    fun `the key is SHA-256 of the salt and the SHA-256 of the certificate`() {
        assertEquals(goldenKey, hex(key))
        assertEquals(32, key.size)
    }

    @Test
    fun `a value is sealed to the golden blob`() {
        assertEquals("the build writes exactly this blob", goldenBlob, SealCodec.seal(key, goldenName, goldenValue))
    }

    @Test
    fun `the golden blob opens`() {
        assertEquals(goldenValue, SealCodec.open(goldenBlob, goldenName, key))
    }

    @Test
    fun `the gradle task is pinned to the same golden vector`() {
        // SealTask lives in app/build.gradle.kts and cannot share this code, so its own copy checks the same numbers at
        // the start of every run; here both are shown to hold the same numbers.
        val script = File("build.gradle.kts").takeIf { it.isFile } ?: File("app/build.gradle.kts")
        val text = script.readText(Charsets.UTF_8)
        for (golden in listOf(salt, goldenKey, goldenName, goldenBlob)) assertTrue("build.gradle.kts must hold $golden", text.contains(golden))
        assertTrue("the same plaintext", text.contains("golden value \\u2713 https://example.invalid/a?b=c&d=e"))
        assertTrue("the same IV rule: HMAC over name, a zero byte and the value", text.contains("mac.doFinal(n + byteArrayOf(0) + v).copyOf(12)"))
    }

    @Test
    fun `every value makes the round trip`() {
        for (value in listOf("a", "https://srv.auvalys.id", "Auvalys/{v} Android", "tidak ada éè 日本語 🎵", "x".repeat(5000))) {
            val blob = SealCodec.seal(key, "n.$value".take(40), value)
            assertEquals(value, SealCodec.open(blob, "n.$value".take(40), key))
        }
    }

    @Test
    fun `the same input makes the same blob and another value another IV`() {
        assertEquals("a reproducible build", SealCodec.seal(key, "a.b", "one"), SealCodec.seal(key, "a.b", "one"))
        val first = Base64.getDecoder().decode(SealCodec.seal(key, "a.b", "one")).copyOfRange(0, 12)
        val second = Base64.getDecoder().decode(SealCodec.seal(key, "a.b", "two")).copyOfRange(0, 12)
        assertTrue("an edited value never reuses the IV of the old one", !first.contentEquals(second))
    }

    @Test
    fun `another certificate does not open it`() {
        val other = SealCodec.deriveKey(salt, ByteArray(64) { (it + 1).toByte() })
        assertNull(SealCodec.open(goldenBlob, goldenName, other))
    }

    @Test
    fun `another salt does not open it`() {
        assertNull(SealCodec.open(goldenBlob, goldenName, SealCodec.deriveKey("ffeeddccbbaa99887766554433221100", cert)))
    }

    @Test
    fun `another name does not open it`() {
        assertNull("the name is the associated data", SealCodec.open(goldenBlob, "golden.other", key))
        assertNull(SealCodec.open(goldenBlob, goldenName.uppercase(), key))
        assertNull(SealCodec.open(goldenBlob, "", key))
    }

    @Test
    fun `a changed byte anywhere does not open it`() {
        val all = Base64.getDecoder().decode(goldenBlob)
        // the IV, the ciphertext and the tag: each byte, one bit flipped
        for (i in all.indices) {
            val bad = all.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertNull("byte $i", SealCodec.open(Base64.getEncoder().encodeToString(bad), goldenName, key))
        }
    }

    @Test
    fun `a cut or extended blob does not open`() {
        val all = Base64.getDecoder().decode(goldenBlob)
        assertNull(SealCodec.open(Base64.getEncoder().encodeToString(all.copyOf(all.size - 1)), goldenName, key))
        assertNull(SealCodec.open(Base64.getEncoder().encodeToString(all + byteArrayOf(0)), goldenName, key))
        assertNull(SealCodec.open(Base64.getEncoder().encodeToString(all.copyOf(11)), goldenName, key))
        assertNull(SealCodec.open(Base64.getEncoder().encodeToString(all.copyOf(27)), goldenName, key))
    }

    @Test
    fun `text that is not a blob does not open and does not throw`() {
        for (bad in listOf("", "   ", "not base64 !!", "====", "AAAA", "\u0000")) assertNull(bad, SealCodec.open(bad, goldenName, key))
    }

    @Test
    fun `a key of the wrong size does not open and does not throw`() {
        assertNull(SealCodec.open(goldenBlob, goldenName, ByteArray(5)))
        assertNull(SealCodec.open(goldenBlob, goldenName, ByteArray(0)))
    }

    @Test
    fun `the blob carries no readable value`() {
        val value = "https://srv.auvalys.id"
        val blob = SealCodec.seal(key, "server.base", value)
        assertTrue(!blob.contains("auvalys") && !blob.contains("https"))
        val raw = Base64.getDecoder().decode(blob)
        assertEquals("IV, the value's bytes, the tag", 12 + value.length + 16, raw.size)
        assertEquals("the value is not inside the bytes", -1, String(raw, Charsets.ISO_8859_1).indexOf("auvalys"))
    }
}
