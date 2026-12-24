package com.auvalys.music.feature.menus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.isSpecified
import com.auvalys.music.R
import com.auvalys.music.feature.library.DlState
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.ui.theme.Au
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.DividedColumn
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.springPress
import androidx.compose.ui.graphics.addOutline
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.launch

/* The look of every item menu (visual spec 18.2 - 18.5): the iOS menu of the app (core 8.3), with Auvalys' own item
 * card: the item and its main actions (an action dock of round glass buttons) form one card, lifted above the menu after
 * a long press (the app behind blurred and dimmed) or at the top of the pull-down opened from a button; under it the
 * sections of rows, the label on the left and the icon on the RIGHT, the same in Kaca and Datar. */

/**
 * The item menu: the app's iOS menu ([AuPopupMenu]) with the item card on top: [header] (the item, [MenuHeader]) and the
 * actions the content gives through [QuickTiles], drawn as the action dock on the card.
 */
@Composable
fun MenuSheet(onDismiss: () -> Unit, header: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val dock = remember { com.auvalys.music.ui.theme.MenuDock() }
    com.auvalys.music.ui.theme.AuPopupMenu(
        onDismiss = onDismiss,
        header = { ItemCard(header, dock) },
        content = {
            androidx.compose.runtime.CompositionLocalProvider(com.auvalys.music.ui.theme.LocalMenuDock provides dock) { content() }
        },
    )
}

/** The item card: the item (when there is one) and its action dock under it. */
@Composable
private fun ItemCard(header: (@Composable () -> Unit)?, dock: com.auvalys.music.ui.theme.MenuDock) {
    val items = dock.items
    if (header == null && items.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        header?.invoke()
        if (items.isNotEmpty()) {
            if (header != null) Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(com.auvalys.music.ui.theme.hairlineDp()).background(com.auvalys.music.ui.theme.IosPop.hairline(Au.colors.dark)))
            com.auvalys.music.ui.theme.MenuDockRow(items)
        }
    }
}

/**
 * The item at the top of a menu (spec 18.3): inside the menu a compact row (40 dp cover, 15 sp semibold title, 13 sp
 * grey subtitle, the optional trailing heart); lifted above the menu a larger card (56 dp cover, 17 sp title).
 */
@Composable
fun MenuHeader(cover: @Composable (Modifier) -> Unit, title: String, subtitle: String?, coverRadius: androidx.compose.ui.unit.Dp = 8.dp, trailing: @Composable () -> Unit = {}) {
    val lifted = com.auvalys.music.ui.theme.LocalMenuHeaderMode.current == com.auvalys.music.ui.theme.MenuHeaderMode.LIFTED
    val c = Au.colors
    val coverSize = if (lifted) 56.dp else 40.dp
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (lifted) 76.dp else 60.dp).padding(start = if (lifted) 12.dp else 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(coverSize).clip(RoundedCornerShape(if (lifted) coverRadius else (coverRadius * 0.75f)))) { cover(Modifier.matchParentSize()) }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                title,
                style = Au.type.item.copy(fontSize = if (lifted) 17.sp else 15.sp, lineHeight = if (lifted) 22.sp else 20.sp, letterSpacing = (-0.2).sp),
                color = c.text,
                maxLines = if (lifted) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = com.auvalys.music.ui.theme.PopType.itemSub(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

/** The heart of a menu header (spec 18.3): 48 dp, the outlined heart in ink, or the filled heart in red. */
@Composable
fun MenuHeart(liked: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        Icon(if (liked) com.auvalys.music.ui.icons.AuIcons.HeartFilled else com.auvalys.music.ui.icons.AuIcons.Heart, stringResource(R.string.menus_like), tint = if (liked) com.auvalys.music.ui.theme.IosPop.red(Au.colors.dark) else Au.colors.text, modifier = Modifier.size(24.dp))
    }
}

/** [loading]: not usable yet because the item's songs are still being read; drawn like an enabled tile. */
class QuickTile(val icon: ImageVector, val label: String, val enabled: Boolean = true, val loading: Boolean = false, val onClick: () -> Unit)

/**
 * The quick actions (spec 18.4): Auvalys' action dock on the item card (round glass buttons with a label under each).
 * Inside a [MenuSheet] they go to the card; anywhere else they are the first section of the menu.
 */
