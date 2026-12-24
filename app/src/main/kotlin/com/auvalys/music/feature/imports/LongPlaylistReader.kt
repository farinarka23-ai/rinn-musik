package com.auvalys.music.feature.imports

import android.annotation.SuppressLint
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.auvalys.engine.spotify.SpotifyClient
import com.auvalys.engine.spotify.SpotifyRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.coroutines.resume

/**
 * Reads a Spotify playlist longer than the 100 songs of its embed page (30.3 phase 2): the public page
 * open.spotify.com/playlist/{id} is opened in a hidden, almost invisible embedded browser (900 x 700 dp, attached to
 * the window behind the app's content so it keeps rendering; desktop Chrome user agent; images not loaded; only
 * open.spotify.com is followed). A script scrolls the song table and collects number, title, artists and length of
 * each row, reads the announced total, sweeps again from the top up to 3 times in finer steps when rows were skipped,
 * and stops when done or when no scroller is found. At most 75 s, polled every 400 ms. Nothing is bridged into the page:
 * results come back as the script's return value.
 */
object LongPlaylistReader {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ES5 only (old Android System WebView versions)
    private const val STEP_SCRIPT =
        """
(function(){
  var s = window.__auRead || (window.__auRead = {rows:{}, sent:{}, sweep:0, steps:[0.8,0.5,0.35,0.25], idle:0});
  function txt(e){ return e ? (e.textContent || '').replace(/\s+/g,' ').trim() : ''; }
  var total = null;
  var body = document.body ? (document.body.innerText || '') : '';
  var m = body.match(/([0-9][0-9.,]*)\s+(songs|song|lagu)/i);
  if (m) total = parseInt(m[1].replace(/[.,]/g, ''), 10);
  var grid = document.querySelector('[data-testid="playlist-tracklist"]') || document.querySelector('[role="grid"]');
  if (!grid) return JSON.stringify({grid:false, total:total});
  var fresh = [];
  var rows = grid.querySelectorAll('[role="row"]');
  for (var k = 0; k < rows.length; k++) {
    var r = rows[k];
    var idx = parseInt(r.getAttribute('aria-rowindex') || '0', 10);
    var link = r.querySelector('a[href*="/track/"]');
    if (!idx || !link || s.rows[idx]) continue;
    var title = txt(link.querySelector('div')) || txt(link);
    var as = r.querySelectorAll('a[href*="/artist/"]');
    var artists = [];
    for (var j = 0; j < as.length; j++) { var t = txt(as[j]); if (t && artists.indexOf(t) < 0) artists.push(t); }
    var dur = null;
    var cells = r.querySelectorAll('[role="gridcell"]');
    for (var c = cells.length - 1; c >= 0; c--) {
      var mm = txt(cells[c]).match(/^(\d+):(\d\d)$/);
      if (mm) { dur = parseInt(mm[1], 10) * 60 + parseInt(mm[2], 10); break; }
    }
    s.rows[idx] = 1;
    fresh.push({n: idx, t: title, a: artists, d: dur});
  }
  var sc = grid;
  while (sc && sc !== document.body && sc !== document.documentElement) {
    var st = window.getComputedStyle(sc);
    if ((st.overflowY === 'auto' || st.overflowY === 'scroll') && sc.scrollHeight > sc.clientHeight + 10) break;
    sc = sc.parentElement;
  }
  if (!sc || sc === document.body || sc === document.documentElement) {
    sc = document.scrollingElement;
    if (!sc || sc.scrollHeight <= sc.clientHeight + 10) return JSON.stringify({grid:true, scroller:false, rows:fresh, total:total});
  }
  var atEnd = sc.scrollTop + sc.clientHeight >= sc.scrollHeight - 4;
  if (fresh.length === 0 && atEnd) s.idle++; else s.idle = 0;
  var done = false;
  if (s.idle >= 2) {
    s.idle = 0;
    s.sweep++;
    if (s.sweep >= s.steps.length) done = true; else sc.scrollTop = 0;
  } else {
    sc.scrollTop = sc.scrollTop + Math.max(80, Math.floor(sc.clientHeight * s.steps[Math.min(s.sweep, s.steps.length - 1)]));
  }
  return JSON.stringify({grid:true, scroller:true, rows:fresh, total:total, endOfSweep: s.idle === 0 && atEnd, sweeps: s.sweep, done: done});
})()
"""

    private class Row(val n: Int, val title: String, val artists: List<String>, val duration: Int?)

