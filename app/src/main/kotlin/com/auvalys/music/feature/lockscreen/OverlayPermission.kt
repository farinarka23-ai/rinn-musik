package com.auvalys.music.feature.lockscreen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** "Display over other apps": needed by the Dynamic Island and by lyrics on the lock screen. */
object OverlayPermission {
    fun granted(context: Context): Boolean =
        try {
            Settings.canDrawOverlays(context)
        } catch (_: RuntimeException) {
            false
        }

    /** Opens the system page where the user allows it for Auvalys. */
    fun open(context: Context) {
        val pkg = Uri.parse("package:" + context.packageName)
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
            openAppInfo(context)
        }
    }

    /** Opens Auvalys's App info page (where some phones hide "show on lock screen"). */
    fun openAppInfo(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: RuntimeException) {
        }
    }
}
