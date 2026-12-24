package com.auvalys.music.feature.you

// The ten tiers of the streak flame and the unlit one (visual spec 2.4.1), as plain numbers (see FlameModel.kt).
// A small yellow-orange flame grows into a campfire with more tongues, burns red, then hot pink; then it burns blue like
// gas, violet with an electric light, gold with a ring of rays, and last turns through a whole spectrum. Every tier
// fills its box, has four gradient layers (a deep rim, the body, a bright layer, a white-hot core), gives more light,
// more embers and more wisps than the one before, and has a colour of its own that tells it apart at a glance.

internal object FlameForms {
    private fun t(vararg v: Float) = v

    private fun c(argb: Long) = argb.toInt()

    /** A layer made from the outline; its gradient runs from [top] at its top to [color] at its base. */
    private fun layer(color: Long, sx: Float, sy: Float, lift: Float, keep: Int = 0, prom: Float = 1f, lag: Float = 0f, dx: Float = 0f, tilt: Float = 0f, top: Long = 0) =
        FlameLayer(c(color), sx, sy, lift, keep, prom, lag, dx, tilt, tipColor = c(top))

    /** A layer with its own tongues (see [FlameLayer.tips]); [sx], [sy] and [lift] shape its round bottom. */
    private fun own(color: Long, sx: Float, sy: Float, lift: Float, tips: FloatArray, notches: FloatArray, lag: Float = 0f, dx: Float = 0f, top: Long = 0) =
        FlameLayer(c(color), sx, sy, lift, 0, 1f, lag, dx, 0f, tips, notches, c(top))

    /** One palette of the iridescent tier: base and top of each of its four layers, then the heart and the light. */
    private fun tint(base: LongArray, top: LongArray, heart: Long, inner: Long, outer: Long, bloom: Long) =
        FlameTint(IntArray(base.size) { c(base[it]) }, IntArray(top.size) { c(top[it]) }, c(heart), c(inner), c(outer), c(bloom))

    private fun l(vararg v: Long) = v

    /** [h] degrees of hue (any), [s] and [v] (0..1) as opaque ARGB. */
    private fun hsv(h: Float, s: Float, v: Float): Long {
        val hh = (((h % 360f) + 360f) % 360f) / 60f
        val i = hh.toInt()
        val f = hh - i
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val u = v * (1f - s * (1f - f))
        val (r, g, b) =
            when (i) {
                0 -> Triple(v, u, p)
                1 -> Triple(q, v, p)
                2 -> Triple(p, v, u)
                3 -> Triple(p, q, v)
                4 -> Triple(u, p, v)
                else -> Triple(v, p, q)
            }
        return 0xFF000000L or ((r * 255f + 0.5f).toLong() shl 16) or ((g * 255f + 0.5f).toLong() shl 8) or (b * 255f + 0.5f).toLong()
    }

    /**
     * The iridescent tier's palette round the hue [h]: a deep rim, the body drifting about 60 degrees towards warm, a pale bright
     * layer and a pale core, lit by a light of the same hue. Every palette is made the same way, so two neighbouring hues
     * blend into a clean colour in between (never a muddy one).
     */
    private class Hue(h: Float) {
        val base = l(hsv(h - 35f, 0.80f, 0.52f), hsv(h + 5f, 0.70f, 0.90f), hsv(h + 45f, 0.46f, 1f), hsv(h + 60f, 0.24f, 1f))
        val top = l(hsv(h - 5f, 0.74f, 0.85f), hsv(h + 60f, 0.62f, 1f), hsv(h + 75f, 0.22f, 1f), hsv(h + 80f, 0.08f, 1f))
        val inner = hsv(h + 55f, 0.38f, 1f)
        val outer = hsv(h - 5f, 0.86f, 0.98f)
        val bloom = hsv(h + 60f, 0.10f, 1f)
    }

