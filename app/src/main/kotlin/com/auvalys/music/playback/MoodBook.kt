package com.auvalys.music.playback

import android.content.Context
import android.util.Log
import com.auvalys.engine.mood.MoodMeter
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The songs' moods for shuffle (FEATURES 14.10): what the [MoodMeter] measured while a song played, stored per song
 * id in `files/song_mood.tsv` (not in the database, whose schema must not change); [MixBook] falls back to the title's
 * guess. Measuring happens once per song; the sums run on the audio thread, the rest on one background thread here.
 */
internal object MoodBook {
    private const val TAG = "MoodBook"
    private const val FILE = "song_mood.tsv"
    private const val MAX = 20_000

    private val worker =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mood").apply { priority = Thread.MIN_PRIORITY } }

    /** Song id to energy x 1000 (insertion order = oldest first). Guarded by itself. */
    private val energies = LinkedHashMap<String, Int>()
    private var file: File? = null
    private var saving: ScheduledFuture<*>? = null

    /** Loads the stored moods (once; quietly empty when the file is missing or broken). */
    fun init(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, FILE)
        file = f
        worker.execute {
            val loaded = LinkedHashMap<String, Int>()
            runCatching {
                if (f.exists()) {
                    f.forEachLine { line ->
                        val tab = line.indexOf('\t')
                        if (tab <= 0) return@forEachLine
                        val v = line.substring(tab + 1).substringBefore('\t').toIntOrNull() ?: return@forEachLine
                        loaded[line.substring(0, tab)] = v.coerceIn(0, 1000)
                    }
                }
            }.onFailure { Log.w(TAG, "mood file unreadable", it) }
            synchronized(energies) {
                // anything measured while loading wins
                val fresh = HashMap(energies)
                energies.clear()
                energies.putAll(loaded)
                energies.putAll(fresh)
            }
        }
    }

    /** True when the song was measured before (it is not measured again). */
    fun measured(id: String): Boolean = synchronized(energies) { energies.containsKey(id) }

    /** The measured energy, or null. */
    fun measuredEnergy(id: String): Float? = synchronized(energies) { energies[id] }?.let { it / 1000f }

    /** Hands a finished (or stopped) measurement over: the result is worked out and stored off the audio thread. */
    fun learn(id: String?, meter: MoodMeter?) {
        if (id.isNullOrEmpty() || meter == null || !meter.enough) return
        worker.execute {
            val mood = runCatching { meter.result() }.getOrNull() ?: return@execute
            synchronized(energies) {
                energies.remove(id)
                energies[id] = (mood.energy * 1000).toInt().coerceIn(0, 1000)
                while (energies.size > MAX) energies.remove(energies.keys.first())
            }
            Log.d(TAG, "learned $id energy ${"%.2f".format(mood.energy)} bpm ${mood.bpm.toInt()} pulse ${"%.2f".format(mood.pulse)}")
            saveSoon()
        }
    }

    private fun saveSoon() {
        if (saving?.isDone == false) return
        saving = worker.schedule({ save() }, 5, TimeUnit.SECONDS)
    }

    private fun save() {
        val f = file ?: return
        val text =
            synchronized(energies) {
                buildString(energies.size * 20) { for ((k, v) in energies) append(k).append('\t').append(v).append('\n') }
            }
        runCatching {
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }.onFailure { Log.w(TAG, "mood file not saved", it) }
    }
}
