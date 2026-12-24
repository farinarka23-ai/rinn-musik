package com.auvalys.music.feature.lyrics.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.media3.common.MediaItem
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.PlayerHub
import com.auvalys.music.graph
import com.auvalys.music.playback.isEpisode
import com.auvalys.music.ui.settings.ChoiceDialog
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * The "share lyrics" dialog for up to 5 selected lines (16.12): share as text, open the share studio for a picture, or
 * make a video with the song under the lines ([ShareVideoActivity]).
 */
@Composable
fun LyricsShareDialog(item: MediaItem, lines: List<String>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var studio by remember { mutableStateOf(false) }
    if (studio) {
        ShareStudio(item, lines, onDismiss)
        return
    }
    // the app's shared choice dialog: picking a kind does it (the picture opens the studio in its place)
    val kinds = listOfNotNull(ShareKind.TEXT, ShareKind.IMAGE, ShareKind.VIDEO.takeIf { !item.isEpisode })
    ChoiceDialog(
        title = stringResource(R.string.lyrics_share_title),
        options = kinds,
        selected = null,
        label = { stringResource(it.label) },
        onPick = { kind ->
            when (kind) {
                ShareKind.TEXT -> shareText(context, item, lines)
                ShareKind.IMAGE -> studio = true
                // a video of the selected lines with the song under them (podcasts have no lyrics video)
                ShareKind.VIDEO -> runCatching { context.startActivity(ShareVideoActivity.intent(context, item, lines, VideoStyle.FOCUS)) }
            }
        },
        onDismiss = { if (!studio) onDismiss() },
    )
}

/** What the share dialog offers. */
private enum class ShareKind(val label: Int) { TEXT(R.string.lyrics_share_text), IMAGE(R.string.lyrics_share_image), VIDEO(R.string.lyrics_share_video) }

/** "line", blank line, "title - artists", then the watch link. */
private fun shareText(context: Context, item: MediaItem, lines: List<String>) {
    val meta = item.mediaMetadata
    val text =
        buildString {
            for (l in lines) append('"').append(l).append('"').append('\n')
            append('\n')
            append(meta.title ?: "").append(" - ").append(meta.artist ?: "")
            if (!item.mediaId.startsWith("local:")) append('\n').append("https://music.youtube.com/watch?v=").append(item.mediaId)
        }
    try {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: RuntimeException) {
    }
}

/**
 * The share studio: a live preview drawn by the same renderer as the export, the choices under it, the actions at the
 * bottom. Full screen over everything (also behind the status bar); the preview keeps its ratio inside the room left
 * above the choices (never wider than the screen), the choices scroll in at most 44 % of the height.
 */
