package com.auvalys.engine.lyrics.translate

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TranslatorTest {
    private val t = LyricsTranslator(OkHttpClient())

    @Test
    fun answerShapes() {
        assertEquals(listOf("a", "b"), t.parseLines("""{"lines": ["a", "b"]}"""))
        assertEquals(listOf("a", "b"), t.parseLines("""["a", "b"]"""))
        assertEquals(listOf("a", "b"), t.parseLines("```json\n{\"lines\":[\"a\",\"b\"]}\n```"))
        assertEquals(listOf("first", "second"), t.parseLines("first\nsecond\n"))
    }

    @Test
    fun streamingAnswerIsReadAsItArrives() {
        assertEquals(emptyList(), t.partialLines("""{"li"""))
        assertEquals(listOf("one"), t.partialLines("""{"lines": ["one", "tw"""))
        assertEquals(listOf("one", "two \"x\""), t.partialLines("""{"lines": ["one", "two \"x\""]}"""))
    }

    @Test
    fun googleAnswer() {
        val body = """[[["Halo dunia","Hello world",null,null,10]],null,"en"]"""
        assertEquals("Halo dunia", t.parseGoogle(body, romanize = false))
        val rm = """[[["こんにちは","こんにちは",null,null,1],[null,null,"Kon'nichiwa","Kon'nichiwa"]],null,"ja"]"""
        assertEquals("Kon'nichiwa", t.parseGoogle(rm, romanize = true))
    }

    @Test
    fun missingKeyAndEmptyLyrics() =
        runBlocking {
            val req = TranslateRequest(TranslateProvider.OPENAI, language = "id", languageName = "Bahasa Indonesia")
            assertIs<TranslateProgress.Failed>(t.translate(listOf("x"), req).toList().last()).also { assertEquals(TranslateError.KEY_REQUIRED, it.error) }
            val g = req.copy(provider = TranslateProvider.GOOGLE)
            assertEquals(TranslateError.EMPTY, (t.translate(listOf("", " "), g).toList().last() as TranslateProgress.Failed).error)
        }

    /** Asks Google for real; runs only with -Plive=true. */
    @Test
    fun liveGoogle() =
        runBlocking {
            assumeTrue(System.getProperty("auvalys.live") == "true")
            val req = TranslateRequest(TranslateProvider.GOOGLE, language = "id", languageName = "Bahasa Indonesia")
            val last = t.translate(listOf("I love you", "", "Good night"), req).toList().last()
            println(last)
            val done = assertIs<TranslateProgress.Done>(last)
            assertEquals(3, done.lines.size)
            assertEquals(null, done.lines[1])
            assertTrue(done.lines[0]!!.isNotBlank())
        }
}
