package com.auvalys.music.feature.playback.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.auvalys.music.R

/** Quick Settings tile "Recognize music" (FEATURES 32.4): always shown inactive; a tap opens [RecognizeTileActivity]. */
class RecognizeTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        runCatching {
            val tile = qsTile ?: return
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.playback_tile_label)
            tile.icon = Icon.createWithResource(this, R.drawable.playback_ic_tile_mic)
            tile.updateTile()
        }.onFailure { Log.w("RecognizeTile", "tile update failed", it) }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { openHelper() } else openHelper()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openHelper() {
        try {
            val intent = Intent(this, RecognizeTileActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.w("RecognizeTile", "could not open recognition", e)
        }
    }
}
