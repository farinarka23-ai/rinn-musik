package com.auvalys.music.feature.poster

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.poster.export.PosterClip
import com.auvalys.music.feature.share.ImageSaver
import com.auvalys.music.feature.share.ShareTargetKind
import com.auvalys.music.feature.share.ShareTargets
import com.auvalys.music.ui.components.AuMenuButton
import com.auvalys.music.ui.components.AuSegmented
import com.auvalys.music.ui.components.AuSheet
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.theme.Au
import kotlin.math.roundToInt

/**
 * The poster's share sheet (FEATURES.md 22.12), opened by Bagikan and Simpan: what to make (Video, Foto bergerak,
 * Gambar), its length and sound (a part of one of the poster's songs, the video's own sound, or none), or the
 * picture's format; then making it with its progress and Batal; then the quick targets (Status WA, Status WA Bisnis,
 * Instagram Story, Lainnya, Simpan ke galeri). The sheet may be closed while it makes; it opens again when ready.
 */
@Composable
fun PosterShareSheet(vm: PosterViewModel) {
    val c = Au.colors
    val d = vm.doc
    val m = d.motion
    val export = vm.export
    val running = export is PosterExport.Running
    AuSheet(onDismiss = { vm.sheetOpen = false }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(stringResource(R.string.poster_sheet_title), style = Au.type.title, color = c.text)
            Spacer(Modifier.height(12.dp))
            val outputs = listOf(MotionOutput.VIDEO, MotionOutput.MOTION_PHOTO, MotionOutput.PICTURE)
            AuSegmented(outputs, m.output, { o -> if (!running) vm.chooseOutput(o) }) { o ->
                stringResource(
                    when (o) {
                        MotionOutput.VIDEO -> R.string.poster_out_video
                        MotionOutput.MOTION_PHOTO -> R.string.poster_out_motion_photo
                        MotionOutput.PICTURE -> R.string.poster_out_picture
                    },
                )
            }
            if (m.output == MotionOutput.PICTURE) {
                SheetLabel(R.string.poster_format)
                AuSegmented(
                    listOf(ExportFormat.PNG, ExportFormat.JPEG),
                    d.format,
                    { f ->
                        if (!running) {
                            vm.change { it.copy(format = f) }
                            vm.resetExport()
                        }
                    },
                ) { if (it == ExportFormat.PNG) "PNG" else "JPEG" }
                if (d.format == ExportFormat.JPEG) {
                    SheetLabel(R.string.poster_quality)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${d.jpegQuality}%", style = Au.type.item, color = c.text, modifier = Modifier.width(52.dp))
                        AuSlider(
                            value = ((d.jpegQuality - 50) / 50f).coerceIn(0f, 1f),
                            onValueChange = { f -> vm.live { it.copy(jpegQuality = (50 + f * 50).roundToInt()) } },
                            onValueChangeFinished = { vm.endLive(); vm.resetExport() },
                            modifier = Modifier.weight(1f),
                            enabled = !running,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.poster_size_info, d.w, d.h, shapeLabel(d.shape)), style = Au.type.small, color = c.muted)
            } else {
                MotionChoices(vm, running)
            }
            Spacer(Modifier.height(16.dp))
            when (export) {
                is PosterExport.Running -> Making(vm, export)
                is PosterExport.Done -> Targets(vm, export)
                PosterExport.Idle -> MakeButton(vm, m.output)
            }
        }
    }
}

