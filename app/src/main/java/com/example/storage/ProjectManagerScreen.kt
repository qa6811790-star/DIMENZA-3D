package com.example.storage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.ReconstructionMode
import com.example.data.local.ScanProjectEntity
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
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MoltenAmber
import com.example.ui.theme.MoltenAmberTint
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SteelSurface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectManagerScreen(
    projects: List<ScanProjectEntity>,
    projectsDir: File,
    onBack: () -> Unit,
    onOpenProject: (ScanProjectEntity) -> Unit,
    onRenameProject: (ScanProjectEntity, String) -> Unit,
    onDeleteProject: (ScanProjectEntity) -> Unit,
    onNewSingleProject: () -> Unit,
    onNewMultiProject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    var filterIdx by remember { mutableIntStateOf(0) } // 0=All, 1=Single, 2=Multi
    var projectToRename by remember { mutableStateOf<ScanProjectEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var projectToDelete by remember { mutableStateOf<ScanProjectEntity?>(null) }

    val filtered = remember(projects, filterIdx) {
        when (filterIdx) {
            1 -> projects.filter { it.mode == ReconstructionMode.SINGLE_PHOTO.name }
            2 -> projects.filter { it.mode == ReconstructionMode.MULTI_PHOTO.name }
            else -> projects
        }
    }
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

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
            IconButton(onClick = onBack, modifier = Modifier.testTag("pm_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(Modifier.weight(1f)) {
                Text("Project Manager", style = MaterialTheme.typography.titleLarge)
                Text("${projects.size} local project(s) · Rename, inspect & recover", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onNewSingleProject,
                        modifier = Modifier.weight(1f).testTag("pm_new_single_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeCyanTint, contentColor = ForgeCyan),
                    ) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New Single")
                    }
                    Button(
                        onClick = onNewMultiProject,
                        modifier = Modifier.weight(1f).testTag("pm_new_multi_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = MoltenAmberTint, contentColor = MoltenAmber),
                    ) {
                        Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New Multi")
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Single", "Multi").forEachIndexed { idx, label ->
                        FilterChip(
                            selected = filterIdx == idx,
                            onClick = { filterIdx = idx },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ForgeCyanTint,
                                selectedLabelColor = ForgeCyan,
                            ),
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    StudioCard(Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = ForgeCyan, modifier = Modifier.size(30.dp))
                            Column {
                                Text("No matching local projects", style = MaterialTheme.typography.titleSmall)
                                Text("Create a Single or Multi-Photo project to store photos, masks, depth maps, and meshes locally.", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                            }
                        }
                    }
                }
            } else {
                items(filtered, key = { it.id }) { proj ->
                    val meshExists = File(proj.meshFilePath).exists()
                    val maskExists = File(projectsDir, "${proj.id}_mask.png").exists()
                    val depthExists = File(projectsDir, "${proj.id}.pfdepth").exists()
                    val texExists = proj.texturePngPath?.let { File(it).exists() } == true
                    val isSingle = proj.mode == ReconstructionMode.SINGLE_PHOTO.name
                    val thumb = proj.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }

                    StudioCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (meshExists) onOpenProject(proj) },
                        borderColor = if (meshExists) HairlineBorder else CoralAlert.copy(alpha = 0.6f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                color = SteelSurface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(58.dp),
                            ) {
                                if (thumb != null) {
                                    AsyncImage(
                                        model = thumb,
                                        contentDescription = proj.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.ViewInAr, contentDescription = null, tint = ForgeCyan)
                                    }
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(proj.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${if (isSingle) "Single Photo" else "${proj.photoCount}-View"} · ${dateFmt.format(Date(proj.createdAt))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedSteel,
                                )
                                Text(
                                    "${MeshProcessor.formatCompact(proj.vertexCount)} verts · ${MeshProcessor.formatCompact(proj.triangleCount)} tris",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForgeCyan,
                                )
                            }
                            IconButton(
                                onClick = {
                                    projectToRename = proj
                                    renameText = proj.name
                                },
                                modifier = Modifier.testTag("pm_rename_${proj.id}"),
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Rename ${proj.name}", tint = ForgeCyan)
                            }
                            IconButton(
                                onClick = { projectToDelete = proj },
                                modifier = Modifier.testTag("pm_delete_${proj.id}"),
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete ${proj.name}", tint = CoralAlert)
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(
                                text = if (meshExists) "MESH" else "MISSING",
                                color = if (meshExists) EmeraldVerified else CoralAlert,
                                backgroundColor = if (meshExists) EmeraldTint else CoralTint,
                            )
                            if (texExists) StatusPill("TEX", ForgeCyan, ForgeCyanTint)
                            if (depthExists) StatusPill("DEPTH", ForgeCyan, ForgeCyanTint)
                            if (maskExists) StatusPill("MASK", MoltenAmber, MoltenAmberTint)
                            if (proj.lastExportFormat != null) StatusPill(proj.lastExportFormat, EmeraldVerified, EmeraldTint)
                        }
                    }
                }
            }
        }
    }

    // Rename Dialog
    projectToRename?.let { proj ->
        AlertDialog(
            onDismissRequest = { projectToRename = null },
            title = { Text("Rename Project") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Project name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("pm_rename_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (renameText.isNotBlank()) onRenameProject(proj, renameText.trim())
                        projectToRename = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { projectToRename = null }) { Text("Cancel") }
            },
        )
    }

    // Delete Confirmation Dialog
    projectToDelete?.let { proj ->
        AlertDialog(
            onDismissRequest = { projectToDelete = null },
            title = { Text("Delete '${proj.name}'?") },
            text = { Text("This permanently deletes the local mesh, textures, saved depth map, and segmentation mask from this device.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteProject(proj)
                        projectToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralAlert),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { projectToDelete = null }) { Text("Cancel") }
            },
        )
    }
}
