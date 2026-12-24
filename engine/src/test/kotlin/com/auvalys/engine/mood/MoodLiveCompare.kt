package com.auvalys.engine.mood

import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.chord.OpusMono
import com.auvalys.engine.chord.WebmOpus
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test

/**
 * The mood meter on real recordings, to calibrate [MoodMeter.energyOf] (owner, 28 Nov 2026: a sad song followed by a DJ
 * track in shuffle). Runs only with `-Plive=true`. Each song's Opus stream is downloaded once into <temp dir>/auvalys-moodtest
 * (the chord test's folder is reused when it has the file), decoded at 48 kHz like the phone plays it, fed to the meter
 * as the app does (first 8 s skipped, 60 s heard) and printed with its features. "v:" in front of a query searches
 * videos (DJ remixes mostly live there), otherwise songs. The group after "|" is the expected mood, for the table.
 */
class MoodLiveCompare {
    private val yt = YouTubeMusic()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("auvalys.live") == "true")

    private val dir = File(System.getProperty("java.io.tmpdir"), "auvalys-moodtest").apply { mkdirs() }
    private val chordDir = File(System.getProperty("java.io.tmpdir"), "auvalys-chordtest")

    private val songs =
        listOf(
            "nadhif basalamah penjaga hati|calm",
            "aftershine aku ikhlas|calm",
            "tulus hati hati di jalan|calm",
            "mahalini sial|calm",
            "bernadya untungnya hidup harus tetap berjalan|calm",
            "lewis capaldi someone you loved|calm",
            "raim laode komang|calm",
            "v:penjaga hati slowed reverb|calm",
            "fourtwnty mangu|mid",
            "sheila on 7 dan|mid",
            "klebus|mid",
            "juicy luicy lantas|mid",
            "bruno mars uptown funk|lively",
            "pharrell williams happy|lively",
            "dua lipa levitating|lively",
            "denny caknan kartonyono medot janji|lively",
            "alan walker faded|lively",
            "v:dj jedag jedug full bass|party",
            "v:dj tiktok viral terbaru|party",
            "v:funkot|party",
            "v:dj angklung|party",
            "v:dj penjaga hati remix|party",
        )

    @Test
    fun compare() =
        runBlocking {
            val rows = ArrayList<String>()
            for (entry in songs) {
                val (q0, group) = entry.split('|').let { it[0] to it.getOrElse(1) { "?" } }
                val videos = q0.startsWith("v:")
                val q = q0.removePrefix("v:")
                val track =
                    runCatching {
                        // a song, not an hour-long mix: 1.5 to 8 minutes
                        yt.search(q, if (videos) SearchFilter.VIDEOS else SearchFilter.SONGS).shelves.firstOrNull()?.items?.filterIsInstance<Track>()
                            ?.firstOrNull { (it.durationSec ?: 0) in 90..480 }
                    }.getOrNull()
                if (track == null) {
                    println("mood-live: nothing found for \"$q\"")
                    continue
                }
                val cached = File(chordDir, track.videoId + ".webm")
                val file = if (cached.exists() && cached.length() > 0) cached else File(dir, track.videoId + ".webm")
                if (!file.exists() || file.length() == 0L) {
                    if (!download(track.videoId, file)) continue
                }
                val m = measure(file) ?: continue
                rows +=
                    "%-7s %-44s e %.2f  bpm %5.1f  pulse %.2f  lvl %5.1f  bass %.2f  bright %.3f".format(
                        group,
                        (track.title + " - " + track.artistNames).take(44),
                        m.energy,
                        m.bpm,
                        m.pulse,
                        m.levelDb,
                        m.bassShare,
                        m.brightShare,
                    )
                println(rows.last())
                File(dir, "report.txt").writeText(rows.joinToString("\n"))
            }
            val text = rows.joinToString("\n")
            File(dir, "report.txt").writeText(text)
            println("==== mood table\n$text")
        }

    private suspend fun download(id: String, file: File): Boolean {
        val set = yt.stream(id)
        val format = set.formats.filter { it.isOpus }.maxByOrNull { it.bitrate }
        if (format == null) {
            println("mood-live: $id has no Opus stream (client ${set.clientName})")
            return false
        }
        val req = Request.Builder().url(format.url).header("User-Agent", set.userAgent).header("Range", "bytes=0-").build()
        val call = yt.innerTube.http.newBuilder().callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build().newCall(req)
        val bytes = runCatching { call.execute().use { it.body!!.bytes() } }.getOrElse {
            println("mood-live: $id download failed: $it")
            return false
        }
        file.writeBytes(bytes)
        println("mood-live: downloaded $id itag ${format.itag} ${bytes.size / 1024} KB")
        return true
    }

    /** Decodes at 48 kHz mono and feeds the meter until it has heard enough. */
    private fun measure(file: File): SongMood? {
        RandomAccessFile(file, "r").use { raf ->
            val webm =
                WebmOpus.read(raf.length()) { pos, buf, off, len ->
                    raf.seek(pos)
                    raf.read(buf, off, len)
                } ?: return null
            if (!OpusMono.supports(webm.head)) return null
            val dec = OpusMono(48_000)
            val out = FloatArray(dec.maxSamples)
            val meter = MoodMeter(48_000)
            var packet = ByteArray(4096)
            for (i in 0 until webm.count) {
                if (meter.full) break
                val n = webm.size(i)
                if (packet.size < n) packet = ByteArray(n)
                raf.seek(webm.offset(i))
                raf.readFully(packet, 0, n)
                val got = dec.decode(packet, n, out)
                meter.push(out, got, 1)
            }
            return meter.result()
        }
    }
}
