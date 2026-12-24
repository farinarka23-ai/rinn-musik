package com.auvalys.music.feature.poster

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.feature.poster.stickers.StickerEditorState
import com.auvalys.music.ui.theme.Au
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import com.auvalys.music.feature.poster.Arrangement as CardArrangement

/** The panel under the preview: one per tab (FEATURES.md 22.2-22.11), in the old editor's look. */
@Composable
fun PosterPanel(vm: PosterViewModel, openStickerEditor: (StickerEditorState) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        when (vm.tab) {
            PosterTab.PHOTO -> PhotoPanel(vm)
            PosterTab.CARD -> CardPanel(vm)
            PosterTab.STYLE -> StylePanel(vm)
            PosterTab.BACKGROUND -> BackgroundPanel(vm)
            PosterTab.EFFECTS -> EffectsPanel(vm)
            PosterTab.TEXT -> TextPanel(vm)
            PosterTab.STICKERS -> StickerPanel(vm, openStickerEditor)
            PosterTab.SONGS -> SongsPanel(vm)
            PosterTab.EXPORT -> ExportPanel(vm)
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ---- building blocks --------------------------------------------------------------------------------------------

@Composable
private fun Label(text: Int) = PLabel(stringResource(text))

@Composable
private fun Hint(text: Int) = PHint(stringResource(text))

/**
 * Picking one value: the iOS segmented control for up to five values, the iOS pop-up button (a pull-down menu with a
 * check mark) for more. Both in the editor's dark look.
 */
@Composable
private fun <T> Choice(options: List<Pair<T, Int>>, selected: T?, onPick: (T) -> Unit) {
    val labels = options.toMap()
    if (options.size <= 5) {
        com.auvalys.music.ui.components.AuSegmented(
            options.map { it.first },
            selected,
            onPick,
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            dark = true,
        ) { stringResource(labels.getValue(it)) }
    } else {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            com.auvalys.music.ui.components.AuMenuButton(
                options.map { it.first },
                selected ?: options.first().first,
                onPick,
                label = { stringResource(labels.getValue(it)) },
                dark = true,
            )
        }
    }
}

/**
 * A slider row that changes the poster while dragging (one undo step per drag). [toSlider]/[fromSlider] map the value
 * (e.g. logarithmic sizes); [text] shows it.
 */
@Composable
private fun Slide(
    title: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: (Float) -> String,
    vm: PosterViewModel,
    enabled: Boolean = true,
    toSlider: (Float) -> Float = { it },
    fromSlider: (Float) -> Float = { it },
    onChange: (Float) -> Unit,
) {
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    val fraction = ((toSlider(value) - range.start) / span).coerceIn(0f, 1f)
    PSliderRow(
        title = stringResource(title),
        valueText = text(value),
        fraction = fraction,
        enabled = enabled,
        onChange = { f -> onChange(fromSlider(range.start + f * span)) },
        onDone = { vm.endLive() },
    )
}

private fun pct(v: Float) = "${(v * 100).roundToInt()}%"

private fun deg(v: Float) = "${v.roundToInt()}°"

/** Logarithmic size sliders: 0..1 on the slider maps to [min]..[max] times. */
private fun logTo(min: Float, max: Float): (Float) -> Float = { t -> min * (max / min).pow(t) }

private fun logFrom(min: Float, max: Float): (Float) -> Float = { v -> (ln(v / min) / ln(max / min)).coerceIn(0f, 1f) }

// ---- tabs ---------------------------------------------------------------------------------------------------

@Composable
private fun PhotoPanel(vm: PosterViewModel) {
    val pick = rememberPhotoPicker { vm.choosePhoto(it) }
    val pickVideo = rememberVideoPicker { vm.chooseVideo(it) }
    val d = vm.doc
    val p = d.photo
    val video = d.video
    PFlow {
        if (video != null) {
            PPill(stringResource(R.string.poster_video_replace), onClick = pickVideo)
            PPill(stringResource(R.string.poster_photo_choose), PosterIcons.Image, onClick = pick)
            PPill(stringResource(R.string.poster_video_remove), onClick = vm::removePhoto)
        } else if (vm.hasPhoto) {
            PPill(stringResource(R.string.poster_photo_replace), onClick = pick)
            PPill(stringResource(R.string.poster_video_choose), onClick = pickVideo)
            PPill(stringResource(R.string.poster_photo_remove), onClick = vm::removePhoto)
        } else {
            PPill(stringResource(R.string.poster_photo_choose), PosterIcons.Image, onClick = pick)
            PPill(stringResource(R.string.poster_video_choose), onClick = pickVideo)
        }
        // the automatic cut-out, for a photo and a video alike; once done it can be taken back
        if (vm.hasPhoto && vm.cutoutProgress == null) {
            if (!vm.hasCutout) PPill(stringResource(R.string.poster_photo_cutout), PosterIcons.Person, onClick = vm::runCutout)
            else PPill(stringResource(R.string.poster_photo_cutout_remove), onClick = vm::removeCutout)
        }
    }
    if (video != null) CutQualityRow(vm)
    if (video != null) VideoGroup(vm, video)
    if (vm.hasPhoto) com.auvalys.music.feature.poster.enhance.EnhanceRow(vm)
    if (vm.hasPhoto) {
        Slide(R.string.poster_photo_size, p.zoom, 0.3f..3f, { pct(it) }, vm) { v -> vm.updatePhoto(true) { it.copy(zoom = v) } }
        // the shifts stay visible (greyed) when the photo has no room to move that way, as in the old editor
        val (ox, oy) = vm.photoOverhang()
        val canX = ox > 1f
        val canY = oy > 1f
        Slide(R.string.poster_photo_shift_x, p.panX, if (canX) -ox..ox else -1f..1f, { pct(it / d.w) }, vm, enabled = canX) { v -> vm.updatePhoto(true) { it.copy(panX = v) } }
        Slide(R.string.poster_photo_shift_y, p.panY, if (canY) -oy..oy else -1f..1f, { pct(it / d.h) }, vm, enabled = canY) { v -> vm.updatePhoto(true) { it.copy(panY = v) } }
        PFlow {
            PPill(stringResource(R.string.poster_photo_fill)) { vm.fitPhoto(false) }
            PPill(stringResource(R.string.poster_photo_fit)) { vm.fitPhoto(true) }
            PPill(stringResource(R.string.poster_photo_rotate), PosterIcons.Rotate) { vm.updatePhoto(false) { it.copy(rotation = (it.rotation + 90) % 360) } }
            PPill(stringResource(R.string.poster_photo_mirror)) { vm.updatePhoto(false) { it.copy(mirror = !it.mirror) } }
        }
        BackgroundMotion(vm, video != null)
    }
    Label(R.string.poster_photo_group_background)
    // Dark runs 0..0.7 and shows as a percentage of that range (the default 0.12 reads 17 %)
    Slide(R.string.poster_photo_dim, p.dim, 0f..0.7f, { pct(it / 0.7f) }, vm) { v -> vm.live { it.copy(photo = it.photo.copy(dim = v)) } }
    Slide(R.string.poster_photo_blur, p.blur, 0f..1f, { pct(it) }, vm) { v -> vm.live { it.copy(photo = it.photo.copy(blur = v)) } }
    Slide(R.string.poster_card_light, p.cardLight, 0f..1f, { pct(it) }, vm) { v -> vm.live { it.copy(photo = it.photo.copy(cardLight = v)) } }
    Label(R.string.poster_light_color)
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PPill(stringResource(R.string.poster_light_auto), selected = p.lightColor == LightColor.AUTO) { vm.change { it.copy(photo = it.photo.copy(lightColor = LightColor.AUTO)) } }
        LightColor.entries.filter { it.argb != null }.forEach { c ->
            PColorDot(Color(c.argb!!.toInt()), p.lightColor == c) { vm.change { it.copy(photo = it.photo.copy(lightColor = c)) } }
        }
    }
}

