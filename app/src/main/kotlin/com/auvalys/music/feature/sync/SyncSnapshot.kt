package com.auvalys.music.feature.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * The data both sides exchange. The phone writes exactly one schema (see [SnapshotJson.write]); the reader accepts a few
 * other spellings of each key so small naming differences on the PC side do not lose data.
 */

data class SyncSong(
    val id: String,
    val title: String,
    /** Artist names joined with ", ". */
    val artists: String,
    /** Only real YouTube channel ids ("UC..."). */
    val artistId: String?,
    val album: String?,
    val albumId: String?,
    val durationSec: Int?,
    val thumbnail: String?,
)

data class SyncLike(val songId: String, val likedAt: Long)

data class SyncPlaylist(
    val syncId: String,
    val name: String,
    val createdAt: Long?,
    val songIds: List<String>,
    /** YouTube browse id ("VL..."), when the playlist lives on YouTube. */
    val browseId: String?,
)

/** A saved album, artist or online playlist. [kind] is "album", "artist" or "playlist"; other kinds are skipped. */
data class SyncSaved(
    val kind: String,
    val id: String,
    val title: String?,
    val subtitle: String?,
    val thumbnail: String?,
    /** Albums: the OLAK5uy_ queue id; playlists: the browse id. */
    val extraId: String?,
    val year: Int?,
)

data class SyncPlay(val songId: String, val time: Long, val ms: Long)

class SyncSnapshot(
    val songs: List<SyncSong>,
    val liked: List<SyncLike>,
    val playlists: List<SyncPlaylist>,
    val saved: List<SyncSaved>,
    val plays: List<SyncPlay>,
    /** Newest first. */
    val searches: List<String>,
    val aliases: Map<String, String>,
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && liked.isEmpty() && playlists.isEmpty() && saved.isEmpty() && plays.isEmpty() && searches.isEmpty() && aliases.isEmpty()
}

object SnapshotJson {
    fun write(s: SyncSnapshot): JsonObject =
        buildJsonObject {
            put("version", SyncProtocol.VERSION)
            put("platform", "android")
            putJsonArray("songs") {
                for (song in s.songs) {
                    add(
                        buildJsonObject {
                            put("id", song.id)
                            put("title", song.title)
                            put("artists", song.artists)
                            song.artistId?.let { put("artistId", it) }
                            song.album?.let { put("album", it) }
                            song.albumId?.let { put("albumId", it) }
                            song.durationSec?.let { put("duration", it) }
                            song.thumbnail?.let { put("thumbnail", it) }
                        },
                    )
                }
            }
            putJsonArray("liked") {
                for (l in s.liked) add(buildJsonObject { put("id", l.songId); put("likedAt", l.likedAt) })
            }
            putJsonArray("playlists") {
                for (p in s.playlists) {
                    add(
                        buildJsonObject {
                            put("syncId", p.syncId)
                            put("name", p.name)
                            p.createdAt?.let { put("createdAt", it) }
                            putJsonArray("songIds") { p.songIds.forEach { add(JsonPrimitive(it)) } }
                            p.browseId?.let { put("browseId", it) }
                        },
                    )
                }
            }
            putJsonArray("saved") {
                for (item in s.saved) {
                    add(
                        buildJsonObject {
                            put("kind", item.kind)
                            put("id", item.id)
                            item.title?.let { put("title", it) }
                            item.subtitle?.let { put(if (item.kind == "playlist") "author" else "artists", it) }
                            item.thumbnail?.let { put("thumbnail", it) }
                            item.extraId?.let { put(if (item.kind == "album") "playlistId" else "browseId", it) }
                            item.year?.let { put("year", it) }
                        },
                    )
                }
            }
            putJsonArray("plays") {
                for (p in s.plays) add(buildJsonObject { put("id", p.songId); put("time", p.time); put("ms", p.ms) })
            }
            putJsonArray("searches") { s.searches.forEach { add(JsonPrimitive(it)) } }
            putJsonObject("aliases") { for ((k, v) in s.aliases) put(k, v) }
        }

