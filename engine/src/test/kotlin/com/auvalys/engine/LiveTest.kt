package com.auvalys.engine

import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import com.auvalys.engine.stream.choose
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Talks to the real YouTube; runs only with `-Plive=true`. */
class LiveTest {
    private val yt = YouTubeMusic()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("auvalys.live") == "true")

    @Test
    fun searchThenPlay() =
        runBlocking {
            val songs = yt.search("tulus hati hati di jalan", SearchFilter.SONGS).shelves.first().items.filterIsInstance<Track>()
            assertTrue(songs.isNotEmpty())
            val song = songs.first()
            println("song: ${song.title} - ${song.artistNames} (${song.durationSec}s)")
            val set = yt.stream(song.videoId)
            val format = assertNotNull(set.choose())
            println("stream: ${set.clientName} itag ${format.itag} ${format.mimeType} ${format.bitrate / 1000} kbps, loudness ${set.loudnessDb}")
            val req = Request.Builder().url(format.url + "&range=0-262143").header("User-Agent", set.userAgent).build()
            val bytes = yt.innerTube.http.newCall(req).execute().use { it.body!!.bytes() }
            println("downloaded ${bytes.size} bytes")
            assertTrue(bytes.size == 262144)
        }

    /** How a player reads: one request with a Range header for the whole file. Prints the speed. */
    @Test
    fun wholeSongInOneRequest() =
        runBlocking {
            for (opus in listOf(true, false)) {
                val set = yt.stream("E7kHvjvU6JY")
                val format = assertNotNull(set.choose(preferOpus = opus))
                val req = Request.Builder().url(format.url).header("User-Agent", set.userAgent).header("Range", "bytes=0-").build()
                val start = System.nanoTime()
                val (code, size) = yt.innerTube.http.newCall(req).execute().use { it.code to it.body!!.bytes().size }
                val secs = (System.nanoTime() - start) / 1e9
                println("whole song itag ${format.itag}: HTTP $code, ${size / 1024} KB of ${format.contentLength?.div(1024)} KB in ${"%.1f".format(secs)} s")
                assertTrue(code == 206 || code == 200)
                assertTrue(size.toLong() == format.contentLength)
            }
        }

    @Test
    fun streamsForSeveralSongs() =
        runBlocking {
            for (id in listOf("kJQP7kiw5Fk", "fJ9rUzIMcZQ", "JGwWNGJdvx8", "qrnJL6P-QqQ", "5F28ye50-Kc")) {
                val set = yt.stream(id)
                println("$id -> ${set.clientName}, ${set.formats.size} formats, best ${set.choose()?.itag}")
                assertTrue(set.formats.isNotEmpty())
            }
        }

    @Test
    fun pages() =
        runBlocking {
            val home = yt.home()
            println("home: ${home.shelves.size} shelves, chips ${home.chips.map { it.title }}")
            assertTrue(home.shelves.isNotEmpty())
            home.continuation?.let { println("home more: ${yt.homeMore(it).shelves.size} shelves") }

            val album = yt.album("MPREb_7FNmIeIV9kf")
            println("album: ${album.album.title}, ${album.tracks.size} tracks, ${album.playlistId}")
            assertTrue(album.tracks.isNotEmpty())

            val artist = yt.artist("UC_DHlXllTSMB8pTC38_leFg")
            println("artist: ${artist.artist.title}, shelves ${artist.shelves.map { it.title }}")

            val queue = yt.radio("E7kHvjvU6JY")
            println("radio: ${queue.tracks.size} songs, lyrics ${queue.lyricsBrowseId}")
            queue.continuation?.let { val (more, _) = yt.queueMore(it, queue.playlistId); println("radio more: ${more.size}") }
            queue.lyricsBrowseId?.let { println("lyrics: ${yt.lyrics(it)?.text?.take(60)}") }

            val songs = yt.search("tulus", SearchFilter.SONGS).shelves.first()
            songs.continuation?.let { println("search more: ${yt.searchMore(it).items.size}") }

            val featured = yt.search("lagu galau", SearchFilter.FEATURED_PLAYLISTS)
            println("featured playlists: ${featured.shelves.firstOrNull()?.items?.size}")

            println("suggestions: ${yt.suggestions("tul").queries}")
        }

    /** Explore, charts, podcasts and links: every answer the app reads without an account. */
    @Test
    fun explorePages() =
        runBlocking {
            val moods = yt.moods()
            println("moods: ${moods.map { "${it.title} (${it.moods.size})" }}")
            assertTrue(moods.isNotEmpty())
            val mood = moods.first().moods.first()
            val moodPage = yt.browsePage(mood.link.browseId!!, mood.link.params)
            println("mood ${mood.title}: ${moodPage.title}, ${moodPage.shelves.size} shelves")
            assertTrue(moodPage.shelves.isNotEmpty())

            val charts = yt.charts()
            println("charts: ${charts.title}, ${charts.shelves.map { it.title }}")
            assertTrue(charts.shelves.isNotEmpty())

            val releases = yt.newReleases()
            println("new releases: ${releases.size} albums, first ${releases.firstOrNull()?.title}")
            assertTrue(releases.isNotEmpty())

            val shows = yt.search("podcast", SearchFilter.PODCASTS).shelves.flatMap { it.items }.filterIsInstance<com.auvalys.engine.model.Playlist>()
            assertTrue(shows.isNotEmpty())
            val show = yt.podcast(shows.first().playlistId)
            println("podcast ${show.podcast.title}: ${show.episodes.size} episodes, first ${show.episodes.firstOrNull()?.durationSec}s")
            assertTrue(show.episodes.isNotEmpty())
            show.continuation?.let { println("podcast more: ${yt.podcastMore(it).first.size}") }

            val artist = yt.artist("UC_DHlXllTSMB8pTC38_leFg")
            artist.shelves.firstOrNull { it.more?.params != null }?.more?.let { more ->
                val page = yt.items(more.browseId!!, more.params)
                println("artist more: ${page.title}, ${page.items.size} items")
            }

            println("resolve channel: ${yt.resolveUrl("https://music.youtube.com/channel/UC_DHlXllTSMB8pTC38_leFg")}")
            val album = yt.album("MPREb_7FNmIeIV9kf")
            assertTrue(yt.albumIdOf(album.playlistId!!) == "MPREb_7FNmIeIV9kf")
            println("related: ${yt.related("E7kHvjvU6JY").map { it.title }}")
            println("song: ${yt.song("E7kHvjvU6JY")}")
            val many = yt.songs(listOf("E7kHvjvU6JY", "QRXJ2eUCaNc", "kJQP7kiw5Fk"))
            println("many ids: ${many.map { it.title }}")
            assertTrue(many.size == 3)
            println("details: ${yt.songDetails("E7kHvjvU6JY")?.views} views")
        }

    /** Video mode: an audio track's music video by search, and its video-only stream answering a range request. */
    @Test
    fun musicVideoOfASong() =
        runBlocking {
            for (q in listOf("tulus hati hati di jalan", "rick astley never gonna give you up", "dewa 19 kangen")) {
                val song = yt.search(q, SearchFilter.SONGS).shelves.first().items.filterIsInstance<Track>().first { !it.isVideo }
                val pick = yt.findMusicVideo(song)
                println("$q -> ${song.videoId} ${song.title} (${song.durationSec}s): video ${pick?.track?.videoId} '${pick?.track?.title}' by ${pick?.track?.artistNames} (${pick?.track?.durationSec}s, score ${pick?.score}, lead ${pick?.offsetMs})")
                if (pick == null) continue
                val (format, ua) = assertNotNull(yt.videoStream(pick.track.videoId))
                println("  video stream: itag ${format.itag} ${format.mimeType} ${format.width}x${format.height}")
                val req = Request.Builder().url(format.url + "&range=0-65535").header("User-Agent", ua).build()
                val code = yt.innerTube.http.newCall(req).execute().use { it.code }
                println("  range answer: $code")
                assertTrue(code == 200 || code == 206)
            }
        }
}
