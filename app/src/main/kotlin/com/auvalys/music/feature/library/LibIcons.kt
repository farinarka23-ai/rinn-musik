package com.auvalys.music.feature.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Icons of the library, playlists, menus, downloads and backup, drawn like [com.auvalys.music.ui.icons.AuIcons]. */
object LibIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, pathBuilder: PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    private fun ImageVector.Builder.fill(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    private fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        moveTo(x + r, y)
        horizontalLineTo(x + w - r)
        arcToRelative(r, r, 0f, false, true, r, r)
        verticalLineTo(y + h - r)
        arcToRelative(r, r, 0f, false, true, -r, r)
        horizontalLineTo(x + r)
        arcToRelative(r, r, 0f, false, true, -r, -r)
        verticalLineTo(y + r)
        arcToRelative(r, r, 0f, false, true, r, -r)
        close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx, cy - r)
        arcToRelative(r, r, 0f, true, true, 0f, 2 * r)
        arcToRelative(r, r, 0f, true, true, 0f, -2 * r)
        close()
    }

    private fun PathBuilder.heart() {
        moveTo(12f, 20f)
        curveTo(12f, 20f, 3.6f, 15f, 3.6f, 9.2f)
        curveTo(3.6f, 6.6f, 5.6f, 4.6f, 8.1f, 4.6f)
        curveTo(9.7f, 4.6f, 11.1f, 5.4f, 12f, 6.7f)
        curveTo(12.9f, 5.4f, 14.3f, 4.6f, 15.9f, 4.6f)
        curveTo(18.4f, 4.6f, 20.4f, 6.6f, 20.4f, 9.2f)
        curveTo(20.4f, 15f, 12f, 20f, 12f, 20f)
        close()
    }

    private val ownHeart = icon("heart") { line { heart() } }

    private val ownHeartFilled = icon("heart_filled") { fill { heart() } }

    private val ownDownload =
        icon("download") {
            line {
                moveTo(12f, 4f)
                verticalLineTo(15f)
                moveTo(7.5f, 10.5f)
                lineTo(12f, 15f)
                lineTo(16.5f, 10.5f)
                moveTo(5f, 19.5f)
                horizontalLineTo(19f)
            }
        }

    private val ownDownloaded =
        icon("downloaded") {
            line {
                circle(12f, 12f, 8.5f)
                moveTo(8.3f, 12.3f)
                lineTo(10.9f, 14.9f)
                lineTo(15.9f, 9.5f)
            }
        }

    private val ownUpload =
        icon("upload") {
            line {
                moveTo(12f, 15.5f)
                verticalLineTo(4.5f)
                moveTo(7.5f, 9f)
                lineTo(12f, 4.5f)
                lineTo(16.5f, 9f)
                moveTo(5f, 19.5f)
                horizontalLineTo(19f)
            }
        }

    private val ownPlaylistAdd =
        icon("playlist_add") {
            line {
                moveTo(4f, 6.5f)
                horizontalLineTo(15f)
                moveTo(4f, 11f)
                horizontalLineTo(15f)
                moveTo(4f, 15.5f)
                horizontalLineTo(10.5f)
                moveTo(17.5f, 13f)
                verticalLineTo(20f)
                moveTo(14f, 16.5f)
                horizontalLineTo(21f)
            }
        }

    val Playlist =
        icon("playlist") {
            line {
                moveTo(4f, 6.5f)
                horizontalLineTo(15f)
                moveTo(4f, 11f)
                horizontalLineTo(15f)
                moveTo(4f, 15.5f)
                horizontalLineTo(10f)
                moveTo(18.5f, 5.5f)
                verticalLineTo(16.5f)
            }
            line { circle(16.6f, 17f, 2f) }
        }

    private val ownEdit =
        icon("edit") {
            line {
                moveTo(4.5f, 19.5f)
                lineTo(5.3f, 15.6f)
                lineTo(15.3f, 5.6f)
                curveTo(16.1f, 4.8f, 17.4f, 4.8f, 18.2f, 5.6f)
                curveTo(19f, 6.4f, 19f, 7.7f, 18.2f, 8.5f)
                lineTo(8.2f, 18.5f)
                close()
                moveTo(13.8f, 7.1f)
                lineTo(16.7f, 10f)
            }
        }

    private val ownDelete =
        icon("delete") {
            line {
                moveTo(4.5f, 6.5f)
                horizontalLineTo(19.5f)
                moveTo(9.5f, 6.5f)
                verticalLineTo(4.8f)
                horizontalLineTo(14.5f)
                verticalLineTo(6.5f)
                moveTo(6.5f, 6.5f)
                lineTo(7.4f, 18.7f)
                curveTo(7.45f, 19.3f, 7.9f, 19.8f, 8.6f, 19.8f)
                horizontalLineTo(15.4f)
                curveTo(16.1f, 19.8f, 16.55f, 19.3f, 16.6f, 18.7f)
                lineTo(17.5f, 6.5f)
                moveTo(10.2f, 10.5f)
                verticalLineTo(16f)
                moveTo(13.8f, 10.5f)
                verticalLineTo(16f)
            }
        }

    private val ownShare =
        icon("share") {
            line {
                moveTo(12f, 14.5f)
                verticalLineTo(3.8f)
                moveTo(8f, 7.6f)
                lineTo(12f, 3.6f)
                lineTo(16f, 7.6f)
                moveTo(8.5f, 10.5f)
                horizontalLineTo(6.8f)
                curveTo(6.1f, 10.5f, 5.5f, 11.1f, 5.5f, 11.8f)
                verticalLineTo(18.7f)
                curveTo(5.5f, 19.4f, 6.1f, 20f, 6.8f, 20f)
                horizontalLineTo(17.2f)
                curveTo(17.9f, 20f, 18.5f, 19.4f, 18.5f, 18.7f)
                verticalLineTo(11.8f)
                curveTo(18.5f, 11.1f, 17.9f, 10.5f, 17.2f, 10.5f)
                horizontalLineTo(15.5f)
            }
        }

    private val ownPin =
        icon("pin") {
            line {
                moveTo(9f, 4.5f)
                horizontalLineTo(15f)
                moveTo(10f, 4.5f)
                verticalLineTo(9.5f)
                lineTo(7f, 13f)
                horizontalLineTo(17f)
                lineTo(14f, 9.5f)
                verticalLineTo(4.5f)
                moveTo(12f, 13f)
                verticalLineTo(20f)
            }
        }

    val Unpin =
        icon("unpin") {
            line {
                moveTo(9f, 4.5f)
                horizontalLineTo(15f)
                moveTo(10f, 4.5f)
                verticalLineTo(9.5f)
                lineTo(7f, 13f)
                horizontalLineTo(17f)
                lineTo(14f, 9.5f)
                verticalLineTo(4.5f)
                moveTo(12f, 13f)
                verticalLineTo(20f)
                moveTo(4.5f, 4.5f)
                lineTo(19.5f, 19.5f)
            }
        }

    private val ownGrid =
        icon("grid") {
            line {
                roundRect(4.5f, 4.5f, 6.3f, 6.3f, 1.3f)
                roundRect(13.2f, 4.5f, 6.3f, 6.3f, 1.3f)
                roundRect(4.5f, 13.2f, 6.3f, 6.3f, 1.3f)
                roundRect(13.2f, 13.2f, 6.3f, 6.3f, 1.3f)
            }
        }

    private val ownListView =
        icon("list_view") {
            line {
                moveTo(9f, 6.5f)
                horizontalLineTo(20f)
                moveTo(9f, 12f)
                horizontalLineTo(20f)
                moveTo(9f, 17.5f)
                horizontalLineTo(20f)
            }
            fill {
                circle(5f, 6.5f, 1.3f)
                circle(5f, 12f, 1.3f)
                circle(5f, 17.5f, 1.3f)
            }
        }

    val ArrowDown =
        icon("arrow_down") {
            line {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(6.5f, 13.5f)
                lineTo(12f, 19f)
                lineTo(17.5f, 13.5f)
            }
        }

    val ArrowUp =
        icon("arrow_up") {
            line {
                moveTo(12f, 19f)
                verticalLineTo(5f)
                moveTo(6.5f, 10.5f)
                lineTo(12f, 5f)
                lineTo(17.5f, 10.5f)
            }
        }

    private val ownCheck =
        icon("check") {
            line {
                moveTo(5f, 12.5f)
                lineTo(9.5f, 17f)
                lineTo(19f, 7f)
            }
        }

    val CheckCircle =
        icon("check_circle") {
            fill { circle(12f, 12f, 9f) }
            path(stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(8.2f, 12.3f)
                lineTo(10.8f, 14.9f)
                lineTo(15.8f, 9.5f)
            }
        }

    val Circle = icon("circle") { line { circle(12f, 12f, 8.5f) } }

    private val ownPlus =
        icon("plus") {
            line {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }

    private val ownPhone =
        icon("phone") {
            line {
                roundRect(6.5f, 3f, 11f, 18f, 2.2f)
                moveTo(10.5f, 17.8f)
                horizontalLineTo(13.5f)
            }
        }

    private val ownCloud =
        icon("cloud") {
            line {
                moveTo(7f, 18.5f)
                curveTo(4.6f, 18.5f, 3f, 16.8f, 3f, 14.8f)
                curveTo(3f, 12.7f, 4.7f, 11.1f, 6.7f, 11.1f)
                curveTo(7.3f, 8.3f, 9.4f, 6.5f, 12f, 6.5f)
                curveTo(14.9f, 6.5f, 17.1f, 8.6f, 17.4f, 11.3f)
                curveTo(19.4f, 11.5f, 21f, 13.1f, 21f, 15f)
                curveTo(21f, 17f, 19.4f, 18.5f, 17.4f, 18.5f)
                close()
            }
        }

    private val ownChart =
        icon("chart") {
            line {
                moveTo(5f, 20f)
                verticalLineTo(13f)
                moveTo(10f, 20f)
                verticalLineTo(8f)
                moveTo(15f, 20f)
                verticalLineTo(4f)
                moveTo(20f, 20f)
                verticalLineTo(11f)
            }
        }

    val Disc =
        icon("disc") {
            line {
                circle(12f, 12f, 8.5f)
                circle(12f, 12f, 2.4f)
            }
        }

    private val ownPerson =
        icon("person") {
            line {
                circle(12f, 8.4f, 3.6f)
                moveTo(5f, 19.5f)
                curveTo(5.8f, 16f, 8.6f, 14f, 12f, 14f)
                curveTo(15.4f, 14f, 18.2f, 16f, 19f, 19.5f)
            }
        }

    private val ownInfo =
        icon("info") {
            line {
                circle(12f, 12f, 8.5f)
                moveTo(12f, 11f)
                verticalLineTo(16.5f)
            }
            fill { circle(12f, 7.9f, 1.2f) }
        }

    val Refresh =
        icon("refresh") {
            line {
                moveTo(19f, 12f)
                arcToRelative(7f, 7f, 0f, true, true, -2.05f, -4.95f)
                moveTo(17.5f, 3.8f)
                verticalLineTo(7.6f)
                horizontalLineTo(13.7f)
            }
        }

    private val ownLock =
        icon("lock") {
            line {
                roundRect(5.5f, 10.5f, 13f, 9.5f, 2f)
                moveTo(8.5f, 10.5f)
                verticalLineTo(8f)
                arcToRelative(3.5f, 3.5f, 0f, false, true, 7f, 0f)
                verticalLineTo(10.5f)
            }
        }

    private val ownUnlock =
        icon("unlock") {
            line {
                roundRect(5.5f, 10.5f, 13f, 9.5f, 2f)
                moveTo(8.5f, 10.5f)
                verticalLineTo(8f)
                arcToRelative(3.5f, 3.5f, 0f, false, true, 6.8f, -1.2f)
            }
        }

    private val ownDragHandle =
        icon("drag_handle") {
            line {
                moveTo(5f, 9f)
                horizontalLineTo(19f)
                moveTo(5f, 15f)
                horizontalLineTo(19f)
            }
        }

    private val ownMic =
        icon("mic") {
            line {
                roundRect(9f, 3.5f, 6f, 10.5f, 3f)
                moveTo(6f, 11f)
                arcToRelative(6f, 6f, 0f, false, false, 12f, 0f)
                moveTo(12f, 17f)
                verticalLineTo(20.5f)
            }
        }

    private val ownExport =
        icon("export") {
            line {
                moveTo(14f, 3.5f)
                horizontalLineTo(7f)
                curveTo(6.2f, 3.5f, 5.5f, 4.2f, 5.5f, 5f)
                verticalLineTo(19f)
                curveTo(5.5f, 19.8f, 6.2f, 20.5f, 7f, 20.5f)
                horizontalLineTo(17f)
                curveTo(17.8f, 20.5f, 18.5f, 19.8f, 18.5f, 19f)
                verticalLineTo(8f)
                close()
                moveTo(14f, 3.5f)
                verticalLineTo(8f)
                horizontalLineTo(18.5f)
                moveTo(12f, 11f)
                verticalLineTo(17f)
                moveTo(9.5f, 14.5f)
                lineTo(12f, 17f)
                lineTo(14.5f, 14.5f)
            }
        }

    val Import =
        icon("import") {
            line {
                moveTo(14f, 3.5f)
                horizontalLineTo(7f)
                curveTo(6.2f, 3.5f, 5.5f, 4.2f, 5.5f, 5f)
                verticalLineTo(19f)
                curveTo(5.5f, 19.8f, 6.2f, 20.5f, 7f, 20.5f)
                horizontalLineTo(17f)
                curveTo(17.8f, 20.5f, 18.5f, 19.8f, 18.5f, 19f)
                verticalLineTo(8f)
                close()
                moveTo(14f, 3.5f)
                verticalLineTo(8f)
                horizontalLineTo(18.5f)
                moveTo(12f, 17f)
                verticalLineTo(11f)
                moveTo(9.5f, 13.5f)
                lineTo(12f, 11f)
                lineTo(14.5f, 13.5f)
            }
        }

    val InLibrary =
        icon("in_library") {
            line {
                moveTo(5f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(9.5f, 4.5f)
                verticalLineTo(13f)
                moveTo(13f, 16.5f)
                lineTo(15.4f, 19f)
                lineTo(20f, 13.8f)
            }
        }

    val LibraryAdd =
        icon("library_add") {
            line {
                moveTo(5f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(9.5f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(16.5f, 11f)
                verticalLineTo(19f)
                moveTo(12.5f, 15f)
                horizontalLineTo(20.5f)
            }
        }

    val Archive =
        icon("archive") {
            line {
                roundRect(4f, 4.5f, 16f, 4.5f, 1.2f)
                moveTo(5.5f, 9f)
                verticalLineTo(18.3f)
                curveTo(5.5f, 19f, 6f, 19.5f, 6.7f, 19.5f)
                horizontalLineTo(17.3f)
                curveTo(18f, 19.5f, 18.5f, 19f, 18.5f, 18.3f)
                verticalLineTo(9f)
                moveTo(10f, 12.5f)
                horizontalLineTo(14f)
            }
        }

    val Clock =
        icon("clock") {
            line {
                circle(12f, 12f, 8.5f)
                moveTo(12f, 7.5f)
                verticalLineTo(12f)
                lineTo(15f, 14f)
            }
        }

    private val ownStorage =
        icon("storage") {
            line {
                roundRect(4f, 5f, 16f, 14f, 2f)
                moveTo(4f, 12f)
                horizontalLineTo(20f)
            }
            fill {
                circle(16.5f, 8.5f, 1f)
                circle(16.5f, 15.5f, 1f)
            }
        }

    val Folder =
        icon("folder") {
            line {
                moveTo(3.5f, 7f)
                curveTo(3.5f, 6.2f, 4.2f, 5.5f, 5f, 5.5f)
                horizontalLineTo(9.2f)
                lineTo(11f, 7.5f)
                horizontalLineTo(19f)
                curveTo(19.8f, 7.5f, 20.5f, 8.2f, 20.5f, 9f)
                verticalLineTo(17.5f)
                curveTo(20.5f, 18.3f, 19.8f, 19f, 19f, 19f)
                horizontalLineTo(5f)
                curveTo(4.2f, 19f, 3.5f, 18.3f, 3.5f, 17.5f)
                close()
            }
        }

    private val ownImage =
        icon("image") {
            line {
                roundRect(4f, 4.5f, 16f, 15f, 2f)
                moveTo(4.5f, 17f)
                lineTo(9f, 12f)
                lineTo(12.5f, 15.5f)
                lineTo(15f, 13f)
                lineTo(19.5f, 17.5f)
            }
            line { circle(15f, 8.8f, 1.5f) }
        }

    val Remove =
        icon("remove") {
            line {
                circle(12f, 12f, 8.5f)
                moveTo(8f, 12f)
                horizontalLineTo(16f)
            }
        }

    val SelectAll =
        icon("select_all") {
            line {
                roundRect(4.5f, 4.5f, 15f, 15f, 2.5f)
                moveTo(8.3f, 12.3f)
                lineTo(10.9f, 14.9f)
                lineTo(15.9f, 9.5f)
            }
        }

    private val ownChevronRight =
        icon("chevron_right") {
            line {
                moveTo(9f, 5.5f)
                lineTo(15.5f, 12f)
                lineTo(9f, 18.5f)
            }
        }

    val Stream =
        icon("stream") {
            line {
                circle(12f, 12f, 8.5f)
                moveTo(7.5f, 9.5f)
                curveTo(10.5f, 8.6f, 13.8f, 8.9f, 16.6f, 10.4f)
                moveTo(8f, 12.6f)
                curveTo(10.4f, 12f, 13f, 12.3f, 15.4f, 13.4f)
                moveTo(8.6f, 15.5f)
                curveTo(10.4f, 15.1f, 12.4f, 15.3f, 14.2f, 16.1f)
            }
        }

    val Sort =
        icon("sort") {
            line {
                moveTo(4f, 7f)
                horizontalLineTo(20f)
                moveTo(7f, 12f)
                horizontalLineTo(17f)
                moveTo(10f, 17f)
                horizontalLineTo(14f)
            }
        }

    val Episode =
        icon("episode") {
            line {
                roundRect(4f, 5f, 16f, 14f, 2.5f)
            }
            fill {
                moveTo(10f, 9.2f)
                lineTo(15f, 12f)
                lineTo(10f, 14.8f)
                close()
            }
        }

    // the icons the chosen family also has follow it (Round = Material Rounded, Line = Lucide, iOS = Ionicons)
    val Heart: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("heart") { ownHeart }

    val HeartFilled: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("heart_filled") { ownHeartFilled }

    val Download: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("download") { ownDownload }

    val Downloaded: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("downloaded") { ownDownloaded }

    val Upload: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("upload") { ownUpload }

    val PlaylistAdd: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("playlist_add") { ownPlaylistAdd }

    val Edit: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("edit") { ownEdit }

    val Delete: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("trash") { ownDelete }

    val Share: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("share") { ownShare }

    val Pin: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("pin") { ownPin }

    val Grid: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("grid") { ownGrid }

    val ListView: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("list") { ownListView }

    val Check: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("check") { ownCheck }

    val Plus: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("add") { ownPlus }

    val Phone: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("phone") { ownPhone }

    val Cloud: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("cloud") { ownCloud }

    val Chart: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("chart") { ownChart }

    val Person: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("user") { ownPerson }

    val Info: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("info") { ownInfo }

    val Lock: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("lock") { ownLock }

    val Unlock: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("unlock") { ownUnlock }

    val DragHandle: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("drag") { ownDragHandle }

    val Mic: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("mic") { ownMic }

    val Export: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("file_export") { ownExport }

    val Image: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("image") { ownImage }

    val ChevronRight: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("chevron_right") { ownChevronRight }

    val Storage: ImageVector get() = com.auvalys.music.ui.icons.IconFamily.get("storage") { ownStorage }
}
