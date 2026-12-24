package com.auvalys.music.feature.account.auvalys

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.playlists.ProgressDialog
import com.auvalys.music.feature.profile.GroupSwitchRow
import com.auvalys.music.feature.profile.GroupTextRow
import com.auvalys.music.feature.profile.InsetGroup
import com.auvalys.music.feature.profile.ProfileApi
import com.auvalys.music.feature.profile.ProfileLook
import com.auvalys.music.feature.profile.ProfilePhoto
import com.auvalys.music.feature.profile.ProfilePrefs
import com.auvalys.music.feature.profile.ProfileStats
import com.auvalys.music.feature.profile.PublicProfileSheet
import com.auvalys.music.feature.profile.QuietPill
import com.auvalys.music.feature.profile.UserAvatar
import com.auvalys.music.feature.profile.photoEdge
import com.auvalys.music.feature.profile.profileFigureLabelStyle
import com.auvalys.music.feature.profile.profileHandleStyle
import com.auvalys.music.feature.profile.profileNameStyle
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.settings.SettingsHeaderFirst
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.SheetAction
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val PhotoSize = 112.dp

/**
 * "Profil" (DENGAR-BERSAMA-2.md 1.8, 3.1; FEATURES 42.2), opened from the profile row of the Akun Auvalys block, in the
 * look of the public profile ([com.auvalys.music.feature.profile.ProfileLook]): at the top, centred, the photo (a tap
 * opens the iOS action sheet "Pilih foto" / "Hapus foto" / "Batal"), the name, "@username" and the e-mail, and the
 * quiet "Ubah foto" capsule; then inset groups: "Ubah nama" and "Ubah username"; the switch "Tampilkan statistik di
 * profil" (on by default) with "Lihat profil publik" (the public profile sheet of this account, as others see it);
 * and on their own at the bottom the red rows "Keluar" and "Hapus akun" (the same iOS confirms as before). The photo,
 * the switch and the preview stay hidden while the server is known to have no profiles (an older server). Signed out
 * here (or the account deleted) the page goes back; opened while signed out (the settings search) it shows the sign-in.
 */
