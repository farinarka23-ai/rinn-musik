package com.auvalys.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** The accents of the Rinn look: calm black and white (the names date from the first, gold version). */
object Lux {
    val GoldLight = Color(0xFFBDBDBD)
    val Gold = Color(0xFFF2F2F0)
    val GoldDeep = Color(0xFFE4E4E2)
    val OnGold = Color(0xFF0C0C0C)
    val fill: Brush = Brush.linearGradient(listOf(GoldLight, Gold, GoldDeep))
    val edge: Brush = Brush.linearGradient(listOf(Gold.copy(alpha = 0.14f), Gold.copy(alpha = 0.06f), Gold.copy(alpha = 0.10f)))
}

/** A thin gold rim around [shape]. */
fun Modifier.goldEdge(shape: Shape): Modifier = this.border(1.dp, Lux.edge, shape)

/** A gold filled [shape]. */
fun Modifier.goldFill(shape: Shape): Modifier = this.background(Lux.fill, shape)
