package com.auvalys.engine.mix

import kotlin.math.sqrt

/**
 * Which artists belong together, learned from YouTube's own song radios (the "up next" mix of a song): the seed's
 * artist is linked to every artist in its radio, the radio's artists to each other a little, and every title seen
 * votes for its artist's language. Over time this covers the user's library the way YouTube and Spotify relate
 * artists (Denny Caknan with Happy Asmara and Guyon Waton, a DJ uploader with other DJ uploaders). Not thread-safe:
 * the owner synchronises. Artist keys are [key]s of names.
 */
class ArtistGraph {
    private val links = HashMap<String, HashMap<String, Float>>()
    private val langVotes = HashMap<String, HashMap<Lang, Float>>()
    private val seeds = LinkedHashSet<String>()

    /** True when the radio of song [videoId] was learned already. */
    fun learned(videoId: String): Boolean = videoId in seeds

    /** Number of artists with links. */
    val size: Int get() = links.size

    /** True when [artist] has links (its neighbours are known). */
    fun knows(artist: String): Boolean = links[artist]?.isNotEmpty() == true

    /**
     * Learns one radio: [seedArtists] of the song [videoId] and the radio's songs as (title, artist names). Links seed ->
     * radio artist +1 each time it appears, radio artist <-> radio artist +0.25 (first 12 distinct artists).
     */
    fun learnRadio(videoId: String, seedArtists: List<String>, items: List<Pair<String, List<String>>>) {
        if (!seeds.add(videoId)) return
        while (seeds.size > MAX_SEEDS) seeds.remove(seeds.first())
        val seedKeys = seedArtists.map(::key).filter { it.isNotEmpty() }.take(2)
        val seen = LinkedHashSet<String>()
        for ((title, artists) in items) {
            val keys = artists.map(::key).filter { it.isNotEmpty() }
            val first = keys.firstOrNull() ?: continue
            for (s in seedKeys) if (s != first) add(s, first, 1f)
            seen += first
            // the title's words and the script of the artist's name ("BTS (방탄소년단)") vote for its language
            val v = LangGuess.votes(title) + LangGuess.nameVotes(artists.firstOrNull())
            if (v.isNotEmpty()) {
                val m = langVotes.getOrPut(first) { HashMap() }
                for ((l, n) in v) m.merge(l, n, Float::plus)
            }
        }
        val ctx = seen.take(12)
        for (i in ctx.indices) for (j in i + 1 until ctx.size) add(ctx[i], ctx[j], 0.25f)
    }

    /** One title of [artist] seen elsewhere (the queue): a language vote. */
    fun noteTitle(artist: String, title: String) {
        val k = key(artist)
        if (k.isEmpty()) return
        val v = LangGuess.votes(title)
        if (v.isEmpty()) return
        val m = langVotes.getOrPut(k) { HashMap() }
        for ((l, n) in v) m.merge(l, n, Float::plus)
    }

    /** The language most of [artist]'s titles are in (at least 2 votes and 60 % of them), or null. */
    fun langOf(artist: String): Lang? {
        val m = langVotes[key(artist)] ?: return null
        val total = m.values.sum()
        val top = m.maxByOrNull { it.value } ?: return null
        return if (top.value >= 2f && top.value >= 0.6f * total) top.key else null
    }

    /** Votes of [artist]'s titles per language (for mixing with a song's own title). */
    fun langVotesOf(artist: String): Map<Lang, Float> = langVotes[key(artist)].orEmpty()

    /**
     * The languages around [artist]: its 15 strongest links' language votes, each normalised and weighted by the link.
     * K-pop artists sit among Hangul titles even when their own titles are English; Javanese artists among Javanese.
     */
    fun sceneVotesOf(artist: String): Map<Lang, Float> {
        val m = links[key(artist)] ?: return emptyMap()
        val out = HashMap<Lang, Float>()
        for ((n, w) in m.entries.sortedByDescending { it.value }.take(15)) {
            val v = langVotes[n] ?: continue
            val t = v.values.sum()
            if (t <= 0f) continue
            for ((l, c) in v) out.merge(l, w * c / t, Float::plus)
        }
        return out
    }

    /**
     * How related two artists are, 0..1, or null when neither is known. Direct links count most (1 -> 0.4, 3 -> 0.67,
     * 6 -> 0.8); otherwise artists with the same neighbours are related (cosine of their link vectors x 0.85).
     */
    fun rel(a: String, b: String): Float? {
        val ka = key(a)
        val kb = key(b)
        if (ka == kb) return 1f
        val la = links[ka]
        val lb = links[kb]
        if (la.isNullOrEmpty() && lb.isNullOrEmpty()) return null
        val w = (la?.get(kb) ?: 0f) + (lb?.get(ka) ?: 0f)
        val direct = w / (w + 1.5f)
        if (la.isNullOrEmpty() || lb.isNullOrEmpty()) return direct
        var dot = 0f
        val (small, big) = if (la.size <= lb.size) la to lb else lb to la
        for ((k, v) in small) big[k]?.let { dot += v * it }
        val cos = dot / (norm(la) * norm(lb)).coerceAtLeast(1e-6f)
        return maxOf(direct, 0.85f * cos.coerceIn(0f, 1f))
    }

