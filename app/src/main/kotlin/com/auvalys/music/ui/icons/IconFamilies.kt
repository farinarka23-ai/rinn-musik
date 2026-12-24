package com.auvalys.music.ui.icons

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.auvalys.music.feature.appearance.IconStyle
import java.util.concurrent.ConcurrentHashMap

/**
 * The chosen in-app icon family (FEATURES 25.5). Reading [style] from a composable makes it redraw when the user
 * switches families (Look and style > Icon style).
 * - Round ("Bulat", default): Material Icons Rounded, plus 2.2-stroke round-cap line icons for what that set lacks.
 * - Line ("Garis"): Lucide.
 * - iOS: Ionicons outline; the tab icons and previous / next keep the older iOS look.
 */
object IconFamily {
    var style: IconStyle by mutableStateOf(IconStyle.ROUND)

    /** How much heavier the iOS family's strokes are drawn (see [soft]). */
    private const val SOFT_STROKE = 1.2f

    private val caches = IconStyle.entries.associateWith { ConcurrentHashMap<String, ImageVector>() }

    /** The icon [key] in the current family, or [fallback] when the family has none. */
    fun get(key: String, fallback: () -> ImageVector): ImageVector {
        val s = style
        val cache = caches.getValue(s)
        cache[key]?.let { return it }
        val icon =
            runCatching {
                when (s) {
                    IconStyle.ROUND -> RoundedData.get(key) ?: line(key, LucideData.get(key) ?: OwnData.get(key), 2.2f)
                    // a key the family has no own shape for is drawn from the Round set, never left blank
                    IconStyle.LINE -> line(key, LineOldData.get(key) ?: LucideData.get(key) ?: OwnData.get(key), null) ?: RoundedData.get(key)
                    IconStyle.IOS -> soft(key, IosOldData.get(key) ?: IosData.get(key) ?: OwnData.get(key)) ?: RoundedData.get(key)
                }
            }.getOrNull() ?: fallback()
        cache[key] = icon
        return icon
    }

    private fun line(key: String, data: String?, stroke: Float?): ImageVector? = data?.let { parse(key, it, stroke) }

    /**
     * The iOS family drawn softer (owner, 2 Dec 2026: icons "rapi dan ga kaku"): every stroke 1.2x heavier (Ionicons'
     * 1.5 dp becomes 1.8 dp) with round ends and round corners, so thin hairlines, sharp box corners and flat line ends
     * no longer mix. Shapes are unchanged; filled parts stay as they are.
     */
    private fun soft(key: String, data: String?): ImageVector? = data?.let { parse(key, it, null, soften = true) }

    /** Bottom-bar icon of tab [index] (house, magnifier, music note, person); filled when [selected] where it fits. */
    fun tab(index: Int, selected: Boolean): ImageVector {
        val s = style
        val key = "tab$index:${if (selected) 1 else 0}"
        val cache = caches.getValue(s)
        cache[key]?.let { return it }
        val icon =
            runCatching {
                when (s) {
                    IconStyle.ROUND -> RoundedData.tab(index, selected)
                    // Garis, as the old app drew it: house (a filled house without the door when selected), magnifier,
                    // three upright lines and a leaning one for the library, person
                    IconStyle.LINE ->
                        parse(
                            key,
                            when (index) {
                                0 -> if (selected) OwnData.LINE_HOUSE_FILLED else LucideData.get("home")!!
                                1 -> LucideData.get("search")!!
                                2 -> OwnData.LINE_LIBRARY
                                else -> LucideData.get("user")!!
                            },
                            null,
                        )
                    // iOS (the older iOS look of the old Auralys): house with eaves (filled when selected), magnifier,
                    // beamed notes (filled when selected), a filled person in both states
                    IconStyle.IOS ->
                        parse(
                            key,
                            when (index) {
                                0 -> if (selected) OwnData.TAB_HOUSE_FILLED else OwnData.TAB_HOUSE
                                1 -> OwnData.TAB_MAGNIFIER
                                2 -> if (selected) OwnData.TAB_NOTES_FILLED else OwnData.TAB_NOTES
                                else -> OwnData.TAB_PERSON
                            },
                            null,
                            soften = true,
                        )
                }
            }.getOrNull() ?: CustomIcons.Blank
        cache[key] = icon
        return icon
    }

    /** Builds an icon from the compact form written by the icon converter (see IconData.kt). */
    internal fun parse(name: String, data: String, strokeOverride: Float?, soften: Boolean = false): ImageVector {
        val parts = data.split(';')
        val head = parts[0].split(',')
        val vw = head[0].toFloat()
        val vh = head[1].toFloat()
        val ty = head[2].toFloat()
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, vw, vh)
        if (ty != 0f) builder.addGroup(translationY = ty)
        for (i in 1 until parts.size) {
            val p = parts[i]
            val bar = p.indexOf('|')
            if (bar < 0) continue
            val meta = p.substring(0, bar)
            val d = p.substring(bar + 1)
            val kind = meta[0]
            val comma = meta.indexOf(',')
            val width = meta.substring(1, comma).toFloat()
            val cap =
                if (soften) StrokeCap.Round else when (meta.getOrNull(comma + 1)) {
                    'r' -> StrokeCap.Round
                    's' -> StrokeCap.Square
                    else -> StrokeCap.Butt
                }
            val join =
                if (soften) StrokeJoin.Round else when (meta.getOrNull(comma + 2)) {
                    'r' -> StrokeJoin.Round
                    'b' -> StrokeJoin.Bevel
                    else -> StrokeJoin.Miter
                }
            val black = SolidColor(Color.Black)
            val strokeWidth =
                when {
                    strokeOverride != null && width > 0f -> strokeOverride * vw / 24f
                    soften -> width * SOFT_STROKE
                    else -> width
                }
            builder.addPath(
                pathData = addPathNodes(d),
                pathFillType = if (kind == 'E') PathFillType.EvenOdd else PathFillType.NonZero,
                fill = if (kind == 'F' || kind == 'B' || kind == 'E') black else null,
                stroke = if (kind == 'S' || kind == 'B') black else null,
                strokeLineWidth = strokeWidth,
                strokeLineCap = cap,
                strokeLineJoin = join,
            )
        }
        if (ty != 0f) builder.clearGroup()
        return builder.build()
    }
}
