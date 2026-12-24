package com.auvalys.music.feature.account

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.PlayEventEntity
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.you.YouPrefs
import com.auvalys.music.ui.screens.common.YtStore
import com.auvalys.music.ui.screens.common.isPhoneSong
import com.auvalys.engine.model.Track
import com.auvalys.engine.net.YtLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** Plays written by the player and by the history merge pass through here, so merged plays are never reported. */
private object PlayLog {
    val lock = Mutex()
    @Volatile var reportedUpTo = -1L
}

/**
 * Reports each new listen to YouTube (11.2) so it lands in the account's history: signed in, "Pause listen history"
 * off, never phone songs, never plays the history merge added.
 */
internal object PlayReports {
    fun start(graph: AppGraph) {
        val dao = graph.db.ytAccount()
        graph.scope.launch(Dispatchers.IO) {
            PlayLog.lock.withLock { PlayLog.reportedUpTo = runCatching { dao.maxPlayId() }.getOrNull() ?: 0L }
            dao.observeMaxPlayId().filterNotNull().collect { max ->
                if (max <= PlayLog.reportedUpTo) return@collect
                val rows = PlayLog.lock.withLock {
                    val list = runCatching { dao.playsAfter(PlayLog.reportedUpTo, 50) }.getOrDefault(emptyList())
                    PlayLog.reportedUpTo = maxOf(PlayLog.reportedUpTo, list.maxOfOrNull { it.id } ?: max)
                    list
                }
                if (!graph.youtube.signedIn || graph.prefs.now(YouPrefs.PauseListenHistory)) return@collect
                for (r in rows) {
                    if (isPhoneSong(r.songId)) continue
                    runCatching { graph.youtube.reportPlayback(r.songId) }.onFailure { android.util.Log.w(TAG, "play report failed", it) }
                }
            }
        }
    }
}

/** History-merge bookkeeping (not user settings). */
internal object MergePrefs {
    val LastSuccess = Pref.long("account_merge_last_success", 0L)
    val LastAttempt = Pref.long("account_merge_last_attempt", 0L)
    val LastAdded = Pref.int("account_merge_last_added", 0)
    val Fingerprint = Pref.string("account_merge_fingerprint", "")
    val CoveredDay = Pref.long("account_merge_covered_day", -1L)
}

/** Merge history from the account (12.5). */
internal object HistoryMerge {
    sealed interface Status {
        data object Idle : Status

        data object Running : Status

        data object Paused : Status

        data object Failed : Status

        data class Done(val added: Int) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    private val running = Mutex()
    private var scheduled: Job? = null

    /** Runs the automatic merge about 6 s after the app comes to the front (without stacking). */
    fun watchForeground(graph: AppGraph) {
        val app = graph.app as? Application ?: return
        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                private var started = 0

                override fun onActivityStarted(activity: Activity) {
                    if (started++ == 0 && scheduled?.isActive != true) {
                        scheduled =
                            graph.scope.launch {
                                delay(6_000)
                                run(graph, manual = false)
                            }
                    }
                }

                override fun onActivityStopped(activity: Activity) {
                    started = (started - 1).coerceAtLeast(0)
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

                override fun onActivityResumed(activity: Activity) {}

                override fun onActivityPaused(activity: Activity) {}

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
    }

    fun reset(graph: AppGraph) {
        val p = graph.prefs
        p.put(MergePrefs.LastSuccess, 0L)
        p.put(MergePrefs.LastAttempt, 0L)
        p.put(MergePrefs.LastAdded, 0)
        p.put(MergePrefs.Fingerprint, "")
        p.put(MergePrefs.CoveredDay, -1L)
        _status.value = Status.Idle
    }

    /** Returns the number of plays added, or null when it did not run. */
    suspend fun run(graph: AppGraph, manual: Boolean): Int? {
        val prefs = graph.prefs
        if (!running.tryLock()) return null
        try {
            // wait up to 10 s for the session
            withTimeoutOrNull(10_000) { YtSession.state.filterNotNull().first() }
            val session = YtSession.current ?: return null
            if (!session.signedIn) return null
            if (prefs.now(YouPrefs.PauseListenHistory)) {
                _status.value = Status.Paused
                return null
            }
            val now = System.currentTimeMillis()
            val first = prefs.now(MergePrefs.Fingerprint) != session.fingerprint
            if (!manual) {
                if (!prefs.now(AccountPrefs.MergeHistory) || !Connectivity.online.value) return null
                val sinceAttempt = now - prefs.now(MergePrefs.LastAttempt)
                if (sinceAttempt < 15 * 60_000L) return null
                if (!first && now - prefs.now(MergePrefs.LastSuccess) < 6 * 3_600_000L) return null
            }
            prefs.set(MergePrefs.LastAttempt, now)
            _status.value = Status.Running
            val added = withContext(Dispatchers.IO) { merge(graph, full = manual || first || !graph.db.ytAccount().hasPlays()) }
            prefs.set(MergePrefs.LastSuccess, System.currentTimeMillis())
            prefs.set(MergePrefs.LastAdded, added)
            prefs.set(MergePrefs.Fingerprint, session.fingerprint)
            prefs.set(MergePrefs.CoveredDay, LocalDate.now().toEpochDay())
            _status.value = Status.Done(added)
            return added
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "history merge failed", e)
            _status.value = Status.Failed
            return null
        } finally {
            running.unlock()
        }
    }

