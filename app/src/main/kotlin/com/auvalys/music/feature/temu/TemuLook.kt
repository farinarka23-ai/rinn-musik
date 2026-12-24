package com.auvalys.music.feature.temu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.social.Avatars
import com.auvalys.music.ui.theme.Au
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The look of Titik Temu: every member has a flat colour (by join order, the same on every phone) and a circle with
 * the first letter of the name, or the member's profile photo inside a thin ring of that colour. The cover is the
 * members around one meeting point, each joined to it by a line: the "titik temu". Flat colours on the theme's
 * surface, no gradients.
 */
internal object TemuLook {
    /** Ten clearly different flat colours that read on dark and light surfaces. */
    val palette: List<Color> =
        listOf(
            Color(0xFF4C7DFF), // blue
            Color(0xFFFF8A3D), // orange
            Color(0xFF26A69A), // teal
            Color(0xFF9C6ADE), // violet
            Color(0xFFE5534B), // red
            Color(0xFFE8B931), // yellow
            Color(0xFF3AA8DD), // sky
            Color(0xFFA8794F), // brown
            Color(0xFF5C6BC0), // indigo
            Color(0xFF8FA33A), // olive
        )

    fun colorAt(index: Int): Color = palette[((index % palette.size) + palette.size) % palette.size]

    /** Member id -> colour, by join order. */
    fun colors(info: TemuInfo): Map<String, Color> = info.ordered.mapIndexed { i, m -> m.id to colorAt(i) }.toMap()

    /** Dark or white text on a member colour. */
    fun ink(c: Color): Color = if (0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue > 0.62f) Color(0xFF15171C) else Color.White

    /** The feature's icon: two circles meeting in one point (24 x 24 grid, the app's 1.9 stroke). */
    val Icon: ImageVector by lazy {
        ImageVector.Builder("temu_meet", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                // left person
                moveTo(4f, 12f)
                arcToRelative(3.2f, 3.2f, 0f, true, true, 6.4f, 0f)
                arcToRelative(3.2f, 3.2f, 0f, true, true, -6.4f, 0f)
                // right person
                moveTo(13.6f, 12f)
                arcToRelative(3.2f, 3.2f, 0f, true, true, 6.4f, 0f)
                arcToRelative(3.2f, 3.2f, 0f, true, true, -6.4f, 0f)
                // the lines to the meeting point
                moveTo(10.4f, 12f)
                horizontalLineTo(11.2f)
                moveTo(12.8f, 12f)
                horizontalLineTo(13.6f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 10.9f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, 2.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, -2.2f)
                close()
            }
        }.build()
    }
}

/**
 * A member's circle: the first letter of the name on the member's [color]; with an [avatar] (a photo link of the app's
 * server) the photo inside a thin ring of that colour, so the photo still points to the member's dots. A photo that
 * cannot load shows the letter on the colour. [ring] is an outer gap in the page colour (overlapping circles).
 */
@Composable
internal fun MemberDisc(name: String, color: Color, size: Dp, modifier: Modifier = Modifier, ring: Color? = null, avatar: String? = null) {
    val photo = remember(avatar) { Avatars.clean(avatar) }
    val letter = remember(name) { TemuNames.initial(name) }
    // the letter keeps to its circle whatever the system font size is
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    Box(
        modifier
            .size(size)
            .then(if (ring != null) Modifier.background(ring, CircleShape).padding(2.dp) else Modifier)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            val inner = size - (if (ring != null) 4.dp else 0.dp) - photoRing(size) * 2
            UserAvatar(name, photo, inner, color = color)
        } else {
            Text(
                letter,
                style = TextStyle(fontSize = (size.value * 0.42f / fontScale).sp, lineHeight = (size.value * 0.5f / fontScale).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                color = TemuLook.ink(color),
                maxLines = 1,
            )
        }
    }
}

/** The width of the member-colour ring around a photo: thin, a little wider on big circles. */
private fun photoRing(size: Dp): Dp = (size * 0.05f).coerceIn(1.5.dp, 3.5.dp)

/** Up to four member circles overlapping, then "+N" (the list cards). */
@Composable
internal fun MemberStack(info: TemuInfo, size: Dp = 34.dp) {
    val members = info.ordered
    val colors = remember(info) { TemuLook.colors(info) }
    val shown = members.take(4)
    val page = Au.colors.surface
    val step = size * 0.62f
    Box(Modifier.size(width = step * (shown.size - 1).coerceAtLeast(0) + size + (if (members.size > 4) step else 0.dp), height = size)) {
        shown.forEachIndexed { i, m ->
            MemberDisc(m.name, colors[m.id] ?: TemuLook.colorAt(i), size, Modifier.offset(x = step * i), ring = page, avatar = m.avatar)
        }
        if (members.size > 4) {
            Box(
                Modifier.offset(x = step * shown.size).size(size).background(page, CircleShape).padding(2.dp).clip(CircleShape).background(Au.colors.surfaceHigher),
                contentAlignment = Alignment.Center,
            ) {
                Text("+${members.size - 4}", style = Au.type.caption.copy(fontWeight = FontWeight.SemiBold), color = Au.colors.text, maxLines = 1)
            }
        }
    }
}

