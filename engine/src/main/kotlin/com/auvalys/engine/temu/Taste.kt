package com.auvalys.engine.temu

import com.auvalys.engine.mix.ArtistGraph
import com.auvalys.engine.mix.Lang
import com.auvalys.engine.mix.MixSong
import com.auvalys.engine.mood.MoodText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.math.roundToInt

/*
 * Titik Temu taste snapshot (docs/spec/TITIK-TEMU.md sections 4, 5 and 10). The public names here are a fixed
 * contract between the engine, the app and the server.
 */

/** One song of a member's taste. [w] 1..1000, [d] seconds, [l] language code, [k] kind code, [e] energy 0..100. */
@Serializable
data class TasteSong(
    val id: String,
    val t: String = "",
    val a: List<String> = emptyList(),
    val d: Int? = null,
    val th: String? = null,
    val w: Int = 1,
    val l: String? = null,
    val k: String? = null,
    val e: Int? = null,
    val r: Boolean = false,
)

/** A related artist from the phone's artist map, [w] 1..100. */
@Serializable
data class TasteLink(val n: String, val w: Int = 1)

/** One artist of a member's taste, [w] 1..1000, [nb] at most 8 related artists. */
@Serializable
data class TasteArtist(val n: String, val w: Int = 1, val nb: List<TasteLink> = emptyList())

/** What a member shares: best songs and artists of the last 180 days and the language shares. */
@Serializable
data class TasteSnapshot(
    val v: Int = 1,
    val at: Long = 0L,
    val songs: List<TasteSong> = emptyList(),
    val artists: List<TasteArtist> = emptyList(),
    val langs: Map<String, Float> = emptyMap(),
)

/**
 * The snapshot's codes: languages `jv su id en ko ja zh ar hi th es` (= [Lang] in its order) and version kinds
 * `slowed party lively calm` (= [MoodText.Kind]). Codes are read case-insensitively; anything else is unknown (null).
 */
object Codes {
    fun langCode(l: Lang): String =
        when (l) {
            Lang.JAVANESE -> "jv"
            Lang.SUNDANESE -> "su"
            Lang.INDONESIAN -> "id"
            Lang.ENGLISH -> "en"
            Lang.KOREAN -> "ko"
            Lang.JAPANESE -> "ja"
            Lang.CHINESE -> "zh"
            Lang.ARABIC -> "ar"
            Lang.HINDI -> "hi"
            Lang.THAI -> "th"
            Lang.SPANISH -> "es"
        }

    fun kindCode(k: MoodText.Kind): String =
        when (k) {
            MoodText.Kind.SLOWED -> "slowed"
            MoodText.Kind.PARTY -> "party"
            MoodText.Kind.LIVELY -> "lively"
            MoodText.Kind.CALM -> "calm"
        }

    /** Every language code, in [Lang] order. */
    val LANGS: List<String> = Lang.entries.map(::langCode)

    /** Every kind code, in [MoodText.Kind] order. */
    val KINDS: List<String> = MoodText.Kind.entries.map(::kindCode)

    private val LANG_OF: Map<String, Lang> = Lang.entries.associateBy(::langCode)
    private val KIND_OF: Map<String, MoodText.Kind> = MoodText.Kind.entries.associateBy(::kindCode)

    /** The language of a code ("jv"), or null for null or an unknown code. */
    fun lang(code: String?): Lang? = code?.let { LANG_OF[it.trim().lowercase()] }

    /** The kind of a code ("party"), or null for null or an unknown code. */
    fun kind(code: String?): MoodText.Kind? = code?.let { KIND_OF[it.trim().lowercase()] }
}

object TasteJson {
    const val MAX_SONGS = 150
    const val MAX_ARTISTS = 60
    const val MAX_LINKS = 8
    const val MAX_ID = 32
    const val MAX_TITLE = 200
    const val MAX_NAME = 100
    const val MAX_SONG_ARTISTS = 3
    const val MAX_THUMB = 500

    /** Longest song length kept (seconds); longer or not positive = unknown. */
    const val MAX_DURATION = 86_400

