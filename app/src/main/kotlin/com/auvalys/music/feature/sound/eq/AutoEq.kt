package com.auvalys.music.feature.sound.eq

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import kotlin.coroutines.coroutineContext

/** One measurement in the AutoEQ results: `results/<source>/<folders>/<model>/<model> ParametricEQ.txt`. */
class AutoEqEntry(val path: String) {
    private val parts = path.split('/')

    /** Full model name as AutoEQ writes it, e.g. "Sony WH-1000XM4 (ANC on)". */
    val name: String = parts.last().removeSuffix(SUFFIX).trim()

    /** Model name without parenthesised parts, used for search and grouping. */
    val baseName: String = stripParens(name)

    /** Who measured it (the source folder). */
    val source: String = parts.getOrElse(1) { "" }

    /** Measurement rig: from the folder name, else known per source, else null. */
    val rig: String? = rigOf(parts.subList(2, (parts.size - 2).coerceAtLeast(2)), source)

    val anc: Boolean = name.contains("ANC", ignoreCase = false)
    val velour: Boolean = name.contains("velour", ignoreCase = true)

    companion object {
        const val SUFFIX = " ParametricEQ.txt"

        fun stripParens(s: String): String {
            val sb = StringBuilder(s.length)
            var depth = 0
            for (c in s) {
                when (c) {
                    '(' -> depth++
                    ')' -> if (depth > 0) depth--
                    else -> if (depth == 0) sb.append(c)
                }
            }
            return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        }

        private val FORM_WORDS = setOf("over-ear", "in-ear", "on-ear", "earbud", "earbuds", "headphones", "iems")

        private fun rigOf(folders: List<String>, source: String): String? {
            for (f in folders.asReversed()) {
                // target folders such as "harman_over-ear_2018" are not rigs
                if (f.contains('_')) continue
                val words = f.split(' ').filter { it.isNotEmpty() && it.lowercase() !in FORM_WORDS }
                if (words.isNotEmpty()) return words.joinToString(" ")
            }
            return when (source.lowercase()) {
                "headphone.com legacy", "innerfidelity" -> "HMS II.3"
                else -> null
            }
        }
    }
}

/** A model in the search list with all its measurements. */
class AutoEqModel(val baseName: String, val entries: List<AutoEqEntry>) {
    val hasVariants: Boolean get() = entries.map { it.name }.distinct().size > 1
}

/** The searchable AutoEQ index. */
class AutoEqIndex(paths: List<String>) {
    val models: List<AutoEqModel> =
        paths.asSequence()
            .filter { it.startsWith("results/") && it.endsWith(AutoEqEntry.SUFFIX) }
            .map { AutoEqEntry(it) }
            .filter { it.baseName.isNotEmpty() }
            .groupBy { it.baseName.lowercase() }
            .map { (_, list) -> AutoEqModel(list.first().baseName, list.sortedWith(compareBy({ it.name.lowercase() }, { it.source.lowercase() }))) }
            .sortedBy { it.baseName.lowercase() }

    val size: Int get() = models.size

    /**
     * Case-insensitive substring match on names without parenthesised parts; exact matches first, then prefix,
     * then substring, each alphabetical. At most [limit]; an empty query lists the first [limit].
     */
    fun search(query: String, limit: Int = 100): List<AutoEqModel> {
        val q = AutoEqEntry.stripParens(query).lowercase().trim()
        if (q.isEmpty()) return models.take(limit)
        val exact = ArrayList<AutoEqModel>()
        val prefix = ArrayList<AutoEqModel>()
        val inside = ArrayList<AutoEqModel>()
        for (m in models) {
            val n = m.baseName.lowercase()
            when {
                n == q -> exact += m
                n.startsWith(q) -> prefix += m
                n.contains(q) -> inside += m
            }
        }
        return (exact + prefix + inside).take(limit)
    }
}

/**
 * Downloads and caches the public AutoEQ results (github.com/jaakkopasanen/AutoEq, MIT). The index is read from the
 * GitHub tree API by streaming the answer and keeping only the ParametricEQ paths, so the large JSON never sits in
 * memory as a tree. Index and files are cached in app storage for 24 hours; a stale cache is used when the network
 * fails. (Unauthenticated GitHub API calls are limited to about 60 per hour.)
 */