    private suspend fun merge(graph: AppGraph, full: Boolean): Int {
        val prefs = graph.prefs
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val cleared = prefs.now(YouPrefs.ClearedUpToDay)
        val covered = prefs.now(MergePrefs.CoveredDay)
        val floor = if (full || covered < 0) Long.MIN_VALUE else maxOf(covered - 3, cleared + 1)

        // read the account's history (English titles), page by page within the limits
        val days = LinkedHashMap<Long, MutableList<Track>>()
        val started = System.currentTimeMillis()
        var page = graph.youtube.history(EN)
        var pages = 1
        var entries = 0
        var lastDay = Long.MAX_VALUE
        var stop = false
        while (true) {
            for (section in page.sections) {
                val day = dayOf(section.title, today) ?: continue
                if (day > lastDay) continue // out of order
                lastDay = day
                if (day < floor) {
                    stop = true
                    break
                }
                days.getOrPut(day) { ArrayList() } += section.tracks
                entries += section.tracks.size
            }
            val token = page.continuation
            if (stop || token == null || pages >= 40 || entries >= 2000 || System.currentTimeMillis() - started > 60_000) break
            delay(400)
            page = graph.youtube.historyMore(token, EN)
            pages++
        }

        val dao = graph.db.ytAccount()
        var added = 0
        for ((day, tracks) in days) {
            if (day <= cleared) continue
            val date = LocalDate.ofEpochDay(day)
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val local = dao.playsBetween(start - 12 * 3_600_000L, end + 12 * 3_600_000L).groupingBy { it.songId }.eachCount()
            val removed = dao.removalsBetween(day, day).groupingBy { it.songId }.eachCount()
            val perSong = tracks.filter { !isPhoneSong(it.videoId) }.groupBy { it.videoId }
            if (perSong.isEmpty()) continue
            YtStore.saveTracks(graph, perSong.values.map { it.first() })
            val spanEnd = if (date == LocalDate.now(zone)) System.currentTimeMillis() else end
            for ((id, list) in perSong) {
                val add = list.size - (local[id] ?: 0) - (removed[id] ?: 0)
                if (add <= 0) continue
                val length = list.first().durationSec?.let { minOf(it, 360) } ?: 180
                val ms = length * 1000L
                val step = (spanEnd - start) / (add + 1)
                val rows = (1..add).map { k -> PlayEventEntity(songId = id, startedAt = start + step * k, playedMs = ms) }
                PlayLog.lock.withLock {
                    val ids = dao.insertPlays(rows)
                    PlayLog.reportedUpTo = maxOf(PlayLog.reportedUpTo, ids.maxOrNull() ?: PlayLog.reportedUpTo)
                }
                dao.addMergedPlays(id, ms * add, add, rows.last().startedAt)
                added += add
            }
        }
        return added
    }

    private val EN = YtLocale("en", "US")

    private val WEEKDAYS =
        mapOf(
            "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY,
            "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
            "senin" to DayOfWeek.MONDAY, "selasa" to DayOfWeek.TUESDAY, "rabu" to DayOfWeek.WEDNESDAY, "kamis" to DayOfWeek.THURSDAY,
            "jumat" to DayOfWeek.FRIDAY, "sabtu" to DayOfWeek.SATURDAY, "minggu" to DayOfWeek.SUNDAY,
        )

    private val MONTHS =
        listOf(
            listOf("jan", "january", "januari"), listOf("feb", "february", "februari"), listOf("mar", "march", "maret"),
            listOf("apr", "april"), listOf("may", "mei"), listOf("jun", "june", "juni"), listOf("jul", "july", "juli"),
            listOf("aug", "august", "agu", "agustus", "agt"), listOf("sep", "sept", "september"), listOf("oct", "october", "okt", "oktober"),
            listOf("nov", "november"), listOf("dec", "december", "des", "desember"),
        )

    private fun monthOf(word: String): Int? = MONTHS.indexOfFirst { word.trimEnd('.') in it }.takeIf { it >= 0 }?.plus(1)

    /** A history section title as a local epoch day, or null when it is not a single day ("Last week", a month). */
    fun dayOf(title: String, today: LocalDate): Long? {
        val t = title.trim().lowercase().replace(",", " ").replace(Regex("\\s+"), " ")
        when (t) {
            "today", "hari ini" -> return today.toEpochDay()
            "yesterday", "kemarin" -> return today.minusDays(1).toEpochDay()
        }
        WEEKDAYS[t]?.let { dow ->
            for (back in 1..7L) {
                val d = today.minusDays(back)
                if (d.dayOfWeek == dow) return d.toEpochDay()
            }
        }
        val parts = t.split(' ')
        val dayNum: Int?
        val month: Int?
        val year: Int?
        if (parts.size >= 2 && parts[0].toIntOrNull() != null) {
            dayNum = parts[0].toInt()
            month = monthOf(parts[1])
            year = parts.getOrNull(2)?.toIntOrNull()
        } else if (parts.size >= 2 && parts[1].toIntOrNull() != null) {
            month = monthOf(parts[0])
            dayNum = parts[1].toInt()
            year = parts.getOrNull(2)?.toIntOrNull()
        } else {
            return null
        }
        if (month == null || dayNum !in 1..31) return null
        val y = year ?: today.year
        val date = runCatching { LocalDate.of(y, month, dayNum!!) }.getOrNull() ?: return null
        return (if (year == null && date.isAfter(today)) date.minusYears(1) else date).toEpochDay()
    }
}
