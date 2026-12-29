package com.example.core.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin mesh processing utilities: normals, Laplacian/Taubin smoothing,
 * degenerate face culling, vertex clustering decimation, transforms, and exact topology stats.
 */
object MeshProcessor {

    fun computeBoundingBox(positions: FloatArray): BoundingBox {
        if (positions.isEmpty()) {
            return BoundingBox(Vec3(-0.5f, -0.5f, -0.5f), Vec3(0.5f, 0.5f, 0.5f))
        }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var i = 0
        while (i + 2 < positions.size) {
            val x = positions[i]
            val y = positions[i + 1]
            val z = positions[i + 2]
            if (x.isFinite() && y.isFinite() && z.isFinite()) {
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (z < minZ) minZ = z
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
            }
            i += 3
        }
        if (!minX.isFinite()) {
            return BoundingBox(Vec3(-0.5f, -0.5f, -0.5f), Vec3(0.5f, 0.5f, 0.5f))
        }
        return BoundingBox(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
    }

    fun computeStats(mesh: MeshData): MeshStats {
        val triCount = mesh.triangleCount
        val edgeUseCount = HashMap<Long, Int>(triCount * 2)
        var degenerate = 0
        var photoTris = 0
        var inferredTris = 0

        for (t in 0 until triCount) {
            val base = t * 3
            val a = mesh.indices[base]
            val b = mesh.indices[base + 1]
            val c = mesh.indices[base + 2]
            if (a == b || b == c || c == a) {
                degenerate++
            } else {
                val va = mesh.vertexAt(a)
                val vb = mesh.vertexAt(b)
                val vc = mesh.vertexAt(c)
                val area2 = (vb - va).cross(vc - va).length()
                if (area2 < 1e-7f || !area2.isFinite()) degenerate++

                recordEdge(edgeUseCount, a, b)
                recordEdge(edgeUseCount, b, c)
                recordEdge(edgeUseCount, c, a)
            }
            val origin = if (t < mesh.faceOrigins.size) {
                SurfaceOrigin.fromCode(mesh.faceOrigins[t])
            } else {
                SurfaceOrigin.PHOTOGRAPHED
            }
            if (origin == SurfaceOrigin.PHOTOGRAPHED) photoTris++ else inferredTris++
        }

        val uniqueEdges = edgeUseCount.size
        val manifoldEdges = edgeUseCount.values.count { it == 1 || it == 2 }
        val manifoldRatio = if (uniqueEdges > 0) manifoldEdges.toFloat() / uniqueEdges else 1f

        return MeshStats(
            vertexCount = mesh.vertexCount,
            edgeCount = uniqueEdges,
            faceCount = triCount,
            triangleCount = triCount,
            photographedTriangles = photoTris,
            inferredTriangles = inferredTris,
            degenerateTriangles = degenerate,
            manifoldRatio = manifoldRatio,
            boundingBox = computeBoundingBox(mesh.positions),
        )
    }

    private fun recordEdge(map: HashMap<Long, Int>, i0: Int, i1: Int) {
        val lo = minOf(i0, i1).toLong()
        val hi = maxOf(i0, i1).toLong()
        val key = (lo shl 32) or (hi and 0xFFFFFFFFL)
        map[key] = (map[key] ?: 0) + 1
    }

    fun recomputeNormals(mesh: MeshData): MeshData {
        val vCount = mesh.vertexCount
        val nx = FloatArray(vCount)
        val ny = FloatArray(vCount)
        val nz = FloatArray(vCount)
        val pos = mesh.positions
        val idx = mesh.indices
        val triCount = idx.size / 3

        for (t in 0 until triCount) {
            val base = t * 3
            val a = idx[base]
            val b = idx[base + 1]
            val c = idx[base + 2]
            if (a !in 0 until vCount || b !in 0 until vCount || c !in 0 until vCount) continue
            val ao = a * 3
            val bo = b * 3
            val co = c * 3
            val e1x = pos[bo] - pos[ao]
            val e1y = pos[bo + 1] - pos[ao + 1]
            val e1z = pos[bo + 2] - pos[ao + 2]
            val e2x = pos[co] - pos[ao]
            val e2y = pos[co + 1] - pos[ao + 1]
            val e2z = pos[co + 2] - pos[ao + 2]
            // Area-weighted face normal
            val fnx = e1y * e2z - e1z * e2y
            val fny = e1z * e2x - e1x * e2z
            val fnz = e1x * e2y - e1y * e2x
            if (fnx.isFinite() && fny.isFinite() && fnz.isFinite()) {
                nx[a] += fnx; ny[a] += fny; nz[a] += fnz
                nx[b] += fnx; ny[b] += fny; nz[b] += fnz
                nx[c] += fnx; ny[c] += fny; nz[c] += fnz
            }
        }

        val outNormals = FloatArray(vCount * 3)
        for (v in 0 until vCount) {
            val len = sqrt(nx[v] * nx[v] + ny[v] * ny[v] + nz[v] * nz[v])
            val o = v * 3
            if (len > 1e-6f) {
                outNormals[o] = nx[v] / len
                outNormals[o + 1] = ny[v] / len
                outNormals[o + 2] = nz[v] / len
            } else {
                outNormals[o] = 0f
                outNormals[o + 1] = 1f
                outNormals[o + 2] = 0f
            }
        }
        return mesh.copy(normals = outNormals)
    }

    /**
     * Taubin smoothing (alternating shrink lambda & inflate mu passes)
     * reduces staircase noise while preserving overall object volume.
     */
    fun taubinSmooth(mesh: MeshData, iterations: Int = 2, lambda: Float = 0.45f, mu: Float = -0.47f): MeshData {
        if (iterations <= 0 || mesh.vertexCount == 0 || mesh.triangleCount == 0) return mesh
        val vCount = mesh.vertexCount
        var pos = mesh.positions.copyOf()
        val scratch = FloatArray(pos.size)
        val sumX = FloatArray(vCount)
        val sumY = FloatArray(vCount)
        val sumZ = FloatArray(vCount)
        val counts = IntArray(vCount)
        val idx = mesh.indices
        val triCount = idx.size / 3

        fun step(weight: Float) {
            sumX.fill(0f)
            sumY.fill(0f)
            sumZ.fill(0f)
            counts.fill(0)
            for (t in 0 until triCount) {
                val base = t * 3
                val a = idx[base]
                val b = idx[base + 1]
                val c = idx[base + 2]
                if (a !in 0 until vCount || b !in 0 until vCount || c !in 0 until vCount) continue
                accumulateNeighbor(a, b, pos, sumX, sumY, sumZ, counts)
                accumulateNeighbor(b, a, pos, sumX, sumY, sumZ, counts)
                accumulateNeighbor(b, c, pos, sumX, sumY, sumZ, counts)
                accumulateNeighbor(c, b, pos, sumX, sumY, sumZ, counts)
                accumulateNeighbor(c, a, pos, sumX, sumY, sumZ, counts)
                accumulateNeighbor(a, c, pos, sumX, sumY, sumZ, counts)
            }
            for (v in 0 until vCount) {
                val o = v * 3
                val c = counts[v]
                if (c > 0) {
                    val avgX = sumX[v] / c
                    val avgY = sumY[v] / c
                    val avgZ = sumZ[v] / c
                    scratch[o] = pos[o] + weight * (avgX - pos[o])
                    scratch[o + 1] = pos[o + 1] + weight * (avgY - pos[o + 1])
                    scratch[o + 2] = pos[o + 2] + weight * (avgZ - pos[o + 2])
                } else {
                    scratch[o] = pos[o]
                    scratch[o + 1] = pos[o + 1]
                    scratch[o + 2] = pos[o + 2]
                }
            }
            scratch.copyInto(pos)
        }

        repeat(iterations) {
            step(lambda)
            step(mu)
        }
        return recomputeNormals(mesh.copy(positions = pos))
    }

    private fun accumulateNeighbor(
        dst: Int,
        src: Int,
        pos: FloatArray,
        sumX: FloatArray,
        sumY: FloatArray,
        sumZ: FloatArray,
        counts: IntArray,
    ) {
        val so = src * 3
        sumX[dst] += pos[so]
        sumY[dst] += pos[so + 1]
        sumZ[dst] += pos[so + 2]
        counts[dst]++
    }

    /**
     * Removes degenerate triangles, out-of-bounds references, and compacts unused vertices.
     */
    fun cleanupMesh(mesh: MeshData): MeshData {
        val vCount = mesh.vertexCount
        val validTris = ArrayList<Int>(mesh.indices.size)
        val validOrigins = ArrayList<Byte>(mesh.triangleCount)
        val pos = mesh.positions

        for (t in 0 until mesh.triangleCount) {
            val base = t * 3
            val a = mesh.indices[base]
            val b = mesh.indices[base + 1]
            val c = mesh.indices[base + 2]
            if (a !in 0 until vCount || b !in 0 until vCount || c !in 0 until vCount) continue
            if (a == b || b == c || c == a) continue
            val va = Vec3(pos[a * 3], pos[a * 3 + 1], pos[a * 3 + 2])
            val vb = Vec3(pos[b * 3], pos[b * 3 + 1], pos[b * 3 + 2])
            val vc = Vec3(pos[c * 3], pos[c * 3 + 1], pos[c * 3 + 2])
            if (!va.isFinite() || !vb.isFinite() || !vc.isFinite()) continue
            val area2 = (vb - va).cross(vc - va).length()
            if (area2 < 1e-7f || !area2.isFinite()) continue
            validTris.add(a)
            validTris.add(b)
            validTris.add(c)
            validOrigins.add(if (t < mesh.faceOrigins.size) mesh.faceOrigins[t] else SurfaceOrigin.PHOTOGRAPHED.code)
        }

        val remap = IntArray(vCount) { -1 }
        var newVCount = 0
        for (idx in validTris) {
            if (remap[idx] == -1) {
                remap[idx] = newVCount++
            }
        }

        val newPos = FloatArray(newVCount * 3)
        val newNorm = FloatArray(newVCount * 3)
        val newUvs = FloatArray(newVCount * 2)
        val newColors = IntArray(newVCount)

        for (oldIdx in 0 until vCount) {
            val nIdx = remap[oldIdx]
            if (nIdx == -1) continue
            newPos[nIdx * 3] = mesh.positions[oldIdx * 3]
            newPos[nIdx * 3 + 1] = mesh.positions[oldIdx * 3 + 1]
            newPos[nIdx * 3 + 2] = mesh.positions[oldIdx * 3 + 2]
            if (oldIdx * 3 + 2 < mesh.normals.size) {
                newNorm[nIdx * 3] = mesh.normals[oldIdx * 3]
                newNorm[nIdx * 3 + 1] = mesh.normals[oldIdx * 3 + 1]
                newNorm[nIdx * 3 + 2] = mesh.normals[oldIdx * 3 + 2]
            }
            if (oldIdx * 2 + 1 < mesh.uvs.size) {
                newUvs[nIdx * 2] = mesh.uvs[oldIdx * 2]
                newUvs[nIdx * 2 + 1] = mesh.uvs[oldIdx * 2 + 1]
            }
            if (oldIdx < mesh.vertexColors.size) {
                newColors[nIdx] = mesh.vertexColors[oldIdx]
            }
        }

        val newIndices = IntArray(validTris.size) { remap[validTris[it]] }
        val newOrigins = ByteArray(validOrigins.size) { validOrigins[it] }
        return recomputeNormals(
            mesh.copy(
                positions = newPos,
                normals = newNorm,
                uvs = newUvs,
                vertexColors = newColors,
                indices = newIndices,
                faceOrigins = newOrigins,
            )
        )
    }

    /**
     * Vertex clustering decimation for optimizing mobile mesh triangle budget.
     */
    fun decimate(mesh: MeshData, ratio: Float): MeshData {
        val clampedRatio = ratio.coerceIn(0.15f, 0.98f)
        if (mesh.triangleCount < 16) return mesh
        val bb = computeBoundingBox(mesh.positions)
        val extent = bb.maxExtent
        val gridDim = (sqrt(mesh.vertexCount.toFloat() * clampedRatio) * 1.15f).toInt().coerceIn(8, 128)
        val cellSize = (extent / gridDim).coerceAtLeast(1e-4f)

        val cellToCluster = HashMap<Long, Int>()
        val sumX = ArrayList<Float>()
        val sumY = ArrayList<Float>()
        val sumZ = ArrayList<Float>()
        val sumU = ArrayList<Float>()
        val sumV = ArrayList<Float>()
        val sumR = ArrayList<Long>()
        val sumG = ArrayList<Long>()
        val sumB = ArrayList<Long>()
        val counts = ArrayList<Int>()
        val oldToNew = IntArray(mesh.vertexCount)

        for (v in 0 until mesh.vertexCount) {
            val x = mesh.positions[v * 3]
            val y = mesh.positions[v * 3 + 1]
            val z = mesh.positions[v * 3 + 2]
            val cx = ((x - bb.min.x) / cellSize).toInt().coerceIn(0, 2047)
            val cy = ((y - bb.min.y) / cellSize).toInt().coerceIn(0, 2047)
            val cz = ((z - bb.min.z) / cellSize).toInt().coerceIn(0, 2047)
            val key = (cx.toLong() shl 22) or (cy.toLong() shl 11) or cz.toLong()
            val cIdx = cellToCluster.getOrPut(key) {
                val id = sumX.size
                sumX.add(0f); sumY.add(0f); sumZ.add(0f)
                sumU.add(0f); sumV.add(0f)
                sumR.add(0L); sumG.add(0L); sumB.add(0L)
                counts.add(0)
                id
            }
            oldToNew[v] = cIdx
            sumX[cIdx] += x; sumY[cIdx] += y; sumZ[cIdx] += z
            if (v * 2 + 1 < mesh.uvs.size) {
                sumU[cIdx] += mesh.uvs[v * 2]
                sumV[cIdx] += mesh.uvs[v * 2 + 1]
            }
            val argb = if (v < mesh.vertexColors.size) mesh.vertexColors[v] else 0xFFCBD5E1.toInt()
            sumR[cIdx] += ((argb shr 16) and 0xFF).toLong()
            sumG[cIdx] += ((argb shr 8) and 0xFF).toLong()
            sumB[cIdx] += (argb and 0xFF).toLong()
            counts[cIdx]++
        }

        val newV = sumX.size
        val newPos = FloatArray(newV * 3)
        val newUvs = FloatArray(newV * 2)
        val newColors = IntArray(newV)
        for (i in 0 until newV) {
            val c = counts[i].coerceAtLeast(1)
            newPos[i * 3] = sumX[i] / c
            newPos[i * 3 + 1] = sumY[i] / c
            newPos[i * 3 + 2] = sumZ[i] / c
            newUvs[i * 2] = sumU[i] / c
            newUvs[i * 2 + 1] = sumV[i] / c
            val r = (sumR[i] / c).toInt().coerceIn(0, 255)
            val g = (sumG[i] / c).toInt().coerceIn(0, 255)
            val b = (sumB[i] / c).toInt().coerceIn(0, 255)
            newColors[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val newIdxList = ArrayList<Int>(mesh.indices.size)
        val newOriginList = ArrayList<Byte>(mesh.triangleCount)
        for (t in 0 until mesh.triangleCount) {
            val base = t * 3
            val na = oldToNew[mesh.indices[base]]
            val nb = oldToNew[mesh.indices[base + 1]]
            val nc = oldToNew[mesh.indices[base + 2]]
            if (na == nb || nb == nc || nc == na) continue
            newIdxList.add(na); newIdxList.add(nb); newIdxList.add(nc)
            newOriginList.add(if (t < mesh.faceOrigins.size) mesh.faceOrigins[t] else SurfaceOrigin.PHOTOGRAPHED.code)
        }

        return cleanupMesh(
            mesh.copy(
                positions = newPos,
                normals = FloatArray(newV * 3),
                uvs = newUvs,
                vertexColors = newColors,
                indices = newIdxList.toIntArray(),
                faceOrigins = newOriginList.toByteArray(),
            )
        )
    }

    fun normalizeAndCenter(mesh: MeshData, targetSize: Float = 2.0f): MeshData {
        if (mesh.vertexCount == 0) return mesh
        val bb = computeBoundingBox(mesh.positions)
        val center = bb.center
        val scale = targetSize / bb.maxExtent
        val outPos = FloatArray(mesh.positions.size)
        var i = 0
        while (i + 2 < outPos.size) {
            outPos[i] = (mesh.positions[i] - center.x) * scale
            outPos[i + 1] = (mesh.positions[i + 1] - center.y) * scale
            outPos[i + 2] = (mesh.positions[i + 2] - center.z) * scale
            i += 3
        }
        return mesh.copy(positions = outPos)
    }

    fun transform(mesh: MeshData, scale: Float, rotXDeg: Float, rotYDeg: Float, rotZDeg: Float): MeshData {
        val rx = rotXDeg * (PI / 180.0).toFloat()
        val ry = rotYDeg * (PI / 180.0).toFloat()
        val rz = rotZDeg * (PI / 180.0).toFloat()
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)
        val pos = mesh.positions
        val outPos = FloatArray(pos.size)
        var i = 0
        while (i + 2 < pos.size) {
            var x = pos[i] * scale
            var y = pos[i + 1] * scale
            var z = pos[i + 2] * scale
            // Rotate X
            val y1 = y * cx - z * sx
            val z1 = y * sx + z * cx
            y = y1; z = z1
            // Rotate Y
            val x2 = x * cy + z * sy
            val z2 = -x * sy + z * cy
            x = x2; z = z2
            // Rotate Z
            val x3 = x * cz - y * sz
            val y3 = x * sz + y * cz
            outPos[i] = x3
            outPos[i + 1] = y3
            outPos[i + 2] = z
            i += 3
        }
        return recomputeNormals(mesh.copy(positions = outPos))
    }

    /**
     * Checks whether all vertex positions, normals, UVs, and indices are valid and finite.
     */
    fun validateIntegrity(mesh: MeshData): Triple<Int, Int, Int> {
        var nonFinite = 0
        for (v in mesh.positions) if (!v.isFinite()) nonFinite++
        for (v in mesh.normals) if (!v.isFinite()) nonFinite++
        for (v in mesh.uvs) if (!v.isFinite()) nonFinite++

        val vCount = mesh.vertexCount
        var oob = 0
        var degenerate = 0
        for (t in 0 until mesh.triangleCount) {
            val base = t * 3
            val a = mesh.indices[base]
            val b = mesh.indices[base + 1]
            val c = mesh.indices[base + 2]
            if (a !in 0 until vCount || b !in 0 until vCount || c !in 0 until vCount) {
                oob++
                continue
            }
            if (a == b || b == c || c == a) {
                degenerate++
            }
        }
        return Triple(nonFinite, oob, degenerate)
    }

    fun formatCompact(count: Int): String = when {
        count >= 1_000_000 -> String.format("%.1fM", count / 1_000_000f)
        count >= 1_000 -> String.format("%.1fk", count / 1_000f)
        else -> count.toString()
    }
}