    /** The size [TasteBuilder] keeps a snapshot's JSON under (UTF-8 bytes); the server takes up to 128 KB. */
    const val MAX_BYTES = 64 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
        isLenient = false
    }

    fun write(s: TasteSnapshot): String = json.encodeToString(TasteSnapshot.serializer(), s)

    /** The snapshot in [text], cut to the limits ([tidy]); null when it is not a snapshot. */
    fun read(text: String): TasteSnapshot? = runCatching { tidy(json.decodeFromString(TasteSnapshot.serializer(), text)) }.getOrNull()

    fun readElement(e: JsonElement): TasteSnapshot? = runCatching { tidy(json.decodeFromJsonElement(TasteSnapshot.serializer(), e)) }.getOrNull()

    /**
     * [s] within the limits of section 4, whatever another phone sent: songs need an id of at most [MAX_ID] letters,
     * digits, '_' or '-' (YouTube video ids; a later copy of an id is dropped), titles are cut to [MAX_TITLE], artist
     * names to [MAX_NAME] (at most [MAX_SONG_ARTISTS] per song, the same artist by [ArtistGraph.key] once), covers
     * only https up to [MAX_THUMB] characters, unknown language or kind codes become null, `w` 1..1000, `e` 0..100,
     * `d` 1..[MAX_DURATION] or null; at most [MAX_SONGS] songs, [MAX_ARTISTS] artists (each key once) with at most
     * [MAX_LINKS] links (`w` 1..100, not to the artist itself), `langs` only known codes with values 0..1 (in [Lang]
     * order). Control characters in texts become spaces.
     */
    fun tidy(s: TasteSnapshot): TasteSnapshot {
        val ids = HashSet<String>()
        val songs = ArrayList<TasteSong>(minOf(s.songs.size, MAX_SONGS))
        for (x in s.songs) {
            if (songs.size >= MAX_SONGS) break
            val id = x.id.trim()
            if (!validId(id) || !ids.add(id)) continue
            songs +=
                TasteSong(
                    id = id,
                    t = text(x.t, MAX_TITLE),
                    a = names(x.a, MAX_SONG_ARTISTS),
                    d = x.d?.takeIf { it in 1..MAX_DURATION },
                    th = thumb(x.th),
                    w = x.w.coerceIn(1, 1000),
                    l = Codes.lang(x.l)?.let(Codes::langCode),
                    k = Codes.kind(x.k)?.let(Codes::kindCode),
                    e = x.e?.coerceIn(0, 100),
                    r = x.r,
                )
        }
        val keys = HashSet<String>()
        val artists = ArrayList<TasteArtist>(minOf(s.artists.size, MAX_ARTISTS))
        for (x in s.artists) {
            if (artists.size >= MAX_ARTISTS) break
            val n = text(x.n, MAX_NAME)
            val k = ArtistGraph.key(n)
            if (k.isEmpty() || !keys.add(k)) continue
            val linkKeys = HashSet<String>().apply { add(k) }
            val nb = ArrayList<TasteLink>(minOf(x.nb.size, MAX_LINKS))
            for (l in x.nb) {
                if (nb.size >= MAX_LINKS) break
                val ln = text(l.n, MAX_NAME)
                val lk = ArtistGraph.key(ln)
                if (lk.isEmpty() || !linkKeys.add(lk)) continue
                nb += TasteLink(ln, l.w.coerceIn(1, 100))
            }
            artists += TasteArtist(n, x.w.coerceIn(1, 1000), nb)
        }
        val langs = LinkedHashMap<String, Float>()
        val given = HashMap<String, Float>()
        for ((c, v) in s.langs) {
            val code = Codes.lang(c)?.let(Codes::langCode) ?: continue
            if (!v.isFinite()) continue
            given[code] = maxOf(given[code] ?: 0f, v.coerceIn(0f, 1f))
        }
        for (c in Codes.LANGS) given[c]?.let { if (it > 0f) langs[c] = it }
        return TasteSnapshot(v = s.v, at = s.at, songs = songs, artists = artists, langs = langs)
    }

    /** A YouTube-like id: 1..[MAX_ID] characters of letters, digits, '_' and '-'. */
    internal fun validId(id: String): Boolean =
        id.isNotEmpty() && id.length <= MAX_ID && id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }

    /** Trimmed, control characters as spaces, cut to [max] characters (never inside a surrogate pair). */
    internal fun text(s: String, max: Int): String {
        var t = s
        if (t.any { it.isISOControl() }) t = String(CharArray(t.length) { if (t[it].isISOControl()) ' ' else t[it] })
        t = t.trim()
        if (t.length <= max) return t
        var end = max
        if (Character.isHighSurrogate(t[end - 1])) end--
        return t.substring(0, end).trimEnd()
    }

    private fun names(list: List<String>, max: Int): List<String> {
        val out = ArrayList<String>(minOf(list.size, max))
        val keys = HashSet<String>()
        for (raw in list) {
            if (out.size >= max) break
            val n = text(raw, MAX_NAME)
            val k = ArtistGraph.key(n)
            if (k.isNotEmpty() && keys.add(k)) out += n
        }
        return out
    }

    private fun thumb(th: String?): String? {
        val t = th?.trim() ?: return null
        if (t.length > MAX_THUMB || !t.startsWith("https://", ignoreCase = true) || t.length <= 8) return null
        return if (t.any { it.isWhitespace() || it.isISOControl() }) null else t
    }
}

