package com.auvalys.music.feature.playback

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.feature.settingsEntries
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.playback.HifiQuality
import com.auvalys.music.feature.playback.alarm.Alarms
import com.auvalys.music.feature.playback.sleep.SleepSchedule
import com.auvalys.music.feature.playback.sleep.SleepScheduleDialog
import com.auvalys.music.feature.sound.LoudnessLevel
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.ChoiceRow
import com.auvalys.music.ui.settings.InfoRow
import com.auvalys.music.playback.OutputPrecision
import androidx.compose.runtime.collectAsState
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SliderRow
import com.auvalys.music.ui.settings.SwitchRow
import kotlin.math.roundToInt

/**
 * "Pemutaran" (spec settings.md 4.1, regrouped): Audio (quality, data saver, normalization, silence, crossfade, a row
 * to the equalizer), Antrean, Timer tidur, Alarm and Lainnya.
 */
internal val PlaybackSettingsPage =
    SettingsPage(
        id = "sound_playback",
        group = SettingsGroup.PLAYBACK,
        title = R.string.settings_part_playback,
        icon = AuIcons.Play,
        order = 10,
        entries =
            settingsEntries {
                group(R.string.settings_sec_audio) {
                    row(R.string.hifi_title, R.string.hifi_subtitle)
                    row(R.string.hifi_quality_wifi)
                    row(R.string.hifi_quality_mobile)
                    row(R.string.playback_quality_wifi)
                    row(R.string.playback_quality_mobile)
                    row(R.string.playback_quality_download)
                    row(R.string.playback_data_saver, R.string.playback_data_saver_desc)
                    row(R.string.playback_data_saver_mobile)
                    row(R.string.sound_normalization)
                    row(R.string.sound_loudness_level)
                    row(R.string.sound_skip_silence)
                    row(R.string.playback_crossfade)
                    row(R.string.playback_crossfade_seconds)
                    row(R.string.playback_crossfade_skip_gapless, R.string.playback_crossfade_skip_gapless_desc)
                    row(R.string.settings_equalizer_row)
                    row(R.string.sound_normalization_off_speaker)
                }
                group(R.string.output_section) {
                    row(R.string.output_precision)
                    row(R.string.output_prefer_usb, R.string.output_prefer_usb_desc)
                    row(R.string.output_now)
                }
                group(R.string.playback_group_queue) {
                    row(R.string.playback_persistent_queue)
                    row(R.string.playback_auto_load_more)
                    row(R.string.playback_auto_radio, R.string.playback_auto_radio_desc)
                    row(R.string.playback_autoplay)
                    row(R.string.playback_autoplay_no_repeat)
                    row(R.string.playback_no_autoload_repeat_all)
                    row(R.string.playback_similar_content)
                    row(R.string.playback_persistent_shuffle, R.string.playback_persistent_shuffle_desc)
                    row(R.string.playback_remember_shuffle_repeat, R.string.playback_remember_shuffle_repeat_desc)
                    row(R.string.playback_shuffle_list_first, R.string.playback_shuffle_list_first_desc)
                    row(R.string.playback_no_duplicates, R.string.playback_no_duplicates_desc)
                    row(R.string.playback_auto_skip_error)
                }
                group(R.string.playback_group_sleep) {
                    row(R.string.playback_sleep_auto)
                    row(R.string.playback_sleep_repeat)
                    row(R.string.playback_sleep_stop_at_end)
                    row(R.string.playback_sleep_fade)
                }
                group(R.string.playback_alarm_group) { row(R.string.playback_alarm_add) }
                group(R.string.playback_group_misc) {
                    row(R.string.playback_resume_bluetooth)
                    row(R.string.playback_stop_on_task_clear)
                    row(R.string.playback_pause_on_mute)
                    row(R.string.playback_keep_playing_games)
                    row(R.string.look_keep_screen_on)
                    row(R.string.playback_video_mode)
                    row(R.string.playback_video_autoplay)
                }
            },
        content = { PlaybackSettingsContent(it) },
    )

