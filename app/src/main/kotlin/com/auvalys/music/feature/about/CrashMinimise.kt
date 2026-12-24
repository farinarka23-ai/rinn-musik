package com.auvalys.music.feature.about

/**
 * The message minimiser of the crash report that may leave the phone (security audit SEC-03). [CrashScrub] removes what
 * has a shape (tokens, cookies, e-mail addresses, paths), but free text has none: an exception message can carry a song
 * title, an artist, a playlist name, a username, a line of chat or an excerpt of a JSON answer
 * (`NumberFormatException: For input string: "Dewa 19"`, `JsonDecodingException ... JSON input: {...}`). The only way to
 * keep it on the phone is to not send it.
 *
 * The rule: a trace keeps the exception CLASS NAME of every exception (the first line, and every `Caused by:` and
 * `Suppressed:`) and every stack frame, and loses the free text of the exception messages, except messages that are
 * known to be harmless: only numbers, punctuation, the words of [SAFE_WORDS] (a short list of technical words) and the
 * placeholders the scrubber leaves, or one of the fixed forms of [TEMPLATES] (the null pointer message, a SQLite
 * constraint, a class cast). What is dropped is replaced by [TEXT_REMOVED]. The server's duplicate check reads the class
 * name and the first frames, never the message, so reports stay as useful to find a bug and the retrace of the R8
 * frames (the `r8-map-id-` build id in each of them) is untouched.
 *
 * Pure Kotlin, linear (each line is looked at once, no nested quantifiers), and it never throws.
 */
object CrashMinimise {
    /** What stands where free text was. */
    const val TEXT_REMOVED = "[text removed]"

    /** `at a.b.C.d(File.kt:12)`, `at a89.b(r8-map-id-...:55)`, `at x.y(Native Method)`. Only code can stand inside the brackets. */
    private val FRAME = Regex("^\\s*at\\s+[\\w.$<>\\-/]+\\((?:Native Method|Unknown Source|[\\w$.\\-:<> /]{0,200})\\)\\s*$")

    /** `... 12 more`, `... 3 common frames omitted`, and the marker the size cut leaves. */
    private val MORE = Regex("^\\s*\\.\\.\\. (?:\\d+ (?:more|common frames omitted)|\\[cut\\] \\.\\.\\.)\\s*$")

    /** `[Caused by: |Suppressed: ]ClassName[: message]`. */
    private val HEADER = Regex("^(\\s*(?:Caused by: |Suppressed: )?)([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)(?:: (.*))?$")

    /** An exception wrapped in a message (the text of a cause): `java.io.IOException: boom`. A package name in lower case, a class in upper case. */
    private val QUALIFIED = Regex("^([a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)+\\.[A-Z][\\w$]*)(?:: (.*))?$")

    /** What [CrashScrub] puts where it removed something, and what this file puts for text; none of them is personal. */
    private val PLACEHOLDER = Regex("<path>(?:\\.[A-Za-z0-9]{1,5})?|content://<uri>|\\[(?:removed|ip|hex|b64|jwt|email|cut|text removed)\\]")

    /** Punctuation that never spells a name. */
    private const val PUNCTUATION = ".,:;=()[]<>/+-%#'\"!?*|&~^@"

    /**
     * The fixed forms of messages that carry only code: the null pointer message of the runtime, Kotlin's own checks, a
     * class cast, a SQLite error. A name inside them is the name of a class, a method, a table or a column.
     */
    private val TEMPLATES =
        listOf(
            Regex("^Attempt to (?:invoke (?:virtual|interface|direct|static) method|read from field|write to field) '[\\w.$<>\\[\\];/(), \\-]{1,200}' on a null object reference$"),
            Regex("^Attempt to (?:get length of|read from|write to) null array$"),
            Regex("^lateinit property [A-Za-z_]\\w* has not been initialized$"),
            Regex("^Parameter specified as non-null is null: method [\\w.$<>]+, parameter [\\w$]+$"),
            Regex("^[\\w.$]+(?:\\(\\))? must not be null$"),
            Regex("^(?:class )?[\\w.$\\[\\];]+ cannot be cast to (?:class )?[\\w.$\\[\\];]+(?: \\([\\w.$\\[\\]; ,'@\\-]{0,300}\\))?$"),
            Regex("^(?:UNIQUE|NOT NULL|FOREIGN KEY|CHECK|PRIMARY KEY) constraint failed(?:: [\\w.]+(?:, [\\w.]+)*)?(?: \\(code \\d+(?: SQLITE_[A-Z_]+)?\\))?$"),
            Regex("^no such (?:table|column): [\\w.]+(?: \\(code \\d+(?: SQLITE_[A-Z_]+)?\\))?$"),
        )