/** "Kualitas potong" of a video's cut-out (FEATURES.md 22.12): Cepat or Bagus (finer, takes longer). */
@Composable
private fun CutQualityRow(vm: PosterViewModel) {
    val options = listOf(com.auvalys.music.feature.poster.cutout.CutQuality.FAST, com.auvalys.music.feature.poster.cutout.CutQuality.FINE)
    Label(R.string.poster_cut_quality)
    com.auvalys.music.ui.components.AuSegmented(options, vm.cutQuality, { vm.chooseCutQuality(it) }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), dark = true) {
        stringResource(if (it == com.auvalys.music.feature.poster.cutout.CutQuality.FAST) R.string.poster_cut_fast else R.string.poster_cut_fine)
    }
}

/** Whether the uploaded photo or video breathes in the moving poster (22.12): Bergerak (default) or Diam. */
@Composable
private fun BackgroundMotion(vm: PosterViewModel, isVideo: Boolean) {
    Label(if (isVideo) R.string.poster_motion_video else R.string.poster_motion_photo)
    com.auvalys.music.ui.components.AuSegmented(listOf(true, false), vm.doc.photo.moves, { m -> vm.change { it.copy(photo = it.photo.copy(moves = m)) } }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), dark = true) {
        stringResource(if (it) R.string.poster_motion_on else R.string.poster_motion_off)
    }
}

