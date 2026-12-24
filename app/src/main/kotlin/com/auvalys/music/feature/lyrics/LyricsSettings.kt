package com.auvalys.music.feature.lyrics

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.feature.settingsEntries
import com.auvalys.music.feature.lyrics.translate.LyricsTranslation
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.feature.lockscreen.LockScreenLyrics
import com.auvalys.music.feature.lockscreen.OverlayPermission
import com.auvalys.music.feature.lyrics.romanize.Romanizer
import com.auvalys.music.graph
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.AuAlert
import com.auvalys.music.ui.settings.ChoiceRow
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.settings.ValueDialogRow
import com.auvalys.music.ui.settings.rowTitleStyle
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.lyrics.SourceId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * "Lirik" (a part of the settings hub): every lyrics setting in one place. Sources, how the lyrics look, the small
 * line in the player and the lock screen, and the rows to the AI translation and romanization pages.
 */
object LyricsSettings {
    const val PAGE_ID = "lyrics"

    fun settingsPage(): SettingsPage =
        SettingsPage(
            id = PAGE_ID,
            group = SettingsGroup.LYRICS,
            title = R.string.settings_part_lyrics,
            icon = AuIcons.Lyrics,
            order = 10,
            entries =
                settingsEntries {
                    group(R.string.settings_sec_lyrics_sources) {
                        row(R.string.lyrics_providers)
                        row(R.string.lyrics_priority, R.string.lyrics_priority_hint)
                    }
                    group(R.string.settings_sec_lyrics_look) {
                        row(R.string.lyrics_text_size)
                        row(R.string.lyrics_line_spacing)
                        row(R.string.lyrics_position)
                        row(R.string.lyrics_blur)
                        row(R.string.lyrics_agent_positions, R.string.lyrics_agent_desc)
                        row(R.string.lyrics_tap_seek)
                        row(R.string.lyrics_auto_scroll)
                        row(R.string.lyrics_hide_status)
                    }
                    group(R.string.settings_sec_lyrics_where) {
                        row(R.string.lyrics_small_line)
                        row(R.string.lyrics_lock_screen, R.string.lyrics_lock_desc)
                    }
                    group(R.string.settings_sec_lyrics_more) {
                        row(R.string.lyrics_tr_title)
                        row(R.string.lyrics_open_romanization)
                    }
                },
        ) { Page(it) }

