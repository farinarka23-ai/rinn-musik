package com.auvalys.music.feature.you

/**
 * The genres a recap names (b58, owner: "the share poster must show the top genre too"). A short list of buckets with
 * names people here use ("Pop Indonesia", "Dangdut", "K-Pop", "R&B"); the many genre names of the source fold into
 * them ([RecapGenres.bucketOf]). Pure and unit-tested (RecapGenreTest).
 */
internal enum class Genre {
    POP_ID, POP_JAWA, DANGDUT, CAMPURSARI, KERONCONG, KPOP, JPOP, POP, INDIE, ROCK, METAL, PUNK, HIPHOP, RNB,
    ELECTRONIC, DJ, JAZZ, FOLK, RELIGI, CLASSICAL, REGGAE, LATIN, COUNTRY, BLUES, LOFI,
}

/** Where an artist is from, as far as the genre names care (Indonesia, Korea, Japan, elsewhere or unknown). */
internal enum class Origin { ID, KR, JP, OTHER, UNKNOWN }

/** One genre of a recap and its share (0..100) of the listening whose genre is known. */
internal class GenreShare(val genre: Genre, val percent: Int)

/** The genres of a recap: [top] first; empty when too little of the listening has a known genre. */
internal class RecapGenreResult(val top: List<GenreShare>, val knownShare: Float, val distinct: Int) {
    val lead: Genre? get() = top.firstOrNull()?.genre

    companion object {
        val NONE = RecapGenreResult(emptyList(), 0f, -1)
    }
}

internal object RecapGenres {
    /** The genre shows only when at least this share of the listening has a known genre. */
    const val KNOWN_MIN = 0.3f

    /** A genre is listed (after the first) from this share of the known listening. */
    const val LIST_MIN = 10

    /** At most this many genres are listed. */
    const val LIST_MAX = 3

    /**
     * The bucket of one genre name (English, as the source writes it; case and punctuation do not matter), with the
     * artist's [origin]: "pop music" of an Indonesian artist is Pop Indonesia, of a Korean one K-Pop. Null for names
     * that are not music genres or say nothing useful ("singer-songwriter" is folk, "soundtrack" says nothing).
     * The order of the checks matters: the specific names come before the broad ones ("pop rock" is rock, "indie pop"
     * is indie, "k-pop" is K-Pop).
     */
    fun bucketOf(name: String, origin: Origin = Origin.UNKNOWN): Genre? {
        val n = " " + name.lowercase().replace(Regex("[^a-z0-9&]+"), " ").trim() + " "
        fun part(vararg w: String) = w.any { n.contains(it) }
        return when {
            part("koplo", "dangdut", "jaranan") -> Genre.DANGDUT
            part("campursari") -> Genre.CAMPURSARI
            part("keroncong", "kroncong") -> Genre.KERONCONG
            part("java pop", "javanese", "pop jawa", "pop sunda", "sundanese") -> Genre.POP_JAWA
            part(" k pop", " kpop", "korean", " k indie", " k rock") -> Genre.KPOP
            part(" j pop", " jpop", "japanese", "anime", "city pop", " j rock") -> Genre.JPOP
            part("indonesian pop", "pop indonesia", " indo pop", "pop indo") -> Genre.POP_ID
            part("nasheed", "nasyid", "sholawat", "shalawat", "qasidah", "islamic", "gospel", "worship", "christian", "religious", "devotional") -> Genre.RELIGI
            part(" lo fi", " lofi", "chillhop") -> Genre.LOFI
            part("indie", "bedroom pop", "dream pop", "shoegaze", "math rock", "jangle") -> Genre.INDIE
            part("post punk", "britpop", "garage rock", "new wave") -> Genre.ROCK
            part("metal", "deathcore", "grindcore") -> Genre.METAL
            part("punk", " emo ", "screamo", "hardcore") && !part("happy hardcore") -> Genre.PUNK
            part("hip hop", "hiphop", " rap ", " rap", " trap ", " drill ", " grime ", "boom bap") -> Genre.HIPHOP
            part("r&b", " rnb ", "rhythm and blues", " soul ", "neo soul", " funk ", "motown", "new jack swing", "quiet storm") -> Genre.RNB
            part("funkot", "breakbeat", "jedag", "jungle dutch", "dj remix") -> Genre.DJ
            part("edm", "electronic", "electronica", " house", "techno", "trance", "dubstep", "drum and bass", "dance music", "future bass", "hardstyle", "uk garage", "happy hardcore") -> Genre.ELECTRONIC
            part("jazz", " swing ", "bossa nova", "bebop") -> Genre.JAZZ
            part("blues") -> Genre.BLUES
            part("reggae", " ska ", "dancehall", " dub ") && !part("reggaeton") -> Genre.REGGAE
            part("reggaeton", "latin", "salsa", "bachata", "cumbia") -> Genre.LATIN
            part("country", "bluegrass", "americana") -> Genre.COUNTRY
            part("classical", "orchestral", " opera", "baroque", "chamber music", "symphon") -> Genre.CLASSICAL
            part("folk", "acoustic", "singer songwriter") -> Genre.FOLK
            part("rock", "grunge") -> Genre.ROCK
            part("pop", "ballad", " teen ", "boy band", "girl group", " idol", " dance ") ->
                when (origin) {
                    Origin.ID -> Genre.POP_ID
                    Origin.KR -> Genre.KPOP
                    Origin.JP -> Genre.JPOP
                    else -> Genre.POP
                }
            else -> null
        }
    }

