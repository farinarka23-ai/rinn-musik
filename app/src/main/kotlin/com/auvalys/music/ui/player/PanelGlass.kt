package com.auvalys.music.ui.player

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.roundToInt

/*
 * The fine grain of the frosted cover (spec 7C, the queue sheet's colour). It was made for the cover's old control
 * panel; that panel is now an iOS pull-down menu (PlayerMenu.kt), and the queue sheet is the grain's only user.
 */

/**
 * A fine grain (96 px, light and dark specks up to 7 %) repeated over the frosted cover: it keeps the stretched blur
 * from banding and gives the glass a material feel. Made once.
 */
internal object PanelGrain {
    val brush: ShaderBrush by lazy {
        val n = 96
        val rnd = java.util.Random(0x5EED)
        val px =
            IntArray(n * n) {
                // a triangular spread around 0: most specks are faint
                val g = rnd.nextFloat() + rnd.nextFloat() - 1f
                val alpha = (kotlin.math.abs(g) * 18f).roundToInt().coerceIn(0, 255)
                if (g >= 0f) (alpha shl 24) or 0xFFFFFF else (alpha shl 24)
            }
        val bitmap = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        ShaderBrush(ImageShader(bitmap.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
    }
}
