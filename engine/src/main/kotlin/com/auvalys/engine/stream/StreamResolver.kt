package com.auvalys.engine.stream

import com.auvalys.engine.json.at
import com.auvalys.engine.json.items
import com.auvalys.engine.json.num
import com.auvalys.engine.json.str
import com.auvalys.engine.model.AudioFormat
import com.auvalys.engine.model.StreamSet
import com.auvalys.engine.model.Unplayable
import com.auvalys.engine.model.VideoFormat
import com.auvalys.engine.net.ClientProfile
import com.auvalys.engine.net.Clients
import com.auvalys.engine.net.InnerTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * Finds playable audio for a song: asks each client in [order] until one gives audio URLs that really answer.
 *
 * Checking the URL costs one tiny request, but some clients hand out URLs that are refused (HTTP 403) when the bytes
 * are fetched, and finding that out here is much cheaper than a failed playback.
 */
class StreamResolver(
    private val innerTube: InnerTube,
    private val order: List<ClientProfile> = Clients.PLAYBACK_ORDER,
    private val verify: Boolean = true,
) {
    suspend fun resolve(videoId: String): StreamSet {
        val reasons = ArrayList<String>()
        for (profile in order) {
            val set =
                try {
                    request(profile, videoId)
                } catch (e: Unplayable) {
                    reasons += "${profile.clientName}: ${e.reason}"
                    continue
                } catch (e: Exception) {
                    reasons += "${profile.clientName}: ${e.message}"
                    continue
                }
            if (set.formats.isEmpty()) {
                reasons += "${profile.clientName}: no audio"
                continue
            }
            if (!verify) return set
            val ok = set.formats.filter { answers(it.url, profile.userAgent) }
            if (ok.isNotEmpty()) return set.copy(formats = ok)
            reasons += "${profile.clientName}: URLs refused"
        }
        throw Unplayable(videoId, reasons.joinToString("; "))
    }

    private suspend fun request(profile: ClientProfile, videoId: String): StreamSet {
        val root =
            innerTube.call(profile, "player", withLogin = profile.acceptsLogin) {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                putJsonObject("playbackContext") {
                    putJsonObject("contentPlaybackContext") { put("html5Preference", "HTML5_PREF_WANTS") }
                }
            }
        return parsePlayer(root, videoId, profile.clientName, profile.userAgent)
    }

    private suspend fun answers(url: String, userAgent: String): Boolean =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url("$url&range=0-1023").header("User-Agent", userAgent).get().build()
            runCatching { innerTube.http.newCall(req).execute().use { it.code == 200 || it.code == 206 } }.getOrDefault(false)
        }
}

/** Reads the streams of a "player" answer: audio formats by bitrate and the H.264 video-only formats by height. */
internal fun parsePlayer(root: kotlinx.serialization.json.JsonElement, videoId: String, clientName: String, userAgent: String): StreamSet {
        val status = root.at("playabilityStatus", "status").str()
        if (status != "OK") {
            throw Unplayable(videoId, root.at("playabilityStatus", "reason").str() ?: status ?: "unknown")
        }
        val videos =
            root.at("streamingData", "adaptiveFormats").items().mapNotNull { f ->
                val mime = f.at("mimeType").str() ?: return@mapNotNull null
                if (!mime.startsWith("video/mp4") || !mime.contains("avc1")) return@mapNotNull null
                val url = f.at("url").str() ?: return@mapNotNull null
                VideoFormat(
                    itag = f.at("itag").num()?.toInt() ?: return@mapNotNull null,
                    mimeType = mime,
                    width = f.at("width").num()?.toInt() ?: 0,
                    height = f.at("height").num()?.toInt() ?: 0,
                    url = url,
                )
            }.sortedByDescending { it.height }
        val formats =
            root.at("streamingData", "adaptiveFormats").items().mapNotNull { f ->
                val mime = f.at("mimeType").str() ?: return@mapNotNull null
                if (!mime.startsWith("audio/")) return@mapNotNull null
                val url = f.at("url").str() ?: return@mapNotNull null
                AudioFormat(
                    itag = f.at("itag").num()?.toInt() ?: return@mapNotNull null,
                    mimeType = mime,
                    bitrate = f.at("bitrate").num()?.toInt() ?: 0,
                    url = url,
                    contentLength = f.at("contentLength").num(),
                    sampleRate = f.at("audioSampleRate").num()?.toInt(),
                    channels = f.at("audioChannels").num()?.toInt(),
                    quality = f.at("audioQuality").str(),
                )
            }.sortedByDescending { it.bitrate }
        val expire = formats.firstOrNull()?.url?.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()
        return StreamSet(
            videoId = videoId,
            formats = formats,
            expiresAt = expire,
            loudnessDb = (root.at("playerConfig", "audioConfig", "loudnessDb") as? JsonPrimitive)?.doubleOrNull,
            durationSec = root.at("videoDetails", "lengthSeconds").num()?.toInt(),
            title = root.at("videoDetails", "title").str(),
            author = root.at("videoDetails", "author").str(),
            clientName = clientName,
            userAgent = userAgent,
            perceptualLoudnessDb = (root.at("playerConfig", "audioConfig", "perceptualLoudnessDb") as? JsonPrimitive)?.doubleOrNull,
            videos = videos,
        )
}

/** The video stream for the player's video mode: the largest H.264 stream up to [maxHeight] (720 p by default). */
fun StreamSet.chooseVideo(maxHeight: Int = 720): VideoFormat? = videos.filter { it.height in 1..maxHeight }.maxByOrNull { it.height } ?: videos.minByOrNull { it.height }

/** Picks the format to play: Opus when allowed (better at the same size), then by bitrate for the quality wanted. */
fun StreamSet.choose(preferOpus: Boolean = true, highQuality: Boolean = true): AudioFormat? {
    val pool = if (preferOpus) formats.filter { it.isOpus }.ifEmpty { formats } else formats.filter { !it.isOpus }.ifEmpty { formats }
    return if (highQuality) pool.maxByOrNull { it.bitrate } else pool.minByOrNull { it.bitrate }
}
