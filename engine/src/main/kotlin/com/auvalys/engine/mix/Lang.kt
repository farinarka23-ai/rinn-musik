package com.auvalys.engine.mix

/**
 * The language a song is sung in, as far as shuffle needs it (owner, 29 Nov 2026: "abis lagu jawa ya lagu jawa").
 * Javanese, Sundanese, Indonesian and Malay are [nusantara]: closer to each other than to the rest.
 */
enum class Lang(val nusantara: Boolean = false) {
    JAVANESE(true),
    SUNDANESE(true),
    INDONESIAN(true),
    ENGLISH,
    KOREAN,
    JAPANESE,
    CHINESE,
    ARABIC,
    HINDI,
    THAI,
    SPANISH,
}

/**
 * A guess of a song's language from its title. Scripts decide at once (Hangul, kana, Han, Arabic, Devanagari, Thai);
 * Latin titles count marker words per language. Javanese and Sundanese words weigh double: their titles mix in
 * Indonesian words ("Tak Ikhlasno", "Ojo Dibandingke"), never the other way round. Brackets ("(Official Video)",
 * "[Lirik]", "(feat. ...)") and the part after "feat." are ignored. Returns per-language votes so callers can add the
 * artist's other titles; [best] picks one.
 */
object LangGuess {
    /** Votes per language for one title (empty when nothing points anywhere). */
    fun votes(title: String?): Map<Lang, Float> {
        val raw = title ?: return emptyMap()
        script(raw)?.let { return mapOf(it to 3f) }
        val words = words(clean(raw))
        if (words.isEmpty()) return emptyMap()
        val out = HashMap<Lang, Float>()
        for (w in words) {
            when {
                w in ARABIC_LATIN -> out.merge(Lang.ARABIC, 2f, Float::plus)
                w in JAVANESE -> out.merge(Lang.JAVANESE, 2f, Float::plus)
                w in SUNDANESE -> out.merge(Lang.SUNDANESE, 2f, Float::plus)
                w in INDONESIAN -> out.merge(Lang.INDONESIAN, 1f, Float::plus)
                w in ENGLISH -> out.merge(Lang.ENGLISH, 1f, Float::plus)
                w in SPANISH -> out.merge(Lang.SPANISH, 1f, Float::plus)
            }
        }
        return out
    }

    /**
     * Votes from an artist's name: only its script counts ("BTS (방탄소년단)" is Korean even when the song is called
     * "Dynamite"); Latin names say nothing.
     */
    fun nameVotes(name: String?): Map<Lang, Float> = name?.let(::script)?.let { mapOf(it to 3f) }.orEmpty()

    /** True when a title is Arabic written in Latin letters (sholawat, qasidah): religious songs here. */
    fun arabicLatin(title: String?): Boolean = words(clean(title.orEmpty())).count { it in ARABIC_LATIN } >= 1

    /** The single most likely language of a title, or null. */
    fun guess(title: String?): Lang? = best(votes(title))

    /** The language with most votes when it has at least [min] and clearly leads (ties give null). */
    fun best(votes: Map<Lang, Float>, min: Float = 1f): Lang? {
        val sorted = votes.entries.sortedByDescending { it.value }
        val top = sorted.firstOrNull() ?: return null
        if (top.value < min) return null
        val second = sorted.getOrNull(1)?.value ?: 0f
        return if (top.value > second) top.key else null
    }

    private fun script(s: String): Lang? {
        var han = 0
        for (ch in s) {
            when (ch.code) {
                in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> return Lang.KOREAN
                in 0x3040..0x30FF -> return Lang.JAPANESE
                in 0x0600..0x06FF -> return Lang.ARABIC
                in 0x0900..0x097F -> return Lang.HINDI
                in 0x0E00..0x0E7F -> return Lang.THAI
                in 0x4E00..0x9FFF -> han++
            }
        }
        return if (han >= 2) Lang.CHINESE else null
    }

