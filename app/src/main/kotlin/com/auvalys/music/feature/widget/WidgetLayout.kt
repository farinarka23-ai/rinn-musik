package com.auvalys.music.feature.widget

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import com.auvalys.music.R
import kotlin.math.max
import kotlin.math.min

/** The five shapes of the adaptive widget (Android 12+); on Android 8-11 only ROW, BESIDE and STACK are used. */
enum class Form(val layout: Int) {
    MICRO(R.layout.widget_micro),
    ROW(R.layout.widget_row),
    BESIDE(R.layout.widget_beside),
    STACK(R.layout.widget_stack),
    HERO(R.layout.widget_hero),
}

/** Where the streak badge goes. */
enum class BadgeSlot { NONE, TITLE, ARTIST, LINE }

/** Everything the view builder needs to know about the arrangement, in dp and sp. */
data class Plan(
    val form: Form,
    val legacy: Boolean,
    val paddingDp: Float,
    /** 0 = no cover. */
    val coverDp: Float,
    val buttonDp: Float,
    val showButtons: Boolean,
    val showLike: Boolean,
    val showPrevNext: Boolean,
    val showProgress: Boolean,
    val showTime: Boolean,
    val titleSp: Float,
    val artistSp: Float,
    val timeSp: Float,
    val badge: BadgeSlot,
)

/**
 * Picks the form and the sizes for a widget of [wDp] x [hDp] (FEATURES.md 24.3). [fontScale] is the phone's text
 * scale, used when measuring whether texts and the streak badge fit.
 *
 * The progress line is one row: elapsed time, the thin bar, total time (as on the old widget). In the Row form it runs
 * under the cover, texts and buttons; in the column forms it is the last line.
 */
object WidgetPlanner {
    private const val MIN_TEXT = 64f
    private const val TOUCH = 32f
    private const val TOUCH_LAST = 28f
    private const val TIME_SP = 10.5f

    fun plan(
        wDp: Float,
        hDp: Float,
        o: WidgetOptions,
        title: String,
        artist: String,
        badgeText: String?,
        idle: Boolean,
        fontScale: Float,
        sdk: Int = Build.VERSION.SDK_INT,
    ): Plan = if (sdk >= 31) adaptive(wDp, hDp, o, title, artist, badgeText, idle, fontScale) else legacy(wDp, hDp, o, title, artist, badgeText, idle, fontScale)

    private fun adaptive(w: Float, h: Float, o: WidgetOptions, title: String, artist: String, badgeText: String?, idle: Boolean, fs: Float): Plan {
        val p = (0.09f * min(w, h)).coerceIn(5f, 14f)
        val cw = max(1f, w - 2 * p)
        val ch = max(1f, h - 2 * p)
        val ratio = cw / ch
        val ts = o.textSize.scale
        val prevNextWanted = o.showPrevNext && !idle
        val likeWanted = o.showLike && !idle

        if ((ratio < 1.65f && ch < 78f) || cw < 56f) {
            val cover = if (o.showCover) min(cw, ch) else 0f
            val disc = if (cover > 0f) max(26f, cover * 0.46f) else min(cw, ch) * 0.78f
            val badgeFits = badgeText != null && o.showStreak && cw - max(cover, disc) >= 36f
            return Plan(Form.MICRO, false, p, cover, disc, !idle, false, false, false, false, 0f, 0f, 0f, if (badgeFits) BadgeSlot.LINE else BadgeSlot.NONE)
        }

        if (ratio >= 1.65f) {
            // one row: cover | texts | buttons, the progress line under it; falls back to "beside" when the buttons do
            // not fit and there is height
            val titleSp = 15f * ts
            val artistSp = 12.5f * ts
            val progress = o.showProgress && !idle && h >= 78f
            val rowH = ch - (if (progress) progressH(o, ts, fs) + 8f else 0f)
            val rowCover = if (o.showCover) max(0f, min(rowH, 0.42f * cw)) else 0f
            val area = cw - rowCover - (if (rowCover > 0f) 10f else 0f) - MIN_TEXT - 6f
            val wanted = (if (likeWanted) 1 else 0) + (if (prevNextWanted) 2 else 0) + 1
            val allFit = idle || area / wanted >= TOUCH
            if (!allFit && ch >= 64f) return beside(w, h, p, cw, ch, o, title, artist, badgeText, idle, fs)
            val (like, pn, btn) = buttons(area, likeWanted, prevNextWanted, maxSize = min(44f, max(TOUCH_LAST, rowH)))
            val textW = cw - rowCover - (if (rowCover > 0f) 10f else 0f) - 6f - (if (idle) 0f else btn * count(like, pn))
            val textH = lineH(titleSp, fs) + 3f + lineH(artistSp, fs)
            val badge = badgeSlot(o, badgeText, title, artist, textW, titleSp, artistSp, fs, spareHeight = max(rowCover, rowH) - textH)
            return Plan(Form.ROW, false, p, rowCover, btn, !idle, like, pn, progress, progress && o.showTime, titleSp, artistSp, TIME_SP * ts, badge)
        }

        // column: a big cover on top when there is room for it (hero), else a cover beside the texts (stack)
        val heroTitle = 16f * ts
        val heroArtist = 13f * ts
        val heroProgress = o.showProgress && !idle && h >= 100f
        val (heroLike, heroPn, heroBtn) = buttons(cw, likeWanted, prevNextWanted, maxSize = 44f)
        val heroText = lineH(heroTitle, fs) + 3f + lineH(heroArtist, fs)
        val free = ch - 10f - heroText - (if (heroProgress) progressH(o, ts, fs) + 6f else 0f) - (if (idle) 0f else heroBtn + 6f)
        if (o.showCover && free >= 64f && free >= 0.55f * cw) {
            val cover = min(cw, free)
            val spare = free - cover
            val badge = badgeSlot(o, badgeText, title, artist, cw, heroTitle, heroArtist, fs, spareHeight = spare)
            return Plan(Form.HERO, false, p, cover, heroBtn, !idle, heroLike, heroPn, heroProgress, heroProgress && o.showTime, heroTitle, heroArtist, TIME_SP * ts, badge)
        }
        return stack(w, h, p, cw, ch, o, title, artist, badgeText, idle, fs)
    }

