package com.auvalys.music.feature.playback.tile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import com.auvalys.music.MainActivity

/**
 * Invisible helper behind the Quick Settings tile. With microphone permission it starts the background recognition
 * service; otherwise (or when that service is missing or refuses) it opens the app on the recognition screen, which
 * asks for the permission first and starts at once.
 */
class RecognizeTileActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val started = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && startBackground()
        if (!started) openApp()
        finish()
    }

    private fun startBackground(): Boolean =
        try {
            val intent = Intent(ACTION_RECOGNIZE_BACKGROUND).setPackage(packageName)
            if (packageManager.resolveService(intent, 0) == null) {
                false
            } else {
                ContextCompat.startForegroundService(this, intent)
                true
            }
        } catch (e: Exception) {
            Log.w("RecognizeTile", "background recognition refused", e)
            false
        }

    private fun openApp() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(ACTION_RECOGNIZE)
                    .putExtra(EXTRA_AUTOSTART, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        } catch (e: Exception) {
            Log.w("RecognizeTile", "could not open the app", e)
        }
    }

    companion object {
        /** Started (as a foreground service, own package only) to recognize a song without opening the app. */
        const val ACTION_RECOGNIZE_BACKGROUND = "com.auvalys.music.action.RECOGNIZE_BACKGROUND"

        /** Sent to MainActivity to open song recognition. */
        const val ACTION_RECOGNIZE = "com.auvalys.music.action.RECOGNIZE"

        /** Boolean extra of [ACTION_RECOGNIZE]: start listening at once. */
        const val EXTRA_AUTOSTART = "autostart"
    }
}