    /** Without brackets and without "feat. ..." / "ft. ..." tails. */
    private fun clean(s: String): String {
        val sb = StringBuilder()
        var depth = 0
        for (ch in s) {
            when (ch) {
                '(', '[', '{', '【' -> depth++
                ')', ']', '}', '】' -> if (depth > 0) depth--
                else -> if (depth == 0) sb.append(ch)
            }
        }
        val low = sb.toString().lowercase()
        val cut = listOf(" feat.", " feat ", " ft.", " ft ", " featuring ").map { low.indexOf(it) }.filter { it >= 0 }.minOrNull()
        return if (cut != null) low.substring(0, cut) else low
    }

    /** Words of a cleaned title; a word with an apostrophe also gives its parts ("lil'alameen" -> lil, alameen). */
    private fun words(s: String): List<String> =
        s.split(Regex("[^\\p{L}\\p{N}']+")).map { it.trim('\'') }
            .flatMap { w -> if ('\'' in w) listOf(w) + w.split('\'') else listOf(w) }
            .filter { it.length >= 2 && it !in IGNORE }

    /** Words that say nothing about the language (credits, version names, upload words). */
    private val IGNORE =
        setOf(
            "official", "music", "video", "mv", "lyric", "lyrics", "lirik", "audio", "live", "version", "versi", "cover",
            "remix", "feat", "ft", "prod", "hd", "4k", "slowed", "reverb", "sped", "speed", "dj", "full", "bass", "viral",
            "tiktok", "terbaru", "original", "ost", "soundtrack", "acoustic", "akustik", "mix", "edit", "visualizer", "clip",
            "jedag", "jedug", "funkot", "breakbeat", "koplo", "dangdut", "nightcore", "instrumental", "karaoke", "x",
        )

    private val JAVANESE =
        setOf(
            "kowe", "ojo", "opo", "piye", "kepiye", "tresno", "tresna", "tresnaku", "tresnamu", "tresnane", "ati", "atiku",
            "atimu", "atine", "lungo", "lunga", "mulih", "mbalik", "medot", "kelingan", "eling", "sliramu", "slirane", "dewe",
            "dhewe", "dewekan", "loro", "lara", "ambyar", "rasah", "ora", "wes", "wis", "uwis", "karo", "nganti", "tenan",
            "nyawang", "cidro", "cidra", "bojo", "bojoku", "sugeng", "dalu", "ndalu", "kulo", "kula", "panjenengan", "sampean",
            "sampeyan", "iki", "kuwi", "ngene", "ngono", "mbok", "ndhuk", "nduk", "tekan", "tekane", "suwe", "isih", "wong",
            "uwong", "saklawase", "selawase", "gelo", "ngelali", "lali", "lilo", "lila", "ngimpi", "impen", "klebus", "sewu",
            "kutho", "kutha", "udan", "banyu", "tanpo", "satru", "dibandingke", "ikhlasno", "rungkad", "nemen", "purel",
            "bandha", "liyane", "dalan", "kartonyono", "ndang", "dolanan", "dolan", "wedi", "seneng", "nelongso", "kelangan",
            "mbiyen", "biyen", "saiki", "sesuk", "wingi", "iso", "ngerti", "ngerteni", "jodo", "yowes", "campursari",
            "jaranan", "gamelan", "langgam", "tembang", "lamunan", "kangmas", "tresnoku", "ngapusi", "dol",
            "angele", "gendhing", "omah", "ngalor", "ngidul", "lanang", "wadon", "sak",
        )

    private val SUNDANESE =
        setOf(
            "abdi", "anjeun", "kuring", "teu", "henteu", "kumaha", "deudeuh", "nyaah", "bogoh", "kabogoh", "wae", "euy", "jeung",
            "eta", "ieu", "nineung", "kasono", "salira", "moal", "pisan", "nyeri", "peurih", "ceurik", "mojang", "jajaka",
            "akang", "teteh", "sabaraha", "naon", "iraha", "jaipong", "jaipongan", "kacapi", "sunda", "cianjuran",
        )

