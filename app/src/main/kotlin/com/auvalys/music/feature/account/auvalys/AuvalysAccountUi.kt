package com.auvalys.music.feature.account.auvalys

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.border
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.auvalys.music.ui.components.AuvalysMark
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.drawAuvalysMark
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.backup.MigrateStep
import com.auvalys.music.feature.playlists.ProgressDialog
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.you.Days
import com.auvalys.music.ui.components.AuSheet
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.ChevronTrailing
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuDialog
import com.auvalys.music.ui.theme.DialogButton
import com.auvalys.music.ui.theme.IosPop
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.hairlineDp
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

/*
 * The screens of Akun Auvalys (AKUN-AUVALYS.md section 3, SATU-AKUN.md 3.3, FEATURES 42): the block in Pengaturan > Akun
 * dan sinkron (the profile with the name, the username and the e-mail, "Ubah nama", "Ubah username", the backups), the
 * restore offer and its progress, and the "Masuk dengan Google" button the welcome and the gate reuse
 * ([AuvalysSignInButton]). iOS look through the shared parts (settings rows, iOS alerts, the iOS sheet).
 */

private tailrec fun Context.activity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }

/** The signed-in account, or null (an account whose identity is gone counts as signed out). */
@Composable
internal fun signedInAccount(): AccountState? {
    val account by AccountStore.state.collectAsState()
    val user by SocialIdentity.state.collectAsState()
    return account?.takeIf { user?.id == it.userId }
}

/**
 * The "Akun Auvalys" group (DENGAR-BERSAMA-2.md 1.8): signed out "Masuk dengan Google" with one line on what it gives;
 * signed in only the profile row (the photo, the name and "@username" or "Belum ada username"; a tap opens "Profil",
 * [AuvalysProfilePage]), "Cadangkan sekarang" (with the last backup) and "Pulihkan dari akun". Nothing while the build
 * has no Google client id and nobody is signed in.
 */
@Composable
internal fun AuvalysAccountBlock(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val account = signedInAccount()
    val me by SocialIdentity.state.collectAsState()
    val login by AuvalysLogin.state.collectAsState()
    val running by CloudBackup.running.collectAsState()
    val unavailable by AuvalysLogin.unavailable.collectAsState()
    if (account == null && !AuvalysLogin.enabled) return
    // the name, the username and the photo as the server has them now (another phone may have changed them)
    LaunchedEffect(account?.userId) { if (account != null) runCatching { SocialAccount.refreshMe(graph) } }
    SettingsSection(stringResource(R.string.account_auvalys_title)) {
        if (account == null) {
            AuvalysSignInCell(login, unavailable)
        } else {
            val name = me?.name?.ifBlank { null } ?: account.name.ifBlank { null }
            AuvalysProfileCell(account, name, me?.username, me?.avatar) { scope.open(Route.Settings(AuvalysAccountFeature.PROFILE_PAGE)) }
            ActionRow(R.string.account_auvalys_backup_now, subtitle = lastBackupLine(account, running), icon = AuIcons.CloudUpload, enabled = !running, trailing = if (running) ({ BrandLoader(size = 20.dp) }) else null) {
                graph.scope.launch(Dispatchers.Main) {
                    // b62: a failed backup drew a check mark, so it read like it had worked
                    val outcome = CloudBackup.backup(graph, manual = true)
                    Toasts.show(AccountMessages.backup(context, outcome), failure = outcome != CloudBackup.Outcome.Uploaded && outcome != CloudBackup.Outcome.Unchanged)
                }
            }
            ActionRow(R.string.account_auvalys_restore, icon = AuIcons.Restore) { CloudRestoreFlow.fromMenu(graph) }
        }
    }
}

/** The settings page "Akun Auvalys" (what the settings search opens): the same group. */
@Composable
internal fun AuvalysAccountPage(scope: ScreenScope) {
    // no screenshot, screen recording or recents picture while this page is on show (security audit SEC-15)
    com.auvalys.music.ui.components.SecureScreen()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = scope.bottomPadding.calculateBottomPadding() + 16.dp)) {
        AuvalysAccountBlock(scope)
    }
}

