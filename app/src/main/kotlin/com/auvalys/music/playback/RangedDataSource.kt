package com.auvalys.music.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import kotlin.math.min

/**
 * Reads googlevideo streams in bounded 1 MiB ranges presented as one continuous stream (FEATURES 14.15): unbounded
 * requests are throttled by YouTube. A range that answers with HTML, JSON or text, or starts at the wrong byte, is
 * refused. Other hosts pass straight through.
 */
@OptIn(UnstableApi::class)
class RangedDataSource(private val http: HttpDataSource) : DataSource {
    class Factory(private val http: HttpDataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = RangedDataSource(http.createDataSource())
    }

    /** The server answered a range with something that is not audio, or from the wrong place. */
    class BadRangeException(message: String, spec: DataSpec) :
        HttpDataSource.HttpDataSourceException(message, spec, androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, HttpDataSource.HttpDataSourceException.TYPE_OPEN)

    private var ranged = false
    private var spec: DataSpec? = null
    private var pos = 0L
    /** Absolute end (exclusive) of what was asked for, or unknown. */
    private var end = C.LENGTH_UNSET.toLong()
    private var total = C.LENGTH_UNSET.toLong()
    private var chunkLeft = 0L
    private var chunkRead = 0L
    private var chunkOpen = false

    override fun addTransferListener(transferListener: TransferListener) = http.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        ranged = dataSpec.uri.host?.endsWith("googlevideo.com") == true
        if (!ranged) return http.open(dataSpec)
        spec = dataSpec
        pos = dataSpec.position
        total = C.LENGTH_UNSET.toLong()
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.position + dataSpec.length else C.LENGTH_UNSET.toLong()
        openChunk()
        if (end == C.LENGTH_UNSET.toLong() && total != C.LENGTH_UNSET.toLong()) end = total
        return if (end == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else end - dataSpec.position
    }

    private fun openChunk() {
        val s = spec ?: throw IOException("not open")
        val want = if (end == C.LENGTH_UNSET.toLong()) CHUNK else min(CHUNK, end - pos)
        val sub = s.buildUpon().setPosition(pos).setLength(want).build()
        val got = http.open(sub)
        chunkOpen = true
        val headers = http.responseHeaders
        val type = header(headers, "Content-Type")?.lowercase()
        if (type != null && (type.startsWith("text/") || type.contains("json") || type.contains("html"))) {
            throw BadRangeException("range answered with $type", sub)
        }
        val range = header(headers, "Content-Range")
        if (range != null) {
            // "bytes 1048576-2097151/4812345"
            val body = range.substringAfter("bytes ").trim()
            val start = body.substringBefore('-').trim().toLongOrNull()
            if (start != null && start != pos) throw BadRangeException("range starts at $start instead of $pos", sub)
            body.substringAfter('/').trim().toLongOrNull()?.let { total = it }
        }
        chunkLeft = if (got != C.LENGTH_UNSET.toLong()) got else want
        chunkRead = 0
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!ranged) return http.read(buffer, offset, length)
        if (length == 0) return 0
        if (end != C.LENGTH_UNSET.toLong() && pos >= end) return C.RESULT_END_OF_INPUT
        if (chunkLeft <= 0) {
            closeChunk()
            if (total != C.LENGTH_UNSET.toLong() && pos >= total) return C.RESULT_END_OF_INPUT
            openChunk()
        }
        val n = http.read(buffer, offset, min(length.toLong(), chunkLeft).toInt())
        if (n == C.RESULT_END_OF_INPUT) {
            // the server ended this range early: continue with the next range if more is expected
            val expectMore = (end != C.LENGTH_UNSET.toLong() && pos < end) || (total != C.LENGTH_UNSET.toLong() && pos < total)
            if (!expectMore) return C.RESULT_END_OF_INPUT
            if (chunkRead == 0L) {
                // a fresh range gave nothing at all: the stream was cut
                throw DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            }
            chunkLeft = 0
            return read(buffer, offset, length)
        }
        pos += n
        chunkLeft -= n
        chunkRead += n
        return n
    }

    private fun closeChunk() {
        if (chunkOpen) {
            chunkOpen = false
            http.close()
        }
    }

    override fun getUri(): Uri? = http.uri

    override fun getResponseHeaders(): Map<String, List<String>> = http.responseHeaders

    override fun close() {
        if (ranged) closeChunk() else http.close()
        spec = null
    }

    private fun header(headers: Map<String, List<String>>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    companion object {
        const val CHUNK = 1L shl 20
    }
}
