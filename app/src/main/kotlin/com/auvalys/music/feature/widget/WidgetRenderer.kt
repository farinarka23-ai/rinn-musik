package com.auvalys.music.feature.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.util.LruCache
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.auvalys.music.R
import com.auvalys.music.graph
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Everything one widget picture is made from. */
class WidgetContent(
    val now: NowPlaying?,
    val streak: StreakInfo?,
    val cover: Bitmap?,
)

/**
 * Builds the widget's [RemoteViews] for a size and its options (FEATURES.md 24.3). The same code draws the home-screen
 * widgets and the live preview in the widget settings, so both look the same.
 */
object WidgetRenderer {
    private val coverCache = LruCache<String, Bitmap>(6)

    /** Finished glass panes (never recycled: a RemoteViews may still hold one), at most about 8 MB. */
    private val paneCache =
        object : LruCache<String, WidgetPainter.Pane>(8 * 1024 * 1024) {
            override fun sizeOf(key: String, value: WidgetPainter.Pane): Int = value.bitmap.byteCount
        }

    /** The cover of [url] at about 300 px, cached; null when it cannot be loaded (offline, no picture). */
    fun loadCover(context: Context, url: String?): Bitmap? {
        if (url.isNullOrEmpty()) return null
        coverCache.get(url)?.let { return it }
        val bmp =
            runCatching {
                val big = url.replace(Regex("=w\\d+-h\\d+[^/]*$"), "=w300-h300-l90-rj")
                val client = context.graph.http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
                client.newCall(Request.Builder().url(big).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 300) sample *= 2
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@use null
                    val side = max(decoded.width, decoded.height)
                    if (side > WidgetPainter.COVER_MAX) {
                        val k = WidgetPainter.COVER_MAX.toFloat() / side
                        Bitmap.createScaledBitmap(decoded, max(1, (decoded.width * k).roundToInt()), max(1, (decoded.height * k).roundToInt()), true).also {
                            if (it !== decoded) decoded.recycle()
                        }
                    } else {
                        decoded
                    }
                }
            }.getOrNull()
        if (bmp != null) coverCache.put(url, bmp)
        return bmp
    }

    fun badgeText(context: Context, streak: StreakInfo?): String? = streak?.takeIf { it.days > 0 }?.days?.toString()

    /** The full widget. [wDp] x [hDp] is the widget's size on the home screen. */
    fun build(
        context: Context,
        widgetId: Int,
        o: WidgetOptions,
        wDp: Float,
        hDp: Float,
        content: WidgetContent,
    ): RemoteViews {
        val now = content.now
        val idle = now == null
        val title = now?.title?.ifEmpty { null } ?: context.getString(R.string.widget_idle_title)
        val artist = if (idle) context.getString(R.string.widget_idle_subtitle) else now!!.artist
        val badge = badgeText(context, content.streak)
        val fontScale = context.resources.configuration.fontScale
        val plan = WidgetPlanner.plan(wDp, hDp, o, title, artist, badge, idle, fontScale)
        val density = context.resources.displayMetrics.density
        val rv = RemoteViews(context.packageName, plan.form.layout)

        // background pane: only drawn again when the size, the look or the cover changed (play/pause, like and the
        // streak reuse it, so those redraws cost no per-pixel glass work)
        val coverId = content.cover?.let { System.identityHashCode(it) } ?: 0
        val paneKey = "${wDp}x$hDp@$density|${o.toJson()}|$coverId"
        val pane =
            paneCache.get(paneKey) ?: run {
                val accent = o.accent ?: WidgetPainter.accentOf(content.cover)
                WidgetPainter.pane(wDp, hDp, density, o, content.cover, accent).also { paneCache.put(paneKey, it) }
            }
        rv.setImageViewBitmap(R.id.widget_bg, pane.bitmap)
        val textColor = if (pane.darkText) 0xFF1B1B1F.toInt() else Color.WHITE
        val mutedColor = if (pane.darkText) 0xB31B1B1F.toInt() else 0xBFFFFFFF.toInt()
        val faintColor = if (pane.darkText) 0x991B1B1F.toInt() else 0xA6FFFFFF.toInt()
        val timeColor = if (pane.darkText) 0xB31B1B1F.toInt() else 0xD9FFFFFF.toInt()

        val pad = (plan.paddingDp * density).roundToInt()
        rv.setViewPadding(R.id.widget_content, pad, pad, pad, pad)

        // cover
        if (plan.coverDp > 0f) {
            rv.setViewVisibility(R.id.widget_cover, View.VISIBLE)
            val px = (plan.coverDp * density).roundToInt()
            val bmp =
                if (content.cover != null) WidgetPainter.shapedCover(content.cover, o.coverShape, px)
                else WidgetPainter.placeholderCover(context, o.coverShape, px)
            rv.setImageViewBitmap(R.id.widget_cover, bmp)
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setViewLayoutWidth(R.id.widget_cover, plan.coverDp, TypedValue.COMPLEX_UNIT_DIP)
                rv.setViewLayoutHeight(R.id.widget_cover, plan.coverDp, TypedValue.COMPLEX_UNIT_DIP)
            }
        } else {
            rv.setViewVisibility(R.id.widget_cover, View.GONE)
        }

        // texts
        if (plan.form != Form.MICRO) {
            rv.setTextViewText(R.id.widget_title, title)
            rv.setTextColor(R.id.widget_title, textColor)
            rv.setTextViewText(R.id.widget_artist, artist)
            rv.setTextColor(R.id.widget_artist, mutedColor)
            if (plan.titleSp > 0f) rv.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, plan.titleSp)
            if (plan.artistSp > 0f) rv.setTextViewTextSize(R.id.widget_artist, TypedValue.COMPLEX_UNIT_SP, plan.artistSp)
        }

        // streak badge
        for (slot in BadgeSlot.entries) {
            val (box, icon, text) = badgeIds(slot) ?: continue
            if (plan.form == Form.MICRO && slot != BadgeSlot.LINE) continue
            if (slot == plan.badge && badge != null && content.streak != null) {
                rv.setViewVisibility(box, View.VISIBLE)
                val color = if (content.streak.lit) content.streak.tierColor else StreakTiers.MUTED
                rv.setInt(icon, "setColorFilter", color)
                rv.setTextViewText(text, badge)
                rv.setTextColor(text, if (content.streak.lit) textColor else faintColor)
            } else {
                rv.setViewVisibility(box, View.GONE)
            }
        }

        // buttons: a white disc with a dark glyph (about three quarters of the button), plain glyphs about half of it
        val playing = now?.playing == true
        rv.setImageViewResource(R.id.widget_play, if (playing) R.drawable.widget_ic_pause else R.drawable.widget_ic_play)
        val disc = o.playButton == WidgetOptions.PlayButton.DISC || plan.form == Form.MICRO
        rv.setViewVisibility(R.id.widget_play_disc, if (disc) View.VISIBLE else View.GONE)
        rv.setInt(R.id.widget_play_disc, "setColorFilter", if (pane.darkText) 0xFF1B1B1F.toInt() else Color.WHITE)
        rv.setInt(R.id.widget_play, "setColorFilter", if (disc) (if (pane.darkText) Color.WHITE else 0xFF15171C.toInt()) else textColor)
        rv.setViewVisibility(R.id.widget_play_frame, if (plan.showButtons) View.VISIBLE else View.GONE)
        val btn = plan.buttonDp
        if (btn > 0f) {
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setViewLayoutWidth(R.id.widget_play_frame, btn, TypedValue.COMPLEX_UNIT_DIP)
                rv.setViewLayoutHeight(R.id.widget_play_frame, btn, TypedValue.COMPLEX_UNIT_DIP)
            }
            // padding works on every version; the sizes above only on Android 12+ (older ones keep the layout's size)
            val discInset = if (plan.form == Form.MICRO) 0 else (btn * 0.11f * density).roundToInt()
            rv.setViewPadding(R.id.widget_play_disc, discInset, discInset, discInset, discInset)
            val iconPad = (btn * (if (plan.form == Form.MICRO) 0.28f else if (disc) 0.33f else 0.24f) * density).roundToInt()
            rv.setViewPadding(R.id.widget_play, iconPad, iconPad, iconPad, iconPad)
        }
        if (plan.form != Form.MICRO) {
            rv.setViewVisibility(R.id.widget_buttons, if (plan.showButtons) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.widget_like_box, if (plan.showLike) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.widget_prev_box, if (plan.showPrevNext) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.widget_next_box, if (plan.showPrevNext) View.VISIBLE else View.GONE)
            val liked = now?.liked == true
            rv.setImageViewResource(R.id.widget_like, if (liked) R.drawable.widget_ic_heart_filled else R.drawable.widget_ic_heart)
            rv.setInt(R.id.widget_like, "setColorFilter", if (liked) LIKED else textColor)
            rv.setInt(R.id.widget_prev, "setColorFilter", textColor)
            rv.setInt(R.id.widget_next, "setColorFilter", textColor)
            if (btn > 0f) {
                for (id in intArrayOf(R.id.widget_like, R.id.widget_prev, R.id.widget_next)) {
                    if (Build.VERSION.SDK_INT >= 31) {
                        rv.setViewLayoutWidth(id, btn, TypedValue.COMPLEX_UNIT_DIP)
                        rv.setViewLayoutHeight(id, btn, TypedValue.COMPLEX_UNIT_DIP)
                    }
                    val p = (btn * (if (id == R.id.widget_like) 0.27f else 0.24f) * density).roundToInt()
                    rv.setViewPadding(id, p, p, p, p)
                }
            }

            // progress: elapsed | bar | total on one line
            rv.setViewVisibility(R.id.widget_progress_block, if (plan.showProgress) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.widget_progress, if (pane.darkText) View.GONE else View.VISIBLE)
            rv.setViewVisibility(R.id.widget_progress_dark, if (pane.darkText) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.widget_elapsed, if (plan.showTime) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.widget_total, if (plan.showTime) View.VISIBLE else View.GONE)
            rv.setTextColor(R.id.widget_elapsed, timeColor)
            rv.setTextColor(R.id.widget_total, timeColor)
            if (plan.timeSp > 0f) {
                rv.setTextViewTextSize(R.id.widget_elapsed, TypedValue.COMPLEX_UNIT_SP, plan.timeSp)
                rv.setTextViewTextSize(R.id.widget_total, TypedValue.COMPLEX_UNIT_SP, plan.timeSp)
            }
            setProgress(rv, now)
        }

        // taps
        val open = openAppIntent(context)
        rv.setOnClickPendingIntent(R.id.widget_root, open)
        rv.setOnClickPendingIntent(R.id.widget_cover, open)
        if (plan.form != Form.MICRO) rv.setOnClickPendingIntent(R.id.widget_text, open)
        if (!idle) {
            rv.setOnClickPendingIntent(R.id.widget_play_frame, WidgetControlReceiver.pending(context, WidgetControlReceiver.ACTION_PLAY_PAUSE))
            rv.setOnClickPendingIntent(R.id.widget_play, WidgetControlReceiver.pending(context, WidgetControlReceiver.ACTION_PLAY_PAUSE))
            if (plan.form != Form.MICRO) {
                rv.setOnClickPendingIntent(R.id.widget_like, WidgetControlReceiver.pending(context, WidgetControlReceiver.ACTION_LIKE))
                rv.setOnClickPendingIntent(R.id.widget_prev, WidgetControlReceiver.pending(context, WidgetControlReceiver.ACTION_PREVIOUS))
                rv.setOnClickPendingIntent(R.id.widget_next, WidgetControlReceiver.pending(context, WidgetControlReceiver.ACTION_NEXT))
            }
        } else {
            rv.setOnClickPendingIntent(R.id.widget_play_frame, open)
            rv.setOnClickPendingIntent(R.id.widget_play, open)
        }
        return rv
    }

    /** Only the progress bar and the times; sent with partiallyUpdateAppWidget every second while playing. */
    fun progressOnly(context: Context, now: NowPlaying?): RemoteViews? {
        // the layout id does not matter for a partial update as long as the view ids exist in the shown layout
        val rv = RemoteViews(context.packageName, R.layout.widget_beside)
        setProgress(rv, now ?: return null)
        return rv
    }

    private fun setProgress(rv: RemoteViews, now: NowPlaying?) {
        val dur = now?.durationMs ?: 0L
        val pos = (now?.positionMs ?: 0L).coerceAtMost(if (dur > 0) dur else Long.MAX_VALUE)
        val value = if (dur > 0) (pos * 1000 / dur).toInt().coerceIn(0, 1000) else 0
        rv.setProgressBar(R.id.widget_progress, 1000, value, false)
        rv.setProgressBar(R.id.widget_progress_dark, 1000, value, false)
        rv.setTextViewText(R.id.widget_elapsed, if (now == null) "" else clock(pos))
        rv.setTextViewText(R.id.widget_total, if (now == null || dur <= 0) "" else clock(dur))
    }

    /** The plain dark version drawn when anything else failed (e.g. out of memory). */
    fun fallback(context: Context, now: NowPlaying?): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_fallback)
        if (now != null) {
            rv.setTextViewText(R.id.widget_title, now.title)
            rv.setTextViewText(R.id.widget_artist, now.artist)
        }
        rv.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
        return rv
    }

    private fun badgeIds(slot: BadgeSlot): Triple<Int, Int, Int>? =
        when (slot) {
            BadgeSlot.TITLE -> Triple(R.id.widget_badge_title, R.id.widget_badge_title_icon, R.id.widget_badge_title_text)
            BadgeSlot.ARTIST -> Triple(R.id.widget_badge_artist, R.id.widget_badge_artist_icon, R.id.widget_badge_artist_text)
            BadgeSlot.LINE -> Triple(R.id.widget_badge_line, R.id.widget_badge_line_icon, R.id.widget_badge_line_text)
            BadgeSlot.NONE -> null
        }

    fun openAppIntent(context: Context): PendingIntent {
        val launch =
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent().setClassName(context, "com.auvalys.music.MainActivity")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return PendingIntent.getActivity(context, 7100, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private const val LIKED = 0xFFFF5C7A.toInt()

    /** A size in dp that never ends up 0 even when the launcher reports nothing. */
    fun safeSize(w: Float, h: Float): Pair<Float, Float> = max(40f, w) to max(40f, h)

    @Suppress("unused")
    private fun clampPx(v: Float) = min(4096f, max(1f, v))
}
