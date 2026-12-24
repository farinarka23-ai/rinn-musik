package com.auvalys.music.feature.island

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Sizes and places of the island on one screen, in pixels (18.4-18.6). */
class IslandGeometry(
    val config: IslandConfig,
    /** Pixels per dp. */
    val density: Float,
    val screenW: Int,
    val screenH: Int,
    val statusBar: Int,
    val landscape: Boolean,
    /** Override of the pill centre for previews and dragging (null = from the settings). */
    centerX: Float? = null,
    topOverride: Float? = null,
) {
    /** A dp scaled by the island size (Small 0.85, Normal 1, Large 1.15). */
    fun sdp(v: Float): Float = v * density * config.size

    fun dp(v: Float): Float = v * density

    val pillW: Float = min(sdp(max(config.pillWidth.coerceIn(80f, 320f), if (config.showsLyricLine) 240f else 0f)), screenW - dp(16f))
    val pillH: Float = sdp(config.pillHeight.coerceIn(24f, 64f))
    val pillRadius: Float = lerp(sdp(8f), pillH / 2f, config.roundness / 100f)

    /** Room around the pill inside its window (2 dp, for the thin shadow rings). */
    val pillMargin: Float = dp(2f)

    /** Attached to the top edge: the concave corners that meet the screen edge (16 dp, at most half the height). */
    val flare: Float = if (config.attached) min(sdp(16f), pillH / 2f) else 0f

    /** Room around the card inside its window, for the glow. */
    val glowMargin: Float = dp(16f)

    val fraction: Float get() = if (landscape && !config.landX.isNaN()) config.landX else config.x
    private val distanceDp: Float get() = if (landscape && !config.landDistance.isNaN()) config.landDistance else config.distance

    val pillLeft: Float =
        run {
            val free = screenW - pillW
            val wanted = centerX?.let { it - pillW / 2f } ?: (free / 2f * (1f + fraction.coerceIn(-1f, 1f)) + dp(config.shift))
            wanted.coerceIn(0f, max(0f, free))
        }

    val pillTop: Float =
        when {
            config.attached -> 0f
            topOverride != null -> topOverride
            else -> (statusBar + dp(distanceDp)).coerceIn(0f, screenH - pillH)
        }

    val pill: RectF = RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)

    // ---- expanded card ----------------------------------------------------------------------------------------
    private val attachPad: Float = if (config.attached) sdp(14f) else 0f
    val cardW: Float = min(sdp(config.cardWidth.coerceIn(240f, 420f)), screenW - dp(16f))
    val coverSide: Float = if (config.layout == CardLayout.CARD) sdp(52f * config.coverSize / 100f) else sdp(48f * config.coverSize / 100f)
    val cardPadX: Float = if (config.layout == CardLayout.CARD) sdp(20f) else sdp(12f)
    val cardPadTop: Float = (if (config.layout == CardLayout.CARD) sdp(16f) else sdp(12f)) + attachPad
    val progressBlock: Float = if (config.layout == CardLayout.CARD && config.showProgress) sdp(28f) else 0f
    val buttonsBlock: Float = if (config.layout == CardLayout.CARD && config.showButtons) sdp(48f) else 0f

    val cardH: Float =
        if (config.layout == CardLayout.ROW) {
            max(sdp(72f), coverSide + sdp(24f)) + attachPad
        } else {
            cardPadTop + coverSide + progressBlock + buttonsBlock + sdp(12f) + (if (progressBlock == 0f && buttonsBlock == 0f) sdp(4f) else 0f)
        }

    val cardRadius: Float =
        min(lerp(sdp(12f), sdp(40f), (if (config.sameRoundness) config.roundness else config.cardRoundness) / 100f), cardH / 2f)

    val card: RectF =
        run {
            val cx = pill.centerX()
            val left = (cx - cardW / 2f).coerceIn(dp(8f), max(dp(8f), screenW - dp(8f) - cardW))
            var top = pillTop
            if (top + cardH > screenH - dp(8f)) top = max(0f, screenH - dp(8f) - cardH)
            RectF(left, top, left + cardW, top + cardH)
        }

    /** Height left for the lyric page in the card (it replaces progress and buttons). */
    val lyricPageSpace: Float = progressBlock + buttonsBlock

    /** The card window: the card and the pill together, plus the glow margin. */
    val cardWindow: RectF =
        RectF(min(card.left, pill.left) - glowMargin, min(card.top, pill.top) - glowMargin, max(card.right, pill.right) + glowMargin, max(card.bottom, pill.bottom) + glowMargin)

    /** The pill window: the pill, its flares when attached, and the 2 dp ring margin (the only part that takes touches). */
    val pillWindow: RectF = RectF(pill.left - pillMargin - flare, pill.top - pillMargin, pill.right + pillMargin + flare, pill.bottom + pillMargin)

    companion object {
        fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)
    }
}

