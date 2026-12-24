package com.auvalys.music.feature.recognition

import com.auvalys.music.core.SafeIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The recognition screen as its own window, for ways in from outside the app: the Quick Settings tile (when the
 * microphone permission is still missing), the result notification and the external intent
 * [ACTION_RECOGNITION] (extra [EXTRA_AUTOSTART] = true starts listening at once).
 */
class RecognitionActivity : ComponentActivity() {
    private var player: PlayerConnection? = null

    /** Counts opening requests (onCreate and every onNewIntent), so each one is acted on once. */
    private var nonce by mutableIntStateOf(0)
    private var autostart by mutableStateOf(false)
    private var resultId by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        nonce = savedInstanceState?.getInt(STATE_NONCE) ?: 0
        read(intent)
        setContent {
            AuvalysTheme {
                var history by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = history) { history = false }
                val bottom = WindowInsets.navigationBars.asPaddingValues()
                Box(Modifier.fillMaxSize().background(Au.colors.background)) {
                    RecognizeScreen(
                        graph = graph,
                        requestKey = "activity:$nonce",
                        autostart = autostart,
                        resultId = resultId,
                        onBack = ::finish,
                        onHistory = { history = true },
                        onPlay = ::play,
                        onClose = ::finish,
                        bottomPadding = bottom,
                    )
                    if (history) {
                        RecognitionHistoryScreen(graph, onBack = { history = false }, onPlay = ::play, bottomPadding = bottom)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        nonce++
        read(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_NONCE, nonce)
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun read(intent: Intent?) {
        // exported (automation apps start it): the extras are read without ever throwing on a hostile Bundle (SEC-12)
        autostart = SafeIntent.bool(intent, EXTRA_AUTOSTART)
        resultId = SafeIntent.long(intent, EXTRA_RESULT_ID, -1L).takeIf { it > 0 }
    }

    private suspend fun play(row: RecognitionEntity) {
        PlayOnAuvalys.searchLink(this, PlayOnAuvalys.query(row))?.let { link ->
            if (runCatching { startActivity(link) }.isSuccess) {
                finish()
                return
            }
        }
        val connection = player ?: PlayerConnection(this).also { player = it }
        if (PlayOnAuvalys.play(this, graph, connection, row)) {
            // show the app with the song playing; give the controller a moment to deliver the command
            packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
                runCatching { startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            lifecycleScope.launch {
                delay(600)
                finish()
            }
        }
    }

    companion object {
        /** Opens song recognition from anywhere (other apps, shortcuts). */
        const val ACTION_RECOGNITION = "com.auvalys.music.action.RECOGNITION"
        const val EXTRA_AUTOSTART = "autostart"
        const val EXTRA_RESULT_ID = "result_id"
        private const val STATE_NONCE = "nonce"

        fun intent(context: Context, autostart: Boolean = false, resultId: Long? = null): Intent =
            Intent(context, RecognitionActivity::class.java)
                .setAction(ACTION_RECOGNITION)
                .putExtra(EXTRA_AUTOSTART, autostart)
                .apply { if (resultId != null && resultId > 0) putExtra(EXTRA_RESULT_ID, resultId) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
