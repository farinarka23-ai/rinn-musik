package com.auvalys.music.playback

import android.content.Context
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.media3.common.Player
import com.auvalys.music.core.settings.Prefs
import com.auvalys.music.feature.playback.PlaybackPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/**
 * Effective volume = app volume x system-bar trim x sleep fade x duck (FEATURES 14.11); crossfade gains are applied on
 * top for each of the two players. 0 % is silence.
 */
internal class VolumeMixer(private val onChange: () -> Unit) {
    var app = 1f
        set(v) {
            field = v.coerceIn(0f, 1f)
            onChange()
        }
    var trim = 1f
        set(v) {
            field = v.coerceIn(0f, 1f)
            onChange()
        }
    var sleepFade = 1f
        set(v) {
            field = v.coerceIn(0f, 1f)
            onChange()
        }
    var duck = 1f
        set(v) {
            field = v.coerceIn(0f, 1f)
            onChange()
        }

    val base: Float get() = app * trim * sleepFade * duck
}

/**
 * Audio focus, handled by the app (FEATURES 14.11): a call or other short loss pauses and resumes 300 ms after focus
 * returns; a permanent loss pauses; a duck lowers to 20 % and keeps playing, lifted after 30 s without a focus-back
 * signal. "Keep playing next to games" ignores permanent losses and ducks (calls still pause).
 */
internal class FocusHandler(
    context: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val player: () -> Player,
    private val mixer: VolumeMixer,
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var hasFocus = false
    private var resumeOnGain = false
    private var duckJob: Job? = null
    private var resumeJob: Job? = null

    private val listener =
        AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasFocus = true
                    liftDuck()
                    if (resumeOnGain) {
                        resumeOnGain = false
                        resumeJob?.cancel()
                        resumeJob =
                            scope.launch {
                                delay(300)
                                player().playWhenReady = true
                            }
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    if (prefs.now(PlaybackPrefs.KeepPlayingNextToGames)) return@OnAudioFocusChangeListener
                    hasFocus = false
                    resumeOnGain = false
                    liftDuck()
                    player().playWhenReady = false
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    hasFocus = false
                    val p = player()
                    if (p.playWhenReady) {
                        resumeOnGain = true
                        p.playWhenReady = false
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    if (prefs.now(PlaybackPrefs.KeepPlayingNextToGames)) return@OnAudioFocusChangeListener
                    mixer.duck = 0.2f
                    duckJob?.cancel()
                    duckJob =
                        scope.launch {
                            delay(30_000)
                            // a stale duck: playback never stays quieter than the user's volume
                            mixer.duck = 1f
                        }
                }
            }
        }

    private val request: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(listener, handler)
            .setWillPauseWhenDucked(false)
            .build()

    /** Playback wants to start: ask for focus; refused (e.g. during a call) = stay paused. */
    fun requestFor(play: Boolean): Boolean {
        if (!play) return true
        resumeOnGain = false
        if (hasFocus) return true
        val r = runCatching { am?.requestAudioFocus(request) }.getOrNull() ?: AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus || prefs.now(PlaybackPrefs.KeepPlayingNextToGames)
    }

    /** The user paused: no auto-resume and no ducked level later. */
    fun onUserPause() {
        resumeOnGain = false
        liftDuck()
    }

    fun abandon() {
        resumeOnGain = false
        liftDuck()
        if (hasFocus) runCatching { am?.abandonAudioFocusRequest(request) }
        hasFocus = false
    }

    private fun liftDuck() {
        duckJob?.cancel()
        mixer.duck = 1f
    }
}

/**
 * The system music volume as the full player's bar shows it (FEATURES 14.11). Between system steps the app trims its own
 * output, so movement is smooth and 0 % is silent; the level follows the phone's per-step loudness where Android
 * reports it, else a default curve (1 % = -58 dB, 20 % = -40 dB, 60 % = -17 dB, 100 % = 0 dB), fading over 30 dB
 * below the first step. Hardware keys move to exact steps. "Pause when media volume hits zero" lives here too.
 */
