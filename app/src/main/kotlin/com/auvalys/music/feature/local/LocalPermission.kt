package com.auvalys.music.feature.local

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.library.LibIcons
import com.auvalys.music.feature.library.Msg
import com.auvalys.music.ui.components.PillButton
import com.auvalys.music.ui.theme.Au

/** Access to the phone's music: audio media on Android 13+, storage read before. */
object LocalPermission {
    val name: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun granted(context: Context): Boolean = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED

    internal fun Context.findActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}

/** Permission state of the "On this device" screen, checked again every time the app comes back. */
class PermissionState(granted: Boolean) {
    var granted by mutableStateOf(granted)
    var refusedForGood by mutableStateOf(false)
}

@Composable
fun rememberMusicPermission(graph: AppGraph, onGranted: () -> Unit): Pair<PermissionState, () -> Unit> {
    val context = LocalContext.current
    val state = remember { PermissionState(LocalPermission.granted(context)) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            graph.prefs.put(LocalPrefs.PermissionAsked, true)
            state.granted = ok
            if (ok) {
                state.refusedForGood = false
                onGranted()
            } else {
                val activity = with(LocalPermission) { context.findActivity() }
                state.refusedForGood = activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, LocalPermission.name)
            }
        }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = LocalPermission.granted(context)
        if (now && !state.granted) {
            state.granted = true
            state.refusedForGood = false
            onGranted()
        } else if (!now) {
            state.granted = false
            if (graph.prefs.now(LocalPrefs.PermissionAsked)) {
                val activity = with(LocalPermission) { context.findActivity() }
                state.refusedForGood = activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, LocalPermission.name)
            }
        }
    }
    return state to { runCatching { launcher.launch(LocalPermission.name) } }
}

/** Explains why the permission is needed and asks for it, or points to the system settings when it was refused. */
@Composable
fun PermissionCard(state: PermissionState, ask: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Au.colors.surface).padding(20.dp),
    ) {
        Icon(LibIcons.Phone, null, tint = Au.colors.text, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.local_permission_title), style = Au.type.title, color = Au.colors.text)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(if (state.refusedForGood) R.string.local_permission_refused else R.string.local_permission_text),
            style = Au.type.body,
            color = Au.colors.muted,
        )
        Spacer(Modifier.height(16.dp))
        if (state.refusedForGood) {
            PillButton(stringResource(R.string.local_open_settings)) {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }.onFailure { Msg.show(context, R.string.local_settings_failed) }
            }
        } else {
            PillButton(stringResource(R.string.local_permission_allow), onClick = ask)
        }
    }
}

