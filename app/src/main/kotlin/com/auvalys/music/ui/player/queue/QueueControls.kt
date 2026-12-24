package com.auvalys.music.ui.player.queue

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.pressScale

/*
 * The queue sheet's iOS controls (FEATURES 14.5): round buttons in the soft grey control fill and capsule toggles that
 * light up in the accent (the ink in Netral) when on. A toggle tells TalkBack its state.
 */

/** The fill of an "off" control over the sheet. */
@Composable
internal fun queueControlFill(): Color = IosPop.controlFill(Au.colors.dark)

/**
 * A round button: a [size] circle in the control fill (the accent when [on] is true) with a 20 dp icon, inside a 48 dp
 * touch area. With [on] not null it is a switch (TalkBack hears "on" / "off"); otherwise a plain button. Press = squash.
 */
@Composable
internal fun QueueRoundButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    enabled: Boolean = true,
    on: Boolean? = null,
    onClick: () -> Unit,
) {
    val c = Au.colors
    val lit = on == true
    val fill by animateColorAsState(if (lit) c.accent else queueControlFill(), tween(180), label = "roundFill")
    val ink by animateColorAsState(if (lit) c.onAccent else c.text, tween(180), label = "roundInk")
    val interactions = remember { MutableInteractionSource() }
    val action =
        if (on != null) {
            Modifier.toggleable(value = on, enabled = enabled, role = Role.Switch, interactionSource = interactions, indication = null) { onClick() }
        } else {
            Modifier.clickable(interactions, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        }
    Box(
        modifier
            .size(maxOf(size, 48.dp))
            .then(action)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .pressScale(interactions, normal = 0.88f)
                .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
                .clip(CircleShape)
                .background(fill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = ink, modifier = Modifier.size(if (size >= 44.dp) 22.dp else 20.dp))
        }
    }
}

/**
 * A capsule toggle of the bottom bar (Acak, Ulangi): icon and label, 44 dp tall; lit in the accent while [on].
 * [state] = what TalkBack says about it (a three-way control such as repeat); without it, it is a switch.
 */
@Composable
internal fun QueueCapsule(
    icon: ImageVector,
    label: String,
    on: Boolean,
    modifier: Modifier = Modifier,
    state: String? = null,
    onClick: () -> Unit,
) {
    val c = Au.colors
    val fill by animateColorAsState(if (on) c.accent else queueControlFill(), tween(180), label = "capFill")
    val ink by animateColorAsState(if (on) c.onAccent else c.text, tween(180), label = "capInk")
    val interactions = remember { MutableInteractionSource() }
    val action =
        if (state == null) {
            Modifier.toggleable(value = on, role = Role.Switch, interactionSource = interactions, indication = null) { onClick() }
        } else {
            Modifier
                .clickable(interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { stateDescription = state }
        }
    Row(
        modifier
            .height(44.dp)
            .pressScale(interactions, normal = 0.95f)
            .clip(CircleShape)
            .background(fill)
            .then(action)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, style = Au.type.button, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The grabber pill at the top of the sheet (36 x 5 dp); a tap on it closes the sheet. */
@Composable
internal fun QueueGrabber(label: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val dark = Au.colors.dark
    Box(modifier.padding(top = 6.dp).height(14.dp).width(72.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = label, onClick = onClose).semantics { contentDescription = label }, contentAlignment = Alignment.TopCenter) {
        Box(Modifier.size(36.dp, 5.dp).clip(CircleShape).background(IosPop.grabber(dark)))
    }
}
