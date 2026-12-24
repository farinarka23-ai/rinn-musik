package com.auvalys.music.feature.you

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// The streak flame as plain numbers (visual spec 2.4.1): outline, colour layers, light and motion, with no Android or
// Compose types, so the app (Compose) and the JVM preview test (java.awt) draw exactly the same flame.
//
// Model units: the flame's main tip stands 1 above its base; x is across (right +), y is up. A flame is one outline
// (a round bottom, two flanks and a crown of tips with notches between them) plus smaller layers nested inside, each
// lit by a gradient (deeper at its base, brighter towards its tips; the innermost one glows from a hot centre). The
// flame fills about 90 % of its box. Around it, drawn with additive light: a wide halo, a pool of light under the base,
// (on the top tier) soft rays, and a tight bloom on the hot core. The crown moves with layered low-frequency noise; now
// and then the main tip stretches and a piece of it breaks off, small flames (wisps) float up from the tips and up to
// sixteen embers rise on drifting paths. The iridescent top tier turns through several palettes.

/** The moment of the loop every still flame shows (and where a clock starts, so a still flame starts moving smoothly). */
internal const val FLAME_STILL = 0.31f

/** One nested colour layer, made from the outline by scaling it towards a point [lift] above the base. */
internal class FlameLayer(
    /** ARGB at its base (the gradient runs from [tipColor] at its top to this). */
    val color: Int,
    /** Width and height of this layer against the outline. */
    val sx: Float,
    val sy: Float,
    /** Its bottom sits this far above the outline's (flame heights). */
    val lift: Float,
    /** The side tongues it keeps (bit i = tip i of the outline); the main tip is always kept, the outline keeps all. */
    val keep: Int,
    /** How far its kept side tongues stand out of the notches beside them, against the outline (0..1). */
    val prom: Float,
    /** How far behind the outline it moves, in seconds: inner layers follow a moment later. */
    val lag: Float,
    /** Moves the layer sideways (flame heights), so the nesting is never perfectly concentric. */
    val dx: Float = 0f,
    /** Added to the main tip's lean in this layer. */
    val tilt: Float = 0f,
    /**
     * Its own tips and notches (as [FlameForm.tips] / [FlameForm.notches], in the outline's units, not scaled) instead
     * of the outline's: each follows the motion of the outline tip nearest to it, so the layers stay nested.
     */
    val tips: FloatArray? = null,
    val notches: FloatArray? = null,
    /** ARGB at its top; 0 = the same as [color]. */
    val tipColor: Int = 0,
) {
    val top: Int get() = if (tipColor == 0) color else tipColor

    init {
        if (tips != null) {
            require(tips.size % 3 == 0 && tips.size / 3 in 1..FlameRig.MAX_TIPS) { "layer tips" }
            require(notches != null && notches.size == (tips.size / 3 - 1) * 2) { "layer notches" }
        }
    }
}

/** One palette of a form: the layers' colours (base and top of each), the hot centre and the light. */
internal class FlameTint(
    val base: IntArray,
    val top: IntArray,
    val heart: Int,
    val glowInner: Int,
    val glowOuter: Int,
    val bloom: Int,
)

/**
 * The look of one tier. [tips] are the crown's tips from right to left (x, y, lean = dx per dy of the tip's direction),
 * [notches] the dips between neighbouring tips (x, y). The tallest tip is the main one.
 */