    /** The hues the iridescent tier turns through (degrees): magenta, violet, blue, teal, green, gold, orange-red, and round again. */
    private val abadiHues = floatArrayOf(330f, 268f, 214f, 176f, 140f, 46f, 8f)
    private val abadiFirst = Hue(abadiHues[0])

    /** 0 "Padam": the day-0 step of the share picture's ladder: a low, dim flame. */
    private val padam =
        FlameForm(
            size = 0.84f, halfWidth = 0.32f, asym = 0.06f, widest = 0.29f,
            tips = t(-0.08f, 1f, -0.42f),
            notches = t(),
            layers = arrayOf(
                layer(0xFFB8452A, 1f, 1f, 0f, top = 0xFFD2603A),
                own(0xFFD9703A, 0.72f, 0.68f, 0.06f, t(0.025f, 0.68f, 0.1f), t(), lag = 0.05f, top = 0xFFF4A85A),
            ),
            accent = c(0xFFE08A4A), tip = c(0xFFF2B36A), edge = c(0xFFC4553A),
            glowInner = c(0xFFFF9A4A), glowOuter = c(0xFFD9502A), glow = 0.50f,
            embers = 1, emberColor = c(0xFFE0703A), emberHot = c(0xFFFFB070),
            motion = 0.7f, speed = 0.8f, seed = 11,
        )

    /** 1 "Percikan": one plump yellow-orange flame whipping to the left, a few sparks. */
    private val percikan =
        FlameForm(
            size = 0.94f, halfWidth = 0.34f, asym = 0.06f, widest = 0.33f,
            tips = t(-0.08f, 1f, -0.48f),
            notches = t(),
            layers = arrayOf(
                layer(0xFFF08A1C, 1f, 1f, 0f, top = 0xFFFFA82A),
                layer(0xFFFFAE2A, 0.84f, 0.86f, 0.04f, lag = 0.04f, top = 0xFFFFD35E),
                own(0xFFFFD25A, 0.46f, 0.42f, 0.09f, t(0.0f, 0.50f, -0.06f), t(), lag = 0.08f, top = 0xFFFFEBA6),
            ),
            accent = c(0xFFFFA63E), tip = c(0xFFFFD877), edge = c(0xFFF0782C),
            glowInner = c(0xFFFFD27A), glowOuter = c(0xFFFF9A1F), glow = 0.80f, heart = c(0xFFFFFBEA), bloom = c(0xFFFFF1C0),
            embers = 4, emberColor = c(0xFFFFB347), emberHot = c(0xFFFFF0B0), emberSize = 0.9f, wisps = 1, rim = c(0xFFFFE9A0),
            motion = 1.05f, speed = 1.1f, breaks = 0.25f, seed = 23, mainOpen = 0.38f,
        )

    /** 2 "Menyala": an orange flame with one tongue licking up on the right. */
    private val menyala =
        FlameForm(
            size = 0.96f, halfWidth = 0.35f, asym = 0.06f, widest = 0.32f,
            tips = t(0.26f, 0.64f, 0.26f, -0.07f, 1f, -0.40f),
            notches = t(0.12f, 0.50f),
            layers = arrayOf(
                layer(0xFFE6501A, 1f, 1f, 0f, top = 0xFFFF7A24),
                layer(0xFFFF7A22, 0.85f, 0.87f, 0.04f, keep = 0b11, prom = 0.85f, lag = 0.04f, top = 0xFFFFB03C),
                own(0xFFFFB43E, 0.46f, 0.46f, 0.09f, t(0.0f, 0.54f, -0.05f), t(), lag = 0.08f, top = 0xFFFFE08A),
            ),
            accent = c(0xFFFF9534), tip = c(0xFFFFCB56), edge = c(0xFFEC6528),
            glowInner = c(0xFFFFB04A), glowOuter = c(0xFFFF5A1A), glow = 0.86f, heart = c(0xFFFFF6DC), bloom = c(0xFFFFE9B8),
            embers = 6, emberColor = c(0xFFFF9A33), emberHot = c(0xFFFFE9A8), wisps = 1, rim = c(0xFFFFD890),
            breaks = 0.35f, seed = 37, mainOpen = 0.42f, sideOpen = 0.48f,
        )

