package com.auvalys.music.feature.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.feature.library.SongRepo
import com.auvalys.music.feature.library.Text
import com.auvalys.music.feature.playlists.PlaylistRepo
import com.auvalys.music.feature.playlists.PlaylistTarget
import com.auvalys.engine.model.ArtistRef
import com.auvalys.engine.model.SearchFilter
import com.auvalys.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TAG = "AuvalysImport"

/** Finds YouTube Music songs for imported rows. */
internal object ImportResolver {
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")

    fun normTitle(s: String): String = punctuation.replace(Text.fold(s), " ").trim()

    /**
     * One track (or null) per row, in the same order. Rows with a video id are looked up by id; the others are
     * searched as "title - artists" with the songs filter (same title ignoring case and punctuation wins, else the
     * first song). 15 rows at a time, at most 4 requests at once.
     */
    suspend fun resolve(graph: AppGraph, rows: List<ImportRow>, onProgress: (done: Int, current: String) -> Unit): List<Track?> {
        val out = arrayOfNulls<Track>(rows.size)
        val gate = Semaphore(4)
        var done = 0
        for (batch in rows.indices.chunked(15)) {
            coroutineScope {
                batch.map { i ->
                    async(Dispatchers.IO) {
                        val row = rows[i]
                        val t = gate.withPermit { runCatching { find(graph, row) }.getOrNull() }
                        out[i] = t
                        synchronized(out) { done++ }
                        onProgress(done, row.title.ifBlank { row.videoId.orEmpty() })
                    }
                }.awaitAll()
            }
        }
        return out.toList()
    }

    private suspend fun find(graph: AppGraph, row: ImportRow): Track? {
        row.videoId?.let { id ->
            val byId =
                retry {
                    val q = graph.youtube.queue(videoId = id)
                    q.tracks.firstOrNull { it.videoId == id } ?: q.tracks.getOrNull(q.current)?.takeIf { it.videoId == id }
                }
            if (byId != null) return byId
            // YouTube did not answer for this id: keep the row with what the file says, details fill in on first play
            if (row.title.isNotBlank()) return Track(videoId = id, title = row.title, artists = row.artists.map { ArtistRef(it) })
            return null
        }
        if (row.title.isBlank()) return null
        val query = if (row.artists.isEmpty()) row.title else row.title + " - " + row.artists.joinToString(", ")
        val songs =
            retry {
                val page = graph.youtube.search(query, SearchFilter.SONGS)
                (listOfNotNull(page.top) + page.shelves.flatMap { it.items }).filterIsInstance<Track>().distinctBy { it.videoId }
            }.orEmpty()
        if (songs.isEmpty()) return null
        val want = normTitle(row.title)
        return songs.firstOrNull { normTitle(it.title) == want } ?: songs.first()
    }

    private suspend fun <T> retry(block: suspend () -> T): T? {
        repeat(2) { attempt ->
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "lookup failed (try ${attempt + 1})", e)
                if (attempt == 0) delay(600)
            }
        }
        return null
    }
}

/**
 * One CSV or M3U import at a time, from reading the file to the final message. The state survives leaving the
 * settings page; the work runs in the app scope.
 */
internal object ImportSession {
    enum class Kind { CSV, M3U }

    sealed interface Step {
        data object Idle : Step

        data object Reading : Step

        data class Mapping(val table: CsvTable, val mapping: CsvMapping) : Step

        data class Converting(val progress: Float, val lines: List<String>) : Step

        data class Choosing(val kind: Kind, val rows: List<ImportRow>) : Step

        data class Resolving(val progress: Float, val current: String) : Step
    }

    var step: Step by mutableStateOf(Step.Idle)
        private set

    private var job: Job? = null

    val busy: Boolean get() = step != Step.Idle

    private const val MAX_BYTES = 8L * 1024 * 1024

