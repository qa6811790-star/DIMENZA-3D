package com.example.pointcloud

import android.graphics.Color
import com.example.core.geometry.BoundingBox
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.Vec3
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.sqrt

data class PointCloudStats(
    val totalCount: Int,
    val sparseCount: Int,
    val denseCount: Int,
    val boundingBox: BoundingBox,
)

/**
 * STEP 19 — 3D Point Cloud Generation, Filtering, Alignment & Persistence Engine.
 * Supports statistical outlier removal (SOR), voxel-grid density downsampling for RAM safety,
 * centroid-scale alignment, stats inspection, and compact binary .pfcloud save/load.
 */
object PointCloudEngine {

    private const val MAGIC_PFCLOUD = 0x44504331 // "DPC1"

    fun computeStats(points: List<PointCloudPoint>): PointCloudStats {
        if (points.isEmpty()) {
            return PointCloudStats(0, 0, 0, BoundingBox(Vec3(-0.5f, -0.5f, -0.5f), Vec3(0.5f, 0.5f, 0.5f)))
        }
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        var sparse = 0
        for (p in points) {
            if (p.isSparse) sparse++
            val v = p.position
            if (!v.isFinite()) continue
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        return PointCloudStats(
            totalCount = points.size,
            sparseCount = sparse,
            denseCount = points.size - sparse,
            boundingBox = BoundingBox(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ)),
        )
    }

    /**
     * Statistical Outlier Removal (SOR): removes isolated noisy points whose mean distance
     * to their k nearest neighbors exceeds (globalMean + stdMultiplier * globalStd).
     */
    fun filterStatisticalOutliers(
        points: List<PointCloudPoint>,
        kNeighbors: Int = 6,
        stdMultiplier: Float = 1.8f,
    ): Pair<List<PointCloudPoint>, Int> {
        if (points.size <= kNeighbors + 2) return points to 0
        val k = kNeighbors.coerceIn(2, 12)
        // Sample cap keeps O(N*k) responsive on mobile CPUs
        val stride = (points.size / 600).coerceAtLeast(1)
        val ref = ArrayList<Vec3>(minOf(points.size, 600))
        var idx = 0
        while (idx < points.size) { ref.add(points[idx].position); idx += stride }

        val meanDists = FloatArray(points.size)
        val topK = FloatArray(k)
        for (i in points.indices) {
            val pi = points[i].position
            topK.fill(Float.POSITIVE_INFINITY)
            for (r in ref) {
                val dx = pi.x - r.x; val dy = pi.y - r.y; val dz = pi.z - r.z
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < 1e-10f) continue
                if (d2 < topK[k - 1]) {
                    topK[k - 1] = d2
                    var j = k - 1
                    while (j > 0 && topK[j] < topK[j - 1]) {
                        val tmp = topK[j]; topK[j] = topK[j - 1]; topK[j - 1] = tmp
                        j--
                    }
                }
            }
            var sum = 0f; var valid = 0
            for (d2 in topK) if (d2.isFinite()) { sum += sqrt(d2); valid++ }
            meanDists[i] = if (valid > 0) sum / valid else Float.POSITIVE_INFINITY
        }

        val finite = meanDists.filter { it.isFinite() }
        if (finite.isEmpty()) return points to 0
        val globalMean = finite.average().toFloat()
        val variance = finite.map { (it - globalMean) * (it - globalMean) }.average().toFloat()
        val globalStd = sqrt(variance)
        val threshold = globalMean + stdMultiplier * globalStd

        val kept = ArrayList<PointCloudPoint>(points.size)
        for (i in points.indices) {
            if (meanDists[i] <= threshold) kept.add(points[i])
        }
        return kept to (points.size - kept.size)
    }

    /**
     * Memory-efficient 3D voxel-grid downsampling averaging positions & RGB colors per cell.
     */
    fun downsampleVoxelGrid(
        points: List<PointCloudPoint>,
        voxelSize: Float = 0.05f,
    ): List<PointCloudPoint> {
        if (points.isEmpty() || voxelSize <= 0f) return points
        val inv = 1f / voxelSize
        class Acc(var sx: Double = 0.0, var sy: Double = 0.0, var sz: Double = 0.0, var sr: Long = 0, var sg: Long = 0, var sb: Long = 0, var count: Int = 0, var sparse: Boolean = false)
        val cells = HashMap<Long, Acc>(points.size)
        for (p in points) {
            val v = p.position
            if (!v.isFinite()) continue
            val qx = (Math.round(v.x * inv) + 1024L) and 0x7FFL
            val qy = (Math.round(v.y * inv) + 1024L) and 0x7FFL
            val qz = (Math.round(v.z * inv) + 1024L) and 0x7FFL
            val key = (qx shl 22) or (qy shl 11) or qz
            val a = cells.getOrPut(key) { Acc() }
            a.sx += v.x; a.sy += v.y; a.sz += v.z
            a.sr += Color.red(p.colorArgb)
            a.sg += Color.green(p.colorArgb)
            a.sb += Color.blue(p.colorArgb)
            a.count++
            if (p.isSparse) a.sparse = true
        }
        return cells.values.map { a ->
            val c = a.count.coerceAtLeast(1)
            PointCloudPoint(
                position = Vec3((a.sx / c).toFloat(), (a.sy / c).toFloat(), (a.sz / c).toFloat()),
                colorArgb = Color.rgb((a.sr / c).toInt(), (a.sg / c).toInt(), (a.sb / c).toInt()),
                isSparse = a.sparse,
            )
        }
    }

    /**
     * Aligns [source] point cloud to match the centroid and max extent of [reference].
     */
    fun alignToReference(
        source: List<PointCloudPoint>,
        reference: List<PointCloudPoint>,
    ): List<PointCloudPoint> {
        if (source.isEmpty() || reference.isEmpty()) return source
        val bbS = computeStats(source).boundingBox
        val bbR = computeStats(reference).boundingBox
        val scale = (bbR.maxExtent / bbS.maxExtent).coerceIn(0.1f, 10f)
        val cS = bbS.center
        val cR = bbR.center
        return source.map { p ->
            val np = (p.position - cS) * scale + cR
            p.copy(position = np)
        }
    }

    fun savePointCloudBinary(points: List<PointCloudPoint>, destFile: File): File {
        destFile.parentFile?.mkdirs()
        DataOutputStream(BufferedOutputStream(FileOutputStream(destFile))).use { out ->
            out.writeInt(MAGIC_PFCLOUD)
            out.writeInt(points.size)
            for (p in points) {
                out.writeFloat(p.position.x)
                out.writeFloat(p.position.y)
                out.writeFloat(p.position.z)
                out.writeInt(p.colorArgb)
                out.writeBoolean(p.isSparse)
            }
        }
        return destFile
    }

    fun loadPointCloudBinary(file: File): List<PointCloudPoint>? {
        if (!file.exists()) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { inp ->
                if (inp.readInt() != MAGIC_PFCLOUD) return null
                val count = inp.readInt()
                if (count < 0 || count > 500_000) return null
                List(count) {
                    val x = inp.readFloat()
                    val y = inp.readFloat()
                    val z = inp.readFloat()
                    val c = inp.readInt()
                    val s = inp.readBoolean()
                    PointCloudPoint(Vec3(x, y, z), c, s)
                }
            }
        }.getOrNull()
    }
}
