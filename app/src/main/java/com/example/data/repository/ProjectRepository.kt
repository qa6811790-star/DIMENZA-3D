package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.core.device.DeviceCapabilityManager
import com.example.core.geometry.CameraPose
import com.example.core.geometry.MeshData
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.Vec3
import com.example.data.local.LocalModelEntity
import com.example.data.local.PolyforgeDao
import com.example.data.local.ReconstructionJobEntity
import com.example.data.local.ScanProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

data class StorageSummary(
    val projectsBytes: Long,
    val exportsBytes: Long,
    val modelsBytes: Long,
    val cacheBytes: Long,
) {
    val totalBytes: Long get() = projectsBytes + exportsBytes + modelsBytes + cacheBytes
}

/**
 * Local-only repository managing Room metadata, compact binary .pfmesh geometry caches,
 * local AI model weight files (zero silent uploads or network traffic), and storage telemetry.
 */
class ProjectRepository(
    private val context: Context,
    private val dao: PolyforgeDao,
    private val capabilityManager: DeviceCapabilityManager,
) {
    val projectsDir: File = File(context.filesDir, "projects").apply { mkdirs() }
    val exportsDir: File = File(context.filesDir, "exports").apply { mkdirs() }
    val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    val projectsFlow: Flow<List<ScanProjectEntity>> = dao.observeProjects()
    val jobsFlow: Flow<List<ReconstructionJobEntity>> = dao.observeJobs()
    val modelsFlow: Flow<List<LocalModelEntity>> = dao.observeModels()

    suspend fun seedModelCatalogIfNeeded() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val catalog = listOf(
            LocalModelEntity(
                id = "builtin_geo_depth_v1",
                name = "Dimenza Geometric Depth",
                task = "Depth Estimation",
                runtime = "Built-in",
                version = "2.0.0",
                expectedSizeMb = 0f,
                isBuiltIn = true,
                isInstalled = true,
                localFilePath = null,
                sha256Checksum = "builtin-verified",
                hardwareNote = "CPU / NEON · Works offline immediately",
                description = "Chamfer silhouette distance-transform dome fused with shape-from-shading luminance relief and bilateral smoothing.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "builtin_object_detect_v1",
                name = "Dimenza Saliency Detector",
                task = "Object Detection",
                runtime = "Built-in",
                version = "1.0.0",
                expectedSizeMb = 0f,
                isBuiltIn = true,
                isInstalled = true,
                localFilePath = null,
                sha256Checksum = "builtin-verified",
                hardwareNote = "CPU Multi-Thread · Zero external deps",
                description = "Connected-component foreground bounding-box detector with center saliency scoring and multi-object selection.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "builtin_border_seg_v1",
                name = "Border-Saliency Segmenter",
                task = "Segmentation",
                runtime = "Built-in",
                version = "1.0.0",
                expectedSizeMb = 0f,
                isBuiltIn = true,
                isInstalled = true,
                localFilePath = null,
                sha256Checksum = "builtin-verified",
                hardwareNote = "CPU / Low-RAM safe",
                description = "Adaptive border color prototype estimation with spatial center saliency, morphological cleanup, and manual brush refinement.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "builtin_single_recon_v1",
                name = "Single-Photo Loft Engine",
                task = "Single Photo Reconstruction",
                runtime = "Built-in",
                version = "2.0.0",
                expectedSizeMb = 0f,
                isBuiltIn = true,
                isInstalled = true,
                localFilePath = null,
                sha256Checksum = "builtin-verified",
                hardwareNote = "CPU / Low-RAM safe · Pure Kotlin",
                description = "Front depth-surface lofting with clearly tagged inferred side/back geometry, Taubin smoothing, and UV texturing.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "builtin_visual_hull_v1",
                name = "Visual-Hull + MVS Photogrammetry",
                task = "Multi-Photo Reconstruction",
                runtime = "Built-in",
                version = "3.0.0",
                expectedSizeMb = 0f,
                isBuiltIn = true,
                isInstalled = true,
                localFilePath = null,
                sha256Checksum = "builtin-verified",
                hardwareNote = "CPU Multi-Thread · Zero external deps",
                description = "Harris/BRIEF matching, Hartley 8-point F/E pose estimation, bundle adjustment, MVS NCC fusion, and connected visual-hull meshing.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "opt_midas_v21_small_onnx",
                name = "MiDaS v2.1 Small",
                task = "Depth Estimation",
                runtime = "ONNX Runtime",
                version = "2.1.0",
                expectedSizeMb = 66.4f,
                isBuiltIn = false,
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                hardwareNote = "Weight slot only — ONNX runtime binary not bundled",
                description = "Monocular relative depth neural model weight slot. Import a local .onnx file to store and verify SHA-256 offline.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "opt_depth_anything_v2_fp16",
                name = "Depth Anything V2 Small",
                task = "Depth Estimation",
                runtime = "TensorFlow Lite",
                version = "2.0.1-fp16",
                expectedSizeMb = 95.2f,
                isBuiltIn = false,
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                hardwareNote = "Weight slot only — TFLite runtime binary not bundled",
                description = "High-detail relative depth weight slot for complex organic subjects. Sideload a local .tflite file to inspect header offline.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "opt_yolox_tiny_det_onnx",
                name = "YOLOX-Tiny Object Detector",
                task = "Object Detection",
                runtime = "ONNX Runtime",
                version = "0.1.1",
                expectedSizeMb = 19.6f,
                isBuiltIn = false,
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                hardwareNote = "Weight slot only — ONNX runtime binary not bundled",
                description = "Optional neural object detector weight slot. Built-in Saliency Detector runs automatically when unavailable.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "opt_isnet_seg_onnx",
                name = "IS-Net Subject Mask",
                task = "Segmentation",
                runtime = "ONNX Runtime",
                version = "1.2.0",
                expectedSizeMb = 44.8f,
                isBuiltIn = false,
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                hardwareNote = "Weight slot only — ONNX runtime binary not bundled",
                description = "Fine-edge foreground cutout model weight slot. Built-in Border-Saliency Segmenter runs automatically.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "opt_triposr_single_onnx",
                name = "Single-View Mesh Prior",
                task = "Single Photo Reconstruction",
                runtime = "ONNX Runtime",
                version = "1.0.0-slot",
                expectedSizeMb = 280.0f,
                isBuiltIn = false,
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                hardwareNote = "Weight slot only — High RAM & runtime required",
                description = "Optional neural single-view 3D prior slot for high-memory devices. Dimenza uses the built-in geometric loft engine by default.",
                updatedAt = now,
            ),
            LocalModelEntity(
                id = "opt_loftr_mvs_onnx",
                name = "Dense Feature Matcher Slot",
                task = "Multi-Photo Reconstruction",
                runtime = "ONNX Runtime",
                version = "1.0.0-slot",
                expectedSizeMb = 112.0f,
                isBuiltIn = false,
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                hardwareNote = "Weight slot only — ONNX runtime binary not bundled",
                description = "Optional neural matcher weight slot. Dimenza runs pure-Kotlin Harris/BRIEF + NCC MVS fusion automatically.",
                updatedAt = now,
            ),
        )
        dao.insertModelsIgnore(catalog)
    }

    suspend fun saveMeshFile(projectId: String, mesh: MeshData): File = withContext(Dispatchers.IO) {
        val outFile = File(projectsDir, "$projectId.pfmesh")
        DataOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { out ->
            out.writeInt(MAGIC_PFMESH)
            out.writeInt(1) // version
            out.writeUTF(mesh.engineLabel)
            out.writeUTF(mesh.texturePngPath ?: "")
            out.writeInt(mesh.warnings.size)
            mesh.warnings.forEach { out.writeUTF(it) }

            out.writeInt(mesh.positions.size)
            mesh.positions.forEach { out.writeFloat(it) }
            out.writeInt(mesh.normals.size)
            mesh.normals.forEach { out.writeFloat(it) }
            out.writeInt(mesh.uvs.size)
            mesh.uvs.forEach { out.writeFloat(it) }
            out.writeInt(mesh.vertexColors.size)
            mesh.vertexColors.forEach { out.writeInt(it) }
            out.writeInt(mesh.indices.size)
            mesh.indices.forEach { out.writeInt(it) }
            out.writeInt(mesh.faceOrigins.size)
            out.write(mesh.faceOrigins)

            out.writeInt(mesh.pointCloud.size)
            mesh.pointCloud.forEach { p ->
                out.writeFloat(p.position.x)
                out.writeFloat(p.position.y)
                out.writeFloat(p.position.z)
                out.writeInt(p.colorArgb)
                out.writeBoolean(p.isSparse)
            }

            out.writeInt(mesh.cameraPoses.size)
            mesh.cameraPoses.forEach { c ->
                out.writeInt(c.index)
                out.writeFloat(c.position.x)
                out.writeFloat(c.position.y)
                out.writeFloat(c.position.z)
                out.writeFloat(c.forward.x)
                out.writeFloat(c.forward.y)
                out.writeFloat(c.forward.z)
                out.writeFloat(c.azimuthDeg)
                out.writeFloat(c.elevationDeg)
                out.writeInt(c.matchedInliers)
            }
        }
        outFile
    }

    suspend fun loadMeshFile(path: String): MeshData? = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.exists()) return@withContext null
        try {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC_PFMESH) return@withContext null
                input.readInt() // version
                val engineLabel = input.readUTF()
                val texPath = input.readUTF().ifEmpty { null }
                val warnCount = input.readInt()
                val warnings = List(warnCount) { input.readUTF() }

                val pos = FloatArray(input.readInt()) { input.readFloat() }
                val norm = FloatArray(input.readInt()) { input.readFloat() }
                val uvs = FloatArray(input.readInt()) { input.readFloat() }
                val colors = IntArray(input.readInt()) { input.readInt() }
                val indices = IntArray(input.readInt()) { input.readInt() }
                val origins = ByteArray(input.readInt())
                input.readFully(origins)

                val pcCount = input.readInt()
                val pc = List(pcCount) {
                    PointCloudPoint(
                        position = Vec3(input.readFloat(), input.readFloat(), input.readFloat()),
                        colorArgb = input.readInt(),
                        isSparse = input.readBoolean(),
                    )
                }

                val poseCount = input.readInt()
                val poses = List(poseCount) {
                    CameraPose(
                        index = input.readInt(),
                        position = Vec3(input.readFloat(), input.readFloat(), input.readFloat()),
                        forward = Vec3(input.readFloat(), input.readFloat(), input.readFloat()),
                        azimuthDeg = input.readFloat(),
                        elevationDeg = input.readFloat(),
                        matchedInliers = input.readInt(),
                    )
                }

                MeshData(
                    positions = pos,
                    normals = norm,
                    uvs = uvs,
                    vertexColors = colors,
                    indices = indices,
                    faceOrigins = origins,
                    texturePngPath = texPath?.takeIf { File(it).exists() },
                    pointCloud = pc,
                    cameraPoses = poses,
                    engineLabel = engineLabel,
                    warnings = warnings,
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun upsertProject(project: ScanProjectEntity) = dao.upsertProject(project)

    suspend fun deleteProject(project: ScanProjectEntity) = withContext(Dispatchers.IO) {
        File(project.meshFilePath).delete()
        project.texturePngPath?.let { File(it).delete() }
        project.thumbnailPath?.let { File(it).delete() }
        dao.deleteProjectById(project.id)
    }

    suspend fun upsertJob(job: ReconstructionJobEntity) = dao.upsertJob(job)
    suspend fun deleteJob(id: String) = dao.deleteJobById(id)
    suspend fun clearFinishedJobs() = dao.clearFinishedJobs()

    /**
     * Imports a user-selected local .onnx / .tflite model weight file offline via SAF,
     * computing its real SHA-256 digest and byte size.
     */
    suspend fun importLocalModelWeights(modelId: String, uri: Uri): LocalModelEntity? = withContext(Dispatchers.IO) {
        val model = dao.getModelById(modelId) ?: return@withContext null
        val ext = if (model.runtime.contains("TensorFlow", ignoreCase = true)) "tflite" else "onnx"
        val destFile = File(modelsDir, "${model.id}.$ext")
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    output.write(buf, 0, read)
                    totalBytes += read
                }
            }
        } ?: return@withContext null

        val shaHex = digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        val updated = model.copy(
            isInstalled = totalBytes > 0L,
            localFilePath = destFile.absolutePath,
            expectedSizeMb = (totalBytes / (1024f * 1024f)).coerceAtLeast(0.01f),
            sha256Checksum = shaHex,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertModel(updated)
        updated
    }

    suspend fun removeModelWeights(modelId: String) = withContext(Dispatchers.IO) {
        val model = dao.getModelById(modelId) ?: return@withContext
        if (model.isBuiltIn) return@withContext
        model.localFilePath?.let { File(it).delete() }
        dao.upsertModel(
            model.copy(
                isInstalled = false,
                localFilePath = null,
                sha256Checksum = null,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun computeStorageSummary(): StorageSummary = withContext(Dispatchers.IO) {
        StorageSummary(
            projectsBytes = capabilityManager.computeFolderBytes(projectsDir),
            exportsBytes = capabilityManager.computeFolderBytes(exportsDir),
            modelsBytes = capabilityManager.computeFolderBytes(modelsDir),
            cacheBytes = capabilityManager.computeFolderBytes(context.cacheDir),
        )
    }

    suspend fun clearTempCache() = withContext(Dispatchers.IO) {
        val captures = File(context.cacheDir, "captures")
        if (captures.exists()) captures.deleteRecursively()
    }

    suspend fun clearExports() = withContext(Dispatchers.IO) {
        exportsDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    companion object {
        private const val MAGIC_PFMESH = 0x50463344 // "PF3D"
    }
}
