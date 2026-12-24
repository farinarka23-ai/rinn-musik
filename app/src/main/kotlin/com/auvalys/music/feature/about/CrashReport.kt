package com.auvalys.music.feature.about

/**
 * The crash report that may leave the phone (docs/spec/UPDATE-CRASH.md section 1): the scrubber that removes what must
 * never be sent, the cut to the size limit, and the JSON body of `POST /v1/crash`. Pure Kotlin (no Android classes), so
 * it runs in the `:crash` process without anything of the app, and the unit tests run it on the JVM.
 */
object CrashScrub {
    /** What stands where a secret was. */
    const val REMOVED = "[removed]"

    // Patterns are kept simple on purpose: no nested quantifiers (linear time on a huge trace) and nothing Android's ICU
    // regex engine refuses.
    private val AUTH_HEADER = Regex("(?i)\\b(set-cookie|proxy-authorization|authorization|cookie)\\b\\s*[:=][^\\r\\n]*")
    private val BEARER = Regex("(?i)\\b(bearer)\\s+[A-Za-z0-9._~+/=\\-]{4,}")
    // The names of secrets that stand as name=value or "name": "value": the app's own (sp_dc, tokens, passwords) and the
    // cookies of Google and YouTube (SAPISID, SID, HSID, SSID, APISID, SIDCC, the __Secure- and __Host- cookies such as
    // __Secure-3PSID and __Secure-1PAPISID, YSC, NID, AEC, SOCS, LOGIN_INFO, VISITOR_INFO1_LIVE, visitor data, datasync id).
    private val SECRET_PAIR =
        Regex(
            "(?i)\\b(sp_dc|sp_key|sp_t|access_token|refresh_token|id_token|client_secret|api_key|apikey|password|passwd|session_?id|session_?token|token|secret|verifier|" +
                "sapisid|sapisidhash|apisid|sid|hsid|ssid|sidcc|psid|psidcc|psidts|ysc|nid|aec|socs|login_info|visitor_info1_live|visitor_privacy_metadata|visitor_?data|datasync_?id|" +
                "(?:__secure|__host)-[a-z0-9_]+(?:-[a-z0-9_]+)*)" +
                "([\"']?\\s*[=:]\\s*[\"']?)(?!\\[removed\\])[^\\s&;\"',\\})\\]]+",
        )
    private val JWT = Regex("\\beyJ[A-Za-z0-9_\\-]{6,}(?:\\.[A-Za-z0-9_\\-]+){0,2}")
    private val URL_TAIL = Regex("((?:https?|wss?|ftp|content|file)://[^\\s\"'<>?#]*)[?#][^\\s\"'<>)]*")
    private val PATH_QUERY = Regex("(/[A-Za-z0-9_.%~\\-/]*)\\?[A-Za-z0-9_.%\\-]+=[^\\s\"'<>)]*")
    private val EMAIL = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)+")
    private val IPV4 = Regex("\\b(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}\\b")

    // Files: no folder name and no file name leaves the phone (a song's file name is a song). What is left is the marker
    // "<path>" and the extension. Audio, video, picture and lyrics extensions; the second list is for paths of any kind.
    private const val MEDIA_EXTS = "mp3|m4a|m4b|aac|flac|wav|ogg|oga|opus|wma|aif|aiff|alac|amr|mid|midi|mka|mp4|mkv|webm|avi|mov|m4v|3gp|wmv|jpg|jpeg|png|webp|gif|bmp|heic|heif|lrc|srt|vtt"
    private const val FILE_EXTS = "$MEDIA_EXTS|txt|json|xml|db|sqlite|apk|zip|pdf|csv|log|bak|tmp|part"
    private const val AFTER_NAME = "(?=$|[\\s,;)\\]\"'])"
    private const val BEFORE_PATH = "(^|[\\s\"'(\\[=,\\{])"
    private val CONTENT_URI = Regex("content://[^\\s\"'<>)\\]]+")
    private val FILE_URL = Regex("file:///?[^\\r\\n\"'<>|:]*")
    private val USER_PATH =
        Regex(
            "(?m)" + BEFORE_PATH + "(/(?:data/user/\\d+|data/data|data/media/\\d+|storage|sdcard\\d*|mnt|Music|Download|Downloads|DCIM|Pictures|Movies|Documents|Podcasts|Recordings|Ringtones|Audiobooks|Android)" +
                "(?![A-Za-z0-9_.\\-])(?:/[^\\r\\n\"'<>|:]*)?)",
        )
    private val REL_PATH = Regex("(?m)" + BEFORE_PATH + "((?:Music|Download|Downloads|DCIM|Pictures|Movies|Documents|Podcasts|Recordings)/[^\\r\\n\"'<>|:]*)")
    // any absolute path that ends in a media file, and a bare media file name inside a message (not in a stack frame)
    private val MEDIA_PATH = Regex("(?i)" + BEFORE_PATH + "(/[^\\r\\n\"'<>|:]*?\\.(?:" + MEDIA_EXTS + "))" + AFTER_NAME)
    private val BARE_NAME = Regex("(?i)(^|[\\s\"'(\\[=:,])([^\\s\"'<>|:/=][^\\r\\n\"'<>|:/=]*?\\.(?:" + MEDIA_EXTS + "))" + AFTER_NAME)
    private val KNOWN_EXT = Regex("(?i)\\.(?:" + FILE_EXTS + ")" + AFTER_NAME)
    private val LAST_EXT = Regex("\\.([A-Za-z0-9]{1,5})$")
    private val FRAME_LINE = Regex("^\\s*at\\s")

    /** Lines longer than this are cut before the file rules read them (an exception message that dumps a whole document). */
    private const val MAX_LINE = 2_000
    private val LONG_RUN = Regex("[A-Za-z0-9+/_\\-]{32,}={0,2}")
    private val HEX = Regex("[0-9a-fA-F]{32,}")
    private val THREAD_LINE = Regex("(?m)^(Threads?:)([^\\r\\n]*)")
    private val URL_PATH_IN_THREAD = Regex("(https?://[^/\\s\"'),]+)[^\\s\"'),]*")

    /** The build id R8 puts in every frame; the retrace tool needs it to pick the mapping, and it is no secret. */
    private const val MAP_ID_PREFIX = "r8-map-id-"

    /**
     * Removes what must not be sent: query strings and fragments of URLs, Bearer tokens, the values of Authorization,
     * Cookie and Set-Cookie, sp_dc and other session or token pairs, JWT-like strings, e-mail addresses, IPv4
     * addresses, long hex or base64 runs (32 characters and more, with slashes too), cookie values by name (SAPISID,
     * SID, HSID, SSID, APISID, __Secure-*, YSC, LOGIN_INFO, VISITOR_INFO1_LIVE and the like), and files: every user path, `file://` URI and bare
     * media file name (in the exception message and `Caused by:` lines too) becomes `<path>` plus its extension
     * (`/storage/emulated/0/Music/Artist - Song.mp3` -> `<path>.mp3`), and a `content://` URI becomes `content://<uri>`,
     * so no folder name, file name or media id leaves the phone. Stack frames (`at x.y(Table.java:68)`) are code and
     * stay. A `Thread:` / `Threads:` line (thread names such as `OkHttp https://host/path`) also loses the paths of its
     * URLs. Never throws; a text it cannot handle comes back with only the parts that could be done.
     */
    fun scrub(text: String): String {
        if (text.isEmpty()) return text
        var s = text
        s = step(s) { if (it.contains("Thread")) THREAD_LINE.replace(it) { m -> m.groupValues[1] + URL_PATH_IN_THREAD.replace(m.groupValues[2]) { u -> u.groupValues[1] } } else it }
        // a content:// URI is dropped whole (its path, display name, ids and query) before anything reads into it
        s = step(s) { CONTENT_URI.replace(it, "content://<uri>") }
        s = step(s) { AUTH_HEADER.replace(it) { m -> m.groupValues[1] + ": " + REMOVED } }
        s = step(s) { BEARER.replace(it) { m -> m.groupValues[1] + " " + REMOVED } }
        s = step(s) { SECRET_PAIR.replace(it) { m -> m.groupValues[1] + m.groupValues[2] + REMOVED } }
        s = step(s) { JWT.replace(it, "[jwt]") }
        // before the patterns that read word by word: a huge unbroken run is made short first (keeps them linear)
        s = step(s) { LONG_RUN.replace(it) { m -> longRun(m.value) } }
        s = step(s) { URL_TAIL.replace(it) { m -> m.groupValues[1] + "?" + REMOVED } }
        s = step(s) { PATH_QUERY.replace(it) { m -> m.groupValues[1] + "?" + REMOVED } }
        s = step(s) { EMAIL.replace(it, "[email]") }
        s = step(s) { IPV4.replace(it, "[ip]") }
        s = step(s) { FILE_URL.replace(it) { m -> pathText(m.value) } }
        s = step(s) { USER_PATH.replace(it) { m -> m.groupValues[1] + pathText(m.groupValues[2]) } }
        s = step(s) { REL_PATH.replace(it) { m -> m.groupValues[1] + pathText(m.groupValues[2]) } }
        s = step(s) { fileNamesPerLine(it) }
        return s
    }

    /** One step; when it fails (it should not) the text goes on unchanged to the next one. */
    private inline fun step(s: String, block: (String) -> String): String = try { block(s) } catch (_: Exception) { s }

    /**
     * What stands for a path (a `file://` URI, a user folder or file): `<path>` and, when its file name ends in a known
     * extension, that extension and whatever text follows it on the line (`<path>.mp3: open failed`). No folder name and
     * no file name is kept. A path without an extension is just `<path>`.
     */
    internal fun pathText(path: String): String {
        val name = path.substringAfterLast('/')
        val known = KNOWN_EXT.find(name)
        if (known != null) return "<path>" + name.substring(known.range.first)
        if (name.none { it.isWhitespace() }) LAST_EXT.find(name)?.let { return "<path>." + it.groupValues[1] }
        return "<path>"
    }

    /**
     * The rules that read a line at a time, because a file name may hold spaces and so has no end of its own: an absolute
     * path that ends in a media file, and a bare media file name in a message (`FileNotFoundException: Artist - Song.mp3`,
     * a `Caused by:` line). Stack frames (`at x.y(Table.java:68)`) are code and are left as they are, as are package
     * names (`androidx.media3.extractor.mp4.Mp4Extractor`, where the extension is followed by a dot).
     */
    private fun fileNamesPerLine(text: String): String {
        if (text.indexOf('.') < 0) return text
        val out = StringBuilder(text.length)
        var first = true
        for (raw in text.split('\n')) {
            if (!first) out.append('\n')
            first = false
            if (FRAME_LINE.containsMatchIn(raw)) {
                out.append(raw)
                continue
            }
            var line = raw
            if (line.length > MAX_LINE) {
                val end = if (Character.isHighSurrogate(line[MAX_LINE - 1])) MAX_LINE - 1 else MAX_LINE
                line = line.substring(0, end) + "[cut]"
            }
            line = MEDIA_PATH.replace(line) { m -> m.groupValues[1] + "<path>." + m.groupValues[2].substringAfterLast('.') }
            line = BARE_NAME.replace(line) { m -> m.groupValues[1] + "<path>." + m.groupValues[2].substringAfterLast('.') }
            out.append(line)
        }
        return out.toString()
    }

    private fun longRun(run: String): String {
        if (run.length > 512) return "[b64]"
        if (run.startsWith(MAP_ID_PREFIX) && run.length - MAP_ID_PREFIX.length <= 64 && run.drop(MAP_ID_PREFIX.length).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return run
        if (HEX.matches(run)) return "[hex]"
        if (!(run.any { it.isDigit() } && run.any { it.isLetter() })) return run
        // A run with slashes is a token like any other (SEC-03): a real SAPISID or __Secure-3PAPISID value is some 16
        // characters, a slash and some 17 more, and used to pass as "a path of short words". The one thing left to the rules
        // below is an absolute path (it starts with a slash and has only short pieces: /storage/emulated/0/Music/...),
        // because they take its folder and file names out themselves; turning it into a token would only break them.
        if (run.startsWith("/") && run.split('/').maxOf { it.length } < 24) return run
        return "[b64]"
    }
}

