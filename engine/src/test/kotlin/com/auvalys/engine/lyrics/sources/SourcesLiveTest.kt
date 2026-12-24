package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.lyrics.FindResult
import com.auvalys.engine.lyrics.FinderSettings
import com.auvalys.engine.lyrics.LyricsFinder
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.Rating
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Asks the real services; runs only with `-Plive=true`. Prints what each source gave. */
class SourcesLiveTest {
    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("auvalys.live") == "true")

    private val http = LyricsHttp(OkHttpClient())
    private val youtube = YouTubeMusic()

    private val tulus = SongQuery("Hati-Hati di Jalan", listOf("Tulus"), album = "Manusia", durationSec = 242)

    /** The song as YouTube Music has it (for the sources keyed by video id). */
    private fun tulusFromYouTube(): SongQuery =
        runBlocking {
            val t = youtube.search("tulus hati hati di jalan", com.auvalys.engine.model.SearchFilter.SONGS).shelves.first().items
                .filterIsInstance<com.auvalys.engine.model.Track>().first()
            SongQuery(t.title, t.artists.map { it.name }, t.album?.title, t.durationSec, t.videoId)
        }
    private val shape = SongQuery("Shape of You", listOf("Ed Sheeran"), album = "÷ (Deluxe)", durationSec = 233, videoId = "JGwWNGJdvx8")
    private val espresso = SongQuery("Espresso", listOf("Sabrina Carpenter"), durationSec = 175, videoId = "eVli-tstM5E")

    private fun ask(src: LyricsSource, song: SongQuery): SourceAnswer =
        runBlocking {
            val start = System.currentTimeMillis()
            val a = src.fetch(song)
            val best = Rating.best(song, a)
            println(
                "${src.id.displayName} / ${song.title}: ${a.javaClass.simpleName} in ${System.currentTimeMillis() - start} ms" +
                    (best?.let { " -> ${it.rank} ${it.doc.kind} ${it.doc.lines.size} lines, \"${it.doc.lines.firstOrNull { l -> l.text.isNotBlank() }?.text}\"" } ?: "") +
                    ((a as? SourceAnswer.Unreachable)?.let { " (${it.reason})" } ?: ""),
            )
            a
        }

    private fun found(src: LyricsSource, song: SongQuery) {
        val a = ask(src, song)
        assertIs<SourceAnswer.Found>(a)
        assertTrue(Rating.best(song, a)!!.rank.usable)
    }

    @Test fun lrclib() = found(LrcLibSource(http), tulus)

    @Test fun betterLyrics() = found(BetterLyricsSource(http), tulus)

    @Test fun biniLyrics() = found(BiniLyricsSource(http), tulus)

    @Test fun lrcRed() = found(LrcRedSource(http), tulus)

    @Test fun unison() = found(UnisonSource(http), espresso)

    @Test fun kuGou() = found(KuGouSource(http), shape)

    /** Off by default; its mirrors often have nothing: it must answer, never throw. */
    @Test fun lyricsPlus() {
        ask(LyricsPlusSource(http), shape)
    }

    /** The music video itself is played here, so its own length counts. */
    @Test fun youtubeSubtitles() = found(YouTubeSubtitlesSource(youtube, http), shape.copy(durationSec = 263, isVideo = true))

    @Test fun youtubeMusic() {
        val a = ask(YouTubeMusicLyricsSource(youtube), tulusFromYouTube())
        assertIs<SourceAnswer.Found>(a)
    }

    /** These refuse other apps or were down when written: they must answer, never throw. */
    @Test fun refusingSources() {
        ask(SimpMusicSource(http), shape)
        ask(ZemerSource(http), shape)
        ask(PaxsenixSource(http), shape)
    }

    @Test fun manualSearchLists() =
        runBlocking {
            for (src in listOf(LrcLibSource(http), KuGouSource(http))) {
                val a = src.search(shape)
                println("${src.id.displayName} search: ${(a as? SourceAnswer.Found)?.candidates?.size ?: a}")
                assertIs<SourceAnswer.Found>(a)
            }
        }

    @Test fun wholeRace() =
        runBlocking {
            val finder = LyricsFinder(LyricsSources.all(http, youtube), CoroutineScope(SupervisorJob() + Dispatchers.Default))
            for (song in listOf(tulusFromYouTube(), shape, espresso)) {
                val start = System.currentTimeMillis()
                val r = finder.find(song, FinderSettings(enabled = SourceId.entries.toSet()))
                val took = System.currentTimeMillis() - start
                println("race ${song.title}: $r".take(160) + " in $took ms")
                val f = assertIs<FindResult.Found>(r)
                println("  -> ${f.lyrics.source.displayName} ${f.lyrics.rank}")
                assertTrue(took < 11_000)
            }
        }
}
