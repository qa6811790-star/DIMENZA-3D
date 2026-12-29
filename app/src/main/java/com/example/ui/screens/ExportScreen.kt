package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.device.DeviceCapabilityManager
import com.example.core.export.ShareHelper
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.MeshStats
import com.example.mesh.OptimizationLevel
import com.example.ui.ExportState
import com.example.ui.components.DimenzaBrandAccentLine
import com.example.ui.components.DimenzaLogoMark
import com.example.ui.components.MetricChipBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CoralTint
import com.example.ui.theme.EmeraldTint
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeCyanOnDark
import com.example.ui.theme.ForgeCyanTint
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MoltenAmber
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SteelSurface

@Composable
fun ExportScreen(
    projectName: String,
    meshStats: MeshStats?,
    hasTexture: Boolean,
    state: ExportState,
    onBack: () -> Unit,
    onFormatChange: (ExportFormat) -> Unit,
    onFileNameChange: (String) -> Unit,
    onIncludeTexturesChange: (Boolean) -> Unit,
    onOptimizationChange: (OptimizationLevel) -> Unit,
    onCancelExport: () -> Unit,
    onExportClick: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val polyforgeStatus = remember(state.selectedFormat) {
        ShareHelper.detectPolyforgeStatus(context, state.selectedFormat)
    }
    val safSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(state.selectedFormat.mimeType),
    ) { uri ->
        val rep = state.report
        if (uri != null && rep != null) {
            val (_, msg) = ShareHelper.copyExportToSafUri(context, rep.filePath, uri, rep.format)
            onNotify(msg)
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
            IconButton(onClick = onBack, modifier = Modifier.testTag("export_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Export & Validate", style = MaterialTheme.typography.titleLarge)
                Text(projectName, style = MaterialTheme.typography.labelSmall, color = MutedSteel)
            }
            StatusPill("OFFLINE", EmeraldVerified, EmeraldTint)
        }
        DimenzaBrandAccentLine(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            meshStats?.let { st ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricChipBox("Vertices", "${st.vertexCount}", ForgeCyan, Modifier.weight(1f))
                        MetricChipBox("Triangles", "${st.triangleCount}", ForgeCyan, Modifier.weight(1f))
                        MetricChipBox(
                            "Est. Size",
                            DeviceCapabilityManager.formatBytes(state.estimatedSizeBytes),
                            if (hasTexture) EmeraldVerified else MoltenAmber,
                            Modifier.weight(1f),
                        )
                    }
                }
            }

            // POLYFORGE 3D Integration Status Card (Step 27)
            item {
                val statusColor = when (polyforgeStatus) {
                    ShareHelper.PolyforgeIntegrationStatus.POLYFORGE_DETECTED -> EmeraldVerified
                    ShareHelper.PolyforgeIntegrationStatus.COMPATIBLE_VIEWER_FOUND -> ForgeCyan
                    ShareHelper.PolyforgeIntegrationStatus.NOT_INSTALLED -> MoltenAmber
                }
                StudioCard(modifier = Modifier.fillMaxWidth(), borderColor = statusColor.copy(alpha = 0.55f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(polyforgeStatus.label, style = MaterialTheme.typography.titleSmall, color = statusColor)
                            Text(polyforgeStatus.detail, style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                        }
                        StatusPill(
                            text = if (polyforgeStatus == ShareHelper.PolyforgeIntegrationStatus.POLYFORGE_DETECTED) "LINKED" else "LOCAL",
                            color = statusColor,
                            backgroundColor = statusColor.copy(alpha = 0.14f),
                        )
                    }
                }
            }

            // Format Selector
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    SectionHeader("3D File Format", "Every export is validated from disk before completion")
                    Spacer(modifier = Modifier.height(10.dp))
                    ExportFormat.entries.forEach { fmt ->
                        val selected = state.selectedFormat == fmt
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .testTag("export_format_${fmt.extension}")
                                .clickable { onFormatChange(fmt) },
                            color = if (selected) ForgeCyanTint else SteelSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (selected) ForgeCyan else HairlineBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = { onFormatChange(fmt) },
                                    colors = RadioButtonDefaults.colors(selectedColor = ForgeCyan),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(fmt.label, style = MaterialTheme.typography.titleSmall)
                                    val detail = when (fmt) {
                                        ExportFormat.GLB -> "Single self-contained file with embedded PBR texture (best for POLYFORGE 3D)"
                                        ExportFormat.GLTF -> "Human-readable JSON + external .bin + .png texture"
                                        ExportFormat.OBJ -> "Universal Wavefront mesh + .mtl material + vertex colors"
                                    }
                                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = state.fileName,
                        onValueChange = onFileNameChange,
                        label = { Text("Output filename (no extension)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("export_filename_input"),
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Include Textures & Materials", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (hasTexture) "Embeds or links generated PNG atlas/photo" else "Vertex colors included automatically",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel,
                            )
                        }
                        Switch(
                            checked = state.includeTextures && hasTexture,
                            enabled = hasTexture,
                            onCheckedChange = onIncludeTexturesChange,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Pre-Export Mesh Optimization", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(OptimizationLevel.entries) { lvl ->
                            FilterChip(
                                selected = state.optimizationLevel == lvl,
                                onClick = { onOptimizationChange(lvl) },
                                label = { Text(lvl.label, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ForgeCyanTint,
                                    selectedLabelColor = ForgeCyan,
                                ),
                                modifier = Modifier.testTag("export_opt_${lvl.name.lowercase()}"),
                            )
                        }
                    }
                }
            }

            // Export / Cancel Button
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onExportClick,
                        enabled = !state.isExporting && meshStats != null,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("run_export_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
                    ) {
                        if (state.isExporting) {
                            CircularProgressIndicator(color = ForgeCyanOnDark, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Writing & Validating…")
                        } else {
                            Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Export & Validate ${state.selectedFormat.extension.uppercase()}")
                        }
                    }
                    if (state.isExporting) {
                        OutlinedButton(
                            onClick = onCancelExport,
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("cancel_export_btn"),
                        ) {
                            Icon(Icons.Filled.Cancel, contentDescription = "Cancel export", tint = CoralAlert)
                        }
                    }
                }
            }

            // Post-write Validation Report
            state.report?.let { report ->
                item {
                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = GraphiteSurface,
                        borderColor = if (report.isValid) EmeraldVerified else CoralAlert,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (report.isValid) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = if (report.isValid) EmeraldVerified else CoralAlert,
                            )
                            Text(
                                text = if (report.isValid) "File Validated & Ready" else "Validation Issues Found",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (report.isValid) EmeraldVerified else CoralAlert,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            MetricChipBox("Size", DeviceCapabilityManager.formatBytes(report.fileSizeBytes), ForgeCyan, Modifier.weight(1f))
                            MetricChipBox("Header", if (report.headerVerified) "PASS" else "FAIL", if (report.headerVerified) EmeraldVerified else CoralAlert, Modifier.weight(1f))
                            MetricChipBox("NaN/OOB", "${report.nonFiniteCount}/${report.outOfBoundsIndices}", if (report.nonFiniteCount == 0 && report.outOfBoundsIndices == 0) EmeraldVerified else CoralAlert, Modifier.weight(1f))
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Normals: ${if (report.hasNormals) "Yes" else "No"} · UVs: ${if (report.hasUvs) "Yes" else "No"} · Texture: ${if (report.hasEmbeddedOrLinkedTexture) "Included" else "Vertex Colors"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedSteel,
                        )
                        if (report.issues.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            report.issues.forEach { issue ->
                                Text("• $issue", style = MaterialTheme.typography.bodySmall, color = CoralAlert)
                            }
                        }
                        if (report.isValid) {
                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedButton(
                                onClick = {
                                    val safeName = state.fileName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "dimenza_scan" }
                                    safSaveLauncher.launch("$safeName.${report.format.extension}")
                                },
                                modifier = Modifier.fillMaxWidth().testTag("save_saf_btn"),
                            ) {
                                Icon(Icons.Filled.SaveAlt, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save to Device (SAF)")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = {
                                        val (_, msg) = ShareHelper.openInPolyforgeOrViewer(context, report.filePath, report.format)
                                        onNotify(msg)
                                    },
                                    modifier = Modifier.weight(1f).testTag("open_polyforge_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldVerified, contentColor = ObsidianBg),
                                ) {
                                    Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("POLYFORGE 3D")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val ok = ShareHelper.shareExportedFile(context, report.filePath, report.format)
                                        if (!ok) onNotify("Could not launch Android Share sheet.")
                                    },
                                    modifier = Modifier.weight(0.9f).testTag("share_export_btn"),
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share")
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DimenzaLogoMark(size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "DIMENZA 3D · NEXORA Labs",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSteel,
                    )
                }
            }
        }
    }
}