    /** 3 "Membara": fuller and deeper, red at the edges, a tongue on each side and a hot heart. */
    private val membara =
        FlameForm(
            size = 0.97f, halfWidth = 0.37f, asym = 0.04f, widest = 0.33f,
            tips = t(0.27f, 0.62f, 0.18f, -0.07f, 1f, -0.36f, -0.26f, 0.60f, -0.20f),
            notches = t(0.11f, 0.52f, -0.18f, 0.50f),
            layers = arrayOf(
                layer(0xFFB01E1A, 1f, 1f, 0f, top = 0xFFE8461F),
                layer(0xFFF0601C, 0.85f, 0.87f, 0.04f, keep = 0b111, prom = 0.85f, lag = 0.04f, top = 0xFFFFA030),
                own(0xFFFFA838, 0.50f, 0.50f, 0.085f, t(0.0f, 0.56f, -0.08f), t(), lag = 0.08f, top = 0xFFFFD468),
                own(0xFFFFD268, 0.28f, 0.28f, 0.10f, t(0.02f, 0.34f, 0.04f), t(), lag = 0.11f, top = 0xFFFFF0B8),
            ),
            accent = c(0xFFF6782A), tip = c(0xFFFFAE3E), edge = c(0xFFDE4A28),
            glowInner = c(0xFFFFA040), glowOuter = c(0xFFE8381A), glow = 0.92f, heart = c(0xFFFFFAE6), bloom = c(0xFFFFEDB8),
            embers = 8, emberColor = c(0xFFFF8A2E), emberHot = c(0xFFFFE9A0), emberSize = 1.05f, wisps = 2, rim = c(0xFFFFC27A),
            breaks = 0.4f, seed = 41, mainOpen = 0.44f, sideOpen = 0.50f,
        )

    /** 4 "Berkobar": a roaring campfire in red: a tall and a low tongue right, one left, a yellow-white core, strong embers. */
    private val berkobar =
        FlameForm(
            size = 0.98f, halfWidth = 0.38f, asym = 0.04f, widest = 0.34f,
            tips = t(0.28f, 0.55f, 0.22f, 0.14f, 0.78f, 0.06f, -0.08f, 1f, -0.36f, -0.25f, 0.68f, -0.22f),
            notches = t(0.21f, 0.47f, 0.05f, 0.62f, -0.17f, 0.56f),
            layers = arrayOf(
                layer(0xFF7A0F1E, 1f, 1f, 0f, top = 0xFFC42020),
                layer(0xFFD0261E, 0.85f, 0.87f, 0.04f, keep = 0b1111, prom = 0.85f, lag = 0.04f, top = 0xFFF2541E),
                own(0xFFFF6E22, 0.52f, 0.52f, 0.08f, t(0.10f, 0.50f, 0.15f, -0.04f, 0.62f, -0.20f), t(0.03f, 0.42f), lag = 0.08f, top = 0xFFFFB63E),
                own(0xFFFFD66E, 0.28f, 0.30f, 0.10f, t(0.0f, 0.40f, -0.05f), t(), lag = 0.11f, top = 0xFFFFF0B8),
            ),
            accent = c(0xFFF26D25), tip = c(0xFFFFA332), edge = c(0xFFD9412A),
            glowInner = c(0xFFFF7A34), glowOuter = c(0xFFE02A1A), glow = 0.97f, heart = c(0xFFFFFFFF), bloom = c(0xFFFFE8B0),
            embers = 11, emberColor = c(0xFFFF7A2A), emberHot = c(0xFFFFE08A), emberSize = 1.1f, wisps = 2, rim = c(0xFFFFA070),
            breaks = 0.45f, seed = 53, mainOpen = 0.44f, sideOpen = 0.50f,
        )

