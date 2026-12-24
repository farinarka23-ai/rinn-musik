package com.auvalys.music.feature.about

import com.auvalys.music.core.seal.SealTestVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The admin list of the crash reports (docs/spec/UPDATE-CRASH.md 1.3): the paths, the answer's shape and the paging. */
class CrashAdminDataTest {
    @get:Rule val vault = SealTestVault.rule()

    /** The contract's own example. */
    private val contractExample =
        "{\"items\":[{\"id\":7,\"code\":548,\"name\":\"5.0.0-beta.48\",\"pkg\":\"com.auvalys.music.preview\",\"sdk\":35,\"device\":\"ITEL 23116PN5BC\",\"thread\":\"main\"," +
            "\"trace\":\"java.lang.IndexOutOfBoundsException: index=1\\n at a89.b(r8-map-id-aa:55)\",\"count\":3,\"firstAt\":1764495234000,\"lastAt\":1764499999000," +
            "\"devices\":[\"ITEL 23116PN5BC|35\"]}],\"next\":null}"

    private fun item(id: Long, lastAt: Long = 1L) =
        "{\"id\":$id,\"code\":548,\"name\":\"5.0.0-beta.48\",\"pkg\":\"p\",\"sdk\":35,\"device\":\"D\",\"thread\":\"main\",\"trace\":\"t$id\",\"count\":1,\"firstAt\":1,\"lastAt\":$lastAt,\"devices\":[]}"

    @Test
    fun `the contract example is read field by field`() {
        val page = CrashAdminData.parse(contractExample)!!
        assertNull(page.next)
        assertEquals(1, page.items.size)
        val i = page.items[0]
        assertEquals(7L, i.id)
        assertEquals(548, i.code)
        assertEquals("5.0.0-beta.48", i.name)
        assertEquals("com.auvalys.music.preview", i.pkg)
        assertEquals(35, i.sdk)
        assertEquals("ITEL 23116PN5BC", i.device)
        assertEquals("main", i.thread)
        assertEquals("java.lang.IndexOutOfBoundsException: index=1\n at a89.b(r8-map-id-aa:55)", i.trace)
        assertEquals(3, i.count)
        assertEquals(1764495234000L, i.firstAt)
        assertEquals(1764499999000L, i.lastAt)
        assertEquals(listOf("ITEL 23116PN5BC|35"), i.devices)
        assertEquals("java.lang.IndexOutOfBoundsException: index=1", i.headline)
    }

    @Test
    fun `next is the id for the following page`() {
        val body = "{\"items\":[${item(9)},${item(8)}],\"next\":8}"
        val page = CrashAdminData.parse(body)!!
        assertEquals(listOf(9L, 8L), page.items.map { it.id })
        assertEquals(8L, page.next)
        assertNull(CrashAdminData.parse("{\"items\":[],\"next\":null}")!!.next)
        assertNull(CrashAdminData.parse("{\"items\":[]}")!!.next)
        assertTrue(CrashAdminData.parse("{\"items\":[],\"next\":null}")!!.items.isEmpty())
    }

    @Test
    fun `items without an id are skipped and missing fields get defaults`() {
        val body = "{\"items\":[{\"code\":1},{\"id\":5},\"junk\",3,{\"id\":\"6\"}],\"next\":null}"
        val page = CrashAdminData.parse(body)!!
        assertEquals(listOf(5L), page.items.map { it.id })
        val i = page.items[0]
        assertEquals("", i.name)
        assertEquals(1, i.count)
        assertEquals(0L, i.lastAt)
        assertEquals(emptyList<String>(), i.devices)
        assertEquals("", i.headline)
    }

    @Test
    fun `unknown fields are ignored and a wrong shape is null`() {
        assertNotNull(CrashAdminData.parse("{\"items\":[{\"id\":1,\"extra\":{\"a\":1}}],\"next\":null,\"more\":true}"))
        assertNull(CrashAdminData.parse(""))
        assertNull(CrashAdminData.parse("not json"))
        assertNull(CrashAdminData.parse("[]"))
        assertNull(CrashAdminData.parse("{\"items\":\"x\"}"))
        assertNull(CrashAdminData.parse("{\"error\":\"forbidden\",\"message\":\"no\"}"))
    }

    @Test
    fun `the first page and the next ones ask the server the way the contract says`() {
        assertEquals("/v1/admin/crashes?limit=50", CrashAdminData.listPath(null))
        assertEquals("/v1/admin/crashes?limit=50&before=8", CrashAdminData.listPath(8L))
        assertEquals("/v1/admin/crashes?limit=10&before=3", CrashAdminData.listPath(3L, 10))
        assertEquals("/v1/admin/crashes?limit=200", CrashAdminData.listPath(null, 5_000))
        assertEquals("/v1/admin/crashes/7", CrashAdminData.deletePath(7L))
    }

    @Test
    fun `paging adds the next page below the first without doubles`() {
        val first = CrashAdminData.parse("{\"items\":[${item(9)},${item(8)}],\"next\":8}")!!
        val second = CrashAdminData.parse("{\"items\":[${item(8)},${item(7)},${item(6)}],\"next\":null}")!!
        val all = CrashAdminData.merge(first.items, second)
        assertEquals(listOf(9L, 8L, 7L, 6L), all.map { it.id })
        assertNull(second.next)
        assertEquals(first.items.map { it.id }, CrashAdminData.merge(first.items, CrashPage(emptyList(), null)).map { it.id })
        assertEquals(listOf(7L, 6L), CrashAdminData.merge(emptyList(), CrashPage(second.items.drop(1), null)).map { it.id })
    }

    @Test
    fun `Salin puts the version code on the first line and then the whole trace`() {
        val i = CrashAdminData.parse(contractExample)!!.items[0]
        val text = CrashAdminData.copyText(i)
        assertEquals("Auvalys 5.0.0-beta.48 (548)", text.lineSequence().first())
        assertEquals("Auvalys 5.0.0-beta.48 (548)\n" + i.trace, text)
    }

    @Test
    fun `a very long line is cut into pieces for the screen and nothing is lost`() {
        val line = "x".repeat(1_000)
        val wrapped = CrashAdminData.wrapLines("short\n$line\nend", 300)
        val lines = wrapped.lines()
        assertTrue(lines.all { it.length <= 300 })
        assertEquals(listOf("short", "x".repeat(300), "x".repeat(300), "x".repeat(300), "x".repeat(100), "end"), lines)
        assertEquals("short text", CrashAdminData.wrapLines("short text"))
    }

    @Test
    fun `a device entry reads as a model and an SDK`() {
        assertEquals("ITEL 23116PN5BC, SDK 35", CrashAdminData.deviceLine("ITEL 23116PN5BC|35"))
        assertEquals("Pixel 8", CrashAdminData.deviceLine("Pixel 8"))
        assertEquals("a|b, SDK 33", CrashAdminData.deviceLine("a|b|33"))
    }
}
