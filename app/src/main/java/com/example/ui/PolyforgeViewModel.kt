package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.cv.CalibrationSampleGenerator
import com.example.core.cv.ImageProcessor
import com.example.core.device.DeviceCapabilities
import com.example.core.device.DeviceCapabilityManager
import com.example.core.export.MeshExporter
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.ImageQualityReport
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.MeshStats
import com.example.core.geometry.MeshValidationReport
import com.example.core.geometry.QualityProfile
import com.example.core.geometry.ReconstructionMode
import com.example.core.geometry.RenderMode
import com.example.core.reconstruction.MultiPhotoAnalysis
import com.example.core.reconstruction.MultiPhotoReconstructor
import com.example.core.reconstruction.MultiPhotoSettings
import com.example.core.reconstruction.SinglePhotoIntermediate
import com.example.core.reconstruction.SinglePhotoReconstructor
import com.example.core.reconstruction.SinglePhotoSettings
import com.example.data.local.AppPreferences
import com.example.data.local.LocalModelEntity
import com.example.data.local.PolyforgeDatabase
import com.example.data.local.ReconstructionJobEntity
import com.example.data.local.ScanProjectEntity
import com.example.data.local.UserSettings
import com.example.data.repository.ProjectRepository
import com.example.data.repository.StorageSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

import com.example.aiengine.LocalAiRuntime
import com.example.depthestimation.DepthMapData
import com.example.depthestimation.DepthMapEngine
import com.example.mesh.AdvancedMeshOptimizer
import com.example.mesh.MeshCleanupReport
import com.example.mesh.MeshGenerator
import com.example.mesh.MeshOptimizer
import com.example.mesh.OptimizationComparisonReport
import com.example.mesh.OptimizationLevel
import com.example.objectdetection.DetectedObject
import com.example.objectdetection.LocalObjectDetector
import com.example.photogrammetry.FeatureMatchingEngine
import com.example.pointcloud.PointCloudEngine
import com.example.pointcloud.PointCloudStats
import com.example.segmentation.ObjectSegmenter
import com.example.segmentation.SegmentationMask
import com.example.texture.TextureBakeFormat
import com.example.texture.TextureBakeReport
import com.example.texture.TextureBaker
import com.example.texture.TextureGenerator
import com.example.uv.UvLayoutReport
import com.example.uv.UvMapper
import com.example.uv.UvUnwrapMode

sealed class AppDestination {
    data object StudioHome : AppDestination()
    data object Queue : AppDestination()
    data object Models : AppDestination()
    data object Settings : AppDestination()
    data object Camera : AppDestination()
    data object Gallery : AppDestination()
    data object ProjectManager : AppDestination()
    data object SinglePhoto : AppDestination()
    data object MultiPhoto : AppDestination()
    data object About : AppDestination()
    data class Viewport(val projectId: String) : AppDestination()
    data class Export(val projectId: String) : AppDestination()
}

data class MultiPhotoItem(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val sourceUri: Uri? = null,
    val sourceFile: File? = null,
    val thumbnail: Bitmap? = null,
    val quality: ImageQualityReport? = null,
)

data class SingleWorkspaceState(
    val projectName: String = "Scan_Single",
    val sourceBitmap: Bitmap? = null,
    val sourceFile: File? = null,
    val qualityReport: ImageQualityReport? = null,
    val intermediate: SinglePhotoIntermediate? = null,
    val detections: List<DetectedObject> = emptyList(),
    val selectedDetectionId: Int? = null,
    val segmentationMask: SegmentationMask? = null,
    val originalMask: SegmentationMask? = null,
    val maskOverlayBitmap: Bitmap? = null,
    val cutoutBitmap: Bitmap? = null,
    val depthMap: DepthMapData? = null,
    val depthPreviewBitmap: Bitmap? = null,
    val brushModeAdd: Boolean = true,
    val brushRadius: Float = 0.08f,
    val isAnalyzing: Boolean = false,
    val settings: SinglePhotoSettings = SinglePhotoSettings(),
    val previewMode: Int = 0, // 0=Detect, 1=Mask/Brush, 2=Cutout, 3=Depth
)

data class MultiWorkspaceState(
    val projectName: String = "Scan_Multi",
    val items: List<MultiPhotoItem> = emptyList(),
    val analysis: MultiPhotoAnalysis? = null,
    val isAnalyzing: Boolean = false,
    val settings: MultiPhotoSettings = MultiPhotoSettings(),
)

data class ViewportState(
    val project: ScanProjectEntity? = null,
    val mesh: MeshData? = null,
    val originalMesh: MeshData? = null,
    val undoStack: List<MeshData> = emptyList(),
    val redoStack: List<MeshData> = emptyList(),
    val stats: MeshStats? = null,
    val renderMode: RenderMode = RenderMode.SOLID,
    val scale: Float = 1.0f,
    val rotX: Float = 0f,
    val rotY: Float = 0f,
    val rotZ: Float = 0f,
    val translateX: Float = 0f,
    val translateY: Float = 0f,
    val translateZ: Float = 0f,
    val showGrid: Boolean = true,
    val showAxes: Boolean = true,
    val panMode: Boolean = false,
    val showCameraFrustums: Boolean = false,
    val isBusy: Boolean = false,
    val hasUnsavedEdits: Boolean = false,
    val cleanupReport: MeshCleanupReport? = null,
    val optReport: OptimizationComparisonReport? = null,
    val activeOptLevel: OptimizationLevel = OptimizationLevel.BALANCED,
    val bakeReport: TextureBakeReport? = null,
    val uvReport: UvLayoutReport? = null,
    val uvPreviewBitmap: Bitmap? = null,
    val activeUvMode: UvUnwrapMode = UvUnwrapMode.CYLINDRICAL,
    val uvScale: Float = 1.0f,
    val uvRotationDeg: Float = 0f,
    val pointCloudStats: PointCloudStats? = null,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
}

data class ExportState(
    val selectedFormat: ExportFormat = ExportFormat.GLB,
    val fileName: String = "dimenza_scan",
    val includeTextures: Boolean = true,
    val optimizationLevel: OptimizationLevel = OptimizationLevel.ORIGINAL,
    val estimatedSizeBytes: Long = 0L,
    val isExporting: Boolean = false,
    val report: MeshValidationReport? = null,
)

class PolyforgeViewModel(application: Application) : AndroidViewModel(application) {

    private val capabilityManager = DeviceCapabilityManager(application)
    private val db = PolyforgeDatabase.getInstance(application)
    private val prefs = AppPreferences(application)
    val repository = ProjectRepository(application, db.dao(), capabilityManager)

    private val _destination = MutableStateFlow<AppDestination>(AppDestination.StudioHome)
    val destination: StateFlow<AppDestination> = _destination.asStateFlow()

    private val _deviceCaps = MutableStateFlow(capabilityManager.inspect())
    val deviceCaps: StateFlow<DeviceCapabilities> = _deviceCaps.asStateFlow()

    private val _storage = MutableStateFlow(StorageSummary(0, 0, 0, 0))
    val storage: StateFlow<StorageSummary> = _storage.asStateFlow()

    val projects: StateFlow<List<ScanProjectEntity>> = repository.projectsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val jobs: StateFlow<List<ReconstructionJobEntity>> = repository.jobsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val models: StateFlow<List<LocalModelEntity>> = repository.modelsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val userSettings: StateFlow<UserSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    private val _singleState = MutableStateFlow(SingleWorkspaceState())
    val singleState: StateFlow<SingleWorkspaceState> = _singleState.asStateFlow()

