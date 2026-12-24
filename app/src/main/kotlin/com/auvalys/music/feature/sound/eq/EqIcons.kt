package com.auvalys.music.feature.sound.eq

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of the equalizer screens, drawn like the app's own set (24 x 24 grid, 1.9 px rounded strokes). */
internal object EqIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(pathBuilder: PathBuilder.() -> Unit) =
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder,
        )

    val Plus =
        icon("eq_plus") {
            line {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }

    val Delete =
        icon("eq_delete") {
            line {
                moveTo(4.5f, 7f)
                horizontalLineTo(19.5f)
                moveTo(9.5f, 7f)
                verticalLineTo(5.2f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineTo(13.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(7f)
                moveTo(6.5f, 7f)
                lineTo(7.4f, 18.6f)
                arcToRelative(1.6f, 1.6f, 0f, false, false, 1.6f, 1.4f)
                horizontalLineTo(15f)
                arcToRelative(1.6f, 1.6f, 0f, false, false, 1.6f, -1.4f)
                lineTo(17.5f, 7f)
                moveTo(10.2f, 10.5f)
                verticalLineTo(16.5f)
                moveTo(13.8f, 10.5f)
                verticalLineTo(16.5f)
            }
        }

    val Download =
        icon("eq_download") {
            line {
                moveTo(12f, 4.5f)
                verticalLineTo(15f)
                moveTo(7.5f, 10.8f)
                lineTo(12f, 15.2f)
                lineTo(16.5f, 10.8f)
                moveTo(5f, 19.5f)
                horizontalLineTo(19f)
            }
        }

    val File =
        icon("eq_file") {
            line {
                moveTo(13.5f, 3.8f)
                horizontalLineTo(7.5f)
                arcToRelative(1.7f, 1.7f, 0f, false, false, -1.7f, 1.7f)
                verticalLineTo(18.5f)
                arcToRelative(1.7f, 1.7f, 0f, false, false, 1.7f, 1.7f)
                horizontalLineTo(16.5f)
                arcToRelative(1.7f, 1.7f, 0f, false, false, 1.7f, -1.7f)
                verticalLineTo(8.5f)
                close()
                moveTo(13.5f, 3.8f)
                verticalLineTo(8.5f)
                horizontalLineTo(18.2f)
                moveTo(9f, 13f)
                horizontalLineTo(15f)
                moveTo(9f, 16.5f)
                horizontalLineTo(13f)
            }
        }

    val Headphones =
        icon("eq_headphones") {
            line {
                moveTo(4.5f, 16f)
                verticalLineTo(12.5f)
                arcToRelative(7.5f, 7.5f, 0f, false, true, 15f, 0f)
                verticalLineTo(16f)
                moveTo(4.5f, 14.5f)
                horizontalLineTo(6.5f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, 1.2f, 1.2f)
                verticalLineTo(18.8f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, -1.2f, 1.2f)
                horizontalLineTo(5.7f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, -1.2f, -1.2f)
                close()
                moveTo(19.5f, 14.5f)
                horizontalLineTo(17.5f)
                arcToRelative(1.2f, 1.2f, 0f, false, false, -1.2f, 1.2f)
                verticalLineTo(18.8f)
                arcToRelative(1.2f, 1.2f, 0f, false, false, 1.2f, 1.2f)
                horizontalLineTo(18.3f)
                arcToRelative(1.2f, 1.2f, 0f, false, false, 1.2f, -1.2f)
                close()
            }
        }
}
