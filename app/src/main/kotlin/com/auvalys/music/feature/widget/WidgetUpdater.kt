package com.auvalys.music.feature.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.SizeF
import com.auvalys.music.graph
import kotlinx.coroutines.runBlocking

/**
 * Redraws the widgets on one background thread. Requests that arrive while a redraw is pending are merged into it, so
 * a burst of events costs one redraw. Nothing runs on a timer: redraws only follow events (FEATURES.md 24.3).
 */
object WidgetUpdater {
    private val thread = HandlerThread("auvalys-widgets").apply { start() }
    private val handler = Handler(thread.looper)

    private val lock = Any()
    private var fullPending = false
    private var progressPending = false
    private var streakPending = false
    private var onlyIds: MutableSet<Int>? = null

    /** True while at least one widget shows a progress bar (the 1 s ticker stops otherwise). */
    @Volatile var hasProgressWidgets = true
        private set

    /** Widget ids whose last full draw showed the progress bar. */
    private val progressIds = HashSet<Int>()

    val providers: List<Class<out PlayerWidgetProvider>> =
        listOf(
            Widget4x2Provider::class.java,
            Widget2x2Provider::class.java,
            Widget4x1Provider::class.java,
            Widget2x4Provider::class.java,
            Widget1x1Provider::class.java,
        )

    fun allIds(context: Context): IntArray {
        val m = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return IntArray(0)
        return providers.flatMap { cls -> runCatching { m.getAppWidgetIds(ComponentName(context, cls)).toList() }.getOrDefault(emptyList()) }.toIntArray()
    }

    fun requestFull(context: Context, refreshStreak: Boolean = false) {
        val app = context.applicationContext
        synchronized(lock) {
            if (refreshStreak) streakPending = true
            onlyIds = null
            if (fullPending) return
            fullPending = true
        }
        handler.post { runFull(app) }
    }

    /** Redraws only [ids] (a new or resized widget), unless a full redraw is already pending. */
    fun requestIds(context: Context, ids: IntArray) {
        val app = context.applicationContext
        synchronized(lock) {
            if (fullPending) {
                onlyIds?.addAll(ids.toList())
                return
            }
            fullPending = true
            onlyIds = ids.toHashSet()
        }
        handler.post { runFull(app) }
    }

    fun requestProgress(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (progressPending || fullPending) return
            progressPending = true
        }
        handler.post { runProgress(app) }
    }

    private fun runFull(context: Context) {
        val ids: Set<Int>?
        val streakForce: Boolean
        synchronized(lock) {
            fullPending = false
            ids = onlyIds
            onlyIds = null
            streakForce = streakPending
            streakPending = false
        }
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
        val all = allIds(context)
        val targets = if (ids == null) all.toList() else all.filter { it in ids }
        if (targets.isEmpty()) {
            if (ids == null) hasProgressWidgets = false
            return
        }
        val now = WidgetHub.now ?: WidgetHub.restore(context)
        val streak = runCatching { runBlocking { StreakReader.read(context.graph.db, streakForce) } }.getOrNull()
        val cover = runCatching { WidgetRenderer.loadCover(context, now?.artworkUrl) }.getOrNull()
        val content = WidgetContent(now, streak, cover)
        for (id in targets) {
            val views =
                try {
                    val options = WidgetSettingsStore.load(context, id)
                    val (w, h) = sizeOf(context, manager.getAppWidgetOptions(id))
                    val rv = WidgetRenderer.build(context, id, options, w, h, content)
                    synchronized(progressIds) { if (options.showProgress && now != null) progressIds += id else progressIds -= id }
                    rv
                } catch (t: Throwable) {
                    // out of memory or a launcher problem: a plain dark widget instead of the grey "cannot load" tile
                    Log.w("AuvalysWidget", "widget $id drawing failed", t)
                    runCatching { WidgetRenderer.fallback(context, now) }.getOrNull()
                }
            if (views != null) runCatching { manager.updateAppWidget(id, views) }.onFailure { Log.w("AuvalysWidget", "update $id failed", it) }
        }
        hasProgressWidgets = synchronized(progressIds) { progressIds.retainAll(all.toSet()); progressIds.isNotEmpty() }
        if (hasProgressWidgets) WidgetHub.wakeTicker()
    }

    private fun runProgress(context: Context) {
        synchronized(lock) { progressPending = false }
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
        val ids = synchronized(progressIds) { progressIds.toIntArray() }
        if (ids.isEmpty()) return
        val rv = WidgetRenderer.progressOnly(context, WidgetHub.now) ?: return
        runCatching { manager.partiallyUpdateAppWidget(ids, rv) }
    }

    /**
     * The widget's size in dp as the launcher reports it: portrait = (min width, max height), landscape = (max width,
     * min height). On Android 12+ the exact size list is preferred when present.
     */
    fun sizeOf(context: Context, options: Bundle?): Pair<Float, Float> {
        if (options == null) return WidgetRenderer.safeSize(250f, 110f)
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            val sizes = runCatching { options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES) }.getOrNull()
            if (!sizes.isNullOrEmpty()) {
                val pick = if (landscape) sizes.maxByOrNull { it.width } else sizes.maxByOrNull { it.height }
                if (pick != null) return WidgetRenderer.safeSize(pick.width, pick.height)
            }
        }
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).toFloat()
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0).toFloat()
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0).toFloat()
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).toFloat()
        if (minW <= 0f && maxW <= 0f) return WidgetRenderer.safeSize(250f, 110f)
        return if (landscape) WidgetRenderer.safeSize(maxW.takeIf { it > 0 } ?: minW, minH.takeIf { it > 0 } ?: maxH)
        else WidgetRenderer.safeSize(minW.takeIf { it > 0 } ?: maxW, maxH.takeIf { it > 0 } ?: minH)
    }
}