/** One song the phone knows, with its listening in two windows: [recentMs] the last 30 days, [olderMs] 30..180 days. */
class TastePlay(
    val id: String,
    val title: String,
    val artists: List<String>,
    val durationSec: Int?,
    val thumbnail: String?,
    val recentMs: Long,
    val olderMs: Long,
    val liked: Boolean,
    /** Measured energy 0..1 (MoodBook), or null. */
    val energy: Float?,
)

/**
 * The phone's taste snapshot (section 4) from its listening of the last 180 days.
 *
 * - A song's score = recentMs + [OLDER] x olderMs: listening of the last 30 days counts fully, older listening 0.35
 *   per millisecond, which is what an exponential decay with a half-life of about 50 days gives on average over the
 *   two windows. A liked song gets x [LIKED] plus [LIKED_EXTRA_MS] (a like is worth a quarter more listening and
 *   about one more play). Songs with less than 30 s of listening in total are left out; only ids
 *   [TasteJson.tidy] accepts (YouTube video ids) are kept. `w` = 1000 x score / best score.
 * - Per song (via [MixSong.of] with the artist map's [ArtistGraph.langVotesOf] / [ArtistGraph.sceneVotesOf] of the main
 *   artist): `l` the song's language (or, when its words and the artist's titles say nothing, the language that clearly
 *   leads around the artist), `k` the version kind, `r` religious, `e` the measured energy, else the kind's energy,
 *   else null (no guess is sent: receivers use [com.auvalys.engine.mix.MixOrder.ORDINARY]).
 * - Artists: every kept song's score goes to its first artist and [LATER_ARTIST] of it to the second and third
 *   (by [ArtistGraph.key], spelled as in the best song); best 60, `w` = 1000 x score / best; `nb` = the artist map's 8
 *   strongest neighbours ([ArtistGraph.neighbours]), `w` = 100 x relation.
 * - `langs`: the share of the 150 songs' scores per language (a song without its own language adds half its score
 *   spread over the languages around it); shares below 0.005 are left out, three decimals.
 * - The JSON stays under [TasteJson.MAX_BYTES]: when long titles and covers would pass it, the weakest songs go first,
 *   then links, then the weakest artists.
 */
object TasteBuilder {
    const val OLDER = 0.35
    const val LIKED = 1.25
    const val LIKED_EXTRA_MS = 180_000.0
    const val MIN_MS = 30_000L
    const val LATER_ARTIST = 0.4

    /** The score of one play row (see the class). */
    fun score(p: TastePlay): Double {
        val base = p.recentMs.coerceAtLeast(0L) + OLDER * p.olderMs.coerceAtLeast(0L)
        return if (p.liked) base * LIKED + LIKED_EXTRA_MS else base
    }

