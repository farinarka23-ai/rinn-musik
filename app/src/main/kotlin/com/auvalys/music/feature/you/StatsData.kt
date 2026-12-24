package com.auvalys.music.feature.you

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.explore.ContentPrefs
import com.auvalys.music.ui.screens.common.YtStore
import com.auvalys.music.ui.screens.common.toArtistEntity
import com.auvalys.music.ui.screens.common.toTrack
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** A song of a ranking: its listening in the period, the keys of its artists and the key of its album. */
@Immutable
internal class RankedSong(val song: SongEntity, val plays: Int, val ms: Long, val artistKeys: List<String>, val albumKey: String?) {
    val track: Track = song.toTrack()
}

/** An artist of a ranking; [id] is null for artists known only by name (phone music). */
@Immutable
internal class RankedArtist(val key: String, val id: String?, val name: String, val thumbnailUrl: String?, val plays: Int, val ms: Long)

@Immutable
internal class RankedAlbum(val id: String, val title: String, val artistNames: String, val thumbnailUrl: String?, val plays: Int, val ms: Long)

/** Songs, artists and albums of a period, most listened first, plus totals over every play of the period. */
@Immutable
internal class Rankings(
    val songs: List<RankedSong>,
    val artists: List<RankedArtist>,
    val albums: List<RankedAlbum>,
    val totalMs: Long,
    val songCount: Int,
    val artistCount: Int,
) {
    val isEmpty: Boolean get() = songCount == 0

    /** The lists narrowed to the songs of the ticked artists (Stats artist filter). */
    fun filtered(keys: Set<String>): Rankings {
        if (keys.isEmpty()) return this
        val s = songs.filter { r -> r.artistKeys.any { it in keys } }
        val sums = HashMap<String, LongArray>()
        for (r in s) {
            val k = r.albumKey ?: continue
            val a = sums.getOrPut(k) { LongArray(2) }
            a[0] += r.plays.toLong()
            a[1] += r.ms
        }
        val al =
            albums.mapNotNull { a -> sums[a.id]?.let { RankedAlbum(a.id, a.title, a.artistNames, a.thumbnailUrl, it[0].toInt(), it[1]) } }
                .sortedByDescending { it.ms }
        return Rankings(s, artists.filter { it.key in keys }, al, totalMs, songCount, artistCount)
    }

    companion object {
        val EMPTY = Rankings(emptyList(), emptyList(), emptyList(), 0, 0, 0)
    }
}

internal object Ranker {
    /** Ranks every play in [from, to). [hideVideo] drops video songs from the lists; [youtubeArtistsOnly] keeps only artists with a YouTube id. */
    suspend fun load(graph: AppGraph, from: Long, to: Long, hideVideo: Boolean, youtubeArtistsOnly: Boolean): Rankings =
        withContext(Dispatchers.IO) {
            val dao = graph.db.ytYou()
            val stats = dao.songStats(from, to)
            if (stats.isEmpty()) return@withContext Rankings.EMPTY
            val allArtists = HashSet<String>()
            val songs = ArrayList<RankedSong>(stats.size)
            for (st in stats) {
                val keys = artistKeysOf(st.song)
                for (k in keys) allArtists += k.first
                if (hideVideo && st.song.isVideo && st.song.albumId?.startsWith("MPSP") != true) continue
                val albumKey = st.song.albumId?.takeIf { it.isNotEmpty() && !it.startsWith("local") && !it.startsWith("MPSP") }
                val kept = if (youtubeArtistsOnly) keys.filter { it.second != null } else keys
                songs += RankedSong(st.song, st.plays, st.ms, kept.map { it.first }, albumKey)
            }
            // artists: sum their songs
            class Acc(val id: String?, val name: String) {
                var plays = 0
                var ms = 0L
            }
            val acc = LinkedHashMap<String, Acc>()
            for (r in songs) {
                for ((key, id, name) in artistKeysOf(r.song)) {
                    if (youtubeArtistsOnly && id == null) continue
                    val a = acc.getOrPut(key) { Acc(id, name) }
                    a.plays += r.plays
                    a.ms += r.ms
                }
            }
            val artistRows = HashMap<String, ArtistEntity>()
            acc.values.mapNotNull { it.id }.chunked(400).forEach { chunk -> dao.artists(chunk).forEach { artistRows[it.id] = it } }
            val artists =
                acc.entries.map { (key, a) ->
                    val row = a.id?.let { artistRows[it] }
                    RankedArtist(key, a.id, row?.name?.takeIf { it.isNotBlank() } ?: a.name, row?.thumbnailUrl, a.plays, a.ms)
                }.sortedByDescending { it.ms }
            // albums: sum their songs; details from the album row, else from the most listened song
            val albumSums = LinkedHashMap<String, Triple<SongEntity, IntArray, LongArray>>()
            for (r in songs) {
                val k = r.albumKey ?: continue
                val e = albumSums.getOrPut(k) { Triple(r.song, IntArray(1), LongArray(1)) }
                e.second[0] += r.plays
                e.third[0] += r.ms
            }
            val albumRows = HashMap<String, AlbumEntity>()
            albumSums.keys.toList().chunked(400).forEach { chunk -> dao.albums(chunk).forEach { albumRows[it.id] = it } }
            val albums =
                albumSums.mapNotNull { (id, e) ->
                    val row = albumRows[id]
                    val title = row?.title?.takeIf { it.isNotBlank() } ?: e.first.albumTitle?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    RankedAlbum(id, title, row?.artistNames?.takeIf { it.isNotBlank() } ?: e.first.artistNames, row?.thumbnailUrl ?: e.first.thumbnailUrl, e.second[0], e.third[0])
                }.sortedByDescending { it.ms }
            Rankings(songs, artists, albums, stats.sumOf { it.ms }, stats.size, allArtists.size)
        }

