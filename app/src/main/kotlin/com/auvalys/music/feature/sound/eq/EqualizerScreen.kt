@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.auvalys.music.feature.sound.eq

import androidx.compose.ui.unit.sp
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.ui.components.controlGlass
import androidx.compose.foundation.layout.offset
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val Danger = Color(0xFFE5534B)
private val SLIDER_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
private const val MAX_IMPORT_BYTES = 256 * 1024

private fun sameGains(a: List<Double>, b: List<Double>): Boolean = a.size == b.size && a.indices.all { abs(a[it] - b[it]) <= 0.01 }

private fun fmt1(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

/** The tone value as the old page shows it: whole numbers without a decimal ("0", "+3"), else one decimal. */
private fun toneDb(v: Double): String {
    val r = (v * 10.0).roundToInt() / 10.0
    val body = if (r % 1.0 == 0.0) abs(r).toInt().toString() else fmt1(abs(r))
    return (if (r > 0) "+" else if (r < 0) "-" else "") + body
}

private fun signedDb(v: Double): String {
    val r = (v * 10.0).roundToInt() / 10.0
    return (if (r > 0) "+" else if (r < 0) "-" else "") + fmt1(abs(r))
}

/** The equalizer screen (FEATURES 15.5). */
@Composable
fun EqualizerScreen(scope: ScreenScope) {
    val context = LocalContext.current
    val data by EqStore.data.collectAsState()
    val enabled by EqStore.enabled.collectAsState()
    val gains = remember(data.sliderGains) { List(SLIDER_FREQS.size) { data.sliderGains.getOrElse(it) { 0.0 } } }
    val activeProfile = (data.active as? EqActive.Profile)?.let { a -> data.profiles.firstOrNull { it.id == a.id } }
    val sliderSelected = data.active is EqActive.Slider
    val sliderActive = enabled && sliderSelected
    val builtInMatch = if (sliderSelected) BUILT_IN_PRESETS.firstOrNull { sameGains(it.gains.toList(), gains) } else null
    val userMatch = if (sliderSelected) data.userPresets.firstOrNull { sameGains(it.gains, gains) } else null

    val snackbar = remember { SnackbarHostState() }
    val ui = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf(false) }
    var deletePreset by remember { mutableStateOf<EqUserPreset?>(null) }
    var deleteProfile by remember { mutableStateOf<EqProfile?>(null) }
    var fineOpen by rememberSaveable { mutableStateOf(false) }

    val importer =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) ui.launch { snackbar.showSnackbar(importProfile(context, uri)) }
        }

    val status =
        when {
            !enabled -> stringResource(R.string.sound_eq_status_off)
            activeProfile != null -> stringResource(R.string.sound_eq_status_profile, activeProfile.name)
            builtInMatch != null -> stringResource(R.string.sound_eq_status_preset, stringResource(builtInMatch.label))
            userMatch != null -> stringResource(R.string.sound_eq_status_preset, userMatch.name)
            else -> stringResource(R.string.sound_eq_status_custom)
        }

    // As measured on the old page: no page colour of its own (the cover shade shows through), a 64 dp bar above the
    // list (the list does not pass under it), a glass switch card and the flat graph card 16 dp from the sides.
    Column(Modifier.fillMaxSize()) {
        // top bar
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = scope.back) { Icon(AuIcons.Back, null, tint = Au.colors.text) }
            Text(
                stringResource(R.string.sound_eq_title),
                style = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = Au.colors.text,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(EqIcons.Plus, stringResource(R.string.sound_eq_add), tint = Au.colors.text) }
                // the iOS pull-down next to the "+" button
                com.auvalys.music.ui.theme.AuPullDown(menuOpen, { menuOpen = false }) {
                    com.auvalys.music.ui.theme.AuMenuItem(
                        stringResource(R.string.sound_eq_autoeq),
                        onClick = {
                            menuOpen = false
                            scope.open(Route.Feature("equalizer_autoeq"))
                        },
                        icon = AuIcons.AutoFix,
                    )
                    com.auvalys.music.ui.theme.AuMenuItem(
                        stringResource(R.string.sound_eq_import),
                        onClick = {
                            menuOpen = false
                            runCatching { importer.launch(arrayOf("text/*")) }
                        },
                        icon = AuIcons.Upload,
                    )
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.1.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp),
            ) {
                // 1. Use equalizer: the in-page glass, 66.5 dp, 24 dp corners, text 20 dp in
                item {
                    val shape = RoundedCornerShape(24.dp)
                    Row(
                        Modifier
                            .padding(horizontal = 16.dp)
                            .fillMaxWidth()
                            .height(66.5.dp)
                            .controlGlass(shape)
                            .clip(shape)
                            .clickable { EqStore.setEnabled(!enabled) }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).offset(y = 1.dp)) {
                            Text(stringResource(R.string.sound_eq_use), style = com.auvalys.music.ui.settings.rowTitleStyle(), color = Au.colors.text)
                            Text(status, style = com.auvalys.music.ui.settings.rowSubStyle(), color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(y = (-2.2).dp))
                        }
                        com.auvalys.music.ui.components.AuSwitch(checked = enabled, onCheckedChange = { EqStore.setEnabled(it) })
                    }
                }

                // 2. Frequency response: a 200 dp card, the graph 4 dp inside it
                item {
                    Spacer(Modifier.height(16.4.dp))
                    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)).background(Au.colors.surface)) {
                        val showProfile = enabled && activeProfile != null
                        EqGraph(
                            bands = if (showProfile) activeProfile!!.bands else EqMath.sliderBands(gains),
                            sliderMode = !showProfile,
                            active = enabled,
                            modifier = Modifier.padding(4.dp),
                        )
                    }
                }

                // 3. Presets: 32 dp stadium chips, 12 dp from the edge, 8 dp apart
                item {
                    SectionTitle(R.string.sound_eq_presets, top = 26.5.dp, bottom = 15.3.dp)
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(BUILT_IN_PRESETS) { p ->
                            PresetChip(stringResource(p.label), selected = sliderActive && sameGains(p.gains.toList(), gains)) {
                                EqStore.applyPreset(p.gains.toList())
                            }
                        }
                        items(data.userPresets, key = { "user:" + it.name }) { p ->
                            PresetChip(p.name, selected = sliderActive && sameGains(p.gains, gains)) { EqStore.applyPreset(p.gains) }
                        }
                    }
                    if (sliderActive && userMatch != null) {
                        TextButton(onClick = { deletePreset = userMatch }, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) {
                            Icon(EqIcons.Delete, null, tint = Danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.sound_eq_delete_preset), color = Danger, style = Au.type.body)
                        }
                    }
                }

                // 4. Tone: 48 dp rows, label 86 dp, the value right-aligned in 82.5 dp
                item {
                    SectionTitle(R.string.sound_eq_tone, top = 26.6.dp, bottom = 6.4.dp)
                    ToneGroup.entries.forEach { group ->
                        val v = EqMath.toneValue(gains, group)
                        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(group.label), style = Au.type.itemSmall, color = Au.colors.text, maxLines = 1, modifier = Modifier.width(86.dp))
                            com.auvalys.music.ui.components.AuSlider(
                                value = v.toFloat().coerceIn(-12f, 12f),
                                onValueChange = { nv -> EqStore.setSliderGains(EqMath.setTone(gains, group, nv.toDouble())) },
                                valueRange = -12f..12f,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                stringResource(R.string.sound_eq_db, toneDb(v)),
                                style = Au.type.small.copy(fontSize = 13.sp),
                                color = Au.colors.muted,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                modifier = Modifier.width(82.5.dp),
                            )
                        }
                    }
                    if (sliderActive) {
                        val preamp = remember(gains) { EqMath.autoPreamp(EqMath.sliderBands(gains)) }
                        if (preamp <= -0.5) {
                            Text(
                                stringResource(R.string.sound_eq_preamp_note, fmt1(-preamp)),
                                style = Au.type.small,
                                color = Au.colors.muted,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                // 5. Fine tune by frequency
                item {
                    Column {
                        Spacer(Modifier.height(12.4.dp))
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).padding(start = 24.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.sound_eq_fine), style = Au.type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = Au.colors.muted, modifier = Modifier.weight(1f))
                            TextButton(onClick = { fineOpen = !fineOpen }) {
                                Text(stringResource(if (fineOpen) R.string.sound_eq_hide else R.string.sound_eq_show), style = Au.type.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = Au.colors.text)
                            }
                        }
                        if (fineOpen) {
                            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 14.dp)) {
                                SLIDER_FREQS.indices.forEach { i ->
                                    BandSlider(
                                        label = SLIDER_LABELS[i],
                                        freqHz = SLIDER_FREQS[i],
                                        value = gains[i],
                                        onChange = { v -> EqStore.setSliderGains(EqStore.data.value.sliderGains.let { g -> List(SLIDER_FREQS.size) { k -> if (k == i) v else g.getOrElse(k) { 0.0 } } }) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                // 6. Reset / Save as preset
                item {
                    Spacer(Modifier.height(11.8.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { EqStore.applyPreset(BUILT_IN_PRESETS.first().gains.toList()) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.sound_eq_reset), style = Au.type.button, color = Au.colors.text)
                        }
                        Box(
                            Modifier.weight(2f).height(48.dp).clip(RoundedCornerShape(50)).background(Au.colors.accent).clickable { saveDialog = true },
                            contentAlignment = Alignment.Center,
                        ) { Text(stringResource(R.string.sound_eq_save_preset), style = Au.type.button, color = Au.colors.onAccent) }
                    }
                }

                // 7. Headphone and file profiles
                item { SectionTitle(R.string.sound_eq_profiles, top = 30.7.dp, bottom = 9.8.dp) }
                if (data.profiles.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.sound_eq_profiles_empty),
                            style = Au.type.small,
                            color = Au.colors.muted,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                } else {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Au.colors.surface)) {
                            data.profiles.forEach { p ->
                                val isActive = enabled && activeProfile?.id == p.id
                                Row(
                                    Modifier.fillMaxWidth().clickable { EqStore.activateProfile(p.id) }.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = isActive, onClick = { EqStore.activateProfile(p.id) }, colors = RadioButtonDefaults.colors(selectedColor = Au.colors.accent))
                                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                        Text(
                                            p.name,
                                            style = Au.type.body.copy(fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal),
                                            color = Au.colors.text,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(pluralStringResource(R.plurals.sound_eq_bands, p.bands.size, p.bands.size), style = Au.type.small, color = Au.colors.muted)
                                    }
                                    IconButton(onClick = { deleteProfile = p }) { Icon(EqIcons.Delete, stringResource(R.string.sound_eq_delete), tint = Danger, modifier = Modifier.size(20.dp)) }
                                }
                            }
                        }
                    }
                }
            }

            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = scope.bottomPadding.calculateBottomPadding()).navigationBarsPadding())
        }
    }

    if (saveDialog) {
        var name by remember { mutableStateOf("") }
        val saved = stringResource(R.string.sound_eq_preset_saved)
        com.auvalys.music.ui.settings.AuAlert(
            stringResource(R.string.sound_eq_save_preset),
            null,
            listOf(
                com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.sound_eq_cancel), cancel = true) {},
                com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.sound_eq_ok), main = true, enabled = name.isNotBlank()) {
                    EqStore.saveUserPreset(name)
                    ui.launch { snackbar.showSnackbar(saved) }
                },
            ),
            onDismiss = { saveDialog = false },
        ) {
            com.auvalys.music.ui.settings.AuTextField(name, { if (it.length <= 24) name = it }, hint = stringResource(R.string.sound_eq_preset_name))
        }
    }

    deletePreset?.let { p ->
        ConfirmDelete(stringResource(R.string.sound_eq_delete_preset_confirm, p.name), onDismiss = { deletePreset = null }) {
            EqStore.deleteUserPreset(p.name)
            deletePreset = null
        }
    }
    deleteProfile?.let { p ->
        ConfirmDelete(stringResource(R.string.sound_eq_delete_profile_confirm, p.name), onDismiss = { deleteProfile = null }) {
            EqStore.deleteProfile(p.id)
            deleteProfile = null
        }
    }
}