/** What goes into one report. */
class CrashFields(
    val code: Long,
    val name: String,
    val pkg: String,
    val device: String,
    val sdk: Int,
    val thread: String,
    val at: Long,
    val trace: String,
)

/** The report of `POST /v1/crash` (contract 1.2): its fields, its size limits and its JSON. */
object CrashReport {
    /** The server takes a `trace` of 1 to this many UTF-8 bytes. */
    const val MAX_TRACE_BYTES = 24_000

    /** The server takes a body up to 32 KB; the JSON stays below this so that escaping never pushes it over. */
    const val MAX_BODY_BYTES = 32_000

    /**
     * The JSON body: the trace and the thread are scrubbed here, the free text of the exception messages is removed
     * ([CrashMinimise]: only class names and frames stay, plus the few harmless messages), the trace is cut to
     * [MAX_TRACE_BYTES] (top frames, a marker, bottom frames), every field is cut to the server's limit, and the whole
     * body is kept under [MAX_BODY_BYTES] (a trace full of quotes and backslashes is shortened until it fits).
     */
    fun json(f: CrashFields): String = jsonOf(f, minimise = true)

    /**
     * [json] with a switch for the message minimiser: on for everything that is sent. Only the tests of the JSON writing
     * itself (quotes, control characters, a lone surrogate) switch it off, to put odd text in a trace.
     */
    internal fun jsonOf(f: CrashFields, minimise: Boolean): String {
        // a thread name is scrubbed like the "Thread:" line of the text report (the paths of a URL in it go too)
        val threadName = CrashScrub.scrub("Thread: " + f.thread.replace('\n', ' ').replace('\r', ' ')).removePrefix("Thread:").trim()
        val thread = takeChars(threadName, 80).trim().ifEmpty { "unknown" }
        // a huge trace (a deep recursion) is cut first, so the scrubber never has to read all of it
        // scrubbed first (secrets and files wherever they stand), then the free text of the exception messages goes (SEC-03)
        val clean = CrashScrub.scrub(cutTrace(f.trace.ifBlank { "(no details)" }, 4 * MAX_TRACE_BYTES))
        val scrubbed = if (minimise) CrashMinimise.minimise(clean) else clean
        var budget = MAX_TRACE_BYTES
        var body = body(f, thread, cutTrace(scrubbed, budget))
        var guard = 0
        while (utf8Size(body) > MAX_BODY_BYTES && guard++ < 6) {
            budget = maxOf(1_000, budget - (utf8Size(body) - MAX_BODY_BYTES) - 200)
            body = body(f, thread, cutTrace(scrubbed, budget))
        }
        return body
    }

