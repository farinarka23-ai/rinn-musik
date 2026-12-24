package com.auvalys.music.feature.spotify

import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.launch

private const val LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
private val ALLOWED = listOf("spotify.com", "scdn.co", "google.com", "gstatic.com", "facebook.com", "apple.com")
private val PAGE_BG = Color(0xFF121212)

private fun allowed(url: android.net.Uri): Boolean {
    if (url.scheme != "https") return false
    val h = url.host?.lowercase() ?: return false
    return ALLOWED.any { h == it || h.endsWith(".$it") }
}

/** The device's own web-view user agent without the web-view markers, so the page sees mobile Chrome. */
private fun mobileChromeUa(context: android.content.Context): String {
    // a sealed string (docs/spec/SEAL.md); a closed vault falls back to the plain browser prefix
    val fallback = Sealed.mobileChromeAgent() ?: "Mozilla/5.0 (Linux; Android)"
    val ua = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull() ?: return fallback
    if (!ua.contains("Chrome/")) return fallback
    return ua.replace("; wv)", ")")
        .replace(Regex(" Version/[0-9.]+"), "")
        .replace(Regex("; Build/[^;)]+"), "")
        .replace(Regex(" Build/[^;)]+"), "")
}

/**
 * Spotify sign-in (19.3) in an embedded browser on Spotify's official page. Done when the page lands on
 * https://open.spotify.com (page finish or a single-page address change) and the "sp_dc" session cookie exists: the
 * cookie is read once, the browser is hidden at once, and the sign-in is stored. No script bridge is added.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SpotifyLoginScreen(scope: ScreenScope) {
    // no screenshot, screen recording or recents picture while this page is on show (security audit SEC-15)
    com.auvalys.music.ui.components.SecureScreen()
    val context = LocalContext.current
    val coroutines = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var painted by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val web = remember { mutableStateOf<WebView?>(null) }

    fun finish(cookie: String) {
        if (done) return
        done = true
        connecting = true
        web.value?.let { w ->
            w.visibility = View.INVISIBLE
            w.stopLoading()
        }
        coroutines.launch {
            val ok = SpotifyFeature.api.connect(cookie)
            if (ok) {
                runCatching { CookieManager.getInstance().flush() }
                scope.back()
            } else {
                Toast.makeText(context, R.string.spotify_signin_store_failed, Toast.LENGTH_LONG).show()
                done = false
                connecting = false
                web.value?.visibility = View.VISIBLE
            }
        }
    }

    fun check(url: String?) {
        val u = url?.let(android.net.Uri::parse) ?: return
        if (u.scheme != "https" || u.host != "open.spotify.com") return
        SpotifyWebData.cookie("sp_dc")?.let(::finish)
    }

    BackHandler {
        val w = web.value
        if (w != null && w.canGoBack() && !connecting) w.goBack() else scope.back()
    }

    val c = Au.colors
    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = scope.back) { Icon(AuIcons.Close, stringResource(R.string.spotify_back), tint = c.text) }
                Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.spotify_signin_title),
                    style = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                    color = c.text,
                )
            }
            if (progress in 0.01f..0.99f && !offline) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(2.dp), color = SpotifyGreen, trackColor = Color.Transparent)
            } else {
                Spacer(Modifier.height(2.dp))
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).background(c.surface)) {
                if (!offline) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { w ->
                            if (web.value === w) web.value = null
                            runCatching {
                                w.stopLoading()
                                w.destroy()
                            }
                        },
                        factory = { ctx ->
                            WebView(ctx).apply {
                                // a WebView that is not MATCH_PARENT lays pages out with a zero viewport height (100vh
                                // = 0): Spotify's sign-in page sits in an "inset: 0" box and stayed blank
                                layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                                setBackgroundColor(android.graphics.Color.rgb(0x12, 0x12, 0x12))
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    userAgentString = mobileChromeUa(ctx)
                                }
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                webChromeClient =
                                    object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                                            progress = newProgress / 100f
                                        }
                                    }
                                webViewClient =
                                    object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !allowed(request.url)

                                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                            check(url)
                                        }

                                        override fun onPageCommitVisible(view: WebView, url: String?) {
                                            painted = true
                                        }

                                        override fun onPageFinished(view: WebView, url: String?) {
                                            painted = true
                                            check(url)
                                        }

                                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                            check(url)
                                        }

                                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                            if (request.isForMainFrame && !done) offline = true
                                        }
                                    }
                                web.value = this
                                loadUrl(LOGIN_URL)
                            }
                        },
                    )
                }
                if (!painted && !offline || connecting) {
                    Column(
                        Modifier.fillMaxSize().background(c.surface),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size(56.dp))
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(if (connecting) R.string.spotify_signin_connecting else R.string.spotify_signin_opening),
                            style = Au.type.small,
                            color = c.muted,
                        )
                    }
                }
                if (offline) {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(ConnectIcons.Alert, null, tint = c.muted, modifier = Modifier.size(40.dp))
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.spotify_signin_offline), style = com.auvalys.music.ui.settings.rowTitleStyle(), color = c.text)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.spotify_signin_offline_text), style = Au.type.small, color = c.muted, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        WideButton(stringResource(R.string.spotify_retry), modifier = Modifier.width(180.dp), container = c.accent, content = c.onAccent) {
                            painted = false
                            progress = 0f
                            offline = false
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Icon(AuIcons.Lock, null, tint = c.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.spotify_signin_privacy), style = Au.type.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = c.muted)
            }
        }
    }
}
