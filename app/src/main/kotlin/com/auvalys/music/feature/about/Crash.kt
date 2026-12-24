package com.auvalys.music.feature.about

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.auvalys.music.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * The global crash handler (FEATURES 34.3): builds a text report and opens [CrashActivity] in its own process, then
 * ends the broken one. If anything goes wrong the system's own crash handling runs. Before the crash screen opens it
 * also writes a small scrubbed JSON report to `filesDir/crash/` (unless the user chose "never"); the crash screen (and,
 * with "always", the main process at its next start) sends it, only with the user's consent
 * (docs/spec/UPDATE-CRASH.md section 1).
 */
object CrashHandler {
    private const val EXTRA_REPORT = "report"
    private const val EXTRA_PENDING = "pending"

    fun install(context: Context) {
        val app = context.applicationContext
        // the crash screen's own process must not install it again (a crash there falls back to the system)
        if (processName(app).endsWith(":crash")) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val trace = error.stackTraceToString()
                val report = report(app, thread, error, trace)
                // the report that may be sent: its own try, so a failure here never keeps the crash screen from opening
                val pending = runCatching { writePending(app, thread, trace) }.getOrNull()
                val intent =
                    Intent(app, CrashActivity::class.java)
                        .putExtra(EXTRA_REPORT, report.take(200_000))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                if (pending != null) intent.putExtra(EXTRA_PENDING, pending.absolutePath)
                app.startActivity(intent)
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } catch (_: Throwable) {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    fun reportOf(intent: Intent?): String = intent?.getStringExtra(EXTRA_REPORT).orEmpty()

    /** The pending report file named by the crash intent, when it is one of ours (inside `filesDir/crash`) and still there. */
    internal fun pendingOf(intent: Intent?, filesDir: File): File? {
        val path = intent?.getStringExtra(EXTRA_PENDING) ?: return null
        val file = File(path)
        val inside = file.parentFile?.canonicalPath == CrashStore.dir(filesDir).canonicalPath
        return file.takeIf { inside && it.isFile }
    }

    private fun processName(context: Context): String {
        if (Build.VERSION.SDK_INT >= 28) return Application.getProcessName()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return am?.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName.orEmpty()
    }

    /** Writes the JSON report of this crash (nothing when the user chose "never"); returns its file. */
    private fun writePending(context: Context, thread: Thread, trace: String): File? {
        val files = context.filesDir
        if (CrashStore.readConsent(files) == CrashConsent.NEVER) return null
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val now = System.currentTimeMillis()
        val fields = CrashFields(versionCode(info), info?.versionName.orEmpty(), context.packageName, "${Build.MANUFACTURER} ${Build.MODEL}".trim(), Build.VERSION.SDK_INT, thread.name, now, trace)
        return CrashStore.writePending(files, CrashReport.json(fields), now)
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: android.content.pm.PackageInfo?): Long =
        if (Build.VERSION.SDK_INT >= 28) info?.longVersionCode ?: 0L else info?.versionCode?.toLong() ?: 0L

    private fun report(context: Context, thread: Thread, error: Throwable, trace: String): String {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val code = versionCode(info)
        val outOfMemory = generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(10).any { it is OutOfMemoryError }
        return buildString {
            appendLine("Auvalys crash report")
            appendLine(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()))
            appendLine()
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("App: ${info?.versionName} ($code)")
            val rt = Runtime.getRuntime()
            appendLine("Java heap: ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB used of ${rt.maxMemory() / 1048576} MB")
            appendLine("Native heap: ${Debug.getNativeHeapAllocatedSize() / 1048576} MB")
            if (!outOfMemory) {
                runCatching {
                    val threads = Thread.getAllStackTraces().keys
                    appendLine("Threads: ${threads.size} (${threads.take(6).joinToString { it.name }})")
                }
            }
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(trace)
        }
    }
}

/** What the crash screen shows about the send of the report. Lives as long as the `:crash` process, so turning the phone does not forget it. */
internal object CrashUi {
    enum class Send { NONE, SENDING, SENT, FAILED }

    var send by mutableStateOf(Send.NONE)

    /** A send is running now (one at a time). */
    @Volatile var busy = false
}