private val AppIconTile = Color(0xFF111214)

/** The Auvalys tile of the account: the app icon's look, the white mark on a near-black rounded square. */
@Composable
internal fun AuvalysTile(size: Dp, modifier: Modifier = Modifier) {
    val look = remember { AuvalysMark.forPage(true) }
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(AppIconTile), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 0.66f)) { drawAuvalysMark(look) }
    }
}

/** The sign-in sheet's bar in the app's page colour and theme. */
@Composable
internal fun rememberTabLook(): AuvalysLogin.TabLook {
    val c = Au.colors
    val bar = c.background.toArgb()
    return remember(bar, c.dark) { AuvalysLogin.TabLook(bar, c.dark) }
}

/** While a sign-in button is on screen the browser is connected ahead ([LoginTab]). */
@Composable
private fun HoldLoginTab() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        LoginTab.hold(context)
        onDispose { LoginTab.release() }
    }
}

/** The account tiles' wash at the top of a cell, in the app's accent. */
@Composable
private fun Modifier.accountWash(): Modifier {
    val c = Au.colors
    return background(Brush.verticalGradient(listOf(c.accent.copy(alpha = if (c.dark) 0.10f else 0.07f), Color.Transparent)))
}

/**
 * Signed out (FEATURES 42.2), in the account tiles' language: the Auvalys tile, "Cadangan otomatis" with what it gives,
 * and a full-width ink button "Masuk dengan Google". While the browser is open the button turns quiet with the brand
 * loader and "Menunggu Google…" (after the answer "Masuk…"); nothing fades out. The colours change smoothly.
 */
@Composable
private fun AuvalysSignInCell(login: AuvalysLogin.State, unavailable: Boolean) {
    val c = Au.colors
    val context = LocalContext.current
    val look = rememberTabLook()
    HoldLoginTab()
    val busy = login is AuvalysLogin.State.Waiting || login is AuvalysLogin.State.Working
    Column(Modifier.fillMaxWidth().accountWash().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AuvalysTile(44.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.account_auvalys_card_title), style = Ts.rowTitle, color = c.text)
                Spacer(Modifier.height(2.dp))
                Text(stringResource(if (unavailable) R.string.account_auvalys_unavailable else R.string.account_auvalys_pitch), style = Ts.caption, color = c.muted)
            }
        }
        Spacer(Modifier.height(14.dp))
        val label =
            when {
                login is AuvalysLogin.State.Working -> R.string.account_auvalys_signing_in
                busy -> R.string.account_auvalys_waiting
                else -> R.string.account_auvalys_sign_in
            }
        GoogleButtonFace(Modifier, 46.dp, RoundedCornerShape(12.dp), stringResource(label), busy = busy, enabled = !unavailable) {
            context.activity()?.let { AuvalysLogin.start(it, look) }
        }
    }
}

/**
 * Signed in: the account at the top of the card, like a connected account tile: the profile photo (or the first
 * letter) with the Auvalys tile as its badge, the name and "@username" (or "Belum ada username"), the chevron; a tap
 * opens "Profil".
 */