    /** (key, YouTube id or null, name) of each artist of a song. */
    fun artistKeysOf(song: SongEntity): List<Triple<String, String?, String>> {
        val names = song.artistNames.split(", ").filter { it.isNotBlank() }
        val ids = song.artistIds.split(",")
        return names.mapIndexed { i, n ->
            val id = ids.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("local") }
            Triple(id ?: "name:" + n.trim().lowercase(), id, n.trim())
        }.distinctBy { it.first }
    }
}

/** "Weekly most" and "Monthly most" (9.7): local lists of the songs listened to most, rebuilt once a day. */
internal object StatsPlaylists {
    const val WEEKLY = "auto:weekly_most"
    const val MONTHLY = "auto:monthly_most"
    private const val MAX_SONGS = 100

    /** Rebuilds both lists when they are missing or were built before today; deletes them when the setting is off. */
    suspend fun ensure(graph: AppGraph, force: Boolean = false) =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!graph.prefs.now(ContentPrefs.StatsPlaylists)) {
                    delete(graph)
                    return@runCatching
                }
                val builtAt = graph.prefs.now(YouPrefs.StatsPlaylistsBuiltAt)
                val missing = graph.db.ytYou().statsPlaylistCount() < 2
                if (!force && !missing && builtAt >= Days.startOf(Days.today())) return@runCatching
                val now = System.currentTimeMillis()
                val zNow = Days.now()
                build(graph, WEEKLY, R.string.you_weekly_most, zNow.minusDays(7).toInstant().toEpochMilli(), now)
                build(graph, MONTHLY, R.string.you_monthly_most, zNow.minusMonths(1).toInstant().toEpochMilli(), now)
                graph.prefs.set(YouPrefs.StatsPlaylistsBuiltAt, now)
            }.onFailure { if (it is CancellationException) throw it else android.util.Log.w("Auvalys", "stats playlists failed", it) }
        }

    private suspend fun build(graph: AppGraph, id: String, title: Int, from: Long, now: Long) {
        val db = graph.db
        val songs = db.ytYou().songStats(from, Long.MAX_VALUE).take(MAX_SONGS)
        db.withTransaction {
            if (songs.isEmpty()) {
                db.playlists().clearEntries(id)
                db.playlists().delete(id)
                return@withTransaction
            }
            val old = db.playlists().get(id)
            db.playlists().upsert(
                PlaylistEntity(
                    id = id,
                    title = graph.app.getString(title),
                    thumbnailUrl = songs.first().song.thumbnailUrl,
                    editable = false,
                    pinned = old?.pinned ?: false,
                    createdAt = old?.createdAt ?: now,
                    updatedAt = old?.updatedAt ?: now,
                ),
            )
            db.playlists().clearEntries(id)
            db.playlists().insertEntries(songs.mapIndexed { i, s -> PlaylistSongEntity(id, i, s.song.id, addedAt = now) })
        }
    }

    suspend fun delete(graph: AppGraph) =
        withContext(Dispatchers.IO) {
            runCatching {
                val db = graph.db
                db.withTransaction {
                    for (id in listOf(WEEKLY, MONTHLY)) {
                        db.playlists().clearEntries(id)
                        db.playlists().delete(id)
                    }
                }
                graph.prefs.set(YouPrefs.StatsPlaylistsBuiltAt, 0L)
            }
        }
}

/** Background clean-up while Stats is open (11.5): old artist pictures and albums without tracks. */
internal object StatsCleanup {
    private const val TEN_DAYS = 10 * Days.DAY_MS

