package com.example.mesh

import android.graphics.Color
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.MeshStats
import com.example.core.geometry.SurfaceOrigin
import kotlin.math.max
import kotlin.math.min

data class MeshCleanupReport(
    val before: MeshStats,
    val after: MeshStats,
    val duplicatesWelded: Int,
    val degenerateRemoved: Int,
    val invalidRemoved: Int,
    val holesDetected: Int,
    val holesFilled: Int,
    val nonManifoldEdgesBefore: Int,
    val nonManifoldEdgesAfter: Int,
) {
    val summaryLine: String
        get() = "Verts ${before.vertexCount}→${after.vertexCount} · Tris ${before.triangleCount}→${after.triangleCount} · Welded $duplicatesWelded · Holes filled $holesFilled/$holesDetected"
}

/**
 * STEP 15 — Professional Mesh Cleanup & Optimization System.
 * Implements spatial-hash duplicate vertex welding, degenerate/invalid removal,
 * directed half-edge boundary-loop hole detection, fan hole filling, non-manifold inspection,
 * Taubin smoothing, decimation, and full before/after MeshCleanupReport statistics.
 */
object MeshOptimizer {

    fun runFullCleanupAndOptimize(
        mesh: MeshData,
        weldEpsilon: Float = 1e-4f,
        fillSmallHoles: Boolean = true,
        maxHoleLoopSize: Int = 24,
        smoothIterations: Int = 0,
        decimateRatio: Float? = null,
    ): Pair<MeshData, MeshCleanupReport> {
        val before = MeshProcessor.computeStats(mesh)
        val nonManifoldBefore = countNonManifoldEdges(mesh)

        // 1. Weld duplicate vertices using quantized spatial hash
        val (welded, weldCount) = weldDuplicateVertices(mesh, weldEpsilon)

        // 2. Remove invalid/out-of-bounds and degenerate faces
        val invalidRemoved = countInvalidTriangles(welded)
        val degenerateRemoved = countDegenerateTriangles(welded)
        var cleaned = MeshProcessor.cleanupMesh(welded)

        // 3. Detect boundary loops (holes) and cap small/medium loops
        val loops = detectBoundaryLoops(cleaned)
        var holesFilled = 0
        if (fillSmallHoles && loops.isNotEmpty()) {
            val (filled, count) = fillHoles(cleaned, loops, maxHoleLoopSize)
            cleaned = filled
            holesFilled = count
        }

        // 4. Optional Taubin volume-preserving smoothing & simplification
        if (smoothIterations > 0 && cleaned.triangleCount > 0) {
            cleaned = MeshProcessor.taubinSmooth(cleaned, iterations = smoothIterations)
        }
        if (decimateRatio != null && cleaned.triangleCount > 24) {
            cleaned = MeshProcessor.decimate(cleaned, decimateRatio)
        }

        cleaned = MeshProcessor.recomputeNormals(cleaned)
        val after = MeshProcessor.computeStats(cleaned)
        val nonManifoldAfter = countNonManifoldEdges(cleaned)

        val report = MeshCleanupReport(
            before = before,
            after = after,
            duplicatesWelded = weldCount,
            degenerateRemoved = degenerateRemoved,
            invalidRemoved = invalidRemoved,
            holesDetected = loops.size,
            holesFilled = holesFilled,
            nonManifoldEdgesBefore = nonManifoldBefore,
            nonManifoldEdgesAfter = nonManifoldAfter,
        )
        return cleaned to report
    }

