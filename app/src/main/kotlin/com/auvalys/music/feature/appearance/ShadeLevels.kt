package com.auvalys.music.feature.appearance

import androidx.compose.ui.graphics.Color

/**
 * The numbers of "Efek berbayang" (FEATURES 25.2), shared by the app's wash and the live previews on Tema & Warna so
 * the preview shows what the pages get.
 *
 * Beta 27 made it about 2.5 times stronger: the owner saw nothing ("ga work"); measured on the emulator the old Lembut
 * changed the top of a dark page from (11,12,15) to (15,17,24) under a blue cover, because 0.22 was further cut to
 * about half by a muted cover's low chroma.
 */
object ShadeLevels {
    /** Strength at the top of the window. */
    fun top(shade: Shade, dark: Boolean, pureBlack: Boolean): Float =
        when (shade) {
            Shade.OFF -> 0f
            Shade.SOFT -> if (!dark) 0.26f else if (pureBlack) 0.32f else 0.36f
            Shade.STRONG -> if (!dark) 0.38f else if (pureBlack) 0.50f else 0.58f
        }

    /** Muted covers tint a little less (0.75 for grey-ish, 1 for vivid ones; chroma = RGB max - min). */
    fun weight(cover: Color): Float {
        val chroma = maxOf(cover.red, cover.green, cover.blue) - minOf(cover.red, cover.green, cover.blue)
        return 0.75f + 0.25f * com.auvalys.music.ui.theme.smoothstep((chroma - 0.06f) / (0.35f - 0.06f))
    }

    /** How far down the wash reaches, as a share of the window's height. */
    fun reach(shade: Shade): Float =
        when (shade) {
            Shade.OFF -> 0f
            Shade.SOFT -> 0.55f
            Shade.STRONG -> 0.68f
        }
}
