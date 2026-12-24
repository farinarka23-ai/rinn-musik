package com.auvalys.engine.chord

/*
 * Chords as the app shows them: twelve roots, nine qualities, an optional bass note, keys, names with sharps or flats
 * that follow the key, transposition, capo and the beginner simplification. Pitch classes are 0 = C .. 11 = B.
 */

/** The chord qualities the analyser can tell apart, with their intervals above the root (semitones). */
enum class Quality(val suffix: String, val intervals: IntArray) {
    MAJ("", intArrayOf(0, 4, 7)),
    MIN("m", intArrayOf(0, 3, 7)),
    DOM7("7", intArrayOf(0, 4, 7, 10)),
    MAJ7("maj7", intArrayOf(0, 4, 7, 11)),
    MIN7("m7", intArrayOf(0, 3, 7, 10)),
    SUS2("sus2", intArrayOf(0, 2, 7)),
    SUS4("sus4", intArrayOf(0, 5, 7)),
    DIM("dim", intArrayOf(0, 3, 6)),
    AUG("aug", intArrayOf(0, 4, 8)),
    ;

    /** Reduced to a major or minor triad ("Sederhanakan"). */
    val simple: Quality
        get() =
            when (this) {
                MIN, MIN7, DIM -> MIN
                else -> MAJ
            }

    val isTriad: Boolean get() = this == MAJ || this == MIN

    companion object {
        fun ofKey(key: String): Quality? = entries.firstOrNull { it.name == key }
    }
}

/**
 * A chord: [root] pitch class, [quality], and [bass] = the pitch class of a slash bass ("G/B"), or -1 for the root in
 * the bass.
 */
data class Chord(val root: Int, val quality: Quality, val bass: Int = -1) {
    init {
        require(root in 0..11) { "root $root" }
        require(bass in -1..11) { "bass $bass" }
    }

    /** Pitch classes of the chord's notes. */
    val tones: IntArray get() = IntArray(quality.intervals.size) { (root + quality.intervals[it]) % 12 }

    fun transposed(semitones: Int): Chord = Chord(Music.pc(root + semitones), quality, if (bass < 0) -1 else Music.pc(bass + semitones))

    /** Major / minor triad without a slash bass. */
    fun simplified(): Chord = Chord(root, quality.simple)

    /** Stored form: "root:QUALITY:bass", e.g. "7:MAJ:11" for G/B. */
    fun key(): String = "$root:${quality.name}:$bass"

    companion object {
        fun ofKey(key: String): Chord? {
            val p = key.split(':')
            if (p.size != 3) return null
            val root = p[0].toIntOrNull() ?: return null
            val q = Quality.ofKey(p[1]) ?: return null
            val bass = p[2].toIntOrNull() ?: return null
            if (root !in 0..11 || bass !in -1..11) return null
            return Chord(root, q, bass)
        }
    }
}

/** A key: [tonic] pitch class, major or [minor]. */
data class Key(val tonic: Int, val minor: Boolean) {
    init {
        require(tonic in 0..11)
    }

    fun transposed(semitones: Int): Key = Key(Music.pc(tonic + semitones), minor)

    /** The major key with the same notes (C for A minor). */
    val relativeMajor: Int get() = if (minor) Music.pc(tonic + 3) else tonic

    /** Index 0..23: majors 0..11, minors 12..23. */
    val index: Int get() = tonic + if (minor) 12 else 0

    companion object {
        fun ofIndex(i: Int): Key = Key(i % 12, i >= 12)
    }
}

/** One stretch of the song with one chord ([chord] null = no chord). Times in ms of the audio. */
data class ChordSegment(val startMs: Long, val endMs: Long, val chord: Chord?)

object Music {
    fun pc(x: Int): Int = ((x % 12) + 12) % 12

    private val LETTERS = charArrayOf('C', 'D', 'E', 'F', 'G', 'A', 'B')
    private val LETTER_PC = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MAJOR_STEPS = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR_STEPS = intArrayOf(0, 2, 3, 5, 7, 8, 10)

    /** Plain names of the twelve pitch classes with sharps and with flats. */
    val SHARP_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val FLAT_NAMES = arrayOf("C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B")

    /** How each key's tonic is written: majors prefer Db, Eb, F#, Ab, Bb; minors C#, Eb, F#, G#, Bb. */
    private val MAJOR_TONIC = arrayOf("C", "Db", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private val MINOR_TONIC = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "G#", "A", "Bb", "B")

