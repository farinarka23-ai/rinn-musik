package com.auvalys.music.feature.playlists

import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.feature.social.Avatars
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/** One song of a shared playlist, as the server keeps it (contract b56 3.3). */
data class SharedSong(val id: String, val title: String, val artists: List<String>, val thumb: String?, val dur: Int?)

/** Who shared a playlist. [avatar] is a photo link of the app's server, already cleaned ([Avatars.clean]). */
data class SharedOwner(val id: String, val name: String, val username: String?, val avatar: String?)

/** A shared playlist (`GET /v1/playlists/{code}`). [count] and [dur] (seconds) come from the server, else the songs. */
data class SharedPlaylist(val code: String, val title: String, val owner: SharedOwner?, val songs: List<SharedSong>, val updated: Long, val count: Int, val dur: Long)

/** The answer of `POST /v1/playlists`: the code (and the server's link) of the shared copy. */
data class ShareUploaded(val code: String, val url: String?, val updated: Long)

/** One of the user's shared playlists (`GET /v1/users/me/playlists`). */
data class MyShared(val key: String, val code: String, val title: String, val count: Int, val updated: Long)

/**
 * What a shared playlist is on the wire (contract b56 3.3) and how the app reads and writes it. Every reader is
 * tolerant: a missing or null field gets its default, a field of the wrong type counts as missing, a song without a
 * valid id is dropped; covers are kept only as https links, photos only as links of the app's server. Pure, tested on
 * the JVM.
 */
internal object PlaylistShareJson {
    /** The most songs one shared playlist holds (the server's limit). */
    const val MAX_SONGS = 500

    /** Under the server's 256 KB body limit, with room for the JSON around the songs. */
    const val MAX_BODY_BYTES = 250_000

    const val MAX_TITLE = 80
    private const val MAX_SONG_TITLE = 200
    private const val MAX_ARTISTS = 3
    private const val MAX_ARTIST = 100
    private const val MAX_READ = 1_000_000

    /** The covers that stay when the body is too large (the 2 x 2 mosaic of the page and the preview picture). */
    private const val KEEP_COVERS = 4

    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")

    val json = Json { ignoreUnknownKeys = true }

    /** A song id the server takes (YouTube ids; never `local:...` files of the phone). */
    fun validId(id: String): Boolean = ID.matches(id)

    /**
     * The key of a stored playlist for the server: `local:<uuid>` becomes the uuid (36 characters of `[0-9a-f-]`); an id
     * that is already a valid key stays; anything else becomes `h` + 40 hex characters of its SHA-256, so the same
     * playlist always gets the same key (and the same link).
     */
    fun keyOf(playlistId: String): String {
        val bare = playlistId.removePrefix("local:")
        if (ID.matches(bare)) return bare
        val digest = MessageDigest.getInstance("SHA-256").digest(playlistId.toByteArray(Charsets.UTF_8))
        return "h" + digest.joinToString("") { "%02x".format(it) }.take(40)
    }

    /** The title as the server takes it: trimmed, one line, 1 to 80 characters ([fallback] when empty). */
    fun cleanTitle(title: String, fallback: String = "Playlist"): String {
        val t = title.replace(Regex("\\s+"), " ").trim()
        return (t.ifEmpty { fallback }).take(MAX_TITLE).trimEnd()
    }

    /** A song of the phone's library that other people cannot play: a file of this phone, or the user's own upload. */
    fun unshareable(song: SongEntity): Boolean = song.id.startsWith("local:") || song.uploaded || !validId(song.id)

    /** What can be said about a playlist before it is shared: how many songs go, how many stay behind and why. */
    data class Plan(val songs: List<SongEntity>, val skipped: Int, val capped: Int)