    private val _multiState = MutableStateFlow(MultiWorkspaceState())
    val multiState: StateFlow<MultiWorkspaceState> = _multiState.asStateFlow()

    private val _viewportState = MutableStateFlow(ViewportState())
    val viewportState: StateFlow<ViewportState> = _viewportState.asStateFlow()

    private val _exportState = MutableStateFlow(ExportState())
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private val activeJobHandles = HashMap<String, Job>()
    private var exportJobHandle: Job? = null

    init {
        viewModelScope.launch {
            repository.seedModelCatalogIfNeeded()
            refreshTelemetryAndStorage()
        }
    }

    fun navigate(dest: AppDestination) {
        _destination.value = dest
        if (dest is AppDestination.Settings || dest is AppDestination.Models) {
            refreshTelemetryAndStorage()
        }
    }

    fun navigateBack() {
        val current = _destination.value
        _destination.value = when (current) {
            is AppDestination.Export -> AppDestination.Viewport(current.projectId)
            is AppDestination.Viewport,
            AppDestination.Camera,
            AppDestination.Gallery,
            AppDestination.ProjectManager,
            AppDestination.SinglePhoto,
            AppDestination.MultiPhoto -> AppDestination.StudioHome
            AppDestination.Queue,
            AppDestination.Models,
            AppDestination.Settings -> AppDestination.StudioHome
            AppDestination.About -> AppDestination.Settings
            AppDestination.StudioHome -> AppDestination.StudioHome
        }
    }

    fun refreshTelemetryAndStorage() {
        viewModelScope.launch {
            _deviceCaps.value = capabilityManager.inspect()
            _storage.value = repository.computeStorageSummary()
        }
    }

    // ---- Single Photo Workspace ----

    fun updateSingleProjectName(name: String) {
        _singleState.update { it.copy(projectName = name) }
    }

    fun updateSingleSettings(transform: (SinglePhotoSettings) -> SinglePhotoSettings) {
        _singleState.update { it.copy(settings = transform(it.settings)) }
    }

    fun setSinglePreviewMode(mode: Int) {
        _singleState.update { it.copy(previewMode = mode) }
    }

    fun importSinglePhoto(uri: Uri) {
        viewModelScope.launch {
            _singleState.update { it.copy(isAnalyzing = true) }
            try {
                val maxDim = resolveSafeMaxDimension(userSettings.value.qualityProfile)
                val bmp = withContext(Dispatchers.IO) {
                    ImageProcessor.decodeScaledBitmap(getApplication(), uri, maxDim)
                }
                if (bmp == null) {
                    _messages.emit("Could not decode the selected image.")
                    _singleState.update { it.copy(isAnalyzing = false) }
                    return@launch
                }
                processLoadedSingleBitmap(bmp, sourceFile = null)
            } catch (t: Throwable) {
                _messages.emit("Failed to load image: ${t.message}")
                _singleState.update { it.copy(isAnalyzing = false) }
            }
        }
    }

    fun importSinglePhotoFile(file: File) {
        viewModelScope.launch {
            _singleState.update { it.copy(isAnalyzing = true) }
            val maxDim = resolveSafeMaxDimension(userSettings.value.qualityProfile)
            val bmp = withContext(Dispatchers.IO) {
                ImageProcessor.decodeScaledBitmap(file, maxDim)
            }
            if (bmp != null) {
                processLoadedSingleBitmap(bmp, sourceFile = file)
            } else {
                _messages.emit("Could not read captured photo.")
                _singleState.update { it.copy(isAnalyzing = false) }
            }
        }
    }

    fun loadSingleCalibrationSample() {
        viewModelScope.launch {
            _singleState.update { it.copy(isAnalyzing = true) }
            val file = withContext(Dispatchers.IO) {
                CalibrationSampleGenerator.generateSingleSample(getApplication())
            }
            val bmp = withContext(Dispatchers.IO) {
                ImageProcessor.decodeScaledBitmap(file, 512)
            }
            if (bmp != null) {
                _singleState.update { it.copy(projectName = "Calibration_Artifact") }
                processLoadedSingleBitmap(bmp, sourceFile = file)
                _messages.emit("Loaded synthetic calibration artifact photo (local PNG).")
            } else {
                _singleState.update { it.copy(isAnalyzing = false) }
            }
        }
    }

    fun importSingleBitmap(bitmap: Bitmap, nameHint: String = "Scan_Single") {
        viewModelScope.launch {
            _singleState.update { it.copy(isAnalyzing = true, projectName = nameHint) }
            processLoadedSingleBitmap(bitmap, sourceFile = null)
        }
    }

    fun importMultiBitmaps(bitmaps: List<Bitmap>) {
        if (bitmaps.isEmpty()) return
        viewModelScope.launch {
            _multiState.update { it.copy(isAnalyzing = true) }
            val items = withContext(Dispatchers.Default) {
                bitmaps.take(24).mapIndexed { idx, bmp ->
                    MultiPhotoItem(
                        label = "Prep ${idx + 1}",
                        thumbnail = bmp,
                        quality = ImageProcessor.analyzeQuality(bmp),
                    )
                }
            }
            updateMultiItemsAndAnalyze(items)
        }
    }

