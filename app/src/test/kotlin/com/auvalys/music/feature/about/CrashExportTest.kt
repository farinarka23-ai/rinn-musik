package com.auvalys.music.feature.about

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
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
import java.util.TimeZone

/** The admin's export of all crash reports: the text and JSON formatters, the paging loop, the file name and the housekeeping. */
class CrashExportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val utc = TimeZone.getTimeZone("UTC")
    private val jakarta = TimeZone.getTimeZone("Asia/Jakarta")
    private val day = 86_400_000L

    private fun item(
        id: Long,
        lastAt: Long = 1_000L,
        name: String = "5.0.0-beta.48",
        code: Int = 548,
        device: String = "ITEL 23116PN5BC",
        sdk: Int = 35,
        pkg: String = "com.auvalys.music.preview",
        thread: String = "main",
        trace: String = "java.lang.IllegalStateException: boom\n at a.b(C.kt:$id)",
        count: Int = 3,
        firstAt: Long = 500L,
        devices: List<String> = listOf("ITEL 23116PN5BC|35"),
    ) = CrashItem(id, code, name, pkg, sdk, device, thread, trace, count, firstAt, lastAt, devices)

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    // ---------------------------------------------------------------------------------------------- text

    @Test
    fun `the text export has a header and one block per report, newest first`() {
        val text = CrashAdminData.exportText(listOf(item(1, lastAt = 1_000), item(3, lastAt = 3_000), item(2, lastAt = 2_000)), day, utc)
        val blocks = text.split("\n" + CrashAdminData.EXPORT_RULE + "\n")
        assertEquals(4, blocks.size)
        assertEquals("Auvalys crash reports\nExported: 1970-01-02 00:00:00 +0000 (86400000)\nReports: 3\n", blocks[0])
        // newest lastAt first
        assertEquals(listOf("a.b(C.kt:3)", "a.b(C.kt:2)", "a.b(C.kt:1)"), blocks.drop(1).map { b -> Regex("a\\.b\\(C\\.kt:\\d+\\)").find(b)!!.value })
    }

    @Test
    fun `a block reads the way the contract of the export says`() {
        val one = item(7, lastAt = 2 * day, firstAt = day, devices = listOf("ITEL 23116PN5BC|35", "Pixel 8|34"), trace = "java.lang.IndexOutOfBoundsException: index=1\n at a89.b(r8-map-id-aa:55)\nCaused by: x\n at y.z(Z.kt:9)\n\n")
        val text = CrashAdminData.exportText(listOf(one), 0L, jakarta)
        val expected =
            "Auvalys crash reports\nExported: -\nReports: 1\n" +
                "\n" + CrashAdminData.EXPORT_RULE + "\n" +
                "Auvalys 5.0.0-beta.48 (548)\n" +
                "Device: ITEL 23116PN5BC, SDK 35\n" +
                "Package: com.auvalys.music.preview\n" +
                "Thread: main\n" +
                "First: 1970-01-02 07:00:00 +0700 (86400000)\n" +
                "Last: 1970-01-03 07:00:00 +0700 (172800000)\n" +
                "Count: 3\n" +
                "Devices: ITEL 23116PN5BC, SDK 35; Pixel 8, SDK 34\n" +
                "\n" +
                "java.lang.IndexOutOfBoundsException: index=1\n at a89.b(r8-map-id-aa:55)\nCaused by: x\n at y.z(Z.kt:9)\n"
        assertEquals(expected, text)
        // the first line of a block is the line "Salin" writes, so a tool reads the code from either
        assertEquals(CrashAdminData.copyText(one).lineSequence().first(), "Auvalys 5.0.0-beta.48 (548)")
    }

    @Test
    fun `no phones, no reports and a partial list are written plainly`() {
        assertTrue(CrashAdminData.exportText(listOf(item(1, devices = emptyList())), day, utc).contains("\nDevices: -\n"))
        val empty = CrashAdminData.exportText(emptyList(), day, utc)
        assertEquals("Auvalys crash reports\nExported: 1970-01-02 00:00:00 +0000 (86400000)\nReports: 0\n", empty)
        assertTrue(CrashAdminData.exportText(listOf(item(1)), day, utc, partial = true).contains("\nPartial: the list was not read to its end\n"))
        assertFalse(CrashAdminData.exportText(listOf(item(1)), day, utc).contains("Partial"))
    }

    @Test
    fun `many reports stay separate and keep their traces whole`() {
        val many = (1..300).map { item(it.toLong(), lastAt = it * 10L, trace = "java.lang.Error: n$it\n at x.y(Z.kt:$it)\n at \"quoted\" \\ back") }
        val text = CrashAdminData.exportText(many, day, utc)
        val blocks = text.split("\n" + CrashAdminData.EXPORT_RULE + "\n").drop(1)
        assertEquals(300, blocks.size)
        blocks.forEachIndexed { i, b ->
            val n = 300 - i
            assertTrue(b.startsWith("Auvalys 5.0.0-beta.48 (548)\n"))
            assertTrue(b.contains("\n\njava.lang.Error: n$n\n at x.y(Z.kt:$n)\n at \"quoted\" \\ back\n"))
        }
    }

    @Test
    fun `an emoji, Japanese and newlines in a trace are written as they are`() {
        val trace = "java.lang.IllegalStateException: 🎵 曲\n\tat a.b(C.kt:1)"
        val text = CrashAdminData.exportText(listOf(item(1, trace = trace)), day, utc)
        assertTrue(text.contains(trace))
        assertEquals(text, String(text.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    // ---------------------------------------------------------------------------------------------- JSON

    @Test
    fun `the JSON export has the contract's shape, newest first`() {
        val json = CrashAdminData.exportJson(listOf(item(1, lastAt = 1_000), item(2, lastAt = 2_000, devices = listOf("A|1", "B|2"))), 1764505800000L)
        val o = parse(json)
        assertEquals(setOf("exportedAt", "app", "count", "reports"), o.keys)
        assertEquals(1764505800000L, o["exportedAt"]!!.jsonPrimitive.long)
        assertEquals("Auvalys", o["app"]!!.jsonPrimitive.content)
        assertEquals(2, o["count"]!!.jsonPrimitive.int)
        val reports = o["reports"] as JsonArray
        assertEquals(listOf(2, 1), reports.map { (it as JsonObject)["id"]!!.jsonPrimitive.int })
        val first = reports[0] as JsonObject
        assertEquals(setOf("id", "code", "name", "pkg", "sdk", "device", "thread", "count", "firstAt", "lastAt", "devices", "trace"), first.keys)
        assertEquals(548, first["code"]!!.jsonPrimitive.int)
        assertEquals("5.0.0-beta.48", first["name"]!!.jsonPrimitive.content)
        assertEquals("com.auvalys.music.preview", first["pkg"]!!.jsonPrimitive.content)
        assertEquals(35, first["sdk"]!!.jsonPrimitive.int)
        assertEquals("ITEL 23116PN5BC", first["device"]!!.jsonPrimitive.content)
        assertEquals("main", first["thread"]!!.jsonPrimitive.content)
        assertEquals(3, first["count"]!!.jsonPrimitive.int)
        assertEquals(500L, first["firstAt"]!!.jsonPrimitive.long)
        assertEquals(2_000L, first["lastAt"]!!.jsonPrimitive.long)
        assertEquals(listOf("A|1", "B|2"), (first["devices"] as JsonArray).map { it.jsonPrimitive.content })
        // numbers are numbers
        assertFalse((first["id"] as JsonPrimitive).isString)
        assertFalse((first["lastAt"] as JsonPrimitive).isString)
        assertFalse((o["exportedAt"] as JsonPrimitive).isString)
    }

    @Test
    fun `the JSON is pretty printed with 2 spaces`() {
        val json = CrashAdminData.exportJson(listOf(item(7, lastAt = 2_000, firstAt = 1_000, devices = listOf("D|35"), trace = "t")), 5L)
        val expected =
            "{\n" +
                "  \"exportedAt\": 5,\n" +
                "  \"app\": \"Auvalys\",\n" +
                "  \"count\": 1,\n" +
                "  \"reports\": [\n" +
                "    {\n" +
                "      \"id\": 7,\n" +
                "      \"code\": 548,\n" +
                "      \"name\": \"5.0.0-beta.48\",\n" +
                "      \"pkg\": \"com.auvalys.music.preview\",\n" +
                "      \"sdk\": 35,\n" +
                "      \"device\": \"ITEL 23116PN5BC\",\n" +
                "      \"thread\": \"main\",\n" +
                "      \"count\": 3,\n" +
                "      \"firstAt\": 1000,\n" +
                "      \"lastAt\": 2000,\n" +
                "      \"devices\": [\n" +
                "        \"D|35\"\n" +
                "      ],\n" +
                "      \"trace\": \"t\"\n" +
                "    }\n" +
                "  ]\n" +
                "}\n"
        assertEquals(expected, json)
    }

    @Test
    fun `no reports and no phones are empty arrays, and a partial list says so`() {
        val empty = CrashAdminData.exportJson(emptyList(), 5L)
        assertEquals("{\n  \"exportedAt\": 5,\n  \"app\": \"Auvalys\",\n  \"count\": 0,\n  \"reports\": []\n}\n", empty)
        assertEquals(0, (parse(empty)["reports"] as JsonArray).size)
        val noPhones = parse(CrashAdminData.exportJson(listOf(item(1, devices = emptyList())), 5L))
        assertEquals(0, ((noPhones["reports"] as JsonArray)[0] as JsonObject)["devices"].let { it as JsonArray }.size)
        assertTrue(CrashAdminData.exportJson(listOf(item(1)), 5L, partial = true).contains("  \"partial\": true,\n"))
        assertTrue(parse(CrashAdminData.exportJson(listOf(item(1)), 5L, partial = true))["partial"]!!.jsonPrimitive.boolean)
        assertNull(parse(CrashAdminData.exportJson(listOf(item(1)), 5L))["partial"])
    }

    @Test
    fun `quotes, backslashes, newlines, tabs, emoji and control characters survive the JSON round trip`() {
        val traces =
            listOf(
                "java.lang.IllegalStateException: say \"hi\" \\ done\n\tat a.b(C.kt:1)\r\n\tat d.e(F.kt:2)",
                "emoji 🎵😀 and 曲 and ü and    ",
                "controls \u0001\u001F end",
                "path \\\\server\\share\\x \"\" \\\"",
            )
        val items = traces.mapIndexed { i, t -> item(i + 1L, lastAt = 10L - i, trace = t, device = "Dev \"$i\"", thread = "main\\$i") }
        val json = CrashAdminData.exportJson(items, 1L)
        val back = (parse(json)["reports"] as JsonArray).map { it as JsonObject }
        assertEquals(traces, back.map { it["trace"]!!.jsonPrimitive.content })
        assertEquals(listOf("Dev \"0\"", "Dev \"1\"", "Dev \"2\"", "Dev \"3\""), back.map { it["device"]!!.jsonPrimitive.content })
        assertEquals(listOf("main\\0", "main\\1", "main\\2", "main\\3"), back.map { it["thread"]!!.jsonPrimitive.content })
        // valid UTF-8 from end to end
        assertEquals(json, String(json.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    @Test
    fun `a lone surrogate never reaches the file`() {
        val json = CrashAdminData.exportJson(listOf(item(1, trace = "bad \uD83D end \uDE00 ok 😀")), 1L)
        val t = ((parse(json)["reports"] as JsonArray)[0] as JsonObject)["trace"]!!.jsonPrimitive.content
        assertTrue(t.contains("😀"))
        assertTrue(t.contains('�'))
        assertEquals(json, String(json.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    @Test
    fun `many reports make a valid JSON with every trace`() {
        val many = (1..500).map { item(it.toLong(), lastAt = it.toLong(), trace = "t$it \"q\" \\ \n x") }
        val o = parse(CrashAdminData.exportJson(many, 1L))
        assertEquals(500, o["count"]!!.jsonPrimitive.int)
        val reports = (o["reports"] as JsonArray).map { it as JsonObject }
        assertEquals(500, reports.size)
        assertEquals((500 downTo 1).toList(), reports.map { it["id"]!!.jsonPrimitive.int })
        assertEquals("t500 \"q\" \\ \n x", reports[0]["trace"]!!.jsonPrimitive.content)
    }

    // ---------------------------------------------------------------------------------------------- paging

    private class Source(val pages: Map<Long?, CrashPage>, val fail: Set<Long?> = emptySet()) {
        val asked = ArrayList<Long?>()

        suspend fun get(before: Long?): CrashPage {
            asked += before
            if (before in fail) throw IOException("no network")
            return pages[before] ?: CrashPage(emptyList(), null)
        }
    }

    private fun page(ids: List<Long>, next: Long?) = CrashPage(ids.map { item(it) }, next)

    @Test
    fun `the paging loop reads every page until the server says it is done`() = runBlocking {
        val src = Source(mapOf(null to page(listOf(9, 8), 8), 8L to page(listOf(7, 6), 6), 6L to page(listOf(5), null)))
        val progress = ArrayList<Int>()
        val r = CrashExport.fetchAll(src::get, { progress += it }) as CrashFetch.Done
        assertEquals(listOf(9L, 8L, 7L, 6L, 5L), r.items.map { it.id })
        assertFalse(r.partial)
        assertEquals(listOf<Long?>(null, 8L, 6L), src.asked)
        assertEquals(listOf(2, 4, 5), progress)
    }

    @Test
    fun `an empty list is done at once`() = runBlocking {
        val src = Source(mapOf(null to page(emptyList(), null)))
        val r = CrashExport.fetchAll(src::get) as CrashFetch.Done
        assertTrue(r.items.isEmpty())
        assertFalse(r.partial)
        assertEquals(1, src.asked.size)
    }

    @Test
    fun `a repeated cursor stops the loop with what it has`() = runBlocking {
        val src = Source(mapOf(null to page(listOf(9, 8), 8), 8L to page(listOf(7, 6), 8)))
        val r = CrashExport.fetchAll(src::get) as CrashFetch.Done
        assertEquals(listOf(9L, 8L, 7L, 6L), r.items.map { it.id })
        assertTrue(r.partial)
        assertEquals(listOf<Long?>(null, 8L), src.asked)
    }

    @Test
    fun `a cursor that does not move stops the loop`() = runBlocking {
        // the first page already points at itself
        val src = Source(mapOf(null to page(listOf(9), 5), 5L to page(listOf(4), 5)))
        val r = CrashExport.fetchAll(src::get) as CrashFetch.Done
        assertTrue(r.partial)
        assertEquals(2, src.asked.size)
    }

    @Test
    fun `a page with nothing new stops the loop even when the cursor moves`() = runBlocking {
        val src = Source(mapOf(null to page(listOf(9, 8), 8), 8L to page(listOf(9, 8), 4), 4L to page(listOf(1), null)))
        val r = CrashExport.fetchAll(src::get) as CrashFetch.Done
        assertEquals(listOf(9L, 8L), r.items.map { it.id })
        assertTrue(r.partial)
        assertEquals(2, src.asked.size)
    }

    @Test
    fun `the page cap stops a list that never ends`() = runBlocking {
        var calls = 0
        val endless: suspend (Long?) -> CrashPage = { before ->
            calls++
            val n = (before ?: 10_000L)
            CrashPage(listOf(item(n - 1), item(n - 2)), n - 2)
        }
        val r = CrashExport.fetchAll(endless) as CrashFetch.Done
        assertEquals(30, calls)
        assertEquals(60, r.items.size)
        assertTrue(r.partial)
        calls = 0
        val short = CrashExport.fetchAll(endless, maxPages = 3) as CrashFetch.Done
        assertEquals(3, calls)
        assertEquals(6, short.items.size)
        assertTrue(short.partial)
    }

    @Test
    fun `exactly the last allowed page that ends the list is not partial`() = runBlocking {
        var calls = 0
        val three: suspend (Long?) -> CrashPage = { before ->
            calls++
            when (before) {
                null -> page(listOf(9), 8)
                8L -> page(listOf(8), 7)
                else -> page(listOf(7), null)
            }
        }
        val r = CrashExport.fetchAll(three, maxPages = 3) as CrashFetch.Done
        assertEquals(3, calls)
        assertFalse(r.partial)
        assertEquals(3, r.items.size)
    }

    @Test
    fun `an error in the middle fails the export and says how far it got`() = runBlocking {
        val src = Source(mapOf(null to page(listOf(9, 8), 8), 8L to page(listOf(7), null)), fail = setOf(8L))
        val r = CrashExport.fetchAll(src::get)
        assertTrue(r is CrashFetch.Failed)
        r as CrashFetch.Failed
        assertTrue(r.cause is IOException)
        assertEquals(2, r.fetched)
        val first = Source(emptyMap(), fail = setOf(null))
        assertEquals(0, (CrashExport.fetchAll(first::get) as CrashFetch.Failed).fetched)
    }

    @Test
    fun `a cancellation is passed on, not turned into a failure`() = runBlocking {
        val cancelled: suspend (Long?) -> CrashPage = { throw CancellationException("screen closed") }
        try {
            CrashExport.fetchAll(cancelled)
            fail("the cancellation was swallowed")
        } catch (e: CancellationException) {
            assertEquals("screen closed", e.message)
        }
    }

    // ---------------------------------------------------------------------------------------------- the file

    @Test
    fun `the file name carries the time in the phone's zone and the kind`() {
        val now = day + 3_723_000L
        assertEquals("auvalys-crash-reports-19700102_010203.txt", CrashExport.fileName(now, json = false, zone = utc))
        assertEquals("auvalys-crash-reports-19700102_010203.json", CrashExport.fileName(now, json = true, zone = utc))
        assertEquals("auvalys-crash-reports-19700102_080203.txt", CrashExport.fileName(now, json = false, zone = jakarta))
        assertTrue(CrashExport.isExportName(CrashExport.fileName(now, json = true, zone = utc)))
    }

    @Test
    fun `only exports older than a day are stale, and nothing else is ever touched`() {
        val now = 10 * day
        val name = "auvalys-crash-reports-19700102_010203.txt"
        assertTrue(CrashExport.isStale(name, now - day - 1, now))
        assertFalse(CrashExport.isStale(name, now - day, now))
        assertFalse(CrashExport.isStale(name, now - day / 2, now))
        assertTrue(CrashExport.isStale("auvalys-crash-reports-x.json", 0, now))
        for (other in listOf("auvalys_crash_20261130_010203.txt", "other.txt", "auvalys-crash-reports-x.pdf", "auvalys-crash-reports", "cover.png")) {
            assertFalse(other, CrashExport.isStale(other, 0, now))
        }
    }

    @Test
    fun `writing an export deletes the old exports of the folder and keeps the other files`() {
        val dir = tmp.newFolder("shared")
        val now = 10 * day
        val old = File(dir, "auvalys-crash-reports-19700101_000000.txt").apply { writeText("old"); setLastModified(now - 2 * day) }
        val oldJson = File(dir, "auvalys-crash-reports-19700101_000001.json").apply { writeText("{}"); setLastModified(now - day - 5_000) }
        val fresh = File(dir, "auvalys-crash-reports-19700109_000000.txt").apply { writeText("fresh"); setLastModified(now - day / 2) }
        val crashShare = File(dir, "auvalys_crash_20261101_000000.txt").apply { writeText("share"); setLastModified(now - 5 * day) }
        val file = CrashExport.write(dir, "auvalys-crash-reports-19700111_000000.txt", sequenceOf("a", "🎵", "c\n"), now)
        assertEquals("a🎵c\n", file.readText(Charsets.UTF_8))
        assertEquals(dir.canonicalPath, file.parentFile!!.canonicalPath)
        assertFalse(old.exists())
        assertFalse(oldJson.exists())
        assertTrue(fresh.exists())
        assertTrue(crashShare.exists())
        assertEquals(1, CrashExport.cleanup(dir, now + 2 * day))
    }

    @Test
    fun `the folder is made when it is missing, and the export is whole UTF-8`() {
        val dir = File(tmp.root, "cache/shared")
        val items = listOf(item(1, trace = "🎵 曲"), item(2, lastAt = 5L))
        val file = CrashExport.write(dir, CrashExport.fileName(1L, json = true, zone = utc), CrashAdminData.exportJsonParts(items, 1L), 1L)
        assertNotNull(file)
        val text = file.readText(Charsets.UTF_8)
        assertEquals(CrashAdminData.exportJson(items, 1L), text)
        assertTrue(text.contains("🎵"))
    }

    // ---------------------------------------------------------------------------------------------- a sample for the retrace tool

    /** Writes a small export of the real beta 48 trace (and of a build with no mapping) where the retrace tool test finds it. */
    @Test
    fun `a sample export for the retrace tool is written`() {
        val real = javaClass.getResourceAsStream("/crash48.txt")!!.use { String(it.readBytes(), Charsets.UTF_8) }
        val items =
            listOf(
                item(3, lastAt = 3 * day, code = 548, name = "5.0.0-beta.48", trace = real),
                item(2, lastAt = 2 * day, code = 599, name = "5.0.0-beta.99", trace = "java.lang.IllegalStateException: boom\n at a1.b(r8-map-id-0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef:12)"),
                item(1, lastAt = day, code = 548, name = "5.0.0-beta.48", trace = real, device = "Pixel 8", sdk = 34, devices = listOf("Pixel 8|34")),
            )
        val dir = File(System.getProperty("java.io.tmpdir"), "auvalys-crash-export-sample").apply { mkdirs() }
        File(dir, "export.txt").writeText(CrashAdminData.exportText(items, 4 * day, utc), Charsets.UTF_8)
        File(dir, "export.json").writeText(CrashAdminData.exportJson(items, 4 * day), Charsets.UTF_8)
        assertTrue(File(dir, "export.txt").length() > 2_000)
    }
}
