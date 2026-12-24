package com.auvalys.music.feature.you

import android.content.Context
import android.util.Log
import com.auvalys.engine.mix.ArtistGraph
import com.auvalys.engine.mix.Lang
import com.auvalys.engine.mix.LangGuess
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.playback.MixBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Where a recap's genres come from (b58, decision in FEATURES 11.6): Wikidata, whose data is CC0 (no key, no account),
 * for the top artists only, cached for months in `files/recap_genres.tsv`; and, for artists Wikidata does not know, what
 * the app already knows locally (the language the shuffle learned for the artist, and genre words in the song titles:
 * "koplo", "sholawat", "DJ ... remix"). MusicBrainz was considered and not used: its genre tags are supplementary data
 * under CC BY-NC-SA, not CC0.
 *
 * What is sent: the names of up to ten top artists, one search each, then one query for the genres of the candidates,
 * with the user agent Wikimedia asks for. Nothing else leaves the phone. The addresses and the agent are sealed
 * (docs/spec/SEAL.md). Without the network, with a closed vault or on any error the local guess is used.
 */
internal object RecapGenreSource {
    private const val TAG = "RecapGenres"
    private const val FILE = "recap_genres.tsv"

    /** Artists asked at most. */
    const val TOP = 10

    /** A known artist's genres are kept this long; an unknown one is asked again after [UNKNOWN_MS]. */
    private const val KNOWN_MS = 120L * 86_400_000L
    private const val UNKNOWN_MS = 21L * 86_400_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    /** One cached answer: the genre names Wikidata gives (empty = not found) and where the artist is from. */
    internal class Entry(val at: Long, val origin: Origin, val names: List<String>)

