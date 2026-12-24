package com.auvalys.music.feature.menus

import androidx.compose.ui.unit.sp
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.playlists.LibDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.model.ArtistRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import kotlin.math.roundToInt
import java.text.NumberFormat
import com.auvalys.engine.model.SongDetails
import com.auvalys.music.ui.theme.AuMenuSheet
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SettingsCard
import com.auvalys.music.ui.settings.GroupTitle
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.playback.VideoLookup
import com.auvalys.music.playback.VideoFinder
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.feature.sound.SoundPrefs
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.feature.local.AudioFileInfo
import com.auvalys.music.feature.local.AudioFileInfoReader
import com.auvalys.music.core.db.FormatEntity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.background

@Composable
private fun field(value: String, onValue: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Au.colors.accent,
                focusedLabelColor = Au.colors.accent,
                cursorColor = Au.colors.accent,
                focusedTextColor = Au.colors.text,
                unfocusedTextColor = Au.colors.text,
            ),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * "Edit song" (10.13): title and comma-separated artists, saved only in the app. Changed artist names map to an
 * artist with exactly that name, or a new local artist. The player's copy of the song is refreshed.
 */
@Composable
internal fun EditSongDialog(scope: ScreenScope, song: SongEntity, onDismiss: () -> Unit) {
    val graph = scope.graph
    var title by remember { mutableStateOf(song.title) }
    var artists by remember { mutableStateOf(song.artistNames) }
    val ok = title.isNotBlank() && artists.isNotBlank()
    LibDialog(
        title = stringResource(R.string.menus_edit_song),
        onDismiss = onDismiss,
        confirmText = stringResource(R.string.library_ok),
        confirmEnabled = ok,
        onConfirm = {
            val newTitle = title.trim()
            val names = artists.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            graph.scope.launch {
                val oldNames = song.artistNames.split(", ")
                val oldIds = song.artistIds.split(",")
                val ids =
                    names.map { n ->
                        val i = oldNames.indexOf(n)
                        if (i >= 0 && oldIds.getOrNull(i)?.isNotBlank() == true) oldIds[i] else SongRepo.artistIdFor(graph, n)
                    }
                graph.db.songs().setTitleAndArtists(song.id, newTitle, names.joinToString(", "), ids.joinToString(","))
                withContext(Dispatchers.Main) { refreshInPlayer(scope, song.id, newTitle, names.joinToString(", ")) }
            }
            onDismiss()
        },
        dismissText = stringResource(R.string.library_cancel),
    ) {
        Column {
            field(title, { title = it }, stringResource(R.string.menus_field_title))
            Spacer(Modifier.height(10.dp))
            field(artists, { artists = it }, stringResource(R.string.menus_field_artists))
        }
    }
}

/** Updates the title and artists of every queue item of this song, keeping playback where it is. */
private fun refreshInPlayer(scope: ScreenScope, id: String, title: String, artists: String) {
    val c = scope.player.controller ?: return
    for (i in 0 until c.mediaItemCount) {
        val item = c.getMediaItemAt(i)
        if (item.mediaId != id) continue
        val meta = item.mediaMetadata.buildUpon().setTitle(title).setArtist(artists).build()
        runCatching { c.replaceMediaItem(i, item.buildUpon().setMediaMetadata(meta).build()) }
    }
}

/** "Lihat artis" with several artists (spec 18.12): an iOS action sheet, one row per artist, then "Batal". */
@Composable
internal fun ArtistPickerDialog(scope: ScreenScope, artists: List<ArtistRef>, onDismiss: () -> Unit) {
    com.auvalys.music.ui.theme.AuActionSheet(
        title = stringResource(R.string.menus_view_artist),
        actions = artists.map { a -> com.auvalys.music.ui.theme.SheetAction(a.name, enabled = a.id != null) { a.id?.let { scope.open(MenuActions.artistRoute(it)) } } },
        onDismiss = onDismiss,
    )
}

/**
 * "Rincian" / media info (10.14), as measured on the old sheet: the second-level sheet (small grabber) with a fixed
 * 49.5 dp blank under the grabber and 40 dp above the navigation bar; between them a page-coloured column, 16 dp from the
 * sheet's sides, of settings-style groups: "Umum" (Judul lagu, Artis lagu, ID media, Mode video), "Informasi"
 * (Tayangan, Suka, Tidak suka, Itag, Klien stream, Tipe MIME, Kodek, Laju bit, Laju sampel, Kelantangan, Tingkat
 * kelantangan, Volume, Ukuran file) and "Deskripsi". Each row: icon, the label as title, the value as subtitle
 * ("Tidak diketahui" when missing) and the chevron; a tap copies the value.
 */
