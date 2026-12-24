package com.auvalys.music.feature.about

import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.auvalys.music.R
import com.auvalys.music.ui.theme.IosPop
import kotlinx.coroutines.launch

/** One button of the [CrashAlert]. [preferred] = the semibold one, [cancel] = the quiet one at the bottom. */
internal class CrashAlertAction(val label: String, val preferred: Boolean = false, val cancel: Boolean = false, val onClick: () -> Unit)

/**
 * The iOS alert of the crash screen (centred title and message, buttons under a hairline), drawn like the app's own
 * alert ([com.auvalys.music.ui.settings.AuAlert]: 270 dp, 14 dp corners, 17 sp bold title, 13 sp message, 44 dp buttons,
 * the preferred one semibold, a black dim, a pop from scale 1.1 with a fade) but standing on nothing of the app: the
 * `:crash` process has no graph, no DataStore and no theme providers, so this takes its colours as parameters and
 * uses the plain sizes and colours of [IosPop]. A tap beside it does nothing; Back = [onDismiss].
 */
@Composable
internal fun CrashAlert(title: String, message: String, actions: List<CrashAlertAction>, dark: Boolean, ink: Color, onDismiss: () -> Unit) {
    val pop = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    val dismiss by rememberUpdatedState(onDismiss)
    var closing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, tween(140)) }
        pop.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 620f))
    }
    val close: (() -> Unit) -> Unit = { then ->
        if (!closing) {
            closing = true
            scope.launch {
                fade.animateTo(0f, tween(130))
                then()
            }
        }
    }
    Dialog(
        onDismissRequest = { close { dismiss() } },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setDimAmount(0f)
                w.setWindowAnimations(R.style.AuPopupWindow)
            }
            onDispose {}
        }
        val line = IosPop.hairline(dark)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.drawBehind { drawRect(Color.Black.copy(alpha = IosPop.dim(dark))) })
            val shape = RoundedCornerShape(IosPop.AlertRadius)
            Column(
                Modifier
                    .systemBarsPadding()
                    .padding(16.dp)
                    .width(IosPop.AlertWidth)
                    .heightIn(max = 560.dp)
                    .graphicsLayer {
                        val s = 1.1f - 0.1f * pop.value
                        scaleX = s
                        scaleY = s
                        alpha = fade.value
                    }
                    .clip(shape)
                    .background(IosPop.solid(dark))
                    // a tap on the pane itself must not reach anything behind it
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title },
            ) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 19.dp, bottom = 19.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(title, style = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp), color = ink, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(3.dp))
                    Text(message, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = ink, textAlign = TextAlign.Center)
                }
                val ordered = actions.sortedBy { if (it.cancel) 2 else if (it.preferred) 0 else 1 }
                ordered.forEach { a ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(line))
                    val interactions = remember { MutableInteractionSource() }
                    val pressed by interactions.collectIsPressedAsState()
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = IosPop.AlertButton)
                            .background(if (pressed) IosPop.pressed(dark) else Color.Transparent)
                            .clickable(interactions, null, role = Role.Button) { close { a.onClick() } }
                            .padding(horizontal = 10.dp, vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            a.label,
                            style = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = if (a.preferred) FontWeight.SemiBold else FontWeight.Normal, letterSpacing = (-0.2).sp),
                            color = ink,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