    /**
     * The songs of [all] that are shared, in order: phone files and own uploads are left out ([Plan.skipped]), a song
     * that is twice in the list goes once, and at most [MAX_SONGS] go ([Plan.capped] = how many after them stay).
     */
    fun plan(all: List<SongEntity>): Plan {
        var skipped = 0
        val seen = HashSet<String>()
        val ok = ArrayList<SongEntity>(minOf(all.size, MAX_SONGS))
        var over = 0
        for (s in all) {
            if (unshareable(s)) {
                skipped++
                continue
            }
            if (!seen.add(s.id)) continue
            if (ok.size < MAX_SONGS) ok += s else over++
        }
        return Plan(ok, skipped, over)
    }

    /** A song as the server takes it (the rules of room songs): null when its id is not one the server takes. */
    fun song(s: SongEntity): SharedSong? {
        if (!validId(s.id)) return null
        return SharedSong(
            id = s.id,
            title = s.title.trim().ifEmpty { s.id }.take(MAX_SONG_TITLE),
            artists = s.artistNames.split(", ").map { it.trim().take(MAX_ARTIST) }.filter { it.isNotEmpty() }.take(MAX_ARTISTS),
            thumb = httpsOnly(s.thumbnailUrl),
            dur = s.durationSec?.takeIf { it in 1..86_400 },
        )
    }

    /** The body of `POST /v1/playlists` and how many songs it holds. */
    class Snapshot(val body: String, val sent: Int)

    /**
     * The body of `POST /v1/playlists` for the songs of [plan]: `{"key","title","songs":[...]}`. When it would be larger
     * than [MAX_BODY_BYTES] (very long titles and cover links), the covers after the first four are left out, then songs
     * from the end until it fits. Null when no song can be shared.
     */
    fun snapshot(key: String, title: String, plan: Plan): Snapshot? {
        var songs = plan.songs.mapNotNull { song(it) }
        if (songs.isEmpty()) return null
        var body = body(key, title, songs)
        if (bytes(body) > MAX_BODY_BYTES) {
            songs = songs.mapIndexed { i, s -> if (i < KEEP_COVERS) s else s.copy(thumb = null) }
            body = body(key, title, songs)
        }
        while (bytes(body) > MAX_BODY_BYTES && songs.size > 1) {
            songs = songs.subList(0, (songs.size * 9 / 10).coerceIn(1, songs.size - 1))
            body = body(key, title, songs)
        }
        return Snapshot(body, songs.size)
    }

    private fun bytes(s: String): Int = s.toByteArray(Charsets.UTF_8).size

    private fun body(key: String, title: String, songs: List<SharedSong>): String =
        buildJsonObject {
            put("key", key)
            put("title", cleanTitle(title))
            put("songs", buildJsonArray { songs.forEach { add(songJson(it)) } })
        }.toString()

    private fun songJson(s: SharedSong): JsonObject =
        buildJsonObject {
            put("id", s.id)
            put("title", s.title)
            put("artists", buildJsonArray { s.artists.forEach { add(JsonPrimitive(it)) } })
            if (s.thumb != null) put("thumb", s.thumb) else put("thumb", JsonNull)
            if (s.dur != null) put("dur", s.dur) else put("dur", JsonNull)
        }

    // ---- reading the server's answers

    private fun obj(text: String?): JsonObject? {
        if (text.isNullOrBlank() || text.length > MAX_READ) return null
        return runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()

    /** A shared playlist; null when [text] is not one (no code, no songs array is fine: an empty list). */
    fun shared(text: String?): SharedPlaylist? {
        val o = obj(text) ?: return null
        val code = o.str("code")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 16 } ?: return null
        val songs = (o["songs"] as? JsonArray).orEmpty().mapNotNull { readSong(it) }.distinctBy { it.id }.take(MAX_SONGS)
        val owner = (o["owner"] as? JsonObject)?.let { readOwner(it) }
        // what is shown counts: the songs read (some may have been dropped); the server's figures only without songs
        val songsDur = songs.sumOf { (it.dur ?: 0).toLong() }
        val count = if (songs.isNotEmpty()) songs.size else o.long("count")?.toInt()?.coerceAtLeast(0) ?: 0
        val dur = if (songsDur > 0) songsDur else o.long("dur")?.coerceAtLeast(0) ?: 0L
        return SharedPlaylist(
            code = code,
            title = cleanTitle(o.str("title").orEmpty()),
            owner = owner,
            songs = songs,
            updated = o.long("updated")?.coerceAtLeast(0) ?: 0L,
            count = count,
            dur = dur,
        )
    }

