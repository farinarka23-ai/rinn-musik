package com.auvalys.music.feature.playlists

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Why a playlist could not be shared, stopped or opened, in the terms the screens need. */
enum class ShareProblem {
    /** The server does not have playlist sharing yet (before 0.7.0: its routes answer 404). */
    TOO_OLD,

    /** No such shared playlist, or its owner stopped sharing it. */
    NOT_FOUND,
    OFFLINE,

    /** The server could not be reached, or another failure: try again. */
    FAILED,

    /** 50 shared playlists already. */
    LIMIT,

    /** Too many uploads in the last hour. */
    RATE,

    /** Akun Auvalys is needed (the gate opens by itself). */
    NEED_ACCOUNT,

    /** The identity was forgotten by the server. */
    IDENTITY,

    /** This copy of the app is not recognised (docs/spec/SEAL.md). */
    UNKNOWN_COPY,

    /** The playlist has no song other people can play. */
    EMPTY,

    /** The server refused the title (its chat word filter, `rejected`). */
    REJECTED,
}

class ShareException(val problem: ShareProblem) : Exception("playlist share failed: $problem")

/**
 * The server calls of playlist sharing (contract b56 3.3) through [SocialClient] (its address, user agent, token and
 * error handling): upload or update ([upload]), stop ([stop]), the user's list ([mine]) and the public read of a link
 * ([load], no account needed). The live server 0.6.2 does not have these routes: every one answers 404 there, which is
 * [ShareProblem.TOO_OLD]; for the public read a 404 is told apart from a code that does not exist with `GET /healthz`
 * (0.7.0 answers JSON naming `playlist_share` among its features when asked with `Accept: application/json`, which every
 * [SocialClient] call sends; 0.6.2 answers a plain "ok"). A 404 is never retried by itself: unknown codes cost the
 * server's code-guess budget. 0.7.0 leaves out songs it does not take (400 only when none is left) and refuses a title
 * its chat filter blocks with 400 `rejected` ([ShareProblem.REJECTED]).
 */
internal object PlaylistShareApi {
    private const val ROUTE = "/v1/playlists"
    private const val MINE = "/v1/users/me/playlists"
    private const val FEATURE = "playlist_share"
    private const val FEATURES_TTL_MS = 10 * 60_000L

    @Volatile private var features: Pair<Set<String>, Long>? = null

    /** The answer for every problem of a social call. */
    fun problemOf(e: SocialException): ShareProblem =
        if (e.code == "rejected") ShareProblem.REJECTED else when (e.problem) {
            SocialProblem.OFFLINE -> ShareProblem.OFFLINE
            SocialProblem.NOT_FOUND -> ShareProblem.NOT_FOUND
            SocialProblem.FULL, SocialProblem.TOO_MANY -> ShareProblem.LIMIT
            SocialProblem.RATE_LIMITED -> ShareProblem.RATE
            SocialProblem.NEED_ACCOUNT -> ShareProblem.NEED_ACCOUNT
            SocialProblem.UNAUTHORIZED -> ShareProblem.IDENTITY
            SocialProblem.UNKNOWN_COPY -> ShareProblem.UNKNOWN_COPY
            else -> ShareProblem.FAILED
        }

    /** The short message of [p] (a toast or the line under a menu row). */
    fun message(p: ShareProblem): Int =
        when (p) {
            ShareProblem.TOO_OLD -> R.string.share_pl_err_too_old
            ShareProblem.NOT_FOUND -> R.string.share_pl_gone_line
            ShareProblem.OFFLINE -> R.string.social_err_offline
            ShareProblem.LIMIT -> R.string.share_pl_err_limit
            ShareProblem.RATE -> R.string.share_pl_err_rate
            ShareProblem.NEED_ACCOUNT -> SocialErrors.message(SocialProblem.NEED_ACCOUNT)
            ShareProblem.IDENTITY -> SocialErrors.message(SocialProblem.UNAUTHORIZED)
            ShareProblem.UNKNOWN_COPY -> SocialErrors.message(SocialProblem.UNKNOWN_COPY)
            ShareProblem.EMPTY -> R.string.share_pl_none_shareable
            ShareProblem.REJECTED -> R.string.share_pl_err_rejected
            ShareProblem.FAILED -> R.string.share_pl_err_failed
        }

