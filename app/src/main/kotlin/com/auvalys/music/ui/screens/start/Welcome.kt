package com.auvalys.music.ui.screens.start

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.account.YtSession
import com.auvalys.music.feature.account.YouTubeMusicMark
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.feature.account.auvalys.AccountStore
import com.auvalys.music.feature.account.auvalys.AuvalysLogin
import com.auvalys.music.feature.account.auvalys.AuvalysSignInButton
import com.auvalys.music.feature.account.auvalys.CloudRestoreFlow
import com.auvalys.music.feature.account.auvalys.SatuAkun
import com.auvalys.music.feature.account.auvalys.SatuAkun.WelcomeStep
import com.auvalys.music.feature.account.auvalys.UsernameForm
import com.auvalys.music.feature.account.auvalys.rememberSignedIn
import com.auvalys.music.feature.account.auvalys.rememberUsernamePick
import com.auvalys.music.feature.live.LiveIcons
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.components.AuvalysMark
import com.auvalys.music.ui.components.AvatarWithBadge
import com.auvalys.music.ui.components.BackButton
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.drawAuvalysMark
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.common.YtScreens
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.launch

/*
 * First launch (FEATURES 2.2, SATU-AKUN.md 3.1): the welcome with Google first, then, after a sign-in, a short
 * onboarding of calm screens: the restore runs by itself (its own progress and result show above; nothing more is drawn
 * here), "Pilih username" when the account has none, "Hubungkan YouTube Music?" when it is not connected. Each step
 * slides in with a soft spring; Back goes one step back. Visual spec of the first screen: settings.md 7.1.
 */

/** The spring of the steps: soft, no bounce to speak of. */
private fun <T> stepSpring() = spring<T>(dampingRatio = 0.9f, stiffness = 340f)

/**
 * The welcome overlay. [onDone] marks it as done: "Lanjut tanpa akun", the end of the onboarding, and "Hubungkan"
 * (which then opens the YouTube Music sign-in).
 */
@Composable
internal fun Welcome(scope: ScreenScope, onDone: () -> Unit) {
    val c = Au.colors
    val graph = scope.graph
    val shown = remember { Animatable(0f) }
    val co = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf(WelcomeStep.INTRO) }
    // the plan is made once the restore after the sign-in ended (then the username is known)
    var planName by rememberSaveable { mutableStateOf(false) }
    var planYoutube by rememberSaveable { mutableStateOf(false) }
    var planned by rememberSaveable { mutableStateOf(false) }
    var forward by remember { mutableStateOf(true) }
    var settling by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val plan = remember(planName, planYoutube, planned) { if (!planned) emptyList() else buildList { if (planName) add(WelcomeStep.USERNAME); if (planYoutube) add(WelcomeStep.YOUTUBE) } }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(300)) }
    DisposableEffect(Unit) {
        AccountGate.welcomeShown()
        onDispose { AccountGate.welcomeGone(graph) }
    }
    fun close(then: () -> Unit) {
        if (closing) return
        closing = true
        co.launch {
            shown.animateTo(0f, tween(350))
            then()
        }
    }
    fun go(to: WelcomeStep?) {
        if (to == null) close(onDone) else {
            forward = to.ordinal > step.ordinal
            step = to
        }
    }
    fun next() = go(SatuAkun.next(plan, step))

    /** Signed in from the welcome: the restore may run first (its own dialogs show), then the plan's first step. */
    fun afterSignIn() {
        if (settling || planned) return
        settling = true
        co.launch {
            CloudRestoreFlow.awaitEnded()
            val me = SocialIdentity.current(graph.app)
            val p = SatuAkun.plan(hasUsername = me?.username != null, youtubeConnected = YtSession.current != null)
            planName = WelcomeStep.USERNAME in p
            planYoutube = WelcomeStep.YOUTUBE in p
            planned = true
            settling = false
            go(SatuAkun.next(p, WelcomeStep.INTRO))
        }
    }
    BackHandler(enabled = step != WelcomeStep.INTRO) { SatuAkun.back(plan, step)?.let { go(it) } }
    // signed in (by the welcome's button, or before the app was ended meanwhile): the onboarding goes on by itself
    val signedIn = rememberSignedIn() == true
    LaunchedEffect(signedIn) { if (signedIn && !planned) afterSignIn() }

    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(c.background).clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val dir = if (forward) 1 else -1
                (slideInHorizontally(stepSpring<IntOffset>()) { w -> dir * w / 3 } + fadeIn(tween(220, delayMillis = 60)))
                    .togetherWith(slideOutHorizontally(stepSpring<IntOffset>()) { w -> -dir * w / 4 } + fadeOut(tween(160)))
            },
            label = "welcomeStep",
            modifier = Modifier.fillMaxSize(),
        ) { s ->
            when (s) {
                WelcomeStep.INTRO ->
                    Intro(
                        signedIn = signedIn,
                        busy = settling || closing || (signedIn && !planned),
                        onContinue = { next() },
                        onSkip = { close(onDone) },
                        onYoutube = { close { onDone(); scope.open(Route.Feature(YtScreens.SIGN_IN)) } },
                    )
                WelcomeStep.USERNAME -> UsernameStep(scope, onBack = { SatuAkun.back(plan, s)?.let { go(it) } }, onNext = { next() })
                WelcomeStep.YOUTUBE ->
                    YoutubeStep(
                        onBack = { SatuAkun.back(plan, s)?.let { go(it) } },
                        onConnect = { close { onDone(); scope.open(Route.Feature(YtScreens.SIGN_IN)) } },
                        onLater = { next() },
                    )
            }
        }
    }
}

