package com.auvalys.music.feature.account.auvalys

import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.LyricsPickEntity
import com.auvalys.music.core.db.PinEntity
import com.auvalys.music.core.db.PlayRemovalEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.SongEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.TreeMap
import java.util.TreeSet
import java.util.zip.GZIPOutputStream

/**
 * Where a backup's data comes from: the app's database, settings and files in the app ([RoomCloudSource]), plain
 * lists in the tests. Each reader hands its rows over one by one (the app reads them with a cursor), in the order the
 * backup needs: [plays] by song, then by start time.
 */
internal interface CloudSource {
    /** The counts of the head, read before the records (the end record has the exact ones). */
    suspend fun summary(): CloudCounts

    /** The backup feature's settings JSON (`{"prefs":[...]}`) or null; secrets are filtered again by the builder. */
    suspend fun settingsJson(): String?

    suspend fun aliases(): Map<String, String>

    /** The equalizer's stored curves (`files/eq/eq.json`), or null. */
    suspend fun equalizerJson(): String?

    suspend fun streakRecoveries(): Set<String>

    /** Followed artists. */
    suspend fun artists(each: (ArtistEntity) -> Unit)

    /** Saved albums. */
    suspend fun albums(each: (AlbumEntity) -> Unit)

    /** Saved podcast shows. */
    suspend fun podcasts(each: (PodcastEntity) -> Unit)

    /** Every song worth keeping: liked, in the library, blocked, played, in a playlist, with lyrics choices. */
    suspend fun songs(each: (SongEntity) -> Unit)

    /** Every playlist with its song ids in order (generated lists are left out by the builder too). */
    suspend fun playlists(each: (PlaylistEntity, List<String>) -> Unit)

    /** Every play, ordered by song id, then start time. */
    suspend fun plays(each: (songId: String, startedAt: Long, playedMs: Long) -> Unit)

    suspend fun removals(each: (PlayRemovalEntity) -> Unit)

    /** Lyrics rows the user shaped: hand-made texts, a timing offset, romanization switched off. */
    suspend fun lyrics(each: (LyricsEntity) -> Unit)

    suspend fun picks(each: (LyricsPickEntity) -> Unit)

    suspend fun pins(each: (PinEntity) -> Unit)
}

/** The clock and names of one build. */
internal class CloudBuildEnv(val now: Long, val app: String, val device: String, val detailMonths: Int = CloudFormat.DETAIL_MONTHS)

/** One built backup: its gzip bytes went to the output; [contentHash] is over the JSON, [gzipHash] over the bytes. */
internal class CloudBuilt(val counts: CloudCounts, val contentHash: String, val gzipHash: String, val gzipBytes: Long, val jsonBytes: Long, val records: Int)

/**
 * Builds a backup of format 1 ([CloudFormat]) from [src]. Streaming all the way: rows go straight from the source into
 * the gzip stream, so a history of 100 000 plays never sits in memory as objects. Nothing in the JSON depends on the
 * clock except the month window of kept plays, so an unchanged library gives the same [CloudBuilt.contentHash].
 */
internal class CloudBuilder(private val src: CloudSource, private val env: CloudBuildEnv) {
    /** Writes the gzip of the backup to [out] (not closed). */
    suspend fun build(out: OutputStream): CloudBuilt {
        val gzipDigest = MessageDigest.getInstance("SHA-256")
        val jsonDigest = MessageDigest.getInstance("SHA-256")
        val gzCount = CountingDigestStream(NonClosing(out), gzipDigest)
        // Java writes the gzip header without a time, so the same JSON always gives the same bytes
        val gz = GZIPOutputStream(gzCount, 64 * 1024)
        val jsonCount = CountingDigestStream(gz, jsonDigest)
        val writer = OutputStreamWriter(jsonCount, Charsets.UTF_8).buffered(64 * 1024)
        val counts = write(RecordWriter(writer))
        writer.flush()
        gz.finish()
        gz.flush()
        return CloudBuilt(counts.first, hex(jsonDigest.digest()), hex(gzipDigest.digest()), gzCount.count, jsonCount.count, counts.second)
    }

