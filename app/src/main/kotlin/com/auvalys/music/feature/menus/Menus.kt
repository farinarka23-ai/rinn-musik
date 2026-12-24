package com.auvalys.music.feature.menus

import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ItemMenus
import com.auvalys.music.feature.library.toTrack
import com.auvalys.engine.model.MusicItem

/** Where a menu was opened from; it decides the extra rows ("Remove from playlist", "Remove from cache", ...). */
data class MenuContext(
    /** Opened on a row of this stored playlist ... */
    val playlistId: String? = null,
    /** ... at this position. */
    val playlistPosition: Int? = null,
    /** Opened in the Cached list. */
    val fromCache: Boolean = false,
    /** Opened on a play of the History screen (play_event id). */
    val historyEventId: Long? = null,
    /** Opened in the uploads list. */
    val uploads: Boolean = false,
    /** Opened on an online playlist page: "Select all" enters selection there. */
    val onSelectAll: (() -> Unit)? = null,
)

/**
 * Item menus. Every list calls [com.auvalys.music.core.feature.ItemMenus.open]; screens that know more about where
 * the item sits call [open] with a [MenuContext].
 */
object Menus {
    @Volatile private var pending: Pair<MusicItem, MenuContext>? = null

    fun install() {
        ItemMenus.sheet = { item, scope, dismiss -> ItemMenu(item, contextFor(item), scope, dismiss) }
    }

    fun open(item: MusicItem, context: MenuContext = MenuContext()) {
        pending = item to context
        ItemMenus.open(item)
    }

    fun openSong(song: SongEntity, context: MenuContext = MenuContext()) = open(song.toTrack(), context)

    /** The context given with [item], or none when another screen opened it through ItemMenus directly. */
    internal fun contextFor(item: MusicItem): MenuContext {
        val p = pending ?: return MenuContext()
        return if (p.first === item) p.second else MenuContext()
    }
}
