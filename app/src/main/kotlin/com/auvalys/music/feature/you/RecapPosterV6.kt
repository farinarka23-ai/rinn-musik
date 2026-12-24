package com.auvalys.music.feature.you

import kotlin.math.sqrt

/** The words and figures of the v6 share picture (b58), already in the phone's language. */
internal class V6PosterInput(
    val brand: String,
    /** "RECAP KAMU". */
    val kicker: String,
    /** "2026", "30 hari terakhir". */
    val period: String,
    val name: String?,
    val initial: String?,
    val photo: Boolean,
    val minutes: String,
    /** "MENIT". */
    val minutesLabel: String,
    /** "10 lagu · 7 artis". */
    val counts: String,
    val genreLabel: String,
    /** The top genre's name, null when unknown (the character then takes the whole band). */
    val genre: String?,
    /** "58% waktu dengar kamu". */
    val genreShare: String,
    val characterLabel: String,
    val character: RecapCharacter,
    val characterName: String,
    /** "03 / 12": the character's number in the set. */
    val characterNo: String,
    val songsHeader: String,
    /** Up to five (title, artist), the top song first. */
    val songs: List<Pair<String, String>>,
    val artistsHeader: String,
    val artists: List<String>,
)

/**
 * The v6 share picture "Bidang" (b58), 1080 x 1920, three full-bleed bands; flat colour, big grotesque type, one disc;
 * no shadows, tilts, outlines or patterns.
 * - The top band in the first bright: the Auvalys mark and RECAP KAMU · 2026; whose recap (the photo at the centre of a
 *   large disc of the second bright running off the right edge, the name and the counts at the left); the minutes huge
 *   with MENIT.
 * - The middle band: the top genre on the third bright beside "Karakter kamu" on black (the emblem cut into a disc of the
 *   second bright); the character takes the whole band when the genre is unknown.
 * - The bottom band on white (owner, b58: "why is the top song only one?"): the top 5 songs, the first with its cover
 *   large and its title in the display face, songs 2 to 5 as rows with small covers, titles and artists; then the top
 *   artists' round photos with their names.
 * Titles shrink before they are cut, and a cut happens only at the end of a line. Pictures use the slots of
 * [RecapPosterLayout].
 */
internal object RecapPosterV6 {
    const val W = RecapPosterLayout.W
    const val H = RecapPosterLayout.H
    const val M = 64f
    const val TOP_B = 780f
    const val MID_B = 1100f
    const val SONGS_HEAD = 1156f
    const val COVER_T = 1180f
    const val COVER = 200f
    const val ROWS_T = 1404f
    const val ROW = 62f
    const val THUMB = 50f
    const val RULE_Y = 1660f
    const val ARTISTS_HEAD = 1704f
    const val PHOTO_T = 1724f
    const val PHOTO = 96f
    const val NAMES_Y = 1854f

