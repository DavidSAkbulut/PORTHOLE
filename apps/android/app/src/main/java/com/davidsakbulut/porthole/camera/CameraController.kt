package com.davidsakbulut.porthole.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.i18n.Localized
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Which lens streams to the PC; [wire] is what the agent sees. */
enum class Facing(val wire: String, @StringRes val label: Int) {
    FRONT("front", R.string.camera_front),
    BACK("back", R.string.camera_back);

    val selector: CameraSelector
        get() = if (this == FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    companion object {
        fun fromWire(value: String?): Facing? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * Streams the phone camera to the PC as JPEG frames and, while a screen is
 * open, shows the same picture on the phone. The camera has its own
 * lifecycle, so the PC can start it from any screen of the app.
 */
class CameraController(private val context: Context) {

    /**
     * Slow link (Bluetooth, about 0.2 MB/s): fewer, smaller frames. Wi-Fi and
     * USB carry the full stream.
     */
    @Volatile
    var lowBandwidth = false

    /** Called (on the analysis thread) when the camera keeps handing out empty pictures. */
    var onBlank: (() -> Unit)? = null
    private var blankRun = 0

    private val _frames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val frames: SharedFlow<ByteArray> = _frames

    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val preview = Preview.Builder().build()
    private var analysisExecutor: ExecutorService? = null
    private var provider: ProcessCameraProvider? = null
    private var lastFrameAt = 0L

    /** Front and back cameras present on this phone. */
    fun available(onResult: (Set<Facing>) -> Unit) {
        withProvider({ onResult(emptySet()) }) { p ->
            onResult(Facing.entries.filter { runCatching { p.hasCamera(it.selector) }.getOrDefault(false) }.toSet())
        }
    }

    /**
     * Opens [facing]; [onError] gets a readable reason when the camera cannot
     * start (missing lens, held by another app…). Main thread only.
     */
    fun start(facing: Facing, onStarted: () -> Unit, onError: (String) -> Unit) {
        withProvider({ onError(str(R.string.camera_service_failed, it)) }) { p ->
            if (!runCatching { p.hasCamera(facing.selector) }.getOrDefault(false)) {
                onError(str(R.string.camera_missing, str(facing.label)))
                return@withProvider
            }
            val executor = analysisExecutor ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                android.util.Size(STREAM_WIDTH, STREAM_HEIGHT),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build(),
                )
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { proxy -> proxy.use { encode(it) } }
            blankRun = 0
            try {
                p.unbindAll()
                owner.registry.currentState = Lifecycle.State.RESUMED
                p.bindToLifecycle(owner, facing.selector, preview, analysis)
                onStarted()
            } catch (e: Exception) {
                owner.registry.currentState = Lifecycle.State.CREATED
                onError(str(R.string.camera_open_failed, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun str(@StringRes id: Int, vararg args: Any): String = Localized.string(context, id, *args)

    fun stop() {
        provider?.unbindAll()
        if (owner.registry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            owner.registry.currentState = Lifecycle.State.CREATED
        }
    }

    /** Shows the live picture in a PreviewView; null detaches it. */
    fun attachPreview(surface: Preview.SurfaceProvider?) {
        preview.setSurfaceProvider(surface)
    }

    fun release() {
        stop()
        analysisExecutor?.shutdown()
        analysisExecutor = null
    }

    private fun withProvider(onFail: (String) -> Unit, block: (ProcessCameraProvider) -> Unit) {
        provider?.let { return block(it) }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching { future.get() }
                .onSuccess { provider = it; block(it) }
                .onFailure { onFail(it.message ?: it.javaClass.simpleName) }
        }, ContextCompat.getMainExecutor(context))
    }

    /**
     * Upright JPEG at most [MAX_FPS] times a second. The YUV planes are packed
     * by hand (row and pixel strides differ between phones) rather than going
     * through CameraX's RGBA converter, which gave a green picture on some
     * Xiaomi phones.
     */
    private fun encode(proxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val fps = if (lowBandwidth) SLOW_FPS else MAX_FPS
        if (now - lastFrameAt < 1000L / fps) return
        lastFrameAt = now
        val jpeg = runCatching {
            val planes = proxy.planes
            val raw = Nv21.fromPlanes(
                proxy.width, proxy.height,
                planes[0].buffer, planes[0].rowStride,
                planes[1].buffer, planes[2].buffer, planes[1].rowStride, planes[1].pixelStride,
            )
            if (raw.looksBlank()) {
                if (++blankRun == BLANK_FRAMES) onBlank?.invoke()
                return
            }
            blankRun = 0
            val upright = raw.rotated(proxy.imageInfo.rotationDegrees)
            ByteArrayOutputStream().use { out ->
                YuvImage(upright.data, ImageFormat.NV21, upright.width, upright.height, null)
                    .compressToJpeg(
                        Rect(0, 0, upright.width, upright.height),
                        if (lowBandwidth) SLOW_QUALITY else JPEG_QUALITY,
                        out,
                    )
                out.toByteArray()
            }
        }.getOrNull() ?: return
        _frames.tryEmit(jpeg)
    }

    private companion object {
        const val STREAM_WIDTH = 1280
        const val STREAM_HEIGHT = 960
        const val MAX_FPS = 20
        const val JPEG_QUALITY = 70
        const val SLOW_FPS = 4
        const val SLOW_QUALITY = 40
        /** About two seconds of empty pictures before the user hears about it. */
        const val BLANK_FRAMES = 30
    }
}
