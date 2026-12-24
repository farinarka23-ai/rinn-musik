package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * The v6 share picture's layout (b58): every text stays inside the margins, on the page and clear of every other text
 * and picture; the top 5 songs each have their picture and text; titles and names are never cut for ordinary data;
 * with short, long and missing data, with or without a name, photo and genre; measured both with a harsh fixed-width
 * fake and with the app's real fonts (java.awt).
 *
 * Set the system property `recap.preview` (or the environment variable RECAP_PREVIEW) to a folder to also write the
 * scenarios as PNG files there.
 */
class RecapPosterV6Test {
    /** Every character 0.56 em wide (wide enough to be a harsh test). */
    private val fake = TextMeasure { text, _, size, tracking -> text.length * size * (0.56f + tracking) }

    private fun input(
        who: String? = "Dapz.Dev",
        photo: Boolean = true,
        minutes: String = "36",
        songs: Int = 5,
        artists: Int = 5,
        long: Boolean = false,
        genre: String? = "Indie",
        character: RecapCharacter = RecapCharacter.OWL,
        english: Boolean = false,
    ): V6PosterInput {
        val titles =
            if (long) {
                listOf(
                    "Sebuah Lagu dengan Judul yang Sangat Panjang Sekali Sampai Tidak Muat (Versi Akustik Live)",
                    "夜に駆ける (Racing Into The Night) feat. Somebody",
                    "Pelan-Pelan Saja",
                    "Satu",
                    "Another Extremely Long Remix Title - Extended Club Mix 2026 Remaster",
                )
            } else {
                listOf("About You", "What If I Call", "back to friends", "Robbers", "No. 1 Party Anthem")
            }
        val names = if (long) listOf("Orkes Keroncong Bintang Timur dan Kawan Kawan", "A", "Penyanyi dengan Nama Panjang", "Duo Senja", "Band") else listOf("The 1975", "Alex Crichton", "sombr", "The 1975", "Arctic Monkeys")
        return V6PosterInput(
            brand = "Auvalys",
            kicker = if (english) "YOUR RECAP" else "RECAP KAMU",
            period = if (long) "30 hari terakhir" else "2026",
            name = who,
            initial = who?.let { com.auvalys.music.feature.profile.AvatarLetters.initial(it) },
            photo = photo && who != null,
            minutes = minutes,
            minutesLabel = if (english) "MINUTES" else "MENIT",
            counts = if (english) "312 songs  ·  85 artists" else "10 lagu  ·  7 artis",
            genreLabel = if (english) "TOP GENRE" else "GENRE TERATAS",
            genre = genre,
            genreShare = if (english) "58% of your listening" else "58% waktu dengar kamu",
            characterLabel = if (english) "YOUR CHARACTER" else "KARAKTER KAMU",
            character = character,
            characterName = if (english) "The Owl" else "Sang Burung Hantu",
            characterNo = "03 / 12",
            songsHeader = if (english) "TOP SONGS" else "5 LAGU TERATAS",
            songs = titles.take(songs).mapIndexed { i, t -> t to names.getOrElse(i) { "Artis" } },
            artistsHeader = if (english) "TOP ARTISTS" else "ARTIS TERATAS",
            artists = names.distinct().take(artists),
        )
    }

    private class TextBox(val text: String, val l: Float, val t: Float, val r: Float, val b: Float)

    private fun boxes(model: PosterModel, m: TextMeasure): List<TextBox> =
        model.ops.filterIsInstance<PosterOp.Line>().filter { it.text.isNotEmpty() }.map { line ->
            val w = m.width(line.text, line.face, line.size, line.tracking)
            val l = line.left(w)
            TextBox(line.text, l, line.baseline - 0.74f * line.size, l + w, line.baseline + 0.2f * line.size)
        }

    private fun overlaps(a: TextBox, b: TextBox) = a.l < b.r && b.l < a.r && a.t < b.b && b.t < a.b

