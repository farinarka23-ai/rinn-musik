package com.auvalys.music.feature.sync

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The built-in QR scanner: the back camera's preview with ZXing reading QR codes only (no sound, any orientation).
 * [onResult] gets each code it reads and answers whether it was accepted; a refused code lets scanning go on after a
 * short pause. [onCameraError] is called when no camera can be opened.
 */
@Composable
internal fun QrScanner(onResult: (String) -> Boolean, onCameraError: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var request by remember { mutableStateOf<SurfaceRequest?>(null) }
    val latestResult by rememberUpdatedState(onResult)
    val latestError by rememberUpdatedState(onCameraError)

    DisposableEffect(lifecycleOwner) {
        val main = Handler(Looper.getMainLooper())
        val busy = AtomicBoolean(false)
        val disposed = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        val preview = Preview.Builder().build().also { it.setSurfaceProvider { r -> request = r } }
        val analysis =
            ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build(),
                )
                .build()
        analysis.setAnalyzer(
            executor,
            QrAnalyzer { text ->
                if (busy.compareAndSet(false, true)) {
                    main.post {
                        if (disposed.get()) return@post
                        val accepted = runCatching { latestResult(text) }.getOrDefault(false)
                        if (!accepted) main.postDelayed({ busy.set(false) }, 1500)
                    }
                }
            },
        )
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (disposed.get()) return@addListener
                try {
                    val p = future.get()
                    provider = p
                    val selector =
                        when {
                            runCatching { p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false) -> CameraSelector.DEFAULT_BACK_CAMERA
                            runCatching { p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false) -> CameraSelector.DEFAULT_FRONT_CAMERA
                            else -> null
                        }
                    if (selector == null) {
                        latestError()
                    } else {
                        p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "camera failed: ${e.javaClass.simpleName}")
                    latestError()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            disposed.set(true)
            runCatching { provider?.unbind(preview, analysis) }
            analysis.clearAnalyzer()
            executor.shutdown()
            request = null
        }
    }

    Box(modifier.background(Color.Black)) {
        request?.let { CameraXViewfinder(surfaceRequest = it, modifier = Modifier.fillMaxSize()) }
    }
}

/** Reads QR codes from the brightness plane of each camera frame; tries the inverted picture too (dark-mode QR). */
private class QrAnalyzer(private val onFound: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)
    private var data = ByteArray(0)
    private var frame = 0

    override fun analyze(image: ImageProxy) {
        try {
            val plane = image.planes.firstOrNull() ?: return
            val width = image.width
            val height = image.height
            val stride = plane.rowStride
            val needed = stride * height
            if (data.size < needed) data = ByteArray(needed)
            val buffer = plane.buffer
            buffer.rewind()
            buffer.get(data, 0, minOf(buffer.remaining(), needed))
            val source = PlanarYUVLuminanceSource(data, stride, height, 0, 0, width, height, false)
            val text = decode(source) ?: if (frame++ % 2 == 1) decode(source.invert()) else null
            if (!text.isNullOrBlank()) onFound(text)
        } catch (_: Throwable) {
            // a bad frame is skipped
        } finally {
            image.close()
        }
    }

    private fun decode(source: LuminanceSource): String? =
        try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
}