    private fun readSong(e: JsonElement): SharedSong? {
        val o = e as? JsonObject ?: return null
        val id = o.str("id")?.trim()?.takeIf { validId(it) } ?: return null
        val artists =
            when (val a = o["artists"]) {
                is JsonArray -> a.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf { s -> s.isNotEmpty() }?.take(MAX_ARTIST) }
                is JsonPrimitive -> listOfNotNull(a.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_ARTIST))
                else -> emptyList()
            }
        return SharedSong(
            id = id,
            title = o.str("title")?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SONG_TITLE) ?: id,
            artists = artists.take(MAX_ARTISTS),
            thumb = httpsOnly(o.str("thumb")),
            dur = o.long("dur")?.toInt()?.takeIf { it in 1..86_400 },
        )
    }

    private fun readOwner(o: JsonObject): SharedOwner? {
        val id = o.str("id")?.trim().orEmpty()
        val name = o.str("name")?.trim()?.take(60).orEmpty()
        val username = o.str("username")?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }?.take(40)
        if (id.isEmpty() && name.isEmpty() && username == null) return null
        return SharedOwner(id = id.take(64), name = name.ifEmpty { username.orEmpty() }, username = username, avatar = Avatars.clean(o.str("avatar")))
    }

    /** The answer of `POST /v1/playlists`; null without a valid code. */
    fun uploaded(text: String?): ShareUploaded? {
        val o = obj(text) ?: return null
        val code = o.str("code")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 16 && it.all { c -> c.isLetterOrDigit() } } ?: return null
        return ShareUploaded(code, o.str("url")?.trim(), o.long("updated")?.coerceAtLeast(0) ?: 0L)
    }

    /** The list of `GET /v1/users/me/playlists` (a bare array, or `{"playlists":[...]}`); null when it is not one. */
    fun mine(text: String?): List<MyShared>? {
        if (text.isNullOrBlank() || text.length > MAX_READ) return null
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
        val items =
            when (root) {
                is JsonArray -> root
                is JsonObject -> root["playlists"] as? JsonArray ?: return null
                else -> return null
            }
        return items.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val key = o.str("key")?.takeIf { validId(it) } ?: return@mapNotNull null
            val code = o.str("code")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 16 } ?: return@mapNotNull null
            MyShared(key, code, o.str("title").orEmpty().take(MAX_TITLE), o.long("count")?.toInt()?.coerceAtLeast(0) ?: 0, o.long("updated")?.coerceAtLeast(0) ?: 0L)
        }.distinctBy { it.key }
    }

    /**
     * The features `GET /healthz` names (server 0.7.0: `{"features":[...]}`); an older server answers a plain "ok",
     * which names none (an empty set).
     */
    fun features(text: String?): Set<String> {
        val o = obj(text) ?: return emptySet()
        return (o["features"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
    }

    fun httpsOnly(url: String?): String? = url?.trim()?.takeIf { it.startsWith("https://") && it.length <= 500 && it.none { c -> c.isWhitespace() } }

    /** A name for a saved copy that no playlist in [taken] has yet: [title], else "[title] (2)", "(3)" ... */
    fun freeName(title: String, taken: Collection<String>): String {
        val base = title.trim().ifEmpty { "Playlist" }
        val used = taken.mapTo(HashSet()) { it.trim().lowercase() }
        if (base.lowercase() !in used) return base
        var n = 2
        while ("$base ($n)".lowercase() in used) n++
        return "$base ($n)"
    }
}