/** The video's part: where it starts, the loop length and the sound. */
@Composable
private fun VideoGroup(vm: PosterViewModel, video: PosterVideo) {
    Label(R.string.poster_video_group)
    val lengthMs = vm.loopSec * 1000L
    val room = (video.durationMs - lengthMs).coerceAtLeast(0L)
    var start by remember(video.uri) { mutableStateOf(video.startMs) }
    if (room > 0) {
        PSliderRow(
            title = stringResource(R.string.poster_video_start),
            valueText = clock(video.startMs),
            fraction = video.startMs / room.toFloat(),
            onChange = { f ->
                start = (f * room).toLong()
                vm.setVideoStart(start, done = false)
            },
            onDone = { vm.setVideoStart(start, done = true) },
        )
    }
    val lengths = com.auvalys.music.feature.poster.export.PosterClip.lengths(video.durationMs)
    if (lengths.size > 1) {
        com.auvalys.music.ui.components.AuSegmented(lengths, vm.loopSec, { vm.setLoopLength(it) }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), dark = true) { stringResource(R.string.poster_seconds, it) }
    }
    val sounds = com.auvalys.music.feature.poster.export.PosterClip.sounds(true, video.hasAudio)
    val sound = com.auvalys.music.feature.poster.export.PosterClip.sound(vm.doc.motion.sound, true, video.hasAudio)
    com.auvalys.music.ui.components.AuSegmented(sounds, sound, { s -> vm.setMotion { it.copy(sound = s) } }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), dark = true) {
        stringResource(
            when (it) {
                PosterSound.SONG -> R.string.poster_sound_song
                PosterSound.VIDEO -> R.string.poster_sound_video
                PosterSound.NONE -> R.string.poster_sound_none
            },
        )
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private val arrangements =
    listOf(
        CardArrangement.ORBIT to R.string.poster_arr_orbit,
        CardArrangement.STACK to R.string.poster_arr_stack,
        CardArrangement.ROW to R.string.poster_arr_row,
        CardArrangement.COLUMN to R.string.poster_arr_column,
        CardArrangement.COLLAGE to R.string.poster_arr_collage,
        CardArrangement.ONE_LARGE to R.string.poster_arr_one_large,
    )

@Composable
private fun CardPanel(vm: PosterViewModel) {
    val sel = vm.selection as? Selection.Card
    val card = sel?.let { vm.doc.cards.getOrNull(it.index) }
    if (sel == null || card == null) {
        Hint(R.string.poster_card_hint)
    } else {
        val i = sel.index
        Slide(R.string.poster_card_size, card.scale, 0.3f..1.8f, { pct(it) }, vm) { v -> vm.updateCard(i, true) { it.copy(scale = v) } }
        Slide(R.string.poster_card_turn, card.turn, -45f..45f, { deg(it) }, vm) { v -> vm.updateCard(i, true) { it.copy(turn = v) } }
        Slide(R.string.poster_card_tilt_side, card.tiltSide, -60f..60f, { deg(it) }, vm) { v -> vm.updateCard(i, true) { it.copy(tiltSide = v) } }
        Slide(R.string.poster_card_tilt_forward, card.tiltForward, -45f..45f, { deg(it) }, vm) { v -> vm.updateCard(i, true) { it.copy(tiltForward = v) } }
        Slide(R.string.poster_card_lift, card.lift, 0f..1f, { pct(it) }, vm) { v -> vm.updateCard(i, true) { it.copy(lift = v) } }
        PFlow { PPill(stringResource(R.string.poster_card_reset)) { vm.resetCard(i) } }
    }
    Label(R.string.poster_arrangement)
    Choice(arrangements, vm.doc.arrangement) { vm.setArrangement(it) }
    PFlow { PPill(stringResource(R.string.poster_rearrange), PosterIcons.Shuffle, onClick = vm::rearrange) }
}

@Composable
private fun StylePanel(vm: PosterViewModel) {
    val g = vm.doc.glass
    val preset = GlassPreset.entries.firstOrNull { it.frost == g.frost && it.opacity == g.opacity && it.reflection == g.reflection }
    Label(R.string.poster_glass)
    Choice(
        listOf(GlassPreset.SMOKED to R.string.poster_glass_smoked, GlassPreset.CLEAR to R.string.poster_glass_clear, GlassPreset.MILK to R.string.poster_glass_milk, GlassPreset.DARK to R.string.poster_glass_dark),
        preset,
    ) { vm.applyGlassPreset(it) }
    fun set(f: (GlassStyle) -> GlassStyle) = vm.live { it.copy(glass = f(it.glass)) }
    Slide(R.string.poster_style_perspective, g.perspective, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(perspective = v) } }
    Slide(R.string.poster_style_thickness, g.thickness, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(thickness = v) } }
    Slide(R.string.poster_style_frost, g.frost, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(frost = v) } }
    Slide(R.string.poster_style_opacity, g.opacity, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(opacity = v) } }
    Slide(R.string.poster_style_corners, g.corners, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(corners = v) } }
    Slide(R.string.poster_style_reflection, g.reflection, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(reflection = v) } }
    Slide(R.string.poster_style_dof, g.depthOfField, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(depthOfField = v) } }
    Label(R.string.poster_shadow)
    Slide(R.string.poster_shadow_strength, g.shadowStrength, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(shadowStrength = v) } }
    Slide(R.string.poster_shadow_blur, g.shadowBlur, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(shadowBlur = v) } }
    Slide(R.string.poster_shadow_distance, g.shadowDistance, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(shadowDistance = v) } }
    Slide(R.string.poster_shadow_direction, g.shadowDirection, 0f..360f, { deg(it) }, vm) { v -> set { it.copy(shadowDirection = v, directionTouched = true) } }
    Choice(listOf(ShadowTone.NEUTRAL to R.string.poster_tone_neutral, ShadowTone.WARM to R.string.poster_tone_warm, ShadowTone.COVER to R.string.poster_tone_cover), g.shadowTone) { t -> vm.change { it.copy(glass = it.glass.copy(shadowTone = t)) } }
    PFlow { PPill(stringResource(R.string.poster_style_reset), onClick = vm::resetCardStyle) }
}

