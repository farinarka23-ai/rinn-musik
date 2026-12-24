package com.auvalys.music.feature.chord

import android.content.Context
import android.util.Log
import com.auvalys.engine.chord.Chord
import com.auvalys.engine.chord.ChordAnalysis
import com.auvalys.engine.chord.ChordEdit
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.playback.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Chord settings. Key names are permanent. */
object ChordPrefs {
    /** Chord mode in the lyrics view (the guitar button). */
    val Mode = Pref.bool("chord_mode", false)

    /** The one-time note about automatic chords was shown. */
    val NoteSeen = Pref.bool("chord_note_seen", false)
}

/**
 * Which chords are shown: the easy version played with a capo so it sounds like the recording ("Mudah, ikut lagu"),
 * the song moved to C (or Am) without a capo ("Tanpa capo (kunci C)"), or the chords as analysed ("Versi asli").
 */
enum class ChordVersion { EASY, KEY_C, ORIGINAL }

/**
 * What the user set for one song: transposition, capo, simplification, chords changed by hand, and the version picked
 * ([version] null = automatic: the easy version when it is available, else the original). [capoManual]: the capo was
 * set by hand in the easy version (otherwise the easy version chooses it).
 */
data class ChordUser(
    val transpose: Int = 0,
    val capo: Int = 0,
    val simplify: Boolean = false,
    val edits: List<ChordEdit> = emptyList(),
    val version: ChordVersion? = null,
    val capoManual: Boolean = false,
)

/**
 * Chords per song in the app's files (folder files/chord, outside the database so its schema stays as it is): the
 * analysis of a song ("<name>.a.json", replaced when a newer analyser runs again) and what the user set for it
 * ("<name>.u.json", never touched by the analyser). At most [MAX_ANALYSES] analyses are kept, the oldest go first.
 * Files are read and written on a worker thread.
 */
internal object ChordStore {
    private const val TAG = "AuvalysChord"
    private const val MAX_ANALYSES = 600
    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(context: Context): File = File(context.applicationContext.filesDir, "chord")

    /** A file name from a song id: its safe characters plus the hash of the whole id. */
    private fun name(songId: String): String {
        val safe = songId.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(48)
        return safe + "-" + Integer.toHexString(songId.hashCode())
    }

    fun loadAnalysis(context: Context, songId: String): ChordAnalysis? =
        AtomicFiles.read(File(dir(context), name(songId) + ".a.json"))?.let { ChordAnalysis.fromJson(it) }

    fun saveAnalysis(context: Context, songId: String, analysis: ChordAnalysis) {
        runCatching {
            val d = dir(context)
            AtomicFiles.write(File(d, name(songId) + ".a.json"), analysis.toJson())
            trim(d)
        }.onFailure { Log.w(TAG, "saving the chords of $songId failed", it) }
    }

    fun loadUser(context: Context, songId: String): ChordUser {
        val text = AtomicFiles.read(File(dir(context), name(songId) + ".u.json")) ?: return ChordUser()
        return runCatching { json.decodeFromString(StoredUser.serializer(), text).toUser() }.getOrDefault(ChordUser())
    }

    fun saveUser(context: Context, songId: String, user: ChordUser) {
        runCatching {
            val f = File(dir(context), name(songId) + ".u.json")
            if (user == ChordUser()) {
                f.delete()
            } else {
                AtomicFiles.write(f, json.encodeToString(StoredUser.serializer(), StoredUser.of(user)))
            }
        }.onFailure { Log.w(TAG, "saving the chord settings of $songId failed", it) }
    }

    private fun trim(d: File) {
        val all = d.listFiles { f -> f.name.endsWith(".a.json") } ?: return
        if (all.size <= MAX_ANALYSES) return
        all.sortedBy { it.lastModified() }.take(all.size - MAX_ANALYSES).forEach { it.delete() }
        AtomicFiles.sweep(d)
    }

    @Serializable
    private class StoredEdit(val start: Long, val end: Long, val chord: String = "")

    @Serializable
    private class StoredUser(
        val transpose: Int = 0,
        val capo: Int = 0,
        val simplify: Boolean = false,
        val edits: List<StoredEdit> = emptyList(),
        /** "easy", "keyc", "original" or "" (automatic). */
        val version: String = "",
        val capoManual: Boolean = false,
    ) {
        fun toUser() =
            ChordUser(
                transpose = transpose.coerceIn(-11, 11),
                capo = capo.coerceIn(0, 7),
                simplify = simplify,
                edits = edits.filter { it.end > it.start }.map { ChordEdit(it.start, it.end, if (it.chord.isEmpty()) null else Chord.ofKey(it.chord)) },
                version = when (version) {
                    "easy" -> ChordVersion.EASY
                    "keyc" -> ChordVersion.KEY_C
                    "original" -> ChordVersion.ORIGINAL
                    else -> null
                },
                capoManual = capoManual,
            )

        companion object {
            fun of(u: ChordUser) =
                StoredUser(
                    u.transpose,
                    u.capo,
                    u.simplify,
                    u.edits.map { StoredEdit(it.startMs, it.endMs, it.chord?.key() ?: "") },
                    when (u.version) {
                        ChordVersion.EASY -> "easy"
                        ChordVersion.KEY_C -> "keyc"
                        ChordVersion.ORIGINAL -> "original"
                        null -> ""
                    },
                    u.capoManual,
                )
        }
    }
}
