package com.auvalys.music.feature.live

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of Dengar Bersama, on the app's 24 x 24 grid with its 1.9 stroke. */
internal object LiveIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, block: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block)

    /** One point sending to both sides: the same song on several phones. */
    val Listen: ImageVector by lazy {
        icon("live_listen") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 10f)
                arcToRelative(2f, 2f, 0f, true, true, 0f, 4f)
                arcToRelative(2f, 2f, 0f, true, true, 0f, -4f)
                close()
            }
            line {
                moveTo(8.2f, 8.2f)
                arcToRelative(5.4f, 5.4f, 0f, false, false, 0f, 7.6f)
                moveTo(15.8f, 8.2f)
                arcToRelative(5.4f, 5.4f, 0f, false, true, 0f, 7.6f)
                moveTo(5.2f, 5.2f)
                arcToRelative(9.6f, 9.6f, 0f, false, false, 0f, 13.6f)
                moveTo(18.8f, 5.2f)
                arcToRelative(9.6f, 9.6f, 0f, false, true, 0f, 13.6f)
            }
        }
    }

    /** The host's crown on a member circle. */
    val Crown: ImageVector by lazy {
        icon("live_crown") {
            path(fill = SolidColor(Color.Black), stroke = SolidColor(Color.Black), strokeLineWidth = 1.2f, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3.5f, 8f)
                lineTo(8f, 12f)
                lineTo(12f, 5f)
                lineTo(16f, 12f)
                lineTo(20.5f, 8f)
                lineTo(18.5f, 18f)
                horizontalLineTo(5.5f)
                close()
            }
        }
    }

    /** "Ikuti lagi": two arrows closing a circle. */
    val Follow: ImageVector by lazy {
        icon("live_follow") {
            line {
                moveTo(19f, 12f)
                arcToRelative(7f, 7f, 0f, true, true, -2.05f, -4.95f)
                moveTo(19f, 4.5f)
                verticalLineTo(8.5f)
                horizontalLineTo(15f)
            }
        }
    }
}
