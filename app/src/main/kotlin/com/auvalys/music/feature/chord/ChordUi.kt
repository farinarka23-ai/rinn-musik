package com.auvalys.music.feature.chord

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import com.auvalys.music.ui.theme.controlGlass
import com.auvalys.music.ui.theme.iconSquash
import com.auvalys.music.ui.theme.pressScale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.auvalys.engine.chord.ChordAnalysis
import com.auvalys.engine.chord.ChordEdits
import com.auvalys.engine.chord.ChordSegment
import com.auvalys.engine.chord.EasyChords
import com.auvalys.engine.chord.Key
import com.auvalys.engine.chord.Music
import com.auvalys.music.R
import com.auvalys.music.feature.lyrics.LyricsBodyModel
import com.auvalys.music.feature.lyrics.LyricsChords
import com.auvalys.music.feature.lyrics.LyricsTicker
import com.auvalys.music.graph
import com.auvalys.music.playback.PlaybackFlags
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.AuSheet
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/**
 * A song's chords as the screens show them: the analysis with the user's edits over it (edits stay on the analysed
 * chords, as heard, so they survive switching versions and new analyses), transposed, then shown as one of three
 * versions ([ChordVersion]): easy shapes with a capo, the song moved to C without a capo, or the analysed chords with
 * the user's capo and simplification. Names as chord sheets write them: roots with sharps, quick chords with a dash.
 */
internal class ChordView(val analysis: ChordAnalysis, val user: ChordUser) {
    /** The analysis with the user's edits over it, as heard. */
    private val heard: List<ChordSegment> = ChordEdits.apply(analysis.segments, user.edits)

    /** The song's key as it sounds (after the transposition). */
    private val songKey: Key? = analysis.key?.transposed(user.transpose)

    /** The best easy version with a capo for these chords and this transposition. */
    val easy: EasyChords.Choice = EasyChords.choose(heard, user.transpose, songKey)

    /** The version shown: the user's pick, else the easy one when it is available. */
    val version: ChordVersion = user.version ?: if (easy.available) ChordVersion.EASY else ChordVersion.ORIGINAL

    /** The capo in use: chosen by the easy version unless the user set one; none in the C version. */
    val capo: Int =
        when (version) {
            ChordVersion.EASY -> if (user.capoManual) user.capo else easy.capo
            ChordVersion.KEY_C -> 0
            ChordVersion.ORIGINAL -> user.capo
        }

    /** Semitones from an analysed chord to the shape played. */
    val shapeShift: Int =
        if (version == ChordVersion.KEY_C) user.transpose + (songKey?.let { EasyChords.toC(it) } ?: 0) else user.transpose - capo

    /**
     * The chords shown. In the easy versions neighbours played with the same shape are one chord (a D then a D7 is one
     * "C" with capo 2, not "C C"; beta 29); the first one's chord stands for both. The original version shows every
     * analysed chord.
     */
    val segments: List<ChordSegment> =
        if (version == ChordVersion.ORIGINAL) {
            heard
        } else {
            val out = ArrayList<ChordSegment>(heard.size)
            for (seg in heard) {
                val last = out.lastOrNull()
                val same =
                    last != null && last.endMs == seg.startMs && last.chord != null && seg.chord != null &&
                        EasyChords.easyShape(last.chord!!.transposed(shapeShift)) == EasyChords.easyShape(seg.chord!!.transposed(shapeShift))
                if (same) out[out.size - 1] = last!!.copy(endMs = seg.endMs) else out += seg
            }
            out
        }

    /** "Kunci dasar": the key as it sounds; in the C version the key played (C or Am). */
    val key: Key? = if (version == ChordVersion.KEY_C) analysis.key?.transposed(shapeShift) else songKey

    fun shown(seg: ChordSegment): Music.Shown? =
        seg.chord?.let { c ->
            val raw = c.transposed(shapeShift)
            val shape =
                when (version) {
                    ChordVersion.ORIGINAL -> if (user.simplify) raw.simplified() else raw
                    else -> EasyChords.easyShape(raw)
                }
            Music.Shown(if (version == ChordVersion.KEY_C) shape else shape.transposed(capo), shape)
        }

    /** The analysed chord a shape picked by the user stands for. */
    fun fromShape(shape: com.auvalys.engine.chord.Chord): com.auvalys.engine.chord.Chord = shape.transposed(-shapeShift)

