package com.example.mesh

import android.graphics.Color
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.MeshStats
import com.example.core.geometry.SurfaceOrigin
import com.example.core.geometry.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class OptimizationLevel(
    val label: String,
    val description: String,
    val targetKeepRatio: Float,
    val smoothIterations: Int,
    val preserveEdges: Boolean,
    val fillHoles: Boolean,
) {
    ORIGINAL("Original", "No reduction", 1.0f, 0, true, false),
    LIGHT("Light", "Gentle cleanup, 90% detail", 0.90f, 1, true, true),
    BALANCED("Balanced", "Good quality/size, 70% tris", 0.70f, 1, true, true),
    EDGE_PRESERVE("Edge-Keep", "Locks sharp ridges, 60% tris", 0.60f, 0, true, true),
    AGGRESSIVE("Aggressive", "Fastest mobile export, 42%", 0.42f, 2, false, true),
}

data class OptimizationComparisonReport(
    val level: OptimizationLevel,
    val before: MeshStats,
    val after: MeshStats,
    val duplicatesWelded: Int,
    val holesDetected: Int,
    val holesFilled: Int,
    val normalsFlippedOrFixed: Int,
    val nonManifoldBefore: Int,
    val nonManifoldAfter: Int,
    val boundingBoxDelta: Float,
    val triangleReductionPercent: Float,
    val memorySavingsPercent: Float,
) {
    val summaryLine: String
        get() = "${level.label}: Tris ${before.triangleCount}→${after.triangleCount} (-${triangleReductionPercent.toInt()}%) · Holes $holesFilled/$holesDetected · Est. RAM -${memorySavingsPercent.toInt()}%"
}

/**
 * STEP 22 — Advanced Mesh Optimization Engine.
 *
 * Extends [MeshOptimizer] with curvature-weighted edge-preserving vertex clustering,
 * multi-level optimization presets, normal consistency checking, duplicate welding,
 * hole repair, topology validation, and detailed before/after quality comparison metrics.
 */
object AdvancedMeshOptimizer {

    fun optimize(
        mesh: MeshData,
        level: OptimizationLevel,
    ): Pair<MeshData, OptimizationComparisonReport> {
        val before = MeshProcessor.computeStats(mesh)
        val nonManifoldBefore = MeshOptimizer.countNonManifoldEdges(mesh)

        if (level == OptimizationLevel.ORIGINAL || mesh.triangleCount == 0) {
            return mesh to OptimizationComparisonReport(
                level = level,
                before = before,
                after = before,
                duplicatesWelded = 0,
                holesDetected = 0,
                holesFilled = 0,
                normalsFlippedOrFixed = 0,
                nonManifoldBefore = nonManifoldBefore,
                nonManifoldAfter = nonManifoldBefore,
                boundingBoxDelta = 0f,
                triangleReductionPercent = 0f,
                memorySavingsPercent = 0f,
            )
        }

        // 1. Clean duplicates, invalid indices, and repair small boundary holes
        val (cleaned, cleanupReport) = MeshOptimizer.runFullCleanupAndOptimize(
            mesh = mesh,
            weldEpsilon = 1e-4f,
            fillSmallHoles = level.fillHoles,
            maxHoleLoopSize = 24,
            smoothIterations = 0,
            decimateRatio = null,
        )

        var working = cleaned

        // 2. Simplification (curvature-aware edge-preserving clustering when enabled)
        if (level.targetKeepRatio < 0.99f && working.triangleCount > 24) {
            working = if (level.preserveEdges) {
                simplifyEdgePreserving(working, level.targetKeepRatio)
            } else {
                MeshProcessor.decimate(working, level.targetKeepRatio)
            }
        }

        // 3. Optional volume-preserving Taubin smoothing
        if (level.smoothIterations > 0 && working.triangleCount > 0) {
            working = MeshProcessor.taubinSmooth(working, iterations = level.smoothIterations)
        }

        // 4. Recompute normals & fix inward-flipped face winding relative to mesh centroid
        val (fixedNormalsMesh, fixedCount) = verifyAndFixOutwardNormals(working)
        working = MeshProcessor.recomputeNormals(fixedNormalsMesh)

        val after = MeshProcessor.computeStats(working)
        val nonManifoldAfter = MeshOptimizer.countNonManifoldEdges(working)

        val bboxDelta = (after.boundingBox.size - before.boundingBox.size).length()
        val triReduction = if (before.triangleCount > 0) {
            ((before.triangleCount - after.triangleCount) * 100f / before.triangleCount).coerceAtLeast(0f)
        } else 0f

        val memBefore = estimateMeshMemoryBytes(before)
        val memAfter = estimateMeshMemoryBytes(after)
        val memSavings = if (memBefore > 0L) {
            ((memBefore - memAfter) * 100f / memBefore).coerceAtLeast(0f)
        } else 0f

        val report = OptimizationComparisonReport(
            level = level,
            before = before,
            after = after,
            duplicatesWelded = cleanupReport.duplicatesWelded,
            holesDetected = cleanupReport.holesDetected,
            holesFilled = cleanupReport.holesFilled,
            normalsFlippedOrFixed = fixedCount,
            nonManifoldBefore = nonManifoldBefore,
            nonManifoldAfter = nonManifoldAfter,
            boundingBoxDelta = bboxDelta,
            triangleReductionPercent = triReduction,
            memorySavingsPercent = memSavings,
        )
        return working to report
    }