/** Reads a ParametricEQ text file and stores it as a profile (not activated). Returns the message to show. */
private suspend fun importProfile(context: Context, uri: Uri): String =
    try {
        val (fileName, text) =
            withContext(Dispatchers.IO) {
                val name =
                    runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull()
                val bytes =
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            buf.write(chunk, 0, n)
                            if (buf.size() > MAX_IMPORT_BYTES) throw java.io.IOException("too large")
                        }
                        buf.toByteArray()
                    } ?: throw java.io.IOException("no stream")
                name to String(bytes, Charsets.UTF_8)
            }
        val parsed = withContext(Dispatchers.Default) { ParametricEq.parse(text) }
        val profileName = ParametricEq.nameFromFile(fileName)
        EqStore.addProfile(profileName, parsed.preampDb, parsed.bands, "file", parsed.meta)
        context.getString(R.string.sound_eq_imported, profileName)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ParametricEq.ParseException) {
        context.getString(R.string.sound_eq_import_failed, problemText(context, e))
    } catch (e: Exception) {
        context.getString(R.string.sound_eq_import_failed, context.getString(R.string.sound_eq_err_read))
    }

private fun problemText(context: Context, e: ParametricEq.ParseException): String =
    when (e.problem) {
        ParametricEq.Problem.NO_FILTERS -> context.getString(R.string.sound_eq_err_no_filters)
        ParametricEq.Problem.TOO_MANY_FILTERS -> context.getString(R.string.sound_eq_err_too_many)
        ParametricEq.Problem.PREAMP -> context.getString(R.string.sound_eq_err_preamp)
        ParametricEq.Problem.FREQUENCY -> context.getString(R.string.sound_eq_err_frequency, e.index)
        ParametricEq.Problem.GAIN -> context.getString(R.string.sound_eq_err_gain, e.index)
        ParametricEq.Problem.Q -> context.getString(R.string.sound_eq_err_q, e.index)
        ParametricEq.Problem.LINE -> context.getString(R.string.sound_eq_err_line, e.index)
        ParametricEq.Problem.TYPE -> context.getString(R.string.sound_eq_err_type, e.text)
    }

