package com.auvalys.music.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Corner shapes of the app (spec 3). Every corner is a plain circular arc (RoundedCornerShape), never a continuous
 * squircle; capsules are 50 % corners. The radius scale is 4, 8, 12, 16, 24, 28 dp; [snap] gives the scale value the
 * look-dependent surfaces use.
 */
object AuShape {
    /** A rounded rectangle with circular corners. */
    fun rounded(radius: Dp): Shape = RoundedCornerShape(radius)

    /** Only the top corners rounded (sheets). */
    fun top(radius: Dp): Shape = RoundedCornerShape(topStart = radius, topEnd = radius)

    /**
     * The radius scale snap of the old look helper: the nearest of 4, 8, 12, 16, 24, 28 dp, the smaller one on a tie;
     * 0 or less and 48 dp or more pass unchanged.
     */
    fun snap(radius: Dp): Dp {
        val r = radius.value
        if (r <= 0f || r >= 48f) return radius
        var best = SCALE[0]
        for (s in SCALE) if (kotlin.math.abs(s - r) < kotlin.math.abs(best - r)) best = s
        return best.dp
    }

    private val SCALE = floatArrayOf(4f, 8f, 12f, 16f, 24f, 28f)

    /** Settings groups and content cards. */
    val Card: Shape = RoundedCornerShape(12.dp)

    /** Home "Lanjutkan" big cards. */
    val BigCard: Shape = RoundedCornerShape(16.dp)

    /** Home quick tiles (Kaca 16, Datar 8) and menu tiles. */
    val Tile: Shape = RoundedCornerShape(10.dp)

    /** Search fields: a full capsule. */
    val Field: Shape = RoundedCornerShape(12.dp)

    /** Bottom sheets and menus (Datar radius; [sheet] gives the look's). */
    val Sheet: Shape = top(28.dp)

    /** Dialogs (Datar radius; [dialog] gives the look's). */
    val Dialog: Shape = RoundedCornerShape(28.dp)

    /** Floating capsules (bottom bar, pills). */
    val Pill: Shape = RoundedCornerShape(50)

    /** Song and album covers in rows. */
    val Cover: Shape = RoundedCornerShape(8.dp)

    /** Small covers (44-48 dp). */
    val CoverSmall: Shape = RoundedCornerShape(8.dp)

    /** The three-dot menu sheet: 40 dp top corners in Kaca, 28 dp in Datar. */
    fun sheet(glass: Boolean): Shape = top(if (glass) 40.dp else 28.dp)

    /** The app's own dialog pane: 30 dp in Kaca, 28 dp in Datar. */
    fun dialog(glass: Boolean): Shape = RoundedCornerShape(if (glass) 30.dp else 28.dp)

    /** Material theme shapes: 4, 8, 12, 16, 24 dp plain corners. */
    val Material: Shapes =
        Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(8.dp),
            medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp),
            extraLarge = RoundedCornerShape(24.dp),
        )
}
