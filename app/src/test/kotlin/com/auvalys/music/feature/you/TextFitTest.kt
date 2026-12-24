package com.auvalys.music.feature.you

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text fitting of the recap picture with a fake measure (every character 0.5 em, tracking added per character). */
class TextFitTest {
    private val m = TextMeasure { text, _, size, tracking -> text.length * size * (0.5f + tracking) }
    private val f = PosterFace.BODY

    @Test
    fun ellipsizeKeepsWhatFitsAndCutsTheRest() {
        assertEquals("Satu", TextFit.ellipsize("Satu", f, 20f, 0f, 100f, m))
        val cut = TextFit.ellipsize("Judul yang sangat panjang sekali", f, 20f, 0f, 100f, m)
        assertTrue(cut.endsWith(TextFit.ELLIPSIS))
        assertTrue(m.width(cut, f, 20f, 0f) <= 100f)
        // no space before the ellipsis
        assertTrue(!cut.dropLast(1).endsWith(" "))
        assertEquals("", TextFit.ellipsize("Panjang", f, 20f, 0f, 5f, m))
        assertEquals("", TextFit.ellipsize("", f, 20f, 0f, 100f, m))
    }

    @Test
    fun balancedWrapNeverLeavesOneWordAlone() {
        // 10 px per character: the greedy wrap of 240 px would leave "Mars)" alone on the second line
        val title = "Uptown Funk (feat. Bruno Mars)"
        assertEquals(listOf("Uptown Funk (feat. Bruno", "Mars)"), TextFit.wrap(title, f, 20f, 0f, 240f, 2, m))
        val lines = TextFit.wrapBalanced(title, f, 20f, 0f, 240f, m)
        assertEquals(listOf("Uptown Funk", "(feat. Bruno Mars)"), lines)
        assertTrue(lines.all { m.width(it, f, 20f, 0f) <= 240f })
        // one line when it fits; the greedy wrap (with an ellipsis) when two lines are not enough
        assertEquals(listOf("Satu"), TextFit.wrapBalanced("Satu", f, 20f, 0f, 240f, m))
        val long = TextFit.wrapBalanced("Sebuah Lagu dengan Judul yang Sangat Panjang Sekali Sampai Tidak Muat", f, 20f, 0f, 240f, m)
        assertEquals(2, long.size)
        assertTrue(long[1].endsWith(TextFit.ELLIPSIS))
        assertTrue(TextFit.wrapBalanced("  ", f, 20f, 0f, 240f, m).isEmpty())
    }

    @Test
    fun ellipsizeNeverSplitsASurrogatePair() {
        val text = "ab🎵🎵🎵cdef"
        for (max in 20..120 step 10) {
            val cut = TextFit.ellipsize(text, f, 20f, 0f, max.toFloat(), m)
            val body = cut.removeSuffix(TextFit.ELLIPSIS)
            if (body.isNotEmpty()) assertTrue("max $max: '$cut'", !Character.isHighSurrogate(body.last()))
        }
    }

    @Test
    fun fitSizeShrinksInStepsToTheFloor() {
        assertEquals(100f, TextFit.fitSize("2026", f, 100f, 40f, 0f, 400f, m), 0f)
        val s = TextFit.fitSize("Sepanjang waktu", f, 100f, 40f, 0f, 400f, m)
        assertTrue(s < 100f && m.width("Sepanjang waktu", f, s, 0f) <= 400f)
        assertEquals(40f, TextFit.fitSize("Sebuah judul yang sangat panjang", f, 100f, 40f, 0f, 100f, m), 0f)
    }

    @Test
    fun wrapFillsLinesAndCutsTheLast() {
        val lines = TextFit.wrap("Langit sore di kota lama yang sepi", f, 20f, 0f, 120f, 3, m)
        assertEquals(listOf("Langit sore", "di kota lama", "yang sepi"), lines)
        val two = TextFit.wrap("Langit sore di kota lama yang sepi", f, 20f, 0f, 120f, 2, m)
        assertEquals(2, two.size)
        assertTrue(two[1].endsWith(TextFit.ELLIPSIS))
        for (l in two) assertTrue(m.width(l, f, 20f, 0f) <= 120f)
        assertEquals(listOf("Satu"), TextFit.wrap("  Satu  ", f, 20f, 0f, 120f, 3, m))
        assertTrue(TextFit.wrap("", f, 20f, 0f, 120f, 3, m).isEmpty())
    }

    /** Every word of [fit] is a whole word of [text], in order, and no line is wider than [width]. */
    private fun assertWhole(text: String, fit: TextFit.Fit, width: Float) {
        assertTrue("'$text' cut", !fit.cut)
        assertEquals(text.trim().split(Regex("\\s+")), fit.lines.flatMap { it.split(" ") })
        for (l in fit.lines) assertTrue("'$l' ${m.width(l, f, fit.size, 0f)} > $width", m.width(l, f, fit.size, 0f) <= width + 0.01f)
    }

