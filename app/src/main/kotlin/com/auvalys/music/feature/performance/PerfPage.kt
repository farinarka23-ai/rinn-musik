package com.auvalys.music.feature.performance

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.feature.settingsEntries
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.appearance.DisplayStyle
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.appearance.PageColumn
import com.auvalys.music.graph
import com.auvalys.music.ui.findActivity
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.ChoiceDialog
import com.auvalys.music.ui.settings.SettingsHeaderFirst
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.theme.Au

/**
 * "Performa" (FEATURES 25.8): the hero meter, the level, Tes HP and the nine switches. The switches show what the level
 * chose and become editable in Kustom.
 */
internal object PerfPage {
    val entries =
        settingsEntries {
            group(R.string.perf_group_mode) {
                row(R.string.perf_mode)
                row(R.string.perf_test, R.string.perf_test_sub)
            }
            group(R.string.perf_group_details) {
                row(R.string.perf_glass_blur)
                row(R.string.perf_glass_lens)
                row(R.string.perf_lyric_blur)
                row(R.string.perf_animated_covers)
                row(R.string.perf_smooth_motion)
                row(R.string.perf_high_refresh)
                row(R.string.perf_images)
                row(R.string.perf_prepare, R.string.perf_prepare_sub)
                row(R.string.perf_video)
            }
        }

    @Composable
    fun Content(scope: SettingsScope) {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val now = PerfMode.now
        var test by remember { mutableStateOf<TestUi>(TestUi.Idle) }
        var runs by remember { mutableIntStateOf(0) }
        val clock = remember { TestClock() }
        val window = remember(context) { context.findActivity()?.window }
        val view = LocalView.current

        if (test is TestUi.Running) {
            LaunchedEffect(runs) {
                val hz = view.display?.refreshRate ?: 60f
                val started = System.nanoTime()
                var shownAt = 0L
                clock.fps = 0f
                val stats =
                    PhoneTest.run(window, hz) { p ->
                        val t = System.nanoTime()
                        clock.seconds = (t - started) / 1e9f
                        clock.progress = p.fraction
                        // the live number changes four times a second, so it can be read
                        if (t - shownAt > 250_000_000L) {
                            clock.fps = p.fps
                            shownAt = t
                        }
                    }
                val pick = PerfRules.recommend(PerfMode.device, stats)
                android.util.Log.i("AuvalysPerf", "Tes HP: $stats -> $pick on ${PerfMode.device}")
                PerfMode.saveTest(pick, stats)
                test = TestUi.Done(stats, pick)
            }
        }

        PageColumn(scope) {
            SettingsHeaderFirst()
            Box(Modifier.padding(horizontal = 16.dp)) {
                PerfHero(
                    now,
                    test,
                    clock,
                    onApply = { level ->
                        PerfMode.pick(level)
                        test = TestUi.Idle
                    },
                    onRetest = {
                        runs++
                        test = TestUi.Running
                    },
                    onClose = { test = TestUi.Idle },
                )
            }
            SettingsSection(R.string.perf_group_mode) {
                PerfLevelPicker(now.picked, now.shown) { PerfMode.pick(it) }
                val lastPick by prefs.state(PerfPrefs.TestPick)
                val lastFps by prefs.state(PerfPrefs.TestFps)
                ActionRow(
                    R.string.perf_test,
                    subtitle =
                        if (lastPick == PerfLevel.AUTO) stringResource(R.string.perf_test_sub)
                        else stringResource(R.string.perf_test_last, levelName(lastPick), Math.round(lastFps)),
                    icon = AuIcons.Speed,
                    enabled = test !is TestUi.Running,
                ) {
                    runs++
                    test = TestUi.Running
                }
            }
            Details(now)
            Spacer(Modifier.height(12.dp))
        }
    }