@Composable
private fun ShareStudio(item: MediaItem, lines: List<String>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appFont = remember { ShareFonts.appDefault(context) }
    val defaults = remember(appFont) { ShareCardOptions(font = appFont) }
    var options by remember { mutableStateOf(defaults) }
    // the look: "Fokus" by default when the lines have times (set once the stored lyrics are read)
    var style by remember { mutableStateOf<VideoStyle?>(null) }
    var focus by remember { mutableIntStateOf(0) }
    var fill by remember { mutableFloatStateOf(1f) }
    var shared by remember { mutableStateOf<ShareLines?>(null) }
    var cover by remember { mutableStateOf<Bitmap?>(null) }
    var palette by remember { mutableStateOf<List<Int>>(emptyList()) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val meta = item.mediaMetadata
    val title = meta.title?.toString().orEmpty()
    val artist = meta.artist?.toString().orEmpty()
    LaunchedEffect(item.mediaId) {
        val b =
            runCatching {
                val req = ImageRequest.Builder(context).data(meta.artworkUri).size(720).allowHardware(false).build()
                (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap()
            }.getOrNull()
        cover = b
        palette = b?.let { withContext(Dispatchers.Default) { ShareCardRenderer.coverColors(it) } }.orEmpty()
    }
    LaunchedEffect(item.mediaId) {
        val position = PlayerHub.player?.takeIf { it.currentMediaItem?.mediaId == item.mediaId }?.currentPosition ?: 0L
        val found = runCatching { ShareLines.load(context.graph, item.mediaId, lines, position) }.getOrElse { ShareLines.plain(lines) }
        shared = found
        if (style == null) style = defaultStyle(found)
    }
    val look = style
    val sh = shared
    fun focusPicture(): FocusPicture? = if (look == VideoStyle.FOCUS && sh != null) FocusPicture(sh.rows, sh.selectedRows, focus, fill) else null
    LaunchedEffect(options, cover, palette, look, focus, fill, sh) {
        if (look == null || sh == null) return@LaunchedEffect
        val o = options
        val f = focusPicture()
        preview = withContext(Dispatchers.Default) { runCatching { ShareCardRenderer(context).render(lines, title, artist, cover, palette, o, o.ratio.previewSize(), f) }.getOrNull() }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        StudioWindow()
        BoxWithConstraints(Modifier.fillMaxSize().background(Au.colors.background).systemBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val panelMax = maxHeight * 0.44f
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val p = preview
                    if (p != null) {
                        val (w, h) = ShareFit.fit(maxWidth.value, maxHeight.value, p.width.toFloat() / p.height)
                        Image(p.asImageBitmap(), null, Modifier.size(w.dp, h.dp).clip(RoundedCornerShape(14.dp)))
                    } else {
                        CircularProgressIndicator(color = Au.colors.accent)
                    }
                }
                Column(Modifier.heightIn(max = panelMax).verticalScroll(rememberScrollState()).padding(top = 10.dp)) {
                    if (look != null && sh != null) {
                        StyleChoice(listOf(VideoStyle.FOCUS, VideoStyle.LYRICS), look) { style = it }
                        RatioChoice(options.ratio) { options = options.copy(ratio = it) }
                        if (look == VideoStyle.FOCUS) {
                            if (sh.selected.size > 1) {
                                SegmentChoice(stringResource(R.string.lyrics_share_focus_line), sh.selected.indices.map { "${it + 1}" }, focus) { focus = it }
                            }
                            if (sh.selected.getOrNull(focus)?.words?.isNotEmpty() == true) FillSlider(fill) { fill = it }
                        }
                        LookChoices(options, palette, appFont) { options = it }
                        TextButton(onClick = {
                            options = defaults
                            style = defaultStyle(sh)
                            focus = 0
                            fill = 1f
                            Toast.makeText(context, R.string.lyrics_share_reset_done, Toast.LENGTH_SHORT).show()
                        }) { Text(stringResource(R.string.lyrics_reset), color = Au.colors.muted, maxLines = 1) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.lyrics_cancel), color = Au.colors.muted, maxLines = 1, softWrap = false) }
                    Spacer(Modifier.weight(1f))
                    // the picture straight to WhatsApp, whose picker offers "Status saya" (the share sheet without WhatsApp)
                    val wa = remember { ShareTargets.plan(context, withSave = false).first { it.kind == ShareTargetKind.WHATSAPP_STATUS } }
                    val ready = !busy && look != null && sh != null
                    fun export(target: ShareTarget?) {
                        busy = true
                        val o = options
                        val f = focusPicture()
                        scope.launch {
                            val uri =
                                withContext(Dispatchers.Default) {
                                    runCatching {
                                        val bmp = ShareCardRenderer(context).render(lines, title, artist, cover, palette, o, o.ratio.pictureSize(), f)
                                        pngUri(context, bmp)
                                    }.getOrNull()
                                }
                            busy = false
                            when {
                                uri == null -> Toast.makeText(context, R.string.lyrics_share_failed, Toast.LENGTH_SHORT).show()
                                target == null -> {
                                    openShareSheet(context, uri)
                                    onDismiss()
                                }
                                else -> {
                                    if (!ShareTargets.send(context, target, uri, "image/png")) Toast.makeText(context, R.string.lyrics_share_no_whatsapp, Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                }
                            }
                        }
                    }
                    TextButton(enabled = ready, onClick = { export(wa) }) { Text(stringResource(wa.kind.label), color = Au.colors.text, maxLines = 1, softWrap = false) }
                    Spacer(Modifier.width(6.dp))
                    StudioAction(stringResource(R.string.lyrics_share), enabled = ready) { export(null) }
                }
            }
        }
    }
}

/** "Fokus" when the lines have times, else the card. */
private fun defaultStyle(lines: ShareLines): VideoStyle = if (lines.synced) VideoStyle.FOCUS else VideoStyle.LYRICS

/** The studio's window: no dim behind, system bar icons that read on the studio's background. */
@Composable
private fun StudioWindow() {
    val view = LocalView.current
    val dark = Au.colors.dark
    LaunchedEffect(view, dark) {
        (view.parent as? DialogWindowProvider)?.window?.let { w ->
            w.setDimAmount(0f)
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
}

/** The main action of a studio's bottom row: an accent capsule that keeps its label on one line. */
@Composable
internal fun StudioAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = Au.type.item,
        color = Au.colors.onAccent,
        maxLines = 1,
        softWrap = false,
        modifier =
            Modifier.clip(RoundedCornerShape(50)).background(Au.colors.accent.copy(alpha = if (enabled) 1f else 0.45f))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 10.dp),
    )
}

/** The share folder in the cache (files older than an hour are removed first). */
internal fun shareDir(context: Context): File {
    val dir = File(context.cacheDir, "lyrics_share").apply { mkdirs() }
    dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }
    return dir
}

/** The lyrics share provider's address of [file]. */
internal fun shareUri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".lyricsshare", file)

/** Writes the picture to the cache; returns its shareable address. */
private fun pngUri(context: Context, bitmap: Bitmap): Uri {
    val file = File(shareDir(context), "auvalys_lyrics_${System.currentTimeMillis()}.png")
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return shareUri(context, file)
}

/** The system share sheet for a picture. */
private fun openShareSheet(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
}

/** The share files of the lyrics feature (its own provider, so it never clashes with other features'). */
class LyricsShareProvider : FileProvider(R.xml.lyrics_share_paths)
