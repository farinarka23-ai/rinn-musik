package com.auvalys.music.feature.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scrubber of the crash report (docs/spec/UPDATE-CRASH.md 1.1): each rule with a realistic sample. */
class CrashScrubTest {
    private val mapId = "r8-map-id-464659489d35b83c0beff59d6423483b73075d6b4c43a7a0f80c8f555c09cdaa"

    /** The first frames of the real beta 48 crash of the ITEL phone (EmojiCompat): nothing in it is personal. */
    private val itelTrace =
        listOf(
            "java.lang.IndexOutOfBoundsException: index=831086458 out of bounds (limit=5186052, nb=4)",
            " at java.nio.Buffer.checkIndex(Buffer.java:766)",
            " at java.nio.DirectByteBuffer.getInt(DirectByteBuffer.java:700)",
            " at a89.b($mapId:55)",
            " at gb2.b($mapId:5)",
            " at zp.N($mapId:108)",
            " at pj.<init>($mapId:1189)",
            " at pg.dispatchDraw($mapId:17)",
        ).joinToString("\n")

    @Test
    fun `the real trace of beta 48 comes through unchanged, build id included`() {
        assertEquals(itelTrace, CrashScrub.scrub(itelTrace))
        assertTrue(CrashScrub.scrub(itelTrace).contains(mapId))
    }

    @Test
    fun `empty and plain texts are not touched`() {
        assertEquals("", CrashScrub.scrub(""))
        val plain = "java.lang.NullPointerException: Attempt to invoke virtual method 'int java.lang.String.length()' on a null object reference\n\tat com.auvalys.music.feature.live.LiveRoom\$start\$1.invokeSuspend(LiveRoom.kt:120)"
        assertEquals(plain, CrashScrub.scrub(plain))
    }

    @Test
    fun `the query string of a URL goes, up to the next space or quote`() {
        assertEquals(
            "java.net.SocketTimeoutException: https://lrclib.net/api/get?[removed] timeout",
            CrashScrub.scrub("java.net.SocketTimeoutException: https://lrclib.net/api/get?artist_name=Dewa+19&track_name=Separuh+Aku timeout"),
        )
        assertEquals("url=\"https://x.id/a?[removed]\" failed", CrashScrub.scrub("url=\"https://x.id/a?b=c&d=e\" failed"))
        assertEquals("Failed (https://x.id/cb?[removed])", CrashScrub.scrub("Failed (https://x.id/cb?code=1234)"))
        assertEquals("wss://srv.auvalys.id/v1/live?[removed]", CrashScrub.scrub("wss://srv.auvalys.id/v1/live?ticket=abc123"))
        // a question mark in a sentence is not a query
        assertEquals("What happened? Nothing.", CrashScrub.scrub("What happened? Nothing."))
    }

    @Test
    fun `the fragment of a URL goes too`() {
        val out = CrashScrub.scrub("callback https://x.id/cb#access_token=abc123def456 done")
        assertFalse(out.contains("abc123def456"))
        assertTrue(out.startsWith("callback https://x.id/cb"))
    }

    @Test
    fun `a relative path with a query loses the query`() {
        assertEquals("GET /v1/users/me?[removed] failed", CrashScrub.scrub("GET /v1/users/me?session=abcdef123 failed"))
    }

    @Test
    fun `Bearer tokens go`() {
        assertEquals("call failed with Bearer [removed] twice", CrashScrub.scrub("call failed with Bearer abcdef123456xyz twice"))
        assertEquals("bearer [removed]", CrashScrub.scrub("bearer 9f8e7d6c5b4a"))
        assertEquals("Bearer is a word", CrashScrub.scrub("Bearer is a word"))
    }

    @Test
    fun `Authorization Cookie and Set-Cookie values go`() {
        assertEquals("Authorization: [removed]\nnext", CrashScrub.scrub("Authorization: Bearer abc.def.ghi\nnext"))
        assertEquals("Cookie: [removed]\nnext", CrashScrub.scrub("Cookie: sp_dc=AQC123; other=1\nnext"))
        assertEquals("Set-Cookie: [removed]", CrashScrub.scrub("Set-Cookie: sid=abc; Path=/; HttpOnly"))
        assertEquals("headers {Authorization: [removed]", CrashScrub.scrub("headers {Authorization=Bearer abc, Accept=json}"))
        // "authorization" without a value separator is just a word
        assertEquals("Authorization failed", CrashScrub.scrub("Authorization failed"))
    }