    fun build(p: V6PosterInput, pal: RecapPalette, m: TextMeasure): PosterModel {
        val ops = ArrayList<PosterOp>(120)
        val face = PosterFace.DISPLAY
        val right = W - M
        val top = pal.bright(0)
        val topOn = pal.on(top)

        // ---- the top band: masthead, the disc with the photo, the name and counts, the minutes
        ops += PosterOp.Box(0f, 0f, W, TOP_B, top)
        masthead(ops, p, m, topOn, p.kicker + " · " + p.period)
        val dcx = 800f
        val dcy = 400f
        ops += PosterOp.Disc(dcx, dcy, 280f, pal.bright(1))
        portrait(ops, p, dcx, dcy, 156f, pal.white, pal.black)
        val colW = 420f
        val fit = TextFit.title(p.name ?: p.kicker, face, 104f, 54f, 0f, colW, 3, m)
        var y = 250f + 0.74f * fit.size
        for (line in fit.lines) {
            ops += PosterOp.Line(line, M, y, face, fit.size, topOn)
            y += fit.size * 0.94f
        }
        ops += PosterOp.Line(TextFit.ellipsize(p.counts, PosterFace.BOLD, 28f, 0f, colW, m), M, y - fit.size * 0.94f + 56f, PosterFace.BOLD, 28f, topOn)
        val numBase = 736f
        // at most 540 px wide, and 24 px clear of the disc at the number's top (the disc bulges left above it)
        fun numRoom(size: Float): Float {
            val dy = numBase - 0.74f * size - dcy
            val edge = if (dy >= 280f) right else dcx - sqrt(280f * 280f - dy * dy)
            return minOf(540f, edge - 24f - M)
        }
        var ns = TextFit.fitSize(p.minutes, face, 280f, 100f, 0f, 540f, m)
        while (ns > 100f && m.width(p.minutes, face, ns, 0f) > numRoom(ns)) ns -= 4f
        val num = TextFit.ellipsize(p.minutes, face, ns, 0f, numRoom(ns), m)
        ops += PosterOp.Line(num, M, numBase, face, ns, topOn)
        val nw = m.width(num, face, ns, 0f)
        val lw = m.width(p.minutesLabel, PosterFace.TAG, 34f, 0.1f)
        if (M + nw + 24f + lw <= right) {
            ops += PosterOp.Line(p.minutesLabel, M + nw + 24f, numBase - 10f, PosterFace.TAG, 34f, topOn, 0.1f)
        } else {
            ops += PosterOp.Line(p.minutesLabel, M, numBase - ns * 0.76f - 18f, PosterFace.TAG, 34f, topOn, 0.1f)
        }

        // ---- the middle band: genre and character
        val mid = W / 2f
        val genreFill = pal.bright(2)
        val disc = pal.bright(1)
        if (p.genre != null) {
            ops += PosterOp.Box(0f, TOP_B, mid, MID_B, genreFill)
            genreBlock(ops, p, m, face, M, TOP_B, mid - 40f, MID_B, pal.on(genreFill))
            ops += PosterOp.Box(mid, TOP_B, W, MID_B, pal.black)
            characterBlock(ops, p, m, face, mid + 40f, TOP_B, right, MID_B, pal.white, disc, pal.on(disc), wide = false)
        } else {
            ops += PosterOp.Box(0f, TOP_B, W, MID_B, pal.black)
            characterBlock(ops, p, m, face, M, TOP_B, right, MID_B, pal.white, disc, pal.on(disc), wide = true)
        }

        // ---- the bottom band on white: the top 5 songs and the top artists
        val ink = pal.black
        val soft = RecapColors.mix(pal.black, pal.white, 0.45f)
        val tile = RecapColors.mix(pal.white, pal.black, 0.1f)
        val rank = pal.accentOn(pal.white, 0)
        ops += PosterOp.Box(0f, MID_B, W, H, pal.white)
        ops += PosterOp.Line(TextFit.ellipsize(p.songsHeader, PosterFace.TAG, 24f, 0.14f, right - M, m), M, SONGS_HEAD, PosterFace.TAG, 24f, ink, 0.14f)
        p.songs.firstOrNull()?.let { (title, artist) ->
            ops += PosterOp.Picture(RecapPosterLayout.SLOT_COVER, M, COVER_T, M + COVER, COVER_T + COVER, 0f, tile, soft)
            val tx = M + COVER + 40f
            val tw = right - tx
            ops += PosterOp.Line("1", tx, COVER_T + 0.74f * 44f, face, 44f, rank)
            val tf = TextFit.title(title, face, 72f, 40f, 0f, tw, 2, m)
            val block = 0.74f * tf.size + (tf.lines.size - 1) * tf.size * 0.95f + (if (artist.isNotEmpty()) 48f else 0f)
            val room = COVER - 60f
            var ty = COVER_T + 60f + ((room - block) / 2f).coerceAtLeast(0f) + 0.74f * tf.size
            for (line in tf.lines) {
                ops += PosterOp.Line(line, tx, ty, face, tf.size, ink)
                ty += tf.size * 0.95f
            }
            if (artist.isNotEmpty()) ops += PosterOp.Line(TextFit.ellipsize(artist, PosterFace.BODY, 28f, 0f, tw, m), tx, ty - tf.size * 0.95f + 46f, PosterFace.BODY, 28f, soft)
        }
        for ((i, row) in p.songs.drop(1).take(4).withIndex()) {
            val rt = ROWS_T + i * ROW
            val thumbX = M + 48f
            val textX = thumbX + THUMB + 20f
            val textW = right - textX
            ops += PosterOp.Line("${i + 2}", M, rt + 36f, face, 34f, rank)
            ops += PosterOp.Picture(RecapPosterLayout.SLOT_SONG + i + 1, thumbX, rt, thumbX + THUMB, rt + THUMB, 4f, tile, soft)
            val ts = TextFit.fitSize(row.first, PosterFace.BOLD, 26f, 20f, 0f, textW, m)
            ops += PosterOp.Line(TextFit.ellipsize(row.first, PosterFace.BOLD, ts, 0f, textW, m), textX, rt + 22f, PosterFace.BOLD, ts, ink)
            if (row.second.isNotEmpty()) ops += PosterOp.Line(TextFit.ellipsize(row.second, PosterFace.BODY, 21f, 0f, textW, m), textX, rt + 47f, PosterFace.BODY, 21f, soft)
        }
        if (p.artists.isNotEmpty()) {
            // the artists follow the songs: fewer songs, higher up
            val shift = (4 - (p.songs.size - 1).coerceIn(0, 4)) * ROW
            ops += PosterOp.Box(M, RULE_Y - shift, right, RULE_Y - shift + 2f, RecapColors.mix(pal.white, pal.black, 0.12f))
            ops += PosterOp.Line(TextFit.ellipsize(p.artistsHeader, PosterFace.TAG, 24f, 0.14f, right - M, m), M, ARTISTS_HEAD - shift, PosterFace.TAG, 24f, ink, 0.14f)
            val pitch = (right - M - PHOTO) / 4f
            for ((i, a) in p.artists.take(5).withIndex()) {
                val cx = M + PHOTO / 2f + i * pitch
                val pt = PHOTO_T - shift
                ops += PosterOp.Picture(RecapPosterLayout.SLOT_ARTIST + i, cx - PHOTO / 2f, pt, cx + PHOTO / 2f, pt + PHOTO, PHOTO / 2f, tile, soft)
                // a name never reaches its neighbour's half of the row, nor the margins (the first and last ones shift in);
                // one line when it fits, else two or three, every word whole
                val room = minOf(pitch - 14f, cx + pitch / 2f - 7f - M, right - (cx - pitch / 2f + 7f))
                val fit = TextFit.title(a, PosterFace.BOLD, 22f, 17f, 0f, room, 1, m).takeIf { !it.cut }
                    ?: TextFit.title(a, PosterFace.BOLD, 20f, 15f, 0f, room, 2, m).takeIf { !it.cut }
                    ?: TextFit.title(a, PosterFace.BOLD, 17f, 14f, 0f, room, 3, m)
                var ny = NAMES_Y - shift - (if (fit.lines.size > 2) 10f else 0f)
                for (line in fit.lines) {
                    val w = m.width(line, PosterFace.BOLD, fit.size, 0f)
                    ops += PosterOp.Line(line, (cx - w / 2f).coerceIn(M, right - w), ny, PosterFace.BOLD, fit.size, ink)
                    ny += fit.size * 1.14f
                }
            }
        }
        return PosterModel(W, H, ops)
    }