    /**
     * The genres of a recap of [r]: Wikidata for the top artists (cache first), the local guess for the rest. Runs on
     * the IO dispatcher; at most about 20 s, after which what is known is used.
     */
    suspend fun genres(graph: AppGraph, context: Context, r: Rankings): RecapGenreResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val top = r.artists.filter { it.ms > 0 }.take(TOP)
                if (top.isEmpty()) return@runCatching RecapGenreResult.NONE
                val file = File(context.filesDir, FILE)
                val cache = synchronized(lock) { read(file) }
                val now = System.currentTimeMillis()
                val missing = top.filter { a -> cache[ArtistGraph.key(a.name)]?.let { now - it.at > (if (it.names.isEmpty()) UNKNOWN_MS else KNOWN_MS) } ?: true }
                if (missing.isNotEmpty()) {
                    val found = withTimeoutOrNull(20_000L) { ask(graph, missing.map { it.name }) }
                    if (found != null) {
                        for (a in missing) cache[ArtistGraph.key(a.name)] = found[a.name] ?: Entry(now, Origin.UNKNOWN, emptyList())
                        synchronized(lock) { write(file, cache) }
                    }
                }
                val parts =
                    top.map { a ->
                        val e = cache[ArtistGraph.key(a.name)]
                        val shares = e?.takeIf { it.names.isNotEmpty() }?.let { RecapGenres.artistShares(it.names, it.origin) }.orEmpty()
                        a.ms to shares.ifEmpty { local(a, r) }
                    }
                RecapGenres.combine(parts, r.totalMs)
            }.onFailure { Log.w(TAG, "genres failed", it) }.getOrDefault(RecapGenreResult.NONE)
        }

    /**
     * The local guess for an artist Wikidata does not know: genre words in the titles of the artist's songs in the
     * recap, else the language of the artist's songs (the shuffle's map, then the titles).
     */
    internal fun local(a: RankedArtist, r: Rankings): Map<Genre, Float> {
        val titles = r.songs.filter { s -> a.key in s.artistKeys || s.song.artistNames.contains(a.name) }.map { it.song.title }
        localFromTitles(titles)?.let { return mapOf(it to 1f) }
        val lang = runCatching { MixBook.langOf(a.name) }.getOrNull() ?: LangGuess.best(titles.fold(HashMap<Lang, Float>()) { m, t -> LangGuess.votes(t).forEach { (l, v) -> m[l] = (m[l] ?: 0f) + v }; m }, min = 2f)
        return langGenre(lang)?.let { mapOf(it to 1f) }.orEmpty()
    }

    /** A genre the titles name themselves (most of them): dangdut and koplo, sholawat, DJ remixes. Null when they do not. */
    internal fun localFromTitles(titles: List<String>): Genre? {
        if (titles.isEmpty()) return null
        val votes = HashMap<Genre, Int>()
        for (t in titles) {
            val l = " " + t.lowercase().replace(Regex("[^a-z0-9]+"), " ") + " "
            val g =
                when {
                    l.contains(" koplo ") || l.contains(" dangdut ") -> Genre.DANGDUT
                    l.contains(" campursari ") -> Genre.CAMPURSARI
                    LangGuess.arabicLatin(t) || l.contains(" sholawat ") || l.contains(" shalawat ") -> Genre.RELIGI
                    (l.startsWith(" dj ") || l.contains(" remix ")) && (l.contains(" dj ") || l.contains(" jedag ") || l.contains(" breakbeat ") || l.contains(" funkot ")) -> Genre.DJ
                    else -> null
                }
            if (g != null) votes[g] = (votes[g] ?: 0) + 1
        }
        val best = votes.maxByOrNull { it.value } ?: return null
        return if (best.value * 2 > titles.size) best.key else null
    }

    /** The scene a language stands for: Korean K-Pop, Japanese J-Pop, Javanese and Sundanese Pop Jawa, Indonesian Pop Indonesia, Arabic religious. */
    internal fun langGenre(lang: Lang?): Genre? =
        when (lang) {
            Lang.KOREAN -> Genre.KPOP
            Lang.JAPANESE -> Genre.JPOP
            Lang.JAVANESE, Lang.SUNDANESE -> Genre.POP_JAWA
            Lang.INDONESIAN -> Genre.POP_ID
            Lang.ARABIC -> Genre.RELIGI
            else -> null
        }

    /** Where the shuffle says the artist's songs are from (to pick the right one of two artists with the same name). */
    private fun originHint(name: String): Origin =
        when (runCatching { MixBook.langOf(name) }.getOrNull()) {
            Lang.INDONESIAN, Lang.JAVANESE, Lang.SUNDANESE -> Origin.ID
            Lang.KOREAN -> Origin.KR
            Lang.JAPANESE -> Origin.JP
            null -> Origin.UNKNOWN
            else -> Origin.OTHER
        }

    // ---- Wikidata -----------------------------------------------------------------------------------------------------

    /** Asks Wikidata about [names]: one search per name, then one query for the candidates' kind, country and genres. */
    private fun ask(graph: AppGraph, names: List<String>): Map<String, Entry>? {
        val api = Sealed.wikiApi() ?: return null
        val sparql = Sealed.wikiQuery() ?: return null
        val agent = Sealed.wikiAgent(BuildConfig.VERSION_NAME) ?: return null
        val client = graph.http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        fun get(url: String): String? {
            val req = Request.Builder().url(url).header("User-Agent", agent).header("Accept", "application/json").build()
            return client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }
        val candidates = LinkedHashMap<String, List<String>>()
        for (n in names) {
            val url = api.toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("action", "wbsearchentities")?.addQueryParameter("search", n)?.addQueryParameter("language", "en")
                ?.addQueryParameter("uselang", "en")?.addQueryParameter("type", "item")?.addQueryParameter("limit", "7")
                ?.addQueryParameter("format", "json")?.addQueryParameter("maxlag", "5")?.build()?.toString() ?: return null
            val body = runCatching { get(url) }.getOrNull() ?: continue
            candidates[n] = searchMatches(body, n)
        }
        val ids = candidates.values.flatten().distinct()
        val facts = if (ids.isEmpty()) emptyMap() else {
            val q = query(ids)
            val url = sparql.toHttpUrlOrNull()?.newBuilder()?.addQueryParameter("query", q)?.addQueryParameter("format", "json")?.build()?.toString() ?: return null
            val body = runCatching { get(url) }.getOrNull() ?: return null
            parseQuery(body)
        }
        val now = System.currentTimeMillis()
        return candidates.mapValues { (n, cands) -> choose(cands, facts, originHint(n))?.let { f -> Entry(now, f.origin, f.genres) } ?: Entry(now, Origin.UNKNOWN, emptyList()) }
    }

    /** The ids of the search results whose label or alias is the name itself (case aside). */
    internal fun searchMatches(body: String, name: String): List<String> {
        val root = json.parseToJsonElement(body).jsonObject
        val results = root["search"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val text = (o["match"] as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull ?: o["label"]?.jsonPrimitive?.contentOrNull
            if (text != null && text.trim().equals(name.trim(), ignoreCase = true)) id else null
        }
    }

    /** What the query says of one candidate: a person or a group, its country and its genre names (English). */
    internal class Facts(val musician: Boolean, val origin: Origin, val genres: List<String>)

    /** People (Q5) and musical groups of the kinds artists are; albums, songs and books are not artists. */
    private val ARTIST_KINDS = setOf("Q5", "Q215380", "Q5741069", "Q641066", "Q216337", "Q9212979", "Q2088357")

    private fun query(ids: List<String>): String =
        """
        SELECT ?item ?kind ?country ?genreLabel WHERE {
          VALUES ?item { ${ids.joinToString(" ") { "wd:$it" }} }
          ?item wdt:P136 ?genre .
          ?genre rdfs:label ?genreLabel . FILTER(LANG(?genreLabel) = "en")
          OPTIONAL { ?item wdt:P31 ?kind . }
          OPTIONAL { ?item wdt:P27|wdt:P495 ?country . }
        }
        """.trimIndent()

    /** The query's answer by item id. */
    internal fun parseQuery(body: String): Map<String, Facts> {
        val rows = json.parseToJsonElement(body).jsonObject["results"]?.jsonObject?.get("bindings")?.jsonArray ?: return emptyMap()
        val kinds = HashMap<String, MutableSet<String>>()
        val countries = HashMap<String, MutableSet<String>>()
        val genres = LinkedHashMap<String, LinkedHashSet<String>>()
        fun value(o: JsonObject, k: String): String? = (o[k] as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull
        for (r in rows) {
            val o = r as? JsonObject ?: continue
            val item = value(o, "item")?.substringAfterLast('/') ?: continue
            value(o, "kind")?.substringAfterLast('/')?.let { kinds.getOrPut(item) { HashSet() } += it }
            value(o, "country")?.substringAfterLast('/')?.let { countries.getOrPut(item) { HashSet() } += it }
            value(o, "genreLabel")?.let { genres.getOrPut(item) { LinkedHashSet() } += it }
        }
        return genres.mapValues { (item, g) ->
            val c = countries[item].orEmpty()
            val origin =
                when {
                    "Q252" in c -> Origin.ID
                    "Q884" in c -> Origin.KR
                    "Q17" in c -> Origin.JP
                    c.isNotEmpty() -> Origin.OTHER
                    else -> Origin.UNKNOWN
                }
            Facts(kinds[item].orEmpty().any { it in ARTIST_KINDS }, origin, g.toList())
        }
    }

    /**
     * The candidate that is the artist: a person or group with at least one music genre; among several, the one from
     * where the artist's songs are (the shuffle's language) when that is known, else the first in Wikidata's order.
     */
    internal fun choose(candidates: List<String>, facts: Map<String, Facts>, hint: Origin): Facts? {
        val ok = candidates.mapNotNull { id -> facts[id]?.takeIf { f -> f.musician && f.genres.any { RecapGenres.bucketOf(it) != null } } }
        if (ok.isEmpty()) return null
        if (hint != Origin.UNKNOWN) ok.firstOrNull { it.origin == hint }?.let { return it }
        return ok.first()
    }

    // ---- the cache ----------------------------------------------------------------------------------------------------

    /** Lines "key \t time \t origin \t genre|genre". */
    private fun read(file: File): HashMap<String, Entry> {
        val out = HashMap<String, Entry>()
        if (!file.exists()) return out
        file.forEachLine { line ->
            val p = line.split('\t')
            if (p.size < 3) return@forEachLine
            val at = p[1].toLongOrNull() ?: return@forEachLine
            val origin = runCatching { Origin.valueOf(p[2]) }.getOrDefault(Origin.UNKNOWN)
            out[p[0]] = Entry(at, origin, p.getOrNull(3)?.split('|')?.filter { it.isNotBlank() }.orEmpty())
        }
        return out
    }

    private fun write(file: File, cache: Map<String, Entry>) {
        runCatching {
            val tmp = File(file.parentFile, "$FILE.tmp")
            tmp.writeText(
                cache.entries.sortedByDescending { it.value.at }.take(400).joinToString("\n") { (k, e) ->
                    listOf(k.replace('\t', ' '), e.at.toString(), e.origin.name, e.names.joinToString("|") { it.replace('\t', ' ').replace('|', '/') }).joinToString("\t")
                },
            )
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }.onFailure { Log.w(TAG, "cache not saved", it) }
    }
}
