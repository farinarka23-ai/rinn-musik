package com.auvalys.music.feature.poster.enhance

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The HD enhance of a small photo (FEATURES.md 22.13): the Real-ESRGAN "realesr-general-x4v3" super-resolution network
 * (Xintao Wang et al., BSD-3-Clause), run by ONNX Runtime on the phone's CPU, makes the photo four times as large and
 * removes compression blocks and noise; the result is then scaled to the size the poster needs. It ships packed
 * (assets/poster/realesr.aumn, see tools/enhance/pack_realesr.py) and is rebuilt into a float32 ONNX file once.
 *
 * The photo goes through in tiles of [TILE] x [TILE] input pixels that overlap by [PAD] on every side (the overlap is
 * cut away, so no seams), one at a time: memory stays at a few tens of MB whatever the photo, the progress is real,
 * and Batal stops it between tiles (and inside a tile through ONNX Runtime's terminate flag).
 */
object SuperResolution {
    private const val TAG = "AuvalysPoster"
    private const val ASSET = "poster/realesr.aumn"
    private const val MODEL_FILE = "realesr-general-x4v3-v1.onnx"
    const val SCALE = 4
    private const val TILE = 128
    private const val PAD = 10
    private const val CORE = TILE - 2 * PAD

    /** False when the inference library is not available on this phone. */
    val supported: Boolean by lazy {
        runCatching { OrtEnvironment.getEnvironment(); true }.getOrElse {
            Log.w(TAG, "ONNX Runtime not available for the enhance", it)
            false
        }
    }

    /** Lets a running enhance be stopped from another thread. */
    class Cancel {
        @Volatile var cancelled = false
            private set

        @Volatile internal var run: OrtSession.RunOptions? = null

        fun cancel() {
            cancelled = true
            runCatching { run?.setTerminate(true) }
        }
    }

    /**
     * [photo] four times as large through the network, then scaled to [outW] x [outH]. [progress] goes from 0 to 1.
     * Throws [CancellationException] when cancelled.
     */
    fun run(context: Context, photo: Bitmap, outW: Int, outH: Int, cancel: Cancel, progress: (Float) -> Unit): Bitmap {
        val t0 = SystemClock.elapsedRealtime()
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        val file = synchronized(this) { modelFile(context) }
        val env = OrtEnvironment.getEnvironment()
        val options =
            OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
            }
        val sw = photo.width
        val sh = photo.height
        val big = Bitmap.createBitmap(sw * SCALE, sh * SCALE, Bitmap.Config.ARGB_8888)
        val tilesX = (sw + CORE - 1) / CORE
        val tilesY = (sh + CORE - 1) / CORE
        val total = tilesX * tilesY
        var done = 0
        val tLoad = SystemClock.elapsedRealtime()
        env.createSession(file.absolutePath, options).use { session ->
            val loadMs = SystemClock.elapsedRealtime() - tLoad
            val plane = TILE * TILE
            val input = ByteBuffer.allocateDirect(4 * 3 * plane).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val src = IntArray(sw * min(sh, TILE))
            val outPlane = TILE * SCALE * TILE * SCALE
            val outArr = FloatArray(3 * outPlane)
            val rows = IntArray(CORE * SCALE * CORE * SCALE)
            val runOptions = OrtSession.RunOptions()
            cancel.run = runOptions
            val tRun = SystemClock.elapsedRealtime()
            for (ty in 0 until tilesY) {
                val y0 = ty * CORE
                // the tile's rows with the overlap, clamped at the photo's edges
                val top = y0 - PAD
                for (tx in 0 until tilesX) {
                    if (cancel.cancelled) throw CancellationException()
                    val x0 = tx * CORE
                    val left = x0 - PAD
                    // fill the input tile (edges repeat the photo's last pixels)
                    for (r in 0 until TILE) {
                        val yy = (top + r).coerceIn(0, sh - 1)
                        photo.getPixels(src, 0, sw, 0, yy, sw, 1)
                        for (c in 0 until TILE) {
                            val px = src[(left + c).coerceIn(0, sw - 1)]
                            val i = r * TILE + c
                            input.put(i, ((px shr 16) and 0xFF) / 255f)
                            input.put(plane + i, ((px shr 8) and 0xFF) / 255f)
                            input.put(2 * plane + i, (px and 0xFF) / 255f)
                        }
                    }
                    input.rewind()
                    OnnxTensor.createTensor(env, input, longArrayOf(1, 3, TILE.toLong(), TILE.toLong())).use { tensor ->
                        session.run(mapOf("input" to tensor), runOptions).use { result ->
                            if (cancel.cancelled) throw CancellationException()
                            val out = result.get(0) as OnnxTensor
                            val fb = out.floatBuffer
                            fb.get(outArr, 0, min(outArr.size, fb.remaining()))
                        }
                    }
                    // the tile's core, without the overlap, into the big picture
                    val cw = min(CORE, sw - x0) * SCALE
                    val ch = min(CORE, sh - y0) * SCALE
                    val ow = TILE * SCALE
                    for (r in 0 until ch) {
                        val sy = r + PAD * SCALE
                        for (c in 0 until cw) {
                            val i = sy * ow + c + PAD * SCALE
                            val red = (outArr[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
                            val green = (outArr[outPlane + i] * 255f + 0.5f).toInt().coerceIn(0, 255)
                            val blue = (outArr[2 * outPlane + i] * 255f + 0.5f).toInt().coerceIn(0, 255)
                            rows[r * cw + c] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
                        }
                    }
                    big.setPixels(rows, 0, cw, x0 * SCALE, y0 * SCALE, cw, ch)
                    done++
                    progress(0.97f * done / total)
                }
            }
            runOptions.close()
            cancel.run = null
            val runMs = SystemClock.elapsedRealtime() - tRun
            Log.i(TAG, "enhance HD network: ${sw}x$sh -> ${sw * SCALE}x${sh * SCALE} in $total tiles of $TILE px on $threads threads, ${runMs / max(1, total)} ms/tile, ${(runMs * 1_000_000.0 / (sw.toDouble() * sh)).roundToInt()} ms per megapixel, session $loadMs ms")
        }
        if (cancel.cancelled) {
            big.recycle()
            throw CancellationException()
        }
        val out = if (big.width == outW && big.height == outH) big else Bitmap.createScaledBitmap(big, outW, outH, true).also { if (it !== big) big.recycle() }
        progress(1f)
        Log.i(TAG, "enhance HD: ${sw}x$sh -> ${outW}x$outH in ${SystemClock.elapsedRealtime() - t0} ms")
        return out
    }

    /**
     * The network's input for a [w] x [h] photo shown [display] times its size: the photo itself, or smaller when it
     * has more than [maxPixels] (the time grows with the pixels). Null = the network is not worth it (a photo that is
     * not enlarged much).
     */
    fun inputSize(w: Int, h: Int, display: Float, maxPixels: Int): Pair<Int, Int>? {
        if (display < MIN_DISPLAY) return null
        val k = min(1f, sqrt(maxPixels / (w.toFloat() * h)))
        val iw = max(16, (w * k).roundToInt())
        val ih = max(16, (h * k).roundToInt())
        // after shrinking it must still be enlarged, else the plain photo is better
        if (display / k < MIN_DISPLAY) return null
        return iw to ih
    }

    /** Below this enlargement the photo already has enough pixels for the poster. */
    const val MIN_DISPLAY = 1.3f

    // ---- the model file ----------------------------------------------------------------------------------------

    /** The rebuilt float32 model in the app's private files; built from the packed asset the first time. */
    private fun modelFile(context: Context): File {
        val dir = File(context.noBackupFilesDir, "poster").apply { mkdirs() }
        val file = File(dir, MODEL_FILE)
        if (file.isFile && file.length() > 1_000_000) return file
        val tmp = File(dir, "$MODEL_FILE.part")
        context.assets.open(ASSET).use { raw ->
            val input = DataInputStream(raw.buffered(1 shl 16))
            val header = ByteArray(4)
            input.readFully(header)
            require(String(header, Charsets.US_ASCII) == "AUMN") { "not a packed model" }
            require(u32(input) == 1L) { "unknown model version" }
            val total = u32(input)
            val count = u32(input).toInt()
            class Packed(val offset: Long, val values: Int, val channels: Int, val bits: Int, val palette: FloatArray, val scales: FloatArray, val indices: ByteArray)
            val tensors = ArrayList<Packed>(count)
            repeat(count) {
                val offset = u32(input)
                val values = u32(input).toInt()
                val channels = u32(input).toInt()
                val bits = input.readUnsignedByte()
                val k = u16(input)
                val palette = FloatArray(k) { f32(input) }
                val scales = FloatArray(channels) { f32(input) }
                val indices = ByteArray((values * bits + 7) / 8)
                input.readFully(indices)
                tensors += Packed(offset, values, channels, bits, palette, scales, indices)
            }
            val skeletonLen = u32(input)
            BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { out ->
                val buf = ByteArray(1 shl 16)
                fun copy(n: Long) {
                    var left = n
                    while (left > 0) {
                        val chunk = min(left, buf.size.toLong()).toInt()
                        input.readFully(buf, 0, chunk)
                        out.write(buf, 0, chunk)
                        left -= chunk
                    }
                }
                var written = 0L
                var skeletonRead = 0L
                for (t in tensors) {
                    val gap = t.offset - written
                    copy(gap)
                    skeletonRead += gap
                    written += gap
                    val perChannel = t.values / t.channels
                    val bb = ByteBuffer.allocate(4 * 4096).order(ByteOrder.LITTLE_ENDIAN)
                    val mask = (1 shl t.bits) - 1
                    var bitPos = 0L
                    for (i in 0 until t.values) {
                        val byte = (bitPos ushr 3).toInt()
                        val shift = (bitPos and 7).toInt()
                        var v = (t.indices[byte].toInt() and 0xFF) ushr shift
                        if (shift + t.bits > 8 && byte + 1 < t.indices.size) v = v or ((t.indices[byte + 1].toInt() and 0xFF) shl (8 - shift))
                        bitPos += t.bits
                        bb.putFloat(t.palette[min(v and mask, t.palette.size - 1)] * t.scales[min(i / perChannel, t.channels - 1)])
                        if (!bb.hasRemaining()) {
                            out.write(bb.array(), 0, bb.position())
                            bb.clear()
                        }
                    }
                    out.write(bb.array(), 0, bb.position())
                    written += t.values * 4L
                }
                copy(skeletonLen - skeletonRead)
                written += skeletonLen - skeletonRead
                require(written == total) { "model size mismatch" }
            }
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        return file
    }

    private fun u32(i: DataInputStream): Long {
        val b = ByteArray(4)
        i.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
    }

    private fun u16(i: DataInputStream): Int {
        val b = ByteArray(2)
        i.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    }

    private fun f32(i: DataInputStream): Float {
        val b = ByteArray(4)
        i.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).float
    }
}