/** One vertical band slider: +-12 dB in 0.5 dB steps, a haptic tick when passing 0. */
@Composable
private fun BandSlider(label: String, freqHz: Double, value: Double, onChange: (Double) -> Unit, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val accent = Au.colors.accent
    val track = Au.colors.line
    val zeroMark = Au.colors.muted.copy(alpha = 0.6f)
    val thumb = Au.colors.text
    val hzText = stringResource(R.string.sound_eq_band_hz, if (freqHz % 1.0 == 0.0) freqHz.toInt().toString() else freqHz.toString())
    val dbText = stringResource(R.string.sound_eq_db, signedDb(value))
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(signedDb(value), style = Au.type.label, color = if (abs(value) > 0.01) Au.colors.text else Au.colors.faint, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(168.dp)
                .semantics {
                    contentDescription = hzText
                    stateDescription = dbText
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), -12f..12f, steps = 47)
                    setProgress { target ->
                        change(EqMath.snap(target.toDouble().coerceIn(-SLIDER_MAX_DB, SLIDER_MAX_DB)))
                        true
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var last = current
                        fun setFrom(y: Float) {
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val v = EqMath.snap((SLIDER_MAX_DB - (y / h) * 2 * SLIDER_MAX_DB).coerceIn(-SLIDER_MAX_DB, SLIDER_MAX_DB))
                            if (v != last) {
                                val crossed = (last < 0 && v >= 0) || (last > 0 && v <= 0)
                                if (crossed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                last = v
                                change(v)
                            }
                        }
                        setFrom(down.position.y)
                        while (true) {
                            val event = awaitPointerEvent()
                            val c = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            setFrom(c.position.y)
                            c.consume()
                        }
                    }
                }
                .drawBehind {
                    val cx = size.width / 2f
                    val w = 4.dp.toPx()
                    val pad = 9.dp.toPx()
                    val top = pad
                    val bottom = size.height - pad
                    fun yOf(db: Double) = (top + (SLIDER_MAX_DB - db) / (2 * SLIDER_MAX_DB) * (bottom - top)).toFloat()
                    drawLine(track, Offset(cx, top), Offset(cx, bottom), strokeWidth = w, cap = StrokeCap.Round)
                    val y0 = yOf(0.0)
                    drawLine(zeroMark, Offset(cx - 7.dp.toPx(), y0), Offset(cx + 7.dp.toPx(), y0), strokeWidth = 1.5.dp.toPx())
                    val yv = yOf(current)
                    if (abs(yv - y0) > 0.5f) drawLine(accent, Offset(cx, y0), Offset(cx, yv), strokeWidth = w, cap = StrokeCap.Round)
                    drawCircle(thumb, radius = 7.dp.toPx(), center = Offset(cx, yv))
                    drawCircle(accent, radius = 3.dp.toPx(), center = Offset(cx, yv))
                },
        )
        Spacer(Modifier.height(6.dp))
        Text(label, style = Au.type.label, color = Au.colors.muted, maxLines = 1)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(18.dp)).background(Au.colors.surface)) { content() }
}

