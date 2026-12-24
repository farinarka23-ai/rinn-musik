package com.auvalys.music.feature.spotify

import android.content.Context
import android.os.Build
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.engine.spotify.SpotifyClient
import com.auvalys.engine.spotify.SpotifyException
import com.auvalys.engine.spotify.SpotifyLimits
import com.auvalys.engine.spotify.SpotifyParsers
import com.auvalys.engine.spotify.SpotifyPlaylistInfo
import com.auvalys.engine.spotify.SpotifyProfile
import com.auvalys.engine.spotify.SpotifyToken
import com.auvalys.engine.spotify.SpotifyTrack
import com.auvalys.engine.spotify.SpotifyTrackPage
import com.auvalys.engine.spotify.SpotifyWebPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/** A token could not be had (the sign-in part failed, not the data part). */
class SpotifySignInException(val reason: SpotifyException) : java.io.IOException(reason.message, reason)

/**
 * Everything Auvalys reads from Spotify: tokens (19.5), the library (19.6), the profile (19.2) and the Canvas lookups of
 * the animated covers (20). One instance per process ([SpotifyFeature.api]).
 */
class SpotifyApi(private val context: Context, private val graph: AppGraph) {
    val session = SpotifySession(context)
    private val scope: CoroutineScope = graph.scope
    private val client = SpotifyClient(graph.http, SpotifyLimits.LIBRARY)
    private val canvasClient = SpotifyClient(graph.http, SpotifyLimits.CANVAS)
    private val tokenPage = HiddenTokenPage(context, graph.http)

    // ---------------------------------------------------------------- tokens

    private class Cached(val token: SpotifyToken, val account: String)

    @Volatile private var bearer: Cached? = null

    @Volatile private var clientToken: Triple<String, String, Long>? = null // clientId, token, expiresAt

    @Volatile private var clientTokenRefusedAt = 0L

    private val fetchLock = Mutex()

    @Volatile private var fetch: Deferred<SpotifyToken>? = null

    /** (account, time, exception) of the last failed token fetch; not retried for 60 s for the same account. */
    @Volatile private var lastFailure: Triple<String, Long, SpotifyException>? = null

    /** A token fetch is running right now (the animated covers do not wait for one). */
    val isFetchingToken: Boolean get() = fetch?.isActive == true

    /** A usable cached token for the current account, without starting anything. */
    fun cachedToken(): SpotifyToken? {
        val c = bearer ?: return null
        if (c.account != session.accountKey) return null
        return c.token.takeIf { it.expiresAtMs - System.currentTimeMillis() > 30_000 }
    }

    /** "Try again" buttons forget the remembered failure. */
    fun clearFailure() {
        lastFailure = null
    }

    /** Forgets tokens (a 401, a sign-out) and stops a fetch in progress. */
    fun forgetTokens() {
        bearer = null
        clientToken = null
        fetch?.cancel()
        fetch = null
    }

