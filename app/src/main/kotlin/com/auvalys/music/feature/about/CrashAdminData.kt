package com.auvalys.music.feature.about

import com.auvalys.music.core.seal.Sealed
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One crash of the admin list (docs/spec/UPDATE-CRASH.md 1.3): the same fingerprint seen [count] times. */
class CrashItem(
    val id: Long,
    val code: Int,
    val name: String,
    val pkg: String,
    val sdk: Int,
    val device: String,
    val thread: String,
    val trace: String,
    val count: Int,
    val firstAt: Long,
    val lastAt: Long,
    /** `"<device>|<sdk>"` of every phone that had it (at most 20). */
    val devices: List<String>,
) {
    /** The exception line: the first line of the trace. */
    val headline: String get() = trace.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
}

/** One page of the list: [next] is the id to pass as `before` for the following page, null at the end. */
class CrashPage(val items: List<CrashItem>, val next: Long?)

/** The admin screen's pure parts: the request path, the answer parsing, the paging merge and the copy text. */
object CrashAdminData {
    private val json = Json { ignoreUnknownKeys = true }

    /** The page size of `GET /v1/admin/crashes`. */
    const val PAGE = 50

    /** `GET` path of a page; [before] = the `next` of the page before. The route is a sealed string: null when the vault is closed. */
    fun listPath(before: Long?, limit: Int = PAGE): String? =
        Sealed.adminCrashesRoute()?.let { it + "?limit=${limit.coerceIn(1, 200)}" + (before?.let { b -> "&before=$b" } ?: "") }

    /** `DELETE` path of one report; null when the vault is closed. */
    fun deletePath(id: Long): String? = Sealed.adminCrashesRoute()?.let { "$it/$id" }

