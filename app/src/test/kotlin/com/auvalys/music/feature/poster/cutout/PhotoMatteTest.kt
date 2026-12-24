package com.auvalys.music.feature.poster.cutout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The photo cut-out's maths: only what the photo's run and its mirror run agree on stays, loose specks go and small
 * holes close, and the soft edge loses the old background's colour.
 */
class PhotoMatteTest {
    private fun u(b: Byte) = b.toInt() and 0xFF

    @Test
    fun onlyWhatBothRunsSeeStays() {
        val w = 8
        val h = 2
        // the photo's run sees a person in columns 2-3 and a doubtful part in column 6
        val a = FloatArray(w * h) { i -> if (i % w in 2..3 || i % w == 6) 1f else 0f }
        // the mirror run (left and right swapped) sees the person in the same place, but not the doubtful part
        val m = FloatArray(w * h) { i -> if ((w - 1 - i % w) in 2..3) 1f else 0f }
        val out = ByteArray(w * h)
        val covered = PhotoMatte.combine(a, m, w, h, out)
        assertEquals(4, covered)
        assertEquals(listOf(0, 0, 255, 255, 0, 0, 0, 0), (0 until w).map { u(out[it]) })
        // the photo's edge rule: faint values are none, nearly solid ones solid
        val faint = ByteArray(1)
        PhotoMatte.combine(floatArrayOf(0.05f), floatArrayOf(1f), 1, 1, faint)
        assertEquals(0, u(faint[0]))
        PhotoMatte.combine(floatArrayOf(0.97f), floatArrayOf(0.99f), 1, 1, faint)
        assertEquals(255, u(faint[0]))
    }

    @Test
    fun looseSpecksGoAndSmallHolesClose() {
        val w = 100
        val h = 100
        val m = ByteArray(w * h)
        // the person: a 40 x 60 block with a one-pixel hole (and a soft rim on its right side)
        for (y in 20 until 80) for (x in 30 until 70) m[y * w + x] = 255.toByte()
        for (y in 20 until 80) m[y * w + 70] = 90
        m[50 * w + 50] = 0
        // a big hole that is a real gap (more than 0.1 % of the picture)
        for (y in 40 until 45) for (x in 40 until 45) m[y * w + x] = 0
        // a loose speck far away with its soft rim
        for (y in 5 until 8) for (x in 5 until 8) m[y * w + x] = 255.toByte()
        m[5 * w + 8] = 60
        PhotoMatte.tidy(m, w, h)
        assertEquals(0, u(m[6 * w + 6]))
        assertEquals(0, u(m[5 * w + 8]))
        assertEquals(255, u(m[50 * w + 50]))
        assertEquals(0, u(m[42 * w + 42]))
        // the person and its rim stay
        assertEquals(255, u(m[30 * w + 30]))
        assertEquals(90, u(m[30 * w + 70]))
        // a second big piece (a held object or another person) stays
        val two = ByteArray(w * h)
        for (y in 10 until 90) for (x in 10 until 40) two[y * w + x] = 255.toByte()
        for (y in 10 until 30) for (x in 60 until 80) two[y * w + x] = 255.toByte()
        PhotoMatte.tidy(two, w, h)
        assertEquals(255, u(two[20 * w + 70]))
    }

    @Test
    fun theEdgeLosesTheOldBackground() {
        val red = 0xC02010
        val white = 0xF0F0F0
        val near = floatArrayOf(0xC0.toFloat(), 0x20.toFloat(), 0x10.toFloat())
        val back = floatArrayOf(0xF0.toFloat(), 0xF0.toFloat(), 0xF0.toFloat())
        // half person, half old white background
        val mixed = mix(red, white, 0.5f)
        val c = PhotoMatte.edgeColour(mixed, 128, near, back)
        for (s in intArrayOf(16, 8, 0)) assertTrue("channel $s: ${Integer.toHexString(c)}", abs(((c shr s) and 0xFF) - ((red shr s) and 0xFF)) <= 4)
        // a faint edge pixel takes the nearby person colour
        val faint = PhotoMatte.edgeColour(mix(red, white, 0.1f), 25, near, back)
        assertEquals(red, faint)
    }

    @Test
    fun nearbyColoursComeFromSolidPixels() {
        val sw = 12
        val sh = 4
        val px = IntArray(sw * sh) { i -> if (i % sw < 6) 0xFFC02010.toInt() else 0xFFF0F0F0.toInt() }
        val alpha = ByteArray(sw * sh) { i -> if (i % sw < 6) 255.toByte() else 0 }
        val (person, back) = PhotoMatte.nearColours(px, alpha, sw, sh, 2)
        // next to the edge, on either side
        assertEquals(0xC02010, person[sw + 6])
        assertEquals(0xF0F0F0, back[sw + 5])
        val out = FloatArray(3)
        PhotoMatte.sample(person, sw, sh, 6.5f, 1.5f, out)
        assertEquals(0xC0.toFloat(), out[0], 0.5f)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        var out = 0
        for (s in intArrayOf(16, 8, 0)) {
            val v = ((a shr s) and 0xFF) * t + ((b shr s) and 0xFF) * (1 - t)
            out = out or (Math.round(v) shl s)
        }
        return out
    }
}