    /**
     * Curvature-weighted vertex clustering: groups vertices into 3D grid cells and
     * biases each representative vertex toward the highest local surface curvature
     * (measured from adjacent normal divergence), preserving sharp silhouette ridges.
     */
    fun simplifyEdgePreserving(mesh: MeshData, keepRatio: Float): MeshData {
        val vCount = mesh.vertexCount
        if (vCount < 16 || mesh.triangleCount < 16) return mesh

        val bb = MeshProcessor.computeBoundingBox(mesh.positions)
        val extent = bb.maxExtent.coerceAtLeast(1e-3f)
        val ratio = keepRatio.coerceIn(0.20f, 0.95f)
        // Approximate grid subdivisions targeting proportional vertex retention
        val gridRes = (sqrt(vCount * ratio.toDouble()) * 0.68).toInt().coerceIn(8, 64)
        val cellSize = extent / gridRes
        val inv = 1f / cellSize

        val curvature = computeVertexCurvatureWeights(mesh)

        class ClusterAcc {
            var wx = 0.0; var wy = 0.0; var wz = 0.0
            var wu = 0.0; var wv = 0.0
            var wr = 0.0; var wg = 0.0; var wb = 0.0
            var wSum = 0.0
        }

        val clusters = HashMap<Long, ClusterAcc>(vCount)
        val vToKey = LongArray(vCount)

        for (i in 0 until vCount) {
            val o = i * 3
            val x = mesh.positions[o]; val y = mesh.positions[o + 1]; val z = mesh.positions[o + 2]
            val qx = ((x - bb.min.x) * inv).toInt().coerceIn(0, 1023).toLong()
            val qy = ((y - bb.min.y) * inv).toInt().coerceIn(0, 1023).toLong()
            val qz = ((z - bb.min.z) * inv).toInt().coerceIn(0, 1023).toLong()
            val key = (qx shl 20) or (qy shl 10) or qz
            vToKey[i] = key

            // Exponentially bias cluster position toward sharp ridges / high-curvature corners
            val w = (1.0 + curvature[i] * 5.0)
            val acc = clusters.getOrPut(key) { ClusterAcc() }
            acc.wx += x * w; acc.wy += y * w; acc.wz += z * w
            acc.wu += mesh.uvs.getOrElse(i * 2) { 0f } * w
            acc.wv += mesh.uvs.getOrElse(i * 2 + 1) { 0f } * w
            val c = mesh.vertexColors.getOrElse(i) { Color.LTGRAY }
            acc.wr += Color.red(c) * w
            acc.wg += Color.green(c) * w
            acc.wb += Color.blue(c) * w
            acc.wSum += w
        }

        val keyToNewIdx = HashMap<Long, Int>(clusters.size)
        val newPos = FloatArray(clusters.size * 3)
        val newUvs = FloatArray(clusters.size * 2)
        val newCols = IntArray(clusters.size)

        var idx = 0
        for ((key, acc) in clusters) {
            keyToNewIdx[key] = idx
            val iw = 1.0 / acc.wSum.coerceAtLeast(1e-6)
            newPos[idx * 3] = (acc.wx * iw).toFloat()
            newPos[idx * 3 + 1] = (acc.wy * iw).toFloat()
            newPos[idx * 3 + 2] = (acc.wz * iw).toFloat()
            newUvs[idx * 2] = (acc.wu * iw).toFloat()
            newUvs[idx * 2 + 1] = (acc.wv * iw).toFloat()
            newCols[idx] = Color.rgb(
                (acc.wr * iw).toInt().coerceIn(0, 255),
                (acc.wg * iw).toInt().coerceIn(0, 255),
                (acc.wb * iw).toInt().coerceIn(0, 255),
            )
            idx++
        }

        val outIndices = ArrayList<Int>(mesh.indices.size)
        val outOrigins = ArrayList<Byte>(mesh.triangleCount)
        for (t in 0 until mesh.triangleCount) {
            val b = t * 3
            val na = keyToNewIdx[vToKey[mesh.indices[b]]] ?: continue
            val nb = keyToNewIdx[vToKey[mesh.indices[b + 1]]] ?: continue
            val nc = keyToNewIdx[vToKey[mesh.indices[b + 2]]] ?: continue
            if (na == nb || nb == nc || nc == na) continue
            outIndices.add(na); outIndices.add(nb); outIndices.add(nc)
            outOrigins.add(if (t < mesh.faceOrigins.size) mesh.faceOrigins[t] else SurfaceOrigin.PHOTOGRAPHED.code)
        }

        if (outIndices.isEmpty()) return mesh

        val simplified = mesh.copy(
            positions = newPos,
            normals = FloatArray(newPos.size),
            uvs = newUvs,
            vertexColors = newCols,
            indices = outIndices.toIntArray(),
            faceOrigins = outOrigins.toByteArray(),
        )
        return MeshProcessor.recomputeNormals(simplified)
    }

