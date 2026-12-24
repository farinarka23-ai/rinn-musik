package com.auvalys.engine.mix

import com.auvalys.engine.mood.MoodText
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

/** What shuffle knows about one song. [artists] are names (any case); [energy] 0 calm .. 1 party. */
class MixSong(
    val artists: List<String>,
    val lang: Lang?,
    val energy: Float,
    val kind: MoodText.Kind?,
    val religious: Boolean,
    /** Language mix of the song and its surroundings (unit length), or null when nothing is known. */
    internal val langs: FloatArray? = null,
) {
    internal val keys: List<String> = artists.map(ArtistGraph::key).filter { it.isNotEmpty() }.take(3)

    companion object {
        /**
         * A song's profile from its title and artists: the language from the title's words, the artists' scripts and
         * [artistVotes] (the main artist's other titles, [ArtistGraph.langVotesOf]) scaled to 1.5; religious when the
         * title says so or is Arabic in Latin letters; the version kind from the title; [energy] measured, else the
         * title's guess, else [MixOrder.ORDINARY].
         */
        fun of(
            title: String?,
            artists: List<String>,
            energy: Float?,
            artistVotes: Map<Lang, Float> = emptyMap(),
            sceneVotes: Map<Lang, Float> = emptyMap(),
        ): MixSong {
            val votes = HashMap(LangGuess.votes(title))
            for (a in artists.take(2)) for ((l, n) in LangGuess.nameVotes(a)) votes.merge(l, n, Float::plus)
            val total = artistVotes.values.sum()
            if (total > 0f) for ((l, n) in artistVotes) votes.merge(l, 1.5f * n / total, Float::plus)
            val lang = LangGuess.best(votes)
            // the scene (the artist's surroundings) shapes the language mix, not the song's own language
            val mix = HashMap(votes)
            val sceneTotal = sceneVotes.values.sum()
            if (sceneTotal > 0f) for ((l, n) in sceneVotes) mix.merge(l, 1.5f * n / sceneTotal, Float::plus)
            val vec = FloatArray(Lang.entries.size)
            for ((l, n) in mix) vec[l.ordinal] += n
            val len = kotlin.math.sqrt(vec.sumOf { (it * it).toDouble() }).toFloat()
            val langs = if (len > 0f) FloatArray(vec.size) { vec[it] / len } else null
            val main = artists.firstOrNull()
            val religious = lang == Lang.ARABIC || LangGuess.arabicLatin(title) || MoodText.religious(title, main)
            return MixSong(artists, lang, energy ?: MoodText.guess(title, main) ?: MixOrder.ORDINARY, MoodText.kind(title, main), religious, langs)
        }
    }
}

/**
 * The shuffle order (owner, 29 Nov 2026: "abis lagu jawa ya lagu jawa ... kalo dj ya dj ... yang sempurna dan sesuai,
 * kayak spotify, yt"): still random, but every next song is drawn with a strong preference for one that matches the
 * song playing, so songs play in runs of their own kind (Javanese, DJ, Western pop, K-pop, religious...) and change
 * kind where the two kinds are closest.
 *
 * [similarity] (0..1) = 0.35 artist + 0.25 language + 0.25 mood + 0.15 version:
 * - artist: 1 for a shared artist, else [ArtistGraph.rel] of the main artists, 0.35 when neither is known yet;
 * - language: cosine of the language mixes of song + artist's titles + the artist's surroundings (so K-pop with English
 *   titles still sits with K-pop), at least 0.45 for two languages of Indonesia, 0.5 when either is unknown;
 * - mood: 1 - |energy difference| / 0.45 (at least 0);
 * - version: a DJ / party version next to a plain song 0, two of them 1; slowed with slowed 1; religious next to
 *   non-religious 0.1; otherwise 0.6.
 * A step draws among the waiting songs (all of them, or 400 random ones plus the playing artist's relatives in a big
 * queue) with weight exp(13 x (similarity - best similarity)), minus 0.2 / 0.1 / 0.05 when the artist played 1 / 2 / 3
 * songs ago (artists take turns, as in Spotify's 2014 shuffle and the "balanced shuffle"), minus 0.19 more for a third
 * in a row, plus 0.015 per further song the artist still has (at most 4), and minus
 * 0.35 x recency for a song heard lately, fading out over the first half of the pass (Spotify's "Fewer Repeats", 2025:
 * recent songs not early). Afterwards [mend] moves stray short runs to where they fit.
 */
object MixOrder {
    private const val SHARP = 13.0
    private const val WEAK = 0.45f
    private const val GAIN = 0.15f
    private const val SEGMENT = 8
    private const val PASSES = 8
    private const val FULL_SCAN = 500
    private const val SAMPLE = 400
    private const val ROTATE = 0.2
    private const val FRESH = 0.35