    /** 5 "Inferno": crimson to hot pink, the widest fire, its heart white-hot. */
    private val inferno =
        FlameForm(
            size = 1.00f, halfWidth = 0.38f, asym = 0.04f, widest = 0.35f,
            tips = t(0.30f, 0.55f, 0.20f, 0.17f, 0.80f, 0.05f, -0.07f, 1f, -0.36f, -0.24f, 0.74f, -0.20f, -0.31f, 0.52f, -0.22f),
            notches = t(0.24f, 0.48f, 0.08f, 0.64f, -0.17f, 0.60f, -0.28f, 0.46f),
            layers = arrayOf(
                layer(0xFF8E0F5A, 1f, 1f, 0f, top = 0xFFE0246E),
                layer(0xFFE81E63, 0.85f, 0.87f, 0.04f, keep = 0b11111, prom = 0.85f, lag = 0.04f, top = 0xFFFF6A70),
                own(0xFFFF6B6B, 0.54f, 0.56f, 0.08f, t(0.12f, 0.52f, 0.18f, -0.05f, 0.66f, -0.22f), t(0.04f, 0.44f), lag = 0.08f, top = 0xFFFFB27A),
                own(0xFFFFB89A, 0.30f, 0.32f, 0.10f, t(0.0f, 0.42f, -0.08f), t(), lag = 0.11f, top = 0xFFFFE6D6),
            ),
            accent = c(0xFFEE3F7C), tip = c(0xFFFF8FB3), edge = c(0xFFC8186B),
            glowInner = c(0xFFFF5FA2), glowOuter = c(0xFFD8156E), glow = 1.0f, heart = c(0xFFFFFFFF), bloom = c(0xFFFFD6E4),
            embers = 13, emberColor = c(0xFFFF5C94), emberHot = c(0xFFFFE1C8), emberSize = 1.15f, wisps = 3, rim = c(0xFFFFB6D2),
            motion = 1.1f, breaks = 0.5f, seed = 67, mainOpen = 0.44f, sideOpen = 0.50f,
        )

    /** 6 "Api Biru": a vivid blue gas flame: calmer, a smooth cone with low shoulders, a white-cyan core. */
    private val apiBiru =
        FlameForm(
            size = 0.98f, halfWidth = 0.35f, asym = 0.03f, widest = 0.33f,
            tips = t(0.26f, 0.60f, 0.16f, -0.03f, 1f, -0.16f, -0.25f, 0.56f, -0.22f),
            notches = t(0.16f, 0.52f, -0.17f, 0.50f),
            layers = arrayOf(
                layer(0xFF1236D6, 1f, 1f, 0f, top = 0xFF2F7CFF),
                layer(0xFF2F7CFF, 0.86f, 0.88f, 0.04f, keep = 0b111, prom = 0.80f, lag = 0.03f, top = 0xFF5CD0FF),
                own(0xFF5CC8FF, 0.58f, 0.58f, 0.07f, t(0.0f, 0.62f, -0.10f), t(), lag = 0.06f, top = 0xFFB4EEFF),
                own(0xFF7FDCFF, 0.32f, 0.34f, 0.10f, t(0.013f, 0.40f, -0.05f), t(), lag = 0.09f, top = 0xFFCFF4FF),
            ),
            accent = c(0xFF3C8BF0), tip = c(0xFF97CCFF), edge = c(0xFF2457D6),
            glowInner = c(0xFF7CD8FF), glowOuter = c(0xFF1F5FFF), glow = 0.92f, heart = c(0xFFFFFFFF), bloom = c(0xFFD8F7FF),
            embers = 8, emberColor = c(0xFF5CC8FF), emberHot = c(0xFFE4F8FF), emberSize = 0.9f, wisps = 1, rim = c(0xFFA8E8FF),
            motion = 0.66f, speed = 1.3f, breaks = 0.25f, seed = 79, mainOpen = 0.55f, sideOpen = 0.40f,
        )