/** A section title of the old page: 14/20 SemiBold, grey, 24 dp from the edge. */
@Composable
private fun SectionTitle(title: Int, top: androidx.compose.ui.unit.Dp, bottom: androidx.compose.ui.unit.Dp) {
    Text(
        stringResource(title),
        style = Au.type.small.copy(fontWeight = FontWeight.SemiBold),
        color = Au.colors.muted,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = top, bottom = bottom),
    )
}

/** A preset chip of the old page: a 32 dp stadium, 13 sp Medium grey on surface 2, 16 dp inside. */
@Composable
private fun PresetChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) Au.colors.accent else Au.colors.surfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.small.copy(fontSize = 13.sp, letterSpacing = 0.1.sp), color = if (selected) Au.colors.onAccent else Au.colors.muted, maxLines = 1)
    }
}

@Composable
private fun PillButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(Au.colors.surfaceHigh).clickable(onClick = onClick).padding(vertical = 13.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.item, color = Au.colors.text, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ConfirmDelete(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    // an iOS alert: the question as its title, "Batal" and a red "Hapus"
    com.auvalys.music.ui.settings.AuAlert(
        text,
        null,
        listOf(
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.sound_eq_cancel), cancel = true) {},
            com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.sound_eq_delete), main = true, destructive = true, closes = false, onClick = onConfirm),
        ),
        onDismiss,
    )
}