    /** The energy of a song neither measured nor guessed: most such songs are ordinary or calm. */
    const val ORDINARY = 0.35f

    fun similarity(a: MixSong, b: MixSong, rel: (String, String) -> Float?): Float {
        val artist = artistScore(a, b, rel)
        val lang = langScore(a, b)
        val mood = (1f - abs(a.energy - b.energy) / 0.45f).coerceIn(0f, 1f)
        val partyA = a.kind == MoodText.Kind.PARTY
        val partyB = b.kind == MoodText.Kind.PARTY
        val version =
            when {
                partyA != partyB -> 0f
                partyA -> 1f
                a.religious != b.religious -> 0.1f
                a.kind == MoodText.Kind.SLOWED && b.kind == MoodText.Kind.SLOWED -> 1f
                a.religious -> 1f
                else -> 0.6f
            }
        return 0.35f * artist + 0.25f * lang + 0.25f * mood + 0.15f * version
    }

    /**
     * Language: the cosine of the two songs' language mixes (title, artist's titles, the artist's surroundings), at
     * least 0.45 for two languages of Indonesia; 0.5 when either mix is unknown.
     */
    private fun langScore(a: MixSong, b: MixSong): Float {
        val x = a.langs
        val y = b.langs
        if (x == null || y == null) return 0.5f
        var dot = 0f
        for (i in x.indices) dot += x[i] * y[i]
        val nus = a.lang != null && b.lang != null && a.lang.nusantara && b.lang.nusantara
        return if (nus) maxOf(dot, 0.45f) else dot.coerceIn(0f, 1f)
    }

    private fun artistScore(a: MixSong, b: MixSong, rel: (String, String) -> Float?): Float {
        if (a.keys.isEmpty() || b.keys.isEmpty()) return 0.35f
        for (x in a.keys) if (x in b.keys) return 1f
        var best: Float? = null
        for (x in a.keys.take(2)) for (y in b.keys.take(2)) {
            val r = rel(x, y) ?: continue
            if (best == null || r > best) best = r
        }
        return best ?: 0.35f
    }

    /**
     * [items] (indices, each once) in a matching random order that follows [from] (the song playing, or null to start
     * anywhere); [song] gives each index's [MixSong], [rel] the artist relation ([ArtistGraph.rel], cached by the caller).
     */
    fun order(
        items: List<Int>,
        song: (Int) -> MixSong,
        from: MixSong?,
        rel: (String, String) -> Float?,
        random: Random,
        fresh: (Int) -> Float = { 0f },
    ): List<Int> {
        if (items.size <= 1) return items.toList()
        val songs = HashMap<Int, MixSong>(items.size * 2)
        for (i in items) songs[i] = song(i)
        val waiting = ArrayList(items)
        // the songs of each main artist, for big queues (their relatives are always looked at)
        val byArtist = HashMap<String, ArrayList<Int>>()
        if (items.size > FULL_SCAN) for (i in items) songs.getValue(i).keys.firstOrNull()?.let { byArtist.getOrPut(it) { ArrayList() } += i }
        val sim = { a: MixSong, b: MixSong -> similarity(a, b, rel) }
        val out = ArrayList<Int>(items.size)
        var cur = from ?: songs.getValue(waiting[random.nextInt(waiting.size)])
        // the main artists of the last three songs (newest first), and how many songs each artist still has
        val lastArtists = ArrayDeque<String>()
        cur.keys.firstOrNull()?.let { lastArtists.addFirst(it) }
        val left = HashMap<String, Int>()
        for (i in items) songs.getValue(i).keys.firstOrNull()?.let { left.merge(it, 1, Int::plus) }
        val position = HashMap<Int, Int>(items.size * 2)
        for ((p, i) in waiting.withIndex()) position[i] = p
        while (waiting.isNotEmpty()) {
            val candidates: Collection<Int> =
                if (waiting.size <= FULL_SCAN) {
                    waiting
                } else {
                    val set = LinkedHashSet<Int>(SAMPLE * 2)
                    repeat(SAMPLE) { set += waiting[random.nextInt(waiting.size)] }
                    cur.keys.firstOrNull()?.let { k -> byArtist[k]?.forEach { if (it in position) set += it } }
                    set
                }
            val list = candidates.toList()
            val scores = DoubleArray(list.size)
            var best = Double.NEGATIVE_INFINITY
            for ((n, i) in list.withIndex()) {
                val s = songs.getValue(i)
                var v = sim(cur, s).toDouble()
                // artists take turns within a kind (Spotify 2014, balanced shuffle): one heard 1 / 2 / 3 songs ago waits
                // (-0.2 / -0.1 / -0.05, -0.19 more for a third in a row), and an artist with many songs left goes a
                // little earlier so its songs spread out instead of meeting at the end of the run
                val main = s.keys.firstOrNull()
                if (main != null) {
                    val ago = lastArtists.indexOf(main)
                    if (ago == 0) v -= ROTATE
                    if (ago == 1) v -= ROTATE / 2
                    if (ago == 2) v -= ROTATE / 4
                    if (ago == 0 && lastArtists.getOrNull(1) == main) v -= 0.19
                    v += 0.015 * ((left[main] ?: 1) - 1).coerceAtMost(4)
                }
                // songs heard lately wait for the second half of the pass (Spotify's "Fewer Repeats", 2025)
                val recent = fresh(i)
                if (recent > 0f) v -= FRESH * recent * (1.0 - out.size / maxOf(6.0, items.size * 0.5)).coerceAtLeast(0.0)
                scores[n] = v
                if (v > best) best = v
            }
            var total = 0.0
            for (n in scores.indices) {
                scores[n] = exp(SHARP * (scores[n] - best))
                total += scores[n]
            }
            var r = random.nextDouble() * total
            var pick = list.last()
            for (n in scores.indices) {
                r -= scores[n]
                if (r <= 0) {
                    pick = list[n]
                    break
                }
            }
            // remove the pick from the waiting list in O(1)
            val p = position.remove(pick)!!
            val last = waiting.removeAt(waiting.size - 1)
            if (last != pick) {
                waiting[p] = last
                position[last] = p
            }
            out += pick
            cur = songs.getValue(pick)
            cur.keys.firstOrNull()?.let { k ->
                lastArtists.addFirst(k)
                while (lastArtists.size > 3) lastArtists.removeLast()
                left.merge(k, -1, Int::plus)
            }
        }
        mend(out, songs, sim, random, fresh)
        return out
    }

