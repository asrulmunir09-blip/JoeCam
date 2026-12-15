package com.joecxers.cam

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.MediaStore
import android.view.OrientationEventListener
import android.view.Surface
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private enum class CaptureMode { VIDEO, PHOTO }

private enum class VideoQuality(val label: String, val quality: Quality) {
    HD("720p", Quality.HD),
    FHD("1080p", Quality.FHD),
    UHD("4K", Quality.UHD),
}

/** Kecepatan zoom: makin kecil kekakuan pegas, makin lambat dan "sinematik" gerakannya. */
private enum class ZoomSpeed(val label: String, val stiffness: Float) {
    SMOOTH("Halus", 40f),
    MEDIUM("Sedang", 120f),
    FAST("Cepat", 600f),
}

private const val MAX_ZOOM_CAP = 20f

// ---------------------------------------------------------------------------
// Izin
// ---------------------------------------------------------------------------

private fun Context.has(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@Composable
fun CameraScreen() {
    val context = LocalContext.current
    var cameraGranted by remember { mutableStateOf(context.has(Manifest.permission.CAMERA)) }
    var audioGranted by remember { mutableStateOf(context.has(Manifest.permission.RECORD_AUDIO)) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        cameraGranted = context.has(Manifest.permission.CAMERA)
        audioGranted = context.has(Manifest.permission.RECORD_AUDIO)
    }
    val permissions = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    LaunchedEffect(Unit) {
        if (!cameraGranted) launcher.launch(permissions)
    }

    if (cameraGranted) {
        CameraContent(audioGranted = audioGranted)
    } else {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Aplikasi butuh izin kamera", color = Color.White)
                Button(
                    onClick = { launcher.launch(permissions) },
                    modifier = Modifier.padding(top = 16.dp),
                ) { Text("Beri izin") }
            }
        }
    }
}

private suspend fun Context.awaitCameraProvider(): ProcessCameraProvider =
    suspendCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({ cont.resume(future.get()) }, ContextCompat.getMainExecutor(this))
    }

// ---------------------------------------------------------------------------
// Layar kamera
// ---------------------------------------------------------------------------

