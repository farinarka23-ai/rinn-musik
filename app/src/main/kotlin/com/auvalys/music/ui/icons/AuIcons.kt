package com.auvalys.music.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector
import com.auvalys.music.feature.appearance.IconStyle

/**
 * Every in-app icon. Each one follows the chosen icon family (Round = Material Icons Rounded, Line = Lucide, iOS =
 * Ionicons); reading one inside a composable redraws it when the family changes. Transport controls are filled in every
 * family; previous / next are Rounded.SkipPrevious / SkipNext (triangle + bar) in Bulat (spec 9.2) and double triangles
 * in iOS. The Dynamic Island draws its own transport icons and does not use these.
 */
object AuIcons {
    private fun get(key: String, fallback: ImageVector?): ImageVector = IconFamily.get(key) { fallback ?: CustomIcons.Blank }

    /** Keys the Line and iOS sets do not draw fall back to the Bulat glyph instead of a blank. */
    private fun getOrRound(key: String): ImageVector = IconFamily.get(key) { RoundedData.get(key) ?: CustomIcons.Blank }

    val VolumeDown: ImageVector get() = getOrRound("volume_down")

    val ClearAll: ImageVector get() = getOrRound("clear_all")

    val Explicit: ImageVector get() = getOrRound("explicit")

    val Error: ImageVector get() = getOrRound("error")

    val FullscreenExit: ImageVector get() = getOrRound("fullscreen_exit")

    val PlaylistPlay: ImageVector get() = getOrRound("playlist_play")

    val CastConnected: ImageVector get() = getOrRound("cast_connected")

    val ArrowForward: ImageVector get() = getOrRound("arrow_forward")

    val Explore: ImageVector get() = getOrRound("explore")

    /** Bottom-bar icon of tab [index] (0 Home, 1 Search, 2 Library, 3 You). */
    fun tab(index: Int, selected: Boolean): ImageVector = IconFamily.tab(index, selected)

    val Cloud: ImageVector get() = get("cloud", null)

    val CloudOff: ImageVector get() = get("cloud_off", null)

    val CloudCheck: ImageVector get() = get("cloud_check", null)

    val Database: ImageVector get() = get("database", null)

    val TrendingUp: ImageVector get() = get("trending_up", null)

    val Upload: ImageVector get() = get("upload", null)

    val Edit: ImageVector get() = get("edit", null)

    val FileExport: ImageVector get() = get("file_export", null)

    val QueueAdd: ImageVector get() = get("queue_add", null)

    val Home: ImageVector get() = get("home", CustomIcons.Home)

    val Search: ImageVector get() = get("search", CustomIcons.Search)

    val Library: ImageVector get() = get("library", CustomIcons.Library)

    val You: ImageVector get() = get("you", null)

    val Settings: ImageVector get() = get("settings", CustomIcons.Settings)

    val Back: ImageVector get() = get("back", CustomIcons.Back)

    val ChevronDown: ImageVector get() = get("chevron_down", CustomIcons.ChevronDown)

    val ChevronUp: ImageVector get() = get("chevron_up", null)

    val ChevronRight: ImageVector get() = get("chevron_right", null)

    val Close: ImageVector get() = get("close", CustomIcons.Close)

    val More: ImageVector get() = get("more", CustomIcons.More)

    val MoreHoriz: ImageVector get() = get("more_horiz", null)

    val Shuffle: ImageVector get() = get("shuffle", CustomIcons.Shuffle)

    val Repeat: ImageVector get() = get("repeat", CustomIcons.Repeat)

    /** The song details sheet: bookmark (ID media), views, likes, dislikes, bitrate. */
    val Bookmark: ImageVector get() = getOrRound("bookmark")
    val Views: ImageVector get() = getOrRound("views")
    val ThumbUp: ImageVector get() = getOrRound("thumb_up")
    val ThumbDown: ImageVector get() = getOrRound("thumb_down")
    val Bitrate: ImageVector get() = getOrRound("bitrate")
    val AutoFix: ImageVector get() = getOrRound("auto_fix")

