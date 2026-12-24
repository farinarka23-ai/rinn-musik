package com.auvalys.music.feature.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import com.auvalys.music.R

/** A quick share button of the share videos and pictures (lyrics share, poster). */
enum class ShareTargetKind(val label: Int) {
    /** WhatsApp's own picker, which offers "Status saya" (My status) first. */
    WHATSAPP_STATUS(R.string.lyrics_share_target_wa),

    /** The same for WhatsApp Business, shown only when both WhatsApp apps are installed. */
    WHATSAPP_BUSINESS_STATUS(R.string.lyrics_share_target_wa_business),
    INSTAGRAM_STORY(R.string.lyrics_share_target_instagram),

    /** The system share sheet. */
    OTHER(R.string.lyrics_share_target_other),

    /** The phone's gallery (videos: Movies/Auvalys). */
    SAVE(R.string.lyrics_share_target_save),
}

/** A button and the app it sends to (null = the system share sheet). */
data class ShareTarget(val kind: ShareTargetKind, val packageName: String?)

/**
 * Which quick targets to show, from the installed apps (no Android parts in [plan], unit-tested):
 * - "Status WA" always: to WhatsApp, or WhatsApp Business when only that one is installed; without either it opens the
 *   system share sheet (and says WhatsApp is not installed).
 * - "Status WA Bisnis" only when both WhatsApp apps are installed.
 * - "Instagram Story" only when Instagram is installed.
 * - "Lainnya" always; "Simpan" when the caller can save ([withSave]).
 */
object ShareTargets {
    const val WHATSAPP = "com.whatsapp"
    const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    const val INSTAGRAM = "com.instagram.android"

    fun plan(installed: (String) -> Boolean, withSave: Boolean): List<ShareTarget> {
        val wa = installed(WHATSAPP)
        val business = installed(WHATSAPP_BUSINESS)
        return buildList {
            add(ShareTarget(ShareTargetKind.WHATSAPP_STATUS, if (wa) WHATSAPP else if (business) WHATSAPP_BUSINESS else null))
            if (wa && business) add(ShareTarget(ShareTargetKind.WHATSAPP_BUSINESS_STATUS, WHATSAPP_BUSINESS))
            if (installed(INSTAGRAM)) add(ShareTarget(ShareTargetKind.INSTAGRAM_STORY, INSTAGRAM))
            add(ShareTarget(ShareTargetKind.OTHER, null))
            if (withSave) add(ShareTarget(ShareTargetKind.SAVE, null))
        }
    }

    /** The plan for this phone (the three packages are declared in the manifest's queries, so they can be seen). */
    fun plan(context: Context, withSave: Boolean): List<ShareTarget> = plan({ isInstalled(context, it) }, withSave)

    fun isInstalled(context: Context, pkg: String): Boolean =
        try {
            context.packageManager.getApplicationInfo(pkg, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * Sends [uri] ([mime]) to [target]. WhatsApp and Instagram get the file directly (Instagram's story screen when it
     * lists one); without the app, or when it refuses, the system share sheet opens. Returns false when the app was
     * missing and the share sheet opened instead (the caller says so).
     */
    fun send(context: Context, target: ShareTarget, uri: Uri, mime: String): Boolean {
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        val pkg = target.packageName
        if (pkg != null && target.kind != ShareTargetKind.OTHER && target.kind != ShareTargetKind.SAVE) {
            val direct = Intent(send).setPackage(pkg)
            if (target.kind == ShareTargetKind.INSTAGRAM_STORY) storyActivity(context, direct)?.let { direct.setClassName(pkg, it) }
            try {
                context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (e: RuntimeException) {
                Log.w(TAG, "sending to $pkg failed", e)
            }
        }
        try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: RuntimeException) {
            Log.w(TAG, "share sheet failed", e)
        }
        return pkg != null || target.kind == ShareTargetKind.OTHER
    }

    /** Instagram's share screen for stories, when it lists one for this kind of file. */
    private fun storyActivity(context: Context, intent: Intent): String? =
        runCatching {
            context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }.firstOrNull { it.contains("story", ignoreCase = true) }
        }.getOrNull()

    private const val TAG = "AuvalysShare"
}