class AutoEqRepository(context: Context, private val http: OkHttpClient) {
    private val dir = File(context.filesDir, "eq/autoeq")
    private val indexFile = File(dir, "index.txt")
    private val metaFile = File(dir, "index.meta")
    private val filesDir = File(dir, "files")

    /** True when an index was downloaded before (fresh or stale). */
    val hasCache: Boolean get() = indexFile.isFile && indexFile.length() > 0

    val cacheFresh: Boolean get() = hasCache && System.currentTimeMillis() - indexFile.lastModified() < MAX_AGE_MS

    /** Bytes the last index download really transferred, or null when unknown. */
    val lastDownloadBytes: Long? get() = runCatching { metaFile.readText().trim().toLong() }.getOrNull()

    suspend fun cachedIndex(): AutoEqIndex? =
        withContext(Dispatchers.IO) {
            if (!hasCache) return@withContext null
            runCatching { AutoEqIndex(indexFile.readLines()) }.getOrNull()
        }

    /** Downloads the index; [progress] receives the bytes read so far. Throws on failure. */
    suspend fun download(progress: (Long) -> Unit): AutoEqIndex =
        withContext(Dispatchers.IO) {
            var counted = 0L
            val counter: (Long) -> Unit = { n ->
                counted = n
                progress(n)
            }
            val paths = ArrayList<String>()
            var lastError: Exception? = null
            for (branch in BRANCHES) {
                try {
                    paths.clear()
                    val subtree = resultsSubtreeSha(branch)
                    if (subtree != null) {
                        streamPaths(treeUrl(subtree), counter) { p -> paths += "results/$p" }
                    } else {
                        streamPaths(treeUrl(branch), counter) { p -> paths += p }
                    }
                    if (paths.isNotEmpty()) break
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    lastError = e
                }
            }
            if (paths.isEmpty()) throw lastError ?: IOException("empty AutoEQ index")
            dir.mkdirs()
            val tmp = File(dir, "index.txt.tmp")
            tmp.writeText(paths.joinToString("\n"))
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete()
                tmp.renameTo(indexFile)
            }
            runCatching { metaFile.writeText(counted.toString()) }
            AutoEqIndex(paths)
        }

    /** The text of one ParametricEQ file (cached 24 h; a stale copy is used when the network fails). */
    suspend fun file(entry: AutoEqEntry): String =
        withContext(Dispatchers.IO) {
            val cached = File(filesDir, "${entry.path.hashCode().toUInt()}.txt")
            if (cached.isFile && System.currentTimeMillis() - cached.lastModified() < MAX_AGE_MS) {
                return@withContext cached.readText()
            }
            try {
                var text: String? = null
                var failure: Exception? = null
                for (branch in BRANCHES) {
                    try {
                        val url =
                            HttpUrl.Builder().scheme("https").host("raw.githubusercontent.com")
                                .addPathSegment(OWNER).addPathSegment(REPO).addPathSegment(branch)
                                .apply { entry.path.split('/').forEach { addPathSegment(it) } }
                                .build()
                        text =
                            http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                                val body = r.body ?: throw IOException("no body")
                                if (body.contentLength() > MAX_FILE_BYTES) throw IOException("file too large")
                                body.string()
                            }
                        break
                    } catch (e: IOException) {
                        failure = e
                    }
                }
                if (text == null) throw failure ?: IOException("not found")
                filesDir.mkdirs()
                runCatching { cached.writeText(text) }
                text
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (cached.isFile) cached.readText() else throw e
            }
        }

    /** Sha of the "results" folder of [branch], from the (small) top-level tree. */
    private suspend fun resultsSubtreeSha(branch: String): String? {
        var found: String? = null
        val req = Request.Builder().url(treeUrl(branch, recursive = false)).githubRequest()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val reader = r.body?.charStream() ?: throw IOException("no body")
            // entries look like {"path": "results", "mode": "040000", "type": "tree", "sha": "...", ...}
            JsonScanner(reader).scanObjects { fields ->
                if (fields["path"] == "results" && fields["type"] == "tree") found = fields["sha"]
            }
        }
        coroutineContext.ensureActive()
        return found
    }

    private suspend fun streamPaths(url: String, progress: (Long) -> Unit, onPath: (String) -> Unit) {
        val req = Request.Builder().url(url).githubRequest()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("no body")
            val job = coroutineContext[kotlinx.coroutines.Job]
            val counting = CountingStream(body.byteStream(), progress) { job?.isActive != false }
            val reader = counting.reader(Charsets.UTF_8).buffered(64 * 1024)
            JsonScanner(reader).scanStrings("path") { p ->
                if (p.endsWith(AutoEqEntry.SUFFIX)) onPath(p)
            }
        }
        coroutineContext.ensureActive()
    }

    private fun Request.Builder.githubRequest(): Request =
        header("User-Agent", USER_AGENT).header("Accept", "application/vnd.github+json").build()

    private fun treeUrl(sha: String, recursive: Boolean = true) =
        "https://api.github.com/repos/$OWNER/$REPO/git/trees/$sha" + if (recursive) "?recursive=1" else ""

    companion object {
        const val OWNER = "jaakkopasanen"
        const val REPO = "AutoEq"
        private val BRANCHES = listOf("master", "main")
        private const val USER_AGENT = "Auvalys-Android"
        const val MAX_AGE_MS = 24L * 60 * 60 * 1000
        private const val MAX_FILE_BYTES = 512 * 1024L

        /** Rough size shown before the first download. */
        const val APPROX_SIZE_MB = 17
    }
}

