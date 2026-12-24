package com.auvalys.music.feature.spotify

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.spotify.SpotifyException

/** The plain-language error states of the Spotify screens (19.6). */
enum class SpotifyProblem(val text: Int, val action: Int) {
    EXPIRED(R.string.spotify_error_expired, R.string.spotify_error_expired_action),
    SIGN_IN(R.string.spotify_error_signin, R.string.spotify_retry),
    BUSY(R.string.spotify_error_busy, R.string.spotify_retry),
    CHANGED(R.string.spotify_error_changed, R.string.spotify_retry),
    OFFLINE(R.string.spotify_error_offline, R.string.spotify_retry),
    FAILED(R.string.spotify_error_failed, R.string.spotify_retry),
    ;

    companion object {
        fun of(e: Throwable): SpotifyProblem =
            when (e) {
                is SpotifySignInException ->
                    when (e.reason) {
                        is SpotifyException.SignInExpired -> EXPIRED
                        is SpotifyException.Offline -> OFFLINE
                        is SpotifyException.Busy -> BUSY
                        else -> SIGN_IN
                    }
                is SpotifyException.SignInExpired -> EXPIRED
                is SpotifyException.Busy -> BUSY
                is SpotifyException.Changed -> CHANGED
                is SpotifyException.Offline -> OFFLINE
                is java.net.UnknownHostException, is java.net.ConnectException -> OFFLINE
                else -> FAILED
            }
    }
}

@Composable
fun SpotifyProblemView(problem: SpotifyProblem, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(ConnectIcons.Alert, null, tint = Au.colors.muted, modifier = Modifier.size(36.dp))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(problem.text), style = Au.type.title, color = Au.colors.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        WideButton(stringResource(problem.action), onClick = onAction, modifier = Modifier.width(220.dp))
    }
}

@Composable
fun CenteredSpinner(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        com.auvalys.music.ui.components.BrandLoader()
    }
}

/** A full-width button at least 52 dp tall. */
@Composable
fun WideButton(
    text: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    filled: Boolean = true,
    container: Color? = null,
    content: Color? = null,
    icon: ImageVector? = null,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = container ?: if (filled) Au.colors.accent else Au.colors.surfaceHigh
    val fg = content ?: if (filled) Au.colors.onAccent else Au.colors.text
    Row(
        modifier
            .defaultMinSize(minHeight = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            com.auvalys.music.ui.components.BrandLoader(size = 18.dp)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = Au.type.item, color = fg, textAlign = TextAlign.Center)
    }
}
