package com.auvalys.music.feature.sync

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of the PC sync, drawn on the same 24 x 24 grid as the app's own set. */
internal object SyncIcons {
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

    /** A phone next to a PC screen. */
    val PhonePc =
        icon("sync_phone_pc") {
            line {
                // PC screen and stand
                moveTo(9.5f, 5f)
                horizontalLineTo(19.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f)
                verticalLineTo(13f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f)
                horizontalLineTo(12.5f)
                moveTo(15.5f, 14.5f)
                verticalLineTo(18.5f)
                moveTo(13f, 18.5f)
                horizontalLineTo(18f)
                // phone
                moveTo(4.5f, 9f)
                horizontalLineTo(8.5f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, 1.2f, 1.2f)
                verticalLineTo(18.8f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, -1.2f, 1.2f)
                horizontalLineTo(4.5f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, -1.2f, -1.2f)
                verticalLineTo(10.2f)
                arcToRelative(1.2f, 1.2f, 0f, false, true, 1.2f, -1.2f)
                close()
                moveTo(6f, 17.5f)
                horizontalLineTo(7f)
            }
        }

    /** A QR code's three corner squares and a dot. */
    val Qr =
        icon("sync_qr") {
            line {
                for ((x, y) in listOf(4f to 4f, 14f to 4f, 4f to 14f)) {
                    moveTo(x + 1f, y)
                    horizontalLineTo(x + 5f)
                    arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                    verticalLineTo(y + 5f)
                    arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                    horizontalLineTo(x + 1f)
                    arcToRelative(1f, 1f, 0f, false, true, -1f, -1f)
                    verticalLineTo(y + 1f)
                    arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                    close()
                }
                moveTo(14.5f, 14.5f)
                horizontalLineTo(16.5f)
                moveTo(19.5f, 14.5f)
                verticalLineTo(16.5f)
                moveTo(14.5f, 19.5f)
                horizontalLineTo(19.5f)
                moveTo(17f, 17f)
                verticalLineTo(17.1f)
            }
        }

    /** A sheet of paper with a clip: paste. */
    val Paste =
        icon("sync_paste") {
            line {
                moveTo(9f, 4.5f)
                horizontalLineTo(15f)
                verticalLineTo(6.5f)
                horizontalLineTo(9f)
                close()
                moveTo(15f, 5.5f)
                horizontalLineTo(17f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f)
                verticalLineTo(18.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f)
                horizontalLineTo(7f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f)
                verticalLineTo(7f)
                arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f)
                horizontalLineTo(9f)
                moveTo(9f, 11f)
                horizontalLineTo(15f)
                moveTo(9f, 14.5f)
                horizontalLineTo(13f)
            }
        }
}
