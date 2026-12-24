package com.auvalys.music.feature.backup

import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.db.PlaylistEntity
import com.auvalys.music.core.db.PlaylistSongEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.core.db.SearchQueryEntity
import com.auvalys.music.core.db.SongEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Fake times of the fixtures (tools/migrate/make_fixtures.py). */
internal const val T0 = 1_795_900_000_000L
internal const val MIN = 60_000L

/** The old database through JDBC (sqlite-jdbc, test only), like [AndroidOldDb] in the app. */
internal class JdbcOldDb(file: File) : OldDb, AutoCloseable {
    private val con: Connection = DriverManager.getConnection("jdbc:sqlite:" + file.absolutePath)

    override fun columns(table: String): Set<String>? = rows("PRAGMA table_info(\"$table\")").mapNotNull { it["name"] as? String }.toSet().takeIf { it.isNotEmpty() }

    override fun rows(sql: String, args: List<String>): List<Map<String, Any?>> =
        con.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setString(i + 1, a) }
            st.executeQuery().use { rs ->
                val md = rs.metaData
                val out = ArrayList<Map<String, Any?>>()
                while (rs.next()) {
                    val row = HashMap<String, Any?>()
                    for (i in 1..md.columnCount) {
                        row[md.getColumnLabel(i)] =
                            when (val v = rs.getObject(i)) {
                                is Int -> v.toLong()
                                is Long, is Double, is String -> v
                                is Float -> v.toDouble()
                                else -> null
                            }
                    }
                    out += row
                }
                out
            }
        }

    override fun userVersion(): Int = (rows("PRAGMA user_version").firstOrNull()?.values?.firstOrNull() as? Long)?.toInt() ?: 0

    fun exec(sql: String) {
        con.createStatement().use { it.execute(sql) }
    }

    override fun close() = con.close()
}

internal object Fixtures {
    fun tempDir(): File = Files.createTempDirectory("auralys-move").toFile().apply { deleteOnExit() }

    fun bytes(path: String): ByteArray? = Fixtures::class.java.classLoader!!.getResourceAsStream(path)?.use { it.readBytes() }

    /** A fresh copy of a fixture database (with its log files when it has them) in a new temp folder. */
    fun copy(name: String, withLog: Boolean = true): File {
        val dir = tempDir()
        for (suffix in listOf("", "-wal", "-shm")) {
            if (suffix.isNotEmpty() && !withLog) continue
            val b = bytes("migrate/$name/song.db$suffix") ?: continue
            File(dir, "song.db$suffix").writeBytes(b)
        }
        return File(dir, "song.db")
    }

    fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** An old backup ZIP in the old app's entry order; the settings entry holds made-up bytes only. */
    fun oldBackupZip(name: String = "v38", aliases: String = "{\"UCfake00000000000000002\":\"Artis Kedua\"}", settings: ByteArray = FAKE_SETTINGS): ByteArray =
        zip(
            listOf(OLD_SETTINGS_ENTRY to settings, OldBackupZip.ALIASES to aliases.toByteArray()) +
                listOf("", "-wal", "-shm").mapNotNull { s -> bytes("migrate/$name/song.db$s")?.let { "song.db$s" to it } },
        )

    const val OLD_SETTINGS_ENTRY = "settings.preferences_pb"
    val FAKE_SETTINGS = "made-up test bytes, not a settings store".toByteArray()
}

/** Auvalys's database as plain maps, for the tests. */
internal class FakeTarget : MigrateTarget {
    val songs = LinkedHashMap<String, SongEntity>()
    val artists = LinkedHashMap<String, ArtistEntity>()
    val albums = LinkedHashMap<String, AlbumEntity>()
    val podcasts = LinkedHashMap<String, PodcastEntity>()
    val playlists = LinkedHashMap<String, PlaylistEntity>()
    val entries = LinkedHashMap<String, MutableList<PlaylistSongEntity>>()
    val plays = ArrayList<PlayEventEntity>()
    val removed = HashSet<String>()
    val lyrics = LinkedHashMap<String, LyricsEntity>()
    val searches = LinkedHashMap<String, SearchQueryEntity>()
    val recognitions = ArrayList<RecognitionEntity>()
    val downloads = HashMap<String, String>()
    var aliasMap: Map<String, String>? = LinkedHashMap()

