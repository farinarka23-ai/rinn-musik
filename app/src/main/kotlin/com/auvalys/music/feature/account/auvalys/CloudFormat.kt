package com.auvalys.music.feature.account.auvalys

import com.auvalys.music.feature.backup.Secrets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.Writer
import java.time.LocalDate

/**
 * Format 1 of the account backup (AKUN-AUVALYS.md section 3, "What is backed up"): one JSON array of small records,
 * gzip-compressed. Each record is an object whose `k` names its kind; the head comes first, the end record last, so a
 * reader streams the file record by record and never holds it whole. Songs are numbered in the order they are written
 * (`i`); every later record points at songs by that number. Field names are short on purpose (a big library is tens of
 * thousands of records). Unknown kinds and fields are skipped by readers.
 *
 * Never in it: the YouTube sign-in, the Spotify session, any token or other secret (the backup feature's [Secrets]
 * filter), downloads, caches, search history, Titik Temu and chat.
 */
internal object CloudFormat {
    const val NAME = "auvalys-cloud"
    const val VERSION = 1

    /** The server's limit for one backup. */
    const val MAX_BYTES = 4L * 1024 * 1024

    /** Plays of the last this many months are kept one by one; older ones per song and month. */
    const val DETAIL_MONTHS = 24

    /** Smaller detail windows tried in turn when a backup would pass [MAX_BYTES]. */
    val SHRINK_MONTHS = listOf(24, 12, 6, 3, 0)

    /** At most this many plays in one `plays` record (a song played thousands of times gets several). */
    const val PLAYS_PER_RECORD = 2000

    const val HEAD = "head"
    const val SETTINGS = "settings"
    const val ALIASES = "aliases"
    const val EQ = "eq"
    const val STREAK = "streak"
    const val ARTIST = "artist"
    const val ALBUM = "album"
    const val PODCAST = "podcast"
    const val SONG = "song"
    const val PLAYLIST = "playlist"
    const val PLAYS = "plays"
    const val OLD = "old"
    const val DAYS = "days"
    const val REMOVED = "removed"
    const val LYRICS = "lyrics"
    const val PICK = "pick"
    const val PIN = "pin"
    const val END = "end"

    /** Settings keys that are data, merged on their own (never replaced with the settings). */
    const val ALIASES_KEY = "artist_aliases"
    const val STREAK_KEY = "you_streak_recoveries"
    val OWN_KEYS = setOf(ALIASES_KEY, STREAK_KEY)

    /**
     * Settings that belong to this phone, not to the user: the performance test and level, where the Dynamic Island
     * sits around this phone's camera, switches that need a permission given on this phone, the launcher icon (a
     * component switch, not only a setting), the display density, and the state of scans and history clearing.
     */
    private val DEVICE_KEYS =
        setOf(
            "island_enabled", "island_x", "island_land_x", "island_distance", "island_land_distance", "island_camera_gap",
            "island_fit_camera", "island_custom_top", "island_custom_bottom", "island_position_mode", "island_shift",
            "lyrics_lock_screen", "look_launcher_icon", "look_density", "local_last_scan_at", "local_permission_asked",
            "privacy_history_cleared_at", "you_cleared_up_to_day", "you_stats_playlists_built_at",
            "update_notified_code",
        )
    private val DEVICE_PREFIXES = listOf("perf_")

    /** A setting that is the user's and no secret: it counts for a backup. */
    fun userSetting(key: String): Boolean = !Secrets.isSecret(key) && key !in DEVICE_KEYS && DEVICE_PREFIXES.none { key.startsWith(it) }

    /** Generated lists (weekly / monthly most played, stats): never backed up. */
    fun generatedPlaylist(id: String): Boolean = id.startsWith("auto:") || id.startsWith("stats:")

    /** Only web pictures are kept; a file of this phone cannot be opened on another one. */
    fun web(url: String?): String? = url?.trim()?.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.length <= 2000 }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The settings of the backup feature's settings JSON (`{"prefs":[{"k","t","v"}]}`, BackupFiles.SettingsJson)
     * without any secret and without [OWN_KEYS], as the `prefs` array; null when nothing is left or it cannot be read.
     */
    fun filterSettings(settingsJson: String?): JsonArray? {
        if (settingsJson.isNullOrBlank()) return null
        val o = runCatching { json.parseToJsonElement(settingsJson) as? JsonObject }.getOrNull() ?: return null
        val list = o["prefs"] as? JsonArray ?: return null
        fun key(e: kotlinx.serialization.json.JsonElement): String? = ((e as? JsonObject)?.get("k") as? JsonPrimitive)?.takeIf { it.isString }?.content
        // in key order: the settings store's own order is not stable, and the backup's hash must not change with it
        val kept =
            list.filter { e ->
                val k = key(e)
                k != null && k.isNotEmpty() && userSetting(k) && k !in OWN_KEYS
            }.sortedBy { key(it) }
        return if (kept.isEmpty()) null else JsonArray(kept)
    }
}

/** Dates of the backup in UTC, so the same file gives the same times on every phone. */
internal object CloudTime {
    const val DAY_MS = 86_400_000L

    fun day(ms: Long): Long = Math.floorDiv(ms, DAY_MS)

    /** Months since January 1970 (0 = 1970-01). */
    fun month(ms: Long): Int = monthOfDay(day(ms))

    fun monthOfDay(day: Long): Int {
        val d = LocalDate.ofEpochDay(day)
        return (d.year - 1970) * 12 + d.monthValue - 1
    }

    fun monthStart(month: Int): Long = LocalDate.of(1970 + Math.floorDiv(month, 12), Math.floorMod(month, 12) + 1, 1).toEpochDay() * DAY_MS

