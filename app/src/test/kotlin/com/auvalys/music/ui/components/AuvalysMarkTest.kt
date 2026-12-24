package com.auvalys.music.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/** The mark drawn in code and the generated drawables share one geometry; the tile's squircle is one closed outline. */
class AuvalysMarkTest {
    private val m = AuvalysMark

    private fun at(deg: Float, r: Float = m.RADIUS) =
        (m.CX + r * cos(Math.toRadians(deg.toDouble())).toFloat()) to (m.CY + r * sin(Math.toRadians(deg.toDouble())).toFloat())

    @Test
    fun boxHoldsTheArcAndTheBars() {
        // arc band: the top of its outer edge and its widest points; bars: their bottoms
        assertEquals(m.TOP, m.CY - m.OUTER, 0.01f)
        assertEquals(m.LEFT, m.CX - m.OUTER, 0.01f)
        assertEquals(m.RIGHT, m.CX + m.OUTER, 0.01f)
        assertEquals(m.BOTTOM, m.BAR_BOTTOM, 0.01f)
        assertEquals(m.STROKE, m.OUTER - m.INNER, 0.01f)
        // the arc's flat ends stay above the bars' bottoms
        val (_, endY) = at(180f - m.OPEN, m.OUTER)
        assertTrue(endY < m.BAR_BOTTOM)
        // bars 46 wide, 33 apart, centred on the arc
        assertEquals(m.BAR_W + 33f, m.BarLeft[1] - m.BarLeft[0], 0.01f)
        assertEquals(m.BAR_W + 33f, m.BarLeft[2] - m.BarLeft[1], 0.01f)
        assertEquals(m.CX, m.BarLeft[1] + m.BAR_W / 2f, 0.01f)
    }

    @Test
    fun drawablesUseTheSameGeometry() {
        fun f(v: Float) = "%.2f".format(java.util.Locale.ROOT, v).trimEnd('0').trimEnd('.')
        val (xo0, yo0) = at(180f - m.OPEN, m.OUTER)
        val (xo1, yo1) = at(m.OPEN, m.OUTER)
        val (xi1, yi1) = at(m.OPEN, m.INNER)
        val (xi0, yi0) = at(180f - m.OPEN, m.INNER)
        val o = f(m.OUTER)
        val n = f(m.INNER)
        val arc = "M${f(xo0)},${f(yo0)} A$o,$o 0 1 1 ${f(xo1)},${f(yo1)} L${f(xi1)},${f(yi1)} A$n,$n 0 1 0 ${f(xi0)},${f(yi0)} Z"
        val r = m.BAR_CORNER
        val rs = f(r)
        val bars = (0..2).joinToString(" ") { i ->
            val x = m.BarLeft[i]
            val y = m.BAR_BOTTOM - m.BarHeight[i]
            val w = m.BAR_W
            val h = m.BarHeight[i]
            "M${f(x + r)},${f(y)} L${f(x + w - r)},${f(y)} A$rs,$rs 0 0 1 ${f(x + w)},${f(y + r)} " +
                "L${f(x + w)},${f(y + h - r)} A$rs,$rs 0 0 1 ${f(x + w - r)},${f(y + h)} " +
                "L${f(x + r)},${f(y + h)} A$rs,$rs 0 0 1 ${f(x)},${f(y + h - r)} " +
                "L${f(x)},${f(y + r)} A$rs,$rs 0 0 1 ${f(x + r)},${f(y)} Z"
        }
        val path = "$arc $bars"
        for (name in listOf("ic_notification", "ic_launcher_monochrome", "ic_launcher_foreground")) {
            val xml = File("src/main/res/drawable/$name.xml").readText()
            assertTrue("$name holds the mark's path", xml.contains("android:pathData=\"$path\""))
        }
    }

    @Test
    fun squircleIsOneClosedOutline() {
        val side = 1024f
        val steps = m.squircleSteps(side)
        assertEquals(16, steps.size)
        var x = steps[0].second[0]
        var y = steps[0].second[1]
        val startX = x
        val startY = y
        for ((kind, v) in steps.drop(1)) {
            when (kind) {
                0 -> {
                    x = v[0]
                    y = v[1]
                }
                1 -> {
                    x = v[4]
                    y = v[5]
                }
                else -> {
                    // the arc starts where the path is and ends on the same circle
                    val cx = (v[0] + v[2]) / 2f
                    val cy = (v[1] + v[3]) / 2f
                    val r = (v[2] - v[0]) / 2f
                    val a0 = Math.toRadians(v[4].toDouble())
                    assertEquals(x, cx + r * cos(a0).toFloat(), 0.05f)
                    assertEquals(y, cy + r * sin(a0).toFloat(), 0.05f)
                    val a1 = Math.toRadians((v[4] + v[5]).toDouble())
                    x = cx + r * cos(a1).toFloat()
                    y = cy + r * sin(a1).toFloat()
                }
            }
            assertTrue(x in -0.01f..side + 0.01f && y in -0.01f..side + 0.01f)
        }
        // the last corner ends on the top edge, mirrored from the start: the close is a straight edge
        assertEquals(side - startX, x, 0.05f)
        assertEquals(startY, y, 0.05f)
    }

    @Test
    fun loaderLevelsStayInRange() {
        val out = FloatArray(3)
        for (k in 0..100) {
            m.levels(k / 100f, 0.55f, out)
            for (v in out) assertTrue(v in 0.55f..1f)
        }
        // a third of a period apart: the left bar leads
        m.levels(0.5f, 0f, out)
        assertEquals(1f, out[0], 1e-4f)
    }
}