    fun importMultiPhotoFiles(files: List<File>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            _multiState.update { it.copy(isAnalyzing = true) }
            val items = withContext(Dispatchers.IO) {
                files.take(24).mapIndexedNotNull { idx, file ->
                    val bmp = ImageProcessor.decodeScaledBitmap(file, 320) ?: return@mapIndexedNotNull null
                    MultiPhotoItem(
                        label = "Shot ${idx + 1}",
                        sourceFile = file,
                        thumbnail = bmp,
                        quality = ImageProcessor.analyzeQuality(bmp),
                    )
                }
            }
            updateMultiItemsAndAnalyze(items)
        }
    }

    fun selectDetectedObject(det: DetectedObject) {
        val src = _singleState.value.sourceBitmap ?: return
        viewModelScope.launch {
            _singleState.update { it.copy(isAnalyzing = true, selectedDetectionId = det.id) }
            val (mask, overlay, cutout, depthMap, depthBmp) = withContext(Dispatchers.Default) {
                val m = ObjectSegmenter.segmentWithinRegion(src, det.bounds, outSize = 96)
                val ov = ObjectSegmenter.buildOverlayBitmap(src, m)
                val cu = ObjectSegmenter.buildTransparentCutoutBitmap(src, m)
                val dm = DepthMapEngine.estimate(src, m, _singleState.value.settings.depthStrength)
                val db = DepthMapEngine.renderDepthPreviewBitmap(dm, m)
                Tuple5(m, ov, cu, dm, db)
            }
            _singleState.update {
                it.copy(
                    segmentationMask = mask,
                    originalMask = mask.copyMask(),
                    maskOverlayBitmap = overlay,
                    cutoutBitmap = cutout,
                    depthMap = depthMap,
                    depthPreviewBitmap = depthBmp,
                    isAnalyzing = false,
                )
            }
        }
    }

    fun setBrushModeAdd(isAdd: Boolean) {
        _singleState.update { it.copy(brushModeAdd = isAdd) }
    }

    fun setBrushRadius(radius: Float) {
        _singleState.update { it.copy(brushRadius = radius.coerceIn(0.03f, 0.22f)) }
    }

    fun applyManualBrush(normX: Float, normY: Float) {
        val s = _singleState.value
        val src = s.sourceBitmap ?: return
        val curMask = s.segmentationMask ?: return
        val nextMask = ObjectSegmenter.applyBrushStroke(curMask, normX, normY, s.brushRadius, s.brushModeAdd)
        val nextOverlay = ObjectSegmenter.buildOverlayBitmap(src, nextMask)
        _singleState.update { it.copy(segmentationMask = nextMask, maskOverlayBitmap = nextOverlay) }
    }

    fun rebuildMaskArtifacts() {
        val s = _singleState.value
        val src = s.sourceBitmap ?: return
        val curMask = s.segmentationMask ?: return
        viewModelScope.launch {
            val (cu, dm, db) = withContext(Dispatchers.Default) {
                val c = ObjectSegmenter.buildTransparentCutoutBitmap(src, curMask)
                val d = DepthMapEngine.estimate(src, curMask, s.settings.depthStrength)
                val dbmp = DepthMapEngine.renderDepthPreviewBitmap(d, curMask)
                Triple(c, d, dbmp)
            }
            _singleState.update { it.copy(cutoutBitmap = cu, depthMap = dm, depthPreviewBitmap = db) }
        }
    }

    fun smoothSegmentationMask() {
        val s = _singleState.value
        val src = s.sourceBitmap ?: return
        val curMask = s.segmentationMask ?: return
        viewModelScope.launch {
            val smoothed = withContext(Dispatchers.Default) { ObjectSegmenter.smoothMask(curMask, passes = 1) }
            val ov = withContext(Dispatchers.Default) { ObjectSegmenter.buildOverlayBitmap(src, smoothed) }
            _singleState.update { it.copy(segmentationMask = smoothed, maskOverlayBitmap = ov) }
            rebuildMaskArtifacts()
        }
    }

    fun refineSegmentationEdges() {
        val s = _singleState.value
        val src = s.sourceBitmap ?: return
        val curMask = s.segmentationMask ?: return
        viewModelScope.launch {
            val refined = withContext(Dispatchers.Default) { ObjectSegmenter.refineEdges(src, curMask) }
            val ov = withContext(Dispatchers.Default) { ObjectSegmenter.buildOverlayBitmap(src, refined) }
            _singleState.update { it.copy(segmentationMask = refined, maskOverlayBitmap = ov) }
            rebuildMaskArtifacts()
        }
    }

    fun resetSegmentationMask() {
        val s = _singleState.value
        val src = s.sourceBitmap ?: return
        val orig = s.originalMask ?: return
        viewModelScope.launch {
            val ov = withContext(Dispatchers.Default) { ObjectSegmenter.buildOverlayBitmap(src, orig) }
            _singleState.update { it.copy(segmentationMask = orig.copyMask(), maskOverlayBitmap = ov) }
            rebuildMaskArtifacts()
        }
    }

    private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

    private suspend fun processLoadedSingleBitmap(bmp: Bitmap, sourceFile: File?) {
        val quality = withContext(Dispatchers.Default) { ImageProcessor.analyzeQuality(bmp) }
        val detections = withContext(Dispatchers.Default) { LocalObjectDetector.detectObjects(bmp) }
        val primary = detections.firstOrNull()
        val (mask, ov, cu, dm, db) = withContext(Dispatchers.Default) {
            val m = ObjectSegmenter.segmentWithinRegion(bmp, primary?.bounds, outSize = 96)
            val overlay = ObjectSegmenter.buildOverlayBitmap(bmp, m)
            val cutout = ObjectSegmenter.buildTransparentCutoutBitmap(bmp, m)
            val depth = DepthMapEngine.estimate(bmp, m, _singleState.value.settings.depthStrength)
            val depthBmp = DepthMapEngine.renderDepthPreviewBitmap(depth, m)
            Tuple5(m, overlay, cutout, depth, depthBmp)
        }
        val inter = SinglePhotoIntermediate(ov, db, mask.foregroundRatio * 100f)
        _singleState.update {
            it.copy(
                sourceBitmap = bmp,
                sourceFile = sourceFile,
                qualityReport = quality,
                intermediate = inter,
                detections = detections,
                selectedDetectionId = primary?.id,
                segmentationMask = mask,
                originalMask = mask.copyMask(),
                maskOverlayBitmap = ov,
                cutoutBitmap = cu,
                depthMap = dm,
                depthPreviewBitmap = db,
                isAnalyzing = false,
                previewMode = 0,
            )
        }
    }

    private fun interOrNull(i: SinglePhotoIntermediate): SinglePhotoIntermediate = i

    fun startSinglePhotoReconstruction() {
        val state = _singleState.value
        val sourceBmp = state.sourceBitmap
        if (sourceBmp == null) {
            viewModelScope.launch { _messages.emit("Import a photograph first.") }
            return
        }
        val effectiveProfile = applyThermalGuard(state.settings.profile)
        val effectiveSettings = state.settings.copy(profile = effectiveProfile)
        val jobId = UUID.randomUUID().toString()
        val projectId = "pf_${UUID.randomUUID().toString().take(8)}"
        val name = state.projectName.ifBlank { "Scan_Single" }

        val jobHandle = viewModelScope.launch {
            repository.upsertJob(
                ReconstructionJobEntity(
                    id = jobId,
                    projectName = name,
                    mode = ReconstructionMode.SINGLE_PHOTO.name,
                    status = "RUNNING",
                    stageLabel = "Queued on local engine",
                    progress = 0.05f,
                    inputCount = 1,
                    qualityProfile = effectiveProfile.label,
                    createdAt = System.currentTimeMillis(),
                    completedAt = null,
                    projectId = projectId,
                    errorMessage = null,
                    warningsLog = "",
                )
            )
            _destination.value = AppDestination.Queue

            try {
                val texFile = File(repository.projectsDir, "${projectId}_tex.png")
                val maskFile = File(repository.projectsDir, "${projectId}_mask.png")
                val cutoutFile = File(repository.projectsDir, "${projectId}_cutout.png")
                val depthFile = File(repository.projectsDir, "${projectId}.pfdepth")
                withContext(Dispatchers.IO) {
                    ImageProcessor.saveBitmapPng(sourceBmp, texFile)
                    state.segmentationMask?.let { ObjectSegmenter.saveMaskPng(it, maskFile) }
                    state.cutoutBitmap?.let { ImageProcessor.saveBitmapPng(it, cutoutFile) }
                    state.depthMap?.let { DepthMapEngine.saveDepthMapBinary(it, depthFile) }
                }

                val mesh = withContext(Dispatchers.Default) {
                    SinglePhotoReconstructor.reconstruct(
                        source = sourceBmp,
                        settings = effectiveSettings,
                        texturePngPath = texFile.absolutePath,
                        customMask = state.segmentationMask,
                    ) { stage, prog ->
                        viewModelScope.launch {
                            repository.upsertJob(
                                ReconstructionJobEntity(
                                    id = jobId,
                                    projectName = name,
                                    mode = ReconstructionMode.SINGLE_PHOTO.name,
                                    status = "RUNNING",
                                    stageLabel = stage,
                                    progress = prog,
                                    inputCount = 1,
                                    qualityProfile = effectiveProfile.label,
                                    createdAt = System.currentTimeMillis(),
                                    completedAt = null,
                                    projectId = projectId,
                                    errorMessage = null,
                                    warningsLog = "",
                                )
                            )
                        }
                    }
                }

                val meshFile = repository.saveMeshFile(projectId, mesh)
                val stats = MeshProcessor.computeStats(mesh)
                val qualityScore = state.qualityReport?.overallScore ?: 75f
                val entity = ScanProjectEntity(
                    id = projectId,
                    name = name,
                    mode = ReconstructionMode.SINGLE_PHOTO.name,
                    createdAt = System.currentTimeMillis(),
                    meshFilePath = meshFile.absolutePath,
                    texturePngPath = texFile.absolutePath,
                    thumbnailPath = texFile.absolutePath,
                    vertexCount = stats.vertexCount,
                    edgeCount = stats.edgeCount,
                    triangleCount = stats.triangleCount,
                    photographedTriangles = stats.photographedTriangles,
                    inferredTriangles = stats.inferredTriangles,
                    qualityScore = qualityScore,
                    engineLabel = mesh.engineLabel,
                    warningsSummary = mesh.warnings.joinToString("\n"),
                    photoCount = 1,
                    coveragePercent = 35f,
                    lastExportPath = null,
                    lastExportFormat = null,
                )
                repository.upsertProject(entity)
                repository.upsertJob(
                    ReconstructionJobEntity(
                        id = jobId,
                        projectName = name,
                        mode = ReconstructionMode.SINGLE_PHOTO.name,
                        status = "COMPLETED",
                        stageLabel = "Ready — ${MeshProcessor.formatCompact(stats.triangleCount)} tris",
                        progress = 1f,
                        inputCount = 1,
                        qualityProfile = effectiveProfile.label,
                        createdAt = System.currentTimeMillis(),
                        completedAt = System.currentTimeMillis(),
                        projectId = projectId,
                        errorMessage = null,
                        warningsLog = mesh.warnings.joinToString("\n"),
                    )
                )
                refreshTelemetryAndStorage()
                openProjectInViewport(entity, preloadedMesh = mesh)
            } catch (_: CancellationException) {
                repository.upsertJob(
                    ReconstructionJobEntity(
                        id = jobId,
                        projectName = name,
                        mode = ReconstructionMode.SINGLE_PHOTO.name,
                        status = "CANCELLED",
                        stageLabel = "Cancelled by user",
                        progress = 0f,
                        inputCount = 1,
                        qualityProfile = effectiveProfile.label,
                        createdAt = System.currentTimeMillis(),
                        completedAt = System.currentTimeMillis(),
                        projectId = null,
                        errorMessage = null,
                        warningsLog = "",
                    )
                )
            } catch (t: Throwable) {
                repository.upsertJob(
                    ReconstructionJobEntity(
                        id = jobId,
                        projectName = name,
                        mode = ReconstructionMode.SINGLE_PHOTO.name,
                        status = "FAILED",
                        stageLabel = "Error",
                        progress = 0f,
                        inputCount = 1,
                        qualityProfile = effectiveProfile.label,
                        createdAt = System.currentTimeMillis(),
                        completedAt = System.currentTimeMillis(),
                        projectId = null,
                        errorMessage = t.message ?: "Reconstruction failed",
                        warningsLog = "",
                    )
                )
                _messages.emit("Reconstruction failed: ${t.message}")
            } finally {
                activeJobHandles.remove(jobId)
            }
        }
        activeJobHandles[jobId] = jobHandle
    }

    // ---- Multi-Photo Workspace ----

    fun updateMultiProjectName(name: String) {
        _multiState.update { it.copy(projectName = name) }
    }

    fun updateMultiSettings(transform: (MultiPhotoSettings) -> MultiPhotoSettings) {
        _multiState.update { it.copy(settings = transform(it.settings)) }
    }

    fun addMultiPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _multiState.update { it.copy(isAnalyzing = true) }
            val existing = _multiState.value.items
            val newItems = withContext(Dispatchers.IO) {
                uris.take(24).mapIndexedNotNull { idx, uri ->
                    val bmp = ImageProcessor.decodeScaledBitmap(getApplication(), uri, 320) ?: return@mapIndexedNotNull null
                    val q = ImageProcessor.analyzeQuality(bmp)
                    MultiPhotoItem(
                        label = "View ${existing.size + idx + 1}",
                        sourceUri = uri,
                        thumbnail = bmp,
                        quality = q,
                    )
                }
            }
            val combined = (existing + newItems).take(24)
            updateMultiItemsAndAnalyze(combined)
        }
    }

    fun addMultiPhotoFile(file: File) {
        viewModelScope.launch {
            _multiState.update { it.copy(isAnalyzing = true) }
            val existing = _multiState.value.items
            val item = withContext(Dispatchers.IO) {
                val bmp = ImageProcessor.decodeScaledBitmap(file, 320) ?: return@withContext null
                MultiPhotoItem(
                    label = "Shot ${existing.size + 1}",
                    sourceFile = file,
                    thumbnail = bmp,
                    quality = ImageProcessor.analyzeQuality(bmp),
                )
            }
            if (item != null) {
                updateMultiItemsAndAnalyze((existing + item).take(24))
            } else {
                _multiState.update { it.copy(isAnalyzing = false) }
            }
        }
    }

    fun loadMultiCalibrationSamples() {
        viewModelScope.launch {
            _multiState.update { it.copy(isAnalyzing = true, projectName = "Calibration_Orbit_8x") }
            val items = withContext(Dispatchers.IO) {
                val files = CalibrationSampleGenerator.generateMultiViewSamples(getApplication(), viewCount = 8)
                files.mapIndexedNotNull { idx, file ->
                    val bmp = ImageProcessor.decodeScaledBitmap(file, 320) ?: return@mapIndexedNotNull null
                    MultiPhotoItem(
                        label = "${idx * 45}°",
                        sourceFile = file,
                        thumbnail = bmp,
                        quality = ImageProcessor.analyzeQuality(bmp),
                    )
                }
            }
            updateMultiItemsAndAnalyze(items)
            _messages.emit("Loaded 8 synthetic orbiting calibration photos (360° coverage).")
        }
    }

    fun removeMultiPhotoItem(id: String) {
        val next = _multiState.value.items.filterNot { it.id == id }
        viewModelScope.launch {
            _multiState.update { it.copy(isAnalyzing = true) }
            updateMultiItemsAndAnalyze(next)
        }
    }

    fun clearMultiPhotos() {
        _multiState.update { it.copy(items = emptyList(), analysis = null, isAnalyzing = false) }
    }

    private suspend fun updateMultiItemsAndAnalyze(items: List<MultiPhotoItem>) {
        val bmps = items.mapNotNull { it.thumbnail }
        val analysis = withContext(Dispatchers.Default) {
            MultiPhotoReconstructor.analyzePhotoSet(bmps)
        }
        _multiState.update {
            it.copy(items = items, analysis = analysis, isAnalyzing = false)
        }
    }

    fun startMultiPhotoReconstruction() {
        val state = _multiState.value
        val bitmaps = state.items.mapNotNull { it.thumbnail }
        if (bitmaps.size < 2) {
            viewModelScope.launch { _messages.emit("Add at least 2 overlapping photographs (6–12 recommended).") }
            return
        }
        val effectiveProfile = applyThermalGuard(state.settings.profile)
        val effectiveSettings = state.settings.copy(profile = effectiveProfile)
        val jobId = UUID.randomUUID().toString()
        val projectId = "pf_${UUID.randomUUID().toString().take(8)}"
        val name = state.projectName.ifBlank { "Scan_Multi" }

        val jobHandle = viewModelScope.launch {
            repository.upsertJob(
                ReconstructionJobEntity(
                    id = jobId,
                    projectName = name,
                    mode = ReconstructionMode.MULTI_PHOTO.name,
                    status = "RUNNING",
                    stageLabel = "Preparing multi-view set",
                    progress = 0.04f,
                    inputCount = bitmaps.size,
                    qualityProfile = effectiveProfile.label,
                    createdAt = System.currentTimeMillis(),
                    completedAt = null,
                    projectId = projectId,
                    errorMessage = null,
                    warningsLog = "",
                )
            )
            _destination.value = AppDestination.Queue

            try {
                val thumbFile = File(repository.projectsDir, "${projectId}_thumb.png")
                withContext(Dispatchers.IO) { ImageProcessor.saveBitmapPng(bitmaps.first(), thumbFile) }
                val atlasFile = File(repository.projectsDir, "${projectId}_atlas.png")

                val mesh = withContext(Dispatchers.Default) {
                    MultiPhotoReconstructor.reconstruct(
                        bitmaps = bitmaps,
                        settings = effectiveSettings,
                        atlasPngOutput = { atlasBmp ->
                            ImageProcessor.saveBitmapPng(atlasBmp, atlasFile).absolutePath
                        },
                    ) { stage, prog ->
                        viewModelScope.launch {
                            repository.upsertJob(
                                ReconstructionJobEntity(
                                    id = jobId,
                                    projectName = name,
                                    mode = ReconstructionMode.MULTI_PHOTO.name,
                                    status = "RUNNING",
                                    stageLabel = stage,
                                    progress = prog,
                                    inputCount = bitmaps.size,
                                    qualityProfile = effectiveProfile.label,
                                    createdAt = System.currentTimeMillis(),
                                    completedAt = null,
                                    projectId = projectId,
                                    errorMessage = null,
                                    warningsLog = "",
                                )
                            )
                        }
                    }
                }

                val meshFile = repository.saveMeshFile(projectId, mesh)
                // Persist Step 14 & Step 19 binary artifacts alongside .pfmesh
                withContext(Dispatchers.IO) {
                    if (mesh.pointCloud.isNotEmpty()) {
                        PointCloudEngine.savePointCloudBinary(mesh.pointCloud, File(repository.projectsDir, "${projectId}.pfcloud"))
                    }
                    if (mesh.uvs.isNotEmpty()) {
                        UvMapper.saveUvMapBinary(mesh.uvs, File(repository.projectsDir, "${projectId}.pfuv"))
                    }
                }
                val stats = MeshProcessor.computeStats(mesh)
                val covPct = state.analysis?.coveragePercent ?: 100f
                val avgQ = state.analysis?.avgSharpness ?: 75f

                val entity = ScanProjectEntity(
                    id = projectId,
                    name = name,
                    mode = ReconstructionMode.MULTI_PHOTO.name,
                    createdAt = System.currentTimeMillis(),
                    meshFilePath = meshFile.absolutePath,
                    texturePngPath = mesh.texturePngPath,
                    thumbnailPath = thumbFile.absolutePath,
                    vertexCount = stats.vertexCount,
                    edgeCount = stats.edgeCount,
                    triangleCount = stats.triangleCount,
                    photographedTriangles = stats.photographedTriangles,
                    inferredTriangles = stats.inferredTriangles,
                    qualityScore = avgQ,
                    engineLabel = mesh.engineLabel,
                    warningsSummary = mesh.warnings.joinToString("\n"),
                    photoCount = bitmaps.size,
                    coveragePercent = covPct,
                    lastExportPath = null,
                    lastExportFormat = null,
                )
                repository.upsertProject(entity)
                repository.upsertJob(
                    ReconstructionJobEntity(
                        id = jobId,
                        projectName = name,
                        mode = ReconstructionMode.MULTI_PHOTO.name,
                        status = "COMPLETED",
                        stageLabel = "Ready — ${MeshProcessor.formatCompact(stats.triangleCount)} tris",
                        progress = 1f,
                        inputCount = bitmaps.size,
                        qualityProfile = effectiveProfile.label,
                        createdAt = System.currentTimeMillis(),
                        completedAt = System.currentTimeMillis(),
                        projectId = projectId,
                        errorMessage = null,
                        warningsLog = mesh.warnings.joinToString("\n"),
                    )
                )
                refreshTelemetryAndStorage()
                openProjectInViewport(entity, preloadedMesh = mesh)
            } catch (_: CancellationException) {
                repository.upsertJob(
                    ReconstructionJobEntity(
                        id = jobId,
                        projectName = name,
                        mode = ReconstructionMode.MULTI_PHOTO.name,
                        status = "CANCELLED",
                        stageLabel = "Cancelled by user",
                        progress = 0f,
                        inputCount = bitmaps.size,
                        qualityProfile = effectiveProfile.label,
                        createdAt = System.currentTimeMillis(),
                        completedAt = System.currentTimeMillis(),
                        projectId = null,
                        errorMessage = null,
                        warningsLog = "",
                    )
                )
            } catch (t: Throwable) {
                repository.upsertJob(
                    ReconstructionJobEntity(
                        id = jobId,
                        projectName = name,
                        mode = ReconstructionMode.MULTI_PHOTO.name,
                        status = "FAILED",
                        stageLabel = "Error",
                        progress = 0f,
                        inputCount = bitmaps.size,
                        qualityProfile = effectiveProfile.label,
                        createdAt = System.currentTimeMillis(),
                        completedAt = System.currentTimeMillis(),
                        projectId = null,
                        errorMessage = t.message ?: "Photogrammetry failed",
                        warningsLog = "",
                    )
                )
                _messages.emit("Photogrammetry failed: ${t.message}")
            } finally {
                activeJobHandles.remove(jobId)
            }
        }
        activeJobHandles[jobId] = jobHandle
    }

    fun cancelJob(jobId: String) {
        activeJobHandles[jobId]?.cancel()
    }

    fun clearFinishedJobs() {
        viewModelScope.launch { repository.clearFinishedJobs() }
    }

    // ---- Projects & 3D Viewport Editing ----

    fun openProjectInViewport(project: ScanProjectEntity, preloadedMesh: MeshData? = null) {
        viewModelScope.launch {
            _viewportState.value = ViewportState(project = project, isBusy = true)
            _destination.value = AppDestination.Viewport(project.id)
            val mesh = preloadedMesh ?: repository.loadMeshFile(project.meshFilePath)
            if (mesh == null) {
                _messages.emit("Project geometry file missing or corrupted.")
                _destination.value = AppDestination.StudioHome
                return@launch
            }
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(mesh) }
            val pcStats = withContext(Dispatchers.Default) { PointCloudEngine.computeStats(mesh.pointCloud) }
            val uvRep = withContext(Dispatchers.Default) { UvMapper.inspectUvLayout(mesh, UvUnwrapMode.CYLINDRICAL) }
            val uvBmp = withContext(Dispatchers.Default) {
                val tex = TextureGenerator.loadTexturePreview(mesh.texturePngPath, maxDim = 320)
                val rendered = UvMapper.renderUvLayoutBitmap(mesh, size = 320, textureBitmap = tex)
                tex?.recycle()
                rendered
            }
            _viewportState.value = ViewportState(
                project = project,
                mesh = mesh,
                originalMesh = mesh,
                stats = stats,
                renderMode = RenderMode.SOLID,
                isBusy = false,
                uvReport = uvRep,
                uvPreviewBitmap = uvBmp,
                pointCloudStats = pcStats,
            )
            _exportState.update {
                val est = MeshExporter.estimateExportSizeBytes(
                    mesh = mesh,
                    format = userSettings.value.defaultExportFormat,
                    includeTextures = userSettings.value.includeTextureOnExport,
                )
                it.copy(
                    fileName = project.name.replace(Regex("[^a-zA-Z0-9_-]"), "_"),
                    selectedFormat = userSettings.value.defaultExportFormat,
                    includeTextures = userSettings.value.includeTextureOnExport,
                    optimizationLevel = OptimizationLevel.ORIGINAL,
                    estimatedSizeBytes = est,
                    report = null,
                )
            }
        }
    }

    fun renameProject(project: ScanProjectEntity, newName: String) {
        viewModelScope.launch {
            val updated = project.copy(name = newName.trim().ifBlank { project.name })
            repository.upsertProject(updated)
            if (_viewportState.value.project?.id == project.id) {
                _viewportState.update { it.copy(project = updated) }
            }
            _messages.emit("Renamed project to '${updated.name}'.")
        }
    }

    fun deleteProject(project: ScanProjectEntity) {
        viewModelScope.launch {
            // Also clean up DIMENZA saved mask/cutout/depth/cloud/uv artifacts
            File(repository.projectsDir, "${project.id}_mask.png").delete()
            File(repository.projectsDir, "${project.id}_cutout.png").delete()
            File(repository.projectsDir, "${project.id}.pfdepth").delete()
            File(repository.projectsDir, "${project.id}.pfcloud").delete()
            File(repository.projectsDir, "${project.id}.pfuv").delete()
            repository.deleteProject(project)
            refreshTelemetryAndStorage()
            _messages.emit("Deleted '${project.name}'.")
        }
    }

    fun setRenderMode(mode: RenderMode) {
        _viewportState.update { it.copy(renderMode = mode) }
    }

    fun toggleGrid() {
        _viewportState.update { it.copy(showGrid = !it.showGrid) }
    }

    fun toggleAxes() {
        _viewportState.update { it.copy(showAxes = !it.showAxes) }
    }

    fun togglePanMode() {
        _viewportState.update { it.copy(panMode = !it.panMode) }
    }

    fun toggleCameraFrustums() {
        _viewportState.update { it.copy(showCameraFrustums = !it.showCameraFrustums) }
    }

    fun updateTransformControls(
        scale: Float? = null,
        rotX: Float? = null,
        rotY: Float? = null,
        rotZ: Float? = null,
        tx: Float? = null,
        ty: Float? = null,
        tz: Float? = null,
    ) {
        _viewportState.update { s ->
            s.copy(
                scale = scale ?: s.scale,
                rotX = rotX ?: s.rotX,
                rotY = rotY ?: s.rotY,
                rotZ = rotZ ?: s.rotZ,
                translateX = tx ?: s.translateX,
                translateY = ty ?: s.translateY,
                translateZ = tz ?: s.translateZ,
                hasUnsavedEdits = true,
            )
        }
    }

    fun applyTransformToMesh() {
        val vs = _viewportState.value
        val cur = vs.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val updated = withContext(Dispatchers.Default) {
                val transformed = MeshProcessor.transform(cur, vs.scale, vs.rotX, vs.rotY, vs.rotZ)
                if (vs.translateX != 0f || vs.translateY != 0f || vs.translateZ != 0f) {
                    val p = transformed.positions.copyOf()
                    var i = 0
                    while (i + 2 < p.size) {
                        p[i] += vs.translateX
                        p[i + 1] += vs.translateY
                        p[i + 2] += vs.translateZ
                        i += 3
                    }
                    transformed.copy(positions = p)
                } else transformed
            }
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(updated) }
            _viewportState.update {
                it.copy(
                    undoStack = (it.undoStack + cur).takeLast(10),
                    redoStack = emptyList(),
                    mesh = updated,
                    stats = stats,
                    scale = 1f,
                    rotX = 0f,
                    rotY = 0f,
                    rotZ = 0f,
                    translateX = 0f,
                    translateY = 0f,
                    translateZ = 0f,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit("Applied move, scale & rotation transform.")
        }
    }

    fun undoActiveMesh() {
        val vs = _viewportState.value
        val cur = vs.mesh ?: return
        val prev = vs.undoStack.lastOrNull() ?: return
        viewModelScope.launch {
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(prev) }
            _viewportState.update {
                it.copy(
                    mesh = prev,
                    stats = stats,
                    undoStack = it.undoStack.dropLast(1),
                    redoStack = (it.redoStack + cur).takeLast(10),
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit("Undid last mesh edit.")
        }
    }

    fun redoActiveMesh() {
        val vs = _viewportState.value
        val cur = vs.mesh ?: return
        val next = vs.redoStack.lastOrNull() ?: return
        viewModelScope.launch {
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(next) }
            _viewportState.update {
                it.copy(
                    mesh = next,
                    stats = stats,
                    undoStack = (it.undoStack + cur).takeLast(10),
                    redoStack = it.redoStack.dropLast(1),
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit("Redid mesh edit.")
        }
    }

    fun smoothActiveMesh() = runMeshEdit("Smoothing mesh (Taubin)…") {
        MeshProcessor.taubinSmooth(it, iterations = 2)
    }

    fun subdivideActiveMesh() = runMeshEdit("Subdividing triangles (1→4 midpoint)…") {
        MeshGenerator.subdivideMidpoint(it, smoothAfter = true)
    }

    fun cleanupActiveMesh() {
        val cur = _viewportState.value.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val (cleaned, report) = withContext(Dispatchers.Default) {
                MeshOptimizer.runFullCleanupAndOptimize(cur, weldEpsilon = 1e-4f, fillSmallHoles = true)
            }
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(cleaned) }
            _viewportState.update {
                it.copy(
                    undoStack = (it.undoStack + cur).takeLast(10),
                    redoStack = emptyList(),
                    mesh = cleaned,
                    stats = stats,
                    cleanupReport = report,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit("Cleanup: ${report.summaryLine}")
        }
    }

    fun optimizeActiveMesh(level: OptimizationLevel) {
        val cur = _viewportState.value.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true, activeOptLevel = level) }
            val (optMesh, report) = withContext(Dispatchers.Default) {
                AdvancedMeshOptimizer.optimize(cur, level)
            }
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(optMesh) }
            _viewportState.update {
                it.copy(
                    undoStack = (it.undoStack + cur).takeLast(10),
                    redoStack = emptyList(),
                    mesh = optMesh,
                    stats = stats,
                    optReport = report,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit(report.summaryLine)
        }
    }

    fun decimateActiveMesh(ratio: Float = 0.70f) = optimizeActiveMesh(OptimizationLevel.BALANCED)

    fun saveOptimizedCopy(level: OptimizationLevel = _viewportState.value.activeOptLevel) {
        val vs = _viewportState.value
        val srcProj = vs.project ?: return
        val srcMesh = vs.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val newId = UUID.randomUUID().toString()
            val (optMesh, optRep) = withContext(Dispatchers.Default) {
                AdvancedMeshOptimizer.optimize(srcMesh, level)
            }
            val meshFile = repository.saveMeshFile(newId, optMesh)
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(optMesh) }
            val copyEntity = srcProj.copy(
                id = newId,
                name = "${srcProj.name}_${level.label.lowercase()}",
                createdAt = System.currentTimeMillis(),
                meshFilePath = meshFile.absolutePath,
                vertexCount = stats.vertexCount,
                edgeCount = stats.edgeCount,
                triangleCount = stats.triangleCount,
                photographedTriangles = stats.photographedTriangles,
                inferredTriangles = stats.inferredTriangles,
                lastExportPath = null,
                lastExportFormat = null,
            )
            repository.upsertProject(copyEntity)
            refreshTelemetryAndStorage()
            _viewportState.update { it.copy(isBusy = false, optReport = optRep) }
            _messages.emit("Saved optimized copy '${copyEntity.name}' (-${optRep.triangleReductionPercent.toInt()}% tris).")
        }
    }

    fun duplicateActiveProject() {
        val vs = _viewportState.value
        val srcProj = vs.project ?: return
        val srcMesh = vs.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val newId = UUID.randomUUID().toString()
            val meshFile = repository.saveMeshFile(newId, srcMesh)
            val copyEntity = srcProj.copy(
                id = newId,
                name = "${srcProj.name}_copy",
                createdAt = System.currentTimeMillis(),
                meshFilePath = meshFile.absolutePath,
                lastExportPath = null,
                lastExportFormat = null,
            )
            repository.upsertProject(copyEntity)
            refreshTelemetryAndStorage()
            _viewportState.update { it.copy(isBusy = false) }
            _messages.emit("Duplicated project as '${copyEntity.name}'.")
        }
    }

    fun bakeActiveTexture(
        resolution: Int = 512,
        format: TextureBakeFormat = TextureBakeFormat.PNG,
    ) {
        val vs = _viewportState.value
        val proj = vs.project ?: return
        val cur = vs.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val (bakedMesh, report, previewBmp) = withContext(Dispatchers.Default) {
                val srcBitmaps = buildList {
                    _singleState.value.cutoutBitmap?.let { add(it) }
                        ?: _singleState.value.sourceBitmap?.let { add(it) }
                    if (isEmpty()) {
                        _multiState.value.items.mapNotNull { it.thumbnail }.forEach { add(it) }
                    }
                }
                val (atlasBmp, bakeRep) = TextureBaker.bakeTextureAtlas(
                    mesh = cur,
                    sourceViews = srcBitmaps,
                    cameraPoses = cur.cameraPoses,
                    outputDir = repository.projectsDir,
                    baseName = proj.id,
                    resolution = resolution,
                    format = format,
                )
                val updatedMesh = cur.copy(texturePngPath = bakeRep.outputFilePath)
                val uvPreview = UvMapper.renderUvLayoutBitmap(updatedMesh, size = 320, textureBitmap = atlasBmp)
                atlasBmp.recycle()
                Triple(updatedMesh, bakeRep, uvPreview)
            }
            _viewportState.update {
                it.copy(
                    undoStack = (it.undoStack + cur).takeLast(10),
                    redoStack = emptyList(),
                    mesh = bakedMesh,
                    bakeReport = report,
                    uvPreviewBitmap = previewBmp,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit(report.summaryLine)
        }
    }

    fun applyUvUnwrap(mode: UvUnwrapMode) {
        val vs = _viewportState.value
        val cur = vs.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val (mapped, report, bmp) = withContext(Dispatchers.Default) {
                val (m, r) = UvMapper.generateUvMap(cur, mode)
                val tex = TextureGenerator.loadTexturePreview(m.texturePngPath, maxDim = 320)
                val preview = UvMapper.renderUvLayoutBitmap(m, size = 320, textureBitmap = tex)
                tex?.recycle()
                Triple(m, r, preview)
            }
            _viewportState.update {
                it.copy(
                    mesh = mapped,
                    activeUvMode = mode,
                    uvScale = 1f,
                    uvRotationDeg = 0f,
                    uvReport = report,
                    uvPreviewBitmap = bmp,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit("UV unwrapped (${mode.label}): ${report.islandCount} island(s), ${report.overlappingPairs} overlap(s).")
        }
    }

    fun updateUvTransformPreview(scale: Float? = null, rotDeg: Float? = null) {
        _viewportState.update {
            it.copy(uvScale = scale ?: it.uvScale, uvRotationDeg = rotDeg ?: it.uvRotationDeg)
        }
    }

    fun applyAndSaveUvTransform() {
        val vs = _viewportState.value
        val cur = vs.mesh ?: return
        val proj = vs.project
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val (mapped, report, bmp) = withContext(Dispatchers.Default) {
                val m = UvMapper.transformUvs(cur, scaleU = vs.uvScale, scaleV = vs.uvScale, rotationDeg = vs.uvRotationDeg)
                val r = UvMapper.inspectUvLayout(m, vs.activeUvMode)
                val tex = TextureGenerator.loadTexturePreview(m.texturePngPath, maxDim = 320)
                val preview = UvMapper.renderUvLayoutBitmap(m, size = 320, textureBitmap = tex)
                tex?.recycle()
                if (proj != null) {
                    UvMapper.saveUvMapBinary(m.uvs, File(repository.projectsDir, "${proj.id}.pfuv"))
                }
                Triple(m, r, preview)
            }
            _viewportState.update {
                it.copy(
                    mesh = mapped,
                    uvReport = report,
                    uvPreviewBitmap = bmp,
                    uvScale = 1f,
                    uvRotationDeg = 0f,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit("UV transform applied & saved (.pfuv).")
        }
    }

    fun filterActivePointCloudOutliers() {
        val cur = _viewportState.value.mesh ?: return
        if (cur.pointCloud.isEmpty()) return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val (filtered, removed, pcStats) = withContext(Dispatchers.Default) {
                val (kept, rem) = PointCloudEngine.filterStatisticalOutliers(cur.pointCloud)
                Triple(kept, rem, PointCloudEngine.computeStats(kept))
            }
            val updated = cur.copy(pointCloud = filtered)
            _viewportState.update {
                it.copy(mesh = updated, pointCloudStats = pcStats, isBusy = false, hasUnsavedEdits = true)
            }
            _messages.emit("SOR filter removed $removed outlier point(s).")
        }
    }

    suspend fun renderFeatureMatchPreview(pairIndex: Int): Bitmap? = withContext(Dispatchers.Default) {
        val ms = _multiState.value
        val analysis = ms.analysis ?: return@withContext null
        val pair = analysis.detailedPairs.getOrNull(pairIndex) ?: return@withContext null
        val bmpA = ms.items.getOrNull(pair.viewA)?.thumbnail ?: return@withContext null
        val bmpB = ms.items.getOrNull(pair.viewB)?.thumbnail ?: return@withContext null
        FeatureMatchingEngine.renderFeatureMatchesBitmap(bmpA, bmpB, pair)
    }

    fun resetActiveMesh() {
        val orig = _viewportState.value.originalMesh ?: return
        viewModelScope.launch {
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(orig) }
            _viewportState.update {
                it.copy(mesh = orig, stats = stats, scale = 1f, rotX = 0f, rotY = 0f, rotZ = 0f, hasUnsavedEdits = false)
            }
            _messages.emit("Restored original reconstructed mesh.")
        }
    }

    fun saveActiveMeshEdits() {
        val vs = _viewportState.value
        val proj = vs.project ?: return
        val mesh = vs.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val meshFile = repository.saveMeshFile(proj.id, mesh)
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(mesh) }
            val updatedProj = proj.copy(
                meshFilePath = meshFile.absolutePath,
                vertexCount = stats.vertexCount,
                edgeCount = stats.edgeCount,
                triangleCount = stats.triangleCount,
                photographedTriangles = stats.photographedTriangles,
                inferredTriangles = stats.inferredTriangles,
            )
            repository.upsertProject(updatedProj)
            _viewportState.update {
                it.copy(project = updatedProj, originalMesh = mesh, stats = stats, isBusy = false, hasUnsavedEdits = false)
            }
            refreshTelemetryAndStorage()
            _messages.emit("Saved mesh edits locally.")
        }
    }

    private fun runMeshEdit(msg: String, op: (MeshData) -> MeshData) {
        val cur = _viewportState.value.mesh ?: return
        viewModelScope.launch {
            _viewportState.update { it.copy(isBusy = true) }
            val edited = withContext(Dispatchers.Default) { op(cur) }
            val stats = withContext(Dispatchers.Default) { MeshProcessor.computeStats(edited) }
            _viewportState.update {
                it.copy(
                    undoStack = (it.undoStack + cur).takeLast(10),
                    redoStack = emptyList(),
                    mesh = edited,
                    stats = stats,
                    isBusy = false,
                    hasUnsavedEdits = true,
                )
            }
            _messages.emit(msg)
        }
    }

    // ---- Export ----

    private fun refreshExportEstimate(state: ExportState): Long {
        val mesh = _viewportState.value.mesh ?: return 0L
        val rawEst = MeshExporter.estimateExportSizeBytes(mesh, state.selectedFormat, state.includeTextures)
        val ratio = state.optimizationLevel.targetKeepRatio.toDouble()
        return (rawEst * ratio).toLong().coerceAtLeast(512L)
    }

    fun updateExportFormat(format: ExportFormat) {
        _exportState.update {
            val next = it.copy(selectedFormat = format, report = null)
            next.copy(estimatedSizeBytes = refreshExportEstimate(next))
        }
    }

    fun updateExportFileName(name: String) {
        _exportState.update { it.copy(fileName = name, report = null) }
    }

    fun updateExportIncludeTextures(include: Boolean) {
        _exportState.update {
            val next = it.copy(includeTextures = include, report = null)
            next.copy(estimatedSizeBytes = refreshExportEstimate(next))
        }
    }

    fun updateExportOptimization(level: OptimizationLevel) {
        _exportState.update {
            val next = it.copy(optimizationLevel = level, report = null)
            next.copy(estimatedSizeBytes = refreshExportEstimate(next))
        }
    }

    fun cancelExport() {
        exportJobHandle?.cancel()
        exportJobHandle = null
        _exportState.update { it.copy(isExporting = false) }
        viewModelScope.launch { _messages.emit("Export cancelled.") }
    }

    fun runExportAndValidate() {
        val proj = _viewportState.value.project ?: return
        val mesh = _viewportState.value.mesh ?: return
        val es = _exportState.value
        exportJobHandle?.cancel()
        exportJobHandle = viewModelScope.launch {
            _exportState.update { it.copy(isExporting = true, report = null) }
            try {
                val report = withContext(Dispatchers.IO) {
                    val exportMesh = if (es.optimizationLevel != OptimizationLevel.ORIGINAL) {
                        AdvancedMeshOptimizer.optimize(mesh, es.optimizationLevel).first
                    } else {
                        mesh
                    }
                    MeshExporter.exportAndValidate(
                        mesh = exportMesh,
                        format = es.selectedFormat,
                        outputDir = repository.exportsDir,
                        baseName = es.fileName,
                        includeTextures = es.includeTextures,
                    )
                }
                if (report.isValid) {
                    repository.upsertProject(
                        proj.copy(
                            lastExportPath = report.filePath,
                            lastExportFormat = report.format.name,
                        )
                    )
                    refreshTelemetryAndStorage()
                    _messages.emit("Validated ${report.format.extension.uppercase()} export (${DeviceCapabilityManager.formatBytes(report.fileSizeBytes)}).")
                } else {
                    _messages.emit("Export validation flagged ${report.issues.size} issue(s).")
                }
                _exportState.update { it.copy(isExporting = false, report = report) }
            } catch (_: CancellationException) {
                _exportState.update { it.copy(isExporting = false) }
            } catch (oom: OutOfMemoryError) {
                _exportState.update { it.copy(isExporting = false) }
                _messages.emit("Export ran out of memory — choose Balanced or Aggressive optimization.")
            } catch (t: Throwable) {
                _exportState.update { it.copy(isExporting = false) }
                _messages.emit("Export failed: ${t.message ?: "unexpected error"}")
            } finally {
                exportJobHandle = null
            }
        }
    }

    // ---- Models & Settings ----

    fun importLocalModelFile(modelId: String, uri: Uri) {
        viewModelScope.launch {
            val updated = repository.importLocalModelWeights(modelId, uri)
            if (updated != null) {
                val report = withContext(Dispatchers.IO) {
                    LocalAiRuntime.inspectWeightFile(updated.localFilePath, updated.runtime, _deviceCaps.value)
                }
                refreshTelemetryAndStorage()
                _messages.emit("${updated.name}: ${report.status.label} (${report.formatDetected})")
            } else {
                _messages.emit("Could not read selected model weight file.")
            }
        }
    }

    fun removeLocalModelFile(modelId: String) {
        viewModelScope.launch {
            repository.removeModelWeights(modelId)
            refreshTelemetryAndStorage()
            _messages.emit("Removed local model weights.")
        }
    }

    fun verifyInstalledModels() {
        viewModelScope.launch {
            val installed = models.value.filter { !it.isBuiltIn && it.isInstalled }
            if (installed.isEmpty()) {
                _messages.emit("Built-in pure-Kotlin engines verified (0 external weight files installed).")
                return@launch
            }
            var validHeaders = 0
            withContext(Dispatchers.IO) {
                for (m in installed) {
                    val rep = LocalAiRuntime.inspectWeightFile(m.localFilePath, m.runtime, _deviceCaps.value)
                    if (rep.status == com.example.aiengine.ModelCompatibilityStatus.BUILT_IN_READY ||
                        rep.status == com.example.aiengine.ModelCompatibilityStatus.WEIGHTS_VALID_RUNTIME_NOT_BUNDLED
                    ) {
                        validHeaders++
                    }
                }
            }
            _messages.emit("Verified ${installed.size} external file(s): $validHeaders valid header(s).")
        }
    }

    fun setQualityProfile(profile: QualityProfile) {
        viewModelScope.launch {
            prefs.setQualityProfile(profile)
            _singleState.update { it.copy(settings = it.settings.copy(profile = profile)) }
            _multiState.update { it.copy(settings = it.settings.copy(profile = profile)) }
        }
    }

    fun setPreferGpu(enabled: Boolean) {
        viewModelScope.launch { prefs.setPreferGpu(enabled) }
    }

    fun setThermalGuard(enabled: Boolean) {
        viewModelScope.launch { prefs.setThermalGuard(enabled) }
    }

    fun setDefaultExportFormat(format: ExportFormat) {
        viewModelScope.launch { prefs.setDefaultExportFormat(format) }
    }

    fun setIncludeTextureDefault(enabled: Boolean) {
        viewModelScope.launch { prefs.setIncludeTexture(enabled) }
    }

    fun clearTempCache() {
        viewModelScope.launch {
            repository.clearTempCache()
            refreshTelemetryAndStorage()
            _messages.emit("Cleared temporary capture cache.")
        }
    }

    fun clearExports() {
        viewModelScope.launch {
            repository.clearExports()
            refreshTelemetryAndStorage()
            _messages.emit("Cleared exported 3D files folder.")
        }
    }

    private fun resolveSafeMaxDimension(profile: QualityProfile): Int {
        val caps = capabilityManager.inspect()
        _deviceCaps.value = caps
        return if (userSettings.value.thermalGuardEnabled) {
            caps.recommendedMaxImageDimension(profile)
        } else {
            if (caps.isLowMemoryWarning) minOf(profile.maxImageDimension, 640) else profile.maxImageDimension
        }
    }

    private fun applyThermalGuard(requested: QualityProfile): QualityProfile {
        val caps = capabilityManager.inspect()
        _deviceCaps.value = caps
        return if (userSettings.value.thermalGuardEnabled && caps.shouldThrottleWorkload) {
            QualityProfile.ECO
        } else {
            requested
        }
    }
}
