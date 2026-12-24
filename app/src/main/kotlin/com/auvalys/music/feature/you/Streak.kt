package com.auvalys.music.feature.you

import androidx.compose.runtime.Immutable
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

enum class StreakMode {
    /** Played today: the flame burns. */
    ACTIVE,

    /** Alive through yesterday, nothing today yet (grey flame). */
    WAITING,

    /** Yesterday missed, the day before played and a recovery is left this month (grey). */
    RECOVERABLE,

    /** No streak (grey). */
    NONE,
}

/** The listening streak (11.4); one value shared by the banners, the Stats card, the gallery and the share picture. */
@Immutable
data class StreakState(
    /** Days shown: the current streak, or (RECOVERABLE) the streak that can still be saved. */
    val count: Int,
    val mode: StreakMode,
    val longest: Int,
    /** Days with a play (recovered days included). */
    val totalDays: Int,
    val hasAnyDay: Boolean,
    val recoveriesLeft: Int,
    /** Listened today in ms (only filled in while RECOVERABLE). */
    val todayMs: Long,
    val recoveredToday: Boolean,
    /** Yesterday was missed with no recovery left, so the old streak ended. */
    val endedNoRecovery: Boolean,
) {
    val lit: Boolean get() = mode == StreakMode.ACTIVE
    val level: Int get() = Flames.levelOf(count)
    val nextLevel: Int? get() = (level + 1).takeIf { it < Flames.DAYS.size }
}

/** The flame levels: the day a level starts, its name and its colours. */
object Flames {
    val DAYS = intArrayOf(0, 1, 3, 7, 14, 30, 50, 100, 365, 1000)

    val NAMES =
        intArrayOf(
            R.string.you_flame_0, R.string.you_flame_1, R.string.you_flame_2, R.string.you_flame_3, R.string.you_flame_4,
            R.string.you_flame_5, R.string.you_flame_6, R.string.you_flame_7, R.string.you_flame_8, R.string.you_flame_9,
        )

    /** Outer, tip and core colour (ARGB) of each level. */
    val COLORS =
        arrayOf(
            FlameColors(0xFF5E5853, 0xFF8E8780, 0xFFB9B2AB),
            FlameColors(0xFFF09A3A, 0xFFFFD27A, 0xFFFFF3D1),
            FlameColors(0xFFEE6E25, 0xFFFFB347, 0xFFFFEBC2),
            FlameColors(0xFFE14B22, 0xFFFF8C3A, 0xFFFFE0B0),
            FlameColors(0xFFD02A24, 0xFFFF6A33, 0xFFFFD6A0),
            FlameColors(0xFFB3123F, 0xFFFF4D6D, 0xFFFFD0DA),
            FlameColors(0xFF2459E8, 0xFF6FB8FF, 0xFFE0F2FF),
            FlameColors(0xFF7A2EE6, 0xFFD08CFF, 0xFFF6E6FF),
            FlameColors(0xFFC48A0E, 0xFFFFD84D, 0xFFFFF8D6),
            FlameColors(0xFF0FA89B, 0xFF7FF5E6, 0xFFFFFFFF),
        )

    val GREY = COLORS[0]

    fun levelOf(days: Int): Int {
        var l = 0
        for (i in DAYS.indices) if (days >= DAYS[i]) l = i
        return l
    }
}

@Immutable
data class FlameColors(val outer: Long, val tip: Long, val core: Long)

/** A used recovery: on [usedOn] it filled the missed day [filled] (both local epoch days). */
internal data class Recovery(val usedOn: Long, val filled: Long) {
    fun encode() = "$usedOn:$filled"

    companion object {
        fun parse(raw: Set<String>): List<Recovery> =
            raw.mapNotNull { s ->
                val a = s.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
                val b = s.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
                Recovery(a, b)
            }
    }
}

/**
 * Keeps [state] up to date without any screen: re-checks every minute (so it turns over at midnight) and whenever
 * plays are added or removed, fills a missed day automatically after 10 minutes of listening, and gives a recovery
 * back when a real play later appears on a filled day (account history merge).
 */
object Streak {
    const val RECOVERY_MS = 10 * 60_000L
    const val MAX_PER_MONTH = 5
    private const val KEEP_DAYS = 400

    private val _state = MutableStateFlow<StreakState?>(null)
    val state: StateFlow<StreakState?> = _state

