package com.auvalys.music.feature.about

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The JSON of `POST /v1/crash` against the contract (docs/spec/UPDATE-CRASH.md 1.2), and the cut of the trace. */
class CrashReportTest {
    private val mapId = "r8-map-id-464659489d35b83c0beff59d6423483b73075d6b4c43a7a0f80c8f555c09cdaa"
    private val frames = (1..40).joinToString("\n") { " at a$it.b($mapId:$it)" }
    private val trace = "java.lang.IndexOutOfBoundsException: index=831086458 out of bounds (limit=5186052, nb=4)\n$frames"

    private fun fields(trace: String = this.trace, thread: String = "main", code: Long = 548L, name: String = "5.0.0-beta.48", device: String = "ITEL 23116PN5BC", sdk: Int = 35) =
        CrashFields(code, name, "com.auvalys.music.preview", device, sdk, thread, 1764495234000L, trace)

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    @Test
    fun `the JSON has exactly the fields of the contract with their types`() {
        val o = parse(CrashReport.json(fields()))
        assertEquals(setOf("v", "code", "name", "pkg", "device", "sdk", "thread", "at", "trace"), o.keys)
        assertEquals(1, o["v"]!!.jsonPrimitive.int)
        assertEquals(548L, o["code"]!!.jsonPrimitive.long)
        assertEquals("5.0.0-beta.48", o["name"]!!.jsonPrimitive.content)
        assertEquals("com.auvalys.music.preview", o["pkg"]!!.jsonPrimitive.content)
        assertEquals("ITEL 23116PN5BC", o["device"]!!.jsonPrimitive.content)
        assertEquals(35, o["sdk"]!!.jsonPrimitive.int)
        assertEquals("main", o["thread"]!!.jsonPrimitive.content)
        assertEquals(1764495234000L, o["at"]!!.jsonPrimitive.long)
        // numbers are numbers, strings are strings
        assertFalse((o["code"] as JsonPrimitive).isString)
        assertFalse((o["sdk"] as JsonPrimitive).isString)
        assertFalse((o["at"] as JsonPrimitive).isString)
        assertTrue((o["trace"] as JsonPrimitive).isString)
        // the trace keeps its build ids (the retrace tool needs them) and its newlines
        val t = o["trace"]!!.jsonPrimitive.content
        assertTrue(t.startsWith("java.lang.IndexOutOfBoundsException: index=831086458"))
        assertTrue(t.contains(mapId))
        assertTrue(t.contains("\n at a1.b("))
    }

    @Test
    fun `every field is inside the limit of the server`() {
        val long = "x".repeat(500)
        val o = parse(CrashReport.json(CrashFields(0L, long, long, long, 1000, long, -5L, "trace")))
        assertTrue(o["name"]!!.jsonPrimitive.content.length <= 40)
        assertTrue(o["pkg"]!!.jsonPrimitive.content.length <= 80)
        assertTrue(o["device"]!!.jsonPrimitive.content.length <= 80)
        assertTrue(o["thread"]!!.jsonPrimitive.content.length <= 80)
        assertEquals(1L, o["code"]!!.jsonPrimitive.long)
        assertEquals(99, o["sdk"]!!.jsonPrimitive.int)
        assertEquals(0L, o["at"]!!.jsonPrimitive.long)
        val big = parse(CrashReport.json(fields(code = 99_999_999L, sdk = 0)))
        assertEquals(10_000_000L, big["code"]!!.jsonPrimitive.long)
        assertEquals(1, big["sdk"]!!.jsonPrimitive.int)
    }

    @Test
    fun `empty fields become a value the server accepts`() {
        val o = parse(CrashReport.json(CrashFields(548L, "", "", "", 35, "", 1L, "")))
        assertEquals("unknown", o["name"]!!.jsonPrimitive.content)
        assertEquals("unknown", o["pkg"]!!.jsonPrimitive.content)
        assertEquals("unknown", o["device"]!!.jsonPrimitive.content)
        assertEquals("unknown", o["thread"]!!.jsonPrimitive.content)
        assertTrue(o["trace"]!!.jsonPrimitive.content.isNotEmpty())
    }