    /** Must be called with an activity whose window is showing. Returns null when no embedded browser exists. */
    suspend fun read(activity: Activity, ref: SpotifyRef, onProgress: (Int, Int?) -> Unit): LongRead? {
        val rows = HashMap<Int, Row>()
        var announced: Int? = null
        var failure: String? = null
        val host = withContext(Dispatchers.Main) { runCatching { attach(activity, ref) }.getOrNull() } ?: return null
        try {
            val finished =
                withTimeoutOrNull<Boolean>(75_000) {
                    var noGridSince = System.currentTimeMillis()
                    while (true) {
                        delay(400)
                        host.failure?.let {
                            failure = it
                            return@withTimeoutOrNull false
                        }
                        val raw = withContext(Dispatchers.Main) { evaluate(host.web) } ?: continue
                        val text = unquote(raw) ?: continue
                        val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: continue
                        (o["total"] as? JsonPrimitive)?.intOrNull?.let { announced = it }
                        if ((o["grid"] as? JsonPrimitive)?.booleanOrNull != true) {
                            if (host.loaded && System.currentTimeMillis() - noGridSince > 15_000) {
                                failure = "The page layout changed: no song table was found."
                                return@withTimeoutOrNull false
                            }
                            continue
                        }
                        noGridSince = System.currentTimeMillis()
                        (o["rows"] as? JsonArray)?.forEach { e ->
                            val r = e as? JsonObject ?: return@forEach
                            val n = (r["n"] as? JsonPrimitive)?.intOrNull ?: return@forEach
                            val title = (r["t"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@forEach
                            val artists = (r["a"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }.orEmpty()
                            rows[n] = Row(n, title, artists, (r["d"] as? JsonPrimitive)?.intOrNull)
                        }
                        onProgress(rows.size, announced)
                        val total = announced
                        if (total != null && rows.size >= total) return@withTimeoutOrNull true
                        if ((o["scroller"] as? JsonPrimitive)?.booleanOrNull == false) {
                            if (rows.isEmpty()) failure = "No scrolling area was found on the page."
                            return@withTimeoutOrNull rows.isNotEmpty()
                        }
                        if ((o["done"] as? JsonPrimitive)?.booleanOrNull == true) return@withTimeoutOrNull true
                    }
                    @Suppress("UNREACHABLE_CODE")
                    true
                }
            if (finished == null && failure == null) failure = "Timed out after 75 s (${rows.size} songs read)."
        } finally {
            withContext(Dispatchers.Main) { detach(host) }
        }
        val songs = rows.values.sortedBy { it.n }.map { WantedSong(it.title, it.artists, it.duration) }
        return LongRead(songs, announced, failure)
    }

    private class Host(val web: WebView, val frame: FrameLayout) {
        @Volatile var failure: String? = null

        @Volatile var loaded = false
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun attach(activity: Activity, ref: SpotifyRef): Host {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        val frame = FrameLayout(activity)
        val web = WebView(activity)
        val host = Host(web, frame)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            userAgentString = SpotifyClient.DESKTOP_UA
        }
        web.isFocusable = false
        web.isFocusableInTouchMode = false
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !(request.url.scheme == "https" && request.url.host == "open.spotify.com")

                override fun onPageFinished(view: WebView, url: String?) {
                    host.loaded = true
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) host.failure = "Network error: ${error.description}"
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                    host.failure = "The browser's render process stopped."
                    return true
                }
            }
        frame.alpha = 0.01f
        frame.addView(web, FrameLayout.LayoutParams((900 * density).toInt(), (700 * density).toInt()))
        // behind the app's own content: attached and rendering, never seen, never touched
        content.addView(frame, 0, FrameLayout.LayoutParams((900 * density).toInt(), (700 * density).toInt()))
        web.loadUrl("https://open.spotify.com/playlist/${ref.id}", mapOf("Accept-Language" to "en-US,en;q=0.8"))
        return host
    }

    private fun detach(host: Host) {
        runCatching {
            host.web.stopLoading()
            (host.frame.parent as? ViewGroup)?.removeView(host.frame)
            host.frame.removeAllViews()
            host.web.destroy()
        }
    }

    private suspend fun evaluate(web: WebView): String? =
        suspendCancellableCoroutine { cont ->
            runCatching { web.evaluateJavascript(STEP_SCRIPT) { v -> if (cont.isActive) cont.resume(v) } }
                .onFailure { if (cont.isActive) cont.resume(null) }
        }

    /** evaluateJavascript gives the returned string JSON-encoded. */
    private fun unquote(raw: String): String? {
        if (raw == "null" || raw.isBlank()) return null
        return runCatching { (json.parseToJsonElement(raw) as? JsonPrimitive)?.content }.getOrNull()
    }
}
