package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.Rank
import com.auvalys.engine.lyrics.Rated
import com.auvalys.engine.lyrics.Rating
import com.auvalys.engine.lyrics.SongQuery
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.abs

/*
 * Small helpers shared by the lyrics sources: tolerant JSON access, URL building and candidate ordering.
 */

private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

/** Parses JSON, or null when the text is not JSON. */
internal fun parseJson(text: String): JsonElement? =
    try {
        lenient.parseToJsonElement(text)
    } catch (_: Exception) {
        null
    }

internal fun JsonElement?.obj(key: String): JsonElement? = (this as? JsonObject)?.get(key)

internal fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** A number, also when the service sends it as a string. */
internal fun JsonElement?.double(): Double? = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

internal fun JsonElement?.array(): List<JsonElement> = (this as? JsonArray) ?: emptyList()

/** Builds "base?k=v&..." with proper encoding; null values are left out. */
internal fun url(base: String, vararg params: Pair<String, String?>): String {
    val b: HttpUrl.Builder = base.toHttpUrlOrNull()?.newBuilder() ?: return base
    for ((k, v) in params) if (v != null) b.addQueryParameter(k, v)
    return b.build().toString()
}

/** Plain (unsynced) lyrics from a block of text. */
internal fun plainDoc(text: String): LyricsDoc =
    LyricsDoc(
        LrcFormat.removeCredits(
            LrcFormat.decodeEntities(text).replace("\r\n", "\n").replace('\r', '\n').split('\n').map { LyricLine(it.trim()) }
                .dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() },
        ),
    )

/** Song length in ms, or null when unknown. */
internal val SongQuery.lengthMs: Long? get() = durationSec?.takeIf { it > 0 }?.let { it * 1000L }

/** Distance between the song and a hit in ms; unknown lengths sort last. */
internal fun SongQuery.gapTo(hitMs: Long?): Long {
    val s = lengthMs ?: return 0
    val h = hitMs ?: return Long.MAX_VALUE / 4
    return abs(s - h)
}

/** True when both lengths are known and further apart than [maxMs]. */
internal fun SongQuery.tooFar(hitMs: Long?, maxMs: Long): Boolean {
    val s = lengthMs ?: return false
    val h = hitMs ?: return false
    return abs(s - h) > maxMs
}

/**
 * Orders candidates the way 16.1 asks: best rank first, then the closer length, then the source's own order. Rejected
 * candidates are kept (the picker shows "another version"), at the end.
 */
internal fun ordered(song: SongQuery, candidates: List<Candidate>): List<Candidate> {
    val rated: List<IndexedValue<Rated>> = candidates.map { Rating.rate(song, it) }.withIndex().toList()
    return rated.sortedWith(
        compareBy<IndexedValue<Rated>>({ it.value.rank.ordinal }, { song.gapTo(it.value.candidate.durationMs) }, { it.index }),
    ).map { it.value.candidate }
}

/** True when a candidate would be used automatically (not rejected). */
internal fun usable(song: SongQuery, c: Candidate): Boolean = Rating.rate(song, c).rank != Rank.REJECTED

/** Text with every bracketed part of the given kinds removed ("Song (feat. X) 「Y」" -> "Song"). */
internal fun stripBracketKinds(text: String, pairs: Map<Char, Char>): String {
    val sb = StringBuilder()
    var depth = 0
    var close: Char? = null
    var open: Char? = null
    for (c in text) {
        if (close == null) {
            val cl = pairs[c]
            if (cl != null) {
                open = c
                close = cl
                depth = 1
                continue
            }
            sb.append(c)
        } else {
            if (c == open && open != close) depth++
            if (c == close) {
                depth--
                if (depth == 0) {
                    close = null
                    open = null
                }
            }
        }
    }
    val out = StringBuilder()
    for (c in sb) if (!(c == ' ' && (out.isEmpty() || out.last() == ' '))) out.append(c)
    return out.toString().trim()
}

/** "AB1234567890"-style ISRC: 2 letters, 3 letters or digits, 7 digits. */
internal fun isIsrc(s: String?): Boolean {
    if (s == null || s.length != 12) return false
    for (i in 0..1) if (s[i] !in 'A'..'Z') return false
    for (i in 2..4) if (!(s[i] in 'A'..'Z' || s[i] in '0'..'9')) return false
    for (i in 5..11) if (s[i] !in '0'..'9') return false
    return true
}