// ---------------------------------------------------------------------------------------------------------------
// AutoEQ wizard

private enum class IndexPhase { NEEDS_DOWNLOAD, LOADING, DOWNLOADING, READY, FAILED }

/** The wizard's state; kept on the back-stack entry so a running download survives recomposition. */
private class AutoEqState(private val app: Context, private val repo: AutoEqRepository, private val cs: CoroutineScope) {
    var phase by mutableStateOf(IndexPhase.NEEDS_DOWNLOAD)
    var index by mutableStateOf<AutoEqIndex?>(null)
    val downloaded = MutableStateFlow(0L)
    var query by mutableStateOf("")
    var results by mutableStateOf<List<AutoEqModel>>(emptyList())
    var model by mutableStateOf<AutoEqModel?>(null)
    val selected = mutableStateListOf<String>()
    var saving by mutableStateOf(false)
    val lastBytes: Long? get() = repo.lastDownloadBytes

    init {
        if (repo.hasCache) {
            phase = IndexPhase.LOADING
            cs.launch {
                val cached = runCatching { repo.cachedIndex() }.getOrNull()
                if (cached != null && cached.size > 0) {
                    index = cached
                    phase = IndexPhase.READY
                    // older than 24 h: refresh quietly on an unmetered network; the stale copy stays when it fails
                    if (!repo.cacheFresh && !metered()) {
                        runCatching { repo.download { } }.getOrNull()?.let { if (it.size > 0) index = it }
                    }
                } else {
                    phase = IndexPhase.NEEDS_DOWNLOAD
                }
            }
        }
    }

