package com.auvalys.engine.chord

/**
 * A guitar chord shape in standard tuning. [frets] has one entry per string from the low E to the high e: -1 = not
 * played (x), 0 = open (o), n = fret n. [barre] is the fret a finger lays across [barreFrom]..[barreTo] (string
 * indices), or 0 for none.
 */
class GuitarShape(val frets: IntArray, val barre: Int = 0, val barreFrom: Int = -1, val barreTo: Int = -1) {
    init {
        require(frets.size == 6)
    }

    /** Lowest fretted fret (open and muted strings left out), 0 when every played string is open. */
    val minFret: Int get() = frets.filter { it > 0 }.minOrNull() ?: 0

    val maxFret: Int get() = frets.maxOrNull()?.coerceAtLeast(0) ?: 0

    /** First fret drawn in a five-fret diagram: 1 (with the nut) when the shape fits frets 1-5. */
    val baseFret: Int get() = if (maxFret <= 5) 1 else minFret

    /** Pitch classes of the played strings, low to high. */
    fun notes(): List<Int> = frets.indices.filter { frets[it] >= 0 }.map { Music.pc(GuitarShapes.OPEN[it] + frets[it]) }

    /** The dots a diagram draws: (string, fret) of each fretted string not covered by the barre. */
    fun dots(): List<Pair<Int, Int>> = frets.indices.filter { frets[it] > 0 && !(barre > 0 && frets[it] == barre && it in barreFrom..barreTo) }.map { it to frets[it] }

    override fun toString(): String = frets.joinToString("") { if (it < 0) "x" else if (it > 9) "($it)" else it.toString() }
}

/**
 * Standard shapes: the usual open chords where players use them, and for everything else a barre shape moved up the
 * neck (the E-form with the root on the low E string, or the A-form with the root on the A string, whichever sits
 * lower). Slash chords move the lowest note to the asked bass when a nearby fret allows it.
 */
object GuitarShapes {
    /** Pitch classes of the open strings E A D G B e. */
    val OPEN = intArrayOf(4, 9, 2, 7, 11, 4)

    private fun s(text: String): IntArray = IntArray(6) { i -> if (text[i] == 'x') -1 else text[i] - '0' }

    /** Open-position shapes players learn first (root pitch class, quality) -> frets. */
    private val OPEN_SHAPES: Map<Pair<Int, Quality>, IntArray> =
        mapOf(
            (0 to Quality.MAJ) to s("x32010"),
            (0 to Quality.DOM7) to s("x32310"),
            (0 to Quality.MAJ7) to s("x32000"),
            (0 to Quality.SUS2) to s("x30033"),
            (0 to Quality.SUS4) to s("x33011"),
            (0 to Quality.AUG) to s("x32110"),
            (2 to Quality.MAJ) to s("xx0232"),
            (2 to Quality.MIN) to s("xx0231"),
            (2 to Quality.DOM7) to s("xx0212"),
            (2 to Quality.MAJ7) to s("xx0222"),
            (2 to Quality.MIN7) to s("xx0211"),
            (2 to Quality.SUS2) to s("xx0230"),
            (2 to Quality.SUS4) to s("xx0233"),
            (2 to Quality.DIM) to s("xx0131"),
            (2 to Quality.AUG) to s("xx0332"),
            (4 to Quality.SUS2) to s("024400"),
            (5 to Quality.MAJ7) to s("xx3210"),
            (5 to Quality.SUS2) to s("xx3011"),
            (7 to Quality.MAJ) to s("320003"),
            (7 to Quality.DOM7) to s("320001"),
            (7 to Quality.MAJ7) to s("320002"),
            (7 to Quality.SUS2) to s("300033"),
            (7 to Quality.SUS4) to s("330013"),
            (7 to Quality.AUG) to s("321003"),
            (11 to Quality.DOM7) to s("x21202"),
            (11 to Quality.MIN7) to s("x20202"),
        )

    /** Movable forms: offsets from the root fret, root on the low E string (E-form). -1 = not played. */
    private val E_FORM: Map<Quality, IntArray> =
        mapOf(
            Quality.MAJ to intArrayOf(0, 2, 2, 1, 0, 0),
            Quality.MIN to intArrayOf(0, 2, 2, 0, 0, 0),
            Quality.DOM7 to intArrayOf(0, 2, 0, 1, 0, 0),
            Quality.MAJ7 to intArrayOf(0, 2, 1, 1, 0, 0),
            Quality.MIN7 to intArrayOf(0, 2, 0, 0, 0, 0),
            Quality.SUS4 to intArrayOf(0, 2, 2, 2, 0, 0),
            Quality.DIM to intArrayOf(0, 1, 2, 0, -1, -1),
            Quality.AUG to intArrayOf(0, -1, 2, 1, 1, -1),
        )

    /** Root on the A string (A-form), the low E not played. */
    private val A_FORM: Map<Quality, IntArray> =
        mapOf(
            Quality.MAJ to intArrayOf(-1, 0, 2, 2, 2, 0),
            Quality.MIN to intArrayOf(-1, 0, 2, 2, 1, 0),
            Quality.DOM7 to intArrayOf(-1, 0, 2, 0, 2, 0),
            Quality.MAJ7 to intArrayOf(-1, 0, 2, 1, 2, 0),
            Quality.MIN7 to intArrayOf(-1, 0, 2, 0, 1, 0),
            Quality.SUS2 to intArrayOf(-1, 0, 2, 2, 0, 0),
            Quality.SUS4 to intArrayOf(-1, 0, 2, 2, 3, 0),
            Quality.DIM to intArrayOf(-1, 0, 1, 2, 1, -1),
            Quality.AUG to intArrayOf(-1, 0, 3, 2, 2, -1),
        )