@Composable
internal fun AuvalysProfilePage(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val account = signedInAccount()
    val me by SocialIdentity.state.collectAsState()
    val profiles by SocialAccount.profiles.collectAsState()
    val busy by ProfilePhoto.busy.collectAsState()
    var wasSignedIn by rememberSaveable { mutableStateOf(account != null) }
    LaunchedEffect(account == null) {
        if (account != null) wasSignedIn = true else if (wasSignedIn) scope.back()
    }
    if (account == null) {
        AuvalysAccountPage(scope)
        return
    }
    var renaming by remember { mutableStateOf(false) }
    var changingUsername by remember { mutableStateOf(false) }
    var confirmOut by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var photoMenu by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val share by graph.prefs.state(ProfilePrefs.ShareStats)
    val pick = ProfilePhoto.rememberPicker(graph)
    // the name, the username and the photo as the server has them now
    LaunchedEffect(account.userId) { runCatching { SocialAccount.refreshMe(graph) } }
    val name = me?.name?.ifBlank { null } ?: account.name.ifBlank { null } ?: account.email ?: stringResource(R.string.account_auvalys_google)
    val canPhoto = profiles != false
    val group = Au.colors.surface
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp)) {
        SettingsHeaderFirst()
        ProfileHeader(
            name = name,
            username = me?.username,
            email = account.email?.takeIf { it != name },
            avatar = me?.avatar,
            seed = account.userId,
            busy = busy,
            canPhoto = canPhoto,
            onPhoto = { photoMenu = true },
        )
        Spacer(Modifier.height(ProfileLook.GroupGap))
        InsetGroup(group) {
            GroupTextRow(stringResource(R.string.account_auvalys_rename), onClick = { renaming = true })
            // the 30-day rule shows only when the user tries to save a new name (owner, 29 Nov 2026), not here
            GroupTextRow(stringResource(if (me?.username == null) R.string.account_username_pick else R.string.account_username_change), onClick = { changingUsername = true })
        }
        if (canPhoto) {
            Spacer(Modifier.height(ProfileLook.GroupGap))
            InsetGroup(group) {
                GroupSwitchRow(stringResource(R.string.profile_share_stats), share) { on ->
                    graph.prefs.put(ProfilePrefs.ShareStats, on)
                    // the preview reads the profile again rather than show the one from before the change
                    ProfileApi.forget(account.userId)
                    ProfileStats.poke(graph)
                }
                GroupTextRow(stringResource(R.string.profile_view_public), onClick = { preview = true })
            }
        }
        Spacer(Modifier.height(ProfileLook.GroupGap))
        InsetGroup(group) {
            GroupTextRow(stringResource(R.string.account_auvalys_sign_out), onClick = { confirmOut = true }, red = true)
            GroupTextRow(stringResource(R.string.account_auvalys_delete), onClick = { confirmDelete = true }, red = true)
        }
    }
    if (preview) PublicProfileSheet(graph, account.userId, onDismiss = { preview = false })
    if (photoMenu) {
        val actions =
            buildList {
                add(SheetAction(stringResource(R.string.profile_pick_photo)) { pick() })
                if (me?.avatar != null) add(SheetAction(stringResource(R.string.profile_remove_photo), destructive = true) { ProfilePhoto.remove(graph) })
            }
        AuActionSheet(title = null, actions = actions, onDismiss = { photoMenu = false })
    }
    if (renaming) NameSheet(graph, me?.name ?: account.name, onDismiss = { renaming = false })
    if (changingUsername) {
        UsernameSheet(
            graph,
            UsernamePurpose.CHANGE,
            onDone = { changingUsername = false },
            onDismiss = { changingUsername = false },
        )
    }
    if (confirmOut) {
        ConfirmDialog(
            title = stringResource(R.string.account_auvalys_sign_out_question),
            message = stringResource(R.string.account_auvalys_sign_out_message),
            confirm = stringResource(R.string.account_auvalys_sign_out),
            destructive = true,
            onConfirm = {
                graph.scope.launch(Dispatchers.Main) {
                    AccountActions.signOut(graph)
                    Toasts.show(context.getString(R.string.account_auvalys_signed_out))
                }
            },
            onDismiss = { confirmOut = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.account_auvalys_delete_question),
            message = stringResource(R.string.account_auvalys_delete_message),
            confirm = stringResource(R.string.account_auvalys_delete_confirm),
            destructive = true,
            onConfirm = {
                deleting = true
                graph.scope.launch(Dispatchers.Main) {
                    try {
                        AccountActions.deleteAccount(graph)
                        Toasts.show(context.getString(R.string.account_auvalys_deleted))
                    } catch (e: AccountException) {
                        Toasts.show(context.getString(AccountMessages.of(e.problem)), failure = true)
                    } finally {
                        deleting = false
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
    if (deleting) ProgressDialog(stringResource(R.string.account_auvalys_deleting), null, null)
}

/**
 * The top of "Profil", centred: the photo with its thin edge (a tap opens its menu; it sinks a little while pressed,
 * and dims with the loader while a photo goes up or is removed), the name in a title weight, "@username" (or "Belum ada
 * username") muted, the e-mail fainter, then the quiet "Ubah foto" capsule ("Menyimpan foto…" while it works).
 */
@Composable
private fun ProfileHeader(
    name: String,
    username: String?,
    email: String?,
    avatar: String?,
    seed: String,
    busy: Boolean,
    canPhoto: Boolean,
    onPhoto: () -> Unit,
) {
    val c = Au.colors
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val interactions = remember { MutableInteractionSource() }
        val label = stringResource(R.string.profile_change_photo)
        Box(
            Modifier
                .size(PhotoSize)
                .pressScale(interactions)
                .clip(CircleShape)
                .clickable(interactions, null, enabled = canPhoto && !busy, role = Role.Button, onClickLabel = label, onClick = onPhoto),
            contentAlignment = Alignment.Center,
        ) {
            UserAvatar(name, avatar, PhotoSize, Modifier.photoEdge(), seed = seed)
            // the dim fades in and out; it is composed only while it shows
            val dim = animateFloatAsState(if (busy) 1f else 0f, tween(if (busy) 160 else 240), label = "photoBusy")
            val shown by remember { derivedStateOf { dim.value > 0.001f } }
            if (shown) {
                Box(
                    Modifier.matchParentSize().graphicsLayer { alpha = dim.value }.background(c.background.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center,
                ) { BrandLoader(size = 32.dp) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(name, style = profileNameStyle(), color = c.text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(
            username?.let { "@$it" } ?: stringResource(R.string.account_auvalys_no_username),
            style = profileHandleStyle(),
            color = c.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (email != null) {
            Spacer(Modifier.height(2.dp))
            Text(email, style = profileFigureLabelStyle(), color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (canPhoto) {
            Spacer(Modifier.height(16.dp))
            QuietPill(stringResource(if (busy) R.string.profile_photo_saving else R.string.profile_change_photo), enabled = !busy, onClick = onPhoto)
        }
    }
}