    /** The nine switches: read-only with the level's choice, editable in Kustom. */
    @Composable
    private fun Details(now: PerfNow) {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val custom = now.picked == PerfLevel.CUSTOM
        val c = now.choices
        val d = PerfMode.device
        val style by prefs.state(LookPrefs.Style)
        val flat = style == DisplayStyle.FLAT
        val icons = switchIcons
        val customBlur by prefs.state(PerfPrefs.GlassBlur)

        @Composable
        fun switch(index: Int, title: Int, subtitle: Int? = null, unsupported: Int? = null) {
            val pref: Pref<Boolean> = PerfPrefs.custom[index]
            val sub = unsupported ?: subtitle
            SwitchRow(
                prefs,
                pref,
                title,
                subtitle = sub,
                icon = icons[index],
                enabled = custom && unsupported == null,
                shownChecked = if (!custom || unsupported != null) c.toList()[index] else null,
                dimWhenDisabled = unsupported != null,
                onChange = { v -> PerfMode.setCustom(pref, v) },
            )
        }

        SettingsSection(R.string.perf_group_details) {
            switch(
                0,
                R.string.perf_glass_blur,
                subtitle = if (flat) R.string.perf_glass_only else null,
                unsupported = if (!PerfRules.canBlur(d)) R.string.perf_needs_android12 else null,
            )
            switch(
                1,
                R.string.perf_glass_lens,
                subtitle = if (flat) R.string.perf_glass_only else null,
                unsupported =
                    when {
                        d.sdk < 33 -> R.string.perf_needs_android13
                        !PerfRules.canLens(d) -> R.string.perf_not_on_phone
                        custom && !customBlur -> R.string.perf_needs_blur
                        else -> null
                    },
            )
            switch(2, R.string.perf_lyric_blur, unsupported = if (!PerfRules.canBlur(d)) R.string.perf_needs_android12 else null)
            switch(3, R.string.perf_animated_covers)
            switch(4, R.string.perf_smooth_motion)
            switch(5, R.string.perf_high_refresh, unsupported = if (!PerfRules.canHighRefresh(d)) R.string.perf_screen_60 else null)
            ChoiceDetail(6, R.string.perf_images, R.string.perf_images_normal, R.string.perf_images_saver, c.fullImages, custom)
            switch(7, R.string.perf_prepare, subtitle = R.string.perf_prepare_sub)
            ChoiceDetail(8, R.string.perf_video, R.string.perf_video_1080, R.string.perf_video_720, c.video1080, custom)
        }
        Text(
            stringResource(if (custom) R.string.perf_footer_custom else R.string.perf_footer_locked),
            style = Au.type.caption.copy(fontWeight = FontWeight.Normal),
            color = Au.colors.faint,
            modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp),
        )
    }

    /** A two-way choice shown as its value (Normal / Hemat, 1080p / 720p); a dialog in Kustom. */
    @Composable
    private fun ChoiceDetail(index: Int, title: Int, onLabel: Int, offLabel: Int, value: Boolean, editable: Boolean) {
        var open by remember { mutableStateOf(false) }
        val on = stringResource(onLabel)
        val off = stringResource(offLabel)
        SettingsRow(
            stringResource(title),
            icon = switchIcons[index],
            onClick = if (editable) ({ open = true }) else null,
            value = if (value) on else off,
        )
        if (open) {
            ChoiceDialog(
                stringResource(title),
                listOf(true, false),
                value,
                { if (it) on else off },
                onPick = { PerfMode.setCustom(PerfPrefs.custom[index], it) },
                onDismiss = { open = false },
            )
        }
    }
}

/**
 * The level picker: one row with the level (and Otomatis's pick) that opens the chooser. Kept small on purpose, so it
 * can be swapped for the iOS segmented control without touching the rest of the page.
 */
@Composable
internal fun PerfLevelPicker(picked: PerfLevel, shown: PerfLevel, onPick: (PerfLevel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val value = if (picked == PerfLevel.AUTO) "${levelName(PerfLevel.AUTO)} · ${levelName(shown)}" else levelName(picked)
    SettingsRow(stringResource(R.string.perf_mode), icon = AuIcons.Tune, onClick = { open = true }, value = value)
    if (open) {
        ChoiceDialog(
            stringResource(R.string.perf_mode),
            PerfLevel.entries,
            picked,
            { levelName(it) },
            onPick = onPick,
            onDismiss = { open = false },
            description = { stringResource(levelDescription(it)) },
        )
    }
}

/** The "Performa" row of the Look page, where the glass and refresh rate switches used to be: shows the level, opens the page. */
@Composable
fun PerfLinkRow(onOpen: () -> Unit) {
    val now = PerfMode.now
    val value = if (now.picked == PerfLevel.AUTO) "${levelName(PerfLevel.AUTO)} · ${levelName(now.shown)}" else levelName(now.picked)
    ActionRow(R.string.perf_title, icon = AuIcons.Speed, value = value, onClick = onOpen)
}
