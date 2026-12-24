package com.auvalys.music.feature.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.auvalys.engine.spotify.SpotifyClient
import com.auvalys.engine.spotify.SpotifyException
import com.auvalys.engine.spotify.SpotifyParsers
import com.auvalys.engine.spotify.SpotifyToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Spotify's cookies and web storage inside the app's embedded browser (shared with the YouTube sign-in). */
object SpotifyWebData {
    private val ORIGINS = listOf("https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com", "https://spotify.com")

    /** The sp_dc / sp_t cookie value currently in the browser for open.spotify.com, or null. */
    fun cookie(name: String): String? =
        runCatching { CookieManager.getInstance().getCookie("https://open.spotify.com") }.getOrNull()
            ?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }

    /** Puts the session cookie where the web player expects it. Main thread. */
    fun setSessionCookie(spDc: String) {
        val cm = CookieManager.getInstance()
        val value = "sp_dc=$spDc; Domain=.spotify.com; Path=/; Secure; HttpOnly; SameSite=None"
        cm.setCookie("https://open.spotify.com", value)
        cm.setCookie("https://accounts.spotify.com", value)
    }

    /** Wipes Spotify's web storage only (the YouTube sign-in shares the browser and must survive). */
    fun wipeStorage() {
        val ws = WebStorage.getInstance()
        for (o in ORIGINS) runCatching { ws.deleteOrigin(o) }
    }

    /** Deletes Spotify's cookies only, by expiring each of them. Main thread. */
    fun deleteCookies() {
        val cm = CookieManager.getInstance()
        for (origin in ORIGINS) {
            val names = runCatching { cm.getCookie(origin) }.getOrNull()?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotEmpty() }.orEmpty()
            for (n in names) {
                for (domain in listOf(null, ".spotify.com", Uri.parse(origin).host)) {
                    val d = if (domain != null) "; Domain=$domain" else ""
                    runCatching { cm.setCookie(origin, "$n=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/$d") }
                }
            }
        }
        runCatching { cm.flush() }
    }
}

/**
 * Gets a web-player token the way the official web player does: a hidden embedded browser (desktop Chrome user agent)
 * with the session cookie loads open.spotify.com, and only the answer of the page's own request to
 * open.spotify.com/api/token is read (exact host and path; answers over 20,000 characters ignored). The request is
 * passed through unchanged, so the page keeps working; nothing is injected into the page.
 */
internal class HiddenTokenPage(private val context: Context, private val http: OkHttpClient) {
    sealed interface Outcome {
        class Token(val token: SpotifyToken) : Outcome

        data object Expired : Outcome

        data object Offline : Outcome

        data object Failed : Outcome
    }

    private val main = Handler(Looper.getMainLooper())

    // the page's own token request is repeated with the browser's cookies; never redirected
    private val proxy = http.newBuilder().followRedirects(false).followSslRedirects(false).connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    suspend fun fetch(spDc: String): Outcome {
        val result = CompletableDeferred<Outcome>()
        val holder = arrayOfNulls<WebView>(1)
        withContext(Dispatchers.Main) {
            runCatching { holder[0] = open(spDc, result) }.onFailure { result.complete(Outcome.Failed) }
        }
        val outcome = withTimeoutOrNull(20_000) { result.await() } ?: Outcome.Failed
        withContext(Dispatchers.Main) {
            holder[0]?.let { w ->
                runCatching {
                    w.stopLoading()
                    w.webViewClient = WebViewClient()
                    w.loadUrl("about:blank")
                    w.destroy()
                }
            }
        }
        return outcome
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(spDc: String, result: CompletableDeferred<Outcome>): WebView {
        SpotifyWebData.wipeStorage()
        SpotifyWebData.setSessionCookie(spDc)
        val web = WebView(context.applicationContext)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkImage = true
            loadsImagesAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = SpotifyClient.DESKTOP_UA
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        val finished = AtomicBoolean(false)
        val sawAnonymous = AtomicBoolean(false)
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val u = request.url
                    if (u.scheme != "https" || u.host != "open.spotify.com" || u.path != "/api/token") return null
                    return passThrough(request, result, sawAnonymous, finished)
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    val u = url?.let(Uri::parse) ?: return
                    if (u.host == "accounts.spotify.com" && u.path.orEmpty().contains("login")) result.complete(Outcome.Expired)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    val u = url?.let(Uri::parse) ?: return
                    if (u.host == "accounts.spotify.com" && u.path.orEmpty().contains("login")) {
                        result.complete(Outcome.Expired)
                        return
                    }
                    if (u.host == "open.spotify.com") {
                        finished.set(true)
                        // the page has loaded; if only a signed-out token came, give it a moment, then call it expired
                        main.postDelayed({ if (sawAnonymous.get()) result.complete(Outcome.Expired) }, 2500)
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) result.complete(Outcome.Offline)
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val host = request.url.host.orEmpty()
                    return !(request.url.scheme == "https" && (host == "spotify.com" || host.endsWith(".spotify.com")))
                }
            }
        web.loadUrl("https://open.spotify.com/")
        return web
    }

    /** Background thread (WebView network thread). */
    private fun passThrough(
        request: WebResourceRequest,
        result: CompletableDeferred<Outcome>,
        sawAnonymous: AtomicBoolean,
        finished: AtomicBoolean,
    ): WebResourceResponse? {
        if (request.method != "GET") return null
        return try {
            val url = request.url.toString()
            val b = Request.Builder().url(url).get()
            for ((k, v) in request.requestHeaders) {
                if (k.equals("Cookie", true) || k.equals("Host", true)) continue
                b.header(k, v)
            }
            b.header("User-Agent", SpotifyClient.DESKTOP_UA)
            CookieManager.getInstance().getCookie(url)?.let { b.header("Cookie", it) }
            proxy.newCall(b.build()).execute().use { r ->
                val bytes = r.body?.bytes() ?: ByteArray(0)
                if (r.isSuccessful && bytes.size <= 20_000) {
                    val answer = SpotifyParsers.tokenAnswer(String(bytes, Charsets.UTF_8))
                    when {
                        answer?.token != null && !answer.anonymous -> result.complete(Outcome.Token(answer.token!!))
                        answer?.anonymous == true -> {
                            sawAnonymous.set(true)
                            if (finished.get()) main.postDelayed({ result.complete(Outcome.Expired) }, 2500)
                        }
                    }
                } else if (r.code == 401 || r.code == 403) {
                    sawAnonymous.set(true)
                }
                val type = r.header("Content-Type")?.substringBefore(';')?.trim() ?: "application/json"
                val headers = r.headers.toMultimap().filterKeys { !it.equals("Content-Type", true) && !it.equals("Content-Length", true) && !it.equals("Set-Cookie", true) }
                    .mapValues { it.value.joinToString(", ") }
                WebResourceResponse(type, "utf-8", r.code, r.message.ifEmpty { "OK" }, headers, ByteArrayInputStream(bytes))
            }
        } catch (e: Exception) {
            if (e is java.net.UnknownHostException || e is java.net.ConnectException) result.complete(Outcome.Offline)
            null
        }
    }

    companion object {
        /** Maps an outcome to the exception the screens understand. */
        fun failure(o: Outcome): SpotifyException =
            when (o) {
                Outcome.Expired -> SpotifyException.SignInExpired()
                Outcome.Offline -> SpotifyException.Offline()
                else -> SpotifyException.Failed("could not sign in")
            }
    }
}