    private inline fun <T> mapped(tooOldOn404: Boolean, block: () -> T): T =
        try {
            block()
        } catch (e: SocialException) {
            val p = problemOf(e)
            throw ShareException(if (p == ShareProblem.NOT_FOUND && tooOldOn404) ShareProblem.TOO_OLD else p)
        }

    /** `POST /v1/playlists`: shares (or updates) the playlist of [key]. The same key again keeps the same code. */
    suspend fun upload(graph: AppGraph, snapshot: PlaylistShareJson.Snapshot): ShareUploaded =
        mapped(tooOldOn404 = true) {
            val answer = SocialClient.call(graph, "POST", ROUTE, snapshot.body)
            PlaylistShareJson.uploaded(answer.body) ?: throw ShareException(ShareProblem.FAILED)
        }

    /** `DELETE /v1/playlists/{code}`. A 404 counts as done (nothing is shared under that code any more). */
    suspend fun stop(graph: AppGraph, code: String) {
        try {
            SocialClient.call(graph, "DELETE", "$ROUTE/$code")
        } catch (e: SocialException) {
            if (e.problem != SocialProblem.NOT_FOUND) throw ShareException(problemOf(e))
        }
    }

    /** `GET /v1/users/me/playlists`: what the account shares right now. */
    suspend fun mine(graph: AppGraph): List<MyShared> =
        mapped(tooOldOn404 = true) {
            val answer = SocialClient.call(graph, "GET", MINE)
            PlaylistShareJson.mine(answer.body) ?: throw ShareException(ShareProblem.FAILED)
        }

    /** `GET /v1/playlists/{code}` without an account. 404: [ShareProblem.NOT_FOUND], or TOO_OLD on a server without it. */
    suspend fun load(graph: AppGraph, code: String): SharedPlaylist {
        if (BuildConfig.DEBUG) DebugAnswers.load(graph.app, code)?.let { return it }
        try {
            val answer = SocialClient.call(graph, "GET", "$ROUTE/$code", auth = false)
            return PlaylistShareJson.shared(answer.body) ?: throw ShareException(ShareProblem.FAILED)
        } catch (e: SocialException) {
            val p = problemOf(e)
            if (p != ShareProblem.NOT_FOUND) throw ShareException(p)
            throw ShareException(if (serverHas(graph, FEATURE) == false) ShareProblem.TOO_OLD else ShareProblem.NOT_FOUND)
        }
    }

    /** Whether the server names [feature] in `GET /healthz` (cached 10 minutes); null when it cannot be asked. */
    private suspend fun serverHas(graph: AppGraph, feature: String): Boolean? {
        val now = System.currentTimeMillis()
        features?.let { (set, at) -> if (now - at < FEATURES_TTL_MS) return feature in set }
        val set =
            try {
                PlaylistShareJson.features(SocialClient.call(graph, "GET", "/healthz", auth = false).body)
            } catch (e: SocialException) {
                return null
            }
        features = set to now
        return feature in set
    }

    /**
     * Debug builds only: fake answers for the screen's states without a server that has the feature. A file
     * `files/playlist-share-test/<CODE>.json` (put there with `adb shell run-as`) is the answer of that code; a file
     * `<CODE>.state` holding `gone`, `old`, `offline` or `failed` is that failure. Release and preview builds never look.
     */
    private object DebugAnswers {
        suspend fun load(context: Context, code: String): SharedPlaylist? =
            withContext(Dispatchers.IO) {
                val dir = File(context.filesDir, "playlist-share-test")
                when (File(dir, "$code.state").takeIf { it.isFile }?.readText()?.trim()) {
                    "gone" -> throw ShareException(ShareProblem.NOT_FOUND)
                    "old" -> throw ShareException(ShareProblem.TOO_OLD)
                    "offline" -> throw ShareException(ShareProblem.OFFLINE)
                    "failed" -> throw ShareException(ShareProblem.FAILED)
                }
                File(dir, "$code.json").takeIf { it.isFile }?.let { PlaylistShareJson.shared(it.readText()) }
            }
    }
}
