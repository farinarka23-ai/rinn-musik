package com.auvalys.engine.chord

import com.auvalys.engine.YouTubeMusic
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
 * Our chords on real recordings, to compare with human chord sheets (owner, 28 Nov 2026: "tes langsung, bandingin sama
 * chordtela"). Runs only with `-Plive=true`. Each song's Opus stream is downloaded once into `auvalys.chorddir`
 * (default <temp dir>/auvalys-chordtest), decoded with the app's own decoder and analysed like the app does, then printed: key,
 * tempo, the easy version's capo and a timeline with the original chord and the easy shape. A report file per song
 * lands next to the audio. Songs: `auvalys.chordsongs` (search queries separated by ";"), else the three below.
 */
class ChordLiveCompare {
    private val yt = YouTubeMusic()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("auvalys.live") == "true")

    private val dir = File(System.getProperty("auvalys.chorddir") ?: File(System.getProperty("java.io.tmpdir"), "auvalys-chordtest").path).apply { mkdirs() }

    private val queries: List<String> =
        System.getProperty("auvalys.chordsongs")?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: listOf("nadhif basalamah penjaga hati", "aftershine aku ikhlas", "klebus")

    @Test
    fun compare() =
        runBlocking {
            for (q in queries) {
                val track =
                    yt.search(q, SearchFilter.SONGS).shelves.firstOrNull()?.items?.filterIsInstance<Track>()?.firstOrNull()
                        ?: run {
                            println("chord-live: nothing found for \"$q\"")
                            null
                        } ?: continue
                val file = File(dir, track.videoId + ".webm")
                if (!file.exists() || file.length() == 0L) {
                    if (!download(track.videoId, file)) continue
                }
                val t0 = System.nanoTime()
                val a = analyse(file) ?: continue
                val text = report(q, track, a, (System.nanoTime() - t0) / 1_000_000)
                println(text)
                File(dir, "report-${track.videoId}.txt").writeText(text)
            }
        }

    private suspend fun download(id: String, file: File): Boolean {
        val set = yt.stream(id)
        val format = set.formats.filter { it.isOpus }.maxByOrNull { it.bitrate }
        if (format == null) {
            println("chord-live: $id has no Opus stream (client ${set.clientName})")
            return false
        }
        val req = Request.Builder().url(format.url).header("User-Agent", set.userAgent).header("Range", "bytes=0-").build()
        val bytes = yt.innerTube.http.newCall(req).execute().use { it.body!!.bytes() }
        file.writeBytes(bytes)
        println("chord-live: downloaded $id itag ${format.itag} ${bytes.size / 1024} KB")
        return true
    }

    private fun analyse(file: File): ChordAnalysis? {
        RandomAccessFile(file, "r").use { raf ->
            val webm =
                WebmOpus.read(raf.length()) { pos, buf, off, len ->
                    raf.seek(pos)
                    raf.read(buf, off, len)
                } ?: return null.also { println("chord-live: ${file.name} is not a WebM with Opus") }
            if (!OpusMono.supports(webm.head)) return null
            val dec = OpusMono(12_000)
            val out = FloatArray(dec.maxSamples)
            val extractor = FeatureExtractor(12_000)
            var packet = ByteArray(4096)
            for (i in 0 until webm.count) {
                val n = webm.size(i)
                if (packet.size < n) packet = ByteArray(n)
                raf.seek(webm.offset(i))
                raf.readFully(packet, 0, n)
                extractor.push(out, dec.decode(packet, n, out))
            }
            val f = extractor.finish()
            lastFeatures = f
            return ChordAnalyzer(12_000).analyse(f)
        }
    }

    private fun mmss(ms: Long): String = "%d:%02d".format(ms / 60_000, (ms / 1000) % 60)

    private var lastFeatures: ChordFeatures? = null

    /** Each segment of the first [untilMs]: time, length, chord, the strongest bass notes and treble notes. */
    private fun diagnose(a: ChordAnalysis, untilMs: Long): String {
        val f = lastFeatures ?: return ""
        val sb = StringBuilder("-- segments with bass / treble (strongest first)").append('\n')
        for (s in a.segments) {
            if (s.startMs > untilMs) break
            val bass = DoubleArray(12)
            val treble = DoubleArray(12)
            for (fr in 0 until f.frames) {
                val t = f.frameTime(fr) * 1000
                if (t < s.startMs || t >= s.endMs) continue
                for (c in 0 until 12) {
                    bass[c] += f.bass[fr * 12 + c]
                    treble[c] += f.treble[fr * 12 + c]
                }
            }
            fun top(v: DoubleArray, n: Int): String {
                val sum = v.sum().coerceAtLeast(1e-9)
                return v.indices.sortedByDescending { v[it] }.take(n).joinToString(" ") { Music.SHARP_NAMES[it] + "%.0f".format(100 * v[it] / sum) }
            }
            val name = s.chord?.let { Music.sheetName(it, a.keyAt(s.startMs)) } ?: "N"
            sb.append("${mmss(s.startMs).padStart(5)}.${(s.startMs % 1000 / 100)}  ${"%5d".format(s.endMs - s.startMs)} ms  ${name.padEnd(7)} bass ${top(bass, 3).padEnd(20)} treble ${top(treble, 5)}").append('\n')
        }
        return sb.toString()
    }

    private fun report(query: String, track: Track, a: ChordAnalysis, ms: Long): String {
        val key = a.key
        val easy = EasyChords.choose(a.segments, 0, key)
        val shapeKey = key?.transposed(-easy.capo)
        val sb = StringBuilder()
        sb.appendLine("==== ${track.title} - ${track.artistNames} (${track.videoId}), query \"$query\"")
        sb.appendLine(
            "key ${key?.let { Music.sheetKeyName(it) } ?: "?"}, ${"%.1f".format(a.bpm)} BPM, tuning ${a.tuningCents} cents, " +
                "analysed in $ms ms; versi mudah: capo ${easy.capo}, shapes in ${shapeKey?.let { Music.sheetKeyName(it) } ?: "?"} " +
                "(${easy.family}), playable ${"%.0f".format(easy.playableTime * 100)} % of the time",
        )
        // the chords in order (same chord merged), 8 per line: original -> easy shape
        val merged = ArrayList<ChordSegment>()
        for (s in a.segments) {
            val last = merged.lastOrNull()
            if (last != null && last.chord == s.chord) merged[merged.size - 1] = last.copy(endMs = s.endMs) else merged += s
        }
        fun orig(s: ChordSegment) = s.chord?.let { Music.sheetName(it, a.keyAt(s.startMs)) } ?: "N"
        fun shape(s: ChordSegment) =
            s.chord?.let { Music.sheetName(EasyChords.easyShape(it.transposed(-easy.capo)), a.keyAt(s.startMs)?.transposed(-easy.capo)) } ?: "N"
        fun dash(s: ChordSegment) = if (s.chord != null && EasyChords.quick(s.endMs - s.startMs, a.bpm)) "-" else ""
        sb.appendLine("-- original (as heard)")
        merged.chunked(8).forEach { line -> sb.appendLine("${mmss(line.first().startMs).padStart(5)}  " + line.joinToString("  ") { dash(it) + orig(it) }) }
        sb.appendLine("-- versi mudah (capo ${easy.capo})")
        val easyMerged = ArrayList<Pair<ChordSegment, String>>()
        for (s in merged) {
            val name = shape(s)
            val last = easyMerged.lastOrNull()
            if (last != null && last.second == name) easyMerged[easyMerged.size - 1] = last.first.copy(endMs = s.endMs) to name else easyMerged += s to name
        }
        easyMerged.chunked(8).forEach { line -> sb.appendLine("${mmss(line.first().first.startMs).padStart(5)}  " + line.joinToString("  ") { dash(it.first) + it.second }) }
        // time share of each chord
        val total = a.segments.filter { it.chord != null }.sumOf { it.endMs - it.startMs }.coerceAtLeast(1)
        val share = a.segments.filter { it.chord != null }.groupBy { orig(it) }.mapValues { (_, v) -> v.sumOf { it.endMs - it.startMs } * 100.0 / total }
        sb.appendLine("-- share of time: " + share.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${"%.0f".format(it.value)}%" })
        sb.append(diagnose(a, (System.getProperty("auvalys.chorddiag") ?: "60000").toLong()))
        return sb.toString()
    }
}