@Composable
private fun PlaybackSettingsContent(scope: SettingsScope) {
    val prefs = scope.screen.graph.prefs
    val context = LocalContext.current
    val dataSaver by prefs.state(PlaybackPrefs.DataSaver)
    val hifiEnabled by prefs.state(PlaybackPrefs.HifiEnabled)
    val crossfade by prefs.state(PlaybackPrefs.Crossfade)
    val normalization by prefs.state(SoundPrefs.Normalization)
    val schedule by prefs.state(PlaybackPrefs.SleepSchedule)
    var scheduleOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(scope.screen.bottomPadding)) {
        SettingsSection(R.string.settings_sec_audio) {
            SwitchRow(prefs, PlaybackPrefs.HifiEnabled, R.string.hifi_title, R.string.hifi_subtitle, icon = AuIcons.Volume)
            if (hifiEnabled) {
                HifiQualityRow(prefs, PlaybackPrefs.HifiQualityWifi, R.string.playback_quality_wifi, AuIcons.Wifi)
                HifiQualityRow(prefs, PlaybackPrefs.HifiQualityMobile, R.string.playback_quality_mobile, AuIcons.Bitrate)
            } else {
                QualityRow(prefs, PlaybackPrefs.QualityWifi, R.string.playback_quality_wifi, AuIcons.Wifi)
                QualityRow(prefs, PlaybackPrefs.QualityMobile, R.string.playback_quality_mobile, AuIcons.Bitrate)
            }
            QualityRow(prefs, PlaybackPrefs.QualityDownload, R.string.playback_quality_download, AuIcons.Download)
            SwitchRow(prefs, PlaybackPrefs.DataSaver, R.string.playback_data_saver, R.string.playback_data_saver_desc, icon = AuIcons.Drive)
            if (dataSaver) SwitchRow(prefs, PlaybackPrefs.DataSaverMobileOnly, R.string.playback_data_saver_mobile, icon = AuIcons.Wifi)
            SwitchRow(prefs, SoundPrefs.Normalization, R.string.sound_normalization, icon = AuIcons.Volume)
            if (normalization) {
                ChoiceRow(prefs, SoundPrefs.Loudness, R.string.sound_loudness_level, LoudnessLevel.entries, label = { stringResource(it.label) }, icon = AuIcons.Volume, valueAsSubtitle = true)
                SwitchRow(prefs, SoundPrefs.NormalizationOffOnSpeaker, R.string.sound_normalization_off_speaker, icon = AuIcons.Phone)
            }
            SwitchRow(prefs, SoundPrefs.SkipSilence, R.string.sound_skip_silence, icon = AuIcons.FastForward)
            SwitchRow(prefs, PlaybackPrefs.Crossfade, R.string.playback_crossfade, icon = AuIcons.LinearScale)
            if (crossfade) {
                SliderRow(
                    prefs,
                    PlaybackPrefs.CrossfadeSeconds,
                    R.string.playback_crossfade_seconds,
                    1f..15f,
                    steps = 13,
                    valueText = { context.getString(R.string.playback_seconds, it.roundToInt()) },
                    icon = AuIcons.Timer,
                )
                SwitchRow(prefs, PlaybackPrefs.CrossfadeSkipGapless, R.string.playback_crossfade_skip_gapless, R.string.playback_crossfade_skip_gapless_desc, icon = AuIcons.Album)
            }
            ActionRow(R.string.settings_equalizer_row, icon = AuIcons.Equalizer) { scope.screen.open(com.auvalys.music.feature.sound.SoundFeature.EqualizerRoute) }
        }

        // "Keluaran audio" (b67): how the sound leaves the app, and what really leaves now
        SettingsSection(R.string.output_section) {
            ChoiceRow(
                prefs,
                PlaybackPrefs.OutputPrecision,
                R.string.output_precision,
                OutputPrecision.entries,
                label = { stringResource(if (it == OutputPrecision.FLOAT) R.string.output_precision_float else R.string.output_precision_16) },
                icon = AuIcons.GraphicEq,
                valueAsSubtitle = true,
                // one short line, only where it says something the label does not (owner: keep it simple)
                description = { if (it == OutputPrecision.FLOAT) stringResource(R.string.output_precision_float_desc) else null },
            )
            SwitchRow(prefs, PlaybackPrefs.PreferUsbDac, R.string.output_prefer_usb, R.string.output_prefer_usb_desc, icon = AuIcons.Link)
            val output by com.auvalys.music.playback.PlaybackHub.outputState.collectAsState()
            val sep = remember { java.text.DecimalFormatSymbols.getInstance().decimalSeparator }
            val lines = output?.let { com.auvalys.music.ui.player.outputLines(it, sep) }
            InfoRow(
                stringResource(R.string.output_now),
                subtitle = lines?.let { "${it.first}\n${it.second}" } ?: stringResource(R.string.output_now_none),
                icon = AuIcons.Info,
            )
        }

        SettingsSection(R.string.playback_group_queue) {
            SwitchRow(prefs, PlaybackPrefs.PersistentQueue, R.string.playback_persistent_queue, icon = AuIcons.QueueMusic)
            SwitchRow(prefs, PlaybackPrefs.AutoLoadMore, R.string.playback_auto_load_more, icon = AuIcons.PlaylistAdd)
            SwitchRow(prefs, PlaybackPrefs.AutoRadio, R.string.playback_auto_radio, R.string.playback_auto_radio_desc, icon = AuIcons.Radio)
            SwitchRow(prefs, PlaybackPrefs.Autoplay, R.string.playback_autoplay, icon = AuIcons.SkipNext)
            SwitchRow(prefs, PlaybackPrefs.AutoplayNoRepeat, R.string.playback_autoplay_no_repeat, icon = AuIcons.Repeat)
            SwitchRow(prefs, PlaybackPrefs.NoAutoLoadRepeatAll, R.string.playback_no_autoload_repeat_all, icon = AuIcons.Repeat)
            SwitchRow(prefs, PlaybackPrefs.SimilarContent, R.string.playback_similar_content, icon = AuIcons.Similar)
            SwitchRow(prefs, PlaybackPrefs.PersistentShuffle, R.string.playback_persistent_shuffle, R.string.playback_persistent_shuffle_desc, icon = AuIcons.Shuffle)
            SwitchRow(prefs, PlaybackPrefs.RememberShuffleRepeat, R.string.playback_remember_shuffle_repeat, R.string.playback_remember_shuffle_repeat_desc, icon = AuIcons.Repeat)
            SwitchRow(prefs, PlaybackPrefs.ShuffleListFirst, R.string.playback_shuffle_list_first, R.string.playback_shuffle_list_first_desc, icon = AuIcons.Shuffle)
            SwitchRow(prefs, PlaybackPrefs.NoDuplicates, R.string.playback_no_duplicates, R.string.playback_no_duplicates_desc, icon = AuIcons.QueueMusic)
            SwitchRow(prefs, PlaybackPrefs.AutoSkipOnError, R.string.playback_auto_skip_error, icon = AuIcons.SkipNext)
        }

        SettingsSection(R.string.playback_group_sleep) {
            SwitchRow(prefs, PlaybackPrefs.SleepAuto, R.string.playback_sleep_auto, icon = AuIcons.TimeAuto)
            // "Ulangi": the days and hours of the automatic timer (the switch above turns it on)
            ActionRow(R.string.playback_sleep_repeat, remember(schedule) { SleepSchedule.parse(schedule).summary(context) }, icon = AuIcons.EventRepeat) { scheduleOpen = true }
            SwitchRow(prefs, PlaybackPrefs.SleepStopAtEnd, R.string.playback_sleep_stop_at_end, icon = AuIcons.MoreTime)
            SwitchRow(prefs, PlaybackPrefs.SleepFade, R.string.playback_sleep_fade, icon = AuIcons.TimerDown)
        }

        Alarms.SettingsGroup(scope)

        SettingsSection(R.string.playback_group_misc) {
            SwitchRow(prefs, PlaybackPrefs.ResumeOnBluetooth, R.string.playback_resume_bluetooth, icon = AuIcons.Bluetooth)
            SwitchRow(prefs, PlaybackPrefs.StopOnTaskClear, R.string.playback_stop_on_task_clear, icon = AuIcons.ClearAll)
            SwitchRow(prefs, PlaybackPrefs.PauseOnMute, R.string.playback_pause_on_mute, icon = AuIcons.VolumeOff)
            SwitchRow(prefs, PlaybackPrefs.KeepPlayingNextToGames, R.string.playback_keep_playing_games, icon = AuIcons.Play)
            SwitchRow(prefs, LookPrefs.KeepScreenOn, R.string.look_keep_screen_on, icon = AuIcons.Screenshot)
            SwitchRow(prefs, PlaybackPrefs.VideoMode, R.string.playback_video_mode, icon = AuIcons.SlowVideo)
            SwitchRow(prefs, PlaybackPrefs.VideoAutoplay, R.string.playback_video_autoplay, icon = AuIcons.SlowVideo)
        }
        Spacer(Modifier.height(16.dp))
    }
    if (scheduleOpen) SleepScheduleDialog(onDismiss = { scheduleOpen = false })
}

