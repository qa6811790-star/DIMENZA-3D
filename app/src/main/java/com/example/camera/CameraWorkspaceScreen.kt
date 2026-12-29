package com.example.camera

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.ui.components.StatusPill
import com.example.ui.theme.EmeraldTint
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeCyanOnDark
import com.example.ui.theme.ForgeCyanTint
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MoltenAmber
import com.example.ui.theme.MoltenAmberTint
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBg
import java.io.File

/**
 * Full CameraX live capture workspace for single-photo and multi-angle photogrammetry shots.
 * Supports lens switching, flash mode, tap-to-focus, exposure slider, resolution profiles,
 * framing guidance reticle, and local JPEG saving.
 */
@Composable
fun CameraWorkspaceScreen(
    onBack: () -> Unit,
    onSendSinglePhoto: (File) -> Unit,
    onSendMultiPhotos: (List<File>) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var resPresetIdx by remember { mutableIntStateOf(1) } // 0=720p, 1=1080p, 2=Max
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var exposureValue by remember { mutableStateOf(0f) }
    var hasBackAndFront by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    val capturedFiles = remember { mutableStateListOf<File>() }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPerm = granted
        if (!granted) {
            onNotify("Camera permission denied — use Gallery Import instead.")
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(hasCameraPerm, lensFacing, flashMode, resPresetIdx, lifecycleOwner) {
        var providerRef: ProcessCameraProvider? = null
        if (hasCameraPerm) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    val provider = future.get()
                    providerRef = provider
                    val hasBack = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    val hasFront = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    hasBackAndFront = hasBack && hasFront

                    if (!hasBack && !hasFront) {
                        cameraError = "No hardware camera detected on this device."
                        return@addListener
                    }

                    val targetFacing = when {
                        lensFacing == CameraSelector.LENS_FACING_FRONT && hasFront -> CameraSelector.LENS_FACING_FRONT
                        hasBack -> CameraSelector.LENS_FACING_BACK
                        else -> CameraSelector.LENS_FACING_FRONT
                    }
                    val selector = CameraSelector.Builder().requireLensFacing(targetFacing).build()

                    val preview = Preview.Builder().build().apply {
                        setSurfaceProvider(previewView.surfaceProvider)
                    }

                    val targetSize = when (resPresetIdx) {
                        0 -> Size(1280, 720)
                        1 -> Size(1920, 1080)
                        else -> Size(2560, 1920)
                    }
                    val resSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        )
                        .build()

                    val cap = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setFlashMode(flashMode)
                        .setResolutionSelector(resSelector)
                        .build()

                    provider.unbindAll()
                    val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview, cap)
                    activeCamera = cam
                    imageCapture = cap
                    cameraError = null
                    exposureValue = 0f

                    previewView.setOnTouchListener { v, event ->
                        if (event.action == MotionEvent.ACTION_UP) {
                            v.performClick()
                            val factory = previewView.meteringPointFactory
                            val point = factory.createPoint(event.x, event.y)
                            val action = FocusMeteringAction.Builder(point).build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                        true
                    }
                } catch (t: Throwable) {
                    cameraError = "Camera initialization error: ${t.message}"
                }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            try {
                providerRef?.unbindAll()
            } catch (_: Throwable) {
            }
        }
    }

    val flashIcon = when (flashMode) {
        ImageCapture.FLASH_MODE_ON -> Icons.Filled.FlashOn
        ImageCapture.FLASH_MODE_AUTO -> Icons.Filled.FlashAuto
        else -> Icons.Filled.FlashOff
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("camera_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Camera Workspace", style = MaterialTheme.typography.titleMedium)
                Text("Tap viewfinder to focus · CameraX local capture", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
            }
            IconButton(
                onClick = {
                    flashMode = when (flashMode) {
                        ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                        ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                        else -> ImageCapture.FLASH_MODE_OFF
                    }
                },
                modifier = Modifier.testTag("camera_flash_btn"),
            ) {
                Icon(flashIcon, contentDescription = "Flash mode", tint = if (flashMode == ImageCapture.FLASH_MODE_OFF) MutedSteel else MoltenAmber)
            }
            if (hasBackAndFront) {
                IconButton(
                    onClick = {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                            CameraSelector.LENS_FACING_FRONT
                        } else {
                            CameraSelector.LENS_FACING_BACK
                        }
                    },
                    modifier = Modifier.testTag("camera_switch_btn"),
                ) {
                    Icon(Icons.Filled.Cameraswitch, contentDescription = "Switch camera", tint = ForgeCyan)
                }
            }
        }

        // Viewfinder Area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (!hasCameraPerm) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Icon(Icons.Filled.PhotoCamera, contentDescription = null, tint = ForgeCyan, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Camera permission needed", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Grant camera access to capture multi-angle photographs directly into DIMENZA 3D projects.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
                    ) {
                        Text("Allow Camera")
                    }
                }
            } else if (cameraError != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, tint = MoltenAmber, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(cameraError.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MoltenAmber)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Use Gallery Import or load the Calibration Sample to run 3D reconstruction.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel,
                    )
                }
            } else {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

                // Multi-angle guidance reticle overlay with 8-sector orbit progress arc
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = minOf(size.width, size.height) * 0.34f
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val arcSize = androidx.compose.ui.geometry.Size(r * 2f, r * 2f)
                    val topLeft = Offset(cx - r, cy - r)
                    for (sector in 0 until 8) {
                        val filled = sector < capturedFiles.size.coerceAtMost(8)
                        drawArc(
                            color = if (filled) EmeraldVerified else ForgeCyan.copy(alpha = 0.28f),
                            startAngle = -90f + sector * 45f + 4f,
                            sweepAngle = 37f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = if (filled) 5.dp.toPx() else 2.dp.toPx()),
                        )
                    }
                    val tick = 14.dp.toPx()
                    drawLine(ForgeCyan, Offset(cx - tick, cy), Offset(cx + tick, cy), strokeWidth = 1.5.dp.toPx())
                    drawLine(ForgeCyan, Offset(cx, cy - tick), Offset(cx, cy + tick), strokeWidth = 1.5.dp.toPx())
                }

                // Angle guidance badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
                ) {
                    val suggestedDeg = (capturedFiles.size * 45) % 360
                    StatusPill(
                        text = if (capturedFiles.isEmpty()) "CENTER OBJECT · SHOT 1" else "ORBIT TO ~${suggestedDeg}° · ${capturedFiles.size} SAVED",
                        color = if (capturedFiles.size >= 6) EmeraldVerified else ForgeCyan,
                        backgroundColor = ObsidianBg.copy(alpha = 0.80f),
                    )
                }
            }
        }

        // Controls Dock
        Surface(
            color = GraphiteSurface,
            border = BorderStroke(1.dp, HairlineBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                // Resolution & Exposure Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("720p", "1080p", "Max").forEachIndexed { idx, label ->
                        FilterChip(
                            selected = resPresetIdx == idx,
                            onClick = { resPresetIdx = idx },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ForgeCyanTint,
                                selectedLabelColor = ForgeCyan,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("EV", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                }

                val expState = activeCamera?.cameraInfo?.exposureState
                if (expState != null && expState.isExposureCompensationSupported) {
                    val range = expState.exposureCompensationRange
                    Slider(
                        value = exposureValue,
                        onValueChange = { v ->
                            exposureValue = v
                            val idx = (v * range.upper).toInt().coerceIn(range.lower, range.upper)
                            activeCamera?.cameraControl?.setExposureCompensationIndex(idx)
                        },
                        valueRange = -1f..1f,
                        colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                    )
                }

                // Captured Shot Strip
                if (capturedFiles.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        items(capturedFiles, key = { it.absolutePath }) { f ->
                            AsyncImage(
                                model = f,
                                contentDescription = "Captured shot",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { capturedFiles.lastOrNull()?.let(onSendSinglePhoto) },
                        enabled = capturedFiles.isNotEmpty(),
                        modifier = Modifier.weight(1f).testTag("camera_send_single_btn"),
                    ) {
                        Text("Single 3D", style = MaterialTheme.typography.labelSmall)
                    }

                    // Shutter Button
                    Surface(
                        onClick = {
                            val cap = imageCapture ?: return@Surface
                            if (isCapturing) return@Surface
                            isCapturing = true
                            val dir = File(context.filesDir, "captures").apply { mkdirs() }
                            val file = File(dir, "dmz_${System.currentTimeMillis()}.jpg")
                            val opts = ImageCapture.OutputFileOptions.Builder(file).build()
                            cap.takePicture(
                                opts,
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                        isCapturing = false
                                        capturedFiles.add(file)
                                        onNotify("Saved shot #${capturedFiles.size} locally.")
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        isCapturing = false
                                        onNotify("Capture failed: ${exception.message}")
                                    }
                                },
                            )
                        },
                        enabled = hasCameraPerm && cameraError == null && imageCapture != null && !isCapturing,
                        shape = CircleShape,
                        color = ForgeCyan,
                        border = BorderStroke(3.dp, Color.White.copy(alpha = 0.85f)),
                        modifier = Modifier
                            .size(64.dp)
                            .testTag("camera_shutter_btn"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Capture photo", tint = ForgeCyanOnDark, modifier = Modifier.size(26.dp))
                        }
                    }

                    Button(
                        onClick = { onSendMultiPhotos(capturedFiles.toList()) },
                        enabled = capturedFiles.size >= 2,
                        colors = ButtonDefaults.buttonColors(containerColor = MoltenAmberTint, contentColor = MoltenAmber),
                        modifier = Modifier.weight(1f).testTag("camera_send_multi_btn"),
                    ) {
                        Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Multi (${capturedFiles.size})", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
