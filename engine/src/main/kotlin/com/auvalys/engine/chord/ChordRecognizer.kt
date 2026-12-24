package com.auvalys.engine.chord

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Chord labels from [ChordFeatures] and beats:
 * 1. every beat gets the average treble and bass chroma of the frames inside it;
 * 2. each beat is compared with a template per chord (12 roots x 9 qualities) that models the notes with their first
 *    harmonics; the bass note adds weight to the chord whose root it is; quiet beats favour "no chord";
 * 3. a first Viterbi pass (chords only) gives rough labels, from which the key is followed through the song (a key
 *    change needs a long stretch of evidence);
 * 4. a second Viterbi pass uses the key: chords of the key are likely, others less so, and staying on a chord costs
 *    nothing while changing costs a fixed penalty;
 * 5. very short pieces are merged, chord changes are moved to the best frame near the beat, and a bass note that is
 *    clearly another chord tone becomes a slash chord ("G/B").
 */
internal class ChordRecognizer(private val p: Params = Params()) {
    data class Params(
        /** Strength of each next harmonic in the templates. */
        val harmonicDecay: Double = 0.6,
        val harmonics: Int = 6,
        /** Weight of the root and of the seventh in the templates (the other notes 1). */
        val rootWeight: Double = 1.5,
        val seventhWeight: Double = 0.6,
        /** Correlation handicap of a seventh chord when a whole piece is checked for its seventh. */
        val seventhBias: Double = -0.03,
        /** How much the bass note counts next to the treble correlation. */
        val bassWeight: Double = 0.22,
        /** Emission sharpness (log-likelihood per unit of correlation). */
        val beta: Double = 14.0,
        /** Chance to keep the chord from one beat to the next. */
        val stay: Double = 0.82,
        /** Correlation a beat needs to beat "no chord". */
        val noChord: Double = 0.18,
        /** Penalty (ln units) for a key change in the key pass. */
        val keySwitch: Double = 24.0,
        /** Correlation handicap per quality (sevenths, sus, dim, aug need clearer evidence than triads). */
        val qualityBias: DoubleArray = doubleArrayOf(0.0, 0.0, -0.03, -0.035, -0.03, -0.12, -0.11, -0.08, -0.11),
    )

    class Result(
        val segments: List<ChordSegment>,
        val keySpans: List<Pair<Long, Key>>,
        val key: Key?,
    )

    private val q = Quality.entries
    private val states = 12 * q.size + 1
    private val noState = states - 1

    /** Centred, unit-length templates [state][12]. */
    private val templates: Array<DoubleArray> = Array(12 * q.size) { s -> template(s / q.size, q[s % q.size]) }

    private fun template(root: Int, quality: Quality): DoubleArray {
        val t = DoubleArray(12)
        for ((k, iv) in quality.intervals.withIndex()) {
            // the root is usually doubled (bass, low voices), the seventh is one voice
            var a = if (iv == 0) p.rootWeight else if (k == 3) p.seventhWeight else 1.0
            for (h in 1..p.harmonics) {
                val semis = Math.round(12 * ln(h.toDouble()) / ln(2.0)).toInt()
                t[(root + iv + semis) % 12] += a
                a *= p.harmonicDecay
            }
        }
        return centred(t)
    }

    private fun centred(x: DoubleArray): DoubleArray {
        val m = x.average()
        val c = DoubleArray(12) { x[it] - m }
        var n = 0.0
        for (v in c) n += v * v
        n = sqrt(n)
        if (n > 1e-12) for (i in 0 until 12) c[i] /= n
        return c
    }

