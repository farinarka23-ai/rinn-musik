package com.auvalys.music.feature.you

/**
 * The colours of recap v6 "Bidang" (b58, owner: "make the whole recap better; Spotify Wrapped as inspiration, but not
 * the same", then "not comic-like" and "no generic AI-made look"; he chose this direction from two
 * concepts): every page one full-bleed saturated colour with black or white type and one precise shape in a second
 * colour. Never cream or beige paper, never terracotta or brown, never a serif headline, never soft gradients, glass,
 * stickers, outlines with drop shadows, halftone or bursts.
 *
 * [white] and [black] are the neutrals and three vivid [brights] are chosen by the top cover's family (RecapFamily, so
 * the recap still belongs to its music). Every bright has a text colour ([on]: black or white) with at least 4.5:1
 * (RecapStyleTest); no purple, no streaming-app green, no orange or brown.
 */
internal class RecapPalette(val family: RecapFamily, val white: Int, val black: Int, val brights: IntArray) {
    /** The text colour on [fill]: black or white, whichever reads better. */
    fun on(fill: Int): Int = if (RecapColors.contrast(black, fill) >= RecapColors.contrast(white, fill)) black else white

    fun bright(i: Int): Int = brights[((i % brights.size) + brights.size) % brights.size]

    /** True when text on [fill] is light. */
    fun lightOn(fill: Int): Boolean = on(fill) == white

    /**
     * A colour for marks and figures on [field]: the first bright (from [from] on) that differs from the field and
     * reads on it at 3:1, else the field's text colour.
     */
    fun accentOn(field: Int, from: Int = 0): Int {
        for (k in brights.indices) {
            val b = bright(from + k)
            if (b != field && RecapColors.contrast(b, field) >= 3.0) return b
        }
        return on(field)
    }

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF0E0E10.toInt()

        const val COBALT = 0xFF2E3BFF.toInt()
        const val LIME = 0xFFCCFF33.toInt()
        const val RED = 0xFFFF3B30.toInt()
        const val PINK = 0xFFFF4FA3.toInt()
        const val YELLOW = 0xFFFFD60A.toInt()
        const val CYAN = 0xFF00C2FF.toInt()

        /** Three brights per cover family, in the order the pages use them. */
        private val sets: Map<RecapFamily, IntArray> =
            mapOf(
                RecapFamily.GRAPHITE to intArrayOf(COBALT, LIME, RED),
                RecapFamily.OXBLOOD to intArrayOf(RED, COBALT, PINK),
                RecapFamily.AMBER to intArrayOf(YELLOW, COBALT, RED),
                RecapFamily.FOREST to intArrayOf(LIME, COBALT, RED),
                RecapFamily.PETROL to intArrayOf(CYAN, RED, YELLOW),
                RecapFamily.NAVY to intArrayOf(COBALT, YELLOW, PINK),
            )

        fun of(family: RecapFamily): RecapPalette = RecapPalette(family, WHITE, BLACK, sets.getValue(family))

        val Default: RecapPalette by lazy { of(RecapFamily.GRAPHITE) }
    }
}
