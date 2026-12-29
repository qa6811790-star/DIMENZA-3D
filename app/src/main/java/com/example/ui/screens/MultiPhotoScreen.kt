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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Science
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.export.ShareHelper
import com.example.core.geometry.QualityProfile
import com.example.ui.MultiWorkspaceState
import com.example.ui.components.CoverageDial
import com.example.ui.components.MetricChipBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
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
fun MultiPhotoScreen(
    state: MultiWorkspaceState,
    onBack: () -> Unit,
    onProjectNameChange: (String) -> Unit,
    onAddUris: (List<android.net.Uri>) -> Unit,
    onAddFile: (File) -> Unit,
    onLoadCalibrationSet: () -> Unit,
    onRemoveItem: (String) -> Unit,
    onClearItems: () -> Unit,
    onProfileChange: (QualityProfile) -> Unit,
    onSmoothChange: (Int) -> Unit,
    onOptimizeToggle: (Boolean) -> Unit,
    onAtlasToggle: (Boolean) -> Unit,
    onRenderMatchPair: suspend (Int) -> android.graphics.Bitmap?,
    onStartReconstruction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedPairIdx by remember { mutableStateOf<Int?>(null) }
    var matchPreviewBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(selectedPairIdx, state.analysis) {
        val idx = selectedPairIdx
        matchPreviewBmp = if (idx != null) onRenderMatchPair(idx) else null
    }
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }

    val multiPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 24),
    ) { uris -> if (uris.isNotEmpty()) onAddUris(uris) }

    val takePicture = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { ok -> if (ok) pendingCaptureFile?.let(onAddFile) }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            val (file, uri) = ShareHelper.createCameraCaptureUri(context, "multi_${System.currentTimeMillis()}.jpg")
            pendingCaptureFile = file
            takePicture.launch(uri)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("multi_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Multi-Photo Photogrammetry", style = MaterialTheme.typography.titleLarge)
                Text("SfM feature matching & visual-hull meshing", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
            }
            StatusPill("${state.items.size} VIEWS", MoltenAmber, MoltenAmberTint)
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Capture Guidance & Coverage Ring
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CoverageDial(
                            sectorOccupancy = state.analysis?.sectorOccupancy ?: BooleanArray(8),
                            coveragePercent = state.analysis?.coveragePercent ?: 0f,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Orbit Capture Guidance", style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Walk slowly in a ring around the object taking 6–12 overlapping photos (~30–45° apart) with steady lighting.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            if (state.isAnalyzing) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(color = ForgeCyan, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text("Matching keypoints…", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                                }
                            } else {
                                Text(
                                    text = "${state.analysis?.totalKeypoints ?: 0} keypoints · ${state.analysis?.coveredSectors ?: 0}/8 sectors",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ForgeCyan,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { multiPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier.weight(1f).testTag("multi_pick_gallery_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = SteelSurface, contentColor = MaterialTheme.colorScheme.onSurface),
                        ) {
                            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add Photos")
                        }
                        Button(
                            onClick = {
                                val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    val (file, uri) = ShareHelper.createCameraCaptureUri(context, "multi_${System.currentTimeMillis()}.jpg")
                                    pendingCaptureFile = file
                                    takePicture.launch(uri)
                                } else {
                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("multi_camera_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = SteelSurface, contentColor = MaterialTheme.colorScheme.onSurface),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Capture")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onLoadCalibrationSet,
                        modifier = Modifier.fillMaxWidth().testTag("multi_calibration_btn"),
                        border = BorderStroke(1.dp, MoltenAmber.copy(alpha = 0.55f)),
                    ) {
                        Icon(Icons.Filled.Science, contentDescription = null, tint = MoltenAmber, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Load 8-View Calibration Set", color = MoltenAmber)
                    }
                }
            }

            // Imported Photo Strip
            if (state.items.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Photo Set (${state.items.size})",
                        subtitle = "Avg sharpness ${state.analysis?.avgSharpness?.toInt() ?: 0}/100",
                        trailing = {
                            TextButton(onClick = onClearItems) {
                                Text("Clear All", color = MutedSteel)
                            }
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.items, key = { it.id }) { item ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SteelSurface,
                                border = BorderStroke(1.dp, HairlineBorder),
                                modifier = Modifier.size(width = 104.dp, height = 118.dp),
                            ) {
                                Box {
                                    Column(Modifier.fillMaxSize()) {
                                        if (item.thumbnail != null) {
                                            Image(
                                                bitmap = item.thumbnail.asImageBitmap(),
                                                contentDescription = item.label,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(86.dp),
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(item.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                                            Text("Q${item.quality?.sharpnessScore?.toInt() ?: 0}", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                                        }
                                    }
                                    IconButton(
                                        onClick = { onRemoveItem(item.id) },
                                        modifier = Modifier.align(Alignment.TopEnd),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(ObsidianBg.copy(alpha = 0.85f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Filled.Close, contentDescription = "Remove ${item.label}", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Feature Matching & Overlap Warnings
            state.analysis?.let { analysis ->
                if (analysis.matchPairs.isNotEmpty() || analysis.warnings.isNotEmpty()) {
                    item {
                        StudioCard(modifier = Modifier.fillMaxWidth()) {
                            SectionHeader(
                                title = "Overlap & Feature Diagnostics",
                                subtitle = "${analysis.matchPairs.sumOf { it.inliers }} matched inliers across ${analysis.matchPairs.size} view pairs",
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                MetricChipBox("Keypoints", "${analysis.totalKeypoints}", ForgeCyan, Modifier.weight(1f))
                                MetricChipBox("Pairs", "${analysis.matchPairs.size}", MoltenAmber, Modifier.weight(1f))
                                MetricChipBox(
                                    "Avg Overlap",
                                    "${if (analysis.matchPairs.isEmpty()) 0 else (analysis.matchPairs.map { it.overlapRatio }.average() * 100).toInt()}%",
                                    MaterialTheme.colorScheme.tertiary,
                                    Modifier.weight(1f),
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (analysis.poseEstimatedFromFeatures) "Pose: Epipolar F/E Ready" else "Pose: Orbit Ring Prior",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (analysis.poseEstimatedFromFeatures) ForgeCyan else MoltenAmber,
                                )
                                if (analysis.meanSampsonErrorPx > 0.0) {
                                    Text(
                                        text = "Sampson ${String.format("%.2f", analysis.meanSampsonErrorPx)}px",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedSteel,
                                    )
                                }
                            }
                            if (analysis.detailedPairs.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Tap pair to visualize feature matches:", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                                Spacer(modifier = Modifier.height(4.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(analysis.detailedPairs.size) { idx ->
                                        val p = analysis.detailedPairs[idx]
                                        FilterChip(
                                            selected = selectedPairIdx == idx,
                                            onClick = { selectedPairIdx = if (selectedPairIdx == idx) null else idx },
                                            label = { Text("#${p.viewA + 1}↔#${p.viewB + 1} (${p.inlierCount})", style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.testTag("match_pair_chip_$idx"),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = ForgeCyanTint,
                                                selectedLabelColor = ForgeCyan,
                                            ),
                                        )
                                    }
                                }
                                matchPreviewBmp?.let { bmp ->
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = ObsidianBg,
                                        border = BorderStroke(1.dp, HairlineBorder),
                                        modifier = Modifier.fillMaxWidth().height(150.dp),
                                    ) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "Feature match corridors between photo pair",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                            if (analysis.warnings.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                analysis.warnings.forEach { w ->
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    ) {
                                        Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MoltenAmber, modifier = Modifier.size(15.dp))
                                        Text(w, style = MaterialTheme.typography.bodySmall, color = MoltenAmber)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Photogrammetry Settings
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(title = "Photogrammetry Settings", subtitle = "Visual-Hull Voxel Carving + Taubin Smooth")
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = state.projectName,
                        onValueChange = onProjectNameChange,
                        label = { Text("Project name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("multi_project_name_input"),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Voxel Resolution Profile", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(QualityProfile.entries) { prof ->
                            FilterChip(
                                selected = state.settings.profile == prof,
                                onClick = { onProfileChange(prof) },
                                label = { Text("${prof.label} (${prof.multiVoxelRes}³)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ForgeCyanTint,
                                    selectedLabelColor = ForgeCyan,
                                ),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Surface Smoothing Passes", style = MaterialTheme.typography.bodySmall)
                        Text("${state.settings.smoothIterations}", style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                    }
                    Slider(
                        value = state.settings.smoothIterations.toFloat(),
                        onValueChange = { onSmoothChange(it.toInt()) },
                        valueRange = 0f..5f,
                        steps = 4,
                        colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Optimize Triangle Count", style = MaterialTheme.typography.bodyMedium)
                            Text("Clusters redundant triangles for smooth mobile FPS", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                        }
                        Switch(checked = state.settings.optimizeMesh, onCheckedChange = onOptimizeToggle)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Generate UV Texture Atlas", style = MaterialTheme.typography.bodyMedium)
                            Text("Packs source views into a single PNG atlas for export", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                        }
                        Switch(checked = state.settings.generateTextureAtlas, onCheckedChange = onAtlasToggle)
                    }
                }
            }
        }

        // Bottom CTA
        Surface(color = ObsidianBg, border = BorderStroke(1.dp, HairlineBorder)) {
            Button(
                onClick = onStartReconstruction,
                enabled = state.items.size >= 2 && !state.isAnalyzing,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .height(52.dp)
                    .testTag("multi_reconstruct_btn"),
                colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
            ) {
                Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Run Multi-View Photogrammetry", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
