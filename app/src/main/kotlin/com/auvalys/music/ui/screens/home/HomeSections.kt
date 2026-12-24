package com.auvalys.music.ui.screens.home

import com.auvalys.music.core.db.PinEntity
import com.auvalys.music.feature.explore.ContentFilter
import com.auvalys.music.feature.menus.Pins
import com.auvalys.music.ui.screens.common.thumbsOf
import com.auvalys.engine.model.Album
import com.auvalys.engine.model.Artist
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.MusicItem
import com.auvalys.engine.model.Playlist
import com.auvalys.engine.model.Track
import kotlin.random.Random

/** Turns Home's data into the ordered sections the page draws (3.3, 3.4). */
internal object HomeSections {
    /** A pin as the item it stands for; [DialItem.localPlaylistId] for local playlists. */
    fun pinItem(p: PinEntity): DialItem {
        val thumbs = thumbsOf(p.thumbnailUrl)
        val item: MusicItem =
            when (p.type) {
                Pins.SONG -> Track(p.targetId, p.title, listOfNotNull(p.subtitle?.let { ArtistRef(it) }), thumbnails = thumbs, explicit = p.explicit)
                Pins.ALBUM -> Album(p.targetId, p.title, listOfNotNull(p.subtitle?.let { ArtistRef(it) }), thumbnails = thumbs)
                Pins.ARTIST -> Artist(p.targetId, p.title, thumbs)
                else -> Playlist(p.targetId, p.title, p.subtitle?.let { ArtistRef(it) }, thumbs, isPodcast = p.targetId.startsWith("MPSP"))
            }
        return DialItem(p.id, item, pinned = true, localPlaylistId = p.targetId.takeIf { p.type == Pins.LOCAL_PLAYLIST })
    }

    fun build(content: HomeContent, pins: List<PinEntity>, filter: ContentFilter, randomOrder: Boolean, seed: Long): List<Sec> {
        val out = ArrayList<Pair<Double, Sec>>()
        val rnd = Random(seed)
        fun weight(kind: SecKind, tier: Int, index: Int = 0): Double =
            if (!randomOrder) {
                HomeLayout.weight(kind, index)
            } else {
                when (tier) {
                    1 -> 300 + rnd.nextDouble() * 600
                    2 -> 200 + rnd.nextDouble() * 500
                    else -> 50 + rnd.nextDouble() * 100
                }
            }

        // Your go-tos: pins, then keep going, picked for you, then the YouTube home items; 27 at most, no repeats
        val dial = LinkedHashMap<String, DialItem>()
        for (p in pins) dial.putIfAbsent(itemId(pinItem(p).item), pinItem(p))
        val pool = content.keepGoing + content.quick + content.youtube.flatMap { it.shelf.items }
        for (item in filter.apply(pool)) {
            if (dial.size >= 27) break
            dial.putIfAbsent(itemId(item), DialItem(itemId(item), item, pinned = false, localPlaylistId = null))
        }
        if (dial.isNotEmpty()) out += weight(SecKind.DIAL, 1) to Sec("dial", SecKind.DIAL, dial = dial.values.take(27))

        val quick = filter.apply(content.quick).filter { !(filter.hideVideo && it.isVideo) }
        if (quick.isNotEmpty()) out += weight(SecKind.QUICK, 1) to Sec("quick", SecKind.QUICK, tracks = quick)
        val fresh = content.fresh.filter { filter.keep(it.track) }
        if (fresh.isNotEmpty()) out += weight(SecKind.FRESH, 1) to Sec("fresh", SecKind.FRESH, fresh = fresh)
        val keep = filter.apply(content.keepGoing)
        if (keep.isNotEmpty()) out += weight(SecKind.KEEP, 2) to Sec("keep", SecKind.KEEP, items = keep, bigCards = keep.size >= 3)
        val mixes = filter.apply(content.mixes)
        if (mixes.isNotEmpty()) out += weight(SecKind.MIXES, 2) to Sec("mixes", SecKind.MIXES, items = mixes)
        val forgotten = filter.apply(content.forgotten)
        if (forgotten.isNotEmpty()) out += weight(SecKind.FORGOTTEN, 2) to Sec("forgotten", SecKind.FORGOTTEN, tracks = forgotten)
        if (content.community.isNotEmpty()) out += weight(SecKind.COMMUNITY, 2) to Sec("community", SecKind.COMMUNITY, community = content.community)
        content.moreLike.forEachIndexed { i, row ->
            val items = filter.apply(row.items)
            if (items.isNotEmpty()) out += weight(SecKind.MORE_LIKE, 3, i) to Sec("more:" + row.key, SecKind.MORE_LIKE, items = items, seed = row.seed)
        }
        out += youtube(content.youtube, filter).mapIndexed { i, s -> weight(s.kind, 3, i) to s }
        if (content.moods.isNotEmpty()) out += weight(SecKind.MOODS, 3) to Sec("moods", SecKind.MOODS, moods = content.moods)
        // stable: equal weights keep the order they were added in
        return out.sortedByDescending { it.first }.map { it.second }
    }

    /**
     * YouTube's own shelves: song-only shelves as song grids; every other shelf as a row of square tiles, or of 16:9 cards
     * when it holds only music videos.
     */
    fun youtube(shelves: List<YtShelf>, filter: ContentFilter): List<Sec> =
        shelves.mapNotNull { ys ->
            val items = filter.apply(ys.shelf.items)
            if (items.isEmpty()) return@mapNotNull null
            val shelf = ys.shelf.copy(items = items)
            val tracks = items.filterIsInstance<Track>()
            when {
                tracks.size == items.size && tracks.none { it.isVideo } -> Sec(ys.key, SecKind.YT_SONGS, items = items, tracks = tracks, shelf = shelf)
                tracks.size == items.size && tracks.all { it.isVideo && !it.isEpisode } -> Sec(ys.key, SecKind.YT_CARDS, items = items, tracks = tracks, shelf = shelf, wide = true)
                else -> Sec(ys.key, SecKind.YT_CARDS, items = items, tracks = tracks, shelf = shelf)
            }
        }
}