internal class SystemVolume(
    private val context: Context,
    private val prefs: Prefs,
    private val player: () -> Player,
    private val mixer: VolumeMixer,
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val stream = AudioManager.STREAM_MUSIC
    private val steps = runCatching { am?.getStreamMaxVolume(stream) ?: 15 }.getOrDefault(15).coerceAtLeast(1)
    private var stepDb = DoubleArray(steps + 1) { defaultCurveDb(it.toDouble() / steps) }
    private var lastSetIndex = -1
    private var pausedByMute = false
    private val handler = Handler(Looper.getMainLooper())

    private val observer =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = onSystemChange()
        }

    fun start() {
        refreshCurve()
        runCatching { context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer) }
        publish(current().toFloat() / steps, false)
    }

    fun stop() {
        runCatching { context.contentResolver.unregisterContentObserver(observer) }
    }

    private fun current(): Int = runCatching { am?.getStreamVolume(stream) ?: 0 }.getOrDefault(0)

    /** Sets the bar to [fraction] (0..1): the system step at or above it, the app trims down to the exact level. */
    fun setFraction(fraction: Float) {
        val f = fraction.coerceIn(0f, 1f)
        if (f <= 0.0005f) {
            setIndex(0)
            mixer.trim = 0f
            publish(0f, true)
            return
        }
        val s = f * steps
        val k = ceil(s.toDouble()).toInt().coerceIn(1, steps)
        val target = dbAt(s.toDouble())
        setIndex(k)
        val actual = current()
        if (actual != k) {
            // a headphone safety limit refused the step: the bar snaps back to what is real
            mixer.trim = 1f
            publish(actual.toFloat() / steps, actual == 0)
            return
        }
        mixer.trim = 10.0.pow((target - stepDb[k]) / 20.0).toFloat().coerceIn(0f, 1f)
        publish(f, false)
    }

    private fun setIndex(k: Int) {
        lastSetIndex = k
        runCatching { am?.setStreamVolume(stream, k, 0) }
    }

    private fun onSystemChange() {
        val actual = current()
        if (actual != lastSetIndex) {
            // a hardware key or another app: exact steps, no trim
            lastSetIndex = actual
            mixer.trim = if (actual == 0) 0f else 1f
            publish(actual.toFloat() / steps, actual == 0)
        }
        if (prefs.now(PlaybackPrefs.PauseOnMute)) {
            val p = player()
            if (actual == 0 && p.isPlaying) {
                pausedByMute = true
                p.playWhenReady = false
            } else if (actual > 0 && pausedByMute) {
                pausedByMute = false
                p.playWhenReady = true
            }
        }
    }

    private fun publish(fraction: Float, muted: Boolean) {
        PlaybackHub.systemVolumeState.value = SystemVolumeState(fraction, steps, muted || fraction <= 0f)
    }

    private fun refreshCurve() {
        if (Build.VERSION.SDK_INT < 28) return
        val m = am ?: return
        val device = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val values =
            runCatching { DoubleArray(steps + 1) { k -> m.getStreamVolumeDb(stream, k, device).toDouble() } }.getOrNull() ?: return
        // trust it only when it is finite and rising
        val ok = (1..steps).all { values[it].isFinite() && values[it] >= values[it - 1] - 0.01 } && values[steps] > values[1]
        if (ok) {
            val top = values[steps]
            stepDb = DoubleArray(steps + 1) { values[it] - top }
        }
    }

    /** Wanted level (dB, 0 = full) at fractional step [s]. */
    private fun dbAt(s: Double): Double {
        if (s < 1.0) return stepDb[1] - 30.0 * (1.0 - s)
        val lo = floor(s).toInt().coerceIn(1, steps)
        val hi = ceil(s).toInt().coerceIn(1, steps)
        if (lo == hi) return stepDb[lo]
        return stepDb[lo] + (stepDb[hi] - stepDb[lo]) * (s - lo)
    }

    private companion object {
        val CURVE = arrayOf(0.0 to -70.0, 0.01 to -58.0, 0.2 to -40.0, 0.6 to -17.0, 1.0 to 0.0)

        fun defaultCurveDb(x: Double): Double {
            for (i in 1 until CURVE.size) {
                val (x1, y1) = CURVE[i]
                val (x0, y0) = CURVE[i - 1]
                if (x <= x1) return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
            }
            return 0.0
        }
    }
}

/**
 * Output devices coming and going: "Resume on Bluetooth connection" (a headset, speaker or LE-audio device connecting
 * resumes a paused, ready player), "Utamakan DAC USB" (b67: the main player is pointed at a connected USB DAC with
 * ExoPlayer.setPreferredAudioDevice; a device chosen this way is never stored, its id changes on reconnect) and the
 * current route ([OutputRoute], read by the float sink and the speaker rule of normalization). [onRoute] = the route
 * may have changed (the status is published again).
 */
internal class OutputWatch(
    private val context: Context,
    private val prefs: Prefs,
    private val player: () -> androidx.media3.exoplayer.ExoPlayer,
    private val onRoute: () -> Unit = {},
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private var initial = true

    private val callback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                refreshRoute()
                // the first call lists devices that were already connected
                if (initial) {
                    initial = false
                    return
                }
                if (!prefs.now(PlaybackPrefs.ResumeOnBluetooth)) return
                if (addedDevices.none { it.isSink && it.type in bluetoothTypes() }) return
                val p = player()
                if (p.playbackState == Player.STATE_READY && !p.playWhenReady && p.mediaItemCount > 0) p.playWhenReady = true
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refreshRoute()
        }

    fun start() {
        runCatching { am?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) }
        refreshRoute()
    }

    /** Points the players at a connected USB DAC (or lets Android choose again), then re-reads the route. */
    fun refreshRoute() {
        val usb = if (prefs.now(PlaybackPrefs.PreferUsbDac)) OutputRoute.firstUsbOutput(am) else null
        if (usb?.id != OutputRoute.preferred?.id) {
            OutputRoute.preferred = usb
            runCatching { player().setPreferredAudioDevice(usb) }
        }
        OutputRoute.refresh(am)
        onRoute()
    }

    fun stop() {
        runCatching { am?.unregisterAudioDeviceCallback(callback) }
    }

    private fun bluetoothTypes(): Set<Int> {
        val t = mutableSetOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        if (Build.VERSION.SDK_INT >= 31) {
            t += AudioDeviceInfo.TYPE_BLE_HEADSET
            t += AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        if (Build.VERSION.SDK_INT >= 33) t += AudioDeviceInfo.TYPE_BLE_BROADCAST
        return t
    }
}