    private suspend fun write(w: RecordWriter): Pair<CloudCounts, Int> {
        val summary = src.summary()
        w.begin()
        w.record(CloudFormat.HEAD) {
            str("format", CloudFormat.NAME)
            int("v", CloudFormat.VERSION)
            str("app", env.app)
            str("dev", env.device)
            int("months", env.detailMonths)
            raw("counts", summary.toJson().toString())
        }
        CloudFormat.filterSettings(src.settingsJson())?.let { prefs -> w.record(CloudFormat.SETTINGS) { raw("prefs", prefs.toString()) } }
        src.aliases().takeIf { it.isNotEmpty() }?.let { m -> w.record(CloudFormat.ALIASES) { strMap("m", m) } }
        src.equalizerJson()?.let { CloudJsonCheck.objectText(it) }?.let { eq -> w.record(CloudFormat.EQ) { raw("data", eq) } }
        src.streakRecoveries().takeIf { it.isNotEmpty() }?.let { r -> w.record(CloudFormat.STREAK) { strs("r", r.sorted()) } }

        var artists = 0
        var albums = 0
        var podcasts = 0
        src.artists { a ->
            if (a.followedAt == null || a.id.isBlank()) return@artists
            w.record(CloudFormat.ARTIST) {
                str("id", a.id)
                str("n", a.name)
                str("th", CloudFormat.web(a.thumbnailUrl))
                flag("ch", a.isChannel)
                num("f", a.followedAt)
                flag("pc", a.podcastChannel)
            }
            artists++
        }
        src.albums { a ->
            if (a.savedAt == null || a.id.isBlank()) return@albums
            w.record(CloudFormat.ALBUM) {
                str("id", a.id)
                str("t", a.title)
                str("an", a.artistNames.ifEmpty { null })
                str("ai", a.artistIds.ifEmpty { null })
                int("y", a.year)
                str("th", CloudFormat.web(a.thumbnailUrl))
                str("pl", a.playlistId)
                int("sc", a.songCount)
                num("s", a.savedAt)
                flag("up", a.uploaded)
            }
            albums++
        }
        src.podcasts { p ->
            if (p.savedAt == null || p.id.isBlank()) return@podcasts
            w.record(CloudFormat.PODCAST) {
                str("id", p.id)
                str("t", p.title)
                str("au", p.author)
                str("th", CloudFormat.web(p.thumbnailUrl))
                str("ch", p.channelId)
                num("s", p.savedAt)
                int("ec", p.episodeCount)
            }
            podcasts++
        }
        currentCoroutineContext().ensureActive()

        // songs get their numbers here; later records use them
        val index = HashMap<String, Int>()
        var liked = 0
        var library = 0
        src.songs { s ->
            if (s.id.isBlank() || s.id in index) return@songs
            val i = index.size
            index[s.id] = i
            w.record(CloudFormat.SONG) {
                int("i", i)
                str("id", s.id)
                str("t", s.title)
                str("an", s.artistNames.ifEmpty { null })
                str("ai", s.artistIds.ifEmpty { null })
                str("al", s.albumId)
                str("alt", s.albumTitle)
                int("d", s.durationSec)
                str("th", CloudFormat.web(s.thumbnailUrl))
                flag("x", s.explicit)
                flag("v", s.isVideo)
                num("lk", s.likedAt)
                num("ad", s.addedAt)
                flag("b", s.blocked)
                flag("u", s.uploaded)
                flag("e", s.episode)
            }
            if (s.likedAt != null) liked++
            if (s.addedAt != null) library++
        }
        currentCoroutineContext().ensureActive()

        var playlists = 0
        src.playlists { p, songIds ->
            if (p.id.isBlank() || CloudFormat.generatedPlaylist(p.id)) return@playlists
            val refs = songIds.mapNotNull { index[it] }
            w.record(CloudFormat.PLAYLIST) {
                str("id", p.id)
                str("t", p.title)
                str("au", p.author)
                str("th", CloudFormat.web(p.thumbnailUrl))
                str("r", p.remoteId)
                bool("ed", p.editable)
                flag("pn", p.pinned)
                num("c", p.createdAt)
                num("up", p.updatedAt)
                str("im", p.importedFrom)
                int("rc", p.remoteSongCount)
                ints("s", refs)
            }
            playlists++
        }
        currentCoroutineContext().ensureActive()

        val plays = writePlays(w, index)
        currentCoroutineContext().ensureActive()

        // removed plays: [song, day, at] triples
        val removed = LongArray(3 * 500)
        var nRemoved = 0
        fun flushRemoved() {
            if (nRemoved == 0) return
            w.record(CloudFormat.REMOVED) { longs("r", removed, nRemoved * 3) }
            nRemoved = 0
        }
        src.removals { r ->
            val i = index[r.songId] ?: return@removals
            removed[nRemoved * 3] = i.toLong()
            removed[nRemoved * 3 + 1] = r.day
            removed[nRemoved * 3 + 2] = r.at
            nRemoved++
            if (nRemoved == 500) flushRemoved()
        }
        flushRemoved()

        var lyrics = 0
        src.lyrics { l ->
            val i = index[l.songId] ?: return@lyrics
            val hand = l.pinned && (l.synced != null || l.plain != null)
            if (!hand && l.offsetMs == 0 && l.romanize) return@lyrics
            w.record(CloudFormat.LYRICS) {
                int("s", i)
                str("src", l.source)
                if (l.offsetMs != 0) int("o", l.offsetMs)
                flag("nr", !l.romanize)
                if (hand) {
                    flag("pin", true)
                    str("sy", l.synced)
                    str("pl", l.plain)
                }
            }
            lyrics++
        }
        src.picks { p ->
            val i = index[p.songId] ?: return@picks
            w.record(CloudFormat.PICK) {
                int("s", i)
                str("src", p.source)
                num("at", p.pickedAt)
            }
        }
        src.pins { p ->
            if (p.id.isBlank()) return@pins
            w.record(CloudFormat.PIN) {
                str("id", p.id)
                str("ty", p.type)
                str("tg", p.targetId)
                str("t", p.title)
                str("st", p.subtitle)
                str("th", CloudFormat.web(p.thumbnailUrl))
                flag("x", p.explicit)
                num("c", p.createdAt)
            }
        }
        val counts = CloudCounts(index.size, playlists, liked, library, plays, albums, artists, podcasts, lyrics)
        val records = w.count + 1
        w.record(CloudFormat.END) {
            int("n", records)
            raw("counts", counts.toJson().toString())
        }
        w.end()
        return counts to records
    }