    /**
     * Technical words that may stand in a message: index and size words, the words of the usual I/O, network and database
     * errors, and the words of the player's own messages. Lower case; a message of numbers, punctuation and these words
     * only is kept. A title or a name that happens to be made of nothing else than these words is the one thing that
     * can pass, and it is the price of keeping `index=3 out of bounds (limit=2)` readable.
     */
    private val SAFE_WORDS =
        setOf(
            // grammar
            "a", "an", "the", "and", "or", "of", "to", "in", "on", "at", "by", "for", "from", "with", "without", "into", "is", "are", "was", "were", "be", "been", "not", "no", "none", "this", "that", "it", "which",
            "while", "when", "after", "before", "during", "again", "but", "than", "must", "should", "cannot", "can", "could", "unable", "any", "all", "only", "has", "have", "yet", "too", "such", "got", "found", "caused",
            // numbers, positions and sizes
            "index", "indexes", "size", "length", "limit", "offset", "position", "count", "capacity", "range", "bound", "bounds", "out", "max", "min", "nb", "expected", "actual", "less", "greater", "equal", "least",
            "most", "negative", "positive", "zero", "empty", "null", "invalid", "illegal", "unexpected", "unsupported", "missing", "already", "required", "requirement", "element", "matching", "predicate", "collection",
            "list", "array", "sequence", "contains", "object", "reference", "attempt", "initialized", "byte", "bytes", "int", "long", "ms", "mb", "kb", "gb",
            // errors, input and output, network
            "error", "errors", "exception", "failed", "failure", "fail", "code", "status", "state", "type", "value", "id", "key", "text", "removed", "timeout", "timed", "time", "connect", "connection", "connected",
            "reset", "refused", "closed", "close", "closing", "abort", "aborted", "cancel", "canceled", "cancelled", "broken", "pipe", "peer", "host", "port", "socket", "stream", "eof", "end", "premature", "software",
            "read", "write", "open", "opened", "file", "directory", "permission", "denied", "disk", "space", "left", "device", "system", "network", "unreachable", "interrupted", "io", "i", "o", "recvfrom", "sendto",
            "ssl", "tls", "handshake", "call", "http", "https", "get", "post", "head", "put", "delete", "request", "response", "body", "header", "headers", "dataspec", "content", "uri", "allocate", "allocation",
            "allocated", "free", "until", "oom", "target", "footprint", "growth", "native", "source", "container", "mime", "audio", "video", "mp3", "mp4", "m4a", "aac", "flac", "ogg", "opus", "webm",
            // database
            "database", "locked", "readonly", "table", "column", "constraint", "transaction", "cursor",
            // errno names
            "enoent", "eacces", "eperm", "eexist", "eisdir", "enotdir", "enospc", "eio", "erofs", "ebadf", "einval", "eagain", "econnreset", "econnrefused", "etimedout", "epipe", "ehostunreach", "enetunreach", "emfile",
        )

    /**
     * [trace] (an already scrubbed `Throwable.stackTraceToString()`) with the free text of its exception messages
     * replaced by [TEXT_REMOVED]. Frames, `... N more` lines and the blank lines stay; a line that is neither a frame
     * nor an exception line (the rest of a message of several lines) is dropped.
     */
    fun minimise(trace: String): String {
        if (trace.isEmpty()) return trace
        return try {
            val out = ArrayList<String>()
            var first = true
            for (raw in trace.split('\n')) {
                val line = raw.trimEnd('\r')
                val isFirst = first
                first = false
                when {
                    line.isBlank() || FRAME.matches(line) || MORE.matches(line) -> out += line
                    else -> out += header(line, isFirst) ?: if (isFirst) TEXT_REMOVED else continue
                }
            }
            out.joinToString("\n")
        } catch (_: Exception) {
            // never lets a report fail: what cannot be minimised is not sent at all
            TEXT_REMOVED
        }
    }

    /** `Class: message` with its message minimised; null when the line is not the line of an exception. */
    private fun header(line: String, first: Boolean): String? {
        val m = HEADER.matchEntire(line) ?: return null
        val prefix = m.groupValues[1]
        val marked = prefix.contains("Caused by:") || prefix.contains("Suppressed:")
        // an exception line is the first line or carries "Caused by:" / "Suppressed:"; any other line is text of a message
        if (!first && !marked) return null
        val message = m.groups[3]?.value.orEmpty()
        return prefix + m.groupValues[2] + if (message.isEmpty()) "" else ": " + message(message, 0)
    }

    /** [msg] when it is harmless, else [TEXT_REMOVED]; an exception inside a message keeps its class name. */
    internal fun message(msg: String, depth: Int): String {
        val m = msg.trim()
        if (m.isEmpty()) return m
        QUALIFIED.matchEntire(m)?.let { q ->
            val rest = q.groups[2]?.value.orEmpty()
            return q.groupValues[1] + if (rest.isEmpty() || depth >= 6) "" else ": " + message(rest, depth + 1)
        }
        if (TEMPLATES.any { it.matches(m) }) return m
        return if (safeWords(m)) m else TEXT_REMOVED
    }

    /** True when [msg] is made of numbers, punctuation, placeholders and [SAFE_WORDS] only. */
    internal fun safeWords(msg: String): Boolean {
        val s = PLACEHOLDER.replace(msg, " ")
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() || PUNCTUATION.indexOf(c) >= 0 -> i++
                c in '0'..'9' -> {
                    // 5186052, 0x1f, 1.5; "2pac" stops at the p and the word after it is checked
                    while (i < s.length && (s[i] in '0'..'9' || s[i] in 'a'..'f' || s[i] in 'A'..'F' || s[i] == 'x' || s[i] == 'X' || s[i] == '.')) i++
                }
                c in 'a'..'z' || c in 'A'..'Z' -> {
                    var j = i
                    while (j < s.length && (s[j] in 'a'..'z' || s[j] in 'A'..'Z' || s[j] in '0'..'9' || s[j] == '_')) j++
                    val word = s.substring(i, j).lowercase()
                    if (word !in SAFE_WORDS && !word.startsWith("sqlite_")) return false
                    i = j
                }
                else -> return false
            }
        }
        return true
    }
}
