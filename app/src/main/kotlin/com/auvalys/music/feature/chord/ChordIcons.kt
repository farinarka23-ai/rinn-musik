package com.auvalys.music.feature.chord

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.auvalys.music.feature.appearance.IconStyle
import com.auvalys.music.ui.icons.IconFamily

/**
 * The guitar of the Chord button, drawn for this app in each in-app icon family: an acoustic guitar leaning to the
 * right (headstock top right). Bulat: a solid body with the sound hole cut out, like the filled Material Rounded
 * glyphs next to it; Garis: a 2-unit round-cap outline, like Lucide; iOS: a 1.5-unit outline with tuning pegs, like
 * Ionicons. All on the 24 x 24 grid, drawn upright and turned 45 degrees about the centre.
 */
internal object ChordIcons {
    /** The guitar in the chosen family (reading it in a composable follows family changes). */
    val guitar: ImageVector
        get() =
            when (IconFamily.style) {
                IconStyle.ROUND -> bulat
                IconStyle.LINE -> garis
                IconStyle.IOS -> ios
            }

    private val ink = SolidColor(Color.Black)

    /** The body outline, upright: upper bout, waist, lower bout, closed. */
    private fun PathBuilder.body() {
        moveTo(12f, 10.4f)
        curveTo(14.2f, 10.4f, 15.6f, 11.4f, 15.6f, 12.9f)
        curveTo(15.6f, 13.9f, 14.7f, 14.4f, 14.7f, 15.2f)
        curveTo(14.7f, 16f, 16.7f, 16.8f, 16.7f, 18.8f)
        curveTo(16.7f, 21.2f, 14.6f, 22.8f, 12f, 22.8f)
        curveTo(9.4f, 22.8f, 7.3f, 21.2f, 7.3f, 18.8f)
        curveTo(7.3f, 16.8f, 9.3f, 16f, 9.3f, 15.2f)
        curveTo(9.3f, 14.4f, 8.4f, 13.9f, 8.4f, 12.9f)
        curveTo(8.4f, 11.4f, 9.8f, 10.4f, 12f, 10.4f)
        close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        close()
    }

    private fun build(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .apply { group(rotate = 45f, pivotX = 12f, pivotY = 12f) { block() } }
            .build()

    private val bulat: ImageVector by lazy {
        build("chord_guitar_bulat") {
            // body with the sound hole and the bridge cut out
            path(fill = ink, pathFillType = PathFillType.EvenOdd) {
                body()
                circle(12f, 17.3f, 1.75f)
                moveTo(10.5f, 19.8f)
                horizontalLineTo(13.5f)
                verticalLineTo(20.75f)
                horizontalLineTo(10.5f)
                close()
            }
            // neck and headstock, solid with round ends
            path(fill = ink) {
                moveTo(11.05f, 4.6f)
                horizontalLineTo(12.95f)
                verticalLineTo(10.9f)
                horizontalLineTo(11.05f)
                close()
                moveTo(10.9f, 1.2f)
                horizontalLineTo(13.1f)
                arcTo(0.9f, 0.9f, 0f, false, true, 14f, 2.1f)
                verticalLineTo(4.1f)
                arcTo(0.9f, 0.9f, 0f, false, true, 13.1f, 5f)
                horizontalLineTo(10.9f)
                arcTo(0.9f, 0.9f, 0f, false, true, 10f, 4.1f)
                verticalLineTo(2.1f)
                arcTo(0.9f, 0.9f, 0f, false, true, 10.9f, 1.2f)
                close()
            }
        }
    }

    private val garis: ImageVector by lazy {
        build("chord_guitar_garis") {
            path(stroke = ink, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                body()
            }
            path(stroke = ink, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                circle(12f, 17.2f, 1.5f)
                // neck into the headstock
                moveTo(12f, 10.4f)
                verticalLineTo(4.6f)
                moveTo(10.9f, 1.6f)
                horizontalLineTo(13.1f)
                verticalLineTo(4.6f)
                horizontalLineTo(10.9f)
                close()
                // bridge
                moveTo(10.6f, 20.3f)
                horizontalLineTo(13.4f)
            }
        }
    }

    private val ios: ImageVector by lazy {
        build("chord_guitar_ios") {
            path(stroke = ink, strokeLineWidth = 1.5f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                body()
            }
            path(stroke = ink, strokeLineWidth = 1.5f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                circle(12f, 17.2f, 1.6f)
                moveTo(12f, 10.4f)
                verticalLineTo(5f)
                // headstock with its four pegs
                moveTo(11.1f, 1.4f)
                horizontalLineTo(12.9f)
                arcTo(0.6f, 0.6f, 0f, false, true, 13.5f, 2f)
                verticalLineTo(4.4f)
                arcTo(0.6f, 0.6f, 0f, false, true, 12.9f, 5f)
                horizontalLineTo(11.1f)
                arcTo(0.6f, 0.6f, 0f, false, true, 10.5f, 4.4f)
                verticalLineTo(2f)
                arcTo(0.6f, 0.6f, 0f, false, true, 11.1f, 1.4f)
                close()
                moveTo(10.5f, 2.4f)
                horizontalLineTo(9.6f)
                moveTo(10.5f, 4f)
                horizontalLineTo(9.6f)
                moveTo(13.5f, 2.4f)
                horizontalLineTo(14.4f)
                moveTo(13.5f, 4f)
                horizontalLineTo(14.4f)
                // bridge
                moveTo(10.7f, 20.2f)
                horizontalLineTo(13.3f)
            }
        }
    }
}
