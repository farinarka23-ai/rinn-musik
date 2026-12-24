package com.auvalys.music.feature.island

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.lockscreen.LockScreenActivity
import com.auvalys.music.feature.lockscreen.OverlayPermission
import com.auvalys.music.feature.lyrics.LyricsRepository
import com.auvalys.music.feature.lyrics.LyricsState
import com.auvalys.music.feature.lyrics.PlayerHub
import com.auvalys.music.feature.lyrics.SongLyrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/** One overlay window of the island; all drawing and touches go to the controller. */
@SuppressLint("ViewConstructor")
internal class IslandView(context: Context, val isCard: Boolean) : View(context) {
    override fun onDraw(canvas: Canvas) {
        IslandController.drawInto(this, canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = IslandController.onTouch(this, event)
}

/**
 * The Dynamic Island (18): an app overlay ("display over other apps", never an accessibility service). It uses two
 * windows that never change size: a pill-sized one and a card-sized one. Opening adds the card window drawing the pill
 * at the same place; only after that window's frame has really been drawn is the pill hidden and the morph started.
 * Closing is the same in reverse. Touchable windows are exactly as big as what they show; position and size are always
 * updated together. Everything runs on the main thread and every failure is caught.
 */
@SuppressLint("StaticFieldLeak")
object IslandController {
    private const val TAG = "AuvalysIsland"
    private lateinit var app: Context
    private lateinit var graph: AppGraph
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wm: WindowManager? = null
    private var started = false

    private var config = IslandConfig()
    private var geo: IslandGeometry? = null
    private val frame = IslandFrame()
    private var renderer: IslandRenderer? = null

    private var pill: IslandView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var card: IslandView? = null
    private var cardParams: WindowManager.LayoutParams? = null

    /** Pill window shows nothing while the card window has taken over. */
    private var pillHidden = false
    private var hiding = false
    private var cardWanted = false
    private var pendingLayout = false

    private val appear = Spring.appear()
    private val hide = Tween(320, easeIn = true)
    private val morph = Spring.morph()
    private val page = Spring.page()
    private val press = Spring.press()
    private var sheenStart = 0L

    private var player: Player? = null
    private var foreground = 0
    private var dismissedFor: String? = null
    private var currentId: String? = null

    // screen
    private var screenW = 0
    private var screenH = 0
    private var statusBar = 0
    private var landscape = false
    private var density = 1f
    private var holeX = Float.NaN
    private var holeRect: RectF? = null

    // colours: the old ones stay until the new cover is ready, then cross-fade over 450 ms
    private var palette: CoverPalette? = null
    private var colorsFrom: IslandColors? = null
    private var colorsTo: IslandColors? = null
    private var colorsStart = 0L

    // lyrics
    private var lyrics: SongLyrics? = null
    private var lyricsState: LyricsState = LyricsState.Loading
    private var lyricsJob: Job? = null
    private var lyricsJobKey: String? = null
    private var shownLine = -1
    private var coverJob: Job? = null
    private var liquidJob: Job? = null

    // timers
    private val hideRunnable = Runnable { hideIsland(animated = true) }
    private val autoClose = Runnable { closeCard() }
    private var lastFrameAt = 0L
    private var looping = false

    /** Battery saver, kept from its broadcast (never asked every frame). */
    private var powerSave = false

    /** Status texts of the lyric page, read once (and again after a language change). */
    private var textLoading = ""
    private var textUnsynced = ""
    private var textNone = ""

    // liquid glass: the new pictures fade in over 240 ms (first) or 380 ms
    private var liquidSince = 0L
    private var liquidFadeMs = 240L

    fun start(context: Context, g: AppGraph) {
        if (started) return
        started = true
        app = context.applicationContext
        graph = g
        wm = app.getSystemService(WindowManager::class.java)
        density = app.resources.displayMetrics.density
        renderer = IslandRenderer(density)
        readTexts()
        measureScreen()
        watchPowerSave()
        (app as? Application)?.registerActivityLifecycleCallbacks(lifecycle)
        app.registerComponentCallbacks(
            object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) {
                    safe {
                        readTexts()
                        measureScreen()
                        relayout()
                        recolor(resetFade = false)
                        if (config.style == IslandStyle.LIQUID) prepareLiquid()
                    }
                }

                override fun onLowMemory() {}
            },
        )
        PlayerHub.watch { p -> main.post { safe { attachPlayer(p) } } }
        scope.launch {
            graph.prefs.snapshot.map { if (it == null) null else IslandConfig.read(graph.prefs) }.distinctUntilChanged().collect { c ->
                if (c == null) return@collect
                safe {
                    val oldStyle = config.style
                    config = c
                    recolor(resetFade = oldStyle != c.style)
                    relayout()
                    evaluate()
                    if (c.style == IslandStyle.LIQUID) prepareLiquid()
                }
            }
        }
    }

