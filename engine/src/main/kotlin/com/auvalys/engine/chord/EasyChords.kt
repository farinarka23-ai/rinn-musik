package com.auvalys.engine.chord

/**
 * The easy versions, as Indonesian chord sheets offer them, computed from our own analysis (nothing is read from any
 * chord site).
 *
 * - "Mudah, ikut lagu" ([choose]): easy shapes played WITH a capo, so they sound right with the recording. Every capo
 *   0-7 is scored by how easy its shapes are to finger ([weight]: open chords 1, F 0.9 (a basic chord in Indonesian
 *   lessons), Bm 0.75, every other barre chord 0.25), half by the share of the music's time and half by the share of
 *   chord changes; then the habits of chord sheets like Chordtela: no capo gets [NO_CAPO_BONUS], shapes in C (or Am)
 *   [C_BONUS], shapes in G (or Em) [G_BONUS], and a capo above 5 loses [HIGH_CAPO] per fret. So a song in D with Bm
 *   in it plays as capo 2 with C shapes (Dm G C G/B Am F, as Chordtela writes "Penjaga Hati"), a song in A with F#m as
 *   capo 2 with G shapes, a song in E with B and C#m as capo 4 with C shapes; songs whose chords are open anyway (G C D
 *   Em, D G A, A D E, C F G Am) stay without a capo.
 * - "Tanpa capo (kunci C)" ([toC]): the song moved to C major (A minor for minor songs) with no capo, the way chord
 *   sheets print it, for singing on your own (it does not match the recording's pitch).
 * - In both, every chord is played as its major or minor triad (7, maj7, m7, dim and aug become the triad, as a
 *   beginner plays them); the open sus shapes chord sheets use stay (Csus4, Dsus4, Dsus2, Asus4, Asus2, Esus4; beta 29,
 *   Chordtela writes "C..Csus4..C"; other sus chords become the triad), and the four open slash shapes keep their bass
 *   (G/B, C/E, D/F#, Am/G). The original version keeps everything.
 * - The easy version counts as available when at least [ENOUGH] of the time and of the changes land on shapes of
 *   weight [PLAYABLE] or more (open chords, F, Bm).
 */
object EasyChords {
    const val ENOUGH = 0.75
    const val PLAYABLE = 0.75
    const val NO_CAPO_BONUS = 0.03
    const val C_BONUS = 0.03
    const val G_BONUS = 0.015
    const val HIGH_CAPO = 0.05

    /** The shapes' key: C (or Am), G (or Em), or another one. */
    enum class Family { C, G, OTHER }

    private fun c(root: Int, q: Quality = Quality.MAJ, bass: Int = -1) = Chord(root, q, bass)

    /** Triads with an open shape (no barre). */
    private val OPEN =
        setOf(c(0), c(2), c(4), c(7), c(9), c(9, Quality.MIN), c(2, Quality.MIN), c(4, Quality.MIN))


    /** Sus chords with an open shape that chord sheets write: Csus4, Dsus4, Dsus2, Asus4, Asus2, Esus4. */
    private val OPEN_SUS =
        setOf(c(0, Quality.SUS4), c(2, Quality.SUS4), c(2, Quality.SUS2), c(9, Quality.SUS4), c(9, Quality.SUS2), c(4, Quality.SUS4))

    /** Slash chords with an easy open shape: G/B, C/E, D/F#, Am/G. */
    private val OPEN_SLASH = setOf(c(7, Quality.MAJ, 11), c(0, Quality.MAJ, 4), c(2, Quality.MAJ, 6), c(9, Quality.MIN, 7))

    /** The easy form of a shape: its major or minor triad; open sus shapes stay, the four open slash shapes keep their bass. */
    fun easyShape(shape: Chord): Chord {
        val plain = Chord(shape.root, shape.quality)
        if (plain in OPEN_SUS) return plain
        val triad = Chord(shape.root, shape.quality.simple, shape.bass)
        if (triad.bass >= 0 && triad in OPEN_SLASH) return triad
        return Chord(shape.root, shape.quality.simple)
    }