@Composable
fun QuickTiles(tiles: List<QuickTile>, columns: Int = 3) {
    val items = tiles.map { t -> com.auvalys.music.ui.theme.PaletteItem(t.icon, t.label, enabled = t.enabled || t.loading, onClick = { if (t.enabled) t.onClick() }) }
    val dock = com.auvalys.music.ui.theme.LocalMenuDock.current
    if (dock != null) {
        androidx.compose.runtime.SideEffect { dock.items = items }
    } else {
        com.auvalys.music.ui.theme.AuMenuPalette(items, columns = columns)
    }
}

/** A section of rows (spec 18.5): a thick separator before it (none at the top of the menu), hairlines between its rows. */
@Composable
fun MenuGroup(content: @Composable ColumnScope.() -> Unit) {
    com.auvalys.music.ui.theme.MenuSectionBreak()
    PlainColumnScope.content()
    com.auvalys.music.ui.theme.MenuSectionBreak()
}

/** No-op scope: the rows of a group are laid out by the menu's stack (rows of a menu never use weights). */
private object PlainColumnScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = this

    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier = this

    override fun Modifier.alignBy(alignmentLine: androidx.compose.ui.layout.VerticalAlignmentLine): Modifier = this

    override fun Modifier.alignBy(alignmentLineBlock: (androidx.compose.ui.layout.Measured) -> Int): Modifier = this
}

/**
 * A menu row (spec 18.5): the iOS menu row of [com.auvalys.music.ui.theme.AuMenuItem]: the title (17 sp) with an
 * optional grey description, the trailing content, and the icon at the END, in both looks. [destructive] = red.
 * [iconContent] replaces the glyph (the spinner of "Mengunduh"); [inverted] keeps the ink-filled row of the old menu.
 */
@Composable
fun MenuRow(
    icon: ImageVector,
    title: String,
    description: String? = null,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") tint: Color = Au.colors.text,
    trailing: @Composable () -> Unit = {},
    iconContent: (@Composable () -> Unit)? = null,
    inverted: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Au.colors
    Box(if (inverted) Modifier.fillMaxWidth().background(c.text) else Modifier.fillMaxWidth()) {
        com.auvalys.music.ui.theme.AuMenuItem(
            text = title,
            onClick = onClick,
            icon = icon,
            subtitle = description,
            destructive = destructive,
            enabled = enabled,
            tint = if (inverted) c.background else Color.Unspecified,
            iconContent = iconContent,
            trailing = { trailing() },
        )
    }
}

/**
 * The four-state download row (spec 9.3, 18.6): "Unduh", "Mengunduh" (the 22 dp loader as its icon; tap cancels),
 * "Coba lagi" when it gave up (b63: this used to fall back to plain "Unduh", as if nothing had been tried, and said
 * nothing about why — [failedError] is the row's own stored message, read through [DownloadFailureReason]), "Hapus
 * unduhan" (`offline`). The menu stays open after a tap (the caller decides).
 */
@Composable
fun DownloadMenuRow(
    state: DlState,
    description: String? = null,
    failedError: String? = null,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    workingDescription: String? = description,
    doneDescription: String? = description,
    inverted: Boolean = false,
) {
    when (state) {
        DlState.NONE -> MenuRow(LibIcons.Download, stringResource(R.string.menus_download), description ?: stringResource(R.string.menus_desc_download), onClick = onDownload)
        DlState.WORKING ->
            MenuRow(
                LibIcons.Download,
                stringResource(R.string.menus_downloading),
                workingDescription,
                iconContent = { BrandLoader(size = 22.dp) },
                onClick = onCancel,
            )
        DlState.FAILED ->
            MenuRow(
                com.auvalys.music.ui.icons.AuIcons.Warning,
                stringResource(R.string.menus_download_retry),
                stringResource(com.auvalys.music.feature.downloads.DownloadFailureReason.of(failedError)),
                onClick = onDownload,
            )
        DlState.DONE -> MenuRow(com.auvalys.music.ui.components.SpecIcons.Offline, stringResource(R.string.menus_remove_download), doneDescription, inverted = inverted, onClick = onRemove)
    }
}
