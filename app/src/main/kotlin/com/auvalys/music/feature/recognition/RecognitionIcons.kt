package com.auvalys.music.feature.recognition

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of the recognition screens, in the style of the app's own set (24 grid, 1.9 rounded strokes). */
internal object RecognitionIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, pathBuilder: PathBuilder.() -> Unit) =
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder,
        )

    private fun ImageVector.Builder.fill(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    /** A microphone: rounded capsule, holder arc and stand. */
    val Mic =
        icon("recognition_mic") {
            fill {
                moveTo(12f, 3f)
                arcToRelative(3.2f, 3.2f, 0f, false, true, 3.2f, 3.2f)
                verticalLineTo(11.8f)
                arcToRelative(3.2f, 3.2f, 0f, false, true, -6.4f, 0f)
                verticalLineTo(6.2f)
                arcToRelative(3.2f, 3.2f, 0f, false, true, 3.2f, -3.2f)
                close()
            }
            line {
                moveTo(5.8f, 11.2f)
                arcToRelative(6.2f, 6.2f, 0f, false, false, 12.4f, 0f)
                moveTo(12f, 17.4f)
                verticalLineTo(20.5f)
                moveTo(9f, 20.5f)
                horizontalLineTo(15f)
            }
        }

    /** A clock with an arrow running back around it. */
    val History =
        icon("recognition_history") {
            line {
                moveTo(4.2f, 12f)
                arcToRelative(7.8f, 7.8f, 0f, true, false, 2.3f, -5.5f)
                moveTo(6.5f, 3.6f)
                verticalLineTo(6.5f)
                horizontalLineTo(9.4f)
                moveTo(12f, 8f)
                verticalLineTo(12.3f)
                lineTo(14.8f, 14.1f)
            }
        }

    val Trash =
        icon("recognition_trash") {
            line {
                moveTo(4.5f, 6.5f)
                horizontalLineTo(19.5f)
                moveTo(9.5f, 6.5f)
                verticalLineTo(4.8f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, 0.8f, -0.8f)
                horizontalLineTo(13.7f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, 0.8f, 0.8f)
                verticalLineTo(6.5f)
                moveTo(6.5f, 6.5f)
                lineTo(7.4f, 18.6f)
                arcToRelative(1.6f, 1.6f, 0f, false, false, 1.6f, 1.4f)
                horizontalLineTo(15f)
                arcToRelative(1.6f, 1.6f, 0f, false, false, 1.6f, -1.4f)
                lineTo(17.5f, 6.5f)
                moveTo(10.3f, 10.5f)
                verticalLineTo(16f)
                moveTo(13.7f, 10.5f)
                verticalLineTo(16f)
            }
        }

    /** Several lines struck through: "clear everything". */
    val ClearAll =
        icon("recognition_clear_all") {
            line {
                moveTo(4f, 7f)
                horizontalLineTo(16f)
                moveTo(4f, 12f)
                horizontalLineTo(12f)
                moveTo(4f, 17f)
                horizontalLineTo(9.5f)
                moveTo(14f, 13.5f)
                lineTo(20f, 19.5f)
                moveTo(20f, 13.5f)
                lineTo(14f, 19.5f)
            }
        }

    /** A beamed pair of notes. */
    val Note =
        icon("recognition_note") {
            line {
                moveTo(9f, 17.5f)
                verticalLineTo(5.5f)
                lineTo(19f, 3.8f)
                verticalLineTo(15.8f)
            }
            fill {
                moveTo(6.5f, 15f)
                arcToRelative(2.5f, 2.5f, 0f, true, true, 0f, 5f)
                arcToRelative(2.5f, 2.5f, 0f, true, true, 0f, -5f)
                close()
                moveTo(16.5f, 13.3f)
                arcToRelative(2.5f, 2.5f, 0f, true, true, 0f, 5f)
                arcToRelative(2.5f, 2.5f, 0f, true, true, 0f, -5f)
                close()
            }
        }
}
