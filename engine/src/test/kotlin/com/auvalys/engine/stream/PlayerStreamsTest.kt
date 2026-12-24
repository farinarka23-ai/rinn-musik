package com.auvalys.engine.stream

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The player answer parser: audio by bitrate, H.264 video-only streams by height, the 720 p choice. */
class PlayerStreamsTest {
    private val root = Json.parseToJsonElement(javaClass.getResource("/fixtures/player-streams.json")!!.readText())

    @Test
    fun audioAndVideoFormats() {
        val set = parsePlayer(root, "abcdefghijk", "TEST", "ua")
        assertEquals(listOf(251, 140), set.formats.map { it.itag })
        assertEquals(listOf(137, 136, 135), set.videos.map { it.itag })
        assertEquals(1764100000L, set.expiresAt)
        assertEquals(136, set.chooseVideo()?.itag)
        assertEquals(135, set.chooseVideo(maxHeight = 480)?.itag)
    }

    @Test
    fun noVideoWhenOnlyAudio() {
        val audioOnly = parsePlayer(root, "abcdefghijk", "TEST", "ua").copy(videos = emptyList())
        assertNull(audioOnly.chooseVideo())
    }
}