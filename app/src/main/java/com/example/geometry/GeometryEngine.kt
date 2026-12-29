package com.example.geometry

import com.example.core.geometry.BoundingBox
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.SurfaceOrigin
import com.example.core.geometry.Vec2
import com.example.core.geometry.Vec3
import com.example.depthestimation.DepthMapData
import com.example.segmentation.SegmentationMask
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class CoordinateSystem(val label: String) {
    RIGHT_HANDED_Y_UP("RH Y-Up (glTF/OBJ)"),
    RIGHT_HANDED_Z_UP("RH Z-Up (CAD/Blender)"),
    LEFT_HANDED_Y_UP("LH Y-Up (Unity)"),
}

data class GeometryEdge(val a: Int, val b: Int)

data class PolygonFace(
    val vertexIndices: IntArray,
    val origin: SurfaceOrigin = SurfaceOrigin.PHOTOGRAPHED,
)

data class GeometryValidationReport(
    val isValid: Boolean,
    val vertexCount: Int,
    val edgeCount: Int,
    val faceCount: Int,
    val nonFiniteCount: Int,
    val outOfBoundsIndices: Int,
    val degenerateFaces: Int,
    val zeroLengthNormals: Int,
    val issues: List<String>,
)

/**
 * Reusable high-level geometry model supporting triangles and n-gon polygons,
 * explicit edge graphs, coordinate system tagging, and lossless conversion to/from MeshData.
 */
data class GeometryModel(
    val vertices: MutableList<Vec3>,
    val normals: MutableList<Vec3>,
    val uvs: MutableList<Vec2>,
    val colors: MutableList<Int>,
    val edges: MutableList<GeometryEdge>,
    val faces: MutableList<PolygonFace>,
    val coordinateSystem: CoordinateSystem = CoordinateSystem.RIGHT_HANDED_Y_UP,
    val engineLabel: String = "Dimenza Geometry Engine v2.0",
)

/**
 * STEP 11 — Advanced 3D Geometry System.
 * Handles vertex/edge/face generation, triangle & polygon conversion, depth-map to geometry,
 * point-cloud to geometry, scaling, coordinate-system conversion, normal calculation, and validation.
 */
object GeometryEngine {

    fun fromMeshData(
        mesh: MeshData,
        coordinateSystem: CoordinateSystem = CoordinateSystem.RIGHT_HANDED_Y_UP,
    ): GeometryModel {
        val vCount = mesh.vertexCount
        val verts = ArrayList<Vec3>(vCount)
        val norms = ArrayList<Vec3>(vCount)
        val uvs = ArrayList<Vec2>(vCount)
        val cols = ArrayList<Int>(vCount)

        for (i in 0 until vCount) {
            val vo = i * 3
            val uo = i * 2
            verts.add(Vec3(mesh.positions[vo], mesh.positions[vo + 1], mesh.positions[vo + 2]))
            norms.add(
                if (vo + 2 < mesh.normals.size) Vec3(mesh.normals[vo], mesh.normals[vo + 1], mesh.normals[vo + 2])
                else Vec3(0f, 1f, 0f)
            )
            uvs.add(
                if (uo + 1 < mesh.uvs.size) Vec2(mesh.uvs[uo], mesh.uvs[uo + 1])
                else Vec2(0f, 0f)
            )
            cols.add(if (i < mesh.vertexColors.size) mesh.vertexColors[i] else 0xFFCBD5E1.toInt())
        }

        val triCount = mesh.triangleCount
        val faces = ArrayList<PolygonFace>(triCount)
        for (t in 0 until triCount) {
            val b = t * 3
            val orig = if (t < mesh.faceOrigins.size) SurfaceOrigin.fromCode(mesh.faceOrigins[t]) else SurfaceOrigin.PHOTOGRAPHED
            faces.add(PolygonFace(intArrayOf(mesh.indices[b], mesh.indices[b + 1], mesh.indices[b + 2]), orig))
        }

        val edges = generateUniqueEdges(faces)
        return GeometryModel(verts, norms, uvs, cols, edges, faces, coordinateSystem, mesh.engineLabel)
    }

