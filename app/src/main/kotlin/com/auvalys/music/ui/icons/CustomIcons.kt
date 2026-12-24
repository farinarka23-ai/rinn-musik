package com.auvalys.music.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The hand-drawn fallback set (24 x 24 grid, rounded strokes, filled transport controls). */
internal object CustomIcons {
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

    val Home =
        icon("home") {
            line {
                moveTo(4f, 10.5f)
                lineTo(12f, 4f)
                lineTo(20f, 10.5f)
                moveTo(6.2f, 9f)
                verticalLineTo(19f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineTo(10f)
                verticalLineTo(14.5f)
                horizontalLineTo(14f)
                verticalLineTo(20f)
                horizontalLineTo(16.8f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineTo(9f)
            }
        }

    val Search =
        icon("search") {
            line {
                moveTo(10.8f, 4.2f)
                arcToRelative(6.6f, 6.6f, 0f, true, true, 0f, 13.2f)
                arcToRelative(6.6f, 6.6f, 0f, true, true, 0f, -13.2f)
                close()
                moveTo(15.6f, 15.6f)
                lineTo(20f, 20f)
            }
        }

    val Library =
        icon("library") {
            line {
                moveTo(5f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(9.5f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(14f, 5.2f)
                lineTo(19f, 18.8f)
            }
        }

    val Back =
        icon("back") {
            line {
                moveTo(15f, 5f)
                lineTo(8f, 12f)
                lineTo(15f, 19f)
            }
        }

    val ChevronDown =
        icon("chevron_down") {
            line {
                moveTo(5.5f, 9f)
                lineTo(12f, 15.5f)
                lineTo(18.5f, 9f)
            }
        }

    val Close =
        icon("close") {
            line {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }

    val More =
        icon("more") {
            fill {
                for (y in listOf(5.5f, 12f, 18.5f)) {
                    moveTo(12f, y - 1.6f)
                    arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f)
                    arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f)
                    close()
                }
            }
        }

    val Play =
        icon("play") {
            fill {
                moveTo(8f, 5.2f)
                curveTo(8f, 4.4f, 8.9f, 3.9f, 9.6f, 4.3f)
                lineTo(19.2f, 10.6f)
                curveTo(19.9f, 11f, 19.9f, 12f, 19.2f, 12.4f)
                lineTo(9.6f, 18.7f)
                curveTo(8.9f, 19.1f, 8f, 18.6f, 8f, 17.8f)
                close()
            }
        }

    val Pause =
        icon("pause") {
            fill {
                moveTo(7.5f, 4.5f)
                horizontalLineTo(9.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(18.5f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                horizontalLineTo(7.5f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, -1f)
                verticalLineTo(5.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                close()
                moveTo(14.5f, 4.5f)
                horizontalLineTo(16.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(18.5f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                horizontalLineTo(14.5f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, -1f)
                verticalLineTo(5.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                close()
            }
        }

    val Next =
        icon("next") {
            fill {
                moveTo(5f, 6f)
                curveTo(5f, 5.2f, 5.9f, 4.8f, 6.5f, 5.3f)
                lineTo(14.2f, 11.2f)
                curveTo(14.7f, 11.6f, 14.7f, 12.4f, 14.2f, 12.8f)
                lineTo(6.5f, 18.7f)
                curveTo(5.9f, 19.2f, 5f, 18.8f, 5f, 18f)
                close()
                moveTo(17f, 5f)
                horizontalLineTo(18.2f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, 0.8f, 0.8f)
                verticalLineTo(18.2f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, -0.8f, 0.8f)
                horizontalLineTo(17f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, -0.8f, -0.8f)
                verticalLineTo(5.8f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, 0.8f, -0.8f)
                close()
            }
        }

    val Previous =
        icon("previous") {
            fill {
                moveTo(19f, 6f)
                curveTo(19f, 5.2f, 18.1f, 4.8f, 17.5f, 5.3f)
                lineTo(9.8f, 11.2f)
                curveTo(9.3f, 11.6f, 9.3f, 12.4f, 9.8f, 12.8f)
                lineTo(17.5f, 18.7f)
                curveTo(18.1f, 19.2f, 19f, 18.8f, 19f, 18f)
                close()
                moveTo(5.8f, 5f)
                horizontalLineTo(7f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, 0.8f, 0.8f)
                verticalLineTo(18.2f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, -0.8f, 0.8f)
                horizontalLineTo(5.8f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, -0.8f, -0.8f)
                verticalLineTo(5.8f)
                arcToRelative(0.8f, 0.8f, 0f, false, true, 0.8f, -0.8f)
                close()
            }
        }

    val Shuffle =
        icon("shuffle") {
            line {
                moveTo(4f, 7f)
                horizontalLineTo(7f)
                curveTo(11f, 7f, 13f, 17f, 17f, 17f)
                horizontalLineTo(20f)
                moveTo(4f, 17f)
                horizontalLineTo(7f)
                curveTo(8.6f, 17f, 9.8f, 15.4f, 10.8f, 13.5f)
                moveTo(13.2f, 10.5f)
                curveTo(14.2f, 8.6f, 15.4f, 7f, 17f, 7f)
                horizontalLineTo(20f)
                moveTo(17.5f, 4.5f)
                lineTo(20f, 7f)
                lineTo(17.5f, 9.5f)
                moveTo(17.5f, 14.5f)
                lineTo(20f, 17f)
                lineTo(17.5f, 19.5f)
            }
        }

    val Repeat =
        icon("repeat") {
            line {
                moveTo(17f, 4.5f)
                lineTo(19.5f, 7f)
                lineTo(17f, 9.5f)
                moveTo(19.5f, 7f)
                horizontalLineTo(8f)
                arcToRelative(3.5f, 3.5f, 0f, false, false, -3.5f, 3.5f)
                verticalLineTo(11.5f)
                moveTo(7f, 19.5f)
                lineTo(4.5f, 17f)
                lineTo(7f, 14.5f)
                moveTo(4.5f, 17f)
                horizontalLineTo(16f)
                arcToRelative(3.5f, 3.5f, 0f, false, false, 3.5f, -3.5f)
                verticalLineTo(12.5f)
            }
        }

    val RepeatOne =
        icon("repeat_one") {
            line {
                moveTo(17f, 4.5f)
                lineTo(19.5f, 7f)
                lineTo(17f, 9.5f)
                moveTo(19.5f, 7f)
                horizontalLineTo(8f)
                arcToRelative(3.5f, 3.5f, 0f, false, false, -3.5f, 3.5f)
                verticalLineTo(11.5f)
                moveTo(7f, 19.5f)
                lineTo(4.5f, 17f)
                lineTo(7f, 14.5f)
                moveTo(4.5f, 17f)
                horizontalLineTo(16f)
                arcToRelative(3.5f, 3.5f, 0f, false, false, 3.5f, -3.5f)
                verticalLineTo(12.5f)
                moveTo(11.2f, 10.8f)
                lineTo(12.4f, 10f)
                verticalLineTo(14f)
            }
        }

    val Queue =
        icon("queue") {
            line {
                moveTo(4f, 6f)
                horizontalLineTo(16f)
                moveTo(4f, 11f)
                horizontalLineTo(16f)
                moveTo(4f, 16f)
                horizontalLineTo(11f)
            }
            fill {
                moveTo(15f, 14.2f)
                curveTo(15f, 13.6f, 15.7f, 13.2f, 16.2f, 13.6f)
                lineTo(19.6f, 16f)
                curveTo(20f, 16.3f, 20f, 16.9f, 19.6f, 17.2f)
                lineTo(16.2f, 19.6f)
                curveTo(15.7f, 20f, 15f, 19.6f, 15f, 19f)
                close()
            }
        }

    val Radio =
        icon("radio") {
            line {
                moveTo(12f, 10.5f)
                arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, 3f)
                arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, -3f)
                close()
                moveTo(8.3f, 8.3f)
                arcToRelative(5.2f, 5.2f, 0f, false, false, 0f, 7.4f)
                moveTo(15.7f, 8.3f)
                arcToRelative(5.2f, 5.2f, 0f, false, true, 0f, 7.4f)
                moveTo(5.6f, 5.6f)
                arcToRelative(9f, 9f, 0f, false, false, 0f, 12.8f)
                moveTo(18.4f, 5.6f)
                arcToRelative(9f, 9f, 0f, false, true, 0f, 12.8f)
            }
        }

    val Settings =
        icon("settings") {
            line {
                moveTo(4f, 7f)
                horizontalLineTo(13f)
                moveTo(17f, 7f)
                horizontalLineTo(20f)
                moveTo(4f, 17f)
                horizontalLineTo(7f)
                moveTo(11f, 17f)
                horizontalLineTo(20f)
                moveTo(15f, 4.8f)
                arcToRelative(2.2f, 2.2f, 0f, true, true, 0f, 4.4f)
                arcToRelative(2.2f, 2.2f, 0f, true, true, 0f, -4.4f)
                close()
                moveTo(9f, 14.8f)
                arcToRelative(2.2f, 2.2f, 0f, true, true, 0f, 4.4f)
                arcToRelative(2.2f, 2.2f, 0f, true, true, 0f, -4.4f)
                close()
            }
        }

    val Lyrics =
        icon("lyrics") {
            line {
                moveTo(5f, 4.5f)
                horizontalLineTo(19f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f)
                verticalLineTo(15f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f)
                horizontalLineTo(10f)
                lineTo(6f, 20f)
                verticalLineTo(16.5f)
                horizontalLineTo(5f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f)
                verticalLineTo(6f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f)
                close()
                moveTo(7.5f, 9f)
                horizontalLineTo(16.5f)
                moveTo(7.5f, 12.5f)
                horizontalLineTo(13f)
            }
        }

    val Music =
        icon("music") {
            line {
                moveTo(9f, 17.5f)
                verticalLineTo(5.5f)
                lineTo(19f, 3.8f)
                verticalLineTo(15.8f)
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

    val Replay =
        icon("replay") {
            line {
                moveTo(5f, 12f)
                arcToRelative(7f, 7f, 0f, true, false, 2.05f, -4.95f)
                moveTo(4.5f, 4.5f)
                verticalLineTo(8.5f)
                horizontalLineTo(8.5f)
            }
            fill {
                moveTo(10.2f, 9.3f)
                curveTo(10.2f, 8.9f, 10.6f, 8.7f, 10.9f, 8.9f)
                lineTo(14.9f, 11.5f)
                curveTo(15.2f, 11.7f, 15.2f, 12.3f, 14.9f, 12.5f)
                lineTo(10.9f, 15.1f)
                curveTo(10.6f, 15.3f, 10.2f, 15.1f, 10.2f, 14.7f)
                close()
            }
        }

    val Blank =
        icon("blank") {
            line {
                moveTo(12f, 6f)
                arcToRelative(6f, 6f, 0f, true, true, 0f, 12f)
                arcToRelative(6f, 6f, 0f, true, true, 0f, -12f)
                close()
            }
        }
}
