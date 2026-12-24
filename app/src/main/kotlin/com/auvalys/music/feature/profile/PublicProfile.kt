package com.auvalys.music.feature.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.Thumbnail
import com.auvalys.engine.model.Track
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.account.auvalys.AuvalysAccountFeature
import com.auvalys.music.feature.library.PlayerOps
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.temu.TemuLook
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.NowPlaying
import com.auvalys.music.ui.components.SpecCover
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.components.controlGlass
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.settings.ConfirmDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuItem
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.theme.AuPullDown
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.PopType
import com.auvalys.music.ui.theme.popPress
import com.auvalys.music.ui.theme.pressScale
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat
import java.time.ZoneId

private sealed interface ProfileLoad {
    data object Loading : ProfileLoad

    /** No such user, or the server has no profiles yet. */
    data object Unavailable : ProfileLoad

    @Immutable
    class Failed(val message: Int) : ProfileLoad

    @Immutable
    class Ready(val profile: PublicProfile) : ProfileLoad
}

private val PhotoSize = 96.dp
private val CoverSize = 48.dp
private val CoverShape = RoundedCornerShape(8.dp)
private val ArtistSize = 72.dp

/** Where the text of a song row starts (the rank, the cover and their gaps): the song hairlines start there. */
private val SongTextStart = 12.dp + 24.dp + 10.dp + CoverSize + 12.dp

/**
 * Someone's public profile as an iOS sheet (DENGAR-BERSAMA-2.md 1.9, 3.1; FEATURES 41.9). Redesigned again in round
 * b57 (the owner: "still ugly, and the flame must not be big"): calm and clear like the system's own grouped lists.
 *
 * The header sits on the plain sheet, centred: the photo (96 dp, its thin edge), the name (bold, 26 sp stepping down to
 * 20 sp to fit two lines), "@username" grey, and one quiet line with the "Admin" badge and "Bergabung <bulan tahun>".
 * Someone else's actions (block, and for admins remove the photo) are in the "..." pull-down at the top right; the
 * user's own profile has the quiet "Ubah profil" capsule under the name instead.
 *
 * Then the stats ([ProfileSummary]: never a 0): one inset group of rows, the streak (a small flame beside the days) then
 * the figures, each a label with its value at the end; then "Lagu teratas" (a tap plays them from that song) and
 * "Artis teratas", both "30 hari". Nothing played yet, or stats not shared: one calm line in a group instead.
 *
 * Opened from the chats, the rooms and Titik Temu with the user's id. A profile read in the last two minutes opens at
 * once (and is read again behind it); otherwise the loader shows, then the profile (the sheet grows to it with a spring
 * and the content fades in), "Profil tidak tersedia" (no such user, an older server) or a failure with "Coba lagi".
 */
@Composable
internal fun PublicProfileSheet(
    graph: AppGraph,
    userId: String,
    onDismiss: () -> Unit,
    onBlock: (() -> Unit)? = null,
    onRemovePhoto: (() -> Unit)? = null,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember(userId) { mutableStateOf<ProfileLoad>(ProfileApi.cached(userId)?.let { ProfileLoad.Ready(it) } ?: ProfileLoad.Loading) }
    LaunchedEffect(userId, attempt) {
        if (load !is ProfileLoad.Ready) load = ProfileLoad.Loading
        val next =
            try {
                ProfileLoad.Ready(ProfileApi.profile(graph, userId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocialException) {
                when (e.problem) {
                    SocialProblem.NOT_FOUND, SocialProblem.BAD_REQUEST, SocialProblem.FORBIDDEN -> ProfileLoad.Unavailable
                    else -> ProfileLoad.Failed(SocialErrors.message(e.problem))
                }
            }
        // a cached profile on screen stays when the fresh read fails
        if (next is ProfileLoad.Ready || load !is ProfileLoad.Ready) load = next
    }
    AuMenuSheet(onDismiss = onDismiss, grabberOverContent = true) {
        // the sheet grows (or shrinks) to the new state with a calm spring; a fresh read of the same state stays in place
        AnimatedContent(
            targetState = load,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)))
                    .using(SizeTransform { _, _ -> spring(dampingRatio = 1f, stiffness = 420f) })
            },
            label = "profile",
        ) { s ->
            when (s) {
                ProfileLoad.Loading ->
                    Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) { BrandLoader(size = 36.dp) }
                ProfileLoad.Unavailable -> Notice(stringResource(R.string.profile_unavailable), null) {}
                is ProfileLoad.Failed -> Notice(stringResource(s.message), stringResource(R.string.profile_retry)) { attempt++ }
                is ProfileLoad.Ready ->
                    ProfileBody(
                        s.profile,
                        viewer = null,
                        onDismiss = onDismiss,
                        onBlock = onBlock,
                        onRemovePhoto =
                            onRemovePhoto?.let { remove ->
                                {
                                    remove()
                                    ProfileApi.forget(userId)
                                    load = ProfileLoad.Ready(s.profile.copy(user = s.profile.user.copy(avatar = null)))
                                }
                            },
                    )
            }
        }
    }
}