    /** Refetches the pictures of [ids] that are missing or older than 10 days; returns true when any changed. */
    suspend fun artists(graph: AppGraph, ids: List<String>): Boolean =
        withContext(Dispatchers.IO) {
            var changed = false
            val now = System.currentTimeMillis()
            val yt = ids.filter { it.startsWith("UC") || it.startsWith("FEmusic_library_privately_owned_artist") }
            if (yt.isEmpty()) return@withContext false
            val rows = HashMap<String, ArtistEntity>()
            yt.chunked(400).forEach { chunk -> graph.db.ytYou().artists(chunk).forEach { rows[it.id] = it } }
            for (id in yt) {
                if (id.startsWith("FEmusic_library_privately_owned")) continue
                val row = rows[id]
                if (row != null && row.thumbnailUrl != null && row.updatedAt >= now - TEN_DAYS) continue
                try {
                    val page = graph.youtube.artist(id)
                    val fresh = page.artist.toArtistEntity(row).copy(updatedAt = now)
                    if (row == null) graph.db.artists().upsert(fresh) else graph.db.ytYou().setArtistPicture(id, fresh.thumbnailUrl, now)
                    changed = changed || fresh.thumbnailUrl != row?.thumbnailUrl
                } catch (e: CancellationException) {
                    throw e
                } catch (e: YtException) {
                    if (e.status == 0 || e.status == 429) break
                    if (row != null) graph.db.ytYou().setArtistPicture(id, row.thumbnailUrl, now)
                } catch (e: IOException) {
                    break
                } catch (e: Exception) {
                    android.util.Log.w("Auvalys", "artist refresh failed", e)
                }
            }
            changed
        }

    /** Albums without any stored track are fetched again; they are deleted only when YouTube says they are gone. */
    suspend fun albums(graph: AppGraph) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val dao = graph.db.ytYou()
            val list = runCatching { dao.emptyAlbums(now - Days.DAY_MS, 10) }.getOrDefault(emptyList())
            for (a in list) {
                try {
                    val page = graph.youtube.album(a.id)
                    YtStore.saveAlbum(graph, page)
                    dao.touchAlbum(a.id, now)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: YtException) {
                    when (e.status) {
                        404 -> runCatching { dao.deleteAlbum(a.id) }
                        0, 429 -> break
                        else -> runCatching { dao.touchAlbum(a.id, now) }
                    }
                } catch (e: IOException) {
                    break
                } catch (e: Exception) {
                    android.util.Log.w("Auvalys", "album refresh failed", e)
                    runCatching { dao.touchAlbum(a.id, now) }
                }
            }
        }
}

enum class PeriodMode { CONTINUOUS, WEEKS, MONTHS, YEARS }

/** One chip of the Stats period picker: plays in [from, to). */
@Immutable
internal class PeriodChip(val label: String, val from: Long, val to: Long)

internal object Periods {
    private const val MAX_CHIPS = 600

    fun chips(context: Context, mode: PeriodMode, firstPlay: Long?): List<PeriodChip> {
        val now = Days.now()
        val ms: (ZonedDateTime) -> Long = { it.toInstant().toEpochMilli() }
        if (mode == PeriodMode.CONTINUOUS) {
            return listOf(
                PeriodChip(context.getString(R.string.you_span_week), ms(now.minusWeeks(1)), Long.MAX_VALUE),
                PeriodChip(context.getString(R.string.you_span_month), ms(now.minusMonths(1)), Long.MAX_VALUE),
                PeriodChip(context.getString(R.string.you_span_3m), ms(now.minusMonths(3)), Long.MAX_VALUE),
                PeriodChip(context.getString(R.string.you_span_6m), ms(now.minusMonths(6)), Long.MAX_VALUE),
                PeriodChip(context.getString(R.string.you_span_year), ms(now.minusYears(1)), Long.MAX_VALUE),
                PeriodChip(context.getString(R.string.you_span_all), 0L, Long.MAX_VALUE),
            )
        }
        val first = firstPlay ?: return emptyList()
        val locale = Locale.getDefault()
        val today = now.toLocalDate()
        val out = ArrayList<PeriodChip>()
        when (mode) {
            PeriodMode.WEEKS -> {
                val day = DateTimeFormatter.ofPattern("d MMM", locale)
                val dayYear = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
                var end = Long.MAX_VALUE
                var startDate = today.minusDays(6)
                while (end > first && out.size < MAX_CHIPS) {
                    val start = Days.startOf(startDate)
                    val last = startDate.plusDays(6)
                    val f = if (last.year == today.year) day else dayYear
                    out += PeriodChip("${startDate.format(if (startDate.year == last.year) day else dayYear)} - ${last.format(f)}", start, end)
                    end = start
                    startDate = startDate.minusDays(7)
                }
            }
            PeriodMode.MONTHS -> {
                var month = today.withDayOfMonth(1)
                var end = Long.MAX_VALUE
                while (end > first && out.size < MAX_CHIPS) {
                    val start = Days.startOf(month)
                    val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
                    out += PeriodChip(if (month.year == today.year) name else "$name ${month.year}", start, end)
                    end = start
                    month = month.minusMonths(1)
                }
            }
            PeriodMode.YEARS -> {
                var year = LocalDate.of(today.year, 1, 1)
                var end = Long.MAX_VALUE
                while (end > first && out.size < MAX_CHIPS) {
                    val start = Days.startOf(year)
                    out += PeriodChip(year.year.toString(), start, end)
                    end = start
                    year = year.minusYears(1)
                }
            }
            PeriodMode.CONTINUOUS -> Unit
        }
        return out
    }
}