    private fun checkLayout(name: String, model: PosterModel, m: TextMeasure) {
        val W = RecapPosterV6.W
        val H = RecapPosterV6.H
        val M = RecapPosterV6.M
        val texts = boxes(model, m)
        for (t in texts) {
            assertTrue("$name: '${t.text}' inside the margins (${t.l}..${t.r})", t.l >= M - 0.5f && t.r <= W - M + 0.5f)
            assertTrue("$name: '${t.text}' on the page (${t.t}..${t.b})", t.t >= 40f && t.b <= H - 30f)
        }
        for (i in texts.indices) for (j in i + 1 until texts.size) {
            // the letter under the profile photo is meant to be covered by it, never by text
            assertTrue("$name: '${texts[i].text}' overlaps '${texts[j].text}'", !overlaps(texts[i], texts[j]))
        }
        val pictures = model.ops.filterIsInstance<PosterOp.Picture>()
        for (p in pictures) {
            if (p.slot != RecapPosterLayout.SLOT_ME) assertTrue("$name: picture ${p.slot} inside the margins", p.l >= M - 0.5f && p.r <= W - M + 0.5f && p.t >= 60f && p.b <= H - 40f)
            for (t in texts) {
                if (p.slot == RecapPosterLayout.SLOT_ME && t.text.length == 1) continue
                assertTrue("$name: '${t.text}' on picture ${p.slot}", !(t.l < p.r + 4f && p.l - 4f < t.r && t.t < p.b + 4f && p.t - 4f < t.b))
            }
            for (q in pictures) if (q !== p) assertTrue("$name: pictures ${p.slot} and ${q.slot} overlap", !(p.l < q.r && q.l < p.r && p.t < q.b && q.t < p.b))
        }
        // the big disc of the top band (with the photo) stays clear of every text, the minutes above all
        for (d in model.ops.filterIsInstance<PosterOp.Disc>().filter { it.r >= 200f }) {
            for (t in texts) {
                // the initial in place of a profile photo sits in the middle of the disc on purpose
                val mx = (t.l + t.r) / 2f - d.cx
                val my = (t.t + t.b) / 2f - d.cy
                if (mx * mx + my * my < 156f * 156f) continue
                val nx = d.cx.coerceIn(t.l, t.r) - d.cx
                val ny = d.cy.coerceIn(t.t, t.b) - d.cy
                assertTrue("$name: '${t.text}' runs into the disc", nx * nx + ny * ny >= d.r * d.r)
            }
        }
        // the emblem stays clear of every text
        for (e in model.ops.filterIsInstance<PosterOp.Emblem>()) {
            val box = TextBox("emblem", e.l, e.t, e.l + e.side, e.t + e.side)
            for (t in texts) assertTrue("$name: emblem under '${t.text}'", !overlaps(box, t))
        }
    }

    private val scenarios: List<Pair<String, V6PosterInput>> =
        listOf(
            "owner-small" to input(),
            "big" to input(minutes = "12.480"),
            "long" to input(who = "Alexandria Kusumawardhani Putri Ayu Lestari", long = true, minutes = "123.456", genre = "Pop Indonesia"),
            "no-genre" to input(genre = null),
            "no-name" to input(who = null),
            "letter" to input(photo = false),
            "few" to input(songs = 2, artists = 1, minutes = "9"),
            "one" to input(songs = 1, artists = 1, minutes = "4"),
            "english" to input(english = true),
            "garuda" to input(character = RecapCharacter.GARUDA),
            "long-big" to input(who = "Alexandria Kusumawardhani Putri", long = true, minutes = "13.196", genre = "Pop Indonesia"),
        )

    @Test
    fun layoutHoldsWithAHarshMeasure() {
        for ((name, p) in scenarios) checkLayout(name, RecapPosterV6.build(p, RecapPalette.Default, fake), fake)
    }

    @Test
    fun layoutHoldsWithTheRealFonts() {
        val m = AwtPoster.measure
        for ((name, p) in scenarios) checkLayout("$name (fonts)", RecapPosterV6.build(p, RecapPalette.Default, m), m)
    }

