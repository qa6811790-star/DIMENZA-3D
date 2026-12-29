package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Texture
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.RenderMode
import com.example.mesh.OptimizationLevel
import com.example.ui.ViewportState
import com.example.uv.UvUnwrapMode
import com.example.ui.components.LegendDot
import com.example.ui.components.MetricChipBox
import com.example.ui.components.StatusPill
import com.example.ui.components.Viewport3DCanvas
import com.example.ui.components.ViewportCamera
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
import com.example.ui.theme.SteelSurface

@Composable
fun ViewportEditorScreen(
    state: ViewportState,
    onBack: () -> Unit,
    onRenderModeChange: (RenderMode) -> Unit,
    onToggleGrid: () -> Unit,
    onTogglePanMode: () -> Unit,
    onToggleCameraFrustums: () -> Unit,
    onSmooth: () -> Unit,
    onSubdivide: () -> Unit,
    onCleanup: () -> Unit,
    onDecimate: () -> Unit,
    onOptimizeLevel: (OptimizationLevel) -> Unit,
    onSaveOptimizedCopy: () -> Unit,
    onDuplicateProject: () -> Unit,
    onBakeTexture: () -> Unit,
    onFilterPointCloudOutliers: () -> Unit,
    onApplyUvUnwrap: (UvUnwrapMode) -> Unit,
    onUvTransformChange: (Float?, Float?) -> Unit,
    onApplySaveUv: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    onTransformChange: (scale: Float?, rotX: Float?, rotY: Float?, rotZ: Float?, tx: Float?, ty: Float?, tz: Float?) -> Unit,
    onApplyTransform: () -> Unit,
    onOpenExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    var camera by remember { mutableStateOf(ViewportCamera()) }
    var activePanel by remember { mutableStateOf(0) } // 0=Stats, 1=Mesh Tools, 2=UV/Bake, 3=Transform, 4=Lighting

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("viewport_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.project?.name ?: "3D Viewport",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = state.mesh?.engineLabel ?: "Loading geometry…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSteel,
                )
            }
            IconButton(
                onClick = onUndo,
                enabled = state.canUndo && !state.isBusy,
                modifier = Modifier.testTag("viewport_undo_btn"),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo edit",
                    tint = if (state.canUndo) ForgeCyan else MutedSteel.copy(alpha = 0.4f),
                )
            }
            IconButton(
                onClick = onRedo,
                enabled = state.canRedo && !state.isBusy,
                modifier = Modifier.testTag("viewport_redo_btn"),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo edit",
                    tint = if (state.canRedo) ForgeCyan else MutedSteel.copy(alpha = 0.4f),
                )
            }
            IconButton(onClick = onTogglePanMode, modifier = Modifier.testTag("viewport_pan_btn")) {
                Icon(
                    Icons.Filled.OpenWith,
                    contentDescription = "Toggle pan or orbit",
                    tint = if (state.panMode) MoltenAmber else MutedSteel,
                )
            }
            if (state.mesh?.cameraPoses?.isNotEmpty() == true) {
                IconButton(onClick = onToggleCameraFrustums, modifier = Modifier.testTag("viewport_frustums_btn")) {
                    Icon(
                        Icons.Filled.Videocam,
                        contentDescription = "Toggle camera positions",
                        tint = if (state.showCameraFrustums) ForgeCyan else MutedSteel,
                    )
                }
            }
            IconButton(onClick = onToggleGrid, modifier = Modifier.testTag("viewport_grid_btn")) {
                Icon(
                    Icons.Filled.GridOn,
                    contentDescription = "Toggle grid",
                    tint = if (state.showGrid) ForgeCyan else MutedSteel,
                )
            }
            IconButton(
                onClick = onOpenExport,
                enabled = state.mesh != null,
                modifier = Modifier.testTag("viewport_export_btn"),
            ) {
                Icon(Icons.Filled.FileDownload, contentDescription = "Export model", tint = ForgeCyan)
            }
        }

        // Interactive 3D Viewport Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val mesh = state.mesh
            if (mesh != null) {
                Viewport3DCanvas(
                    mesh = mesh,
                    renderMode = state.renderMode,
                    camera = camera,
                    onCameraChange = { camera = it },
                    showGrid = state.showGrid,
                    showAxes = state.showAxes,
                    panMode = state.panMode,
                    showCameraFrustums = state.showCameraFrustums,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("viewport_3d_canvas"),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ForgeCyan)
                }
            }

            // Camera Preset Pill Bar (Top Overlay)
            LazyRow(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val presets = listOf(
                    "ISO" to camera.copy(yawDeg = 28f, pitchDeg = 18f, zoom = 1.0f, panX = 0f, panY = 0f),
                    "FRONT" to camera.copy(yawDeg = 0f, pitchDeg = 0f, zoom = 1.05f, panX = 0f, panY = 0f),
                    "SIDE" to camera.copy(yawDeg = 90f, pitchDeg = 4f, zoom = 1.05f, panX = 0f, panY = 0f),
                    "TOP" to camera.copy(yawDeg = 0f, pitchDeg = 78f, zoom = 1.0f, panX = 0f, panY = 0f),
                )
                items(presets) { (label, preset) ->
                    Surface(
                        color = ObsidianBg.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, HairlineBorder),
                        onClick = { camera = preset },
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
                item {
                    Surface(
                        color = if (camera.orthographic) ForgeCyanTint else ObsidianBg.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (camera.orthographic) ForgeCyan else HairlineBorder),
                        onClick = { camera = camera.copy(orthographic = !camera.orthographic) },
                        modifier = Modifier.testTag("viewport_projection_toggle"),
                    ) {
                        Text(
                            text = if (camera.orthographic) "ORTHO" else "PERSP",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (camera.orthographic) ForgeCyan else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
                item {
                    Surface(
                        color = ObsidianBg.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, HairlineBorder),
                        onClick = { camera = ViewportCamera() },
                        modifier = Modifier.testTag("viewport_reset_cam_btn"),
                    ) {
                        Text(
                            text = "RESET CAM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MoltenAmber,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // Confidence View Legend Overlay
            if (state.renderMode == RenderMode.CONFIDENCE) {
                Surface(
                    color = ObsidianBg.copy(alpha = 0.86f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LegendDot("Photographed", EmeraldVerified)
                        LegendDot("Inferred Rim", ForgeCyan)
                        LegendDot("Inferred Back", MoltenAmber)
                    }
                }
            }

            // Busy Indicator
            if (state.isBusy) {
                Surface(
                    color = ObsidianBg.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = ForgeCyan, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Processing mesh…", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Live Compact HUD Stats (Bottom Right)
            state.stats?.let { st ->
                Surface(
                    color = ObsidianBg.copy(alpha = 0.82f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp),
                ) {
                    Text(
                        text = "${MeshProcessor.formatCompact(st.vertexCount)}V · ${MeshProcessor.formatCompact(st.edgeCount)}E · ${MeshProcessor.formatCompact(st.triangleCount)}T",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeCyan,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // Bottom Studio Control Dock
        Surface(
            color = GraphiteSurface,
            border = BorderStroke(1.dp, HairlineBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                // Render Mode Selector
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(RenderMode.entries) { mode ->
                        FilterChip(
                            selected = state.renderMode == mode,
                            onClick = { onRenderModeChange(mode) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("render_mode_${mode.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (mode == RenderMode.CONFIDENCE) MoltenAmberTint else ForgeCyanTint,
                                selectedLabelColor = if (mode == RenderMode.CONFIDENCE) MoltenAmber else ForgeCyan,
                            ),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Panel Tabs
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val panels = listOf("Stats", "Mesh Tools", "UV & Bake", "Transform", "Lighting")
                    items(panels.size) { idx ->
                        FilterChip(
                            selected = activePanel == idx,
                            onClick = { activePanel = idx },
                            label = { Text(panels[idx], style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("viewport_panel_$idx"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SteelSurface,
                                selectedLabelColor = ForgeCyan,
                            ),
                        )
                    }
                    if (state.hasUnsavedEdits) {
                        item { StatusPill("EDITED", MoltenAmber, MoltenAmberTint) }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Panel Content
                when (activePanel) {
                    0 -> {
                        state.stats?.let { st ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                MetricChipBox("Verts", "${st.vertexCount}", ForgeCyan, Modifier.weight(1f))
                                MetricChipBox("Edges", "${st.edgeCount}", ForgeCyan, Modifier.weight(1f))
                                MetricChipBox("Faces", "${st.faceCount}", MoltenAmber, Modifier.weight(1f))
                                MetricChipBox("Photo", "${st.photographedPercent.toInt()}%", EmeraldVerified, Modifier.weight(1f))
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Manifold edges: ${(st.manifoldRatio * 100).toInt()}% · Inferred faces: ${st.inferredTriangles} · Degenerate: ${st.degenerateTriangles}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel,
                            )
                        }
                    }

                    1 -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    OutlinedButton(
                                        onClick = onSmooth,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.testTag("mesh_smooth_btn"),
                                    ) {
                                        Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Smooth", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onSubdivide,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.testTag("mesh_subdivide_btn"),
                                    ) {
                                        Text("Subdivide", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onDecimate,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.testTag("mesh_decimate_btn"),
                                    ) {
                                        Icon(Icons.Filled.Compress, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Optimize", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onCleanup,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.testTag("mesh_cleanup_btn"),
                                    ) {
                                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Clean & Fill", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (state.mesh?.pointCloud?.isNotEmpty() == true) {
                                    item {
                                        OutlinedButton(
                                            onClick = onFilterPointCloudOutliers,
                                            enabled = !state.isBusy,
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.testTag("pointcloud_sor_btn"),
                                        ) {
                                            Text("SOR Cloud", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(OptimizationLevel.entries.filter { it != OptimizationLevel.ORIGINAL }) { lvl ->
                                    FilterChip(
                                        selected = state.activeOptLevel == lvl,
                                        onClick = { onOptimizeLevel(lvl) },
                                        enabled = !state.isBusy,
                                        label = { Text(lvl.label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("opt_level_${lvl.name.lowercase()}"),
                                    )
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onSaveOptimizedCopy,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.testTag("save_opt_copy_btn"),
                                    ) {
                                        Text("Save Copy", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = onDuplicateProject,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.testTag("duplicate_project_btn"),
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Duplicate", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            state.optReport?.let { rep ->
                                Surface(
                                    color = SteelSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = rep.summaryLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ForgeCyan,
                                        modifier = Modifier.padding(8.dp),
                                    )
                                }
                            }
                            state.cleanupReport?.let { rep ->
                                Surface(
                                    color = SteelSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "Before→After: ${rep.summaryLine} · Non-manifold ${rep.nonManifoldEdgesBefore}→${rep.nonManifoldEdgesAfter}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldVerified,
                                        modifier = Modifier.padding(8.dp),
                                    )
                                }
                            }
                        }
                    }

                    2 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                color = ObsidianBg,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, HairlineBorder),
                                modifier = Modifier.size(104.dp),
                            ) {
                                val uvBmp = state.uvPreviewBitmap
                                if (uvBmp != null) {
                                    Image(
                                        bitmap = uvBmp.asImageBitmap(),
                                        contentDescription = "UV layout preview",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("UV", color = MutedSteel, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    items(UvUnwrapMode.entries) { mode ->
                                        FilterChip(
                                            selected = state.activeUvMode == mode,
                                            onClick = { onApplyUvUnwrap(mode) },
                                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.testTag("uv_mode_${mode.name.lowercase()}"),
                                        )
                                    }
                                }
                                state.uvReport?.let { uv ->
                                    Text(
                                        text = "${uv.islandCount} island(s) · ${uv.coveragePercent.toInt()}% cov · ${uv.overlappingPairs} overlap",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (uv.overlappingPairs > 0) MoltenAmber else EmeraldVerified,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Scale ${String.format("%.1f", state.uvScale)}x", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                                    Slider(
                                        value = state.uvScale,
                                        onValueChange = { onUvTransformChange(it, null) },
                                        valueRange = 0.5f..2.0f,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Rot ${state.uvRotationDeg.toInt()}°", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                                    Slider(
                                        value = state.uvRotationDeg,
                                        onValueChange = { onUvTransformChange(null, it) },
                                        valueRange = -180f..180f,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        onClick = onApplySaveUv,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.weight(1f).testTag("uv_apply_save_btn"),
                                    ) {
                                        Text("Save UV", style = MaterialTheme.typography.labelSmall)
                                    }
                                    Button(
                                        onClick = onBakeTexture,
                                        enabled = !state.isBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.weight(1f).testTag("bake_texture_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = ForgeCyanTint, contentColor = ForgeCyan),
                                    ) {
                                        Icon(Icons.Filled.Texture, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Bake 512", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                state.bakeReport?.let { br ->
                                    Text(
                                        text = br.summaryLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldVerified,
                                    )
                                }
                            }
                        }
                    }

                    3 -> {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Scale", style = MaterialTheme.typography.labelSmall)
                                Text(String.format("%.2fx", state.scale), style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                            }
                            Slider(
                                value = state.scale,
                                onValueChange = { onTransformChange(it, null, null, null, null, null, null) },
                                valueRange = 0.4f..2.2f,
                                colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Rotate Y (Yaw)", style = MaterialTheme.typography.labelSmall)
                                Text("${state.rotY.toInt()}°", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                            }
                            Slider(
                                value = state.rotY,
                                onValueChange = { onTransformChange(null, null, it, null, null, null, null) },
                                valueRange = -180f..180f,
                                colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Move X / Y", style = MaterialTheme.typography.labelSmall)
                                Text("${String.format("%.2f", state.translateX)}, ${String.format("%.2f", state.translateY)}", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Slider(
                                    value = state.translateX,
                                    onValueChange = { onTransformChange(null, null, null, null, it, null, null) },
                                    valueRange = -1.0f..1.0f,
                                    modifier = Modifier.weight(1f),
                                )
                                Slider(
                                    value = state.translateY,
                                    onValueChange = { onTransformChange(null, null, null, null, null, it, null) },
                                    valueRange = -1.0f..1.0f,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Button(
                                onClick = onApplyTransform,
                                modifier = Modifier.fillMaxWidth().testTag("apply_transform_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = SteelSurface, contentColor = ForgeCyan),
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Bake Move, Scale & Rotate")
                            }
                        }
                    }

                    4 -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.LightMode, contentDescription = null, tint = MoltenAmber, modifier = Modifier.size(16.dp))
                                    Text("Key Light Angle", style = MaterialTheme.typography.labelSmall)
                                }
                                Text("${camera.lightAzimuthDeg.toInt()}°", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                            }
                            Slider(
                                value = camera.lightAzimuthDeg,
                                onValueChange = { camera = camera.copy(lightAzimuthDeg = it) },
                                valueRange = -180f..180f,
                                colors = SliderDefaults.colors(thumbColor = MoltenAmber, activeTrackColor = MoltenAmber),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Key Light Intensity", style = MaterialTheme.typography.labelSmall)
                                Text(String.format("%.2fx", camera.lightIntensity), style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                            }
                            Slider(
                                value = camera.lightIntensity,
                                onValueChange = { camera = camera.copy(lightIntensity = it) },
                                valueRange = 0.4f..1.6f,
                                colors = SliderDefaults.colors(thumbColor = MoltenAmber, activeTrackColor = MoltenAmber),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onReset,
                        enabled = state.hasUnsavedEdits && !state.isBusy,
                        modifier = Modifier.weight(0.32f),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reset edits", modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(
                        onClick = onSave,
                        enabled = state.hasUnsavedEdits && !state.isBusy,
                        modifier = Modifier.weight(0.34f).testTag("viewport_save_btn"),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save", style = MaterialTheme.typography.labelSmall)
                    }
                    Button(
                        onClick = onOpenExport,
                        enabled = state.mesh != null && !state.isBusy,
                        modifier = Modifier.weight(0.34f).testTag("viewport_export_cta"),
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
                    ) {
                        Text("Export", style = MaterialTheme.typography.labelLarge)
                    }
                }

                AnimatedVisibility(visible = state.mesh?.warnings?.isNotEmpty() == true) {
                    Text(
                        text = state.mesh?.warnings?.firstOrNull().orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MoltenAmber,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}