    /** The key a shape at [ms] is written in. */
    fun shapeKeyAt(ms: Long): Key? = analysis.keyAt(ms)?.transposed(shapeShift)

    /** The chord name as fingered. */
    fun shapeName(seg: ChordSegment): String = shown(seg)?.let { Music.sheetName(it.shape, shapeKeyAt(seg.startMs)) } ?: ""

    /** The shapes used in this version, in the order they first come. */
    val used: List<Pair<String, com.auvalys.engine.chord.Chord>> by lazy {
        val seen = LinkedHashMap<String, com.auvalys.engine.chord.Chord>()
        for (seg in segments) {
            val sh = shown(seg)?.shape ?: continue
            seen.getOrPut(shapeName(seg)) { sh }
        }
        seen.entries.map { it.key to it.value }
    }

    /** [shapeName] of every segment, made once (drawing reads them every frame). */
    val shapeNames: Array<String> = Array(segments.size) { shapeName(segments[it]) }

    /** Names over the lyrics and in the strip: a chord shorter than a beat gets a leading dash ("-G/B"). */
    val labelNames: Array<String> =
        Array(segments.size) { i ->
            val s = segments[i]
            if (s.chord != null && EasyChords.quick(s.endMs - s.startMs, analysis.bpm)) "-" + shapeNames[i] else shapeNames[i]
        }

    /** The chord name as it sounds. */
    fun soundName(seg: ChordSegment): String = shown(seg)?.let { Music.sheetName(it.sounding, songKey) } ?: ""

    /** The segment at [ms] (audio time), or -1. */
    fun indexAt(ms: Long): Int {
        var lo = 0
        var hi = segments.size - 1
        if (hi < 0 || ms < segments[0].startMs) return -1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (segments[mid].startMs <= ms) lo = mid else hi = mid - 1
        }
        return if (ms < segments[lo].endMs) lo else -1
    }

    /** The first segment with a chord after [index]. */
    fun nextChord(index: Int, fromMs: Long): Int {
        var k = if (index >= 0) index + 1 else segments.indexOfFirst { it.startMs > fromMs }.let { if (it < 0) segments.size else it }
        while (k < segments.size && segments[k].chord == null) k++
        return if (k < segments.size) k else -1
    }
}

/**
 * The colour of chord names: the accent (in Netral, where the accent is the ink, the cover tint or the second accent),
 * lightened on dark backgrounds and darkened on light ones until it stands out from the background.
 */
@Composable
internal fun chordColor(ink: Color): Color {
    val c = Au.colors
    val base = if (!c.neutral) c.accent else if (c.coverTint.isSpecified) c.coverTint else c.tertiary
    return remember(base, ink) { legible(base, darkBackground = ink.luminance() > 0.5f) }
}

internal fun legible(color: Color, darkBackground: Boolean): Color {
    var t = 0f
    var x = color.copy(alpha = 1f)
    if (darkBackground) {
        while (x.luminance() < 0.42f && t < 1f) {
            t += 0.08f
            x = lerp(color.copy(alpha = 1f), Color.White, t)
        }
    } else {
        while (x.luminance() > 0.16f && t < 1f) {
            t += 0.08f
            x = lerp(color.copy(alpha = 1f), Color.Black, t)
        }
    }
    return x
}