    @Test
    fun theTopFiveSongsAreAllThere() {
        val model = RecapPosterV6.build(input(), RecapPalette.Default, AwtPoster.measure)
        val slots = model.ops.filterIsInstance<PosterOp.Picture>().map { it.slot }.toSet()
        assertTrue(RecapPosterLayout.SLOT_COVER in slots)
        for (i in 1..4) assertTrue("song ${i + 1} has its cover", RecapPosterLayout.SLOT_SONG + i in slots)
        val lines = model.ops.filterIsInstance<PosterOp.Line>().map { it.text }
        for (t in listOf("About You", "What If I Call", "back to friends", "Robbers", "No. 1 Party Anthem")) assertTrue("'$t' is on the picture", t in lines)
        for (rank in listOf("1", "2", "3", "4", "5")) assertTrue("rank $rank", rank in lines)
        // the owner's name and the top genre are whole
        assertTrue("Dapz.Dev" in lines)
        assertTrue("Indie" in lines)
        assertTrue(model.ops.any { it is PosterOp.Emblem && it.character == RecapCharacter.OWL })
    }

    @Test
    fun withoutAGenreTheCharacterTakesTheBand() {
        val model = RecapPosterV6.build(input(genre = null), RecapPalette.Default, AwtPoster.measure)
        val lines = model.ops.filterIsInstance<PosterOp.Line>().map { it.text }
        assertTrue("GENRE TERATAS" !in lines)
        val e = model.ops.filterIsInstance<PosterOp.Emblem>().single()
        assertTrue("the emblem sits at the left", e.l < RecapPosterV6.W / 2f)
        assertEquals(1, model.ops.count { it is PosterOp.Box && it.color == RecapPalette.Default.black && it.r - it.l == RecapPosterV6.W })
    }

    @Test
    fun ordinaryTitlesAreNeverCut() {
        val m = AwtPoster.measure
        for ((name, p) in scenarios.filter { !it.first.startsWith("long") }) {
            val texts = RecapPosterV6.build(p, RecapPalette.Default, m).ops.filterIsInstance<PosterOp.Line>().map { it.text }
            for (t in texts) assertTrue("$name: '$t' cut", !t.endsWith(TextFit.ELLIPSIS))
        }
    }

    @Test
    fun longArtistNamesWrapInsteadOfBeingCut() {
        val m = AwtPoster.measure
        val texts = RecapPosterV6.build(input(long = true), RecapPalette.Default, m).ops.filterIsInstance<PosterOp.Line>().map { it.text }
        // "Orkes Keroncong Bintang Timur dan Kawan Kawan" and "Penyanyi dengan Nama Panjang" are on the picture whole
        val words = texts.flatMap { it.split(' ') }
        for (w in "Orkes Keroncong Bintang Timur dan Kawan Penyanyi dengan Nama Panjang".split(' ')) assertTrue("'$w' is whole", w in words)
        assertTrue(texts.none { it.endsWith(TextFit.ELLIPSIS) && (it.startsWith("Orkes") || it.startsWith("Penyanyi")) })
    }

    @Test
    fun previews() {
        val dir = System.getProperty("recap.preview") ?: System.getenv("RECAP_PREVIEW") ?: return
        val out = File(dir).apply { mkdirs() }
        val pics = arrayOfNulls<java.awt.image.BufferedImage>(RecapPosterLayout.SLOTS)
        pics[RecapPosterLayout.SLOT_COVER] = AwtPoster.fakeCover(0xFF9A9A9A.toInt())
        for (i in 1..4) pics[RecapPosterLayout.SLOT_SONG + i] = AwtPoster.fakeCover(RecapColors.hsl(40f * i, 0.4f, 0.5f), 200, null)
        for (i in 0..4) pics[RecapPosterLayout.SLOT_ARTIST + i] = AwtPoster.fakePhoto(RecapColors.hsl(60f * i, 0.3f, 0.6f))
        pics[RecapPosterLayout.SLOT_ME] = AwtPoster.fakePhoto(0xFF2F5D62.toInt(), 240)
        for ((name, p) in scenarios) {
            val model = RecapPosterV6.build(p, RecapPalette.Default, AwtPoster.measure)
            ImageIO.write(AwtPoster.render(model, { pics[it] }), "png", File(out, "recap6-$name.png"))
        }
    }
}