    @Test
    fun titleShrinksALongWordInsteadOfCuttingIt() {
        // owner, beta 56: the mood page showed "Berse" for "Bersemangat" (64 sp on a 360 dp phone)
        val width = 304f
        val fit = TextFit.title("Bersemangat", f, 64f, 30f, 0f, width, 2, m)
        assertWhole("Bersemangat", fit, width)
        assertEquals(listOf("Bersemangat"), fit.lines)
        assertTrue(fit.size < 64f && fit.size >= 30f)
        // at font scale 1.3 the same page has less room for the same sp: still whole, smaller
        val scaled = TextFit.title("Bersemangat", f, 64f, 30f, 0f, width / 1.3f, 2, m)
        assertWhole("Bersemangat", scaled, width / 1.3f)
        assertTrue(scaled.size < fit.size)
        // a short word keeps the largest size
        assertEquals(64f, TextFit.title("Malam", f, 64f, 30f, 0f, width, 1, m).size, 0f)
    }

    @Test
    fun titleWrapsBetweenWordsAndBalancesTwoLines() {
        val width = 240f
        val fit = TextFit.title("Uptown Funk (feat. Bruno Mars)", f, 20f, 14f, 0f, width, 3, m)
        assertWhole("Uptown Funk (feat. Bruno Mars)", fit, width)
        assertEquals(20f, fit.size, 0f)
        assertEquals(listOf("Uptown Funk", "(feat. Bruno Mars)"), fit.lines)
        // a long name: the largest size at which it takes two lines, every word whole
        val name = "Alexandria Kusumawardhani Putri Ayu Lestari"
        val n = TextFit.title(name, f, 40f, 22f, 0f, 300f, 2, m)
        assertWhole(name, n, 300f)
        assertTrue(n.lines.size <= 2)
        // a date: "Sabtu, 14 November" on two lines at the top size rather than shrinking to one
        val d = TextFit.title("Sabtu, 14 November", f, 46f, 28f, 0f, 304f, 2, m)
        assertWhole("Sabtu, 14 November", d, 304f)
        assertEquals(46f, d.size, 0f)
    }

    @Test
    fun titleCutsOnlyWhenEvenTheSmallestSizeCannotHoldIt() {
        val long = "Sebuah Lagu dengan Judul yang Sangat Panjang Sekali Sampai Tidak Muat Sama Sekali Walau Kecil"
        val fit = TextFit.title(long, f, 40f, 30f, 0f, 200f, 2, m)
        assertTrue(fit.cut)
        assertEquals(30f, fit.size, 0f)
        assertEquals(2, fit.lines.size)
        assertTrue(fit.lines[1].endsWith(TextFit.ELLIPSIS))
        // one word wider than the line at the smallest size: cut, never more lines than allowed
        val word = TextFit.title("Pneumonoultramicroscopicsilicovolcanoconiosis", f, 40f, 30f, 0f, 200f, 1, m)
        assertTrue(word.cut)
        assertEquals(1, word.lines.size)
        assertTrue(TextFit.title("   ", f, 40f, 30f, 0f, 200f, 2, m).lines.isEmpty())
    }

    @Test
    fun aDateKeepsItsDayWithItsMonth() {
        // owner's emulator, b57: "Jumat, 27 / November" read badly; the day number stays with its month
        assertEquals("Jumat, 27 November", RecapData.keepDate("Jumat, 27 November"))
        assertEquals("Friday, November 27", RecapData.keepDate("Friday, November 27"))
        assertEquals("23 November", RecapData.keepDate("23 November"))
        val fit = TextFit.title(RecapData.keepDate("Minggu, 1 Februari"), f, 46f, 28f, 0f, 304f, 2, m)
        assertEquals(listOf("Minggu,", "1 Februari"), fit.lines)
        assertTrue(!fit.cut)
    }

    @Test
    fun wrapBreaksWordsWithoutSpaces() {
        val lines = TextFit.wrap("夜に駆ける夜に駆ける夜に駆ける", f, 20f, 0f, 100f, 2, m)
        assertEquals(2, lines.size)
        assertEquals("夜に駆ける夜に駆ける", lines[0])
        assertTrue(lines[1].endsWith(TextFit.ELLIPSIS) || lines[1] == "夜に駆ける")
        for (l in lines) assertTrue(m.width(l, f, 20f, 0f) <= 100f)
        // a line too narrow for even one character still ends (one character per line)
        assertEquals(listOf("W", "W"), TextFit.wrap("WWW", f, 20f, 0f, 5f, 3, m).take(2))
    }
}
