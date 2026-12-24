package com.auvalys.music.feature.backup

/*
 * Reading the old Auralys database (FEATURES 30.7). Written from zero; the layout was learned only from a backup file's
 * own schema and rows. Older releases have fewer tables and columns, so every column is read by name and a missing one
 * gives its default. Big tables are read in pages by rowid, never all at once.
 */

/** Read access to the copy of the old database: Android's SQLite in the app, JDBC in the tests. */
internal interface OldDb {
    /** Column names of [table], or null when the table does not exist. */
    fun columns(table: String): Set<String>?

    /** The rows of [sql] (keep them few with LIMIT). Values are Long, Double, String or null; blobs read as null. */
    fun rows(sql: String, args: List<String> = emptyList()): List<Map<String, Any?>>

    fun userVersion(): Int
}

internal data class OldSong(
    val id: String,
    val title: String,
    val durationSec: Int?,
    val thumbnailUrl: String?,
    val albumId: String?,
    val albumName: String?,
    val explicit: Boolean,
    val liked: Boolean,
    val likedAt: Long?,
    /** When it was put in the library, null = not in the library. */
    val inLibraryAt: Long?,
    /** The old app had it downloaded (the file itself cannot move). */
    val downloaded: Boolean,
    /** A music file on the old phone, not a YouTube song. */
    val phone: Boolean,
    val lyricsOffsetMs: Int,
    val romanize: Boolean,
    val uploaded: Boolean,
    val video: Boolean,
    val episode: Boolean,
)

internal data class OldArtist(val id: String, val name: String, val thumbnailUrl: String?, val savedAt: Long?, val phone: Boolean, val podcastChannel: Boolean)

internal data class OldAlbum(
    val id: String,
    val title: String,
    val playlistId: String?,
    val year: Int?,
    val thumbnailUrl: String?,
    val songCount: Int?,
    val savedAt: Long?,
    val uploaded: Boolean,
    val phone: Boolean,
)

internal data class OldPodcast(val id: String, val title: String, val author: String?, val thumbnailUrl: String?, val channelId: String?, val savedAt: Long?)

internal data class OldPlaylist(
    val id: String,
    val name: String,
    /** YouTube playlist id (without "VL"); null for the user's own lists made in the app. */
    val remoteId: String?,
    val createdAt: Long?,
    val updatedAt: Long?,
    val editable: Boolean,
    val savedAt: Long?,
    val remoteSongCount: Int?,
    val thumbnailUrl: String?,
)

internal data class OldEntry(val songId: String, val setVideoId: String?)

/** One play of the history; [playTime] in the unit the old database used (see [EventInfo.seconds]). */
internal data class OldEvent(val songId: String, val timestamp: Long?, val playTime: Long)

internal data class OldLyrics(val songId: String, val text: String, val provider: String?)

internal data class OldRecognition(
    val recognizedAt: Long?,
    val title: String,
    val artist: String,
    val album: String?,
    val coverUrl: String?,
    val coverLargeUrl: String?,
    val genre: String?,
    val released: String?,
    val label: String?,
    val shazamUrl: String?,
    val appleUrl: String?,
    val spotifyUrl: String?,
    val isrc: String?,
    val videoId: String?,
)

/** Size of the history and the unit of its play times. */
internal data class EventInfo(val count: Long, val maxPlayTime: Long?) {
    /** Play times are ms; only when every one is under an hour as a number are they read as seconds. */
    val seconds: Boolean get() = count > 0 && maxPlayTime != null && maxPlayTime < 3_600

    companion object {
        val NONE = EventInfo(0, null)
    }
}

