package com.auvalys.music.ui.screens.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Extra icons for the YouTube-area screens, drawn like [com.auvalys.music.ui.icons.AuIcons] (24 grid, 1.9 px rounded strokes). */
object YtIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, b: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = b)

    private fun ImageVector.Builder.fill(b: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = b)

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }

    private fun PathBuilder.heart() {
        moveTo(12f, 19.5f)
        curveTo(6.5f, 15.6f, 3.8f, 12.6f, 3.8f, 9.4f)
        curveTo(3.8f, 6.9f, 5.7f, 5f, 8.1f, 5f)
        curveTo(9.6f, 5f, 11f, 5.8f, 12f, 7.1f)
        curveTo(13f, 5.8f, 14.4f, 5f, 15.9f, 5f)
        curveTo(18.3f, 5f, 20.2f, 6.9f, 20.2f, 9.4f)
        curveTo(20.2f, 12.6f, 17.5f, 15.6f, 12f, 19.5f)
        close()
    }

    private val ownHeart = icon("heart") { line { heart() } }
    private val ownHeartFilled = icon("heart_filled") { fill { heart() } }

    private val ownMic =
        icon("mic") {
            line {
                moveTo(12f, 3.8f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, 2.8f, 2.8f)
                verticalLineTo(11.5f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, -5.6f, 0f)
                verticalLineTo(6.6f)
                arcToRelative(2.8f, 2.8f, 0f, false, true, 2.8f, -2.8f)
                close()
                moveTo(6.5f, 11f)
                arcToRelative(5.5f, 5.5f, 0f, false, false, 11f, 0f)
                moveTo(12f, 16.5f)
                verticalLineTo(20f)
            }
        }

    val Dice =
        icon("dice") {
            line {
                moveTo(6.5f, 4.5f)
                horizontalLineTo(17.5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(17.5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6.5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(6.5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
            }
            fill {
                circle(9f, 9f, 1.3f)
                circle(15f, 15f, 1.3f)
                circle(12f, 12f, 1.3f)
            }
        }

    private val ownHistory =
        icon("history") {
            line {
                moveTo(4.6f, 12f)
                arcToRelative(7.4f, 7.4f, 0f, true, false, 2.2f, -5.3f)
                moveTo(4.4f, 4.8f)
                verticalLineTo(8.4f)
                horizontalLineTo(8f)
                moveTo(12f, 8f)
                verticalLineTo(12.4f)
                lineTo(14.8f, 14.2f)
            }
        }

    val Clock =
        icon("clock") {
            line {
                circle(12f, 12f, 8f)
                moveTo(12f, 7.6f)
                verticalLineTo(12f)
                lineTo(15f, 14f)
            }
        }

    private val ownStats =
        icon("stats") {
            line {
                moveTo(5f, 19.5f)
                verticalLineTo(12f)
                moveTo(10f, 19.5f)
                verticalLineTo(5f)
                moveTo(15f, 19.5f)
                verticalLineTo(9f)
                moveTo(20f, 19.5f)
                verticalLineTo(14f)
            }
        }

    private val ownFlame =
        icon("flame") {
            fill {
                moveTo(12f, 2.8f)
                curveTo(12.6f, 6.2f, 17.8f, 8.4f, 17.8f, 14.2f)
                curveTo(17.8f, 18f, 15.2f, 21f, 12f, 21f)
                curveTo(8.8f, 21f, 6.2f, 18.3f, 6.2f, 14.8f)
                curveTo(6.2f, 11.8f, 8f, 10.2f, 9f, 8.6f)
                curveTo(9.4f, 10.4f, 10.2f, 11.4f, 11.2f, 11.8f)
                curveTo(10.6f, 8.6f, 11f, 5.4f, 12f, 2.8f)
                close()
            }
        }

    private val ownShare =
        icon("share") {
            line {
                moveTo(12f, 3.8f)
                verticalLineTo(14.5f)
                moveTo(8f, 7.6f)
                lineTo(12f, 3.8f)
                lineTo(16f, 7.6f)
                moveTo(7.5f, 10.5f)
                horizontalLineTo(6.2f)
                arcToRelative(1.4f, 1.4f, 0f, false, false, -1.4f, 1.4f)
                verticalLineTo(18.8f)
                arcToRelative(1.4f, 1.4f, 0f, false, false, 1.4f, 1.4f)
                horizontalLineTo(17.8f)
                arcToRelative(1.4f, 1.4f, 0f, false, false, 1.4f, -1.4f)
                verticalLineTo(11.9f)
                arcToRelative(1.4f, 1.4f, 0f, false, false, -1.4f, -1.4f)
                horizontalLineTo(16.5f)
            }
        }

    private val ownLink =
        icon("link") {
            line {
                moveTo(10.2f, 13.8f)
                arcToRelative(3.6f, 3.6f, 0f, false, false, 5.1f, 0f)
                lineTo(18.4f, 10.7f)
                arcToRelative(3.6f, 3.6f, 0f, false, false, -5.1f, -5.1f)
                lineTo(12f, 6.9f)
                moveTo(13.8f, 10.2f)
                arcToRelative(3.6f, 3.6f, 0f, false, false, -5.1f, 0f)
                lineTo(5.6f, 13.3f)
                arcToRelative(3.6f, 3.6f, 0f, false, false, 5.1f, 5.1f)
                lineTo(12f, 17.1f)
            }
        }

    private val ownCheck =
        icon("check") {
            line {
                moveTo(5f, 12.5f)
                lineTo(9.6f, 17f)
                lineTo(19f, 7.5f)
            }
        }

    private val ownPlus =
        icon("plus") {
            line {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }

    private val ownPerson =
        icon("person") {
            line {
                circle(12f, 8.2f, 3.6f)
                moveTo(4.8f, 20f)
                curveTo(5.6f, 16.2f, 8.4f, 14.4f, 12f, 14.4f)
                curveTo(15.6f, 14.4f, 18.4f, 16.2f, 19.2f, 20f)
            }
        }

    val Podcast =
        icon("podcast") {
            line {
                circle(12f, 10f, 2.2f)
                moveTo(7.3f, 14.6f)
                arcToRelative(6.6f, 6.6f, 0f, true, true, 9.4f, 0f)
                moveTo(12f, 14.5f)
                verticalLineTo(20.5f)
            }
        }

    val Grid =
        icon("grid") {
            line {
                for ((x, y) in listOf(4.5f to 4.5f, 13.5f to 4.5f, 4.5f to 13.5f, 13.5f to 13.5f)) {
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
            }
        }

    val Rows =
        icon("rows") {
            line {
                moveTo(5f, 6.5f)
                horizontalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
                moveTo(5f, 17.5f)
                horizontalLineTo(19f)
            }
        }

    val Pin =
        icon("pin") {
            line {
                moveTo(9f, 4f)
                horizontalLineTo(15f)
                moveTo(10f, 4f)
                verticalLineTo(9.5f)
                lineTo(7f, 13.5f)
                horizontalLineTo(17f)
                lineTo(14f, 9.5f)
                verticalLineTo(4f)
                moveTo(12f, 13.5f)
                verticalLineTo(20f)
            }
        }

    private val ownLogout =
        icon("logout") {
            line {
                moveTo(10f, 4.5f)
                horizontalLineTo(6.4f)
                arcToRelative(1.4f, 1.4f, 0f, false, false, -1.4f, 1.4f)
                verticalLineTo(18.1f)
                arcToRelative(1.4f, 1.4f, 0f, false, false, 1.4f, 1.4f)
                horizontalLineTo(10f)
                moveTo(10.5f, 12f)
                horizontalLineTo(19.5f)
                moveTo(16f, 8.5f)
                lineTo(19.5f, 12f)
                lineTo(16f, 15.5f)
            }
        }

    val Sync =
        icon("sync") {
            line {
                moveTo(18.5f, 9.5f)
                arcToRelative(7f, 7f, 0f, false, false, -12.6f, -1.6f)
                moveTo(5.5f, 14.5f)
                arcToRelative(7f, 7f, 0f, false, false, 12.6f, 1.6f)
                moveTo(5.5f, 4.5f)
                verticalLineTo(8.2f)
                horizontalLineTo(9.2f)
                moveTo(18.5f, 19.5f)
                verticalLineTo(15.8f)
                horizontalLineTo(14.8f)
            }
        }

    private val ownGlobe =
        icon("globe") {
            line {
                circle(12f, 12f, 8f)
                moveTo(4f, 12f)
                horizontalLineTo(20f)
                moveTo(12f, 4f)
                curveTo(9.6f, 6.4f, 9.6f, 17.6f, 12f, 20f)
                curveTo(14.4f, 17.6f, 14.4f, 6.4f, 12f, 4f)
            }
        }

    private val ownUpload =
        icon("upload") {
            line {
                moveTo(12f, 15.5f)
                verticalLineTo(4.5f)
                moveTo(8f, 8.5f)
                lineTo(12f, 4.5f)
                lineTo(16f, 8.5f)
                moveTo(5f, 15f)
                verticalLineTo(18f)
                arcToRelative(1.5f, 1.5f, 0f, false, false, 1.5f, 1.5f)
                horizontalLineTo(17.5f)
                arcToRelative(1.5f, 1.5f, 0f, false, false, 1.5f, -1.5f)
                verticalLineTo(15f)
            }
        }

    private val ownTrash =
        icon("trash") {
            line {
                moveTo(4.8f, 7f)
                horizontalLineTo(19.2f)
                moveTo(9.5f, 7f)
                verticalLineTo(4.8f)
                horizontalLineTo(14.5f)
                verticalLineTo(7f)
                moveTo(6.5f, 7f)
                lineTo(7.4f, 19f)
                arcToRelative(1.2f, 1.2f, 0f, false, false, 1.2f, 1.1f)
                horizontalLineTo(15.4f)
                arcToRelative(1.2f, 1.2f, 0f, false, false, 1.2f, -1.1f)
                lineTo(17.5f, 7f)
            }
        }

    /** The "fill the field" arrow of a suggestion row (points up and left). */
    val Fill =
        icon("fill") {
            line {
                moveTo(17.5f, 17.5f)
                lineTo(7f, 7f)
                moveTo(7f, 14f)
                verticalLineTo(7f)
                horizontalLineTo(14f)
            }
        }

    private val ownInfo =
        icon("info") {
            line {
                circle(12f, 12f, 8f)
                moveTo(12f, 11f)
                verticalLineTo(16.5f)
            }
            fill { circle(12f, 7.8f, 1.1f) }
        }

    private fun PathBuilder.bookmark() {
        moveTo(7f, 4.5f)
        horizontalLineTo(17f)
        verticalLineTo(19.5f)
        lineTo(12f, 15.8f)
        lineTo(7f, 19.5f)
        close()
    }

    val Bookmark = icon("bookmark") { line { bookmark() } }
    val BookmarkFilled = icon("bookmark_filled") { fill { bookmark() } }

    val Compass =
        icon("compass") {
            line {
                circle(12f, 12f, 8f)
                moveTo(15.2f, 8.8f)
                lineTo(13.4f, 13.4f)
                lineTo(8.8f, 15.2f)
                lineTo(10.6f, 10.6f)
                close()
            }
        }

    val Trophy =
        icon("trophy") {
            line {
                moveTo(8f, 4.5f)
                horizontalLineTo(16f)
                verticalLineTo(9.5f)
                arcToRelative(4f, 4f, 0f, false, true, -8f, 0f)
                close()
                moveTo(8f, 6.5f)
                horizontalLineTo(5f)
                arcToRelative(3f, 3f, 0f, false, false, 3.2f, 4f)
                moveTo(16f, 6.5f)
                horizontalLineTo(19f)
                arcToRelative(3f, 3f, 0f, false, true, -3.2f, 4f)
                moveTo(12f, 13.5f)
                verticalLineTo(17f)
                moveTo(8.5f, 19.5f)
                horizontalLineTo(15.5f)
            }
        }

    val Sparkle =
        icon("sparkle") {
            fill {
                moveTo(12f, 3.5f)
                curveTo(12.6f, 8.5f, 15.5f, 11.4f, 20.5f, 12f)
                curveTo(15.5f, 12.6f, 12.6f, 15.5f, 12f, 20.5f)
                curveTo(11.4f, 15.5f, 8.5f, 12.6f, 3.5f, 12f)
                curveTo(8.5f, 11.4f, 11.4f, 8.5f, 12f, 3.5f)
                close()
            }
        }

    private val ownEqualizer =
        icon("equalizer") {
            line {
                moveTo(6f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(12f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(18f, 4.5f)
                verticalLineTo(19.5f)
            }
            fill {
                circle(6f, 14f, 2.2f)
                circle(12f, 8.5f, 2.2f)
                circle(18f, 15.5f, 2.2f)
            }
        }

    private val ownDownload =
        icon("download") {
            line {
                moveTo(12f, 4.5f)
                verticalLineTo(15f)
                moveTo(8f, 11f)
                lineTo(12f, 15f)
                lineTo(16f, 11f)
                moveTo(5.5f, 19.5f)
                horizontalLineTo(18.5f)
            }
        }

    val Filter =
        icon("filter") {
            line {
                moveTo(4.5f, 6f)
                horizontalLineTo(19.5f)
                moveTo(7.5f, 12f)
                horizontalLineTo(16.5f)
                moveTo(10.5f, 18f)
                horizontalLineTo(13.5f)
            }
        }

    val Gallery =
        icon("gallery") {
            line {
                moveTo(5.5f, 4.5f)
                horizontalLineTo(18.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(18.5f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                horizontalLineTo(5.5f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, -1f)
                verticalLineTo(5.5f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                close()
                moveTo(4.5f, 16f)
                lineTo(9f, 11.5f)
                lineTo(13f, 15.5f)
                lineTo(15.5f, 13f)
                lineTo(19.5f, 17f)
            }
        }

    val Swap =
        icon("swap") {
            line {
                moveTo(4.5f, 8f)
                horizontalLineTo(18f)
                moveTo(15f, 5f)
                lineTo(18f, 8f)
                lineTo(15f, 11f)
                moveTo(19.5f, 16f)
                horizontalLineTo(6f)
                moveTo(9f, 13f)
                lineTo(6f, 16f)
                lineTo(9f, 19f)
            }
        }

    val Key =
        icon("key") {
            line {
                circle(8f, 12f, 3.5f)
                moveTo(11.5f, 12f)
                horizontalLineTo(20f)
                moveTo(17f, 12f)
                verticalLineTo(15f)
                moveTo(20f, 12f)
                verticalLineTo(14.5f)
            }
        }

    // the icons the chosen family also has follow it (Round = Material Rounded, Line = Lucide, iOS = Ionicons)
    val Heart: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("heart") { ownHeart }

    val HeartFilled: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("heart_filled") { ownHeartFilled }

    val Mic: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("mic") { ownMic }

    val History: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("history") { ownHistory }

    val Stats: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("chart") { ownStats }

    val Flame: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("flame") { ownFlame }

    val Share: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("share") { ownShare }

    val Link: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("link") { ownLink }

    val Check: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("check") { ownCheck }

    val Plus: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("add") { ownPlus }

    val Person: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("user") { ownPerson }

    val Logout: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("logout") { ownLogout }

    val Globe: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("globe") { ownGlobe }

    val Upload: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("upload") { ownUpload }

    val Trash: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("trash") { ownTrash }

    val Info: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("info") { ownInfo }

    val Equalizer: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("equalizer") { ownEqualizer }

    val Download: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("download") { ownDownload }
}
