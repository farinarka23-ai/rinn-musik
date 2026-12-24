package com.auvalys.music.feature.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The size caps of the PC sync channel (security audit SEC-20) against what real libraries produce. */
class SyncWireCapsTest {
    private val key = ByteArray(32) { (it * 7).toByte() }
    private val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val words = listOf("love", "night", "day", "heart", "fire", "rain", "sky", "dream", "lost", "star", "moon", "sun", "road", "home", "time", "blue", "gold", "ocean", "city", "dance")

    /** What the PC would send: the same framing, the other direction. */
    private fun pcFrame(json: String, counter: Long): ByteArray {
        val packed = SyncWire.gzip(json.toByteArray(Charsets.UTF_8))
        val iv = ByteArray(SyncWire.IV_BYTES).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(SyncWire.TAG_BITS, iv))
        cipher.updateAAD(SyncWire.aad(SyncWire.PC_TO_PHONE, counter))
        val sealed = cipher.doFinal(packed)
        return ByteBuffer.allocate(4).putInt(iv.size + sealed.size).array() + iv + sealed
    }

    private fun wire(frames: ByteArray) = SyncWire(ByteArrayInputStream(frames), ByteArrayOutputStream(), key)

    @Test
    fun theCapsAreTheMeasuredOnes() {
        assertEquals(32 * 1024 * 1024, SyncWire.MAX_FRAME)
        assertEquals(96L * 1024 * 1024, SyncWire.MAX_MESSAGE)
        assertEquals(1024 * 1024, SyncWire.HELLO_MAX_FRAME)
        assertEquals(1024L * 1024, SyncWire.HELLO_MAX_MESSAGE)
    }

    @Test
    fun aNormalMessageStillGoesThrough() {
        val json = SyncProtocol.hello("Pixel", "5.0.0")
        assertEquals(json, wire(pcFrame(json, 0)).receive())
        assertEquals(json, wire(pcFrame(json, 0)).receive(SyncWire.HELLO_MAX_FRAME, SyncWire.HELLO_MAX_MESSAGE))
    }

    @Test
    fun aFrameLongerThanTheCapIsRefusedBeforeItIsRead() {
        // only the 4-byte length: nothing is allocated for a frame that is announced too long
        val header = ByteBuffer.allocate(4).putInt(SyncWire.MAX_FRAME + 1).array()
        try {
            wire(header).receive()
            fail("a frame over the cap must be refused")
        } catch (_: SyncProtocolException) {
        }
        val small = ByteBuffer.allocate(4).putInt(SyncWire.HELLO_MAX_FRAME + 1).array()
        try {
            wire(small).receive(SyncWire.HELLO_MAX_FRAME, SyncWire.HELLO_MAX_MESSAGE)
            fail("a hello frame over its cap must be refused")
        } catch (_: SyncProtocolException) {
        }
    }

    @Test
    fun aGzipBombIsStoppedAtTheCap() {
        // 4 MB of zeros pack to a few KB: allowed by the frame cap, refused by the message cap
        val bomb = """{"type":"hello_ok","pad":"${"0".repeat(4 * 1024 * 1024)}"}"""
        try {
            wire(pcFrame(bomb, 0)).receive(SyncWire.HELLO_MAX_FRAME, SyncWire.HELLO_MAX_MESSAGE)
            fail("a message that unpacks over its cap must be refused")
        } catch (_: SyncProtocolException) {
        }
        // the same message is fine where a snapshot is expected
        assertEquals(bomb, wire(pcFrame(bomb, 0)).receive())
    }

    /** A made-up library the way the phone writes it: random ids (the worst case for gzip), some text per song. */
    private fun snapshot(songs: Int, liked: Int, playlists: Int, perPlaylist: Int, plays: Int, searches: Int): SyncSnapshot {
        val rnd = Random(7)
        fun id() = String(CharArray(11) { alphabet[rnd.nextInt(alphabet.length)] })
        fun text(n: Int) = (1..n).joinToString(" ") { words[rnd.nextInt(words.size)].replaceFirstChar(Char::uppercase) }
        fun long(n: Int) = String(CharArray(n) { alphabet[rnd.nextInt(alphabet.length)] })
        val ids = List(songs) { id() }
        return SyncSnapshot(
            songs = ids.map { SyncSong(it, text(1 + rnd.nextInt(4)), text(2) + ", " + text(2), "UC" + long(22), text(3), "MPREb_" + long(11), 120 + rnd.nextInt(300), "https://lh3.googleusercontent.com/" + long(100) + "=w544-h544-l90-rj") },
            liked = List(liked) { SyncLike(ids[rnd.nextInt(ids.size)], 1_700_000_000_000L + rnd.nextInt(1_000_000_000)) },
            playlists = List(playlists) { SyncPlaylist("pl-" + id(), text(3), 1_700_000_000_000L, List(perPlaylist) { ids[rnd.nextInt(ids.size)] }, "VL" + id()) },
            saved = emptyList(),
            plays = List(plays) { SyncPlay(ids[rnd.nextInt(ids.size)], 1_700_000_000_000L + rnd.nextInt(1_000_000_000), 10_000L + rnd.nextInt(300_000)) },
            searches = List(searches) { text(3) },
            aliases = emptyMap(),
        )
    }

    @Test
    fun aBigLibraryFitsWithRoomAndTheExtremeOneStillFits() {
        // measured: 10,000 songs, 3,000 liked, 100 playlists of 100 songs, 60,000 plays
        val big = snapshot(10_000, 3_000, 100, 100, 60_000, 100)
        val json = SyncProtocol.snapshot(big)
        val plain = json.toByteArray(Charsets.UTF_8).size.toLong()
        val frame = SyncWire.gzip(json.toByteArray(Charsets.UTF_8)).size.toLong() + SyncWire.IV_BYTES + SyncWire.TAG_BITS / 8
        println("sync snapshot of a big library: $plain bytes of JSON, $frame bytes in a frame")
        assertTrue("a big library is some MB of JSON, not tens: $plain", plain < 12L * 1024 * 1024)
        assertTrue("and fits a frame with a wide margin: $frame", frame * 8 < SyncWire.MAX_FRAME)
        // the extreme library (6 times the songs, 8 times the plays) by the measured cost per song and per play
        val perSong = (plain - 60_000L * 60) / 10_000
        val perPlay = 60L
        val extremePlain = 60_000L * perSong + 500_000L * perPlay
        val extremeFrame = extremePlain * frame / plain
        println("projected extreme library: $extremePlain bytes of JSON, $extremeFrame bytes in a frame")
        assertTrue("the extreme library fits the message cap: $extremePlain", extremePlain < SyncWire.MAX_MESSAGE)
        assertTrue("and the frame cap: $extremeFrame", extremeFrame < SyncWire.MAX_FRAME)
        // the real framing of the big one goes through the real reader with the default caps
        assertEquals(json.length, wire(pcFrame(json, 0)).receive().length)
    }
}
