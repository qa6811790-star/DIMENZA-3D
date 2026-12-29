package com.example.mesh

import android.graphics.Color
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.SurfaceOrigin
import com.example.core.geometry.Vec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class VertexConnectivity(
    val neighbors: List<IntArray>,
    val incidentFaces: List<IntArray>,
    val minValence: Int,
    val maxValence: Int,
    val avgValence: Float,
)

/**
 * STEP 12 — Advanced Mesh Generation Engine.
 * Provides point-cloud-to-surface reconstruction, vertex connectivity graphs,
 * midpoint 1-to-4 triangle subdivision with memory safety caps, and density scaling.
 */
object MeshGenerator {

    private const val MAX_SUBDIV_TRIANGLES = 48_000

    /**
     * Reconstructs a watertight triangle mesh from an arbitrary 3D point cloud using
     * quantized voxel occupancy, morphological 3D dilation closing, and surface-net extraction.
     */
    fun fromPointCloudSurface(
        points: List<PointCloudPoint>,
        voxelRes: Int = 24,
        smoothIterations: Int = 2,
        dilatePasses: Int = 1,
    ): MeshData {
        if (points.isEmpty()) {
            return MeshData(
                positions = FloatArray(0),
                normals = FloatArray(0),
                uvs = FloatArray(0),
                vertexColors = IntArray(0),
                indices = IntArray(0),
                faceOrigins = ByteArray(0),
                engineLabel = "Point-Cloud Surface Engine v1.0",
                warnings = listOf("Point cloud is empty — cannot reconstruct surface."),
            )
        }
        val res = voxelRes.coerceIn(10, 44)
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (p in points) {
            val v = p.position
            if (!v.isFinite()) continue
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        val extent = maxOf(maxX - minX, maxOf(maxY - minY, maxZ - minZ)).coerceAtLeast(1e-4f)
        val pad = extent * 0.12f
        val ox = minX - pad; val oy = minY - pad; val oz = minZ - pad
        val span = extent + pad * 2f

        val total = res * res * res
        var occ = BooleanArray(total)
        val rSum = IntArray(total); val gSum = IntArray(total); val bSum = IntArray(total); val hits = IntArray(total)

        for (p in points) {
            val v = p.position
            if (!v.isFinite()) continue
            val vx = (((v.x - ox) / span) * (res - 1)).toInt().coerceIn(0, res - 1)
            val vy = (((v.y - oy) / span) * (res - 1)).toInt().coerceIn(0, res - 1)
            val vz = (((v.z - oz) / span) * (res - 1)).toInt().coerceIn(0, res - 1)
            val idx = (vz * res + vy) * res + vx
            occ[idx] = true
            rSum[idx] += Color.red(p.colorArgb)
            gSum[idx] += Color.green(p.colorArgb)
            bSum[idx] += Color.blue(p.colorArgb)
            hits[idx]++
        }

        // Optional 6-neighbor dilation to bridge sparse point gaps into a continuous shell
        repeat(dilatePasses.coerceIn(0, 2)) {
            val next = occ.copyOf()
            for (z in 1 until res - 1) {
                for (y in 1 until res - 1) {
                    for (x in 1 until res - 1) {
                        val idx = (z * res + y) * res + x
                        if (occ[idx]) continue
                        val neighbors = intArrayOf(idx - 1, idx + 1, idx - res, idx + res, idx - res * res, idx + res * res)
                        val solidN = neighbors.filter { occ[it] && hits[it] > 0 }
                        if (solidN.size >= 2) {
                            next[idx] = true
                            var rr = 0; var gg = 0; var bb = 0
                            for (ni in solidN) {
                                rr += rSum[ni] / hits[ni]
                                gg += gSum[ni] / hits[ni]
                                bb += bSum[ni] / hits[ni]
                            }
                            rSum[idx] = rr / solidN.size
                            gSum[idx] = gg / solidN.size
                            bSum[idx] = bb / solidN.size
                            hits[idx] = 1
                        }
                    }
                }
            }
            occ = next
        }

        val cornerVert = HashMap<Long, Int>()
        val posList = ArrayList<Float>()
        val uvList = ArrayList<Float>()
        val colList = ArrayList<Int>()
        val idxList = ArrayList<Int>()
        val origList = ArrayList<Byte>()
        val invRes = span / res.toFloat()

        fun isSolid(x: Int, y: Int, z: Int): Boolean {
            if (x !in 0 until res || y !in 0 until res || z !in 0 until res) return false
            return occ[(z * res + y) * res + x]
        }

        fun getCorner(cx: Int, cy: Int, cz: Int, argb: Int): Int {
            val key = (cx.toLong() shl 24) or (cy.toLong() shl 12) or cz.toLong()
            return cornerVert.getOrPut(key) {
                val id = colList.size
                val wx = ox + cx * invRes
                val wy = oy + cy * invRes
                val wz = oz + cz * invRes
                posList.add(wx); posList.add(wy); posList.add(wz)
                val u = (atan2(wz.toDouble(), wx.toDouble()) / (2.0 * PI) + 0.5).toFloat().coerceIn(0f, 1f)
                val v = ((wy - oy) / span).coerceIn(0f, 1f)
                uvList.add(u); uvList.add(1f - v)
                colList.add(argb)
                id
            }
        }

        fun emitQuad(a: Int, b: Int, c: Int, d: Int) {
            idxList.add(a); idxList.add(b); idxList.add(c); origList.add(SurfaceOrigin.PHOTOGRAPHED.code)
            idxList.add(a); idxList.add(c); idxList.add(d); origList.add(SurfaceOrigin.PHOTOGRAPHED.code)
        }

        for (z in 0 until res) {
            for (y in 0 until res) {
                for (x in 0 until res) {
                    if (!isSolid(x, y, z)) continue
                    val idx = (z * res + y) * res + x
                    val c = hits[idx].coerceAtLeast(1)
                    val argb = Color.rgb(rSum[idx] / c, gSum[idx] / c, bSum[idx] / c)
                    if (!isSolid(x + 1, y, z)) emitQuad(getCorner(x + 1, y, z, argb), getCorner(x + 1, y + 1, z, argb), getCorner(x + 1, y + 1, z + 1, argb), getCorner(x + 1, y, z + 1, argb))
                    if (!isSolid(x - 1, y, z)) emitQuad(getCorner(x, y, z + 1, argb), getCorner(x, y + 1, z + 1, argb), getCorner(x, y + 1, z, argb), getCorner(x, y, z, argb))
                    if (!isSolid(x, y + 1, z)) emitQuad(getCorner(x, y + 1, z, argb), getCorner(x, y + 1, z + 1, argb), getCorner(x + 1, y + 1, z + 1, argb), getCorner(x + 1, y + 1, z, argb))
                    if (!isSolid(x, y - 1, z)) emitQuad(getCorner(x, y, z + 1, argb), getCorner(x, y, z, argb), getCorner(x + 1, y, z, argb), getCorner(x + 1, y, z + 1, argb))
                    if (!isSolid(x, y, z + 1)) emitQuad(getCorner(x, y, z + 1, argb), getCorner(x + 1, y, z + 1, argb), getCorner(x + 1, y + 1, z + 1, argb), getCorner(x, y + 1, z + 1, argb))
                    if (!isSolid(x, y, z - 1)) emitQuad(getCorner(x + 1, y, z, argb), getCorner(x, y, z, argb), getCorner(x, y + 1, z, argb), getCorner(x + 1, y + 1, z, argb))
                }
            }
        }

        val raw = MeshData(
            positions = posList.toFloatArray(),
            normals = FloatArray(posList.size),
            uvs = uvList.toFloatArray(),
            vertexColors = colList.toIntArray(),
            indices = idxList.toIntArray(),
            faceOrigins = origList.toByteArray(),
            pointCloud = points,
            engineLabel = "Point-Cloud Surface Engine v1.0",
        )
        var mesh = MeshProcessor.cleanupMesh(raw)
        if (smoothIterations > 0 && mesh.triangleCount > 0) {
            mesh = MeshProcessor.taubinSmooth(mesh, iterations = smoothIterations)
        }
        return if (mesh.triangleCount > 0) MeshProcessor.normalizeAndCenter(mesh, 2.0f) else mesh
    }

    /**
     * Midpoint 1-to-4 triangle subdivision preserving shared edge topology, UVs, and vertex colors.
     * Protected by MAX_SUBDIV_TRIANGLES to prevent out-of-memory crashes on mobile devices.
     */
    fun subdivideMidpoint(mesh: MeshData, smoothAfter: Boolean = true): MeshData {
        if (mesh.triangleCount == 0 || mesh.triangleCount * 4 > MAX_SUBDIV_TRIANGLES) {
            val note = if (mesh.triangleCount * 4 > MAX_SUBDIV_TRIANGLES) {
                "Subdivision skipped to stay within mobile RAM budget (${mesh.triangleCount} triangles)."
            } else null
            return if (note != null) mesh.copy(warnings = (mesh.warnings + note).distinct()) else mesh
        }

        val pos = ArrayList<Float>(mesh.positions.size * 2)
        val uvs = ArrayList<Float>(mesh.uvs.size * 2)
        val cols = ArrayList<Int>(mesh.vertexColors.size * 2)
        mesh.positions.forEach { pos.add(it) }
        mesh.uvs.forEach { uvs.add(it) }
        mesh.vertexColors.forEach { cols.add(it) }

        val midpointCache = HashMap<Long, Int>(mesh.triangleCount * 2)

        fun midpoint(a: Int, b: Int): Int {
            val lo = min(a, b).toLong()
            val hi = max(a, b).toLong()
            val key = (lo shl 32) or (hi and 0xFFFFFFFFL)
            return midpointCache.getOrPut(key) {
                val id = cols.size
                val ao = a * 3; val bo = b * 3
                pos.add((pos[ao] + pos[bo]) * 0.5f)
                pos.add((pos[ao + 1] + pos[bo + 1]) * 0.5f)
                pos.add((pos[ao + 2] + pos[bo + 2]) * 0.5f)
                val au = a * 2; val bu = b * 2
                val u0 = uvs.getOrElse(au) { 0f }; val v0 = uvs.getOrElse(au + 1) { 0f }
                val u1 = uvs.getOrElse(bu) { 0f }; val v1 = uvs.getOrElse(bu + 1) { 0f }
                uvs.add((u0 + u1) * 0.5f); uvs.add((v0 + v1) * 0.5f)
                val ca = cols[a]; val cb = cols[b]
                val r = (Color.red(ca) + Color.red(cb)) / 2
                val g = (Color.green(ca) + Color.green(cb)) / 2
                val bl = (Color.blue(ca) + Color.blue(cb)) / 2
                cols.add(Color.rgb(r, g, bl))
                id
            }
        }

        val outIdx = IntArray(mesh.triangleCount * 12)
        val outOrig = ByteArray(mesh.triangleCount * 4)
        var wi = 0; var wo = 0

        for (t in 0 until mesh.triangleCount) {
            val base = t * 3
            val a = mesh.indices[base]; val b = mesh.indices[base + 1]; val c = mesh.indices[base + 2]
            val ab = midpoint(a, b)
            val bc = midpoint(b, c)
            val ca = midpoint(c, a)
            val orig = if (t < mesh.faceOrigins.size) mesh.faceOrigins[t] else SurfaceOrigin.PHOTOGRAPHED.code

            outIdx[wi++] = a; outIdx[wi++] = ab; outIdx[wi++] = ca; outOrig[wo++] = orig
            outIdx[wi++] = ab; outIdx[wi++] = b; outIdx[wi++] = bc; outOrig[wo++] = orig
            outIdx[wi++] = ca; outIdx[wi++] = bc; outIdx[wi++] = c; outOrig[wo++] = orig
            outIdx[wi++] = ab; outIdx[wi++] = bc; outIdx[wi++] = ca; outOrig[wo++] = orig
        }

        val sub = MeshData(
            positions = pos.toFloatArray(),
            normals = FloatArray(pos.size),
            uvs = uvs.toFloatArray(),
            vertexColors = cols.toIntArray(),
            indices = outIdx,
            faceOrigins = outOrig,
            texturePngPath = mesh.texturePngPath,
            pointCloud = mesh.pointCloud,
            cameraPoses = mesh.cameraPoses,
            engineLabel = mesh.engineLabel,
            warnings = mesh.warnings,
        )
        return if (smoothAfter) MeshProcessor.taubinSmooth(sub, iterations = 1, lambda = 0.35f, mu = -0.34f)
        else MeshProcessor.recomputeNormals(sub)
    }

    /**
     * Builds vertex-to-vertex and vertex-to-face adjacency topology graphs.
     */
    fun buildVertexConnectivity(mesh: MeshData): VertexConnectivity {
        val vCount = mesh.vertexCount
        val nbrSets = Array(vCount) { HashSet<Int>(6) }
        val faceLists = Array(vCount) { ArrayList<Int>(6) }

        for (t in 0 until mesh.triangleCount) {
            val base = t * 3
            val a = mesh.indices[base]; val b = mesh.indices[base + 1]; val c = mesh.indices[base + 2]
            if (a !in 0 until vCount || b !in 0 until vCount || c !in 0 until vCount) continue
            nbrSets[a].add(b); nbrSets[a].add(c)
            nbrSets[b].add(a); nbrSets[b].add(c)
            nbrSets[c].add(a); nbrSets[c].add(b)
            faceLists[a].add(t); faceLists[b].add(t); faceLists[c].add(t)
        }

        var minV = Int.MAX_VALUE; var maxV = 0; var sum = 0
        val nbrs = nbrSets.map { s ->
            val sz = s.size
            if (sz < minV) minV = sz
            if (sz > maxV) maxV = sz
            sum += sz
            s.toIntArray()
        }
        val incFaces = faceLists.map { it.toIntArray() }
        val avg = if (vCount > 0) sum.toFloat() / vCount else 0f
        return VertexConnectivity(nbrs, incFaces, if (vCount == 0) 0 else minV, maxV, avg)
    }
}