    /** How easy a shape is to finger: 1 open, 0.9 F, 0.75 Bm, 0.25 any other barre chord (judged on its triad). */
    fun weight(shape: Chord): Double {
        val triad = Chord(shape.root, shape.quality.simple)
        return when (triad) {
            in OPEN -> 1.0
            c(5) -> 0.9
            c(11, Quality.MIN) -> 0.75
            else -> 0.25
        }
    }

    /** One way to play the song: capo, shapes' key family, score, shares of time and changes on playable shapes. */
    data class Choice(val capo: Int, val family: Family, val score: Double, val playableTime: Double, val playableChanges: Double) {
        val available: Boolean get() = playableTime >= ENOUGH && playableChanges >= ENOUGH
    }

    /** The family of the shapes' key ([key] as it sounds, moved by [shift]). */
    fun familyOf(key: Key?, shift: Int): Family {
        val k = key?.transposed(shift) ?: return Family.OTHER
        return when {
            !k.minor && k.tonic == 0 || k.minor && k.tonic == 9 -> Family.C
            !k.minor && k.tonic == 7 || k.minor && k.tonic == 4 -> Family.G
            else -> Family.OTHER
        }
    }

    /**
     * Scores [segments] (as heard, moved by [shift] semitones to the shapes) at [capo]: how easy the shapes are, plus
     * the chord-sheet preferences when [key] (as heard, after the transposition) is known.
     */
    fun score(segments: List<ChordSegment>, shift: Int, capo: Int = 0, key: Key? = null): Choice {
        val family = familyOf(key, -capo)
        val chords = segments.filter { it.chord != null && it.endMs > it.startMs }
        if (chords.isEmpty()) return Choice(capo, family, 0.0, 0.0, 0.0)
        var time = 0.0
        var weighted = 0.0
        var playable = 0.0
        var weightedChanges = 0.0
        var playableChanges = 0
        for (s in chords) {
            val w = weight(easyShape(s.chord!!.transposed(shift)))
            val d = (s.endMs - s.startMs).toDouble()
            time += d
            weighted += d * w
            if (w >= PLAYABLE) playable += d
            weightedChanges += w
            if (w >= PLAYABLE) playableChanges++
        }
        val n = chords.size
        var score = 0.5 * weighted / time + 0.5 * weightedChanges / n
        score +=
            when (family) {
                Family.C -> C_BONUS
                Family.G -> G_BONUS
                Family.OTHER -> 0.0
            }
        if (capo == 0) score += NO_CAPO_BONUS
        if (capo > 5) score -= HIGH_CAPO * (capo - 5)
        return Choice(capo, family, score, playable / time, playableChanges.toDouble() / n)
    }

    /** "Mudah, ikut lagu": the capo; [key] is the song's key after the transposition (null = unknown). */
    fun choose(segments: List<ChordSegment>, transpose: Int, key: Key? = null): Choice {
        val all = (0..7).map { capo -> score(segments, transpose - capo, capo, key) }
        val best = all.maxOf { it.score }
        // equal scores: the C family first, then G, then the lowest capo
        return all.filter { it.score >= best - 1e-9 }.sortedWith(compareBy({ it.family.ordinal }, { it.capo })).first()
    }

    /** "Tanpa capo (kunci C)": the semitones that move the song from [key] to C major (A minor), from -5 to +6. */
    fun toC(key: Key): Int {
        val target = if (key.minor) 9 else 0
        val d = Music.pc(target - key.tonic)
        return if (d > 6) d - 12 else d
    }

    /** A chord of [durationMs] counts as quick (shown with a leading dash) when it is shorter than 0.9 of a beat. */
    fun quick(durationMs: Long, bpm: Double): Boolean {
        val beat = if (bpm in 30.0..300.0) 60_000.0 / bpm else 500.0
        return durationMs < 0.9 * beat
    }
}
