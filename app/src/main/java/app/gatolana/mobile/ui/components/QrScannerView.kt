package app.gatolana.mobile.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM ZXing QR decoder operating on packed grayscale/luma bytes.
 * Requires no Google Play Services so it works reliably on Solana Seeker and Android Emulators.
 */
fun decodeQrFromLumaBytes(
    lumaBytes: ByteArray,
    width: Int,
    height: Int,
    reader: MultiFormatReader = createQrMultiFormatReader(),
): String? {
    if (width <= 0 || height <= 0 || lumaBytes.size < width * height) return null
    val source = PlanarYUVLuminanceSource(
        lumaBytes,
        width,
        height,
        0,
        0,
        width,
        height,
        false,
    )
    return try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: NotFoundException) {
        try {
            reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text
        } catch (_: NotFoundException) {
            null
        }
    } catch (_: Throwable) {
        null
    } finally {
        reader.reset()
    }
}

private fun createQrMultiFormatReader(): MultiFormatReader {
    return MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
    }
}

private fun extractPackedLuma(imageProxy: ImageProxy): ByteArray {
    val yPlane = imageProxy.planes[0]
    val buffer = yPlane.buffer
    val width = imageProxy.width
    val height = imageProxy.height
    val rowStride = yPlane.rowStride
    val pixelStride = yPlane.pixelStride
    val out = ByteArray(width * height)

    val rowBuffer = ByteArray(rowStride)
    buffer.rewind()
    var dstOffset = 0
    for (row in 0 until height) {
        val remaining = buffer.remaining()
        val toRead = minOf(rowStride, remaining)
        if (toRead <= 0) break
        buffer.get(rowBuffer, 0, toRead)
        if (pixelStride == 1) {
            val copyLen = minOf(width, toRead)
            System.arraycopy(rowBuffer, 0, out, dstOffset, copyLen)
        } else {
            var col = 0
            while (col < width && col * pixelStride < toRead) {
                out[dstOffset + col] = rowBuffer[col * pixelStride]
                col++
            }
        }
        dstOffset += width
    }
    return out
}

/**
 * QR scanner powered by CameraX + ZXing with manual paste fallback.
 * Immediately stops frame analysis after the first decoded QR to prevent duplicate triggers.
 */