    /** Major keys whose signature has flats (F, Bb, Eb, Ab, Db). */
    private val FLAT_MAJORS = setOf(5, 10, 3, 8, 1)

    /** True when the key is written with flats (its relative major is F, Bb, Eb, Ab or Db). */
    fun flatKey(key: Key): Boolean = key.relativeMajor in FLAT_MAJORS

    /** The name of the key's tonic ("F#", "Bb"). */
    fun tonicName(key: Key): String = if (key.minor) MINOR_TONIC[key.tonic] else MAJOR_TONIC[key.tonic]

    /** "G", "Em", "Bb", "F#m". */
    fun keyName(key: Key): String = tonicName(key) + if (key.minor) "m" else ""

    /**
     * The name of pitch class [pc] in [key]: notes of the scale take the key's letters; the others are written as the
     * usual altered degree (major: #1, b3, #4, b6, b7; minor: b2, #3, #4, #6, #7), and names that would need E#, B#,
     * Cb, Fb or double signs fall back to the plain sharp or flat name the key leans to. Without a key: sharps.
     */
    fun noteName(pc: Int, key: Key?): String {
        val p = pc(pc)
        if (key == null) return SHARP_NAMES[p]
        val tonic = tonicName(key)
        val tonicLetter = LETTERS.indexOf(tonic[0])
        val steps = if (key.minor) MINOR_STEPS else MAJOR_STEPS
        val rel = pc(p - key.tonic)
        // the scale degree (0..6) the pitch class is written on in this key
        var degree = steps.indexOf(rel)
        if (degree < 0) {
            degree =
                if (!key.minor) {
                    when (rel) {
                        1 -> 0
                        3 -> 2
                        6 -> 3
                        8 -> 5
                        else -> 6
                    }
                } else {
                    when (rel) {
                        1 -> 1
                        4 -> 2
                        6 -> 3
                        9 -> 5
                        else -> 6
                    }
                }
        }
        val letter = (tonicLetter + degree) % 7
        // how far the plain letter is from the wanted pitch class decides the sign
        val diff = pc(p - LETTER_PC[letter]).let { if (it > 6) it - 12 else it }
        val name =
            when (diff) {
                0 -> LETTERS[letter].toString()
                1 -> LETTERS[letter] + "#"
                -1 -> LETTERS[letter] + "b"
                else -> null
            }
        val odd = name == null || name == "E#" || name == "B#" || name == "Cb" || name == "Fb"
        if (odd) return if (flatKey(key)) FLAT_NAMES[p] else SHARP_NAMES[p]
        return name!!
    }

    /**
     * Chord-sheet naming as Indonesian chord sheets write it: roots always with sharps (C#m, D#, G#, A#), a slash bass in
     * the key's own spelling (F#/Bb).
     */
    fun sheetName(chord: Chord, key: Key?): String {
        val base = SHARP_NAMES[chord.root] + chord.quality.suffix
        return if (chord.bass < 0 || chord.bass == chord.root) base else base + "/" + noteName(chord.bass, key)
    }

    /** A key as chord sheets write it ("D#", "G#m"). */
    fun sheetKeyName(key: Key): String = SHARP_NAMES[key.tonic] + if (key.minor) "m" else ""

    /** "Am", "G/B", "Fmaj7", "Bbsus4". */
    fun chordName(chord: Chord, key: Key?): String {
        val base = noteName(chord.root, key) + chord.quality.suffix
        return if (chord.bass < 0 || chord.bass == chord.root) base else base + "/" + noteName(chord.bass, key)
    }

    /**
     * What a player sees for an analysed chord: [transpose] semitones moved, then written as the shape played with a
     * capo on fret [capo] (the sounding chord is [transpose]d only), optionally simplified to a triad.
     */
    fun shown(chord: Chord, transpose: Int, capo: Int, simplify: Boolean): Shown {
        val c = if (simplify) chord.simplified() else chord
        val sounding = c.transposed(transpose)
        val shape = sounding.transposed(-capo)
        return Shown(sounding, shape)
    }

    /** The analysed chord that a shape picked by the user stands for (inverse of [shown], without simplifying). */
    fun fromShape(shape: Chord, transpose: Int, capo: Int): Chord = shape.transposed(capo - transpose)

    /** A chord as heard ([sounding]) and as fingered with the capo ([shape]); equal without a capo. */
    data class Shown(val sounding: Chord, val shape: Chord)
}