    /** The Auvalys mark and name at the left, [right] at the right in tracked capitals. */
    private fun masthead(ops: MutableList<PosterOp>, p: V6PosterInput, m: TextMeasure, ink: Int, right: String) {
        val markH = 46f
        val markW = markH * AuvalysMarkBox.ASPECT
        ops += PosterOp.Mark(M + markW / 2f, 92f, markH, ink)
        val brandX = M + markW + 16f
        val brand = TextFit.ellipsize(p.brand, PosterFace.HEAVY, 38f, 0f, 300f, m)
        ops += PosterOp.Line(brand, brandX, 92f + 0.36f * 38f, PosterFace.HEAVY, 38f, ink)
        val room = W - M - (brandX + m.width(brand, PosterFace.HEAVY, 38f, 0f)) - 40f
        ops += PosterOp.Line(TextFit.ellipsize(right.uppercase(), PosterFace.TAG, 24f, 0.14f, room, m), W - M, 92f + 0.36f * 24f, PosterFace.TAG, 24f, ink, 0.14f, end = true)
    }

    /** The user's photo in a circle of radius [r] (the first letter under it; the Auvalys mark without a name). */
    private fun portrait(ops: MutableList<PosterOp>, p: V6PosterInput, cx: Float, cy: Float, r: Float, back: Int, ink: Int) {
        ops += PosterOp.Disc(cx, cy, r, back)
        if (p.name == null) {
            ops += PosterOp.Mark(cx, cy, r * 0.9f, ink)
        } else {
            p.initial?.let { ops += PosterOp.Line(it, cx, cy + 0.34f * r, PosterFace.DISPLAY, r, ink, centre = true) }
            if (p.photo) ops += PosterOp.Picture(RecapPosterLayout.SLOT_ME, cx - r, cy - r, cx + r, cy + r, r, 0, 0)
        }
    }

