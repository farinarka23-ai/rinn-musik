package com.auvalys.music.feature.temu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.engine.temu.TemuMatch
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.profile.PublicProfileSheet
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.pressScale
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The iOS sheets of Titik Temu (the shared AuMenuSheet: 38 dp corners, grabber, drag down to close, the page behind
 * dims): the join confirm, the invite and the members, and the QR scanner. "Gabung dengan kode" is the centred pop-up
 * shared with Dengar Bersama (feature/live/LiveJoin.kt). Signing in is the shared "Masuk dulu" of Akun Auvalys
 * (SATU-AKUN.md 3.2).
 */

/** The sheet's title: Section 20/26 Bold ink, 20 dp sides. */
@Composable
private fun SheetTitle(text: String) {
    Text(text, style = Ts.section, color = Au.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp))
}

/** A short grey line under a title (the sharing line, counts). */
@Composable
private fun SheetNote(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Ts.secondary, color = Au.colors.muted, modifier = modifier.padding(horizontal = 20.dp))
}

/** The sheet's main button: the wide ink pill; while [busy] the brand loader replaces its text. */
@Composable
internal fun SheetButton(text: String, busy: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val on = enabled && !busy
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressScale(interactions)
            .clip(AuShape.Pill)
            .background(if (enabled) c.accent else c.accent.copy(alpha = 0.45f))
            .then(if (on) Modifier.clickable(interactionSource = interactions, indication = null, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) BrandLoader(size = 26.dp, accent = c.onAccent) else Text(text, style = Au.type.button, color = c.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The built-in QR scanner (the PC sync's) full screen; [onCode] refuses what is not a wanted code (scanning goes on). */
@Composable
internal fun ScanDialog(onCode: (String) -> Boolean, onCameraError: () -> Unit, onCancel: () -> Unit, prompt: String = stringResource(R.string.temu_scan_prompt)) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onCancel,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            com.auvalys.music.feature.sync.QrScanner(onResult = onCode, onCameraError = onCameraError, modifier = Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.Center).size(260.dp).border(2.dp, Color.White, RoundedCornerShape(16.dp)))
            Text(
                prompt,
                style = Au.type.body,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp, vertical = 64.dp),
            )
            androidx.compose.material3.IconButton(onClick = onCancel, modifier = Modifier.statusBarsPadding().padding(start = 4.dp, top = 4.dp).align(Alignment.TopStart)) {
                Icon(AuIcons.Close, stringResource(R.string.spec_close), tint = Color.White)
            }
        }
    }
}

/** "Gabung ke Titik Temu <inviter>?" with the sharing line; "Gabung" / "Batal". Nothing happens before "Gabung". */
@Composable
internal fun ConfirmSheet(invite: TemuInvite, busy: Boolean, onJoin: () -> Unit, onDismiss: () -> Unit) {
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            SheetTitle(stringResource(R.string.temu_join_title, invite.inviter.ifBlank { stringResource(R.string.temu_title) }))
            Spacer(Modifier.height(8.dp))
            SheetNote(androidx.compose.ui.res.pluralStringResource(R.plurals.temu_n_members, invite.members, invite.members))
            Spacer(Modifier.height(12.dp))
            SheetNote(stringResource(R.string.temu_shared_line))
            Spacer(Modifier.height(20.dp))
            if (invite.full) {
                Text(stringResource(R.string.temu_err_full), style = Ts.rowTitleSmall, color = Au.colors.error, modifier = Modifier.padding(horizontal = 20.dp))
                Spacer(Modifier.height(16.dp))
            }
            SheetButton(stringResource(R.string.temu_join), busy = busy, enabled = !invite.full, modifier = Modifier.padding(horizontal = 20.dp), onClick = onJoin)
            Spacer(Modifier.height(10.dp))
            GlassPillButton(stringResource(R.string.look_cancel), Modifier.fillMaxWidth().padding(horizontal = 20.dp), height = 52.dp, onClick = onDismiss)
        }
    }
}

