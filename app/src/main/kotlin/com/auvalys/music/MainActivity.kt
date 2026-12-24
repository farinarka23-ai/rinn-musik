package com.auvalys.music

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.AppRoot
import com.auvalys.music.ui.theme.AuvalysTheme
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerConnection

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val t0 = android.os.SystemClock.uptimeMillis()
        super.onCreate(savedInstanceState)
        player = PlayerConnection(this)
        // links, shared text and shortcuts (section 2.3); not again when the screen is recreated
        if (savedInstanceState == null) com.auvalys.music.ui.screens.start.IncomingLinks.offer(intent)
        // fetch Home's first page while the splash plays, so the page is ready the moment the splash ends
        com.auvalys.music.ui.screens.home.HomeData.start(graph)
        // create the account gate's Compose state here, in the global snapshot: first touched inside a composition it
        // threw "Reading a state that was created after the snapshot was taken" (after "Nanti" on the update alert)
        com.auvalys.music.feature.account.auvalys.AccountGate.warm()
        setContent {
            AuvalysTheme {
                // the splash plays to the end first; only then is the app's page built
                com.auvalys.music.ui.components.Splash.Gate {
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        // asked after the splash, never on top of it (the page is built during the splash's last hold)
                        androidx.compose.runtime.snapshotFlow { com.auvalys.music.ui.components.Splash.gone }.first { it }
                        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    AppRoot(graph, player, onExit = { moveTaskToBack(true) })
                }
            }
        }
        android.util.Log.i("AuvalysPerf", "activity onCreate: ${android.os.SystemClock.uptimeMillis() - t0} ms")
        window.decorView.post { android.util.Log.i("AuvalysPerf", "first frame posted: ${android.os.SystemClock.uptimeMillis() - t0} ms after onCreate") }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        com.auvalys.music.ui.screens.start.IncomingLinks.offer(intent)
    }

    override fun onDestroy() {
        player.release()
        // the rows' shared player must not keep this activity (its controller was built on it) after it is gone
        if (com.auvalys.music.ui.components.NowPlaying.player === player) com.auvalys.music.ui.components.NowPlaying.player = null
        super.onDestroy()
    }
}
