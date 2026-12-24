package com.auvalys.music.feature.library

import android.util.Log
import androidx.room.withTransaction
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.Account
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.AlbumRef
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.engine.model.sized
import kotlinx.coroutines.launch
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Ids of things that live only on the phone. */
object LocalIds {
    const val PREFIX = "local:"
    const val ALBUM_PREFIX = "local:album:"
    const val ARTIST_PREFIX = "local:artist:"

    fun isLocal(id: String?): Boolean = id != null && id.startsWith(PREFIX)
}

/** Built-in playlist ids (never shown as normal playlists in the library). */
object AutoPlaylists {
    const val PREFIX = "auto:"
    const val WEEKLY = "auto:weekly"
    const val MONTHLY = "auto:monthly"

    fun isAuto(id: String): Boolean = id.startsWith(PREFIX)
}

val SongEntity.isLocal: Boolean get() = LocalIds.isLocal(id)

fun SongEntity.artistRefs(): List<ArtistRef> {
    val names = artistNames.split(", ").filter { it.isNotBlank() }
    val ids = artistIds.split(",")
    return names.mapIndexed { i, n -> ArtistRef(n, ids.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() }) }
}

fun SongEntity.toTrack(): Track =
    Track(
        videoId = id,
        title = title,
        artists = artistRefs(),
        album = albumTitle?.let { AlbumRef(it, albumId) },
        durationSec = durationSec,
        thumbnails = thumbnailUrl?.let { listOf(Thumbnail(it, 544, 544)) } ?: emptyList(),
        explicit = explicit,
        isVideo = isVideo,
    )

fun Track.toEntity(): SongEntity =
    SongEntity(
        id = videoId,
        title = title,
        artistNames = artistNames,
        artistIds = artists.joinToString(",") { it.id.orEmpty() }.trimEnd(','),
        albumId = album?.id,
        albumTitle = album?.title,
        durationSec = durationSec,
        thumbnailUrl = thumbnails.pick(300)?.sized(544),
        explicit = explicit,
        isVideo = isVideo,
    )

fun AlbumEntity.toAlbum(): Album =
    Album(
        browseId = id,
        title = title,
        artists = artistNames.split(", ").filter { it.isNotBlank() }.let { names ->
            val ids = artistIds.split(",")
            names.mapIndexed { i, n -> ArtistRef(n, ids.getOrNull(i)?.takeIf { it.isNotBlank() }) }
        },
        year = year,
        thumbnails = thumbnailUrl?.let { listOf(Thumbnail(it, 544, 544)) } ?: emptyList(),
    )

fun ArtistEntity.toArtist(): Artist =
    Artist(browseId = id, title = name, thumbnails = thumbnailUrl?.let { listOf(Thumbnail(it, 544, 544)) } ?: emptyList(), isChannel = isChannel)

/** Splits a long id list so Room never goes over SQLite's variable limit. */
suspend fun <T> chunked(ids: Collection<String>, size: Int = 500, block: suspend (List<String>) -> List<T>): List<T> {
    if (ids.isEmpty()) return emptyList()
    val out = ArrayList<T>(ids.size)
    for (part in ids.toList().chunked(size)) out += block(part)
    return out
}

/** Text helpers for sorting and searching (case and accents ignored). */
object Text {
    private val collator: Collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
    private val marks = Regex("\\p{Mn}+")

    fun fold(s: String): String = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    fun matches(haystack: String?, foldedNeedle: String): Boolean = haystack != null && fold(haystack).contains(foldedNeedle)

    val byName: Comparator<String> = Comparator { a, b -> collator.compare(a, b) }
}

/**
 * Library changes made by the user: always the local database first, then (for YouTube songs, when signed in) the
 * same change on the account. Remote failures are only logged; the local change stays.
 */
object SongRepo {
    private const val TAG = "AuvalysLibrary"

