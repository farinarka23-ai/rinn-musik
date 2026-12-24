package com.auvalys.music.feature.chord

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.PlayerSlots
import com.auvalys.music.feature.lyrics.LyricsChords

/**
 * Chord (synced guitar chords): the chords of the playing song found on the phone from its audio, shown over the
 * synced lyrics or in a chord panel, with transposition, capo, simplification and hand edits per song. The guitar
 * button sits in the player's title row while the lyrics show.
 */
object ChordFeature : Feature {
    override val id = "chord"

    override fun onAppStart(context: Context, graph: AppGraph) {
        LyricsChords.hook = ChordHook
        PlayerSlots.lyricsTool = { _, tint -> ChordToggle(tint) }
    }
}
