package com.auvalys.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au

/**
 * An account tile of the Kamu tab (spec 11.4): radius 16, surface1 with a brand wash from 10 % (dark) / 7 % (light) at
 * the top to transparent at the bottom, 16 dp padding; the 44 dp [mark] (or the avatar), 16 dp, the name in RowTitle
 * ink, 4 dp, a Caption text2 line always 2 lines tall, then at the bottom (12 dp above) a full-width button with 12 dp
 * corners, min 44 dp: ink with a page-coloured label when not connected, a quiet ink 8 % fill with "Kelola >" when
 * connected. The connected tick: a 20 dp circle in the brand colour with a white 14 dp check at the top right.
 * Put two in a row with `Modifier.weight(1f).fillMaxHeight()` inside a row of `IntrinsicSize.Max` height.
 */
@Composable
fun AccountTile(
    brand: Color,
    title: String,
    subtitle: String?,
    pill: String,
    pillIsInk: Boolean,
    connected: Boolean,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") subtitleColor: Color = Color.Unspecified,
    mark: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val c = Au.colors
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .clip(shape)
            .background(c.surface)
            .background(Brush.verticalGradient(listOf(brand.copy(alpha = if (c.dark) 0.10f else 0.07f), Color.Transparent)))
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick),
    ) {
        Column(Modifier.fillMaxHeight().padding(16.dp)) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { mark() }
            Spacer(Modifier.height(16.dp))
            Text(title, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(subtitle.orEmpty(), style = Ts.caption, color = c.muted, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (pillIsInk) c.text else c.text.copy(alpha = 0.08f))
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(pill, style = Ts.button, color = if (pillIsInk) c.background else c.text, maxLines = 1)
                if (!pillIsInk) {
                    Spacer(Modifier.width(4.dp))
                    Icon(AuIcons.ChevronRight, null, tint = c.text, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (connected) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(16.dp).size(20.dp).clip(CircleShape).background(brand),
                contentAlignment = Alignment.Center,
            ) { Icon(AuIcons.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
        }
    }
}

/**
 * The connected avatar of an account tile (spec 11.4): a 44 dp circle (picture, the first letter in RowTitle ink on
 * surface3, or `person` 22 dp in text2) with the brand mark 20 dp in a 24 dp surface1 ring at its bottom-right corner,
 * pushed 3 dp out.
 */
@Composable
fun AvatarWithBadge(url: String?, initial: String?, badge: @Composable (Modifier) -> Unit) {
    val c = Au.colors
    Box(Modifier.size(44.dp)) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.surfaceHigher), contentAlignment = Alignment.Center) {
            if (url != null) {
                coil3.compose.AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp))
            } else if (!initial.isNullOrBlank()) {
                Text(initial.take(1).uppercase(), style = Ts.rowTitle, color = c.text)
            } else {
                Icon(AuIcons.User, null, tint = c.muted, modifier = Modifier.size(22.dp))
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(24.dp).clip(CircleShape).background(c.surface),
            contentAlignment = Alignment.Center,
        ) { badge(Modifier.size(20.dp)) }
    }
}