    /**
     * Checks triangle winding against radial vector from mesh centroid; flips triangles
     * only when a majority of faces point inward (closed-shell orientation repair).
     */
    private fun verifyAndFixOutwardNormals(mesh: MeshData): Pair<MeshData, Int> {
        val triCount = mesh.triangleCount
        if (triCount < 4) return mesh to 0
        val center = MeshProcessor.computeBoundingBox(mesh.positions).center
        var inwardCount = 0
        var outwardCount = 0
        val flippedFlags = BooleanArray(triCount)

        for (t in 0 until triCount) {
            val b = t * 3
            val a = mesh.vertexAt(mesh.indices[b])
            val bv = mesh.vertexAt(mesh.indices[b + 1])
            val c = mesh.vertexAt(mesh.indices[b + 2])
            val faceN = (bv - a).cross(c - a)
            val faceCenter = (a + bv + c) * (1f / 3f)
            val radial = faceCenter - center
            val d = faceN.dot(radial)
            if (d < -1e-6f) {
                inwardCount++
                flippedFlags[t] = true
            } else if (d > 1e-6f) {
                outwardCount++
            }
        }

        // Only flip entire shell if unmistakably inverted (prevents breaking open relief scans)
        if (inwardCount > outwardCount * 2 && inwardCount > triCount / 2) {
            val newIdx = mesh.indices.copyOf()
            for (t in 0 until triCount) {
                val b = t * 3
                val tmp = newIdx[b + 1]
                newIdx[b + 1] = newIdx[b + 2]
                newIdx[b + 2] = tmp
            }
            return mesh.copy(indices = newIdx) to triCount
        }
        return mesh to 0
    }

    private fun computeVertexCurvatureWeights(mesh: MeshData): FloatArray {
        val vCount = mesh.vertexCount
        val nx = FloatArray(vCount)
        val ny = FloatArray(vCount)
        val nz = FloatArray(vCount)
        val counts = IntArray(vCount)

        // Accumulate unit face normals to compare variation
        val fNorms = ArrayList<Vec3>(mesh.triangleCount)
        for (t in 0 until mesh.triangleCount) {
            val b = t * 3
            val i0 = mesh.indices[b]; val i1 = mesh.indices[b + 1]; val i2 = mesh.indices[b + 2]
            val p0 = mesh.vertexAt(i0); val p1 = mesh.vertexAt(i1); val p2 = mesh.vertexAt(i2)
            val n = (p1 - p0).cross(p2 - p0).normalized()
            fNorms.add(n)
            nx[i0] += n.x; ny[i0] += n.y; nz[i0] += n.z; counts[i0]++
            nx[i1] += n.x; ny[i1] += n.y; nz[i1] += n.z; counts[i1]++
            nx[i2] += n.x; ny[i2] += n.y; nz[i2] += n.z; counts[i2]++
        }

        // Average magnitude < 1 indicates high angular divergence (sharp edge/corner)
        val weights = FloatArray(vCount)
        for (i in 0 until vCount) {
            val c = counts[i]
            if (c <= 1) continue
            val avgLen = sqrt(nx[i] * nx[i] + ny[i] * ny[i] + nz[i] * nz[i]) / c
            weights[i] = (1f - avgLen).coerceIn(0f, 1f)
        }
        return weights
    }

    private fun estimateMeshMemoryBytes(stats: MeshStats): Long {
        // SoA buffers: pos(12) + norm(12) + uv(8) + color(4) = 36 bytes/vert; idx(12) + origin(1) = 13 bytes/tri
        return stats.vertexCount * 36L + stats.triangleCount * 13L
    }
}
