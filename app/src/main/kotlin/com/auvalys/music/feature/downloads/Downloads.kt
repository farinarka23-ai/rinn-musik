package com.auvalys.music.feature.downloads

import android.content.Context
import com.auvalys.music.AppGraph

/**
 * What the rest of the app asks of downloads. Download rows live in the `download` table
 * (state [QUEUED] / [RUNNING] / [DONE] / [FAILED]); lists read it through [com.auvalys.music.core.db.DownloadDao].
 */
object Downloads {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val DONE = "DONE"
    const val FAILED = "FAILED"

    /** Queues songs that are stored in the database. Phone songs and finished downloads are skipped. */
    fun enqueue(context: Context, graph: AppGraph, songIds: List<String>) {
        DownloadEngine.enqueue(context, graph, songIds)
    }

    /** Stops queued or running downloads of these songs and deletes their partial files. */
    fun cancel(context: Context, graph: AppGraph, songIds: List<String>) {
        DownloadEngine.cancel(context, graph, songIds)
    }

    /** Stops every queued or running download (the notification's Cancel). */
    fun cancelAll(context: Context, graph: AppGraph) {
        DownloadEngine.cancelAll(context, graph)
    }

    /** Deletes finished downloads (files and state). */
    fun remove(context: Context, graph: AppGraph, songIds: List<String>) {
        DownloadEngine.remove(context, graph, songIds)
    }

    /** The user liked these songs: downloads them when "Auto-download on like" is on. */
    fun onUserLiked(context: Context, graph: AppGraph, songIds: List<String>) {
        DownloadEngine.onUserLiked(context, graph, songIds)
    }

    /** Copies a finished download to Music/Auvalys (Android 10+); runs in the background and reports with a message. */
    fun saveToDevice(context: Context, graph: AppGraph, songId: String) {
        DownloadEngine.saveToDevice(context, graph, songId)
    }

    /** True when the song's download is finished and its file is there (fast, from memory). */
    fun isDownloaded(songId: String): Boolean = DownloadEngine.isDownloaded(songId)
}

/** The player cache as the library sees it. */
object SongCacheApi {
    /** Removes songs from the player cache and from the Cached list. */
    fun remove(context: Context, graph: AppGraph, songIds: List<String>) {
        DownloadEngine.removeFromCache(context, graph, songIds)
    }

    /** Drops the cached mark of songs whose bytes are no longer all in the cache. */
    suspend fun verify(context: Context, graph: AppGraph) {
        DownloadEngine.verifyCached(context, graph)
    }
}
