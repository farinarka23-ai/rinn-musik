package com.auvalys.music.feature.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.auvalys.music.core.db.AuvalysDatabase
import com.auvalys.music.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** What the widgets show about the current song. Immutable; replaced as a whole. */
data class NowPlaying(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val liked: Boolean,
)

/**
 * The bridge between the player (in the playback service, same process as the app) and the widgets. Player callbacks
 * arrive on the main thread; everything heavy is handed to [WidgetUpdater]'s own thread.
 */
object WidgetHub {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The live player while the playback service runs; read and used on the main thread only. */
    @Volatile var player: Player? = null
        private set

    @Volatile var now: NowPlaying? = null
        private set

    private var app: Context? = null
    private var likeJob: Job? = null
    private var screenOn = true
    private var screenReceiver: BroadcastReceiver? = null

    /** The last song survives a restart of the phone, so a reboot redraw shows it (paused). */
    fun restore(context: Context): NowPlaying? {
        now?.let { return it }
        val p = context.applicationContext.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE)
        val id = p.getString("id", null) ?: return null
        val restored =
            NowPlaying(
                id = id,
                title = p.getString("title", null).orEmpty(),
                artist = p.getString("artist", null).orEmpty(),
                artworkUrl = p.getString("art", null),
                playing = false,
                positionMs = p.getLong("pos", 0L),
                durationMs = p.getLong("dur", 0L),
                liked = p.getBoolean("liked", false),
            )
        now = restored
        return restored
    }

    private fun persist(context: Context, n: NowPlaying?) {
        val e = context.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE).edit()
        if (n == null) {
            e.clear()
        } else {
            e.putString("id", n.id).putString("title", n.title).putString("artist", n.artist).putString("art", n.artworkUrl)
                .putLong("pos", n.positionMs).putLong("dur", n.durationMs).putBoolean("liked", n.liked)
        }
        e.apply()
    }

    fun attach(context: Context, p: Player) {
        val ctx = context.applicationContext
        app = ctx
        player = p
        p.addListener(listener)
        screenOn = runCatching { (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive }.getOrDefault(true)
        val r =
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    screenOn = intent.action == Intent.ACTION_SCREEN_ON
                    if (screenOn) {
                        sample()
                        WidgetUpdater.requestProgress(ctx)
                    }
                    scheduleTick()
                }
            }
        runCatching {
            ContextCompat.registerReceiver(
                ctx,
                r,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            screenReceiver = r
        }
        sample()
        watchLike(ctx)
        WidgetUpdater.requestFull(ctx)
        scheduleTick()
    }

    fun detach() {
        val ctx = app
        player?.removeListener(listener)
        player = null
        main.removeCallbacks(tick)
        main.removeCallbacks(songChanged)
        screenReceiver?.let { r -> ctx?.let { runCatching { it.unregisterReceiver(r) } } }
        screenReceiver = null
        likeJob?.cancel()
        now = now?.copy(playing = false)
        if (ctx != null) {
            persist(ctx, now)
            WidgetUpdater.requestFull(ctx)
        }
    }

    /** Reads the player into [now]. Main thread. */
    private fun sample() {
        val p = player ?: return
        val item: MediaItem? = runCatching { p.currentMediaItem }.getOrNull()
        if (item == null) {
            now = null
            app?.let { persist(it, null) }
            return
        }
        val m = item.mediaMetadata
        val old = now
        val durationFromItem = (m.extras?.getInt("duration_sec") ?: 0) * 1000L
        now =
            NowPlaying(
                id = item.mediaId,
                title = m.title?.toString().orEmpty(),
                artist = m.artist?.toString().orEmpty(),
                artworkUrl = m.artworkUri?.toString(),
                playing = p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING),
                positionMs = p.currentPosition.coerceAtLeast(0L),
                durationMs = p.duration.takeIf { it > 0 } ?: durationFromItem,
                liked = if (old?.id == item.mediaId) old.liked else false,
            )
    }

    private val songChanged =
        Runnable {
            val ctx = app ?: return@Runnable
            sample()
            persist(ctx, now)
            watchLike(ctx)
            WidgetUpdater.requestFull(ctx, refreshStreak = true)
        }

    private val listener =
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // a run of skips redraws once, a second after the last one
                main.removeCallbacks(songChanged)
                main.postDelayed(songChanged, 1000L)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val ctx = app ?: return
                sample()
                persist(ctx, now)
                WidgetUpdater.requestFull(ctx)
                scheduleTick()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                    val ctx = app ?: return
                    sample()
                    WidgetUpdater.requestFull(ctx)
                    scheduleTick()
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    sample()
                    app?.let { WidgetUpdater.requestProgress(it) }
                }
            }
        }

    /** The progress bar and elapsed time move every second, but only while playing with the screen on. */
    private val tick: Runnable =
        object : Runnable {
            override fun run() {
                val ctx = app ?: return
                val p = player ?: return
                if (!p.isPlaying || !screenOn || !WidgetUpdater.hasProgressWidgets) return
                sample()
                WidgetUpdater.requestProgress(ctx)
                main.postDelayed(this, 1000L)
            }
        }

    private fun scheduleTick() {
        main.removeCallbacks(tick)
        val p = player ?: return
        if (p.isPlaying && screenOn) main.postDelayed(tick, 1000L)
    }

    /** Keeps the heart in step with likes made anywhere in the app. */
    private fun watchLike(ctx: Context) {
        val id = now?.id ?: return
        likeJob?.cancel()
        likeJob =
            scope.launch {
                runCatching {
                    ctx.graph.db.songs().observe(id).map { it?.likedAt != null }.distinctUntilChanged().collect { liked ->
                        val n = now
                        if (n != null && n.id == id && n.liked != liked) {
                            now = n.copy(liked = liked)
                            persist(ctx, now)
                            WidgetUpdater.requestFull(ctx)
                        }
                    }
                }
            }
    }

    /** Applies a like made from the widget at once (the database write follows). */
    fun setLikedLocally(id: String, liked: Boolean) {
        val n = now ?: return
        if (n.id == id) now = n.copy(liked = liked)
    }

    /** Called when the widgets come back after the progress bar was off. */
    fun wakeTicker() = main.post { scheduleTick() }

    private const val STATE_FILE = "widget_state"
}