    fun recognize(f: ChordFeatures, beatsIn: DoubleArray): Result {
        val seconds = f.seconds
        val beats = beatsIn.filter { it < seconds - 0.05 }.toMutableList()
        if (beats.isEmpty() || beats[0] > 0.05) beats.add(0, 0.0)
        val bounds = DoubleArray(beats.size + 1) { if (it < beats.size) beats[it] else seconds }
        val nb = beats.size
        if (nb == 0 || f.frames == 0) return Result(emptyList(), emptyList(), null)

        // 1. beat chroma
        val bt = Array(nb) { DoubleArray(12) }
        val bb = Array(nb) { DoubleArray(12) }
        val be = DoubleArray(nb)
        val bw = DoubleArray(nb)
        val loudFrame = medianEnergy(f)
        val quietFrames = IntArray(nb)
        val allFrames = IntArray(nb)
        for (fr in 0 until f.frames) {
            val t = f.frameTime(fr)
            val i = beatOf(bounds, t)
            if (i < 0) continue
            val w = min(t - bounds[i], bounds[i + 1] - t).coerceAtLeast(0.0) + 0.02
            for (c in 0 until 12) {
                bt[i][c] += w * f.treble[fr * 12 + c]
                bb[i][c] += w * f.bass[fr * 12 + c]
            }
            be[i] += w * f.energy[fr]
            bw[i] += w
            allFrames[i]++
            if (f.energy[fr] < QUIET * loudFrame) quietFrames[i]++
        }
        for (i in 0 until nb) {
            if (bw[i] > 0) {
                be[i] /= bw[i]
            } else {
                // a beat shorter than a frame step: take the nearest frame
                val fr = ((0.5 * (bounds[i] + bounds[i + 1]) - f.frameStart) * f.frameRate).toInt().coerceIn(0, f.frames - 1)
                for (c in 0 until 12) {
                    bt[i][c] = f.treble[fr * 12 + c].toDouble()
                    bb[i][c] = f.bass[fr * 12 + c].toDouble()
                }
                be[i] = f.energy[fr].toDouble()
            }
        }
        val loud = be.sorted()[nb / 2].coerceAtLeast(1e-12)

        // 2. emissions (correlation units)
        val em = Array(nb) { DoubleArray(states) }
        for (i in 0 until nb) {
            val x = centredRaw(bt[i])
            val bmax = bb[i].max()
            val bsum = bb[i].sum()
            val tsum = bt[i].sum()
            val bassOk = bmax > 0 && bsum > 0.05 * tsum
            for (s in 0 until states - 1) {
                val root = s / q.size
                var e = 0.0
                if (x != null) {
                    val tpl = templates[s]
                    for (c in 0 until 12) e += x[c] * tpl[c]
                }
                if (bassOk) e += p.bassWeight * (bassFit(bb[i], bmax, s) - 0.5)
                e += p.qualityBias[s % q.size]
                em[i][s] = e
            }
            val quiet = be[i] < QUIET * loud || x == null || allFrames[i] > 0 && quietFrames[i] * 2 > allFrames[i]
            em[i][noState] = if (quiet) 3.0 else p.noChord
        }

        // 3. pass one without a key (triads more likely than the rest), then the key path
        val flat = DoubleArray(states) { s -> if (s == noState) ln(0.3) else ln(QUALITY_PRIOR[s % q.size]) }
        val first = viterbi(em, null) { _ -> flat }
        val keyPath = keyPath(first)
        relativeMode(keyPath, first, bounds)
        val priors = Array(24) { k -> keyPrior(Key.ofIndex(k)) }
        val stays = meter(first)
        val second = viterbi(em, stays) { i -> priors[keyPath[i]] }

        // 4. segments over beats, short pieces merged, boundaries refined
        val segs = ArrayList<IntArray>() // [startBeat, endBeatExclusive, state]
        var start = 0
        for (i in 1..nb) {
            if (i == nb || second[i] != second[start]) {
                segs += intArrayOf(start, i, second[start])
                start = i
            }
        }
        mergeShort(segs, bounds, em)
        bassAbsorb(segs, bb)
        for (seg in segs) seg[2] = seventh(f, seg[2], bounds[seg[0]], bounds[seg[1]])
        val times = DoubleArray(segs.size + 1)
        for (k in segs.indices) times[k] = bounds[segs[k][0]]
        times[segs.size] = seconds
        for (k in 1 until segs.size) times[k] = refine(f, times[k], segs[k - 1][2], segs[k][2], bounds, segs[k][0])

        // 5. slash basses, then the result in ms
        val out = ArrayList<ChordSegment>()
        for (k in segs.indices) {
            val s = segs[k][2]
            val chord = if (s == noState) null else slash(Chord(s / q.size, q[s % q.size]), bb, segs[k][0], segs[k][1])
            val a = (times[k] * 1000).toLong()
            val b = (times[k + 1] * 1000).toLong()
            if (b <= a) continue
            if (out.isNotEmpty() && out.last().chord == chord) {
                out[out.size - 1] = out.last().copy(endMs = b)
            } else {
                out += ChordSegment(a, b, chord)
            }
        }
        val beatS = (1 until bounds.size).map { bounds[it] - bounds[it - 1] }.sorted().let { if (it.isEmpty()) 0.5 else it[it.size / 2] }
        // under three quarters of a beat (at least 350, at most 450 ms) is a passing note, not a chord to play
        dropTiny(out, (0.75 * beatS * 1000).toLong().coerceIn(350L, 450L))
        bassAbsorbFinal(out, f, beatS)
        val spans = ArrayList<Pair<Long, Key>>()
        for (i in 0 until nb) if (i == 0 || keyPath[i] != keyPath[i - 1]) spans += (bounds[i] * 1000).toLong() to Key.ofIndex(keyPath[i])
        // the song's key: the one that lasts longest
        val total = DoubleArray(24)
        for (i in 0 until nb) if (first[i] != noState) total[keyPath[i]] += bounds[i + 1] - bounds[i]
        val main = total.indices.maxByOrNull { total[it] }?.takeIf { total[it] > 0 }?.let { Key.ofIndex(it) }
        return Result(out, spans, main)
    }

    private fun beatOf(bounds: DoubleArray, t: Double): Int {
        if (t < bounds[0] || t >= bounds[bounds.size - 1]) return -1
        var lo = 0
        var hi = bounds.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (bounds[mid] <= t) lo = mid else hi = mid - 1
        }
        return lo
    }

    /**
     * How well the bass of a beat fits chord [state], 0..1: the strongest of its notes in the bass, the root counting
     * fully, the third 0.8, the fifth 0.6, the seventh 0.5 (so D/F# stays a D and does not turn into an F# chord).
     */
    private fun bassFit(bass: DoubleArray, max: Double, state: Int): Double {
        val root = state / q.size
        val iv = q[state % q.size].intervals
        var best = 0.0
        for ((k, v) in iv.withIndex()) {
            val w = when {
                v == 0 -> 1.0
                k == 1 -> 0.8
                k == 2 -> 0.6
                else -> 0.5
            }
            val x = w * bass[(root + v) % 12] / max
            if (x > best) best = x
        }
        return best
    }

    /** Centred, unit-length copy of [x], or null when it is (nearly) flat or silent. */
    private fun centredRaw(x: DoubleArray): DoubleArray? {
        val m = x.average()
        val c = DoubleArray(12) { x[it] - m }
        var n = 0.0
        for (v in c) n += v * v
        n = sqrt(n)
        val scale = x.sum()
        if (scale <= 1e-9 || n < 1e-6 * scale) return null
        for (i in 0 until 12) c[i] /= n
        return c
    }

    /**
     * Chords change mostly at the start of a bar: the beat (of four) where the rough labels change most often is taken
     * as the bar start. The chance to keep the chord is then lower on that beat, a little lower half a bar later and
     * higher on the other beats. Null when the labels show no such pattern.
     */
    private fun meter(labels: IntArray): DoubleArray? {
        val counts = IntArray(4)
        var total = 0
        for (i in 1 until labels.size) {
            if (labels[i] != labels[i - 1]) {
                counts[i % 4]++
                total++
            }
        }
        if (total < 8) return null
        val phase = counts.indices.maxByOrNull { counts[it] }!!
        // no clear bar start: keep one chance for every beat
        if (counts[phase] < 0.4 * total) return null
        return DoubleArray(labels.size) { i ->
            when ((i - phase + 4) % 4) {
                0 -> 0.7
                2 -> 0.85
                else -> 0.95
            }
        }
    }

    /** Viterbi over beats; [prior] gives ln P(chord) per beat for a change into it, [stays] the chance to keep the chord per beat. */
    private fun viterbi(em: Array<DoubleArray>, stays: DoubleArray?, prior: (Int) -> DoubleArray): IntArray {
        val n = em.size
        var prev = DoubleArray(states) { s -> p.beta * em[0][s] + prior(0)[s] }
        val back = Array(n) { IntArray(states) }
        for (i in 1 until n) {
            val pr = prior(i)
            val keep = stays?.get(i) ?: p.stay
            val stayL = ln(keep)
            val changeL = ln(1 - keep)
            // best and second best previous state, for "best other than s" in O(1)
            var b1 = -1
            var b2 = -1
            for (s in 0 until states) {
                if (b1 < 0 || prev[s] > prev[b1]) {
                    b2 = b1
                    b1 = s
                } else if (b2 < 0 || prev[s] > prev[b2]) {
                    b2 = s
                }
            }
            val cur = DoubleArray(states)
            for (s in 0 until states) {
                val other = if (b1 != s) b1 else b2
                val stay = prev[s] + stayL
                val move = prev[other] + changeL + pr[s]
                if (stay >= move) {
                    cur[s] = stay
                    back[i][s] = s
                } else {
                    cur[s] = move
                    back[i][s] = other
                }
                cur[s] += p.beta * em[i][s]
            }
            prev = cur
        }
        val path = IntArray(n)
        var s = prev.indices.maxByOrNull { prev[it] } ?: noState
        for (i in n - 1 downTo 0) {
            path[i] = s
            s = back[i][s]
        }
        return path
    }

    /**
     * The key at every beat from rough chord labels: each beat votes with ln P(chord | key); the first and the last
     * chord of the song count extra for keys whose tonic chord they are; changing key costs [Params.keySwitch].
     */
    private fun keyPath(labels: IntArray): IntArray {
        val n = labels.size
        // raw ln weights: the tables of major and minor keys are compared with each other as they are
        val priors = Array(24) { k -> keyPrior(Key.ofIndex(k), normalise = false) }
        val firstChord = labels.indexOfFirst { it != noState }
        val lastChord = labels.indexOfLast { it != noState }
        val ev = Array(n) { i ->
            DoubleArray(24) { k ->
                val s = labels[i]
                if (s == noState) {
                    0.0
                } else {
                    var v = priors[k][s]
                    val key = Key.ofIndex(k)
                    val tonicChord = s / q.size == key.tonic && q[s % q.size].simple == (if (key.minor) Quality.MIN else Quality.MAJ)
                    if (tonicChord && (i == firstChord || i == lastChord)) v += 2.5
                    v
                }
            }
        }
        var prev = ev[0].copyOf()
        val back = Array(n) { IntArray(24) }
        for (i in 1 until n) {
            var best = 0
            for (k in 1 until 24) if (prev[k] > prev[best]) best = k
            val cur = DoubleArray(24)
            for (k in 0 until 24) {
                val stay = prev[k]
                val move = prev[best] - p.keySwitch
                if (stay >= move) {
                    cur[k] = stay + ev[i][k]
                    back[i][k] = k
                } else {
                    cur[k] = move + ev[i][k]
                    back[i][k] = best
                }
            }
            prev = cur
        }
        val path = IntArray(n)
        var k = prev.indices.maxByOrNull { prev[it] } ?: 0
        for (i in n - 1 downTo 0) {
            path[i] = k
            k = back[i][k]
        }
        return path
    }

    /**
     * A major key and its relative minor share their chords; which of the two a stretch is in is decided by its tonic
     * chords: how long the major tonic (I) and the minor tonic (i, helped by the minor key's own V major) sound, and
     * which of them opens and closes the stretch.
     */
    private fun relativeMode(keyPath: IntArray, labels: IntArray, bounds: DoubleArray) {
        var a = 0
        while (a < keyPath.size) {
            var b = a
            while (b < keyPath.size && keyPath[b] == keyPath[a]) b++
            val key = Key.ofIndex(keyPath[a])
            val major = if (key.minor) Music.pc(key.tonic + 3) else key.tonic
            val minor = Music.pc(major + 9)
            var majorScore = 0.0
            var minorScore = 0.0
            var firstChord = -1
            var lastChord = -1
            for (i in a until b) {
                val st = labels[i]
                if (st == noState) continue
                if (firstChord < 0) firstChord = i
                lastChord = i
                val root = st / q.size
                val simple = q[st % q.size].simple
                val len = bounds[i + 1] - bounds[i]
                if (root == major && simple == Quality.MAJ) majorScore += len
                if (root == minor && simple == Quality.MIN) minorScore += len
                // E major in A minor (the dominant of the minor key) is no chord of C major
                if (root == Music.pc(minor + 7) && simple == Quality.MAJ) minorScore += 0.5 * len
            }
            val span = (bounds[b] - bounds[a]).coerceAtLeast(1e-6)
            for (i in listOf(firstChord, lastChord)) {
                if (i < 0) continue
                val root = labels[i] / q.size
                val simple = q[labels[i] % q.size].simple
                if (root == major && simple == Quality.MAJ) majorScore += 0.08 * span
                if (root == minor && simple == Quality.MIN) minorScore += 0.08 * span
            }
            val chosen = if (minorScore > majorScore) Key(minor, true) else Key(major, false)
            for (i in a until b) keyPath[i] = chosen.index
            a = b
        }
    }

    /** ln P(chord | key) for every state, normalised over the states unless [normalise] is false. */
    fun keyPrior(key: Key, normalise: Boolean = true): DoubleArray {
        val w = DoubleArray(states)
        for (s in 0 until states - 1) w[s] = KeyWeights.weight(Music.pc(s / q.size - key.tonic), q[s % q.size], key.minor)
        w[noState] = 0.3
        val sum = if (normalise) w.sum() else 1.0
        return DoubleArray(states) { ln(w[it] / sum) }
    }

    /**
     * Merges pieces shorter than 0.45 s or one beat of a fast song into the neighbour that fits them better (by the
     * summed emissions of their beats); "no chord" pieces under 1 s inside the music go too.
     */
    private fun mergeShort(segs: ArrayList<IntArray>, bounds: DoubleArray, em: Array<DoubleArray>) {
        var changed = true
        while (changed && segs.size > 1) {
            changed = false
            var worst = -1
            var worstLen = Double.MAX_VALUE
            for (k in segs.indices) {
                val len = bounds[segs[k][1]] - bounds[segs[k][0]]
                val limit = if (segs[k][2] == noState && k > 0 && k < segs.size - 1) 1.0 else 0.45
                if (len < limit && len < worstLen) {
                    worst = k
                    worstLen = len
                }
            }
            if (worst < 0) break
            val seg = segs[worst]
            fun fit(state: Int): Double {
                var v = 0.0
                for (i in seg[0] until seg[1]) v += em[i][state]
                return v
            }
            val left = if (worst > 0) segs[worst - 1] else null
            val right = if (worst < segs.size - 1) segs[worst + 1] else null
            val intoLeft = when {
                left == null -> false
                right == null -> true
                else -> fit(left[2]) >= fit(right[2])
            }
            if (intoLeft) {
                left!![1] = seg[1]
            } else {
                right!![0] = seg[0]
            }
            segs.removeAt(worst)
            // neighbours with the same chord become one
            var k = 1
            while (k < segs.size) {
                if (segs[k][2] == segs[k - 1][2]) {
                    segs[k - 1][1] = segs[k][1]
                    segs.removeAt(k)
                } else {
                    k++
                }
            }
            changed = true
        }
    }

    /**
     * Moves the change from chord [a] to chord [b] near [t] (within half a beat either way) to the frame boundary
     * where the frames before fit [a] and the frames after fit [b] best.
     */
    private fun refine(f: ChordFeatures, t: Double, a: Int, b: Int, bounds: DoubleArray, beat: Int): Double {
        if (a == noState && b == noState) return t
        if (a == noState || b == noState) return energyEdge(f, t, rising = a == noState, bounds, beat)
        val beatLen = (bounds[(beat + 1).coerceAtMost(bounds.size - 1)] - bounds[(beat - 1).coerceAtLeast(0)]) / 2
        val reach = (beatLen / 2).coerceIn(0.08, 0.4)
        val lo = ((t - reach - f.frameStart) * f.frameRate).toInt().coerceAtLeast(0)
        val hi = ((t + reach - f.frameStart) * f.frameRate).toInt().coerceAtMost(f.frames - 1)
        if (hi - lo < 2) return t
        val fa = DoubleArray(hi - lo + 1)
        val fb = DoubleArray(hi - lo + 1)
        for (fr in lo..hi) {
            val x = centredRaw(DoubleArray(12) { f.treble[fr * 12 + it].toDouble() }) ?: continue
            var va = 0.0
            var vb = 0.0
            for (c in 0 until 12) {
                va += x[c] * templates[a][c]
                vb += x[c] * templates[b][c]
            }
            fa[fr - lo] = va
            fb[fr - lo] = vb
        }
        // split before frame j: frames lo..j-1 to a, j..hi to b
        var best = t
        var bestV = Double.NEGATIVE_INFINITY
        for (j in lo + 1..hi) {
            var v = 0.0
            for (fr in lo..hi) v += if (fr < j) fa[fr - lo] else fb[fr - lo]
            // the change sits between the centres of frames j-1 and j
            val at = 0.5 * (f.frameTime(j - 1) + f.frameTime(j))
            if (v > bestV + 1e-9) {
                bestV = v
                best = at
            }
        }
        // stay on the beat unless the frames say clearly otherwise
        var onBeat = 0.0
        for (fr in lo..hi) onBeat += if (f.frameTime(fr) < t) fa[fr - lo] else fb[fr - lo]
        return if (bestV - onBeat > 0.15) best else t
    }

    private fun medianEnergy(f: ChordFeatures): Double = f.energy.copyOf().also { it.sort() }[f.frames / 2].toDouble().coerceAtLeast(1e-12)

    /**
     * Where the music starts ([rising]) or stops near [t] (within a beat): the first loud frame after a quiet one, or
     * the last loud frame, judged against the song's median frame energy.
     */
    private fun energyEdge(f: ChordFeatures, t: Double, rising: Boolean, bounds: DoubleArray, beat: Int): Double {
        val loud = medianEnergy(f)
        val beatLen = bounds[(beat + 1).coerceAtMost(bounds.size - 1)] - bounds[beat.coerceAtLeast(0)]
        val reach = beatLen.coerceIn(0.2, 1.2)
        val lo = ((t - reach - f.frameStart) * f.frameRate).toInt().coerceAtLeast(0)
        val hi = ((t + reach - f.frameStart) * f.frameRate).toInt().coerceAtMost(f.frames - 1)
        if (hi <= lo) return t
        val limit = 0.1 * loud
        if (rising) {
            for (fr in lo..hi) {
                // a frame reaches half a window to each side: the sound began about where the first loud window ends
                if (f.energy[fr] >= limit) return (f.frameTime(fr) + 0.25 * WINDOW_S).coerceIn(t - reach, t + reach)
            }
        } else {
            for (fr in hi downTo lo) {
                if (f.energy[fr] >= limit) return (f.frameTime(fr) - 0.25 * WINDOW_S).coerceIn(t - reach, t + reach)
            }
        }
        return t
    }

    /**
     * Over a whole piece the chroma is steadier than per beat: a major or minor piece is checked again against its
     * seventh chords (7 and maj7, or m7), and a seventh chord against its triad.
     */
    private fun seventh(f: ChordFeatures, state: Int, from: Double, to: Double): Int {
        if (state == noState) return state
        val root = state / q.size
        val family =
            when (q[state % q.size]) {
                Quality.MAJ, Quality.DOM7, Quality.MAJ7 -> listOf(Quality.MAJ, Quality.DOM7, Quality.MAJ7)
                Quality.MIN, Quality.MIN7 -> listOf(Quality.MIN, Quality.MIN7)
                else -> return state
            }
        val x = DoubleArray(12)
        val bass = DoubleArray(12)
        for (fr in 0 until f.frames) {
            val t = f.frameTime(fr)
            if (t < from || t >= to) continue
            for (c in 0 until 12) {
                x[c] += f.treble[fr * 12 + c]
                bass[c] += f.bass[fr * 12 + c]
            }
        }
        val xc = centredRaw(x) ?: return state
        val low = bass.indices.maxByOrNull { bass[it] }?.takeIf { bass[it] > 0 } ?: root
        var best = state
        var bestV = Double.NEGATIVE_INFINITY
        for (cand in family) {
            val st = root * q.size + cand.ordinal
            var v = if (cand.isTriad) 0.0 else p.seventhBias
            // a seventh that is only the third or fifth harmonic of another bass note (F# over the B of G/B) needs more
            if (!cand.isTriad && low != root) {
                val sev = Music.pc(root + cand.intervals[3])
                if (sev == Music.pc(low + 7) || sev == Music.pc(low + 4)) v -= 0.06
            }
            for (c in 0 until 12) v += xc[c] * templates[st][c]
            if (v > bestV) {
                bestV = v
                best = st
            }
        }
        return best
    }

    /**
     * A piece whose bass belongs to a neighbouring chord joins that chord (analyser 3, after the owner compared
     * "Penjaga Hati" with Chordtela: a beat of F#m before an A where the bass stays on A and only the voice sings F#,
     * a beat of D over an A bass before an A, a D over a B bass before Bm7). The neighbour (the next chord first) has
     * another root; with b = the bass of that root in the piece and o = the bass of the piece's own root, either
     * - the piece is short (at most two beats) and b >= o while sharing at least two notes with that chord, or
     *   b >= 1.5 o (the voice or a passing note on top, as chord sheets write it), or
     * - that root is not one of the piece's notes, the chord holds every note of the piece (D over B is Bm7) and
     *   b >= 0.8 o;
     * and b is at least a quarter of the piece's bass.
     */
    internal fun bassAbsorb(segs: ArrayList<IntArray>, bb: Array<DoubleArray>) {
        var k = 0
        while (k < segs.size) {
            val seg = segs[k]
            val s = seg[2]
            if (s == noState) {
                k++
                continue
            }
            val sum = DoubleArray(12)
            for (i in seg[0] until seg[1]) for (c in 0 until 12) sum[c] += bb[i][c]
            val total = sum.sum()
            val root = s / q.size
            if (total <= 0.0) {
                k++
                continue
            }
            val chord = Chord(root, q[s % q.size])
            val short = seg[1] - seg[0] <= 2
            fun fits(n: Int): Boolean {
                if (n !in segs.indices) return false
                val ns = segs[n][2]
                return ns != noState && joins(chord, sum, total, short, Chord(ns / q.size, q[ns % q.size]))
            }
            val into = if (fits(k + 1)) k + 1 else if (fits(k - 1)) k - 1 else -1
            if (into < 0) {
                k++
                continue
            }
            if (into == k + 1) {
                segs[k + 1][0] = seg[0]
                segs.removeAt(k)
            } else {
                segs[k - 1][1] = seg[1]
                segs.removeAt(k)
            }
            // the joined piece may now meet a piece of the same chord
            var j = 1
            while (j < segs.size) {
                if (segs[j][2] == segs[j - 1][2]) {
                    segs[j - 1][1] = segs[j][1]
                    segs.removeAt(j)
                } else {
                    j++
                }
            }
            k = maxOf(0, k - 1)
        }
    }

    /** The rule of [bassAbsorb] for one piece ([sum] = its bass per pitch class, [short] = two beats or less) and one neighbour. */
    private fun joins(chord: Chord, sum: DoubleArray, total: Double, short: Boolean, other: Chord): Boolean {
        if (other.root == chord.root || total <= 0.0) return false
        val b = sum[other.root]
        val o = sum[chord.root]
        if (b < 0.25 * total) return false
        val tones = chord.tones.toSet()
        val otherTones = other.tones.toSet()
        val shared = tones.count { it in otherTones }
        val quick = short && ((b >= o && shared >= 2) || b >= 1.5 * o)
        val inside = other.root !in tones && otherTones.containsAll(tones) && b >= 0.8 * o
        return quick || inside
    }

    /**
     * [bassAbsorb] once more on the finished pieces, with the bass of their exact frames: moving the changes to the
     * best frame can leave a short piece whose bass now clearly belongs to its neighbour. [beatS] is a typical beat.
     */
    internal fun bassAbsorbFinal(out: ArrayList<ChordSegment>, f: ChordFeatures, beatS: Double) {
        var k = 0
        while (k < out.size) {
            val seg = out[k]
            val chord = seg.chord
            if (chord == null) {
                k++
                continue
            }
            val sum = DoubleArray(12)
            for (fr in 0 until f.frames) {
                val t = f.frameTime(fr) * 1000
                if (t < seg.startMs || t >= seg.endMs) continue
                for (c in 0 until 12) sum[c] += f.bass[fr * 12 + c]
            }
            val total = sum.sum()
            val short = seg.endMs - seg.startMs <= 2.2 * beatS * 1000
            fun fits(n: Int): Boolean = n in out.indices && out[n].chord != null && joins(Chord(chord.root, chord.quality), sum, total, short, out[n].chord!!.let { Chord(it.root, it.quality) })
            val into = if (fits(k + 1)) k + 1 else if (fits(k - 1)) k - 1 else -1
            if (into < 0) {
                k++
                continue
            }
            if (into == k + 1) out[k + 1] = out[k + 1].copy(startMs = seg.startMs) else out[k - 1] = out[k - 1].copy(endMs = seg.endMs)
            out.removeAt(k)
            k = maxOf(0, k - 1)
        }
    }

    /**
     * Pieces under [limitMs] (left by moving the changes; 350 ms before analyser 3, now three quarters of a beat within
     * 350-450 ms) go to their neighbour: the one before, else the one after.
     */
    private fun dropTiny(out: ArrayList<ChordSegment>, limitMs: Long = 350) {
        var k = 0
        while (k < out.size && out.size > 1) {
            val s = out[k]
            if (s.endMs - s.startMs >= limitMs) {
                k++
                continue
            }
            if (k > 0) {
                out[k - 1] = out[k - 1].copy(endMs = s.endMs)
                out.removeAt(k)
                // the neighbours may now be the same chord
                if (k < out.size && out[k].chord == out[k - 1].chord) {
                    out[k - 1] = out[k - 1].copy(endMs = out[k].endMs)
                    out.removeAt(k)
                }
            } else {
                out[1] = out[1].copy(startMs = s.startMs)
                out.removeAt(0)
            }
        }
    }

    /**
     * "G/B": over at least two beats the bass is the chord's third or seventh and clearly (twice) stronger than the
     * root. A fifth in the bass is left out: bass lines that alternate root and fifth would show as slash chords.
     */
    private fun slash(chord: Chord, bb: Array<DoubleArray>, from: Int, to: Int): Chord {
        if (to - from < 2) return chord
        val sum = DoubleArray(12)
        for (i in from until to) for (c in 0 until 12) sum[c] += bb[i][c]
        val top = sum.indices.maxByOrNull { sum[it] } ?: return chord
        if (sum[top] <= 0 || top == chord.root) return chord
        val rel = Music.pc(top - chord.root)
        val third = rel == 3 || rel == 4
        val seventh = chord.quality.intervals.size == 4 && rel == chord.quality.intervals[3]
        if (!third && !seventh) return chord
        if (top !in chord.tones) return chord
        return if (sum[top] > 2.0 * sum[chord.root]) chord.copy(bass = top) else chord
    }

    private companion object {
        /** A frame or beat below this share of the song's median energy is quiet. */
        const val QUIET = 0.02

        /** Length of a pitch frame in seconds (2048 samples at about 5.5 kHz). */
        const val WINDOW_S = 0.37

        /** Prior of each quality without a key: MAJ, MIN, 7, maj7, m7, sus2, sus4, dim, aug. */
        val QUALITY_PRIOR = doubleArrayOf(1.0, 1.0, 0.4, 0.25, 0.3, 0.12, 0.15, 0.1, 0.05)
    }
}

/**
 * How likely each chord is in a key, by its root's distance from the tonic and its quality: the key's own chords
 * (I, ii, iii, IV, V, vi in major; i, iv, v, V, bIII, bVI, bVII in minor) high, the usual borrowed and secondary
 * chords in between, everything else low. Values chosen for pop and Indonesian pop; they are relative weights.
 */
internal object KeyWeights {
    private val MAJOR: Map<Quality, DoubleArray> =
        mapOf(
            //                       0     1     2     3     4     5     6     7     8     9    10    11
            Quality.MAJ to doubleArrayOf(1.0, 0.05, 0.2, 0.12, 0.25, 0.9, 0.04, 0.9, 0.2, 0.15, 0.3, 0.06),
            Quality.MIN to doubleArrayOf(0.12, 0.04, 0.7, 0.04, 0.5, 0.25, 0.04, 0.12, 0.04, 0.85, 0.04, 0.06),
            Quality.DOM7 to doubleArrayOf(0.2, 0.03, 0.2, 0.03, 0.25, 0.08, 0.03, 0.6, 0.03, 0.15, 0.1, 0.08),
            Quality.MAJ7 to doubleArrayOf(0.3, 0.03, 0.03, 0.03, 0.03, 0.3, 0.03, 0.04, 0.05, 0.03, 0.06, 0.03),
            Quality.MIN7 to doubleArrayOf(0.03, 0.03, 0.35, 0.03, 0.25, 0.03, 0.03, 0.06, 0.03, 0.3, 0.03, 0.04),
            Quality.SUS2 to doubleArrayOf(0.12, 0.02, 0.06, 0.02, 0.02, 0.12, 0.02, 0.12, 0.02, 0.06, 0.03, 0.02),
            Quality.SUS4 to doubleArrayOf(0.12, 0.02, 0.06, 0.02, 0.03, 0.1, 0.02, 0.15, 0.02, 0.05, 0.03, 0.02),
            Quality.DIM to doubleArrayOf(0.02, 0.04, 0.02, 0.02, 0.02, 0.02, 0.04, 0.02, 0.04, 0.02, 0.02, 0.12),
            Quality.AUG to doubleArrayOf(0.04, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02, 0.04, 0.02, 0.02, 0.02, 0.02),
        )
    private val MINOR: Map<Quality, DoubleArray> =
        mapOf(
            //                       0     1     2     3     4     5     6     7     8     9    10    11
            Quality.MAJ to doubleArrayOf(0.15, 0.1, 0.08, 0.8, 0.04, 0.3, 0.04, 0.8, 0.85, 0.04, 0.85, 0.04),
            Quality.MIN to doubleArrayOf(1.0, 0.04, 0.12, 0.06, 0.04, 0.8, 0.04, 0.45, 0.04, 0.08, 0.06, 0.04),
            Quality.DOM7 to doubleArrayOf(0.12, 0.03, 0.08, 0.06, 0.03, 0.03, 0.03, 0.6, 0.03, 0.03, 0.15, 0.03),
            Quality.MAJ7 to doubleArrayOf(0.03, 0.03, 0.03, 0.3, 0.03, 0.03, 0.03, 0.03, 0.3, 0.03, 0.08, 0.03),
            Quality.MIN7 to doubleArrayOf(0.3, 0.03, 0.06, 0.03, 0.03, 0.25, 0.03, 0.15, 0.03, 0.03, 0.03, 0.03),
            Quality.SUS2 to doubleArrayOf(0.1, 0.02, 0.02, 0.08, 0.02, 0.02, 0.02, 0.08, 0.08, 0.02, 0.08, 0.02),
            Quality.SUS4 to doubleArrayOf(0.1, 0.02, 0.02, 0.06, 0.02, 0.02, 0.02, 0.15, 0.06, 0.02, 0.06, 0.02),
            Quality.DIM to doubleArrayOf(0.02, 0.02, 0.15, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02, 0.12),
            Quality.AUG to doubleArrayOf(0.02, 0.02, 0.02, 0.05, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02, 0.02),
        )

    fun weight(rel: Int, quality: Quality, minor: Boolean): Double = (if (minor) MINOR else MAJOR).getValue(quality)[rel]
}