    /**
     * Stray groups: a kind whose neighbours ran out early is left somewhere and reached with poor changes. A short run
     * (1 to [SEGMENT] songs) that starts or ends at a weak change (below [WEAK]) is moved to the gap where it fits best
     * when that raises the sum of the changes it touches by at least [GAIN] (the playing song's follower, position 0,
     * stays); up to [PASSES] moves. Gaps are all of them, or 300 random ones in a big queue.
     */
    private fun mend(out: MutableList<Int>, songs: Map<Int, MixSong>, sim: (MixSong, MixSong) -> Float, random: Random, fresh: (Int) -> Float) {
        val n = out.size
        if (n < 4) return
        fun s(i: Int) = songs.getValue(out[i])
        // a change as the walk sees it: two songs by one artist count [ROTATE] less (artists take turns here too)
        fun flow(x: MixSong, y: MixSong): Float {
            val v = sim(x, y)
            val k = x.keys.firstOrNull()
            return if (k != null && k == y.keys.firstOrNull()) v - ROTATE.toFloat() else v
        }
        fun link(a: Int, b: Int): Float = if (a < 0 || b >= n) 0f else flow(s(a), s(b))
        repeat(PASSES) {
            // in a big queue only 40 of the weak changes are looked at per move (the phone may be weak)
            val weak = (0 until n - 1).filter { link(it, it + 1) < WEAK }.let { if (it.size > 40) it.shuffled(random).take(40) else it }
            if (weak.isEmpty()) return
            var bestGain = GAIN
            var move: Triple<Int, Int, Int>? = null
            val gaps = if (n <= 300) (1..n).toList() else List(300) { 1 + random.nextInt(n) }
            val tried = HashSet<Long>()
            for (w in weak) {
                for (len in 1..SEGMENT) {
                    // runs that start right after the weak change, and runs that end right before it
                    for (a in intArrayOf(w + 1, w - len + 1)) {
                        val b = a + len - 1
                        if (a < 1 || b >= n || !tried.add(a.toLong() * 100_000 + b)) continue
                        val before = a - 1
                        val after = b + 1
                        val removed = link(before, a) + link(b, after) - (if (after < n) flow(s(before), s(after)) else 0f)
                        // a run with a song heard lately is not moved into the first half
                        val holdsRecent = (a..b).any { fresh(out[it]) > 0.3f }
                        for (g in gaps) {
                            // the gap between g - 1 and g, outside the run and not where it is
                            if (g in a..b + 1) continue
                            if (holdsRecent && g < a && g < n / 2) continue
                            val left = g - 1
                            val right = g
                            val old = if (right < n) flow(s(left), s(right)) else 0f
                            val added = flow(s(left), s(a)) + (if (right < n) flow(s(b), s(right)) else 0f) - old
                            val gain = added - removed
                            if (gain > bestGain) {
                                bestGain = gain
                                move = Triple(a, b, g)
                            }
                        }
                    }
                }
            }
            val (a, b, g) = move ?: return
            val run = out.subList(a, b + 1).toList()
            repeat(run.size) { out.removeAt(a) }
            out.addAll(if (g > b) g - run.size else g, run)
        }
    }
}
