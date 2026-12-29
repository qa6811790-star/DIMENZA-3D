package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.device.DeviceCapabilities
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.ReconstructionMode
import com.example.data.local.ScanProjectEntity
import com.example.ui.components.DimenzaBrandAccentLine
import com.example.ui.components.DimenzaLogoMark
import com.example.ui.components.MetricChipBox
import com.example.ui.components.OfflineEngineBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.BrandMagentaTint
import com.example.ui.theme.BrandVioletTint
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.DimenzaElectricBlue
import com.example.ui.theme.DimenzaMagenta
import com.example.ui.theme.DimenzaNeonCyan
import com.example.ui.theme.DimenzaViolet
import com.example.ui.theme.EmeraldTint
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeCyanTint
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MoltenAmber
import com.example.ui.theme.MoltenAmberTint
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SteelSurface
import java.io.File

@Composable
fun StudioHomeScreen(
    deviceCaps: DeviceCapabilities,
    projects: List<ScanProjectEntity>,
    onOpenSinglePhoto: () -> Unit,
    onOpenMultiPhoto: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenProjectManager: () -> Unit,
    onOpenProject: (ScanProjectEntity) -> Unit,
    onDeleteProject: (ScanProjectEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Brand Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DimenzaLogoMark(size = 44.dp)
                        Column {
                            Text(
                                text = "DIMENZA 3D",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "NEXORA Labs · AI 3D Studio",
                                style = MaterialTheme.typography.labelSmall,
                                color = DimenzaNeonCyan,
                            )
                        }
                    }
                    OfflineEngineBadge()
                }
                DimenzaBrandAccentLine(modifier = Modifier.width(120.dp))
            }
        }

        // Live Device Telemetry Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetricChipBox(
                    label = "RAM Avail",
                    value = "${deviceCaps.availableRamMb} MB",
                    accent = ForgeCyan,
                    modifier = Modifier.weight(1f),
                )
                MetricChipBox(
                    label = "Profile",
                    value = deviceCaps.recommendedProfile.label,
                    accent = EmeraldVerified,
                    modifier = Modifier.weight(1f),
                )
                MetricChipBox(
                    label = "Thermal",
                    value = deviceCaps.thermalState.label,
                    accent = if (deviceCaps.thermalState.shouldThrottle) CoralAlert else MoltenAmber,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Quick Studio Tool Strip (CameraX, Gallery Prep, Project Manager)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickToolButton(
                    label = "Camera",
                    icon = Icons.Filled.CameraAlt,
                    accent = ForgeCyan,
                    onClick = onOpenCamera,
                    testTag = "home_open_camera_btn",
                    modifier = Modifier.weight(1f),
                )
                QuickToolButton(
                    label = "Gallery",
                    icon = Icons.Filled.PhotoLibrary,
                    accent = EmeraldVerified,
                    onClick = onOpenGallery,
                    testTag = "home_open_gallery_btn",
                    modifier = Modifier.weight(1f),
                )
                QuickToolButton(
                    label = "Projects",
                    icon = Icons.Filled.FolderOpen,
                    accent = MoltenAmber,
                    onClick = onOpenProjectManager,
                    testTag = "home_open_projects_btn",
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Workspace Launch Cards
        item {
            SectionHeader(
                title = "New Reconstruction",
                subtitle = "Zero cloud upload · Runs 100% locally on device",
            )
        }

        item {
            WorkspaceHeroCard(
                title = "Single Photo to 3D",
                subtitle = "Subject mask, on-device depth estimation, inferred hidden back shell & mesh cleanup.",
                badgeText = "DEPTH ENGINE",
                badgeColor = DimenzaNeonCyan,
                badgeBg = ForgeCyanTint,
                imageRes = R.drawable.img_single_mode_hero,
                onClick = onOpenSinglePhoto,
                testTag = "open_single_photo_workspace",
            )
        }

        item {
            WorkspaceHeroCard(
                title = "Multi-Photo Photogrammetry",
                subtitle = "Feature matching, pose ring, sparse/dense clouds, visual-hull meshing & UV atlas.",
                badgeText = "SFM + MVS",
                badgeColor = DimenzaMagenta,
                badgeBg = BrandMagentaTint,
                imageRes = R.drawable.img_multi_mode_hero,
                onClick = onOpenMultiPhoto,
                testTag = "open_multi_photo_workspace",
            )
        }

        // Recent Local Projects
        item {
            SectionHeader(
                title = "Local Projects",
                subtitle = "${projects.size} saved on device",
                trailing = {
                    TextButton(
                        onClick = onOpenProjectManager,
                        modifier = Modifier.testTag("home_manage_projects_btn"),
                    ) {
                        Text("Manage", color = ForgeCyan)
                    }
                },
            )
        }

        if (projects.isEmpty()) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Surface(
                            color = SteelSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.size(52.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.ViewInAr,
                                    contentDescription = null,
                                    tint = ForgeCyan,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "No scans saved yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "Launch Single Photo or Multi-Photo above. You can also load the built-in Calibration Sample inside either workspace to test the full pipeline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel,
                            )
                        }
                    }
                }
            }
        } else {
            items(projects, key = { it.id }) { proj ->
                ProjectListCard(
                    project = proj,
                    onClick = { onOpenProject(proj) },
                    onDelete = { onDeleteProject(proj) },
                )
            }
        }

        // Hardware Compute Footer Note
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Memory, contentDescription = null, tint = MutedSteel, modifier = Modifier.size(15.dp))
                Text(
                    text = "${deviceCaps.cpuCores} cores · ${deviceCaps.primaryAbi} · ${deviceCaps.recommendedBackend}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSteel,
                )
            }
        }
    }
}