    private fun body(f: CrashFields, thread: String, trace: String): String =
        buildString {
            append("{\"v\":1,\"code\":").append(f.code.coerceIn(1L, 10_000_000L))
            append(",\"name\":").append(quote(takeChars(f.name, 40).ifEmpty { "unknown" }))
            append(",\"pkg\":").append(quote(takeChars(f.pkg, 80).ifEmpty { "unknown" }))
            append(",\"device\":").append(quote(takeChars(f.device.replace('\n', ' ').trim(), 80).ifEmpty { "unknown" }))
            append(",\"sdk\":").append(f.sdk.coerceIn(1, 99))
            append(",\"thread\":").append(quote(thread))
            append(",\"at\":").append(f.at.coerceAtLeast(0L))
            append(",\"trace\":").append(quote(trace.ifEmpty { "(no details)" }))
            append('}')
        }

    /**
     * [trace] cut to at most [maxBytes] UTF-8 bytes: the top lines (the exception and its first frames, which the
     * server's duplicate check reads), then a one-line marker, then the bottom lines (the last "Caused by" frames).
     * A text that fits stays as it is. Cuts fall between lines, or between characters inside a single huge line.
     */
    fun cutTrace(trace: String, maxBytes: Int = MAX_TRACE_BYTES): String {
        if (utf8Size(trace) <= maxBytes) return trace
        val lines = trace.split('\n')
        val marker = "\n\t... [cut] ...\n"
        val room = maxBytes - utf8Size(marker)
        if (room <= 0) return cutChars(trace, maxBytes)
        val headRoom = room * 2 / 3
        val tailRoom = room - headRoom
        var head = 0
        var used = 0
        while (head < lines.size) {
            val size = utf8Size(lines[head]) + 1
            if (used + size > headRoom) break
            used += size
            head++
        }
        var tail = lines.size
        used = 0
        while (tail > head) {
            val size = utf8Size(lines[tail - 1]) + 1
            if (used + size > tailRoom) break
            used += size
            tail--
        }
        val top = lines.subList(0, head).joinToString("\n")
        val bottom = lines.subList(tail, lines.size).joinToString("\n")
        // one line longer than its whole room: its beginning (or its end for the bottom) is all that fits
        val topText = if (head == 0) cutChars(lines.first(), headRoom) else top
        val bottomText = if (tail == lines.size) cutCharsEnd(lines.last(), tailRoom) else bottom
        val out = topText + marker + bottomText
        return if (utf8Size(out) <= maxBytes) out else cutChars(out, maxBytes)
    }

