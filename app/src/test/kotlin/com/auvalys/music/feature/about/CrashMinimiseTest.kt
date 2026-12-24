package com.auvalys.music.feature.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The message minimiser (security audit SEC-03): a trace keeps its class names and its frames and loses the free text of
 * its messages. The corpus is made of realistic traces of the kinds that really happen in this app; each one carries the
 * kind of text that must never leave the phone (a title, a playlist, a username, a chat line, a piece of JSON).
 */
class CrashMinimiseTest {
    private val mapId = "r8-map-id-464659489d35b83c0beff59d6423483b73075d6b4c43a7a0f80c8f555c09cdaa"
    private val frames = listOf(" at a89.b($mapId:55)", " at gb2.b($mapId:5)", " at zp.N($mapId:108)").joinToString("\n")

    /** The full pipeline that decides what is sent: the scrubber, then the minimiser. */
    private fun sent(trace: String): String = CrashMinimise.minimise(CrashScrub.scrub(trace))

    private fun assertNoneOf(text: String, vararg secrets: String) {
        for (s in secrets) assertFalse("\"$s\" must not be in:\n$text", text.contains(s))
    }

    // ---------------------------------------------------------------------------------------------- the leaks that exist today

    @Test
    fun aTitleInANumberFormatMessageGoes() {
        val out = sent("java.lang.NumberFormatException: For input string: \"Separuh Aku - Dewa 19\"\n$frames")
        assertEquals("java.lang.NumberFormatException: [text removed]\n$frames", out)
        assertNoneOf(out, "Separuh", "Dewa", "input string")
    }

    @Test
    fun anExcerptOfAJsonAnswerGoes() {
        val trace =
            "kotlinx.serialization.json.internal.JsonDecodingException: Unexpected JSON token at offset 0: Expected start of the object '{', but had 'E' instead at path: \$\n" +
                "JSON input: Error 403: Rizal Fauzan (rizal.fauzan@example.com) playlist \"Galau 2024\" is private\n" +
                " at kotlinx.serialization.json.internal.JsonExceptionsKt.JsonDecodingException(JsonExceptions.kt:24)\n$frames"
        val out = sent(trace)
        // the second line of the message is not a frame and not an exception: it is gone
        assertEquals("kotlinx.serialization.json.internal.JsonDecodingException: [text removed]\n at kotlinx.serialization.json.internal.JsonExceptionsKt.JsonDecodingException(JsonExceptions.kt:24)\n$frames", out)
        assertNoneOf(out, "Rizal", "Galau", "JSON input", "rizal.fauzan")
    }

    @Test
    fun aSongTitleOrAPlaylistInAStateMessageGoes() {
        for (message in listOf(
            "No playable stream for \"Separuh Aku\" by Dewa 19",
            "Playlist 'Lagu Galau 2024' was not found",
            "Cannot add Hati-Hati di Jalan to the queue",
            "Bad message from Rizal: hai bro, lagu apa ini",
            "Username @dappxml29 is taken",
            "宇多田ヒカル - First Love (初恋) 🎵",
        )) {
            val out = sent("java.lang.IllegalStateException: $message\n$frames")
            assertEquals(message, "java.lang.IllegalStateException: [text removed]\n$frames", out)
        }
    }

    @Test
    fun theCausesAndTheSuppressedKeepTheirClassNamesAndLoseTheirTexts() {
        val trace =
            "java.lang.RuntimeException: Gagal memuat lagu Separuh Aku\n$frames\n" +
                "Caused by: java.io.IOException: Cannot read Dewa 19 - Separuh Aku\n at a.b(C.kt:1)\n" +
                "\tSuppressed: kotlinx.coroutines.DiagnosticCoroutineContextException: [StandaloneCoroutine{Cancelling}@3a1b2c4, Dispatchers.Main]\n" +
                "\t... 12 more\n" +
                "Caused by: a89: Judul: Hati-Hati di Jalan"
        assertEquals(
            "java.lang.RuntimeException: [text removed]\n$frames\n" +
                "Caused by: java.io.IOException: [text removed]\n at a.b(C.kt:1)\n" +
                "\tSuppressed: kotlinx.coroutines.DiagnosticCoroutineContextException: [text removed]\n" +
                "\t... 12 more\n" +
                "Caused by: a89: [text removed]",
            sent(trace),
        )
    }

    @Test
    fun aMessageOfSeveralLinesLosesEveryLine() {
        val trace = "java.lang.IllegalArgumentException: Playlist rusak\nRizal Fauzan\nlagu: Separuh Aku\nCaused by: x.Y: z\n at a.b(C.kt:1)"
        val out = sent(trace)
        assertEquals("java.lang.IllegalArgumentException: [text removed]\nCaused by: x.Y: [text removed]\n at a.b(C.kt:1)", out)
    }