    @Test
    fun `the thread name of an OkHttp call loses its path and query like the Thread line of the text report`() {
        val o = parse(CrashReport.json(fields(thread = "OkHttp https://srv.auvalys.id/v1/live?ticket=Zm9vYmFyYmF6")))
        assertEquals("OkHttp https://srv.auvalys.id", o["thread"]!!.jsonPrimitive.content)
        val o2 = parse(CrashReport.json(fields(thread = "OkHttp https://srv.auvalys.id/...")))
        assertEquals("OkHttp https://srv.auvalys.id", o2["thread"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the trace is scrubbed before it is stored`() {
        val dirty = "java.io.IOException: GET https://lrclib.net/api/get?artist_name=Dewa failed\nCaused by: x: Authorization: Bearer abc.def.ghi\n at a.b(c.kt:1)"
        val t = parse(CrashReport.json(fields(trace = dirty)))["trace"]!!.jsonPrimitive.content
        assertFalse(t.contains("artist_name"))
        assertFalse(t.contains("abc.def.ghi"))
        // the scrubber leaves "https://lrclib.net/api/get?[removed]"; the message minimiser then drops the whole message (SEC-03)
        assertTrue(t.startsWith("java.io.IOException: [text removed]\nCaused by: x: [text removed]\n at a.b(c.kt:1)"))
        assertTrue(CrashScrub.scrub(dirty).contains("https://lrclib.net/api/get?[removed]"))
    }

    @Test
    fun `no song file name or content URI reaches the JSON, the frames and the build id do`() {
        val dirty =
            "java.io.FileNotFoundException: /storage/emulated/0/Music/Dewa 19 - Separuh Aku.mp3 (No such file or directory)\n$frames\n" +
                "Caused by: androidx.media3.datasource.DataSourceException: DataSpec[GET content://media/external/audio/media/1234 0 -1 null 0]"
        val t = parse(CrashReport.json(fields(trace = dirty)))["trace"]!!.jsonPrimitive.content
        assertTrue(t.startsWith("java.io.FileNotFoundException: <path>.mp3 (No such file or directory)\n at a1.b("))
        assertTrue(t.contains("DataSpec[GET content://<uri> 0 -1 null 0]"))
        for (s in listOf("Dewa", "Aku", "Separuh", "storage", "1234", "external")) assertFalse(s, t.contains(s))
        assertTrue(t.contains(mapId))
        assertTrue(t.contains("\n at a40.b($mapId:40)"))
    }

    @Test
    fun `quotes backslashes tabs and control characters survive the round trip`() {
        val odd = "java.lang.IllegalStateException: say \"hi\" \\ done\n\tat a.b(C.kt:1)\u0001\u001f\r\n\tat d.e(F.kt:2)"
        // the JSON writing alone: the message minimiser would take this text out (SEC-03), so it is switched off here
        val t = parse(CrashReport.jsonOf(fields(trace = odd), minimise = false))["trace"]!!.jsonPrimitive.content
        assertEquals(odd, t)
    }

    @Test
    fun `a lone surrogate never makes invalid UTF-8`() {
        val trace = "boom \uD83D end \uDE00 and ok 😀"
        val json = CrashReport.jsonOf(fields(trace = trace), minimise = false)
        val decoded = String(json.toByteArray(Charsets.UTF_8), Charsets.UTF_8)
        assertEquals(json, decoded)
        val t = parse(json)["trace"]!!.jsonPrimitive.content
        assertTrue(t.contains("😀"))
        assertTrue(t.contains('�'))
    }

    // ---------------------------------------------------------------------------------------------- the cut

    @Test
    fun `a trace that fits is not touched`() {
        assertEquals(trace, CrashReport.cutTrace(trace))
    }

    @Test
    fun `a long trace is cut to 24000 bytes keeping the top and the bottom`() {
        val lines = (1..3_000).joinToString("\n") { " at com.auvalys.music.feature.live.LiveRoom\$start\$$it.invokeSuspend(LiveRoom.kt:$it)" }
        val big = "java.lang.StackOverflowError: stack size 8MB\n$lines\nCaused by: java.lang.IllegalStateException: root cause\n at z.y(Z.kt:9)"
        val cut = CrashReport.cutTrace(big)
        assertTrue("${bytes(cut)} bytes", bytes(cut) <= CrashReport.MAX_TRACE_BYTES)
        assertTrue(bytes(cut) > 20_000)
        assertTrue(cut.startsWith("java.lang.StackOverflowError: stack size 8MB\n at com.auvalys.music.feature.live.LiveRoom\$start\$1."))
        assertTrue(cut.contains("[cut]"))
        assertTrue(cut.endsWith("Caused by: java.lang.IllegalStateException: root cause\n at z.y(Z.kt:9)"))
        // the first eight frames (the server's fingerprint) are all there
        for (i in 1..8) assertTrue(cut.contains("LiveRoom\$start\$$i.invokeSuspend"))
    }

    @Test
    fun `the cut never splits a character`() {
        val line = "😀漢字ü".repeat(30)
        val big = (1..400).joinToString("\n") { "at $it $line" }
        val cut = CrashReport.cutTrace(big)
        assertTrue(bytes(cut) <= CrashReport.MAX_TRACE_BYTES)
        assertFalse(cut.contains('�'))
        val round = String(cut.toByteArray(Charsets.UTF_8), Charsets.UTF_8)
        assertEquals(cut, round)
    }

    @Test
    fun `one huge line is cut too`() {
        val huge = "java.lang.OutOfMemoryError: " + "y".repeat(200_000)
        val cut = CrashReport.cutTrace(huge)
        assertTrue(bytes(cut) <= CrashReport.MAX_TRACE_BYTES)
        assertTrue(cut.startsWith("java.lang.OutOfMemoryError: yyy"))
        // and through json() with the scrubber in between
        val o = parse(CrashReport.json(fields(trace = huge)))
        assertTrue(bytes(o["trace"]!!.jsonPrimitive.content) <= CrashReport.MAX_TRACE_BYTES)
    }

    @Test
    fun `utf8Size agrees with the real encoding`() {
        for (s in listOf("", "abc", "ü", "漢字", "😀", "mixed é 中 😀 end")) {
            assertEquals(s, s.toByteArray(Charsets.UTF_8).size, CrashReport.utf8Size(s))
        }
        // a lone surrogate is counted as what the JSON writer puts in its place (U+FFFD, 3 bytes)
        assertEquals(1 + 3 + 1, CrashReport.utf8Size("a\uD83Db"))
        assertEquals(3 + 2, CrashReport.utf8Size("\uDE00xy"))
    }

    @Test
    fun `the whole body stays under 32 KB even when the trace is full of quotes`() {
        val quotes = "\"".repeat(60_000)
        val json = CrashReport.json(fields(trace = "java.lang.Error: $quotes"))
        assertTrue("${bytes(json)} bytes", bytes(json) <= CrashReport.MAX_BODY_BYTES)
        val t = parse(json)["trace"]!!.jsonPrimitive.content
        assertTrue(t.isNotEmpty())
        assertTrue(bytes(t) <= CrashReport.MAX_TRACE_BYTES)
        assertTrue(t.startsWith("java.lang.Error: \"\"\""))
    }

    @Test
    fun `a normal report is small`() {
        val json = CrashReport.json(fields())
        assertTrue(bytes(json) < 8_000)
    }
}
