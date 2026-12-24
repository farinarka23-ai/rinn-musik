package com.auvalys.music.feature.you

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.auvalys.music.R

/**
 * The type of recap v6 (b58): Bricolage Grotesque condensed ExtraBold for names, numbers and headlines (a static
 * instance of the OFL font subset to Latin, see app/licenses/components.json) and Plus Jakarta Sans ExtraBold
 * capitals for labels. No serif anywhere.
 */
internal object RecapDisplay {
    private val bricolage: FontFamily by lazy { FontFamily(Font(R.font.recap_bricolage, FontWeight.ExtraBold)) }

    private val Trim = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

    /** The display face at [size] sp, lines as tight as the face allows ([lead] of the size). */
    fun style(size: Int, lead: Float = 0.94f): TextStyle =
        TextStyle(fontFamily = bricolage, fontWeight = FontWeight.ExtraBold, fontSize = size.sp, lineHeight = (size * lead).sp, letterSpacing = (-0.01).em, lineHeightStyle = Trim, fontFeatureSettings = "tnum")

    /** A label: Plus Jakarta Sans ExtraBold capitals, tracked. */
    fun label(size: Int = 12, tracking: Float = 0.14f): TextStyle = TextStyle(fontFamily = RecapType.sans, fontWeight = FontWeight.ExtraBold, fontSize = size.sp, lineHeight = (size * 1.25f).sp, letterSpacing = tracking.em)
}

/** A trait chip: small tracked capitals in a hairline rounded frame of [color] (no fill, no tilt, no shadow). */
@Composable
internal fun TraitChip(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Box(modifier.border(1.5.dp, color, shape).padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(text, style = RecapDisplay.label(12, 0.12f), color = color, maxLines = 1, softWrap = false)
    }
}

/**
 * The "why" line of a character split into its figure and the rest ("72%" and "waktu dengar kamu antara ..."), so the
 * figure can be set large; null when the line does not start with a figure.
 */
internal fun splitFigure(why: String): Pair<String, String>? {
    val t = why.trim()
    if (t.isEmpty() || !t[0].isDigit()) return null
    val cut = t.indexOf(' ')
    if (cut <= 0) return null
    return t.substring(0, cut) to t.substring(cut + 1)
}
