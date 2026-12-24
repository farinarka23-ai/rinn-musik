package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.lyrics.Candidate
import com.auvalys.engine.lyrics.HttpAnswer
import com.auvalys.engine.lyrics.LyricLine
import com.auvalys.engine.lyrics.LyricsDoc
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource
import com.auvalys.engine.lyrics.SongQuery
import com.auvalys.engine.lyrics.SourceAnswer
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.asMissOrFail
import com.auvalys.engine.net.Clients
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.put

/** Maps an engine failure to "unreachable" (network, 5xx, 429) or "nothing" (any other refusal). */
private fun ytFailure(e: Exception): SourceAnswer =
    if (e is YtException && e.status != 0 && e.status != 429 && e.status < 500) SourceAnswer.Nothing else SourceAnswer.Unreachable(e.message ?: e.javaClass.simpleName)

/**
 * YouTube subtitles (16.1 row 11): the video's own caption track as timed lines ("♪" and spaces trimmed). The web
 * transcript endpoint refused plain requests when this was written ("precondition check failed"), so the captions
 * listed in the player answer of the visionOS client are read instead (timedtext, json3). Auto-generated speech
 * captions are not used: on songs they are mostly wrong. Always on, no switch.
 */
class YouTubeSubtitlesSource(private val youtube: YouTubeMusic, private val http: LyricsHttp) : LyricsSource {
    override val id = SourceId.YT_SUBTITLES

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val vid = song.videoId?.takeIf { song.hasYouTubeId } ?: return SourceAnswer.Nothing
        val player: JsonElement =
            try {
                youtube.innerTube.call(Clients.VISION_OS, "player", withLogin = false) { put("videoId", vid) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ytFailure(e)
            }
        val track = captionTrack(player) ?: return SourceAnswer.Nothing
        val lengthMs = player.obj("videoDetails").obj("lengthSeconds").double()?.let { (it * 1000).toLong() }
        val a = http.get(track + "&fmt=json3")
        if (a !is HttpAnswer.Ok) return a.asMissOrFail()
        val doc = cues(a.body) ?: return SourceAnswer.Nothing
        return SourceAnswer.of(listOf(Candidate(id, doc, title = null, artist = null, durationMs = lengthMs, reportsMatch = true)))
    }

    companion object {
        /**
         * The caption track to read, written by a person: the one in the sung language (the language of YouTube's own
         * speech track) when there is one, else the default track, else the first one. Translations into the app's
         * language are not wanted: lyrics are shown as sung.
         */
        internal fun captionTrack(player: JsonElement): String? {
            val renderer = player.obj("captions").obj("playerCaptionsTracklistRenderer")
            val tracks = renderer.obj("captionTracks").array()
            fun url(t: JsonElement?): String? {
                if (t == null || t.obj("kind").string() == "asr") return null
                return t.obj("baseUrl").string()?.takeIf { it.startsWith("https://") }
            }
            fun base(lang: String?) = lang?.substringBefore('-')?.lowercase()
            val spoken = base(tracks.firstOrNull { it.obj("kind").string() == "asr" }?.obj("languageCode").string())
            if (spoken != null) tracks.firstOrNull { base(it.obj("languageCode").string()) == spoken && url(it) != null }?.let { return url(it) }
            val default = renderer.obj("audioTracks").array().firstOrNull()?.obj("defaultCaptionTrackIndex").double()?.toInt()
            default?.let { url(tracks.getOrNull(it)) }?.let { return it }
            return tracks.firstNotNullOfOrNull { url(it) }
        }

        /** Timed lines from a json3 caption answer; sound descriptions in brackets are left out. */
        internal fun cues(body: String): LyricsDoc? {
            val events = parseJson(body).obj("events").array()
            val lines = ArrayList<LyricLine>()
            var lastEnd = -1L
            for (e in events) {
                val start = e.obj("tStartMs").double()?.toLong() ?: continue
                val dur = e.obj("dDurationMs").double()?.toLong() ?: 0
                val raw = e.obj("segs").array().joinToString("") { it.obj("utf8").string().orEmpty() }
                val text = clean(raw)
                if (text.isEmpty()) continue
                if (lastEnd >= 0 && start - lastEnd > 1_000) lines += LyricLine("", lastEnd)
                lines += LyricLine(text, start)
                lastEnd = start + dur
            }
            if (lines.isEmpty()) return null
            if (lastEnd > 0) lines += LyricLine("", lastEnd)
            return LyricsDoc(com.auvalys.engine.lyrics.LrcFormat.removeCredits(lines))
        }

        private fun clean(raw: String): String {
            val oneLine = raw.replace('\n', ' ').trim()
            val t = oneLine.trim { it == '♪' || it == '♫' || it.isWhitespace() }
            if (t.isEmpty()) return ""
            val bracketed = (t.startsWith("[") && t.endsWith("]")) || (t.startsWith("(") && t.endsWith(")"))
            if (bracketed && t.length < 40) return ""
            val sb = StringBuilder()
            for (c in t) if (!(c == ' ' && (sb.isEmpty() || sb.last() == ' '))) sb.append(c)
            return sb.toString()
        }
    }
}

/**
 * YouTube Music's own lyrics (16.1 row 12): the "next" answer names the lyrics page, which holds plain text. Always
 * on, used when nothing else has lyrics.
 */
class YouTubeMusicLyricsSource(private val youtube: YouTubeMusic) : LyricsSource {
    override val id = SourceId.YT_MUSIC

    override suspend fun fetch(song: SongQuery): SourceAnswer {
        val vid = song.videoId?.takeIf { song.hasYouTubeId } ?: return SourceAnswer.Nothing
        return try {
            val browseId = youtube.queue(vid).lyricsBrowseId ?: return SourceAnswer.Nothing
            val lyrics = youtube.lyrics(browseId) ?: return SourceAnswer.Nothing
            val doc = plainDoc(lyrics.text)
            if (doc.isEmpty) SourceAnswer.Nothing else SourceAnswer.Found(listOf(Candidate(id, doc, null, null, null, reportsMatch = true, note = lyrics.source)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ytFailure(e)
        }
    }
}
