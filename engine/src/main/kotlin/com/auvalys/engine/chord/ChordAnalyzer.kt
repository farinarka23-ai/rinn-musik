package com.auvalys.engine.chord

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * The analysis of one song: its chords over time, its key (and the key at each point, for songs that change key),
 * its tuning and tempo. [version] is the analyser that made it: a newer analyser runs again over older results.
 */
data class ChordAnalysis(
    val version: Int,
    val durationMs: Long,
    val key: Key?,
    /** Key changes: (start ms, key), the first at 0. */
    val keySpans: List<Pair<Long, Key>>,
    /** Cents away from A = 440 Hz (-50..50). */
    val tuningCents: Int,
    val bpm: Double,
    val segments: List<ChordSegment>,
) {
    /** The key in force at [ms]. */
    fun keyAt(ms: Long): Key? {
        var k = key
        for ((start, key) in keySpans) if (start <= ms) k = key else break
        return k
    }

    fun toJson(): String = JSON.encodeToString(Stored.serializer(), Stored.of(this))

    companion object {
        /** Bump when the analyser changes so stored results are made again. */
        const val VERSION = 3

        /** The version of a quick result for part of the song, shown while the whole song is analysed. */
        const val PROVISIONAL = 0

        private val JSON = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): ChordAnalysis? = runCatching { JSON.decodeFromString(Stored.serializer(), text).toAnalysis() }.getOrNull()
    }

    /** The stored form: chords as "root:QUALITY:bass" (empty = no chord), keys as 0..23. */
    @Serializable
    internal class Stored(
        val v: Int,
        val dur: Long,
        val key: Int = -1,
        val keyStarts: List<Long> = emptyList(),
        val keys: List<Int> = emptyList(),
        val tuning: Int = 0,
        val bpm: Double = 0.0,
        val starts: List<Long> = emptyList(),
        val ends: List<Long> = emptyList(),
        val chords: List<String> = emptyList(),
    ) {
        fun toAnalysis(): ChordAnalysis? {
            if (starts.size != ends.size || starts.size != chords.size || keyStarts.size != keys.size) return null
            val segs = starts.indices.map { ChordSegment(starts[it], ends[it], if (chords[it].isEmpty()) null else Chord.ofKey(chords[it])) }
            return ChordAnalysis(
                version = v,
                durationMs = dur,
                key = if (key in 0..23) Key.ofIndex(key) else null,
                keySpans = keyStarts.indices.filter { keys[it] in 0..23 }.map { keyStarts[it] to Key.ofIndex(keys[it]) },
                tuningCents = tuning,
                bpm = bpm,
                segments = segs,
            )
        }

        companion object {
            fun of(a: ChordAnalysis) =
                Stored(
                    v = a.version,
                    dur = a.durationMs,
                    key = a.key?.index ?: -1,
                    keyStarts = a.keySpans.map { it.first },
                    keys = a.keySpans.map { it.second.index },
                    tuning = a.tuningCents,
                    bpm = a.bpm,
                    starts = a.segments.map { it.startMs },
                    ends = a.segments.map { it.endMs },
                    chords = a.segments.map { it.chord?.key() ?: "" },
                )
        }
    }
}

/**
 * Recognises the chords of a song from its decoded audio. Feed mono samples (any rate, -1..1) with [push] as they are
 * decoded, then call [finish]. Nothing of the audio is kept: memory stays at a few MB for a long song. Not thread safe.
 * [startMs]: where in the song the first sample sits (a part of the song analysed on its own; its times are moved by it).
 */
class ChordAnalyzer(sampleRate: Int, private val startMs: Long = 0) {
    private val extractor = FeatureExtractor(sampleRate)

    /** Seconds of audio pushed so far. */
    val seconds: Double get() = extractor.seconds

    fun push(mono: FloatArray, count: Int = mono.size) {
        extractor.push(mono, count)
    }

    /** The result; [provisional] marks a quick look at part of the song (version [ChordAnalysis.PROVISIONAL], never stored). */
    fun finish(provisional: Boolean = false): ChordAnalysis {
        val f = extractor.finish()
        val a = analyse(f)
        if (startMs == 0L && !provisional) return a
        return a.copy(
            version = if (provisional) ChordAnalysis.PROVISIONAL else a.version,
            durationMs = a.durationMs + startMs,
            keySpans = a.keySpans.map { (t, k) -> (t + startMs) to k },
            segments = a.segments.map { it.copy(startMs = it.startMs + startMs, endMs = it.endMs + startMs) },
        )
    }

    internal fun analyse(f: ChordFeatures): ChordAnalysis {
        val beats = BeatTracker.track(f.onset, f.onsetRate, f.onsetStart, f.seconds)
        val r = ChordRecognizer().recognize(f, beats.times)
        return ChordAnalysis(
            version = ChordAnalysis.VERSION,
            durationMs = (f.seconds * 1000).toLong(),
            key = r.key,
            keySpans = r.keySpans,
            tuningCents = (f.tuning * 100).roundToInt(),
            bpm = beats.bpm,
            segments = r.segments,
        )
    }
}
