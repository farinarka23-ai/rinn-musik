package com.auvalys.engine.recognition

import com.auvalys.engine.json.at
import com.auvalys.engine.json.findAll
import com.auvalys.engine.json.items
import com.auvalys.engine.json.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.time.Duration
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

/** A song the recognition service found. Every field except title and artist may be missing. */
data class RecognizedSong(
    val title: String,
    val artist: String,
    val album: String? = null,
    val matchedVideoId: String? = null,
    val artworkUrl: String? = null,
    val artworkLargeUrl: String? = null,
    val recordLabel: String? = null,
    val released: String? = null,
    val genreName: String? = null,
    val isrcCode: String? = null,
    val appleLink: String? = null,
    val spotifyLink: String? = null,
    val shazamLink: String? = null,
    /** Plain lyrics lines when the service sent them (not shown in the app). */
    val lyrics: List<String> = emptyList(),
)

sealed interface RecognitionOutcome {
    data class Match(val song: RecognizedSong) : RecognitionOutcome

    data object NoMatch : RecognitionOutcome
}

class RecognitionException(val reason: Reason, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Reason {
        /** No connection, timeout. */
        NETWORK,

        /** Still refused with HTTP 429 after the retries. */
        RATE_LIMITED,

        /** HTTP 5xx: the service is temporarily unavailable. */
        UNAVAILABLE,

        /** Any other status or an unreadable answer. */
        BAD_ANSWER,
    }
}

/**
 * Looks a fingerprint up with Shazam's public tag endpoint. Requests are spaced at least 1 s apart, HTTP 429 is retried
 * after 2 s and 4 s, and the answer for an identical fingerprint is reused for 5 minutes.
 */