/** The crash screen ([CrashScreen]): the report to read and share, and the way back into the app. Runs in its own process and follows the phone's light / dark setting. */
class CrashActivity : ComponentActivity() {
    private var pending: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val report = CrashHandler.reportOf(intent).ifBlank { "Auvalys crash report\n(no details)" }
        // only the plain consent file and the report file are read here: DataStore and Room never open in this process
        // a copy of the app that is not recognised (docs/spec/SEAL.md) sends nothing: no question, no "sending" line; the
        // file stays where it is until it is old
        val file = runCatching { CrashHandler.pendingOf(intent, filesDir) }.getOrNull()?.takeIf { CrashHttp.transport() != null }
        pending = file
        val consent = runCatching { CrashStore.readConsent(filesDir) }.getOrDefault(CrashConsent.ALWAYS)
        if (file != null && consent == CrashConsent.ALWAYS) send(file, makeAlways = false)
        val askAtStart = file != null && consent == CrashConsent.ASK
        // the send is automatic and the user never chose it: the screen tells where to turn it off
        val autoNote = file != null && consent == CrashConsent.ALWAYS && runCatching { CrashStore.consentIsDefault(filesDir) }.getOrDefault(true)
        setContent {
            var ask by rememberSaveable { mutableStateOf(askAtStart) }
            CrashScreen(
                report,
                status = CrashUi.send,
                autoNote = autoNote,
                ask = ask,
                onAnswer = { answer ->
                    ask = false
                    val f = pending
                    if (f != null) {
                        when (answer) {
                            CrashAnswer.SEND -> send(f, makeAlways = false)
                            CrashAnswer.ALWAYS -> send(f, makeAlways = true)
                            CrashAnswer.NO -> {}
                        }
                    }
                },
                onRetry = { pending?.let { send(it, makeAlways = false) } },
                onClose = { finishAndRemoveTask() },
                onReopen = { reopen() },
                onShare = { share(report) },
            )
        }
    }

    /**
     * Sends the report on its own thread (never on the screen's): 8 s to connect, 10 s to read. A failure keeps the file.
     * [makeAlways] stores the consent "always" first.
     */
    private fun send(file: File, makeAlways: Boolean) {
        // a copy of the app that is not recognised has nothing to send with (the screen did not offer it either)
        val transport = CrashHttp.transport() ?: return
        if (CrashUi.busy) return
        CrashUi.busy = true
        CrashUi.send = CrashUi.Send.SENDING
        val dir = filesDir
        Thread(
            {
                try {
                    if (makeAlways) CrashStore.writeConsent(dir, CrashConsent.ALWAYS)
                    CrashUi.send =
                        when (CrashSender.send(file, System.currentTimeMillis(), transport)) {
                            CrashSendResult.SENT -> CrashUi.Send.SENT
                            CrashSendResult.SKIPPED -> CrashUi.Send.NONE
                            else -> CrashUi.Send.FAILED
                        }
                } catch (_: Throwable) {
                    CrashUi.send = CrashUi.Send.FAILED
                } finally {
                    CrashUi.busy = false
                }
            },
            "crash-send",
        ).start()
    }

    /** "Buka lagi": starts the app's launcher screen in a clean task, then ends this one. A failure only ends this screen. */
    private fun reopen() {
        runCatching { relaunchIntent(packageManager, packageName)?.let { startActivity(it) } }
        finishAndRemoveTask()
    }

    private fun share(report: String) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val sent =
            runCatching {
                val dir = File(cacheDir, "shared").apply { mkdirs() }
                val file = File(dir, "auvalys_crash_$stamp.txt").apply { writeText(report) }
                val uri = FileProvider.getUriForFile(this, LookFileProvider.authority(this), file)
                val send =
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, getString(R.string.look_crash_subject))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, getString(R.string.look_crash_chooser)))
            }.isSuccess
        if (!sent) {
            runCatching {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report).putExtra(Intent.EXTRA_SUBJECT, getString(R.string.look_crash_subject))
                startActivity(Intent.createChooser(send, getString(R.string.look_crash_chooser)))
            }
        }
    }
}

/** The intent that opens the app again from its icon, as a new task that replaces the old one (null when the system has none). */
internal fun relaunchIntent(packageManager: PackageManager, packageName: String): Intent? =
    packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

/** File sharing for this feature (its own class, so other features can declare their own provider). */
class LookFileProvider : FileProvider(R.xml.look_file_paths) {
    companion object {
        fun authority(context: Context) = "${context.packageName}.look.files"
    }
}