    private fun readTexts() {
        textLoading = app.getString(R.string.island_lyrics_loading)
        textUnsynced = app.getString(R.string.island_lyrics_unsynced)
        textNone = app.getString(R.string.island_lyrics_none)
    }

    private fun watchPowerSave() {
        val pm = app.getSystemService(PowerManager::class.java)
        powerSave = pm?.isPowerSaveMode == true
        val r =
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    powerSave = pm?.isPowerSaveMode == true
                    safe { kick() }
                }
            }
        runCatching { ContextCompat.registerReceiver(app, r, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    private inline fun safe(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            Log.w(TAG, "island failed", e)
        }
    }

    // ---- app in front or not ---------------------------------------------------------------------------------------

    private val lifecycle =
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (activity is LockScreenActivity) return
                foreground++
                safe { removeAll() }
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity is LockScreenActivity) return
                foreground = (foreground - 1).coerceAtLeast(0)
                if (foreground == 0) main.postDelayed({ safe { evaluate() } }, 300)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityResumed(activity: Activity) {}

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {}
        }

    // ---- player ----------------------------------------------------------------------------------------------------

    private val listener =
        object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                safe { onPlayerChanged(player) }
            }
        }

    private fun attachPlayer(p: Player?) {
        player?.removeListener(listener)
        player = p
        p?.addListener(listener)
        if (p == null) removeAll() else onPlayerChanged(p)
    }

    private fun onPlayerChanged(p: Player) {
        val item = p.currentMediaItem
        val id = item?.mediaId
        if (id != currentId) {
            currentId = id
            if (dismissedFor != null && dismissedFor != id) dismissedFor = null
            frame.titleUntil = SystemClock.uptimeMillis() + 3_000
            frame.marqueeFrom = SystemClock.uptimeMillis()
            loadCover(item)
            restartLyrics(item)
            shownLine = -1
        }
        val title = item?.mediaMetadata?.title?.toString().orEmpty()
        val artist = item?.mediaMetadata?.artist?.toString().orEmpty()
        if (title != frame.title || artist != frame.artist) {
            frame.title = title
            frame.artist = artist
            frame.titleArtist = if (artist.isEmpty()) title else "$title - $artist"
        }
        frame.hasNext = p.hasNextMediaItem()
        val playing = p.playWhenReady && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
        if (playing != frame.playing) {
            frame.playing = playing
            frame.marqueeFrom = SystemClock.uptimeMillis()
            SpinClock.setPlaying(playing)
        }
        evaluate()
        kick()
    }

    // ---- when it shows (18.3) --------------------------------------------------------------------------------------

    private fun evaluate() {
        val p = player
        val item = p?.currentMediaItem
        val want =
            config.enabled && foreground == 0 && p != null && item != null && dismissedFor != item.mediaId && OverlayPermission.granted(app)
        if (!want) {
            main.removeCallbacks(hideRunnable)
            if (pill != null) hideIsland(animated = foreground == 0)
            return
        }
        val loaded = p!!.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING
        val wantsToPlay = p.playWhenReady
        when {
            loaded && wantsToPlay -> {
                main.removeCallbacks(hideRunnable)
                if (pill == null || hiding) showIsland()
            }
            // a quick pause or play does not blink it; an open card stays until it closes
            loaded && !wantsToPlay -> if (pill != null && !cardWanted) reschedule(1_500)
            // between songs the player may be idle for a moment
            else -> if (pill != null) reschedule(800)
        }
    }

    private fun reschedule(ms: Long) {
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, ms)
    }

    // ---- windows ---------------------------------------------------------------------------------------------------

    private fun measureScreen() {
        val w = wm ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            val m = w.currentWindowMetrics
            screenW = m.bounds.width()
            screenH = m.bounds.height()
            statusBar = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            val cut = m.windowInsets.displayCutout
            holeRect = cut?.boundingRects?.filter { it.top <= 0 + statusBar && it.width() <= screenW / 2 }?.minByOrNull { it.top }?.let { RectF(it) }
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            w.defaultDisplay.getRealMetrics(dm)
            screenW = dm.widthPixels
            screenH = dm.heightPixels
            @SuppressLint("DiscouragedApi", "InternalInsetResource")
            val id = app.resources.getIdentifier("status_bar_height", "dimen", "android")
            statusBar = if (id > 0) app.resources.getDimensionPixelSize(id) else (24 * density).toInt()
        }
        landscape = screenW > screenH
        holeX = holeRect?.centerX() ?: Float.NaN
    }

    /** The cut-out found on this phone (for "Fit to the front camera"), in pixels, or null. */
    fun cameraHole(): RectF? = holeRect

    fun screenSize(): Pair<Int, Int> = screenW to screenH

    fun statusBarHeight(): Int = statusBar

    private fun buildGeo(): IslandGeometry = IslandGeometry(config, density, screenW, screenH, statusBar, landscape, dragCenter, dragTop)

    private fun paramsFor(r: RectF, isCard: Boolean): WindowManager.LayoutParams {
        var flags =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (isCard) flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        return WindowManager.LayoutParams(r.width().toInt() + 1, r.height().toInt() + 1, type, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = r.left.toInt()
            y = r.top.toInt()
            windowAnimations = 0
            title = if (isCard) "Auvalys island card" else "Auvalys island"
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun showIsland() {
        val w = wm ?: return
        geo = buildGeo()
        val g = geo!!
        if (hiding) {
            // coming back while fading out: grow again from where it is (no jump)
            setTouchable(pill, pillParams, true)
            appear.snap(hide.value())
        }
        hiding = false
        if (pill == null) {
            val v = IslandView(app, isCard = false)
            val lp = paramsFor(g.pillWindow, isCard = false)
            try {
                w.addView(v, lp)
            } catch (e: RuntimeException) {
                Log.w(TAG, "pill window refused", e)
                return
            }
            pill = v
            pillParams = lp
            pillHidden = false
            appear.snap(0f)
            if (Build.VERSION.SDK_INT in 28..29) {
                v.post { safe { readCutout(v) } }
            }
        }
        appear.animateTo(1f)
        kick()
    }

    @SuppressLint("NewApi")
    private fun readCutout(v: View) {
        val cut = v.rootWindowInsets?.displayCutout ?: return
        holeRect = cut.boundingRects.filter { it.width() <= screenW / 2 && it.top < screenH / 4 }.minByOrNull { it.top }?.let { RectF(it) }
        holeX = holeRect?.centerX() ?: Float.NaN
    }

    /** Shrinks into its own centre over 320 ms; the window is removed 80 ms later. Without animation it goes at once. */
    private fun hideIsland(animated: Boolean) {
        if (pill == null) return
        if (!animated) {
            removeAll()
            return
        }
        if (cardWanted || card != null) {
            // the card closes first, then the pill shrinks
            closeCard()
            reschedule(700)
            return
        }
        if (hiding) return
        hiding = true
        setTouchable(pill, pillParams, false)
        hide.run(appear.value(), 0f)
        kick()
    }

    private fun removeAll() {
        main.removeCallbacks(hideRunnable)
        main.removeCallbacks(autoClose)
        val w = wm
        card?.let { v -> runCatching { w?.removeViewImmediate(v) } }
        pill?.let { v -> runCatching { w?.removeViewImmediate(v) } }
        card = null
        pill = null
        handingBack = false
        cardWanted = false
        hiding = false
        pillHidden = false
        morph.snap(0f)
        frame.morph = 0f
        frame.lyricPage = 0f
        dragCenter = null
        dragTop = null
    }

    /** Applies new sizes or places (settings, rotation); never while something moves (position and size together). */
    private fun relayout() {
        if (pill == null) return
        val now = SystemClock.uptimeMillis()
        if (morph.running(now) || appear.running(now) || hiding || card != null) {
            pendingLayout = true
            return
        }
        pendingLayout = false
        geo = buildGeo()
        val g = geo!!
        val w = wm ?: return
        pillParams?.let { lp ->
            val r = g.pillWindow
            lp.x = r.left.toInt()
            lp.y = r.top.toInt()
            lp.width = r.width().toInt() + 1
            lp.height = r.height().toInt() + 1
            runCatching { w.updateViewLayout(pill, lp) }
        }
        pill?.invalidate()
    }

    // ---- open and close (18.6 - 18.8) ------------------------------------------------------------------------------

    fun openCard() {
        val w = wm ?: return
        if (pill == null || hiding || card != null) return
        geo = buildGeo()
        val g = geo!!
        val v = IslandView(app, isCard = true)
        val lp = paramsFor(g.cardWindow, isCard = true)
        morph.snap(0f)
        frame.morph = 0f
        frame.lyricPage = 0f
        try {
            w.addView(v, lp)
        } catch (e: RuntimeException) {
            Log.w(TAG, "card window refused", e)
            return
        }
        card = v
        cardParams = lp
        cardWanted = true
        restartLyrics(player?.currentMediaItem)
        // only after the card window's own frame (showing the pill) is on screen does the pill hide and the morph start
        afterFrameDrawn(v) {
            if (card !== v) return@afterFrameDrawn
            pillHidden = true
            pill?.invalidate()
            morph.animateTo(1f)
            sheenStart = SystemClock.uptimeMillis() + 140
            restartAutoClose(0)
            kick()
        }
        haptic(pill, HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A window that is closing or fading lets touches through to the app underneath. */
    private fun setTouchable(v: View?, lp: WindowManager.LayoutParams?, on: Boolean) {
        if (v == null || lp == null) return
        val flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags == lp.flags) return
        lp.flags = flags
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    fun closeCard() {
        if (card == null) return
        main.removeCallbacks(autoClose)
        setTouchable(card, cardParams, false)
        cardWanted = false
        morph.animateTo(0f)
        frame.scrub = null
        kick()
    }

    private var handingBack = false

    /** Called when the closing morph has reached the pill: hand back to the pill window, then drop the card window. */
    private fun finishClose() {
        val c = card ?: return
        if (handingBack) return
        handingBack = true
        val p = pill
        pillHidden = false
        page.snap(0f)
        frame.lyricPage = 0f
        if (p == null) {
            runCatching { wm?.removeViewImmediate(c) }
            card = null
            handingBack = false
            return
        }
        p.invalidate()
        afterFrameDrawn(p) {
            handingBack = false
            runCatching { wm?.removeViewImmediate(c) }
            if (card === c) card = null
            if (pendingLayout) relayout()
            restartLyrics(player?.currentMediaItem)
            evaluate()
        }
    }

    /** Runs [block] once [v]'s next frame has been committed and shown (one extra frame on top, to be sure). */
    private fun afterFrameDrawn(v: View, block: () -> Unit) {
        var done = false
        val run = {
            if (!done) {
                done = true
                Choreographer.getInstance().postFrameCallback { safe { block() } }
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            v.viewTreeObserver.registerFrameCommitCallback { run() }
        } else {
            v.postOnAnimation { v.postOnAnimation { run() } }
        }
        v.invalidate()
        // never wait forever (a window that is not drawn at all)
        main.postDelayed({ run() }, 250)
    }

    private fun restartAutoClose(extraSeconds: Int) {
        main.removeCallbacks(autoClose)
        if (card == null || frame.scrub != null) return
        main.postDelayed(autoClose, ((config.autoClose.coerceIn(2f, 15f) + extraSeconds) * 1000).toLong())
    }

    // ---- frames ----------------------------------------------------------------------------------------------------

    private val frameCallback =
        Choreographer.FrameCallback { safe { onFrame() } }

    /** Starts the frame loop if it is not running. */
    /** A frame asked for after a pause (lite mode and slow visuals); one object, so waiting allocates nothing. */
    private var delayed = false
    private val postFrame =
        Runnable {
            delayed = false
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

    private fun kick() {
        if (delayed) {
            // something needs a frame now: do not wait for the slow tick
            main.removeCallbacks(postFrame)
            delayed = false
            looping = false
        }
        if (looping) return
        looping = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun frameIn(ms: Long) {
        looping = true
        delayed = true
        main.postDelayed(postFrame, ms)
    }

    private fun lite(): Boolean = landscape || powerSave || !com.auvalys.music.feature.performance.PerfMode.current.smoothMotion

    private fun onFrame() {
        looping = false
        if (pill == null && card == null) return
        val now = SystemClock.uptimeMillis()
        val lite = lite()
        frame.lite = lite
        frame.now = now
        frame.spinDeg = SpinClock.angle(now)
        frame.holeX = holeX
        frame.appear = if (hiding) hide.value(now) else appear.value(now)
        frame.morph = morph.value(now).coerceIn(0f, 1.02f)
        frame.lyricPage = page.value(now).coerceIn(0f, 1f)
        frame.pressScale = press.value(now)
        frame.sheen = if (card != null && now >= sheenStart && now - sheenStart <= 1100) (now - sheenStart) / 1100f else -1f
        val eqTarget = if (frame.playing) 1f else 0f
        val dt = if (lastFrameAt == 0L) 16f else (now - lastFrameAt).coerceIn(0, 100).toFloat()
        lastFrameAt = now
        frame.eqLevel = if (frame.eqLevel < eqTarget) (frame.eqLevel + dt / 450f).coerceAtMost(1f) else (frame.eqLevel - dt / 450f).coerceAtLeast(0f)
        frame.colors = currentColors(now)
        frame.liquidMix = if (frame.liquidPill == null) 1f else ((now - liquidSince).toFloat() / liquidFadeMs).coerceIn(0f, 1f)
        if (frame.liquidMix >= 1f && frame.liquidOldPill != null) {
            frame.liquidOldPill = null
            frame.liquidOldCard = null
        }
        val p = player
        if (p != null) {
            frame.positionMs = p.currentPosition
            frame.durationMs = p.duration.takeIf { it > 0 } ?: 0
        }
        updateLyric()
        // end of animations
        if (hiding && hide.done(now)) {
            hiding = false
            main.postDelayed({ safe { if (!appear.running() && frame.appear <= 0.01f) removeAll() } }, 80)
            frame.appear = 0f
        }
        if (card != null && !cardWanted && !morph.running(now) && frame.morph <= 0.001f) finishClose()
        if (pendingLayout && card == null && !appear.running(now) && !hiding) relayout()
        pill?.invalidate()
        card?.invalidate()
        // keep going while anything moves
        val moving =
            appear.running(now) || hiding || morph.running(now) || page.running(now) || press.running(now) || frame.sheen >= 0f ||
                frame.eqLevel != eqTarget || colorsTo != null && now - colorsStart < 450 || frame.scrub != null || now - frame.lyricSince < 160 ||
                frame.liquidMix < 1f
        val playingVisuals = frame.playing && (needsLyricLine() || config.content == PillContent.COVER_TITLE || hasEq() || (config.spin && config.shape == CoverShape.CIRCLE) || card != null)
        if (moving) {
            kick()
        } else if (playingVisuals) {
            // the lyric highlight, a scrolling title and the open card move at the display's rate; an equaliser or a
            // turning cover alone looks the same at 30 fps and costs half (or a quarter at 120 Hz)
            val fine = needsLyricLine() || config.content == PillContent.COVER_TITLE || card != null
            when {
                // lite: equaliser at 20 fps, lyric highlight at 30 fps
                lite -> frameIn(if (needsLyricLine()) 33 else 50)
                fine -> kick()
                else -> frameIn(33)
            }
        }
    }

    private fun hasEq(): Boolean = config.content == PillContent.COVER_EQ || config.content == PillContent.EQ

    internal fun drawInto(v: IslandView, canvas: Canvas) {
        val g = geo ?: return
        val r = renderer ?: return
        try {
            if (v.isCard) {
                val lp = cardParams ?: return
                r.draw(canvas, g, frame, lp.x.toFloat(), lp.y.toFloat(), config.opacity / 100f)
            } else {
                if (pillHidden) return
                val lp = pillParams ?: return
                val saved = frame.morph
                frame.morph = 0f
                r.draw(canvas, g, frame, lp.x.toFloat(), lp.y.toFloat(), config.opacity / 100f)
                frame.morph = saved
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "draw failed", e)
        }
    }

    // ---- colours and cover -----------------------------------------------------------------------------------------

    /** The app's accent for "App accent" glow; a near-black resource (window colour) falls back to the light accent. */
    private fun appAccent(): Int {
        val c = runCatching { ContextCompat.getColor(app, R.color.accent) }.getOrDefault(0xFFF2F4F7.toInt())
        return if (CoverPalette.luminance(c) < 0.2f) 0xFFF2F4F7.toInt() else c
    }

    private fun appDark(): Boolean = (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO

    private fun recolor(resetFade: Boolean) {
        val next = IslandColors.resolve(config, palette, appDark(), appAccent(), liquidLight)
        if (resetFade || colorsTo == null) {
            colorsFrom = next
            colorsTo = null
            frame.colors = next
            return
        }
        colorsFrom = frame.colors
        colorsTo = next
        colorsStart = SystemClock.uptimeMillis()
        kick()
    }

    private fun currentColors(now: Long): IslandColors {
        val to = colorsTo ?: return colorsFrom ?: frame.colors
        val from = colorsFrom ?: to
        val t = ((now - colorsStart) / 450f).coerceIn(0f, 1f)
        if (t >= 1f) {
            colorsFrom = to
            colorsTo = null
        }
        return IslandColors.lerp(from, to, t)
    }

    private fun loadCover(item: MediaItem?) {
        coverJob?.cancel()
        val uri = item?.mediaMetadata?.artworkUri ?: run {
            frame.cover = null
            palette = null
            recolor(resetFade = false)
            return
        }
        coverJob =
            scope.launch {
                val bitmap: Bitmap? =
                    try {
                        val req = ImageRequest.Builder(app).data(uri).size(128).allowHardware(false).build()
                        (SingletonImageLoader.get(app).execute(req) as? SuccessResult)?.image?.toBitmap()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                val pal = bitmap?.let { b -> withContext(Dispatchers.Default) { runCatching { CoverPalette.of(b) }.getOrNull() } }
                // the old cover and colours stay until the new cover is ready (no blink)
                frame.cover = bitmap
                palette = pal
                recolor(resetFade = false)
                if (config.style == IslandStyle.LIQUID) prepareLiquid()
                pill?.invalidate()
                card?.invalidate()
            }
    }

    private var liquidLight: Boolean? = null

    /** The liquid glass picture: prepared in the background per cover, size and blur (18.9). */
    private fun prepareLiquid() {
        liquidJob?.cancel()
        val cover = frame.cover
        val g = buildGeo()
        liquidJob =
            scope.launch {
                delay(90)
                val dark = appDark()
                val cfg = config
                val result = withContext(Dispatchers.Default) { runCatching { LiquidGlass.make(cover, g, cfg, dark) }.getOrNull() } ?: return@launch
                if (result.pill === frame.liquidPill && result.card === frame.liquidCard) return@launch
                val first = frame.liquidPill == null
                frame.liquidOldPill = frame.liquidPill
                frame.liquidOldCard = frame.liquidCard
                frame.liquidPill = result.pill
                frame.liquidCard = result.card
                liquidSince = SystemClock.uptimeMillis()
                liquidFadeMs = if (first) 240L else 380L
                liquidLight = result.light
                kick()
                recolor(resetFade = false)
                pill?.invalidate()
                card?.invalidate()
            }
    }

    // ---- lyrics (18.10) --------------------------------------------------------------------------------------------

    private fun needsLyricLine(): Boolean = config.showLyrics && config.showsLyricLine

    private fun needsLyrics(): Boolean = config.showLyrics && (config.showsLyricLine || card != null)

    private fun restartLyrics(item: MediaItem?) {
        val key = item?.mediaId?.let { it + "|" + needsLyrics() }
        if (key == lyricsJobKey) return
        lyricsJobKey = key
        lyricsJob?.cancel()
        lyrics = null
        lyricsState = LyricsState.Loading
        if (item == null || !config.showLyrics) return
        val lookUp = needsLyrics()
        lyricsJob =
            scope.launch {
                LyricsRepository.get(graph).state(item, lookUp = lookUp).collect { st ->
                    lyricsState = st
                    lyrics = (st as? LyricsState.Ready)?.lyrics
                    kick()
                }
            }
    }

    private fun updateLyric() {
        val l = lyrics
        frame.lyricsAvailable = l != null && l.synced && config.showLyrics && config.layout == CardLayout.CARD
        if (l == null || !l.synced || !config.showLyrics) {
            frame.lyric = null
            frame.pageStatus =
                when {
                    lyricsState == LyricsState.Loading -> textLoading
                    l != null && !l.synced -> textUnsynced
                    else -> textNone
                }
            for (k in 0 until 5) frame.pageLines[k] = null
            return
        }
        // lite: the highlight stands still while paused
        val t = frame.positionMs + l.offsetMs
        val tl = l.timeline
        var i = tl.singleLineAt(t, 120)
        if (i < 0) {
            // a short pause between lines keeps the last one (the pill does not flip to the title)
            val last = tl.latestStarted(t)
            if (last >= 0 && t - tl.singleLineEnd(last) < 3_000) i = last
        }
        frame.pageStatus = null
        val text = if (i >= 0) tl.lines[i].text else null
        if (text != frame.lyric) {
            frame.prevLyric = frame.lyric
            frame.lyricSince = frame.now
            frame.lyric = text
        }
        if (i >= 0) frame.lyricFill = tl.filledChars(i, t)
        // the lyric page: two lines above and two below the sung one, sliding on a spring
        val anchor = if (i >= 0) i else tl.latestStarted(t)
        if (anchor != shownLine) {
            if (shownLine >= 0 && anchor >= 0) {
                frame.pageShift = 1f
                pageSlide.snap(1f)
                pageSlide.animateTo(0f)
            }
            shownLine = anchor
        }
        frame.pageShift = pageSlide.value()
        val m = tl.mainLines
        val pos = m.indexOf(anchor)
        for (k in 0 until 5) {
            val idx = pos + k - 2
            frame.pageLines[k] = if (pos >= 0 && idx in m.indices) tl.lines[m[idx]].text else null
        }
        if (pos < 0) frame.pageLines[2] = tl.lines.getOrNull(m.firstOrNull() ?: -1)?.text
    }

    private val pageSlide = Spring.page()

    // ---- touches (18.7) --------------------------------------------------------------------------------------------

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false
    private var longPressed = false
    private var dragging = false
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragCenter: Float? = null
    private var dragTop: Float? = null
    private var pressedButton = -1
    private var scrubbing = false
    private val longPress = Runnable { safe { onLongPress() } }

    private fun slop(): Float = ViewConfiguration.get(app).scaledTouchSlop.toFloat()

    internal fun onTouch(v: IslandView, e: MotionEvent): Boolean {
        try {
            return if (v.isCard) cardTouch(v, e) else pillTouch(v, e)
        } catch (ex: RuntimeException) {
            Log.w(TAG, "touch failed", ex)
            return false
        }
    }

    private fun pillTouch(v: IslandView, e: MotionEvent): Boolean {
        if (hiding || pillHidden) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                downAt = SystemClock.uptimeMillis()
                moved = false
                longPressed = false
                dragging = false
                main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (!moved && (abs(dx) > slop() || abs(dy) > slop())) {
                    moved = true
                    if (!longPressed) main.removeCallbacks(longPress)
                    if (longPressed && config.longPress == LongPressAction.DRAG) {
                        dragging = true
                        dragStartX = pillParams?.x ?: 0
                        dragStartY = pillParams?.y ?: 0
                    }
                }
                if (dragging) {
                    val lp = pillParams ?: return true
                    val g = geo ?: return true
                    // the pill follows the finger from where it was touched, so it does not jump
                    lp.x = (dragStartX + dx).toInt().coerceIn(-(g.pillMargin + g.flare).toInt(), max(0, screenW - lp.width + (g.pillMargin + g.flare).toInt()))
                    lp.y = if (config.attached) 0 else (dragStartY + dy).toInt().coerceIn(0, max(0, screenH - lp.height))
                    dragCenter = lp.x + g.pillMargin + g.flare + g.pillW / 2
                    dragTop = lp.y + g.pillMargin
                    geo = buildGeo()
                    runCatching { wm?.updateViewLayout(v, lp) }
                }
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(longPress)
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                when {
                    dragging -> savePosition()
                    longPressed -> {}
                    moved && -dy >= app.resources.displayMetrics.density * 20 && abs(dy) > abs(dx) -> dismissUntilNextSong()
                    !moved -> onPillTap(v)
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                main.removeCallbacks(longPress)
                if (dragging) savePosition()
                dragging = false
            }
        }
        return true
    }

    private fun onLongPress() {
        longPressed = true
        haptic(pill, HapticFeedbackConstants.LONG_PRESS)
        if (config.longPress == LongPressAction.HIDE) dismissUntilNextSong()
    }

    private fun onPillTap(v: View) {
        when (config.tap) {
            TapAction.EXPAND -> openCard()
            TapAction.OPEN_APP -> openApp()
            TapAction.PLAY_PAUSE -> {
                haptic(v, HapticFeedbackConstants.VIRTUAL_KEY)
                togglePlay()
            }
        }
    }

    private fun dismissUntilNextSong() {
        dismissedFor = player?.currentMediaItem?.mediaId
        hideIsland(animated = true)
    }

    /** Saves where the pill was dropped (landscape keeps its own place). */
    private fun savePosition() {
        val g = geo ?: return
        val lp = pillParams ?: return
        val left = lp.x + g.pillMargin + g.flare
        val free = (screenW - g.pillW).coerceAtLeast(1f)
        var fraction = ((left - g.dp(config.shift)) / (free / 2f) - 1f).coerceIn(-1f, 1f)
        if (abs(fraction) < 0.04f) fraction = 0f
        val distance = ((lp.y + g.pillMargin - statusBar) / density).coerceIn(-60f, 700f)
        scope.launch {
            val prefs = graph.prefs
            if (landscape) {
                prefs.set(IslandPrefs.LandX, fraction)
                if (!config.attached) prefs.set(IslandPrefs.LandDistance, distance)
            } else {
                prefs.set(IslandPrefs.X, fraction)
                if (!config.attached) prefs.set(IslandPrefs.Distance, distance)
            }
            dragCenter = null
            dragTop = null
        }
    }

    private fun cardTouch(v: IslandView, e: MotionEvent): Boolean {
        val g = geo ?: return false
        val r = renderer ?: return false
        val lp = cardParams ?: return false
        if (!cardWanted) return false
        val x = e.rawX
        val y = e.rawY
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                closeCard()
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                moved = false
                scrubbing = false
                pressedButton = -1
                restartAutoClose(0)
                if (!g.card.contains(x - 0f, y - 0f)) {
                    // the transparent glow margin closes the card
                    closeCard()
                    return true
                }
                if (frame.lyricPage < 0.5f) {
                    when {
                        r.hitProgress.contains(x, y) && frame.durationMs > 0 -> {
                            scrubbing = true
                            frame.scrub = ((x - r.hitProgress.left) / r.hitProgress.width()).coerceIn(0f, 1f)
                            main.removeCallbacks(autoClose)
                        }
                        r.hitPrev.contains(x, y) -> pressedButton = 0
                        r.hitPlay.contains(x, y) -> pressedButton = 1
                        r.hitNext.contains(x, y) -> pressedButton = 2
                        r.hitLyrics.contains(x, y) -> pressedButton = 3
                    }
                } else if (r.hitLyrics.contains(x, y)) {
                    pressedButton = 3
                }
                if (pressedButton >= 0) {
                    frame.pressedButton = pressedButton
                    press.snap(1f)
                    press.animateTo(0.82f)
                }
                kick()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - downX
                val dy = y - downY
                if (!moved && (abs(dx) > slop() || abs(dy) > slop())) moved = true
                if (scrubbing) {
                    frame.scrub = ((x - r.hitProgress.left) / r.hitProgress.width()).coerceIn(0f, 1f)
                    kick()
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = x - downX
                val dy = y - downY
                val button = pressedButton
                pressedButton = -1
                if (button >= 0) press.animateTo(1f)
                when {
                    scrubbing -> {
                        frame.scrub?.let { player?.seekTo((it * frame.durationMs).toLong()) }
                        frame.scrub = null
                        scrubbing = false
                        restartAutoClose(2)
                    }
                    moved && -dy > abs(dx) * 1.2f && -dy >= density * 20 -> closeCard()
                    !moved && button == 0 -> {
                        haptic(v, HapticFeedbackConstants.VIRTUAL_KEY)
                        previous()
                        restartAutoClose(2)
                    }
                    !moved && button == 1 -> {
                        haptic(v, HapticFeedbackConstants.VIRTUAL_KEY)
                        togglePlay()
                        restartAutoClose(2)
                    }
                    !moved && button == 2 -> {
                        haptic(v, HapticFeedbackConstants.VIRTUAL_KEY)
                        next()
                        restartAutoClose(2)
                    }
                    !moved && button == 3 -> {
                        page.animateTo(if (page.target > 0.5f) 0f else 1f)
                        restartAutoClose(2)
                    }
                    !moved && frame.lyricPage > 0.5f -> {
                        page.animateTo(0f)
                        restartAutoClose(2)
                    }
                    !moved && r.hitInfo.contains(x, y) -> {
                        openApp()
                        closeCard()
                    }
                    else -> restartAutoClose(0)
                }
                kick()
            }
            MotionEvent.ACTION_CANCEL -> {
                frame.scrub = null
                scrubbing = false
                pressedButton = -1
                press.animateTo(1f)
                restartAutoClose(0)
            }
        }
        return true
    }

    // ---- actions ---------------------------------------------------------------------------------------------------

    private fun togglePlay() {
        val p = player ?: return
        if (p.playWhenReady) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            p.play()
        }
    }

    private fun previous() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) {
            p.prepare()
            p.play()
        }
        if (p.currentPosition > 3_000 || !p.hasPreviousMediaItem()) p.seekTo(0) else p.seekToPreviousMediaItem()
    }

    private fun next() {
        val p = player ?: return
        if (!p.hasNextMediaItem()) return
        p.seekToNextMediaItem()
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    private fun openApp() {
        try {
            val intent = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            app.startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not open the app", e)
        }
    }

    private fun haptic(v: View?, kind: Int) {
        if (!config.haptics) return
        v?.performHapticFeedback(kind)
    }
}
