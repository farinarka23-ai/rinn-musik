package com.auvalys.music.feature.account

import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.SyncList
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The YouTube Music library sync (12.3): one queue, one job at a time, duplicate requests dropped, single-list syncs
 * skipped while a full sync is queued or running. Signed out = nothing happens. Other features only call
 * [maybeAutoSync] (or the bridge).
 */
object AccountSync {
    private const val COOLDOWN_MS = 30 * 60_000L
    private val lock = Mutex()
    private val fullQueued = AtomicBoolean(false)
    private val pending = ConcurrentHashMap.newKeySet<String>()

    private fun autoSyncOn(graph: AppGraph) = graph.prefs.now(AccountPrefs.AutoSync)

    /**
     * Queues a full sync when it is due: signed in, auto-sync on, online and 30 min since the last one. Safe to call
     * often (Home load and pull-to-refresh, network return, Library).
     */
    fun maybeAutoSync(graph: AppGraph) {
        if (!graph.youtube.signedIn || !autoSyncOn(graph) || !Connectivity.online.value) return
        if (System.currentTimeMillis() - graph.prefs.now(AccountPrefs.LastFullSyncAt) < COOLDOWN_MS) return
        full(graph, force = false)
    }

    /** Queues a full sync now; [force] (Library pull-to-refresh) also re-reads lists that were read moments ago. */
    fun full(graph: AppGraph, force: Boolean) {
        if (!graph.youtube.signedIn) return
        if (!fullQueued.compareAndSet(false, true)) return
        graph.prefs.put(AccountPrefs.LastFullSyncAt, System.currentTimeMillis())
        graph.scope.launch {
            try {
                lock.withLock {
                    SyncWork.full(graph, force)
                    mirror(graph)
                }
            } finally {
                fullQueued.set(false)
            }
        }
    }

    suspend fun list(graph: AppGraph, list: SyncList, force: Boolean) {
        if (!graph.youtube.signedIn || fullQueued.get()) return
        if (!force && !autoSyncOn(graph)) return
        val key = "list:" + list.name
        if (!pending.add(key)) return
        try {
            lock.withLock {
                SyncWork.list(graph, list, force)
                mirror(graph)
            }
        } finally {
            pending.remove(key)
        }
    }

    suspend fun playlist(graph: AppGraph, localId: String) {
        if (!graph.youtube.signedIn || fullQueued.get()) return
        val key = "playlist:$localId"
        if (!pending.add(key)) return
        try {
            lock.withLock {
                SyncWork.playlist(graph, localId)
                mirror(graph)
            }
        } finally {
            pending.remove(key)
        }
    }

    /** Copies what the sync learned into the library's own columns (uploads, episodes, podcast channels, counts). */
    private suspend fun mirror(graph: AppGraph) {
        runCatching {
            val d = graph.db.ytAccount()
            d.markUploaded()
            d.unmarkUploaded()
            d.markEpisodes()
            d.markPodcastChannels()
            d.markUploadedAlbums()
            d.copyRemoteCounts()
        }.onFailure { android.util.Log.w(TAG, "library columns not updated", it) }
    }
}

