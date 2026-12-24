package com.auvalys.music.feature.spotify

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Spotify's brand green, used for its mark and tile only. */
val SpotifyGreen = Color(0xFF1ED760)

/** Icons of the Spotify, import, animated cover and ambient features, drawn on the app's 24 x 24 grid. */
object ConnectIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    private fun ImageVector.Builder.fill(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    /**
     * A round mark with three curved bars (Spotify's sign), to name the service; the circle fills the whole box, as the
     * old app drew it next to the YouTube Music mark. Draw it with tint = Unspecified.
     */
    val SpotifyMark =
        icon("spotify_mark") {
            path(fill = SolidColor(SpotifyGreen)) {
                moveTo(12f, 0f)
                arcToRelative(12f, 12f, 0f, true, true, 0f, 24f)
                arcToRelative(12f, 12f, 0f, true, true, 0f, -24f)
                close()
            }
            path(stroke = SolidColor(Color(0xFF121212)), strokeLineWidth = 2.28f, strokeLineCap = StrokeCap.Round) {
                moveTo(5.52f, 8.64f)
                curveTo(9.84f, 7.32f, 14.88f, 7.68f, 18.72f, 9.72f)
            }
            path(stroke = SolidColor(Color(0xFF121212)), strokeLineWidth = 1.92f, strokeLineCap = StrokeCap.Round) {
                moveTo(6.24f, 12.36f)
                curveTo(9.72f, 11.4f, 13.92f, 11.76f, 17.28f, 13.44f)
            }
            path(stroke = SolidColor(Color(0xFF121212)), strokeLineWidth = 1.56f, strokeLineCap = StrokeCap.Round) {
                moveTo(6.96f, 15.84f)
                curveTo(9.72f, 15.24f, 13.08f, 15.48f, 15.72f, 16.8f)
            }
        }

    /** The same sign as an outline, for lists that tint their icons. */
    val SpotifyLine =
        icon("spotify_line") {
            line {
                moveTo(12f, 3f)
                arcToRelative(9f, 9f, 0f, true, true, 0f, 18f)
                arcToRelative(9f, 9f, 0f, true, true, 0f, -18f)
                close()
                moveTo(7.2f, 9.6f)
                curveTo(10.4f, 8.7f, 14f, 9f, 16.9f, 10.5f)
                moveTo(7.7f, 12.6f)
                curveTo(10.2f, 12f, 13.2f, 12.2f, 15.7f, 13.4f)
                moveTo(8.2f, 15.4f)
                curveTo(10.2f, 15f, 12.6f, 15.2f, 14.5f, 16.1f)
            }
        }

    val Link =
        icon("link") {
            line {
                moveTo(10f, 14f)
                lineTo(14f, 10f)
                moveTo(8.5f, 11.5f)
                lineTo(6.4f, 13.6f)
                arcToRelative(3.2f, 3.2f, 0f, false, false, 4.5f, 4.5f)
                lineTo(13f, 16f)
                moveTo(11f, 8f)
                lineTo(13.1f, 5.9f)
                arcToRelative(3.2f, 3.2f, 0f, false, true, 4.5f, 4.5f)
                lineTo(15.5f, 12.5f)
            }
        }

    val Paste =
        icon("paste") {
            line {
                moveTo(9f, 4.5f)
                horizontalLineTo(15f)
                verticalLineTo(7f)
                horizontalLineTo(9f)
                close()
                moveTo(15.5f, 5.5f)
                horizontalLineTo(17f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f)
                verticalLineTo(18.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f)
                horizontalLineTo(7f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f)
                verticalLineTo(7f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f)
                horizontalLineTo(8.5f)
            }
        }

    val Check =
        icon("check") {
            line {
                moveTo(5f, 12.5f)
                lineTo(9.8f, 17f)
                lineTo(19f, 7.5f)
            }
        }

    val Heart =
        icon("heart") {
            fill {
                moveTo(12f, 20f)
                curveTo(6f, 15.6f, 3.5f, 12.8f, 3.5f, 9.3f)
                curveTo(3.5f, 6.8f, 5.4f, 5f, 7.8f, 5f)
                curveTo(9.5f, 5f, 11f, 6f, 12f, 7.4f)
                curveTo(13f, 6f, 14.5f, 5f, 16.2f, 5f)
                curveTo(18.6f, 5f, 20.5f, 6.8f, 20.5f, 9.3f)
                curveTo(20.5f, 12.8f, 18f, 15.6f, 12f, 20f)
                close()
            }
        }

    /** Animated covers: a frame with a play mark and motion lines. */
    val Motion =
        icon("motion") {
            line {
                moveTo(6f, 4.5f)
                horizontalLineTo(18f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f)
                verticalLineTo(18f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f)
                horizontalLineTo(6f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f)
                verticalLineTo(6f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f)
                close()
            }
            fill {
                moveTo(10f, 9f)
                lineTo(15f, 12f)
                lineTo(10f, 15f)
                close()
            }
        }

    /** Ambient mode: a moon over a soft horizon. */
    val Ambient =
        icon("ambient") {
            line {
                moveTo(14.5f, 4.5f)
                arcToRelative(6.5f, 6.5f, 0f, true, false, 5f, 9.5f)
                arcToRelative(5f, 5f, 0f, false, true, -5f, -9.5f)
                close()
                moveTo(4f, 20f)
                horizontalLineTo(20f)
            }
        }

    val Alert =
        icon("alert") {
            line {
                moveTo(12f, 3.5f)
                arcToRelative(8.5f, 8.5f, 0f, true, true, 0f, 17f)
                arcToRelative(8.5f, 8.5f, 0f, true, true, 0f, -17f)
                close()
                moveTo(12f, 7.8f)
                verticalLineTo(12.8f)
            }
            fill {
                moveTo(12f, 15.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, 2.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, -2.2f)
                close()
            }
        }

    /** Music library note in a rounded square (Apple Music import). */
    val NoteSquare =
        icon("note_square") {
            line {
                moveTo(6.5f, 3.5f)
                horizontalLineTo(17.5f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, 3f)
                verticalLineTo(17.5f)
                arcToRelative(3f, 3f, 0f, false, true, -3f, 3f)
                horizontalLineTo(6.5f)
                arcToRelative(3f, 3f, 0f, false, true, -3f, -3f)
                verticalLineTo(6.5f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, -3f)
                close()
                moveTo(10.5f, 15.5f)
                verticalLineTo(8.2f)
                lineTo(15.5f, 7.3f)
                verticalLineTo(14.3f)
            }
            fill {
                moveTo(9f, 14f)
                arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f)
                arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f)
                close()
                moveTo(14f, 12.8f)
                arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f)
                arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f)
                close()
            }
        }

    val ChevronRight =
        icon("chevron_right") {
            line {
                moveTo(9.5f, 6f)
                lineTo(15.5f, 12f)
                lineTo(9.5f, 18f)
            }
        }
}
