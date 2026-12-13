package com.davidsakbulut.porthole.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.davidsakbulut.porthole.ui.theme.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-screen camera that reads the QR code shown by the PC agent.
 * [onCode] returns true when the code was accepted (scanning then stops).
 */
@Composable
fun ScannerScreen(onCode: (String) -> Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraPreview(onCode)
            ScanOverlay()
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Outlined.PhotoCamera, null, tint = Teal500, modifier = Modifier.size(48.dp))
                Text(
                    stringResource(R.string.scan_permission),
                    color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center,
                )
                PrimaryButton(stringResource(R.string.scan_allow), Icons.Outlined.PhotoCamera, Modifier.fillMaxWidth()) {
                    launcher.launch(Manifest.permission.CAMERA)
                }
            }
        }
        Box(
            Modifier.statusBarsPadding().padding(16.dp).size(42.dp).clip(CircleShape)
                .background(Navy900.copy(alpha = 0.7f)).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close), tint = Color.White) }
    }
}

@Composable
private fun CameraPreview(onCode: (String) -> Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val currentOnCode by rememberUpdatedState(onCode)

    DisposableEffect(lifecycle) {
        val executor = Executors.newSingleThreadExecutor()
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val done = AtomicBoolean(false)
        val reader = MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
        }
        var lastRejected = 0L
        val mainExecutor = ContextCompat.getMainExecutor(context)

        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { image ->
                val text = if (done.get()) null else decode(reader, image)
                image.close()
                val now = System.currentTimeMillis()
                if (text != null && now - lastRejected > 2000) {
                    mainExecutor.execute {
                        if (!done.get()) {
                            if (currentOnCode(text)) done.set(true) else lastRejected = System.currentTimeMillis()
                        }
                    }
                }
            }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }
        }, mainExecutor)

        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            executor.shutdown()
        }
    }
    AndroidView({ previewView }, Modifier.fillMaxSize())
}

/** Decodes a QR code from the Y (luminance) plane of a camera frame. */
private fun decode(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer.also { it.rewind() }
    val data = ByteArray(buffer.remaining()).also(buffer::get)
    val rowStride = plane.rowStride
    val rows = data.size / rowStride
    if (rows < image.height) return null
    return runCatching {
        val source = PlanarYUVLuminanceSource(data, rowStride, image.height, 0, 0, image.width, image.height, false)
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    }.getOrNull().also { reader.reset() }
}

@Composable
private fun ScanOverlay() {
    val t = rememberInfiniteTransition(label = "scan")
    val line by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "line")
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val side = size.minDimension * 0.68f
            val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2.4f)
            drawRect(Color.Black.copy(alpha = 0.45f))
            drawRoundRect(Color.Transparent, topLeft, Size(side, side), CornerRadius(28f), blendMode = BlendMode.Clear)
            drawRoundRect(Teal500, topLeft, Size(side, side), CornerRadius(28f), style = Stroke(4.dp.toPx()))
            val y = topLeft.y + 16 + (side - 32) * line
            drawLine(Color(0xFFFB7185), Offset(topLeft.x + 20, y), Offset(topLeft.x + side - 20, y), strokeWidth = 3.dp.toPx())
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.scan_qr_on_pc), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.scan_body),
                color = Slate300, fontSize = 12.sp, textAlign = TextAlign.Center,
            )
        }
    }
}
