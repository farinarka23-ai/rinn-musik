package com.auvalys.music.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Beranda catalog grid (visual spec 2.14): one inset, the same peek on every shelf, covers at the drawn size. */
class HomeLayoutTest {
    private val widths = listOf(320f, 360f, 393f, 411f, 480f, 600f, 840f, 1280f)

    @Test
    fun everyShelfRestsWithTheNextCardPeekingInBySamePeek() {
        for (w in widths) {
            val m = HomeLayout.metrics(w)
            for (card in listOf(m.tile, m.songColumn, m.mood)) {
                // the first card that is not whole starts exactly PEEK before the right edge
                val count = ((w - HomeLayout.INSET - HomeLayout.PEEK) / (card + HomeLayout.GAP)).let { Math.round(it) }
                assertEquals("width $w card $card", w - HomeLayout.PEEK, HomeLayout.cardStart(count, card), 0.01f)
            }
        }
    }

    @Test
    fun phonesShowTwoTilesAndAPeek() {
        for (w in listOf(320f, 360f, 393f, 411f)) {
            val m = HomeLayout.metrics(w)
            assertEquals("width $w", w - HomeLayout.INSET - HomeLayout.PEEK, 2 * (m.tile + HomeLayout.GAP), 0.01f)
            assertTrue("tile at $w is ${m.tile}", m.tile in 120f..180f)
        }
        assertEquals(144f, HomeLayout.metrics(360f).tile, 0.01f)
    }

    @Test
    fun widePagesShowMoreTilesNotHugeOnes() {
        for (w in widths) {
            val tile = HomeLayout.metrics(w).tile
            assertTrue("tile at $w is $tile", tile in 120f..190f)
        }
    }

    @Test
    fun videoCardsSpanTwoTiles() {
        for (w in widths) {
            val m = HomeLayout.metrics(w)
            assertEquals(2 * m.tile + HomeLayout.GAP, m.wide, 0.01f)
        }
    }

    @Test
    fun songColumnIsOneColumnOnPhonesTwoOnTablets() {
        val phone = HomeLayout.metrics(360f)
        assertEquals(360f - HomeLayout.INSET - HomeLayout.PEEK - HomeLayout.GAP, phone.songColumn, 0.01f)
        val tablet = HomeLayout.metrics(840f)
        assertTrue(2 * (tablet.songColumn + HomeLayout.GAP) <= 840f - HomeLayout.INSET)
        assertTrue(tablet.songColumn >= 300f)
    }

    @Test
    fun featuredCardsAreBiggerThanTilesAndStayOnScreen() {
        for (w in widths) {
            val m = HomeLayout.metrics(w)
            assertTrue("feature at $w", m.feature > m.tile)
            assertTrue("feature at $w", m.feature + HomeLayout.INSET < w)
            assertTrue("hero at $w", m.hero >= m.feature || m.hero + HomeLayout.INSET + HomeLayout.GAP < w)
            assertTrue("hero at $w", m.hero + HomeLayout.INSET < w)
            assertEquals(m.hero * 1.25f, m.heroHeight, 0.01f)
        }
    }

    @Test
    fun dialKeepsItsColumnAndRowRule() {
        val phone = HomeLayout.metrics(360f)
        assertEquals(3, phone.dialColumns)
        assertEquals(3, phone.dialRows)
        val mid = HomeLayout.metrics(700f)
        assertEquals(4, mid.dialColumns)
        assertEquals(2, mid.dialRows)
        val wide = HomeLayout.metrics(1100f)
        assertEquals(6, wide.dialColumns)
        assertEquals(1, wide.dialRows)
        for (w in widths) {
            val m = HomeLayout.metrics(w)
            // the cells and their gaps fill the page between the two insets exactly
            assertEquals(w - 2 * HomeLayout.INSET, m.dialColumns * m.dialCell + (m.dialColumns - 1) * HomeLayout.GAP, 0.01f)
        }
    }

    @Test
    fun songGridsUseThreeRowsOrFewer() {
        assertEquals(1, HomeLayout.songRows(0))
        assertEquals(1, HomeLayout.songRows(1))
        assertEquals(2, HomeLayout.songRows(2))
        assertEquals(3, HomeLayout.songRows(3))
        assertEquals(3, HomeLayout.songRows(20))
    }

    @Test
    fun coversAreAskedForAtTheDrawnSize() {
        // a 144 dp tile on a 2x phone is drawn at 288 px
        assertEquals(288, HomeLayout.coverPx(144f, 2f))
        // never smaller than drawn, and a step of a short ladder
        for (dp in listOf(44f, 48f, 92f, 144f, 210f, 288f, 300f)) {
            for (density in listOf(1.5f, 2f, 2.625f, 3f)) {
                val px = HomeLayout.coverPx(dp, density)
                assertTrue("$dp dp at $density -> $px", px >= dp * density || px == 1200)
                assertTrue("$dp dp at $density -> $px", px < dp * density * 1.6f + 96)
            }
        }
        assertEquals(1200, HomeLayout.coverPx(1000f, 3f))
    }

    @Test
    fun tinyWidthsStillGiveSaneSizes() {
        val m = HomeLayout.metrics(100f)
        assertTrue(m.tile > 80f)
        assertTrue(m.hero > 150f)
        assertTrue(m.dialCell > 50f)
    }
}