    @Test
    fun aFirstLineThatIsNoExceptionBecomesTheMarker() {
        assertEquals("[text removed]\n at a.b(C.kt:1)", sent("Lagu Separuh Aku gagal diputar\n at a.b(C.kt:1)"))
        // a bare class name with no message stays
        assertEquals("java.lang.OutOfMemoryError", sent("java.lang.OutOfMemoryError"))
    }

    // ---------------------------------------------------------------------------------------------- the messages that stay

    @Test
    fun harmlessMessagesStayAsTheyAre() {
        val stays =
            listOf(
                "java.lang.IndexOutOfBoundsException: index=831086458 out of bounds (limit=5186052, nb=4)",
                "java.lang.IndexOutOfBoundsException: Index: 3, Size: 2",
                "java.lang.ArrayIndexOutOfBoundsException: length=10; index=12",
                "java.lang.IndexOutOfBoundsException: Index 5 out of bounds for length 3",
                "java.lang.NullPointerException: Attempt to invoke virtual method 'int java.lang.String.length()' on a null object reference",
                "java.lang.NullPointerException: Attempt to read from field 'int a89.b' on a null object reference",
                "java.lang.NullPointerException: Attempt to get length of null array",
                "kotlin.UninitializedPropertyAccessException: lateinit property player has not been initialized",
                "java.lang.NullPointerException: Parameter specified as non-null is null: method com.auvalys.music.playback.Queue.add, parameter song",
                "java.lang.IllegalStateException: Required value was null.",
                "java.lang.IllegalArgumentException: Failed requirement.",
                "java.util.NoSuchElementException: Collection is empty.",
                "java.lang.ClassCastException: android.widget.TextView cannot be cast to android.widget.Button",
                "android.database.sqlite.SQLiteConstraintException: UNIQUE constraint failed: playlist_song.playlistId, playlist_song.songId (code 1555 SQLITE_CONSTRAINT_PRIMARYKEY)",
                "android.database.sqlite.SQLiteConstraintException: FOREIGN KEY constraint failed (code 787 SQLITE_CONSTRAINT_FOREIGNKEY)",
                "android.database.sqlite.SQLiteException: no such table: play_event (code 1 SQLITE_ERROR)",
                "android.database.sqlite.SQLiteDatabaseLockedException: database is locked (code 5 SQLITE_BUSY)",
                "java.net.SocketTimeoutException: timeout",
                "java.net.SocketTimeoutException: Read timed out",
                "java.net.SocketException: Software caused connection abort",
                "java.net.SocketException: Connection reset",
                "java.net.SocketException: Broken pipe",
                "java.net.SocketException: recvfrom failed: ECONNRESET (Connection reset by peer)",
                "javax.net.ssl.SSLException: SSL handshake aborted: ssl=0x7b4f0f0a40: I/O error during system call, Connection reset by peer",
                "java.io.IOException: Canceled",
                "java.io.FileNotFoundException: <path>.mp3 (No such file or directory)",
                "java.io.FileNotFoundException: <path>.json: open failed: ENOENT (No such file or directory)",
                "java.io.IOException: java.net.SocketTimeoutException: timeout",
                "androidx.media3.datasource.HttpDataSource\$InvalidResponseCodeException: Response code: 403",
                "androidx.media3.common.ParserException: Unsupported container: video/mp4",
                "java.lang.OutOfMemoryError: Failed to allocate a 33554448 byte allocation with 25165824 free bytes and 24MB until OOM, target footprint 268435456, growth limit 268435456",
                "java.lang.IllegalStateException: [text removed]",
            )
        for (line in stays) {
            val trace = "$line\n$frames"
            assertEquals(line, trace, sent(trace))
        }
    }

    @Test
    fun aHarmlessMessageOfACauseStaysToo() {
        val trace = "androidx.media3.exoplayer.ExoPlaybackException: Source error\n$frames\nCaused by: java.net.SocketTimeoutException: timeout\n at a.b(C.kt:1)"
        assertEquals(trace, sent(trace))
    }

    @Test
    fun wordsOutsideTheListAreEnoughToDropAMessage() {
        // numbers and punctuation are fine, one word that is not on the list is not
        assertEquals("java.lang.Error: [text removed]", sent("java.lang.Error: index=1 out of bounds for Hati-Hati"))
        assertEquals("java.lang.Error: index=1 out of bounds", sent("java.lang.Error: index=1 out of bounds"))
        assertEquals("java.lang.Error: [text removed]", sent("java.lang.Error: 2pac"))
        assertEquals("java.lang.Error: 12, 0x1f, 3.5", sent("java.lang.Error: 12, 0x1f, 3.5"))
        // a quoted or an accented word is text
        assertEquals("java.lang.Error: [text removed]", sent("java.lang.Error: \"index\" é"))
        assertEquals("java.lang.Error: [text removed]", sent("java.lang.Error: index {1}"))
    }

