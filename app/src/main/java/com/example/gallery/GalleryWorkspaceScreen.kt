package com.example.gallery

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.cv.ImageProcessor
import com.example.imageprocessing.ImagePreprocessor
import com.example.imageprocessing.PreprocessingConfig
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.ThinProgressBar
import com.example.ui.theme.CoralAlert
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class GalleryImportEntry(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val sha256Short: String,
    val isDuplicate: Boolean,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val originalBitmap: Bitmap,
    val workingBitmap: Bitmap,
    val rotationDeg: Int = 0,
    val warnings: List<String> = emptyList(),
)

/**
 * Full Gallery & Batch Image Preprocessing Workspace:
 * Supports Android Photo Picker (JPG/PNG/WebP), SHA-256 duplicate detection,
 * resolution/size validation, 90° rotation, non-destructive batch preprocessing
 * (auto exposure, white balance, denoise, sharpen, feature boost), and direct
 * handoff to Single Photo or Multi-Photo workspaces.
 */
@Composable
fun GalleryWorkspaceScreen(
    onBack: () -> Unit,
    onSendSingleBitmap: (Bitmap, String) -> Unit,
    onSendMultiBitmaps: (List<Bitmap>) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var entries by remember { mutableStateOf<List<GalleryImportEntry>>(emptyList()) }
    var isImporting by remember { mutableStateOf(false) }
    var batchProgress by remember { mutableStateOf(0f) }
    var isBatchProcessing by remember { mutableStateOf(false) }
    var preConfig by remember { mutableStateOf(PreprocessingConfig(sharpenStrength = 0.2f)) }

    val multiPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 24),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            isImporting = true
            val seen = entries.map { it.sha256Short }.toMutableSet()
            val added = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { idx, uri ->
                    val sha = ImagePreprocessor.computeSha256Short(context, uri)
                    val isDup = sha != "unknown" && sha in seen
                    val fileSize = try {
                        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                    } catch (_: Throwable) { 0L }
                    val bmp = ImageProcessor.decodeScaledBitmap(context, uri, 960) ?: return@mapIndexedNotNull null
                    val validation = ImagePreprocessor.validateImageFile(bmp.width, bmp.height, fileSize, sha, seen)
                    seen.add(sha)
                    GalleryImportEntry(
                        displayName = "IMG_${entries.size + idx + 1}",
                        sha256Short = sha,
                        isDuplicate = isDup,
                        width = bmp.width,
                        height = bmp.height,
                        fileSizeBytes = fileSize,
                        originalBitmap = bmp,
                        workingBitmap = bmp.copy(Bitmap.Config.ARGB_8888, false),
                        warnings = validation.warnings,
                    )
                }
            }
            entries = entries + added
            isImporting = false
            val dupCount = added.count { it.isDuplicate }
            if (dupCount > 0) {
                onNotify("Imported ${added.size} photo(s) · flagged $dupCount duplicate(s).")
            } else {
                onNotify("Imported ${added.size} photo(s) locally.")
            }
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
            IconButton(onClick = onBack, modifier = Modifier.testTag("gallery_back_btn")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Gallery & Image Prep", style = MaterialTheme.typography.titleLarge)
                Text("Non-destructive copies · Duplicate & quality checks", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
            }
            StatusPill("${entries.size} ITEMS", ForgeCyan, ForgeCyanTint)
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                StudioCard(Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { multiPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier.weight(1f).testTag("gallery_import_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
                        ) {
                            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import JPG / PNG / WebP")
                        }
                    }
                    if (isImporting) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(color = ForgeCyan, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Hashing & validating photographs…", style = MaterialTheme.typography.labelSmall, color = ForgeCyan)
                        }
                    }
                }
            }

            if (entries.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Imported Queue (${entries.size})",
                        subtitle = "${entries.count { it.isDuplicate }} duplicate(s) · Originals preserved",
                    )
                    Spacer(Modifier.height(8.dp))
                    entries.chunked(2).forEach { rowItems ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                        ) {
                            rowItems.forEach { item ->
                                Surface(
                                    color = SteelSurface,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, if (item.isDuplicate) MoltenAmber else HairlineBorder),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(110.dp),
                                        ) {
                                            Image(
                                                bitmap = item.workingBitmap.asImageBitmap(),
                                                contentDescription = item.displayName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            if (item.isDuplicate) {
                                                Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                                    StatusPill("DUP", MoltenAmber, MoltenAmberTint)
                                                }
                                            }
                                            IconButton(
                                                onClick = { entries = entries.filterNot { it.id == item.id } },
                                                modifier = Modifier.align(Alignment.TopEnd),
                                            ) {
                                                Icon(Icons.Filled.Close, contentDescription = "Remove", tint = MaterialTheme.colorScheme.onSurface)
                                            }
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(item.displayName, style = MaterialTheme.typography.labelMedium)
                                                Text("${item.width}×${item.height}", style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                                            }
                                            IconButton(
                                                onClick = {
                                                    val nextRot = (item.rotationDeg + 90) % 360
                                                    val rotated = ImagePreprocessor.rotateBitmap(item.originalBitmap, nextRot)
                                                    entries = entries.map {
                                                        if (it.id == item.id) it.copy(rotationDeg = nextRot, workingBitmap = rotated, width = rotated.width, height = rotated.height) else it
                                                    }
                                                },
                                            ) {
                                                Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotate 90°", tint = ForgeCyan, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        if (item.warnings.isNotEmpty()) {
                                            Text(
                                                item.warnings.first(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MoltenAmber,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }

                // Batch Preprocessing Controls
                item {
                    StudioCard(Modifier.fillMaxWidth()) {
                        SectionHeader("Batch Image Preprocessing", "Applies to working copies only — originals stay untouched")
                        Spacer(Modifier.height(10.dp))
                        PrepSwitch("Auto Exposure Correction", preConfig.autoExposure) { preConfig = preConfig.copy(autoExposure = it) }
                        PrepSwitch("Gray-World Color Balance", preConfig.autoWhiteBalance) { preConfig = preConfig.copy(autoWhiteBalance = it) }
                        PrepSwitch("Feature-Friendly Contrast Boost", preConfig.featureFriendlyBoost) { preConfig = preConfig.copy(featureFriendlyBoost = it) }

                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Noise Reduction", style = MaterialTheme.typography.bodySmall)
                            Text("${(preConfig.denoiseStrength * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                        }
                        Slider(
                            value = preConfig.denoiseStrength,
                            onValueChange = { preConfig = preConfig.copy(denoiseStrength = it) },
                            colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Unsharp Sharpening", style = MaterialTheme.typography.bodySmall)
                            Text("${(preConfig.sharpenStrength * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                        }
                        Slider(
                            value = preConfig.sharpenStrength,
                            onValueChange = { preConfig = preConfig.copy(sharpenStrength = it) },
                            colors = SliderDefaults.colors(thumbColor = ForgeCyan, activeTrackColor = ForgeCyan),
                        )

                        if (isBatchProcessing) {
                            Spacer(Modifier.height(8.dp))
                            ThinProgressBar(batchProgress, ForgeCyan)
                        }

                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isBatchProcessing = true
                                    batchProgress = 0f
                                    val updated = withContext(Dispatchers.Default) {
                                        entries.mapIndexed { idx, entry ->
                                            val res = ImagePreprocessor.processCopy(
                                                entry.originalBitmap,
                                                preConfig.copy(rotationDeg = entry.rotationDeg),
                                            )
                                            batchProgress = (idx + 1).toFloat() / entries.size
                                            entry.copy(workingBitmap = res.processed)
                                        }
                                    }
                                    entries = updated
                                    isBatchProcessing = false
                                    onNotify("Preprocessed ${updated.size} working copy image(s).")
                                }
                            },
                            enabled = !isBatchProcessing,
                            modifier = Modifier.fillMaxWidth().testTag("gallery_apply_prep_btn"),
                        ) {
                            Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Apply Preprocessing Batch")
                        }
                    }
                }
            }
        }

        // Bottom Handoff Bar
        if (entries.isNotEmpty()) {
            Surface(color = ObsidianBg, border = BorderStroke(1.dp, HairlineBorder)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val first = entries.first()
                            onSendSingleBitmap(first.workingBitmap, first.displayName)
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("gallery_send_single_btn"),
                    ) {
                        Text("Use First for Single 3D")
                    }
                    Button(
                        onClick = { onSendMultiBitmaps(entries.filterNot { it.isDuplicate }.map { it.workingBitmap }) },
                        enabled = entries.count { !it.isDuplicate } >= 2,
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan, contentColor = ForgeCyanOnDark),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("gallery_send_multi_btn"),
                    ) {
                        Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Multi-Photo (${entries.count { !it.isDuplicate }})")
                    }
                }
            }
        }
    }
}

@Composable
private fun PrepSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
