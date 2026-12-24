package com.auvalys.music.feature.account

import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.statusBarsPadding
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.components.Artwork
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.screens.common.PageTopBar
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.screens.common.bestUrl
import com.auvalys.music.ui.screens.common.problemText
import com.auvalys.music.ui.screens.common.say
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.AccountChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.resume

private const val START_URL = "https://accounts.google.com/ServiceLogin?continue=https://music.youtube.com"
private const val MUSIC_URL = "https://music.youtube.com"
private const val READ_CONFIG =
    "(function(){try{return JSON.stringify({v:ytcfg.get('VISITOR_DATA')||'',d:ytcfg.get('DATASYNC_ID')||'',s:String(ytcfg.get('SESSION_INDEX')||'0')})}catch(e){return ''}})()"

/** What the web page gave after sign-in. */
private class Captured(val cookie: String, val visitor: String?, val dataSyncId: String?, val authUser: Int)

private sealed interface SignInState {
    data object Opening : SignInState

    data object Page : SignInState

    data object Offline : SignInState

    data object Reading : SignInState

    class Choose(val channels: List<AccountChannel>, val captured: Captured) : SignInState

    data object Finishing : SignInState

    class Failed(val reason: String) : SignInState
}

/** The YouTube Music sign-in (12.1); with ARG_MODE = MODE_SWITCH it switches channel with the existing cookies. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SignInScreen(scope: ScreenScope) {
    // no screenshot, screen recording or recents picture while this page is on show (security audit SEC-15)
    com.auvalys.music.ui.components.SecureScreen()
    val graph = scope.graph
    val context = graph.app
    val switching = scope.args[YtScreens.ARG_MODE] == YtScreens.MODE_SWITCH
    var state by remember { mutableStateOf<SignInState>(SignInState.Opening) }
    var canGoBack by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val ui = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }

    fun finish(c: Captured, channel: AccountChannel?) {
        state = SignInState.Finishing
        ui.launch {
            try {
                val tube = graph.youtube.innerTube
                tube.cookie = c.cookie
                tube.authUser = c.authUser
                tube.dataSyncId = channel?.dataSyncId ?: c.dataSyncId
                val info = withContext(Dispatchers.IO) { graph.youtube.accountInfo() } ?: error(context.getString(R.string.account_no_account))
                YtSession.save(
                    context,
                    graph,
                    YtSession.Data(
                        cookie = c.cookie,
                        visitorData = c.visitor,
                        dataSyncId = tube.dataSyncId,
                        authUser = c.authUser,
                        name = info.name,
                        email = info.email,
                        handle = info.handle,
                        avatarUrl = info.thumbnails.bestUrl(240),
                    ),
                )
                web?.apply {
                    clearHistory()
                    clearCache(true)
                    clearFormData()
                }
                graph.prefs.set(AccountPrefs.WelcomeDone, true)
                AccountSync.full(graph, force = true)
                graph.scope.launch { HistoryMerge.run(graph, manual = false) }
                context.say(context.getString(R.string.account_signed_in_as, info.name))
                scope.back()
            } catch (e: Exception) {
                // put back the session that was there before (switching) or none
                YtSession.current.let { old ->
                    graph.youtube.innerTube.cookie = old?.cookie
                    graph.youtube.innerTube.authUser = old?.authUser ?: 0
                    graph.youtube.innerTube.dataSyncId = old?.dataSyncId
                }
                state = SignInState.Failed(e.message?.takeIf { it.isNotBlank() && e !is java.io.IOException } ?: context.problemText(e))
            }
        }
    }

    fun read(view: WebView) {
        if (reading) return
        reading = true
        state = SignInState.Reading
        ui.launch {
            var captured: Captured? = null
            for (attempt in 0 until 20) {
                val cookie = CookieManager.getInstance().getCookie(MUSIC_URL).orEmpty()
                if (cookie.contains("SAPISID")) {
                    val raw = view.evaluate(READ_CONFIG)
                    val obj = runCatching { Json.parseToJsonElement(Json.decodeFromString<String>(raw)) as JsonObject }.getOrNull()
                    if (obj != null) {
                        val v = (obj["v"] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }
                        val d = (obj["d"] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }
                        val s = (obj["s"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                        captured = Captured(cookie, v, d, s)
                        break
                    }
                }
                delay(500)
            }
            reading = false
            val c = captured
            if (c == null) {
                state = SignInState.Failed(context.getString(R.string.account_read_failed))
                return@launch
            }
            val tube = graph.youtube.innerTube
            tube.cookie = c.cookie
            tube.authUser = c.authUser
            tube.dataSyncId = c.dataSyncId
            val channels = runCatching { withContext(Dispatchers.IO) { graph.youtube.channels() } }.getOrDefault(emptyList())
            if (channels.size > 1) state = SignInState.Choose(channels, c) else finish(c, channels.firstOrNull())
        }
    }

    DisposableEffect(Unit) { onDispose { web?.destroy() } }
    BackHandler(enabled = canGoBack && state is SignInState.Page) { web?.goBack() }

    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        // the old header: back arrow, the red YouTube Music mark (26 dp) and the 20 sp bold title in one row
        val nav = com.auvalys.music.ui.nav.LocalNavigator.current
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.auvalys.music.ui.components.BackButton(onBack = scope.back, onLongClick = { nav?.backToRoot() })
            YouTubeMusicMark(Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (switching) R.string.account_switch_channel else R.string.account_sign_in_title),
                style = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = Au.colors.text,
                maxLines = 1,
            )
        }
        // a 2 dp progress line in YouTube red while the page loads
        if (state is SignInState.Opening || state is SignInState.Reading || state is SignInState.Finishing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Color(0xFFFF0000), trackColor = Color.Transparent)
        } else {
            Spacer(Modifier.height(2.dp))
        }
        // the web page in a rounded frame: 16 dp side margins, 8 dp top and bottom, 24 dp corners, surface-1 behind it
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp)).background(Au.colors.surface)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // MATCH_PARENT, or the page's viewport height (100vh) is zero
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        CookieManager.getInstance().setAcceptCookie(true)
                        webViewClient =
                            object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url
                                    // web pages only. An `intent:` link ("open in the YouTube app") is swallowed: a page must never be
                                    // able to start an activity of this app or of another one (SEC-07)
                                    return when (url.scheme) {
                                        "http", "https" -> false
                                        else -> true
                                    }
                                }

                                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                    if (state is SignInState.Offline) state = SignInState.Opening
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    canGoBack = view.canGoBack()
                                    if (state is SignInState.Opening) state = SignInState.Page
                                    val host = url?.let { Uri.parse(it).host }
                                    if (host == "music.youtube.com" && state !is SignInState.Choose && state !is SignInState.Finishing) read(view)
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) state = SignInState.Offline
                                }
                            }
                        loadUrl(if (switching) MUSIC_URL else START_URL)
                        web = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            when (val s = state) {
                SignInState.Opening -> Cover {
                    YouTubeMusicMark(Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.account_opening), style = Au.type.small, color = Au.colors.muted)
                }
                SignInState.Offline -> Cover {
                    Icon(com.auvalys.music.ui.icons.AuIcons.Warning, null, tint = Au.colors.muted, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.account_offline_title), style = com.auvalys.music.ui.settings.rowTitleStyle(), color = Au.colors.text)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.account_offline_text), style = Au.type.small, color = Au.colors.muted, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.width(180.dp).height(48.dp).clip(RoundedCornerShape(24.dp)).background(Au.colors.accent).clickable { state = SignInState.Opening; web?.reload() },
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.retry), style = Au.type.button, color = Au.colors.onAccent) }
                }
                SignInState.Finishing, SignInState.Reading -> Cover { CircularProgressIndicator(color = Au.colors.accent) }
                // the old failure: a dialog "Gagal masuk" with the reason and one filled "Coba lagi"
                is SignInState.Failed ->
                    com.auvalys.music.ui.settings.AuAlert(
                        stringResource(R.string.account_login_failed_title),
                        stringResource(R.string.account_login_failed, s.reason),
                        listOf(
                            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.retry), main = true) {
                                state = SignInState.Opening
                                web?.loadUrl(if (switching) MUSIC_URL else START_URL)
                            },
                        ),
                        onDismiss = {},
                        dismissible = false,
                    )
                else -> {}
            }
        }
        if (!switching) {
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(com.auvalys.music.ui.icons.AuIcons.Lock, null, tint = Au.colors.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.account_reassure), style = Au.type.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = Au.colors.muted)
            }
        }
    }

    (state as? SignInState.Choose)?.let { c ->
        ChannelPicker(c.channels, onDismiss = { state = SignInState.Page }) { picked ->
            val url = picked.signInUrl
            if (picked.selected || url == null) {
                finish(c.captured, picked)
            } else {
                state = SignInState.Opening
                web?.loadUrl(url)
            }
        }
    }
}

@Composable
private fun Cover(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(Au.colors.surface).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { content() }
}

private suspend fun WebView.evaluate(script: String): String =
    suspendCancellableCoroutine { cont -> evaluateJavascript(script) { cont.resume(it ?: "") } }

@Composable
private fun ChannelPicker(channels: List<AccountChannel>, onDismiss: () -> Unit, onContinue: (AccountChannel) -> Unit) {
    var chosen by remember { mutableStateOf(channels.firstOrNull { it.selected } ?: channels.first()) }
    val c = Au.colors
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.account_choose_channel),
        stringResource(R.string.account_choose_channel_text),
        listOf(com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.account_continue), main = true, enabled = chosen.selected || chosen.signInUrl != null) { onContinue(chosen) }),
        onDismiss,
        dismissible = false,
    ) {
        LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(channels, key = { it.pageId ?: it.dataSyncId ?: it.name }) { ch ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (chosen == ch) c.accentSoft else c.surface).clickable { chosen = ch }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(ch.thumbnails, 40.dp, shape = CircleShape, px = 120)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ch.name, style = Au.type.item, color = c.text)
                        ch.handle?.let { Text(it, style = Au.type.small, color = c.muted) }
                        ch.byline?.let { Text(it, style = Au.type.small, color = c.muted) }
                    }
                    RadioButton(selected = chosen == ch, onClick = { chosen = ch }, colors = RadioButtonDefaults.colors(selectedColor = c.accent))
                }
            }
        }
    }
}

/** Token login (advanced; 12.1): the session typed in by hand. */
@Composable
internal fun TokenLoginScreen(scope: ScreenScope) {
    // no screenshot, screen recording or recents picture while this page is on show (security audit SEC-15)
    com.auvalys.music.ui.components.SecureScreen()
    val graph = scope.graph
    val old = YtSession.current
    var cookie by remember { mutableStateOf(old?.cookie.orEmpty()) }
    var visitor by remember { mutableStateOf(old?.visitorData.orEmpty()) }
    var dataSync by remember { mutableStateOf(old?.dataSyncId.orEmpty()) }
    var authUser by remember { mutableStateOf((old?.authUser ?: 0).toString()) }
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var email by remember { mutableStateOf(old?.email.orEmpty()) }
    var handle by remember { mutableStateOf(old?.handle.orEmpty()) }
    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        PageTopBar(stringResource(R.string.account_token_login), scope.back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(cookie, { cookie = it }, label = { Text(stringResource(R.string.account_token_cookie)) }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            OutlinedTextField(visitor, { visitor = it }, label = { Text(stringResource(R.string.account_token_visitor)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(dataSync, { dataSync = it }, label = { Text(stringResource(R.string.account_token_datasync)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(authUser, { authUser = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.account_token_authuser)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.account_token_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it }, label = { Text(stringResource(R.string.account_token_email)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(handle, { handle = it }, label = { Text(stringResource(R.string.account_token_handle)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            PillButton(stringResource(R.string.explore_set_save)) {
                if (!cookie.contains("SAPISID")) {
                    graph.app.say(R.string.account_token_needs_sapisid)
                    return@PillButton
                }
                YtSession.save(
                    graph.app,
                    graph,
                    YtSession.Data(
                        cookie = cookie.trim(),
                        visitorData = visitor.trim().ifEmpty { null },
                        dataSyncId = dataSync.trim().ifEmpty { null },
                        authUser = authUser.toIntOrNull() ?: 0,
                        name = name.trim().ifEmpty { null },
                        email = email.trim().ifEmpty { null },
                        handle = handle.trim().ifEmpty { null },
                        avatarUrl = old?.avatarUrl,
                    ),
                )
                graph.scope.launch { refreshProfile(graph) }
                AccountSync.full(graph, force = true)
                scope.back()
            }
            Spacer(Modifier.size(scope.bottomPadding.calculateBottomPadding()))
        }
    }
}

/** Reads the account's name and picture again (after a token login). */
internal suspend fun refreshProfile(graph: com.auvalys.music.AppGraph) {
    val info = runCatching { withContext(Dispatchers.IO) { graph.youtube.accountInfo() } }.getOrNull() ?: return
    YtSession.updateProfile(graph.app, graph, info.name, info.email, info.handle, info.thumbnails.bestUrl(240))
}