    /** The top genre in the box: the label, the name as large as fits two lines, the share at the foot. */
    private fun genreBlock(ops: MutableList<PosterOp>, p: V6PosterInput, m: TextMeasure, face: PosterFace, l: Float, t: Float, r: Float, b: Float, on: Int) {
        val w = r - l
        ops += PosterOp.Line(TextFit.ellipsize(p.genreLabel, PosterFace.TAG, 24f, 0.14f, w, m), l, t + 64f, PosterFace.TAG, 24f, on, 0.14f)
        val room = (b - 76f) - (t + 88f)
        // as large as fits the width; two lines also have to fit the band's height
        var fit = TextFit.title(p.genre.orEmpty(), face, 128f, 40f, 0f, w, 2, m)
        if (fit.lines.size > 1 && 1.7f * fit.size > room) fit = TextFit.title(p.genre.orEmpty(), face, (room / 1.7f).coerceAtLeast(40f), 40f, 0f, w, 2, m)
        val h = 0.74f * fit.size + (fit.lines.size - 1) * fit.size * 0.96f
        var y = t + 88f + ((room - h) / 2f).coerceAtLeast(0f) + 0.74f * fit.size
        for (line in fit.lines) {
            ops += PosterOp.Line(line, l, y, face, fit.size, on)
            y += fit.size * 0.96f
        }
        ops += PosterOp.Line(TextFit.ellipsize(p.genreShare.uppercase(), PosterFace.TAG, 22f, 0.1f, w, m), l, b - 40f, PosterFace.TAG, 22f, on, 0.1f)
    }

    /**
     * "Karakter kamu" in the box: the label and the number in the set, the emblem cut into a disc of [disc] (the mark in
     * [mark]), the name at the foot; [wide] puts the emblem at the left and the name beside it.
     */
    private fun characterBlock(ops: MutableList<PosterOp>, p: V6PosterInput, m: TextMeasure, face: PosterFace, l: Float, t: Float, r: Float, b: Float, on: Int, disc: Int, mark: Int, wide: Boolean) {
        val w = r - l
        ops += PosterOp.Line(TextFit.ellipsize(p.characterLabel, PosterFace.TAG, 24f, 0.14f, w - 130f, m), l, t + 64f, PosterFace.TAG, 24f, on, 0.14f)
        ops += PosterOp.Line(p.characterNo, r, t + 64f, PosterFace.TAG, 24f, on, 0.14f, end = true)
        if (wide) {
            val er = ((b - t - 120f) / 2f).coerceAtMost(96f)
            val cx = l + er
            val cy = t + 96f + er
            ops += PosterOp.Disc(cx, cy, er, disc)
            val side = er * 2f * 0.88f
            ops += PosterOp.Emblem(p.character, cx - side / 2f, cy - side / 2f, side, mark, disc)
            val x = l + er * 2f + 40f
            val fit = TextFit.title(p.characterName, face, 76f, 40f, 0f, r - x, 2, m)
            var y = cy - (fit.lines.size * fit.size * 0.96f) / 2f + 0.74f * fit.size
            for (line in fit.lines) {
                ops += PosterOp.Line(line, x, y, face, fit.size, on)
                y += fit.size * 0.96f
            }
            return
        }
        val cx = (l + r) / 2f
        // the name at the foot first; the emblem takes the room between the label and the name
        val fit = TextFit.title(p.characterName, face, 52f, 32f, 0f, w, 2, m)
        val nameTop = b - 36f - (fit.lines.size - 1) * fit.size * 0.96f - 0.74f * fit.size
        val er = ((nameTop - 14f - (t + 84f)) / 2f).coerceIn(36f, 90f)
        val cy = t + 84f + er
        ops += PosterOp.Disc(cx, cy, er, disc)
        val side = er * 2f * 0.88f
        ops += PosterOp.Emblem(p.character, cx - side / 2f, cy - side / 2f, side, mark, disc)
        var y = nameTop + 0.74f * fit.size
        for (line in fit.lines) {
            ops += PosterOp.Line(line, cx, y, face, fit.size, on, centre = true)
            y += fit.size * 0.96f
        }
    }
}