/** The small coloured dots of the members a song comes from (song rows). */
@Composable
internal fun MemberDots(ids: List<String>, colors: Map<String, Color>) {
    if (ids.isEmpty()) return
    Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        ids.take(6).forEachIndexed { i, id ->
            Box(Modifier.padding(start = if (i == 0) 0.dp else 3.dp).size(8.dp).clip(CircleShape).background(colors[id] ?: Au.colors.faint))
        }
    }
}

/** Where the cover's circles sit for [n] members on a [width] x [height] cover (px or dp alike): [r] is their radius. */
private class CoverSpots(val center: Offset, val ring: Float, val r: Float, val spots: List<Offset>)

private fun coverSpots(n: Int, width: Float, height: Float): CoverSpots {
    val w = minOf(width, height)
    val center = Offset(width / 2f, height / 2f)
    val r = when {
        n <= 2 -> w * 0.16f
        n <= 4 -> w * 0.135f
        n <= 6 -> w * 0.115f
        else -> w * 0.095f
    }
    val ring = if (n <= 2) w * 0.28f else w * 0.33f
    val spots =
        if (n <= 1) {
            listOf(Offset(center.x - ring, center.y))
        } else {
            List(n) { i ->
                val a = if (n == 2) PI * i else -PI / 2 + 2 * PI * i / n
                Offset(center.x + (ring * cos(a)).toFloat(), center.y + (ring * sin(a)).toFloat())
            }
        }
    return CoverSpots(center, ring, r, spots)
}

/**
 * The generated cover: the members' circles on a ring around one point, each joined to it by a line. One member: the
 * circle and an empty dashed place beside it (waiting for a friend). Flat, on the theme's raised surface. A member
 * with a profile photo shows it inside a thin ring of the member's colour ([MemberDisc] over the drawn circle).
 */
@Composable
internal fun TemuCover(info: TemuInfo, modifier: Modifier = Modifier, corner: Dp = 24.dp) {
    val c = Au.colors
    val members = info.ordered
    val colors = remember(info) { TemuLook.colors(info) }
    val photos = remember(info) { members.mapIndexedNotNull { i, m -> Avatars.clean(m.avatar)?.let { i to it } } }
    val measurer = rememberTextMeasurer(cacheSize = 12)
    val bg = c.surfaceHigh
    val line = c.text.copy(alpha = 0.28f)
    val point = c.text
    Box(modifier.clip(RoundedCornerShape(corner)).background(bg)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.minDimension
            val n = members.size
            val geo = coverSpots(n, size.width, size.height)
            val center = geo.center
            val r = geo.r
            val ring = geo.ring
            val spots = geo.spots
            val stroke = w * 0.012f
            if (n <= 1) {
                // the empty place of the friend who has not joined yet
                val other = Offset(center.x + ring, center.y)
                drawLine(line, spots[0], center, strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(line, center, other, strokeWidth = stroke, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 2.5f, stroke * 2.5f)))
                drawCircle(line, r, other, style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 2.5f, stroke * 2.5f))))
            } else {
                for (s in spots) drawLine(line, s, center, strokeWidth = stroke, cap = StrokeCap.Round)
            }
            drawCircle(bg, w * 0.04f, center)
            drawCircle(point, w * 0.028f, center)
            val fontPx = r * 0.95f
            members.take(maxOf(1, n)).forEachIndexed { i, m ->
                val s = spots.getOrNull(i) ?: return@forEachIndexed
                val col = colors[m.id] ?: TemuLook.colorAt(i)
                drawCircle(bg, r + stroke * 1.5f, s)
                drawCircle(col, r, s)
                val text = TemuNames.initial(m.name)
                val layout = measurer.measure(text, TextStyle(fontSize = (fontPx / (density * fontScale)).sp, fontWeight = FontWeight.Bold, color = TemuLook.ink(col)))
                drawText(layout, topLeft = Offset(s.x - layout.size.width / 2f, s.y - layout.size.height / 2f))
            }
        }
        if (photos.isNotEmpty()) {
            BoxWithConstraints(Modifier.matchParentSize()) {
                val geo = coverSpots(members.size, maxWidth.value, maxHeight.value)
                for ((i, url) in photos) {
                    val s = geo.spots.getOrNull(i) ?: continue
                    val m = members[i]
                    MemberDisc(m.name, colors[m.id] ?: TemuLook.colorAt(i), (geo.r * 2f).dp, Modifier.offset(x = (s.x - geo.r).dp, y = (s.y - geo.r).dp), avatar = url)
                }
            }
        }
    }
}
