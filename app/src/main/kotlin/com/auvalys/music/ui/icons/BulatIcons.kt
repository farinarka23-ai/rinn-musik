package com.auvalys.music.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The custom glyphs of the Bulat (round) family (spec 9.3), drawn for this app from the spec's descriptions: one pen,
 * 2.2 units on a 24 x 24 grid, round caps and joins. They sit next to Material Icons Rounded in places that define the
 * app's look (tabs, play, heart, queue, lyrics, search, download, check, plus, chevron, list / grid, music note).
 */
internal object BulatIcons {
    private const val PEN = 2.2f

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = PEN, pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    private fun ImageVector.Builder.solid(width: Float = PEN, pathBuilder: PathBuilder.() -> Unit) =
        path(
            fill = SolidColor(Color.Black),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder,
        )

    private fun ImageVector.Builder.fillOnly(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    /** Pitched roof, walls to 19.7 and a door opening 6 units wide rising to 15.6, as one closed outline. */
    private fun PathBuilder.house() {
        moveTo(12f, 4f)
        lineTo(20f, 11.4f)
        lineTo(20f, 19.7f)
        lineTo(15f, 19.7f)
        lineTo(15f, 15.6f)
        lineTo(9f, 15.6f)
        lineTo(9f, 19.7f)
        lineTo(4f, 19.7f)
        lineTo(4f, 11.4f)
        close()
    }

    val House: ImageVector by lazy { icon("bulat_house") { line { house() } } }

    /** The same house filled, with a 1.7 pen around it. */
    val HouseFilled: ImageVector by lazy { icon("bulat_house_filled") { solid(1.7f) { house() } } }

    private fun spines(width: Float, name: String) =
        icon(name) {
            line(width) {
                moveTo(4.6f, 4.8f)
                verticalLineTo(19.2f)
                moveTo(9.2f, 4.8f)
                verticalLineTo(19.2f)
                moveTo(13.8f, 4.8f)
                verticalLineTo(19.2f)
                moveTo(17.2f, 4.8f)
                lineTo(20.6f, 19.2f)
            }
        }

    /** Four book spines, the last one leaning (Pustaka); the selected tab uses a 3.2 pen. */
    val Spines: ImageVector by lazy { spines(PEN, "bulat_spines") }
    val SpinesHeavy: ImageVector by lazy { spines(3.2f, "bulat_spines_heavy") }

    val Magnifier: ImageVector by lazy {
        icon("bulat_search") {
            line {
                moveTo(17.4f, 11f)
                arcToRelative(6.4f, 6.4f, 0f, true, true, -12.8f, 0f)
                arcToRelative(6.4f, 6.4f, 0f, true, true, 12.8f, 0f)
                close()
                moveTo(15.9f, 15.9f)
                lineTo(20.4f, 20.4f)
            }
        }
    }

    val Compass: ImageVector by lazy {
        icon("bulat_compass") {
            line {
                moveTo(20.6f, 12f)
                arcToRelative(8.6f, 8.6f, 0f, true, true, -17.2f, 0f)
                arcToRelative(8.6f, 8.6f, 0f, true, true, 17.2f, 0f)
                close()
            }
            solid(1.4f) {
                moveTo(15.4f, 8.6f)
                lineTo(13.4f, 13.4f)
                lineTo(8.6f, 15.4f)
                lineTo(10.6f, 10.6f)
                close()
            }
        }
    }

    /** A filled triangle with round corners, 12.4 x 14.4 units, its left edge at 6.8. */
    val Play: ImageVector by lazy {
        icon("bulat_play") {
            solid {
                moveTo(7.9f, 5.9f)
                lineTo(18.1f, 12f)
                lineTo(7.9f, 18.1f)
                close()
            }
        }
    }

    private fun PathBuilder.heart() {
        moveTo(12f, 20f)
        curveTo(12f, 20f, 3.2f, 14.6f, 3.2f, 9.3f)
        curveTo(3.2f, 6.6f, 5.3f, 4.5f, 7.8f, 4.5f)
        curveTo(9.6f, 4.5f, 11.2f, 5.6f, 12f, 7.2f)
        curveTo(12.8f, 5.6f, 14.4f, 4.5f, 16.2f, 4.5f)
        curveTo(18.7f, 4.5f, 20.8f, 6.6f, 20.8f, 9.3f)
        curveTo(20.8f, 14.6f, 12f, 20f, 12f, 20f)
        close()
    }

    val Heart: ImageVector by lazy { icon("bulat_heart") { line { heart() } } }
    val HeartFilled: ImageVector by lazy { icon("bulat_heart_filled") { solid { heart() } } }

    /** Three lines with round bullets. */
    val Queue: ImageVector by lazy {
        icon("bulat_queue") {
            line(2.0f) {
                for (y in floatArrayOf(6f, 12f, 18f)) {
                    moveTo(8f, y)
                    lineTo(21f, y)
                }
            }
            fillOnly {
                for (y in floatArrayOf(6f, 12f, 18f)) {
                    moveTo(4.35f, y)
                    arcToRelative(1.25f, 1.25f, 0f, true, true, -2.5f, 0f)
                    arcToRelative(1.25f, 1.25f, 0f, true, true, 2.5f, 0f)
                    close()
                }
            }
        }
    }

    /** A rounded speech bubble (corner 2.8) with a tail at the lower left and two text lines. */
    val Lyrics: ImageVector by lazy {
        icon("bulat_lyrics") {
            line {
                moveTo(6.3f, 4f)
                horizontalLineTo(17.7f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, 2.8f, 2.8f)
                verticalLineTo(13.2f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, -2.8f, 2.8f)
                horizontalLineTo(10.2f)
                lineTo(6.6f, 19.6f)
                verticalLineTo(16f)
                horizontalLineTo(6.3f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, -2.8f, -2.8f)
                verticalLineTo(6.8f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, 2.8f, -2.8f)
                close()
                moveTo(7.6f, 8.4f)
                horizontalLineTo(16.4f)
                moveTo(7.6f, 11.8f)
                horizontalLineTo(13f)
            }
        }
    }

    /** Two oval heads (the right one higher), two stems and a beam slanting up to the right. */
    val Music: ImageVector by lazy {
        icon("bulat_music") {
            fillOnly {
                moveTo(9.3f, 17.6f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, -5.8f, 0f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, 5.8f, 0f)
                close()
                moveTo(19.7f, 15.8f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, -5.8f, 0f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, 5.8f, 0f)
                close()
            }
            line {
                moveTo(9.3f, 17.6f)
                verticalLineTo(6.6f)
                lineTo(19.7f, 4.6f)
                verticalLineTo(15.8f)
            }
        }
    }

    val Plus: ImageVector by lazy {
        icon("bulat_plus") {
            line {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }
    }

    val Check: ImageVector by lazy {
        icon("bulat_check") {
            line {
                moveTo(5f, 12.8f)
                lineTo(9.6f, 17.4f)
                lineTo(19f, 6.9f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        icon("bulat_chevron_right") {
            line {
                moveTo(9.1f, 6.2f)
                lineTo(14.9f, 12f)
                lineTo(9.1f, 17.8f)
            }
        }
    }

    /** An arrow (shaft 11 units, open head 9 units wide) pointing down onto a 15-unit baseline. */
    val Download: ImageVector by lazy {
        icon("bulat_download") {
            line {
                moveTo(12f, 3.5f)
                verticalLineTo(14.5f)
                moveTo(7.5f, 10f)
                lineTo(12f, 14.5f)
                lineTo(16.5f, 10f)
                moveTo(4.5f, 19.5f)
                horizontalLineTo(19.5f)
            }
        }
    }

    /** Four rounded squares (6 x 6, corner 2) with a 3-unit gap. */
    val Grid: ImageVector by lazy {
        icon("bulat_grid") {
            line {
                for (x in floatArrayOf(4.5f, 13.5f)) {
                    for (y in floatArrayOf(4.5f, 13.5f)) {
                        moveTo(x + 2f, y)
                        horizontalLineTo(x + 4f)
                        arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                        verticalLineTo(y + 4f)
                        arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                        horizontalLineTo(x + 2f)
                        arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                        verticalLineTo(y + 2f)
                        arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                        close()
                    }
                }
            }
        }
    }

    /** Three rows of a short dash and a 10-unit line. */
    val ListView: ImageVector by lazy {
        icon("bulat_list") {
            line {
                for (y in floatArrayOf(6f, 12f, 18f)) {
                    moveTo(4f, y)
                    lineTo(5f, y)
                    moveTo(10f, y)
                    lineTo(20f, y)
                }
            }
        }
    }
}

/**
 * The player dock's own glyphs (spec 7B.12): drawn on a 512 grid with a 40-unit round pen (about 2.2 dp at 28 dp),
 * the same in every icon family.
 */
internal object DockIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 28.dp, 28.dp, 512f, 512f).apply(block).build()

    private fun ImageVector.Builder.line(pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 40f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    private fun ImageVector.Builder.fillOnly(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    private fun PathBuilder.bubble() {
        moveTo(136f, 80f)
        horizontalLineTo(376f)
        arcToRelative(72f, 72f, 0f, false, true, 72f, 72f)
        verticalLineTo(296f)
        arcToRelative(72f, 72f, 0f, false, true, -72f, 72f)
        horizontalLineTo(216f)
        lineTo(116f, 448f)
        verticalLineTo(368f)
        arcToRelative(72f, 72f, 0f, false, true, -52f, -72f)
        verticalLineTo(152f)
        arcToRelative(72f, 72f, 0f, false, true, 72f, -72f)
        close()
    }

    private fun PathBuilder.quotes() {
        for (x in floatArrayOf(208f, 312f)) {
            moveTo(x + 26f, 204f)
            arcToRelative(26f, 26f, 0f, true, true, -52f, 0f)
            arcToRelative(26f, 26f, 0f, true, true, 52f, 0f)
            close()
        }
    }

    /** A rounded speech bubble with a tail at the lower left and two quote marks. */
    val Lyrics: ImageVector by lazy {
        icon("dock_lyrics") {
            line { bubble() }
            fillOnly { quotes() }
            line {
                moveTo(234f, 210f)
                quadTo(232f, 254f, 196f, 276f)
                moveTo(338f, 210f)
                quadTo(336f, 254f, 300f, 276f)
            }
        }
    }

    /** The filled bubble shown under the outline while the lyrics are open. */
    val LyricsFill: ImageVector by lazy { icon("dock_lyrics_fill") { fillOnly { bubble() } } }

    /** Three lines with round bullets on the left. */
    val Queue: ImageVector by lazy {
        icon("dock_queue") {
            line {
                for (y in floatArrayOf(128f, 256f, 384f)) {
                    moveTo(176f, y)
                    lineTo(448f, y)
                }
            }
            fillOnly {
                for (y in floatArrayOf(128f, 256f, 384f)) {
                    moveTo(126f, y)
                    arcToRelative(30f, 30f, 0f, true, true, -60f, 0f)
                    arcToRelative(30f, 30f, 0f, true, true, 60f, 0f)
                    close()
                }
            }
        }
    }

    /** A rounded square open at the top with an arrow up out of it. */
    val Share: ImageVector by lazy {
        icon("dock_share") {
            line {
                moveTo(176f, 192f)
                horizontalLineTo(144f)
                arcToRelative(48f, 48f, 0f, false, false, -48f, 48f)
                verticalLineTo(400f)
                arcToRelative(48f, 48f, 0f, false, false, 48f, 48f)
                horizontalLineTo(368f)
                arcToRelative(48f, 48f, 0f, false, false, 48f, -48f)
                verticalLineTo(240f)
                arcToRelative(48f, 48f, 0f, false, false, -48f, -48f)
                horizontalLineTo(336f)
                moveTo(256f, 64f)
                verticalLineTo(320f)
                moveTo(176f, 144f)
                lineTo(256f, 64f)
                lineTo(336f, 144f)
            }
        }
    }

    private fun PathBuilder.moon() {
        moveTo(424f, 318f)
        arcTo(184f, 184f, 0f, true, true, 194f, 88f)
        arcTo(152f, 152f, 0f, false, false, 424f, 318f)
        close()
    }

    /** A crescent moon. */
    val Moon: ImageVector by lazy { icon("dock_moon") { line { moon() } } }

    val MoonFill: ImageVector by lazy { icon("dock_moon_fill") { fillOnly { moon() } } }
}
