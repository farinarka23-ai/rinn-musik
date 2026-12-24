package com.auvalys.music.core.seal

import android.content.Context
import com.auvalys.music.BuildConfig
import java.util.concurrent.ConcurrentHashMap

/** The names of the sealed strings (`app/seal/strings.txt`; the engine's own are in `BrowserAgents`). */
internal object SealNames {
    const val SERVER_BASE = "server.base"
    const val SERVER_LIVE = "server.live"
    const val SERVER_CRASH = "server.crash"
    const val UPDATE_LATEST = "server.update.latest"
    const val UPDATE_APK = "server.update.apk"
    const val ADMIN_CRASHES = "server.admin.crashes"
    const val LINK_TEMU = "link.temu"
    const val LINK_ROOM = "link.room"
    const val LINK_PLAYLIST = "link.playlist"
    const val UA_APP = "ua.app"
    const val UA_PLAIN = "ua.plain"
    const val UA_CHROME_MOBILE = "ua.chrome124m"
    const val WIKI_API = "wiki.api"
    const val WIKI_QUERY = "wiki.query"
    const val UA_WIKI = "ua.wiki"
    const val API_SEARCH = "api.search"
    const val API_STREAM = "api.stream"

    /** Not in the file: the build adds it from the Gradle property `auvalysGoogleWebClientId` (absent when that is empty). */
    const val GOOGLE_CLIENT = "google.client"

    /** Not in the file either: the streaming API's key, from the Gradle property `auvalysApiKey` (b65). */
    const val API_KEY = "api.key"
}

/**
 * The vault of the sealed strings (docs/spec/SEAL.md): the server address and its routes, the user agents and the Google
 * client id are not plain text in the APK. The build encrypts them with a key that comes from the signing certificate
 * (`SealTask`); this object derives the same key from the certificate the phone says the app is signed with and opens
 * them on first use.
 *
 * It FAILS CLOSED: an APK that was re-signed (or whose blobs were changed) derives another key, so [get] returns null for
 * every name and the features that need the server switch themselves off (each caller handles the null; the first null
 * raises [SealNotice] once). What it is NOT: protection against anyone who watches the traffic or hooks the running app,
 * and not a secret (the key comes from public data inside the APK). It is hygiene against casual reading.
 *
 * [get] never throws and logs nothing. A name that this build does not have (the Google client id when the property was
 * empty) is simply null and is not a failure.
 */
internal object Sealed {
    private val cache = ConcurrentHashMap<String, String>()

    @Volatile private var context: Context? = null

    @Volatile private var key: ByteArray? = null

    /** The key was tried (it works or it does not) and is not tried again in this process. */
    @Volatile private var keyTried = false

    @Volatile private var blobs: Map<String, String> = SealedBlobs.data

    /** A key put in by a test (null inside = the failure path); never set in the app. */
    private class Forced(val key: ByteArray?)

    @Volatile private var forced: Forced? = null

    /** Called first thing from `Application.onCreate` (every process: the crash screen's too). */
    fun init(context: Context) {
        this.context = context.applicationContext ?: context
    }

    /** The key, or null (not initialised yet, or the certificate does not open this build). */
    private fun key(): ByteArray? {
        forced?.let { return it.key }
        key?.let { return it }
        if (keyTried) return null
        val ctx = context ?: return null
        synchronized(this) {
            key?.let { return it }
            if (keyTried) return null
            val derived = SealSigner.certificate(ctx)?.let { SealCodec.deriveKey(BuildConfig.SEAL_SALT, it) }
            key = derived
            keyTried = true
            return derived
        }
    }

    /** Whether a verdict can be given at all: after [init] (or in a test that put a key in). */
    private fun initialised(): Boolean = forced != null || context != null || key != null

    /**
     * The sealed [name], or null when this build does not have it or the vault is closed. A closed vault raises
     * [SealNotice] (once per process).
     */
    fun get(name: String): String? {
        cache[name]?.let { return it }
        val blob = blobs[name] ?: return null
        if (!initialised()) return null
        val value = key()?.let { SealCodec.open(blob, name, it) }
        if (value == null) {
            SealNotice.raise()
            return null
        }
        cache[name] = value
        return value
    }

    /** True when the vault opens (the server address can be read). Raises [SealNotice] when it does not. */
    fun available(): Boolean = serverBase() != null

    // ---- typed accessors: null = the vault is closed (or the build lacks the name) --------------------------------------

