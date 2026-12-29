package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Queue
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.camera.CameraWorkspaceScreen
import com.example.gallery.GalleryWorkspaceScreen
import com.example.storage.ProjectManagerScreen
import com.example.ui.AppDestination
import com.example.ui.PolyforgeViewModel
import com.example.ui.components.DimenzaLogoMark
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.DimenzaSplashScreen
import com.example.ui.screens.ExportScreen
import com.example.ui.screens.ModelLibraryScreen
import com.example.ui.screens.MultiPhotoScreen
import com.example.ui.screens.QueueScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SinglePhotoScreen
import com.example.ui.screens.StudioHomeScreen
import com.example.ui.screens.ViewportEditorScreen
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeCyanTint
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PolyforgeScannerTheme

private data class NavTab(
    val label: String,
    val dest: AppDestination,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

class MainActivity : ComponentActivity() {
    private val viewModel: PolyforgeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            PolyforgeScannerTheme {
                PolyforgeApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
fun PolyforgeApp(viewModel: PolyforgeViewModel) {
    val dest by viewModel.destination.collectAsStateWithLifecycle()
    val deviceCaps by viewModel.deviceCaps.collectAsStateWithLifecycle()
    val storage by viewModel.storage.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val userSettings by viewModel.userSettings.collectAsStateWithLifecycle()
    val singleState by viewModel.singleState.collectAsStateWithLifecycle()
    val multiState by viewModel.multiState.collectAsStateWithLifecycle()
    val viewportState by viewModel.viewportState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val showSplash = remember { androidx.compose.runtime.mutableStateOf(true) }
    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    if (showSplash.value) {
        DimenzaSplashScreen(onFinished = { showSplash.value = false })
        return
    }

    val runningJobCount = jobs.count { it.status == "RUNNING" }
    val showTopLevelNav = dest is AppDestination.StudioHome ||
        dest is AppDestination.Queue ||
        dest is AppDestination.Models ||
        dest is AppDestination.Settings

    val tabs = remember {
        listOf(
            NavTab("Home", AppDestination.StudioHome, Icons.Filled.ViewInAr, Icons.Outlined.ViewInAr, "nav_studio"),
            NavTab("Queue", AppDestination.Queue, Icons.Filled.Queue, Icons.Outlined.Queue, "nav_queue"),
            NavTab("Models", AppDestination.Models, Icons.Filled.Memory, Icons.Outlined.Memory, "nav_models"),
            NavTab("Settings", AppDestination.Settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"),
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar(
                        containerColor = GraphiteSurface,
                        tonalElevation = 0.dp,
                    ) {
                        tabs.forEach { tab ->
                            val selected = dest == tab.dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.navigate(tab.dest) },
                                modifier = Modifier.testTag(tab.testTag),
                                icon = {
                                    if (tab.dest == AppDestination.Queue && runningJobCount > 0) {
                                        BadgedBox(badge = { Badge { Text("$runningJobCount") } }) {
                                            Icon(
                                                if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                            )
                                        }
                                    } else {
                                        Icon(
                                            if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label,
                                        )
                                    }
                                },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ForgeCyan,
                                    selectedTextColor = ForgeCyan,
                                    indicatorColor = ForgeCyanTint,
                                    unselectedIconColor = MutedSteel,
                                    unselectedTextColor = MutedSteel,
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (showTopLevelNav && useRail) {
                    NavigationRail(
                        containerColor = GraphiteSurface,
                        header = {
                            Box(modifier = Modifier.padding(vertical = 12.dp)) {
                                DimenzaLogoMark(size = 38.dp)
                            }
                        },
                    ) {
                        tabs.forEach { tab ->
                            val selected = dest == tab.dest
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.navigate(tab.dest) },
                                modifier = Modifier.testTag(tab.testTag),
                                icon = {
                                    if (tab.dest == AppDestination.Queue && runningJobCount > 0) {
                                        BadgedBox(badge = { Badge { Text("$runningJobCount") } }) {
                                            Icon(
                                                if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                            )
                                        }
                                    } else {
                                        Icon(
                                            if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label,
                                        )
                                    }
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = ForgeCyan,
                                    selectedTextColor = ForgeCyan,
                                    indicatorColor = ForgeCyanTint,
                                    unselectedIconColor = MutedSteel,
                                    unselectedTextColor = MutedSteel,
                                ),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (val current = dest) {
                        AppDestination.StudioHome -> StudioHomeScreen(
                            deviceCaps = deviceCaps,
                            projects = projects,
                            onOpenSinglePhoto = { viewModel.navigate(AppDestination.SinglePhoto) },
                            onOpenMultiPhoto = { viewModel.navigate(AppDestination.MultiPhoto) },
                            onOpenCamera = { viewModel.navigate(AppDestination.Camera) },
                            onOpenGallery = { viewModel.navigate(AppDestination.Gallery) },
                            onOpenProjectManager = { viewModel.navigate(AppDestination.ProjectManager) },
                            onOpenProject = { viewModel.openProjectInViewport(it) },
                            onDeleteProject = { viewModel.deleteProject(it) },
                        )

                        AppDestination.Camera -> CameraWorkspaceScreen(
                            onBack = { viewModel.navigateBack() },
                            onSendSinglePhoto = { file ->
                                viewModel.importSinglePhotoFile(file)
                                viewModel.navigate(AppDestination.SinglePhoto)
                            },
                            onSendMultiPhotos = { files ->
                                viewModel.importMultiPhotoFiles(files)
                                viewModel.navigate(AppDestination.MultiPhoto)
                            },
                            onNotify = { msg ->
                                android.widget.Toast.makeText(
                                    appContext,
                                    msg,
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            },
                        )

                        AppDestination.Gallery -> GalleryWorkspaceScreen(
                            onBack = { viewModel.navigateBack() },
                            onSendSingleBitmap = { bmp, name ->
                                viewModel.importSingleBitmap(bmp, name)
                                viewModel.navigate(AppDestination.SinglePhoto)
                            },
                            onSendMultiBitmaps = { bitmaps ->
                                viewModel.importMultiBitmaps(bitmaps)
                                viewModel.navigate(AppDestination.MultiPhoto)
                            },
                            onNotify = { msg ->
                                android.widget.Toast.makeText(
                                    appContext,
                                    msg,
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            },
                        )

                        AppDestination.ProjectManager -> ProjectManagerScreen(
                            projects = projects,
                            projectsDir = viewModel.repository.projectsDir,
                            onBack = { viewModel.navigateBack() },
                            onOpenProject = { viewModel.openProjectInViewport(it) },
                            onRenameProject = { proj, newName -> viewModel.renameProject(proj, newName) },
                            onDeleteProject = { viewModel.deleteProject(it) },
                            onNewSingleProject = { viewModel.navigate(AppDestination.SinglePhoto) },
                            onNewMultiProject = { viewModel.navigate(AppDestination.MultiPhoto) },
                        )

                        AppDestination.Queue -> QueueScreen(
                            jobs = jobs,
                            onCancelJob = { viewModel.cancelJob(it) },
                            onClearFinished = { viewModel.clearFinishedJobs() },
                            onOpenProjectId = { id ->
                                projects.firstOrNull { it.id == id }?.let { viewModel.openProjectInViewport(it) }
                            },
                        )

                        AppDestination.Models -> ModelLibraryScreen(
                            models = models,
                            storage = storage,
                            deviceCaps = deviceCaps,
                            onImportModel = { id, uri -> viewModel.importLocalModelFile(id, uri) },
                            onRemoveModel = { id -> viewModel.removeLocalModelFile(id) },
                            onVerifyModels = { viewModel.verifyInstalledModels() },
                        )

                        AppDestination.Settings -> SettingsScreen(
                            settings = userSettings,
                            deviceCaps = deviceCaps,
                            storage = storage,
                            onQualityChange = { viewModel.setQualityProfile(it) },
                            onPreferGpuChange = { viewModel.setPreferGpu(it) },
                            onThermalGuardChange = { viewModel.setThermalGuard(it) },
                            onDefaultFormatChange = { viewModel.setDefaultExportFormat(it) },
                            onIncludeTexChange = { viewModel.setIncludeTextureDefault(it) },
                            onClearCache = { viewModel.clearTempCache() },
                            onClearExports = { viewModel.clearExports() },
                            onOpenAbout = { viewModel.navigate(AppDestination.About) },
                        )

                        AppDestination.About -> AboutScreen(
                            onBack = { viewModel.navigateBack() },
                        )

                        AppDestination.SinglePhoto -> SinglePhotoScreen(
                            state = singleState,
                            onBack = { viewModel.navigateBack() },
                            onProjectNameChange = { viewModel.updateSingleProjectName(it) },
                            onImportUri = { viewModel.importSinglePhoto(it) },
                            onImportFile = { viewModel.importSinglePhotoFile(it) },
                            onLoadCalibration = { viewModel.loadSingleCalibrationSample() },
                            onPreviewModeChange = { viewModel.setSinglePreviewMode(it) },
                            onSelectDetection = { viewModel.selectDetectedObject(it) },
                            onBrushModeChange = { viewModel.setBrushModeAdd(it) },
                            onBrushRadiusChange = { viewModel.setBrushRadius(it) },
                            onBrushPoint = { nx, ny -> viewModel.applyManualBrush(nx, ny) },
                            onSyncMaskArtifacts = { viewModel.rebuildMaskArtifacts() },
                            onSmoothMask = { viewModel.smoothSegmentationMask() },
                            onRefineMaskEdges = { viewModel.refineSegmentationEdges() },
                            onResetMask = { viewModel.resetSegmentationMask() },
                            onDepthStrengthChange = { v -> viewModel.updateSingleSettings { it.copy(depthStrength = v) } },
                            onBackInflationChange = { v -> viewModel.updateSingleSettings { it.copy(backInflation = v) } },
                            onCloseBackToggle = { v -> viewModel.updateSingleSettings { it.copy(closeBackGeometry = v) } },
                            onSmoothIterationsChange = { v -> viewModel.updateSingleSettings { it.copy(smoothIterations = v) } },
                            onProfileChange = { p -> viewModel.updateSingleSettings { it.copy(profile = p) } },
                            onStartReconstruction = { viewModel.startSinglePhotoReconstruction() },
                        )

                        AppDestination.MultiPhoto -> MultiPhotoScreen(
                            state = multiState,
                            onBack = { viewModel.navigateBack() },
                            onProjectNameChange = { viewModel.updateMultiProjectName(it) },
                            onAddUris = { viewModel.addMultiPhotos(it) },
                            onAddFile = { viewModel.addMultiPhotoFile(it) },
                            onLoadCalibrationSet = { viewModel.loadMultiCalibrationSamples() },
                            onRemoveItem = { viewModel.removeMultiPhotoItem(it) },
                            onClearItems = { viewModel.clearMultiPhotos() },
                            onProfileChange = { p -> viewModel.updateMultiSettings { it.copy(profile = p) } },
                            onSmoothChange = { v -> viewModel.updateMultiSettings { it.copy(smoothIterations = v) } },
                            onOptimizeToggle = { v -> viewModel.updateMultiSettings { it.copy(optimizeMesh = v) } },
                            onAtlasToggle = { v -> viewModel.updateMultiSettings { it.copy(generateTextureAtlas = v) } },
                            onRenderMatchPair = { idx -> viewModel.renderFeatureMatchPreview(idx) },
                            onStartReconstruction = { viewModel.startMultiPhotoReconstruction() },
                        )

                        is AppDestination.Viewport -> ViewportEditorScreen(
                            state = viewportState,
                            onBack = { viewModel.navigateBack() },
                            onRenderModeChange = { viewModel.setRenderMode(it) },
                            onToggleGrid = { viewModel.toggleGrid() },
                            onTogglePanMode = { viewModel.togglePanMode() },
                            onToggleCameraFrustums = { viewModel.toggleCameraFrustums() },
                            onSmooth = { viewModel.smoothActiveMesh() },
                            onSubdivide = { viewModel.subdivideActiveMesh() },
                            onCleanup = { viewModel.cleanupActiveMesh() },
                            onDecimate = { viewModel.decimateActiveMesh(0.70f) },
                            onOptimizeLevel = { viewModel.optimizeActiveMesh(it) },
                            onSaveOptimizedCopy = { viewModel.saveOptimizedCopy() },
                            onDuplicateProject = { viewModel.duplicateActiveProject() },
                            onBakeTexture = { viewModel.bakeActiveTexture() },
                            onFilterPointCloudOutliers = { viewModel.filterActivePointCloudOutliers() },
                            onApplyUvUnwrap = { viewModel.applyUvUnwrap(it) },
                            onUvTransformChange = { s, r -> viewModel.updateUvTransformPreview(s, r) },
                            onApplySaveUv = { viewModel.applyAndSaveUvTransform() },
                            onUndo = { viewModel.undoActiveMesh() },
                            onRedo = { viewModel.redoActiveMesh() },
                            onReset = { viewModel.resetActiveMesh() },
                            onSave = { viewModel.saveActiveMeshEdits() },
                            onTransformChange = { s, rx, ry, rz, tx, ty, tz ->
                                viewModel.updateTransformControls(s, rx, ry, rz, tx, ty, tz)
                            },
                            onApplyTransform = { viewModel.applyTransformToMesh() },
                            onOpenExport = { viewModel.navigate(AppDestination.Export(current.projectId)) },
                        )

                        is AppDestination.Export -> ExportScreen(
                            projectName = viewportState.project?.name ?: "Scan",
                            meshStats = viewportState.stats,
                            hasTexture = viewportState.mesh?.texturePngPath != null,
                            state = exportState,
                            onBack = { viewModel.navigateBack() },
                            onFormatChange = { viewModel.updateExportFormat(it) },
                            onFileNameChange = { viewModel.updateExportFileName(it) },
                            onIncludeTexturesChange = { viewModel.updateExportIncludeTextures(it) },
                            onOptimizationChange = { viewModel.updateExportOptimization(it) },
                            onCancelExport = { viewModel.cancelExport() },
                            onExportClick = { viewModel.runExportAndValidate() },
                            onNotify = { msg ->
                                android.widget.Toast.makeText(
                                    appContext,
                                    msg,
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            },
                        )
                    }
                }
            }
        }
    }
}