/** What a backup holds, per group (the summary sheet). */
internal data class OldSummary(
    val playlists: Int,
    val liked: Int,
    val library: Int,
    val plays: Int,
    val albums: Int,
    val artists: Int,
    val podcasts: Int,
    val lyrics: Int,
    val searches: Int,
    val recognized: Int,
    val downloaded: Int,
) {
    fun count(g: MigrateGroup): Int =
        when (g) {
            MigrateGroup.PLAYLISTS -> playlists
            MigrateGroup.LIKED -> liked
            MigrateGroup.LIBRARY -> library
            MigrateGroup.HISTORY -> plays
            MigrateGroup.SAVED -> albums + artists + podcasts
            MigrateGroup.LYRICS -> lyrics
            MigrateGroup.SEARCHES -> searches
            MigrateGroup.RECOGNIZED -> recognized
        }

    val isEmpty: Boolean get() = MigrateGroup.entries.all { count(it) == 0 } && downloaded == 0
}

/** Totals used for the progress bar. */
internal data class OldSizes(val songs: Long, val entries: Long, val lyrics: Long)

internal class AuralysReader(private val db: OldDb) {
    private val columnCache = HashMap<String, Set<String>>()

    /** The columns of [table]; empty when the table is missing. */
    fun cols(table: String): Set<String> = columnCache.getOrPut(table) { db.columns(table).orEmpty() }

    fun has(table: String): Boolean = cols(table).isNotEmpty()

    /** An old Auralys database: its song and playlist tables are there. */
    fun isOldAuralys(): Boolean = "id" in cols("song") && "title" in cols("song") && "id" in cols("playlist")

    fun userVersion(): Int = runCatching { db.userVersion() }.getOrDefault(0)

    // ---- the summary

    fun summary(): OldSummary {
        val song = cols("song")
        val likedWhere = likedSql()
        val liked = likedWhere?.let { count("song", it) } ?: 0
        val library =
            if ("inLibrary" in song) count("song", "\"inLibrary\" IS NOT NULL" + (likedWhere?.let { " AND NOT ($it)" } ?: "")) else 0
        val info = eventInfo()
        val playMin = if (info.seconds) MigrateRules.MIN_PLAY_MS / 1000 else MigrateRules.MIN_PLAY_MS
        val plays = if (info.count > 0) count("event", "\"playTime\" >= $playMin") else 0
        val albums = savedWhere("album")?.let { count("album", it + " AND NOT " + trueSql("album", "isLocal")) } ?: 0
        val artists = if ("bookmarkedAt" in cols("artist")) count("artist", "\"bookmarkedAt\" IS NOT NULL AND NOT " + trueSql("artist", "isLocal")) else 0
        val podcasts = if ("bookmarkedAt" in cols("podcast")) count("podcast", "\"bookmarkedAt\" IS NOT NULL AND \"id\" LIKE 'MPSP%'") else 0
        val lyrics = if ("lyrics" in cols("lyrics")) count("lyrics", "length(\"lyrics\") BETWEEN 1 AND $MAX_LYRICS") else 0
        val searches = if ("query" in cols("search_history")) count("search_history", null) else 0
        val recognized = if ("title" in cols("recognition_history")) count("recognition_history", null) else 0
        val downloadedWhere = downloadedSql()
        val downloaded = downloadedWhere?.let { count("song", "($it) AND NOT ${trueSql("song", "isLocal")}") } ?: 0
        return OldSummary(
            playlists = playlists().count(MigrateRules::movable),
            liked = liked,
            library = library,
            plays = plays,
            albums = albums,
            artists = artists,
            podcasts = podcasts,
            lyrics = lyrics,
            searches = searches,
            recognized = recognized,
            downloaded = downloaded,
        )
    }

    fun sizes(): OldSizes =
        OldSizes(
            songs = countLong("song", null),
            entries = if (has("playlist_song_map")) countLong("playlist_song_map", null) else 0,
            lyrics = if (has("lyrics")) countLong("lyrics", null) else 0,
        )

    // ---- songs and artists