    /** List with a note ("Antrean persisten" and similar settings rows). */
    val QueueMusic: ImageVector get() = getOrRound("queue_music")

    val Queue: ImageVector get() = get("queue", CustomIcons.Queue)

    val Radio: ImageVector get() = get("radio", CustomIcons.Radio)

    val Lyrics: ImageVector get() = get("lyrics", CustomIcons.Lyrics)

    val Music: ImageVector get() = get("music", CustomIcons.Music)

    val Heart: ImageVector get() = get("heart", null)

    val HeartFilled: ImageVector get() = get("heart_filled", null)

    val Download: ImageVector get() = get("download", null)

    val Downloaded: ImageVector get() = get("downloaded", null)

    val Cast: ImageVector get() = get("cast", null)

    val Share: ImageVector get() = get("share", null)

    val Timer: ImageVector get() = get("timer", null)

    val Equalizer: ImageVector get() = get("equalizer", null)

    val Info: ImageVector get() = get("info", null)

    val Copy: ImageVector get() = get("copy", null)

    val Link: ImageVector get() = get("link", null)

    val Album: ImageVector get() = get("album", null)

    val Artist: ImageVector get() = get("artist", null)

    val PlaylistAdd: ImageVector get() = get("playlist_add", null)

    val Add: ImageVector get() = get("add", null)

    val Check: ImageVector get() = get("check", null)

    val Trash: ImageVector get() = get("trash", null)

    val Lock: ImageVector get() = get("lock", null)

    val Unlock: ImageVector get() = get("unlock", null)

    val Drag: ImageVector get() = get("drag", null)

    val Palette: ImageVector get() = get("palette", null)

    val Language: ImageVector get() = get("language", null)

    val Privacy: ImageVector get() = get("privacy", null)

    val Storage: ImageVector get() = get("storage", null)

    val Backup: ImageVector get() = get("backup", null)

    val Car: ImageVector get() = get("car", null)

    val Update: ImageVector get() = get("update", null)

    val Volume: ImageVector get() = get("volume", null)

    val VolumeOff: ImageVector get() = get("volume_off", null)

    val Speaker: ImageVector get() = get("speaker", null)

    val Bluetooth: ImageVector get() = get("bluetooth", null)

    val Fullscreen: ImageVector get() = get("fullscreen", null)

    val Video: ImageVector get() = get("video", null)

    val Mic: ImageVector get() = get("mic", null)

    val History: ImageVector get() = get("history", null)

    val Chart: ImageVector get() = get("chart", null)

    val Image: ImageVector get() = get("image", null)

    val Sparkles: ImageVector get() = get("sparkles", null)

    val Sun: ImageVector get() = get("sun", null)

    val Moon: ImageVector get() = get("moon", null)

    val Phone: ImageVector get() = get("phone", null)

    val Font: ImageVector get() = get("font", null)

    val Grid: ImageVector get() = get("grid", null)

    val ListView: ImageVector get() = get("list", null)

    val Warning: ImageVector get() = get("warning", null)

    val User: ImageVector get() = get("user", null)

    val Globe: ImageVector get() = get("globe", null)

    val Send: ImageVector get() = get("send", null)

    val Coffee: ImageVector get() = get("coffee", null)

    val Qr: ImageVector get() = get("qr", null)

    val Save: ImageVector get() = get("save", null)

    val EyeOff: ImageVector get() = get("eye_off", null)

    val Bug: ImageVector get() = get("bug", null)

    val Layers: ImageVector get() = get("layers", null)

    val Apps: ImageVector get() = get("apps", null)

    val Island: ImageVector get() = get("island", null)

    val Swipe: ImageVector get() = get("swipe", null)

    val Dock: ImageVector get() = get("dock", null)

    val Speed: ImageVector get() = get("speed", null)

    val PlaylistRemove: ImageVector get() = get("playlist_remove", null)

    val Pin: ImageVector get() = get("pin", null)

    val Bell: ImageVector get() = get("bell", null)

    val Offline: ImageVector get() = get("offline", null)

