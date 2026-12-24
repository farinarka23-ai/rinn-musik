package com.auvalys.music.feature.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.io.IOException

/** What the system installer said went wrong; each one has its own short text (never the raw status or message). */
enum class InstallProblem { ABORTED, BLOCKED, STORAGE, INVALID, CONFLICT, INCOMPATIBLE, TIMEOUT, OTHER }

/** A failed install: the kind, and whether the downloaded file is worth keeping for another try. */
class InstallFailure(val problem: InstallProblem, val keepFile: Boolean)

/** The `PackageInstaller` status codes of the answer to a committed session. Pure. */
object UpdateInstallStatus {
    fun isPending(status: Int): Boolean = status == PackageInstaller.STATUS_PENDING_USER_ACTION

    fun isSuccess(status: Int): Boolean = status == PackageInstaller.STATUS_SUCCESS

    /**
     * The failure behind [status], or null for success and for "the user has to confirm". A file is kept when the
     * problem is not the file's (the user said no, the phone blocked it, no room, too slow): another try can work.
     */
    fun failure(status: Int): InstallFailure? =
        when (status) {
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_PENDING_USER_ACTION -> null
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallFailure(InstallProblem.ABORTED, true)
            PackageInstaller.STATUS_FAILURE_BLOCKED -> InstallFailure(InstallProblem.BLOCKED, true)
            PackageInstaller.STATUS_FAILURE_STORAGE -> InstallFailure(InstallProblem.STORAGE, true)
            PackageInstaller.STATUS_FAILURE_TIMEOUT -> InstallFailure(InstallProblem.TIMEOUT, true)
            PackageInstaller.STATUS_FAILURE_INVALID -> InstallFailure(InstallProblem.INVALID, false)
            PackageInstaller.STATUS_FAILURE_CONFLICT -> InstallFailure(InstallProblem.CONFLICT, false)
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> InstallFailure(InstallProblem.INCOMPATIBLE, false)
            else -> InstallFailure(InstallProblem.OTHER, false)
        }
}

/** Small private state the install flow needs across a process restart: the code being installed. */
object UpdateStore {
    private const val FILE = "update_state"
    private const val PENDING = "pending_code"
    private const val SESSION = "session_id"

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Written synchronously: the install may end the process a moment later. */
    fun markPending(context: Context, code: Long, session: Int) {
        prefs(context).edit().putLong(PENDING, code).putInt(SESSION, session).commit()
    }

    /** The code that was being installed, or 0. */
    fun pending(context: Context): Long = prefs(context).getLong(PENDING, 0L)

    fun session(context: Context): Int = prefs(context).getInt(SESSION, -1)

    fun clearPending(context: Context) {
        prefs(context).edit().remove(PENDING).remove(SESSION).commit()
    }

    /**
     * When a forced update with this `min` was first seen on this phone (milliseconds); written as [now] the first time and
     * whenever another `min` shows up, so a later forced update starts its own 30 days (SEC-09, [UpdateRules.FORCE_WINDOW_MS]).
     */
    fun forcedSince(context: Context, min: Long, now: Long): Long {
        val p = prefs(context)
        if (p.getLong(FORCED_MIN, -1L) == min) {
            val at = p.getLong(FORCED_SINCE, 0L)
            if (at > 0L) return at
        }
        p.edit().putLong(FORCED_MIN, min).putLong(FORCED_SINCE, now).apply()
        return now
    }

    private const val FORCED_MIN = "forced_min"
    private const val FORCED_SINCE = "forced_since"
}

/** The `PackageInstaller` session that installs the downloaded APK over the running app (UPDATE-CRASH.md 2.2). */
object UpdateInstaller {
    const val ACTION_STATUS = "com.auvalys.music.action.UPDATE_INSTALL_STATUS"

    /**
     * Writes [apk] (version [code]) into a new session and commits it; the answer goes to [UpdateInstallReceiver]. Returns the session
     * id. Older sessions of this app are abandoned first. Throws [IOException] or [SecurityException] when the session
     * cannot be made or written.
     */
    @Throws(IOException::class, SecurityException::class)
    fun commit(context: Context, apk: File, code: Long): Int {
        val installer = context.packageManager.packageInstaller
        for (old in installer.mySessions) runCatching { installer.abandonSession(old.sessionId) }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        // the system may install without asking when this app is the installer of the version it replaces (Android 12+)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("Auvalys.apk", 0L, apk.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                UpdateStore.markPending(context, code, id)
                session.commit(statusSender(context, id))
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            UpdateStore.clearPending(context)
            throw if (e is IOException || e is SecurityException) e else IOException("install session failed", e)
        }
        return id
    }

    /** True while the system still holds the session (it is gone after an install, a refusal or a timeout). */
    fun sessionAlive(context: Context, id: Int): Boolean =
        id >= 0 && runCatching { context.packageManager.packageInstaller.getSessionInfo(id) != null }.getOrDefault(false)

    fun abandon(context: Context, id: Int) {
        if (id >= 0) runCatching { context.packageManager.packageInstaller.abandonSession(id) }
    }

    private fun statusSender(context: Context, id: Int): IntentSender {
        val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_STATUS)
        // the system adds the status to the intent, so it has to be mutable (Android 12+); the target is this app's own receiver
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, id, intent, flags).intentSender
    }
}