    // ---------------------------------------------------------------------------------------------- frames and the real trace

    @Test
    fun framesAndTheBuildIdAreNeverTouched() {
        val trace =
            listOf(
                "java.lang.IllegalStateException: Dewa 19",
                " at java.base/java.nio.Buffer.checkIndex(Buffer.java:766)",
                " at com.auvalys.music.feature.live.LiveRoom\$start\$1.invokeSuspend(LiveRoom.kt:120)",
                " at a.a.b(SourceFile:1)",
                " at androidx.compose.runtime.ComposableSingletons\$DataPageKt.lambda\$-1741732170(:0)",
                " at java.lang.Thread.run(Native Method)",
                " at com.x.Y.z(Unknown Source)",
                " at pj.<init>($mapId:1189)",
                "\tat a89.b($mapId:55)",
                "\t... 12 more",
                "\t... [cut] ...",
                " at a.b(c.kt:1)",
            ).joinToString("\n")
        val out = sent(trace)
        assertEquals(trace.replace("Dewa 19", "[text removed]"), out)
        assertTrue(out.contains(mapId))
    }

    @Test
    fun aFrameThatIsNoCodeIsTreatedAsText() {
        // text that only looks like a frame: spaces in the name, quotes or sentences inside the brackets
        val out = sent("java.lang.IllegalStateException: boom\n at Dewa 19 sings (Separuh Aku)\n at a.b(Rizal said \"hi\")\n at a.b(c.kt:1)")
        assertEquals("java.lang.IllegalStateException: [text removed]\n at a.b(c.kt:1)", out)
    }

    @Test
    fun theWholeRealTraceOfBeta48IsKeptLineForLine() {
        val real = javaClass.getResourceAsStream("/crash48.txt")!!.use { String(it.readBytes(), Charsets.UTF_8) }.replace("\r\n", "\n")
        val out = sent(real)
        assertEquals(real.trimEnd(), out.trimEnd())
        val before = real.lines().filter { it.contains("r8-map-id-") }
        val after = out.lines().filter { it.contains("r8-map-id-") }
        assertTrue(before.size > 20)
        assertEquals(before, after)
    }

    @Test
    fun theRealTraceWithTextInItsMessageKeepsEveryFrame() {
        val real = javaClass.getResourceAsStream("/crash48.txt")!!.use { String(it.readBytes(), Charsets.UTF_8) }.replace("\r\n", "\n")
        val withText = real.replaceFirst("index=831086458 out of bounds (limit=5186052, nb=4)", "Separuh Aku - Dewa 19")
        val out = sent(withText)
        assertEquals(real.lines().drop(1), out.lines().drop(1))
        assertEquals("java.lang.IndexOutOfBoundsException: [text removed]", out.lines().first())
    }

    @Test
    fun theReportThatIsSentIsMinimisedThroughTheJson() {
        val trace = "java.lang.IllegalStateException: Hati-Hati di Jalan - Tulus\n$frames"
        val json = CrashReport.json(CrashFields(548L, "5.0.0-beta.48", "com.auvalys.music.preview", "ITEL", 35, "main", 1L, trace))
        assertNoneOf(json, "Hati", "Tulus")
        assertTrue(json.contains("java.lang.IllegalStateException: [text removed]"))
        assertTrue(json.contains(mapId))
    }

    // ---------------------------------------------------------------------------------------------- safety

    @Test
    fun minimisingTwiceGivesTheSameText() {
        val trace = "java.lang.IllegalStateException: Dewa 19\n$frames\nCaused by: java.io.IOException: java.net.SocketTimeoutException: timeout\n at a.b(c.kt:1)\n"
        val once = sent(trace)
        assertEquals(once, CrashMinimise.minimise(once))
    }

    @Test
    fun blankLinesAndTheEndOfTheTextStayAndCarriageReturnsGo() {
        assertEquals("", CrashMinimise.minimise(""))
        assertEquals("java.lang.Error\n\n at a.b(c.kt:1)\n", CrashMinimise.minimise("java.lang.Error\r\n\r\n at a.b(c.kt:1)\r\n"))
    }

    @Test
    fun aHugeTraceIsMinimisedFast() {
        val start = System.nanoTime()
        val big = (1..4_000).joinToString("\n") { " at com.auvalys.music.feature.live.LiveRoom\$start\$$it.invokeSuspend(LiveRoom.kt:$it)" }
        assertEquals("java.lang.StackOverflowError: [text removed]\n$big", CrashMinimise.minimise("java.lang.StackOverflowError: ${"Dewa ".repeat(20_000)}\n$big"))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 5_000)
    }
}
