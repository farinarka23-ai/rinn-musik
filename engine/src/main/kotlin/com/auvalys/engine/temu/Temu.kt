package com.auvalys.engine.temu

import com.auvalys.engine.mix.Lang
import com.auvalys.engine.mix.MixOrder
import com.auvalys.engine.mix.MixSong
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/*
 * Titik Temu: the match percentage and the shared daily mix (docs/spec/TITIK-TEMU.md sections 5 and 10). Same input =
 * same output on every phone: members sorted by id, only Random(seed), no hash-map order, Locale.ROOT lower case,
 * StrictMath for exp and pow.
 */

/** A member with their snapshot ([taste] null: not uploaded yet). */
class TemuMember(val id: String, val name: String, val taste: TasteSnapshot?)

/** A song of the mix and the members it comes from (ids, sorted). */
class TemuSong(val song: TasteSong, val from: List<String>)

/**
 * The day's mix. [match] 0..100 (null with fewer than two tastes), [bridge] the song that connects the members,
 * [enough] at least 10 songs.
 */
class TemuResult(val songs: List<TemuSong>, val match: Int?, val bridge: TasteSong?, val enough: Boolean)

/**
 * How well two tastes match, 0..100.
 *
 * base = 0.33 x artists + 0.52 x languages + 0.15 x energy, then the shared songs lift what is left:
 * match = base + (1 - base) x (1 - e^(-2 x shared)), as a rounded percentage.
 * - artists: for each artist of A (share ~ sqrt(w), summing to 1): 1 when B has the same artist, else 0.5 x the best
 *   relation to any artist of B; summed; the same from B's side; the mean of both. Relation ([Links.rel]): the
 *   stronger of the direct link (the `nb` weights of BOTH snapshots, either direction) and 0.85 x the cosine of the two
 *   artists' link vectors (artists with the same neighbours, as the phone's artist map does). Two fans of one scene
 *   with different favourites still meet through the scene's links; a fan of everything covers others but is only
 *   partly covered back.
 * - languages: kernel cosine of the `langs` shares, a language with itself 1 and two languages of Indonesia 0.5
 *   (Javanese and Indonesian listeners are close, Javanese and Korean are not); 0.5 when either is unknown. The
 *   language carries the scene: listeners of one scene meet here even before their phones learned artist links.
 * - energy: overlap of the two energy histograms (5 soft bins, songs weighted by sqrt(w)); 0.6 when either side
 *   knows fewer than 5 energies or under a quarter of its listening.
 * - shared: overlap of the recordings (same title core + main artist, so another upload of the same song counts),
 *   each side's shares ~ sqrt(w): sum of min(share A, share B), 1 for the same list.
 * Symmetric to the bit (score(a, b) == score(b, a)), independent of list order. Calibration: TITIK-TEMU.md 10.
 */
object TemuMatch {
    const val ARTIST = 0.33
    const val LANGUAGE = 0.52
    const val ENERGY = 0.15
    const val SHARED = 2.0

    /** What a related (not the same) artist counts, times its relation. */
    const val RELATED = 0.5
    const val UNKNOWN_LANGUAGE = 0.5
    const val UNKNOWN_ENERGY = 0.6

    /** How well two tastes match, 0..100. */
    fun score(a: TasteSnapshot, b: TasteSnapshot): Int {
        val keys = KeyCache()
        return scoreOf(Profile(a, keys), Profile(b, keys))
    }

    /** The group's match: the rounded mean of all pairs; null with fewer than two tastes. */
    fun group(tastes: List<TasteSnapshot>): Int? {
        if (tastes.size < 2) return null
        val keys = KeyCache()
        return groupOf(tastes.map { Profile(it, keys) })
    }

    /** The parts of a pair's match (for the calibration notes and tests), each 0..1. */
    class Parts(val artists: Double, val languages: Double, val energy: Double, val shared: Double, val score: Int)

    /** [score] with its parts. */
    fun parts(a: TasteSnapshot, b: TasteSnapshot): Parts {
        val keys = KeyCache()
        return partsOf(Profile(a, keys), Profile(b, keys))
    }