@Composable
private fun AuvalysProfileCell(account: AccountState, name: String?, username: String?, avatar: String?, onClick: () -> Unit) {
    val c = Au.colors
    val title = name ?: account.email ?: stringResource(R.string.account_auvalys_google)
    val interactions = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .accountWash()
            .popPress(interactions)
            .clickable(interactions, null, role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp)) {
            UserAvatar(title, avatar, 48.dp, seed = account.userId)
            Box(
                Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(24.dp).clip(CircleShape).background(c.surface),
                contentAlignment = Alignment.Center,
            ) { AuvalysTile(20.dp) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            if (username != null) {
                Text("@" + username, style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(stringResource(R.string.account_auvalys_no_username), style = Ts.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        ChevronTrailing()
    }
}

/** "28 Des 2026". */
@Composable
private fun dayOf(at: Long): String = SimpleDateFormat("d MMM yyyy", LocalConfiguration.current.locales[0]).format(Date(at))

@Composable
private fun lastBackupLine(a: AccountState, running: Boolean): String =
    when {
        running -> stringResource(R.string.account_auvalys_backing_up)
        a.lastBackupAt > 0 -> stringResource(R.string.account_auvalys_last_backup, whenText(a.lastBackupAt))
        else -> stringResource(R.string.account_auvalys_never)
    }

/** "baru saja", "hari ini, 14.03", "29 Nov, 14.03", "29 Nov 2025, 14.03". */
@Composable
private fun whenText(at: Long): String {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val now = System.currentTimeMillis()
    if (now - at in 0..60_000) return stringResource(R.string.account_auvalys_just_now)
    val time = android.text.format.DateFormat.getTimeFormat(context).format(Date(at))
    if (Days.dayOf(now) == Days.dayOf(at)) return stringResource(R.string.account_auvalys_today, time)
    val sameYear = SimpleDateFormat("yyyy", locale).format(Date(now)) == SimpleDateFormat("yyyy", locale).format(Date(at))
    val date = SimpleDateFormat(if (sameYear) "d MMM" else "d MMM yyyy", locale).format(Date(at))
    return stringResource(R.string.account_auvalys_date_time, date, time)
}

/**
 * "Masuk dengan Google" of the welcome and the gate "Masuk dulu" (SATU-AKUN.md 3.1, 3.2): the wide ink pill
 * ([height]); while the browser is open it shows the brand loader with "Menunggu Google…", after the answer "Masuk…"
 * (also while [holdBusy]: the welcome waits for the restore). [onSignedIn] runs once the sign-in this button started
 * ([from]) is done. A build without a Google client id, or a server without Google set up, shows it disabled with
 * "Masuk dengan Google belum tersedia".
 */
@Composable
internal fun AuvalysSignInButton(
    modifier: Modifier = Modifier,
    height: Dp = 52.dp,
    from: AuvalysLogin.Origin = AuvalysLogin.Origin.OTHER,
    holdBusy: Boolean = false,
    onSignedIn: () -> Unit,
) {
    val c = Au.colors
    val unavailable by AuvalysLogin.unavailable.collectAsState()
    val usable = AuvalysLogin.enabled && !unavailable
    val context = LocalContext.current
    val look = rememberTabLook()
    if (usable) HoldLoginTab()
    val login by AuvalysLogin.state.collectAsState()
    var mine by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(login) {
        if (!mine) return@LaunchedEffect
        if (login is AuvalysLogin.State.Done) {
            mine = false
            onSignedIn()
        } else if (login == AuvalysLogin.State.Idle) {
            mine = false
        }
    }
    val waiting = mine && login is AuvalysLogin.State.Waiting
    val working = (mine && login is AuvalysLogin.State.Working) || holdBusy
    val label =
        when {
            !usable -> R.string.account_auvalys_unavailable
            working -> R.string.account_auvalys_signing_in
            waiting -> R.string.account_auvalys_waiting
            else -> R.string.account_auvalys_sign_in
        }
    GoogleButtonFace(modifier, height, AuShape.Pill, stringResource(label), busy = waiting || working, enabled = usable) {
        val a = context.activity() ?: return@GoogleButtonFace
        mine = true
        AuvalysLogin.start(a, look, from)
    }
}

private val GoogleFill = Color.White
private val GoogleText = Color(0xFF1F1F1F)
private val GoogleStroke = Color(0xFF747775)

/**
 * Google's own sign-in button look (Sign in with Google branding guidelines): a white fill, the standard colour "G"
 * (never recoloured or redrawn), dark text, a thin grey outline on light pages. Every "Masuk dengan Google" uses it.
 * While busy the "G" gives way to the brand loader in the button's text colour.
 */
@Composable
private fun GoogleButtonFace(
    modifier: Modifier,
    height: Dp,
    shape: androidx.compose.ui.graphics.Shape,
    label: String,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val dark = Au.colors.dark
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .pressScale(interactions)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .clip(shape)
            .background(GoogleFill)
            .then(if (dark) Modifier else Modifier.border(1.dp, GoogleStroke, shape))
            .clickable(interactions, null, enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) InkLoader(GoogleText, 20.dp)
        else androidx.compose.foundation.Image(painterResource(R.drawable.ic_google_g), null, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = Au.type.button, color = GoogleText, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The brand loader drawn in one fixed colour (the shared one draws its arc in the page's text colour). */
@Composable
private fun InkLoader(color: Color, size: Dp) {
    val phase =
        androidx.compose.animation.core.rememberInfiniteTransition(label = "inkLoader")
            .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(1300, easing = androidx.compose.animation.core.LinearEasing)), label = "bars")
    val levels = remember { FloatArray(3) }
    val look = remember(color) { AuvalysMark.Look(color, color) }
    Canvas(Modifier.size(size)) { drawAuvalysMark(look, bars = AuvalysMark.levels(phase.value, 0.55f, levels)) }
}

// ---- the restore offer, its progress and its result

/** Draws the restore steps over the app; StartHost puts it once above every screen. */
@Composable
internal fun AuvalysAccountHost(graph: AppGraph) {
    val context = LocalContext.current
    when (val s = CloudRestoreFlow.step) {
        CloudRestoreFlow.Step.Idle -> {}
        CloudRestoreFlow.Step.Checking -> ProgressDialog(stringResource(R.string.account_auvalys_checking), null, null, onCancel = { CloudRestoreFlow.cancel() })
        is CloudRestoreFlow.Step.Offer -> RestoreSheet(s, onRestore = { settings -> CloudRestoreFlow.accept(graph, settings) }, onLater = { CloudRestoreFlow.later(graph) })
        is CloudRestoreFlow.Step.Running ->
            ProgressDialog(stringResource(R.string.account_auvalys_restoring), stringResource(stepLabel(s.step)), s.progress, onCancel = { CloudRestoreFlow.cancel() })
        is CloudRestoreFlow.Step.Done ->
            AuDialog(
                title = stringResource(R.string.migrate_done_title),
                message = restoreText(context, s.result),
                buttons = listOf(DialogButton(stringResource(R.string.look_ok), main = true) {}),
                onDismiss = { CloudRestoreFlow.close() },
            )
    }
}

/**
 * "Pulihkan data dari akun?": when the backup was made, what it holds (one grouped list), the settings switch when the
 * phone is not empty, "Pulihkan" and "Nanti". Closing it counts as "Nanti".
 */
@Composable
private fun RestoreSheet(s: CloudRestoreFlow.Step.Offer, onRestore: (Boolean) -> Unit, onLater: () -> Unit) {
    val c = Au.colors
    var settings by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(false) }
    val rows = countRows(s.head.counts)
    AuSheet(onDismiss = { if (!chosen) onLater() }) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            Text(stringResource(R.string.account_auvalys_restore_title), style = Au.type.title, color = c.text, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.account_auvalys_backup_of, whenText(s.info.at)), style = Au.type.small, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(16.dp))
            if (rows.isNotEmpty()) {
                Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.sheetGroup)) {
                    val line = IosPop.hairline(c.dark)
                    val px = hairlineDp()
                    rows.forEachIndexed { i, (icon, label) ->
                        if (i > 0) Box(Modifier.padding(start = 52.dp).fillMaxWidth().height(px).background(line))
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, tint = c.text, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(16.dp))
                            Text(label, style = Au.type.body, color = c.text)
                        }
                    }
                }
            }
            if (!s.fresh) {
                Spacer(Modifier.height(12.dp))
                val interactions = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.sheetGroup)
                        .popPress(interactions)
                        .clickable(interactions, null, role = Role.Switch) { settings = !settings }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.account_auvalys_restore_settings), style = Au.type.body, color = c.text, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    AuSwitch(settings, { settings = it })
                }
            }
            Text(stringResource(R.string.account_auvalys_restore_keeps), style = Au.type.small, color = c.muted, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp))
            Spacer(Modifier.height(20.dp))
            WideButton(stringResource(R.string.account_auvalys_restore_start)) {
                chosen = true
                onRestore(settings)
            }
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.fillMaxWidth().height(48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                    chosen = true
                    onLater()
                },
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.account_auvalys_later), style = Au.type.button.copy(fontSize = 17.sp), color = c.text) }
        }
    }
}

