package com.auvalys.music.feature.playback

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of the playback and sound features, in the app's 24 x 24 rounded-stroke style. */
object PlaybackIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    private fun ImageVector.Builder.dot(x: Float, y: Float, r: Float) =
        path(fill = SolidColor(Color.Black)) {
            moveTo(x - r, y)
            arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
            arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
            close()
        }

    /** Sleep timer: a crescent moon. */
    val Sleep by lazy {
        icon("sleep") {
            line {
                moveTo(19.5f, 14.6f)
                arcTo(7.8f, 7.8f, 0f, false, true, 9.4f, 4.5f)
                arcTo(7.8f, 7.8f, 0f, true, false, 19.5f, 14.6f)
                close()
            }
        }
    }

    /** Equalizer: three sliders. */
    val Equalizer by lazy {
        icon("equalizer") {
            line {
                moveTo(6f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(12f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(18f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(4f, 14.5f)
                horizontalLineTo(8f)
                moveTo(10f, 8.5f)
                horizontalLineTo(14f)
                moveTo(16f, 12.5f)
                horizontalLineTo(20f)
            }
        }
    }

    /** Sound style: a wave with a spark. */
    val Style by lazy {
        icon("style") {
            line {
                moveTo(3.5f, 14f)
                curveTo(5.5f, 14f, 5.5f, 9f, 7.5f, 9f)
                curveTo(9.5f, 9f, 9.5f, 17f, 11.5f, 17f)
                curveTo(13.5f, 17f, 13.5f, 12f, 15.5f, 12f)
                moveTo(18.5f, 3.8f)
                verticalLineTo(8.2f)
                moveTo(16.3f, 6f)
                horizontalLineTo(20.7f)
            }
        }
    }

    /** Tempo and pitch: a speed gauge. */
    val Tempo by lazy {
        icon("tempo") {
            line {
                moveTo(4.6f, 16.8f)
                arcTo(8f, 8f, 0f, true, true, 19.4f, 16.8f)
                moveTo(12f, 14f)
                lineTo(15.8f, 9.2f)
            }
            dot(12f, 14.2f, 1.4f)
        }
    }

    /** The phone's own equalizer: sliders in a box. */
    val SystemEq by lazy {
        icon("system_eq") {
            line {
                moveTo(6f, 4f)
                horizontalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
                moveTo(9f, 8f)
                verticalLineTo(16f)
                moveTo(15f, 8f)
                verticalLineTo(16f)
                moveTo(7.6f, 13f)
                horizontalLineTo(10.4f)
                moveTo(13.6f, 10.5f)
                horizontalLineTo(16.4f)
            }
        }
    }

    /** Settings page: a speaker. */
    val Speaker by lazy {
        icon("speaker") {
            line {
                moveTo(4.5f, 9.5f)
                horizontalLineTo(8f)
                lineTo(12.5f, 5.5f)
                verticalLineTo(18.5f)
                lineTo(8f, 14.5f)
                horizontalLineTo(4.5f)
                close()
                moveTo(16f, 9f)
                arcToRelative(4.2f, 4.2f, 0f, false, true, 0f, 6f)
                moveTo(18.6f, 6.4f)
                arcToRelative(7.8f, 7.8f, 0f, false, true, 0f, 11.2f)
            }
        }
    }
}