    /** Stores songs the app saw online. Existing rows keep the user's data and edits; only missing details are filled. */
    suspend fun store(graph: AppGraph, tracks: List<Track>): List<SongEntity> {
        if (tracks.isEmpty()) return emptyList()
        val dao = graph.db.songs()
        val unique = tracks.distinctBy { it.videoId }
        return graph.db.withTransaction {
            val old = chunked(unique.map { it.videoId }) { dao.getMany(it) }.associateBy { it.id }
            val rows =
                unique.map { t ->
                    val fresh = t.toEntity()
                    val o = old[t.videoId]
                    if (o == null) {
                        fresh
                    } else {
                        o.copy(
                            artistIds = o.artistIds.ifEmpty { fresh.artistIds },
                            albumId = o.albumId ?: fresh.albumId,
                            albumTitle = o.albumTitle ?: fresh.albumTitle,
                            durationSec = o.durationSec ?: fresh.durationSec,
                            thumbnailUrl = o.thumbnailUrl ?: fresh.thumbnailUrl,
                            explicit = o.explicit || fresh.explicit,
                        )
                    }
                }
            dao.upsertAll(rows)
            rows
        }
    }

    suspend fun storeOne(graph: AppGraph, track: Track): SongEntity = store(graph, listOf(track)).first()

    /** Like / unlike. Liking also puts the song in the library. Phone songs stay local. */
    suspend fun setLiked(graph: AppGraph, songs: List<SongEntity>, liked: Boolean) {
        if (songs.isEmpty()) return
        val dao = graph.db.songs()
        val now = System.currentTimeMillis()
        val changed = songs.filter { (it.likedAt != null) != liked }
        graph.db.withTransaction {
            val ids = changed.map { it.id }
            for (part in ids.chunked(500)) {
                dao.setLikedMany(part, if (liked) now else null)
                if (liked) dao.addToLibraryMany(part, now)
            }
        }
        if (liked) com.auvalys.music.feature.downloads.Downloads.onUserLiked(graph.app, graph, changed.map { it.id })
        val remote = changed.filter { !it.isLocal }.map { it.id }
        if (remote.isEmpty()) return
        graph.scope.launch {
            val account = Account.active ?: return@launch
            for (id in remote) {
                runCatching { account.setLiked(id, liked) }.onFailure { Log.w(TAG, "like $id on YouTube failed", it) }
            }
        }
    }

    /** Adds to or removes from the library. Removing also clears the like. */
    suspend fun setInLibrary(graph: AppGraph, songs: List<SongEntity>, inLibrary: Boolean) {
        if (songs.isEmpty()) return
        val dao = graph.db.songs()
        val now = System.currentTimeMillis()
        val ids = songs.map { it.id }
        graph.db.withTransaction {
            for (part in ids.chunked(500)) {
                if (inLibrary) dao.addToLibraryMany(part, now) else dao.removeFromLibraryMany(part)
            }
        }
        val remote = songs.filter { !it.isLocal }
        if (remote.isEmpty()) return
        graph.scope.launch {
            val extras = LibraryAccounts.active
            val account = Account.active ?: return@launch
            for (s in remote) {
                runCatching {
                    extras?.setInLibrary(s.id, inLibrary)
                    if (!inLibrary && s.likedAt != null) account.setLiked(s.id, false)
                }.onFailure { Log.w(TAG, "library change of ${s.id} on YouTube failed", it) }
            }
        }
    }

    /** Finds an artist by exact name or makes a local one (used by "Edit song"). */
    suspend fun artistIdFor(graph: AppGraph, name: String): String {
        val dao = graph.db.artists()
        dao.byName(name)?.let { if (it.name == name) return it.id }
        val id = LocalIds.ARTIST_PREFIX + "edit:" + Text.fold(name).replace(Regex("\\s+"), "_")
        if (dao.get(id) == null) dao.upsert(ArtistEntity(id = id, name = name, updatedAt = System.currentTimeMillis()))
        return id
    }
}