/** The page of a step: room for the status bar, the content scrolling, the buttons pinned at the bottom. */
@Composable
private fun StepPage(onBack: (() -> Unit)?, buttons: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Box(Modifier.fillMaxWidth().height(52.dp).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
            if (onBack != null) BackButton(onBack)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp), content = content)
        Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
            buttons()
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The 56 dp primary pill and the quiet secondary one of the welcome. */
@Composable
private fun PrimaryPill(text: String, enabled: Boolean = true, busy: Boolean = false, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val c = Au.colors
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().height(56.dp).pressScale(press).clip(RoundedCornerShape(50)).background(if (enabled) c.accent else c.accent.copy(alpha = 0.45f))
            .clickable(press, null, enabled = enabled && !busy, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            BrandLoader(size = 22.dp, accent = c.onAccent)
        } else {
            if (icon != null) {
                Icon(icon, null, tint = c.onAccent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = Au.type.body.copy(fontWeight = FontWeight.SemiBold), color = c.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The first screen (beta 40): the live mark building itself over 1.5 s and then moving gently (3.2 s loop), one
 * headline rising in under it ("Dengar sepuasnya."), and at the bottom the Google button (Google's own look with the
 * "G", 56 dp) and the quiet "Lewati". No feature list, no explaining line, no footnote (owner, 29 Nov 2026: too much
 * text read as made-up). Without Google sign-in in the build (or on the server) the main button is the YouTube Music
 * sign-in. Signed in already (the onboarding was left by Back): "Lanjut".
 */
@Composable
private fun Intro(signedIn: Boolean, busy: Boolean, onContinue: () -> Unit, onSkip: () -> Unit, onYoutube: () -> Unit) {
    val c = Au.colors
    val rise = remember { Animatable(0f) }
    val wave = rememberInfiniteTransition(label = "wave").animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "phase")
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(1500, easing = FastOutSlowInEasing)) }
    val unavailable by AuvalysLogin.unavailable.collectAsState()
    val google = AuvalysLogin.enabled && !unavailable
    // the headline rises in after the mark has drawn itself
    val words = remember { Animatable(0f) }
    LaunchedEffect(Unit) { words.animateTo(1f, tween(600, delayMillis = 700, easing = FastOutSlowInEasing)) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // the mark and one line, nothing else (owner, 29 Nov 2026: less text, nothing that reads made-up)
        Spacer(Modifier.weight(1f))
        val look = remember(c.dark) { AuvalysMark.forPage(c.dark) }
        val levels = remember { FloatArray(3) }
        androidx.compose.foundation.Canvas(Modifier.size(112.dp)) {
            // the arc draws in over the first 60 %, the bars rise over the last 70 %, then they move gently (80-100 %)
            val r = rise.value
            val grown = ((r - 0.3f) / 0.7f).coerceIn(0f, 1f)
            AuvalysMark.levels(wave.value, 0.8f, levels)
            for (i in 0..2) levels[i] = grown * (1f - grown + grown * levels[i])
            drawAuvalysMark(look, arc = (r / 0.6f).coerceIn(0f, 1f), bars = levels)
        }
        Spacer(Modifier.height(36.dp))
        Text(
            stringResource(R.string.start_welcome_headline),
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.Bold,
            color = c.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { alpha = words.value; translationY = (1f - words.value) * 24.dp.toPx() },
        )
        Spacer(Modifier.weight(1.3f))
        // the Google button stays (busy) from the sign-in until the onboarding's next step shows
        when {
            signedIn && !busy -> PrimaryPill(stringResource(R.string.account_auvalys_continue), onClick = onContinue)
            google || signedIn -> AuvalysSignInButton(height = 56.dp, from = AuvalysLogin.Origin.WELCOME, holdBusy = busy, onSignedIn = {})
            else -> PrimaryPill(stringResource(R.string.start_welcome_sign_in), icon = Icons.AutoMirrored.Rounded.Login, onClick = onYoutube)
        }
        if (!signedIn) {
            Spacer(Modifier.height(8.dp))
            QuietButton(stringResource(R.string.start_welcome_skip), onClick = onSkip)
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** The quiet text action under a main button ("Lewati"): no fill, the page's text colour, 52 dp to tap. */
@Composable
private fun QuietButton(text: String, onClick: () -> Unit) {
    val c = Au.colors
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxWidth().height(52.dp).pressScale(press).clip(RoundedCornerShape(50)).clickable(press, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Au.type.body.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1) }
}

/**
 * "Pilih username": the Google picture and "Masuk sebagai <e-mail>", the title, one line on where it is used, the form
 * shared with the sheets ([UsernameForm]: the e-mail's proposal, the check 400 ms after typing, the suggestions),
 * "Lanjut" (sets it; errors show under the field) and "Nanti".
 */
@Composable
private fun UsernameStep(scope: ScreenScope, onBack: () -> Unit, onNext: () -> Unit) {
    val c = Au.colors
    val ui = rememberCoroutineScope()
    val pick = rememberUsernamePick(scope.graph)
    val account by AccountStore.state.collectAsState()
    StepPage(
        onBack = onBack,
        buttons = {
            PrimaryPill(stringResource(R.string.account_auvalys_continue), enabled = pick.canSubmit, busy = pick.busy) { ui.launch { if (pick.submit()) onNext() } }
            Spacer(Modifier.height(8.dp))
            QuietButton(stringResource(R.string.start_welcome_skip)) { if (!pick.busy) onNext() }
        },
    ) {
        Spacer(Modifier.height(12.dp))
        account?.let { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarWithBadge(a.picture, a.name.ifBlank { null } ?: a.email) { m -> com.auvalys.music.feature.account.auvalys.AuvalysTile(20.dp, m) }
                Spacer(Modifier.width(12.dp))
                Text(
                    a.email?.let { stringResource(R.string.account_auvalys_signed_in_as, it) } ?: stringResource(R.string.account_auvalys_signed_in),
                    style = Ts.secondary,
                    color = c.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(28.dp))
        }
        Text(stringResource(R.string.account_username_pick), fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = c.text)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.account_username_line), style = Au.type.body.copy(fontWeight = FontWeight.Normal), color = c.muted)
        Spacer(Modifier.height(24.dp))
        UsernameForm(pick)
        Spacer(Modifier.height(16.dp))
    }
}

/** "Hubungkan YouTube Music?": the YouTube Music mark, one short pitch, "Hubungkan" (the sign-in screen) and "Nanti". */
@Composable
private fun YoutubeStep(onBack: () -> Unit, onConnect: () -> Unit, onLater: () -> Unit) {
    val c = Au.colors
    StepPage(
        onBack = onBack,
        buttons = {
            PrimaryPill(stringResource(R.string.start_yt_connect), onClick = onConnect)
            Spacer(Modifier.height(8.dp))
            QuietButton(stringResource(R.string.start_welcome_skip), onClick = onLater)
        },
    ) {
        Spacer(Modifier.height(48.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { YouTubeMusicMark(Modifier.size(72.dp)) }
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.start_yt_title), fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.start_yt_text), style = Au.type.body.copy(fontWeight = FontWeight.Normal), color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