@Composable
internal fun DetailsDialog(scope: ScreenScope, song: SongEntity, onDismiss: () -> Unit) {
    val graph = scope.graph
    val context = LocalContext.current
    val locale = remember(context) { context.resources.configuration.locales[0] }
    var format by remember { mutableStateOf<FormatEntity?>(null) }
    var sizeBytes by remember { mutableStateOf<Long?>(null) }
    var votes by remember { mutableStateOf<Triple<Long?, Long?, Long?>?>(null) }
    var details by remember { mutableStateOf<SongDetails?>(null) }
    var detailsDone by remember { mutableStateOf(false) }
    // a song on the phone: what its file really is (format, bit depth...) instead of YouTube's stream details
    val isPhone = LocalIds.isLocal(song.id)
    var fileInfo by remember { mutableStateOf<AudioFileInfo?>(null) }
    var fileDone by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf<String?>(null) }
    if (isPhone) {
        LaunchedEffect(song.id) {
            withContext(Dispatchers.IO) {
                val lf = runCatching { graph.db.localFiles().get(song.id) }.getOrNull()
                sizeBytes = lf?.sizeBytes?.takeIf { it > 0 }
                location = lf?.let { (it.folder + it.fileName).ifBlank { null } }
                val uri = lf?.uri ?: song.localUri
                fileInfo = uri?.let { runCatching { AudioFileInfoReader.read(context, it, lf?.sizeBytes, lf?.durationSec ?: song.durationSec) }.getOrNull() }
            }
            fileDone = true
        }
    }
    LaunchedEffect(song.id) {
        if (isPhone) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val f = runCatching { graph.db.formats().get(song.id) }.getOrNull()
            format = f
            sizeBytes = f?.contentLength ?: runCatching { graph.db.downloads().get(song.id) }.getOrNull()?.totalBytes?.takeIf { it > 0 }
        }
        votes =
            withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url("https://returnyoutubedislikeapi.com/votes?videoId=${song.id}").build()
                    graph.http.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) return@use Triple(null, null, null)
                        val o = Json.parseToJsonElement(r.body?.string() ?: return@use Triple(null, null, null)) as? JsonObject ?: return@use Triple(null, null, null)
                        fun n(k: String) = o[k]?.jsonPrimitive?.longOrNull
                        Triple(n("viewCount"), n("likes"), n("dislikes"))
                    }
                }.getOrElse { Triple(null, null, null) }
            }
    }
    LaunchedEffect(song.id) {
        if (!LocalIds.isLocal(song.id)) details = withContext(Dispatchers.IO) { runCatching { graph.youtube.songDetails(song.id) }.getOrNull() }
        detailsDone = true
    }
    val stream = PlaybackHub.streamInfoMap[song.id]
    val unknown = stringResource(R.string.menus_d_unknown)
    val loading = stringResource(R.string.menus_d_loading)
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    fun count(v: Long?, done: Boolean): String = v?.let { numbers.format(it) } ?: if (done) unknown else loading
    val mime = format?.mimeType ?: stream?.mimeType
    val mimeType = mime?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
    val codec = mime?.substringAfter("codecs=", "")?.trim('"', ' ')?.takeIf { it.isNotEmpty() }
    val bitrate = (format?.bitrate ?: stream?.bitrate)?.takeIf { it > 0 }
    val sampleRate = format?.sampleRate ?: stream?.sampleRate
    val loudness = format?.loudnessDb ?: stream?.loudnessDb
    val level by graph.prefs.state(SoundPrefs.Loudness)
    val volume by scope.player.appVolume.collectAsState()
    val lookup = VideoFinder.lookups[song.id]
    val videoMode =
        stringResource(
            when {
                song.isVideo || lookup == VideoLookup.FOUND -> R.string.menus_d_video_found
                lookup == VideoLookup.SEARCHING -> R.string.menus_d_video_checking
                lookup == VideoLookup.NONE -> R.string.menus_d_video_none
                else -> R.string.menus_d_video_unchecked
            },
        )

    @Composable
    fun Info(icon: ImageVector?, label: String, value: String?) {
        val shown = value ?: unknown
        SettingsRow(title = label, subtitle = shown, icon = icon, onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, shown))
            Msg.show(context, R.string.library_msg_copied)
        })
    }

    AuMenuSheet(onDismiss = onDismiss, smallGrabber = true, topGap = 49.5.dp, bottomGap = 40.dp) {
        // the old column: page colour behind the groups and 3.3 dp under each card
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Au.colors.background)) {
            GroupTitle(stringResource(R.string.menus_d_general))
            SettingsCard {
                Info(AuIcons.Music, stringResource(R.string.menus_d_title), song.title)
                Info(AuIcons.User, stringResource(R.string.menus_d_artists), song.artistNames.ifBlank { null })
                Info(AuIcons.Bookmark, stringResource(R.string.menus_d_id), song.id)
                Info(AuIcons.Play, stringResource(R.string.menus_d_video_mode), videoMode)
            }
            Spacer(Modifier.height(8.dp))
            GroupTitle(stringResource(R.string.menus_d_info))
            if (isPhone) {
                val f = fileInfo
                fun pending(v: String?): String? = v ?: if (fileDone) null else loading
                SettingsCard {
                    Info(AuIcons.Radio, stringResource(R.string.menus_d_format), pending(f?.format))
                    Info(AuIcons.Bitrate, stringResource(R.string.menus_d_bitrate), pending(f?.bitrate?.let { stringResource(R.string.menus_d_kbps, (it + 500) / 1000) }))
                    Info(AuIcons.Contrast, stringResource(R.string.menus_d_sample_rate), pending(f?.sampleRate?.let { stringResource(R.string.menus_d_hz, it) }))
                    Info(AuIcons.GraphicEq, stringResource(R.string.menus_d_bit_depth), pending(f?.bitDepth?.let { stringResource(R.string.menus_d_bits, it) }))
                    Info(
                        AuIcons.Speaker,
                        stringResource(R.string.menus_d_channels),
                        pending(
                            f?.channels?.let {
                                when (it) {
                                    1 -> stringResource(R.string.menus_d_mono)
                                    2 -> stringResource(R.string.menus_d_stereo)
                                    else -> stringResource(R.string.menus_d_channels_n, it)
                                }
                            },
                        ),
                    )
                    Info(AuIcons.Volume, stringResource(R.string.menus_d_level), stringResource(level.label))
                    Info(AuIcons.VolumeDown, stringResource(R.string.menus_d_volume), "${(volume * 100).roundToInt()}%")
                    Info(AuIcons.Copy, stringResource(R.string.menus_d_size), sizeBytes?.let { String.format(locale, "%.1f MB", it / 1048576.0) })
                    Info(AuIcons.Storage, stringResource(R.string.menus_d_location), pending(location))
                }
            } else {
                SettingsCard {
                    Info(AuIcons.Views, stringResource(R.string.menus_d_views), count(votes?.first ?: details?.views, votes != null))
                    Info(AuIcons.ThumbUp, stringResource(R.string.menus_d_likes), count(votes?.second, votes != null))
                    Info(AuIcons.ThumbDown, stringResource(R.string.menus_d_dislikes), count(votes?.third, votes != null))
                    Info(AuIcons.Key, stringResource(R.string.menus_d_itag), (format?.itag ?: stream?.itag)?.toString())
                    Info(AuIcons.Play, stringResource(R.string.menus_d_client), stream?.client)
                    Info(AuIcons.Info, stringResource(R.string.menus_d_mime), mimeType)
                    Info(AuIcons.Radio, stringResource(R.string.menus_d_codec), codec)
                    Info(AuIcons.Bitrate, stringResource(R.string.menus_d_bitrate), bitrate?.let { stringResource(R.string.menus_d_kbps, it / 1000) })
                    Info(AuIcons.Contrast, stringResource(R.string.menus_d_sample_rate), sampleRate?.let { stringResource(R.string.menus_d_hz, it) })
                    Info(AuIcons.Volume, stringResource(R.string.menus_d_loudness), loudness?.let { String.format(locale, "%.2f dB", it) })
                    Info(AuIcons.Volume, stringResource(R.string.menus_d_level), stringResource(level.label))
                    Info(AuIcons.VolumeDown, stringResource(R.string.menus_d_volume), "${(volume * 100).roundToInt()}%")
                    Info(AuIcons.Copy, stringResource(R.string.menus_d_size), sizeBytes?.let { String.format(locale, "%.1f MB", it / 1048576.0) })
                }
                Spacer(Modifier.height(8.dp))
                GroupTitle(stringResource(R.string.menus_d_description))
                SettingsCard {
                    Info(null, stringResource(R.string.menus_d_description), details?.description?.takeIf { it.isNotBlank() } ?: if (detailsDone) null else loading)
                }
            }
            Spacer(Modifier.height(3.3.dp))
        }
    }
}
