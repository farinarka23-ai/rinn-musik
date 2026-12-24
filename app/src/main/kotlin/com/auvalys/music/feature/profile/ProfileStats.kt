package com.auvalys.music.feature.profile

import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.feature.account.auvalys.AccountStore
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.you.Ranker
import com.auvalys.music.feature.you.Streak
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends the profile's stats (DENGAR-BERSAMA-2.md 3.1) while signed in to Akun Auvalys: made from the app's own data
 * (the Kamu tab's streak and its rankings of the last 30 days), at most every 6 hours, at once when "Tampilkan
 * statistik di profil" changes; unchanged stats are not sent again. Off: only the flag goes. Runs on a background
 * thread; an older server (404) is asked again after a day.
 */
internal object ProfileStats {
    private const val TAG = "AuvalysProfile"
    private const val EVERY_MS = 6 * 60 * 60_000L
    private const val CHECK_MS = 30 * 60_000L
    private const val DAY_MS = 24 * 60 * 60_000L
    private const val WEEK_MS = 7 * DAY_MS
    private const val MONTH_MS = 30 * DAY_MS

    private val lock = Mutex()

    /** No upload before this time (an older server, a 429, the account missing on the server). */
    @Volatile private var quietUntil = 0L

    @Volatile private var started = false

    fun start(graph: AppGraph) {
        if (started) return
        started = true
        graph.scope.launch(Dispatchers.IO) {
            delay(20_000)
            while (true) {
                check(graph, force = false)
                delay(CHECK_MS)
            }
        }
        // a sign-in (another account, or the first one): its stats go soon
        graph.scope.launch(Dispatchers.IO) {
            // read first, so the stored account itself does not count as a new sign-in
            AccountStore.load(graph.app)
            AccountStore.state.map { it?.userId }.distinctUntilChanged().drop(1).filterNotNull().collect {
                delay(5_000)
                quietUntil = 0L
                check(graph, force = false)
            }
        }
        graph.scope.launch(Dispatchers.IO) {
            graph.prefs.flow(ProfilePrefs.ShareStats).drop(1).collect { check(graph, force = true) }
        }
    }

    /** Sends now when due ([force]: even before the 6 hours, still not when nothing changed). */
    fun poke(graph: AppGraph) {
        graph.scope.launch(Dispatchers.IO) { check(graph, force = true) }
    }

    private suspend fun check(graph: AppGraph, force: Boolean) {
        try {
            lock.withLock { run(graph, force) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "stats not sent: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun run(graph: AppGraph, force: Boolean) {
        val account = AccountStore.load(graph.app) ?: return
        if (!AccountStore.signedIn()) return
        val now = System.currentTimeMillis()
        if (now < quietUntil) return
        val share = graph.prefs.now(ProfilePrefs.ShareStats)
        val flagChanged = account.statsShared != share
        if (!force && !flagChanged && now - account.statsSentAt in 0 until EVERY_MS) return
        val stats = if (share) gather(graph, now) else ProfileStatsBuilder.HIDDEN
        val hash = ProfileStatsBuilder.hash(stats, share)
        if (!flagChanged && hash == account.statsHash) {
            AccountStore.update(graph.app) { it.copy(statsSentAt = now) }
            return
        }
        try {
            ProfileApi.putStats(graph, ProfileStatsBuilder.body(stats, share, now))
            AccountStore.update(graph.app) { if (it.userId == account.userId) it.copy(statsSentAt = now, statsHash = hash, statsShared = share) else it }
        } catch (e: SocialException) {
            quietUntil =
                when (e.problem) {
                    SocialProblem.NOT_FOUND, SocialProblem.NEED_ACCOUNT -> now + DAY_MS
                    SocialProblem.RATE_LIMITED -> now + ((e.retryAfterSec ?: 3600L).coerceIn(60L, 86_400L) * 1000L)
                    else -> now + CHECK_MS / 2
                }
        }
    }

    /** The summary from the database (the Kamu tab's code), off the main thread. */
    private suspend fun gather(graph: AppGraph, now: Long): ProfileStatsData =
        withContext(Dispatchers.IO) {
            val dao = graph.db.ytYou()
            val streak = withTimeoutOrNull(10_000) { Streak.state.filterNotNull().first() }
            val ranks = Ranker.load(graph, now - MONTH_MS, Long.MAX_VALUE, hideVideo = false, youtubeArtistsOnly = false)
            val songs =
                ranks.songs.map { r ->
                    ProfileStatsBuilder.SongPlay(
                        id = r.song.id,
                        title = r.song.title,
                        artists = Ranker.artistKeysOf(r.song).map { it.first to it.third },
                        thumb = r.song.thumbnailUrl,
                        durSec = r.song.durationSec,
                        ms = r.ms,
                    )
                }
            ProfileStatsBuilder.summary(
                ProfileStatsBuilder.Input(
                    streak = streak?.count ?: 0,
                    best = streak?.longest ?: 0,
                    msWeek = dao.playedMsSince(now - WEEK_MS),
                    msMonth = dao.playedMsSince(now - MONTH_MS),
                    msTotal = dao.playedMsSince(0L),
                    plays = dao.playCount().first().toLong(),
                    songs = songs,
                    artists = ranks.artists.map { ProfileStatsBuilder.ArtistInfo(it.key, it.name, it.thumbnailUrl) },
                ),
            )
        }
}