    fun weldDuplicateVertices(mesh: MeshData, epsilon: Float = 1e-4f): Pair<MeshData, Int> {
        val vCount = mesh.vertexCount
        if (vCount <= 1) return mesh to 0
        val eps = epsilon.coerceAtLeast(1e-6f)
        val inv = 1f / eps

        val bucketToNew = HashMap<Long, Int>(vCount)
        val oldToNew = IntArray(vCount)
        val newPos = ArrayList<Float>(vCount * 3)
        val newNorm = ArrayList<Float>(vCount * 3)
        val newUvs = ArrayList<Float>(vCount * 2)
        val newCols = ArrayList<Int>(vCount)
        var welded = 0

        for (i in 0 until vCount) {
            val o = i * 3
            val x = mesh.positions[o]; val y = mesh.positions[o + 1]; val z = mesh.positions[o + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) {
                oldToNew[i] = -1; continue
            }
            val qx = Math.round(x * inv).toLong() and 0x1FFFFFL
            val qy = Math.round(y * inv).toLong() and 0x1FFFFFL
            val qz = Math.round(z * inv).toLong() and 0x1FFFFFL
            val key = (qx shl 42) or (qy shl 21) or qz

            val mapped = bucketToNew[key]
            if (mapped != null) {
                oldToNew[i] = mapped
                welded++
            } else {
                val nid = newCols.size
                bucketToNew[key] = nid
                oldToNew[i] = nid
                newPos.add(x); newPos.add(y); newPos.add(z)
                newNorm.add(mesh.normals.getOrElse(o) { 0f })
                newNorm.add(mesh.normals.getOrElse(o + 1) { 1f })
                newNorm.add(mesh.normals.getOrElse(o + 2) { 0f })
                newUvs.add(mesh.uvs.getOrElse(i * 2) { 0f })
                newUvs.add(mesh.uvs.getOrElse(i * 2 + 1) { 0f })
                newCols.add(mesh.vertexColors.getOrElse(i) { Color.LTGRAY })
            }
        }

        val outIdx = ArrayList<Int>(mesh.indices.size)
        val outOrig = ArrayList<Byte>(mesh.triangleCount)
        for (t in 0 until mesh.triangleCount) {
            val b = t * 3
            val a = mesh.indices[b]; val bv = mesh.indices[b + 1]; val c = mesh.indices[b + 2]
            if (a !in 0 until vCount || bv !in 0 until vCount || c !in 0 until vCount) continue
            val na = oldToNew[a]; val nb = oldToNew[bv]; val nc = oldToNew[c]
            if (na < 0 || nb < 0 || nc < 0) continue
            if (na == nb || nb == nc || nc == na) continue
            outIdx.add(na); outIdx.add(nb); outIdx.add(nc)
            outOrig.add(if (t < mesh.faceOrigins.size) mesh.faceOrigins[t] else SurfaceOrigin.PHOTOGRAPHED.code)
        }

        val result = mesh.copy(
            positions = newPos.toFloatArray(),
            normals = newNorm.toFloatArray(),
            uvs = newUvs.toFloatArray(),
            vertexColors = newCols.toIntArray(),
            indices = outIdx.toIntArray(),
            faceOrigins = outOrig.toByteArray(),
        )
        return result to welded
    }

    /**
     * Traces directed boundary edges (edges referenced by only 1 triangle) into closed hole loops.
     */
    fun detectBoundaryLoops(mesh: MeshData): List<List<Int>> {
        val edgeCount = HashMap<Long, Int>(mesh.triangleCount * 2)
        val directed = HashMap<Long, Pair<Int, Int>>(mesh.triangleCount * 2)

        fun undirKey(a: Int, b: Int): Long {
            val lo = min(a, b).toLong()
            val hi = max(a, b).toLong()
            return (lo shl 32) or (hi and 0xFFFFFFFFL)
        }

        for (t in 0 until mesh.triangleCount) {
            val b = t * 3
            val a = mesh.indices[b]; val bv = mesh.indices[b + 1]; val c = mesh.indices[b + 2]
            val pairs = arrayOf(a to bv, bv to c, c to a)
            for ((u, v) in pairs) {
                val k = undirKey(u, v)
                edgeCount[k] = (edgeCount[k] ?: 0) + 1
                directed[k] = u to v
            }
        }

        val nextAdj = HashMap<Int, MutableList<Int>>()
        for ((k, count) in edgeCount) {
            if (count == 1) {
                val (u, v) = directed[k] ?: continue
                // Opposite orientation traces the hole boundary
                nextAdj.getOrPut(v) { ArrayList(2) }.add(u)
            }
        }

        val visitedEdges = HashSet<Long>()
        val loops = ArrayList<List<Int>>()

        for ((start, targets) in nextAdj) {
            for (next in targets) {
                val firstKey = (start.toLong() shl 32) or (next.toLong() and 0xFFFFFFFFL)
                if (firstKey in visitedEdges) continue
                val loop = ArrayList<Int>()
                var cur = start
                var nxt = next
                var safety = 0
                while (safety++ < 512) {
                    val ek = (cur.toLong() shl 32) or (nxt.toLong() and 0xFFFFFFFFL)
                    if (!visitedEdges.add(ek)) break
                    loop.add(cur)
                    if (nxt == start) break
                    val outs = nextAdj[nxt] ?: break
                    val candidate = outs.firstOrNull { cand ->
                        ((nxt.toLong() shl 32) or (cand.toLong() and 0xFFFFFFFFL)) !in visitedEdges
                    } ?: break
                    cur = nxt
                    nxt = candidate
                }
                if (loop.size >= 3 && nxt == start) {
                    loops.add(loop)
                }
            }
        }
        return loops
    }