    /**
     * A web-player token for the signed-in account. One fetch at a time; callers that stop waiting leave it running.
     * Throws [SpotifySignInException].
     */
    suspend fun token(): SpotifyToken {
        cachedToken()?.let { return it }
        val cookie = session.cookie() ?: throw SpotifySignInException(if (session.connected.value) SpotifyException.Failed("keystore") else SpotifyException.SignInExpired())
        val account = SpotifySession.keyOf(cookie)
        lastFailure?.let { (acc, at, e) ->
            if (acc == account && e !is SpotifyException.Offline && System.currentTimeMillis() - at < 60_000) throw SpotifySignInException(e)
        }
        val job =
            fetchLock.withLock {
                fetch?.takeIf { it.isActive } ?: scope.async(Dispatchers.Default) {
                    var outcome = tokenPage.fetch(cookie)
                    // a second attempt starts from wiped web storage (done by every attempt) once more
                    if (outcome is HiddenTokenPage.Outcome.Failed) outcome = tokenPage.fetch(cookie)
                    when (outcome) {
                        is HiddenTokenPage.Outcome.Token -> {
                            bearer = Cached(outcome.token, account)
                            lastFailure = null
                            outcome.token
                        }
                        else -> {
                            val e = HiddenTokenPage.failure(outcome)
                            lastFailure = Triple(account, System.currentTimeMillis(), e)
                            throw e
                        }
                    }
                }.also { fetch = it }
            }
        return try {
            job.await()
        } catch (e: SpotifyException) {
            throw SpotifySignInException(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SpotifySignInException(SpotifyException.Failed("token", e))
        }
    }

    /** A client token for [clientId], best effort within 5 s; refused = bearer alone, asked again after 5 minutes. */
    private suspend fun clientTokenFor(clientId: String): String? {
        clientToken?.let { (id, t, exp) -> if (id == clientId && exp - System.currentTimeMillis() > 30_000) return t }
        if (System.currentTimeMillis() - clientTokenRefusedAt < 5 * 60_000L) return null
        val version = front()?.clientVersion ?: return null
        val device = SpotifyWebData.cookie("sp_t") ?: deviceId
        val got =
            kotlinx.coroutines.withTimeoutOrNull(5_000) {
                runCatching { client.clientToken(version, clientId, device, Build.VERSION.RELEASE ?: "14") }.getOrNull()
            }
        if (got == null) {
            clientTokenRefusedAt = System.currentTimeMillis()
            return null
        }
        clientToken = Triple(clientId, got.first, System.currentTimeMillis() + got.second * 1000)
        return got.first
    }

    private val deviceId: String by lazy { UUID.randomUUID().toString().replace("-", "") }

    // ---------------------------------------------------------------- web player page and query ids

    private var frontCache: Pair<Long, SpotifyWebPlayer.FrontPage>? = null
    private val frontLock = Mutex()

    private suspend fun front(): SpotifyWebPlayer.FrontPage? =
        frontLock.withLock {
            frontCache?.let { (at, f) -> if (System.currentTimeMillis() - at < 30 * 60_000L) return@withLock f }
            val html = runCatching { client.getPublic(SpotifyWebPlayer.FRONT_URL, mapOf("Accept-Language" to "en-US,en;q=0.8"), 4L * 1024 * 1024) }.getOrNull()
                ?: return@withLock frontCache?.second
            SpotifyWebPlayer.parseFront(html).also { frontCache = System.currentTimeMillis() to it }
        }

    private val queriesFile = File(context.noBackupFilesDir, "spotify/queries.json")

    @Volatile private var learned: Map<String, String> = loadLearned()

    @Volatile private var lastLearnAt = 0L
    private val learnLock = Mutex()

    private fun loadLearned(): Map<String, String> =
        runCatching {
            val o = SpotifyParsers.parse(queriesFile.readText()) as JsonObject
            o.mapValues { (it.value as JsonPrimitive).content }
        }.getOrDefault(emptyMap())

    private fun hashOf(op: String): String? = learned[op] ?: SpotifyWebPlayer.BUILT_IN_QUERIES[op]

    /**
     * Learns the current query identifiers from the web player's bundles: library use at most once per 10 minutes
     * (up to 8 bundles), canvas use at most once per 30 minutes (12 MB in all, 40 s). Returns true when something
     * changed.
     */
    private suspend fun relearn(forCanvas: Boolean): Boolean =
        learnLock.withLock {
            val gap = if (forCanvas) 30 * 60_000L else 10 * 60_000L
            if (System.currentTimeMillis() - lastLearnAt < gap) return@withLock false
            lastLearnAt = System.currentTimeMillis()
            val before = learned
            runCatching {
                frontLock.withLock { frontCache = null }
                val f = front() ?: return@runCatching
                val main = f.scripts.firstOrNull { it.contains("/web-player.") }
                val mainJs = main?.let { runCatching { client.getPublic(it, maxBytes = 12L * 1024 * 1024, timeout = java.time.Duration.ofSeconds(40)) }.getOrNull() }
                val found = HashMap<String, String>()
                mainJs?.let { found += SpotifyWebPlayer.queryIds(it) }
                var budget = 12L * 1024 * 1024 - (mainJs?.length ?: 0)
                for (url in SpotifyWebPlayer.bundlesToRead(f, mainJs).filter { it != main }) {
                    if (budget <= 0) break
                    val js = runCatching { client.getPublic(url, maxBytes = budget, timeout = java.time.Duration.ofSeconds(40)) }.getOrNull() ?: continue
                    budget -= js.length
                    found += SpotifyWebPlayer.queryIds(js)
                }
                val wanted = SpotifyWebPlayer.BUILT_IN_QUERIES.keys
                val useful = found.filterKeys { it in wanted }
                if (useful.isNotEmpty()) {
                    learned = before + useful
                    withContext(Dispatchers.IO) {
                        queriesFile.parentFile?.mkdirs()
                        val tmp = File(queriesFile.parentFile, "queries.tmp")
                        tmp.writeText(JsonObject(learned.mapValues { JsonPrimitive(it.value) }).toString())
                        tmp.renameTo(queriesFile)
                    }
                }
            }
            learned != before
        }

    // ---------------------------------------------------------------- Pathfinder with the error rules of 19.6

    private suspend fun <T> query(
        op: String,
        variables: JsonObject,
        canvas: Boolean = false,
        relearnOnChange: Boolean = true,
        read: (JsonElement) -> T,
    ): T {
        var unauthorized = 0
        var relearned = false
        while (true) {
            val token = token()
            val ct = clientTokenFor(token.clientId)
            val hash = hashOf(op) ?: throw SpotifyException.Changed("no id for $op")
            try {
                val root = (if (canvas) canvasClient else client).query(token, ct, frontCache?.second?.clientVersion, op, hash, variables)
                return read(root)
            } catch (e: SpotifyException.Unauthorized) {
                unauthorized++
                forgetTokens()
                if (unauthorized >= 2) throw if (ct == null) SpotifyException.Changed("refused without client token") else SpotifyException.SignInExpired()
            } catch (e: SpotifyException.Changed) {
                if (!relearnOnChange || relearned) throw e
                if (canvas) {
                    // a canvas lookup has a few seconds only: learn the new ids in the background for the next song
                    scope.launch { runCatching { relearn(forCanvas = true) } }
                    throw e
                }
                relearned = true
                if (!relearn(canvas)) {
                    // nothing new to learn: try the built-in id once if a learned one failed
                    if (learned[op] != null && learned[op] != SpotifyWebPlayer.BUILT_IN_QUERIES[op]) {
                        learned = learned - op
                    } else {
                        throw e
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- library

    private class LibraryCache(val account: String, val at: Long, val items: List<SpotifyPlaylistInfo>)

    @Volatile private var libraryCache: LibraryCache? = null

    /**
     * The user's playlists, Liked Songs first (pages of 50, at most 20 pages, real playlists only, no duplicates),
     * cached 5 minutes. [likedName] is the localised name of Liked Songs.
     */
    suspend fun playlists(likedName: String, force: Boolean = false): List<SpotifyPlaylistInfo> {
        val account = session.accountKey ?: run { session.cookie(); session.accountKey } ?: throw SpotifySignInException(SpotifyException.SignInExpired())
        libraryCache?.let { if (!force && it.account == account && System.currentTimeMillis() - it.at < 5 * 60_000L) return it.items }
        val out = LinkedHashMap<String, SpotifyPlaylistInfo>()
        var offset = 0
        for (page in 0 until 20) {
            val vars =
                buildJsonObject {
                    put("filters", JsonArray(listOf(JsonPrimitive("Playlists"))))
                    put("order", JsonNull)
                    put("textFilter", JsonNull)
                    put("features", JsonArray(listOf(JsonPrimitive("LIKED_SONGS"), JsonPrimitive("YOUR_EPISODES_V2"))))
                    put("limit", 50)
                    put("offset", offset)
                    put("flatten", true)
                    put("folderUri", JsonNull)
                    put("includeFoldersWhenFlattening", true)
                }
            val p = query("libraryV3", vars) { SpotifyParsers.playlists(it) }
            for (it in p.items) out.putIfAbsent(it.uri, it)
            offset += p.received
            if (p.received == 0 || (p.total != null && offset >= p.total!!)) break
        }
        val liked = SpotifyPlaylistInfo(SpotifyPlaylistInfo.LIKED_SONGS_URI, likedName, null, SpotifyPlaylistInfo.LIKED_SONGS_IMAGE)
        val items = listOf(liked) + out.values.filter { !it.isLikedSongs }
        if (session.accountKey == account) libraryCache = LibraryCache(account, System.currentTimeMillis(), items)
        return items
    }

    /** A playlist's songs page by page (100 per page, at most 50 pages = 5,000 songs). */
    fun tracks(uri: String): Flow<SpotifyTrackPage> =
        flow {
            var offset = 0
            for (page in 0 until 50) {
                val p =
                    if (uri == SpotifyPlaylistInfo.LIKED_SONGS_URI) {
                        query("fetchLibraryTracks", buildJsonObject { put("offset", offset); put("limit", 100) }) { SpotifyParsers.likedPage(it) }
                    } else {
                        query(
                            "fetchPlaylist",
                            buildJsonObject {
                                put("uri", uri)
                                put("offset", offset)
                                put("limit", 100)
                                put("enableWatchFeedEntrypoint", false)
                                put("includeEpisodeContentRatingsV2", false)
                            },
                        ) { SpotifyParsers.playlistPage(it) }
                    }
                emit(p)
                offset += p.received
                if (p.received == 0 || (p.total != null && offset >= p.total!!)) break
            }
        }

    // ---------------------------------------------------------------- profile

    private val _profile = MutableStateFlow<SpotifyProfile?>(null)

    /** Name and avatar of the connected account (best effort; null until loaded). */
    val profile: StateFlow<SpotifyProfile?> = _profile.asStateFlow()

    private var profileFor: String? = null
    private var profileFailed: Pair<String, Long>? = null
    private var profileJob: Job? = null

    /** Loads the profile once each time the account becomes connected; a failure waits 10 minutes per account. */
    fun loadProfile() {
        val account = session.accountKey
        if (account == null) {
            scope.launch { session.cookie()?.let { loadProfile() } }
            return
        }
        if (profileFor == account && _profile.value != null) return
        profileFailed?.let { (acc, at) -> if (acc == account && System.currentTimeMillis() - at < 10 * 60_000L) return }
        if (profileJob?.isActive == true) return
        profileJob =
            scope.launch {
                val p = runCatching { query("profileAttributes", JsonObject(emptyMap()), relearnOnChange = false) { SpotifyParsers.profile(it) } }
                if (session.accountKey != account) return@launch // answer for another account
                p.onSuccess {
                    profileFor = account
                    _profile.value = it
                }.onFailure {
                    if (it is CancellationException) throw it
                    profileFailed = account to System.currentTimeMillis()
                }
            }
    }

    // ---------------------------------------------------------------- canvas (animated covers)

    /** Spotify said 429 or ran out of budget: canvas lookups pause until this time. */
    @Volatile var canvasPausedUntil = 0L

    suspend fun searchTracksForCanvas(term: String): List<SpotifyTrack> =
        query(
            "searchDesktop",
            buildJsonObject {
                put("searchTerm", term)
                put("offset", 0)
                put("limit", 10)
                put("numberOfTopResults", 5)
                put("includeAudiobooks", false)
                put("includeArtistHasConcertsField", false)
                put("includePreReleases", false)
                put("includeLocalConcertsField", false)
                put("includeAuthors", false)
            },
            canvas = true,
        ) { SpotifyParsers.searchTracks(it) }

    suspend fun canvasUrl(trackUri: String): String? =
        query("canvas", buildJsonObject { put("trackUri", trackUri) }, canvas = true) { SpotifyParsers.canvasUrl(it) }

    /** Downloads a canvas clip (credential-free, spotifycdn/scdn only). */
    suspend fun downloadClip(url: String, maxBytes: Long, sink: java.io.OutputStream) =
        client.download(url, maxBytes, sink, java.time.Duration.ofSeconds(45))

    // ---------------------------------------------------------------- sign-in and sign-out

    private val _changes = MutableStateFlow(0)

    /** Bumps when the account changes (connect, disconnect); screens showing Spotify data reload or close. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** Hooks other Spotify-aware parts register to drop their data on account changes (match cache, canvas). */
    val onAccountChange = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    suspend fun connect(spDc: String): Boolean {
        val ok = session.store(spDc)
        if (!ok) return false
        dropAccountData()
        loadProfile()
        _changes.value++
        return true
    }

    /**
     * Disconnect runs to completion even if the user leaves; every step is attempted even if an earlier one fails.
     */
    fun disconnect() {
        scope.launch { withContext(NonCancellable) { disconnectSteps() } }
    }

    private suspend fun disconnectSteps() {
        run {
            runCatching { session.forget() }
            runCatching { forgetTokens() }
            runCatching { dropAccountData() }
            runCatching {
                withContext(Dispatchers.IO) { queriesFile.delete() }
                learned = emptyMap()
            }
            runCatching {
                withContext(Dispatchers.Main) {
                    SpotifyWebData.deleteCookies()
                    SpotifyWebData.wipeStorage()
                }
            }
            runCatching { session.deleteKey() }
            _changes.value++
            Log.i("AuvalysSpotify", "disconnected")
        }
    }

    private fun dropAccountData() {
        libraryCache = null
        _profile.value = null
        profileFor = null
        profileFailed = null
        lastFailure = null
        for (h in onAccountChange) runCatching { h() }
    }
}