/** The guitar button in the player's title row while the lyrics show: turns Chord mode on and off. */
@Composable
internal fun ChordToggle(tint: Color) {
    val prefs = LocalContext.current.graph.prefs
    val on by prefs.state(ChordPrefs.Mode)
    val accent = chordColor(tint)
    // on: an accent glass bead grows behind the guitar with a soft overshoot and the guitar takes the accent
    val motion = chordMotion(tint)
    val lit by animateFloatAsState(if (on) 1f else 0f, if (motion) spring(dampingRatio = 0.5f, stiffness = 380f) else snap(), label = "chordOn")
    val interactions = remember { MutableInteractionSource() }
    IconButton(onClick = { prefs.put(ChordPrefs.Mode, !on) }, interactionSource = interactions) {
        Box(
            Modifier
                .size(36.dp)
                .iconSquash(interactions)
                .drawBehind {
                    val k = lit.coerceAtLeast(0f)
                    if (k > 0.01f) {
                        val r = size.minDimension / 2 * k
                        drawCircle(accent.copy(alpha = 0.22f * k.coerceAtMost(1f)), radius = r)
                        drawCircle(accent.copy(alpha = 0.45f * k.coerceAtMost(1f)), radius = r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(ChordIcons.guitar, stringResource(R.string.chord_toggle), tint = lerp(tint, accent, lit.coerceIn(0f, 1f)), modifier = Modifier.size(22.dp))
        }
    }
}

/** Chord mode inside the lyrics view (feature/lyrics calls it through [LyricsChords]). */
internal object ChordHook : LyricsChords {
    override val markSpace: Float = 24f

    @Composable
    override fun on(): Boolean {
        val prefs = LocalContext.current.graph.prefs
        val on by prefs.state(ChordPrefs.Mode)
        return on
    }

    @Composable
    override fun Marks(model: LyricsBodyModel, offsetMs: Long) = ChordLineMarks(model, offsetMs)

    @Composable
    override fun Bar(player: PlayerConnection, item: MediaItem, ink: Color, modifier: Modifier) = ChordBar(player, item, ink, modifier)

    @Composable
    override fun Panel(item: MediaItem, ticker: LyricsTicker, ink: Color, modifier: Modifier) = ChordPanel(item, ticker, ink, modifier)
}

/**
 * The chord bar at the top of the lyrics view: the key with capo and transposition (tap: the controls), the progress
 * of the analysis, or why there are no chords yet. While it shows, the song on screen is analysed, the player loads it
 * in full (not with data saver) and the next song of the queue follows when it is already on the phone or cached.
 */
@Composable
internal fun ChordBar(player: PlayerConnection, item: MediaItem, ink: Color, modifier: Modifier) {
    val context = LocalContext.current
    val graph = context.graph
    val song = remember(item.mediaId) { ChordEngine.song(context, item.mediaId) }
    val status by song.status.collectAsState()
    val analysis by song.analysis.collectAsState()
    val user by song.user.collectAsState()
    val color = chordColor(ink)
    var controls by remember { mutableStateOf(false) }
    val view = remember(analysis, user) { analysis?.let { ChordView(it, user) } }

    // the playing position for the quick look, read on the main thread (the player's own thread) twice a second
    LaunchedEffect(item.mediaId) {
        while (isActive) {
            ChordEngine.playingAt = player.positionMs()
            delay(500)
        }
    }
    LaunchedEffect(item.mediaId) {
        PlaybackFlags.wholeSongOnMetered = !ChordEngine.dataSaver(graph)
        ChordEngine.want(context, graph, item.mediaId, player.durationMs) { ChordEngine.playingAt }
        song.status.first { it == ChordStatus.Ready || it == ChordStatus.Failed || it == ChordStatus.NoCache }
        while (isActive) {
            delay(4_000)
            PlaybackFlags.wholeSongOnMetered = !ChordEngine.dataSaver(graph)
            val next = nextItem(player, item.mediaId) ?: continue
            val ns = ChordEngine.song(context, next.mediaId)
            if (ns.analysis.value?.version == ChordAnalysis.VERSION || ns.status.value != ChordStatus.Idle) continue
            ChordEngine.prefetch(context, graph, next.mediaId, next.mediaMetadata.durationMs ?: 0L)
            delay(6_000)
        }
    }
    DisposableEffect(item.mediaId) {
        onDispose {
            ChordEngine.release(item.mediaId)
            PlaybackFlags.wholeSongOnMetered = false
        }
    }

    val text =
        when {
            view != null -> {
                val v = view!!
                // "Versi mudah · Capo 3 · Kunci dasar: Eb"
                val parts = ArrayList<String>()
                parts +=
                    stringResource(
                        when (v.version) {
                            ChordVersion.EASY -> R.string.chord_easy_version
                            ChordVersion.KEY_C -> R.string.chord_keyc_version
                            ChordVersion.ORIGINAL -> R.string.chord_original_version
                        },
                    )
                if (v.capo > 0) parts += stringResource(R.string.chord_capo_value, v.capo)
                v.key?.let { parts += stringResource(R.string.chord_key, Music.sheetKeyName(it)) }
                if (user.transpose != 0) parts += stringResource(R.string.chord_transpose) + " " + signed(user.transpose)
                parts.joinToString(" · ")
            }
            status is ChordStatus.Working -> stringResource(R.string.chord_analysing, ((status as ChordStatus.Working).progress * 100).toInt())
            status is ChordStatus.Waiting -> stringResource(if ((status as ChordStatus.Waiting).saver) R.string.chord_saver else R.string.chord_waiting)
            status == ChordStatus.NoCache -> stringResource(R.string.chord_no_cache)
            status == ChordStatus.Failed -> stringResource(R.string.chord_unavailable)
            else -> stringResource(R.string.chord_analysing, 0)
        }
    // below the status bar when the lyrics reach under it
    Column(
        modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = 8.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // a glass pill (the app's control glass, flat in Datar) that fills with the accent like a liquid while the
        // chords are being found, and springs when pressed
        val working = status as? ChordStatus.Working
        val fill by animateFloatAsState(if (working != null) working.progress else 0f, if (chordMotion(ink)) spring(dampingRatio = 1f, stiffness = 120f) else snap(), label = "fill")
        val interactions = remember { MutableInteractionSource() }
        val pill = RoundedCornerShape(50)
        Row(
            Modifier
                .widthIn(max = 420.dp)
                .pressScale(interactions)
                .controlGlass(pill, Au.colors, Au.look.glass)
                .clip(pill)
                .drawBehind {
                    if (fill > 0.001f) drawRoundRect(color.copy(alpha = 0.28f), size = androidx.compose.ui.geometry.Size(size.width * fill, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                }
                .clickable(interactionSource = interactions, indication = null) { controls = true }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ChordIcons.guitar, null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(text, style = Au.type.chip, color = ink.copy(alpha = 0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        // no easy version for this song: the original chords show, and the app's shared message says why (once per song;
        // not from the quick look at a part of the song, the whole song decides)
        val v = view
        if (v != null && analysis?.version == ChordAnalysis.VERSION && user.version == null && v.version == ChordVersion.ORIGINAL) {
            val note = stringResource(R.string.chord_easy_missing)
            LaunchedEffect(item.mediaId) {
                if (ChordNotes.easyMissing.add(item.mediaId)) com.auvalys.music.ui.components.Toasts.show(note)
            }
        }
        // once: chords are automatic, a long press changes one (the app's shared message)
        val prefs = graph.prefs
        val seen by prefs.state(ChordPrefs.NoteSeen)
        if (!seen && analysis != null) {
            val note = stringResource(R.string.chord_note)
            LaunchedEffect(Unit) {
                prefs.put(ChordPrefs.NoteSeen, true)
                com.auvalys.music.ui.components.Toasts.show(note)
            }
        }
    }
    if (controls) ChordControls(song, view, user) { controls = false }
}

/** Songs whose "no easy version" message was shown in this run. */
internal object ChordNotes {
    val easyMissing: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
}

/**
 * Whether Chord's own motion runs (springs, the pop of the chord being played, the chord change in the panel): it
 * follows the lyrics view's motion switch, so a light performance setting keeps Chord still too (it jumps instead).
 */
@Composable
internal fun chordMotion(ink: Color): Boolean = com.auvalys.music.feature.lyrics.rememberLyricsLook(ink).animations

/** "+2", "-1", "0". */
internal fun signed(v: Int): String = if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0"

/** The next song of the queue in play order, or null. */
private fun nextItem(player: PlayerConnection, currentId: String): MediaItem? {
    val queue = player.queue
    val order = player.playOrder
    val pos = order.indexOf(player.index)
    val next = if (pos >= 0 && pos + 1 < order.size) queue.getOrNull(order[pos + 1]) else queue.getOrNull(player.index + 1)
    return next?.takeIf { it.mediaId != currentId }
}

/**
 * The controls sheet: the version (easy / original), the key, the chords used in this version with their diagrams,
 * transposition, capo, and (original version) simplification for this song. The capo of the easy version is chosen by
 * it until the user changes it here.
 */
@Composable
private fun ChordControls(song: SongChords, view: ChordView?, user: ChordUser, onDismiss: () -> Unit) {
    val context = LocalContext.current
    fun set(u: ChordUser) = ChordEngine.setUser(context, song.songId, u)
    val c = Au.colors
    AuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Text(stringResource(R.string.chord_title), style = Au.type.title, color = c.text)
                Spacer(Modifier.height(10.dp))
                val version = view?.version ?: ChordVersion.EASY
                ChordVersionSwitch(
                    selected = version,
                    onSelect = { v ->
                        // a version starts from its own capo: the easy one chooses again, the original has none
                        set(user.copy(version = v, capoManual = false, capo = 0))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                val note =
                    when {
                        version == ChordVersion.KEY_C -> R.string.chord_keyc_note
                        view != null && !view.easy.available -> R.string.chord_easy_missing
                        else -> 0
                    }
                if (note != 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(note), style = Au.type.small, color = c.muted)
                }
                val key = view?.key
                if (key != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.chord_key, Music.sheetKeyName(key)), style = Au.type.item, color = c.text)
                    if (user.transpose != 0 || view.version == ChordVersion.KEY_C) {
                        view.analysis.key?.let { Text(stringResource(R.string.chord_original_key, Music.sheetKeyName(it)), style = Au.type.small, color = c.muted) }
                    }
                }
            }
            // the chords used in this version, with their diagrams (scrolls sideways)
            if (view != null && view.used.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.chord_used), style = Au.type.caption, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp))
                Spacer(Modifier.height(6.dp))
                UsedChords(view, Modifier.fillMaxWidth())
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(8.dp))
                if (view?.version != ChordVersion.KEY_C) StepRow(stringResource(R.string.chord_transpose), signed(user.transpose), canLower = user.transpose > -11, canRaise = user.transpose < 11, onLower = { set(user.copy(transpose = user.transpose - 1)) }, onRaise = { set(user.copy(transpose = user.transpose + 1)) })
                val capo = view?.capo ?: user.capo
                if (view?.version != ChordVersion.KEY_C) StepRow(
                    stringResource(R.string.chord_capo),
                    capo.toString(),
                    canLower = capo > 0,
                    canRaise = capo < 7,
                    onLower = { set(user.copy(capo = capo - 1, capoManual = true)) },
                    onRaise = { set(user.copy(capo = capo + 1, capoManual = true)) },
                )
                if (view?.version == ChordVersion.ORIGINAL) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { set(user.copy(simplify = !user.simplify)) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.chord_simplify), style = Au.type.item, color = c.text, modifier = Modifier.weight(1f))
                        AuSwitch(checked = user.simplify, onCheckedChange = { set(user.copy(simplify = it)) })
                    }
                }
            }
        }
    }
}