@Composable
private fun QuickToolButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .height(56.dp)
            .testTag(testTag)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = GraphiteSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WorkspaceHeroCard(
    title: String,
    subtitle: String,
    badgeText: String,
    badgeColor: Color,
    badgeBg: Color,
    imageRes: Int,
    onClick: () -> Unit,
    testTag: String,
) {
    val previewPainter = if (LocalInspectionMode.current) painterResource(imageRes) else null

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, HairlineBorder),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 7.5f),
            ) {
                AsyncImage(
                    model = imageRes,
                    contentDescription = title,
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, ObsidianBg.copy(alpha = 0.88f)),
                            )
                        ),
                )
                Box(modifier = Modifier.padding(12.dp).align(Alignment.TopStart)) {
                    StatusPill(text = badgeText, color = badgeColor, backgroundColor = badgeBg.copy(alpha = 0.9f))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel,
                    )
                }
                Surface(
                    color = badgeBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Open $title",
                            tint = badgeColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectListCard(
    project: ScanProjectEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val isSingle = project.mode == ReconstructionMode.SINGLE_PHOTO.name
    val thumbFile = project.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("project_card_${project.id}")
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        color = GraphiteSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SteelSurface,
                modifier = Modifier.size(60.dp),
            ) {
                if (thumbFile != null) {
                    AsyncImage(
                        model = thumbFile,
                        contentDescription = project.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (isSingle) Icons.Filled.CameraAlt else Icons.Filled.Layers,
                            contentDescription = null,
                            tint = ForgeCyan,
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(
                        text = if (isSingle) "SINGLE" else "${project.photoCount} VIEWS",
                        color = if (isSingle) ForgeCyan else MoltenAmber,
                        backgroundColor = if (isSingle) ForgeCyanTint else MoltenAmberTint,
                    )
                    Text(
                        text = "${MeshProcessor.formatCompact(project.vertexCount)}v · ${MeshProcessor.formatCompact(project.triangleCount)}t",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSteel,
                    )
                }
                if (project.lastExportFormat != null) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "Exported ${project.lastExportFormat}",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldVerified,
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_project_${project.id}"),
            ) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Delete ${project.name}",
                    tint = MutedSteel,
                )
            }
        }
    }
}
