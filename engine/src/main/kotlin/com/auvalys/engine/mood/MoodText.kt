package com.auvalys.engine.mood

/**
 * A first guess of a song's mood from its words, for songs the [MoodMeter] has not heard yet (0 calm .. 1 party, the
 * same scale as [SongMood.energy]; the values sit where the meter put such songs: slowed 0.04, DJ 0.66-0.87). Only
 * words that change how a song sounds count: a DJ or remix version, a slowed or sped-up edit, an acoustic or piano take.
 * A plain title says nothing (null): sad lyrics do not make a track calm.
 */
object MoodText {
    /** Edits that make any song calm, whatever else the title says ("DJ ... slowed reverb" is slow). */
    private val SLOWED = listOf("slowed", "reverb", "lofi", "lo-fi", "lo fi", "lullaby", "nina bobo")

    /** Party versions. */
    private val PARTY =
        listOf(
            "dj", "funkot", "breakbeat", "break beat", "jedag jedug", "jedag-jedug", "jedagjedug", "jungle dutch", "dugem",
            "full bass", "bass boosted", "nightcore", "phonk", "hardstyle", "edm", "house music",
        )

    /** Livelier but not quite a party. */
    private val LIVELY = listOf("remix", "rmx", "mashup", "sped up", "speed up", "koplo", "goyang", "party", "jaipong")

    /** Quieter takes. */
    private val CALM = listOf("acoustic", "akustik", "unplugged", "piano version", "piano cover", "versi piano", "instrumental", "string version", "orchestra")

    /** What kind of version a title names. */
    enum class Kind(val energy: Float) { SLOWED(0.1f), PARTY(0.82f), LIVELY(0.7f), CALM(0.2f) }

    /** The guess for a song, or null when its words say nothing about the sound. */
    fun guess(title: String?, artist: String? = null): Float? = kind(title, artist)?.energy

    /** The version a title names (slowed edit, DJ / party version, remix, acoustic take), or null. */
    fun kind(title: String?, artist: String? = null): Kind? {
        val t = normal(title.orEmpty())
        if (t.isEmpty()) return null
        if (SLOWED.any { has(t, it) }) return Kind.SLOWED
        val a = normal(artist.orEmpty())
        if (PARTY.any { has(t, it) } || has(a, "dj")) return Kind.PARTY
        if (LIVELY.any { has(t, it) }) return Kind.LIVELY
        if (CALM.any { has(t, it) }) return Kind.CALM
        return null
    }

    /** Religious songs (sholawat, qasidah, nasyid, rohani): kept among their own kind. */
    fun religious(title: String?, artist: String? = null): Boolean {
        val t = normal(title.orEmpty() + " " + artist.orEmpty())
        return RELIGIOUS.any { has(t, it) }
    }

    private val RELIGIOUS =
        listOf(
            "sholawat", "shalawat", "solawat", "salawat", "qasidah", "qosidah", "kasidah", "nasyid", "hadroh", "hadrah",
            "religi", "rohani", "ya habibi", "ya nabi", "ya rasulullah", "rasulullah", "allahumma", "astaghfirullah",
            "subhanallah", "alhamdulillah", "bismillah", "maulid", "worship", "lagu rohani", "pujian",
        )

    /** Lower case, every run of non-letters and non-digits (dashes stay) becomes one space, padded with spaces. */
    private fun normal(s: String): String {
        if (s.isBlank()) return ""
        val sb = StringBuilder(s.length + 2).append(' ')
        var space = true
        for (ch in s.lowercase()) {
            val keep = ch.isLetterOrDigit() || ch == '-'
            if (keep) {
                sb.append(ch)
                space = false
            } else if (!space) {
                sb.append(' ')
                space = true
            }
        }
        if (!space) sb.append(' ')
        return sb.toString()
    }

    /** [word] (one or more words) as whole words in a [normal] text. */
    private fun has(text: String, word: String): Boolean = text.contains(" $word ")
}