/** Colours taken from a cover (light vibrant, vibrant, dominant, muted, dark). */
class CoverPalette(val dominant: Int, val vibrant: Int?, val lightVibrant: Int?, val muted: Int, val dark: Int) {
    companion object {
        /** A small, fast palette from a bitmap: pixels are grouped by hue and lightness and scored. */
        fun of(bitmap: Bitmap): CoverPalette {
            val small = if (bitmap.width > 48 || bitmap.height > 48) Bitmap.createScaledBitmap(bitmap, 48, 48, true) else bitmap
            val w = small.width
            val h = small.height
            val px = IntArray(w * h)
            small.getPixels(px, 0, w, 0, 0, w, h)
            if (small !== bitmap) small.recycle()
            val counts = IntArray(12 * 4)
            val sums = Array(12 * 4) { FloatArray(3) }
            val hsv = FloatArray(3)
            var darkest = px[0]
            var darkestL = 2f
            for (p in px) {
                if (Color.alpha(p) < 128) continue
                Color.colorToHSV(p, hsv)
                val l = luminance(p)
                if (l < darkestL) {
                    darkestL = l
                    darkest = p
                }
                val bucket = ((hsv[0] / 30f).toInt().coerceIn(0, 11)) * 4 + (hsv[2] * 3.99f).toInt()
                counts[bucket]++
                sums[bucket][0] += Color.red(p).toFloat()
                sums[bucket][1] += Color.green(p).toFloat()
                sums[bucket][2] += Color.blue(p).toFloat()
            }
            fun avg(b: Int): Int = Color.rgb((sums[b][0] / counts[b]).roundToInt(), (sums[b][1] / counts[b]).roundToInt(), (sums[b][2] / counts[b]).roundToInt())
            val total = counts.sum().coerceAtLeast(1)
            val used = counts.indices.filter { counts[it] > total / 60 }
            val dominant = counts.indices.maxByOrNull { counts[it] }?.takeIf { counts[it] > 0 }?.let(::avg) ?: Color.DKGRAY
            fun sat(c: Int): Pair<Float, Float> {
                Color.colorToHSV(c, hsv)
                return hsv[1] to hsv[2]
            }
            val colors = used.map { avg(it) to counts[it] }
            val vibrant = colors.filter { sat(it.first).first > 0.35f && sat(it.first).second in 0.3f..0.9f }.maxByOrNull { sat(it.first).first * it.second }?.first
            val lightVibrant = colors.filter { sat(it.first).first > 0.3f && sat(it.first).second > 0.75f }.maxByOrNull { sat(it.first).first * it.second }?.first
            val muted = colors.filter { sat(it.first).first < 0.4f && sat(it.first).second in 0.25f..0.8f }.maxByOrNull { it.second }?.first ?: dominant
            return CoverPalette(dominant, vibrant, lightVibrant, muted, darkest)
        }

        fun luminance(c: Int): Float {
            fun ch(v: Int): Float {
                val s = v / 255f
                return if (s <= 0.03928f) s / 12.92f else Math.pow(((s + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
            }
            return 0.2126f * ch(Color.red(c)) + 0.7152f * ch(Color.green(c)) + 0.0722f * ch(Color.blue(c))
        }
    }
}

/** The resolved colours of the island for one style and cover (18.9). */
data class IslandColors(
    val top: Int,
    val middle: Int,
    val bottom: Int,
    val text: Int,
    val accent: Int,
    val border: Int,
    /** Border width in dp (0 = none). */
    val borderDp: Float,
    val glow: Int,
    val eq: Int,
    val sheen: Boolean,
    val light: Boolean,
) {
    companion object {
        private const val NO_COVER_ACCENT = 0xFF9DB4FF.toInt()

        /** Liquid glass without a cover: a plain grey-blue scene. */
        const val LIQUID_SCENE = 0xFF59607A.toInt()

        fun blend(a: Int, b: Int, t: Float): Int {
            val f = t.coerceIn(0f, 1f)
            return Color.argb(
                (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * f).roundToInt(),
                (Color.red(a) + (Color.red(b) - Color.red(a)) * f).roundToInt(),
                (Color.green(a) + (Color.green(b) - Color.green(a)) * f).roundToInt(),
                (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).roundToInt(),
            )
        }

        private fun darken(c: Int, by: Float): Int = blend(c, Color.BLACK, by)

        private fun darkenUntil(c: Int, start: Float, maxLum: Float): Int {
            var out = darken(c, start)
            var guard = 0
            while (CoverPalette.luminance(out) > maxLum && guard++ < 30) out = darken(out, 0.08f)
            return out
        }

        private fun withAlpha(c: Int, a: Float) = Color.argb((a * 255).roundToInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

        /** Cover accent: light vibrant, else vibrant, else dominant; lifted toward white when dark. */
        fun coverAccent(p: CoverPalette?): Int {
            if (p == null) return NO_COVER_ACCENT
            val c = p.lightVibrant ?: p.vibrant ?: p.dominant
            return if (CoverPalette.luminance(c) < 0.35f) blend(c, Color.WHITE, 0.45f) else c
        }

        fun resolve(config: IslandConfig, palette: CoverPalette?, appDark: Boolean, appAccent: Int, liquidLight: Boolean? = null): IslandColors {
            var accent = if (config.accentColor != 0) config.accentColor else coverAccent(palette)
            val (top, middle, bottom, text0, light) =
                when (config.style) {
                    IslandStyle.CLASSIC -> Five(Color.BLACK, Color.BLACK, Color.BLACK, Color.WHITE, false)
                    IslandStyle.GLASS -> Five(withAlpha(0xFF383A43.toInt(), 0.9f), withAlpha(0xFF1B1C22.toInt(), 0.85f), withAlpha(0xFF0F1014.toInt(), 0.89f), Color.WHITE, false)
                    IslandStyle.COVER -> {
                        val t = if (palette == null) 0xFF2E3040.toInt() else darkenUntil(palette.muted, 0.38f, 0.22f)
                        val b = if (palette == null) 0xFF15161D.toInt() else darkenUntil(palette.dark, 0.62f, 0.08f)
                        val mid = blend(t, b, 0.5f)
                        val lightMid = CoverPalette.luminance(mid) > 0.45f
                        Five(t, mid, b, if (lightMid) 0xFF111114.toInt() else Color.WHITE, lightMid)
                    }
                    IslandStyle.LIGHT -> Five(Color.WHITE, blend(Color.WHITE, 0xFFF0F1F4.toInt(), 0.5f), 0xFFF0F1F4.toInt(), 0xFF121216.toInt(), true)
                    IslandStyle.LIQUID -> {
                        // the veil is part of the prepared glass picture; these colours are only seen until it is ready
                        // (a plain grey-blue scene under the veil, never a flat grey box)
                        val l = liquidLight ?: !appDark
                        val veil = if (l) 0xFFFFFFFF.toInt() else 0xFF14121A.toInt()
                        val scene = LIQUID_SCENE
                        Five(blend(scene, veil, if (l) 0.30f else 0.34f), blend(scene, veil, if (l) 0.40f else 0.46f), blend(scene, veil, if (l) 0.48f else 0.58f), if (l) 0xFF16151A.toInt() else Color.WHITE, l)
                    }
                    IslandStyle.CUSTOM -> {
                        val mid = blend(config.customTop, config.customBottom, 0.5f)
                        val l = CoverPalette.luminance(mid) > 0.45f
                        Five(config.customTop, mid, config.customBottom, if (l) 0xFF111114.toInt() else Color.WHITE, l)
                    }
                }
            if (config.style == IslandStyle.LIGHT && config.accentColor == 0 && CoverPalette.luminance(accent) > 0.45f) accent = darken(accent, 0.45f)
            val text = if (config.textColor != 0) config.textColor else text0
            val autoBorderDp =
                when (config.style) {
                    IslandStyle.GLASS -> 0.8f
                    IslandStyle.LIQUID -> 0.9f
                    else -> 0.6f
                }
            val borderDp = when {
                config.borderWidth < 0f -> autoBorderDp
                else -> config.borderWidth
            }
            val autoBorder =
                when (config.style) {
                    IslandStyle.LIGHT -> withAlpha(Color.BLACK, 0.08f)
                    IslandStyle.CLASSIC -> withAlpha(Color.WHITE, 0.09f)
                    else -> withAlpha(if (light) Color.BLACK else Color.WHITE, if (light) 0.1f else 0.14f)
                }
            val border = if (config.borderColor != 0) config.borderColor else autoBorder
            val glow =
                when {
                    config.accentColor != 0 -> config.accentColor
                    config.style == IslandStyle.LIQUID || config.glowTint == GlowColor.COVER -> if (palette == null) withAlpha(Color.WHITE, 0.35f) else coverAccent(palette)
                    config.glowTint == GlowColor.ACCENT -> appAccent
                    else -> Color.WHITE
                }
            val eq = if (config.style == IslandStyle.LIQUID) text else if (config.eqTint == EqColor.WHITE) (if (light) text else Color.WHITE) else accent
            return IslandColors(top, middle, bottom, text, accent, border, borderDp, glow, eq, config.style != IslandStyle.LIGHT, light)
        }

        fun lerp(a: IslandColors, b: IslandColors, t: Float): IslandColors =
            if (t >= 1f) {
                b
            } else {
                IslandColors(
                    blend(a.top, b.top, t), blend(a.middle, b.middle, t), blend(a.bottom, b.bottom, t), blend(a.text, b.text, t),
                    blend(a.accent, b.accent, t), blend(a.border, b.border, t), a.borderDp + (b.borderDp - a.borderDp) * t,
                    blend(a.glow, b.glow, t), blend(a.eq, b.eq, t), b.sheen, b.light,
                )
            }
    }
}

private data class Five(val a: Int, val b: Int, val c: Int, val d: Int, val e: Boolean)