/**
 * The version switch: Mudah | Kunci C | Asli on the app's shared iOS segmented control.
 */
@Composable
internal fun ChordVersionSwitch(selected: ChordVersion, onSelect: (ChordVersion) -> Unit, modifier: Modifier) {
    // the app's shared iOS segmented control (Mudah / Kunci C / Asli)
    val options = listOf(ChordVersion.EASY to R.string.chord_easy, ChordVersion.KEY_C to R.string.chord_keyc, ChordVersion.ORIGINAL to R.string.chord_original)
    com.auvalys.music.ui.components.AuSegmented(options.map { it.first }, selected, { v -> if (v != selected) onSelect(v) }, modifier) { v ->
        stringResource(options.first { it.first == v }.second)
    }
}

/** "Kunci yang dipakai": every shape of the version as a small card with its name and diagram, in a sideways row. */
@Composable
private fun UsedChords(view: ChordView, modifier: Modifier) {
    val c = Au.colors
    val accent = chordColor(c.text)
    androidx.compose.foundation.lazy.LazyRow(
        modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        items(view.used.size) { i ->
            val (name, chord) = view.used[i]
            Column(
                Modifier.controlGlass(RoundedCornerShape(16.dp), c, Au.look.glass).padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(name, style = Au.type.item, color = accent)
                ChordDiagram(chord, c.text, accent, Modifier.size(64.dp, 76.dp))
            }
        }
    }
}

/** A setting with a value between minus and plus buttons. */
@Composable
private fun StepRow(label: String, value: String, canLower: Boolean, canRaise: Boolean, onLower: () -> Unit, onRaise: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Au.type.item, color = Au.colors.text, modifier = Modifier.weight(1f))
        StepButton("−", stringResource(R.string.chord_minus), canLower, onLower)
        Text(value, style = Au.type.item.copy(fontSize = 17.sp), color = Au.colors.text, textAlign = TextAlign.Center, modifier = Modifier.width(48.dp))
        StepButton("+", stringResource(R.string.chord_plus), canRaise, onRaise)
    }
}

@Composable
private fun StepButton(sign: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(c.text.copy(alpha = if (enabled) 0.10f else 0.04f))
            .clickable(enabled = enabled, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(sign, style = Au.type.title, color = c.text.copy(alpha = if (enabled) 1f else 0.35f))
    }
}