@Composable
private fun BackgroundPanel(vm: PosterViewModel) {
    Choice(
        listOf(Background.ORIGINAL to R.string.poster_bg_original, Background.BLURRED_COVER to R.string.poster_bg_blurred, Background.GRADIENT to R.string.poster_bg_gradient, Background.PLAIN to R.string.poster_bg_plain),
        vm.doc.background,
    ) { b -> vm.change { it.copy(background = b) } }
    if (vm.doc.background != Background.ORIGINAL && vm.hasCutout) Hint(R.string.poster_bg_person_hint)
    Slide(R.string.poster_vignette, vm.doc.vignette, 0f..1f, { pct(it) }, vm) { v -> vm.live { it.copy(vignette = v) } }
}

@Composable
private fun EffectsPanel(vm: PosterViewModel) {
    val l = vm.doc.look
    Label(R.string.poster_look)
    Choice(listOf(LookPreset.CLEAN to R.string.poster_look_clean, LookPreset.CINEMA to R.string.poster_look_cinema, LookPreset.OLD_FILM to R.string.poster_look_old_film), LookPreset.entries.firstOrNull { it.look == l }) { p -> vm.change { it.copy(look = p.look) } }
    Label(R.string.poster_grade)
    Choice(listOf(Grade.ORIGINAL to R.string.poster_grade_original, Grade.WARM to R.string.poster_grade_warm, Grade.COOL to R.string.poster_grade_cool, Grade.NEON to R.string.poster_grade_neon, Grade.FILM to R.string.poster_grade_film), l.grade) { g -> vm.change { it.copy(look = it.look.copy(grade = g)) } }
    fun set(f: (Look) -> Look) = vm.live { it.copy(look = f(it.look)) }
    Slide(R.string.poster_fx_key_light, l.keyLight, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(keyLight = v) } }
    Slide(R.string.poster_fx_glow, l.glow, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(glow = v) } }
    Slide(R.string.poster_fx_sparkle, l.sparkle, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(sparkle = v) } }
    Slide(R.string.poster_fx_streak, l.streak, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(streak = v) } }
    Slide(R.string.poster_fx_grain, l.grain, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(grain = v) } }
    Slide(R.string.poster_fx_rim, l.rim, 0f..1f, { pct(it) }, vm) { v -> set { it.copy(rim = v) } }
}