    fun toMeshData(
        model: GeometryModel,
        texturePngPath: String? = null,
        pointCloud: List<PointCloudPoint> = emptyList(),
    ): MeshData {
        val vCount = model.vertices.size
        val pos = FloatArray(vCount * 3)
        val norm = FloatArray(vCount * 3)
        val uv = FloatArray(vCount * 2)
        val col = IntArray(vCount)

        for (i in 0 until vCount) {
            val v = model.vertices[i]
            val n = model.normals.getOrElse(i) { Vec3(0f, 1f, 0f) }
            val t = model.uvs.getOrElse(i) { Vec2(0f, 0f) }
            pos[i * 3] = v.x; pos[i * 3 + 1] = v.y; pos[i * 3 + 2] = v.z
            norm[i * 3] = n.x; norm[i * 3 + 1] = n.y; norm[i * 3 + 2] = n.z
            uv[i * 2] = t.u; uv[i * 2 + 1] = t.v
            col[i] = model.colors.getOrElse(i) { 0xFFCBD5E1.toInt() }
        }

        // Fan-triangulate any n-gon polygon faces cleanly
        val indices = ArrayList<Int>(model.faces.size * 3)
        val origins = ArrayList<Byte>(model.faces.size)
        for (face in model.faces) {
            val fv = face.vertexIndices
            if (fv.size < 3) continue
            val root = fv[0]
            for (k in 1 until fv.size - 1) {
                indices.add(root)
                indices.add(fv[k])
                indices.add(fv[k + 1])
                origins.add(face.origin.code)
            }
        }

        val raw = MeshData(
            positions = pos,
            normals = norm,
            uvs = uv,
            vertexColors = col,
            indices = indices.toIntArray(),
            faceOrigins = origins.toByteArray(),
            texturePngPath = texturePngPath,
            pointCloud = pointCloud,
            engineLabel = model.engineLabel,
        )
        return MeshProcessor.recomputeNormals(raw)
    }

    /**
     * Converts a triangle mesh into quad/polygon pairs where adjacent coplanar triangles share an edge.
     */
    fun mergeCoplanarTrianglesToQuads(model: GeometryModel, minNormalDot: Float = 0.94f): List<PolygonFace> {
        val triCount = model.faces.size
        val used = BooleanArray(triCount)
        val out = ArrayList<PolygonFace>(triCount)
        val edgeToFace = HashMap<Long, MutableList<Int>>()

        fun edgeKey(a: Int, b: Int): Long {
            val lo = min(a, b).toLong()
            val hi = max(a, b).toLong()
            return (lo shl 32) or (hi and 0xFFFFFFFFL)
        }

        fun faceNormal(f: PolygonFace): Vec3 {
            val i = f.vertexIndices
            if (i.size < 3) return Vec3(0f, 1f, 0f)
            val v0 = model.vertices[i[0]]
            val v1 = model.vertices[i[1]]
            val v2 = model.vertices[i[2]]
            return (v1 - v0).cross(v2 - v0).normalized()
        }

        for (fi in 0 until triCount) {
            val fv = model.faces[fi].vertexIndices
            if (fv.size != 3) continue
            for (e in 0..2) {
                val k = edgeKey(fv[e], fv[(e + 1) % 3])
                edgeToFace.getOrPut(k) { ArrayList(2) }.add(fi)
            }
        }

        for (fi in 0 until triCount) {
            if (used[fi]) continue
            val fa = model.faces[fi]
            if (fa.vertexIndices.size != 3) {
                out.add(fa); used[fi] = true; continue
            }
            val na = faceNormal(fa)
            var merged = false
            val aIdx = fa.vertexIndices
            for (e in 0..2) {
                val u = aIdx[e]
                val v = aIdx[(e + 1) % 3]
                val oppA = aIdx[(e + 2) % 3]
                val adj = edgeToFace[edgeKey(u, v)] ?: continue
                val fj = adj.firstOrNull { it != fi && !used[it] } ?: continue
                val fb = model.faces[fj]
                if (fb.vertexIndices.size != 3 || fb.origin != fa.origin) continue
                val nb = faceNormal(fb)
                if (na.dot(nb) >= minNormalDot) {
                    val oppB = fb.vertexIndices.firstOrNull { it != u && it != v } ?: continue
                    out.add(PolygonFace(intArrayOf(oppA, u, oppB, v), fa.origin))
                    used[fi] = true
                    used[fj] = true
                    merged = true
                    break
                }
            }
            if (!merged) {
                out.add(fa)
                used[fi] = true
            }
        }
        return out
    }

    fun generateUniqueEdges(faces: List<PolygonFace>): MutableList<GeometryEdge> {
        val seen = HashSet<Long>(faces.size * 2)
        val out = ArrayList<GeometryEdge>(faces.size * 2)
        for (f in faces) {
            val fv = f.vertexIndices
            val n = fv.size
            if (n < 2) continue
            for (k in 0 until n) {
                val a = fv[k]
                val b = fv[(k + 1) % n]
                if (a == b) continue
                val lo = min(a, b)
                val hi = max(a, b)
                val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                if (seen.add(key)) {
                    out.add(GeometryEdge(lo, hi))
                }
            }
        }
        return out
    }