    @Test
    fun `sp_dc and other secret pairs go`() {
        assertEquals("cookie jar sp_dc=[removed] end", CrashScrub.scrub("cookie jar sp_dc=AQDabcdefghijklmnopqrstuvwxyz0123456789 end"))
        assertEquals("{\"sp_dc\":\"[removed]\",\"x\":1}", CrashScrub.scrub("{\"sp_dc\":\"AQDabcdefghijkl\",\"x\":1}"))
        assertEquals("access_token=[removed]&x", CrashScrub.scrub("access_token=ya29.a0AfH6SMB&x"))
        assertEquals("refresh_token: [removed]", CrashScrub.scrub("refresh_token: 1//0gAbCdEf"))
        assertEquals("password=[removed]", CrashScrub.scrub("password=hunter2"))
    }

    @Test
    fun `JWT-like strings go`() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dBjftJeZ4CVPmB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("id token [jwt] expired", CrashScrub.scrub("id token $jwt expired"))
        assertEquals("[jwt]", CrashScrub.scrub("eyJhbGciOiJIUzI1NiJ9"))
    }

    @Test
    fun `e-mail addresses go`() {
        assertEquals("no account [email] found", CrashScrub.scrub("no account someone.test+beta@example.com found"))
        assertEquals("login [email].", CrashScrub.scrub("login user_1@mail.example.co.id."))
        // an object address in a frame is no e-mail
        assertEquals("at com.foo.Bar@1a2b3c", CrashScrub.scrub("at com.foo.Bar@1a2b3c"))
    }

    @Test
    fun `IPv4 addresses go`() {
        assertEquals(
            "failed to connect to srv.auvalys.id/[ip] (port 443) from /[ip] (port 51234)",
            CrashScrub.scrub("failed to connect to srv.auvalys.id/203.0.113.10 (port 443) from /10.0.0.5 (port 51234)"),
        )
        // a version number is not an address
        assertEquals("beta 5.0.0", CrashScrub.scrub("beta 5.0.0"))
    }

    @Test
    fun `long hex and base64 runs go`() {
        assertEquals("id=[hex] x", CrashScrub.scrub("id=0123456789abcdef0123456789abcdef x"))
        assertEquals("sha256 [hex]", CrashScrub.scrub("sha256 e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))
        assertEquals("key [b64] end", CrashScrub.scrub("key QmFzZTY0VG9rZW5XaXRoTWl4ZWRDYXNlMTIzNDU2Nzg5 end"))
        assertEquals("[b64]", CrashScrub.scrub("aGVsbG8gd29ybGQgdGhpcyBpcyBhIGxvbmcgdG9rZW4+/=="))
        // 31 characters is below the limit
        assertEquals("0123456789abcdef0123456789abcde", CrashScrub.scrub("0123456789abcdef0123456789abcde"))
    }

    @Test
    fun `long names and paths of words are not tokens`() {
        val name = "at com.auvalys.music.AVeryLongIdentifierNameWithoutAnyDigitsAtAllKt.run(X.kt:1)"
        assertEquals(name, CrashScrub.scrub(name))
        val frame = "ComposableSingletons\$DataPageKt.lambda\$-1741732170"
        assertEquals(frame, CrashScrub.scrub(frame))
        // a long path of words (no digit) is no token; with a digit it is treated as one (SEC-03: no exemption for slashes)
        val words = "kotlinx/coroutines/internal/ThreadContextKt/Something"
        assertEquals(words, CrashScrub.scrub(words))
    }

    @Test
    fun `user paths keep only their extension`() {
        assertEquals(
            "java.io.FileNotFoundException: <path>.mp3: open failed: ENOENT",
            CrashScrub.scrub("java.io.FileNotFoundException: /storage/emulated/0/Music/Dewa 19 - Separuh Aku.mp3: open failed: ENOENT"),
        )
        assertEquals("<path>.mp3", CrashScrub.scrub("/storage/emulated/0/Music/Artist - Song.mp3"))
        assertEquals("cannot read <path>.mp3 now", CrashScrub.scrub("cannot read file:///storage/emulated/0/Download/lagu.mp3 now"))
        assertEquals("open <path>.json", CrashScrub.scrub("open /data/user/0/com.auvalys.music.preview/files/crash/pending-1764495234000.json"))
        assertEquals("<path>.jpg", CrashScrub.scrub("/sdcard/DCIM/a b.jpg"))
        assertEquals("x: <path>.flac", CrashScrub.scrub("x: /storage/1A2B-3C4D/Music/Album/song.flac"))
        assertEquals("path=<path>.png", CrashScrub.scrub("path=/data/data/com.auvalys.music/cache/cover.png"))
        assertEquals("<path>.mp3", CrashScrub.scrub("Music/Artist/Song.mp3"))
        // a folder, or a file without an extension, is just the marker
        assertEquals("cannot list <path>", CrashScrub.scrub("cannot list /storage/emulated/0/Music"))
        assertEquals("<path>", CrashScrub.scrub("file:///storage/emulated/0/Music/Song"))
        // an absolute path of any root that ends in a media file
        assertEquals("open <path>.ogg failed", CrashScrub.scrub("open /Playlists/Mine/Ambient Mix.ogg failed"))
        val all = CrashScrub.scrub("/storage/emulated/0/Music/Dewa 19 - Separuh Aku.mp3\nfile:///storage/emulated/0/Download/lagu.mp3\n/data/data/com.auvalys.music/cache/cover.png")
        for (s in listOf("storage", "Music", "Dewa", "Aku", "Separuh", "emulated", "lagu", "cover", "com.auvalys")) assertFalse(s, all.contains(s))
    }

    @Test
    fun `a song path with spaces, Japanese and emoji in its name keeps nothing but the extension`() {
        val name = "宇多田ヒカル/First Love (初恋) 🎵 [Remastered 2014] - Live.flac"
        val out = CrashScrub.scrub("java.io.FileNotFoundException: /storage/emulated/0/Music/$name: open failed: ENOENT")
        assertEquals("java.io.FileNotFoundException: <path>.flac: open failed: ENOENT", out)
        assertFalse(out.contains("宇多田"))
        assertFalse(out.contains("初恋"))
        assertFalse(out.contains("🎵"))
        // the same name as a file:// URI with percent signs, and as a path under the app's own folder
        assertEquals("<path>.m4a", CrashScrub.scrub("file:///storage/emulated/0/Music/%E5%AE%87%E5%A4%9A%E7%94%B0%20-%20First%20Love.m4a"))
        assertEquals("x <path>.opus", CrashScrub.scrub("x /data/user/0/com.auvalys.music.preview/files/downloads/🎵 バラード.opus"))
        assertEquals("<path>.mp3", CrashScrub.scrub("/mnt/media_rw/1A2B-3C4D/ミュージック/曲 1.mp3"))
    }

    @Test
    fun `a content URI loses its path, its display name and its ids`() {
        assertEquals("DataSpec[GET content://<uri> 0 -1 null 0]", CrashScrub.scrub("DataSpec[GET content://media/external/audio/media/1234 0 -1 null 0]"))
        assertEquals(
            "Failed to open content://<uri> for reading",
            CrashScrub.scrub("Failed to open content://com.android.externalstorage.documents/document/primary%3AMusic%2FArtist%20-%20Song.mp3 for reading"),
        )
        assertEquals("uri=content://<uri>", CrashScrub.scrub("uri=content://media/external/audio/media/9/Artist%20-%20Song.mp3?title=Song&id=9"))
        // a display name with spaces is not allowed to leak after the URI either
        val spaced = CrashScrub.scrub("opening content://media/external/audio/media/5/Artist - Song.mp3 now")
        assertEquals("opening content://<uri> <path>.mp3 now", spaced)
        assertFalse(spaced.contains("Artist"))
        assertEquals("content://<uri>", CrashScrub.scrub("content://<uri>"))
    }

    @Test
    fun `the exception message and the Caused by lines follow the same rule`() {
        val trace =
            listOf(
                "java.lang.RuntimeException: Playback failed",
                " at a.b(C.kt:1)",
                "Caused by: java.io.FileNotFoundException: /storage/1A2B-3C4D/Music/Dewa 19 - Separuh Aku.mp3 (No such file or directory)",
                "\tat java.io.FileInputStream.open0(Native Method)",
                "Caused by: java.lang.IllegalStateException: Cannot read Artist - Song.mp3",
                "\t... 5 more",
            ).joinToString("\n")
        val expected =
            listOf(
                "java.lang.RuntimeException: Playback failed",
                " at a.b(C.kt:1)",
                "Caused by: java.io.FileNotFoundException: <path>.mp3 (No such file or directory)",
                "\tat java.io.FileInputStream.open0(Native Method)",
                "Caused by: java.lang.IllegalStateException: <path>.mp3",
                "\t... 5 more",
            ).joinToString("\n")
        assertEquals(expected, CrashScrub.scrub(trace))
        // the first line of the trace
        assertEquals(
            "java.io.FileNotFoundException: <path>.mp3 (No such file or directory)",
            CrashScrub.scrub("java.io.FileNotFoundException: Artist - Song.mp3 (No such file or directory)"),
        )
        assertEquals("java.io.FileNotFoundException: <path>.mp3: open failed", CrashScrub.scrub("java.io.FileNotFoundException: /sdcard/Music/Song One.mp3: open failed"))
    }

    @Test
    fun `stack frames and package names are code and stay as they are`() {
        val text =
            listOf(
                "java.lang.IllegalStateException: Unsupported container: video/mp4",
                " at androidx.emoji2.text.flatbuffer.Table.__indirect(Table.java:68)",
                "\tat com.auvalys.music.feature.about.CrashHandler.install(Crash.kt:57)",
                " at androidx.media3.extractor.mp4.Mp4Extractor.read(Mp4Extractor.java:312)",
                " at androidx.media3.extractor.mp3.Mp3Extractor.read(Mp3Extractor.java:99)",
                "Caused by: androidx.media3.extractor.mp4.Mp4Extractor: boom",
                "Caused by: androidx.media3.common.ParserException: Invalid box (Table.java:68)",
            ).joinToString("\n")
        assertEquals(text, CrashScrub.scrub(text))
    }

    @Test
    fun `the whole real trace of beta 48 is unchanged, so retrace still reads every frame`() {
        val real = javaClass.getResourceAsStream("/crash48.txt")!!.use { String(it.readBytes(), Charsets.UTF_8) }
        assertTrue(real.length > 2_000)
        assertEquals(real, CrashScrub.scrub(real))
    }

    @Test
    fun `a path inside a URL is not a user path`() {
        val url = "https://cdn.example.com/storage/files/a.jpg"
        assertEquals(url, CrashScrub.scrub(url))
    }

    @Test
    fun `Thread and Threads lines lose the paths and queries of the URLs in thread names`() {
        assertEquals(
            "Threads: 31 (main, OkHttp https://srv.auvalys.id, pool-3-thread-1)",
            CrashScrub.scrub("Threads: 31 (main, OkHttp https://srv.auvalys.id/v1/live?ticket=abc123, pool-3-thread-1)"),
        )
        assertEquals("Thread: OkHttp https://srv.auvalys.id", CrashScrub.scrub("Thread: OkHttp https://srv.auvalys.id/..."))
        assertEquals("Thread: OkHttp https://api.example.com", CrashScrub.scrub("Thread: OkHttp https://api.example.com/v1/x?token=abcdef"))
        // other lines keep the path of their URLs
        assertEquals("see https://srv.auvalys.id/v1/live", CrashScrub.scrub("see https://srv.auvalys.id/v1/live"))
    }

    @Test
    fun `the whole text report of the ITEL phone is scrubbed line by line`() {
        val report =
            listOf(
                "Auvalys crash report",
                "2026-11-30 07:12:44 +0700",
                "",
                "Device: ITEL 23116PN5BC",
                "Android: 15 (SDK 35)",
                "App: 5.0.0-beta.48 (548)",
                "Threads: 31 (main, OkHttp https://srv.auvalys.id/v1/live?ticket=Zm9vYmFyYmF6cXV4MTIzNDU2Nzg5MA, DefaultDispatcher-worker-1)",
                "Thread: OkHttp https://srv.auvalys.id/v1/live?ticket=Zm9vYmFyYmF6cXV4MTIzNDU2Nzg5MA",
                "",
                itelTrace,
            ).joinToString("\n")
        val out = CrashScrub.scrub(report)
        assertFalse(out.contains("ticket"))
        assertFalse(out.contains("Zm9vYmFy"))
        assertTrue(out.contains("Threads: 31 (main, OkHttp https://srv.auvalys.id, DefaultDispatcher-worker-1)"))
        assertTrue(out.contains("Thread: OkHttp https://srv.auvalys.id\n"))
        assertTrue(out.contains("Device: ITEL 23116PN5BC"))
        assertTrue(out.contains("2026-11-30 07:12:44 +0700"))
        assertTrue(out.contains(itelTrace))
    }

    @Test
    fun `scrubbing twice gives the same text`() {
        val text =
            "Authorization: Bearer abc123def\nCookie: sp_dc=AQCxyz; a=b\nhttps://x.id/a?token=abcdef&y=1 sp_dc=AQDabcdefghij\n" +
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig user@example.com /storage/emulated/0/Music/a.mp3 10.0.0.5"
        val once = CrashScrub.scrub(text)
        assertEquals(once, CrashScrub.scrub(once))
    }

    @Test
    fun `a huge unbroken run and a huge trace are scrubbed fast`() {
        val start = System.nanoTime()
        val run = "a1".repeat(60_000)
        assertEquals("[b64]", CrashScrub.scrub(run))
        val frames = (1..4_000).joinToString("\n") { " at com.auvalys.music.feature.live.LiveRoom\$start\$$it.invokeSuspend(LiveRoom.kt:$it)" }
        assertEquals(frames, CrashScrub.scrub(frames))
        CrashScrub.scrub("/".repeat(80_000))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 8_000)
    }
}
