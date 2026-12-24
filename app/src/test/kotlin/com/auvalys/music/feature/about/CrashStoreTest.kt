package com.auvalys.music.feature.about

import com.auvalys.music.core.seal.SealTestVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The consent file, the pending reports on disk (5 files, 7 days) and the send rules, on the JVM with a fake server. */
class CrashStoreTest {
    @get:Rule val vault = SealTestVault.rule()

    @get:Rule val tmp = TemporaryFolder()

    private val day = 24L * 3600 * 1000
    private val now = 1_764_495_234_000L

    private fun files(): File = tmp.root

    private fun write(stamp: Long, text: String = "{\"v\":1}") = CrashStore.writePending(files(), text, stamp)!!

    private fun names(): List<String> = (CrashStore.dir(files()).listFiles() ?: emptyArray()).map { it.name }.filter { it.startsWith("pending-") }.sorted()

    private class Server(var status: Int = 204, var fail: Boolean = false) : CrashSender.Transport {
        val bodies = ArrayList<String>()

        override fun post(body: ByteArray): Int {
            bodies += String(body, Charsets.UTF_8)
            if (fail) throw IOException("no network")
            return status
        }
    }

    // ---------------------------------------------------------------------------------------------- consent

    @Test
    fun `the consent words are read case-insensitively and anything else is ALWAYS, the default`() {
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse(null))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse(""))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse("   \n"))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse("garbage"))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse("YES"))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse("NEVER NEVER"))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse("a".repeat(10_000)))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse("ALWAYS"))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.parse(" always\n"))
        // an explicit "ask" or "never" keeps working
        assertEquals(CrashConsent.NEVER, CrashConsent.parse("Never"))
        assertEquals(CrashConsent.NEVER, CrashConsent.parse(" NEVER\n"))
        assertEquals(CrashConsent.ASK, CrashConsent.parse("ask"))
        assertEquals(CrashConsent.ASK, CrashConsent.parse("ASK"))
    }

    @Test
    fun `explicit tells a choice from nothing chosen`() {
        for (none in listOf(null, "", "  ", "garbage", "ALWAYS ALWAYS", "a".repeat(100))) assertNull(none, CrashConsent.explicit(none))
        assertEquals(CrashConsent.ALWAYS, CrashConsent.explicit("always"))
        assertEquals(CrashConsent.ASK, CrashConsent.explicit("Ask"))
        assertEquals(CrashConsent.NEVER, CrashConsent.explicit("never\n"))
    }

    @Test
    fun `the choices come in the order of the settings row`() {
        assertEquals(listOf(CrashConsent.ALWAYS, CrashConsent.ASK, CrashConsent.NEVER), CrashConsent.entries.toList())
    }

    @Test
    fun `a missing or garbled consent file means ALWAYS, the default`() {
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertTrue(CrashStore.consentIsDefault(files()))
        // reading never creates the folder or the file
        assertFalse(CrashStore.dir(files()).exists())
        val dir = CrashStore.dir(files()).apply { mkdirs() }
        File(dir, "consent.txt").writeText("???")
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertTrue(CrashStore.consentIsDefault(files()))
        File(dir, "consent.txt").writeText("")
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        File(dir, "consent.txt").writeBytes(ByteArray(5_000) { 'x'.code.toByte() })
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertTrue(CrashStore.consentIsDefault(files()))
        // a directory where the file should be does not throw either
        File(dir, "consent.txt").delete()
        File(dir, "consent.txt").mkdirs()
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertTrue(CrashStore.consentIsDefault(files()))
    }

    @Test
    fun `an explicit ask or never stored earlier is kept, and nothing overwrites it`() {
        val dir = CrashStore.dir(files()).apply { mkdirs() }
        File(dir, "consent.txt").writeText("ask")
        assertEquals(CrashConsent.ASK, CrashStore.readConsent(files()))
        assertFalse(CrashStore.consentIsDefault(files()))
        File(dir, "consent.txt").writeText("NEVER")
        assertEquals(CrashConsent.NEVER, CrashStore.readConsent(files()))
        assertFalse(CrashStore.consentIsDefault(files()))
        // reading, pending files and the housekeeping leave the file as it is
        write(now)
        CrashStore.prune(files(), now)
        assertEquals("NEVER", File(dir, "consent.txt").readText())
    }

    @Test
    fun `a chosen ALWAYS is not the default, so the crash screen needs no note`() {
        assertTrue(CrashStore.writeConsent(files(), CrashConsent.ALWAYS))
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertFalse(CrashStore.consentIsDefault(files()))
    }

    @Test
    fun `the consent is plain text and a new answer replaces the old one`() {
        assertTrue(CrashStore.writeConsent(files(), CrashConsent.ALWAYS))
        assertEquals("ALWAYS", File(CrashStore.dir(files()), "consent.txt").readText())
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertTrue(CrashStore.writeConsent(files(), CrashConsent.NEVER))
        assertEquals(CrashConsent.NEVER, CrashStore.readConsent(files()))
        assertTrue(CrashStore.writeConsent(files(), CrashConsent.ASK))
        assertEquals(CrashConsent.ASK, CrashStore.readConsent(files()))
        // no temporary file is left behind
        assertEquals(listOf("consent.txt"), CrashStore.dir(files()).list()!!.toList())
    }

    @Test
    fun `by default the flush sends the waiting reports`() {
        // no consent file at all: the main process's flush (CrashFeature) reads ALWAYS and sends
        write(now, "{\"n\":1}")
        val server = Server(204)
        when (CrashStore.readConsent(files())) {
            CrashConsent.ALWAYS -> assertEquals(1, CrashSender.flush(files(), now + 10, server))
            else -> fail("the default must be ALWAYS")
        }
        assertEquals(listOf("{\"n\":1}"), server.bodies)
        assertEquals(emptyList<String>(), names())
    }

    // ---------------------------------------------------------------------------------------------- pending files

    @Test
    fun `a pending report is written under its time stamp`() {
        val f = write(now, "{\"v\":1,\"code\":548}")
        assertEquals("pending-$now.json", f.name)
        assertEquals("{\"v\":1,\"code\":548}", f.readText())
        assertEquals(CrashStore.dir(files()).canonicalPath, f.parentFile!!.canonicalPath)
    }

    @Test
    fun `two reports in the same millisecond get two files`() {
        val a = write(now)
        val b = write(now)
        assertTrue(a.name != b.name)
        assertEquals(2, names().size)
    }

    @Test
    fun `at most 5 reports are kept, the newest`() {
        for (i in 0 until 8) write(now + i)
        assertEquals((3 until 8).map { "pending-${now + it}.json" }, names())
    }

    @Test
    fun `reports older than 7 days are dropped`() {
        // written by hand: the old ones come from earlier crashes
        val dir = CrashStore.dir(files()).apply { mkdirs() }
        File(dir, "pending-${now - 8 * day}.json").writeText("old")
        File(dir, "pending-${now - 6 * day}.json").writeText("fresh")
        File(dir, "pending-${now - 7 * day - 1}.json").writeText("just too old")
        File(dir, "pending-${now - 7 * day}.json").writeText("just inside")
        val dropped = CrashStore.prune(files(), now)
        assertEquals(2, dropped)
        assertEquals(listOf("pending-${now - 7 * day}.json", "pending-${now - 6 * day}.json"), names())
    }

    @Test
    fun `writing a new report also cleans the old ones`() {
        val dir = CrashStore.dir(files()).apply { mkdirs() }
        File(dir, "pending-${now - 30 * day}.json").writeText("old")
        write(now)
        assertEquals(listOf("pending-$now.json"), names())
    }

    @Test
    fun `other files in the folder are never touched by the housekeeping`() {
        val dir = CrashStore.dir(files()).apply { mkdirs() }
        CrashStore.writeConsent(files(), CrashConsent.ALWAYS)
        File(dir, "notes.txt").writeText("keep")
        for (i in 0 until 7) write(now + i)
        assertEquals(CrashConsent.ALWAYS, CrashStore.readConsent(files()))
        assertTrue(File(dir, "notes.txt").exists())
    }

    @Test
    fun `deleteAll removes every report and keeps the consent`() {
        CrashStore.writeConsent(files(), CrashConsent.NEVER)
        write(now)
        write(now + 1)
        CrashStore.deleteAll(files())
        assertEquals(emptyList<String>(), names())
        assertEquals(CrashConsent.NEVER, CrashStore.readConsent(files()))
    }

    @Test
    fun `a missing folder is no problem for the readers`() {
        assertEquals(0, CrashStore.prune(files(), now))
        assertEquals(emptyList<File>(), CrashStore.waiting(files(), now))
        CrashStore.deleteAll(files())
    }

    // ---------------------------------------------------------------------------------------------- sending

    @Test
    fun `a 2xx deletes the report and the body goes out as it is`() {
        val f = write(now, "{\"v\":1,\"trace\":\"x\"}")
        val server = Server(204)
        assertEquals(CrashSendResult.SENT, CrashSender.send(f, now, server))
        assertEquals(listOf("{\"v\":1,\"trace\":\"x\"}"), server.bodies)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun `no network keeps the report for the next start`() {
        val f = write(now)
        assertEquals(CrashSendResult.LATER, CrashSender.send(f, now, Server(fail = true)))
        assertEquals(listOf("pending-$now.json"), names())
        // and it can be sent later
        assertEquals(CrashSendResult.SENT, CrashSender.send(File(CrashStore.dir(files()), "pending-$now.json"), now + 5, Server(200)))
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun `429 and 5xx keep the report and say later`() {
        for (code in listOf(429, 500, 502, 503, 408)) {
            val f = write(now + code)
            assertEquals("status $code", CrashSendResult.LATER, CrashSender.send(f, now, Server(code)))
            assertTrue("kept after $code", f.exists())
            f.delete()
        }
    }

    @Test
    fun `a 400 keeps the report too, only a 2xx deletes`() {
        val f = write(now)
        assertEquals(CrashSendResult.REFUSED, CrashSender.send(f, now, Server(400)))
        assertTrue(f.exists())
        assertEquals(CrashSendResult.REFUSED, CrashSender.send(f, now, Server(413)))
        assertTrue(f.exists())
        // 3xx is not a success either
        assertEquals(CrashSendResult.REFUSED, CrashSender.send(f, now, Server(301)))
        assertTrue(f.exists())
    }

    @Test
    fun `a report that someone else is sending is skipped`() {
        val f = write(now)
        val claimed = CrashStore.claim(f, now)
        assertNotNull(claimed)
        assertFalse(f.exists())
        val server = Server()
        assertEquals(CrashSendResult.SKIPPED, CrashSender.send(f, now, server))
        assertTrue(server.bodies.isEmpty())
        // the claimed file is not listed while its claim is fresh
        assertEquals(emptyList<File>(), CrashStore.waiting(files(), now + 1_000))
        // a dead sender's claim is released after 2 minutes
        val again = CrashStore.waiting(files(), now + CrashStore.CLAIM_MS + 1_000)
        assertEquals(listOf("pending-$now.json"), again.map { it.name })
    }

    @Test
    fun `a failed send gives the claim back`() {
        val f = write(now)
        CrashSender.send(f, now, Server(fail = true))
        assertEquals(listOf("pending-$now.json"), names())
        assertNull(CrashStore.claim(File(CrashStore.dir(files()), "pending-nothing.json"), now))
    }

    @Test
    fun `an empty or giant file is not sent`() {
        val empty = write(now, "")
        val giant = write(now + 1, "x".repeat(40_000))
        val server = Server()
        assertEquals(CrashSendResult.REFUSED, CrashSender.send(empty, now, server))
        assertEquals(CrashSendResult.REFUSED, CrashSender.send(giant, now, server))
        assertTrue(server.bodies.isEmpty())
        assertEquals(2, names().size)
    }

    // ---------------------------------------------------------------------------------------------- the main process's flush

    @Test
    fun `the flush sends the waiting reports newest first and deletes each after its 2xx`() {
        for (i in 0 until 3) write(now + i, "{\"n\":$i}")
        val server = Server(204)
        assertEquals(3, CrashSender.flush(files(), now + 10, server))
        assertEquals(listOf("{\"n\":2}", "{\"n\":1}", "{\"n\":0}"), server.bodies)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun `the flush stops at the first report that could not be delivered`() {
        for (i in 0 until 3) write(now + i)
        val server = Server(503)
        assertEquals(0, CrashSender.flush(files(), now + 10, server))
        assertEquals(1, server.bodies.size)
        assertEquals(3, names().size)
        val offline = Server(fail = true)
        assertEquals(0, CrashSender.flush(files(), now + 10, offline))
        assertEquals(1, offline.bodies.size)
    }

    @Test
    fun `the flush goes on after a refused report`() {
        write(now, "{\"n\":0}")
        write(now + 1, "{\"n\":1}")
        var calls = 0
        val transport = CrashSender.Transport { body -> if (calls++ == 0) 400 else 204.also { assertTrue(String(body).contains("\"n\":0")) } }
        assertEquals(1, CrashSender.flush(files(), now + 10, transport))
        // the refused one (the newest) stays, the other one was sent
        assertEquals(listOf("pending-${now + 1}.json"), names())
    }

    @Test
    fun `the flush sends at most 5 and drops the old ones first`() {
        val dir = CrashStore.dir(files()).apply { mkdirs() }
        for (i in 0 until 9) File(dir, "pending-${now - i * 1_000}.json").writeText("{\"i\":$i}")
        File(dir, "pending-${now - 9 * day}.json").writeText("{\"old\":1}")
        val server = Server(204)
        assertEquals(5, CrashSender.flush(files(), now, server))
        assertEquals(5, server.bodies.size)
        assertFalse(server.bodies.any { it.contains("old") })
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun `the flush of an empty folder does nothing`() {
        val server = Server()
        assertEquals(0, CrashSender.flush(files(), now, server))
        assertTrue(server.bodies.isEmpty())
    }

    @Test
    fun `the address of the reports is the server base plus the contract path`() {
        assertEquals("https://srv.auvalys.id/v1/crash", CrashSender.url("https://srv.auvalys.id"))
    }
}