    /** UTF-8 size of [s] without making the byte array (a lone surrogate counts 3 bytes, as the replacement character). */
    fun utf8Size(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.code < 0x80 -> n += 1
                c.code < 0x800 -> n += 2
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    n += 4
                    i++
                }
                else -> n += 3
            }
            i++
        }
        return n
    }

    /** The longest beginning of [s] of at most [maxBytes] UTF-8 bytes, never between the two halves of a pair. */
    internal fun cutChars(s: String, maxBytes: Int): String {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val pair = Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])
            val size = if (c.code < 0x80) 1 else if (c.code < 0x800) 2 else if (pair) 4 else 3
            if (n + size > maxBytes) break
            n += size
            i += if (pair) 2 else 1
        }
        return s.substring(0, i)
    }

    /** The longest ending of [s] of at most [maxBytes] UTF-8 bytes. */
    internal fun cutCharsEnd(s: String, maxBytes: Int): String {
        var n = 0
        var i = s.length
        while (i > 0) {
            val c = s[i - 1]
            val pair = Character.isLowSurrogate(c) && i - 2 >= 0 && Character.isHighSurrogate(s[i - 2])
            val size = if (c.code < 0x80) 1 else if (c.code < 0x800) 2 else if (pair) 4 else 3
            if (n + size > maxBytes) break
            n += size
            i -= if (pair) 2 else 1
        }
        return s.substring(i)
    }

    /** At most [n] characters, never ending between the two halves of a pair. */
    internal fun takeChars(s: String, n: Int): String {
        if (s.length <= n) return s
        val end = if (n > 0 && Character.isHighSurrogate(s[n - 1])) n - 1 else n
        return s.substring(0, end)
    }

    /** A JSON string literal: quotes, backslashes and control characters escaped, a lone surrogate replaced (valid UTF-8). */
    internal fun quote(s: String): String =
        buildString(s.length + 2) {
            append('"')
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c == '\n' -> append("\\n")
                    c == '\r' -> append("\\r")
                    c == '\t' -> append("\\t")
                    c.code < 0x20 || c == ' ' || c == ' ' -> append("\\u").append(Integer.toHexString(0x10000 or c.code).substring(1))
                    Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                        append(c).append(s[i + 1])
                        i++
                    }
                    Character.isSurrogate(c) -> append('�')
                    else -> append(c)
                }
                i++
            }
            append('"')
        }
}