    internal fun groupOf(ps: List<Profile>): Int? {
        if (ps.size < 2) return null
        // one index for all pairs (positions follow the keys, so every pair sums as it would alone)
        val work = Work(Index.of(ps))
        var sum = 0L
        var n = 0
        for (i in ps.indices) for (j in i + 1 until ps.size) {
            sum += partsOf(ps[i], ps[j], work).score
            n++
        }
        return Math.round(sum.toDouble() / n).toInt()
    }

    internal fun scoreOf(a: Profile, b: Profile): Int = partsOf(a, b, null).score

    /** Scratch arrays over one [Index], reused by the pairs of a group. */
    private class Work(val index: Index) {
        val stamp = Stamp(index.size)
        val mark = DoubleArray(index.size)
    }

    private fun partsOf(a: Profile, b: Profile, shared: Work? = null): Parts {
        if (a.empty || b.empty) return Parts(0.0, 0.0, 0.0, 0.0, 0)
        val work = shared ?: Work(Index.of(listOf(a, b)))
        // only the two snapshots' own links count for their match
        val links = Links(work.index, listOf(a, b))
        val art = (cover(links, a, b, work) + cover(links, b, a, work)) / 2
        val lang = if (a.langs != null && b.langs != null) LangKernel.similarity(a.langs, b.langs) else UNKNOWN_LANGUAGE
        val energy = if (a.energy != null && b.energy != null) EnergyBins.overlap(a.energy, b.energy) else UNKNOWN_ENERGY
        val songs = sharedSongs(a, b)
        val base = ARTIST * art + LANGUAGE * lang + ENERGY * energy
        val total = base + (1 - base) * (1 - StrictMath.exp(-SHARED * songs))
        return Parts(art, lang, energy, songs, Math.round(100 * total.coerceIn(0.0, 1.0)).toInt().coerceIn(0, 100))
    }

    /** How much of [from]'s artist shares [to] covers: the same artist fully, a related one [RELATED] x relation. */
    private fun cover(links: Links, from: Profile, to: Profile, work: Work): Double {
        val mark = work.mark
        for (i in to.artistIdx) mark[i] = 1.0
        var s = 0.0
        for ((n, i) in from.artistIdx.withIndex()) {
            val best = if (mark[i] > 0.0) 1.0 else RELATED * links.best(i, mark, work.stamp)
            s += from.artistShare[n] * best
        }
        for (i in to.artistIdx) mark[i] = 0.0
        return s.coerceIn(0.0, 1.0)
    }

    /** Sum over the recordings both have of the smaller share, 0..1 (summed in recording order). */
    private fun sharedSongs(a: Profile, b: Profile): Double {
        var s = 0.0
        var x = 0
        var y = 0
        val ra = a.recSorted
        val rb = b.recSorted
        while (x < ra.size && y < rb.size) {
            val c = ra[x].compareTo(rb[y])
            if (c < 0) {
                x++
            } else if (c > 0) {
                y++
            } else {
                s += minOf(a.recShare[x], b.recShare[y])
                x++
                y++
            }
        }
        return s.coerceIn(0.0, 1.0)
    }
}

/**
 * The day's shared mix of a Titik Temu.
 *
 * 1. Members with a non-empty taste, sorted by id (others are ignored). Songs are grouped by recording (title core +
 *    main artist): another upload of a song is the same song, and a song's `from` lists every member who has it.
 * 2. Bridge ("Lagu penghubung", fixed for the day's snapshots, no rotation): the shared song held by the most members
 *    with the highest lowest-member weight; when nothing is shared, the song that fits all members best
 *    (0.7 x the lowest fit + 0.3 x the mean, the owner's fit being sqrt(w/1000)). It is always in the mix.
 * 3. Shared songs up to [SHARED_PART] of [size]: ranked by sqrt(members / all) x sqrt(lowest weight / 1000) x a
 *    small daily noise (e^(+-0.1)), so the shared core stays from day to day.
 * 4. Fair shares: the member with the fewest own songs so far goes next (ties: the day's order of the members), adding
 *    its best remaining song by rank = (0.25 + 0.75 x fit to the others) x (w/1000)^0.6 x e^(+-r) daily noise,
 *    r = [ROTATION] x sqrt(2 / members). Fit to another member o = 1 when o has the recording, else 0.55 x artist (the
 *    best relation of the song's artists to o's artists x o's liking 0.5 + 0.5 sqrt(w/1000); a second or third artist
 *    counts 0.8) + 0.30 x language (o's share near the song's language relative to o's main one) + 0.15 x energy (o's
 *    energy histogram at the song's energy relative to its peak); unknown parts 0.5. Shared songs left over come only
 *    when the members' own songs run out.
 * 5. At most [PER_ARTIST] songs per main artist, each recording once.
 * 6. The order: [MixOrder.order] with Random(seed) and the relation of the union of all members' links, so kinds come
 *    in runs and artists take turns, as the app's shuffle plays.
 * The daily noise is per recording (Random(mix64(seed xor FNV(recording)))), so one member's new snapshot does not
 * reshuffle the others' songs; about a third of the songs change from one day to the next (TITIK-TEMU.md 10).
 */
