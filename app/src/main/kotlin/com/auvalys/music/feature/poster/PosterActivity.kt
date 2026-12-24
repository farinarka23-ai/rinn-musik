package com.auvalys.music.feature.poster

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.auvalys.music.ui.theme.AuvalysTheme

/**
 * The poster maker's own window (FEATURES.md 22). It is an activity so Android brings it back after the app was killed
 * (the session id is in its saved state); the editor then reloads the session folder.
 */
class PosterActivity : ComponentActivity() {
    private val vm: PosterViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val sessionId = savedInstanceState?.getString(STATE_SESSION)
        vm.start(sessionId, intent?.getStringArrayListExtra(EXTRA_SONGS))
        setContent {
            AuvalysTheme {
                PosterRoot(vm, onFinish = ::leave)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setVisible(true)
    }

    override fun onStop() {
        vm.setVisible(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        vm.session?.id?.let { outState.putString(STATE_SESSION, it) }
    }

    private fun leave() {
        vm.leave()
        finish()
    }

    override fun onDestroy() {
        // leaving for good (not a rotation): the session folder is not needed any more
        if (isFinishing) vm.leave()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SONGS = "songs"
        private const val STATE_SESSION = "session"

        fun intent(context: Context, songIds: List<String>): Intent =
            Intent(context, PosterActivity::class.java).putStringArrayListExtra(EXTRA_SONGS, ArrayList(songIds.distinct().take(PosterSession.MAX_SOURCES)))
    }
}
