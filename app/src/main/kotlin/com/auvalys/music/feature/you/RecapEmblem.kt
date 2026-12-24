package com.auvalys.music.feature.you

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The colours of an emblem: the [badge] disc (transparent = none), the mark ([ink]; [accent] is the same since v3), the
 * cut parts ([light]: the colour behind the mark, so eyes and inner lines read as cut out), and an optional [ring].
 */
internal class EmblemColors(val badge: Color, val ink: Color, val accent: Color, val light: Color, val ring: Color = Color.Transparent, val ringWidth: Float = 0f)

/**
 * The characters' emblems (b58, after the owner's "not comic-like"): one solid geometric mark per [RecapCharacter],
 * drawn for Auvalys (not traced, no emoji, no icon set), all on the same construction: a 120 x 120 box, the creature
 * inside a radius of about 46, ONE colour for the mark with its details cut out (eyes, inner lines) in the colour
 * behind it, line parts in one weight (6) and cut lines in one weight (3); no faces with coloured pupils, no mouths. The data is generated from one source (`tools/recap_emblems.py`, which also draws a preview sheet);
 * paths are parsed once and shared by the story (Compose) and the share picture (the
 * same drawing through a CanvasDrawScope).
 */
internal object RecapEmblem {
    const val BOX = 120f
    const val BADGE_R = 56f

    enum class Role { INK, ACCENT, LIGHT }

    /** One layer: a fill (width 0) or a round stroke of [width] box units, in SVG path syntax. */
    class Layer(val role: Role, val width: Float, val d: String)

    private class Parsed(val role: Role, val stroke: Stroke?, val path: Path)

    private val parsed = HashMap<RecapCharacter, List<Parsed>>()

    private fun paths(c: RecapCharacter): List<Parsed> =
        synchronized(parsed) {
            parsed.getOrPut(c) {
                ART.getValue(c).map { l ->
                    Parsed(l.role, if (l.width > 0f) Stroke(l.width, cap = StrokeCap.Round, join = StrokeJoin.Round) else null, PathParser().parsePathString(l.d).toPath())
                }
            }
        }

    /** The layers of every character (for tests: every character has art, every path parses). */
    fun layers(c: RecapCharacter): Array<Layer> = ART.getValue(c)

    /**
     * Draws the emblem of [c] in a square of side [side] whose top left is [topLeft]: the badge disc, its ring, then
     * the creature's layers. No allocation per frame: the paths are made once; [scale] (around the centre) and
     * [rotation] (degrees) let a reveal turn and grow it without new objects.
     */
    fun DrawScope.drawEmblem(c: RecapCharacter, colors: EmblemColors, topLeft: Offset, side: Float, scale: Float = 1f, rotation: Float = 0f, alpha: Float = 1f) {
        val k = side / BOX * scale
        if (k <= 0f) return
        val cx = topLeft.x + side / 2f
        val cy = topLeft.y + side / 2f
        withTransform({
            translate(cx, cy)
            if (rotation != 0f) rotate(rotation, Offset.Zero)
            scale(k, k, Offset.Zero)
            translate(-BOX / 2f, -BOX / 2f)
        }) {
            val centre = Offset(BOX / 2f, BOX / 2f)
            if (colors.badge.alpha > 0f) drawCircle(colors.badge, BADGE_R, centre, alpha = alpha)
            if (colors.ring.alpha > 0f && colors.ringWidth > 0f) drawCircle(colors.ring, BADGE_R - colors.ringWidth / 2f, centre, style = Stroke(colors.ringWidth), alpha = alpha)
            for (p in paths(c)) {
                val col =
                    when (p.role) {
                        Role.INK -> colors.ink
                        Role.ACCENT -> colors.accent
                        Role.LIGHT -> colors.light
                    }
                if (p.stroke != null) drawPath(p.path, col, alpha = alpha, style = p.stroke) else drawPath(p.path, col, alpha = alpha)
            }
        }
    }