@Composable
fun QrScannerView(
    onQrDecoded: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Scan QR",
    initialManualPayload: String = "",
) {
    val context = LocalContext.current
    val deliveredToCaller = remember { AtomicBoolean(false) }
    var isDecodeLocked by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    val deliverOnce: (String) -> Unit = remember(onQrDecoded) {
        { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty() && deliveredToCaller.compareAndSet(false, true)) {
                isDecodeLocked = true
                runCatching { boundCamera?.cameraControl?.enableTorch(false) }
                onQrDecoded(trimmed)
            }
        }
    }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var torchEnabled by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var manualPayload by rememberSaveable { mutableStateOf(initialManualPayload) }
    var manualError by remember { mutableStateOf<String?>(null) }
    var showInfoDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            cameraError = "Camera permission not granted. Paste a link or address below."
        } else {
            cameraError = null
        }
    }

    if (showInfoDialog) {
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            containerColor = SunlitPalette.Surface,
            title = {
                Text(
                    text = "QR verification",
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    text = "Supported QR payloads: Solana token mints, token platform URLs, solana: payment URIs, and Squads proposal URIs. Gatolana reads on-chain accounts directly before showing review details.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("Close", color = SunlitPalette.Action)
                }
            },
        )
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = SunlitPalette.Canvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showInfoDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = "QR info",
                            tint = SunlitPalette.TextSecondary,
                        )
                    }
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close scanner",
                            tint = SunlitPalette.TextPrimary,
                        )
                    }
                }
            }

            // Camera Preview Card
            SunlitCard(contentPaddingDp = 12) {
                if (hasCameraPermission && cameraError == null && !isDecodeLocked) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F172A)),
                    ) {
                        CameraXQrPreview(
                            modifier = Modifier.fillMaxSize(),
                            onCameraBound = { camera ->
                                boundCamera = camera
                                hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                            },
                            onCameraError = { message ->
                                cameraError = message
                            },
                            onQrDetected = { decoded ->
                                deliverOnce(decoded)
                            },
                        )

                        // Minimal reticle frame
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val side = minOf(size.width, size.height) * 0.64f
                            val left = (size.width - side) / 2f
                            val top = (size.height - side) / 2f
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.90f),
                                topLeft = Offset(left, top),
                                size = Size(side, side),
                                cornerRadius = CornerRadius(24f, 24f),
                                style = Stroke(width = 5f),
                            )
                        }

                        if (hasFlashUnit) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp),
                                shape = RoundedCornerShape(999.dp),
                                color = SunlitPalette.Surface.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, SunlitPalette.Border),
                            ) {
                                IconButton(
                                    onClick = {
                                        val next = !torchEnabled
                                        torchEnabled = next
                                        boundCamera?.cameraControl?.enableTorch(next)
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                        contentDescription = if (torchEnabled) "Disable flashlight" else "Enable flashlight",
                                        tint = if (torchEnabled) SunlitPalette.Action else SunlitPalette.TextPrimary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(10.dp),
                            shape = RoundedCornerShape(999.dp),
                            color = SunlitPalette.Surface.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, SunlitPalette.Border),
                        ) {
                            Text(
                                text = "Align QR code in frame",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = SunlitPalette.TextPrimary,
                                ),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SunlitPalette.SurfaceSubtle)
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CameraAlt,
                            contentDescription = null,
                            tint = SunlitPalette.Action,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = cameraError ?: "Camera permission required",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SunlitPalette.TextPrimary,
                        )
                        if (!hasCameraPermission) {
                            Button(
                                onClick = {
                                    permissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SunlitPalette.Action,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Allow camera")
                            }
                        } else {
                            OutlinedButton(
                                onClick = { cameraError = null },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                            ) {
                                Text("Retry camera", color = SunlitPalette.TextPrimary)
                            }
                        }
                    }
                }
            }

            // Manual input fallback
            SunlitCard {
                Text(
                    text = "Enter manually",
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedTextField(
                    value = manualPayload,
                    onValueChange = {
                        manualPayload = it
                        manualError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Mint address, URL, or URI") },
                    placeholder = {
                        Text(
                            text = "Mint, token URL, solana:, or gatolana://",
                            style = SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary),
                        )
                    },
                    textStyle = SunlitMonoStyle,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    isError = manualError != null,
                    supportingText = manualError?.let { err ->
                        { Text(err, color = SunlitPalette.Critical) }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SunlitPalette.Action,
                        unfocusedBorderColor = SunlitPalette.BorderStrong,
                        focusedContainerColor = SunlitPalette.Surface,
                        unfocusedContainerColor = SunlitPalette.Surface,
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val pasted = readClipboardText(context)
                            if (pasted != null) {
                                manualPayload = pasted
                                manualError = null
                            } else {
                                manualError = "Clipboard is empty."
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = null,
                            tint = SunlitPalette.TextPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Paste", color = SunlitPalette.TextPrimary)
                    }

                    Button(
                        onClick = {
                            val trimmed = manualPayload.trim()
                            if (trimmed.isBlank()) {
                                manualError = "Enter or paste a value first."
                            } else {
                                deliverOnce(trimmed)
                            }
                        },
                        modifier = Modifier.weight(1.4f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("Continue", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraXQrPreview(
    onCameraBound: (Camera) -> Unit,
    onCameraError: (String) -> Unit,
    onQrDetected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnQrDetected by rememberUpdatedState(onQrDetected)
    val currentOnCameraBound by rememberUpdatedState(onCameraBound)
    val currentOnCameraError by rememberUpdatedState(onCameraError)

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val deliveredOnce = remember { AtomicBoolean(false) }
    val isDisposed = remember { AtomicBoolean(false) }
    val cameraProviderHolder = remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val imageAnalysisHolder = remember { mutableStateOf<ImageAnalysis?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            deliveredOnce.set(true)
            runCatching { imageAnalysisHolder.value?.clearAnalyzer() }
            runCatching { cameraProviderHolder.value?.unbindAll() }
            analysisExecutor.shutdownNow()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            val previewView = PreviewView(viewContext).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }

            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            cameraProviderFuture.addListener(
                {
                    if (isDisposed.get() || deliveredOnce.get()) {
                        return@addListener
                    }
                    try {
                        val cameraProvider = cameraProviderFuture.get()
                        cameraProviderHolder.value = cameraProvider

                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        val reader = createQrMultiFormatReader()
                        val imageAnalysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { analysis ->
                                imageAnalysisHolder.value = analysis
                                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                    try {
                                        if (!isDisposed.get() && !deliveredOnce.get()) {
                                            val luma = extractPackedLuma(imageProxy)
                                            val decoded = decodeQrFromLumaBytes(
                                                lumaBytes = luma,
                                                width = imageProxy.width,
                                                height = imageProxy.height,
                                                reader = reader,
                                            )
                                            if (!decoded.isNullOrBlank() &&
                                                deliveredOnce.compareAndSet(false, true)
                                            ) {
                                                // Stop analyzing immediately so no duplicate frames fire
                                                runCatching { analysis.clearAnalyzer() }
                                                val payload = decoded.trim()
                                                mainHandler.post {
                                                    runCatching { cameraProvider.unbindAll() }
                                                    if (!isDisposed.get()) {
                                                        currentOnQrDetected(payload)
                                                    }
                                                }
                                            }
                                        }
                                    } finally {
                                        imageProxy.close()
                                    }
                                }
                            }

                        if (isDisposed.get() || deliveredOnce.get()) {
                            runCatching { imageAnalysis.clearAnalyzer() }
                            return@addListener
                        }
                        cameraProvider.unbindAll()
                        val camera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageAnalysis,
                        )
                        currentOnCameraBound(camera)
                    } catch (err: Throwable) {
                        if (!isDisposed.get()) {
                            currentOnCameraError(
                                "Camera preview unavailable (${err.message ?: "no back camera"}). Paste the QR payload below.",
                            )
                        }
                    }
                },
                ContextCompat.getMainExecutor(context),
            )
            previewView
        },
    )
}
