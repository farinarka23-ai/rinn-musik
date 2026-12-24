package com.auvalys.music.feature.downloads

import kotlin.math.roundToInt
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.InfoRow
import com.auvalys.music.ui.icons.AuIcons
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.playlists.ConfirmDialog
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The storage groups of "Data" (spec settings.md 6.1): the downloads (with "download when liked"), the song cache and
 * the image cache.
 */
internal object StorageSettings {
    val entries =
        com.auvalys.music.core.feature.settingsEntries {
            group(R.string.settings_sec_downloads) {
                row(R.string.downloads_downloaded_songs)
                row(R.string.playback_auto_download_like)
                row(R.string.downloads_clear_all)
            }
            group(R.string.downloads_section_song_cache) {
                row(R.string.downloads_cache_enabled)
                row(R.string.downloads_cache_max)
                row(R.string.downloads_cache_clear)
            }
            group(R.string.downloads_section_image_cache) {
                row(R.string.downloads_image_max)
                row(R.string.downloads_image_clear)
            }
        }

    @Composable
    fun Sections(s: SettingsScope) = StorageGroups(s)
}

private class Sizes(val downloads: Long, val cache: Long, val images: Long)

private fun dirSize(dir: File): Long = dir.listFiles()?.sumOf { if (it.isFile) it.length() else dirSize(it) } ?: 0L

private fun imageCacheBytes(context: Context): Long = runCatching { SingletonImageLoader.get(context).diskCache?.size ?: 0L }.getOrDefault(0L)

@Composable
private fun StorageGroups(s: SettingsScope) {
    val context = LocalContext.current
    val graph = s.screen.graph
    val prefs = graph.prefs
    val scope = rememberCoroutineScope()
    var sizes by remember { mutableStateOf(Sizes(0, 0, 0)) }
    // sizes refresh twice a second while the page is open
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { SongCache.get(context.applicationContext) } }
        while (true) {
            sizes =
                withContext(Dispatchers.IO) {
                    Sizes(dirSize(DownloadEngine.downloadsDir(context)), SongCache.usedBytes(), imageCacheBytes(context))
                }
            delay(500)
        }
    }
    val cacheOn by prefs.state(DownloadPrefs.CacheEnabled)
    var confirm by remember { mutableStateOf<Int?>(null) }
    var lowerSong by remember { mutableStateOf<Int?>(null) }
    var lowerImage by remember { mutableStateOf<Int?>(null) }
    val fmt = { bytes: Long -> Formatter.formatShortFileSize(context, bytes) }

    SettingsSection(R.string.settings_sec_downloads) {
        InfoRow(stringResource(R.string.downloads_downloaded_songs), icon = AuIcons.Drive, value = fmt(sizes.downloads))
        SwitchRow(prefs, com.auvalys.music.feature.playback.PlaybackPrefs.AutoDownloadOnLike, R.string.playback_auto_download_like, icon = AuIcons.Download)
        ActionRow(R.string.downloads_clear_all, icon = AuIcons.ClearAll) { confirm = R.string.downloads_clear_all }
    }
    SettingsSection(R.string.downloads_section_song_cache) {
        SwitchRow(prefs, DownloadPrefs.CacheEnabled, R.string.downloads_cache_enabled, icon = AuIcons.Cached)
        SizeStepRow(
            prefs = prefs,
            pref = DownloadPrefs.CacheMaxMb,
            title = R.string.downloads_cache_max,
            icon = AuIcons.Cached,
            steps = DownloadPrefs.SONG_CACHE_STEPS,
            used = sizes.cache,
            enabled = cacheOn,
            onPick = { mb ->
                when {
                    mb == 0 -> {
                        prefs.put(DownloadPrefs.CacheMaxMb, 0)
                        scope.launch(Dispatchers.IO) {
                            SongCache.clearNow(context.applicationContext)
                            runCatching { graph.db.downloads().clearCached() }
                        }
                    }
                    mb > 0 && mb * DownloadPrefs.MB < sizes.cache -> lowerSong = mb
                    else -> prefs.put(DownloadPrefs.CacheMaxMb, mb)
                }
            },
        )
        ActionRow(R.string.downloads_cache_clear, icon = AuIcons.ClearAll) { confirm = R.string.downloads_cache_clear }
    }
    SettingsSection(R.string.downloads_section_image_cache) {
        SizeStepRow(
            prefs = prefs,
            pref = DownloadPrefs.ImageCacheMaxMb,
            title = R.string.downloads_image_max,
            icon = AuIcons.ManageSearch,
            steps = DownloadPrefs.IMAGE_CACHE_STEPS,
            used = sizes.images,
            enabled = true,
            onPick = { mb ->
                when {
                    mb == 0 -> {
                        prefs.put(DownloadPrefs.ImageCacheMaxMb, 0)
                        DownloadsModule.mirrorImageLimit(context, 0)
                        scope.launch(Dispatchers.IO) { clearImageCache(context) }
                    }
                    mb * DownloadPrefs.MB < sizes.images -> lowerImage = mb
                    else -> {
                        prefs.put(DownloadPrefs.ImageCacheMaxMb, mb)
                        DownloadsModule.mirrorImageLimit(context, mb)
                    }
                }
            },
        )
        ActionRow(R.string.downloads_image_clear, icon = AuIcons.ClearAll) { confirm = R.string.downloads_image_clear }
    }

    confirm?.let { what ->
        // title + one short question, "Batal" / "OK"; no message afterwards
        com.auvalys.music.ui.settings.ConfirmDialog(
            stringResource(what),
            stringResource(
                when (what) {
                    R.string.downloads_clear_all -> R.string.downloads_clear_all_question
                    R.string.downloads_cache_clear -> R.string.downloads_cache_clear_question
                    else -> R.string.downloads_image_clear_question
                },
            ),
            onConfirm = {
                graph.scope.launch(Dispatchers.IO) {
                    when (what) {
                        R.string.downloads_clear_all -> DownloadEngine.removeAll(context.applicationContext, graph)
                        R.string.downloads_cache_clear -> {
                            SongCache.clearNow(context.applicationContext)
                            runCatching { graph.db.downloads().clearCached() }
                        }
                        else -> clearImageCache(context)
                    }
                }
            },
            onDismiss = { confirm = null },
        )
    }
    lowerSong?.let { mb ->
        LowerWarning(fmt(sizes.cache), R.string.downloads_lower_song_text, { lowerSong = null }) { prefs.put(DownloadPrefs.CacheMaxMb, mb) }
    }
    lowerImage?.let { mb ->
        LowerWarning(fmt(sizes.images), R.string.downloads_lower_image_text, { lowerImage = null }) {
            prefs.put(DownloadPrefs.ImageCacheMaxMb, mb)
            DownloadsModule.mirrorImageLimit(context, mb)
        }
    }
}

