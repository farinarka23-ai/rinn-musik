package com.auvalys.music.feature.account

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.engine.model.PlaylistPage
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileOutputStream

internal const val TAG = "Auvalys"

/** Runs a YouTube read up to 3 times (waits 1 s, then 2 s). A missing sign-in is not retried. */
internal suspend fun <T> retried(block: suspend () -> T): T {
    var last: Exception? = null
    for (attempt in 0 until 3) {
        if (attempt > 0) delay(1000L * attempt)
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            last = e
            if (e is YtException && e.status == 401) break
        }
    }
    throw last ?: IllegalStateException("read failed")
}

/** A whole YouTube playlist. [complete] is true only when every page arrived and the count YouTube states was reached. */
internal class PlaylistRead(val page: PlaylistPage, val tracks: List<Track>, val complete: Boolean)

internal suspend fun readWholePlaylist(graph: AppGraph, playlistId: String, maxPages: Int = 100): PlaylistRead {
    val yt = graph.youtube
    val first = yt.playlist(playlistId)
    val all = ArrayList(first.tracks)
    var token = first.continuation
    var pages = 0
    while (token != null && pages < maxPages) {
        val (more, next) = yt.playlistMore(token)
        all += more
        token = next
        pages++
        if (more.isEmpty()) break
    }
    val count = first.count
    // an empty list is only trusted when YouTube said so itself
    val complete = token == null && (if (count != null) all.size >= count else all.isNotEmpty())
    return PlaylistRead(first, all, complete)
}

/**
 * The last complete remote id lists (liked, library, saved albums, saved playlists) and the shows the user unsaved
 * locally. Plain files in the no-backup folder: not secrets, but useless in a backup.
 */
internal class Snapshots private constructor(private val dir: File) {
    @Synchronized
    fun read(name: String): Set<String>? =
        runCatching {
            val f = File(dir, "$name.ids")
            if (!f.exists()) null else f.readLines().filter { it.isNotBlank() }.toHashSet()
        }.getOrNull()

    /** Written atomically: a temp file, flushed to disk, then renamed over the old one. */
    @Synchronized
    fun write(name: String, ids: Collection<String>) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(ids.joinToString("\n").toByteArray())
                out.flush()
                out.fd.sync()
            }
            val target = File(dir, "$name.ids")
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }.onFailure { android.util.Log.w(TAG, "account sync: saving $name failed", it) }
    }

    @Synchronized
    fun update(name: String, change: (MutableSet<String>) -> Unit) {
        val set = read(name).orEmpty().toMutableSet()
        change(set)
        write(name, set)
    }

    @Synchronized
    fun clearAll() {
        runCatching { dir.deleteRecursively() }
    }

    companion object {
        const val LIKED = "liked"
        const val LIBRARY = "library"
        const val ALBUMS = "albums"
        const val PLAYLISTS = "playlists"
        const val PODCAST_UNSAVED = "podcast_unsaved"

        @Volatile private var instance: Snapshots? = null

        fun of(context: Context): Snapshots =
            instance ?: synchronized(this) {
                instance ?: Snapshots(File(context.applicationContext.noBackupFilesDir, "account_sync")).also { instance = it }
            }
    }
}

/** Ids YouTube uses for the account's own lists, never treated as saved playlists. */
internal val SPECIAL_LISTS = setOf("LM", "SE", "RDPN")
