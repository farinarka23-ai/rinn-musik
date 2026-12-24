package com.auvalys.music.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.theme.Au

/**
 * The Auvalys loader that replaces every indeterminate spinner (spec 1.10.2): the mark with its arc still while the three
 * bars move like a level meter, each between 55 % and 100 % of its height on a sine, a third of a period after the one
 * on its left (one period 1300 ms). The arc is ink, the bars the theme's primary colour ([accent]: ink in Netral, the
 * user's colour in Kustom). Default 40 dp, "large" 48 dp, 12-16 dp in download badges.
 */
@Composable
fun BrandLoader(modifier: Modifier = Modifier, size: Dp = 40.dp, accent: Color = Color.Unspecified) {
    val phase = rememberInfiniteTransition(label = "brand").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "bars")
    val ink = Au.colors.text
    val bars = if (accent.isSpecified) accent else Au.colors.accent
    val levels = remember { FloatArray(3) }
    val look = remember(ink, bars) { AuvalysMark.Look(ink, bars) }
    Canvas(modifier.size(size)) { drawAuvalysMark(look, bars = AuvalysMark.levels(phase.value, 0.55f, levels)) }
}

/** The contained loader: a 36 dp loader centred in a 56 dp surface1 square with 16 dp corners (spec 1.10.2, 5.3). */
@Composable
fun ContainedLoader(modifier: Modifier = Modifier) {
    Box(modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Au.colors.surface), contentAlignment = Alignment.Center) {
        BrandLoader(size = 36.dp)
    }
}

/** The still mark: white on dark pages, dark ink on light ones: empty states (spec 1.10.3). */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 72.dp) {
    val dark = Au.colors.dark
    val look = remember(dark) { AuvalysMark.forPage(dark) }
    Canvas(modifier.size(size)) { drawAuvalysMark(look) }
}
