package com.auvalys.music.feature.library

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.AuAlert
import com.auvalys.music.ui.settings.ChoiceRow
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.settings.rowTitleStyle
import com.auvalys.music.ui.theme.Au
import kotlin.math.roundToInt

/*
 * The library settings rows, shown on other pages: on "Umum" the default library chip, the add position, the My Top
 * length and swipe-to-remove; on "Tampilan" the grid size and the five automatic playlists. No page of its own.
 */
object LibrarySettings {
    /** "Ubah chip pustaka bawaan": Lagu, Artis, Album, Playlist, Podcast, Pustaka (= all). */
    @Composable
    fun DefaultChipRow(prefs: Prefs) {
        ChoiceRow(
            prefs,
            LibraryPrefs.DefaultTab,
            R.string.library_set_default_tab,
            listOf(LibTab.SONGS, LibTab.ARTISTS, LibTab.ALBUMS, LibTab.PLAYLISTS, LibTab.PODCASTS, LibTab.ALL),
            { tabName(it) },
            icon = AuIcons.Tab,
        )
    }

    @Composable
    fun SwipeRemoveRow(prefs: Prefs) {
        SwitchRow(prefs, LibraryPrefs.SwipeToRemove, R.string.library_set_swipe_remove, icon = AuIcons.Swipe)
    }

    /** "Ukuran sel grid": Besar, Kecil. */
    @Composable
    fun GridRow(prefs: Prefs) {
        ChoiceRow(prefs, LibraryPrefs.Grid, R.string.library_set_grid_size, GridSize.entries, { stringResource(if (it == GridSize.BIG) R.string.library_grid_big else R.string.library_grid_small) }, icon = AuIcons.Grid)
    }

    /** "Posisi lagu baru di playlist": two choices, Awal / Akhir playlist. */
    @Composable
    fun AddPositionRow(prefs: Prefs) {
        ChoiceRow(
            prefs,
            LibraryPrefs.AddAt,
            R.string.library_set_add_position,
            AddPosition.entries,
            { stringResource(if (it == AddPosition.BEGINNING) R.string.library_add_beginning else R.string.library_add_end) },
            icon = AuIcons.PlaylistAdd,
        )
    }

    /** "Panjang daftar Teratas Saya": the number on the right; a dialog with the number and a 1-100 slider, "Simpan". */
    @Composable
    fun TopLengthRow(prefs: Prefs) {
        val n by prefs.state(LibraryPrefs.TopLength)
        var open by remember { mutableStateOf(false) }
        SettingsRow(stringResource(R.string.library_set_top_length), icon = AuIcons.TrendingUp, onClick = { open = true }, value = n.toString())
        if (open) {
            var v by remember { mutableFloatStateOf(n.toFloat()) }
            AuAlert(
                stringResource(R.string.library_set_top_length),
                null,
                listOf(DialogAction(stringResource(R.string.library_save), main = true) { prefs.put(LibraryPrefs.TopLength, v.roundToInt().coerceIn(1, 100)) }),
                onDismiss = { open = false },
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(v.roundToInt().toString(), style = rowTitleStyle(), color = Au.colors.text, modifier = Modifier.widthIn(min = 36.dp))
                    Spacer(Modifier.width(8.dp))
                    AuSlider(value = v, onValueChange = { v = it }, valueRange = 1f..100f, steps = 98, modifier = Modifier.weight(1f))
                }
            }
        }
    }

    @Composable
    private fun tabName(t: LibTab): String =
        stringResource(
            when (t) {
                LibTab.ALL -> R.string.library_settings_title
                LibTab.PLAYLISTS -> R.string.library_tab_playlists
                LibTab.SONGS -> R.string.library_tab_songs
                LibTab.ALBUMS -> R.string.library_tab_albums
                LibTab.ARTISTS -> R.string.library_tab_artists
                LibTab.PODCASTS -> R.string.library_tab_podcasts
            },
        )
}