private class CountingStream(
    input: InputStream,
    private val progress: (Long) -> Unit,
    private val stillWanted: () -> Boolean,
) : FilterInputStream(input) {
    private var total = 0L
    private var lastReported = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) add(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) add(n.toLong())
        return n
    }

    private fun add(n: Long) {
        if (!stillWanted()) throw IOException("cancelled")
        total += n
        if (total - lastReported >= 64 * 1024) {
            lastReported = total
            progress(total)
        }
    }
}

/**
 * A tiny streaming reader for the GitHub tree answer: it finds `"key": "value"` string pairs without building a JSON
 * tree. Strings are decoded (escapes included); numbers, booleans and nesting are skipped.
 */
private class JsonScanner(private val reader: Reader) {
    private var peeked = -2

    private fun next(): Int {
        if (peeked != -2) {
            val c = peeked
            peeked = -2
            return c
        }
        return reader.read()
    }

    /** Calls [onValue] for every string value whose key is [key]. */
    fun scanStrings(key: String, onValue: (String) -> Unit) {
        var lastString: String? = null
        while (true) {
            val c = next()
            if (c < 0) return
            when (c.toChar()) {
                '"' -> {
                    val s = readString()
                    if (lastString == key && afterColon) {
                        onValue(s)
                        lastString = null
                    } else {
                        lastString = s
                    }
                    afterColon = false
                }
                ':' -> afterColon = lastString != null
                ',', '{', '}', '[', ']' -> {
                    lastString = null
                    afterColon = false
                }
                else -> Unit
            }
        }
    }

    private var afterColon = false

    /** Calls [onObject] with the string fields of every innermost object. */
    fun scanObjects(onObject: (Map<String, String>) -> Unit) {
        var fields = HashMap<String, String>()
        var pendingKey: String? = null
        var expectValue = false
        while (true) {
            val c = next()
            if (c < 0) return
            when (c.toChar()) {
                '{' -> {
                    fields = HashMap()
                    pendingKey = null
                    expectValue = false
                }
                '}' -> {
                    if (fields.isNotEmpty()) onObject(fields)
                    fields = HashMap()
                    pendingKey = null
                    expectValue = false
                }
                '"' -> {
                    val s = readString()
                    if (expectValue && pendingKey != null) {
                        fields[pendingKey] = s
                        pendingKey = null
                        expectValue = false
                    } else {
                        pendingKey = s
                    }
                }
                ':' -> expectValue = pendingKey != null
                ',' -> {
                    pendingKey = null
                    expectValue = false
                }
                else -> Unit
            }
        }
    }

    private fun readString(): String {
        val sb = StringBuilder()
        while (true) {
            val c = next()
            if (c < 0) return sb.toString()
            when (val ch = c.toChar()) {
                '"' -> return sb.toString()
                '\\' -> {
                    val e = next()
                    if (e < 0) return sb.toString()
                    when (e.toChar()) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            var code = 0
                            repeat(4) {
                                val h = next()
                                code = code * 16 + Character.digit(h.coerceAtLeast(0), 16).coerceAtLeast(0)
                            }
                            sb.append(code.toChar())
                        }
                        else -> sb.append(e.toChar())
                    }
                }
                else -> sb.append(ch)
            }
        }
    }
}
