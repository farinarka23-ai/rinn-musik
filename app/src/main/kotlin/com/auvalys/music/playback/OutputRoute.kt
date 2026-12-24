package com.auvalys.music.playback

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.C

/**
 * "Presisi keluaran" (b67): how the decoded sound is handed to Android.
 * - [PCM16]: 16-bit, as always (every effect, silence skipping and the software stretcher work).
 * - [FLOAT]: 32-bit float, so a 24-bit Hi-Res song is not cut to 16 bits on its way out. The app's effects still run
 *   (EffectsFirstSink); silence skipping does not, and speed/pitch go to the platform. The phone's own speaker always
 *   gets 16-bit (some phones' speaker paths take float and then distort), and a phone that refuses float once gets
 *   16-bit for the rest of the session.
 */
enum class OutputPrecision { PCM16, FLOAT }

/** Where the music goes now, as far as the app can tell. */
enum class RouteKind { SPEAKER, WIRED, USB, BLUETOOTH, OTHER }

/** Why float was asked for but 16-bit is used. */
enum class FloatFallback { SPEAKER, DEVICE }

/**
 * What the main player really opened (from Media3's AudioTrack callback) and where it goes; shown in the quality sheet and
 * the settings. Changes only when a new AudioTrack is opened or the output device changes, never per frame.
 */
data class OutputNow(
    val encoding: Int,
    val sampleRate: Int,
    val route: RouteKind,
    /** The device's own name for USB and Bluetooth outputs; null for the speaker and wired ones (the app names those). */
    val deviceName: String?,
    val precision: OutputPrecision,
    val fallback: FloatFallback?,
) {
    /** "32-bit float", "24-bit", "16-bit"; null for an encoding that is not PCM. */
    val bitsLabel: String?
        get() =
            when (encoding) {
                C.ENCODING_PCM_FLOAT -> "32-bit float"
                C.ENCODING_PCM_32BIT -> "32-bit"
                C.ENCODING_PCM_24BIT -> "24-bit"
                C.ENCODING_PCM_16BIT -> "16-bit"
                C.ENCODING_PCM_8BIT -> "8-bit"
                else -> null
            }
}

/**
 * The current output route, written by [OutputWatch] on the main thread and read by the players' sinks and the
 * [com.auvalys.music.feature.sound.SoundChain] on the audio threads (a volatile read per song or per buffer).
 */
internal object OutputRoute {
    @Volatile var kind: RouteKind = RouteKind.SPEAKER
        private set
    @Volatile var name: String? = null
        private set

    /** The USB DAC that "Utamakan DAC USB" points the players at, or null. */
    @Volatile var preferred: AudioDeviceInfo? = null
        internal set

    /** Float output failed to open once in this session: 16-bit from then on (no retry loop). */
    @Volatile var floatRefused = false

    val speaker: Boolean get() = kind == RouteKind.SPEAKER

    /** Re-reads the route: the preferred USB DAC, else where Android sends media (API 33+), else the best guess. */
    fun refresh(am: AudioManager?) {
        val device = preferred ?: am?.let { routed(it) }
        val k = device?.let { kindOf(it.type) } ?: am?.let { guess(it) } ?: RouteKind.SPEAKER
        kind = k
        name = if (k == RouteKind.USB || k == RouteKind.BLUETOOTH) device?.productName?.toString()?.takeIf { it.isNotBlank() } else null
    }

    private fun routed(am: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < 33) return null
        val attrs =
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        return runCatching { am.getAudioDevicesForAttributes(attrs).firstOrNull() }.getOrNull()
    }

    /** Below Android 13: a USB, wired or Bluetooth output that is connected wins over the speaker, in that order. */
    private fun guess(am: AudioManager): RouteKind {
        val kinds = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { kindOf(it.type) } }.getOrDefault(emptyList())
        return when {
            RouteKind.USB in kinds -> RouteKind.USB
            RouteKind.WIRED in kinds -> RouteKind.WIRED
            RouteKind.BLUETOOTH in kinds -> RouteKind.BLUETOOTH
            else -> RouteKind.SPEAKER
        }
    }

    fun kindOf(type: Int): RouteKind =
        when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> RouteKind.SPEAKER
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE -> RouteKind.WIRED
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> RouteKind.USB
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> RouteKind.BLUETOOTH
            else ->
                if (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) RouteKind.BLUETOOTH
                else RouteKind.OTHER
        }

    /** The first USB audio output that is connected (a DAC or a USB headset), or null. */
    fun firstUsbOutput(am: AudioManager?): AudioDeviceInfo? =
        am?.let { m -> runCatching { m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.isSink && kindOf(it.type) == RouteKind.USB } }.getOrNull() }
}
