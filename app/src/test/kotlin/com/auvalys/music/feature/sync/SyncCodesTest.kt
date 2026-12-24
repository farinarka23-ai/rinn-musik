package com.auvalys.music.feature.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** The PC app (still named Auralys) shows auralys://sync codes; auvalys://sync is the new name, zaneva://sync the one in between. All are read. */
class SyncCodesTest {
    private val key = ByteArray(32) { it.toByte() }
    private val k = Base64.getUrlEncoder().withoutPadding().encodeToString(key)

    private fun ok(text: String): SyncCode {
        val r = SyncCodes.parse(text)
        assertTrue("expected a code: $text", r is SyncCodeResult.Ok)
        return (r as SyncCodeResult.Ok).code
    }

    @Test
    fun theOldPrefixOfThePcAppIsRead() {
        val c = ok("auralys://sync?v=1&h=192.168.1.5,10.0.0.2&p=45123&k=$k&n=Laptop")
        assertEquals(listOf("192.168.1.5", "10.0.0.2"), c.hosts)
        assertEquals(45123, c.port)
        assertArrayEquals(key, c.key)
        assertEquals("Laptop", c.pcName)
    }

    @Test
    fun theNewPrefixIsRead() {
        val c = ok("auvalys://sync?v=1&h=192.168.1.5&p=45123&k=$k&n=Laptop")
        assertEquals(listOf("192.168.1.5"), c.hosts)
        assertEquals("Laptop", c.pcName)
    }

    @Test
    fun thePrefixInBetweenIsRead() {
        val c = ok("zaneva://sync?v=1&h=192.168.1.5&p=45123&k=$k&n=Laptop")
        assertEquals(listOf("192.168.1.5"), c.hosts)
        assertEquals("Laptop", c.pcName)
    }

    @Test
    fun prefixesIgnoreCaseAndTakeASlashBeforeTheQuery() {
        ok("AUVALYS://SYNC?v=1&h=pc.local&p=1&k=$k")
        ok("ZANEVA://SYNC?v=1&h=pc.local&p=1&k=$k")
        ok("Auralys://Sync/?v=1&h=pc.local&p=1&k=$k")
        ok("  auvalys://sync/?v=1&h=pc.local&p=1&k=$k  ")
    }

    @Test
    fun otherTextIsNotASyncCode() {
        for (text in listOf(
            "https://auvalys.id/sync?v=1&h=pc&p=1&k=$k",
            "auvalys://song/abc",
            "auvalys://syncx?v=1&h=pc&p=1&k=$k",
            "auralys:/sync?v=1&h=pc&p=1&k=$k",
            "auvalys://sync",
            "",
            "auvalys://sync?v=1&h=pc&p=0&k=$k",
            "auvalys://sync?v=1&h=pc&p=1&k=short",
        )) {
            assertSame(text, SyncCodeResult.Invalid, SyncCodes.parse(text))
        }
        assertSame(SyncCodeResult.Invalid, SyncCodes.parse(null))
    }

    @Test
    fun anotherProtocolVersionIsReportedAsSuch() {
        assertSame(SyncCodeResult.WrongVersion, SyncCodes.parse("auralys://sync?v=2&h=pc&p=1&k=$k"))
        assertSame(SyncCodeResult.WrongVersion, SyncCodes.parse("auvalys://sync?v=2&h=pc&p=1&k=$k"))
        assertSame(SyncCodeResult.WrongVersion, SyncCodes.parse("zaneva://sync?v=2&h=pc&p=1&k=$k"))
    }
}