@Composable
private fun WideButton(text: String, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(50.dp)
            .pressScale(interactions)
            .clip(RoundedCornerShape(14.dp))
            .background(c.accent)
            .clickable(interactions, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Au.type.button.copy(fontSize = 17.sp), color = c.onAccent) }
}

@Composable
private fun countRows(n: CloudCounts): List<Pair<ImageVector, String>> =
    buildList {
        if (n.playlists > 0) add(AuIcons.QueueMusic to pluralStringResource(R.plurals.migrate_n_playlists, n.playlists, n.playlists))
        if (n.liked > 0) add(AuIcons.Heart to pluralStringResource(R.plurals.migrate_n_liked, n.liked, n.liked))
        if (n.library > 0) add(AuIcons.Library to pluralStringResource(R.plurals.migrate_n_library, n.library, n.library))
        if (n.plays > 0) add(AuIcons.History to pluralStringResource(R.plurals.migrate_n_history, n.plays, n.plays))
        if (n.albums > 0) add(AuIcons.Album to pluralStringResource(R.plurals.migrate_r_albums, n.albums, n.albums))
        if (n.artists > 0) add(AuIcons.Artist to pluralStringResource(R.plurals.migrate_r_artists, n.artists, n.artists))
        if (n.podcasts > 0) add(AuIcons.Mic to pluralStringResource(R.plurals.migrate_r_podcasts, n.podcasts, n.podcasts))
    }