object TemuMix {
    private val JAKARTA: ZoneId = ZoneId.of("Asia/Jakarta")

    const val SHARED_PART = 0.4
    const val PER_ARTIST = 3
    const val ROTATION = 0.35
    const val SHARED_ROTATION = 0.1
    const val FIT_FLOOR = 0.25
    const val OWN = 0.6

    /** The mix's day: the Asia/Jakarta date of [now], "2026-11-29". */
    fun day(now: Long): String = Instant.ofEpochMilli(now).atZone(JAKARTA).toLocalDate().toString()

    /** FNV-1a 64 of "$temuId|$day". */
    fun seed(temuId: String, day: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (b in "$temuId|$day".toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return h
    }

    /** One recording of the Temu: who has it, their best weight, and the copy shown (the best weight, then the lowest id). */
    private class Rec(val key: String) {
        val holders = ArrayList<Int>(2)
        val weights = ArrayList<Int>(2)
        lateinit var song: TasteSong
        var songKeys: List<String> = emptyList()
        var minW = 0
        var noise = 0.0
    }

    private class Cand(val member: Int, val rec: Rec, val song: TasteSong, val keys: List<String>, val rank: Double)

    /** The mix of [members] for the day of [seed], up to [size] songs. */
    fun build(members: List<TemuMember>, seed: Long, size: Int = 50): TemuResult = build(members, seed, size, ROTATION)

    internal fun build(members: List<TemuMember>, seed: Long, size: Int, rotation: Double): TemuResult {
        val keys = KeyCache()
        val sorted =
            members.filter { it.taste != null }
                .sortedWith(compareBy<TemuMember> { it.id }.thenByDescending { it.taste!!.at }.thenByDescending { it.taste!!.songs.size })
        val ids = ArrayList<String>()
        val ps = ArrayList<Profile>()
        for (m in sorted) {
            if (ids.lastOrNull() == m.id) continue
            val p = Profile(m.taste!!, keys)
            if (p.empty) continue
            ids += m.id
            ps += p
        }
        val n = ps.size
        val match = TemuMatch.groupOf(ps)
        if (n == 0 || size <= 0) return TemuResult(emptyList(), match, null, false)

        // recordings, in member (id) order, each member's songs best first
        val recs = HashMap<String, Rec>()
        val recList = ArrayList<Rec>()
        for ((m, p) in ps.withIndex()) {
            for (i in p.songs.indices) {
                val key = p.recs[i]
                val r = recs.getOrPut(key) { Rec(key).also { recList += it } }
                if (r.holders.lastOrNull() == m) continue
                val s = p.songs[i]
                if (r.holders.isEmpty() || s.w > r.song.w) {
                    r.song = s
                    r.songKeys = p.songKeys[i]
                }
                r.holders += m
                r.weights += s.w.coerceIn(1, 1000)
            }
        }
        for (r in recList) {
            r.minW = r.weights.minOrNull() ?: 0
            r.noise = 2 * Random(mix64(seed xor fnv64(r.key))).nextDouble() - 1
        }

        // fit of every member's songs to the others
        val links = Links(Index.of(ps), ps)
        val fit = Fit(links, ps)
        // a member's share is smaller in a bigger Temu, and small shares turn over faster: the noise shrinks with it
        val rot = rotation * Math.sqrt(2.0 / maxOf(n, 2))
        val own = ArrayList<List<Cand>>(n)
        var bridgeAlone: Pair<Double, Cand>? = null
        for ((m, p) in ps.withIndex()) {
            val list = ArrayList<Cand>(p.songs.size)
            val seen = HashSet<String>()
            for (i in p.songs.indices) {
                val s = p.songs[i]
                val r = recs.getValue(p.recs[i])
                if (!seen.add(r.key)) continue
                var sum = 0.0
                var low = Math.sqrt(s.w.coerceIn(1, 1000) / 1000.0)
                var all = low
                for (o in 0 until n) {
                    if (o == m) continue
                    val f = if (o in r.holders) 1.0 else fit.to(m, i, o)
                    sum += f
                    low = minOf(low, f)
                    all += f
                }
                val fitOthers = if (n > 1) sum / (n - 1) else 1.0
                val rank = (FIT_FLOOR + (1 - FIT_FLOOR) * fitOthers) * StrictMath.pow(s.w.coerceIn(1, 1000) / 1000.0, OWN) * StrictMath.exp(rot * r.noise)
                val c = Cand(m, r, s, p.songKeys[i], rank)
                list += c
                if (n > 1 && r.holders.size == 1) {
                    val v = 0.7 * low + 0.3 * all / n
                    val b = bridgeAlone
                    if (b == null || v > b.first || v == b.first && r.key < b.second.rec.key) bridgeAlone = v to c
                }
            }
            list.sortWith(compareByDescending<Cand> { it.rank }.thenBy { it.rec.key })
            own += list
        }

        val shared = recList.filter { it.holders.size >= 2 }
        val bridgeRec: Rec? =
            if (n < 2) null
            else shared.minWithOrNull(compareByDescending<Rec> { it.holders.size }.thenByDescending { it.minW }.thenBy { it.key })
        val bridge: TasteSong? = bridgeRec?.song ?: bridgeAlone?.second?.song

        // picking: bridge, shared core, fair turns, leftovers
        val out = ArrayList<Pair<Rec, TasteSong>>(size)
        val used = HashSet<String>()
        val perArtist = HashMap<String, Int>()
        fun take(r: Rec, s: TasteSong, k: List<String>): Boolean {
            if (out.size >= size || r.key in used) return false
            val main = k.firstOrNull()
            if (main != null && (perArtist[main] ?: 0) >= PER_ARTIST) return false
            used += r.key
            if (main != null) perArtist[main] = (perArtist[main] ?: 0) + 1
            out += r to s
            return true
        }
        // songs each member brought in (shared songs belong to all and count for nobody)
        val count = IntArray(n)
        if (bridgeRec != null) {
            take(bridgeRec, bridgeRec.song, bridgeRec.songKeys)
        } else {
            bridgeAlone?.second?.let { if (take(it.rec, it.song, it.keys)) count[it.member]++ }
        }
        val sharedRank = HashMap<Rec, Double>()
        for (r in shared) sharedRank[r] = Math.sqrt(r.holders.size.toDouble() / n) * Math.sqrt(r.minW / 1000.0) * StrictMath.exp(SHARED_ROTATION * r.noise)
        val sharedRanked = shared.sortedWith(compareByDescending<Rec> { sharedRank.getValue(it) }.thenBy { it.key })
        val sharedCap = Math.floor(size * SHARED_PART).toInt()
        for (r in sharedRanked) {
            if (out.size >= sharedCap) break
            take(r, r.song, r.songKeys)
        }
        // fair turns: the member with the fewest songs so far goes next (ties: the day's order of the members)
        val ptr = IntArray(n)
        val start = Math.floorMod(seed, n.toLong()).toInt()
        val turn = IntArray(n) { (start + it) % n }
        while (out.size < size) {
            var m = -1
            for (x in turn) if (ptr[x] < own[x].size && (m < 0 || count[x] < count[m])) m = x
            if (m < 0) break
            val q = own[m]
            while (ptr[m] < q.size) {
                val c = q[ptr[m]++]
                if (c.rec.holders.size >= 2) continue
                if (take(c.rec, c.song, c.keys)) {
                    count[m]++
                    break
                }
            }
        }
        // shared songs left over, when the members' own songs ran out
        for (r in sharedRanked) {
            if (out.size >= size) break
            take(r, r.song, r.songKeys)
        }

        // the order, as the app's shuffle plays: kinds in runs, artists taking turns
        val mixSongs = out.map { (_, s) -> mixSong(s) }
        val rel = Rel(links)
        val order = MixOrder.order(out.indices.toList(), { mixSongs[it] }, null, rel::of, Random(seed))
        val songs = order.map { i -> TemuSong(out[i].second, out[i].first.holders.map { ids[it] }) }
        return TemuResult(songs, match, bridge, songs.size >= 10)
    }

    /** What shuffle needs to know about a snapshot song. */
    private fun mixSong(s: TasteSong): MixSong {
        val lang = Codes.lang(s.l)
        val kind = Codes.kind(s.k)
        val vec = lang?.let { l -> FloatArray(Lang.entries.size).also { it[l.ordinal] = 1f } }
        val energy = energyOf(s)?.toFloat() ?: MixOrder.ORDINARY
        return MixSong(s.a, lang, energy, kind, s.r, vec)
    }

    /** How a song fits another member (see [TemuMix]). */
    private class Fit(private val links: Links, private val ps: List<Profile>) {
        private val stamp = Stamp(links.size)
        private val marks = arrayOfNulls<DoubleArray>(ps.size)
        private val cache = arrayOfNulls<DoubleArray>(ps.size)

        /** The song artists of every member as positions in the links' index. */
        private val songIdx = ps.map { p -> Array(p.songs.size) { s -> IntArray(p.songKeys[s].size) { links.of(p.songKeys[s][it]) } } }

        /** Member [o]'s liking of each artist (0.5 + 0.5 sqrt(w/1000)), 0 for artists o does not have. */
        private fun mark(o: Int): DoubleArray =
            marks[o] ?: DoubleArray(links.size).also { m ->
                val p = ps[o]
                for ((n, i) in p.artistIdx.withIndex()) m[i] = 0.5 + 0.5 * Math.sqrt(p.artistLike.getValue(p.artistKeys[n]))
                marks[o] = m
            }

        /** The best relation x liking from artist [i] to member [o]'s artists (the same artist: o's liking). */
        private fun cover(i: Int, o: Int): Double {
            val c = cache[o] ?: DoubleArray(links.size) { -1.0 }.also { cache[o] = it }
            if (c[i] >= 0.0) return c[i]
            val m = mark(o)
            val v = maxOf(m[i], links.best(i, m, stamp))
            c[i] = v
            return v
        }

        /** How song [s] of member [m] fits member [o]. */
        fun to(m: Int, s: Int, o: Int): Double {
            val p = ps[o]
            val from = ps[m]
            var artist = 0.0
            val idx = songIdx[m][s]
            for ((t, i) in idx.withIndex()) {
                if (i < 0) continue
                artist = maxOf(artist, cover(i, o) * if (t == 0) 1.0 else 0.8)
            }
            val l = from.songLang[s]
            val aff = p.langAffinity
            val lang = if (l < 0 || aff == null || p.langBest <= 0.0) 0.5 else (aff[l] / p.langBest).coerceIn(0.0, 1.0)
            val e = from.songEnergy[s]
            val h = p.energy
            val energy = if (e.isNaN() || h == null || p.energyPeak <= 0.0) 0.5 else (EnergyBins.at(h, e) / p.energyPeak).coerceIn(0.0, 1.0)
            return 0.55 * artist + 0.30 * lang + 0.15 * energy
        }
    }

    /** The artist relation shuffle asks for, from the union of the members' links (cached). */
    private class Rel(private val links: Links) {
        private val cache = HashMap<Long, Float>()

        fun of(a: String, b: String): Float? {
            if (a == b) return 1f
            val i = links.of(a)
            val j = links.of(b)
            if (i < 0 || j < 0) return null
            val key = if (i < j) i.toLong() shl 32 or j.toLong() else j.toLong() shl 32 or i.toLong()
            val v = cache.getOrPut(key) { links.rel(i, j).toFloat() }
            return if (v < 0f) null else v
        }
    }
}