    /** `https://srv.auvalys.id`, without a trailing slash. */
    fun serverBase(): String? = get(SealNames.SERVER_BASE)?.trimEnd('/')

    /** `srv.auvalys.id`. */
    fun serverHost(): String? = serverBase()?.substringAfter("://")

    /** `wss://srv.auvalys.id/v1/live`. */
    fun liveUrl(): String? {
        val host = serverHost() ?: return null
        val route = get(SealNames.SERVER_LIVE) ?: return null
        return "wss://$host$route"
    }

    /** `/v1/crash`. */
    fun crashRoute(): String? = get(SealNames.SERVER_CRASH)

    /** `/v1/update/latest?pkg=` (the package id follows). */
    fun updateLatestRoute(): String? = get(SealNames.UPDATE_LATEST)

    /** `/v1/update/apk/` (`<package>/<code>` follows). */
    fun updateApkRoute(): String? = get(SealNames.UPDATE_APK)

    /** `/v1/admin/crashes`. */
    fun adminCrashesRoute(): String? = get(SealNames.ADMIN_CRASHES)

    /** `/t/` (Titik Temu invite links). */
    fun temuRoute(): String? = get(SealNames.LINK_TEMU)

    /** `/r/` (Dengar Bersama invite links). */
    fun roomRoute(): String? = get(SealNames.LINK_ROOM)

    /** `https://srv.auvalys.id/t/`, the front of a Titik Temu invite link. */
    fun temuLinkPrefix(): String? = serverBase()?.let { base -> temuRoute()?.let { base + it } }

    /** `https://srv.auvalys.id/r/`, the front of a room invite link. */
    fun roomLinkPrefix(): String? = serverBase()?.let { base -> roomRoute()?.let { base + it } }

    /** `/p/` (shared playlist links). */
    fun playlistRoute(): String? = get(SealNames.LINK_PLAYLIST)

    /** `https://srv.auvalys.id/p/`, the front of a shared playlist link. */
    fun playlistLinkPrefix(): String? = serverBase()?.let { base -> playlistRoute()?.let { base + it } }

    /** `Auvalys/<version> Android`, what the server calls send as their user agent. */
    fun appAgent(version: String): String? = get(SealNames.UA_APP)?.replace("{v}", version)

    /** `Auvalys Android`, the user agent of a call that does not carry the version. */
    fun plainAgent(): String? = get(SealNames.UA_PLAIN)

    /** The mobile Chrome user agent the Spotify sign-in page falls back to. */
    fun mobileChromeAgent(): String? = get(SealNames.UA_CHROME_MOBILE)

    /** Wikidata's API (the recap's genres, b58). */
    fun wikiApi(): String? = get(SealNames.WIKI_API)

    /** Wikidata's query service. */
    fun wikiQuery(): String? = get(SealNames.WIKI_QUERY)

    /** The user agent Wikimedia's policy asks for (the app, its version and a contact page). */
    fun wikiAgent(version: String): String? = get(SealNames.UA_WIKI)?.replace("{v}", version)

    /** `https://srv.auvalys.id/search`, the streaming API search endpoint (b59). */
    fun apiSearch(): String? = serverBase()?.let { base -> get(SealNames.API_SEARCH)?.let { base + it } }

    /** `https://srv.auvalys.id/stream/`, the streaming API stream base (b59; append track id + "?quality=..."). */
    fun apiStream(): String? = serverBase()?.let { base -> get(SealNames.API_STREAM)?.let { base + it } }

    /** The public Google Web client id of the sign-in; null when the build has none (or the vault is closed). */
    fun googleClientId(): String? = get(SealNames.GOOGLE_CLIENT)

    /** The streaming API's key (sent as `X-API-Key` by [ApiKeyInterceptor]); null when the build has none. */
    fun apiKey(): String? = get(SealNames.API_KEY)

    // ---- the test seam (JVM tests have no package manager) ---------------------------------------------------------------

    /** Opens the vault of a test with [blobs] sealed under [key]; a null [key] is the closed vault (a re-signed APK). */
    internal fun useForTest(blobs: Map<String, String>, key: ByteArray?) {
        this.blobs = blobs
        forced = Forced(key)
        cache.clear()
        SealNotice.resetForTest()
    }

    /** Back to the generated blobs and the signing certificate. */
    internal fun resetForTest() {
        blobs = SealedBlobs.data
        forced = null
        cache.clear()
        SealNotice.resetForTest()
    }
}