    /**
     * Converts a normalized DepthMapData + SegmentationMask into a clean GeometryModel surface.
     */
    fun fromDepthMap(
        depthMap: DepthMapData,
        mask: SegmentationMask,
        depthScale: Float = 0.85f,
        step: Int = 1,
    ): GeometryModel {
        val w = depthMap.width
        val h = depthMap.height
        val s = step.coerceAtLeast(1)
        val verts = ArrayList<Vec3>()
        val uvs = ArrayList<Vec2>()
        val cols = ArrayList<Int>()
        val gridVert = IntArray(w * h) { -1 }

        val aspect = w.toFloat() / h.coerceAtLeast(1)
        val sx = if (aspect >= 1f) 2f else 2f * aspect
        val sy = if (aspect >= 1f) 2f / aspect else 2f

        for (y in 0 until h step s) {
            for (x in 0 until w step s) {
                val idx = y * w + x
                val m = if (idx < mask.values.size) mask.values[idx] else 0f
                if (m < 0.5f) continue
                val u = x.toFloat() / (w - 1).coerceAtLeast(1)
                val v = y.toFloat() / (h - 1).coerceAtLeast(1)
                val d = depthMap.depthValues.getOrElse(idx) { 0f }
                val wx = (u - 0.5f) * sx
                val wy = (0.5f - v) * sy
                val wz = d * depthScale
                val id = verts.size
                verts.add(Vec3(wx, wy, wz))
                uvs.add(Vec2(u, v))
                val c = (d.coerceIn(0f, 1f) * 255f).toInt()
                cols.add((0xFF shl 24) or ((40 + c / 2) shl 16) or ((140 + c / 3).coerceAtMost(255) shl 8) or (180 + c / 4).coerceAtMost(255))
                gridVert[idx] = id
            }
        }

        val faces = ArrayList<PolygonFace>()
        for (y in 0 until h - s step s) {
            for (x in 0 until w - s step s) {
                val a = gridVert[y * w + x]
                val b = gridVert[y * w + (x + s)]
                val c = gridVert[(y + s) * w + (x + s)]
                val d = gridVert[(y + s) * w + x]
                if (a != -1 && b != -1 && c != -1) {
                    faces.add(PolygonFace(intArrayOf(a, d, b), SurfaceOrigin.PHOTOGRAPHED))
                }
                if (b != -1 && c != -1 && d != -1) {
                    faces.add(PolygonFace(intArrayOf(b, d, c), SurfaceOrigin.PHOTOGRAPHED))
                }
            }
        }

        val edges = generateUniqueEdges(faces)
        val model = GeometryModel(verts, MutableList(verts.size) { Vec3(0f, 0f, 1f) }, uvs, cols, edges, faces)
        recomputeNormalsInPlace(model)
        return model
    }

    /**
     * Converts a 3D point cloud into a watertight surface GeometryModel using fast quantized voxel occupancy.
     */
    fun fromPointCloud(points: List<PointCloudPoint>, voxelRes: Int = 24): GeometryModel {
        val mesh = com.example.mesh.MeshGenerator.fromPointCloudSurface(points, voxelRes = voxelRes, smoothIterations = 1)
        return fromMeshData(mesh)
    }

    fun convertCoordinateSystem(
        model: GeometryModel,
        target: CoordinateSystem,
    ): GeometryModel {
        if (model.coordinateSystem == target) return model
        val src = model.coordinateSystem
        val outVerts = model.vertices.map { v -> transformPointCoord(v, src, target) }.toMutableList()
        val outNorms = model.normals.map { n -> transformPointCoord(n, src, target).normalized() }.toMutableList()
        return model.copy(vertices = outVerts, normals = outNorms, coordinateSystem = target)
    }

    private fun transformPointCoord(p: Vec3, from: CoordinateSystem, to: CoordinateSystem): Vec3 {
        // First convert source to RH_Y_UP
        val rh = when (from) {
            CoordinateSystem.RIGHT_HANDED_Y_UP -> p
            CoordinateSystem.RIGHT_HANDED_Z_UP -> Vec3(p.x, p.z, -p.y)
            CoordinateSystem.LEFT_HANDED_Y_UP -> Vec3(p.x, p.y, -p.z)
        }
        // Then convert RH_Y_UP to target
        return when (to) {
            CoordinateSystem.RIGHT_HANDED_Y_UP -> rh
            CoordinateSystem.RIGHT_HANDED_Z_UP -> Vec3(rh.x, -rh.z, rh.y)
            CoordinateSystem.LEFT_HANDED_Y_UP -> Vec3(rh.x, rh.y, -rh.z)
        }
    }

