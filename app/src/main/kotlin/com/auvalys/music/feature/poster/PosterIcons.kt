package com.auvalys.music.feature.poster

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.icons.AuIcons

/**
 * Icons of the poster maker and share pictures. Every icon the app's icon family has comes from [AuIcons] (so it
 * follows Look and style > Icon style); the few the family has no match for are drawn here on a 24 x 24 grid in the
 * family's own custom style: 2.2 strokes with round caps and joins.
 */
object PosterIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    // ---- from the app's icon family ----
    val Image: ImageVector get() = AuIcons.Image
    val Trash: ImageVector get() = AuIcons.Trash
    val Plus: ImageVector get() = AuIcons.Add
    val Check: ImageVector get() = AuIcons.Check
    val Duplicate: ImageVector get() = AuIcons.Copy
    val Person: ImageVector get() = AuIcons.User
    val Hand: ImageVector get() = AuIcons.Hand
    val Wand: ImageVector get() = AuIcons.Sparkles
    val Shuffle: ImageVector get() = AuIcons.Shuffle
    val Back: ImageVector get() = AuIcons.Back
    val Save: ImageVector get() = AuIcons.Download

    /** Undo: the family's counter-clockwise circular arrow, as in the old poster editor. */
    val Undo: ImageVector get() = AuIcons.Replay

    // ---- drawn here (no match in the family) ----
    private val clockwise = icon("redo") { line { moveTo(19f, 12f); arcToRelative(7f, 7f, 0f, true, true, -2.05f, -4.95f); moveTo(19.5f, 4.5f); verticalLineTo(8.5f); horizontalLineTo(15.5f) } }

    /** Redo: a clockwise circular arrow. */
    val Redo: ImageVector get() = clockwise

    /** Rotate by 90 degrees: the clockwise circular arrow. */
    val Rotate: ImageVector get() = clockwise

    /** Share: a tray with an arrow going up (the old editor's share icon). */
    val Share: ImageVector =
        icon("share_up") {
            line {
                moveTo(12f, 14.5f); verticalLineTo(3.8f); moveTo(8.2f, 7.4f); lineTo(12f, 3.6f); lineTo(15.8f, 7.4f)
                moveTo(7.5f, 10.5f); horizontalLineTo(6.8f); arcToRelative(1.8f, 1.8f, 0f, false, false, -1.8f, 1.8f); verticalLineTo(18.6f)
                arcToRelative(1.8f, 1.8f, 0f, false, false, 1.8f, 1.8f); horizontalLineTo(17.2f); arcToRelative(1.8f, 1.8f, 0f, false, false, 1.8f, -1.8f)
                verticalLineTo(12.3f); arcToRelative(1.8f, 1.8f, 0f, false, false, -1.8f, -1.8f); horizontalLineTo(16.5f)
            }
        }

    val Text: ImageVector = icon("text") { line { moveTo(5f, 6.5f); verticalLineTo(5f); horizontalLineTo(19f); verticalLineTo(6.5f); moveTo(12f, 5f); verticalLineTo(19f); moveTo(9.5f, 19f); horizontalLineTo(14.5f) } }
    val Sticker: ImageVector = icon("sticker") { line { moveTo(5f, 6.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); horizontalLineTo(17.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f); verticalLineTo(13f); lineTo(13f, 19f); horizontalLineTo(6.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f); close(); moveTo(19f, 13f); horizontalLineTo(14.5f); arcToRelative(1.5f, 1.5f, 0f, false, false, -1.5f, 1.5f); verticalLineTo(19f) } }
    val Mirror: ImageVector = icon("mirror") { line { moveTo(12f, 3.5f); verticalLineTo(20.5f); moveTo(9f, 7f); lineTo(4f, 17f); horizontalLineTo(9f); close(); moveTo(15f, 7f); lineTo(20f, 17f); horizontalLineTo(15f); close() } }
    val Edit: ImageVector = icon("edit") { line { moveTo(4.5f, 19.5f); lineTo(5.3f, 15.7f); lineTo(15.5f, 5.5f); arcToRelative(1.9f, 1.9f, 0f, false, true, 2.7f, 2.7f); lineTo(8f, 18.4f); close(); moveTo(13.8f, 7.2f); lineTo(16.6f, 10f) } }
    val Brush: ImageVector = icon("brush") { line { moveTo(14.5f, 4.5f); lineTo(19.5f, 9.5f); lineTo(11f, 18f); lineTo(6f, 13f); close(); moveTo(6f, 13f); curveTo(3.5f, 15.5f, 5f, 19f, 4f, 20f); curveTo(6f, 20f, 9f, 20f, 11f, 18f) } }

    /** Shape chip glyphs: an upright phone, a landscape screen and a square outline. */
    val Portrait: ImageVector = icon("portrait") { line { moveTo(8.5f, 3f); horizontalLineTo(15.5f); arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(19f); arcToRelative(2f, 2f, 0f, false, true, -2f, 2f); horizontalLineTo(8.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, -2f); verticalLineTo(5f); arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); close() } }
    val Landscape: ImageVector = icon("landscape") { line { moveTo(5f, 6.5f); horizontalLineTo(19f); arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(15.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, 2f); horizontalLineTo(5f); arcToRelative(2f, 2f, 0f, false, true, -2f, -2f); verticalLineTo(8.5f); arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); close() } }
    val SquareShape: ImageVector = icon("square_shape") { line { moveTo(6.5f, 4.5f); horizontalLineTo(17.5f); arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(17.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, 2f); horizontalLineTo(6.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, -2f); verticalLineTo(6.5f); arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); close() } }
}