    /**
     * `plays` records per song: `p` = start, played ms, then start difference to the previous play and played ms, and
     * so on. Plays before the month window go into `old` records (`m` = month, count, played ms, ...) and their days
     * into one `days` record after all plays (`d` = UTC epoch days, each as the difference to the one before).
     */
    private suspend fun writePlays(w: RecordWriter, index: Map<String, Int>): Int {
        val cutoff = CloudTime.cutoff(env.now, env.detailMonths)
        val days = TreeSet<Long>()
        val old = TreeMap<Int, LongArray>()
        val buf = LongArray(CloudFormat.PLAYS_PER_RECORD * 2)
        var n = 0
        var prevAt = 0L
        var cur: String? = null
        var curIdx = -1
        var total = 0
        fun flushDetail() {
            if (n == 0) return
            val i = curIdx
            val size = n * 2
            w.record(CloudFormat.PLAYS) {
                int("s", i)
                longs("p", buf, size)
            }
            n = 0
        }
        fun flushSong() {
            flushDetail()
            if (old.isEmpty()) return
            val arr = LongArray(old.size * 3)
            var j = 0
            for ((m, v) in old) {
                arr[j++] = m.toLong()
                arr[j++] = v[0]
                arr[j++] = v[1]
            }
            val i = curIdx
            w.record(CloudFormat.OLD) {
                int("s", i)
                longs("m", arr)
            }
            old.clear()
        }
        src.plays { songId, at, ms ->
            if (songId != cur) {
                if (curIdx >= 0) flushSong()
                cur = songId
                curIdx = index[songId] ?: -1
            }
            if (curIdx < 0 || at <= 0) return@plays
            val played = ms.coerceAtLeast(0L)
            total++
            if (at >= cutoff) {
                if (n == CloudFormat.PLAYS_PER_RECORD) flushDetail()
                // a record's first play holds its start, every later one the difference to the play before
                buf[n * 2] = if (n == 0) at else at - prevAt
                buf[n * 2 + 1] = played
                prevAt = at
                n++
            } else {
                val v = old.getOrPut(CloudTime.month(at)) { LongArray(2) }
                v[0]++
                v[1] += played
                days += CloudTime.day(at)
            }
        }
        if (curIdx >= 0) flushSong()
        if (days.isNotEmpty()) {
            val arr = LongArray(days.size)
            var prev = 0L
            days.forEachIndexed { i, d ->
                arr[i] = if (i == 0) d else d - prev
                prev = d
            }
            w.record(CloudFormat.DAYS) { longs("d", arr) }
        }
        return total
    }

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
}

/** Counts and hashes the bytes going through it. */
private class CountingDigestStream(out: OutputStream, private val digest: MessageDigest) : FilterOutputStream(out) {
    var count = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        digest.update(b.toByte())
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        digest.update(b, off, len)
        count += len
    }
}

/** Keeps the caller's stream open when the gzip stream is finished. */
private class NonClosing(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

    override fun close() = flush()
}

/** Checks that a text is one JSON object before it goes into a backup as it is. */
internal object CloudJsonCheck {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun objectText(text: String): String? =
        if (text.length > 512 * 1024) null else runCatching { (json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)?.toString() }.getOrNull()
}
