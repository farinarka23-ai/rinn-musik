package com.auvalys.music.feature.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.auvalys.music.BuildConfig
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The periodic check that runs without the app on screen (UPDATE-CRASH.md 2.2): every 6 hours, only with a network, no
 * charging or idle requirement. It sends the same request as every other check (the package id, nothing else) and posts
 * "Pembaruan tersedia" once per new version code. Android decides the exact time (Doze and standby can delay it).
 */
class UpdateCheckJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        work =
            app.graph.scope.launch {
                try {
                    UpdateBackground.run(app)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.i("AuvalysUpdate", "background check failed: ${e.javaClass.simpleName}")
                } finally {
                    jobFinished(params, false)
                }
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        // a periodic job comes back at its next period by itself
        return false
    }
}

/** What the background check does, and the scheduling of it. */
object UpdateBackground {
    private const val TAG = "AuvalysUpdate"
    const val JOB_ID = 4201

    /** One check: posts the notification when it is due, otherwise nothing at all. */
    suspend fun run(context: Context) {
        val app = context.applicationContext
        val prefs = app.graph.prefs
        val enabled = withContext(Dispatchers.IO) { prefs.now(UpdatePrefs.Notify) }
        if (!enabled) {
            schedule(app, false)
            return
        }
        val result =
            withContext(Dispatchers.IO) {
                val http = app.graph.http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
                val base = Sealed.serverBase()
                val agent = Sealed.appAgent(BuildConfig.VERSION_NAME)
                // a copy that is not recognised asks nothing (SEAL.md); the periodic job simply finds nothing
                if (base == null || agent == null) CheckResult.Unavailable else UpdateApi(http, base, app.packageName, agent).check()
            }
        val manifest = (result as? CheckResult.Available)?.manifest ?: return
        val installed = UpdateController.installedCode(app)
        val last = withContext(Dispatchers.IO) { prefs.now(UpdatePrefs.NotifiedCode) }
        if (UpdateRules.shouldNotify(manifest.code, installed, last, enabled, UpdateNotifications.allowed(app), UpdateController.appVisible)) {
            UpdateNotifications.available(app, manifest)
            prefs.set(UpdatePrefs.NotifiedCode, UpdateRules.notifiedAfter(last, manifest.code))
        }
    }

    /** Schedules the periodic job when [enabled], cancels it otherwise. Does nothing when it is already scheduled right. */
    fun schedule(context: Context, enabled: Boolean) {
        val js = context.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) {
            js.cancel(JOB_ID)
            return
        }
        val pending = js.getPendingJob(JOB_ID)
        if (pending != null && pending.isPeriodic && pending.intervalMillis == UpdateRules.JOB_PERIOD_MS && pending.isPersisted) return
        val info =
            JobInfo.Builder(JOB_ID, ComponentName(context, UpdateCheckJob::class.java))
                .setPeriodic(UpdateRules.JOB_PERIOD_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
        runCatching { js.schedule(info) }.onFailure { Log.w(TAG, "background check not scheduled: ${it.javaClass.simpleName}") }
    }

    /**
     * App start housekeeping: the used APK and stale partial files go, a leftover "install pending" mark is cleared, and
     * the progress notification of a process that was killed mid-download disappears.
     */
    fun housekeeping(context: Context) {
        val app = context.applicationContext
        val installed = UpdateController.installedCode(app)
        val dir = UpdateController.updatesDir(app)
        val files = dir.listFiles().orEmpty().filter { it.isFile }
        val now = System.currentTimeMillis()
        val stale = UpdateRules.staleFiles(files.map { CacheEntry(it.name, it.lastModified()) }, now, installed)
        for (name in stale) File(dir, name).delete()
        if (UpdateStore.pending(app) in 1..installed) UpdateStore.clearPending(app)
        if (!UpdateController.state.value.let { it is UpdateState.Downloading || it is UpdateState.Working }) UpdateNotifications.cancel(app, UpdateNotifications.ID_PROGRESS)
    }
}

/**
 * `MY_PACKAGE_REPLACED`: the new version starts here after an update. When this app started that update (the code was
 * written down before the install), it posts "Auvalys sudah diperbarui". An update from elsewhere posts nothing.
 */
class UpdateReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = UpdateStore.pending(context)
        if (pending > 0L) {
            UpdateStore.clearPending(context)
            if (UpdateController.installedCode(context) >= pending) UpdateNotifications.updated(context, BuildConfig.VERSION_NAME)
        }
        runCatching { UpdateBackground.housekeeping(context) }
    }
}

/**
 * The answer of the system installer for the session this app committed (not exported: only the pending intent of this
 * app's own session reaches it). The work is done by [UpdateController].
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateInstaller.ACTION_STATUS) return
        UpdateController.onInstallStatus(context, intent)
    }
}