    private fun metered(): Boolean =
        runCatching { (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered }.getOrDefault(true)

    fun download(onFailed: () -> Unit) {
        if (phase == IndexPhase.DOWNLOADING) return
        phase = IndexPhase.DOWNLOADING
        downloaded.value = 0L
        cs.launch {
            try {
                val fresh = repo.download { n -> downloaded.value = n }
                index = fresh
                phase = IndexPhase.READY
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val stale = runCatching { repo.cachedIndex() }.getOrNull()
                if (stale != null && stale.size > 0) {
                    index = stale
                    phase = IndexPhase.READY
                } else {
                    phase = IndexPhase.FAILED
                }
                onFailed()
            }
        }
    }

    fun open(m: AutoEqModel) {
        selected.clear()
        model = m
    }

    fun toggle(path: String) {
        if (path in selected) selected.remove(path) else selected.add(path)
    }

    /** Downloads every selected file and saves it as a profile (not activated; saving again overwrites). */
    fun save(onResult: (saved: Int) -> Unit) {
        val m = model ?: return
        val chosen = m.entries.filter { it.path in selected }
        if (chosen.isEmpty() || saving) return
        saving = true
        cs.launch {
            var ok = 0
            for (e in chosen) {
                try {
                    val text = repo.file(e)
                    val parsed = withContext(Dispatchers.Default) { ParametricEq.parse(text) }
                    val meta = LinkedHashMap(parsed.meta).apply {
                        put("source", e.source)
                        e.rig?.let { put("rig", it) }
                        put("path", e.path)
                    }
                    EqStore.addProfile("${e.name} (${e.source})", parsed.preampDb, parsed.bands, "autoeq", meta)
                    ok++
                } catch (ex: CancellationException) {
                    throw ex
                } catch (_: Exception) {
                }
            }
            saving = false
            onResult(ok)
        }
    }
}

/** The AutoEQ wizard: 1. select model, 2. select profiles. */
@Composable
fun AutoEqScreen(scope: ScreenScope) {
    val context = LocalContext.current
    val app = context.applicationContext
    val state = scope.entry.keep("autoeq_state") { cs -> AutoEqState(app, AutoEqRepository(app, scope.graph.http), cs) }
    val snackbar = remember { SnackbarHostState() }
    val ui = rememberCoroutineScope()
    val model = state.model

    val goBack = {
        if (state.model != null) {
            state.model = null
            state.selected.clear()
        } else {
            scope.back()
        }
    }
    BackHandler(enabled = model != null) { goBack() }

    val index = state.index
    LaunchedEffect(state.query, index) {
        if (index == null) return@LaunchedEffect
        if (state.query.isNotEmpty()) delay(300)
        val q = state.query
        state.results = withContext(Dispatchers.Default) { index.search(q) }
    }

    val dbFailed = stringResource(R.string.sound_eq_autoeq_err_db)
    val allFailed = stringResource(R.string.sound_eq_autoeq_err_all)

    // As on the old page: the 64 dp bar with the step as its title and a 1 dp line under it; before the database is
    // there, one white 40 dp pill "Unduh database AutoEQ (17 MB)" centred between the line and the navigation bar.
    val needsDownload = model == null && (state.phase == IndexPhase.NEEDS_DOWNLOAD || state.phase == IndexPhase.FAILED)
    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
      Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = goBack) { Icon(AuIcons.Back, null, tint = Au.colors.text) }
            Text(
                stringResource(if (model == null) R.string.sound_eq_autoeq_step1 else R.string.sound_eq_autoeq_step2),
                style = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
                color = Au.colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Au.colors.text.copy(alpha = 0.10f)))
        if (needsDownload) {
            Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Au.colors.accent)
                            .clickable { state.download { ui.launch { snackbar.showSnackbar(dbFailed) } } }
                            .padding(start = 22.dp, end = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(AuIcons.Download, null, tint = Au.colors.onAccent, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sound_eq_autoeq_download), style = Au.type.button, color = Au.colors.onAccent, maxLines = 1)
                    }
                    if (state.phase == IndexPhase.FAILED) {
                        Spacer(Modifier.height(12.dp))
                        Text(dbFailed, style = Au.type.small, color = Danger, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                    }
                }
            }
        } else LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 96.dp),
        ) {
            if (model != null) {
                item { Text(model.baseName, style = Au.type.body, color = Au.colors.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            }

            if (model == null) {
                when (state.phase) {
                    IndexPhase.NEEDS_DOWNLOAD, IndexPhase.FAILED -> Unit
                    IndexPhase.LOADING, IndexPhase.DOWNLOADING ->
                        item {
                            val bytes by state.downloaded.collectAsState()
                            Card {
                                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(color = Au.colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Text(
                                        if (state.phase == IndexPhase.DOWNLOADING) {
                                            stringResource(R.string.sound_eq_autoeq_downloading, megabytes(bytes))
                                        } else {
                                            stringResource(R.string.sound_eq_autoeq_loading)
                                        },
                                        style = Au.type.body,
                                        color = Au.colors.text,
                                    )
                                }
                            }
                        }
                    IndexPhase.READY -> {
                        item {
                            SearchBox(state.query, stringResource(R.string.sound_eq_autoeq_search_hint)) { state.query = it }
                            val idx = state.index
                            val bytes = state.lastBytes
                            if (idx != null && bytes != null && bytes > 0) {
                                Text(
                                    stringResource(R.string.sound_eq_autoeq_db_info, idx.size, megabytes(bytes)),
                                    style = Au.type.small,
                                    color = Au.colors.faint,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (state.results.isEmpty() && state.query.isNotBlank()) {
                            item {
                                Text(
                                    stringResource(R.string.sound_eq_autoeq_no_results),
                                    style = Au.type.body,
                                    color = Au.colors.muted,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                )
                            }
                        }
                        items(state.results, key = { "m:" + it.baseName.lowercase() }) { m ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (m.entries.isEmpty()) {
                                        ui.launch { snackbar.showSnackbar(context.getString(R.string.sound_eq_autoeq_err_none, m.baseName)) }
                                    } else {
                                        state.open(m)
                                    }
                                }.padding(horizontal = 20.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(EqIcons.Headphones, null, tint = Au.colors.muted, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(m.baseName, style = Au.type.item, color = Au.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val count = pluralStringResource(R.plurals.sound_eq_autoeq_measurements, m.entries.size, m.entries.size)
                                    Text(
                                        if (m.hasVariants) count + ", " + stringResource(R.string.sound_eq_autoeq_variants) else count,
                                        style = Au.type.small,
                                        color = Au.colors.muted,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                items(model.entries, key = { "e:" + it.path }) { e ->
                    val checked = e.path in state.selected
                    Card {
                        Row(
                            Modifier.fillMaxWidth().clickable { state.toggle(e.path) }.padding(start = 4.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { state.toggle(e.path) },
                                colors = CheckboxDefaults.colors(checkedColor = Au.colors.accent, checkmarkColor = Au.colors.onAccent),
                            )
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(e.name, style = Au.type.item, color = Au.colors.text)
                                if (e.anc || e.velour) {
                                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (e.anc) Tag(stringResource(R.string.sound_eq_autoeq_tag_anc))
                                        if (e.velour) Tag(stringResource(R.string.sound_eq_autoeq_tag_velour))
                                    }
                                }
                                Text(stringResource(R.string.sound_eq_autoeq_measured_by, e.source), style = Au.type.small, color = Au.colors.muted, modifier = Modifier.padding(top = 3.dp))
                                e.rig?.let { Text(stringResource(R.string.sound_eq_autoeq_rig, it), style = Au.type.small, color = Au.colors.muted) }
                            }
                        }
                    }
                }
            }
        }

      }

        // save button (step 2)
        if (model != null) {
            val canSave = state.selected.isNotEmpty() && !state.saving
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = scope.bottomPadding.calculateBottomPadding())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (canSave) Au.colors.accent else Au.colors.surfaceHigh)
                    .clickable(enabled = canSave) {
                        state.save { saved ->
                            if (saved == 0) {
                                ui.launch { snackbar.showSnackbar(allFailed) }
                            } else {
                                Toast.makeText(context, context.resources.getQuantityString(R.plurals.sound_eq_autoeq_saved, saved, saved), Toast.LENGTH_SHORT).show()
                                state.model = null
                                state.selected.clear()
                                scope.back()
                            }
                        }
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (state.saving) R.string.sound_eq_autoeq_saving else R.string.sound_eq_autoeq_save),
                    style = Au.type.item,
                    color = if (canSave) Au.colors.onAccent else Au.colors.faint,
                )
            }
        }

        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).padding(bottom = scope.bottomPadding.calculateBottomPadding() + if (model != null) 72.dp else 0.dp).navigationBarsPadding(),
        )
    }
}

private fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f", bytes / 1_048_576.0)

@Composable
private fun Tag(text: String) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Au.colors.accentSoft).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(text, style = Au.type.label, color = Au.colors.accent)
    }
}

@Composable
private fun SearchBox(value: String, hint: String, onChange: (String) -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Au.colors.surfaceHigh).padding(14.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AuIcons.Search, null, tint = Au.colors.muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = Au.type.body, color = Au.colors.faint, maxLines = 1)
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                textStyle = Au.type.body.copy(color = Au.colors.text),
                cursorBrush = SolidColor(Au.colors.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Icon(AuIcons.Close, null, tint = Au.colors.muted, modifier = Modifier.size(18.dp).clickable { onChange("") })
        }
    }
}
