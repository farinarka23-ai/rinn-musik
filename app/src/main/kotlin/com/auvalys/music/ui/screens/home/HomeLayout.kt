package com.auvalys.music.ui.screens.home

import androidx.compose.runtime.Immutable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sizes of the Beranda catalog for one page width (visual spec 2.14), all in dp. Every shelf starts at the same leading
 * inset and its cards are sized so the next card peeks in by the same amount.
 */
@Immutable
data class HomeMetrics(
    /** Width of the page. */
    val width: Float,
    /** Side of a standard square tile (albums, playlists, artists, songs in a card row). */
    val tile: Float,
    /** Width of a 16:9 video card: exactly two tiles and the gap between them. */
    val wide: Float,
    /** Width of a "Lanjutkan" card (its cover is square, the text panel sits under it). */
    val feature: Float,
    /** Width of a "Temuan hari ini" card. */
    val hero: Float,
    /** Height of a "Temuan hari ini" card. */
    val heroHeight: Float,
    /** Width of one column of a song grid. */
    val songColumn: Float,
    /** Width of one column of the mood grid. */
    val mood: Float,
    /** Columns, rows and cell side of the "Andalan kamu" pages. */
    val dialColumns: Int,
    val dialRows: Int,
    val dialCell: Float,
)

/** The numbers of the Beranda catalog grid (visual spec 2.14); pure, so they are unit tested. */
object HomeLayout {
    /** The one leading (and trailing) inset of every header, shelf and grid. */
    const val INSET = 20f

    /** Space between two cards of a shelf (and between the columns of a grid). */
    const val GAP = 12f

    /** How much of the next card shows at the right edge when a shelf rests. */
    const val PEEK = 28f

    /** Space above a section title (the rhythm between two sections). */
    const val SECTION_TOP = 28f

    /** Space between a section title and its shelf. */
    const val HEADER_BOTTOM = 12f

    /** Height of one row of a song grid. */
    const val SONG_ROW = 64f

    /** Rows of the song grids ("Pilihan untuk kamu", "Lama tidak diputar", YouTube song shelves). */
    const val SONG_ROWS = 3

    /** Rows of the mood grid and the height of one mood tile. */
    const val MOOD_ROWS = 3
    const val MOOD_HEIGHT = 52f
    const val MOOD_GAP = 10f

    /** Space between the rows of "Andalan kamu". */
    const val DIAL_ROW_GAP = 14f

    /** Target widths the card counts are rounded from. */
    private const val TILE_TARGET = 150f
    private const val SONG_TARGET = 340f
    private const val MOOD_TARGET = 150f

    fun metrics(widthDp: Float): HomeMetrics {
        val w = max(widthDp, 280f)
        val tile = cardWidth(w, TILE_TARGET, 2)
        val feature = ((w - INSET) / 1.62f).coerceIn(176f, 264f)
        val hero = min(w - INSET - GAP - 40f, 380f)
        val dialColumns = max(3, floor((w - 2 * INSET) / 160f).toInt())
        val dialRows =
            when {
                dialColumns >= 6 -> 1
                dialColumns >= 4 -> 2
                else -> 3
            }
        return HomeMetrics(
            width = w,
            tile = tile,
            wide = tile * 2 + GAP,
            feature = feature,
            hero = hero,
            heroHeight = hero * 1.25f,
            songColumn = cardWidth(w, SONG_TARGET, 1),
            mood = cardWidth(w, MOOD_TARGET, 2),
            dialColumns = dialColumns,
            dialRows = dialRows,
            dialCell = (w - 2 * INSET - GAP * (dialColumns - 1)) / dialColumns,
        )
    }

    /**
     * Width of the cards of a shelf: as many whole cards of about [target] as fit (at least [minCount]) after the inset,
     * each followed by the gap, so the next card always peeks in by [PEEK].
     */
    fun cardWidth(widthDp: Float, target: Float, minCount: Int): Float {
        val room = widthDp - INSET - PEEK
        val count = max(minCount, (room / (target + GAP)).roundToInt())
        return room / count - GAP
    }

    /** Where card [index] starts when the shelf is scrolled to its start (for tests and the shimmer). */
    fun cardStart(index: Int, cardWidth: Float): Float = INSET + index * (cardWidth + GAP)

    /** Rows of a song grid of [count] songs: [SONG_ROWS], fewer when there are fewer songs. */
    fun songRows(count: Int): Int = count.coerceIn(1, SONG_ROWS)

    private val COVER_STEPS = intArrayOf(96, 144, 192, 240, 288, 360, 432, 544, 720, 960, 1200)

    /**
     * The pixel size to ask a cover in for a cover drawn [dp] wide at [density]: the next step of a short ladder, so the
     * same cover drawn at about the same size shares one cached picture.
     */
    fun coverPx(dp: Float, density: Float): Int {
        val px = ceil(dp * density).toInt()
        for (s in COVER_STEPS) if (s >= px) return s
        return COVER_STEPS.last()
    }

    /** The order weight of a section (FEATURES 3.4): what is yours first, then discovery, then moods. */
    fun weight(kind: SecKind, index: Int = 0): Double =
        when (kind) {
            SecKind.KEEP -> 100.0
            SecKind.QUICK -> 90.0
            SecKind.DIAL -> 80.0
            SecKind.MIXES -> 70.0
            SecKind.FORGOTTEN -> 65.0
            SecKind.FRESH -> 60.0
            SecKind.MORE_LIKE -> 50.0 - index
            // after the third "Mirip dengan" row, so a long run of look-alike rows is broken up
            SecKind.COMMUNITY -> 47.5
            SecKind.YT_SONGS, SecKind.YT_CARDS -> 20.0 - index
            SecKind.MOODS -> 10.0
            // podcast chip sections are placed by the chip feed, never weighed
            SecKind.SHOWS, SecKind.LATER, SecKind.CHANNELS -> 0.0
        }
}
