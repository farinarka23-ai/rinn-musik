package com.auvalys.music.feature.backup

/*
 * Reading playlist files (CSV and M3U) into rows of title, artists and an optional YouTube video id. Plain Kotlin, no
 * Android, so it can be tested on its own.
 */

/** One song of an imported file. */
internal data class ImportRow(val title: String, val artists: List<String>, val videoId: String?)

internal object VideoIds {
    private val bare = Regex("^[A-Za-z0-9_-]{11}$")
    private val inLink =
        listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("/shorts/([A-Za-z0-9_-]{11})"),
            Regex("/embed/([A-Za-z0-9_-]{11})"),
            Regex("/live/([A-Za-z0-9_-]{11})"),
        )

    /** A bare 11-character id, or the id inside a YouTube link. */
    fun extract(cell: String?): String? {
        val s = cell?.trim()?.trim('"')?.trim() ?: return null
        if (s.isEmpty()) return null
        if (bare.matches(s)) return s
        return fromLink(s)
    }

    /** The id inside a YouTube link only (file paths and other links give null). */
    fun fromLink(s: String): String? {
        if (!s.contains("youtu", ignoreCase = true)) return null
        for (r in inLink) r.find(s)?.let { return it.groupValues[1] }
        return null
    }
}

/** A CSV file as rows of cells. */
internal class CsvTable(val rows: List<List<String>>) {
    val columns: Int = rows.maxOfOrNull { it.size } ?: 0

    fun cell(row: Int, col: Int): String = rows.getOrNull(row)?.getOrNull(col).orEmpty()
}

internal object Csv {
    /**
     * Simple CSV: double quotes switch "inside quotes" on and off (two quotes inside quotes are one literal quote),
     * commas split fields, spaces and quotes around a field are trimmed. Files without a comma in the first line but
     * with semicolons or tabs use that character instead.
     */
    fun parse(text: String): CsvTable {
        val lines = text.removePrefix("﻿").split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return CsvTable(emptyList())
        val first = lines.first()
        val delimiter =
            when {
                first.contains(',') -> ','
                first.contains(';') -> ';'
                first.contains('\t') -> '\t'
                else -> ','
            }
        return CsvTable(lines.map { splitLine(it, delimiter) })
    }

    fun splitLine(line: String, delimiter: Char = ','): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> {
                    cur.append('"')
                    i++
                }
                c == '"' -> quoted = !quoted
                c == delimiter && !quoted -> {
                    out += cur.toString().trim().trim('"').trim()
                    cur.setLength(0)
                }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString().trim().trim('"').trim()
        return out
    }
}

/** Which column holds what. [url] = null when there is no YouTube column. */
internal data class CsvMapping(val artist: Int, val title: Int, val url: Int?, val header: Boolean)

internal object CsvDetect {
    private val titleWords = listOf("title", "judul", "track", "song", "lagu")
    private val artistWords = listOf("artist", "artis", "penyanyi", "performer")
    private val urlWords = listOf("video id", "videoid", "youtube id", "youtube video id", "youtube url", "url", "link", "tautan")

    private fun norm(s: String) = s.lowercase().replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ").trim()

    fun detect(table: CsvTable): CsvMapping {
        val cols = table.columns
        if (cols == 0) return CsvMapping(0, 0, null, false)
        val header = table.rows.first().map(::norm)
        val taken = HashSet<Int>()

        fun exact(words: List<String>): Int? = header.indices.firstOrNull { it !in taken && header[it] in words }?.also { taken += it }

        fun contains(words: List<String>, skipIdLike: Boolean): Int? =
            header.indices.firstOrNull { i ->
                val h = header[i]
                i !in taken && words.any { h.contains(it) } && !(skipIdLike && (h.contains("uri") || h.endsWith(" id") || h.contains("url")))
            }?.also { taken += it }

        var url = exact(urlWords)
        var title = exact(titleWords)
        var artist = exact(artistWords)
        if (url == null) url = contains(urlWords, skipIdLike = false)
        if (title == null) title = contains(titleWords, skipIdLike = true)
        if (artist == null) artist = contains(artistWords, skipIdLike = true)
        val byHeader = url != null || title != null || artist != null

        if (url == null) {
            // a column where at least 80 % of the cells are video ids or YouTube links
            val data = if (table.rows.size > 1) table.rows.drop(1) else table.rows
            url =
                (0 until cols).firstOrNull { c ->
                    c != title && c != artist && data.isNotEmpty() && data.count { VideoIds.extract(it.getOrNull(c)) != null } >= data.size * 0.8
                }
        }
        val t = title ?: if (cols > 1) (if (artist == 1) 0 else 1) else 0
        val a = artist ?: (if (t != 0) 0 else (if (cols > 1) 1 else 0))
        val headerOn = byHeader || table.rows.first().size > 1
        return CsvMapping(artist = a, title = t, url = url, header = headerOn)
    }
}