/** "Undang teman": the code in big letters, a QR of the link, "Bagikan tautan" and "Salin kode". */
@Composable
internal fun InviteSheet(info: TemuInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Au.colors
    val link = TemuCodes.link(info.code)
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.temu_invite_title), style = Ts.section, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.temu_invite_count, info.members.size, MAX_MEMBERS), style = Ts.secondary, color = c.muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Text(
                TemuCodes.pretty(info.code),
                style = Au.type.hero.copy(fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = 2.sp, fontFeatureSettings = "tnum"),
                color = c.text,
                maxLines = 1,
            )
            Spacer(Modifier.height(18.dp))
            QrImage(link, Modifier.size(208.dp))
            Spacer(Modifier.height(22.dp))
            SheetButton(stringResource(R.string.temu_invite_share), modifier = Modifier.padding(horizontal = 20.dp)) { shareLink(context, link) }
            Spacer(Modifier.height(10.dp))
            GlassPillButton(stringResource(R.string.temu_invite_copy), Modifier.fillMaxWidth().padding(horizontal = 20.dp), icon = AuIcons.Copy, height = 52.dp) {
                copyCode(context, info.code)
            }
        }
    }
}

/** A Titik Temu holds 10 members at most (the server's limit). */
internal const val MAX_MEMBERS = 10

private fun shareLink(context: Context, link: String) {
    val text = context.getString(R.string.temu_invite_text, link)
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, null).apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }
}

private fun copyCode(context: Context, code: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    runCatching { cm.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.temu_title), code)) }
    // Android 13 and newer show their own copy confirmation
    if (android.os.Build.VERSION.SDK_INT < 33) Toasts.show(context.getString(R.string.temu_invite_copied))
}

/** A QR of [text], black on a white tile (camera apps read only dark on light), made off the main thread. */
@Composable
internal fun QrImage(text: String, modifier: Modifier) {
    val matrix by produceState<BitMatrix?>(null, text) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
            }.getOrNull()
        }
    }
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Color.White).padding(16.dp)) {
        val m = matrix ?: return@Box
        Canvas(Modifier.fillMaxSize()) {
            val cell = size.minDimension / m.width
            for (y in 0 until m.height) {
                var x = 0
                while (x < m.width) {
                    if (!m.get(x, y)) {
                        x++
                        continue
                    }
                    var end = x
                    while (end < m.width && m.get(end, y)) end++
                    drawRect(Color.Black, topLeft = Offset(x * cell, y * cell), size = Size((end - x) * cell + 0.5f, cell + 0.5f))
                    x = end
                }
            }
        }
    }
}

/**
 * "Anggota": every member with the photo (or letter) and the match to the user ("belum ada data" for a member whose
 * taste has not arrived). A tap on a member, the user too, opens the public profile over the sheet.
 */
@Composable
internal fun MembersSheet(graph: AppGraph, full: TemuFull, meId: String?, onDismiss: () -> Unit) {
    val c = Au.colors
    val colors = remember(full.info) { TemuLook.colors(full.info) }
    val mine = meId?.let { full.tastes[it] }
    val pairs by produceState<Map<String, Int>>(emptyMap(), full) {
        value = withContext(Dispatchers.Default) {
            if (mine == null) emptyMap() else full.info.members.mapNotNull { m -> if (m.id == meId) null else full.tastes[m.id]?.let { t -> runCatching { m.id to TemuMatch.score(mine, t) }.getOrNull() } }.toMap()
        }
    }
    var profileFor by remember { mutableStateOf<String?>(null) }
    // the profile can open another page ("Ubah profil"): this sheet closes with the page it was opened on
    val nav = LocalNavigator.current
    val page = remember { nav?.current }
    val left = nav != null && nav.current !== page
    LaunchedEffect(left) { if (left) onDismiss() }
    val openLabel = stringResource(R.string.live_chat_open_profile)
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp)) {
            SheetTitle(stringResource(R.string.temu_members_title))
            Spacer(Modifier.height(8.dp))
            for (m in full.info.ordered) {
                key(m.id) {
                    val you = m.id == meId
                    val line =
                        when {
                            full.tastes[m.id] == null -> stringResource(R.string.temu_no_data)
                            you -> null
                            pairs[m.id] != null -> stringResource(R.string.temu_pair_match, pairs[m.id]!!)
                            else -> null
                        }
                    val interactions = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .popPress(interactions)
                            .clickable(interactions, null, role = Role.Button, onClickLabel = openLabel) { profileFor = m.id }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MemberDisc(m.name, colors[m.id] ?: TemuLook.colorAt(0), 40.dp, avatar = m.avatar)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (you) stringResource(R.string.temu_member_you, m.name) else m.name, style = Ts.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (line != null) Text(line, style = Ts.secondary.copy(fontWeight = FontWeight.Medium), color = c.muted, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    profileFor?.let { id -> PublicProfileSheet(graph, id, onDismiss = { profileFor = null }) }
}