    /** Plays from this time on are kept one by one: the start of the month [months] months before [now]'s month. */
    fun cutoff(now: Long, months: Int): Long = monthStart(month(now) - months.coerceAtLeast(0))
}

/** How much a backup holds (the head and the end record). */
internal data class CloudCounts(
    val songs: Int = 0,
    val playlists: Int = 0,
    val liked: Int = 0,
    val library: Int = 0,
    val plays: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
    val podcasts: Int = 0,
    val lyrics: Int = 0,
) {
    fun toJson(): JsonObject =
        buildJsonObject {
            put("songs", songs)
            put("playlists", playlists)
            put("liked", liked)
            put("library", library)
            put("plays", plays)
            put("albums", albums)
            put("artists", artists)
            put("podcasts", podcasts)
            put("lyrics", lyrics)
        }

    companion object {
        fun of(o: JsonObject?): CloudCounts {
            fun n(k: String): Int = ((o?.get(k) as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
            return CloudCounts(n("songs"), n("playlists"), n("liked"), n("library"), n("plays"), n("albums"), n("artists"), n("podcasts"), n("lyrics"))
        }
    }
}

/** The first record: what the file is, which app and install made it, and what it holds. */
internal class CloudHead(val version: Int, val app: String?, val device: String?, val counts: CloudCounts, val months: Int) {
    companion object {
        /** The head of a backup, or null when [o] is not the head of format [CloudFormat.NAME]. */
        fun of(o: JsonObject?): CloudHead? {
            if (o == null) return null
            if ((o["k"] as? JsonPrimitive)?.content != CloudFormat.HEAD) return null
            if ((o["format"] as? JsonPrimitive)?.content != CloudFormat.NAME) return null
            val v = (o["v"] as? JsonPrimitive)?.intOrNull ?: return null
            return CloudHead(
                version = v,
                app = (o["app"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                device = (o["dev"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                counts = CloudCounts.of(o["counts"] as? JsonObject),
                months = ((o["months"] as? JsonPrimitive)?.longOrNull ?: CloudFormat.DETAIL_MONTHS.toLong()).toInt(),
            )
        }
    }
}

/**
 * Writes the records of a backup to [out]: `[`, one record per line, `]`. Values are added through [RecordBuilder];
 * nulls and false flags are left out (readers take them as absent).
 */
internal class RecordWriter(private val out: Writer) {
    var count = 0
        private set

    private val sb = StringBuilder(4096)

    fun begin() = out.write("[\n")

    fun record(kind: String, body: RecordBuilder.() -> Unit) {
        sb.setLength(0)
        sb.append("{\"k\":")
        quote(sb, kind)
        RecordBuilder(sb).body()
        sb.append('}')
        if (count > 0) out.write(",\n")
        out.append(sb)
        count++
    }

    fun end() = out.write("\n]\n")

    companion object {
        /** [s] as a JSON string (RFC 8259 escapes; control characters as \u00XX). */
        fun quote(sb: StringBuilder, s: String) {
            sb.append('"')
            for (ch in s) {
                when {
                    ch == '"' -> sb.append("\\\"")
                    ch == '\\' -> sb.append("\\\\")
                    ch == '\n' -> sb.append("\\n")
                    ch == '\r' -> sb.append("\\r")
                    ch == '\t' -> sb.append("\\t")
                    ch < ' ' || ch == ' ' || ch == ' ' -> {
                        sb.append("\\u")
                        val h = Integer.toHexString(ch.code)
                        for (i in h.length until 4) sb.append('0')
                        sb.append(h)
                    }
                    else -> sb.append(ch)
                }
            }
            sb.append('"')
        }
    }
}

/** The fields of one record. */
internal class RecordBuilder(private val sb: StringBuilder) {
    private fun key(k: String) {
        sb.append(',')
        RecordWriter.quote(sb, k)
        sb.append(':')
    }

    fun str(k: String, v: String?) {
        if (v == null) return
        key(k)
        RecordWriter.quote(sb, v)
    }

    fun num(k: String, v: Long?) {
        if (v == null) return
        key(k)
        sb.append(v)
    }

    fun int(k: String, v: Int?) {
        if (v == null) return
        key(k)
        sb.append(v)
    }

    /** Written only when true. */
    fun flag(k: String, v: Boolean) {
        if (!v) return
        key(k)
        sb.append("true")
    }

    fun bool(k: String, v: Boolean) {
        key(k)
        sb.append(v)
    }

    fun ints(k: String, values: List<Int>) {
        key(k)
        sb.append('[')
        values.forEachIndexed { i, v ->
            if (i > 0) sb.append(',')
            sb.append(v)
        }
        sb.append(']')
    }

    fun longs(k: String, values: LongArray, n: Int = values.size) {
        key(k)
        sb.append('[')
        for (i in 0 until n) {
            if (i > 0) sb.append(',')
            sb.append(values[i])
        }
        sb.append(']')
    }

    fun strMap(k: String, map: Map<String, String>) {
        key(k)
        sb.append('{')
        var first = true
        for ((mk, mv) in map) {
            if (!first) sb.append(',')
            first = false
            RecordWriter.quote(sb, mk)
            sb.append(':')
            RecordWriter.quote(sb, mv)
        }
        sb.append('}')
    }

    fun strs(k: String, values: Collection<String>) {
        key(k)
        sb.append('[')
        var first = true
        for (v in values) {
            if (!first) sb.append(',')
            first = false
            RecordWriter.quote(sb, v)
        }
        sb.append(']')
    }

    /** A value that is already JSON (made by kotlinx.serialization). */
    fun raw(k: String, json: String) {
        key(k)
        sb.append(json)
    }
}