internal class FlameForm(
    /** The flame's height against the tallest flame the box holds. */
    val size: Float,
    val halfWidth: Float,
    /** The right side is this much wider than the left (a fraction of [halfWidth]); negative = the left one. */
    val asym: Float,
    /** Height of the widest point of the round bottom. */
    val widest: Float,
    val tips: FloatArray,
    val notches: FloatArray,
    val layers: Array<FlameLayer>,
    /** Colours for other parts of the app (ARGB): the progress bar's two ends and the outline (share picture). */
    val accent: Int,
    val tip: Int,
    val edge: Int,
    /** The light the flame gives: near the flame and further out (ARGB, their alpha ignored), and how strong (0..1). */
    val glowInner: Int = 0,
    val glowOuter: Int = 0,
    val glow: Float = 0f,
    /** The hot centre of the innermost layer (ARGB); 0 = that layer is a plain gradient too. */
    val heart: Int = 0,
    /** Strength and pace of the flicker (1 = a campfire). */
    val motion: Float = 1f,
    val speed: Float = 1f,
    /** Chance per 1.5 s that the main tip stretches and breaks. */
    val breaks: Float = 0f,
    /** How many embers rise at most at once, and their colour when they have cooled (and fresh: [emberHot], 0 = same). */
    val embers: Int = 0,
    val emberColor: Int = 0,
    val seed: Int = 1,
    /** Half the opening angle of the main tip and of the side tongues (radians): bigger = fuller, rounder tongues. */
    val mainOpen: Float = 0.28f,
    val sideOpen: Float = 0.30f,
    /** The colour of the tight bloom on the core (0 = the heart's) and its strength (1 = normal). */
    val bloom: Int = 0,
    val bloomPower: Float = 1f,
    val emberHot: Int = 0,
    /** Size of the embers against normal (1). */
    val emberSize: Float = 1f,
    /** How many small flames float up from the tongues at most at once (0..[FlameRig.MAX_WISPS]). */
    val wisps: Int = 0,
    /** Soft rays around the flame (0 = none) and their colour (0 = the inner light's). */
    val rays: Int = 0,
    val rayColor: Int = 0,
    /** The thin lit rim along the outline (ARGB; 0 = none). */
    val rim: Int = 0,
    /** The cold glint of a flame that is not lit (ARGB; 0 = none). */
    val glint: Int = 0,
    /** More palettes after the form's own one, and how many times the whole turn through them fits in one loop. */
    val spin: Array<FlameTint> = emptyArray(),
    val spinCycles: Int = 0,
    /** Where in the turn (palette number, 1.5 = half way from palette 1 to 2) a still picture at [FLAME_STILL] starts. */
    val spinAt: Float = 0f,
) {
    val tipCount: Int get() = tips.size / 3
    val main: Int =
        run {
            var m = 0
            for (i in 0 until tips.size / 3) if (tips[i * 3 + 1] > tips[m * 3 + 1]) m = i
            m
        }

    /** The palettes: the form's own one first. */
    val tints: Array<FlameTint> =
        Array(1 + spin.size) { k ->
            if (k > 0) {
                spin[k - 1]
            } else {
                FlameTint(
                    IntArray(layers.size) { layers[it].color },
                    IntArray(layers.size) { layers[it].top },
                    heart, glowInner, glowOuter, if (bloom != 0) bloom else if (heart != 0) heart else glowInner,
                )
            }
        }

    init {
        require(tips.size % 3 == 0 && tips.size / 3 in 1..FlameRig.MAX_TIPS) { "tips" }
        require(notches.size == (tipCount - 1) * 2) { "notches" }
        require(layers.size in 1..FlameRig.MAX_LAYERS) { "layers" }
        require(embers in 0..FlameRig.MAX_EMBERS) { "embers" }
        require(wisps in 0..FlameRig.MAX_WISPS) { "wisps" }
        for (t in spin) require(t.base.size == layers.size && t.top.size == layers.size) { "spin layers" }
        require(spin.isEmpty() || spinCycles > 0) { "spin cycles" }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Noise

/** Deterministic 1D gradient noise that loops with the flame clock, so the flicker never jumps. */
internal object FlameNoise {
    /** One flame clock loop, in seconds. */
    const val LOOP_S = 60f

    /** A value in -1..1 for lattice point [i] (already wrapped) and [seed]. */
    fun hash(i: Int, seed: Int): Float {
        var h = i * 374_761_393 + seed * 668_265_263
        h = (h xor (h ushr 13)) * 1_274_126_177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 8_388_607.5f - 1f
    }

    /** [hash] mapped to 0..1. */
    fun hash01(i: Int, seed: Int): Float = (hash(i, seed) + 1f) * 0.5f

    /** Gradient noise in -1..1 at [x] lattice cells, repeating every [cells] cells. */
    fun grad(x: Float, cells: Int, seed: Int): Float {
        val fl = floor(x)
        val f = x - fl
        val i = Math.floorMod(fl.toInt(), cells)
        val g0 = hash(i, seed)
        val g1 = hash(if (i + 1 == cells) 0 else i + 1, seed)
        val u = f * f * f * (f * (f * 6f - 15f) + 10f)
        val a = g0 * f
        val b = g1 * (f - 1f)
        return (a + (b - a) * u) * 2f
    }

    /**
     * Three octaves of [grad] at about [hz] times a second, at loop position [phase] (0..1), in -1..1. Every octave
     * has a whole number of cells per loop, so the end of the loop meets its start.
     */
    fun fbm(phase: Float, hz: Float, seed: Int): Float {
        val c0 = cells(hz)
        val c1 = cells(hz * 2.07f)
        val c2 = cells(hz * 4.31f)
        return (grad(phase * c0, c0, seed) + 0.5f * grad(phase * c1, c1, seed + 101) + 0.25f * grad(phase * c2, c2, seed + 202)) / 1.75f
    }

    private fun cells(hz: Float): Int = maxOf(1, (hz * LOOP_S + 0.5f).toInt())
}

// ---------------------------------------------------------------------------------------------------------------
// One drawn frame

/**
 * The shapes of one frame in box pixels (y down), drawn in order: a start point then cubic segments (c1x, c1y, c2x,
 * c2y, x, y) each; how strong and how big the lights are this frame; which palettes are in play; the embers. Filled
 * again for every frame, never reallocated. The gradients and the lights themselves stay put for a size, see
 * [FlameLayout].
 */
internal class FlameFrame {
    val points: Array<FloatArray> = Array(FlameRig.MAX_SHAPES) { FloatArray(2 + 6 * FlameRig.MAX_SEGS) }
    val segs = IntArray(FlameRig.MAX_SHAPES)
    /** Which layer's gradient each shape is painted with (the piece breaking off: the outline's). */
    val layerOf = IntArray(FlameRig.MAX_SHAPES)
    /** How opaque each shape is (the layers 1, a fading piece less). */
    val alphaOf = FloatArray(FlameRig.MAX_SHAPES)
    var count = 0

    /** The wisps: where each one's bottom is (px), how tall (px), how far it is turned (radians) and how opaque. */
    val wispX = FloatArray(FlameRig.MAX_WISPS)
    val wispY = FloatArray(FlameRig.MAX_WISPS)
    val wispH = FloatArray(FlameRig.MAX_WISPS)
    val wispRot = FloatArray(FlameRig.MAX_WISPS)
    val wispAlpha = FloatArray(FlameRig.MAX_WISPS)
    var wispCount = 0

    /** The halo behind the flame this frame: alpha multiplier and scale around its centre. */
    var glowAlpha = 0f
    var glowScale = 1f

    /** The tight bloom hugging the flame (behind it) and the glow on the hot core (in front of it). */
    var bloomAlpha = 0f
    var bloomScale = 1f
    var coreAlpha = 0f
    var coreScale = 1f

    /** The soft rays: alpha multiplier and how far they have turned (radians). */
    var rayAlpha = 0f
    var rayRot = 0f

    /** The palettes in play: [tintA] fully, [tintB] over it by [tintMix] (0 = only [tintA]). */
    var tintA = 0
    var tintB = 0
    var tintMix = 0f

    /** The palette that is nearer (for parts that do not blend, like the thin rim and the core glow). */
    val tintNear: Int get() = if (tintMix < 0.5f) tintA else tintB

    /** 1 while one palette is shown, dipping to 0 half way through a change: the pool and the bloom fade out and in instead of blending. */
    var tintDip = 1f

    val emberX = FloatArray(FlameRig.MAX_EMBERS)
    val emberY = FloatArray(FlameRig.MAX_EMBERS)
    val emberR = FloatArray(FlameRig.MAX_EMBERS)
    val emberAlpha = FloatArray(FlameRig.MAX_EMBERS)
    val emberColor = IntArray(FlameRig.MAX_EMBERS)
    /** The soft light round an ember: its alpha (0 = none). */
    val emberGlow = FloatArray(FlameRig.MAX_EMBERS)
    var emberCount = 0
}

/**
 * What stays put for one box size: where the flame stands, the lights (the halo, the pool under the base, the rays, the
 * bloom; ellipses with a radial gradient fading to nothing inside the box), each layer's gradient (from [layerTop] at its
 * top to [layerBase] at its base, in box pixels, one set of colours per palette) and the hot centre of the innermost
 * layer. Renderers make their brushes from it once.
 */
internal class FlameLayout(layers: Int, val tints: Int) {
    var cx = 0f
    var base = 0f
    var fh = 0f

    /** The halo: 0 radius = no light. */
    var glowX = 0f
    var glowY = 0f
    var glowRx = 0f
    var glowRy = 0f
    val glowStops = floatArrayOf(0f, 0.14f, 0.30f, 0.48f, 0.66f, 0.82f, 1f)
    val glowColors = Array(tints) { IntArray(7) }

    /** The pool of light under the base: centre and edge (the edge is transparent). */
    var poolX = 0f
    var poolY = 0f
    var poolRx = 0f
    var poolRy = 0f
    val poolColors = Array(tints) { IntArray(2) }

    /** The bloom hugging the flame, tight and bright: 0 radius = none. */
    var bloomX = 0f
    var bloomY = 0f
    var bloomRx = 0f
    var bloomRy = 0f
    val bloomStops = floatArrayOf(0f, 0.34f, 0.66f, 1f)
    val bloomColors = Array(tints) { IntArray(4) }

    /** The glow on the hot core, over the flame. */
    var coreX = 0f
    var coreY = 0f
    var coreRx = 0f
    var coreRy = 0f
    val coreStops = floatArrayOf(0f, 0.5f, 1f)
    val coreColors = Array(tints) { IntArray(3) }

    /** The rays: how many, round the halo's centre from [rayR0] to [rayR1], each this wide (radians); 0 = none. */
    var rayCount = 0
    var rayX = 0f
    var rayY = 0f
    var rayR0 = 0f
    var rayR1 = 0f
    var rayWidth = 0f

    /** The soft ring of light the rays stand on: its outer radius in px (0 = none), a radial gradient over [ringStops]. */
    var ringR = 0f
    val ringStops = floatArrayOf(0f, 0.78f, 0.90f, 0.96f, 1f)
    val ringColors = Array(tints) { IntArray(5) }

    /** The rays' corners relative to ([rayX], [rayY]): per ray the apex, then the two corners at its far end (x, y each). */
    var rays = FloatArray(0)
    val rayColors = Array(tints) { IntArray(3) }

    val layerTopY = FloatArray(layers)
    val layerBaseY = FloatArray(layers)
    val layerTop = Array(tints) { IntArray(layers) }
    val layerBase = Array(tints) { IntArray(layers) }

    /** The innermost layer's hot centre; 0 radius = none. Stops: [heart] at 0, that layer's top colour at 0.5, its base colour at 1. */
    var heartX = 0f
    var heartY = 0f
    var heartR = 0f
    val heart = IntArray(tints)

    /** The soft light round the bigger embers: its colour (the same for every ember of the tier). */
    var emberGlow = 0

    /** The wisps' gradient (from the top of the unit shape to its bottom), per palette. */
    val wispTop = IntArray(tints)
    val wispBase = IntArray(tints)

    /** The thin lit rim along the outline: its width in px (0 = none), its colour at the top and at the base, per palette. */
    var rimWidth = 0f
    val rimTop = IntArray(tints)
    val rimBase = IntArray(tints)

    /** The cold glint of a flame that is not lit (0 radius = none). */
    var glintX = 0f
    var glintY = 0f
    var glintR = 0f
    var glint = 0
}

// ---------------------------------------------------------------------------------------------------------------
// The rig

/**
 * Builds the frames of one [form]. [lit] false = the calm, still flame of a day without listening. Everything is
 * allocated here once; [build] only writes into it.
 */
internal class FlameRig(val form: FlameForm, val lit: Boolean) {
    val frame = FlameFrame()

    private val n = form.tipCount
    private val m = form.main
    private val tipDx = FloatArray(n)
    private val tipDy = FloatArray(n)
    private val tipLean = FloatArray(n)
    private val notchDx = FloatArray(maxOf(1, n - 1))
    private val notchDy = FloatArray(maxOf(1, n - 1))
    private var breathe = 1f
    private val kept = IntArray(n)

    // the crown of the layer being built (model units): kind 0 = tip, 1 = notch
    private val kx = FloatArray(2 * MAX_TIPS)
    private val ky = FloatArray(2 * MAX_TIPS)
    private val kdx = FloatArray(2 * MAX_TIPS)
    private val kdy = FloatArray(2 * MAX_TIPS)
    private val kTip = BooleanArray(2 * MAX_TIPS)
    private val kMain = BooleanArray(2 * MAX_TIPS)
    private var kCount = 0

    // where the tips of the outline are this frame (model units, for the piece and the wisps leaving them)
    private val outTipX = FloatArray(n)
    private val outTipY = FloatArray(n)
    private var mainTipX = 0f
    private var mainTipY = 1f

    // mapping of the shape being written: px = cx + (x + lx0) * fh, py = base - y * fh
    private var cx = 0f
    private var base = 0f
    private var fh = 0f
    private var boxH = 0f
    private var boxW = 0f
    private var lx0 = 0f

    /** The whole flame stretching and squashing a little (1 = its nominal height), the same for every layer in a frame. */
    private var squash = 1f
    private var out: FloatArray = frame.points[0]
    private var segCount = 0

    /** For layers with their own tips: the outline tip each one follows. */
    private val follow: Array<IntArray?> =
        Array(form.layers.size) { li ->
            val lt = form.layers[li].tips ?: return@Array null
            val ln = lt.size / 3
            var own = 0
            for (q in 0 until ln) if (lt[q * 3 + 1] > lt[own * 3 + 1]) own = q
            IntArray(ln) { q ->
                if (q == own) {
                    m
                } else {
                    var best = 0
                    for (i in 0 until n) if (abs(form.tips[i * 3] - lt[q * 3]) < abs(form.tips[best * 3] - lt[q * 3])) best = i
                    best
                }
            }
        }

    private val amp = if (lit) form.motion else form.motion * 0.2f
    private val pace = if (lit) form.speed else form.speed * 0.45f
    private val tintCount = if (lit) form.tints.size else 1

    /** How much light this flame gives in a box with [glow] room for it (0..1): none when unlit or without a glow. */
    private fun light(glow: Float): Float = if (lit && form.glow > 0f) glow.coerceIn(0f, 1f) else 0f

    /** Where the flame stands in a [w] x [h] box. */
    private fun place(w: Float, h: Float) {
        fh = min(h * FILL_H, w * FILL_W) * form.size
        cx = w * 0.5f
        base = h * BASE_Y
        boxH = h
        boxW = w
    }

    /**
     * The parts that stay put for a [w] x [h] box with [glow] room for light (1 = a card or tile, less for tiny
     * flames, see [glowFor]); [onLight] true on a light surface, where the light is deeper and stronger so it still
     * reads. Allocates one [FlameLayout]: call it once per size.
     */
    fun layout(w: Float, h: Float, glow: Float = 1f, onLight: Boolean = false): FlameLayout {
        place(w, h)
        val l = FlameLayout(form.layers.size, tintCount)
        l.cx = cx
        l.base = base
        l.fh = fh
        val g = light(glow)
        if (g > 0f) {
            val strength = form.glow * mix(0.55f, 1f, g)
            // the halo fills the box: it fades to nothing exactly where the box ends (with room for its breathing)
            l.glowX = cx
            l.glowY = base - HALO_CENTRE * fh
            l.glowRx = min(cx, w - cx) * HALO_ROOM
            l.glowRy = min(l.glowY, h - l.glowY) * HALO_ROOM
            // the pool of light on the floor
            l.poolX = cx
            l.poolY = base - 0.015f * fh
            l.poolRx = min(POOL_RX * fh, cx * HALO_ROOM)
            l.poolRy = (h - l.poolY) * 0.96f
            // the bloom hugs the flame, the core glow sits on its heart
            l.bloomX = cx
            l.bloomY = base - BLOOM_CENTRE * fh
            l.bloomRx = min(BLOOM_RX * fh, cx * HALO_ROOM)
            l.bloomRy = min(BLOOM_RY * fh, min(l.bloomY, h - l.bloomY) * HALO_ROOM)
            l.coreX = cx
            l.coreY = base - CORE_CENTRE * fh
            l.coreRx = CORE_RX * fh
            l.coreRy = CORE_RY * fh
            if (form.rays > 0) {
                l.rayCount = form.rays
                l.rayX = l.glowX
                l.rayY = l.glowY
                l.rayR1 = min(l.glowRx, l.glowRy) * 1.0f
                l.rayR0 = 0.42f * fh
                l.rayWidth = (PI.toFloat() / form.rays) * 0.48f
                l.ringR = l.rayR1
                l.rays = FloatArray(form.rays * 6)
                for (i in 0 until form.rays) {
                    // the long and the short rays alternate
                    val ang = (2.0 * PI * i / form.rays - PI / 2).toFloat()
                    val len = if (i % 2 == 0) l.rayR1 else l.rayR1 * 0.74f
                    val half = l.rayWidth * 0.5f * (if (i % 2 == 0) 1f else 0.8f)
                    l.rays[i * 6] = cos(ang) * l.rayR0 * 0.55f
                    l.rays[i * 6 + 1] = sin(ang) * l.rayR0 * 0.55f
                    l.rays[i * 6 + 2] = cos(ang - half) * len
                    l.rays[i * 6 + 3] = sin(ang - half) * len
                    l.rays[i * 6 + 4] = cos(ang + half) * len
                    l.rays[i * 6 + 5] = sin(ang + half) * len
                }
            }
            for (t in 0 until tintCount) {
                val tint = form.tints[t]
                val inner = if (onLight) blend(tint.glowInner, tint.glowOuter, 0.30f) else tint.glowInner
                val outer = if (onLight) deepen(tint.glowOuter, 0.12f) else tint.glowOuter
                val gain = strength * (if (onLight) LIGHT_GAIN else 1f)
                for (i in 0 until 7) {
                    val r = l.glowStops[i]
                    l.glowColors[t][i] = withAlpha(blend(inner, outer, ramp(r)), HALO_ALPHA[i] * gain)
                }
                l.poolColors[t][0] = withAlpha(blend(inner, outer, 0.25f), POOL_ALPHA * gain)
                l.poolColors[t][1] = withAlpha(outer, 0f)
                val bl = tint.bloom
                val bp = form.bloomPower * strength * (if (onLight) 0.8f else 1f)
                l.bloomColors[t][0] = withAlpha(blend(bl, inner, 0.45f), 0.85f * bp)
                l.bloomColors[t][1] = withAlpha(inner, 0.58f * bp)
                l.bloomColors[t][2] = withAlpha(blend(inner, outer, 0.5f), 0.22f * bp)
                l.bloomColors[t][3] = withAlpha(outer, 0f)
                val cp = form.bloomPower * strength * (if (onLight) 0.5f else 1f)
                l.coreColors[t][0] = withAlpha(bl, 0.42f * cp)
                l.coreColors[t][1] = withAlpha(blend(bl, inner, 0.5f), 0.17f * cp)
                l.coreColors[t][2] = withAlpha(inner, 0f)
                val ray = if (form.rayColor != 0) form.rayColor else inner
                l.rayColors[t][0] = withAlpha(ray, 0.0f)
                l.rayColors[t][1] = withAlpha(ray, 0.34f * strength * (if (onLight) 1.2f else 1f))
                l.rayColors[t][2] = withAlpha(ray, 0f)
                // the ring: nothing inside, a bright soft band, nothing outside
                val rg = 0.60f * strength * (if (onLight) 1.2f else 1f)
                l.ringColors[t][0] = withAlpha(ray, 0f)
                l.ringColors[t][1] = withAlpha(ray, 0f)
                l.ringColors[t][2] = withAlpha(ray, 0.45f * rg)
                l.ringColors[t][3] = withAlpha(ray, rg)
                l.ringColors[t][4] = withAlpha(ray, 0f)
            }
        }
        for (li in form.layers.indices) {
            val layer = form.layers[li]
            var top = 0f
            val lt = layer.tips
            if (lt != null) {
                for (q in 0 until lt.size / 3) top = maxOf(top, lt[q * 3 + 1])
            } else {
                top = layer.lift + form.tips[form.main * 3 + 1] * layer.sy
            }
            l.layerTopY[li] = base - top * fh
            l.layerBaseY[li] = base - layer.lift * fh
            // on a light surface the white-hot core takes a little of the layer round it, so it does not read as a hole
            val soften = if (onLight && li == form.layers.size - 1 && li > 0) 0.5f else 0f
            for (t in 0 until tintCount) {
                val tint = form.tints[t]
                l.layerTop[t][li] = if (soften > 0f) blend(tint.top[li], tint.top[li - 1], soften) else tint.top[li]
                l.layerBase[t][li] = if (soften > 0f) blend(tint.base[li], tint.top[li - 1], soften) else tint.base[li]
            }
        }
        if (form.heart != 0) {
            val li = form.layers.size - 1
            val height = (l.layerBaseY[li] - l.layerTopY[li])
            l.heartX = cx + form.layers[li].dx * fh
            l.heartY = l.layerBaseY[li] - height * 0.32f
            l.heartR = height * 0.68f
            val soften = if (onLight && li > 0) 0.5f else 0f
            for (t in 0 until tintCount) {
                val tint = form.tints[t]
                l.heart[t] = if (soften > 0f) blend(tint.heart, tint.top[li - 1], soften) else tint.heart
            }
        }
        if (form.embers > 0 && lit) {
            val hot = if (form.emberHot != 0) form.emberHot else form.emberColor
            l.emberGlow = blend(hot, form.emberColor, 0.5f)
        }
        if (form.wisps > 0 && lit) {
            val wl = minOf(2, form.layers.size - 1)
            for (t in 0 until tintCount) {
                // hot at the bottom, the flame's own colour at the tip
                l.wispTop[t] = withAlpha(form.tints[t].top[0], 0.85f)
                l.wispBase[t] = withAlpha(blend(form.tints[t].top[wl], 0xFFFFFFFF.toInt(), 0.35f), 0.95f)
            }
        }
        if (form.rim != 0 && lit) {
            l.rimWidth = maxOf(0.8f, RIM_W * fh)
            for (t in 0 until tintCount) {
                val tint = form.tints[t]
                l.rimTop[t] = withAlpha(blend(tint.top[0], form.rim, 0.65f), RIM_ALPHA)
                l.rimBase[t] = withAlpha(blend(tint.base[0], form.rim, 0.35f), RIM_ALPHA * 0.5f)
            }
        }
        if (!lit && form.glint != 0) {
            l.glintX = cx + 0.04f * fh
            l.glintY = base - 0.22f * fh
            l.glintR = maxOf(1.0f, 0.045f * fh)
            l.glint = form.glint
        }
        return l
    }

    /**
     * Fills [frame] for loop position [phase] (0..1) in a [w] x [h] box with [glow] room for light (as [layout]).
     * [events] false leaves out the tip breaking, the wisps and the embers; [still] (a picture drawn once: the
     * gallery tiles, the share picture) keeps the wisps and the embers, frozen where they are, but no tip breaking.
     */
    fun build(phase: Float, w: Float, h: Float, events: Boolean = true, glow: Float = 1f, still: Boolean = false): FlameFrame {
        val f = frame
        f.count = 0
        f.emberCount = 0
        place(w, h)
        val ev = (events || still) && lit
        val moving = events && !still
        val t = wrap(phase) * FlameNoise.LOOP_S
        val p = wrap(phase)
        val seed = form.seed

        // the main tip stretching before it breaks, and the piece that breaks off
        var stretch = 0f
        var piece = -1f
        var flare = 0f
        if (moving && lit && form.breaks > 0f) {
            val slot = (t / BREAK_SLOT).toInt()
            val slots = (FlameNoise.LOOP_S / BREAK_SLOT).toInt()
            val k = slot % slots
            if (FlameNoise.hash01(k, seed + 500) < form.breaks) {
                val at = slot * BREAK_SLOT + FlameNoise.hash01(k, seed + 501) * (BREAK_SLOT - BREAK_LIFE)
                val tau = t - at
                if (tau in 0f..BREAK_LIFE) {
                    stretch =
                        when {
                            tau < BREAK_RISE -> BREAK_STRETCH * ease(tau / BREAK_RISE)
                            tau < BREAK_RISE + BREAK_SNAP -> BREAK_STRETCH * (1f - easeOut((tau - BREAK_RISE) / BREAK_SNAP))
                            else -> 0f
                        }
                    if (tau >= BREAK_RISE) piece = (tau - BREAK_RISE) / (BREAK_LIFE - BREAK_RISE)
                    // the light flares with the stretch
                    flare = if (tau < BREAK_RISE) ease(tau / BREAK_RISE) else 1f - ease(((tau - BREAK_RISE) / (BREAK_LIFE - BREAK_RISE)).coerceIn(0f, 1f))
                }
            }
        }

        // the lights flicker irregularly (never one sine): quick noise, slow noise and now and then a burst
        if (light(glow) > 0f) {
            val quick = FlameNoise.fbm(p, 1.7f * pace, seed + 900)
            val slow = FlameNoise.fbm(p, 0.55f * pace, seed + 901)
            val burst = smooth(0.30f, 0.85f, FlameNoise.fbm(p, 0.42f * pace, seed + 902))
            f.glowAlpha = (0.80f + (0.12f * quick + 0.07f * slow + 0.10f * burst + 0.10f * flare)).coerceIn(0.5f, 1f)
            f.glowScale = 1f + (0.025f * slow + 0.012f * burst + 0.012f * flare)
            f.bloomAlpha = (0.80f + (0.14f * quick + 0.10f * burst + 0.10f * flare)).coerceIn(0.5f, 1f)
            f.bloomScale = 1f + (0.05f * quick + 0.04f * slow + 0.05f * burst + 0.06f * flare)
            f.coreAlpha = (0.78f + (0.18f * FlameNoise.fbm(p, 2.6f * pace, seed + 903) + 0.12f * burst + 0.12f * flare)).coerceIn(0.4f, 1f)
            f.coreScale = 1f + (0.12f * FlameNoise.fbm(p, 2.0f * pace, seed + 905) + 0.08f * burst + 0.10f * flare)
            f.rayAlpha = (0.72f + (0.20f * slow + 0.08f * quick)).coerceIn(0.4f, 1f)
            f.rayRot = 0.34f * FlameNoise.fbm(p, 0.12f * pace, seed + 904)
        } else {
            f.glowAlpha = 0f
            f.glowScale = 1f
            f.bloomAlpha = 0f
            f.bloomScale = 1f
            f.coreAlpha = 0f
            f.coreScale = 1f
            f.rayAlpha = 0f
            f.rayRot = 0f
        }

        // the palettes: the iridescent tier turns through them, a whole number of turns in one loop
        if (tintCount > 1) {
            val pos = wrap(p * form.spinCycles + form.spinAt / tintCount - FLAME_STILL * form.spinCycles) * tintCount
            val a = min(floor(pos).toInt(), tintCount - 1)
            f.tintA = a
            f.tintB = if (a + 1 == tintCount) 0 else a + 1
            f.tintMix = ease(pos - a)
            f.tintDip = ease(abs(1f - 2f * f.tintMix))
        } else {
            f.tintA = 0
            f.tintB = 0
            f.tintMix = 0f
            f.tintDip = 1f
        }

        squash = 1f + SQUASH * amp * FlameNoise.fbm(p, SQUASH_HZ * pace, seed + 95)
        for (li in form.layers.indices) {
            val layer = form.layers[li]
            motion(phase - layer.lag / FlameNoise.LOOP_S, seed, stretch * stretchShare(li))
            beginShape(f, li, 1f)
            val own = follow[li]
            if (own != null) ownCrown(layer, own) else crown(layer, li == 0)
            body(layer)
            endShape(f)
        }

        if (piece in 0f..1f && f.count < MAX_SHAPES) piece(f, piece)
        f.wispCount = 0
        if (ev && form.wisps > 0) wisps(f, t)
        if (ev && form.embers > 0) embers(f, t, p)
        return f
    }

    /** How much of the main tip's stretch before a break each layer takes (the inside lags behind the edge). */
    private fun stretchShare(layer: Int): Float = if (layer == 0) 1f else 0.45f / layer

    // ---- motion -----------------------------------------------------------------------------------------------------

    private fun motion(phase: Float, seed: Int, extra: Float) {
        val p = wrap(phase)
        val tips = form.tips
        val draft = 0.065f * amp * FlameNoise.fbm(p, 0.23f * pace, seed + 77)
        breathe = 1f + 0.040f * amp * FlameNoise.fbm(p, 0.62f * pace, seed + 99)
        for (i in 0 until n) {
            val y = tips[i * 3 + 1]
            val s = FlameNoise.fbm(p, SWAY_HZ * pace * (if (i == m) 1f else 1.25f), seed + i * 31)
            val st = FlameNoise.fbm(p, STRETCH_HZ * pace * (if (i == m) 1f else 1.4f), seed + i * 31 + 7)
            // the tips flick: now and then a quick small jump
            val fl = FlameNoise.fbm(p, FLICK_HZ * pace, seed + i * 31 + 13).coerceAtLeast(0f)
            tipDx[i] = (SWAY * amp * s + draft) * y
            tipLean[i] = LEAN_FOLLOW * amp * s
            if (i == m) {
                tipDy[i] = STRETCH * amp * (0.55f * st - 0.35f) + FLICK * amp * fl * fl + extra
            } else {
                // a side tongue licks: it shoots up further than it sinks
                val rise = y - sideNotchY(i)
                tipDy[i] = TONGUE_LICK * amp * rise * (st + 0.6f * st * abs(st)) + FLICK * 0.8f * amp * fl * fl
            }
            // no tip leaves the box
            tipDy[i] = min(tipDy[i], (base - 2f) / (fh * (1f + SQUASH * amp)) - y)
        }
        for (j in 0 until n - 1) {
            notchDx[j] = (tipDx[j] + tipDx[j + 1]) * 0.42f
            notchDy[j] = (tipDy[j] + tipDy[j + 1]) * 0.22f
        }
    }

    /** The mean height of the notches beside side tip [i]. */
    private fun sideNotchY(i: Int): Float {
        val nt = form.notches
        val a = if (i > 0) nt[(i - 1) * 2 + 1] else -1f
        val b = if (i < n - 1) nt[i * 2 + 1] else -1f
        return when {
            a < 0f -> b
            b < 0f -> a
            else -> (a + b) * 0.5f
        }
    }

    private fun sideNotchX(i: Int): Float {
        val nt = form.notches
        val hasA = i > 0
        val hasB = i < n - 1
        return when {
            hasA && hasB -> (nt[(i - 1) * 2] + nt[i * 2]) * 0.5f
            hasA -> nt[(i - 1) * 2]
            else -> nt[i * 2]
        }
    }

    // ---- one layer --------------------------------------------------------------------------------------------------

    /** The crown of a layer with its own tips: each moves like the outline tip it follows. */
    private fun ownCrown(layer: FlameLayer, fol: IntArray) {
        val lt = layer.tips!!
        val ln = layer.notches!!
        val tips = form.tips
        lx0 = layer.dx
        kCount = 0
        for (q in 0 until lt.size / 3) {
            if (q > 0) {
                val a = fol[q - 1]
                val b = fol[q]
                val j = q - 1
                push(1, ln[j * 2] + (tipDx[a] + tipDx[b]) * 0.36f, ln[j * 2 + 1] + (tipDy[a] + tipDy[b]) * 0.12f, 0f, 0f)
            }
            val fi = fol[q]
            val y = lt[q * 3 + 1]
            val k = y / tips[fi * 3 + 1]
            val lean = lt[q * 3 + 2] + tipLean[fi]
            val inv = 1f / sqrt(1f + lean * lean)
            push(0, lt[q * 3] + tipDx[fi] * k, y + tipDy[fi] * k * (if (fi == m) 0.8f else 0.6f), lean * inv, inv)
            kMain[kCount - 1] = fi == m
        }
    }

    /** The crown of a layer made from the outline's tips (the outline itself keeps them all). */
    private fun crown(layer: FlameLayer, outline: Boolean) {
        val tips = form.tips
        val nt = form.notches
        val sx = layer.sx
        val sy = layer.sy
        val lift = layer.lift
        lx0 = layer.dx
        // the tips this layer keeps, right to left
        var kc = 0
        for (i in 0 until n) if (outline || i == m || (layer.keep shr i) and 1 == 1) kept[kc++] = i
        // the crown: tip, notch, tip, ... in model units of this layer
        kCount = 0
        for (q in 0 until kc) {
            val i = kept[q]
            if (q > 0) {
                val a = kept[q - 1]
                val j = if (i <= m) a else i - 1
                // the notch between two kept tips
                push(1, nt[j * 2] * sx + notchDx[j] * sx, lift + nt[j * 2 + 1] * sy + notchDy[j] * sy, 0f, 0f)
            }
            var x = tips[i * 3]
            var y = tips[i * 3 + 1]
            if (i != m && layer.prom < 1f) {
                val ny = sideNotchY(i)
                val nx = sideNotchX(i)
                y = ny + (y - ny) * layer.prom
                x = nx + (x - nx) * (0.35f + 0.65f * layer.prom)
            }
            val lean = tips[i * 3 + 2] + tipLean[i] + if (i == m) layer.tilt else 0f
            val inv = 1f / sqrt(1f + lean * lean)
            val px = x * sx + tipDx[i] * sx
            val py = lift + y * sy + tipDy[i] * sy
            push(0, px, py, lean * inv, inv)
            kMain[kCount - 1] = i == m
            if (outline) {
                outTipX[i] = px
                outTipY[i] = py
                if (i == m) {
                    mainTipX = px
                    mainTipY = py
                }
            }
        }
    }

    /** The round bottom and flanks of a layer around the crown already pushed. */
    private fun body(layer: FlameLayer) {
        val sx = layer.sx
        val sy = layer.sy
        val lift = layer.lift
        val hw = form.halfWidth * breathe
        val rx = hw * (1f + form.asym) * sx
        val lx = -hw * (1f - form.asym) * sx
        val wy = lift + form.widest * sy
        val bx = form.halfWidth * form.asym * 0.4f * sx
        val by = lift
        val drop = wy - by

        // bottom -> right shoulder: a round bottom; above the shoulder the flank already turns inwards (the waist)
        moveTo(bx, by)
        cubic(bx + BOTTOM_K * (rx - bx), by, rx + SIN_T * BOTTOM_K * drop, wy - COS_T * BOTTOM_K * drop, rx, wy)
        var px = rx
        var py = wy
        var kind = 2 // 2 = the right shoulder, 0 = a tip, 1 = a notch
        var odx = 0f // the handle leaving the last tip, as a direction
        var ody = 0f
        for (q in 0 until kCount) {
            val x = kx[q]
            val y = ky[q]
            val len = dist(px, py, x, y)
            if (kTip[q]) {
                // arrive at a tip from its right side, leave it on its left: the tongue has a body, not a needle.
                // A leaning tip whips: the side it leans away from bulges, the side it leans towards hollows.
                val open = if (kMain[q]) form.mainOpen else form.sideOpen
                val lean = kdx[q] / kdy[q]
                val openR = (open - WHIP * lean).coerceIn(0.04f, 0.9f)
                val openL = (open + WHIP * lean).coerceIn(0.04f, 0.9f)
                val vx = -kdx[q]
                val vy = -kdy[q]
                var c = cos(openR)
                var sn = sin(openR)
                val ax = vx * c - vy * sn // -d turned towards +x
                val ay = vx * sn + vy * c
                val h2x = x + ax * TIP_IN * len
                val h2y = y + ay * TIP_IN * len
                if (kind == 2) cubic(px - SIN_T * FLANK_UP * (y - py), py + COS_T * FLANK_UP * (y - py), h2x, h2y, x, y)
                else cubic(px - NOTCH_H * len, py, h2x, h2y, x, y)
                c = cos(openL)
                sn = sin(openL)
                odx = vx * c + vy * sn // -d turned towards -x
                ody = -vx * sn + vy * c
                kind = 0
            } else {
                cubic(px + odx * TIP_OUT * len, py + ody * TIP_OUT * len, x + NOTCH_H * len, y, x, y)
                kind = 1
            }
            px = x
            py = y
        }
        // last tip -> left shoulder -> bottom
        val len = dist(px, py, lx, wy)
        cubic(px + odx * TIP_OUT * len, py + ody * TIP_OUT * len, lx + SIN_T * FLANK_UP * (py - wy), wy + COS_T * FLANK_UP * (py - wy), lx, wy)
        cubic(lx - SIN_T * BOTTOM_K * drop, wy - COS_T * BOTTOM_K * drop, bx + BOTTOM_K * (lx - bx), by, bx, by)
    }

    private fun push(kind: Int, x: Float, y: Float, dx: Float, dy: Float) {
        kx[kCount] = x
        ky[kCount] = y
        kdx[kCount] = dx
        kdy[kCount] = dy
        kTip[kCount] = kind == 0
        kMain[kCount] = false
        kCount++
    }

    // ---- the piece that breaks off, the wisps and the embers -------------------------------------------------------

    private fun piece(f: FlameFrame, u: Float) {
        lx0 = 0f
        val shrink = (1f - u)
        val ph = PIECE_H * shrink * (0.55f + 0.45f * shrink)
        val top = mainTipY + PIECE_RISE * u + ph * 0.25f
        beginShape(f, 0, 1f)
        teardrop(mainTipX, top - ph, ph, ph * 0.36f, 0f)
        endShape(f)
    }

    /** A teardrop standing on ([x], [bottom]): [h] tall, [w] wide at its round bottom, its tip leaning [lean] (dx per dy). */
    private fun teardrop(x: Float, bottom: Float, h: Float, w: Float, lean: Float) {
        val top = bottom + h
        val tx = x + lean * h
        val mx = x + lean * h * 0.58f
        moveTo(tx, top)
        cubic(mx + w * 0.25f, top - h * 0.42f, x + w * 1.25f, bottom, x, bottom)
        cubic(x - w * 1.25f, bottom, mx - w * 0.25f, top - h * 0.42f, tx, top)
    }

    /**
     * Up to [FlameForm.wisps] small flames, each on its own cycle of about 2.5 to 3.5 s: in most cycles one pinches off
     * a side tongue's tip, floats up on a swaying path, shrinks and fades within 1.3 s. Each is the unit shape
     * [WISP_SHAPE] moved, turned and scaled by the renderer.
     */
    private fun wisps(f: FlameFrame, t: Float) {
        val seed = form.seed
        for (j in 0 until form.wisps) {
            val cycles = WISP_CYCLES[(j + seed) % WISP_CYCLES.size]
            val period = FlameNoise.LOOP_S / cycles
            val tj = t + FlameNoise.hash01(j, seed + 600) * period
            val idx = (tj / period).toInt()
            val k = idx % cycles
            val u = (tj - idx * period) / WISP_LIFE
            if (u > 1f || FlameNoise.hash01(k, seed + 610 + j) > WISP_CHANCE) continue
            // a side tongue's tip (the main one only when it is the only one), the taller ones more often
            val pick = FlameNoise.hash01(k, seed + 620 + j)
            var tip = 0
            var acc = 0f
            var total = 0f
            for (i in 0 until n) if (n == 1 || i != m) total += form.tips[i * 3 + 1]
            for (i in 0 until n) {
                if (n > 1 && i == m) continue
                acc += form.tips[i * 3 + 1] / total
                tip = i
                if (pick <= acc) break
            }
            // attached to the tip first, then on its own
            val free = smooth(0.0f, 0.22f, u)
            val x0 = form.tips[tip * 3] + (outTipX[tip] - form.tips[tip * 3]) * (1f - free)
            val y0 = form.tips[tip * 3 + 1] + (outTipY[tip] - form.tips[tip * 3 + 1]) * (1f - free)
            val rise = 1f - (1f - u) * (1f - u)
            val sway = FlameNoise.hash(k, seed + 630 + j)
            val x = x0 + sway * 0.10f * rise + 0.035f * sin(2f * PI.toFloat() * (u * 1.4f + FlameNoise.hash01(k, seed + 640)))
            val size = 0.75f + 0.5f * FlameNoise.hash01(k, seed + 650 + j)
            val h = WISP_H * size * (0.55f + 0.45f * (1f - u)) * (1f + 0.35f * (1f - free))
            val bottom = min(y0 + WISP_RISE * rise, (base - 2f) / fh - h)
            val alpha = (if (u < 0.10f) u / 0.10f else 1f) * (1f - u) * (1.6f - 0.6f * u) * WISP_ALPHA
            if (alpha <= 0.02f || h * fh < 2f) continue
            val e = f.wispCount
            f.wispX[e] = cx + x * fh
            f.wispY[e] = base - bottom * fh
            f.wispH[e] = h * fh
            f.wispRot[e] = (x - x0) * 1.2f + sway * 0.25f
            f.wispAlpha[e] = alpha.coerceIn(0f, 1f)
            f.wispCount = e + 1
        }
    }

    /**
     * Up to [FlameForm.embers] embers, each on its own cycle of about 1.6 to 2.7 s: in most cycles one leaves the body,
     * rises slower and slower on a drifting path, shrinks, cools from its fresh colour and fades. Bigger ones carry a
     * soft light.
     */
    private fun embers(f: FlameFrame, t: Float, p: Float) {
        val seed = form.seed
        val hot = if (form.emberHot != 0) form.emberHot else form.emberColor
        val hw = form.halfWidth
        val maxY = (base - 3f) / fh
        for (j in 0 until form.embers) {
            val cycles = EMBER_CYCLES[(j * 5 + seed) % EMBER_CYCLES.size]
            val period = FlameNoise.LOOP_S / cycles
            val tj = t + FlameNoise.hash01(j, seed + 800) * period
            val idx = (tj / period).toInt()
            val k = idx % cycles
            val s = seed + 810 + j * 7
            val life = 0.80f + 0.20f * FlameNoise.hash01(k, s + 5)
            val u = (tj - idx * period) / (period * life)
            if (u > 1f || FlameNoise.hash01(k, s) > EMBER_CHANCE) continue
            // it leaves the body: low and wide, or high near the middle
            val side = FlameNoise.hash(k, s + 1)
            val x0 = side * hw * 0.80f
            val y0 = (0.30f + 0.50f * FlameNoise.hash01(k, s + 2)) * (1f - 0.55f * side * side)
            val size = (0.55f + 0.95f * FlameNoise.hash01(k, s + 3)) * form.emberSize
            val travel = EMBER_RISE * (0.55f + 0.75f * FlameNoise.hash01(k, s + 4))
            val rise = 1f - (1f - u) * (1f - u)
            val wind = 0.10f * FlameNoise.fbm(p, 0.35f * pace, seed + 850) * rise
            val x = x0 + side * 0.22f * rise + 0.045f * sin(2f * PI.toFloat() * (u * 1.3f + FlameNoise.hash01(k, s + 6))) + wind
            val y = min(y0 + travel * rise, maxY)
            val r = EMBER_R * size * (1f - 0.68f * u) * fh
            if (r < 0.45f) continue
            val twinkle = 0.78f + 0.22f * sin(2f * PI.toFloat() * (u * 2.6f + FlameNoise.hash01(k, s + 7)))
            val a = (if (u < 0.08f) u / 0.08f else 1f) * (1f - u) * (2f - u) * 0.5f * twinkle
            val e = f.emberCount
            // a bigger ember carries a soft light: keep that inside the box too
            val glowOn = size > 1.2f
            val edge = if (glowOn) r * 3.4f + 1f else r + 1f
            f.emberX[e] = (cx + x * fh).coerceIn(edge, boxW - edge)
            f.emberY[e] = (base - y * fh).coerceIn(edge, boxH - edge)
            f.emberR[e] = r
            f.emberAlpha[e] = a.coerceIn(0f, 1f)
            f.emberColor[e] = blend(hot, form.emberColor, ease(min(1f, u * 1.4f)))
            f.emberGlow[e] = if (glowOn) 0.34f * a else 0f
            f.emberCount = e + 1
        }
    }

    // ---- writing shapes ---------------------------------------------------------------------------------------------

    private fun beginShape(f: FlameFrame, layer: Int, alpha: Float) {
        out = f.points[f.count]
        f.layerOf[f.count] = layer
        f.alphaOf[f.count] = alpha
        segCount = 0
    }

    private fun endShape(f: FlameFrame) {
        f.segs[f.count] = segCount
        f.count++
    }

    private fun mx(x: Float) = cx + (x + lx0) * fh

    private fun my(y: Float) = base - y * fh * squash

    private fun moveTo(x: Float, y: Float) {
        out[0] = mx(x)
        out[1] = my(y)
    }

    private fun cubic(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        val o = 2 + segCount * 6
        out[o] = mx(x1)
        out[o + 1] = my(y1)
        out[o + 2] = mx(x2)
        out[o + 3] = my(y2)
        out[o + 4] = mx(x3)
        out[o + 5] = my(y3)
        segCount++
    }

    companion object {
        const val MAX_TIPS = 7
        const val MAX_LAYERS = 4
        const val MAX_WISPS = 3

        /** Every layer and the piece breaking off. */
        const val MAX_SHAPES = MAX_LAYERS + 1

        /** Bottom, flanks and crown: 4 + 2 per extra tip. */
        const val MAX_SEGS = 4 + 2 * (MAX_TIPS - 1)

        const val MAX_EMBERS = 16

        /**
         * The tallest flame the box holds: this much of its height, or of its width, whichever is less; and the base
         * line, a fraction of the box height. The flame takes about 90 % of its box; the light fills the rest.
         */
        const val FILL_H = 0.90f
        const val FILL_W = 1.10f
        const val BASE_Y = 0.95f

        // the light: the halo's centre (flame heights above the base) and the share of the room it may use; the pool
        // of light's reach; the bloom's centre and size; the strength a light surface gets
        const val HALO_CENTRE = 0.47f
        private const val HALO_ROOM = 0.96f
        private const val POOL_RX = 0.74f
        private const val BLOOM_CENTRE = 0.50f
        private const val BLOOM_RX = 0.64f
        private const val BLOOM_RY = 0.82f
        private const val CORE_CENTRE = 0.30f
        private const val CORE_RX = 0.26f
        private const val CORE_RY = 0.34f
        private const val LIGHT_GAIN = 0.95f

        /** The halo's strength from its centre to its edge: broad near the flame, nothing at the edge of the box. */
        private val HALO_ALPHA = floatArrayOf(0.86f, 0.84f, 0.76f, 0.62f, 0.43f, 0.20f, 0f)
        private const val POOL_ALPHA = 0.80f

        /** How far a colour of the halo is from its near colour towards its far colour, at stop position [r]. */
        private fun ramp(r: Float): Float = smooth(0.10f, 0.85f, r)

        // the thin lit rim
        private const val RIM_W = 0.016f
        private const val RIM_ALPHA = 0.55f

        // the outline's handles (fractions of the segment they belong to)
        private const val BOTTOM_K = 0.58f
        private const val FLANK_UP = 0.45f
        private const val TIP_IN = 0.42f
        private const val TIP_OUT = 0.36f
        private const val NOTCH_H = 0.22f

        /** How far the flank leans inwards at the shoulder (radians): the waist above the round bottom. */
        private const val FLANK_TILT = 0.20f
        private val SIN_T = sin(FLANK_TILT)
        private val COS_T = cos(FLANK_TILT)

        /** How much a tip's lean (dx per dy) moves opening from its hollow side to its bulging side (radians). */
        private const val WHIP = 0.40f

        // flicker
        private const val SWAY = 0.17f
        private const val SWAY_HZ = 1.15f
        private const val STRETCH = 0.10f
        private const val STRETCH_HZ = 1.9f
        private const val FLICK = 0.07f
        private const val SQUASH = 0.035f
        private const val SQUASH_HZ = 2.1f
        private const val FLICK_HZ = 3.2f
        private const val TONGUE_LICK = 0.70f
        private const val LEAN_FOLLOW = 0.60f

        // the tip breaking: 1.5 s slots, the tip stretches for 0.2 s, snaps back in 0.14 s, the piece lives 0.42 s
        private const val BREAK_SLOT = 1.5f
        private const val BREAK_RISE = 0.20f
        private const val BREAK_SNAP = 0.14f
        private const val BREAK_LIFE = 0.62f
        private const val BREAK_STRETCH = 0.075f
        private const val PIECE_H = 0.17f
        private const val PIECE_RISE = 0.12f

        // the wisps: cycles per loop (a whole number, so the loop meets its start), life, chance, size and rise
        private val WISP_CYCLES = intArrayOf(21, 17, 24, 19, 22)
        private const val WISP_LIFE = 1.35f
        private const val WISP_CHANCE = 0.82f
        private const val WISP_H = 0.15f
        private const val WISP_RISE = 0.36f
        private const val WISP_ALPHA = 0.9f

        /**
         * The wisp's unit shape (y down): a small flame with a curled tip, from its bottom (0, 0) to its tip (0.3, -1), as
         * a start point then four cubic segments (c1x, c1y, c2x, c2y, x, y each).
         */
        val WISP_SHAPE = floatArrayOf(
            0.22f, -1.00f,
            0.04f, -0.78f, 0.26f, -0.52f, 0.22f, -0.28f,
            0.20f, -0.08f, 0.09f, 0.00f, 0.00f, 0.00f,
            -0.22f, 0.00f, -0.26f, -0.28f, -0.09f, -0.52f,
            0.00f, -0.68f, 0.15f, -0.84f, 0.22f, -1.00f,
        )

        // the embers: cycles per loop (1.6 to 2.7 s each), chance a cycle has one, size and rise (flame heights)
        private val EMBER_CYCLES = intArrayOf(26, 31, 23, 35, 28, 33, 25, 30, 36, 27, 32, 24, 34, 29, 37, 22)
        private const val EMBER_CHANCE = 0.86f
        private const val EMBER_R = 0.024f
        private const val EMBER_RISE = 0.52f

        /** How much room for light a flame [heightDp] tall gets: little at 24 dp, all of it from about 100 dp. */
        fun glowFor(heightDp: Float): Float = ((heightDp - 20f) / 70f).coerceIn(0.3f, 1f)

        private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

        /** [argb] with alpha [a] (0..1), its own alpha ignored. */
        fun withAlpha(argb: Int, a: Float): Int = ((a.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) or (argb and 0xFFFFFF)

        /** The colour [t] of the way from [a] to [b] (opaque). */
        fun blend(a: Int, b: Int, t: Float): Int {
            fun ch(shift: Int): Int {
                val x = (a shr shift) and 0xFF
                val y = (b shr shift) and 0xFF
                return (x + (y - x) * t + 0.5f).toInt().coerceIn(0, 255)
            }
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        /** [argb] pulled towards black by [t]. */
        fun deepen(argb: Int, t: Float): Int = blend(argb, 0xFF000000.toInt(), t)

        private fun wrap(p: Float): Float = p - floor(p)

        private fun ease(x: Float): Float = x * x * (3f - 2f * x)

        private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x)

        private fun smooth(a: Float, b: Float, x: Float): Float = ease(((x - a) / (b - a)).coerceIn(0f, 1f))

        private fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float {
            val dx = bx - ax
            val dy = by - ay
            return sqrt(dx * dx + dy * dy)
        }
    }
}
