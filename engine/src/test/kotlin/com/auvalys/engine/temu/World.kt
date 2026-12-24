package com.auvalys.engine.temu

import com.auvalys.engine.mix.ArtistGraph
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Real-looking listeners for the Titik Temu tests: five scenes of Indonesia's listening (Javanese dangdut / pop Jawa,
 * Indonesian pop, K-pop, Western pop, religious), their artists and titles, and the related-artist links a phone's
 * artist map learns (YouTube puts the scene's big names in every radio, so they are linked to most of the scene; a
 * few artists cross over). Every phone sees the links a little differently.
 */
internal object World {
    class Scene(
        val name: String,
        val artists: List<String>,
        /** Language codes of the scene's titles and how often each comes. */
        val langs: List<Pair<String, Double>>,
        val energy: ClosedFloatingPointRange<Double>,
        val religious: Boolean,
        /** Real titles of the first artists. */
        val known: Map<String, List<String>>,
        /** Words for more titles of the scene ("Kelingan Udan"). */
        val words: List<String>,
        /** Share of DJ / party versions. */
        val party: Double = 0.0,
    )

    val JAWA =
        Scene(
            "jawa",
            listOf(
                "Denny Caknan", "Happy Asmara", "Didi Kempot", "Guyon Waton", "Ndarboy Genk", "Yeni Inka", "Esa Risty",
                "Niken Salindry", "Arda", "Lavora", "Shepin Misa", "Nella Kharisma", "Via Vallen", "Dory Harsa", "Gilga Sahid",
                "Abah Lala", "Tasya Rosmala", "Safira Inema", "Vita Alvia", "Sasya Arkhisna", "Woro Widowati", "Jihan Audy",
                "Difarina Indra", "Hendra Kumbara",
            ),
            listOf("jv" to 0.72, "id" to 0.28), 0.42..0.82, false,
            mapOf(
                "Denny Caknan" to listOf("Kartonyono Medot Janji", "Los Dol", "Satru", "Sugeng Dalu", "Kangen Kowe", "Wirang", "Cundamani", "Sanes"),
                "Happy Asmara" to listOf("Ojo Dibandingke", "Tak Ikhlasno", "Kalah Cepet", "Dalan Liyane", "Bojo Biduan"),
                "Didi Kempot" to listOf("Cidro", "Pamer Bojo", "Sewu Kutho", "Banyu Langit", "Suket Teki", "Stasiun Balapan"),
                "Guyon Waton" to listOf("Klebus", "Korban Janji", "Lali Rasane Tresno"),
                "Ndarboy Genk" to listOf("Mendung Tanpo Udan", "Balungan Kere", "Ademe Kutho Malang"),
                "Yeni Inka" to listOf("Rungkad", "Ra Jodo"),
                "Esa Risty" to listOf("Tutur Batin", "Nemen"),
            ),
            listOf("Tresno", "Ati", "Kelingan", "Lungo", "Mbalik", "Udan", "Kangen", "Sliramu", "Ambyar", "Cidro", "Janji", "Lali", "Eling", "Nelongso", "Wengi", "Rembulan", "Lintang", "Dalan", "Tekan", "Mati", "Seneng", "Wedi", "Ngimpi", "Kuto"),
            party = 0.12,
        )

    val INDO =
        Scene(
            "indo",
            listOf(
                "Tulus", "Mahalini", "Raisa", "Tiara Andini", "Nadin Amizah", "Bernadya", "Juicy Luicy", "Sheila On 7",
                "Rizky Febian", "Lyodra", "Fiersa Besari", "Hindia", "Afgan", "Judika", "Armada", "Andmesh", "Nadhif Basalamah",
                "Raim Laode", "Tri Suaka", "Ziva Magnolya", "Mahen", "Dewa 19", "Noah", "Rossa",
            ),
            listOf("id" to 0.9, "en" to 0.1), 0.12..0.5, false,
            mapOf(
                "Tulus" to listOf("Hati-Hati di Jalan", "Monokrom", "Interaksi"),
                "Mahalini" to listOf("Sial", "Sisa Rasa", "Melawan Restu"),
                "Raisa" to listOf("Kali Kedua", "Usai di Sini"),
                "Tiara Andini" to listOf("Merasa Indah", "Janji Setia"),
                "Nadin Amizah" to listOf("Bertaut", "Rayuan Perempuan Gila"),
                "Bernadya" to listOf("Untungnya, Hidup Harus Tetap Berjalan", "Satu Bulan"),
                "Juicy Luicy" to listOf("Lantas", "Sialan"),
                "Sheila On 7" to listOf("Dan", "Sephia", "Melompat Lebih Tinggi"),
            ),
            listOf("Cinta", "Hati", "Rindu", "Luka", "Senja", "Pulang", "Sendiri", "Bahagia", "Kembali", "Selamanya", "Janji", "Waktu", "Kisah", "Mimpi", "Hujan", "Bintang", "Pagi", "Rumah", "Diam", "Pergi", "Sepi", "Rasa", "Dunia", "Malam"),
        )