    @Composable
    private fun Page(scope: SettingsScope) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = scope.screen.bottomPadding.calculateBottomPadding() + 16.dp)) {
            SettingsSection(R.string.settings_sec_lyrics_sources) { SourceRows() }
            SettingsSection(R.string.settings_sec_lyrics_look) { LookRows() }
            SettingsSection(R.string.settings_sec_lyrics_where) {
                SmallLineRow()
                LockScreenRows()
            }
            SettingsSection(R.string.settings_sec_lyrics_more) {
                ActionRow(R.string.lyrics_tr_title, icon = AuIcons.Language) { scope.screen.open(Route.Settings(LyricsTranslation.PAGE_ID)) }
                ActionRow(R.string.lyrics_open_romanization, icon = AuIcons.Romanize) { scope.screen.open(Route.Settings(Romanizer.PAGE_ID)) }
            }
        }
    }

    /** Old provider order of the "Pilih penyedia" dialog. */
    private val providerOrder =
        listOf(
            SourceId.LRCLIB, SourceId.KUGOU, SourceId.BETTER_LYRICS, SourceId.PAXSENIX, SourceId.LYRICS_PLUS,
            SourceId.ZEMER, SourceId.SIMPMUSIC, SourceId.BINI_LYRICS, SourceId.LRC_RED, SourceId.UNISON,
        )

    /** Names in the priority list ("Better Lyrics" with a space, as the old app wrote it). */
    fun displayName(id: SourceId): String = if (id == SourceId.BETTER_LYRICS) "Better Lyrics" else id.displayName

    /** "Tampilan lirik": the view and how it scrolls. */
    @Composable
    private fun LookRows() {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val canBlur = remember { LyricsDevice.canBlur(context) }
        // the lyrics view scales its type by size / 24 (18-32 sp) and its line height by spacing / 1.2 (1.0-1.6)
        ValueDialogRow(prefs, LyricsPrefs.TextSize, R.string.lyrics_text_size, 18f..32f, { context.getString(R.string.lyrics_size_value, it.roundToInt().toString()) }, resetTo = 24f, icon = AuIcons.Lyrics)
        ValueDialogRow(prefs, LyricsPrefs.LineSpacing, R.string.lyrics_line_spacing, 1f..1.6f, { String.format(Locale.US, "%.1f", it) }, resetTo = 1.2f, icon = AuIcons.Lyrics)
        ChoiceRow(
            prefs, LyricsPrefs.Position, R.string.lyrics_position, TextPosition.entries.toList(),
            label = {
                stringResource(
                    when (it) {
                        TextPosition.LEFT -> R.string.lyrics_position_left
                        TextPosition.CENTER -> R.string.lyrics_position_center
                        TextPosition.RIGHT -> R.string.lyrics_position_right
                    },
                )
            },
            icon = AuIcons.Lyrics,
        )
        SwitchRow(prefs, LyricsPrefs.BlurOthers, R.string.lyrics_blur, icon = AuIcons.Lyrics, enabled = canBlur)
        SwitchRow(prefs, LyricsPrefs.AgentPositions, R.string.lyrics_agent_positions, subtitle = R.string.lyrics_agent_desc, icon = AuIcons.Lyrics)
        SwitchRow(prefs, LyricsPrefs.TapToSeek, R.string.lyrics_tap_seek, icon = AuIcons.Lyrics)
        SwitchRow(prefs, LyricsPrefs.AutoScroll, R.string.lyrics_auto_scroll, icon = AuIcons.Lyrics)
        SwitchRow(prefs, LyricsPrefs.HideStatusBar, R.string.lyrics_hide_status, icon = AuIcons.Lyrics)
    }

    /** "Lirik di layar kunci" and, while it is on, the "Izin layar kunci" row. */
    @Composable
    private fun LockScreenRows() {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val on by prefs.state(LyricsPrefs.LockScreen)
        var granted by remember { mutableStateOf(OverlayPermission.granted(context)) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = OverlayPermission.granted(context) }
        SwitchRow(
            prefs,
            LyricsPrefs.LockScreen,
            R.string.lyrics_lock_screen,
            subtitle = R.string.lyrics_lock_desc,
            icon = AuIcons.Lock,
            onChange = { next ->
                prefs.put(LyricsPrefs.LockScreen, next)
                if (next && !OverlayPermission.granted(context)) OverlayPermission.open(context)
                LockScreenLyrics.refresh(context)
            },
        )
        if (on) {
            ActionRow(
                R.string.lyrics_lock_permission,
                stringResource(if (granted) R.string.lyrics_lock_permission_hint else R.string.lyrics_lock_permission_missing),
                icon = AuIcons.Lock,
            ) { if (granted) OverlayPermission.openAppInfo(context) else OverlayPermission.open(context) }
        }
    }

    /** "Sumber lirik": "Pilih penyedia" and "Prioritas penyedia lirik". */
    @Composable
    private fun SourceRows() {
        var providersOpen by remember { mutableStateOf(false) }
        var orderOpen by remember { mutableStateOf(false) }
        ActionRow(R.string.lyrics_providers, icon = AuIcons.Lyrics) { providersOpen = true }
        ActionRow(R.string.lyrics_priority, stringResource(R.string.lyrics_priority_hint), icon = AuIcons.Lyrics) { orderOpen = true }
        if (providersOpen) ProvidersDialog { providersOpen = false }
        if (orderOpen) OrderDialog { orderOpen = false }
    }

    /** "Lirik kecil di pemutar". */
    @Composable
    private fun SmallLineRow() {
        val prefs = LocalContext.current.graph.prefs
        SwitchRow(prefs, LyricsPrefs.SmallLine, R.string.lyrics_small_line, icon = AuIcons.Lyrics)
    }

    @Composable
    private fun providerLabel(id: SourceId): String =
        stringResource(
            when (id) {
                SourceId.LRCLIB -> R.string.lyrics_enable_lrclib
                SourceId.KUGOU -> R.string.lyrics_enable_kugou
                SourceId.BETTER_LYRICS -> R.string.lyrics_enable_betterlyrics
                SourceId.PAXSENIX -> R.string.lyrics_enable_paxsenix
                SourceId.LYRICS_PLUS -> R.string.lyrics_enable_lyricsplus
                SourceId.ZEMER -> R.string.lyrics_enable_zemer
                SourceId.SIMPMUSIC -> R.string.lyrics_enable_simpmusic
                SourceId.BINI_LYRICS -> R.string.lyrics_enable_binilyrics
                SourceId.LRC_RED -> R.string.lyrics_enable_lrcred
                else -> R.string.lyrics_enable_unison
            },
        )

    @Composable
    private fun sourceDescription(id: SourceId): String? =
        when (id) {
            SourceId.BETTER_LYRICS -> stringResource(R.string.lyrics_desc_betterlyrics)
            SourceId.BINI_LYRICS -> stringResource(R.string.lyrics_desc_binilyrics)
            SourceId.LRC_RED -> stringResource(R.string.lyrics_desc_lrcred)
            SourceId.LRCLIB -> stringResource(R.string.lyrics_desc_lrclib)
            SourceId.SIMPMUSIC -> stringResource(R.string.lyrics_desc_simpmusic)
            SourceId.UNISON -> stringResource(R.string.lyrics_desc_unison)
            SourceId.KUGOU -> stringResource(R.string.lyrics_desc_kugou)
            SourceId.PAXSENIX -> stringResource(R.string.lyrics_desc_paxsenix)
            SourceId.LYRICS_PLUS -> stringResource(R.string.lyrics_desc_lyricsplus)
            SourceId.ZEMER -> stringResource(R.string.lyrics_desc_zemer)
            else -> null
        }

    /** "Pilih penyedia": one line per provider in the old fixed order with its description and a switch; "Tutup". */
    @Composable
    private fun ProvidersDialog(onDismiss: () -> Unit) {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val off by prefs.state(LyricsPrefs.SourcesOff)
        val c = Au.colors
        AuAlert(stringResource(R.string.lyrics_providers), null, listOf(DialogAction(stringResource(R.string.close), main = true) {}), onDismiss) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                for (id in providerOrder) {
                    val enabled = id.key !in off
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(providerLabel(id), style = rowTitleStyle(), color = c.text)
                            sourceDescription(id)?.let { Text(it, style = Au.type.caption.copy(fontWeight = FontWeight.Normal), color = c.muted) }
                        }
                        Spacer(Modifier.width(8.dp))
                        AuSwitch(checked = enabled, onCheckedChange = { on -> prefs.put(LyricsPrefs.SourcesOff, if (on) off - id.key else off + id.key) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.lyrics_providers_note), style = Au.type.caption.copy(fontWeight = FontWeight.Normal), color = c.muted)
            }
        }
    }

    /**
     * "Prioritas penyedia lirik": the switched-on providers as cards with a drag handle at the left; the order is saved
     * when a drag ends. Switched-off providers keep their place after them; the YouTube sources are not listed.
     */
    @Composable
    private fun OrderDialog(onDismiss: () -> Unit) {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val off = remember { prefs.now(LyricsPrefs.SourcesOff) }
        val full = remember { SourceId.normalizeOrder(prefs.now(LyricsPrefs.SourceOrder).split(',').filter { it.isNotBlank() }) }
        val items = remember { full.filter { !it.alwaysOn && it.key !in off }.toMutableStateList() }
        val c = Au.colors
        val haptic = LocalHapticFeedback.current
        val density = LocalDensity.current
        val itemPx = with(density) { 56.dp.toPx() }
        var dragging by remember { mutableIntStateOf(-1) }
        var dy by remember { mutableFloatStateOf(0f) }
        fun save() {
            val rest = full.filter { it !in items }
            prefs.put(LyricsPrefs.SourceOrder, (items + rest).joinToString(",") { it.key })
        }
        AuAlert(stringResource(R.string.lyrics_priority), null, listOf(DialogAction(stringResource(R.string.close), main = true) {}), onDismiss) {
            Text(stringResource(R.string.lyrics_priority_hint), style = Au.type.caption.copy(fontWeight = FontWeight.Normal), color = c.muted)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.height(300.dp).verticalScroll(rememberScrollState(), enabled = dragging < 0), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEachIndexed { i, id ->
                    val moving = i == dragging
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .then(if (moving) Modifier.offset { IntOffset(0, dy.roundToInt()) } else Modifier)
                            .graphicsLayer { if (moving) shadowElevation = 6f }
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.surface)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(40.dp).pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = {
                                        dragging = items.indexOf(id)
                                        dy = 0f
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragEnd = {
                                        dragging = -1
                                        dy = 0f
                                        save()
                                    },
                                    onDragCancel = {
                                        dragging = -1
                                        dy = 0f
                                        save()
                                    },
                                ) { change, amount ->
                                    change.consume()
                                    dy += amount.y
                                    val from = dragging
                                    if (from < 0) return@detectDragGestures
                                    if (dy > itemPx / 2 && from < items.lastIndex) {
                                        items.add(from + 1, items.removeAt(from))
                                        dragging = from + 1
                                        dy -= itemPx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else if (dy < -itemPx / 2 && from > 0) {
                                        items.add(from - 1, items.removeAt(from))
                                        dragging = from - 1
                                        dy += itemPx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            },
                            contentAlignment = Alignment.Center,
                        ) { Icon(AuIcons.Drag, null, tint = c.muted, modifier = Modifier.size(22.dp)) }
                        Spacer(Modifier.width(8.dp))
                        Text(displayName(id), style = Au.type.body, color = c.text)
                    }
                }
            }
        }
    }
}
