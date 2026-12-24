package com.auvalys.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.delay

/**
 * Pop-up messages (they replace snackbars). [show] gives a short centred panel with a check mark (a warning sign when
 * the text sounds like a failure); [action] gives a bottom banner with a button. Safe to call from any thread.
 */
object Toasts {
    internal class Message(
        val id: Long,
        val text: String,
        val action: String?,
        val onAction: (() -> Unit)?,
        val long: Boolean,
        val closable: Boolean,
        /** Known by the caller: true = a warning sign, false = a check mark, null = read it from the words. */
        val failure: Boolean? = null,
    )

    internal var current by mutableStateOf<Message?>(null)
        private set

    private var counter = 0L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * A short message. [failure] says which glyph it gets; left out, the words decide ([looksLikeFailure]), which only
     * works for the phrases that list knows — a caller that already knows it failed passes true.
     */
    fun show(text: String, failure: Boolean? = null) = post(Message(++counter, text, null, null, false, false, failure))

    /** A banner with a button, shown 4 s ([long] = 10 s) or until closed. */
    fun action(text: String, action: String, long: Boolean = false, closable: Boolean = true, onAction: () -> Unit) =
        post(Message(++counter, text, action, onAction, long, closable))

    fun dismiss() {
        main.post { current = null }
    }

    private fun post(m: Message) {
        main.post { current = m }
    }

    private val failureWords =
        listOf(
            "gagal", "tidak ada koneksi", "tidak ditemukan", "tidak bisa", "error", "galat", "failed", "no connection",
            "not found", "can't", "cannot", "offline",
            // b62: "Terjadi kesalahan…" and the other messages of the account and the social pages drew a check mark
            "kesalahan", "tidak boleh", "tidak valid", "sudah dipakai", "belum tersedia", "terlalu besar",
            "terlalu sering", "sedang penuh", "kedaluwarsa", "hanya bisa", "perlu masuk", "masuk dulu",
            "went wrong", "isn't available", "too large", "too often", "is full", "expired", "already taken",
            "not allowed", "isn't valid", "sign in",
        )

    internal fun looksLikeFailure(text: String): Boolean {
        val t = text.lowercase()
        return failureWords.any { it in t }
    }
}

@Composable
fun ToastHost(bottomInset: androidx.compose.ui.unit.Dp) {
    val m = Toasts.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelTop = maxHeight * 0.40f
        // centred panel without action
        AnimatedVisibility(
            visible = m != null && m.action == null,
            enter = fadeIn(tween(140)) + scaleIn(spring(dampingRatio = if (Au.look.iosMotion) 0.6f else 0.78f, stiffness = 420f), initialScale = 0.85f),
            exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.95f),
            modifier = Modifier.align(Alignment.TopCenter).offset(y = panelTop - 60.dp),
        ) {
            val shown = remember { mutableStateOf(m) }
            if (m != null && m.action == null) shown.value = m
            shown.value?.let { CenterPanel(it) }
        }
        AnimatedVisibility(
            visible = m != null && m.action != null,
            enter = slideInVertically(spring(dampingRatio = if (Au.look.iosMotion) 0.68f else 0.85f, stiffness = 420f)) { it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = bottomInset),
        ) {
            val shown = remember { mutableStateOf(m) }
            if (m != null && m.action != null) shown.value = m
            shown.value?.let { Banner(it) }
        }
    }
    LaunchedEffect(m?.id) {
        val msg = m ?: return@LaunchedEffect
        val ms =
            if (msg.action == null) (1600L + 35L * (msg.text.length - 28).coerceAtLeast(0)).coerceAtMost(3200L)
            else if (msg.long) 10_000L else 4_000L
        delay(ms)
        if (Toasts.current?.id == msg.id) Toasts.dismiss()
    }
}

@Composable
private fun CenterPanel(m: Toasts.Message) {
    val glass = Au.look.glass
    val bg = if (glass) Color(0xFF1C1C1E).copy(alpha = 0.88f) else Au.colors.surfaceHigh
    val ink = if (glass) Color.White else Au.colors.text
    val border = if (glass) Color.White.copy(alpha = 0.14f) else Au.colors.text.copy(alpha = 0.08f)
    val failure = m.failure ?: Toasts.looksLikeFailure(m.text)
    val shape = RoundedCornerShape(22.dp)
    // the glyph pops from 0.6 (spring damping 0.45, iOS 0.32, stiffness 380)
    val pop = remember { Animatable(0.6f) }
    val ios = Au.look.iosMotion
    LaunchedEffect(m.id) { pop.animateTo(1f, spring(dampingRatio = if (ios) 0.32f else 0.45f, stiffness = 380f)) }
    Column(
        Modifier.widthIn(min = 140.dp, max = 240.dp).clip(shape).background(bg).border(if (glass) 0.5.dp else 1.dp, border, shape).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(44.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }, contentAlignment = Alignment.Center) {
            if (failure) {
                Icon(AuIcons.Warning, null, tint = ink, modifier = Modifier.size(44.dp))
            } else {
                DrawnCheck(ink)
            }
        }
        Spacer(Modifier.size(10.dp))
        Text(m.text, style = Au.type.itemSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(20f, androidx.compose.ui.unit.TextUnitType.Sp)), color = ink, textAlign = TextAlign.Center, maxLines = 3)
    }
}

/** A check mark that draws itself in 360 ms after 60 ms (4 dp, round caps and joins, through 16/54, 40/76, 84/26 %). */
@Composable
private fun DrawnCheck(color: Color) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(60)
        progress.animateTo(1f, tween(360))
    }
    Canvas(Modifier.size(44.dp)) {
        val p = Path().apply {
            moveTo(size.width * 0.16f, size.height * 0.54f)
            lineTo(size.width * 0.40f, size.height * 0.76f)
            lineTo(size.width * 0.84f, size.height * 0.26f)
        }
        val measure = PathMeasure().apply { setPath(p, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * progress.value, part, true)
        drawPath(part, color, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun Banner(m: Toasts.Message) {
    val glass = Au.look.glass
    val bg = if (glass) Color(0xFF1C1C1E).copy(alpha = 0.92f) else Au.colors.surfaceHigh
    val ink = if (glass) Color.White else Au.colors.text
    val border = if (glass) Color.White.copy(alpha = 0.14f) else Au.colors.text.copy(alpha = 0.08f)
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(bg).border(if (glass) 0.5.dp else 1.dp, border, shape)
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(m.text, style = Au.type.small.copy(fontSize = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp)), color = ink, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        if (m.action != null) {
            Text(
                m.action,
                style = Au.type.button,
                fontWeight = FontWeight.Bold,
                color = ink,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { Toasts.dismiss(); m.onAction?.invoke() }.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (m.closable) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(50)).clickable { Toasts.dismiss() }, contentAlignment = Alignment.Center) {
                Icon(AuIcons.Close, null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            }
        }
    }
}
