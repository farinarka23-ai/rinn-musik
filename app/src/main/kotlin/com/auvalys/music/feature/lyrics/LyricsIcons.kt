package com.auvalys.music.feature.lyrics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of the lyrics screens, drawn on a 24 x 24 grid with 1.9 px rounded strokes like the rest of the app. */
internal object LyricsIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    private fun ImageVector.Builder.fill(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    val Expand =
        icon("lyrics_expand") {
            line {
                moveTo(4.5f, 9f); verticalLineTo(4.5f); horizontalLineTo(9f)
                moveTo(15f, 4.5f); horizontalLineTo(19.5f); verticalLineTo(9f)
                moveTo(19.5f, 15f); verticalLineTo(19.5f); horizontalLineTo(15f)
                moveTo(9f, 19.5f); horizontalLineTo(4.5f); verticalLineTo(15f)
            }
        }

    val Collapse =
        icon("lyrics_collapse") {
            line {
                moveTo(9f, 4.5f); verticalLineTo(9f); horizontalLineTo(4.5f)
                moveTo(19.5f, 9f); horizontalLineTo(15f); verticalLineTo(4.5f)
                moveTo(15f, 19.5f); verticalLineTo(15f); horizontalLineTo(19.5f)
                moveTo(4.5f, 15f); horizontalLineTo(9f); verticalLineTo(19.5f)
            }
        }

    val More =
        icon("lyrics_more") {
            fill {
                moveTo(6f, 10.4f); arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f); arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f); close()
                moveTo(12f, 10.4f); arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f); arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f); close()
                moveTo(18f, 10.4f); arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f); arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f); close()
            }
        }

    val Edit =
        icon("lyrics_edit") {
            line {
                moveTo(4.5f, 19.5f); lineTo(5.3f, 15.6f); lineTo(15.6f, 5.3f)
                arcToRelative(1.8f, 1.8f, 0f, false, true, 2.6f, 0f); lineTo(18.7f, 5.8f)
                arcToRelative(1.8f, 1.8f, 0f, false, true, 0f, 2.6f); lineTo(8.4f, 18.7f); close()
                moveTo(13.8f, 7.1f); lineTo(16.9f, 10.2f)
            }
        }

    val Refresh =
        icon("lyrics_refresh") {
            line {
                moveTo(19f, 12f); arcToRelative(7f, 7f, 0f, true, true, -2.05f, -4.95f)
                moveTo(19f, 4.5f); verticalLineTo(8f); horizontalLineTo(15.5f)
            }
        }

    val Search =
        icon("lyrics_search") {
            line {
                moveTo(10.8f, 4.2f); arcToRelative(6.6f, 6.6f, 0f, true, true, 0f, 13.2f); arcToRelative(6.6f, 6.6f, 0f, true, true, 0f, -13.2f); close()
                moveTo(15.6f, 15.6f); lineTo(20f, 20f)
            }
        }

    val Copy =
        icon("lyrics_copy") {
            line {
                moveTo(9f, 8.5f); horizontalLineTo(17.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f); verticalLineTo(18.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f); horizontalLineTo(9f); arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f)
                verticalLineTo(10f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); close()
                moveTo(5f, 15f); verticalLineTo(5.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); horizontalLineTo(15f)
            }
        }

    val Check = icon("lyrics_check") { line(2.2f) { moveTo(5f, 12.5f); lineTo(9.8f, 17f); lineTo(19f, 7f) } }

    val Close = icon("lyrics_close") { line { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) } }

    val Share =
        icon("lyrics_share") {
            line {
                moveTo(12f, 4f); verticalLineTo(14.5f)
                moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f)
                moveTo(6f, 12f); verticalLineTo(18.5f); arcToRelative(1.5f, 1.5f, 0f, false, false, 1.5f, 1.5f); horizontalLineTo(16.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, false, 1.5f, -1.5f); verticalLineTo(12f)
            }
        }

    val Timing =
        icon("lyrics_timing") {
            line {
                moveTo(12f, 4.5f); arcToRelative(8f, 8f, 0f, true, true, 0f, 16f); arcToRelative(8f, 8f, 0f, true, true, 0f, -16f); close()
                moveTo(12f, 8.5f); verticalLineTo(12.5f); lineTo(14.8f, 14.3f)
                moveTo(10f, 2.5f); horizontalLineTo(14f)
            }
        }

    val Translate =
        icon("lyrics_translate") {
            line {
                moveTo(4f, 6f); horizontalLineTo(13f); moveTo(8.5f, 4f); verticalLineTo(6f)
                moveTo(11f, 6f); curveTo(10.2f, 9.5f, 8f, 12.5f, 4.5f, 14.5f)
                moveTo(6.5f, 9f); curveTo(7.6f, 11f, 9.2f, 12.6f, 11.2f, 13.6f)
                moveTo(12.5f, 20f); lineTo(16.2f, 11f); lineTo(20f, 20f); moveTo(13.7f, 17.2f); horizontalLineTo(18.8f)
            }
        }

    val Person =
        icon("lyrics_person") {
            line {
                moveTo(12f, 4.5f); arcToRelative(3.5f, 3.5f, 0f, true, true, 0f, 7f); arcToRelative(3.5f, 3.5f, 0f, true, true, 0f, -7f); close()
                moveTo(5.5f, 19.5f); curveTo(6.2f, 16.2f, 8.8f, 14.3f, 12f, 14.3f); curveTo(15.2f, 14.3f, 17.8f, 16.2f, 18.5f, 19.5f)
            }
        }

    val Dots =
        icon("lyrics_dots") {
            fill {
                moveTo(5f, 10.5f); arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, 3f); arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, -3f); close()
                moveTo(12f, 10.5f); arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, 3f); arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, -3f); close()
                moveTo(19f, 10.5f); arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, 3f); arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, -3f); close()
            }
        }

    val Roman =
        icon("lyrics_roman") {
            line {
                moveTo(4f, 18f); lineTo(7.5f, 6f); lineTo(11f, 18f); moveTo(5.2f, 14f); horizontalLineTo(9.8f)
                moveTo(13.5f, 9f); horizontalLineTo(20f); moveTo(16.75f, 6f); verticalLineTo(9f)
                moveTo(19f, 9f); curveTo(18.4f, 12.5f, 16.5f, 15.6f, 13.5f, 18f)
            }
        }

    val Lock =
        icon("lyrics_lock") {
            line {
                moveTo(7f, 10.5f); horizontalLineTo(17f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f); verticalLineTo(18.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f); horizontalLineTo(7f); arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f)
                verticalLineTo(12f); arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); close()
                moveTo(8.5f, 10.5f); verticalLineTo(8f); arcToRelative(3.5f, 3.5f, 0f, false, true, 7f, 0f); verticalLineTo(10.5f)
            }
        }

    val ChevronDown = icon("lyrics_chevron_down") { line { moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f) } }

    val ChevronUp = icon("lyrics_chevron_up") { line { moveTo(6f, 14.5f); lineTo(12f, 8.5f); lineTo(18f, 14.5f) } }

    val Synced =
        icon("lyrics_synced") {
            line {
                moveTo(4f, 7f); horizontalLineTo(14f); moveTo(4f, 12f); horizontalLineTo(11f); moveTo(4f, 17f); horizontalLineTo(9f)
                moveTo(17f, 11f); arcToRelative(3.5f, 3.5f, 0f, true, true, 0f, 7f); arcToRelative(3.5f, 3.5f, 0f, true, true, 0f, -7f); close()
                moveTo(17f, 12.8f); verticalLineTo(14.6f); lineTo(18.2f, 15.4f)
            }
        }
}
