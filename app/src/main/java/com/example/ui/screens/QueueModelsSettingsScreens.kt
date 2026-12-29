package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.device.DeviceCapabilities
import com.example.core.device.DeviceCapabilityManager
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.QualityProfile
import com.example.data.local.LocalModelEntity
import com.example.data.local.ReconstructionJobEntity
import com.example.data.local.UserSettings
import com.example.data.repository.StorageSummary
import com.example.ui.components.MetricChipBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.ThinProgressBar
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CoralTint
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

@Composable
fun QueueScreen(
    jobs: List<ReconstructionJobEntity>,
    onCancelJob: (String) -> Unit,
    onClearFinished: () -> Unit,
    onOpenProjectId: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(
                title = "Processing Queue",
                subtitle = "Background on-device reconstruction tasks",
                trailing = {
                    if (jobs.any { it.status != "RUNNING" }) {
                        TextButton(onClick = onClearFinished) {
                            Text("Clear Done", color = MutedSteel)
                        }
                    }
                },
            )
        }

        if (jobs.isEmpty()) {
            item {
                StudioCard(Modifier.fillMaxWidth()) {
                    Text("No active or recent jobs", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Start a Single Photo or Multi-Photo reconstruction to monitor stage progress, thermal scaling, and warnings here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel,
                    )
                }
            }
        } else {
            items(jobs, key = { it.id }) { job ->
                val statusColor = when (job.status) {
                    "COMPLETED" -> EmeraldVerified
                    "RUNNING" -> ForgeCyan
                    "CANCELLED" -> MoltenAmber
                    else -> CoralAlert
                }
                val statusBg = when (job.status) {
                    "COMPLETED" -> EmeraldTint
                    "RUNNING" -> ForgeCyanTint
                    "CANCELLED" -> MoltenAmberTint
                    else -> CoralTint
                }
                StudioCard(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(job.projectName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${job.mode.replace('_', ' ')} · ${job.inputCount} photo(s) · ${job.qualityProfile}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel,
                            )
                        }
                        StatusPill(job.status, statusColor, statusBg)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(job.stageLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (job.status == "RUNNING") {
                        Spacer(Modifier.height(8.dp))
                        ThinProgressBar(job.progress, ForgeCyan)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${(job.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                            OutlinedButton(onClick = { onCancelJob(job.id) }) {
                                Icon(Icons.Filled.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Cancel")
                            }
                        }
                    } else if (job.status == "COMPLETED" && job.projectId != null) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { onOpenProjectId(job.projectId) },
                            colors = ButtonDefaults.buttonColors(containerColor = ForgeCyanTint, contentColor = ForgeCyan),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Inspect in 3D Viewport")
                        }
                    }
                    if (!job.errorMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(job.errorMessage, style = MaterialTheme.typography.bodySmall, color = CoralAlert)
                    }
                    if (job.warningsLog.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(job.warningsLog, style = MaterialTheme.typography.labelSmall, color = MoltenAmber)
                    }
                }
            }
        }
    }
}