    fun songPages(size: Int = PAGE): Sequence<List<OldSong>> {
        val c = cols("song")
        if ("id" !in c) return emptySequence()
        val select =
            sel(
                "song", "id", "title", "duration", "thumbnailUrl", "albumId", "albumName", "explicit", "liked", "likedDate", "inLibrary",
                "dateDownload", "isDownloaded", "isLocal", "lyricsOffset", "romanizeLyrics", "isUploaded", "isVideo", "isEpisode",
            )
        val hasLiked = "liked" in c
        return pages("song", select, null, size).map { rows ->
            rows.mapNotNull { r ->
                val id = r.str("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val likedAt = MigrateRules.ms(r.long("likedDate"))
                OldSong(
                    id = id,
                    title = r.str("title").orEmpty().trim(),
                    durationSec = MigrateRules.durationSec(r.long("duration")),
                    thumbnailUrl = r.str("thumbnailUrl"),
                    albumId = r.str("albumId")?.trim()?.takeIf { it.isNotEmpty() },
                    albumName = r.str("albumName")?.trim()?.takeIf { it.isNotEmpty() },
                    explicit = r.bool("explicit", false),
                    liked = if (hasLiked) r.bool("liked", false) else likedAt != null,
                    likedAt = likedAt,
                    inLibraryAt = MigrateRules.ms(r.long("inLibrary")),
                    downloaded = r.bool("isDownloaded", false) || r.long("dateDownload") != null,
                    phone = r.bool("isLocal", false),
                    lyricsOffsetMs = (r.long("lyricsOffset") ?: 0L).coerceIn(-MigrateRules.MAX_OFFSET_MS.toLong(), MigrateRules.MAX_OFFSET_MS.toLong()).toInt(),
                    romanize = r.bool("romanizeLyrics", true),
                    uploaded = r.bool("isUploaded", false),
                    video = r.bool("isVideo", false),
                    episode = r.bool("isEpisode", false),
                )
            }
        }
    }

    /** The artist ids of each song, in the song's order. */
    fun songArtists(songIds: List<String>): Map<String, List<String>> {
        val c = cols("song_artist_map")
        if ("songId" !in c || "artistId" !in c || songIds.isEmpty()) return emptyMap()
        val order = if ("position" in c) "\"songId\", \"position\", rowid" else "\"songId\", rowid"
        val out = LinkedHashMap<String, MutableList<String>>()
        for (part in songIds.distinct().chunked(ARGS)) {
            val rows = db.rows("SELECT \"songId\", \"artistId\" FROM \"song_artist_map\" WHERE \"songId\" IN (${marks(part.size)}) ORDER BY $order", part)
            for (r in rows) {
                val s = r.str("songId") ?: continue
                val a = r.str("artistId")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val list = out.getOrPut(s) { ArrayList() }
                if (a !in list) list += a
            }
        }
        return out
    }

    fun artists(): Map<String, OldArtist> {
        if ("id" !in cols("artist")) return emptyMap()
        val select = sel("artist", "id", "name", "thumbnailUrl", "bookmarkedAt", "isLocal", "isPodcastChannel")
        val out = HashMap<String, OldArtist>()
        for (rows in pages("artist", select, null, PAGE)) {
            for (r in rows) {
                val id = r.str("id")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                out[id] = OldArtist(id, r.str("name").orEmpty().trim(), r.str("thumbnailUrl"), MigrateRules.ms(r.long("bookmarkedAt")), r.bool("isLocal", false), r.bool("isPodcastChannel", false))
            }
        }
        return out
    }

    // ---- albums and podcasts

    fun savedAlbums(): List<OldAlbum> {
        val where = savedWhere("album") ?: return emptyList()
        val select = sel("album", "id", "title", "playlistId", "year", "thumbnailUrl", "songCount", "bookmarkedAt", "likedDate", "isUploaded", "isLocal")
        return pages("album", select, where, PAGE).flatMap { rows ->
            rows.mapNotNull { r ->
                val id = r.str("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                OldAlbum(
                    id = id,
                    title = r.str("title").orEmpty().trim(),
                    playlistId = r.str("playlistId")?.takeIf { it.isNotBlank() },
                    year = r.long("year")?.takeIf { it in 1..9999 }?.toInt(),
                    thumbnailUrl = r.str("thumbnailUrl"),
                    songCount = r.long("songCount")?.takeIf { it > 0 }?.toInt(),
                    savedAt = MigrateRules.earliest(MigrateRules.ms(r.long("bookmarkedAt")), MigrateRules.ms(r.long("likedDate"))),
                    uploaded = r.bool("isUploaded", false),
                    phone = r.bool("isLocal", false),
                )
            }
        }.toList()
    }

    /** The artist ids of each album, in the album's order. */
    fun albumArtists(albumIds: List<String>): Map<String, List<String>> {
        val c = cols("album_artist_map")
        if ("albumId" !in c || "artistId" !in c || albumIds.isEmpty()) return emptyMap()
        val order = if ("order" in c) "\"albumId\", \"order\", rowid" else "\"albumId\", rowid"
        val out = LinkedHashMap<String, MutableList<String>>()
        for (part in albumIds.distinct().chunked(ARGS)) {
            for (r in db.rows("SELECT \"albumId\", \"artistId\" FROM \"album_artist_map\" WHERE \"albumId\" IN (${marks(part.size)}) ORDER BY $order", part)) {
                val a = r.str("albumId") ?: continue
                val id = r.str("artistId")?.takeIf { it.isNotBlank() } ?: continue
                out.getOrPut(a) { ArrayList() } += id
            }
        }
        return out
    }

    fun savedPodcasts(): List<OldPodcast> {
        if ("bookmarkedAt" !in cols("podcast")) return emptyList()
        val select = sel("podcast", "id", "title", "author", "thumbnailUrl", "channelId", "bookmarkedAt")
        return pages("podcast", select, "\"bookmarkedAt\" IS NOT NULL", PAGE).flatMap { rows ->
            rows.mapNotNull { r ->
                val id = r.str("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                OldPodcast(id, r.str("title").orEmpty().trim(), r.str("author")?.takeIf { it.isNotBlank() }, r.str("thumbnailUrl"), r.str("channelId")?.takeIf { it.isNotBlank() }, MigrateRules.ms(r.long("bookmarkedAt")))
            }
        }.toList()
    }

    // ---- playlists

    fun playlists(): List<OldPlaylist> {
        if ("id" !in cols("playlist")) return emptyList()
        val select = sel("playlist", "id", "name", "browseId", "createdAt", "lastUpdateTime", "isEditable", "bookmarkedAt", "remoteSongCount", "thumbnailUrl")
        return pages("playlist", select, null, PAGE).flatMap { rows ->
            rows.mapNotNull { r ->
                val id = r.str("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                OldPlaylist(
                    id = id,
                    name = r.str("name").orEmpty().trim(),
                    remoteId = r.str("browseId")?.trim()?.removePrefix("VL")?.takeIf { it.isNotEmpty() },
                    createdAt = MigrateRules.ms(r.long("createdAt")),
                    updatedAt = MigrateRules.ms(r.long("lastUpdateTime")),
                    editable = r.bool("isEditable", true),
                    savedAt = MigrateRules.ms(r.long("bookmarkedAt")),
                    remoteSongCount = r.long("remoteSongCount")?.takeIf { it >= 0 }?.toInt(),
                    thumbnailUrl = r.str("thumbnailUrl"),
                )
            }
        }.toList()
    }

    /** The songs of a playlist in its order. */
    fun playlistEntries(playlistId: String): List<OldEntry> {
        val c = cols("playlist_song_map")
        if ("playlistId" !in c || "songId" !in c) return emptyList()
        val order = if ("position" in c) "\"position\", rowid" else "rowid"
        val setId = if ("setVideoId" in c) "\"setVideoId\"" else "NULL AS \"setVideoId\""
        val out = ArrayList<OldEntry>()
        var offset = 0
        while (true) {
            val rows = db.rows("SELECT \"songId\", $setId FROM \"playlist_song_map\" WHERE \"playlistId\" = ? ORDER BY $order LIMIT $PAGE OFFSET $offset", listOf(playlistId))
            rows.mapNotNullTo(out) { r -> r.str("songId")?.takeIf { it.isNotBlank() }?.let { OldEntry(it, r.str("setVideoId")?.takeIf { s -> s.isNotBlank() }) } }
            if (rows.size < PAGE) break
            offset += PAGE
        }
        return out
    }

    /** Every song id that sits in one of [playlistIds]. */
    fun playlistSongIds(playlistIds: List<String>): Set<String> {
        val c = cols("playlist_song_map")
        if ("playlistId" !in c || "songId" !in c || playlistIds.isEmpty()) return emptySet()
        val out = HashSet<String>()
        for (part in playlistIds.distinct().chunked(ARGS)) {
            db.rows("SELECT DISTINCT \"songId\" FROM \"playlist_song_map\" WHERE \"playlistId\" IN (${marks(part.size)})", part).mapNotNullTo(out) { it.str("songId") }
        }
        return out
    }

    // ---- history

    fun eventInfo(): EventInfo {
        val c = cols("event")
        if ("songId" !in c || "timestamp" !in c || "playTime" !in c) return EventInfo.NONE
        val r = db.rows("SELECT COUNT(*) AS n, MAX(\"playTime\") AS m FROM \"event\"").firstOrNull() ?: return EventInfo.NONE
        return EventInfo(r.long("n") ?: 0, r.long("m"))
    }

    fun eventSongIds(): Set<String> {
        if ("songId" !in cols("event")) return emptySet()
        return db.rows("SELECT DISTINCT \"songId\" FROM \"event\"").mapNotNullTo(HashSet()) { it.str("songId") }
    }

    fun eventPages(size: Int = PAGE): Sequence<List<OldEvent>> {
        val c = cols("event")
        if ("songId" !in c || "timestamp" !in c || "playTime" !in c) return emptySequence()
        return pages("event", "\"songId\", \"timestamp\", \"playTime\"", null, size).map { rows ->
            rows.mapNotNull { r -> r.str("songId")?.let { OldEvent(it, r.long("timestamp"), r.long("playTime") ?: 0L) } }
        }
    }

    // ---- lyrics, searches, recognition

    fun lyricsPages(size: Int = LYRICS_PAGE): Sequence<List<OldLyrics>> {
        val c = cols("lyrics")
        if ("id" !in c || "lyrics" !in c) return emptySequence()
        val select = sel("lyrics", "id", "lyrics", "provider")
        return pages("lyrics", select, "length(\"lyrics\") BETWEEN 1 AND $MAX_LYRICS", size).map { rows ->
            rows.mapNotNull { r ->
                val id = r.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                OldLyrics(id, r.str("lyrics") ?: return@mapNotNull null, r.str("provider"))
            }
        }
    }

    /** Search queries, newest first. */
    fun searches(): List<String> {
        if ("query" !in cols("search_history")) return emptyList()
        return db.rows("SELECT \"query\" FROM \"search_history\" ORDER BY rowid DESC LIMIT 5000").mapNotNull { it.str("query") }
    }

    fun recognitions(): List<OldRecognition> {
        if ("title" !in cols("recognition_history")) return emptyList()
        val select =
            sel(
                "recognition_history", "title", "artist", "album", "coverArtUrl", "coverArtHqUrl", "genre", "releaseDate", "label", "shazamUrl",
                "appleMusicUrl", "spotifyUrl", "isrc", "youtubeVideoId", "recognizedAt",
            )
        return pages("recognition_history", select, null, PAGE).flatMap { rows ->
            rows.mapNotNull { r ->
                val title = r.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                OldRecognition(
                    recognizedAt = MigrateRules.ms(r.long("recognizedAt")),
                    title = title,
                    artist = r.str("artist").orEmpty().trim(),
                    album = r.str("album")?.takeIf { it.isNotBlank() },
                    coverUrl = r.str("coverArtUrl"),
                    coverLargeUrl = r.str("coverArtHqUrl"),
                    genre = r.str("genre")?.takeIf { it.isNotBlank() },
                    released = r.str("releaseDate")?.takeIf { it.isNotBlank() },
                    label = r.str("label")?.takeIf { it.isNotBlank() },
                    shazamUrl = r.str("shazamUrl"),
                    appleUrl = r.str("appleMusicUrl"),
                    spotifyUrl = r.str("spotifyUrl"),
                    isrc = r.str("isrc")?.takeIf { it.isNotBlank() },
                    videoId = r.str("youtubeVideoId")?.takeIf { it.isNotBlank() },
                )
            }
        }.toList()
    }

    // ---- helpers

    /** The select list: each wanted column, or NULL under its name when this database has no such column. */
    private fun sel(table: String, vararg wanted: String): String {
        val c = cols(table)
        return wanted.joinToString(", ") { if (it in c) "\"$it\"" else "NULL AS \"$it\"" }
    }

    /** Rows of [table] page by page in rowid order. */
    private fun pages(table: String, select: String, where: String?, size: Int): Sequence<List<Map<String, Any?>>> =
        sequence {
            var after: Long? = null
            while (true) {
                val cond = listOfNotNull(after?.let { "rowid > $it" }, where?.let { "($it)" }).joinToString(" AND ")
                val sql = "SELECT rowid AS \"_rid\", $select FROM \"$table\"" + (if (cond.isEmpty()) "" else " WHERE $cond") + " ORDER BY rowid LIMIT $size"
                val rows = db.rows(sql)
                if (rows.isEmpty()) break
                yield(rows)
                if (rows.size < size) break
                after = rows.last().long("_rid") ?: break
            }
        }

    private fun count(table: String, where: String?): Int = countLong(table, where).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private fun countLong(table: String, where: String?): Long {
        if (!has(table)) return 0
        return runCatching {
            db.rows("SELECT COUNT(*) AS n FROM \"$table\"" + (where?.let { " WHERE $it" } ?: "")).firstOrNull()?.long("n") ?: 0L
        }.getOrDefault(0L)
    }

    /** A true flag; old releases stored flags added later as the text 'true' / 'false'. False when the column is missing. */
    private fun trueSql(table: String, column: String): String = if (column in cols(table)) "(\"$column\" = 1 OR \"$column\" = 'true')" else "0"

    private fun likedSql(): String? {
        val c = cols("song")
        return when {
            "liked" in c -> trueSql("song", "liked")
            "likedDate" in c -> "\"likedDate\" IS NOT NULL"
            else -> null
        }
    }

    private fun downloadedSql(): String? {
        val c = cols("song")
        val parts = listOfNotNull(if ("isDownloaded" in c) trueSql("song", "isDownloaded") else null, if ("dateDownload" in c) "\"dateDownload\" IS NOT NULL" else null)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" OR ")
    }

    private fun savedWhere(table: String): String? {
        val c = cols(table)
        val parts = listOfNotNull(if ("bookmarkedAt" in c) "\"bookmarkedAt\" IS NOT NULL" else null, if ("likedDate" in c) "\"likedDate\" IS NOT NULL" else null)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" OR ", "(", ")")
    }

    private fun marks(n: Int) = List(n) { "?" }.joinToString(",")

    companion object {
        const val PAGE = 500
        const val LYRICS_PAGE = 100

        /** Query arguments per statement (old phones allow 999). */
        private const val ARGS = 500

        /** Longer lyrics are left behind (a row must fit the phone's cursor window). */
        const val MAX_LYRICS = 400_000
    }
}

internal fun Map<String, Any?>.str(k: String): String? =
    when (val v = this[k]) {
        is String -> v
        is Long, is Int -> v.toString()
        else -> null
    }

internal fun Map<String, Any?>.long(k: String): Long? =
    when (val v = this[k]) {
        is Long -> v
        is Int -> v.toLong()
        is Double -> v.toLong()
        is Float -> v.toLong()
        is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.toLong()
        else -> null
    }

/** Flags: 1/0, or the texts 'true' / 'false' that old releases stored for flags added later. */
internal fun Map<String, Any?>.bool(k: String, default: Boolean): Boolean =
    when (val v = this[k]) {
        is Long -> v != 0L
        is Int -> v != 0
        is Double -> v != 0.0
        is String ->
            when (v.trim().lowercase()) {
                "1", "true" -> true
                "0", "false" -> false
                else -> default
            }
        else -> default
    }
