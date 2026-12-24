package com.auvalys.music.feature.chord

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import com.auvalys.engine.chord.ChordAnalysis
import com.auvalys.engine.chord.ChordAnalyzer
import com.auvalys.engine.chord.OpusMono
import com.auvalys.engine.chord.WebmOpus
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.downloads.DownloadEngine
import com.auvalys.music.feature.downloads.DownloadsPlugin
import com.auvalys.music.feature.downloads.SongCache
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.playback.SongUris
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * Where the analyser reads a song from, and the decoding. Songs on the phone and finished downloads are read from
 * their files. Online songs are read only from the player's own cache (the same cache and key the player uses), and
 * only once the player has every byte of them, so nothing is ever downloaded for the chords: the player itself loads
 * the song (in full while Chord mode is open, see [com.auvalys.music.playback.PlaybackFlags]).
 */
@OptIn(UnstableApi::class)
internal object ChordAudio {
    sealed interface Source {
        class Local(val uri: Uri) : Source

        class Download(val path: String) : Source

        /** Every byte of the song is in the player's cache ([length] bytes). */
        class Cached(val songId: String, val length: Long) : Source
    }

    /** No source yet: why. */
    enum class Missing {
        /** Online song, not (fully) in the cache yet. */
        NOT_CACHED,

        /** Online song and the player cache is switched off. */
        NO_CACHE,
    }

    fun sourceOf(graph: AppGraph, songId: String): Pair<Source?, Missing?> {
        if (LocalIds.isLocal(songId)) {
            val local = DownloadsPlugin.localUriOf(graph, songId)
            val uri = if (local.startsWith("/")) Uri.fromFile(File(local)) else Uri.parse(local)
            return Source.Local(uri) to null
        }
        val done = DownloadEngine.doneFile(songId)
        if (done != null && File(done.path).let { it.exists() && it.length() == done.size && done.size > 0 }) return Source.Download(done.path) to null
        if (!SongCache.active) return null to Missing.NO_CACHE
        val length = SongCache.fullyCached(songId) ?: return null to Missing.NOT_CACHED
        return Source.Cached(songId, length) to null
    }

    /** Longest stretch analysed (longer songs are analysed for their first 20 minutes). */
    private const val MAX_US = 20 * 60 * 1_000_000L

    /** The quick look: from 5 s before the playing position on; only for songs longer than 90 s. */
    private const val QUICK_BEFORE_US = 5_000_000L
    private const val QUICK_LENGTH_US = 30_000_000L
    private const val QUICK_MIN_SONG_US = 90_000_000L

    /** Opus is decoded in-process straight to 12 kHz mono, all the analyser needs. */
    private const val OPUS_RATE = 12_000

    /** Opus is decoded in pieces of 10 s on several threads at once; each piece starts 0.4 s early so the decoder settles. */
    private const val PIECE_US = 10_000_000L
    private const val PREROLL_US = 400_000L

