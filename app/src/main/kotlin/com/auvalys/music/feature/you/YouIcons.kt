package com.auvalys.music.feature.you

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons only the You area needs, drawn on the same 24 grid with 1.9 px rounded strokes as the app's other icons. */
internal object YouIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(b: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = b)

    /** Privacy page. */
    val Shield =
        icon("you_shield") {
            line {
                moveTo(12f, 3.5f)
                lineTo(19f, 6.2f)
                verticalLineTo(11.2f)
                curveTo(19f, 15.6f, 16.1f, 19f, 12f, 20.5f)
                curveTo(7.9f, 19f, 5f, 15.6f, 5f, 11.2f)
                verticalLineTo(6.2f)
                close()
                moveTo(9.2f, 12f)
                lineTo(11.2f, 14f)
                lineTo(15f, 10.2f)
            }
        }

    /** Select every row of a list. */
    val SelectAll =
        icon("you_select_all") {
            line {
                moveTo(7f, 4f)
                horizontalLineTo(17f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, 3f)
                verticalLineTo(17f)
                arcToRelative(3f, 3f, 0f, false, true, -3f, 3f)
                horizontalLineTo(7f)
                arcToRelative(3f, 3f, 0f, false, true, -3f, -3f)
                verticalLineTo(7f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, -3f)
                close()
                moveTo(8.5f, 12.2f)
                lineTo(11f, 14.7f)
                lineTo(15.6f, 9.6f)
            }
        }

    /** A chevron pointing right (rows that open a page). */
    val ChevronRight =
        icon("you_chevron_right") {
            line {
                moveTo(9.5f, 6f)
                lineTo(15.5f, 12f)
                lineTo(9.5f, 18f)
            }
        }
}