    /** 7 "Plasma": a torch of violet and indigo, white heat inside, lit by an electric cyan light. */
    private val plasma =
        FlameForm(
            size = 1.00f, halfWidth = 0.34f, asym = 0.03f, widest = 0.33f,
            tips = t(0.25f, 0.64f, 0.20f, 0.0f, 1f, -0.10f, -0.25f, 0.60f, -0.22f),
            notches = t(0.15f, 0.55f, -0.15f, 0.53f),
            layers = arrayOf(
                layer(0xFF3A14B8, 1f, 1f, 0f, top = 0xFF6C34F4),
                layer(0xFF6C3BFF, 0.88f, 0.92f, 0.03f, keep = 0b101, prom = 0.85f, lag = 0.015f, top = 0xFFA66BFF),
                layer(0xFF9E78FF, 0.74f, 0.80f, 0.05f, keep = 0b101, prom = 0.45f, lag = 0.035f, top = 0xFFD8C4FF),
                layer(0xFFC6A8FF, 0.44f, 0.52f, 0.08f, lag = 0.06f, top = 0xFFECE0FF),
            ),
            accent = c(0xFF7A4DF0), tip = c(0xFF6FE8FF), edge = c(0xFF4A22C8),
            glowInner = c(0xFF4DE8FF), glowOuter = c(0xFF6A2CFF), glow = 1.0f, heart = c(0xFFFFFFFF), bloom = c(0xFFC8FAFF),
            embers = 12, emberColor = c(0xFF4DE8FF), emberHot = c(0xFFF0FFFF), emberSize = 0.85f, wisps = 2, rim = c(0xFF7DF3FF),
            motion = 0.72f, speed = 1.35f, breaks = 0.35f, seed = 83, mainOpen = 0.58f, sideOpen = 0.46f,
        )

    /** 8 "Legenda": a twin flame, two tall tips from one body, gold and white, in a ring of golden rays. */
    private val legenda =
        FlameForm(
            size = 0.97f, halfWidth = 0.36f, asym = 0.03f, widest = 0.33f,
            tips = t(0.30f, 0.60f, 0.22f, 0.10f, 1f, 0.16f, -0.15f, 0.90f, -0.26f, -0.30f, 0.56f, -0.24f),
            notches = t(0.24f, 0.52f, -0.03f, 0.64f, -0.24f, 0.50f),
            layers = arrayOf(
                layer(0xFFD9820A, 1f, 1f, 0f, top = 0xFFFFB81A),
                own(0xFFFFB81A, 0.84f, 0.88f, 0.04f, t(0.24f, 0.56f, 0.28f, 0.09f, 0.90f, 0.14f, -0.14f, 0.82f, -0.24f, -0.26f, 0.50f, -0.30f), t(0.17f, 0.46f, -0.03f, 0.52f, -0.20f, 0.44f), lag = 0.015f, top = 0xFFFFE066),
                own(0xFFFFE680, 0.60f, 0.70f, 0.06f, t(0.06f, 0.72f, 0.12f, -0.11f, 0.64f, -0.22f), t(-0.02f, 0.46f), lag = 0.035f, top = 0xFFFFF7C8),
                own(0xFFFFEFA8, 0.38f, 0.46f, 0.09f, t(-0.013f, 0.50f, -0.04f), t(), lag = 0.06f, top = 0xFFFFFAE0),
            ),
            accent = c(0xFFFFB020), tip = c(0xFFFFE680), edge = c(0xFFD9820A),
            glowInner = c(0xFFFFEBA8), glowOuter = c(0xFFFFB000), glow = 1.0f, heart = c(0xFFFFFFFF), bloom = c(0xFFFFF4C8),
            embers = 14, emberColor = c(0xFFFFC21A), emberHot = c(0xFFFFFFE6), emberSize = 1.0f, wisps = 2, rays = 12, rayColor = c(0xFFFFD866), rim = c(0xFFFFF3B0),
            motion = 0.78f, speed = 1.3f, breaks = 0.35f, seed = 89, mainOpen = 0.48f, sideOpen = 0.42f,
        )