    private val lock = Mutex()
    @Volatile private var started = false
    private var cachedDays: Set<Long> = emptySet()
    private var cachedCount = -1
    private var cachedOffset = Long.MIN_VALUE

    fun start(graph: AppGraph) {
        if (started) return
        started = true
        graph.scope.launch(Dispatchers.IO) {
            val minutes = flow {
                while (true) {
                    emit(System.currentTimeMillis() / 60_000)
                    delay(60_000)
                }
            }
            combine(graph.db.ytYou().playCount(), graph.prefs.flow(YouPrefs.StreakRecoveries), minutes) { n, rec, _ -> n to rec }
                .conflate()
                .collect { (n, rec) ->
                    runCatching { refresh(graph, n, rec) }.onFailure { android.util.Log.w("Auvalys", "streak check failed", it) }
                }
        }
    }

    private suspend fun refresh(graph: AppGraph, playCount: Int, raw: Set<String>) =
        lock.withLock {
            val dao = graph.db.ytYou()
            val now = System.currentTimeMillis()
            val offset = Days.offset(now)
            val today = Days.dayOf(now, offset)
            if (playCount != cachedCount || offset != cachedOffset) {
                cachedDays = dao.playDaysNow(offset).toHashSet()
                cachedCount = playCount
                cachedOffset = offset
            }
            val real = cachedDays
            val old = Recovery.parse(raw)
            // forget very old ones and give back recoveries whose day now has a real play
            val kept = old.filter { it.usedOn >= today - KEEP_DAYS && it.filled !in real }.distinctBy { it.filled }.toMutableList()
            var st = compute(real, kept, today, 0L)
            if (st.mode == StreakMode.RECOVERABLE) {
                val todayMs = dao.playedMsSince(Days.startOf(today))
                if (todayMs >= RECOVERY_MS) {
                    kept += Recovery(today, today - 1)
                    st = compute(real, kept, today, todayMs)
                } else {
                    st = st.copy(todayMs = todayMs)
                }
            }
            val encoded = kept.map { it.encode() }.toSet()
            if (encoded != raw) graph.prefs.set(YouPrefs.StreakRecoveries, encoded)
            _state.value = st
        }

    /** The streak from the days with real plays, the used recoveries and today (all local epoch days). */
    internal fun compute(real: Set<Long>, recoveries: List<Recovery>, today: Long, todayMs: Long): StreakState {
        val filled = recoveries.mapTo(HashSet()) { it.filled }
        val played: Set<Long> = if (filled.isEmpty()) real else real + filled
        fun runEndingAt(day: Long): Int {
            var n = 0
            var d = day
            while (d in played) {
                n++
                d--
            }
            return n
        }
        val month = LocalDate.ofEpochDay(today).let { it.year * 12 + it.monthValue }
        val usedThisMonth = recoveries.count { LocalDate.ofEpochDay(it.usedOn).let { d -> d.year * 12 + d.monthValue } == month }
        val left = (MAX_PER_MONTH - usedThisMonth).coerceAtLeast(0)
        val yesterday = today - 1
        val missedYesterday = yesterday !in played && (today - 2) in played
        var ended = false
        val (mode, count) =
            when {
                missedYesterday && left > 0 -> StreakMode.RECOVERABLE to runEndingAt(today - 2)
                today in played -> StreakMode.ACTIVE to runEndingAt(today)
                yesterday in played -> StreakMode.WAITING to runEndingAt(yesterday)
                else -> {
                    ended = missedYesterday
                    StreakMode.NONE to 0
                }
            }
        var longest = 0
        var run = 0
        var prev = Long.MIN_VALUE
        for (d in played.sorted()) {
            run = if (d == prev + 1) run + 1 else 1
            if (run > longest) longest = run
            prev = d
        }
        return StreakState(
            count = count,
            mode = mode,
            longest = longest,
            totalDays = played.size,
            hasAnyDay = played.isNotEmpty(),
            recoveriesLeft = left,
            todayMs = todayMs,
            recoveredToday = recoveries.any { it.usedOn == today },
            endedNoRecovery = ended,
        )
    }

    /** Forgets every recovery ("Clear listen history"). */
    suspend fun clear(graph: AppGraph) {
        graph.prefs.set(YouPrefs.StreakRecoveries, emptySet())
    }
}
