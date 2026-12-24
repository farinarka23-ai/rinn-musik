package com.auvalys.music.feature.sync

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.auvalys.music.graph
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme

/**
 * Opens the PC sync for an auvalys://sync link (or the earlier zaneva://sync and auralys://sync) scanned with another camera app. The code is only shown; the sync starts
 * when the user taps Start (the phone sends its library before the PC confirms, so a link never starts it by itself).
 */
class SyncLinkActivity : ComponentActivity() {
    private var code by mutableStateOf<String?>(null)
    private var generation by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        code = intent?.dataString
        setContent {
            AuvalysTheme {
                Box(Modifier.fillMaxSize().background(Au.colors.background)) {
                    // a new link replaces the whole flow (and ends a session that had not started merging)
                    key(generation) {
                        SyncFlow(
                            graph = graph,
                            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(top = 48.dp),
                            initialCode = code,
                            showTitle = true,
                            onDone = ::finish,
                        )
                    }
                    IconButton(onClick = ::finish, modifier = Modifier.statusBarsPadding().padding(start = 4.dp, top = 4.dp).align(Alignment.TopStart)) {
                        Icon(AuIcons.Close, null, tint = Au.colors.text)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        code = intent.dataString
        generation++
    }
}