    fun scaleAndTransform(
        model: GeometryModel,
        scale: Vec3,
        rotXDeg: Float = 0f,
        rotYDeg: Float = 0f,
        rotZDeg: Float = 0f,
        translation: Vec3 = Vec3(0f, 0f, 0f),
    ): GeometryModel {
        val rx = rotXDeg * (Math.PI / 180.0).toFloat()
        val ry = rotYDeg * (Math.PI / 180.0).toFloat()
        val rz = rotZDeg * (Math.PI / 180.0).toFloat()
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)

        val outVerts = model.vertices.map { v ->
            var x = v.x * scale.x
            var y = v.y * scale.y
            var z = v.z * scale.z
            val y1 = y * cx - z * sx; val z1 = y * sx + z * cx; y = y1; z = z1
            val x2 = x * cy + z * sy; val z2 = -x * sy + z * cy; x = x2; z = z2
            val x3 = x * cz - y * sz; val y3 = x * sz + y * cz
            Vec3(x3 + translation.x, y3 + translation.y, z + translation.z)
        }.toMutableList()

        val next = model.copy(vertices = outVerts)
        recomputeNormalsInPlace(next)
        return next
    }

    fun recomputeNormalsInPlace(model: GeometryModel) {
        val nCount = model.vertices.size
        val acc = Array(nCount) { floatArrayOf(0f, 0f, 0f) }
        for (f in model.faces) {
            val idx = f.vertexIndices
            if (idx.size < 3) continue
            val i0 = idx[0]; val i1 = idx[1]; val i2 = idx[2]
            if (i0 !in 0 until nCount || i1 !in 0 until nCount || i2 !in 0 until nCount) continue
            val fn = (model.vertices[i1] - model.vertices[i0]).cross(model.vertices[i2] - model.vertices[i0])
            if (!fn.isFinite()) continue
            for (vi in idx) {
                if (vi in 0 until nCount) {
                    acc[vi][0] += fn.x; acc[vi][1] += fn.y; acc[vi][2] += fn.z
                }
            }
        }
        model.normals.clear()
        for (i in 0 until nCount) {
            val a = acc[i]
            val len = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
            if (len > 1e-6f) model.normals.add(Vec3(a[0] / len, a[1] / len, a[2] / len))
            else model.normals.add(Vec3(0f, 1f, 0f))
        }
    }

    fun validate(model: GeometryModel): GeometryValidationReport {
        val issues = mutableListOf<String>()
        var nonFinite = 0
        var oob = 0
        var degenerate = 0
        var zeroNorm = 0
        val vCount = model.vertices.size

        for (v in model.vertices) if (!v.isFinite()) nonFinite++
        for (uv in model.uvs) if (!uv.isFinite()) nonFinite++
        for (n in model.normals) {
            if (!n.isFinite()) nonFinite++
            else if (n.length() < 1e-4f) zeroNorm++
        }

        for (f in model.faces) {
            val idx = f.vertexIndices
            if (idx.size < 3) { degenerate++; continue }
            var bad = false
            for (vi in idx) {
                if (vi !in 0 until vCount) { oob++; bad = true }
            }
            if (bad) continue
            if (idx.distinct().size < 3) { degenerate++; continue }
            val v0 = model.vertices[idx[0]]
            val v1 = model.vertices[idx[1]]
            val v2 = model.vertices[idx[2]]
            if (v0.isFinite() && v1.isFinite() && v2.isFinite()) {
                val area2 = (v1 - v0).cross(v2 - v0).length()
                if (area2 < 1e-7f) degenerate++
            }
        }

        if (nonFinite > 0) issues.add("$nonFinite non-finite coordinate(s).")
        if (oob > 0) issues.add("$oob out-of-bounds vertex index reference(s).")
        if (degenerate > 0) issues.add("$degenerate degenerate face(s).")
        if (zeroNorm > 0) issues.add("$zeroNorm zero-length normal(s).")

        return GeometryValidationReport(
            isValid = nonFinite == 0 && oob == 0 && vCount > 0 && model.faces.isNotEmpty(),
            vertexCount = vCount,
            edgeCount = model.edges.size,
            faceCount = model.faces.size,
            nonFiniteCount = nonFinite,
            outOfBoundsIndices = oob,
            degenerateFaces = degenerate,
            zeroLengthNormals = zeroNorm,
            issues = issues,
        )
    }

    fun boundingBox(model: GeometryModel): BoundingBox {
        if (model.vertices.isEmpty()) return BoundingBox(Vec3(-0.5f, -0.5f, -0.5f), Vec3(0.5f, 0.5f, 0.5f))
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (v in model.vertices) {
            if (!v.isFinite()) continue
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        return BoundingBox(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
    }
}