    /** Root on the D string (D-form, four strings): used when the E- and A-forms would sit high on the neck. */
    private val D_FORM: Map<Quality, IntArray> =
        mapOf(
            Quality.MAJ to intArrayOf(-1, -1, 0, 2, 3, 2),
            Quality.MIN to intArrayOf(-1, -1, 0, 2, 3, 1),
            Quality.DOM7 to intArrayOf(-1, -1, 0, 2, 1, 2),
            Quality.MAJ7 to intArrayOf(-1, -1, 0, 2, 2, 2),
            Quality.MIN7 to intArrayOf(-1, -1, 0, 2, 1, 1),
            Quality.SUS2 to intArrayOf(-1, -1, 0, 2, 3, 0),
            Quality.SUS4 to intArrayOf(-1, -1, 0, 2, 3, 3),
            Quality.DIM to intArrayOf(-1, -1, 0, 1, 3, 1),
            Quality.AUG to intArrayOf(-1, -1, 0, 3, 3, 2),
        )

    /** The shape for [chord]: the open shape when there is one, else the lower movable form; slash basses applied when possible. */
    fun shapeFor(chord: Chord): GuitarShape {
        val base = baseShape(chord.root, chord.quality)
        if (chord.bass < 0 || chord.bass == chord.root) return base
        return withBass(base, chord) ?: base
    }

    /** Without a slash bass. */
    fun baseShape(root: Int, quality: Quality): GuitarShape {
        OPEN_SHAPES[root to quality]?.let { return GuitarShape(it.copyOf()) }
        return movable(root, quality)
    }

    /**
     * The movable form with the lower root fret among the E- and A-forms (E-form on ties); the four-string D-form when
     * it sits at least three frets lower (high E- and A-forms, and sus2 chords that have no E-form).
     */
    fun movable(root: Int, quality: Quality): GuitarShape {
        val e = E_FORM[quality]?.let { form(it, Music.pc(root - OPEN[0]), 0) }
        val a = A_FORM[quality]?.let { form(it, Music.pc(root - OPEN[1]), 1) }
        val d = D_FORM.getValue(quality).let { form(it, Music.pc(root - OPEN[2]), 2) }
        val ea =
            when {
                e == null -> a!!
                a == null -> e
                e.second <= a.second -> e
                else -> a
            }
        return if (d.second + 3 <= ea.second) d.first else ea.first
    }

    /** Places [offsets] with the root at [rootFret]; a barre covers the strings on the root fret when there are two or more. */
    private fun form(offsets: IntArray, rootFret: Int, rootString: Int): Pair<GuitarShape, Int> {
        val frets = IntArray(6) { if (offsets[it] < 0) -1 else offsets[it] + rootFret }
        if (rootFret == 0) return GuitarShape(frets) to 0
        val onRoot = (rootString until 6).filter { offsets[it] == 0 }
        if (onRoot.size < 2) return GuitarShape(frets) to rootFret
        return GuitarShape(frets, rootFret, onRoot.min(), onRoot.max()) to rootFret
    }

    /**
     * Moves the lowest note to the chord's bass: on the low E or the A string, within reach of the other fingers
     * (open, or at most three frets from the shape), with the strings below it muted. Null when no such fret exists.
     */
    private fun withBass(base: GuitarShape, chord: Chord): GuitarShape? {
        val played = base.frets.indices.filter { base.frets[it] >= 0 }
        val lowest = played.firstOrNull() ?: return null
        val fretted = base.frets.filter { it > 0 }
        val lo = fretted.minOrNull() ?: 0
        val hi = fretted.maxOrNull() ?: 0
        for (string in 0..1) {
            if (string > lowest + 1) break
            // the strings above the new bass must still hold the chord: keep them as they are
            val f = Music.pc(chord.bass - OPEN[string])
            val reach = f == 0 || (f >= 1 && f <= 5 && (fretted.isEmpty() || (maxOf(hi, f) - minOf(lo, f) <= 3)))
            if (!reach) continue
            val frets = base.frets.copyOf()
            for (i in 0 until string) frets[i] = -1
            frets[string] = f
            // a string between the new bass and the old lowest note that is not played stays muted
            if (string == 0 && lowest > 1) frets[1] = -1
            // the barre must not have to cover the changed bass string at another fret
            var barre = base.barre
            var from = base.barreFrom
            val to = base.barreTo
            if (barre > 0 && string >= from && f != barre) {
                from = string + 1
                if (from > to) barre = 0
            }
            val shape = GuitarShape(frets, barre, if (barre > 0) from else -1, if (barre > 0) to else -1)
            val notes = shape.notes()
            if (notes.firstOrNull() != chord.bass) continue
            val tones = chord.tones.toSet() + chord.bass
            if (notes.all { it in tones } && chord.root in notes) return shape
        }
        return null
    }
}