@Composable
fun ModelLibraryScreen(
    models: List<LocalModelEntity>,
    storage: StorageSummary,
    deviceCaps: DeviceCapabilities,
    onImportModel: (String, android.net.Uri) -> Unit,
    onRemoveModel: (String) -> Unit,
    onVerifyModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingModelId by remember { mutableStateOf<String?>(null) }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember {
        listOf(
            "All",
            "Depth Estimation",
            "Object Detection",
            "Segmentation",
            "Single Photo Reconstruction",
            "Multi-Photo Reconstruction",
        )
    }
    val filteredModels = remember(models, selectedCategory) {
        if (selectedCategory == "All") models else models.filter { it.task == selectedCategory }
    }
    val modelFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val targetId = pendingModelId
        if (uri != null && targetId != null) {
            onImportModel(targetId, uri)
        }
        pendingModelId = null
    }
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_model_engine_art) else null

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader(
                title = "Local AI Model Library",
                subtitle = "5 categories · Built-in engines + optional weight slots",
                trailing = {
                    OutlinedButton(
                        onClick = onVerifyModels,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("verify_models_btn"),
                    ) {
                        Text("Verify", style = MaterialTheme.typography.labelSmall)
                    }
                },
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(categories) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.replace(" Reconstruction", ""), style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ForgeCyanTint,
                            selectedLabelColor = ForgeCyan,
                        ),
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 7.5f),
            ) {
                Box {
                    AsyncImage(
                        model = R.drawable.img_model_engine_art,
                        contentDescription = "Local neural compute engine",
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Surface(
                        color = ObsidianBg.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(deviceCaps.recommendedBackend, style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                            Text("Weights stored: ${DeviceCapabilityManager.formatBytes(storage.modelsBytes)}", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                        }
                    }
                }
            }
        }

        items(filteredModels, key = { it.id }) { model ->
            StudioCard(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.titleMedium)
                        Text("${model.task} · ${model.runtime} · v${model.version}", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                    }
                    StatusPill(
                        text = when {
                            model.isBuiltIn -> "BUILT-IN"
                            model.isInstalled -> "INSTALLED"
                            else -> "WEIGHT SLOT"
                        },
                        color = if (model.isBuiltIn || model.isInstalled) EmeraldVerified else MoltenAmber,
                        backgroundColor = if (model.isBuiltIn || model.isInstalled) EmeraldTint else MoltenAmberTint,
                        icon = if (model.isBuiltIn) Icons.Filled.Verified else if (model.isInstalled) Icons.Filled.CheckCircle else Icons.Filled.Memory,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(model.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (model.isBuiltIn) {
                        model.hardwareNote
                    } else if (model.isInstalled) {
                        "Local file: ${String.format("%.1f", model.expectedSizeMb)} MB · SHA-256: ${model.sha256Checksum}"
                    } else {
                        "${model.hardwareNote} · Est. ${String.format("%.1f", model.expectedSizeMb)} MB"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = ForgeCyan,
                )
                if (!model.isBuiltIn) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                pendingModelId = model.id
                                modelFilePicker.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f).testTag("import_model_${model.id}"),
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (model.isInstalled) "Replace File" else "Import Local File")
                        }
                        if (model.isInstalled) {
                            IconButton(onClick = { onRemoveModel(model.id) }) {
                                Icon(Icons.Filled.DeleteSweep, contentDescription = "Remove weights", tint = CoralAlert)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    settings: UserSettings,
    deviceCaps: DeviceCapabilities,
    storage: StorageSummary,
    onQualityChange: (QualityProfile) -> Unit,
    onPreferGpuChange: (Boolean) -> Unit,
    onThermalGuardChange: (Boolean) -> Unit,
    onDefaultFormatChange: (ExportFormat) -> Unit,
    onIncludeTexChange: (Boolean) -> Unit,
    onClearCache: () -> Unit,
    onClearExports: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader("Settings & Storage", "Adaptive performance, hardware & privacy status")
        }

        // Hardware Diagnostics
        item {
            StudioCard(Modifier.fillMaxWidth()) {
                SectionHeader("Device Hardware", "App ID: com.aistudio.polyforgescanner.xkrvmq")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricChipBox("Total RAM", "${deviceCaps.totalRamMb} MB", ForgeCyan, Modifier.weight(1f))
                    MetricChipBox("Cores", "${deviceCaps.cpuCores}", EmeraldVerified, Modifier.weight(1f))
                    MetricChipBox("Battery", "${deviceCaps.batteryPercent}%", if (deviceCaps.isPowerSaveMode) MoltenAmber else EmeraldVerified, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "ABI: ${deviceCaps.primaryAbi} · Vulkan: ${if (deviceCaps.supportsVulkan) "Yes" else "No"} · GLES3: ${if (deviceCaps.supportsOpenGlEs3) "Yes" else "No"} · NNAPI: ${if (deviceCaps.supportsNnapi) "Yes" else "No"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSteel,
                )
                Text(
                    text = "Thermal: ${deviceCaps.thermalState.label} · Power Save: ${if (deviceCaps.isPowerSaveMode) "ON" else "OFF"} · Low-RAM Guard: ${if (deviceCaps.isLowMemoryWarning) "ACTIVE" else "OK"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (deviceCaps.shouldThrottleWorkload) MoltenAmber else MutedSteel,
                )
            }
        }

        // Adaptive Performance
        item {
            StudioCard(Modifier.fillMaxWidth()) {
                SectionHeader("Adaptive Quality & Thermal Guard")
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(QualityProfile.entries) { prof ->
                        FilterChip(
                            selected = settings.qualityProfile == prof,
                            onClick = { onQualityChange(prof) },
                            label = { Text(prof.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ForgeCyanTint,
                                selectedLabelColor = ForgeCyan,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Prefer GPU / NNAPI Acceleration", style = MaterialTheme.typography.bodyMedium)
                        Text("Falls back cleanly to multi-thread CPU when unavailable", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                    }
                    Switch(checked = settings.preferGpuWhenAvailable, onCheckedChange = onPreferGpuChange)
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Thermal-Aware Throttling", style = MaterialTheme.typography.bodyMedium)
                        Text("Drops resolution to Eco automatically if device overheats", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                    }
                    Switch(checked = settings.thermalGuardEnabled, onCheckedChange = onThermalGuardChange)
                }
            }
        }

        // Export Defaults
        item {
            StudioCard(Modifier.fillMaxWidth()) {
                SectionHeader("Export Defaults")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = settings.defaultExportFormat == fmt,
                            onClick = { onDefaultFormatChange(fmt) },
                            label = { Text(fmt.extension.uppercase()) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ForgeCyanTint,
                                selectedLabelColor = ForgeCyan,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Include Texture on Export", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = settings.includeTextureOnExport, onCheckedChange = onIncludeTexChange)
                }
            }
        }

        // Local Storage Manager
        item {
            StudioCard(Modifier.fillMaxWidth()) {
                SectionHeader("Local Storage Manager", "Total: ${DeviceCapabilityManager.formatBytes(storage.totalBytes)}")
                Spacer(Modifier.height(10.dp))
                StorageRow("Saved 3D Projects", storage.projectsBytes)
                StorageRow("Exported Files", storage.exportsBytes)
                StorageRow("Local Model Weights", storage.modelsBytes)
                StorageRow("Temp Capture Cache", storage.cacheBytes)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f).testTag("clear_cache_btn")) {
                        Text("Clear Cache")
                    }
                    OutlinedButton(onClick = onClearExports, modifier = Modifier.weight(1f).testTag("clear_exports_btn")) {
                        Text("Clear Exports")
                    }
                }
            }
        }

        // Honest Implementation Status Matrix
        item {
            StudioCard(Modifier.fillMaxWidth()) {
                SectionHeader("Engine Transparency Report", "Honest status of offline capabilities (NEXORA Labs)")
                Spacer(Modifier.height(8.dp))
                StatusRow("CameraX Guided 8-Sector Multi-Angle", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Gallery Import, Dedup & Batch Prep", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Geometry System (Coords/Polygons/Valid.)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Mesh Gen (Subdivision & Point-Cloud Surf.)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Mesh Cleanup (Weld/Holes/Before-After)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Texture Atlas & Color Harmonization", "IMPLEMENTED", EmeraldVerified)
                StatusRow("UV Unwrap, Overlap Check & .pfuv Save", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Feature Matching (Cross-Check + RANSAC)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Pose Est. (8-pt F/E + Bundle Adjustment)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Point Cloud (SOR/Voxel/.pfcloud/Frustums)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Dense MVS Fusion & Consistency Check", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Edge-Preserving Mesh Opt. & Copies", "IMPLEMENTED", EmeraldVerified)
                StatusRow("UV Texture Baking & Seam Dilation", "IMPLEMENTED", EmeraldVerified)
                StatusRow("3D Viewport (Ortho/Persp/Lighting/Undo)", "IMPLEMENTED", EmeraldVerified)
                StatusRow("GLB / glTF 2.0 / OBJ + SAF Save", "IMPLEMENTED", EmeraldVerified)
                StatusRow("POLYFORGE 3D Detection & FileProvider", "IMPLEMENTED", EmeraldVerified)
                StatusRow("Battery/Thermal/RAM Adaptive Guard", "IMPLEMENTED", EmeraldVerified)
                StatusRow("OpenGL/Vulkan Hardware Shaders", "CPU CANVAS", MoltenAmber)
                StatusRow("OpenCV Native AAR / C++ Ceres Solver", "NOT BUNDLED", MoltenAmber)
                StatusRow("TFLite / ONNX Neural Inference Binary", "NOT BUNDLED", MoltenAmber)
            }
        }

        // About DIMENZA 3D / NEXORA Labs Card
        item {
            StudioCard(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    com.example.ui.components.DimenzaLogoMark(size = 42.dp)
                    Column(Modifier.weight(1f)) {
                        Text("DIMENZA 3D", style = MaterialTheme.typography.titleMedium)
                        Text("NEXORA Labs · AI 3D Reconstruction", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                    }
                    OutlinedButton(
                        onClick = onOpenAbout,
                        modifier = Modifier.testTag("settings_open_about_btn"),
                    ) {
                        Text("About")
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageRow(label: String, bytes: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MutedSteel)
        Text(DeviceCapabilityManager.formatBytes(bytes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StatusRow(feature: String, status: String, color: androidx.compose.ui.graphics.Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(feature, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(status, style = MaterialTheme.typography.labelSmall, color = color)
    }
}
