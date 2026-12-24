package com.auvalys.music.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.downloads.DownloadEngine
import com.auvalys.music.feature.local.AudioFileInfoReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps [PlaybackHub.nowQuality] for the main player (FEATURES 14.3, the quality label): at each song change the old
 * value goes; when the song's audio track is selected, the decoder's input format (codec, sample rate, channels, the
 * header's bit rate) is joined once, off the main thread, with what the app knows about the bytes: the YouTube stream
 * it chose (itag, size, the setting that chose it), the download's file or the phone file's own header. Nothing runs
 * between those events: no polling, no per-frame work.
 */
@OptIn(UnstableApi::class)
internal class QualityWatch(context: Context, private val graph: AppGraph, private val scope: CoroutineScope) {
    private val app = context.applicationContext

    /** Bumped at every song change and every new track, so a late answer for an older one is dropped. */
    private var generation = 0L
    private var shownKey: String? = null

    /** The decoder's side, read on the main thread from the selected audio track. */
    private class Probe(
        val mediaId: String,
        val mime: String?,
        val codecs: String?,
        val sampleRate: Int?,
        val channels: Int?,
        val headerBitrate: Int?,
        val bitDepth: Int?,
        val durationMs: Long?,
    )

    /** A new current song (or none): what is shown belongs to the old one. */
    fun onTransition(item: MediaItem?) {
        generation++
        shownKey = null
        val now = PlaybackHub.nowQualityState.value
        if (now != null && now.mediaId != item?.mediaId) PlaybackHub.nowQualityState.value = null
    }

    fun onTracks(player: Player, tracks: Tracks) {
        val item = player.currentMediaItem
        if (item == null) {
            clear()
            return
        }
        // no selected audio track yet (the song is still loading): keep what is shown
        val f = selectedAudio(tracks) ?: return
        val key = "${item.mediaId}|${f.sampleMimeType}|${f.codecs}|${f.sampleRate}|${f.channelCount}|${f.bitrate}|${f.pcmEncoding}"
        if (key == shownKey) return
        shownKey = key
        val gen = ++generation
        val probe =
            Probe(
                mediaId = item.mediaId,
                mime = f.sampleMimeType,
                codecs = f.codecs,
                sampleRate = f.sampleRate.takeIf { it > 0 },
                channels = f.channelCount.takeIf { it > 0 },
                headerBitrate = f.bitrate.takeIf { it > 0 },
                bitDepth = bitsOf(f.pcmEncoding),
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: item.durationSec?.times(1000L),
            )
        scope.launch {
            val q = withContext(Dispatchers.IO) { runCatching { build(probe) }.getOrNull() }
            if (gen == generation) PlaybackHub.nowQualityState.value = q
        }
    }

    fun clear() {
        generation++
        shownKey = null
        PlaybackHub.nowQualityState.value = null
    }

    private fun selectedAudio(tracks: Tracks): Format? {
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO || !g.isSelected) continue
            for (i in 0 until g.length) if (g.isTrackSelected(i)) return g.getTrackFormat(i)
        }
        return null
    }

    private fun bitsOf(pcmEncoding: Int): Int? {
        if (pcmEncoding == Format.NO_VALUE || pcmEncoding == C.ENCODING_INVALID) return null
        if (pcmEncoding == C.ENCODING_PCM_FLOAT) return 32
        return runCatching { Util.getByteDepth(pcmEncoding) * 8 }.getOrNull()?.takeIf { it > 0 }
    }

    private suspend fun build(p: Probe): NowQuality? {
        val id = p.mediaId
        val phone = id.startsWith(LOCAL_PREFIX)
        val info = PlaybackHub.streamInfo(id)
        val decoderCodec = QualityText.codecName(p.mime, p.codecs)
        // only call it an Auvalys stream when the codec that really plays is the one that address serves: an address
        // can be recorded while older cached bytes of another format still play, and the sheet must not claim FLAC then
        val isAuvalys = info?.client == "auvalys-api" && QualityText.sameCodec(decoderCodec, info.mimeType)
        val source =
            when {
                phone -> QualitySource.PHONE
                isAuvalys -> QualitySource.AUVALYS
                !phone && downloaded(id) -> QualitySource.DOWNLOAD
                else -> QualitySource.YOUTUBE
            }
        return when (source) {
            QualitySource.PHONE -> phoneFile(p, decoderCodec)
            QualitySource.DOWNLOAD -> download(p, decoderCodec)
            QualitySource.YOUTUBE -> stream(p, decoderCodec)
            QualitySource.AUVALYS -> auvalysStream(p, decoderCodec)
        }
    }

    /** The same test the library's data source makes before it reads a finished download. */
    private fun downloaded(id: String): Boolean {
        val done = DownloadEngine.doneFile(id) ?: return false
        val file = File(done.path)
        return done.size > 0 && file.exists() && file.length() == done.size
    }

    private suspend fun phoneFile(p: Probe, decoderCodec: String?): NowQuality? {
        val lf = runCatching { graph.db.localFiles().get(p.mediaId) }.getOrNull()
        val size = lf?.sizeBytes?.takeIf { it > 0 }
        val durationMs = p.durationMs ?: lf?.durationSec?.takeIf { it > 0 }?.times(1000L)
        var codec = decoderCodec
        var rate = p.sampleRate
        var channels = p.channels
        var depth = p.bitDepth
        // lossless files: the exact bit depth from the file's own header (FLAC STREAMINFO, WAV fmt chunk)
        if (codec == null || QualityText.compression(codec) != Compression.LOSSY) {
            val uri = lf?.uri ?: runCatching { graph.db.songs().get(p.mediaId)?.localUri }.getOrNull()
            val info = uri?.let { runCatching { AudioFileInfoReader.read(app, it, size, lf?.durationSec) }.getOrNull() }
            if (info != null) {
                codec = codec ?: info.format
                depth = info.bitDepth ?: depth
                rate = rate ?: info.sampleRate
                channels = channels ?: info.channels
            }
        }
        codec ?: return null
        val compression = QualityText.compressionFor(QualitySource.PHONE, codec)
        val lossless = compression != Compression.LOSSY
        // a lossy file's header beats its size (tags and cover pictures make the size larger than the sound)
        val bitrate =
            QualityText.pickBitrate(QualityText.averageBitrate(size, durationMs), p.headerBitrate, null, lossless = lossless, preferHeader = !lossless)
        return NowQuality(
            mediaId = p.mediaId,
            source = QualitySource.PHONE,
            codec = codec,
            bitrate = bitrate?.first,
            bitrateKind = bitrate?.second,
            sampleRate = rate,
            channels = channels,
            bitDepth = if (lossless) depth else null,
            compression = compression,
        )
    }

    private suspend fun download(p: Probe, decoderCodec: String?): NowQuality? {
        val codec = decoderCodec ?: return null
        val row = runCatching { graph.db.downloads().get(p.mediaId) }.getOrNull()?.takeIf { it.mimeType == null || QualityText.sameCodec(codec, it.mimeType) }
        val size = row?.totalBytes?.takeIf { it > 0 } ?: DownloadEngine.doneFile(p.mediaId)?.size
        val declared = runCatching { graph.db.formats().get(p.mediaId) }.getOrNull()?.takeIf { row?.itag != null && it.itag == row.itag }?.bitrate
        // a download keeps the format it was fetched in: a Hi-Fi one is really FLAC or MP3, so its sound is judged by
        // the codec, not assumed lossy the way a YouTube copy always is
        val tier = row?.itag?.let { HifiQuality.fromItag(it) }
        val compression = if (tier != null) QualityText.compression(codec) else Compression.LOSSY
        val lossless = compression != Compression.LOSSY
        val bitrate = QualityText.pickBitrate(QualityText.averageBitrate(size, p.durationMs), p.headerBitrate, declared, lossless = lossless)
        // a Hi-Fi download is a real file already on disk: read its own FLAC header (b63) instead of trusting the
        // tier's nominal numbers, same as a phone file (phoneFile())
        var rate = p.sampleRate
        var depth = p.bitDepth
        if (tier != null && lossless) {
            val path = row?.filePath ?: DownloadEngine.doneFile(p.mediaId)?.path
            val header = path?.let { runCatching { AudioFileInfoReader.read(app, it, size, p.durationMs?.div(1000L)?.toInt()) }.getOrNull() }
            rate = rate ?: header?.sampleRate
            depth = depth ?: header?.bitDepth
        }
        return NowQuality(
            mediaId = p.mediaId,
            source = QualitySource.DOWNLOAD,
            codec = codec,
            container = QualityText.containerName(row?.mimeType),
            bitrate = bitrate?.first,
            bitrateKind = bitrate?.second,
            sampleRate = rate ?: tier?.sampleRate,
            channels = p.channels,
            bitDepth = if (lossless) depth ?: tier?.bitDepth else null,
            compression = compression,
            itag = row?.itag,
            hifi = tier,
        )
    }

    private fun auvalysStream(p: Probe, decoderCodec: String?): NowQuality? {
        val codec = decoderCodec ?: return null
        val info = PlaybackHub.streamInfo(p.mediaId)
        val tier = info?.itag?.let { HifiQuality.fromItag(it) }
        val compression = QualityText.compression(codec)
        val lossless = compression != Compression.LOSSY
        val bitrate = QualityText.pickBitrate(null, p.headerBitrate, info?.bitrate, lossless = lossless)
        // the stream's own FLAC header, fetched in the background right when it resolved (b63): the real numbers,
        // never just the tier's nominal 16/24-bit when the server actually sent something else
        val header = graph.streams.hifiHeader(p.mediaId)
        return NowQuality(
            mediaId = p.mediaId,
            source = QualitySource.AUVALYS,
            codec = codec,
            bitrate = bitrate?.first,
            bitrateKind = bitrate?.second,
            // the file's own header wins, then what really plays, then the tier's nominal numbers
            sampleRate = header?.sampleRate ?: p.sampleRate ?: tier?.sampleRate,
            channels = p.channels,
            compression = compression,
            bitDepth = if (lossless) header?.bitDepth ?: p.bitDepth ?: tier?.bitDepth else null,
            best = true,
            hifi = tier,
        )
    }

    private suspend fun stream(p: Probe, decoderCodec: String?): NowQuality? {
        val codec = decoderCodec ?: return null
        // the stream the app chose this session; else the last one stored for the song (a fully cached song asks
        // nobody); either only when it is the codec that really plays
        val info = PlaybackHub.streamInfo(p.mediaId)?.takeIf { QualityText.sameCodec(codec, it.mimeType) }
        val stored = if (info == null) runCatching { graph.db.formats().get(p.mediaId) }.getOrNull()?.takeIf { QualityText.sameCodec(codec, it.mimeType) } else null
        val mime = info?.mimeType ?: stored?.mimeType
        val length = info?.contentLength ?: stored?.contentLength
        val declared = info?.bitrate ?: stored?.bitrate
        val bitrate = QualityText.pickBitrate(QualityText.averageBitrate(length, p.durationMs), p.headerBitrate, declared, lossless = false)
        return NowQuality(
            mediaId = p.mediaId,
            source = QualitySource.YOUTUBE,
            codec = codec,
            container = QualityText.containerName(mime),
            bitrate = bitrate?.first,
            bitrateKind = bitrate?.second,
            sampleRate = p.sampleRate ?: info?.sampleRate ?: stored?.sampleRate,
            channels = p.channels,
            itag = info?.itag ?: stored?.itag,
            best = info?.best,
            // no stream chosen in this run: the bytes are the cache's, saved under the setting of that time (unknown)
            setting = info?.setting,
            otherUpload = info?.alternativeOf != null,
            fromCache = info == null,
        )
    }
}