    val Crop: ImageVector get() = get("crop", null)

    val Contrast: ImageVector get() = get("contrast", null)

    val Bolt: ImageVector get() = get("bolt", null)

    val Scale: ImageVector get() = get("scale", null)

    val Tab: ImageVector get() = get("tab", null)

    val Droplet: ImageVector get() = get("droplet", null)

    val Flame: ImageVector get() = get("flame", null)

    val Hand: ImageVector get() = get("hand", null)

    val Star: ImageVector get() = get("star", null)

    val TextSize: ImageVector get() = get("text_size", null)

    val OpenExternal: ImageVector get() = get("open_external", null)

    val Logout: ImageVector get() = get("logout", null)

    val SeekBack: ImageVector get() = get("seek_back", null)

    val SeekForward: ImageVector get() = get("seek_forward", null)

    val Play: ImageVector get() = get("play", CustomIcons.Play)

    val Pause: ImageVector get() = get("pause", CustomIcons.Pause)

    val Next: ImageVector get() = if (IconFamily.style == IconStyle.IOS) OwnIcons.Forward else get("next", CustomIcons.Next)

    val Previous: ImageVector get() = if (IconFamily.style == IconStyle.IOS) OwnIcons.Backward else get("previous", CustomIcons.Previous)

    /** Ionicons has no "repeat one"; the iOS family uses the hand-drawn one. */
    val RepeatOne: ImageVector get() = if (IconFamily.style == IconStyle.IOS) CustomIcons.RepeatOne else get("repeat_one", CustomIcons.RepeatOne)

    /** Restart (the play button after the queue ended): Rounded.Replay in Bulat, the drawn one elsewhere. */
    val Replay: ImageVector get() = if (IconFamily.style == IconStyle.ROUND) RoundedData.get("replay") ?: CustomIcons.Replay else CustomIcons.Replay

    // settings rows (the old Auralys settings icons; Material Rounded where a family has no own shape)
    val GraphicEq: ImageVector get() = get("graphic_eq", null)
    val Drive: ImageVector get() = get("drive", null)
    val Wifi: ImageVector get() = get("wifi", null)
    val LinearScale: ImageVector get() = get("linear_scale", null)
    val FastForward: ImageVector get() = get("fast_forward", null)
    val SkipNext: ImageVector get() = get("skip_next", null)
    val TimeAuto: ImageVector get() = get("time_auto", null)
    val EventRepeat: ImageVector get() = get("event_repeat", null)
    val MoreTime: ImageVector get() = get("more_time", null)
    val TimerDown: ImageVector get() = get("timer_down", null)
    val AddCircle: ImageVector get() = get("add_circle", null)
    val Similar: ImageVector get() = get("similar", null)
    val Screenshot: ImageVector get() = get("screenshot", null)
    val Gradient: ImageVector get() = get("gradient", null)
    val SlowVideo: ImageVector get() = get("slow_video", null)
    val Location: ImageVector get() = get("location", null)
    val HideImage: ImageVector get() = get("hide_image", null)
    val Romanize: ImageVector get() = get("romanize", null)
    val HomeOutline: ImageVector get() = get("home_outline", null)
    val Key: ImageVector get() = get("key", null)
    val Tune: ImageVector get() = get("tune", null)
    val DiscoverTune: ImageVector get() = get("discover_tune", null)
    val DeleteHistory: ImageVector get() = get("delete_history", null)
    val SearchOff: ImageVector get() = get("search_off", null)
    val NavBar: ImageVector get() = get("nav_bar", null)
    val OfflinePin: ImageVector get() = get("offline_pin", null)
    val Cached: ImageVector get() = get("cached", null)
    val CloudUpload: ImageVector get() = get("cloud_upload", null)
    val Restore: ImageVector get() = get("restore", null)
    val Sync: ImageVector get() = get("sync", null)
    val ManageSearch: ImageVector get() = get("manage_search", null)
    val Security: ImageVector get() = get("security", null)
    val AndroidAuto: ImageVector get() = get("android_auto", null)
}