class ShazamClient(
    http: OkHttpClient = OkHttpClient(),
    private val random: Random = Random.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** Receives every raw answer body (tests save real answers with it). */
    private val onAnswer: ((String) -> Unit)? = null,
) {
    private val client =
        http.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .readTimeout(Duration.ofSeconds(30))
            .callTimeout(Duration.ofSeconds(30))
            .build()

    private val json = Json { ignoreUnknownKeys = true }
    private val pacing = Mutex()
    private var lastRequestAt = 0L
    private val cache = LinkedHashMap<String, Pair<Long, RecognitionOutcome>>()

    suspend fun recognize(signature: AudioSignature): RecognitionOutcome =
        withContext(Dispatchers.IO) {
            val uri = signature.dataUri()
            cached(uri)?.let { return@withContext it }
            var wait = 2_000L
            var attempt = 1
            while (true) {
                pace()
                val status = send(uri, signature.durationMs)
                when {
                    status is Answer.Done -> {
                        remember(uri, status.outcome)
                        return@withContext status.outcome
                    }
                    status is Answer.Busy && attempt < MAX_ATTEMPTS -> {
                        sleep(wait)
                        wait *= 2
                        attempt++
                    }
                    else -> throw RecognitionException(RecognitionException.Reason.RATE_LIMITED, "recognition answered HTTP 429")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            RecognitionOutcome.NoMatch
        }

    private sealed interface Answer {
        class Done(val outcome: RecognitionOutcome) : Answer

        data object Busy : Answer
    }

    private suspend fun pace() {
        pacing.withLock {
            val waitMs = lastRequestAt + MIN_GAP_MS - clock()
            if (waitMs > 0) sleep(waitMs)
            lastRequestAt = clock()
        }
    }

    private suspend fun send(uri: String, durationMs: Long): Answer {
        val now = clock()
        val body =
            buildJsonObject {
                putJsonObject("geolocation") {
                    put("altitude", 50 + random.nextDouble() * 350)
                    put("latitude", -55 + random.nextDouble() * 120)
                    put("longitude", -180 + random.nextDouble() * 360)
                }
                putJsonObject("signature") {
                    put("samplems", durationMs)
                    put("timestamp", now)
                    put("uri", uri)
                }
                put("timestamp", now)
                put("timezone", TIMEZONES[random.nextInt(TIMEZONES.size)])
            }
        val id1 = UUID.randomUUID().toString().uppercase()
        val id2 = UUID.randomUUID().toString().uppercase()
        val url =
            "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/$id1/$id2" +
                "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"
        val request =
            Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody(JSON_TYPE))
                .header("User-Agent", USER_AGENTS[random.nextInt(USER_AGENTS.size)])
                .header("Accept", "application/json")
                .header("Accept-Language", "en_US")
                .header("Content-Language", "en_US")
                .build()
        val (code, text) =
            try {
                client.newCall(request).await().use { it.code to it.body?.string().orEmpty() }
            } catch (e: IOException) {
                throw RecognitionException(RecognitionException.Reason.NETWORK, "recognition request failed: ${e.message}", e)
            }
        onAnswer?.invoke(text)
        return when {
            code == 429 -> Answer.Busy
            code == 404 -> Answer.Done(RecognitionOutcome.NoMatch)
            code in 500..599 -> throw RecognitionException(RecognitionException.Reason.UNAVAILABLE, "recognition answered HTTP $code")
            code !in 200..299 -> throw RecognitionException(RecognitionException.Reason.BAD_ANSWER, "recognition answered HTTP $code")
            else -> {
                val root =
                    runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                        ?: throw RecognitionException(RecognitionException.Reason.BAD_ANSWER, "recognition answered no JSON object")
                val song = parseAnswer(root)
                if (song == null) {
                    Answer.Done(RecognitionOutcome.NoMatch)
                } else {
                    Answer.Done(RecognitionOutcome.Match(song.copy(matchedVideoId = song.matchedVideoId ?: resolveYoutube(root))))
                }
            }
        }
    }

    /** The YouTube video of the song: the answer may link a small page that names it. Best effort, 4 s at most. */
    private suspend fun resolveYoutube(root: JsonObject): String? {
        val link =
            root.at("track", "sections").items()
                .firstOrNull { it.at("type").str() == "VIDEO" }
                ?.at("youtubeurl").str()
                ?.takeIf { it.startsWith("https://") } ?: return null
        return runCatching {
            val quick = client.newBuilder().callTimeout(Duration.ofSeconds(4)).build()
            val text =
                quick.newCall(Request.Builder().url(link).header("Accept", "application/json").build()).await().use {
                    if (it.isSuccessful) it.body?.string() else null
                } ?: return null
            val page = json.parseToJsonElement(text)
            page.findAll("uri").firstNotNullOfOrNull { youtubeId(it.str()) }
        }.getOrNull()
    }

    private fun cached(uri: String): RecognitionOutcome? =
        synchronized(cache) {
            val hit = cache[uri] ?: return null
            if (clock() - hit.first > CACHE_MS) {
                cache.remove(uri)
                null
            } else {
                hit.second
            }
        }

    private fun remember(uri: String, outcome: RecognitionOutcome) =
        synchronized(cache) {
            val now = clock()
            cache.entries.removeAll { now - it.value.first > CACHE_MS }
            while (cache.size >= 20) cache.remove(cache.keys.first())
            cache[uri] = now to outcome
        }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MIN_GAP_MS = 1_000L
        private const val MAX_ATTEMPTS = 3
        private const val CACHE_MS = 5 * 60_000L

        private val TIMEZONES = listOf("Europe/Paris", "Europe/London", "America/New_York", "America/Los_Angeles", "Asia/Jakarta", "Asia/Tokyo")

        private val USER_AGENTS =
            listOf(
                "Dalvik/2.1.0 (Linux; U; Android 5.1.1; SM-G920F Build/LMY47X)",
                "Dalvik/2.1.0 (Linux; U; Android 6.0.1; Nexus 5 Build/MOB30Y)",
                "Dalvik/2.1.0 (Linux; U; Android 7.0; SM-G930F Build/NRD90M)",
                "Dalvik/2.1.0 (Linux; U; Android 8.0.0; Pixel XL Build/OPR6.170623.012)",
                "Dalvik/2.1.0 (Linux; U; Android 9; Redmi Note 7 Build/PKQ1.180904.001)",
            )

        private val YOUTUBE_ID = Regex("(?:youtu\\.be/|youtube\\.com/watch\\?(?:[^#]*&)?v=|youtube\\.com/embed/)([A-Za-z0-9_-]{11})")

        internal fun youtubeId(text: String?): String? = text?.let { YOUTUBE_ID.find(it)?.groupValues?.get(1) }

        /** Apple's artwork addresses end in "/400x400cc.jpg" and can be asked for bigger. */
        private val ARTWORK_SIZE = Regex("/(\\d{2,4})x(\\d{2,4})(cc|bb)\\.(jpg|png|webp)$")

        internal fun largerCover(url: String): String =
            ARTWORK_SIZE.find(url)?.let { m ->
                if ((m.groupValues[1].toIntOrNull() ?: 0) >= 800) url else url.replaceRange(m.range, "/800x800${m.groupValues[3]}.${m.groupValues[4]}")
            } ?: url

        /**
         * A plain https Apple Music link from the answer's links (the service sends Android intent links such as
         * "intent://music.apple.com/...#Intent;..."); tracking parameters are dropped, the song parameter "i" kept.
         */
        internal fun appleMusicLink(uri: String): String? {
            val plain =
                when {
                    uri.startsWith("intent://music.apple.com") -> "https://" + uri.removePrefix("intent://").substringBefore("#Intent")
                    uri.startsWith("https://music.apple.com") || uri.startsWith("https://itunes.apple.com") -> uri
                    else -> return null
                }
            val base = plain.substringBefore('?')
            val song = plain.substringAfter('?', "").split('&').firstOrNull { it.startsWith("i=") }
            return if (song != null) "$base?$song" else base
        }

        /** Reads a recognition answer; null when it holds no match. */
        fun parseAnswer(root: JsonElement): RecognizedSong? {
            val track = root.at("track") as? JsonObject ?: return null
            if (root.at("matches").let { it != null && it.items().isEmpty() }) return null
            val title = track["title"].str()?.takeIf { it.isNotBlank() } ?: return null
            val artist = track["subtitle"].str().orEmpty()
            val sections = track["sections"].items()
            val metadata =
                sections.firstOrNull { it.at("type").str() == "SONG" }?.at("metadata").items()
                    .mapNotNull { m -> m.at("title").str()?.lowercase()?.let { it to m.at("text").str() } }
                    .toMap()
            val uris = track.findAll("uri").mapNotNull { it.str() }
            val apple = uris.firstNotNullOfOrNull { appleMusicLink(it) }
            val spotify =
                track.at("hub", "providers").items()
                    .firstOrNull { it.at("type").str().equals("SPOTIFY", ignoreCase = true) }
                    ?.at("actions").items()
                    .firstNotNullOfOrNull { a -> a.at("uri").str()?.takeIf { it.startsWith("spotify:") || it.contains("spotify.com") } }
            val video = sections.firstOrNull { it.at("type").str() == "VIDEO" }
            val youtube =
                youtubeId((video?.at("youtubeurl") as? JsonPrimitive)?.takeIf { it.isString }?.content)
                    ?: video?.at("youtubeurl").findAll("uri").firstNotNullOfOrNull { youtubeId(it.str()) }
            val lyrics =
                sections.firstOrNull { it.at("type").str() == "LYRICS" }?.at("text").items().mapNotNull { it.str() }
            return RecognizedSong(
                title = title,
                artist = artist,
                album = metadata["album"]?.takeIf { it.isNotBlank() },
                artworkUrl = track.at("images", "coverart").str(),
                artworkLargeUrl = (track.at("images", "coverarthq").str() ?: track.at("images", "coverart").str())?.let { largerCover(it) },
                genreName = track.at("genres", "primary").str(),
                released = metadata["released"] ?: metadata["release date"],
                recordLabel = metadata["label"],
                shazamLink = track["url"].str() ?: track.at("share", "href").str(),
                appleLink = apple,
                spotifyLink = spotify,
                isrcCode = track["isrc"].str(),
                matchedVideoId = youtube,
                lyrics = lyrics,
            )
        }
    }
}

private suspend fun Call.await(): Response =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }
