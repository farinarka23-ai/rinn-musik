package com.auvalys.engine.temu

import com.auvalys.engine.lyrics.Titles
import com.auvalys.engine.mix.ArtistGraph
import com.auvalys.engine.mix.Lang

/*
 * Titik Temu internals: one member's prepared taste ([Profile]) and the artist links of several snapshots ([Links]).
 * Everything here is order-free: lists are sorted before anything is summed, hash maps are only looked up, never
 * walked, so every phone gets the same numbers from the same snapshots (docs/spec/TITIK-TEMU.md section 5).
 */

/** Artist names to [ArtistGraph.key]s and titles to recording keys, cached for one computation. */
internal class KeyCache {
    private val map = HashMap<String, String>()
    private val cores = HashMap<String, String>()
    private val names = HashMap<String, String>()

    fun key(name: String): String = map.getOrPut(name) { ArtistGraph.key(name) }

    /** [Titles.core] of a title. */
    fun core(title: String): String = cores.getOrPut(title) { Titles.core(title) }

    /** [Titles.normalize] of an artist key. */
    fun normal(key: String): String = names.getOrPut(key) { Titles.normalize(key) }
}

/** The language kernel: 1 for the same language, [NUS] for two languages of Indonesia, else 0. */
internal object LangKernel {
    const val NUS = 0.5
    private val nus = BooleanArray(Lang.entries.size) { Lang.entries[it].nusantara }

    fun k(i: Int, j: Int): Double = if (i == j) 1.0 else if (nus[i] && nus[j]) NUS else 0.0

    /** a K b, summed so that swapping a and b gives the same bits. */
    fun dot(a: DoubleArray, b: DoubleArray): Double {
        var s = 0.0
        for (i in a.indices) {
            s += a[i] * b[i]
            for (j in i + 1 until a.size) {
                val k = k(i, j)
                if (k != 0.0) s += k * (a[i] * b[j] + a[j] * b[i])
            }
        }
        return s
    }

    /** The kernel cosine of two language share vectors, 0..1. */
    fun similarity(a: DoubleArray, b: DoubleArray): Double {
        val n = Math.sqrt(dot(a, a) * dot(b, b))
        return if (n <= 0.0) 0.0 else (dot(a, b) / n).coerceIn(0.0, 1.0)
    }

    /** For each language l, how much of [shares] sits on l or near it (sum of K[l][j] x shares[j]). */
    fun affinity(shares: DoubleArray): DoubleArray = DoubleArray(shares.size) { l -> var s = 0.0; for (j in shares.indices) s += k(l, j) * shares[j]; s }
}

/** Energy histograms: 5 bins at 0, 0.25, 0.5, 0.75, 1, each song spread over the two bins around it. */
internal object EnergyBins {
    const val BINS = 5

    fun add(h: DoubleArray, e: Double, w: Double) {
        val pos = e.coerceIn(0.0, 1.0) * (BINS - 1)
        val lo = minOf(pos.toInt(), BINS - 2)
        val frac = pos - lo
        h[lo] += w * (1 - frac)
        h[lo + 1] += w * frac
    }

    /** The histogram's height at [e] (interpolated). */
    fun at(h: DoubleArray, e: Double): Double {
        val pos = e.coerceIn(0.0, 1.0) * (BINS - 1)
        val lo = minOf(pos.toInt(), BINS - 2)
        val frac = pos - lo
        return h[lo] * (1 - frac) + h[lo + 1] * frac
    }

    /** Overlap of two normalised histograms, 0..1. */
    fun overlap(a: DoubleArray, b: DoubleArray): Double {
        var s = 0.0
        for (i in a.indices) s += minOf(a[i], b[i])
        return s.coerceIn(0.0, 1.0)
    }
}

/** The energy of a song 0..1: its measured or named energy, else its kind's, else null. */
internal fun energyOf(s: TasteSong): Double? = s.e?.let { it.coerceIn(0, 100) / 100.0 } ?: Codes.kind(s.k)?.energy?.toDouble()

/**
 * The recording a song is (for "no duplicate recordings" and shared songs): the title's core (brackets, "Official
 * Video", "Lirik" and " - Slowed" style parts dropped, lower case, letters and digits, [Titles.core]) without a leading
 * or trailing main-artist name, plus the main artist's key. A song without a usable title is its id.
 */
internal fun recordingKey(s: TasteSong, mainKey: String?, keys: KeyCache? = null): String {
    var core = keys?.core(s.t) ?: Titles.core(s.t)
    if (core.isEmpty()) return "#" + s.id
    val main = mainKey.orEmpty()
    val a = keys?.normal(main) ?: Titles.normalize(main)
    if (a.length >= 3 && core.length > a.length + 2) {
        if (core.startsWith(a)) core = core.substring(a.length) else if (core.endsWith(a)) core = core.substring(0, core.length - a.length)
    }
    return "$core|$main"
}

/** One snapshot prepared for matching and mixing. */
internal class Profile(snapshot: TasteSnapshot, keys: KeyCache) {
    /** Each id once, best first (w, then id). */
    val songs: List<TasteSong>

    /** Artist keys of each song (distinct, non-empty, at most 3), parallel to [songs]. */
    val songKeys: List<List<String>>

    /** The recording of each song ([recordingKey]), parallel to [songs]. */
    val recs: List<String>

    /** Each song's language ordinal (-1 unknown) and energy 0..1 (NaN unknown), parallel to [songs]. */
    val songLang: IntArray
    val songEnergy: DoubleArray

    /** The best weight per recording. */
    val recWeight: HashMap<String, Int>

    /** The recordings sorted, and their listening shares ((w/1000)^SONG_FLAT, summing to 1). */
    val recSorted: Array<String>
    val recShare: DoubleArray

    /** The artists' keys sorted, their shares ((w/1000)^ART_FLAT, summing to 1) and liking (w/1000). */
    val artistKeys: Array<String>
    val artistShare: DoubleArray
    val artistLike: HashMap<String, Double>

    /** Related-artist links stated by this snapshot: (artist key, neighbour key, weight 1..100). */
    val edgeFrom: Array<String>
    val edgeTo: Array<String>
    val edgeW: IntArray

    /** Every artist key this snapshot names (artists, links, song artists), sorted, each once. */
    val allKeys: List<String>

    /** Language shares in [Lang] order summing to 1, or null; and their [LangKernel.affinity]. */
    val langs: DoubleArray?
    val langAffinity: DoubleArray?
    val langBest: Double

    /** Normalised energy histogram ([EnergyBins]) of the songs, or null when too few energies are known. */
    val energy: DoubleArray?
    val energyPeak: Double

    /** True when there is nothing to compare (no songs and no artists). */
    val empty: Boolean

    private var indexed: Index? = null

    /** [artistKeys] and the links' ends as positions in the index given to [indexOf] (worked out once per index). */
    var artistIdx = IntArray(0)
        private set
    var edgeA = IntArray(0)
        private set
    var edgeB = IntArray(0)
        private set

    fun indexOf(index: Index) {
        if (indexed === index) return
        artistIdx = IntArray(artistKeys.size) { index.of(artistKeys[it]) }
        edgeA = IntArray(edgeFrom.size) { index.of(edgeFrom[it]) }
        edgeB = IntArray(edgeTo.size) { index.of(edgeTo[it]) }
        indexed = index
    }

    init {
        // songs: each id once (the best copy), best first; the order of the snapshot's list does not matter
        val sorted =
            snapshot.songs.filter { it.id.isNotBlank() }
                .sortedWith(
                    compareByDescending<TasteSong> { it.w }.thenBy { it.id }.thenBy { it.t }.thenBy { it.a.joinToString("\u0001") }
                        .thenBy { it.th.orEmpty() }.thenBy { it.e ?: -1 }.thenBy { it.l.orEmpty() }.thenBy { it.k.orEmpty() },
                )
        val ids = HashSet<String>()
        songs = sorted.filter { ids.add(it.id) }
        songKeys = songs.map { s -> s.a.map(keys::key).filter { it.isNotEmpty() }.distinct().take(3) }
        recs = songs.indices.map { recordingKey(songs[it], songKeys[it].firstOrNull(), keys) }
        songLang = IntArray(songs.size) { Codes.lang(songs[it].l)?.ordinal ?: -1 }
        songEnergy = DoubleArray(songs.size) { energyOf(songs[it]) ?: Double.NaN }
        recWeight = HashMap()
        for (i in songs.indices) recWeight.merge(recs[i], songs[i].w.coerceIn(1, 1000), ::maxOf)
        recSorted = recWeight.keys.sorted().toTypedArray()
        val rq = DoubleArray(recSorted.size) { Math.sqrt(recWeight.getValue(recSorted[it]) / 1000.0) }
        val rqSum = rq.sum()
        recShare = if (rqSum > 0) DoubleArray(rq.size) { rq[it] / rqSum } else rq

        // artists by key (the best weight, links merged by their best weight); from the songs when none are given
        val weight = HashMap<String, Double>()
        val links = HashMap<String, HashMap<String, Int>>()
        for (a in snapshot.artists) {
            val k = keys.key(a.n)
            if (k.isEmpty()) continue
            weight.merge(k, a.w.coerceIn(1, 1000).toDouble(), ::maxOf)
            for (l in a.nb) {
                val lk = keys.key(l.n)
                if (lk.isEmpty() || lk == k) continue
                links.getOrPut(k) { HashMap() }.merge(lk, l.w.coerceIn(1, 100), ::maxOf)
            }
        }
        if (weight.isEmpty()) {
            val sum = HashMap<String, Double>()
            for (i in songs.indices) for ((t, k) in songKeys[i].withIndex()) sum.merge(k, songs[i].w * (if (t == 0) 1.0 else TasteBuilder.LATER_ARTIST), Double::plus)
            val top = sum.values.maxOrNull() ?: 0.0
            if (top > 0) for ((k, v) in sum) weight[k] = (1000.0 * v / top).coerceIn(1.0, 1000.0)
        }
        artistKeys = weight.keys.sorted().toTypedArray()
        val ap = DoubleArray(artistKeys.size) { Math.sqrt(weight.getValue(artistKeys[it]) / 1000.0) }
        val apSum = ap.sum()
        artistShare = if (apSum > 0) DoubleArray(ap.size) { ap[it] / apSum } else ap
        artistLike = HashMap<String, Double>().also { m -> for ((k, v) in weight) m[k] = v / 1000.0 }
        val from = ArrayList<String>()
        val to = ArrayList<String>()
        val w = ArrayList<Int>()
        for (k in links.keys.sorted()) {
            val m = links.getValue(k)
            for (lk in m.keys.sorted()) {
                from += k
                to += lk
                w += m.getValue(lk)
            }
        }
        edgeFrom = from.toTypedArray()
        edgeTo = to.toTypedArray()
        edgeW = w.toIntArray()
        val all = ArrayList<String>(artistKeys.size + to.size + songs.size)
        all.addAll(artistKeys)
        all.addAll(to)
        for (sk in songKeys) all.addAll(sk)
        allKeys = all.sorted().distinct()

        // language shares: as sent, else from the songs' languages
        val lv = DoubleArray(Lang.entries.size)
        for (code in Codes.LANGS) {
            val v = snapshot.langs[code] ?: continue
            if (v.isFinite() && v > 0f) lv[Codes.lang(code)!!.ordinal] += v.toDouble().coerceAtMost(1.0)
        }
        if (lv.sum() <= 0.0) for (s in songs) Codes.lang(s.l)?.let { lv[it.ordinal] += Math.sqrt(s.w / 1000.0) }
        val lsum = lv.sum()
        langs = if (lsum > 0.0) DoubleArray(lv.size) { lv[it] / lsum } else null
        langAffinity = langs?.let(LangKernel::affinity)
        langBest = langAffinity?.maxOrNull() ?: 0.0

        // energy: only when at least 5 songs and a quarter of the listening have one
        val h = DoubleArray(EnergyBins.BINS)
        var known = 0.0
        var total = 0.0
        var count = 0
        for (s in songs) {
            val sw = Math.sqrt(s.w.coerceIn(1, 1000) / 1000.0)
            total += sw
            val e = energyOf(s) ?: continue
            EnergyBins.add(h, e, sw)
            known += sw
            count++
        }
        energy = if (count >= 5 && known >= 0.25 * total && known > 0) DoubleArray(h.size) { h[it] / known } else null
        energyPeak = energy?.maxOrNull() ?: 0.0
        empty = songs.isEmpty() && artistKeys.isEmpty()
    }
}

/** A sorted list of artist keys and their positions; position order = key order, so sums follow the keys. */
internal class Index(val keys: List<String>) {
    private val map = HashMap<String, Int>(keys.size * 2)

    init {
        for ((i, k) in keys.withIndex()) map[k] = i
    }

    val size: Int get() = keys.size

    fun of(key: String): Int = map[key] ?: -1

    companion object {
        /** The index of the sorted union of [profiles]' artist keys. */
        fun of(profiles: List<Profile>): Index {
            if (profiles.size == 1) return Index(profiles[0].allKeys)
            val all = ArrayList<String>()
            for (p in profiles) all.addAll(p.allKeys)
            all.sort()
            val out = ArrayList<String>(all.size)
            for (k in all) if (out.isEmpty() || out.last() != k) out += k
            return Index(out)
        }
    }
}

/** Marks for searches over an [Index] (which artists one search looked at already), reused across searches. */
internal class Stamp(size: Int) {
    val seen = IntArray(size)
    var round = 0
}

/**
 * The related-artist links of some snapshots over an [Index]: every stated link counts both ways, the same link
 * stated twice keeps its stronger weight. [rel] works like [ArtistGraph.rel] on these links: 1 for the same artist,
 * else the stronger of the direct link and 0.85 x the cosine of the two artists' link vectors (artists with the same
 * neighbours are related); -1 when neither artist has links. Kept as sorted arrays (each artist's neighbours in index
 * order), so every phone sums in the same order.
 */
internal class Links(val index: Index, profiles: List<Profile>) {
    private val start: IntArray
    private val nb: IntArray
    private val w: DoubleArray
    private val norm: DoubleArray

    init {
        var e = 0
        for (p in profiles) {
            p.indexOf(index)
            e += p.edgeFrom.size
        }
        // (from, to, 255 - weight) in one long: sorted, each pair's strongest copy comes first
        val codes = LongArray(2 * e)
        var c = 0
        for (p in profiles) {
            for (i in p.edgeA.indices) {
                val a = p.edgeA[i]
                val b = p.edgeB[i]
                if (a < 0 || b < 0 || a == b) continue
                val x = (255 - p.edgeW[i]).toLong()
                codes[c++] = (a.toLong() shl 40) or (b.toLong() shl 8) or x
                codes[c++] = (b.toLong() shl 40) or (a.toLong() shl 8) or x
            }
        }
        java.util.Arrays.sort(codes, 0, c)
        val n = index.size
        start = IntArray(n + 1)
        val nbs = IntArray(c)
        val ws = DoubleArray(c)
        var m = 0
        var lastPair = -1L
        for (q in 0 until c) {
            val code = codes[q]
            val pair = code ushr 8
            if (pair == lastPair) continue
            lastPair = pair
            val a = (code ushr 40).toInt()
            nbs[m] = (pair and 0xFFFFFFFFL).toInt()
            ws[m] = (255 - (code and 0xFF).toInt()) / 100.0
            start[a + 1]++
            m++
        }
        for (i in 0 until n) start[i + 1] += start[i]
        nb = nbs.copyOf(m)
        w = ws.copyOf(m)
        norm = DoubleArray(n)
        for (i in 0 until n) {
            var s = 0.0
            for (q in start[i] until start[i + 1]) s += w[q] * w[q]
            norm[i] = Math.sqrt(s)
        }
    }

    val size: Int get() = index.size

    /** The position of [key], or -1. */
    fun of(key: String): Int = index.of(key)

    private fun direct(i: Int, j: Int): Double {
        var lo = start[i]
        var hi = start[i + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = nb[mid]
            if (v < j) lo = mid + 1 else if (v > j) hi = mid - 1 else return w[mid]
        }
        return 0.0
    }

    /** How related artists [i] and [j] are, 0..1, or -1 when neither has links. Symmetric to the bit. */
    fun rel(i: Int, j: Int): Double {
        if (i == j) return 1.0
        val ea = start[i + 1]
        val eb = start[j + 1]
        val emptyA = start[i] == ea
        val emptyB = start[j] == eb
        if (emptyA && emptyB) return -1.0
        val d = direct(i, j)
        if (emptyA || emptyB) return d
        // the dot product over the shared neighbours in index (= key) order, whichever side is first
        var dot = 0.0
        var x = start[i]
        var y = start[j]
        while (x < ea && y < eb) {
            val u = nb[x]
            val v = nb[y]
            if (u < v) {
                x++
            } else if (u > v) {
                y++
            } else {
                dot += w[x] * w[y]
                x++
                y++
            }
        }
        val cos = if (dot <= 0.0) 0.0 else (dot / (norm[i] * norm[j])).coerceIn(0.0, 1.0)
        return maxOf(d, SECOND * cos)
    }

    /**
     * The best rel(from, j) x mark[j] over the artists j that [mark] marks (> 0), [from] itself not counted; the
     * candidates are its neighbours and their neighbours (no other artist can be related).
     */
    fun best(from: Int, mark: DoubleArray, stamp: Stamp): Double {
        val round = ++stamp.round
        val seen = stamp.seen
        seen[from] = round
        var best = 0.0
        for (q in start[from] until start[from + 1]) {
            val y = nb[q]
            if (seen[y] != round) {
                seen[y] = round
                if (mark[y] > 0.0) best = maxOf(best, rel(from, y).coerceAtLeast(0.0) * mark[y])
            }
            for (r in start[y] until start[y + 1]) {
                val z = nb[r]
                if (seen[z] == round) continue
                seen[z] = round
                if (mark[z] > 0.0) best = maxOf(best, rel(from, z).coerceAtLeast(0.0) * mark[z])
            }
        }
        return best
    }

    companion object {
        /** Weight of the shared-neighbour relation, as in [ArtistGraph.rel]. */
        const val SECOND = 0.85
    }
}

/** A strong 64-bit mix (SplitMix64's finaliser): close seeds (consecutive days) give unrelated values. */
internal fun mix64(x: Long): Long {
    var z = x + -0x61c8864680b583ebL
    z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
    z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
    return z xor (z ushr 31)
}

/** FNV-1a 64 of a string's UTF-16 units (stable on every platform). */
internal fun fnv64(s: String): Long {
    var h = -0x340d631b7bdddcdbL
    for (c in s) {
        h = h xor (c.code.toLong() and 0xff)
        h *= 0x100000001b3L
        h = h xor (c.code.toLong() ushr 8)
        h *= 0x100000001b3L
    }
    return h
}