@Composable
private fun TextPanel(vm: PosterViewModel) {
    var dialog by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    val sel = (vm.selection as? Selection.Text)?.let { s -> vm.doc.texts.firstOrNull { it.uid == s.uid } }
    PFlow {
        PPill(stringResource(R.string.poster_text_add), PosterIcons.Plus, enabled = vm.doc.texts.size < MAX_TEXTS) {
            editing = null
            dialog = ""
        }
        if (sel != null) {
            PPill(stringResource(R.string.poster_text_edit), PosterIcons.Edit) {
                editing = sel.uid
                dialog = sel.text
            }
            PPill(stringResource(R.string.poster_duplicate), PosterIcons.Duplicate) { vm.duplicateText(sel.uid) }
            PPill(stringResource(R.string.poster_delete), PosterIcons.Trash) { vm.deleteText(sel.uid) }
        }
    }
    if (sel == null) {
        if (vm.doc.texts.isNotEmpty()) Hint(R.string.poster_text_hint)
    } else {
        Choice(
            listOf(TextStyle.CLEAN to R.string.poster_text_style_clean, TextStyle.BOLD to R.string.poster_text_style_bold, TextStyle.SERIF to R.string.poster_text_style_serif, TextStyle.HIGHLIGHT to R.string.poster_text_style_highlight, TextStyle.OUTLINE to R.string.poster_text_style_outline),
            sel.style,
        ) { s -> vm.updateText(sel.uid, false) { it.copy(style = s) } }
        Label(R.string.poster_text_color)
        val colors = listOf(-1 to Color.White, -2 to Color(0xFF101216)) + vm.coverMainColors.mapIndexed { i, c -> i to Color(c) } + listOf(-3 to Color(0xFFFFC857))
        PFlow { colors.forEach { (id, col) -> PColorDot(col, sel.color == id) { vm.updateText(sel.uid, false) { it.copy(color = id) } } } }
        Slide(R.string.poster_size, sel.size, 0f..1f, { pct(it) }, vm, toSlider = logFrom(0.3f, 4f), fromSlider = logTo(0.3f, 4f)) { v -> vm.updateText(sel.uid, true) { it.copy(size = v) } }
        Slide(R.string.poster_turn, sel.turn, -180f..180f, { deg(it) }, vm) { v -> vm.updateText(sel.uid, true) { it.copy(turn = v) } }
    }
    dialog?.let { initial ->
        TextDialog(initial, onDone = { t ->
            val id = editing
            if (id == null) vm.addText(t) else vm.editText(id, t)
            dialog = null
        }, onCancel = { dialog = null })
    }
}