    /** The snapshot to upload from the phone's [plays] and its artist map [graph]. */
    fun build(plays: List<TastePlay>, graph: ArtistGraph?, now: Long): TasteSnapshot {
        // one row per id (the app should send each once; if not, the listening adds up)
        val merged = sortedMapOf<String, TastePlay>()
        for (p in plays) {
            val id = p.id.trim()
            if (!TasteJson.validId(id)) continue
            val old = merged[id]
            merged[id] =
                if (old == null) {
                    p
                } else {
                    TastePlay(
                        id, old.title.ifBlank { p.title }, old.artists.ifEmpty { p.artists }, old.durationSec ?: p.durationSec,
                        old.thumbnail ?: p.thumbnail, old.recentMs + p.recentMs, old.olderMs + p.olderMs, old.liked || p.liked,
                        old.energy ?: p.energy,
                    )
                }
        }
        val kept =
            merged.entries
                .filter { (_, p) -> p.recentMs.coerceAtLeast(0L) + p.olderMs.coerceAtLeast(0L) >= MIN_MS }
                .map { (id, p) -> Scored(id, p, score(p)) }
                .sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.id })
        val best = kept.firstOrNull()?.score ?: return TasteSnapshot(at = now)
        if (best <= 0.0) return TasteSnapshot(at = now)
        val top = kept.take(TasteJson.MAX_SONGS)

        // artists: all kept songs, the first artist fully, the next two partly
        val artistScore = HashMap<String, Double>()
        val artistName = HashMap<String, String>()
        for (s in kept) {
            for ((i, name) in s.names.withIndex()) {
                val k = ArtistGraph.key(name)
                artistName.putIfAbsent(k, name)
                artistScore[k] = (artistScore[k] ?: 0.0) + if (i == 0) s.score else LATER_ARTIST * s.score
            }
        }
        val rankedArtists =
            artistScore.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }).take(TasteJson.MAX_ARTISTS)
        val bestArtist = rankedArtists.firstOrNull()?.value ?: 1.0
        val artists =
            rankedArtists.map { (k, v) ->
                val name = artistName.getValue(k)
                val nb =
                    graph?.neighbours(name, TasteJson.MAX_LINKS).orEmpty().mapNotNull { (nk, r) ->
                        val w = (100f * r).roundToInt()
                        if (w < 1 || nk == k) null else TasteLink(artistName[nk] ?: nk, w.coerceAtMost(100))
                    }
                TasteArtist(name, (1000.0 * v / bestArtist).roundToInt().coerceIn(1, 1000), nb)
            }

        // songs with language, kind, energy and religious; language shares from the scores
        val shares = DoubleArray(Lang.entries.size)
        val songs =
            top.map { s ->
                val p = s.play
                val main = s.names.firstOrNull()
                val measured = p.energy?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                val mix =
                    MixSong.of(
                        p.title, s.names, measured,
                        main?.let { graph?.langVotesOf(it) }.orEmpty(), main?.let { graph?.sceneVotesOf(it) }.orEmpty(),
                    )
                val vec = mix.langs
                val lang = mix.lang ?: vec?.let { v -> v.indices.maxByOrNull { v[it] }?.takeIf { v[it] * v[it] >= 0.5f }?.let { Lang.entries[it] } }
                if (mix.lang != null) {
                    shares[mix.lang.ordinal] += s.score
                } else if (vec != null) {
                    val sum = vec.sum().toDouble()
                    if (sum > 0) for (i in vec.indices) shares[i] += 0.5 * s.score * vec[i] / sum
                }
                val energy = measured ?: MoodText.guess(p.title, main)
                TasteSong(
                    id = s.id,
                    t = TasteJson.text(p.title, TasteJson.MAX_TITLE),
                    a = s.names,
                    d = p.durationSec?.takeIf { it in 1..TasteJson.MAX_DURATION },
                    th = p.thumbnail?.trim()?.takeIf { it.length in 9..TasteJson.MAX_THUMB && it.startsWith("https://", true) && it.none(Char::isWhitespace) },
                    w = (1000.0 * s.score / best).roundToInt().coerceIn(1, 1000),
                    l = lang?.let(Codes::langCode),
                    k = mix.kind?.let(Codes::kindCode),
                    e = energy?.let { (it * 100f).roundToInt().coerceIn(0, 100) },
                    r = mix.religious,
                )
            }
        val total = shares.sum()
        val langs = LinkedHashMap<String, Float>()
        if (total > 0) {
            for (l in Lang.entries) {
                val v = shares[l.ordinal] / total
                if (v >= 0.005) langs[Codes.langCode(l)] = (Math.round(v * 1000.0) / 1000.0).toFloat()
            }
        }
        return fit(TasteSnapshot(v = 1, at = now, songs = songs, artists = artists, langs = langs))
    }

    private class Scored(val id: String, val play: TastePlay, val score: Double) {
        val names: List<String> =
            play.artists.map { TasteJson.text(it, TasteJson.MAX_NAME) }.filter { ArtistGraph.key(it).isNotEmpty() }
                .distinctBy(ArtistGraph::key).take(TasteJson.MAX_SONG_ARTISTS)
    }

    private fun bytes(s: TasteSnapshot): Int = TasteJson.write(s).toByteArray(Charsets.UTF_8).size

    /** [s] cut until its JSON is under [TasteJson.MAX_BYTES] (with a margin): weakest songs, then links, then artists. */
    private fun fit(s: TasteSnapshot): TasteSnapshot {
        val limit = TasteJson.MAX_BYTES - 1024
        var cur = s
        var size = bytes(cur)
        if (size > limit && cur.songs.size > 20) {
            // the most songs (at least 20) that fit
            var lo = 20
            var hi = cur.songs.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (bytes(cur.copy(songs = s.songs.take(mid))) <= limit) lo = mid else hi = mid - 1
            }
            cur = cur.copy(songs = s.songs.take(lo))
            size = bytes(cur)
        }
        if (size > limit) {
            cur = cur.copy(artists = cur.artists.map { it.copy(nb = it.nb.take(3)) })
            size = bytes(cur)
        }
        while (size > limit && cur.artists.size > 10) {
            cur = cur.copy(artists = cur.artists.dropLast(5))
            size = bytes(cur)
        }
        while (size > limit && cur.songs.isNotEmpty()) {
            cur = cur.copy(songs = cur.songs.dropLast(1))
            size = bytes(cur)
        }
        return cur
    }
}
