package com.auvalys.engine.lyrics.sources

import com.auvalys.engine.YouTubeMusic
import com.auvalys.engine.lyrics.LyricsHttp
import com.auvalys.engine.lyrics.LyricsSource

/** Every lyrics source Auvalys knows, ready to hand to [com.auvalys.engine.lyrics.LyricsFinder]. */
object LyricsSources {
    fun all(http: LyricsHttp, youtube: YouTubeMusic): List<LyricsSource> =
        listOf(
            BetterLyricsSource(http),
            BiniLyricsSource(http),
            LrcRedSource(http),
            LrcLibSource(http),
            SimpMusicSource(http),
            UnisonSource(http),
            KuGouSource(http),
            PaxsenixSource(http),
            LyricsPlusSource(http),
            ZemerSource(http),
            YouTubeSubtitlesSource(youtube, http),
            YouTubeMusicLyricsSource(youtube),
        )
}