    /**
     * Fills closed boundary loops up to [maxLoopSize] vertices by adding a centroid vertex
     * and emitting outward-oriented fan triangles tagged as INFERRED_BACK.
     */
    fun fillHoles(
        mesh: MeshData,
        loops: List<List<Int>>,
        maxLoopSize: Int = 24,
    ): Pair<MeshData, Int> {
        val pos = mesh.positions.toMutableList()
        val norm = mesh.normals.toMutableList()
        val uvs = mesh.uvs.toMutableList()
        val cols = mesh.vertexColors.toMutableList()
        val idx = mesh.indices.toMutableList()
        val orig = mesh.faceOrigins.toMutableList()
        var filled = 0

        for (loop in loops) {
            if (loop.size !in 3..maxLoopSize) continue
            var cx = 0f; var cy = 0f; var cz = 0f
            var cu = 0f; var cv = 0f
            var cr = 0; var cg = 0; var cb = 0
            for (vi in loop) {
                cx += pos[vi * 3]; cy += pos[vi * 3 + 1]; cz += pos[vi * 3 + 2]
                cu += uvs.getOrElse(vi * 2) { 0f }; cv += uvs.getOrElse(vi * 2 + 1) { 0f }
                val c = cols.getOrElse(vi) { Color.GRAY }
                cr += Color.red(c); cg += Color.green(c); cb += Color.blue(c)
            }
            val inv = 1f / loop.size
            val centerId = cols.size
            pos.add(cx * inv); pos.add(cy * inv); pos.add(cz * inv)
            norm.add(0f); norm.add(1f); norm.add(0f)
            uvs.add(cu * inv); uvs.add(cv * inv)
            cols.add(Color.rgb(cr / loop.size, cg / loop.size, cb / loop.size))

            for (i in loop.indices) {
                val u = loop[i]
                val v = loop[(i + 1) % loop.size]
                idx.add(u); idx.add(v); idx.add(centerId)
                orig.add(SurfaceOrigin.INFERRED_BACK.code)
            }
            filled++
        }

        if (filled == 0) return mesh to 0
        val out = mesh.copy(
            positions = pos.toFloatArray(),
            normals = norm.toFloatArray(),
            uvs = uvs.toFloatArray(),
            vertexColors = cols.toIntArray(),
            indices = idx.toIntArray(),
            faceOrigins = orig.toByteArray(),
        )
        return MeshProcessor.recomputeNormals(out) to filled
    }

    fun countNonManifoldEdges(mesh: MeshData): Int {
        val edgeCount = HashMap<Long, Int>(mesh.triangleCount * 2)
        for (t in 0 until mesh.triangleCount) {
            val b = t * 3
            val a = mesh.indices[b]; val bv = mesh.indices[b + 1]; val c = mesh.indices[b + 2]
            val pairs = arrayOf(a to bv, bv to c, c to a)
            for ((u, v) in pairs) {
                val lo = min(u, v).toLong()
                val hi = max(u, v).toLong()
                val k = (lo shl 32) or (hi and 0xFFFFFFFFL)
                edgeCount[k] = (edgeCount[k] ?: 0) + 1
            }
        }
        return edgeCount.values.count { it > 2 }
    }

    private fun countInvalidTriangles(mesh: MeshData): Int {
        val vc = mesh.vertexCount
        var bad = 0
        for (t in 0 until mesh.triangleCount) {
            val b = t * 3
            val a = mesh.indices[b]; val bv = mesh.indices[b + 1]; val c = mesh.indices[b + 2]
            if (a !in 0 until vc || bv !in 0 until vc || c !in 0 until vc) bad++
        }
        return bad
    }

    private fun countDegenerateTriangles(mesh: MeshData): Int {
        val stats = MeshProcessor.computeStats(mesh)
        return stats.degenerateTriangles
    }
}