/** A listening streak as the widget shows it. */
data class StreakInfo(val days: Int, val lit: Boolean) {
    val tierColor: Int get() = StreakTiers.colorFor(days)
}

/**
 * The streak as the app shows it (the You feature's [com.auvalys.music.feature.you.Streak], recoveries included) when it
 * is known in this process; otherwise from the play history: consecutive local days with at least one stored play,
 * ending today (lit) or yesterday (waiting, grey).
 */
object StreakReader {
    @Volatile private var cached: StreakInfo? = null
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedDay: LocalDate? = null

    suspend fun read(db: AuvalysDatabase, force: Boolean): StreakInfo {
        com.auvalys.music.feature.you.Streak.state.value?.let { s ->
            return StreakInfo(s.count, s.lit)
        }
        val today = LocalDate.now()
        val c = cached
        if (!force && c != null && cachedDay == today && System.currentTimeMillis() - cachedAt < 60_000L) return c
        val result = runCatching { compute(db, today) }.getOrDefault(c ?: StreakInfo(0, false))
        cached = result
        cachedAt = System.currentTimeMillis()
        cachedDay = today
        return result
    }

    private suspend fun compute(db: AuvalysDatabase, today: LocalDate): StreakInfo {
        val zone = ZoneId.systemDefault()
        val days = HashSet<LocalDate>()
        var windowEnd = today.plusDays(1)
        var windowStart = windowEnd.minusDays(WINDOW)

        suspend fun load() {
            val from = windowStart.atStartOfDay(zone).toInstant().toEpochMilli()
            val to = windowEnd.atStartOfDay(zone).toInstant().toEpochMilli()
            for (e in db.history().between(from, to)) {
                days += java.time.Instant.ofEpochMilli(e.startedAt).atZone(zone).toLocalDate()
            }
        }
        load()
        val lit = today in days
        var day = if (lit) today else today.minusDays(1)
        if (day !in days) return StreakInfo(0, false)
        var count = 0
        while (true) {
            if (day.isBefore(windowStart)) {
                windowEnd = windowStart
                windowStart = windowEnd.minusDays(WINDOW)
                load()
            }
            if (day !in days) break
            count++
            day = day.minusDays(1)
            if (count > 20_000) break
        }
        return StreakInfo(count, lit)
    }

    private const val WINDOW = 45L
}

/** Flame colours of the streak levels (FEATURES.md 11.4), Auvalys's own palette. */
object StreakTiers {
    private val levels = intArrayOf(0, 1, 3, 7, 14, 30, 50, 100, 365, 1000)
    private val colors =
        intArrayOf(
            0xFF8B9099.toInt(), // out
            0xFFFFC46B.toInt(), // spark
            0xFFFFA23A.toInt(), // flame
            0xFFFF7A1F.toInt(), // glowing
            0xFFFF5428.toInt(), // roaring
            0xFFF0373C.toInt(), // inferno
            0xFF4AA8FF.toInt(), // blue flame
            0xFFB58CFF.toInt(), // plasma
            0xFFFFD45E.toInt(), // legend
            0xFFE9F6FF.toInt(), // eternal
        )
    const val MUTED = 0xFF8B9099.toInt()

    fun colorFor(days: Int): Int {
        var i = 0
        for (k in levels.indices) if (days >= levels[k]) i = k
        return colors[i]
    }
}
