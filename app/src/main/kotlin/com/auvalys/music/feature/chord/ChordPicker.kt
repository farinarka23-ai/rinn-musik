package com.auvalys.music.feature.chord

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.engine.chord.Chord
import com.auvalys.engine.chord.ChordEdit
import com.auvalys.engine.chord.ChordEdits
import com.auvalys.engine.chord.ChordSegment
import com.auvalys.engine.chord.Music
import com.auvalys.engine.chord.Quality
import com.auvalys.music.R
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuDialog
import com.auvalys.music.ui.theme.DialogButton

/**
 * Changes one chord by hand (a long press on it): a root and a quality, or no chord, picked as the player sees them
 * (the shape with the capo, after transposition); a preview with its diagram. Saved as an edit of this song (kept when
 * the analyser runs again); "Otomatis" removes the edit there.
 */
@Composable
internal fun ChordPicker(song: SongChords, view: ChordView, seg: ChordSegment, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val user = view.user
    val shown = view.shown(seg)?.shape
    val key = view.shapeKeyAt(seg.startMs)
    var root by remember(seg) { mutableIntStateOf(shown?.root ?: key?.tonic ?: 0) }
    var quality by remember(seg) { mutableStateOf(shown?.quality ?: Quality.MAJ) }
    var none by remember(seg) { mutableStateOf(seg.chord == null) }
    val edited = ChordEdits.editedAt(user.edits, (seg.startMs + seg.endMs) / 2)
    val c = Au.colors
    val accent = chordColor(c.text)
    val buttons =
        buildList {
            add(DialogButton(stringResource(R.string.chord_cancel)) {})
            if (edited) add(DialogButton(stringResource(R.string.chord_edit_auto)) { ChordEngine.clearEdit(context, song.songId, seg.startMs, seg.endMs) })
            add(
                DialogButton(stringResource(R.string.chord_save), main = true) {
                    val chord = if (none) null else view.fromShape(Chord(root, quality))
                    ChordEngine.edit(context, song.songId, ChordEdit(seg.startMs, seg.endMs, chord))
                },
            )
        }
    AuDialog(title = stringResource(R.string.chord_edit_title), buttons = buttons, onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            // the preview
            Row(Modifier.fillMaxWidth().height(96.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                val picked = Chord(root, quality)
                Text(
                    if (none) stringResource(R.string.chord_none) else Music.sheetName(picked, key),
                    style = TextStyle(fontFamily = Au.type.title.fontFamily, fontSize = if (none) 20.sp else 34.sp, fontWeight = FontWeight.Bold),
                    color = if (none) c.muted else accent,
                )
                if (!none) {
                    Spacer(Modifier.width(20.dp))
                    ChordDiagram(picked, c.text, accent, Modifier.size(72.dp, 88.dp))
                }
            }
            Label(stringResource(R.string.chord_edit_root))
            for (row in 0 until 2) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 0 until 6) {
                        val pc = Music.pc((key?.tonic ?: 0) + row * 6 + i)
                        Choice(Music.SHARP_NAMES[pc], selected = !none && root == pc, modifier = Modifier.weight(1f)) {
                            root = pc
                            none = false
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Label(stringResource(R.string.chord_edit_kind))
            val kinds = Quality.entries
            for (row in 0 until 2) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 0 until 5) {
                        val k = row * 5 + i
                        if (k < kinds.size) {
                            val q = kinds[k]
                            Choice(Music.sheetName(Chord(root, q), key), selected = !none && quality == q, modifier = Modifier.weight(1f)) {
                                quality = q
                                none = false
                            }
                        } else {
                            Choice("–", selected = none, modifier = Modifier.weight(1f)) { none = true }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = Au.type.caption, color = Au.colors.muted, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
}

@Composable
private fun Choice(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Au.colors
    Box(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) c.text else c.text.copy(alpha = 0.08f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Au.type.chip.copy(fontSize = 13.sp), color = if (selected) c.background else c.text, maxLines = 1, textAlign = TextAlign.Center)
    }
}