    private val ART: Map<RecapCharacter, Array<Layer>> by lazy {
        mapOf(
            RecapCharacter.GARUDA to arrayOf(
                Layer(Role.INK, 0f, "M63,61 L55,25 C54,21 57,19 60,21 L63,29 L67,25 L67,35 L73,33 L71,45 L77,45 L70,59 Z"),
                Layer(Role.INK, 0f, "M33,79 L14,84 L21,90 L12,96 L25,94 L22,103 L38,86 Z"),
                Layer(Role.LIGHT, 6f, "M64,64 L40,22 C38,18 32,16 28,18"),
                Layer(Role.INK, 0f, "M64,64 L40,22 C38,18 32,16 28,18 L34,26 L24,24 L32,34 L20,34 L30,44 L18,46 L30,54 L22,60 L46,72 Z"),
                Layer(Role.LIGHT, 3f, "M36,28 L58,62 M30,38 L55,65 M27,49 L52,68"),
                Layer(Role.LIGHT, 5f, "M30,80 C40,70 58,62 76,58 C84,56 90,58 92,62"),
                Layer(Role.INK, 0f, "M30,80 C40,70 58,62 76,58 C84,56 90,58 92,62 C84,66 70,72 56,78 C46,82 38,84 30,80 Z"),
                Layer(Role.INK, 0f, "M78.5,52 A9.5,9.5 0 1,0 97.5,52 A9.5,9.5 0 1,0 78.5,52 Z"),
                Layer(Role.INK, 0f, "M95,47 C102,47 108,51 109,58 C105,56 100,56 96,57.5 Z"),
                Layer(Role.INK, 0f, "M83.03,44.18 L68.35,40.65 Q65.71,41.07 67.46,43.09 L80.97,49.82 Z"),
                Layer(Role.INK, 0f, "M86.73,41.99 L75.43,31.98 Q72.9,31.11 73.5,33.72 L82.27,46.01 Z"),
                Layer(Role.LIGHT, 2.6f, "M95,46.5 C96.5,50 96.5,54 95.5,57.5"),
                Layer(Role.LIGHT, 0f, "M88,50.5 A2.5,2.5 0 1,0 93,50.5 A2.5,2.5 0 1,0 88,50.5 Z"),
                Layer(Role.LIGHT, 2.4f, "M84.5,46 L93.5,47.5"),
            ),
            RecapCharacter.DRAGON to arrayOf(
                Layer(Role.INK, 15f, "M24,104 C38,108 52,100 50,88 C48,76 33,74 33,62 C33,48 50,41 64,47"),
                Layer(Role.INK, 0f, "M32,58 L22,54 L29,66 Z"),
                Layer(Role.INK, 0f, "M40,45 L35,36 L47,42 Z"),
                Layer(Role.INK, 0f, "M52,94 L60,102 L48,101 Z"),
                Layer(Role.INK, 0f, "M20,101 L12,96 L18,108 Z"),
                Layer(Role.INK, 0f, "M58,50 C56,40 61,32 69,28 L86,23 L104,29 L109,36 L94,38 L107,45 L92,48 L84,56 C76,59 65,57 58,50 Z"),
                Layer(Role.INK, 0f, "M65,30 L59,11 L72,24 Z"),
                Layer(Role.INK, 0f, "M72,27 L72,7 L80,24 Z"),
                Layer(Role.INK, 0f, "M79,25 L87,9 L87,24 Z"),
                Layer(Role.LIGHT, 0f, "M87.52,32.25 L87.56,32.63 L87.5,33.01 L87.36,33.4 L87.14,33.77 L86.84,34.13 L86.47,34.46 L86.04,34.75 L85.56,35 L85.04,35.2 L84.5,35.35 L83.94,35.44 L83.39,35.46 L82.85,35.43 L82.33,35.34 L81.86,35.19 L81.44,34.99 L81.09,34.73 L80.81,34.44 L80.6,34.11 L80.48,33.75 L80.44,33.37 L80.5,32.99 L80.64,32.6 L80.86,32.23 L81.16,31.87 L81.53,31.54 L81.96,31.25 L82.44,31 L82.96,30.8 L83.5,30.65 L84.06,30.56 L84.61,30.54 L85.15,30.57 L85.67,30.66 L86.14,30.81 L86.56,31.01 L86.91,31.27 L87.19,31.56 L87.4,31.89 Z"),
                Layer(Role.INK, 4f, "M89,50 C93,58 91,65 84,67"),
                Layer(Role.LIGHT, 3f, "M60,48 C66,52 74,53 82,51"),
            ),
            RecapCharacter.OWL to arrayOf(
                Layer(Role.INK, 6f, "M24,101 L96,101"),
                Layer(Role.INK, 0f, "M33,27 L46,39 Q60,35 74,39 L87,27 L87,70 Q87,96 60,96 Q33,96 33,70 Z"),
                Layer(Role.LIGHT, 0f, "M36.5,56 A11.5,11.5 0 1,0 59.5,56 A11.5,11.5 0 1,0 36.5,56 Z"),
                Layer(Role.LIGHT, 0f, "M60.5,56 A11.5,11.5 0 1,0 83.5,56 A11.5,11.5 0 1,0 60.5,56 Z"),
                Layer(Role.LIGHT, 0f, "M50,66 L70,66 L60,77 Z"),
                Layer(Role.INK, 0f, "M43,56 A5,5 0 1,0 53,56 A5,5 0 1,0 43,56 Z"),
                Layer(Role.INK, 0f, "M67,56 A5,5 0 1,0 77,56 A5,5 0 1,0 67,56 Z"),
                Layer(Role.INK, 0f, "M56.5,64 L63.5,64 L60,72 Z"),
                Layer(Role.LIGHT, 3f, "M39,72 C40,82 45,89 52,92 M81,72 C80,82 75,89 68,92"),
            ),
            RecapCharacter.ROOSTER to arrayOf(
                Layer(Role.INK, 7f, "M82,66 C90,54 91,40 84,28"),
                Layer(Role.INK, 7f, "M86,70 C99,62 104,49 101,36"),
                Layer(Role.INK, 7f, "M87,78 C101,77 109,68 111,55"),
                Layer(Role.INK, 0f, "M33,64 L95,64 C95,85 81,96 64,96 C47,96 33,85 33,64 Z"),
                Layer(Role.INK, 0f, "M35,66 L36,42 L53,42 L60,66 Z"),
                Layer(Role.INK, 0f, "M33.5,38 A11,11 0 1,0 55.5,38 A11,11 0 1,0 33.5,38 Z"),
                Layer(Role.INK, 0f, "M35,31 L36.5,20 L41,26 L44.5,16 L48.5,25 L53.5,19 L54,31 Z"),
                Layer(Role.INK, 0f, "M34,35 L23,39.5 L34,43.5 Z"),
                Layer(Role.INK, 0f, "M36,46 C35.5,52 38,55.5 41.5,54.5 C44,53 43.5,49 41,46 Z"),
                Layer(Role.LIGHT, 0f, "M40.2,36 A2.8,2.8 0 1,0 45.8,36 A2.8,2.8 0 1,0 40.2,36 Z"),
                Layer(Role.LIGHT, 3f, "M55,73 L81,73 L73,84 L61,84 Z"),
                Layer(Role.INK, 5f, "M57,97 L57,107 M71,97 L71,107 M52,107 L61,107 M66,107 L75,107"),
            ),
            RecapCharacter.BEE to arrayOf(
                Layer(Role.INK, 0f, "M49.36,32.04 L51.65,34.18 L53.68,36.5 L55.4,38.96 L56.77,41.5 L57.74,44.05 L58.31,46.55 L58.44,48.93 L58.15,51.15 L57.44,53.14 L56.32,54.86 L54.83,56.26 L52.99,57.3 L50.86,57.98 L48.48,58.25 L45.92,58.13 L43.25,57.61 L40.51,56.71 L37.79,55.44 L35.14,53.85 L32.64,51.96 L30.35,49.82 L28.32,47.5 L26.6,45.04 L25.23,42.5 L24.26,39.95 L23.69,37.45 L23.56,35.07 L23.85,32.85 L24.56,30.86 L25.68,29.14 L27.17,27.74 L29.01,26.7 L31.14,26.02 L33.52,25.75 L36.08,25.87 L38.75,26.39 L41.49,27.29 L44.21,28.56 L46.86,30.15 Z"),
                Layer(Role.INK, 0f, "M87.36,51.96 L84.86,53.85 L82.21,55.44 L79.49,56.71 L76.75,57.61 L74.08,58.13 L71.52,58.25 L69.14,57.98 L67.01,57.3 L65.17,56.26 L63.68,54.86 L62.56,53.14 L61.85,51.15 L61.56,48.93 L61.69,46.55 L62.26,44.05 L63.23,41.5 L64.6,38.96 L66.32,36.5 L68.35,34.18 L70.64,32.04 L73.14,30.15 L75.79,28.56 L78.51,27.29 L81.25,26.39 L83.92,25.87 L86.48,25.75 L88.86,26.02 L90.99,26.7 L92.83,27.74 L94.32,29.14 L95.44,30.86 L96.15,32.85 L96.44,35.07 L96.31,37.45 L95.74,39.95 L94.77,42.5 L93.4,45.04 L91.68,47.5 L89.65,49.82 Z"),
                Layer(Role.INK, 0f, "M46.74,54.48 L48.61,55.27 L50.38,56.22 L51.98,57.32 L53.39,58.53 L54.57,59.83 L55.49,61.18 L56.13,62.55 L56.46,63.91 L56.49,65.22 L56.22,66.45 L55.64,67.57 L54.77,68.55 L53.64,69.37 L52.27,70.02 L50.7,70.46 L48.97,70.7 L47.11,70.72 L45.17,70.52 L43.21,70.12 L41.26,69.52 L39.39,68.73 L37.62,67.78 L36.02,66.68 L34.61,65.47 L33.43,64.17 L32.51,62.82 L31.87,61.45 L31.54,60.09 L31.51,58.78 L31.78,57.55 L32.36,56.43 L33.23,55.45 L34.36,54.63 L35.73,53.98 L37.3,53.54 L39.03,53.3 L40.89,53.28 L42.83,53.48 L44.79,53.88 Z"),
                Layer(Role.INK, 0f, "M78.74,69.52 L76.79,70.12 L74.83,70.52 L72.89,70.72 L71.03,70.7 L69.3,70.46 L67.73,70.02 L66.36,69.37 L65.23,68.55 L64.36,67.57 L63.78,66.45 L63.51,65.22 L63.54,63.91 L63.87,62.55 L64.51,61.18 L65.43,59.83 L66.61,58.53 L68.02,57.32 L69.62,56.22 L71.39,55.27 L73.26,54.48 L75.21,53.88 L77.17,53.48 L79.11,53.28 L80.97,53.3 L82.7,53.54 L84.27,53.98 L85.64,54.63 L86.77,55.45 L87.64,56.43 L88.22,57.55 L88.49,58.78 L88.46,60.09 L88.13,61.45 L87.49,62.82 L86.57,64.17 L85.39,65.47 L83.98,66.68 L82.38,67.78 L80.61,68.73 Z"),
                Layer(Role.LIGHT, 6f, "M47,62 C47,54 53,50 60,50 C67,50 73,54 73,62 L73,80 C73,92 66,100 60,106 C54,100 47,92 47,80 Z M50,44 A10,10 0 1,0 70,44 A10,10 0 1,0 50,44 Z"),
                Layer(Role.LIGHT, 3f, "M49.36,32.04 L51.65,34.18 L53.68,36.5 L55.4,38.96 L56.77,41.5 L57.74,44.05 L58.31,46.55 L58.44,48.93 L58.15,51.15 L57.44,53.14 L56.32,54.86 L54.83,56.26 L52.99,57.3 L50.86,57.98 L48.48,58.25 L45.92,58.13 L43.25,57.61 L40.51,56.71 L37.79,55.44 L35.14,53.85 L32.64,51.96 L30.35,49.82 L28.32,47.5 L26.6,45.04 L25.23,42.5 L24.26,39.95 L23.69,37.45 L23.56,35.07 L23.85,32.85 L24.56,30.86 L25.68,29.14 L27.17,27.74 L29.01,26.7 L31.14,26.02 L33.52,25.75 L36.08,25.87 L38.75,26.39 L41.49,27.29 L44.21,28.56 L46.86,30.15 Z M87.36,51.96 L84.86,53.85 L82.21,55.44 L79.49,56.71 L76.75,57.61 L74.08,58.13 L71.52,58.25 L69.14,57.98 L67.01,57.3 L65.17,56.26 L63.68,54.86 L62.56,53.14 L61.85,51.15 L61.56,48.93 L61.69,46.55 L62.26,44.05 L63.23,41.5 L64.6,38.96 L66.32,36.5 L68.35,34.18 L70.64,32.04 L73.14,30.15 L75.79,28.56 L78.51,27.29 L81.25,26.39 L83.92,25.87 L86.48,25.75 L88.86,26.02 L90.99,26.7 L92.83,27.74 L94.32,29.14 L95.44,30.86 L96.15,32.85 L96.44,35.07 L96.31,37.45 L95.74,39.95 L94.77,42.5 L93.4,45.04 L91.68,47.5 L89.65,49.82 Z"),
                Layer(Role.INK, 0f, "M47,62 C47,54 53,50 60,50 C67,50 73,54 73,62 L73,80 C73,92 66,100 60,106 C54,100 47,92 47,80 Z"),
                Layer(Role.INK, 0f, "M50,44 A10,10 0 1,0 70,44 A10,10 0 1,0 50,44 Z"),
                Layer(Role.INK, 0f, "M52.5,29 A7.5,7.5 0 1,0 67.5,29 A7.5,7.5 0 1,0 52.5,29 Z"),
                Layer(Role.LIGHT, 0f, "M46,66 L74,66 L74,72 L46,72 Z"),
                Layer(Role.LIGHT, 0f, "M46,80 L74,80 L73.6,86 L46.4,86 Z"),
                Layer(Role.INK, 4f, "M56,23 L50,13 L45,12 M64,23 L70,13 L75,12"),
            ),
            RecapCharacter.ELEPHANT to arrayOf(
                Layer(Role.INK, 0f, "M44,96 L44,62 C44,46 58,36 76,36 C92,36 101,47 101,63 L101,96 L89,96 L89,83 L58,83 L58,96 Z"),
                Layer(Role.INK, 0f, "M21.5,57 A18.5,18.5 0 1,0 58.5,57 A18.5,18.5 0 1,0 21.5,57 Z"),
                Layer(Role.INK, 10f, "M26,63 C20,79 23,91 31,96 C36,99 41,95 38,90"),
                Layer(Role.LIGHT, 3f, "M50,42 C63,39 71,49 69,62 C67,74 58,78 50,75"),
                Layer(Role.LIGHT, 0f, "M30.3,52 A3.2,3.2 0 1,0 36.7,52 A3.2,3.2 0 1,0 30.3,52 Z"),
                Layer(Role.LIGHT, 3.5f, "M31,71 C33,76 37,78 42,77"),
                Layer(Role.INK, 4f, "M101,61 C106,65 107,71 105,76"),
            ),
            RecapCharacter.LION to arrayOf(
                Layer(Role.INK, 0f, "M60,12 L72,19 L84,14 L87,27 L100,28 L97,41 L108,48 L99,58 L106,70 L93,74 L93,88 L80,88 L73,100 L60,108 L47,100 L40,88 L27,88 L27,74 L14,70 L21,58 L12,48 L23,41 L20,28 L33,27 L36,14 L48,19 Z"),
                Layer(Role.LIGHT, 0f, "M41,41 C47,32 73,32 79,41 L76.5,64 C74.5,77 68,86.5 60,88.5 C52,86.5 45.5,77 43.5,64 Z"),
                Layer(Role.LIGHT, 0f, "M37.5,38 A7.5,7.5 0 1,0 52.5,38 A7.5,7.5 0 1,0 37.5,38 Z"),
                Layer(Role.LIGHT, 0f, "M67.5,38 A7.5,7.5 0 1,0 82.5,38 A7.5,7.5 0 1,0 67.5,38 Z"),
                Layer(Role.INK, 0f, "M41.4,38 A3.6,3.6 0 1,0 48.6,38 A3.6,3.6 0 1,0 41.4,38 Z"),
                Layer(Role.INK, 0f, "M71.4,38 A3.6,3.6 0 1,0 78.6,38 A3.6,3.6 0 1,0 71.4,38 Z"),
                Layer(Role.INK, 0f, "M46.5,51 L56.5,54 L55.5,57.5 L46,55 Z"),
                Layer(Role.INK, 0f, "M73.5,51 L63.5,54 L64.5,57.5 L74,55 Z"),
                Layer(Role.INK, 0f, "M56,55 L64,55 L66,65 L69,66 L64,73 L56,73 L51,66 L54,65 Z"),
                Layer(Role.INK, 3f, "M60,73 L60,78 M60,78 C57,81 53.5,81 50.5,79 M60,78 C63,81 66.5,81 69.5,79"),
            ),
            RecapCharacter.DEER to arrayOf(
                Layer(Role.INK, 5f, "M51,40 C46,30 41,22 35,13 M45,31 L31,27 M40,22 L43,11"),
                Layer(Role.INK, 5f, "M69,40 C74,30 79,22 85,13 M75,31 L89,27 M80,22 L77,11"),
                Layer(Role.INK, 0f, "M47,47 C35,43 25,46 19,54 C28,59 40,58 49,53 Z"),
                Layer(Role.INK, 0f, "M73,47 C85,43 95,46 101,54 C92,59 80,58 71,53 Z"),
                Layer(Role.INK, 0f, "M43,46 C43,39 77,39 77,46 L73,80 C71,93 66,100 60,100 C54,100 49,93 47,80 Z"),
                Layer(Role.LIGHT, 0f, "M49,61 A3,3 0 1,0 55,61 A3,3 0 1,0 49,61 Z"),
                Layer(Role.LIGHT, 0f, "M65,61 A3,3 0 1,0 71,61 A3,3 0 1,0 65,61 Z"),
            ),
            RecapCharacter.DOLPHIN to arrayOf(
                Layer(Role.INK, 5f, "M26,99 Q34,92 42,99 T58,99 T74,99 T90,99"),
                Layer(Role.INK, 0f, "M27,82 C30,54 55,32 84,34 C94,35 101,40 104,46 L114,49 L104,54 C97,52 90,50 83,50 C63,49 46,62 38,84 Z"),
                Layer(Role.INK, 0f, "M56,38 L50,20 L72,35 Z"),
                Layer(Role.INK, 0f, "M35,79 L16,72 L23,82 L18,95 Z"),
                Layer(Role.LIGHT, 0f, "M89,42 A3,3 0 1,0 95,42 A3,3 0 1,0 89,42 Z"),
            ),
            RecapCharacter.BUTTERFLY to arrayOf(
                Layer(Role.INK, 0f, "M57,58 C47,30 24,20 18,36 C13,50 30,62 57,62 Z"),
                Layer(Role.INK, 0f, "M63,58 C73,30 96,20 102,36 C107,50 90,62 63,62 Z"),
                Layer(Role.INK, 0f, "M57,64 C38,63 24,74 28,87 C32,100 50,94 57,74 Z"),
                Layer(Role.INK, 0f, "M63,64 C82,63 96,74 92,87 C88,100 70,94 63,74 Z"),
                Layer(Role.LIGHT, 3f, "M57,63 L32,63 M63,63 L88,63"),
                Layer(Role.LIGHT, 0f, "M27,41 A5,5 0 1,0 37,41 A5,5 0 1,0 27,41 Z"),
                Layer(Role.LIGHT, 0f, "M83,41 A5,5 0 1,0 93,41 A5,5 0 1,0 83,41 Z"),
                Layer(Role.LIGHT, 0f, "M34.4,82 A3.6,3.6 0 1,0 41.6,82 A3.6,3.6 0 1,0 34.4,82 Z"),
                Layer(Role.LIGHT, 0f, "M78.4,82 A3.6,3.6 0 1,0 85.6,82 A3.6,3.6 0 1,0 78.4,82 Z"),
                Layer(Role.LIGHT, 6f, "M60,38 L60,38 Q64,38 64,42 L64,92 Q64,96 60,96 L60,96 Q56,96 56,92 L56,42 Q56,38 60,38 Z"),
                Layer(Role.INK, 0f, "M60,38 L60,38 Q64,38 64,42 L64,92 Q64,96 60,96 L60,96 Q56,96 56,92 L56,42 Q56,38 60,38 Z"),
                Layer(Role.INK, 0f, "M53.5,34 A6.5,6.5 0 1,0 66.5,34 A6.5,6.5 0 1,0 53.5,34 Z"),
                Layer(Role.INK, 4f, "M57.5,29 C55,22 51,17 46,15 M62.5,29 C65,22 69,17 74,15"),
            ),
            RecapCharacter.TURTLE to arrayOf(
                Layer(Role.INK, 0f, "M36,80 L42,80 Q46,80 46,84 L46,94 Q46,98 42,98 L36,98 Q32,98 32,94 L32,84 Q32,80 36,80 Z"),
                Layer(Role.INK, 0f, "M78,80 L84,80 Q88,80 88,84 L88,94 Q88,98 84,98 L78,98 Q74,98 74,94 L74,84 Q74,80 78,80 Z"),
                Layer(Role.INK, 0f, "M94,76 L100,66 C102,60 108,58 112,61 C116,64 115,71 110,73 L102,80 Z"),
                Layer(Role.INK, 0f, "M22,80 L12,86 L22,87 Z"),
                Layer(Role.INK, 0f, "M22,80 C22,54 40,40 60,40 C80,40 98,54 98,80 Z"),
                Layer(Role.INK, 0f, "M21.5,77 L98.5,77 Q103,77 103,81.5 L103,81.5 Q103,86 98.5,86 L21.5,86 Q17,86 17,81.5 L17,81.5 Q17,77 21.5,77 Z"),
                Layer(Role.LIGHT, 3f, "M40,77 L46,63 L60,56 L74,63 L80,77 M46,63 L36,52 M74,63 L84,52 M60,56 L60,41 M19,77.5 L101,77.5"),
                Layer(Role.LIGHT, 0f, "M106.4,64 A2.6,2.6 0 1,0 111.6,64 A2.6,2.6 0 1,0 106.4,64 Z"),
            ),
            RecapCharacter.CAT to arrayOf(
                Layer(Role.INK, 7f, "M80,98 C96,97 104,84 96,73"),
                Layer(Role.INK, 0f, "M37,104 C33,84 40,68 50,62 L70,62 C80,68 87,84 83,104 Z"),
                Layer(Role.INK, 0f, "M39,46 A21,21 0 1,0 81,46 A21,21 0 1,0 39,46 Z"),
                Layer(Role.INK, 0f, "M40,40 L41,16 L57,30 Z"),
                Layer(Role.INK, 0f, "M80,40 L79,16 L63,30 Z"),
                Layer(Role.LIGHT, 0f, "M56.7,46 L56.64,46.56 L56.45,47.11 L56.13,47.63 L55.71,48.12 L55.18,48.55 L54.56,48.91 L53.86,49.21 L53.11,49.42 L52.31,49.56 L51.5,49.6 L50.69,49.56 L49.89,49.42 L49.14,49.21 L48.44,48.91 L47.82,48.55 L47.29,48.12 L46.87,47.63 L46.55,47.11 L46.36,46.56 L46.3,46 L46.36,45.44 L46.55,44.89 L46.87,44.37 L47.29,43.88 L47.82,43.45 L48.44,43.09 L49.14,42.79 L49.89,42.58 L50.69,42.44 L51.5,42.4 L52.31,42.44 L53.11,42.58 L53.86,42.79 L54.56,43.09 L55.18,43.45 L55.71,43.88 L56.13,44.37 L56.45,44.89 L56.64,45.44 Z"),
                Layer(Role.LIGHT, 0f, "M73.7,46 L73.64,46.56 L73.45,47.11 L73.13,47.63 L72.71,48.12 L72.18,48.55 L71.56,48.91 L70.86,49.21 L70.11,49.42 L69.31,49.56 L68.5,49.6 L67.69,49.56 L66.89,49.42 L66.14,49.21 L65.44,48.91 L64.82,48.55 L64.29,48.12 L63.87,47.63 L63.55,47.11 L63.36,46.56 L63.3,46 L63.36,45.44 L63.55,44.89 L63.87,44.37 L64.29,43.88 L64.82,43.45 L65.44,43.09 L66.14,42.79 L66.89,42.58 L67.69,42.44 L68.5,42.4 L69.31,42.44 L70.11,42.58 L70.86,42.79 L71.56,43.09 L72.18,43.45 L72.71,43.88 L73.13,44.37 L73.45,44.89 L73.64,45.44 Z"),
                Layer(Role.LIGHT, 0f, "M57,53 L63,53 L60,56.5 Z"),
                Layer(Role.INK, 0f, "M52.9,46 L52.88,46.53 L52.83,47.05 L52.75,47.54 L52.63,48 L52.49,48.4 L52.32,48.75 L52.14,49.03 L51.93,49.23 L51.72,49.36 L51.5,49.4 L51.28,49.36 L51.07,49.23 L50.86,49.03 L50.68,48.75 L50.51,48.4 L50.37,48 L50.25,47.54 L50.17,47.05 L50.12,46.53 L50.1,46 L50.12,45.47 L50.17,44.95 L50.25,44.46 L50.37,44 L50.51,43.6 L50.68,43.25 L50.86,42.97 L51.07,42.77 L51.28,42.64 L51.5,42.6 L51.72,42.64 L51.93,42.77 L52.14,42.97 L52.32,43.25 L52.49,43.6 L52.63,44 L52.75,44.46 L52.83,44.95 L52.88,45.47 Z"),
                Layer(Role.INK, 0f, "M69.9,46 L69.88,46.53 L69.83,47.05 L69.75,47.54 L69.63,48 L69.49,48.4 L69.32,48.75 L69.14,49.03 L68.93,49.23 L68.72,49.36 L68.5,49.4 L68.28,49.36 L68.07,49.23 L67.86,49.03 L67.68,48.75 L67.51,48.4 L67.37,48 L67.25,47.54 L67.17,47.05 L67.12,46.53 L67.1,46 L67.12,45.47 L67.17,44.95 L67.25,44.46 L67.37,44 L67.51,43.6 L67.68,43.25 L67.86,42.97 L68.07,42.77 L68.28,42.64 L68.5,42.6 L68.72,42.64 L68.93,42.77 L69.14,42.97 L69.32,43.25 L69.49,43.6 L69.63,44 L69.75,44.46 L69.83,44.95 L69.88,45.47 Z"),
                Layer(Role.LIGHT, 3f, "M52,104 L52,96 M68,104 L68,96"),
            ),
        )
    }
}