    /** Reads a snapshot from the PC. Unknown keys are ignored; broken entries are dropped one by one. */
    fun read(root: JsonObject): SyncSnapshot {
        val songs =
            root.array("songs", "tracks").mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = o.text("id", "videoId", "songId") ?: return@mapNotNull null
                SyncSong(
                    id = id,
                    title = o.text("title", "name").orEmpty(),
                    artists = o.names("artists", "artistNames", "artist", "author").orEmpty(),
                    artistId = (o.text("artistId", "channelId") ?: o.text("artistIds")?.substringBefore(','))?.trim()?.takeIf { it.startsWith("UC") },
                    album = o.text("album", "albumTitle", "albumName"),
                    albumId = o.text("albumId", "albumBrowseId"),
                    durationSec =
                        o.number("duration", "durationSec", "durationSeconds", "length")?.toInt()
                            ?: o.number("durationMs")?.let { (it / 1000).toInt() },
                    thumbnail = o.text("thumbnail", "thumbnailUrl", "thumb", "cover", "image"),
                )
            }
        val liked =
            root.array("liked", "likes", "likedSongs").mapNotNull { e ->
                when (e) {
                    is JsonPrimitive -> e.contentOrNullSafe()?.let { SyncLike(it, 0L) }
                    is JsonObject -> {
                        val id = e.text("id", "videoId", "songId") ?: return@mapNotNull null
                        SyncLike(id, epochMs(e.number("likedAt", "time", "at", "likedTime", "timestamp")) ?: 0L)
                    }
                    else -> null
                }
            }
        val playlists =
            root.array("playlists").mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val songIds =
                    o.array("songIds", "videoIds", "songs", "tracks", "items").mapNotNull { s ->
                        when (s) {
                            is JsonPrimitive -> s.contentOrNullSafe()
                            is JsonObject -> s.text("id", "videoId", "songId")
                            else -> null
                        }
                    }
                SyncPlaylist(
                    syncId = o.text("syncId", "sync_id", "uid", "id").orEmpty(),
                    name = o.text("name", "title").orEmpty(),
                    createdAt = epochMs(o.number("createdAt", "created", "createTime", "createdTime")),
                    songIds = songIds,
                    browseId = o.text("browseId", "remoteId", "playlistId", "youtubeId"),
                )
            }
        val saved = ArrayList<SyncSaved>()
        root.array("saved", "savedItems", "library").forEach { e -> (e as? JsonObject)?.let { readSaved(it, null) }?.let(saved::add) }
        root.array("savedAlbums", "albums").forEach { e -> (e as? JsonObject)?.let { readSaved(it, "album") }?.let(saved::add) }
        root.array("savedArtists", "artists", "followedArtists").forEach { e -> (e as? JsonObject)?.let { readSaved(it, "artist") }?.let(saved::add) }
        root.array("savedPlaylists", "onlinePlaylists").forEach { e -> (e as? JsonObject)?.let { readSaved(it, "playlist") }?.let(saved::add) }
        val plays =
            root.array("plays", "events", "history", "playEvents").mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = o.text("id", "songId", "videoId") ?: return@mapNotNull null
                val time = epochMs(o.number("time", "startedAt", "at", "timestamp", "playedAt")) ?: return@mapNotNull null
                SyncPlay(id, time, (o.number("ms", "playedMs", "durationMs", "played") ?: 0L).coerceAtLeast(0L))
            }
        val searches =
            root.array("searches", "searchHistory", "queries").mapNotNull { e ->
                when (e) {
                    is JsonPrimitive -> e.contentOrNullSafe()
                    is JsonObject -> e.text("query", "text", "q")
                    else -> null
                }?.trim()?.takeIf { it.isNotEmpty() }
            }
        val aliases = LinkedHashMap<String, String>()
        when (val a = root.firstOf("aliases", "artistAliases")) {
            is JsonObject -> for ((k, v) in a) (v as? JsonPrimitive)?.contentOrNullSafe()?.let { if (k.isNotBlank()) aliases[k] = it }
            is JsonArray ->
                a.forEach { item ->
                    val o = item as? JsonObject ?: return@forEach
                    val k = o.text("key", "from", "id", "original") ?: return@forEach
                    val v = o.text("name", "to", "alias", "value") ?: return@forEach
                    aliases[k] = v
                }
            else -> {}
        }
        return SyncSnapshot(songs, liked, playlists, saved, plays, searches, aliases)
    }

    private fun readSaved(o: JsonObject, impliedKind: String?): SyncSaved? {
        val kind = (o.text("kind", "type") ?: impliedKind ?: "").lowercase()
        val id = o.text("id", "browseId", "playlistId", "channelId") ?: return null
        return SyncSaved(
            kind = kind,
            id = id,
            title = o.text("title", "name"),
            subtitle = o.names("artists", "author", "artist", "subtitle"),
            thumbnail = o.text("thumbnail", "thumbnailUrl", "cover", "image"),
            extraId = if (kind == "album") o.text("playlistId", "audioPlaylistId") else o.text("browseId"),
            year = o.number("year")?.toInt(),
        )
    }

    /** Times are epoch milliseconds; a value that only makes sense as seconds is converted. */
    private fun epochMs(value: Long?): Long? =
        when {
            value == null || value <= 0 -> null
            value < 100_000_000_000L -> value * 1000
            else -> value
        }
}

// ---- tolerant JSON readers

internal fun JsonObject.firstOf(vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { k -> this[k]?.takeIf { it !is JsonNull } }

internal fun JsonPrimitive.contentOrNullSafe(): String? = if (this is JsonNull) null else content.takeIf { it.isNotEmpty() }

internal fun JsonObject.text(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { k -> (this[k] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotEmpty() } }

internal fun JsonObject.number(vararg keys: String): Long? =
    keys.firstNotNullOfOrNull { k ->
        val p = this[k] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
        p.longOrNull ?: p.content.toDoubleOrNull()?.toLong()
    }

internal fun JsonObject.array(vararg keys: String): JsonArray = keys.firstNotNullOfOrNull { k -> this[k] as? JsonArray } ?: JsonArray(emptyList())

/** Artist names as text, from a string or an array of strings or {name} objects. */
internal fun JsonObject.names(vararg keys: String): String? {
    for (k in keys) {
        when (val v = this[k]) {
            is JsonPrimitive -> v.contentOrNullSafe()?.let { return it }
            is JsonArray -> {
                val parts =
                    v.mapNotNull { item ->
                        when (item) {
                            is JsonPrimitive -> item.contentOrNullSafe()
                            is JsonObject -> item.text("name", "title")
                            else -> null
                        }
                    }
                if (parts.isNotEmpty()) return parts.joinToString(", ")
            }
            else -> {}
        }
    }
    return null
}

internal fun jsonStrings(values: List<String>): JsonArray = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