    private fun beside(w: Float, h: Float, p: Float, cw: Float, ch: Float, o: WidgetOptions, title: String, artist: String, badgeText: String?, idle: Boolean, fs: Float): Plan {
        val ts = o.textSize.scale
        val titleSp = 15f * ts
        val artistSp = 12.5f * ts
        val cover = if (o.showCover) min(ch, 0.45f * cw) else 0f
        val colW = cw - cover - (if (cover > 0f) 12f else 0f)
        var progress = o.showProgress && !idle && h >= 78f
        val textH = lineH(titleSp, fs) + 3f + lineH(artistSp, fs)
        var budget = ch - textH - (if (progress) progressH(o, ts, fs) + 6f else 0f) - 4f
        if (!idle && budget < TOUCH_LAST && progress) {
            progress = false
            budget = ch - textH - 4f
        }
        val (like, pn, btn) = buttons(colW, o.showLike && !idle, o.showPrevNext && !idle, maxSize = max(TOUCH_LAST, min(40f, budget)))
        val spare = budget - (if (idle) 0f else btn)
        val badge = badgeSlot(o, badgeText, title, artist, colW, titleSp, artistSp, fs, spareHeight = spare)
        return Plan(Form.BESIDE, false, p, cover, btn, !idle, like, pn, progress, progress && o.showTime, titleSp, artistSp, TIME_SP * ts, badge)
    }

    /**
     * Squarish: the cover beside the texts on top (as large as the room above the buttons allows, like the old 2x2
     * widget), the buttons spread over the width, the progress line at the bottom.
     */
    private fun stack(w: Float, h: Float, p: Float, cw: Float, ch: Float, o: WidgetOptions, title: String, artist: String, badgeText: String?, idle: Boolean, fs: Float): Plan {
        val ts = o.textSize.scale
        val titleSp = 14f * ts
        val artistSp = 12f * ts
        val textH = lineH(titleSp, fs) + 3f + lineH(artistSp, fs)
        var progress = o.showProgress && !idle && h >= 100f
        var (like, pn, btn) = buttons(cw, o.showLike && !idle, o.showPrevNext && !idle, maxSize = 42f)
        fun top() = ch - (if (progress) progressH(o, ts, fs) + 6f else 0f) - (if (idle) 0f else btn + 6f)
        if (!idle && progress && top() < textH) progress = false
        if (!idle && top() < textH) btn = max(TOUCH_LAST, btn - (textH - top()))
        val room = top()
        val coverWanted = min(0.45f * cw, 76f)
        val cover = if (o.showCover) min(coverWanted, max(room, min(30f, coverWanted))) else 0f
        val textW = cw - cover - (if (cover > 0f) 10f else 0f)
        val badge = badgeSlot(o, badgeText, title, artist, textW, titleSp, artistSp, fs, spareHeight = max(cover, room) - textH)
        return Plan(Form.STACK, false, p, cover, btn, !idle, like, pn, progress, progress && o.showTime, titleSp, artistSp, TIME_SP * ts, badge)
    }