    /** Transactions started so far; the one after [failAt] fails before it writes anything. */
    var transactions = 0
    var failAt = Int.MAX_VALUE

    fun playlistByTitle(title: String) = playlists.values.filter { it.title == title }

    fun songIdsOf(playlistId: String) = entries[playlistId].orEmpty().sortedBy { it.position }.map { it.songId }

    override suspend fun <T> transaction(block: suspend () -> T): T {
        if (transactions >= failAt) throw IllegalStateException("simulated failure")
        transactions++
        return block()
    }

    override suspend fun songs(ids: List<String>) = ids.mapNotNull { songs[it] }

    override suspend fun upsertSongs(songs: List<SongEntity>) {
        for (s in songs) this.songs[s.id] = s
    }

    override suspend fun insertSongsIfAbsent(songs: List<SongEntity>) {
        for (s in songs) this.songs.putIfAbsent(s.id, s)
    }

    override suspend fun phoneSongs() = songs.values.filter { it.id.startsWith("local:") }

    override suspend fun artists(ids: List<String>) = ids.mapNotNull { artists[it] }

    override suspend fun upsertArtists(artists: List<ArtistEntity>) {
        for (a in artists) this.artists[a.id] = a
    }

    override suspend fun insertArtistsIfAbsent(artists: List<ArtistEntity>) {
        for (a in artists) this.artists.putIfAbsent(a.id, a)
    }

    override suspend fun albums(ids: List<String>) = ids.mapNotNull { albums[it] }

    override suspend fun upsertAlbums(albums: List<AlbumEntity>) {
        for (a in albums) this.albums[a.id] = a
    }

    override suspend fun podcasts(ids: List<String>) = ids.mapNotNull { podcasts[it] }

    override suspend fun upsertPodcasts(podcasts: List<PodcastEntity>) {
        for (p in podcasts) this.podcasts[p.id] = p
    }

    override suspend fun playlists() = playlists.values.toList()

    override suspend fun playlistSongIds(playlistId: String) = songIdsOf(playlistId)

    override suspend fun insertPlaylist(playlist: PlaylistEntity, entries: List<PlaylistSongEntity>) {
        if (playlist.id in playlists) return
        playlists[playlist.id] = playlist
        this.entries[playlist.id] = entries.toMutableList()
    }

    override suspend fun playKeys(startTimes: List<Long>): Set<String> {
        val times = startTimes.toSet()
        return plays.filter { it.startedAt in times }.mapTo(HashSet()) { it.songId + "@" + it.startedAt }
    }

    override suspend fun removedPlays(songIds: List<String>): Set<String> = removed.filterTo(HashSet()) { r -> songIds.any { r.startsWith("$it@") } }

    override suspend fun insertPlays(plays: List<PlayEventEntity>) {
        this.plays += plays
    }

    override suspend fun addPlays(songId: String, count: Int, ms: Long, lastAt: Long) {
        val s = songs[songId] ?: return
        songs[songId] = s.copy(playCount = s.playCount + count, totalPlayMs = s.totalPlayMs + ms, lastPlayedAt = maxOf(s.lastPlayedAt ?: 0L, lastAt))
    }

    override suspend fun lyrics(songIds: List<String>) = songIds.mapNotNull { lyrics[it] }

    override suspend fun upsertLyrics(lyrics: List<LyricsEntity>) {
        for (l in lyrics) this.lyrics[l.songId] = l
    }

    override suspend fun searchQueries() = searches.keys.toList()

    override suspend fun oldestSearch() = searches.values.minOfOrNull { it.usedAt }

    override suspend fun insertSearches(searches: List<SearchQueryEntity>): Int = searches.count { this.searches.putIfAbsent(it.query, it) == null }

    override suspend fun recognitionKeys() = recognitions.mapTo(HashSet()) { MigrateRules.recognitionKey(it.recognizedAt, it.title) }

    override suspend fun insertRecognitions(rows: List<RecognitionEntity>) {
        recognitions += rows
    }

    override suspend fun downloadStates(songIds: List<String>) = songIds.mapNotNull { id -> downloads[id]?.let { id to it } }.toMap()

    override suspend fun aliases() = aliasMap

    override suspend fun saveAliases(aliases: Map<String, String>) {
        aliasMap = LinkedHashMap(aliases)
    }
}