    /** Threads that decode Opus at once: two cores are left for playback and drawing; at most four. */
    private val decodeThreads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 4)

    /** The decoding threads, as low in priority as the analysis thread itself (just above the background group). */
    private val decoders: ExecutorService by lazy {
        val n = AtomicInteger()
        Executors.newFixedThreadPool(decodeThreads) { r ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE)
                r.run()
            }, "chord-decode-${n.incrementAndGet()}").also { it.isDaemon = true }
        }
    }

    /** How long each stage of a run took (ms), for the log. */
    class Times {
        var decoder = ""
        var threads = 1

        /** Reading where the packets are (own WebM reader), checked against the system extractor. */
        var indexing = 0L

        /** Reading packets and decoding them, summed over the decoding threads. */
        var reading = 0L
        var decoding = 0L

        /** The quick look: its audio decoded (from the start of the run), measured, recognised. */
        var quickDecode = 0L
        var quickMeasure = 0L
        var quickRecognise = 0L

        /** The whole song: waiting for decoded audio (beyond the quick look), measuring, recognising. */
        var decode = 0L
        var measure = 0L
        var recognise = 0L

        override fun toString(): String =
            "decoder $decoder on $threads thread(s) (finding the packets $indexing; reading $reading, decoding $decoding summed over the threads); " +
                "quick look: audio after $quickDecode, measuring $quickMeasure, recognising $quickRecognise; " +
                "whole song: waiting for audio $decode, measuring $measure, recognising $recognise (ms)"
    }

    /** An opened song: the extractor on its audio track. */
    private class Opened(val extractor: MediaExtractor, private val reader: CacheReader?, val format: MediaFormat) : AutoCloseable {
        val mime: String = format.getString(MediaFormat.KEY_MIME) ?: ""
        val durationUs: Long = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

        /** Opus that [OpusMono] decodes (mono or stereo). */
        val opus: Boolean
            get() = mime == MediaFormat.MIMETYPE_AUDIO_OPUS && OpusMono.supports(format.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } })

        override fun close() {
            runCatching { extractor.release() }
            runCatching { reader?.close() }
        }

        companion object {
            fun of(context: Context, source: Source): Opened {
                val extractor = MediaExtractor()
                var reader: CacheReader? = null
                try {
                    when (source) {
                        is Source.Local -> extractor.setDataSource(context.applicationContext, source.uri, null)
                        is Source.Download -> extractor.setDataSource(source.path)
                        is Source.Cached -> {
                            val r = CacheReader(context, source.songId, source.length)
                            reader = r
                            extractor.setDataSource(r)
                        }
                    }
                    val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                        ?: throw IOException("no audio track")
                    extractor.selectTrack(track)
                    return Opened(extractor, reader, extractor.getTrackFormat(track))
                } catch (e: Throwable) {
                    runCatching { extractor.release() }
                    runCatching { reader?.close() }
                    throw e
                }
            }
        }
    }

    /**
     * Decodes [source] and runs the analyser over it; the calling (worker) thread analyses. When [positionMs] is 0 or
     * more, a quick look at the part around it comes first and goes to [provisional], so chords show at once; then the
     * whole song is analysed and returned. Opus (online songs and downloads) is decoded in-process ([OpusMono]) on
     * several threads; anything else, and Opus after a decoding error, through the platform decoder. [progress] gets
     * 0..1 over the whole song; [cancelled] is asked between packets.
     */
    fun analyse(
        context: Context,
        source: Source,
        durationMsHint: Long,
        positionMs: Long,
        provisional: (ChordAnalysis) -> Unit,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        times: Times,
    ): ChordAnalysis {
        Opened.of(context, source).use { song ->
            val durationUs = song.durationUs.takeIf { it > 0 } ?: (durationMsHint * 1000)
            if (song.opus) {
                try {
                    // YouTube's streams are Opus in WebM, kept as they are by the cache and by downloads: our own reading
                    // of the container (no round trip to the system extractor per packet), the extractor otherwise
                    val i0 = System.nanoTime()
                    val webm = webmOf(context, source, song)
                    times.indexing = (System.nanoTime() - i0) / 1_000_000
                    val packets: () -> Packets =
                        if (webm != null) {
                            times.decoder = "in-process Opus, $OPUS_RATE Hz mono, own WebM reader"
                            { WebmPackets(webm, ByteFile.of(context, source) ?: throw IOException("no file")) }
                        } else {
                            times.decoder = "in-process Opus, $OPUS_RATE Hz mono, system extractor"
                            { ExtractorPackets(Opened.of(context, source)) }
                        }
                    return analyseOpus(packets, durationUs, positionMs, provisional, progress, cancelled, times)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // the in-process decoder could not read it: the platform decoder does it all again
                    android.util.Log.w("AuvalysChord", "in-process Opus decoding failed, using the platform decoder", e)
                }
            }
            times.decoder = "platform decoder (${song.mime})"
            times.threads = 1
            times.reading = 0L
            times.decoding = 0L
            return analyseWithCodec(song, durationUs, positionMs, provisional, progress, cancelled, times)
        }
    }

    /** Packets checked against the system extractor: the first ones must be the same bytes at the same times. */
    private const val CHECKED_PACKETS = 48

    /**
     * Where the Opus packets of [source] are, from our own reading of its WebM container; null when it is not WebM
     * this reader handles or when its first packets differ from what the system extractor ([song], at its start) reads.
     */
    private fun webmOf(context: Context, source: Source, song: Opened): WebmOpus? {
        val webm =
            (ByteFile.of(context, source) ?: return null).use { f ->
                runCatching { WebmOpus.read(f.size) { p, b, o, l -> f.read(p, b, o, l) } }
                    .onFailure { android.util.Log.w("AuvalysChord", "reading the WebM container failed", it) }
                    .getOrNull()
            }?.takeIf { OpusMono.supports(it.head) } ?: return null
        ExtractorPackets(song, own = false).use { system ->
            WebmPackets(webm, ByteFile.of(context, source) ?: return null).use { own ->
                val a = ByteArray(64 * 1024)
                val b = ByteArray(64 * 1024)
                repeat(minOf(CHECKED_PACKETS, webm.count)) { k ->
                    val n = system.next(a)
                    val m = own.next(b)
                    if (n != m || system.time != own.time || !a.copyOf(maxOf(n, 0)).contentEquals(b.copyOf(maxOf(m, 0)))) {
                        android.util.Log.w("AuvalysChord", "own WebM reader differs from the system extractor at packet $k (${own.time} us, $m bytes; system ${system.time} us, $n bytes)")
                        return null
                    }
                }
            }
        }
        return webm
    }

    /** Random reads of a song's file (the player's cache or a download), for the own WebM reader. */
    private class ByteFile(val size: Long, private val reader: (Long, ByteArray, Int, Int) -> Int, private val closer: () -> Unit) : AutoCloseable {
        fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int = reader(position, buffer, offset, length)

        fun readFully(position: Long, into: ByteArray, length: Int) {
            var off = 0
            while (off < length) {
                val n = reader(position + off, into, off, length - off)
                if (n <= 0) throw java.io.EOFException("file ended at ${position + off}")
                off += n
            }
        }

        override fun close() = closer()

        companion object {
            fun of(context: Context, source: Source): ByteFile? =
                when (source) {
                    is Source.Cached -> CacheReader(context, source.songId, source.length).let { r -> ByteFile(source.length, r::readAt, r::close) }
                    is Source.Download ->
                        java.io.RandomAccessFile(source.path, "r").let { f ->
                            ByteFile(f.length(), { p, b, o, l -> f.seek(p); f.read(b, o, l) }, f::close)
                        }
                    // phone files may be anything: the system extractor reads them
                    is Source.Local -> null
                }
        }
    }

    /** Packets of an Opus track, one after the other from a position; not thread safe. */
    private interface Packets : AutoCloseable {
        /** Moves to the packet at or just before [us]. */
        fun seek(us: Long)

        /** The next packet into [into]: its size, or -1 at the end; [time] is then its time (us). */
        fun next(into: ByteArray): Int

        val time: Long
    }

    /** Packets from the system extractor (closes [song] too when it [own]s it). */
    private class ExtractorPackets(private val song: Opened, private val own: Boolean = true) : Packets {
        private val buffer = java.nio.ByteBuffer.allocate(64 * 1024)
        override var time = 0L
            private set

        override fun seek(us: Long) = song.extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        override fun next(into: ByteArray): Int {
            buffer.clear()
            val n = song.extractor.readSampleData(buffer, 0)
            time = song.extractor.sampleTime
            if (n < 0 || time < 0) return -1
            buffer.get(into, 0, n)
            song.extractor.advance()
            return n
        }

        override fun close() {
            if (own) song.close()
        }
    }

    /** Packets found by the own WebM reader, read from [file]. */
    private class WebmPackets(private val webm: WebmOpus, private val file: ByteFile) : Packets {
        private var i = 0
        override var time = 0L
            private set

        override fun seek(us: Long) {
            i = webm.indexAt(us)
        }

        override fun next(into: ByteArray): Int {
            if (i >= webm.count) return -1
            val size = webm.size(i)
            if (size > into.size) throw IOException("packet of $size bytes")
            file.readFully(webm.offset(i), into, size)
            time = webm.timeUs(i)
            i++
            return size
        }

        override fun close() = file.close()
    }

    /** The pieces of the quick look for a song of [durationUs] playing at [positionMs] (none for short songs). */
    private fun quickPieces(durationUs: Long, positionMs: Long): IntRange {
        val count = ((durationUs.coerceIn(0L, MAX_US) + PIECE_US - 1) / PIECE_US).toInt()
        val pieces = (QUICK_LENGTH_US / PIECE_US).toInt()
        if (positionMs < 0 || durationUs <= QUICK_MIN_SONG_US || count <= pieces) return IntRange.EMPTY
        val first = ((positionMs * 1000 - QUICK_BEFORE_US).coerceAtLeast(0L) / PIECE_US).toInt().coerceAtMost(count - pieces)
        return first until first + pieces
    }

    /** The song and the bytes held at the last quick look while loading (one analysis runs at a time). */
    @Volatile private var lastLook: Pair<String, Long>? = null

    /**
     * A quick look while the player is still loading an online song: the part around [positionMs], from the start of
     * the song that the player already holds in its cache, once that reaches past the part. Only Opus in WebM (YouTube's
     * streams); null when it is not possible yet.
     */
    fun quickWhileLoading(context: Context, songId: String, durationMsHint: Long, positionMs: Long, cancelled: () -> Boolean, times: Times, why: Boolean = false): ChordAnalysis? {
        if (!SongCache.active || positionMs < 0) return null
        val cache = SongCache.get(context.applicationContext)
        val key = SongCache.keyOf(songId)
        // the length may not be known while the song loads in parts
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        // the bytes held from the start on, without a gap
        val have = cache.getCachedLength(key, 0, if (length > 0) length else C.LENGTH_UNSET.toLong())
        fun no(reason: String): ChordAnalysis? {
            if (why) android.util.Log.i("AuvalysChord", "no quick look while $songId loads yet: $reason (length $length, held from the start $have)")
            return null
        }
        if (have < 64 * 1024) return no("too little held")
        // looked at again only when clearly more has come (the start of the song is read each time)
        val last = lastLook
        if (last != null && last.first == songId && have < last.second + 128 * 1024) return null
        lastLook = songId to have
        val webm =
            CacheReader(context, songId, have).use { r -> WebmOpus.read(have, partial = true) { p, b, o, l -> r.readAt(p, b, o, l) } }
                ?.takeIf { OpusMono.supports(it.head) } ?: return no("not Opus in WebM")
        val durationUs = webm.durationUs.takeIf { it > 0 } ?: (durationMsHint * 1000)
        val quick = quickPieces(durationUs, positionMs)
        if (quick.isEmpty()) return no("short song")
        val needUs = minOf((quick.last + 1) * PIECE_US, durationUs) - 1_000_000L
        if (webm.timeUs(webm.count - 1) < needUs) return no("the part is not there yet (${webm.timeUs(webm.count - 1) / 1000} of $needUs ms)")
        times.decoder = "in-process Opus, $OPUS_RATE Hz mono, own WebM reader, while the song loads ($have of $length bytes)"
        return analyseOpus(
            { CacheReader(context, songId, have).let { r -> WebmPackets(webm, ByteFile(have, r::readAt, r::close)) } },
            durationUs,
            positionMs,
            provisional = {},
            progress = {},
            cancelled = cancelled,
            times = times,
            quickOnly = true,
        )
    }

    /** Decoded mono audio of one piece: [length] samples of [data]. */
    private class Piece(val data: FloatArray, val length: Int)

    /**
     * Opus decoded in pieces of [PIECE_US] on [decodeThreads] threads, each with its own [packets] and decoder. The
     * pieces of the quick look go first; the analyser takes the pieces in order as they are ready (a few are held at
     * most, so memory stays small).
     */
    private fun analyseOpus(
        packets: () -> Packets,
        durationUs: Long,
        positionMs: Long,
        provisional: (ChordAnalysis) -> Unit,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        times: Times,
        quickOnly: Boolean = false,
    ): ChordAnalysis {
        val began = System.nanoTime()
        val endUs = durationUs.coerceIn(0L, MAX_US)
        // the pieces need the length (always known for Opus in WebM and Ogg); without it the platform decoder streams it
        if (endUs <= 0) throw IOException("length unknown")
        val count = ((endUs + PIECE_US - 1) / PIECE_US).toInt().coerceAtLeast(1)
        fun fromOf(i: Int) = i * PIECE_US
        fun toOf(i: Int) = if (i == count - 1) MAX_US else (i + 1) * PIECE_US
        val quick = quickPieces(durationUs, positionMs)
        if (quickOnly && quick.isEmpty()) throw IOException("no quick look for this song")
        val order = if (quickOnly) quick.toList() else quick.toList() + (0 until count).filter { it !in quick }

        val threads = decodeThreads.coerceAtMost(order.size)
        times.threads = threads
        val ready = arrayOfNulls<Piece>(count)
        val lock = ReentrantLock()
        val changed = lock.newCondition()
        var failure: Throwable? = null
        val decoded = AtomicInteger()
        val next = AtomicInteger()
        val stop = AtomicBoolean(false)
        val reading = AtomicLong()
        val decoding = AtomicLong()
        val finished = CountDownLatch(threads)
        repeat(threads) {
            decoders.execute {
                try {
                    packets().use { source ->
                        val decoder = OpusPieces(source)
                        while (!stop.get()) {
                            val k = next.getAndIncrement()
                            if (k >= order.size) break
                            val i = order[k]
                            val piece = decoder.decode(fromOf(i), toOf(i), i == count - 1) { stop.get() || cancelled() }
                            decoded.incrementAndGet()
                            lock.withLock {
                                ready[i] = piece
                                changed.signalAll()
                            }
                        }
                        reading.addAndGet(decoder.readingNs)
                        decoding.addAndGet(decoder.decodingNs)
                    }
                } catch (e: CancellationException) {
                    // stopped
                } catch (e: Throwable) {
                    stop.set(true)
                    lock.withLock {
                        if (failure == null) failure = e
                        changed.signalAll()
                    }
                } finally {
                    finished.countDown()
                }
            }
        }

        var lastProgress = -1f
        var waiting = 0L
        fun take(i: Int, keep: Boolean): Piece {
            val w0 = System.nanoTime()
            try {
                while (true) {
                    lock.withLock {
                        ready[i]?.let { p ->
                            if (!keep) ready[i] = null
                            return p
                        }
                        failure?.let { throw it }
                        if (cancelled()) throw CancellationException("chord analysis cancelled")
                        changed.await(50, TimeUnit.MILLISECONDS)
                    }
                    val p = decoded.get().toFloat() / count
                    if (p - lastProgress >= 0.01f) {
                        lastProgress = p
                        progress(p.coerceIn(0f, 1f))
                    }
                }
            } finally {
                waiting += System.nanoTime() - w0
            }
        }

        fun quickLook(): ChordAnalysis {
            val pieces = quick.map { take(it, keep = !quickOnly) }
            times.quickDecode = (System.nanoTime() - began) / 1_000_000
            val m0 = System.nanoTime()
            val a = ChordAnalyzer(OPUS_RATE, startMs = fromOf(quick.first) / 1000)
            for (p in pieces) a.push(p.data, p.length)
            val m1 = System.nanoTime()
            val result = a.finish(provisional = true)
            times.quickMeasure = (m1 - m0) / 1_000_000
            times.quickRecognise = (System.nanoTime() - m1) / 1_000_000
            return result
        }

        try {
            if (quickOnly) return quickLook()
            // the quick look: its pieces are kept for the whole song
            if (!quick.isEmpty()) {
                runCatching { quickLook() }
                    .onSuccess(provisional)
                    .onFailure { if (it is CancellationException) throw it else if (failure == null) android.util.Log.w("AuvalysChord", "quick look failed", it) }
                waiting = 0L
            }
            val analyzer = ChordAnalyzer(OPUS_RATE)
            var measuring = 0L
            for (i in 0 until count) {
                val p = take(i, keep = false)
                val m0 = System.nanoTime()
                analyzer.push(p.data, p.length)
                measuring += System.nanoTime() - m0
            }
            if (analyzer.seconds <= 0.0) throw IOException("nothing decoded")
            progress(1f)
            val r0 = System.nanoTime()
            val result = analyzer.finish()
            times.recognise = (System.nanoTime() - r0) / 1_000_000
            times.measure = measuring / 1_000_000
            times.decode = waiting / 1_000_000
            return result
        } finally {
            stop.set(true)
            // the threads stop within a few packets; nothing of theirs outlives the run
            finished.await(5, TimeUnit.SECONDS)
            times.reading = reading.get() / 1_000_000
            times.decoding = decoding.get() / 1_000_000
        }
    }

    /** Decodes pieces of an Opus track ([OpusMono], 12 kHz mono) from one source of [packets]; not thread safe. */
    private class OpusPieces(private val packets: Packets) {
        private val packet = ByteArray(64 * 1024)
        private val pcm = FloatArray(OPUS_RATE * 120 / 1000)
        var readingNs = 0L
        var decodingNs = 0L

        /**
         * The audio from [fromUs] to [toUs] (the [last] piece: to the end), placed by the packets' times. Decoding starts
         * [PREROLL_US] earlier with a fresh decoder, so the first samples kept are already settled.
         */
        fun decode(fromUs: Long, toUs: Long, last: Boolean, stopped: () -> Boolean): Piece {
            packets.seek((fromUs - PREROLL_US).coerceAtLeast(0L))
            val decoder = OpusMono(OPUS_RATE)
            val fixed = if (last) -1 else ((toUs - fromUs) * OPUS_RATE / 1_000_000).toInt()
            var out = FloatArray(if (fixed >= 0) fixed else (PIECE_US * OPUS_RATE / 1_000_000).toInt() + OPUS_RATE)
            var length = fixed.coerceAtLeast(0)
            var count = 0
            while (true) {
                if (++count % 32 == 0 && stopped()) throw CancellationException("chord analysis stopped")
                val r0 = System.nanoTime()
                val n = packets.next(packet)
                val t = packets.time
                if (n < 0 || t >= toUs) {
                    readingNs += System.nanoTime() - r0
                    break
                }
                val r1 = System.nanoTime()
                readingNs += r1 - r0
                val got = decoder.decode(packet, n, pcm)
                decodingNs += System.nanoTime() - r1
                if (got <= 0) continue
                // where this packet's samples sit in the piece (negative while settling)
                val pos = ((t - fromUs) * OPUS_RATE / 1_000_000).toInt()
                val end = pos + got
                if (end <= 0) continue
                if (fixed < 0 && end > out.size) out = out.copyOf(maxOf(end, out.size + out.size / 2))
                val limit = if (fixed >= 0) fixed else out.size
                for (k in maxOf(0, -pos) until got) {
                    val j = pos + k
                    if (j >= limit) break
                    out[j] = pcm[k]
                }
                if (fixed < 0) length = maxOf(length, minOf(end, out.size))
            }
            return Piece(out, length)
        }
    }

    /** The platform decoder, on this thread: a quick look around [positionMs] first (decoded on its own), then the whole song. */
    private fun analyseWithCodec(
        song: Opened,
        durationUs: Long,
        positionMs: Long,
        provisional: (ChordAnalysis) -> Unit,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        times: Times,
    ): ChordAnalysis {
        fun pass(fromUs: Long, toUs: Long, startMs: Long, onTime: ((Long) -> Unit)?, quick: Boolean): ChordAnalysis {
            var analyzer: ChordAnalyzer? = null
            var measuring = 0L
            val began = System.nanoTime()
            val sink: (FloatArray, Int, Int) -> Unit = { pcm, n, rate ->
                val a = analyzer ?: ChordAnalyzer(rate, startMs).also { analyzer = it }
                val m0 = System.nanoTime()
                a.push(pcm, n)
                measuring += System.nanoTime() - m0
            }
            decodeWithCodec(song.extractor, song.format, fromUs, toUs, sink, onTime, cancelled)
            val a = analyzer ?: throw IOException("nothing decoded")
            val decoded = System.nanoTime()
            val result = a.finish(provisional = quick)
            val recognising = (System.nanoTime() - decoded) / 1_000_000
            val decoding = (decoded - began - measuring) / 1_000_000
            times.decoding += decoding
            if (quick) {
                times.quickDecode = decoding
                times.quickMeasure = measuring / 1_000_000
                times.quickRecognise = recognising
            } else {
                times.decode = decoding
                times.measure = measuring / 1_000_000
                times.recognise = recognising
            }
            return result
        }

        // a quick look around the playing position: chords on screen within a moment
        if (positionMs >= 0 && durationUs > QUICK_MIN_SONG_US) {
            val fromUs = (positionMs * 1000 - QUICK_BEFORE_US).coerceIn(0L, (durationUs - QUICK_LENGTH_US).coerceAtLeast(0L))
            runCatching { provisional(pass(fromUs, fromUs + QUICK_LENGTH_US, fromUs / 1000, null, quick = true)) }
                .onFailure { if (it is CancellationException) throw it else android.util.Log.w("AuvalysChord", "quick look failed", it) }
        }
        var lastProgress = -1f
        val result =
            pass(0L, MAX_US, 0L, { t ->
                if (durationUs > 0) {
                    val p = (t.toFloat() / durationUs).coerceIn(0f, 1f)
                    if (p - lastProgress >= 0.01f) {
                        lastProgress = p
                        progress(p)
                    }
                }
            }, quick = false)
        progress(1f)
        return result
    }

    /** The platform decoder from [fromUs] to [toUs], downmixed to mono into [sink] (inputs kept full, outputs drained). */
    private fun decodeWithCodec(
        extractor: MediaExtractor,
        format: MediaFormat,
        fromUs: Long,
        toUs: Long,
        sink: (FloatArray, Int, Int) -> Unit,
        onTime: ((Long) -> Unit)?,
        cancelled: () -> Boolean,
    ) {
        extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            c.configure(format, null, null, 0)
            c.start()
            var channels = format.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var rate = format.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var float = false
            var mono = FloatArray(8192)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (cancelled()) throw CancellationException("chord analysis cancelled")
                var moved = false
                while (!inputDone) {
                    val i = c.dequeueInputBuffer(0)
                    if (i < 0) break
                    moved = true
                    val buf = c.getInputBuffer(i)!!
                    val n = extractor.readSampleData(buf, 0)
                    val t = extractor.sampleTime
                    if (n < 0 || t > toUs) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        c.queueInputBuffer(i, 0, n, t, 0)
                        extractor.advance()
                        onTime?.invoke(t)
                    }
                }
                while (true) {
                    val o = c.dequeueOutputBuffer(info, if (moved) 0 else 2_000)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = c.outputFormat
                        channels = f.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        rate = f.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, rate)
                        float = f.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT
                        continue
                    }
                    if (o < 0) continue
                    moved = true
                    val out = c.getOutputBuffer(o)
                    if (out != null && info.size > 0) {
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        out.order(ByteOrder.nativeOrder())
                        val ch = channels.coerceAtLeast(1)
                        val frames = info.size / (if (float) 4 else 2) / ch
                        if (mono.size < frames) mono = FloatArray(frames)
                        if (float) {
                            val fb = out.asFloatBuffer()
                            for (k in 0 until frames) {
                                var sum = 0f
                                for (j in 0 until ch) sum += fb.get()
                                mono[k] = sum / ch
                            }
                        } else {
                            val sb = out.asShortBuffer()
                            val scale = 1f / (32768f * ch)
                            for (k in 0 until frames) {
                                var sum = 0
                                for (j in 0 until ch) sum += sb.get()
                                mono[k] = sum * scale
                            }
                        }
                        sink(mono, frames, rate)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                        break
                    }
                }
            }
        } finally {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
    }

    private fun MediaFormat.getIntegerOr(key: String, default: Int): Int = if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default

    /**
     * Random reads of a fully cached song for the extractor: straight from the player's cache files, never from the
     * network (no upstream source, nothing written).
     */
    private class CacheReader(context: Context, songId: String, private val length: Long) : MediaDataSource() {
        private val factory: DataSource.Factory =
            CacheDataSource.Factory()
                .setCache(SongCache.get(context.applicationContext))
                .setUpstreamDataSourceFactory(null)
                .setCacheWriteDataSinkFactory(null)
        private val key = SongCache.keyOf(songId)
        private val uri = Uri.parse(SongUris.cached(songId))

        /**
         * The extractor reads in small pieces and not always in order; every new position would open the cache again.
         * The song is read in 256 KB blocks instead, the last four kept in memory.
         */
        private val blocks = LinkedHashMap<Long, ByteArray>(8, 0.75f, true)

        private fun block(index: Long): ByteArray {
            blocks[index]?.let { return it }
            val start = index * BLOCK
            val size = minOf(BLOCK.toLong(), length - start).toInt()
            val data = ByteArray(size)
            val s = factory.createDataSource()
            try {
                s.open(DataSpec.Builder().setUri(uri).setKey(key).setPosition(start).setLength(size.toLong()).build())
                var off = 0
                while (off < size) {
                    val n = s.read(data, off, size - off)
                    if (n == C.RESULT_END_OF_INPUT) break
                    off += n
                }
                if (off < size) throw IOException("cache ended at ${start + off} of $length")
            } finally {
                s.close()
            }
            blocks[index] = data
            if (blocks.size > 4) blocks.remove(blocks.keys.first())
            return data
        }

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position >= length) return -1
            var done = 0
            var pos = position
            while (done < size && pos < length) {
                val b = block(pos / BLOCK)
                val inBlock = (pos % BLOCK).toInt()
                val n = minOf(size - done, b.size - inBlock)
                System.arraycopy(b, inBlock, buffer, offset + done, n)
                done += n
                pos += n
            }
            return done
        }

        override fun getSize(): Long = length

        @Synchronized
        override fun close() {
            blocks.clear()
        }

        private companion object {
            const val BLOCK = 256 * 1024
        }
    }
}