    /** Android 8-11: three fixed layouts (square under 180 dp wide, strip under 100 dp tall, otherwise wide). */
    private fun legacy(w: Float, h: Float, o: WidgetOptions, title: String, artist: String, badgeText: String?, idle: Boolean, fs: Float): Plan {
        val d = o.textSize.legacySp
        val p = (0.09f * min(w, h)).coerceIn(5f, 14f)
        return when {
            w < 180f -> {
                val cw = w - 2 * p
                val (like, pn, _) = buttons(cw, o.showLike && !idle, o.showPrevNext && !idle, maxSize = 32f, fixed = 32f)
                val progress = o.showProgress && !idle && h >= 100f
                val cover = if (o.showCover) 40f else 0f
                val badge = badgeSlot(o, badgeText, title, artist, cw - cover - 10f, 14f + d, 12f + d, fs, spareHeight = if (h >= 130f) 20f else 0f)
                Plan(Form.STACK, true, p, cover, 32f, !idle, like, pn, progress, progress && o.showTime, 14f + d, 12f + d, TIME_SP, badge)
            }
            h < 100f -> {
                val cw = w - 2 * p
                val cover = if (o.showCover) 46f else 0f
                val area = cw - cover - 10f - MIN_TEXT - 6f
                val (like, pn, _) = buttons(area, o.showLike && !idle, o.showPrevNext && !idle, maxSize = 36f, fixed = 36f)
                val progress = o.showProgress && !idle && h >= 78f
                val textW = cw - cover - 16f - (if (idle) 0f else 36f * count(like, pn))
                val badge = badgeSlot(o, badgeText, title, artist, textW, 15f + d, 12.5f + d, fs, spareHeight = 0f)
                Plan(Form.ROW, true, p, cover, 36f, !idle, like, pn, progress, progress && o.showTime, 15f + d, 12.5f + d, TIME_SP, badge)
            }
            else -> {
                val cw = w - 2 * p
                val cover = if (o.showCover) 82f else 0f
                val colW = cw - cover - 12f
                val (like, pn, _) = buttons(colW, o.showLike && !idle, o.showPrevNext && !idle, maxSize = 34f, fixed = 34f)
                val progress = o.showProgress && !idle
                val badge = badgeSlot(o, badgeText, title, artist, colW, 15f + d, 12.5f + d, fs, spareHeight = if (h >= 130f) 20f else 0f)
                Plan(Form.BESIDE, true, p, cover, 34f, !idle, like, pn, progress, progress && o.showTime, 15f + d, 12.5f + d, TIME_SP, badge)
            }
        }
    }

    /**
     * Which buttons fit into [area] dp: at least 32 dp per button, else the like button goes first; under 28 dp per
     * button previous and next go too. Returns (like, prev/next, button size).
     */
    private fun buttons(area: Float, likeWanted: Boolean, prevNextWanted: Boolean, maxSize: Float, fixed: Float? = null): Triple<Boolean, Boolean, Float> {
        var like = likeWanted
        var pn = prevNextWanted
        fun share() = area / count(like, pn)
        val target = fixed ?: TOUCH
        if (like && share() < target) like = false
        if (pn && share() < (if (fixed != null) fixed else TOUCH_LAST)) pn = false
        val size = (fixed ?: share().coerceAtMost(maxSize)).coerceAtLeast(TOUCH_LAST)
        return Triple(like, pn, size)
    }

    private fun count(like: Boolean, pn: Boolean) = 1 + (if (like) 1 else 0) + (if (pn) 2 else 0)

    private fun lineH(sp: Float, fs: Float) = sp * fs * 1.22f

    /** The progress line: the times beside the bar, or the bar alone. */
    private fun progressH(o: WidgetOptions, ts: Float, fs: Float) = if (o.showTime) max(6f, lineH(TIME_SP * ts, fs)) else 6f

    private val measure = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }

    /** Title line, else artist line, else a line of its own, else left out. */
    private fun badgeSlot(o: WidgetOptions, badgeText: String?, title: String, artist: String, textW: Float, titleSp: Float, artistSp: Float, fs: Float, spareHeight: Float): BadgeSlot {
        if (!o.showStreak || badgeText == null || textW <= 0f) return BadgeSlot.NONE
        val badgeW = synchronized(measure) {
            measure.textSize = 12f * fs
            6f + 13f + 2f + measure.measureText(badgeText)
        }
        fun width(text: String, sp: Float) = synchronized(measure) {
            measure.textSize = sp * fs
            measure.measureText(text)
        }
        // a title that does not fit is shortened ("Sunset ...") and keeps the badge, as long as a few letters stay
        val minTitle = 3.2f * titleSp * fs
        return when {
            width(title, titleSp) + badgeW <= textW -> BadgeSlot.TITLE
            textW - badgeW >= minTitle -> BadgeSlot.TITLE
            width(artist, artistSp) + badgeW <= textW -> BadgeSlot.ARTIST
            spareHeight >= 17f * fs -> BadgeSlot.LINE
            else -> BadgeSlot.NONE
        }
    }
}