    fun startCsv(context: Context, graph: AppGraph, uri: Uri) {
        if (busy) return
        step = Step.Reading
        job =
            graph.scope.launch {
                try {
                    val text = readText(context, uri)
                    val table = Csv.parse(text)
                    if (table.rows.isEmpty() || table.columns == 0) {
                        Msg.show(context, R.string.backup_csv_empty)
                        step = Step.Idle
                        return@launch
                    }
                    step = Step.Mapping(table, CsvDetect.detect(table))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "reading CSV failed", e)
                    Msg.show(context, R.string.backup_file_unreadable)
                    step = Step.Idle
                }
            }
    }

    /** The user confirmed the column choice: rows are converted, then the target is chosen. */
    fun mappingChosen(context: Context, graph: AppGraph, mapping: CsvMapping) {
        val s = step as? Step.Mapping ?: return
        step = Step.Converting(0f, emptyList())
        job =
            graph.scope.launch {
                val total = (s.table.rows.size - if (mapping.header) 1 else 0).coerceAtLeast(1)
                val last = ArrayDeque<String>()
                var lastShown = 0L
                val rows =
                    withContext(Dispatchers.Default) {
                        CsvRows.convert(s.table, mapping) { r, row ->
                            last.addLast(listOf(row.title, row.artists.joinToString(", ")).filter { it.isNotBlank() }.joinToString(" - "))
                            while (last.size > 3) last.removeFirst()
                            val now = System.currentTimeMillis()
                            if (now - lastShown > 80) {
                                lastShown = now
                                step = Step.Converting(r.toFloat() / total, last.toList())
                            }
                        }
                    }
                if (rows.isEmpty()) {
                    Msg.show(context, R.string.backup_csv_empty, long = true)
                    step = Step.Idle
                    return@launch
                }
                step = Step.Choosing(Kind.CSV, rows)
            }
    }

    fun startM3u(context: Context, graph: AppGraph, uri: Uri) {
        if (busy) return
        step = Step.Reading
        job =
            graph.scope.launch {
                try {
                    val rows = M3u.parse(readText(context, uri))
                    if (rows.isNullOrEmpty()) {
                        Msg.show(context, R.string.backup_m3u_invalid, long = true)
                        step = Step.Idle
                        return@launch
                    }
                    step = Step.Choosing(Kind.M3U, rows)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "reading M3U failed", e)
                    Msg.show(context, R.string.backup_file_unreadable)
                    step = Step.Idle
                }
            }
    }

    /** The user picked where the songs go: find them on YouTube Music, store them and add them. */
    fun targetChosen(context: Context, graph: AppGraph, target: PlaylistTarget) {
        val s = step as? Step.Choosing ?: return
        step = Step.Resolving(0f, "")
        job =
            graph.scope.launch {
                try {
                    val total = s.rows.size.coerceAtLeast(1)
                    val found = ImportResolver.resolve(graph, s.rows) { done, current -> step = Step.Resolving(done.toFloat() / total, current) }
                    val tracks = found.filterNotNull().distinctBy { it.videoId }
                    val missing = found.count { it == null }
                    if (tracks.isEmpty()) {
                        Msg.show(context, if (s.kind == Kind.M3U) R.string.backup_m3u_invalid else R.string.backup_import_none_found, long = true)
                        return@launch
                    }
                    val songs = SongRepo.store(graph, tracks)
                    when (target) {
                        is PlaylistTarget.Existing -> {
                            val added = PlaylistRepo.addSongs(graph, target.id, songs, skipDuplicates = true)
                            Msg.show(context, R.string.backup_import_result, added, missing, long = true)
                        }
                        PlaylistTarget.Liked -> {
                            SongRepo.setLiked(graph, songs.filter { it.likedAt == null }, true)
                            Msg.show(context, R.string.backup_import_liked_result, songs.size, missing, long = true)
                        }
                    }
                } catch (e: CancellationException) {
                    Msg.show(context, R.string.backup_import_cancelled)
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "import failed", e)
                    Msg.show(context, R.string.backup_import_failed)
                } finally {
                    step = Step.Idle
                }
            }
    }

    /** Back out of a step that waits for the user (mapping, choosing) or stop the running work. */
    fun cancel() {
        job?.cancel()
        job = null
        step = Step.Idle
    }

    private suspend fun readText(context: Context, uri: Uri): String =
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("cannot open $uri")
            input.use { s ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = s.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IOException("file too large")
                    buf.write(chunk, 0, n)
                }
                buf.toByteArray().decodeToString()
            }
        }
}