    /**
     * One artist's genres as shares (summing to 1): every genre name of the source votes once for its bucket; names
     * that are not music genres do not vote. Empty when nothing is known.
     */
    fun artistShares(names: List<String>, origin: Origin): Map<Genre, Float> {
        val votes = LinkedHashMap<Genre, Float>()
        for (n in names) bucketOf(n, origin)?.let { votes[it] = (votes[it] ?: 0f) + 1f }
        val sum = votes.values.sum()
        if (sum <= 0f) return emptyMap()
        return votes.mapValues { it.value / sum }
    }

    /**
     * The genres of a recap: each artist's listening ([artists] as listening ms to the artist's genre shares, empty
     * when unknown) is spread over its genres; [totalMs] is all the listening of the period. Shares are of the
     * listening whose genre is known. Nothing shows when that is under [KNOWN_MIN] of [totalMs]. The first genre always
     * shows; up to [LIST_MAX] are listed from [LIST_MIN] % on. Equal shares go to the genre with the lower ordinal.
     */
    fun combine(artists: List<Pair<Long, Map<Genre, Float>>>, totalMs: Long): RecapGenreResult {
        val sums = LinkedHashMap<Genre, Double>()
        var known = 0L
        for ((ms, shares) in artists) {
            if (shares.isEmpty() || ms <= 0L) continue
            known += ms
            for ((g, s) in shares) sums[g] = (sums[g] ?: 0.0) + ms * s
        }
        if (totalMs <= 0L || known <= 0L) return RecapGenreResult.NONE
        val knownShare = (known.toDouble() / totalMs).toFloat().coerceAtMost(1f)
        if (knownShare < KNOWN_MIN) return RecapGenreResult(emptyList(), knownShare, -1)
        val order = sums.entries.sortedWith(compareByDescending<Map.Entry<Genre, Double>> { it.value }.thenBy { it.key.ordinal })
        val parts = LongArray(order.size) { Math.round(order[it].value) }
        val pct = RecapFigures.percents(parts)
        val list = ArrayList<GenreShare>()
        for (i in order.indices) {
            if (list.size >= LIST_MAX) break
            if (i > 0 && pct[i] < LIST_MIN) break
            list += GenreShare(order[i].key, pct[i])
        }
        val distinct = pct.count { it >= (RecapPersonaPicker.GENRE_SHARE * 100).toInt() }
        return RecapGenreResult(list, knownShare, distinct)
    }
}