    /** 9 "Abadi": the whole fire: the twin tips and every tongue, its colours turning through a spectrum, the most sparks. */
    private val abadi =
        FlameForm(
            size = 1.00f, halfWidth = 0.39f, asym = 0.03f, widest = 0.34f,
            tips = t(0.31f, 0.56f, 0.22f, 0.15f, 0.84f, 0.10f, -0.04f, 1f, 0.06f, -0.21f, 0.84f, -0.20f, -0.33f, 0.56f, -0.24f),
            notches = t(0.24f, 0.50f, 0.06f, 0.70f, -0.13f, 0.68f, -0.28f, 0.48f),
            layers = arrayOf(
                layer(abadiFirst.base[0], 1f, 1f, 0f, top = abadiFirst.top[0]),
                layer(abadiFirst.base[1], 0.85f, 0.87f, 0.04f, keep = 0b11111, prom = 0.85f, lag = 0.03f, top = abadiFirst.top[1]),
                own(abadiFirst.base[2], 0.58f, 0.64f, 0.07f, t(0.05f, 0.70f, 0.12f, -0.10f, 0.64f, -0.22f), t(-0.02f, 0.47f), lag = 0.06f, top = abadiFirst.top[2]),
                own(abadiFirst.base[3], 0.34f, 0.42f, 0.10f, t(-0.013f, 0.48f, -0.06f), t(), lag = 0.09f, top = abadiFirst.top[3]),
            ),
            accent = c(0xFFB04DFF), tip = c(0xFF7DF0FF), edge = c(0xFF7C3CF0),
            glowInner = c(abadiFirst.inner), glowOuter = c(abadiFirst.outer), glow = 1.0f, heart = c(0xFFFFFFFF), bloom = c(abadiFirst.bloom),
            embers = 16, emberColor = c(0xFFD8C8FF), emberHot = c(0xFFFFFFFF), emberSize = 1.0f, wisps = 3, rim = c(0xFFFFFFFF),
            motion = 0.88f, speed = 1.2f, breaks = 0.4f, seed = 101, mainOpen = 0.56f, sideOpen = 0.52f,
            spin = Array(abadiHues.size - 1) { k ->
                val h = Hue(abadiHues[k + 1])
                tint(h.base, h.top, 0xFFFFFFFF, h.inner, h.outer, h.bloom)
            },
            spinCycles = 2, spinAt = 1.6f,
        )

    /** The tiers in order of [Flames.DAYS]. */
    val TIERS: List<FlameForm> = listOf(padam, percikan, menyala, membara, berkobar, inferno, apiBiru, plasma, legenda, abadi)

    /** A day without listening yet: the same kind of flame in quiet greys, standing still, with a cold glint. */
    val UNLIT =
        FlameForm(
            size = 0.94f, halfWidth = 0.35f, asym = 0.06f, widest = 0.32f,
            tips = t(0.26f, 0.62f, 0.34f, -0.07f, 1f, -0.42f),
            notches = t(0.13f, 0.47f),
            layers = arrayOf(
                layer(0xFF7E7E88, 1f, 1f, 0f, top = 0xFF9494A0),
                own(0xFFA0A0AA, 0.72f, 0.70f, 0.06f, t(0.16f, 0.54f, 0.26f, -0.04f, 0.76f, -0.26f), t(0.07f, 0.44f), top = 0xFFB8B8C2),
                own(0xFFC4C4CE, 0.42f, 0.42f, 0.09f, t(0.0f, 0.46f, 0.0f), t(), top = 0xFFD8D8E0),
            ),
            accent = c(0xFFAAAAB2), tip = c(0xFFCACAD0), edge = c(0xFF8C8C94),
            glint = c(0xFFC8DCFF),
            motion = 0.5f, speed = 0.6f, seed = 13,
        )
}