    /**
     * The [n] artists most related to [artist] among its direct links, as (key, relation 0..1 as [rel] gives it),
     * strongest first, equal ones by key (Titik Temu's taste snapshot shares them). Empty when [artist] has no links.
     */
    fun neighbours(artist: String, n: Int = 8): List<Pair<String, Float>> {
        val k = key(artist)
        val m = links[k] ?: return emptyList()
        if (n <= 0) return emptyList()
        val out = ArrayList<Pair<String, Float>>(m.size)
        for (other in m.keys) {
            if (other == k || other.isEmpty()) continue
            val r = relOfKeys(k, other)
            if (r > 0f) out += other to r
        }
        out.sortWith(compareByDescending<Pair<String, Float>> { it.second }.thenBy { it.first })
        return if (out.size > n) out.subList(0, n).toList() else out
    }

    /** [rel] of two different keys of which the first has links: the same formula, without making the keys again. */
    private fun relOfKeys(ka: String, kb: String): Float {
        val la = links[ka]
        val lb = links[kb]
        val w = (la?.get(kb) ?: 0f) + (lb?.get(ka) ?: 0f)
        val direct = w / (w + 1.5f)
        if (la.isNullOrEmpty() || lb.isNullOrEmpty()) return direct
        var dot = 0f
        val (small, big) = if (la.size <= lb.size) la to lb else lb to la
        for ((x, v) in small) big[x]?.let { dot += v * it }
        val cos = dot / (norm(la) * norm(lb)).coerceAtLeast(1e-6f)
        return maxOf(direct, 0.85f * cos.coerceIn(0f, 1f))
    }

    private fun norm(m: Map<String, Float>): Float = sqrt(m.values.sumOf { (it * it).toDouble() }).toFloat()

    private fun add(a: String, b: String, w: Float) {
        if (a == b) return
        bump(a, b, w)
        bump(b, a, w)
    }

    private fun bump(a: String, b: String, w: Float) {
        val m = links.getOrPut(a) { HashMap() }
        m.merge(b, w, Float::plus)
        if (m.size > MAX_LINKS + 30) {
            val keep = m.entries.sortedByDescending { it.value }.take(MAX_LINKS).associate { it.key to it.value }
            m.clear()
            m.putAll(keep)
        }
    }

    /** Text form: "L\tartist\tother=w;other=w", "V\tartist\tLANG=n;...", "S\tvideoId". */
    fun write(out: Appendable) {
        for ((a, m) in links) {
            out.append("L\t").append(a).append('\t')
            m.entries.joinTo(out, ";") { "${it.key}=${"%.2f".format(java.util.Locale.ROOT, it.value)}" }
            out.append('\n')
        }
        for ((a, m) in langVotes) {
            out.append("V\t").append(a).append('\t')
            m.entries.joinTo(out, ";") { "${it.key.name}=${"%.1f".format(java.util.Locale.ROOT, it.value)}" }
            out.append('\n')
        }
        for (s in seeds) out.append("S\t").append(s).append('\n')
    }

    /** Reads lines written by [write]; broken lines are skipped. */
    fun read(lines: Sequence<String>) {
        for (line in lines) {
            val parts = line.split('\t')
            when (parts.getOrNull(0)) {
                "L" -> {
                    if (parts.size < 3) continue
                    val m = links.getOrPut(parts[1]) { HashMap() }
                    for (e in parts[2].split(';')) {
                        val eq = e.lastIndexOf('=')
                        if (eq <= 0) continue
                        e.substring(eq + 1).toFloatOrNull()?.let { m[e.substring(0, eq)] = it }
                    }
                }
                "V" -> {
                    if (parts.size < 3) continue
                    val m = langVotes.getOrPut(parts[1]) { HashMap() }
                    for (e in parts[2].split(';')) {
                        val eq = e.lastIndexOf('=')
                        if (eq <= 0) continue
                        val l = runCatching { Lang.valueOf(e.substring(0, eq)) }.getOrNull() ?: continue
                        e.substring(eq + 1).toFloatOrNull()?.let { m[l] = it }
                    }
                }
                "S" -> parts.getOrNull(1)?.let { if (it.isNotEmpty()) seeds += it }
            }
        }
    }

    companion object {
        private const val MAX_LINKS = 40
        private const val MAX_SEEDS = 8000

        private val BRACKETS = Regex("\\s*[(\\[（【][^)\\]）】]*[)\\]）】]")
        private val FEATURING = Regex("\\s+(feat\\.?|ft\\.?|featuring)\\s+.*$")
        private val ODD = Regex("[\\t;=]")
        private val SPACES = Regex("\\s+")

        /**
         * The key of an artist name: lower case, brackets ("BTS (방탄소년단)" -> "bts"), "featuring ..." tails,
         * " - Topic" and "VEVO" dropped, inner spaces single, no tabs or ';='. A name that is only brackets keeps them.
         */
        fun key(name: String): String {
            val low = name.lowercase().replace(" - topic", "").replace("vevo", "")
            val bare = low.replace(BRACKETS, " ").replace(FEATURING, "").trim().ifEmpty { low }
            return bare.replace(ODD, " ").replace(SPACES, " ").trim()
        }
    }
}
