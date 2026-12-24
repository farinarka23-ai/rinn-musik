package com.auvalys.music.feature.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.Source
import okio.Timeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** The download with its resume rules, against a faked server (no network). */
class UpdateDownloaderTest {
    private val dir: File = Files.createTempDirectory("upd-download").toFile()
    private val data = ByteArray(300_000) { (it * 31 + it / 251).toByte() }
    private val m = manifest(code = 549, size = data.size.toLong())
    private val requests = mutableListOf<Request>()
    private val progress = mutableListOf<Pair<Long, Long>>()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun client(server: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain -> chain.request().also { requests.add(it) }.let(server) }).build()

    private fun resp(r: Request, code: Int, body: ResponseBody, vararg headers: Pair<String, String>): Response =
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body).apply { headers.forEach { (k, v) -> header(k, v) } }.build()

    private fun bytesBody(b: ByteArray): ResponseBody = b.toResponseBody("application/vnd.android.package-archive".toMediaType())

    /** A server that honours Range requests. */
    private fun rangeServer(r: Request): Response {
        val range = r.header("Range")
        if (range == null) return resp(r, 200, bytesBody(data))
        val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
        return resp(r, 206, bytesBody(data.copyOfRange(from, data.size)), "Content-Range" to "bytes $from-${data.size - 1}/${data.size}")
    }

    /** The waits the downloader asked for (it never really sleeps in a test). */
    private val slept = mutableListOf<Long>()

    private fun download(c: OkHttpClient, free: Long = Long.MAX_VALUE) =
        runBlocking { UpdateDownloader(c, freeSpace = { free }, sleep = { slept.add(it) }).download(m, dir) { d, t -> progress.add(d to t) } }

    private fun done(o: DownloadOutcome): File = (o as DownloadOutcome.Done).file

    @Test
    fun aFreshDownloadWritesTheFileAndReportsProgress() {
        val file = done(download(client(::rangeServer)))
        assertEquals("Auvalys-549.apk", file.name)
        assertTrue(data.contentEquals(file.readBytes()))
        assertFalse("the partial file is gone", File(dir, "Auvalys-549.apk.part").exists())
        assertNull("no range for a fresh download", requests.single().header("Range"))
        assertEquals("ends at 100 %", data.size.toLong() to data.size.toLong(), progress.last())
        assertTrue("never above the total", progress.all { it.first in 0..it.second })
        assertEquals("never goes back", progress.map { it.first }, progress.map { it.first }.sorted())
    }

    @Test
    fun aPartialFileIsContinuedWithARange() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 120_000))
        val file = done(download(client(::rangeServer)))
        assertEquals("bytes=120000-", requests.single().header("Range"))
        assertTrue("the joined file is the whole file", data.contentEquals(file.readBytes()))
        assertEquals("starts where the partial file ended", 120_000L, progress.first().first)
    }

    @Test
    fun aServerThatIgnoresTheRangeStartsOver() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 50_000))
        val file = done(download(client { resp(it, 200, bytesBody(data)) }))
        assertEquals("bytes=50000-", requests.single().header("Range"))
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aRangeAnswerThatDoesNotFitStartsOverOnce() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 50_000))
        var n = 0
        val file =
            done(
                download(
                    client {
                        n++
                        if (n == 1) resp(it, 206, bytesBody(data.copyOfRange(10, data.size)), "Content-Range" to "bytes 10-${data.size - 1}/${data.size}") else rangeServer(it)
                    },
                ),
            )
        assertEquals(2, requests.size)
        assertNull("the second request is the whole file", requests[1].header("Range"))
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aRangeNotSatisfiableStartsOver() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 50_000))
        val file = done(download(client { if (it.header("Range") != null) resp(it, 416, bytesBody(ByteArray(0))) else rangeServer(it) }))
        assertEquals(2, requests.size)
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aCompletePartialFileIsJustRenamed() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data)
        val file = done(download(client { error("no request needed") }))
        assertTrue(requests.isEmpty())
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun anAlreadyFinishedFileIsNotDownloadedAgain() {
        File(dir, "Auvalys-549.apk").writeBytes(data)
        val file = done(download(client { error("no request needed") }))
        assertTrue(requests.isEmpty())
        assertEquals(data.size.toLong(), file.length())
        assertEquals(data.size.toLong() to data.size.toLong(), progress.last())
    }

    @Test
    fun aFinishedFileOfAnotherSizeIsReplaced() {
        File(dir, "Auvalys-549.apk").writeBytes(ByteArray(10))
        val file = done(download(client(::rangeServer)))
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aPartialFileBiggerThanTheRealOneStartsFresh() {
        File(dir, "Auvalys-549.apk.part").writeBytes(ByteArray(data.size + 5))
        val file = done(download(client(::rangeServer)))
        assertNull(requests.single().header("Range"))
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aDroppedConnectionKeepsThePartialFileForTheNextTry() {
        val cut = 100_000
        val outcome = download(client { resp(it, 200, brokenBody(data, cut)) })
        assertEquals(DownloadProblem.NETWORK, (outcome as DownloadOutcome.Failed).problem)
        val part = File(dir, "Auvalys-549.apk.part")
        assertEquals("what arrived is kept", cut.toLong(), part.length())
        assertFalse(File(dir, "Auvalys-549.apk").exists())
        // and the next try continues from there
        requests.clear()
        val file = done(download(client(::rangeServer)))
        assertEquals("bytes=$cut-", requests.single().header("Range"))
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aServerThatClosesEarlyWithoutAnErrorIsANetworkProblem() {
        val outcome = download(client { resp(it, 200, shortBody(data, 1000)) })
        assertEquals(DownloadProblem.NETWORK, (outcome as DownloadOutcome.Failed).problem)
        assertEquals(1000L, File(dir, "Auvalys-549.apk.part").length())
    }

    @Test
    fun theStatusCodesBecomeShortProblems() {
        fun problem(code: Int): DownloadProblem = (download(client { resp(it, code, bytesBody(ByteArray(0))) }) as DownloadOutcome.Failed).problem
        assertEquals(DownloadProblem.BUSY, problem(503))
        assertEquals(DownloadProblem.RATE_LIMITED, problem(429))
        assertEquals(DownloadProblem.GONE, problem(404))
        assertEquals(DownloadProblem.GONE, problem(410))
        assertEquals(DownloadProblem.SERVER, problem(500))
    }

    @Test
    fun theDailyLimitIsNotRetriedAndKeepsThePartialFile() {
        val part = File(dir, "Auvalys-549.apk.part")
        part.writeBytes(data.copyOfRange(0, 70_000))
        val outcome = download(client { resp(it, 429, bytesBody(ByteArray(0)), "Retry-After" to "3600") })
        assertEquals(DownloadProblem.RATE_LIMITED, (outcome as DownloadOutcome.Failed).problem)
        assertEquals("one request, no retry storm", 1, requests.size)
        assertTrue("no waiting either", slept.isEmpty())
        assertEquals("what was downloaded is kept", 70_000L, part.length())
    }

    @Test
    fun aBusyServerIsWaitedOutOnceAndThenTheDownloadContinues() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 70_000))
        var n = 0
        val file = done(download(client { if (++n == 1) resp(it, 503, bytesBody(ByteArray(0)), "Retry-After" to "7") else rangeServer(it) }))
        assertEquals("waited the seconds the server asked", listOf(7_000L), slept)
        assertEquals("one busy answer and one retry", 2, requests.size)
        assertEquals("the retry is the same single range request", listOf("bytes=70000-", "bytes=70000-"), requests.map { it.header("Range") })
        assertTrue(data.contentEquals(file.readBytes()))
    }

    @Test
    fun aBusyServerThatStaysBusyFailsAfterTheOneRetry() {
        val part = File(dir, "Auvalys-549.apk.part")
        part.writeBytes(data.copyOfRange(0, 70_000))
        val outcome = download(client { resp(it, 503, bytesBody(ByteArray(0)), "Retry-After" to "30") })
        assertEquals(DownloadProblem.BUSY, (outcome as DownloadOutcome.Failed).problem)
        assertEquals("exactly two requests", 2, requests.size)
        assertEquals("waited once", listOf(30_000L), slept)
        assertEquals("the partial file is kept", 70_000L, part.length())
    }

    @Test
    fun aBusyAnswerWithoutRetryAfterWaitsThirtySeconds() {
        var n = 0
        done(download(client { if (++n == 1) resp(it, 503, bytesBody(ByteArray(0))) else rangeServer(it) }))
        assertEquals(listOf(30_000L), slept)
    }

    @Test
    fun theDailyLimitAfterTheBusyWaitStopsTheRetries() {
        var n = 0
        val outcome = download(client { if (++n == 1) resp(it, 503, bytesBody(ByteArray(0)), "Retry-After" to "5") else resp(it, 429, bytesBody(ByteArray(0))) })
        assertEquals(DownloadProblem.RATE_LIMITED, (outcome as DownloadOutcome.Failed).problem)
        assertEquals(2, requests.size)
    }

    @Test
    fun aResumeIsOneRangeRequestNeverManySmallOnes() {
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 200_000))
        done(download(client(::rangeServer)))
        assertEquals(1, requests.size)
        assertEquals("bytes=200000-", requests.single().header("Range"))
    }

    @Test
    fun aDownloadAsksAtMostThreeTimesWhateverTheServerSays() {
        // a bad range answer (restart) and then a busy answer (one wait): never more than 3 requests for one tap
        File(dir, "Auvalys-549.apk.part").writeBytes(data.copyOfRange(0, 50_000))
        var n = 0
        val outcome =
            download(
                client {
                    when (++n) {
                        1 -> resp(it, 416, bytesBody(ByteArray(0)))
                        else -> resp(it, 503, bytesBody(ByteArray(0)), "Retry-After" to "1")
                    }
                },
            )
        assertEquals(DownloadProblem.BUSY, (outcome as DownloadOutcome.Failed).problem)
        assertEquals(3, requests.size)
    }

    @Test
    fun noRoomIsRefusedBeforeAnyRequest() {
        val outcome = download(client { error("must not be asked") }, free = 1_000)
        assertEquals(DownloadProblem.SPACE, (outcome as DownloadOutcome.Failed).problem)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun aServerSendingMoreThanTheManifestSaysIsRefusedAndDeleted() {
        val outcome = download(client { resp(it, 200, chunkedBody(data + ByteArray(10))) })
        assertEquals(DownloadProblem.SERVER, (outcome as DownloadOutcome.Failed).problem)
        assertFalse(File(dir, "Auvalys-549.apk.part").exists())
    }

    @Test
    fun aWholeFileOfAnotherLengthIsRefusedAtOnce() {
        val outcome = download(client { resp(it, 200, bytesBody(data.copyOfRange(0, 1000))) })
        assertEquals(DownloadProblem.SERVER, (outcome as DownloadOutcome.Failed).problem)
    }

    @Test
    fun cancellingStopsTheTransferAndKeepsWhatArrived() {
        var thrown: Throwable? = null
        val part = File(dir, "Auvalys-549.apk.part")
        runBlocking {
            val job =
                launch {
                    try {
                        UpdateDownloader(client { resp(it, 200, slowBody()) }, freeSpace = { Long.MAX_VALUE }).download(m, dir) { _, _ -> }
                    } catch (e: CancellationException) {
                        thrown = e
                        throw e
                    }
                }
            withTimeout(10_000) { while (part.length() < 1000) delay(10) }
            job.cancel()
            job.join()
        }
        // a cancelled call is the coroutine's cancellation, never reported as a network problem
        assertTrue("a CancellationException came out", thrown is CancellationException)
        assertTrue("what arrived is kept for the next try", part.length() in 1000 until data.size.toLong())
        assertFalse(File(dir, "Auvalys-549.apk").exists())
    }

    // bodies ---------------------------------------------------------------------------------------------------------------

    /** A body of the right length whose connection fails after [cut] bytes. */
    private fun brokenBody(all: ByteArray, cut: Int): ResponseBody =
        object : ResponseBody() {
            override fun contentType() = null

            override fun contentLength() = all.size.toLong()

            override fun source(): BufferedSource =
                object : Source {
                    var sent = 0

                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (sent >= cut) throw IOException("connection reset")
                        val n = minOf(byteCount.toInt(), cut - sent, 8192)
                        sink.write(all, sent, n)
                        sent += n
                        return n.toLong()
                    }

                    override fun timeout() = Timeout.NONE

                    override fun close() {}
                }.buffer()
        }

    /** A body that says it has everything but ends after [n] bytes. */
    private fun shortBody(all: ByteArray, n: Int): ResponseBody =
        object : ResponseBody() {
            override fun contentType() = null

            override fun contentLength() = all.size.toLong()

            override fun source(): BufferedSource = Buffer().write(all, 0, n)
        }

    /** A body that does not say how long it is (like a chunked answer). */
    private fun chunkedBody(all: ByteArray): ResponseBody =
        object : ResponseBody() {
            override fun contentType() = null

            override fun contentLength() = -1L

            override fun source(): BufferedSource = Buffer().write(all)
        }

    /** A body that never delivers anything more after the first bytes: it waits (a stalled connection). */
    private fun slowBody(): ResponseBody =
        object : ResponseBody() {
            override fun contentType() = null

            override fun contentLength() = data.size.toLong()

            override fun source(): BufferedSource =
                object : Source {
                    var first = true

                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (first) {
                            first = false
                            sink.write(data, 0, 1000)
                            return 1000
                        }
                        Thread.sleep(20)
                        sink.write(data, 1000, 1)
                        return 1
                    }

                    override fun timeout() = Timeout.NONE

                    override fun close() {}
                }.buffer()
        }
}