    val KPOP =
        Scene(
            "kpop",
            listOf(
                "NewJeans", "BTS", "BLACKPINK", "Stray Kids", "SEVENTEEN", "TWICE", "aespa", "IVE", "LE SSERAFIM", "(G)I-DLE",
                "IU", "Jung Kook", "ENHYPEN", "TOMORROW X TOGETHER", "ITZY", "NCT DREAM", "Red Velvet", "BIGBANG", "EXO", "Jimin",
            ),
            listOf("ko" to 0.55, "en" to 0.45), 0.55..0.88, false,
            mapOf(
                "NewJeans" to listOf("Hype Boy", "Ditto", "Super Shy", "OMG"),
                "BTS" to listOf("Dynamite", "Butter", "봄날 (Spring Day)"),
                "BLACKPINK" to listOf("How You Like That", "Pink Venom", "Shut Down"),
                "aespa" to listOf("Supernova", "Next Level", "Whiplash"),
                "IVE" to listOf("LOVE DIVE", "I AM", "After LIKE"),
                "IU" to listOf("Love wins all", "밤편지", "Celebrity"),
            ),
            listOf("Love", "Night", "Fire", "Dream", "Star", "Butterfly", "Sweet", "Magic", "Run", "Light", "사랑", "봄", "밤", "꿈", "별", "하루"),
        )

    val BARAT =
        Scene(
            "barat",
            listOf(
                "Taylor Swift", "Ed Sheeran", "The Weeknd", "Dua Lipa", "Bruno Mars", "Billie Eilish", "Olivia Rodrigo",
                "Justin Bieber", "Ariana Grande", "Coldplay", "Imagine Dragons", "Harry Styles", "Sabrina Carpenter", "Lady Gaga",
                "Post Malone", "SZA", "Charlie Puth", "Sia", "Maroon 5", "Rihanna",
            ),
            listOf("en" to 1.0), 0.3..0.78, false,
            mapOf(
                "Taylor Swift" to listOf("Cruel Summer", "Anti-Hero", "Love Story"),
                "Ed Sheeran" to listOf("Perfect", "Shape of You", "Photograph"),
                "The Weeknd" to listOf("Blinding Lights", "Starboy", "Save Your Tears"),
                "Dua Lipa" to listOf("Levitating", "Don't Start Now", "Houdini"),
                "Bruno Mars" to listOf("Uptown Funk", "Die With A Smile", "Just the Way You Are"),
            ),
            listOf("Love", "Night", "Heart", "Fire", "Dream", "Lights", "Forever", "Stay", "Golden", "Summer", "Wild", "Home", "Back", "Alone", "Gold", "Rain"),
        )

    val RELIGI =
        Scene(
            "religi",
            listOf(
                "Sabyan", "Habib Syech Bin Abdul Qodir Assegaf", "Ai Khodijah", "Veve Zulfikar", "Muhammad Hadi Assegaf", "Az-Zahir",
                "Gus Azmi", "Maher Zain", "Opick", "Haddad Alwi", "Wafiq Azizah", "Alma Esbeye",
            ),
            listOf("ar" to 0.65, "id" to 0.35), 0.12..0.42, true,
            mapOf(
                "Sabyan" to listOf("Ya Habibal Qolbi", "Deen Assalam", "Ya Maulana"),
                "Habib Syech Bin Abdul Qodir Assegaf" to listOf("Sholawat Nariyah", "Ya Thoybah", "Padang Bulan"),
                "Maher Zain" to listOf("Rahmatun Lil Alameen", "Insya Allah", "Assalamu Alayka"),
                "Opick" to listOf("Tombo Ati", "Rapuh"),
            ),
            listOf("Ya", "Habibi", "Rasulullah", "Sholawat", "Maulana", "Nabi", "Qolbi", "Robbi", "Ilahi", "Salam", "Mahabbah", "Nurul"),
        )

    val SCENES = listOf(JAWA, INDO, KPOP, BARAT, RELIGI)

    fun sceneOf(artist: String): Scene = SCENES.first { artist in it.artists }

