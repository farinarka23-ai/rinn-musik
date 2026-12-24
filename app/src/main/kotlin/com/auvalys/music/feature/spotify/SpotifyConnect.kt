package com.auvalys.music.feature.spotify

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.screens.BackBar
import com.auvalys.music.ui.theme.Au

/**
 * The Spotify page (spec settings.md 6.7): the 72 dp mark and a 20 sp title in both states; signed out three benefit rows
 * and a filled ink "Hubungkan Spotify"; connected the account card with a green tick and a quiet red "Putuskan".
 */
@Composable
fun SpotifyConnectContent(scope: ScreenScope, contentPadding: PaddingValues = PaddingValues()) {
    val api = SpotifyFeature.api
    val connected by api.session.connected.collectAsState()
    val profile by api.profile.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(connected) { if (connected) api.loadProfile() }
    val c = Au.colors
    val titleStyle = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(16.dp))
        if (!connected) {
            Text(stringResource(R.string.spotify_connect_title), style = titleStyle, color = c.text, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.spotify_connect_subtitle), style = Au.type.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = c.muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)) {
                Benefit(AuIcons.Library, R.string.spotify_benefit_library)
                Benefit(AuIcons.Play, R.string.spotify_benefit_youtube)
                Benefit(AuIcons.Gradient, R.string.spotify_benefit_canvas)
            }
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(c.accent).clickable { scope.open(Route.Feature(SpotifyFeature.SIGN_IN)) },
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.spotify_connect_title), style = Au.type.button, color = c.onAccent) }
        } else {
            Text(stringResource(R.string.spotify_title), style = titleStyle, color = c.text, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)
                    .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(SpotifyBrand.copy(alpha = if (c.dark) 0.12f else 0.08f), Color.Transparent)))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(52.dp)) {
                    Avatar(profile?.avatarUrl, 52)
                    Box(Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(c.surface).padding(2.dp)) {
                        Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile?.name ?: stringResource(R.string.spotify_title), style = com.auvalys.music.ui.settings.rowTitleStyle(), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.spotify_connected), style = com.auvalys.music.ui.settings.rowSubStyle(), color = c.muted)
                }
                Box(Modifier.size(24.dp).clip(CircleShape).background(SpotifyBrand), contentAlignment = Alignment.Center) {
                    Icon(AuIcons.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFE5675C).copy(alpha = 0.12f)).clickable { confirm = true },
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.spotify_disconnect), style = Au.type.button, color = Color(0xFFE5675C)) }
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.spotify_privacy), style = Au.type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = c.muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
    }

    if (confirm) {
        com.auvalys.music.ui.settings.AuAlert(
            stringResource(R.string.spotify_disconnect_title),
            stringResource(R.string.spotify_disconnect_text),
            listOf(
                com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.spotify_cancel)) {},
                com.auvalys.music.ui.settings.DialogAction(stringResource(R.string.spotify_disconnect), main = true, destructive = true) { api.disconnect() },
            ),
            onDismiss = { confirm = false },
        )
    }
}

@Composable
private fun Benefit(icon: ImageVector, text: Int) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Au.colors.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(stringResource(text), style = Au.type.body, color = Au.colors.text)
    }
}

@Composable
internal fun Avatar(url: String?, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(Au.colors.surfaceHigh), contentAlignment = Alignment.Center) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size((sizeDp * 0.55f).dp))
        }
    }
}

/** The full-screen Spotify page (from the You tab tile and the Settings hub tile): the small top bar, then the page. */
@Composable
internal fun SpotifyConnectScreen(scope: ScreenScope) {
    // no screenshot, screen recording or recents picture while this page is on show (security audit SEC-15)
    com.auvalys.music.ui.components.SecureScreen()
    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        com.auvalys.music.ui.components.InlineTopBar(stringResource(R.string.spotify_title), onBack = scope.back)
        SpotifyConnectContent(scope, scope.bottomPadding)
    }
}

/**
 * The Spotify tile of the account block (You tab and the top of Settings; 12.2, 26.1). It never starts a network
 * request of its own: name and avatar show only when already loaded. The whole tile is the tap target.
 */
@Composable
fun SpotifyAccountTile(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val api = SpotifyFeature.api
    val connected by api.session.connected.collectAsState()
    val profile by api.profile.collectAsState()
    com.auvalys.music.ui.components.AccountTile(
        brand = SpotifyBrand,
        title = stringResource(R.string.spotify_title),
        subtitle =
            if (!connected) stringResource(R.string.spotify_tile_pitch)
            else profile?.name?.let { stringResource(R.string.account_connected_as, it) } ?: stringResource(R.string.spotify_connected),
        pill = stringResource(if (connected) R.string.polish_manage else R.string.polish_connect),
        pillIsInk = !connected,
        connected = connected,
        modifier = modifier,
        mark = {
            if (connected) {
                com.auvalys.music.ui.components.AvatarWithBadge(profile?.avatarUrl, profile?.name) { m -> Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = m) }
            } else {
                Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size(44.dp))
            }
        },
        onClick = onClick,
    )
}

/** Spotify green of the old account tile and its tick. */
internal val SpotifyBrand = Color(0xFF1DB954)

/** The "Spotify" entry of Library > Collections, first and in Spotify's colour; shown only while connected. */
@Composable
fun SpotifyCollectionRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val connected by SpotifyFeature.api.session.connected.collectAsState()
    if (!connected) return
    // a Koleksi row (spec 10.6): the green mark 26 dp, 12 dp, the name in RowTitle ink, the chevron 18 dp in text2
    com.auvalys.music.feature.library.CollectionRow(ConnectIcons.SpotifyMark, stringResource(R.string.spotify_title), tint = Color.Unspecified, brandMark = true, onClick = onClick)
}