    private val INDONESIAN =
        setOf(
            "aku", "kau", "kamu", "dia", "kita", "kami", "cinta", "hati", "yang", "dan", "untuk", "untukmu", "tak", "tidak",
            "takkan", "bukan", "jangan", "sayang", "rindu", "kangen", "selamanya", "dirimu", "diriku", "kasih", "cintaku",
            "hatiku", "hatimu", "sampai", "bila", "jika", "mencintaimu", "terima", "akan", "pergi", "pulang", "rumah", "ibu",
            "ayah", "sendiri", "malam", "hari", "hujan", "waktu", "hidup", "mimpi", "bahagia", "luka", "lagi", "masih",
            "sudah", "harus", "bisa", "tanpa", "dengan", "karena", "dari", "ini", "itu", "semua", "tetap", "setia", "salah",
            "cerita", "kisah", "selamat", "tinggal", "jalan", "kembali", "lupa", "maaf", "bersama", "berdua", "denganmu",
            "tentang", "kekasih", "bintang", "bulan", "senja", "pagi", "dunia", "nanti", "sejati", "janji", "ikhlas", "pamit",
            "sakit", "menangis", "tangis", "air", "mata", "lelah", "sepi", "jatuh", "terlalu", "pernah", "mungkin", "begitu",
            "seperti", "hanya", "satu", "dua", "pertama", "terakhir", "rasa", "merindukanmu", "melupakanmu", "pelangi",
            "penjaga", "hati-hati", "untungnya", "sial", "lantas", "tanpamu", "bersamamu", "milikmu", "milikku", "akhirnya",
        )

    private val ENGLISH =
        setOf(
            "the", "you", "your", "me", "my", "i'm", "love", "baby", "heart", "don't", "it's", "of", "in", "on", "to", "and",
            "for", "with", "all", "we", "us", "our", "be", "is", "are", "was", "never", "ever", "forever", "night", "day",
            "time", "life", "world", "home", "girl", "boy", "tonight", "feel", "want", "need", "like", "know", "way", "back",
            "go", "come", "let", "can't", "won't", "without", "someone", "somebody", "nobody", "everything", "nothing",
            "little", "last", "first", "one", "more", "still", "just", "only", "what", "when", "where", "why", "how", "who",
            "this", "that", "there", "here", "down", "lights", "dance", "happy", "perfect", "loved", "faded", "dynamite",
            "funk", "levitating", "blinding", "shape", "say", "tell", "give", "take", "make", "stay", "away", "die", "kiss",
            "dream", "dreams", "sky", "fire", "rain", "lonely", "alone", "goodbye", "hello", "sorry", "please", "yeah", "oh",
        )

    /** Arabic in Latin letters, as sholawat and qasidah titles are written in Indonesia. */
    private val ARABIC_LATIN =
        setOf(
            "habibi", "habibal", "habib", "habibati", "qolbi", "qalbi", "thoybah", "toyibah", "thaybah", "rahmatun", "rahmatan",
            "lil", "alamin", "alameen", "allah", "allahu", "muhammad", "rasul", "rasulullah", "nabi", "nabiyyi", "salamun",
            "alaika", "alaik", "alaihi", "sholli", "shollu", "sholawat", "shalawat", "sholawatan", "solawat", "maula",
            "maulana", "deen", "nurul", "mustofa", "mustafa", "ilahi", "robbi", "rabbi", "tholaal", "badru", "alaina",
            "insyaallah", "subhanallah", "astaghfirullah", "assalamualaikum", "assalamu", "marhaban", "hasbunallah", "hasbi",
            "ilaha", "illallah", "qosidah", "qasidah", "ahlan", "sahlan", "mahabbah", "mahalul", "qiyam", "yaa", "ummi",
            "abi", "jannah", "syafaat", "hubbu", "qomarun", "busyro", "lana", "sallim", "alal", "huwannur", "hadroh",
        )

    private val SPANISH =
        setOf("el", "las", "mi", "tu", "corazón", "amor", "te", "quiero", "despacito", "que", "por", "para", "sin", "bailando", "vida", "noche")
}