@Composable
private fun SheetLabel(text: Int) {
    Text(stringResource(text), style = Au.type.caption.copy(fontWeight = FontWeight.SemiBold), color = Au.colors.muted, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

/** Length, sound and the song's part. */
@Composable
private fun MotionChoices(vm: PosterViewModel, running: Boolean) {
    val c = Au.colors
    val d = vm.doc
    val m = d.motion
    val video = d.video
    val lengths = PosterClip.lengths(video?.durationMs)
    SheetLabel(R.string.poster_length)
    AuSegmented(lengths, vm.loopSec, { if (!running) { vm.setLoopLength(it); vm.resetExport() } }) { stringResource(R.string.poster_seconds, it) }
    val sounds = PosterClip.sounds(video != null, video?.hasAudio == true)
    val sound = PosterClip.sound(m.sound, video != null, video?.hasAudio == true)
    SheetLabel(R.string.poster_sound)
    AuSegmented(sounds, sound, { s -> if (!running) { vm.setMotion { it.copy(sound = s) }; vm.resetExport() } }) {
        stringResource(
            when (it) {
                PosterSound.SONG -> R.string.poster_sound_song
                PosterSound.VIDEO -> R.string.poster_sound_video
                PosterSound.NONE -> R.string.poster_sound_none
            },
        )
    }
    if (sound == PosterSound.SONG && d.songs.isNotEmpty()) {
        val index = m.songIndex.coerceIn(0, d.songs.size - 1)
        val song = d.songs[index]
        if (d.songs.size > 1) {
            Spacer(Modifier.height(10.dp))
            AuMenuButton(
                d.songs.indices.toList(),
                index,
                { i -> if (!running) { vm.setMotion { it.copy(songIndex = i, songStartMs = -1) }; vm.resetExport() } },
                label = { i -> d.songs[i].title },
                enabled = !running,
            )
        }
        val songMs = (song.durationSec ?: 0) * 1000L
        val lengthMs = vm.loopSec * 1000L
        val start = PosterClip.songStart(m.songStartMs, vm.playingMs(song.id), lengthMs, songMs)
        if (songMs > lengthMs) {
            SheetLabel(R.string.poster_song_start)
            var drag by remember { mutableStateOf<Float?>(null) }
            val max = (songMs - lengthMs).toFloat()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(clock(drag?.toLong() ?: start), style = Au.type.item, color = c.text, modifier = Modifier.width(52.dp))
                AuSlider(
                    value = (drag ?: start.toFloat()).coerceIn(0f, max),
                    onValueChange = { drag = it },
                    valueRange = 0f..max,
                    enabled = !running,
                    onValueChangeFinished = {
                        drag?.let { v -> vm.setMotion { it.copy(songStartMs = v.toLong()) } }
                        drag = null
                        vm.resetExport()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    // the video's size class and frame rate (only what the phone's encoder makes), remembered for the next poster
    SheetLabel(R.string.poster_quality)
    AuSegmented(vm.videoHeights(), vm.videoHeight(), { if (!running) vm.chooseVideoHeight(it) }) { if (it >= 1440) "2K" else "${it}p" }
    SheetLabel(R.string.poster_fps)
    AuSegmented(vm.videoFpsOptions(), vm.videoFps(), { if (!running) vm.chooseVideoFps(it) }) { "$it" }
    Spacer(Modifier.height(8.dp))
    val (w, h) = vm.videoSize()
    Text(stringResource(R.string.poster_video_info, w, h, vm.videoFps(), vm.loopSec), style = Au.type.small, color = c.muted)
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** The wide button that makes the file. */
@Composable
private fun MakeButton(vm: PosterViewModel, output: MotionOutput) {
    val c = Au.colors
    Box(
        Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(14.dp)).background(c.accent).clickable { vm.makeExport() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(
                when (output) {
                    MotionOutput.VIDEO -> R.string.poster_make_video
                    MotionOutput.MOTION_PHOTO -> R.string.poster_make_motion_photo
                    MotionOutput.PICTURE -> R.string.poster_make_picture
                },
            ),
            style = Au.type.button.copy(fontWeight = FontWeight.SemiBold),
            color = c.onAccent,
        )
    }
}

/** "Membuat video… 40%", a thin progress capsule and Batal. */
@Composable
private fun Making(vm: PosterViewModel, state: PosterExport.Running) {
    val c = Au.colors
    val pct = (state.progress * 100).toInt()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            when (state.output) {
                MotionOutput.VIDEO -> stringResource(R.string.poster_making_video, pct)
                MotionOutput.MOTION_PHOTO -> stringResource(R.string.poster_making_motion_photo, pct)
                MotionOutput.PICTURE -> stringResource(R.string.poster_making_picture)
            },
            style = Au.type.item,
            color = c.text,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.poster_cancel),
            style = Au.type.item,
            color = c.accent,
            modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = vm::cancelExport).padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(com.auvalys.music.ui.theme.IosPop.controlFill(c.dark))) {
        Box(Modifier.fillMaxWidth(state.progress.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(c.accent))
    }
}

/** The quick targets for the finished file. */
@Composable
private fun Targets(vm: PosterViewModel, done: PosterExport.Done) {
    val c = Au.colors
    val context = LocalContext.current
    val targets = remember { ShareTargets.plan(context, withSave = true) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.saveExport() else vm.message(R.string.poster_msg_permission_denied) }
    Text(
        stringResource(
            when (done.output) {
                MotionOutput.VIDEO -> R.string.poster_ready_video
                MotionOutput.MOTION_PHOTO -> R.string.poster_ready_motion_photo
                MotionOutput.PICTURE -> R.string.poster_ready_picture
            },
        ),
        style = Au.type.item,
        color = c.text,
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (target in targets) {
            val main = target.kind == ShareTargetKind.WHATSAPP_STATUS
            Text(
                stringResource(target.kind.label),
                style = Au.type.item,
                color = if (main) c.onAccent else c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.clip(RoundedCornerShape(14.dp))
                        .background(if (main) c.accent else com.auvalys.music.ui.theme.IosPop.controlFill(c.dark))
                        .clickable {
                            when (target.kind) {
                                ShareTargetKind.SAVE -> if (ImageSaver.needsPermission(context)) permission.launch(ImageSaver.STORAGE_PERMISSION) else vm.saveExport()
                                else -> if (!vm.sendTo(context, target)) Toast.makeText(context, R.string.lyrics_share_no_whatsapp, Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
    Text(
        stringResource(R.string.poster_make_again),
        style = Au.type.item,
        color = c.accent,
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { vm.resetExport() }.padding(vertical = 8.dp),
    )
}