/** One of the HiFi quality rows (b59): choice for Wi-Fi or mobile data. */
@Composable
private fun HifiQualityRow(prefs: Prefs, pref: Pref<HifiQuality>, title: Int, icon: ImageVector) {
    ChoiceRow(
        prefs,
        pref,
        title,
        HifiQuality.entries,
        label = {
            stringResource(
                when (it) {
                    HifiQuality.VERY_HIGH -> R.string.hifi_very_high
                    HifiQuality.LOSSLESS -> R.string.hifi_lossless
                    HifiQuality.HIRES -> R.string.hifi_hires
                },
            )
        },
        icon = icon,
        valueAsSubtitle = true,
    )
}

/** One of the three quality rows (FEATURES 14.15): the choice as the subtitle; the list shows kbps and MB per hour. */
@Composable
private fun QualityRow(prefs: Prefs, pref: Pref<StreamQuality>, title: Int, icon: ImageVector) {
    ChoiceRow(
        prefs,
        pref,
        title,
        StreamQuality.entries,
        label = {
            stringResource(
                when (it) {
                    StreamQuality.HIGH -> R.string.playback_quality_high
                    StreamQuality.MEDIUM -> R.string.playback_quality_medium
                    StreamQuality.LOW -> R.string.playback_quality_low
                },
            )
        },
        icon = icon,
        valueAsSubtitle = true,
        description = {
            stringResource(
                when (it) {
                    StreamQuality.HIGH -> R.string.playback_quality_high_desc
                    StreamQuality.MEDIUM -> R.string.playback_quality_medium_desc
                    StreamQuality.LOW -> R.string.playback_quality_low_desc
                },
            )
        },
    )
}