internal object PlayCounts {
    private val word = Regex("\\b(pemutaran|views?|plays?|diputar|ditonton|penayangan|tayangan)\\b", RegexOption.IGNORE_CASE)
    private val digit = Regex("[0-9]")

    /** "462 jt pemutaran", "1.2M views", "300 plays", "kali diputar", "ditonton" and the like. */
    fun isPlayCount(s: String): Boolean {
        val l = s.lowercase()
        if (l.contains("kali diputar") || l.contains("ditonton")) return true
        return digit.containsMatchIn(l) && word.containsMatchIn(l)
    }
}

/**
 * The spreadsheet formula guard of the CSV export (security audit SEC-17). A cell that starts with `=`, `+`, `-`, `@`, a
 * tab or a carriage return is run as a formula by Excel and the like: a YouTube track titled `=HYPERLINK(...)` would
 * become one in the exported file. The export puts an apostrophe in front of such a cell ([guard]) and the import takes
 * it off again ([unguard]), so a title that really starts with `-` comes back exactly. A cell that already starts with
 * apostrophes before such a character gets one more, so the apostrophe the import removes is always the one the export
 * added.
 */
internal object CsvGuard {
    private fun trigger(c: Char): Boolean = c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r'

    /** True for text that is, or after the apostrophes at its start would be, the start of a formula. */
    private fun risky(s: String): Boolean {
        var i = 0
        while (i < s.length && s[i] == '\'') i++
        return i < s.length && trigger(s[i])
    }

    /** [cell] ready for a spreadsheet: an apostrophe in front when it could be read as a formula. */
    fun guard(cell: String): String = if (risky(cell)) "'$cell" else cell

    /** The cell the export wrote [guard]ed, as it was before. */
    fun unguard(cell: String): String = if (cell.startsWith("'") && risky(cell.substring(1))) cell.substring(1) else cell
}

internal object CsvRows {
    fun artistsOf(cell: String): List<String> {
        val parts = if (cell.contains(';')) cell.split(';') else cell.split(',')
        return parts.map { it.trim() }.filter { it.isNotEmpty() && !PlayCounts.isPlayCount(it) }
    }

    /** Rows that have a title and either an artist or a video id. */
    fun convert(table: CsvTable, m: CsvMapping, onRow: (Int, ImportRow) -> Unit = { _, _ -> }): List<ImportRow> {
        val out = ArrayList<ImportRow>()
        val start = if (m.header) 1 else 0
        for (r in start until table.rows.size) {
            // a cell the export guarded against formulas (SEC-17) is given back as it was
            val title = CsvGuard.unguard(table.cell(r, m.title)).trim()
            if (title.isEmpty()) continue
            val artists = if (m.artist == m.title) emptyList() else artistsOf(CsvGuard.unguard(table.cell(r, m.artist)))
            val id = m.url?.let { VideoIds.extract(table.cell(r, it)) }
            if (artists.isEmpty() && id == null) continue
            val row = ImportRow(title, artists, id)
            out += row
            onRow(r, row)
        }
        return out
    }
}

internal object M3u {
    /** Null when the text is not an M3U playlist (it must start with "#EXTM3U"). */
    fun parse(text: String): List<ImportRow>? {
        val lines = text.removePrefix("﻿").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || !lines.first().startsWith("#EXTM3U", ignoreCase = true)) return null
        val out = ArrayList<ImportRow>()
        var title: String? = null
        var artists: List<String> = emptyList()
        var id: String? = null

        fun flush() {
            val t = title.orEmpty()
            if (t.isNotBlank() || id != null) out += ImportRow(t, artists, id)
            title = null
            artists = emptyList()
            id = null
        }

        for (line in lines.drop(1)) {
            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    if (title != null || id != null) flush()
                    val info = line.substringAfter(',', "").trim()
                    val split = info.indexOf(" - ")
                    if (split >= 0) {
                        artists = info.substring(0, split).split(';').map { it.trim() }.filter { it.isNotEmpty() }
                        title = info.substring(split + 3).trim()
                    } else {
                        artists = emptyList()
                        title = info
                    }
                }
                line.startsWith("#YTM:", ignoreCase = true) -> {
                    id = VideoIds.extract(line.substring(5))
                    flush()
                }
                line.startsWith("#") -> {}
                else -> {
                    id = id ?: VideoIds.fromLink(line)
                    flush()
                }
            }
        }
        if (title != null || id != null) flush()
        return out
    }
}
