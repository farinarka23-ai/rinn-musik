package com.auvalys.music.feature.you

import org.junit.Test
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Composite
import java.awt.CompositeContext
import java.awt.Font
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.awt.image.ColorModel
import java.awt.image.Raster
import java.awt.image.WritableRaster
import java.io.File
import javax.imageio.ImageIO

/**
 * Contact sheets of the streak flame drawn by java.awt from the same model the app draws (in the same order, and the
 * lights added together like Compose's BlendMode.Plus on the flame's own layer): every tier and the unlit one on dark
 * and light grounds at the profile's 120 dp, the small sizes, the gallery, the share picture and film strips of the
 * motion. Written only when the environment variable FLAME_SHOTS (or the system property flame.shots) names a folder, so
 * normal runs stay fast.
 */
class FlamePreviewTest {
    @Test
    fun contactSheets() {
        val dir = System.getenv("FLAME_SHOTS") ?: System.getProperty("flame.shots") ?: return
        FlameShots.writeAll(File(dir))
    }
}

/** java.awt has no additive blending: this adds the source to the destination (both premultiplied), like Skia's Plus. */
internal class PlusComposite(private val alpha: Float) : Composite {
    override fun createContext(srcCM: ColorModel, dstCM: ColorModel, hints: RenderingHints?): CompositeContext =
        object : CompositeContext {
            override fun dispose() {}

            override fun compose(src: Raster, dstIn: Raster, dstOut: WritableRaster) {
                val w = minOf(src.width, dstIn.width)
                val h = minOf(src.height, dstIn.height)
                var s: Any? = null
                var d: Any? = null
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        s = src.getDataElements(x + src.minX, y + src.minY, s)
                        d = dstIn.getDataElements(x + dstIn.minX, y + dstIn.minY, d)
                        val sp = srcCM.getRGB(s)
                        val dp = dstCM.getRGB(d)
                        val sa = ((sp ushr 24) and 0xFF) / 255f * alpha
                        val da = ((dp ushr 24) and 0xFF) / 255f
                        val oa = minOf(1f, sa + da)
                        fun ch(shift: Int): Int {
                            val v = ((sp shr shift) and 0xFF) / 255f * sa + ((dp shr shift) and 0xFF) / 255f * da
                            return if (oa <= 0f) 0 else (minOf(oa, v) / oa * 255f + 0.5f).toInt().coerceIn(0, 255)
                        }
                        val argb = ((oa * 255f + 0.5f).toInt() shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
                        dstOut.setDataElements(x + dstOut.minX, y + dstOut.minY, dstCM.getDataElements(argb, null))
                    }
                }
            }
        }
}

internal object FlameShots {
    private val names = listOf("Padam", "Percikan", "Menyala", "Membara", "Berkobar", "Inferno", "Api Biru", "Plasma", "Legenda", "Abadi")

    // the app's own surfaces: page, card (Kamu / Statistik), tile (the gallery)
    private val darkPage = Color(0x0B0C0F)
    private val darkCard = Color(0x15171C)
    private val darkTile = Color(0x1E2128)
    private val lightPage = Color(0xF5F6F8)
    private val lightCard = Color(0xFFFFFF)
    private val lightTile = Color(0xECEEF2)

    private fun argb(v: Int, alpha: Float = 1f): Color {
        val a = (((v ushr 24) and 0xFF) * alpha).toInt().coerceIn(0, 255)
        return Color((v shr 16) and 0xFF, (v shr 8) and 0xFF, v and 0xFF, a)
    }

    private fun colors(c: IntArray) = Array(c.size) { argb(c[it]) }

    private val plusCache = HashMap<Int, PlusComposite>()

    private fun plus(alpha: Float): Composite = plusCache.getOrPut((alpha.coerceIn(0f, 1f) * 1000f).toInt()) { PlusComposite(alpha.coerceIn(0f, 1f)) }

