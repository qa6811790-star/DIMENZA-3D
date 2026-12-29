package com.example.core.geometry

import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun div(s: Float) = if (s != 0f) Vec3(x / s, y / s, z / s) else Vec3(0f, 0f, 0f)

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    fun length(): Float = sqrt(x * x + y * y + z * z)

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) this / len else Vec3(0f, 1f, 0f)
    }

    fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()
}

data class Vec2(val u: Float, val v: Float) {
    fun isFinite(): Boolean = u.isFinite() && v.isFinite()
}

enum class SurfaceOrigin(val code: Byte) {
    PHOTOGRAPHED(0),
    INFERRED_SIDE(1),
    INFERRED_BACK(2);

    companion object {
        fun fromCode(code: Byte): SurfaceOrigin = entries.firstOrNull { it.code == code } ?: PHOTOGRAPHED
    }
}

data class CameraPose(
    val index: Int,
    val position: Vec3,
    val forward: Vec3,
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val matchedInliers: Int,
)

data class PointCloudPoint(
    val position: Vec3,
    val colorArgb: Int,
    val isSparse: Boolean,
)

data class BoundingBox(
    val min: Vec3,
    val max: Vec3,
) {
    val size: Vec3 get() = max - min
    val center: Vec3 get() = (min + max) * 0.5f
    val maxExtent: Float get() = maxOf(size.x, maxOf(size.y, size.z)).coerceAtLeast(1e-4f)
}

data class MeshStats(
    val vertexCount: Int,
    val edgeCount: Int,
    val faceCount: Int,
    val triangleCount: Int,
    val photographedTriangles: Int,
    val inferredTriangles: Int,
    val degenerateTriangles: Int,
    val manifoldRatio: Float,
    val boundingBox: BoundingBox,
) {
    val photographedPercent: Float
        get() = if (triangleCount > 0) (photographedTriangles * 100f / triangleCount) else 0f

    val inferredPercent: Float
        get() = if (triangleCount > 0) (inferredTriangles * 100f / triangleCount) else 0f
}

/**
 * Memory-compact structure-of-arrays triangle mesh used across reconstruction,
 * interactive editing, viewport rendering, binary caching, and GLB/glTF/OBJ export.
 */
data class MeshData(
    val positions: FloatArray,      // 3 floats per vertex (x, y, z)
    val normals: FloatArray,        // 3 floats per vertex (nx, ny, nz)
    val uvs: FloatArray,            // 2 floats per vertex (u, v)
    val vertexColors: IntArray,     // ARGB color per vertex
    val indices: IntArray,          // 3 ints per triangle
    val faceOrigins: ByteArray,     // 1 byte per triangle (SurfaceOrigin.code)
    val texturePngPath: String? = null,
    val pointCloud: List<PointCloudPoint> = emptyList(),
    val cameraPoses: List<CameraPose> = emptyList(),
    val engineLabel: String = "Local Geometric Engine",
    val warnings: List<String> = emptyList(),
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    fun vertexAt(index: Int): Vec3 {
        val o = index * 3
        return Vec3(positions[o], positions[o + 1], positions[o + 2])
    }

    fun normalAt(index: Int): Vec3 {
        val o = index * 3
        return Vec3(normals[o], normals[o + 1], normals[o + 2])
    }

    fun uvAt(index: Int): Vec2 {
        val o = index * 2
        return Vec2(uvs[o], uvs[o + 1])
    }
}

enum class ReconstructionMode(val label: String) {
    SINGLE_PHOTO("Single Photo"),
    MULTI_PHOTO("Multi-Photo"),
}

enum class QualityProfile(
    val label: String,
    val singleGridSize: Int,
    val multiVoxelRes: Int,
    val maxImageDimension: Int,
    val ramHintMb: Int,
) {
    ECO("Eco", 40, 22, 512, 512),
    BALANCED("Balanced", 60, 30, 768, 1024),
    HIGH("High", 84, 38, 1024, 2048),
    ULTRA("Ultra", 104, 44, 1280, 3072),
}

enum class RenderMode(val label: String) {
    SOLID("Solid"),
    WIREFRAME("Wireframe"),
    SOLID_WIRE("Shaded+Wire"),
    CONFIDENCE("Photo vs Est."),
    POINTS("Point Cloud"),
}

enum class ExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val supportsTextures: Boolean,
) {
    GLB("GLB (Binary glTF 2.0)", "glb", "model/gltf-binary", true),
    GLTF("glTF 2.0 + BIN", "gltf", "model/gltf+json", true),
    OBJ("Wavefront OBJ + MTL", "obj", "text/plain", true),
}

data class MeshValidationReport(
    val isValid: Boolean,
    val format: ExportFormat,
    val filePath: String,
    val fileSizeBytes: Long,
    val vertexCount: Int,
    val triangleCount: Int,
    val hasNormals: Boolean,
    val hasUvs: Boolean,
    val hasEmbeddedOrLinkedTexture: Boolean,
    val nonFiniteCount: Int,
    val outOfBoundsIndices: Int,
    val degenerateTriangles: Int,
    val headerVerified: Boolean,
    val issues: List<String>,
)

data class ImageQualityReport(
    val width: Int,
    val height: Int,
    val sharpnessScore: Float, // 0..100
    val brightnessScore: Float, // 0..100
    val contrastScore: Float, // 0..100
    val edgeDensity: Float, // 0..1
    val overallScore: Float, // 0..100
    val warnings: List<String>,
)