    /** Artists that cross over (a radio of one often has the other): (a, b, weight). */
    private val CROSS =
        listOf(
            Triple("Guyon Waton", "Tri Suaka", 28), Triple("Ndarboy Genk", "Nadhif Basalamah", 22), Triple("Denny Caknan", "Andmesh", 18),
            Triple("BLACKPINK", "Dua Lipa", 30), Triple("BTS", "Coldplay", 34), Triple("Jung Kook", "Justin Bieber", 26),
            Triple("Maher Zain", "Tulus", 15),
        )

    private fun pairNoise(a: String, b: String): Double {
        val (x, y) = if (a < b) a to b else b to a
        return Random((x + "|" + y).hashCode()).nextDouble()
    }

    /** The scene's big names: the first six artists. */
    private fun hub(s: Scene, a: String): Double = if (s.artists.indexOf(a) < 6) 0.35 else 0.0

    /** The 8 neighbours of [artist] as the world knows them, strongest first, weights 1..100. */
    fun neighbours(artist: String): List<TasteLink> {
        val s = sceneOf(artist)
        val scored =
            s.artists.filter { it != artist }.map { it to hub(s, it) + 0.15 * hub(s, artist) + 0.65 * pairNoise(artist, it) }
                .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
        val inScene = scored.take(8).map { (n, a) -> TasteLink(n, (30 + 62 * a / 1.05).roundToInt().coerceIn(1, 100)) }
        val cross = CROSS.mapNotNull { (a, b, w) -> if (a == artist) TasteLink(b, w) else if (b == artist) TasteLink(a, w) else null }
        return (inScene.take(8 - cross.size) + cross)
    }

    /** A YouTube-like id of a recording (the same for every listener). */
    fun idOf(artist: String, title: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        var h = fnv64("$artist|$title")
        val sb = StringBuilder()
        repeat(11) {
            sb.append(alphabet[(h and 63).toInt()])
            h = h ushr 6 or (h shl 58)
        }
        return sb.toString()
    }

    /** The titles of [artist]: its real ones first, then titles made of the scene's words. */
    fun titles(artist: String, n: Int): List<String> {
        val s = sceneOf(artist)
        val out = ArrayList(s.known[artist].orEmpty())
        val r = Random(artist.hashCode())
        var guard = 0
        while (out.size < n && guard++ < 500) {
            val t = s.words[r.nextInt(s.words.size)] + " " + s.words[r.nextInt(s.words.size)]
            if (t.split(' ').distinct().size == 2 && t !in out) out += t
        }
        return out.take(n)
    }

    /** One song as a phone would send it. */
    fun song(artist: String, title: String, w: Int, phone: Random): TasteSong {
        val s = sceneOf(artist)
        val h = Random(fnv64("$artist|$title").toInt())
        var acc = 0.0
        val pick = h.nextDouble()
        var lang = s.langs.last().first
        for ((code, share) in s.langs) {
            acc += share
            if (pick < acc) {
                lang = code
                break
            }
        }
        val party = h.nextDouble() < s.party
        val e = if (party) 80 + h.nextInt(8) else (100 * (s.energy.start + h.nextDouble() * (s.energy.endInclusive - s.energy.start))).roundToInt()
        // most songs are measured; some have only a guess (none)
        val measured = phone.nextDouble() < 0.8 || party
        val t = if (party) "DJ $title Full Bass" else title
        return TasteSong(
            id = idOf(artist, t), t = t, a = listOf(artist), d = 180 + h.nextInt(120),
            th = "https://lh3.googleusercontent.com/${idOf(title, artist)}${idOf(artist, title)}=w544-h544-l90-rj",
            w = w, l = lang, k = if (party) "party" else null, e = if (measured) e else null, r = s.religious,
        )
    }

    /**
     * A listener: [picks] = (artist, songs) in the order they like them; song weights fall like real play counts
     * (the favourite 1000, a long tail), the phone's links for its artists with a little noise of its own.
     */
    fun listener(name: String, picks: List<Pair<String, Int>>, at: Long = 1_764_400_000_000L, songCap: Int = 150): TasteSnapshot {
        val phone = Random(name.hashCode())
        val raw = ArrayList<Pair<String, String>>()
        // songs interleaved by preference: the favourite artists' songs come first, then the rest
        val queues = picks.map { (a, n) -> titles(a, n).map { a to it }.toMutableList() }
        while (queues.any { it.isNotEmpty() }) {
            for ((i, q) in queues.withIndex()) {
                // the first artists give two songs per round
                repeat(if (i < 3) 2 else 1) { if (q.isNotEmpty()) raw += q.removeAt(0) }
            }
        }
        val songs =
            raw.take(songCap).mapIndexed { rank, (a, t) ->
                val w = (1000.0 / (1 + 0.06 * rank) * (0.85 + 0.3 * phone.nextDouble())).roundToInt().coerceIn(1, 1000)
                song(a, t, w, phone)
            }.sortedWith(compareByDescending<TasteSong> { it.w }.thenBy { it.id })
        val weights = LinkedHashMap<String, Double>()
        for (s in songs) weights.merge(s.a.first(), s.w.toDouble(), Double::plus)
        val best = weights.values.maxOrNull() ?: 1.0
        val artists =
            weights.entries.sortedByDescending { it.value }.take(60).map { (a, v) ->
                val nb = neighbours(a).filter { phone.nextDouble() > 0.15 }.map { it.copy(w = (it.w + phone.nextInt(-8, 9)).coerceIn(1, 100)) }
                TasteArtist(a, (1000 * v / best).roundToInt().coerceIn(1, 1000), nb.take(8))
            }
        val langs = HashMap<String, Double>()
        for (s in songs) s.l?.let { langs.merge(it, s.w.toDouble(), Double::plus) }
        val total = langs.values.sum()
        val shares = Codes.LANGS.filter { it in langs }.associateWith { (langs.getValue(it) / total).toFloat() }
        return TasteSnapshot(v = 1, at = at, songs = songs, artists = artists, langs = shares)
    }

