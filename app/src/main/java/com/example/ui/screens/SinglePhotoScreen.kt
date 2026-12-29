package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.export.ShareHelper
import com.example.core.geometry.QualityProfile
import com.example.objectdetection.DetectedObject
import com.example.ui.SingleWorkspaceState
import com.example.ui.components.BrushMaskEditorCanvas
import com.example.ui.components.InteractiveDetectionOverlay
import com.example.ui.components.MetricChipBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.EmeraldTint
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeCyanOnDark
import com.example.ui.theme.ForgeCyanTint
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MoltenAmber
import com.example.ui.theme.MoltenAmberTint
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SteelSurface
import java.io.File

@Composable
fun SinglePhotoScreen(
    state: SingleWorkspaceState,
    onBack: () -> Unit,
    onProjectNameChange: (String) -> Unit,
    onImportUri: (android.net.Uri) -> Unit,
    onImportFile: (File) -> Unit,
    onLoadCalibration: () -> Unit,
    onPreviewModeChange: (Int) -> Unit,
    onSelectDetection: (DetectedObject) -> Unit,
    onBrushModeChange: (Boolean) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onBrushPoint: (Float, Float) -> Unit,
    onSyncMaskArtifacts: () -> Unit,
    onSmoothMask: () -> Unit,
    onRefineMaskEdges: () -> Unit,
    onResetMask: () -> Unit,
    onDepthStrengthChange: (Float) -> Unit,
    onBackInflationChange: (Float) -> Unit,
    onCloseBackToggle: (Boolean) -> Unit,
    onSmoothIterationsChange: (Int) -> Unit,
    onProfileChange: (QualityProfile) -> Unit,
    onStartReconstruction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onImportUri(uri) }

    val takePicture = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { ok ->
        if (ok) pendingCaptureFile?.let(onImportFile)
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            val (file, uri) = ShareHelper.createCameraCaptureUri(context, "single_${System.currentTimeMillis()}.jpg")
            pendingCaptureFile = file
            takePicture.launch(uri)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("single_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Single Photo to 3D", style = MaterialTheme.typography.titleLarge)
                Text("Offline depth & inferred shell", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
            }
            StatusPill("LOCAL", ForgeCyan, ForgeCyanTint)
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Preview Area
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    val srcBmp = state.sourceBitmap
                    if (srcBmp != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianBg,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(4f / 3f),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                when (state.previewMode) {
                                    0 -> InteractiveDetectionOverlay(
                                        sourceBitmap = srcBmp,
                                        detections = state.detections,
                                        selectedId = state.selectedDetectionId,
                                        onSelectDetection = onSelectDetection,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    1 -> {
                                        val ov = state.maskOverlayBitmap ?: state.intermediate?.maskPreview ?: srcBmp
                                        BrushMaskEditorCanvas(
                                            overlayBitmap = ov,
                                            brushEnabled = !state.isAnalyzing,
                                            onBrushPoint = onBrushPoint,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    2 -> {
                                        val cu = state.cutoutBitmap ?: srcBmp
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(SteelSurface.copy(alpha = 0.65f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Image(
                                                bitmap = cu.asImageBitmap(),
                                                contentDescription = "Transparent foreground cutout",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                    else -> {
                                        val dp = state.depthPreviewBitmap ?: state.intermediate?.depthPreview ?: srcBmp
                                        Image(
                                            bitmap = dp.asImageBitmap(),
                                            contentDescription = "Normalized local depth map",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                                if (state.isAnalyzing) {
                                    CircularProgressIndicator(color = ForgeCyan)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val tabs = listOf("Detect", "Mask Brush", "Cutout", "Depth")
                            items(tabs.size) { idx ->
                                FilterChip(
                                    selected = state.previewMode == idx,
                                    onClick = {
                                        if (idx == 2 || idx == 3) {
                                            onSyncMaskArtifacts()
                                        }
                                        onPreviewModeChange(idx)
                                    },
                                    label = { Text(tabs[idx]) },
                                    modifier = Modifier.testTag("single_preview_tab_$idx"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ForgeCyanTint,
                                        selectedLabelColor = ForgeCyan,
                                    ),
                                )
                            }
                        }

                        // Context controls for Detect tab
                        if (state.previewMode == 0 && state.detections.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Tap a box or chip to target subject (${state.detections.size} region${if (state.detections.size == 1) "" else "s"})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(state.detections, key = { it.id }) { det ->
                                    val selected = det.id == state.selectedDetectionId
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onSelectDetection(det) },
                                        label = {
                                            Text("${det.label} ${(det.confidence * 100).toInt()}%")
                                        },
                                        modifier = Modifier.testTag("detection_chip_${det.id}"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ForgeCyanTint,
                                            selectedLabelColor = ForgeCyan,
                                        ),
                                    )
                                }
                            }
                        }

                        // Interactive Brush & Refinement Controls for Mask tab
                        if (state.previewMode == 1 && state.segmentationMask != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilterChip(
                                    selected = state.brushModeAdd,
                                    onClick = { onBrushModeChange(true) },
                                    label = { Text("Add") },
                                    leadingIcon = { Icon(Icons.Filled.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.testTag("mask_brush_add_chip"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = EmeraldTint,
                                        selectedLabelColor = EmeraldVerified,
                                    ),
                                )
                                FilterChip(
                                    selected = !state.brushModeAdd,
                                    onClick = { onBrushModeChange(false) },
                                    label = { Text("Erase") },
                                    leadingIcon = { Icon(Icons.Filled.RemoveCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.testTag("mask_brush_erase_chip"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MoltenAmberTint,
                                        selectedLabelColor = MoltenAmber,
                                    ),
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = "FG ${(state.segmentationMask.foregroundRatio * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForgeCyan,
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Brush Radius", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                                Text("${(state.brushRadius * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                            }
                            Slider(
                                value = state.brushRadius,
                                onValueChange = onBrushRadiusChange,
                                valueRange = 0.03f..0.22f,
                                colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    OutlinedButton(
                                        onClick = onSmoothMask,
                                        modifier = Modifier.testTag("mask_smooth_btn"),
                                    ) {
                                        Icon(Icons.Filled.Brush, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Smooth")
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onRefineMaskEdges,
                                        modifier = Modifier.testTag("mask_refine_btn"),
                                    ) {
                                        Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Refine Edges")
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onResetMask,
                                        modifier = Modifier.testTag("mask_reset_btn"),
                                    ) {
                                        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Reset")
                                    }
                                }
                            }
                        }

                        // Depth confidence summary
                        if (state.previewMode == 3 && state.depthMap != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MetricChipBox(
                                    label = "Depth Engine",
                                    value = "Local Geo",
                                    accent = ForgeCyan,
                                    modifier = Modifier.weight(1f),
                                )
                                MetricChipBox(
                                    label = "Confidence",
                                    value = "${(state.depthMap.meanConfidence * 100).toInt()}%",
                                    accent = EmeraldVerified,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .background(SteelSurface, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.isAnalyzing) {
                                CircularProgressIndicator(color = ForgeCyan)
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, tint = ForgeCyan, modifier = Modifier.size(34.dp))
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Import a single clear object photo", style = MaterialTheme.typography.titleSmall)
                                    Text("Plain contrasting background gives the cleanest mask", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("single_pick_gallery_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = SteelSurface, contentColor = MaterialTheme.colorScheme.onSurface),
                        ) {
                            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Gallery")
                        }
                        Button(
                            onClick = {
                                val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    val (file, uri) = ShareHelper.createCameraCaptureUri(context, "single_${System.currentTimeMillis()}.jpg")
                                    pendingCaptureFile = file
                                    takePicture.launch(uri)
                                } else {
                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("single_camera_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = SteelSurface, contentColor = MaterialTheme.colorScheme.onSurface),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Camera")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onLoadCalibration,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("single_calibration_btn"),
                        border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.45f)),
                    ) {
                        Icon(Icons.Filled.Science, contentDescription = null, tint = ForgeCyan, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Load Calibration Sample", color = ForgeCyan)
                    }
                }
            }

            // Image Quality Report
            state.qualityReport?.let { q ->
                item {
                    StudioCard(modifier = Modifier.fillMaxWidth()) {
                        SectionHeader(
                            title = "Quality Diagnostics",
                            subtitle = "${q.width}×${q.height}px · FG ${state.intermediate?.foregroundCoveragePct?.toInt() ?: 0}%",
                            trailing = {
                                StatusPill(
                                    text = "SCORE ${q.overallScore.toInt()}",
                                    color = if (q.overallScore >= 60f) EmeraldVerified else MoltenAmber,
                                    backgroundColor = if (q.overallScore >= 60f) EmeraldTint else MoltenAmberTint,
                                    icon = if (q.overallScore >= 60f) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
                                )
                            },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            MetricChipBox("Sharpness", "${q.sharpnessScore.toInt()}", ForgeCyan, Modifier.weight(1f))
                            MetricChipBox("Exposure", "${q.brightnessScore.toInt()}", EmeraldVerified, Modifier.weight(1f))
                            MetricChipBox("Contrast", "${q.contrastScore.toInt()}", MoltenAmber, Modifier.weight(1f))
                        }
                        if (q.warnings.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            q.warnings.forEach { w ->
                                Text("• $w", style = MaterialTheme.typography.bodySmall, color = MoltenAmber)
                            }
                        }
                    }
                }
            }

            // Reconstruction Settings
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(
                        title = "Reconstruction Settings",
                        subtitle = state.settings.activeDepthEngine,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = state.projectName,
                        onValueChange = onProjectNameChange,
                        label = { Text("Project name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("single_project_name_input"),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Mesh Detail Profile", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(QualityProfile.entries) { prof ->
                            FilterChip(
                                selected = state.settings.profile == prof,
                                onClick = { onProfileChange(prof) },
                                label = { Text(prof.label) },
                                modifier = Modifier.testTag("single_profile_${prof.name.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ForgeCyanTint,
                                    selectedLabelColor = ForgeCyan,
                                ),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Depth Relief Strength", style = MaterialTheme.typography.bodySmall)
                        Text(String.format("%.2fx", state.settings.depthStrength), style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                    }
                    Slider(
                        value = state.settings.depthStrength,
                        onValueChange = onDepthStrengthChange,
                        valueRange = 0.25f..1.35f,
                        colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Infer Hidden Back Shell", style = MaterialTheme.typography.bodyMedium)
                            Text("Closes geometry; flagged amber in confidence view", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                        }
                        Switch(checked = state.settings.closeBackGeometry, onCheckedChange = onCloseBackToggle)
                    }
                    if (state.settings.closeBackGeometry) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Inferred Back Thickness", style = MaterialTheme.typography.bodySmall)
                            Text("${(state.settings.backInflation * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MoltenAmber)
                        }
                        Slider(
                            value = state.settings.backInflation,
                            onValueChange = onBackInflationChange,
                            valueRange = 0.15f..1.0f,
                            colors = SliderDefaults.colors(thumbColor = MoltenAmber, activeTrackColor = MoltenAmber),
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Taubin Smoothing Passes", style = MaterialTheme.typography.bodySmall)
                        Text("${state.settings.smoothIterations}", style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                    }
                    Slider(
                        value = state.settings.smoothIterations.toFloat(),
                        onValueChange = { onSmoothIterationsChange(it.toInt()) },
                        valueRange = 0f..5f,
                        steps = 4,
                        colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                    )
                }
            }

            item {
                Surface(
                    color = MoltenAmberTint,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MoltenAmber.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = "Honest Geometry Notice: Single-photo mode can only photograph the front view. Hidden sides & back are inferred from the silhouette using local geometric depth.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MoltenAmber,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        // Bottom CTA
        Surface(
            color = ObsidianBg,
            border = BorderStroke(1.dp, HairlineBorder),
        ) {
            Button(
                onClick = onStartReconstruction,
                enabled = state.sourceBitmap != null && !state.isAnalyzing,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .height(52.dp)
                    .testTag("single_reconstruct_btn"),
                colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
            ) {
                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Build 3D Mesh Offline", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