@Composable
private fun TextDialog(initial: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    PosterDialog(
        title = stringResource(if (initial.isEmpty()) R.string.poster_text_add else R.string.poster_text_edit),
        text = null,
        confirm = stringResource(R.string.poster_done),
        dismiss = stringResource(R.string.poster_cancel),
        onConfirm = { if (text.isNotBlank()) onDone(text) },
        onDismiss = onCancel,
        confirmEnabled = text.isNotBlank(),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { v -> text = v.replace("\r", "").split('\n').take(3).joinToString("\n").take(80) },
            placeholder = { Text(stringResource(R.string.poster_text_placeholder), color = PosterUi.Faint) },
            maxLines = 3,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedTextColor = PosterUi.Text,
                    unfocusedTextColor = PosterUi.Text,
                    focusedBorderColor = Color.White.copy(alpha = 0.6f),
                    unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                    cursorColor = Color.White,
                    focusedContainerColor = PosterUi.Page.copy(alpha = 0.4f),
                    unfocusedContainerColor = PosterUi.Page.copy(alpha = 0.4f),
                ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun StickerPanel(vm: PosterViewModel, openStickerEditor: (StickerEditorState) -> Unit) {
    val context = LocalContext.current
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        val session = vm.session ?: return@rememberLauncherForActivityResult
        if (uris.isNotEmpty()) openStickerEditor(StickerEditorState.forNew(context, session, uris))
    }
    val sel = (vm.selection as? Selection.Sticker)?.let { s -> vm.doc.stickers.firstOrNull { it.uid == s.uid } }
    Text(stringResource(R.string.poster_sticker_count, vm.doc.stickers.size), style = Au.type.caption, color = PosterUi.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
    PFlow {
        PPill(stringResource(R.string.poster_sticker_bird)) { vm.addBuiltIn(StickerKind.BIRD) }
        PPill(stringResource(R.string.poster_sticker_sparkle), PosterIcons.Wand) { vm.addBuiltIn(StickerKind.SPARKLE) }
        PPill(stringResource(R.string.poster_sticker_add), PosterIcons.Plus) { pickMany.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
    if (sel != null) {
        PFlow {
            PPill(stringResource(R.string.poster_mirror), PosterIcons.Mirror) { vm.updateSticker(sel.uid, false) { it.copy(mirror = !it.mirror) } }
            PPill(stringResource(R.string.poster_duplicate), PosterIcons.Duplicate) { vm.duplicateSticker(sel.uid) }
            PPill(stringResource(R.string.poster_delete), PosterIcons.Trash) { vm.deleteSticker(sel.uid) }
            val userId = sel.userId
            if (sel.kind == StickerKind.USER && userId != null) {
                PPill(stringResource(R.string.poster_edit), PosterIcons.Edit) { vm.session?.let { s -> StickerEditorState.forExisting(context, s, userId)?.let(openStickerEditor) ?: vm.message(R.string.poster_msg_sticker_unreadable) } }
            }
        }
        Slide(R.string.poster_size, sel.size, 0f..1f, { pct(it) }, vm, toSlider = logFrom(0.25f, 4f), fromSlider = logTo(0.25f, 4f)) { v -> vm.updateSticker(sel.uid, true) { it.copy(size = v) } }
        Slide(R.string.poster_turn, sel.turn, -180f..180f, { deg(it) }, vm) { v -> vm.updateSticker(sel.uid, true) { it.copy(turn = v) } }
    } else if (vm.doc.stickers.isNotEmpty()) {
        Hint(R.string.poster_sticker_hint)
    }
    Label(R.string.poster_my_stickers)
    if (vm.myStickers.isEmpty()) {
        Hint(R.string.poster_my_stickers_empty)
    } else {
        // four per row, each with edit and remove
        val rows = vm.myStickers.chunked(4)
        Column(Modifier.padding(horizontal = 12.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { e ->
                        Column(Modifier.weight(1f).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().height(80.dp).clip(RoundedCornerShape(16.dp)).background(PosterUi.Pill).clickable { vm.placeUserSticker(e.id) }, contentAlignment = Alignment.Center) {
                                vm.thumbs[e.id]?.let { Image(it, null, modifier = Modifier.fillMaxSize().padding(6.dp)) }
                            }
                            Row {
                                Icon(PosterIcons.Edit, stringResource(R.string.poster_edit), tint = PosterUi.Muted, modifier = Modifier.size(34.dp).clip(CircleShape).clickable { vm.session?.let { s -> StickerEditorState.forExisting(context, s, e.id)?.let(openStickerEditor) } }.padding(8.dp))
                                Icon(PosterIcons.Trash, stringResource(R.string.poster_delete), tint = PosterUi.Muted, modifier = Modifier.size(34.dp).clip(CircleShape).clickable { vm.removeFromLibrary(e.id) }.padding(8.dp))
                            }
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** The songs on the poster: the same rows and round check marks as the song picker. */
@Composable
private fun SongsPanel(vm: PosterViewModel) {
    val selected = vm.doc.songs.map { it.id }.toSet()
    Text(stringResource(R.string.poster_pick_count, selected.size), style = Au.type.itemSmall.copy(fontWeight = FontWeight.Bold), color = PosterUi.Text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    Column {
        vm.sources.forEach { song ->
            val on = song.id in selected
            val full = selected.size >= MAX_SONGS && !on
            Row(
                Modifier.fillMaxWidth().alpha(if (full) 0.45f else 1f).clickable(enabled = !full) {
                    val next = if (on) selected - song.id else selected + song.id
                    if (next.isNotEmpty()) vm.setSongs(next)
                }.padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(PosterUi.Pill)) {
                    if (song.coverUrl != null) AsyncImage(model = com.auvalys.music.feature.share.Gfx.sized(song.coverUrl, 120), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = Au.type.itemSmall.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp), color = PosterUi.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, style = Au.type.caption.copy(fontWeight = FontWeight.Bold), color = PosterUi.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                RoundCheck(on)
            }
        }
    }
}

@Composable
private fun ExportPanel(vm: PosterViewModel) {
    val d = vm.doc
    Label(R.string.poster_format)
    com.auvalys.music.ui.components.AuSegmented(
        listOf(ExportFormat.PNG, ExportFormat.JPEG),
        d.format,
        { f -> vm.change { it.copy(format = f) } },
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        dark = true,
    ) { if (it == ExportFormat.PNG) "PNG" else "JPEG" }
    if (d.format == ExportFormat.JPEG) {
        Slide(R.string.poster_quality, d.jpegQuality / 100f, 0.5f..1f, { pct(it) }, vm) { v -> vm.live { it.copy(jpegQuality = (v * 100).roundToInt()) } }
    }
    Text(stringResource(R.string.poster_size_info, d.w, d.h, shapeLabel(d.shape)), style = Au.type.small, color = PosterUi.Muted, modifier = Modifier.padding(16.dp))
}