    /** The page in an answer body, or null when it is not the contract's shape. Items without an id are skipped. */
    fun parse(body: String): CrashPage? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val array = root["items"] as? JsonArray ?: return null
        val items = array.mapNotNull { (it as? JsonObject)?.let(::item) }
        val next = (root["next"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        return CrashPage(items, next)
    }

    private fun item(o: JsonObject): CrashItem? {
        fun text(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

        fun number(key: String) = (o[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: 0L
        val id = (o["id"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
        val devices = (o["devices"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return CrashItem(
            id = id,
            code = number("code").toInt(),
            name = text("name"),
            pkg = text("pkg"),
            sdk = number("sdk").toInt(),
            device = text("device"),
            thread = text("thread"),
            trace = text("trace"),
            count = number("count").toInt().coerceAtLeast(1),
            firstAt = number("firstAt"),
            lastAt = number("lastAt"),
            devices = devices,
        )
    }

    /** [more] added below [old]; a report that is already there keeps its place (the newest first order is the server's). */
    fun merge(old: List<CrashItem>, more: CrashPage): List<CrashItem> {
        val seen = old.mapTo(HashSet()) { it.id }
        return old + more.items.filter { seen.add(it.id) }
    }

    /**
     * What "Salin" copies: the version on the first line (`Auvalys <name> (<code>)`, which `tools/retrace-crash.ps1`
     * reads to find the mapping), then the full trace.
     */
    fun copyText(item: CrashItem): String = headerLine(item) + "\n" + item.trace

    /** `Auvalys <name> (<code>)`: the first line of "Salin" and of every block of the text export (tools read the code from it). */
    fun headerLine(item: CrashItem): String = "Auvalys ${item.name} (${item.code})"

    // ---------------------------------------------------------------------------------------------- export

    /** The line between two reports of the text export. */
    const val EXPORT_RULE = "========================================================================"

    /** Newest `lastAt` first (the server's order), the higher id first when two are equal. */
    fun newestFirst(items: List<CrashItem>): List<CrashItem> = items.sortedWith(compareByDescending<CrashItem> { it.lastAt }.thenByDescending { it.id })

    /** `2026-11-30 19:30:00 +0700 (1764505800000)`: a readable local date-time and the epoch. */
    fun timeText(ms: Long, zone: TimeZone): String {
        if (ms <= 0) return "-"
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).apply { timeZone = zone }
        return format.format(Date(ms)) + " ($ms)"
    }

    /**
     * The text export in pieces (the file is written piece by piece): a header (title, export time, count), then one
     * block per report, newest first, each after [EXPORT_RULE]: `Auvalys <name> (<code>)`, device and SDK, package,
     * thread, first and last time, count, the phones, a blank line and the trace. [partial] = the list was not read to
     * its end (a safeguard stopped it).
     */
    fun exportTextParts(items: List<CrashItem>, exportedAt: Long, zone: TimeZone = TimeZone.getDefault(), partial: Boolean = false): Sequence<String> =
        sequence {
            yield(
                buildString {
                    append("Auvalys crash reports\n")
                    append("Exported: ").append(timeText(exportedAt, zone)).append('\n')
                    append("Reports: ").append(items.size).append('\n')
                    if (partial) append("Partial: the list was not read to its end\n")
                },
            )
            for (item in newestFirst(items)) {
                yield(
                    buildString {
                        append('\n').append(EXPORT_RULE).append('\n')
                        append(headerLine(item)).append('\n')
                        append("Device: ").append(item.device).append(", SDK ").append(item.sdk).append('\n')
                        append("Package: ").append(item.pkg).append('\n')
                        append("Thread: ").append(item.thread).append('\n')
                        append("First: ").append(timeText(item.firstAt, zone)).append('\n')
                        append("Last: ").append(timeText(item.lastAt, zone)).append('\n')
                        append("Count: ").append(item.count).append('\n')
                        append("Devices: ").append(item.devices.joinToString("; ") { deviceLine(it) }.ifEmpty { "-" }).append('\n')
                        append('\n')
                        append(item.trace.trimEnd()).append('\n')
                    },
                )
            }
        }

    /** [exportTextParts] as one text. */
    fun exportText(items: List<CrashItem>, exportedAt: Long, zone: TimeZone = TimeZone.getDefault(), partial: Boolean = false): String =
        exportTextParts(items, exportedAt, zone, partial).joinToString("")

    /**
     * The JSON export in pieces, pretty printed with 2 spaces:
     * `{"exportedAt":<ms>,"app":"Auvalys","count":N,"reports":[{"id","code","name","pkg","sdk","device","thread","count",
     * "firstAt","lastAt","devices":[...],"trace"}]}` (plus `"partial":true` when the list was not read to its end). Strings
     * are written by [CrashReport.quote]: quotes, backslashes and control characters escaped, a lone surrogate replaced,
     * so the file is valid UTF-8.
     */
    fun exportJsonParts(items: List<CrashItem>, exportedAt: Long, partial: Boolean = false): Sequence<String> =
        sequence {
            yield(
                buildString {
                    append("{\n")
                    append("  \"exportedAt\": ").append(exportedAt.coerceAtLeast(0L)).append(",\n")
                    append("  \"app\": \"Auvalys\",\n")
                    append("  \"count\": ").append(items.size).append(",\n")
                    if (partial) append("  \"partial\": true,\n")
                    append(if (items.isEmpty()) "  \"reports\": []\n" else "  \"reports\": [\n")
                },
            )
            val sorted = newestFirst(items)
            sorted.forEachIndexed { i, item ->
                yield(
                    buildString {
                        append("    {\n")
                        append("      \"id\": ").append(item.id).append(",\n")
                        append("      \"code\": ").append(item.code).append(",\n")
                        append("      \"name\": ").append(CrashReport.quote(item.name)).append(",\n")
                        append("      \"pkg\": ").append(CrashReport.quote(item.pkg)).append(",\n")
                        append("      \"sdk\": ").append(item.sdk).append(",\n")
                        append("      \"device\": ").append(CrashReport.quote(item.device)).append(",\n")
                        append("      \"thread\": ").append(CrashReport.quote(item.thread)).append(",\n")
                        append("      \"count\": ").append(item.count).append(",\n")
                        append("      \"firstAt\": ").append(item.firstAt).append(",\n")
                        append("      \"lastAt\": ").append(item.lastAt).append(",\n")
                        if (item.devices.isEmpty()) {
                            append("      \"devices\": [],\n")
                        } else {
                            append("      \"devices\": [\n")
                            append(item.devices.joinToString(",\n") { "        " + CrashReport.quote(it) })
                            append("\n      ],\n")
                        }
                        append("      \"trace\": ").append(CrashReport.quote(item.trace)).append('\n')
                        append(if (i == sorted.lastIndex) "    }\n" else "    },\n")
                    },
                )
            }
            yield(if (items.isEmpty()) "}\n" else "  ]\n}\n")
        }

    /** [exportJsonParts] as one text. */
    fun exportJson(items: List<CrashItem>, exportedAt: Long, partial: Boolean = false): String = exportJsonParts(items, exportedAt, partial).joinToString("")

    /** [text] with every line cut into pieces of at most [width] characters (a text node cannot be wider than the screen can scroll). */
    fun wrapLines(text: String, width: Int = 300): String {
        if (text.length <= width) return text
        return text.lineSequence().joinToString("\n") { line ->
            if (line.length <= width) line else line.chunked(width).joinToString("\n")
        }
    }

    /** `"<device>, SDK <n>"` of a `"<device>|<sdk>"` entry of [CrashItem.devices]. */
    fun deviceLine(entry: String): String {
        val i = entry.lastIndexOf('|')
        return if (i < 0) entry else entry.substring(0, i) + ", SDK " + entry.substring(i + 1)
    }
}