/** "Tunggu dulu!": the chosen limit is smaller than what is in use; "Batal" and a red "Lanjutkan". */
@Composable
private fun LowerWarning(used: String, text: Int, onDismiss: () -> Unit, onContinue: () -> Unit) {
    com.auvalys.music.ui.settings.AuAlert(
        stringResource(R.string.downloads_lower_title),
        stringResource(text, used),
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.look_cancel)) {},
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.downloads_continue), main = true, destructive = true, onClick = onContinue),
        ),
        onDismiss,
    )
}

/** Clears the disk and memory image caches; the offline cover copies stay. */
private fun clearImageCache(context: Context) {
    runCatching {
        val loader = SingletonImageLoader.get(context)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }
}

/**
 * A size limit row of the old page: icon, title, the chosen limit as text, a stepped slider that applies each step at
 * once, a thin "used / limit" bar and the line "<used> / <limit>".
 */
@Composable
private fun SizeStepRow(
    prefs: Prefs,
    pref: Pref<Int>,
    title: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    steps: List<Int>,
    used: Long,
    enabled: Boolean,
    onPick: (Int) -> Unit,
) {
    val context = LocalContext.current
    val saved by prefs.state(pref)
    val savedIndex = steps.indexOf(saved).let { if (it >= 0) it else steps.indexOf(steps.minByOrNull { s -> kotlin.math.abs(s - saved) } ?: steps[0]) }
    val mb = steps[savedIndex]
    val limitBytes = if (mb < 0) Long.MAX_VALUE else mb * DownloadPrefs.MB
    val label =
        when {
            mb == 0 -> stringResource(R.string.downloads_size_off)
            mb < 0 -> stringResource(R.string.downloads_size_unlimited)
            else -> Formatter.formatShortFileSize(context, limitBytes)
        }
    val usedText = Formatter.formatShortFileSize(context, used)
    var last by remember { mutableStateOf(savedIndex) }
    SettingsRow(stringResource(title), label, icon, enabled) {
        AuSlider(
            value = savedIndex.toFloat(),
            onValueChange = {
                val i = it.roundToInt().coerceIn(0, steps.lastIndex)
                if (i != last) {
                    last = i
                    if (steps[i] != saved) onPick(steps[i])
                }
            },
            onValueChangeFinished = { last = savedIndex },
            valueRange = 0f..steps.lastIndex.toFloat(),
            steps = (steps.size - 2).coerceAtLeast(0),
            enabled = enabled,
        )
        val fraction = if (limitBytes == Long.MAX_VALUE || limitBytes <= 0) 0f else (used.toFloat() / limitBytes).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            color = Au.colors.accent,
            trackColor = Au.colors.surfaceHigh,
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Text(
            if (mb < 0) usedText else "$usedText / $label",
            style = com.auvalys.music.ui.settings.rowSubStyle(),
            color = Au.colors.muted,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
