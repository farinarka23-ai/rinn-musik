package com.auvalys.music.feature.performance

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.auvalys.music.AppGraph
import com.auvalys.music.core.settings.Pref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** The settings of the performance mode. Keys are permanent. */
object PerfPrefs {
    val Level = Pref.enum("perf_level", PerfLevel.AUTO)

    // Kustom's own switches (written from the level in effect when Kustom is picked)
    val GlassBlur = Pref.bool("perf_custom_glass_blur", true)
    val GlassLens = Pref.bool("perf_custom_glass_lens", true)
    val LyricBlur = Pref.bool("perf_custom_lyric_blur", true)
    val AnimatedCovers = Pref.bool("perf_custom_animated_covers", true)
    val SmoothMotion = Pref.bool("perf_custom_smooth_motion", true)
    val HighRefresh = Pref.bool("perf_custom_high_refresh", true)
    val FullImages = Pref.bool("perf_custom_full_images", true)
    val PrepareScreens = Pref.bool("perf_custom_prepare_screens", true)
    val Video1080 = Pref.bool("perf_custom_video_1080", true)

    /** The nine Kustom switches in the order of [PerfChoices.toList]. */
    val custom: List<Pref<Boolean>> = listOf(GlassBlur, GlassLens, LyricBlur, AnimatedCovers, SmoothMotion, HighRefresh, FullImages, PrepareScreens, Video1080)

    // the last Tes HP (AUTO = never run)
    val TestPick = Pref.enum("perf_test_pick", PerfLevel.AUTO)
    val TestFps = Pref.float("perf_test_fps", 0f)
    val TestSlow = Pref.float("perf_test_slow", 0f)

    /**
     * The old switches (Look and animated covers) that the performance mode replaced. Read by the migration and then
     * removed, so one that comes back (a restored older backup) is carried over again.
     */
    internal val oldKeys = listOf("look_glass_blur", "look_glass_lens", "canvas_enabled", "look_high_refresh_rate")
}

/** What the performance mode says right now. */
@Immutable
data class PerfNow(
    /** The level the user picked (Otomatis included). */
    val picked: PerfLevel,
    /** The level in effect: Otomatis's pick, or [picked] itself. */
    val shown: PerfLevel,
    val choices: PerfChoices,
)

/**
 * The central switch of every weak-phone decision (FEATURES 25.8). [current] is Compose state: an effect that reads it
 * while composing or drawing follows a change of level at once; services read the latest value. Started from
 * [PerfFeature.onAppStart] before the first screen, so the first frame already uses the right level.
 */
object PerfMode {
    private val state = mutableStateOf(PerfNow(PerfLevel.AUTO, PerfLevel.BALANCED, PerfRules.choicesFor(PerfLevel.BALANCED, DeviceProfile.Unknown)))

    /** The nine switches in effect. */
    val current: PerfChoices get() = state.value.choices

    val now: PerfNow get() = state.value

    /** The phone, read once at start. */
    @Volatile var device: DeviceProfile = DeviceProfile.Unknown
        private set

    private val power = mutableStateOf(false)

    /** Battery saver, followed live (Otomatis is Hemat while it is on). */
    val powerSave: Boolean get() = power.value

    private var graph: AppGraph? = null
    private var last: Preferences? = null

    /** How long a closed full player stays composed when "Siapkan layar di latar" is off. */
    const val RELEASE_AFTER_MS = 5_000L

    fun start(context: Context, graph: AppGraph) {
        this.graph = graph
        val app = context.applicationContext
        device = runCatching { readDevice(app) }.getOrDefault(DeviceProfile.Unknown)
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        power.value = pm?.isPowerSaveMode == true
        // the first screen needs the settings file anyway: read it now, so the first frame has the right level
        val first = runCatching { runBlocking { graph.prefs.snapshot.filterNotNull().first() } }.getOrNull()
        if (first != null) publish(migrated(first))
        runCatching {
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        power.value = pm?.isPowerSaveMode == true
                        last?.let { publish(it) }
                    }
                }
            ContextCompat.registerReceiver(app, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        graph.scope.launch {
            graph.prefs.snapshot.filterNotNull().collect { p ->
                val use = migrated(p)
                withContext(Dispatchers.Main.immediate) { publish(use) }
            }
        }
    }

    /** Picks a level. Kustom starts from the switches in effect, so nothing changes until a switch is moved. */
    fun pick(level: PerfLevel) {
        val g = graph ?: return
        val from = current
        g.scope.launch {
            g.prefs.update { p ->
                if (level == PerfLevel.CUSTOM) PerfPrefs.custom.zip(from.toList()).forEach { (pref, v) -> pref.write(p, v) }
                PerfPrefs.Level.write(p, level)
            }
        }
    }

    /** Stores one Kustom switch. */
    fun setCustom(pref: Pref<Boolean>, value: Boolean) {
        graph?.prefs?.put(pref, value)
    }

    /** Stores the result of a Tes HP. */
    fun saveTest(pick: PerfLevel, stats: FrameStats) {
        val g = graph ?: return
        g.scope.launch {
            g.prefs.update { p ->
                PerfPrefs.TestPick.write(p, pick)
                PerfPrefs.TestFps.write(p, stats.fps)
                PerfPrefs.TestSlow.write(p, stats.slowShare)
            }
        }
    }

    private fun customOf(p: Preferences): PerfChoices {
        val v = PerfPrefs.custom.map { it.read(p) }
        return PerfChoices(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8])
    }

    private fun publish(p: Preferences) {
        last = p
        val level = PerfPrefs.Level.read(p)
        val d = device
        val ps = power.value
        val next = PerfNow(level, PerfRules.shownLevel(level, d, ps), PerfRules.effective(level, customOf(p), d, ps))
        if (next != state.value) {
            state.value = next
            android.util.Log.i("AuvalysPerf", "performance mode: ${next.picked} -> ${next.shown}, ${next.choices}")
        }
    }

    /**
     * The settings with the old switches carried over: they become Kustom when they kept something Otomatis would
     * change, then they are removed (in the background; the returned settings already show the result).
     */
    private fun migrated(p: Preferences): Preferences {
        val keys = PerfPrefs.oldKeys.map { booleanPreferencesKey(it) }
        if (keys.none { p.contains(it) }) return p
        val old = OldSwitches(p[keys[0]], p[keys[1]], p[keys[2]], p[keys[3]])
        val kept = PerfRules.migrate(old, device)
        val change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit = { m ->
            if (kept != null) {
                PerfPrefs.custom.zip(kept.toList()).forEach { (pref, v) -> pref.write(m, v) }
                PerfPrefs.Level.write(m, PerfLevel.CUSTOM)
            }
            keys.forEach { m.remove(it) }
        }
        graph?.let { g -> g.scope.launch { runCatching { g.prefs.update(change) } } }
        if (kept != null) android.util.Log.i("AuvalysPerf", "old switches kept as Kustom: $old")
        return p.toMutablePreferences().also(change)
    }

    private fun readDevice(context: Context): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)
        val maxHz = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: display?.refreshRate ?: 60f
        return DeviceProfile(
            sdk = Build.VERSION.SDK_INT,
            lowRam = am?.isLowRamDevice ?: true,
            memoryClassMb = am?.memoryClass ?: 0,
            totalRamMb = info.totalMem / (1024L * 1024L),
            cores = Runtime.getRuntime().availableProcessors(),
            maxRefreshHz = maxHz,
            mediaPerfClass = if (Build.VERSION.SDK_INT >= 31) Build.VERSION.MEDIA_PERFORMANCE_CLASS else 0,
        )
    }
}
