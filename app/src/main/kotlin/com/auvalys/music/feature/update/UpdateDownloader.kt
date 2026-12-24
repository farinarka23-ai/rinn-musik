package com.auvalys.music.feature.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Why a download stopped (the alert says one short thing for each; the partial file is kept except for [SERVER]). */
enum class DownloadProblem {
    NETWORK,

    /** `503 busy`, again after the one automatic retry. */
    BUSY,

    /** `429 rate_limited`: the server's downloads per day for this address are used up. */
    RATE_LIMITED,
    SPACE,
    GONE,
    SERVER,
}

sealed interface DownloadOutcome {
    /** [file] has every byte of the manifest's size; it is not verified yet. */
    class Done(val file: File) : DownloadOutcome

    class Failed(val problem: DownloadProblem) : DownloadOutcome
}

/**
 * Downloads the APK of a manifest to `<dir>/Auvalys-<code>.apk.part` and renames it to `Auvalys-<code>.apk` when it is
 * complete (UPDATE-CRASH.md 2.2). A partial file of the same code is continued with a `Range` request; a server that
 * answers the whole file again (or a bad range) makes it start over once. The client is injected, so tests fake the
 * server. Cancelling the coroutine cancels the call and keeps the partial file.
 */
class UpdateDownloader(
    private val client: Call.Factory,
    private val freeSpace: (File) -> Long = { it.usableSpace },
    private val clock: () -> Long = System::currentTimeMillis,
    /** The user agent (a sealed string, docs/spec/SEAL.md); null sends none, which OkHttp fills with its own. */
    private val agent: String? = null,
    /** The wait before the one retry after a "busy" answer (injected so tests do not wait). */
    private val sleep: suspend (millis: Long) -> Unit = { delay(it) },
) {
    private sealed interface Step {
        data object Done : Step

        /** Delete the partial file and ask for the whole file. */
        data object Restart : Step

        /** `503 busy`: the server asked to wait [seconds]. */
        class Busy(val seconds: Long) : Step

        class Fail(val problem: DownloadProblem) : Step
    }

    suspend fun download(manifest: UpdateManifest, dir: File, onProgress: (done: Long, total: Long) -> Unit): DownloadOutcome =
        withContext(Dispatchers.IO) {
            if (!dir.isDirectory && !dir.mkdirs()) return@withContext DownloadOutcome.Failed(DownloadProblem.SPACE)
            val finalFile = File(dir, UpdateRules.apkName(manifest.code))
            val part = File(dir, UpdateRules.partName(manifest.code))
            val total = manifest.size
            if (finalFile.isFile) {
                if (finalFile.length() == total) {
                    onProgress(total, total)
                    return@withContext DownloadOutcome.Done(finalFile)
                }
                finalFile.delete()
            }
            // every GET of the APK counts against the server's daily limit: at most one restart and one wait-and-retry
            var restarts = 0
            var busyRetries = 0
            while (true) {
                val plan = UpdateRules.resumePlan(if (part.isFile) part.length() else 0L, total)
                if (plan is ResumePlan.Complete) return@withContext finish(part, finalFile, total, onProgress)
                if (plan is ResumePlan.Fresh) part.delete()
                val offset = (plan as? ResumePlan.Resume)?.offset ?: 0L
                if (freeSpace(dir) < UpdateRules.spaceNeeded(total, offset)) return@withContext DownloadOutcome.Failed(DownloadProblem.SPACE)
                onProgress(offset, total)
                when (val step = transfer(manifest, part, offset, onProgress)) {
                    Step.Done -> return@withContext finish(part, finalFile, total, onProgress)
                    Step.Restart -> {
                        part.delete()
                        if (++restarts > 1) return@withContext DownloadOutcome.Failed(DownloadProblem.SERVER)
                    }
                    // 503 busy: wait as long as the server says, once, then ask again; the partial file stays
                    is Step.Busy -> {
                        if (++busyRetries > 1) return@withContext DownloadOutcome.Failed(DownloadProblem.BUSY)
                        sleep(step.seconds * 1000L)
                    }
                    is Step.Fail -> return@withContext DownloadOutcome.Failed(step.problem)
                }
            }
            // the loop only ends through a return
            @Suppress("UNREACHABLE_CODE")
            DownloadOutcome.Failed(DownloadProblem.SERVER)
        }

    private fun finish(part: File, finalFile: File, total: Long, onProgress: (Long, Long) -> Unit): DownloadOutcome {
        if (part.length() != total) {
            part.delete()
            return DownloadOutcome.Failed(DownloadProblem.SERVER)
        }
        if (finalFile.exists()) finalFile.delete()
        if (!part.renameTo(finalFile)) {
            try {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            } catch (e: IOException) {
                return DownloadOutcome.Failed(DownloadProblem.SPACE)
            }
        }
        onProgress(total, total)
        return DownloadOutcome.Done(finalFile)
    }

    private suspend fun transfer(manifest: UpdateManifest, part: File, offset: Long, onProgress: (Long, Long) -> Unit): Step =
        coroutineScope {
            val request =
                Request.Builder().url(manifest.url).get()
                    .apply { if (agent != null) header("User-Agent", agent) }
                    .apply { if (offset > 0) header("Range", UpdateRules.rangeHeader(offset)) }
                    .build()
            val call = client.newCall(request)
            // a read that is waiting for the network does not see a cancelled coroutine: this child, which is cancelled
            // with its parent at once, cancels the call and so ends the read
            val guard =
                launch(Dispatchers.Default) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
            try {
                call.execute().use { r ->
                    val body = r.body
                    return@coroutineScope when (r.code) {
                        200 -> {
                            // the whole file again: the server ignored the range (or none was asked)
                            val length = body?.contentLength() ?: -1L
                            if (body == null || (length >= 0 && length != manifest.size)) Step.Fail(DownloadProblem.SERVER) else write(body, part, 0L, false, manifest.size, onProgress)
                        }
                        206 -> {
                            if (body == null || offset <= 0 || !UpdateRules.rangeFits(UpdateRules.contentRange(r.header("Content-Range")), offset, manifest.size)) {
                                Step.Restart
                            } else {
                                write(body, part, offset, true, manifest.size, onProgress)
                            }
                        }
                        416 -> if (offset > 0) Step.Restart else Step.Fail(DownloadProblem.SERVER)
                        // the daily limit: no retry (another try would only be refused again); the partial file stays
                        429 -> Step.Fail(DownloadProblem.RATE_LIMITED)
                        503 -> Step.Busy(UpdateRules.retryAfterSeconds(r.header("Retry-After")))
                        404, 410 -> Step.Fail(DownloadProblem.GONE)
                        else -> Step.Fail(DownloadProblem.SERVER)
                    }
                }
            } catch (e: IOException) {
                // a cancelled call fails with an IOException: that is the coroutine's cancellation, not a network problem
                ensureActive()
                Step.Fail(if (isOutOfSpace(e)) DownloadProblem.SPACE else DownloadProblem.NETWORK)
            } finally {
                guard.cancel()
            }
        }

    private suspend fun write(body: ResponseBody, part: File, startAt: Long, append: Boolean, total: Long, onProgress: (Long, Long) -> Unit): Step {
        var done = startAt
        var overflow = false
        FileOutputStream(part, append).use { out ->
            val buffer = ByteArray(64 * 1024)
            var lastDone = done
            var lastAt = clock()
            body.byteStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (done + n > total) {
                        overflow = true
                        break
                    }
                    out.write(buffer, 0, n)
                    done += n
                    val now = clock()
                    if (UpdateRules.shouldReport(lastDone, lastAt, done, total, now)) {
                        onProgress(done, total)
                        lastDone = done
                        lastAt = now
                    }
                }
            }
            out.flush()
            runCatching { out.fd.sync() }
        }
        if (overflow) {
            part.delete()
            return Step.Fail(DownloadProblem.SERVER)
        }
        // the server closed early: the partial file stays for the next try
        return if (done == total) Step.Done else Step.Fail(DownloadProblem.NETWORK)
    }

    private fun isOutOfSpace(e: IOException): Boolean {
        val text = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" ")
        return text.contains("ENOSPC") || text.contains("No space left", ignoreCase = true)
    }
}
