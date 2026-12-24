package com.auvalys.music.feature.live

import com.auvalys.music.graph
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.temu.MemberDisc
import com.auvalys.music.feature.temu.QrImage
import com.auvalys.music.feature.temu.SheetButton
import com.auvalys.music.feature.temu.TemuCodes
import com.auvalys.music.feature.temu.TemuLook
import com.auvalys.music.ui.components.AuSwitch
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.AuTextField
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuSheet

/*
 * The iOS sheets of Dengar Bersama (the shared AuMenuSheet): the chat rules, creating a room, the invite and the
 * members (host). Joining by code, the song search and the room's queue have their own files (LiveJoin.kt,
 * LiveSearch.kt, LiveQueue.kt). The username sheet is the shared one of Akun Auvalys
 * (feature/account/auvalys/UsernamePicker.kt).
 */

@Composable
private fun Title(text: String) {
    Text(text, style = Ts.section, color = Au.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp))
}

@Composable
private fun Note(text: String, color: androidx.compose.ui.graphics.Color = Au.colors.muted) {
    Text(text, style = Ts.secondary, color = color, modifier = Modifier.padding(horizontal = 20.dp))
}

/** The chat rules (once before the first message, and from the menu); [agree] adds "Saya setuju". */
@Composable
internal fun RulesSheet(agree: Boolean, onAgree: () -> Unit, onDismiss: () -> Unit) {
    val c = Au.colors
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            Title(stringResource(R.string.live_rules_title))
            Spacer(Modifier.height(12.dp))
            for (r in listOf(R.string.live_rules_1, R.string.live_rules_2, R.string.live_rules_3, R.string.live_rules_4, R.string.live_rules_5)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Text("•", style = Ts.body, color = c.text, modifier = Modifier.width(18.dp))
                    Text(stringResource(r), style = Ts.body, color = c.text, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(10.dp))
            Note(stringResource(R.string.live_rules_note))
            Spacer(Modifier.height(20.dp))
            if (agree) {
                SheetButton(stringResource(R.string.live_rules_agree), modifier = Modifier.padding(horizontal = 20.dp), onClick = onAgree)
            } else {
                GlassPillButton(stringResource(R.string.look_ok), Modifier.fillMaxWidth().padding(horizontal = 20.dp), height = 52.dp, onClick = onDismiss)
            }
        }
    }
}

/** A switch row inside a sheet. */
@Composable
private fun SwitchLine(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Ts.rowTitle, color = Au.colors.text, modifier = Modifier.weight(1f))
        AuSwitch(checked, onChange)
    }
}

/** "Buat ruang": the name and the three choices; the current song and queue become the room's. */
@Composable
internal fun CreateRoomSheet(defaultName: String, busy: Boolean, onCreate: (name: String, listed: Boolean, controlAll: Boolean, suggest: Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by remember(defaultName) { mutableStateOf(defaultName.take(40)) }
    var listed by remember { mutableStateOf(false) }
    var controlAll by remember { mutableStateOf(false) }
    var suggest by remember { mutableStateOf(true) }
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            Title(stringResource(R.string.live_create_title))
            Spacer(Modifier.height(14.dp))
            Box(Modifier.padding(horizontal = 20.dp)) {
                AuTextField(name, { if (it.length <= 40) name = it }, label = stringResource(R.string.live_room_name), keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done))
            }
            Spacer(Modifier.height(8.dp))
            SwitchLine(stringResource(R.string.live_room_public), listed) { listed = it }
            SwitchLine(stringResource(R.string.live_room_control_all), controlAll) { controlAll = it }
            SwitchLine(stringResource(R.string.live_room_suggest), suggest) { suggest = it }
            Spacer(Modifier.height(16.dp))
            SheetButton(stringResource(R.string.live_create_button), busy = busy, enabled = name.isNotBlank(), modifier = Modifier.padding(horizontal = 20.dp)) {
                onCreate(name.trim(), listed, controlAll, suggest)
            }
        }
    }
}

/** "Undang": the code in big letters, a QR of the link, "Bagikan tautan" and "Salin kode". */
@Composable
internal fun RoomInviteSheet(room: LiveRoomInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val link = RoomCodes.link(room.code)
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.live_invite_title), style = Ts.section, color = Au.colors.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            Spacer(Modifier.height(18.dp))
            Text(TemuCodes.pretty(room.code), style = Au.type.hero.copy(fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = 2.sp, fontFeatureSettings = "tnum"), color = Au.colors.text, maxLines = 1)
            Spacer(Modifier.height(18.dp))
            QrImage(link, Modifier.size(208.dp))
            Spacer(Modifier.height(22.dp))
            SheetButton(stringResource(R.string.temu_invite_share), modifier = Modifier.padding(horizontal = 20.dp)) { shareText(context, context.getString(R.string.live_invite_text, link)) }
            Spacer(Modifier.height(10.dp))
            GlassPillButton(stringResource(R.string.temu_invite_copy), Modifier.fillMaxWidth().padding(horizontal = 20.dp), icon = AuIcons.Copy, height = 52.dp) {
                copy(context, room.code)
                if (android.os.Build.VERSION.SDK_INT < 33) Toasts.show(context.getString(R.string.temu_invite_copied))
            }
            Spacer(Modifier.height(10.dp))
            // the room as an invite card in Obrolan umum (DENGAR-BERSAMA-2.md 1.10)
            GlassPillButton(stringResource(R.string.live_chat_invite_to_global), Modifier.fillMaxWidth().padding(horizontal = 20.dp), icon = LiveIcons.Listen, height = 52.dp) {
                LiveChat.sendRoomInvite(context.graph)
                onDismiss()
            }
        }
    }
}

internal fun shareText(context: Context, text: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, null).apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }
}

internal fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    runCatching { cm.setPrimaryClip(ClipData.newPlainText("Auvalys", text)) }
}

/** "Keluarkan anggota" (host): every member but the host, each with "Keluarkan". */
@Composable
internal fun KickSheet(room: LiveRoomInfo, onKick: (LiveMember) -> Unit, onDismiss: () -> Unit) {
    val members = room.ordered
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp)) {
            Title(stringResource(R.string.live_host_menu_kick))
            Spacer(Modifier.height(8.dp))
            members.forEachIndexed { i, m ->
                if (m.id == room.host) return@forEachIndexed
                Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    val name = m.name.ifBlank { m.username.orEmpty() }
                    if (m.avatar != null) UserAvatar(name, m.avatar, 40.dp) else MemberDisc(name, TemuLook.colorAt(i), 40.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name.ifBlank { "@" + m.username.orEmpty() }, style = Ts.rowTitle, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        m.username?.let { Text("@$it", style = Ts.secondary, color = Au.colors.muted, maxLines = 1) }
                    }
                    GlassPillButton(stringResource(R.string.live_kick), height = 36.dp) { onKick(m) }
                }
            }
        }
    }
}

/** A failed call's short message. */
internal fun liveSay(context: Context, r: LiveResult) {
    if (r is LiveResult.Failed) Toasts.show(context.getString(LiveMessages.of(r.code)))
}

internal fun socialSay(context: Context, e: SocialException) = Toasts.show(context.getString(SocialErrors.message(e.problem)))