@SuppressLint("MissingPermission")
@Composable
private fun CameraContent(audioGranted: Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    // --- state UI ---
    var lens by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var mode by remember { mutableStateOf(CaptureMode.VIDEO) }
    var quality by remember { mutableStateOf(VideoQuality.FHD) }
    var stabilizeOn by remember { mutableStateOf(true) }
    var stabilizeSupported by remember { mutableStateOf(false) }
    var stabilizeActive by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var gridOn by remember { mutableStateOf(false) }
    var zoomSpeed by remember { mutableStateOf(ZoomSpeed.SMOOTH) }

    // --- objek kamera ---
    var camera by remember { mutableStateOf<Camera?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var deviceRotation by remember { mutableIntStateOf(Surface.ROTATION_0) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }

    // --- zoom ---
    var zoomMin by remember { mutableFloatStateOf(1f) }
    var zoomMax by remember { mutableFloatStateOf(1f) }
    val zoom = remember { Animatable(1f) }
    var dragT by remember { mutableStateOf<Float?>(null) }

    // Arah perangkat -> rotasi video/foto (UI sendiri dikunci portrait)
    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                deviceRotation = when (orientation) {
                    in 45..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }

    // Pasang use case kamera setiap lensa / kualitas / stabilisasi berubah
    LaunchedEffect(lens, quality, stabilizeOn) {
        val provider = context.awaitCameraProvider()
        provider.unbindAll()

        val selector = CameraSelector.Builder().requireLensFacing(lens).build()
        val info = selector.filter(provider.availableCameraInfos).firstOrNull()
        stabilizeSupported = info
            ?.let { Recorder.getVideoCapabilities(it).isStabilizationSupported }
            ?: false

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(quality.quality, Quality.FHD, Quality.HD).distinct(),
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
                )
            )
            .build()

        fun tryBind(stabilize: Boolean): Boolean = try {
            val vc = VideoCapture.Builder(recorder)
                .setVideoStabilizationEnabled(stabilize)
                .build()
            val ic = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .build()
            provider.unbindAll()
            camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, vc, ic)
            videoCapture = vc
            imageCapture = ic
            stabilizeActive = stabilize
            true
        } catch (e: Exception) {
            false
        }

        val wantStabilize = stabilizeOn && stabilizeSupported
        val bound = (wantStabilize && tryBind(true)) || tryBind(false)
        if (!bound) {
            Toast.makeText(context, "Kamera gagal dibuka", Toast.LENGTH_LONG).show()
            return@LaunchedEffect
        }

        camera?.let { c ->
            val zs = c.cameraInfo.zoomState.value
            val mn = zs?.minZoomRatio ?: 1f
            val mx = maxOf(mn, minOf(zs?.maxZoomRatio ?: 1f, MAX_ZOOM_CAP))
            zoomMin = mn
            zoomMax = mx
            zoom.snapTo(1f.coerceIn(mn, mx))
            torchOn = false
        }
    }

    // Terapkan nilai zoom animasi ke kamera di setiap frame
    LaunchedEffect(camera) {
        snapshotFlow { zoom.value }.collect { ratio ->
            camera?.cameraControl?.setZoomRatio(ratio.coerceIn(zoomMin, zoomMax))
        }
    }

    LaunchedEffect(torchOn, camera) {
        camera?.cameraControl?.enableTorch(torchOn)
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(900)
            focusPoint = null
        }
    }

    fun zoomToTarget(target: Float) {
        scope.launch {
            zoom.animateTo(
                target.coerceIn(zoomMin, zoomMax),
                spring(Spring.DampingRatioNoBouncy, zoomSpeed.stiffness),
            )
        }
    }

    fun startRecording() {
        val vc = videoCapture ?: return
        vc.targetRotation = deviceRotation
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "JoeCam_${timestamp()}")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/JoeCam")
        }
        val options = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        ).setContentValues(values).build()

        var pending = vc.output.prepareRecording(context, options)
        if (audioGranted) pending = pending.withAudioEnabled()

        elapsedSec = 0L
        recording = pending.start(mainExecutor) { event ->
            when (event) {
                is VideoRecordEvent.Start -> isRecording = true
                is VideoRecordEvent.Status ->
                    elapsedSec = event.recordingStats.recordedDurationNanos / 1_000_000_000L
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    recording = null
                    val msg = if (event.hasError()) {
                        "Rekaman gagal (kode ${event.error})"
                    } else {
                        "Video tersimpan di Movies/JoeCam"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
                else -> Unit
            }
        }
    }

    fun takePhoto() {
        val ic = imageCapture ?: return
        ic.targetRotation = deviceRotation
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "JoeCam_${timestamp()}")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/JoeCam")
        }
        val options = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values,
        ).build()
        ic.takePicture(
            options,
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    Toast.makeText(context, "Foto tersimpan di Pictures/JoeCam", Toast.LENGTH_SHORT).show()
                }

                override fun onError(exc: ImageCaptureException) {
                    Toast.makeText(context, "Foto gagal: ${exc.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    // -----------------------------------------------------------------------
    // Tampilan
    // -----------------------------------------------------------------------

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Lapisan gestur: ketuk = fokus, cubit = zoom
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(camera) {
                    detectTapGestures { offset ->
                        val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                        camera?.cameraControl?.startFocusAndMetering(
                            FocusMeteringAction.Builder(point).build()
                        )
                        focusPoint = offset
                    }
                }
                .pointerInput(zoomMin, zoomMax) {
                    detectTransformGestures { _, _, pinch, _ ->
                        if (pinch != 1f) {
                            scope.launch {
                                zoom.snapTo((zoom.value * pinch).coerceIn(zoomMin, zoomMax))
                            }
                        }
                    }
                }
        )

        if (gridOn) {
            Canvas(Modifier.fillMaxSize()) {
                val line = Color.White.copy(alpha = 0.35f)
                for (i in 1..2) {
                    val x = size.width * i / 3f
                    val y = size.height * i / 3f
                    drawLine(line, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5f)
                    drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5f)
                }
            }
        }

        focusPoint?.let { p ->
            val half = with(LocalDensity.current) { 36.dp.toPx() }
            Box(
                Modifier
                    .offset { IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()) }
                    .size(72.dp)
                    .border(2.dp, Color(0xFFFFC107), CircleShape)
            )
        }

        // --- bar atas ---
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(12.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            GlassChip("Lampu", active = torchOn) { torchOn = !torchOn }
            GlassChip("Grid", active = gridOn) { gridOn = !gridOn }
            GlassChip(
                text = if (stabilizeSupported) "Stabil" else "Stabil –",
                active = stabilizeActive,
                enabled = stabilizeSupported && !isRecording,
            ) { stabilizeOn = !stabilizeOn }
            GlassChip(quality.label, enabled = !isRecording && mode == CaptureMode.VIDEO) {
                quality = when (quality) {
                    VideoQuality.HD -> VideoQuality.FHD
                    VideoQuality.FHD -> VideoQuality.UHD
                    VideoQuality.UHD -> VideoQuality.HD
                }
            }
        }

        if (isRecording) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp)
                    .glass(RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFE53935))
                    )
                    Text(
                        text = "  %02d:%02d".format(Locale.US, elapsedSec / 60, elapsedSec % 60),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // --- kontrol bawah ---
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val presets = listOf(zoomMin.takeIf { it < 0.95f }, 1f, 2f, 3f, 5f, 10f)
                .filterNotNull()
                .filter { it in zoomMin..zoomMax }
                .distinct()

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { p ->
                    val active = kotlin.math.abs(zoom.value - p) < 0.05f
                    GlassChip(formatRatio(p), active = active) { zoomToTarget(p) }
                }
            }

            ZoomPill(
                ratio = zoom.value,
                zoomMin = zoomMin,
                zoomMax = zoomMax,
                dragT = dragT,
                onDrag = { t ->
                    dragT = t
                    zoomToTarget(tToRatio(t, zoomMin, zoomMax))
                },
                onDragEnd = { dragT = null },
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip("Video", active = mode == CaptureMode.VIDEO, enabled = !isRecording) {
                    mode = CaptureMode.VIDEO
                }
                GlassChip("Foto", active = mode == CaptureMode.PHOTO, enabled = !isRecording) {
                    mode = CaptureMode.PHOTO
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    GlassChip("Zoom: ${zoomSpeed.label}") {
                        zoomSpeed = when (zoomSpeed) {
                            ZoomSpeed.SMOOTH -> ZoomSpeed.MEDIUM
                            ZoomSpeed.MEDIUM -> ZoomSpeed.FAST
                            ZoomSpeed.FAST -> ZoomSpeed.SMOOTH
                        }
                    }
                }
                ShutterButton(mode = mode, recording = isRecording) {
                    when {
                        mode == CaptureMode.PHOTO -> takePhoto()
                        isRecording -> recording?.stop()
                        else -> startRecording()
                    }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    GlassChip("Balik", enabled = !isRecording) {
                        lens = if (lens == CameraSelector.LENS_FACING_BACK) {
                            CameraSelector.LENS_FACING_FRONT
                        } else {
                            CameraSelector.LENS_FACING_BACK
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Komponen
// ---------------------------------------------------------------------------

/** Pil geser untuk zoom: geser = zoom mengikuti dengan gerak pegas yang halus. */
@Composable
private fun ZoomPill(
    ratio: Float,
    zoomMin: Float,
    zoomMax: Float,
    dragT: Float?,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    var trackWidthPx by remember { mutableIntStateOf(0) }
    val pillWidth = 72.dp
    val pillWidthPx = with(LocalDensity.current) { pillWidth.toPx() }
    val t = dragT ?: ratioToT(ratio, zoomMin, zoomMax)
    val usable = (trackWidthPx - pillWidthPx).coerceAtLeast(0f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .glass(RoundedCornerShape(24.dp))
            .onSizeChanged { trackWidthPx = it.width }
            .pointerInput(zoomMin, zoomMax) {
                fun toT(x: Float): Float {
                    val span = (size.width - pillWidthPx).coerceAtLeast(1f)
                    return ((x - pillWidthPx / 2f) / span).coerceIn(0f, 1f)
                }
                detectHorizontalDragGestures(
                    onDragStart = { onDrag(toT(it.x)) },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                ) { change, _ ->
                    change.consume()
                    onDrag(toT(change.position.x))
                }
            }
            .pointerInput(zoomMin, zoomMax) {
                detectTapGestures { o ->
                    val span = (size.width - pillWidthPx).coerceAtLeast(1f)
                    onDrag(((o.x - pillWidthPx / 2f) / span).coerceIn(0f, 1f))
                    onDragEnd()
                }
            }
    ) {
        Box(
            Modifier
                .offset { IntOffset((usable * t).roundToInt(), 0) }
                .width(pillWidth)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = formatRatio(ratio),
                color = Color.Black,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ShutterButton(mode: CaptureMode, recording: Boolean, onClick: () -> Unit) {
    val innerColor = if (mode == CaptureMode.VIDEO) Color(0xFFE53935) else Color.White
    val innerSize by animateDpAsState(if (recording) 30.dp else 58.dp, label = "shutterSize")
    val corner by animateDpAsState(if (recording) 8.dp else 29.dp, label = "shutterCorner")

    Box(
        Modifier
            .size(78.dp)
            .clip(CircleShape)
            .border(4.dp, Color.White, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(corner))
                .background(innerColor)
        )
    }
}

@Composable
private fun GlassChip(
    text: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .glass(RoundedCornerShape(50))
            .background(if (active) Color(0xFFFFC107).copy(alpha = 0.40f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Gaya "kaca": gradasi putih transparan + garis tepi tipis. */
private fun Modifier.glass(shape: Shape): Modifier = this
    .clip(shape)
    .background(
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.08f))
        )
    )
    .border(1.dp, Color.White.copy(alpha = 0.28f), shape)

// ---------------------------------------------------------------------------
// Util
// ---------------------------------------------------------------------------

/** Zoom dipetakan eksponensial supaya geseran terasa merata (0.6x→1x sama "jauh"-nya dengan 5x→8x). */
private fun ratioToT(ratio: Float, min: Float, max: Float): Float =
    if (max <= min) 0f else (ln(ratio / min) / ln(max / min)).coerceIn(0f, 1f)

private fun tToRatio(t: Float, min: Float, max: Float): Float =
    if (max <= min) min else min * (max / min).pow(t)

private fun formatRatio(r: Float): String =
    if (kotlin.math.abs(r - r.roundToInt()) < 0.05f) "${r.roundToInt()}x"
    else String.format(Locale.US, "%.1fx", r)

private fun timestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
