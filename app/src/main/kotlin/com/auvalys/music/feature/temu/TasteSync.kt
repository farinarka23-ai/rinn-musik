package com.auvalys.music.feature.temu

import android.util.Log
import com.auvalys.engine.temu.TasteBuilder
import com.auvalys.engine.temu.TasteJson
import com.auvalys.engine.temu.TasteSnapshot
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.playback.MixBook
import com.auvalys.music.playback.MoodBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Builds the taste snapshot from the phone's listening (TITIK-TEMU.md section 4) and uploads it with
 * `PUT /v1/users/me/taste`, when [UploadRules] allow it and the content changed since the last upload. The database is
 * read on the IO dispatcher, the snapshot built on the default one; nothing runs on the main thread. No WorkManager:
 * the triggers are the app start (20 s later), creating or joining, and opening a page.
 */
internal object TasteSync {
    private const val TAG = "AuvalysTemu"
    private val lock = Mutex()

    /**
     * Uploads when due for [reason]. [force] ignores the content check (the server shows no taste for this user).
     * Returns true when a snapshot was sent. A failure is only logged (by its kind): the next page opening tries again.
     */
    suspend fun run(graph: AppGraph, reason: UploadReason, force: Boolean = false): Boolean =
        lock.withLock {
            val context = graph.app
            // Titik Temu needs Akun Auvalys (SATU-AKUN.md): an old anonymous identity uploads nothing
            if (!AccountGate.signedIn(context)) return@withLock false
            val now = System.currentTimeMillis()
            val state = withContext(Dispatchers.IO) { TemuStore.readUpload(context) }
            val groups = if (reason == UploadReason.START) TemuRepo.groupCount(context) else 1
            val lastAt = state?.at?.takeIf { it > 0 }
            if (!force && !UploadRules.due(reason, now, lastAt, groups)) return@withLock false
            val snapshot = build(graph, now)
            val hash = UploadRules.hash(snapshot)
            if (!force && !UploadRules.send(hash, state?.hash?.takeIf { it.isNotEmpty() })) {
                withContext(Dispatchers.IO) { runCatching { TemuStore.writeUpload(context, TemuStore.UploadState(now, hash)) } }
                return@withLock false
            }
            val body = TasteJson.write(snapshot)
            if (body.toByteArray(Charsets.UTF_8).size > UploadRules.MAX_BYTES) {
                Log.w(TAG, "taste snapshot too large (${snapshot.songs.size} songs), not sent")
                return@withLock false
            }
            try {
                SocialClient.call(graph, "PUT", "/v1/users/me/taste", body)
            } catch (e: SocialException) {
                Log.w(TAG, "taste upload failed: ${e.problem}")
                return@withLock false
            }
            withContext(Dispatchers.IO) { runCatching { TemuStore.writeUpload(context, TemuStore.UploadState(now, hash)) } }
            true
        }

    /** The snapshot of the last 180 days: plays of the two windows, liked flags, measured energy, the artist map. */
    suspend fun build(graph: AppGraph, now: Long): TasteSnapshot {
        val w = TastePlays.windows(now)
        val dao = graph.db.ytYou()
        val recent = withContext(Dispatchers.IO) { dao.songStats(w.recentFrom, w.to + 1) }
        val older = withContext(Dispatchers.IO) { dao.songStats(w.olderFrom, w.recentFrom) }
        return withContext(Dispatchers.Default) {
            val plays = TastePlays.assemble(recent, older) { MoodBook.measuredEnergy(it) }
            TasteBuilder.build(plays, MixBook.graphCopy(), now)
        }
    }
}
