package com.auvalys.music.feature.widget

import android.content.Context
import org.json.JSONObject

/** The look of one widget (FEATURES.md 24.2). Every widget on the home screen has its own copy. */
data class WidgetOptions(
    val style: Style = Style.GLASS,
    /** Accent colour (ARGB) or null = taken from the cover. Used by Glass and Cover colour only. */
    val accent: Int? = null,
    /** 30..100; hidden for Glass (always solid); for Clear glass it sets how frosted the pane is. */
    val opacity: Int = 100,
    val shine: Int = 70,
    val thickness: Int = 60,
    val corners: Int = 66,
    /** Blur of the cover behind Glass, 0..100 (only Glass with the accent taken from the cover). */
    val frost: Int = 40,
    val coverShape: CoverShape = CoverShape.ROUNDED,
    val textSize: TextSize = TextSize.MEDIUM,
    val playButton: PlayButton = PlayButton.DISC,
    val showCover: Boolean = true,
    val showProgress: Boolean = true,
    val showTime: Boolean = true,
    val showLike: Boolean = true,
    val showPrevNext: Boolean = true,
    val showStreak: Boolean = true,
) {
    enum class Style { GLASS, CLEAR_GLASS, DARK, LIGHT, COVER_COLOR }

    enum class CoverShape { ROUNDED, CIRCLE, SQUARE }

    enum class TextSize(val scale: Float, val legacySp: Float) { SMALL(0.88f, -2f), MEDIUM(1f, 0f), LARGE(1.12f, 2f) }

    enum class PlayButton { DISC, PLAIN }

    val usesAccent: Boolean get() = style == Style.GLASS || style == Style.COVER_COLOR
    val usesOpacity: Boolean get() = style != Style.GLASS
    val usesFrost: Boolean get() = style == Style.GLASS && accent == null

    /** Time is only shown together with the progress bar. */
    val timeVisible: Boolean get() = showProgress && showTime

    fun toJson(): String =
        JSONObject()
            .put("style", style.name)
            .put("accent", accent ?: JSONObject.NULL)
            .put("opacity", opacity)
            .put("shine", shine)
            .put("thickness", thickness)
            .put("corners", corners)
            .put("frost", frost)
            .put("coverShape", coverShape.name)
            .put("textSize", textSize.name)
            .put("playButton", playButton.name)
            .put("showCover", showCover)
            .put("showProgress", showProgress)
            .put("showTime", showTime)
            .put("showLike", showLike)
            .put("showPrevNext", showPrevNext)
            .put("showStreak", showStreak)
            .toString()

    companion object {
        /** The accent swatches offered next to "from the cover". */
        val SWATCHES =
            listOf(
                0xFF7C4DFF.toInt(),
                0xFF2979FF.toInt(),
                0xFF00BFA5.toInt(),
                0xFF2ECC71.toInt(),
                0xFFFFB300.toInt(),
                0xFFFF6E40.toInt(),
                0xFFFF4081.toInt(),
                0xFFE53935.toInt(),
            )

        fun fromJson(text: String?): WidgetOptions {
            if (text.isNullOrEmpty()) return WidgetOptions()
            return runCatching {
                val o = JSONObject(text)
                val d = WidgetOptions()
                WidgetOptions(
                    style = enumOr(o.optString("style"), d.style),
                    accent = if (o.isNull("accent")) null else o.optInt("accent"),
                    opacity = o.optInt("opacity", d.opacity).coerceIn(30, 100),
                    shine = o.optInt("shine", d.shine).coerceIn(0, 100),
                    thickness = o.optInt("thickness", d.thickness).coerceIn(0, 100),
                    corners = o.optInt("corners", d.corners).coerceIn(0, 100),
                    frost = o.optInt("frost", d.frost).coerceIn(0, 100),
                    coverShape = enumOr(o.optString("coverShape"), d.coverShape),
                    textSize = enumOr(o.optString("textSize"), d.textSize),
                    playButton = enumOr(o.optString("playButton"), d.playButton),
                    showCover = o.optBoolean("showCover", true),
                    showProgress = o.optBoolean("showProgress", true),
                    showTime = o.optBoolean("showTime", true),
                    showLike = o.optBoolean("showLike", true),
                    showPrevNext = o.optBoolean("showPrevNext", true),
                    showStreak = o.optBoolean("showStreak", true),
                )
            }.getOrDefault(WidgetOptions())
        }

        private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: fallback
    }
}

/** Per-widget settings in a private file; read synchronously so a redraw never waits for disk twice. */
object WidgetSettingsStore {
    private const val FILE = "widget_settings"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(context: Context, widgetId: Int): WidgetOptions = WidgetOptions.fromJson(prefs(context).getString(key(widgetId), null))

    fun save(context: Context, widgetId: Int, options: WidgetOptions) {
        prefs(context).edit().putString(key(widgetId), options.toJson()).apply()
    }

    fun delete(context: Context, widgetIds: IntArray) {
        val e = prefs(context).edit()
        widgetIds.forEach { e.remove(key(it)) }
        e.apply()
    }

    private fun key(id: Int) = "w_$id"
}