    private fun over(alpha: Float): Composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha.coerceIn(0f, 1f))

    private fun path(f: FlameFrame, s: Int, out: Path2D.Float) {
        val p = f.points[s]
        out.reset()
        out.moveTo(p[0].toDouble(), p[1].toDouble())
        for (k in 0 until f.segs[s]) {
            val o = 2 + k * 6
            out.curveTo(p[o].toDouble(), p[o + 1].toDouble(), p[o + 2].toDouble(), p[o + 3].toDouble(), p[o + 4].toDouble(), p[o + 5].toDouble())
        }
        out.closePath()
    }

    /**
     * One flame of [form] in a [w] x [h] px box at ([x], [y]); [dp] = the box height in dp (how much light it gets);
     * [onLight] for a light surface; [still] draws it as a still picture does. The flame is drawn into its own layer first
     * (the lights add up there), then laid over the ground.
     */
    fun draw(
        g: Graphics2D, form: FlameForm, lit: Boolean, phase: Float, x: Float, y: Float, w: Float, h: Float, events: Boolean,
        dp: Float = 118f, onLight: Boolean = false, still: Boolean = false,
    ) {
        val iw = Math.ceil(w.toDouble()).toInt()
        val ih = Math.ceil(h.toDouble()).toInt()
        val img = BufferedImage(iw, ih, BufferedImage.TYPE_INT_ARGB_PRE)
        val gg = img.createGraphics()
        gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        gg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        gg.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        paint(gg, form, lit, phase, w, h, events, dp, onLight, still)
        gg.dispose()
        g.drawImage(img, Math.round(x), Math.round(y), null)
    }

    private fun paint(g: Graphics2D, form: FlameForm, lit: Boolean, phase: Float, w: Float, h: Float, events: Boolean, dp: Float, onLight: Boolean, still: Boolean) {
        val rig = FlameRig(form, lit)
        val glow = FlameRig.glowFor(dp)
        val l = rig.layout(w, h, glow, onLight)
        val f = rig.build(phase, w, h, events, glow, still)
        val a = f.tintA
        val b = f.tintB
        val mix = f.tintMix
        val wa = 1f - mix
        val save = g.transform

        if (l.glowRx > 0f && f.glowAlpha > 0f) {
            // soft rays (the top tier)
            if (l.rayCount > 0) {
                val rays = Path2D.Float()
                for (i in 0 until l.rayCount) {
                    rays.moveTo(l.rays[i * 6].toDouble(), l.rays[i * 6 + 1].toDouble())
                    rays.lineTo(l.rays[i * 6 + 2].toDouble(), l.rays[i * 6 + 3].toDouble())
                    rays.lineTo(l.rays[i * 6 + 4].toDouble(), l.rays[i * 6 + 5].toDouble())
                    rays.closePath()
                }
                val t0 = g.transform
                g.translate(l.rayX.toDouble(), l.rayY.toDouble())
                g.rotate(f.rayRot.toDouble())
                val r1 = l.rayR1
                for ((tint, alpha) in listOf(a to wa, b to mix)) {
                    if (alpha <= 0f) continue
                    g.composite = plus(f.rayAlpha * alpha)
                    g.paint = RadialGradientPaint(Point2D.Float(0f, 0f), r1, floatArrayOf(0f, l.rayR0 / r1, 1f), colors(l.rayColors[tint]))
                    g.fill(rays)
                    g.paint = RadialGradientPaint(Point2D.Float(0f, 0f), l.ringR, l.ringStops, colors(l.ringColors[tint]))
                    g.fill(Ellipse2D.Float(-l.ringR, -l.ringR, l.ringR * 2, l.ringR * 2))
                }
                g.transform = t0
            }
            // the halo and the pool of light under the base, added to each other
            for ((tint, alpha) in listOf(a to wa, b to mix)) {
                if (alpha <= 0f) continue
                val t0 = g.transform
                val rx = l.glowRx * f.glowScale
                val ry = l.glowRy * f.glowScale
                g.translate(l.glowX.toDouble(), l.glowY.toDouble())
                g.scale((rx / ry).toDouble(), 1.0)
                g.composite = plus(f.glowAlpha * alpha)
                g.paint = RadialGradientPaint(Point2D.Float(0f, 0f), ry, l.glowStops, colors(l.glowColors[tint]))
                g.fill(Ellipse2D.Float(-ry, -ry, ry * 2, ry * 2))
                g.transform = t0
            }
            // the pool of light under the base keeps to the nearer palette and fades out and in while the palettes change
            val t0 = g.transform
            g.translate(l.poolX.toDouble(), l.poolY.toDouble())
            g.scale(1.0, (l.poolRy / l.poolRx).toDouble())
            g.composite = plus(f.glowAlpha * f.tintDip)
            g.paint = RadialGradientPaint(Point2D.Float(0f, 0f), l.poolRx, floatArrayOf(0f, 1f), colors(l.poolColors[f.tintNear]))
            g.fill(Ellipse2D.Float(-l.poolRx, -l.poolRx, l.poolRx * 2, l.poolRx * 2))
            g.transform = t0
        }

        // the bloom hugging the flame, behind it
        if (l.bloomRx > 0f && f.bloomAlpha > 0f) {
            val t0 = g.transform
            val sc = f.bloomScale
            g.translate(l.bloomX.toDouble(), l.bloomY.toDouble())
            g.scale((l.bloomRx / l.bloomRy * sc).toDouble(), sc.toDouble())
            g.composite = plus(f.bloomAlpha * f.tintDip)
            g.paint = RadialGradientPaint(Point2D.Float(0f, 0f), l.bloomRy, l.bloomStops, colors(l.bloomColors[f.tintNear]))
            g.fill(Ellipse2D.Float(-l.bloomRy, -l.bloomRy, l.bloomRy * 2, l.bloomRy * 2))
            g.transform = t0
        }

        val inner = form.layers.size - 1
        val shape = Path2D.Float()
        fun brush(tint: Int, li: Int): java.awt.Paint =
            if (li == inner && l.heartR > 0f) {
                RadialGradientPaint(
                    Point2D.Float(l.heartX, l.heartY), l.heartR, floatArrayOf(0f, 0.5f, 1f),
                    arrayOf(argb(l.heart[tint]), argb(l.layerTop[tint][li]), argb(l.layerBase[tint][li])),
                )
            } else {
                LinearGradientPaint(Point2D.Float(0f, l.layerTopY[li]), Point2D.Float(0f, l.layerBaseY[li] + 0.5f), floatArrayOf(0f, 1f), arrayOf(argb(l.layerTop[tint][li]), argb(l.layerBase[tint][li])))
            }
        for (s in 0 until f.count) {
            path(f, s, shape)
            val li = f.layerOf[s]
            val sa = f.alphaOf[s]
            g.composite = over(sa)
            g.paint = brush(a, li)
            g.fill(shape)
            if (mix > 0f) {
                g.composite = over(sa * mix)
                g.paint = brush(b, li)
                g.fill(shape)
            }
            if (s == 0 && l.rimWidth > 0f) {
                g.stroke = BasicStroke(l.rimWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                val tint = f.tintNear
                g.composite = over(1f)
                g.paint = LinearGradientPaint(Point2D.Float(0f, l.layerTopY[0]), Point2D.Float(0f, l.layerBaseY[0]), floatArrayOf(0f, 1f), arrayOf(argb(l.rimTop[tint]), argb(l.rimBase[tint])))
                g.draw(shape)
            }
        }

        // the wisps: the unit shape, moved, turned and scaled
        if (f.wispCount > 0) {
            val unit = Path2D.Float()
            val w = FlameRig.WISP_SHAPE
            unit.moveTo(w[0].toDouble(), w[1].toDouble())
            for (k in 0 until 4) unit.curveTo(w[2 + k * 6].toDouble(), w[3 + k * 6].toDouble(), w[4 + k * 6].toDouble(), w[5 + k * 6].toDouble(), w[6 + k * 6].toDouble(), w[7 + k * 6].toDouble())
            unit.closePath()
            val tint = if (mix < 0.5f) a else b
            for (e in 0 until f.wispCount) {
                val t0 = g.transform
                g.translate(f.wispX[e].toDouble(), f.wispY[e].toDouble())
                g.rotate(f.wispRot[e].toDouble())
                g.scale(f.wispH[e].toDouble(), f.wispH[e].toDouble())
                g.composite = over(f.wispAlpha[e])
                g.paint = LinearGradientPaint(Point2D.Float(0f, -1f), Point2D.Float(0f, 0f), floatArrayOf(0f, 1f), arrayOf(argb(l.wispTop[tint]), argb(l.wispBase[tint])))
                g.fill(unit)
                g.transform = t0
            }
        }

        // the glow on the hot core
        if (l.coreRx > 0f && f.coreAlpha > 0f) {
            run {
                val tint = f.tintNear
                val alpha = 1f
                val t0 = g.transform
                val sc = f.coreScale
                g.translate(l.coreX.toDouble(), l.coreY.toDouble())
                g.scale((l.coreRx / l.coreRy * sc).toDouble(), sc.toDouble())
                g.composite = plus(f.coreAlpha * alpha)
                g.paint = RadialGradientPaint(Point2D.Float(0f, 0f), l.coreRy, l.coreStops, colors(l.coreColors[tint]))
                g.fill(Ellipse2D.Float(-l.coreRy, -l.coreRy, l.coreRy * 2, l.coreRy * 2))
                g.transform = t0
            }
        }

        // the embers, with a soft light round the bigger ones
        for (e in 0 until f.emberCount) {
            val r = f.emberR[e]
            val gl = f.emberGlow[e]
            if (gl > 0f) {
                val c = l.emberGlow
                g.composite = plus(1f)
                g.paint = RadialGradientPaint(
                    Point2D.Float(f.emberX[e], f.emberY[e]), r * 3.2f, floatArrayOf(0f, 1f),
                    arrayOf(argb(c, gl), argb(c, 0f)),
                )
                g.fill(Ellipse2D.Float(f.emberX[e] - r * 3.2f, f.emberY[e] - r * 3.2f, r * 6.4f, r * 6.4f))
            }
            g.composite = plus(f.emberAlpha[e])
            g.paint = argb(f.emberColor[e])
            g.fill(Ellipse2D.Float(f.emberX[e] - r, f.emberY[e] - r, r * 2, r * 2))
        }

        if (l.glintR > 0f) {
            g.composite = over(1f)
            g.paint = RadialGradientPaint(Point2D.Float(l.glintX, l.glintY), l.glintR * 3f, floatArrayOf(0f, 0.35f, 1f), arrayOf(argb(l.glint, 0.95f), argb(l.glint, 0.35f), argb(l.glint, 0f)))
            g.fill(Ellipse2D.Float(l.glintX - l.glintR * 3f, l.glintY - l.glintR * 3f, l.glintR * 6f, l.glintR * 6f))
        }
        g.composite = over(1f)
        g.transform = save
    }

    private fun image(w: Int, h: Int, bg: Color): Pair<BufferedImage, Graphics2D> {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = bg
        g.fillRect(0, 0, w, h)
        return img to g
    }

    private fun save(img: BufferedImage, dir: File, name: String) {
        dir.mkdirs()
        ImageIO.write(img, "png", File(dir, name))
    }

    private fun ink(bg: Color) = if (bg.red < 128) Color(0xEBEBF5) else Color(0x3C3C43)

    private fun form(i: Int) = if (i < 10) FlameForms.TIERS[i] else FlameForms.UNLIT

    private fun old(i: Int) = if (i < 10) OldFlameAwt.tiers[i] else OldFlameAwt.unlit

    /**
     * Draws the flame the app showed before this one, for the comparison sheets: (graphics, tier 0..10, lit, x, y, w, h,
     * dp). Not set in normal runs (the sheets then show OLD and NEW only).
     */
    var current: ((Graphics2D, Int, Boolean, Float, Float, Float, Float, Float) -> Unit)? = null

    /** Every tier and the unlit one in a box of [boxDp] x [boxDp] dp at [d] px a dp, still, on a card, in rows of [perRow]. */
    private fun sheet(dir: File, name: String, boxW: Float, boxH: Float, d: Float, page: Color, card: Color, onLight: Boolean, perRow: Int, still: Boolean = true, labels: Boolean = true) {
        val bw = (boxW * d).toInt()
        val bh = (boxH * d).toInt()
        val gap = (14 * d / 2.5f).toInt().coerceAtLeast(8)
        val labelH = if (labels) 26 else 0
        val rows = (11 + perRow - 1) / perRow
        val (img, g) = image(gap + perRow * (bw + gap), gap + rows * (bh + gap + labelH), page)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 14)
        for (t in 0 until 11) {
            val x = gap + (t % perRow) * (bw + gap)
            val y = gap + (t / perRow) * (bh + gap + labelH)
            g.color = card
            g.fillRoundRect(x, y, bw, bh, (24 * d / 2.5f).toInt(), (24 * d / 2.5f).toInt())
            draw(g, form(t), t < 10, FLAME_STILL, x.toFloat(), y.toFloat(), bw.toFloat(), bh.toFloat(), true, boxH, onLight, still)
            if (labels) {
                g.color = ink(page)
                g.drawString(if (t < 10) "${t} ${names[t]}" else "Belum menyala", x + 6, y + bh + 18)
            }
        }
        save(img, dir, name)
    }

    /**
     * OLD (the chunky flame before v3) | [current] (when set) | NEW for [tiers] (10 = unlit): the gallery tile size (104 x
     * 118 dp) at 2.5x and the banner flame (52 x 60 dp) at 2.5x; each on its own card so the box edges show.
     */
    private fun compare(dir: File, name: String, tiers: IntArray, page: Color, card: Color, onLight: Boolean) {
        val d = 2.5f
        val bw = 104f * d
        val bh = 118f * d
        val nw = 52f * d
        val nh = 60f * d
        val label = 110
        val gap = 14
        val rowH = bh.toInt() + gap
        val cur = current
        val heads = if (cur != null) listOf("OLD (before v3)", "CURRENT (v3)", "NEW", "CURRENT 52", "NEW 52") else listOf("OLD (before v3)", "NEW", "NEW 52")
        val widths = if (cur != null) listOf(bw, bw, bw, nw, nw) else listOf(bw, bw, nw)
        val cols = IntArray(heads.size)
        var x = label
        for (i in heads.indices) {
            cols[i] = x
            x += widths[i].toInt() + gap
        }
        val (img, g) = image(x, 36 + tiers.size * rowH, page)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 16)
        g.color = ink(page)
        heads.forEachIndexed { i, s -> g.drawString(s, cols[i] + 4, 24) }
        tiers.forEachIndexed { r, t ->
            val y = 36 + r * rowH
            val lit = t < 10
            g.color = ink(page)
            g.drawString(if (t < 10) names[t] else "Belum menyala", 8, y + rowH / 2)
            fun cardAt(cx: Int, cw: Float, ch: Float) {
                g.color = card
                g.fillRoundRect(cx, y, cw.toInt(), ch.toInt(), 24, 24)
            }
            var c = 0
            cardAt(cols[c], bw, bh)
            OldFlameAwt.draw(g, old(t), lit, 0.18f, cols[c].toFloat(), y.toFloat(), bw, bh)
            c++
            if (cur != null) {
                cardAt(cols[c], bw, bh)
                cur(g, t, lit, cols[c].toFloat(), y.toFloat(), bw, bh, 118f)
                c++
            }
            cardAt(cols[c], bw, bh)
            draw(g, form(t), lit, FLAME_STILL, cols[c].toFloat(), y.toFloat(), bw, bh, true, 118f, onLight, true)
            c++
            if (cur != null) {
                cardAt(cols[c], nw, nh)
                cur(g, t, lit, cols[c].toFloat(), y.toFloat(), nw, nh, 60f)
                c++
            }
            cardAt(cols[c], nw, nh)
            draw(g, form(t), lit, FLAME_STILL, cols[c].toFloat(), y.toFloat(), nw, nh, true, 60f, onLight, true)
        }
        save(img, dir, name)
    }

    /** The two small sizes of every tier: the banner flame (52 x 60 dp) and a 24 x 28 dp one, at 4x, on a dark and a light card. */
    private fun small(dir: File) {
        val d = 4f
        for ((name, page, card, onLight) in listOf(Quad("small-dark.png", darkPage, darkCard, false), Quad("small-light.png", lightPage, lightCard, true))) {
            val b1w = (52 * d).toInt()
            val b1h = (60 * d).toInt()
            val b2w = (24 * d).toInt()
            val b2h = (28 * d).toInt()
            val gap = 12
            val (img, g) = image(gap + 11 * (b1w + gap) / 1, gap * 3 + b1h + b2h, page)
            for (t in 0 until 11) {
                val x = gap + t * (b1w + gap)
                g.color = card
                g.fillRoundRect(x, gap, b1w, b1h, 56, 56)
                draw(g, form(t), t < 10, FLAME_STILL, x.toFloat(), gap.toFloat(), b1w.toFloat(), b1h.toFloat(), true, 60f, onLight, true)
                g.color = card
                g.fillRoundRect(x, gap * 2 + b1h, b2w, b2h, 28, 28)
                draw(g, form(t), t < 10, FLAME_STILL, x.toFloat(), (gap * 2 + b1h).toFloat(), b2w.toFloat(), b2h.toFloat(), true, 28f, onLight, true)
            }
            save(img, dir, name)
        }
    }

    private data class Quad(val a: String, val b: Color, val c: Color, val d: Boolean)

    /** The gallery as it looks: tiles of 104 x 118 dp flames at 2.5x on a sheet, light and dark. */
    private fun gallery(dir: File) {
        val d = 2.5f
        val bw = 104f * d
        val bh = 118f * d
        val tile = (bw + 40).toInt()
        val cols = 5
        val rows = 2
        val (img, g) = image(cols * tile * 2 + 40, rows * (bh.toInt() + 40) + 20, lightPage)
        for ((side, bg) in listOf(0 to lightTile, 1 to darkTile)) {
            val x0 = side * (cols * tile + 20) + 10
            g.color = if (side == 0) lightCard else darkCard
            g.fillRect(x0 - 10, 0, cols * tile + 20, img.height)
            for (i in 1 until FlameForms.TIERS.size) {
                val c = (i - 1) % cols
                val r = (i - 1) / cols
                val x = x0 + c * tile
                val y = 10 + r * (bh.toInt() + 40)
                g.color = bg
                g.fillRoundRect(x, y, tile - 10, bh.toInt() + 30, 60, 60)
                draw(g, FlameForms.TIERS[i], true, FLAME_STILL, x + 15f, y + 15f, bw, bh, true, 118f, side == 0, true)
            }
        }
        save(img, dir, "gallery.png")
    }

    /** [frames] moments [step] seconds apart from [start], with breaks, wisps and embers, for the motion. */
    private fun film(dir: File, tier: Int, start: Float, step: Float, frames: Int, perRow: Int, page: Color, onLight: Boolean, name: String) {
        val bw = 260
        val bh = 296
        val rows = (frames + perRow - 1) / perRow
        val (img, g) = image(perRow * bw, rows * bh, page)
        for (k in 0 until frames) {
            val t = start + k * step
            draw(g, FlameForms.TIERS[tier], true, t / FlameNoise.LOOP_S, (k % perRow * bw).toFloat(), (k / perRow * bh).toFloat(), bw.toFloat(), bh.toFloat(), true, 118f, onLight)
        }
        save(img, dir, name)
    }

    /** The share picture's big flame and its ladder of every tier. */
    private fun poster(dir: File) {
        val (img, g) = image(1080, 760, Color(0x08080B))
        draw(g, FlameForms.TIERS[5], true, 0.18f, 330f, 20f, 420f, 520f, true, 520f, false, true)
        val step = 920f / FlameForms.TIERS.size
        for (i in FlameForms.TIERS.indices) {
            val cx = 80f + step / 2 + i * step
            draw(g, FlameForms.TIERS[i], true, 0.18f, cx - 22f, 600f, 44f, 54f, true, 54f, false, true)
        }
        save(img, dir, "poster.png")
    }

    fun writeAll(dir: File) {
        sheet(dir, "tiers-dark.png", 120f, 120f, 2.5f, darkPage, darkCard, false, 6)
        sheet(dir, "tiers-light.png", 120f, 120f, 2.5f, lightPage, lightCard, true, 6)
        small(dir)
        val warm = intArrayOf(1, 2, 3, 4, 5, 10)
        val cool = intArrayOf(6, 7, 8, 9)
        compare(dir, "compare-warm-dark.png", warm, darkPage, darkTile, false)
        compare(dir, "compare-warm-light.png", warm, lightPage, lightTile, true)
        compare(dir, "compare-cool-dark.png", cool, darkPage, darkTile, false)
        compare(dir, "compare-cool-light.png", cool, lightPage, lightTile, true)
        gallery(dir)
        poster(dir)
        for (tier in listOf(2, 5, 8, 9)) film(dir, tier, 3f, 0.42f, 6, 6, darkCard, false, "film-$tier.png")
        film(dir, 5, 3f, 0.42f, 6, 6, lightCard, true, "film-5-light.png")
        // the iridescent tier over one whole turn of its 7 palettes (30 s), one frame per palette, dark and light
        film(dir, 9, 0f, 30f / 7f, 7, 7, darkCard, false, "film-9-hue.png")
        film(dir, 9, 0f, 30f / 7f, 7, 7, lightCard, true, "film-9-hue-light.png")
    }
}