/** Who looks at a profile, for the debug samples ([PublicProfileSampleSheet]); the app reads the signed-in user. */
@Immutable
internal class ProfileViewer(val id: String?, val admin: Boolean, val onEdit: (() -> Unit)? = null)

/**
 * Debug samples only (ProfileSamplesActivity of the debug build): the sheet for a [profile] that is already there, seen
 * by [viewer]; nothing is read from the server.
 */
@Composable
internal fun PublicProfileSampleSheet(
    profile: PublicProfile,
    viewer: ProfileViewer,
    onDismiss: () -> Unit,
    onBlock: (() -> Unit)? = null,
    onRemovePhoto: (() -> Unit)? = null,
) {
    AuMenuSheet(onDismiss = onDismiss, grabberOverContent = true) {
        ProfileBody(profile, viewer, onDismiss, onBlock, onRemovePhoto)
    }
}

/** "Profil tidak tersedia", or a failure with "Coba lagi" (a quiet capsule). */
@Composable
private fun Notice(text: String, action: String?, onAction: () -> Unit) {
    val c = Au.colors
    Column(
        Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(c.sheetGroup), contentAlignment = Alignment.Center) {
            Icon(AuIcons.User, null, tint = c.faint, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(text, style = Au.type.body, color = c.muted, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            QuietPill(action, onClick = onAction)
        }
    }
}

/** "November 2026" in the phone's language. */
@Composable
private fun monthYear(at: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(at, locale) { ProfileSummary.monthYear(at, ZoneId.systemDefault(), locale) }
}

/** An action of the "..." pull-down (all of them cannot be undone, so all are red). */
@Immutable
private class MenuAction(val text: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
private fun ProfileBody(p: PublicProfile, viewer: ProfileViewer?, onDismiss: () -> Unit, onBlock: (() -> Unit)?, onRemovePhoto: (() -> Unit)?) {
    val signedIn by SocialIdentity.state.collectAsState()
    val meId = if (viewer != null) viewer.id else signedIn?.id
    val meAdmin = if (viewer != null) viewer.admin else signedIn?.admin == true
    val nav = LocalNavigator.current
    val user = p.user
    val own = meId == user.id
    val shownName = user.name.ifBlank { user.username.orEmpty() }
    val who = user.username ?: shownName
    var confirmBlock by remember { mutableStateOf(false) }
    var confirmPhoto by remember { mutableStateOf(false) }
    // opened from the Profil page itself ("Lihat profil publik"): nothing to open again
    val onProfilePage = (nav?.current?.route as? Route.Settings)?.pageId == AuvalysAccountFeature.PROFILE_PAGE
    val edit: (() -> Unit)? =
        if (viewer != null) {
            viewer.onEdit?.takeIf { own }
        } else if (own && nav != null && !onProfilePage) {
            {
                onDismiss()
                nav.open(Route.Settings(AuvalysAccountFeature.PROFILE_PAGE))
            }
        } else {
            null
        }
    val removePhoto = !own && onRemovePhoto != null && meAdmin && user.avatar != null
    val blockText = stringResource(R.string.profile_block, who)
    val removeText = stringResource(R.string.profile_remove_photo)
    val actions =
        remember(own, removePhoto, onBlock != null, blockText, removeText) {
            buildList {
                if (!own && onBlock != null) add(MenuAction(blockText, AuIcons.Hand) { confirmBlock = true })
                if (removePhoto) add(MenuAction(removeText, AuIcons.HideImage) { confirmPhoto = true })
            }
        }
    Column(Modifier.fillMaxWidth().padding(bottom = 28.dp)) {
        Header(user, shownName, edit, actions)
        Stats(p.stats, own)
    }
    if (confirmBlock && onBlock != null) {
        ConfirmDialog(
            title = stringResource(R.string.profile_block_question, who),
            message = stringResource(R.string.profile_block_message),
            confirm = stringResource(R.string.profile_block_confirm),
            destructive = true,
            onConfirm = {
                onBlock()
                onDismiss()
            },
            onDismiss = { confirmBlock = false },
        )
    }
    if (confirmPhoto && onRemovePhoto != null) {
        ConfirmDialog(
            title = stringResource(R.string.profile_remove_photo_question, who),
            message = null,
            confirm = stringResource(R.string.profile_remove_confirm),
            destructive = true,
            onConfirm = onRemovePhoto,
            onDismiss = { confirmPhoto = false },
        )
    }
}


// ---------------------------------------------------------------------------------------------------------------
// The header

/** The name: bold, a little tight, 26 sp stepping down to 20 sp so a long name still fits two lines. */
private val NameAutoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 26.sp, stepSize = 1.sp)

/**
 * The person on the plain sheet: the photo, the name, "@username", the quiet line, and for the user's own profile the
 * "Ubah profil" capsule ([onEdit]); the "..." button at the top right when there are [actions]. The same calm look as
 * the "Profil" page (42.2): no wash, no ring, no shadow.
 */
@Composable
private fun Header(user: ProfileUser, name: String, onEdit: (() -> Unit)?, actions: List<MenuAction>) {
    val c = Au.colors
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 36.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UserAvatar(name, user.avatar, PhotoSize, Modifier.photoEdge(), seed = user.id)
            Spacer(Modifier.height(14.dp))
            BasicText(
                name,
                style = profileNameStyle().copy(color = c.text, textAlign = TextAlign.Center),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = NameAutoSize,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
            user.username?.let {
                Spacer(Modifier.height(2.dp))
                Text("@$it", style = profileHandleStyle(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val joined = user.createdAt > 0
            if (user.admin || joined) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (user.admin) AdminBadge()
                    if (user.admin && joined) Spacer(Modifier.width(8.dp))
                    if (joined) {
                        Text(
                            stringResource(R.string.profile_joined, monthYear(user.createdAt)),
                            style = profileFigureLabelStyle(),
                            color = c.faint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (onEdit != null) {
                Spacer(Modifier.height(16.dp))
                QuietPill(stringResource(R.string.profile_edit), onClick = onEdit)
            }
        }
        if (actions.isNotEmpty()) MoreButton(actions, Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 14.dp))
    }
}

/** "Admin": the shield and the word in the accent on a soft accent capsule. */
@Composable
private fun AdminBadge() {
    val c = Au.colors
    Row(
        Modifier.clip(AuShape.Pill).background(c.accent.copy(alpha = if (c.dark) 0.16f else 0.10f)).padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AuIcons.Security, null, tint = c.accent, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.profile_admin), style = Ts.chip.copy(fontSize = 12.sp, lineHeight = 16.sp), color = c.accent, maxLines = 1)
    }
}

/** The round "..." button (the in-page control glass) and its iOS pull-down of [actions]. */
@Composable
private fun MoreButton(actions: List<MenuAction>, modifier: Modifier) {
    val c = Au.colors
    var open by remember { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    val label = stringResource(R.string.library_more)
    Box(modifier) {
        Box(
            Modifier
                .size(34.dp)
                .pressScale(interactions, 0.9f, 0.84f)
                .controlGlass(CircleShape, strong = true)
                .clip(CircleShape)
                .clickable(interactions, null, role = Role.Button) { open = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(AuIcons.MoreHoriz, null, tint = c.text, modifier = Modifier.size(20.dp)) }
        AuPullDown(open, { open = false }) {
            actions.forEach { a ->
                AuMenuItem(a.text, onClick = {
                    open = false
                    a.onClick()
                }, icon = a.icon, destructive = true)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// The stats

@Composable
private fun Stats(s: ProfileStatsData?, own: Boolean) {
    val plan = remember(s) { ProfileSummary.plan(s) }
    when (plan.empty) {
        ProfileSummary.Empty.HIDDEN -> QuietNote(stringResource(if (own) R.string.profile_stats_hidden_own else R.string.profile_stats_hidden), AuIcons.Lock)
        ProfileSummary.Empty.NOTHING_YET -> QuietNote(stringResource(if (own) R.string.profile_stats_empty_own else R.string.profile_stats_empty), AuIcons.Flame)
        ProfileSummary.Empty.NONE -> if (s != null) StatsPart(s, plan)
    }
}

/**
 * One calm line in place of the stats, in a group like the stats it stands for: a small grey lock (not shared) or a
 * small grey flame (nothing played yet) before the grey text, centred. No 0, no big picture.
 */
@Composable
private fun QuietNote(text: String, icon: ImageVector) {
    val c = Au.colors
    InsetGroup(c.sheetGroup) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = c.faint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = PopType.item().copy(fontSize = 15.sp, lineHeight = 20.sp), color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

/** The summary group (the streak row, then the figure rows), then the top songs and the top artists. */
@Composable
private fun StatsPart(s: ProfileStatsData, plan: ProfileSummary.Plan) {
    val c = Au.colors
    val locale = LocalConfiguration.current.locales[0]
    val numbers = remember(locale) { ProfileFigures.formatter(locale) }
    if (plan.card) {
        InsetGroup(c.sheetGroup) {
            if (plan.streak != ProfileSummary.Streak.NONE) StreakRow(s, numbers)
            plan.figures.forEach { f -> FigureRow(s, f, numbers) }
        }
    }
    if (plan.songs) {
        SectionHeader(stringResource(R.string.profile_top_songs), first = !plan.card)
        val context = LocalContext.current
        val ui = rememberCoroutineScope()
        val tracks = remember(s.topSongs) { s.topSongs.map { it.toTrack() } }
        InsetGroup(c.sheetGroup, inset = SongTextStart) {
            s.topSongs.forEachIndexed { i, song ->
                SongRow(i + 1, song) { NowPlaying.player?.let { PlayerOps.play(context, ui, it, tracks, i) } }
            }
        }
    }
    if (plan.artists) {
        SectionHeader(stringResource(R.string.profile_top_artists), first = !plan.card && !plan.songs)
        // fewer than fit keep their size, from the left; more scroll sideways
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(s.topArtists, key = { i, a -> "$i:${a.name}" }) { _, a ->
                Column(Modifier.width(ArtistSize + 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ArtistCircle(a)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        a.name,
                        style = profileFigureLabelStyle(),
                        color = c.text,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * A figure as a row: "30 hari terakhir" / "Semua waktu" / "Diputar" at the start, "1.240 menit" / "812 kali" at the
 * end (the number in the ink, the unit grey). Numbers are grouped the language's way.
 */
@Composable
private fun FigureRow(s: ProfileStatsData, f: ProfileSummary.Figure, numbers: NumberFormat) {
    val v = ProfileSummary.value(s, f)
    val q = ProfileFigures.quantity(v)
    val label =
        when (f) {
            ProfileSummary.Figure.MONTH -> stringResource(R.string.profile_b57_month)
            ProfileSummary.Figure.TOTAL -> stringResource(R.string.profile_stat_total)
            ProfileSummary.Figure.PLAYS -> stringResource(R.string.profile_stat_plays)
        }
    val unit = if (f == ProfileSummary.Figure.PLAYS) pluralStringResource(R.plurals.profile_unit_times, q) else pluralStringResource(R.plurals.profile_unit_minutes, q)
    val number = remember(v, numbers) { numbers.format(v) }
    ProfileStatRow(label, null, "$label, $number $unit") { ProfileStatValue(number, unit) }
}

/** A section's title ("Lagu teratas") with "30 hari" grey at its end: the lists are of the last 30 days. */
@Composable
private fun SectionHeader(title: String, first: Boolean) {
    val c = Au.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (first) 0.dp else ProfileLook.GroupGap, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            title,
            style = Au.type.title.copy(fontSize = 19.sp, lineHeight = 24.sp, letterSpacing = (-0.3).sp),
            color = c.text,
            maxLines = 2,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.profile_period), style = profileFigureLabelStyle(), color = c.muted, maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
    }
}

/** A top song: its rank, the cover, the title (up to two lines) and the artists; a tap plays the list from it. */
@Composable
private fun SongRow(rank: Int, song: ProfileSong, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val artists = remember(song.artists) { song.artists.joinToString(", ") }
    Row(
        Modifier
            .fillMaxWidth()
            .popPress(interactions)
            .clickable(interactions, null, role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            rank.toString(),
            style = Au.type.itemSmall.copy(fontSize = 15.sp, fontFeatureSettings = "tnum"),
            color = c.muted,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.width(24.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(CoverSize).background(c.surfaceHigh, CoverShape)) { SpecCover(song.thumb, Modifier.size(CoverSize), shape = CoverShape) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // a long title wraps to a second line rather than losing its words
            Text(song.title, style = Au.type.item, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (artists.isNotEmpty()) {
                Text(artists, style = profileFigureLabelStyle(), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun ProfileSong.toTrack(): Track =
    Track(
        videoId = id,
        title = title,
        artists = artists.map { ArtistRef(it) },
        durationSec = dur,
        thumbnails = thumb?.let { listOf(Thumbnail(it, 544, 544)) }.orEmpty(),
    )

/** An artist's round picture; without one (or until it loads) the first letter on the name's flat colour. */
@Composable
private fun ArtistCircle(a: ProfileArtist) {
    val color = remember(a.name) { TemuLook.colorAt(AvatarLetters.colorIndex(a.name, TemuLook.palette.size)) }
    val letter = remember(a.name) { AvatarLetters.initial(a.name) }
    // the letter keeps to its circle whatever the system font size is
    val scale = LocalDensity.current.fontScale
    Box(Modifier.size(ArtistSize).clip(CircleShape).background(color).photoEdge(), contentAlignment = Alignment.Center) {
        Text(
            letter,
            style = Au.type.title.copy(fontSize = (ArtistSize.value * 0.38f / scale).sp, lineHeight = (ArtistSize.value * 0.46f / scale).sp),
            color = TemuLook.ink(color),
            maxLines = 1,
        )
        if (a.thumb != null) SpecCover(a.thumb, Modifier.size(ArtistSize), shape = CircleShape)
    }
}
