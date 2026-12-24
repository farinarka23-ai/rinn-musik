package com.auvalys.music.feature.local

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.FeatureScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Screen ids of music on the phone. */
object LocalScreens {
    /** "On this device". */
    const val ON_DEVICE = "local"

    /** A phone album; args: id. */
    const val ALBUM = "local_album"

    /** A phone artist; args: id. */
    const val ARTIST = "local_artist"
}

/** Hooks of the phone-music area, used by [com.auvalys.music.feature.library.LibraryFeature]. */
object LocalModule {
    private const val AUTO_SCAN_DELAY_MS = 8_000L
    private const val AUTO_SCAN_EVERY_MS = 10 * 60 * 1000L

    /** About 8 s after start: rescan when allowed, the last scan is 10+ min old (or the clock went back) and battery saver is off. */
    fun onAppStart(context: Context, graph: AppGraph) {
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            delay(AUTO_SCAN_DELAY_MS)
            runCatching {
                if (!LocalPermission.granted(app)) return@launch
                val last = graph.prefs.now(LocalPrefs.LastScanAt)
                val now = System.currentTimeMillis()
                val due = last == 0L || now - last >= AUTO_SCAN_EVERY_MS || now < last
                val saver = (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
                if (due && !saver) LocalScanner.scan(app, graph)
            }.onFailure { Log.w("AuvalysLocal", "automatic scan failed", it) }
        }
    }

    fun screens(): Map<String, FeatureScreen> =
        mapOf(
            LocalScreens.ON_DEVICE to FeatureScreen { OnDeviceScreen(it) },
            LocalScreens.ALBUM to FeatureScreen { LocalAlbumScreen(it) },
            LocalScreens.ARTIST to FeatureScreen { LocalArtistScreen(it) },
        )

    /** Image loader parts (covers of phone files). */
    fun addImageComponents(context: Context, registry: coil3.ComponentRegistry.Builder) {
        registry.add(LocalCoverFetcher.Factory(context))
    }
}