private fun stepLabel(step: MigrateStep): Int =
    when (step) {
        MigrateStep.PREPARING -> R.string.migrate_step_preparing
        MigrateStep.SONGS, MigrateStep.SAVED -> R.string.migrate_step_songs
        MigrateStep.PLAYLISTS -> R.string.migrate_step_playlists
        MigrateStep.HISTORY -> R.string.migrate_step_history
        MigrateStep.LYRICS, MigrateStep.SEARCHES, MigrateStep.RECOGNIZED -> R.string.migrate_step_lyrics
    }

/** "23 playlist, 512 lagu disukai dan 1200 riwayat putar dipulihkan." */
internal fun restoreText(context: Context, r: CloudRestoreResult): String {
    val res = context.resources
    fun n(id: Int, count: Int) = res.getQuantityString(id, count, count)
    val parts =
        buildList {
            if (r.playlists > 0) add(n(R.plurals.migrate_n_playlists, r.playlists))
            if (r.liked > 0) add(n(R.plurals.migrate_n_liked, r.liked))
            if (r.library > 0) add(n(R.plurals.migrate_n_library, r.library))
            if (r.plays > 0) add(n(R.plurals.migrate_n_history, r.plays))
            if (r.albums > 0) add(n(R.plurals.migrate_r_albums, r.albums))
            if (r.artists > 0) add(n(R.plurals.migrate_r_artists, r.artists))
            if (r.podcasts > 0) add(n(R.plurals.migrate_r_podcasts, r.podcasts))
            if (r.lyrics > 0) add(n(R.plurals.migrate_n_lyrics, r.lyrics))
            if (r.settings > 0) add(n(R.plurals.account_auvalys_n_settings, r.settings))
        }
    if (parts.isEmpty()) return context.getString(R.string.account_auvalys_restore_nothing)
    val list = if (parts.size == 1) parts[0] else context.getString(R.string.migrate_list_and, parts.dropLast(1).joinToString(", "), parts.last())
    return context.getString(R.string.account_auvalys_restore_done, list)
}
