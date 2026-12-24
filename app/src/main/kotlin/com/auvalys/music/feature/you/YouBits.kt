package com.auvalys.music.feature.you

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Track

/** A quantity text without numbers in it ("days in a row"). */
@Composable
internal fun plural(id: Int, count: Int): String = LocalContext.current.resources.getQuantityString(id, count)

/** A quantity text with arguments ("%1$d songs"). */
@Composable
internal fun plural(id: Int, count: Int, vararg args: Any): String = LocalContext.current.resources.getQuantityString(id, count, *args)

/** True once the large page title has scrolled away (the top bar then shows the small title). */
@Composable
internal fun rememberTitleGone(list: LazyListState): State<Boolean> =
    remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 90 } }

/** The large page title (first item of a page's list). */
@Composable
internal fun LargeTitle(text: String) {
    Text(
        text,
        style = Au.type.display,
        color = Au.colors.text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 10.dp),
    )
}

/** A thin progress bar ([fraction] 0..1). */
@Composable
internal fun ProgressLine(fraction: Float, color: Color, modifier: Modifier = Modifier, track: Color = Au.colors.surfaceHigh) {
    Box(modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(RoundedCornerShape(50)).background(color))
    }
}

/** Opens the shared item menu when another feature registered one. */
internal fun openMenu(item: MusicItem) {
    if (ItemMenus.available) ItemMenus.open(item)
}

/** Plays [track] with its radio, or pauses / resumes when it is the current song. */
internal fun ScreenScope.radioOrToggle(track: Track) {
    if (player.current?.mediaId == track.videoId) player.toggle() else player.playWithRadio(track)
}

/** Plays [list] from [index], or pauses / resumes when that song is the current one. */
internal fun ScreenScope.listOrToggle(list: List<Track>, index: Int) {
    val t = list.getOrNull(index) ?: return
    if (player.current?.mediaId == t.videoId) player.toggle() else player.playList(list, index)
}

/** Hides a floating button while the list scrolls down and shows it again when it scrolls up. */
internal class FabOnScroll(private val visible: MutableState<Boolean>) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y < -6f) visible.value = false else if (available.y > 6f) visible.value = true
        return Offset.Zero
    }
}

@Composable
internal fun rememberFabState(): Pair<MutableState<Boolean>, FabOnScroll> {
    val visible = remember { mutableStateOf(true) }
    val conn = remember(visible) { FabOnScroll(visible) }
    return visible to conn
}

/** The round shuffle button at the bottom right of a list page. */
@Composable
internal fun BoxScope.ShuffleFab(visible: Boolean, bottom: Dp, onClick: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = bottom + 16.dp),
    ) {
        Box(
            Modifier.size(56.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(Au.colors.accent).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.Shuffle, stringResource(R.string.you_shuffle), tint = Au.colors.onAccent, modifier = Modifier.size(24.dp)) }
    }
}

/** A rounded search field with a clear / close button. */
@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit, hint: String, onClose: () -> Unit, focus: FocusRequester? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Au.colors.surfaceHigh).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AuIcons.Search, null, tint = Au.colors.muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (value.isEmpty()) Text(hint, style = Au.type.body, color = Au.colors.faint, maxLines = 1)
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                textStyle = Au.type.body.copy(color = Au.colors.text),
                cursorBrush = SolidColor(Au.colors.accent),
                modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
            )
        }
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(AuIcons.Close, stringResource(R.string.you_close), tint = Au.colors.muted, modifier = Modifier.size(18.dp))
        }
    }
}

/** A small label above a horizontal list, with an optional action on the right. */
@Composable
internal fun RowHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Au.type.title, color = Au.colors.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null && onAction != null) {
            Text(
                action,
                style = Au.type.label,
                color = Au.colors.muted,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onAction).padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