    /** The same listener some days later: weights moved by up to a quarter, [swap] songs replaced, links re-learned. */
    fun later(s: TasteSnapshot, swap: Int, seed: Int): TasteSnapshot {
        val r = Random(seed)
        val kept = s.songs.dropLast(swap).map { it.copy(w = (it.w * (0.75 + 0.5 * r.nextDouble())).roundToInt().coerceIn(1, 1000)) }
        val extra =
            s.songs.takeLast(swap).map { old ->
                val a = old.a.first()
                val t = titles(a, 40).firstOrNull { t -> s.songs.none { it.t == t } } ?: (old.t + " Live")
                song(a, t, old.w, r)
            }
        val songs = (kept + extra).sortedWith(compareByDescending<TasteSong> { it.w }.thenBy { it.id })
        val artists = s.artists.map { a -> a.copy(w = (a.w * (0.8 + 0.4 * r.nextDouble())).roundToInt().coerceIn(1, 1000), nb = a.nb.map { it.copy(w = (it.w + r.nextInt(-6, 7)).coerceIn(1, 100)) }) }
        return s.copy(at = s.at + 7 * 86_400_000L, songs = songs, artists = artists)
    }

    /** [n] artists of a scene from [from], every [step]-th. */
    fun pick(scene: Scene, from: Int, step: Int, n: Int, songs: Int): List<Pair<String, Int>> =
        (0 until n).map { scene.artists[(from + it * step) % scene.artists.size] to songs }

    // the test listeners
    val jawaA by lazy { listener("Rizal", pick(JAWA, 0, 2, 12, 9)) }
    val jawaB by lazy { listener("Dapz", pick(JAWA, 1, 2, 12, 9)) }
    val jawaC by lazy { listener("Sari", pick(JAWA, 0, 3, 8, 9) + pick(JAWA, 1, 4, 4, 6)) }
    val indoA by lazy { listener("Nadia", pick(INDO, 0, 1, 14, 8)) }
    val indoB by lazy { listener("Bima", pick(INDO, 10, 1, 14, 8)) }
    val indoC by lazy { listener("Andi", pick(INDO, 14, 1, 10, 10)) }
    val kpopA by lazy { listener("Ayu", pick(KPOP, 0, 1, 14, 8)) }
    val kpopB by lazy { listener("Citra", pick(KPOP, 7, 1, 13, 8)) }
    val kpopC by lazy { listener("Putri", pick(KPOP, 14, 1, 6, 12)) }
    val baratA by lazy { listener("Kevin", pick(BARAT, 0, 1, 14, 8)) }
    val religiA by lazy { listener("Fatimah", pick(RELIGI, 0, 1, 10, 9)) }

    /** Javanese first, some Indonesian pop. */
    val campurA by lazy { listener("Eko", pick(JAWA, 0, 3, 7, 9) + pick(INDO, 0, 2, 5, 7)) }

    /** Western pop and K-pop. */
    val campurB by lazy { listener("Laras", pick(BARAT, 0, 2, 7, 8) + pick(KPOP, 0, 2, 6, 7)) }

    /** The artist map a phone would learn from radios of [artists] (for the builder tests). */
    fun graph(artists: List<String>): ArtistGraph {
        val g = ArtistGraph()
        for (a in artists) {
            val radio = neighbours(a).flatMap { l -> titles(l.n, 3).map { it to listOf(l.n) } }
            g.learnRadio("radio-$a", listOf(a), radio)
            g.learnRadio("radio2-$a", listOf(a), radio.reversed().take(10))
        }
        return g
    }
}
