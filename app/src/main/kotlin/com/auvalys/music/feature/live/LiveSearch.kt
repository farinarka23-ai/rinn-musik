package com.auvalys.music.feature.live

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import com.auvalys.engine.model.pick
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.account.auvalys.AlertField
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.RowCover
import com.auvalys.music.ui.components.SpecRow
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.formatDuration
import com.auvalys.music.ui.components.joinArtists
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.LocalPopupSnapshot
import com.auvalys.music.ui.theme.PopMotion
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.PopupBackdrop
import com.auvalys.music.ui.theme.PopupWindowSetup
import com.auvalys.music.ui.theme.PressPoint.watchPresses
import com.auvalys.music.ui.theme.popLine
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.popupMaterial
import com.auvalys.music.ui.theme.popupPane
import com.auvalys.music.ui.theme.popupRim
import com.auvalys.music.ui.theme.popupSpot
import com.auvalys.music.ui.theme.rememberPopupSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What happened to a picked song: done (it shows a check mark), or a message under the field. */
internal sealed interface PickResult {
    data object Done : PickResult

    class Failed(val message: String) : PickResult
}

/**
 * "Tambah lagu" (host) / "Usulkan lagu" (member): a centred iOS pop-up above the keyboard (DENGAR-BERSAMA-2.md 3.2;
 * the bottom sheet's field sank under the keyboard). The title, the search field (focused at once), the songs found
 * (at most about 60 % of the screen, less when the keyboard needs the room) and "Selesai". A tap on a song runs [onPick]
 * (add or suggest); the song gets a check mark, [doneLine] under its title says where it went ("Masuk ke Berikutnya",
 * "Dikirim ke host"), and the pop-up stays for more. The same pop-up material as the alerts.
 * Round b57: [status] is a quiet line under the field (a member's requests left, the wait after one, the cap); while
 * [locked] the songs rest (dimmed, a tap does nothing); songs in [doneIds] (the member's waiting requests) show the check
 * at once; [idle] shows while nothing is searched (the host's "Pilih dari playlist").
 */
@Composable
internal fun SongSearchAlert(
    graph: AppGraph,
    title: String,
    onPick: suspend (Track) -> PickResult,
    onDismiss: () -> Unit,
    doneLine: AnnotatedString? = null,
    status: (@Composable () -> Unit)? = null,
    locked: Boolean = false,
    doneIds: Set<String> = emptySet(),
    idle: (@Composable () -> Unit)? = null,
) {
    val c = Au.colors
    val dark = c.dark
    val ios = Au.look.iosMotion
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val pop = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, PopMotion.fadeIn()) }
        pop.animateTo(1f, PopMotion.alert(ios))
    }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                fade.animateTo(0f, PopMotion.fadeOut())
                dismiss()
            }
        }
    }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>?>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList()
            loading = false
            return@LaunchedEffect
        }
        delay(400)
        loading = true
        results =
            runCatching {
                graph.youtube.search(q, SearchFilter.SONGS, withLogin = false).shelves.flatMap { it.items }.filterIsInstance<Track>().distinctBy { it.videoId }.take(20)
            }.getOrNull()
        loading = false
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PopupWindowSetup()
        val snap = rememberPopupSnapshot()
        CompositionLocalProvider(LocalPopupSnapshot provides snap) {
            Box(Modifier.fillMaxSize().watchPresses(), contentAlignment = Alignment.Center) {
                PopupBackdrop(alpha = { fade.value }, dim = IosPop.dim(dark), onTap = close)
                BoxWithConstraints(Modifier.systemBarsPadding().imePadding().padding(16.dp), contentAlignment = Alignment.Center) {
                    val screen = LocalConfiguration.current.screenHeightDp.dp
                    val shape = RoundedCornerShape(IosPop.AlertRadius)
                    val spot = remember { FloatArray(2) }
                    val searching = query.trim().length >= 2
                    Column(
                        Modifier
                            .width(min(IosPop.AlertBodyWidth, maxWidth))
                            .heightIn(max = min(maxHeight, screen * 0.62f))
                            .popupSpot(spot)
                            .graphicsLayer {
                                val s = if (PopMotion.simple) 1f else 1.1f - 0.1f * pop.value
                                scaleX = s
                                scaleY = s
                                alpha = fade.value
                            }
                            .clip(shape)
                            .popupMaterial(shape, at = spot)
                            .popupRim(shape)
                            .popupPane()
                            .semantics { paneTitle = title },
                    ) {
                        Text(title, style = PopType.title(), color = c.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 19.dp, bottom = 12.dp))
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            AlertField(
                                query,
                                {
                                    if (it.length <= 120) query = it
                                    error = null
                                },
                                modifier = Modifier.focusRequester(focus),
                                hint = stringResource(R.string.live_search_hint),
                                keyboard = KeyboardOptions(imeAction = ImeAction.Done),
                                onDone = { focusManager.clearFocus() },
                            )
                        }
                        if (status != null) {
                            Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), contentAlignment = Alignment.Center) { status() }
                        }
                        val note =
                            when {
                                error != null -> error
                                !loading && results == null -> stringResource(R.string.social_err_later)
                                !loading && searching && results.isNullOrEmpty() -> stringResource(R.string.live_search_empty)
                                else -> null
                            }
                        if (note != null) {
                            Text(note, style = Ts.secondary, color = if (error != null) c.error else c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
                        }
                        if (!searching && idle != null) {
                            Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { idle() }
                        }
                        Box(Modifier.fillMaxWidth().weight(1f, fill = searching).padding(top = 8.dp)) {
                            if (loading) {
                                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { BrandLoader(size = 30.dp) }
                            } else {
                                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 6.dp)) {
                                    items(results.orEmpty(), key = { it.videoId }) { t ->
                                        val done = picked[t.videoId] == true || t.videoId in doneIds
                                        val busy = sending == t.videoId
                                        val resting = locked && !done && !busy
                                        SpecRow(
                                            title = t.title,
                                            subtitle = listOfNotNull(joinArtists(t.artists.map { it.name }).takeIf { it.isNotBlank() }, formatDuration(t.durationSec).takeIf { it.isNotEmpty() }).joinToString(" • "),
                                            subtitleText = if (done) doneLine else null,
                                            leading = { RowCover(t.thumbnails.pick(120)?.url) },
                                            trailing = {
                                                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                                    when {
                                                        busy -> BrandLoader(size = 22.dp)
                                                        done -> Icon(AuIcons.Check, stringResource(R.string.live_search_done_one), tint = c.accent, modifier = Modifier.size(22.dp))
                                                        else -> Icon(AuIcons.Add, null, tint = c.muted, modifier = Modifier.size(22.dp))
                                                    }
                                                }
                                            },
                                            modifier = if (resting) Modifier.alpha(0.42f) else Modifier,
                                            enabled = !done && sending == null && !locked,
                                            onClick = {
                                                if (sending != null || done || locked) return@SpecRow
                                                sending = t.videoId
                                                error = null
                                                scope.launch {
                                                    when (val r = onPick(t)) {
                                                        PickResult.Done -> picked[t.videoId] = true
                                                        is PickResult.Failed -> error = r.message
                                                    }
                                                    sending = null
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        // the one button: "Selesai"
                        Box(Modifier.fillMaxWidth().height((1f / androidx.compose.ui.platform.LocalDensity.current.density).dp).popLine(IosPop.hairline(dark)))
                        val interactions = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = IosPop.AlertButton)
                                .popPress(interactions)
                                .clickable(interactions, null, role = Role.Button, onClick = close)
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(stringResource(R.string.live_search_close), style = PopType.button(true), color = c.accent, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}
