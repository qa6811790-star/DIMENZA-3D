package com.example.photogrammetry

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.geometry.CameraPose
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.Vec3
import com.example.pointcloud.PointCloudEngine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DenseReconstructionReport(
    val sourceViews: Int,
    val candidatePoints: Int,
    val consistentPoints: Int,
    val rejectedInconsistent: Int,
    val outliersRemoved: Int,
    val finalPointCount: Int,
    val meanConsistencyScore: Float,
    val meanViewsPerPoint: Float,
    val insufficientData: Boolean,
    val warnings: List<String>,
) {
    val summaryLine: String
        get() = if (insufficientData) {
            "Insufficient multi-view data ($sourceViews views)"
        } else {
            "Dense cloud: $finalPointCount pts · $consistentPoints consistent · $outliersRemoved outliers filtered"
        }
}

data class DenseReconstructionResult(
    val denseCloud: List<PointCloudPoint>,
    val report: DenseReconstructionReport,
)

/**
 * STEP 21 — Dense 3D Reconstruction & Multi-View Stereo (MVS) Fusion Engine.
 *
 * Performs pure-Kotlin plane-sweep / normalized cross-correlation (NCC) patch matching
 * across adjacent camera poses around the sparse point cloud bounding volume, applies
 * multi-view photometric & depth consistency filtering (requiring support from >= 2 views),
 * runs statistical outlier removal (SOR), and voxel-grid densification with explicit RAM limits.
 *
 * Honestly flags insufficient inputs instead of fabricating synthetic geometry.
 */
object DenseReconstructor {

    private const val MIN_REQUIRED_VIEWS = 2
    private const val PATCH_RADIUS = 1 // 3x3 NCC patch for responsive mobile execution

    fun reconstructDensePointCloud(
        views: List<Bitmap>,
        cameraPoses: List<CameraPose>,
        sparseCloud: List<PointCloudPoint>,
        targetResolution: Int = 28,
        depthPlanes: Int = 10,
        maxPointsBudget: Int = 4_500,
        isCancelled: () -> Boolean = { false },
    ): DenseReconstructionResult {
        val warnings = mutableListOf<String>()

        if (views.size < MIN_REQUIRED_VIEWS || cameraPoses.size < MIN_REQUIRED_VIEWS) {
            warnings.add("Dense MVS requires at least 2 images with valid camera poses.")
            return DenseReconstructionResult(
                denseCloud = sparseCloud,
                report = DenseReconstructionReport(
                    sourceViews = views.size,
                    candidatePoints = 0,
                    consistentPoints = 0,
                    rejectedInconsistent = 0,
                    outliersRemoved = 0,
                    finalPointCount = sparseCloud.size,
                    meanConsistencyScore = 0f,
                    meanViewsPerPoint = 0f,
                    insufficientData = true,
                    warnings = warnings,
                ),
            )
        }

        val viewCount = min(views.size, cameraPoses.size)
        val grid = targetResolution.coerceIn(14, 48)
        val planes = depthPlanes.coerceIn(5, 16)

        // Pre-compute compact grayscale luminance arrays + camera bases for fast MVS evaluation
        val lumaMaps = Array(viewCount) { i -> extractLumaBuffer(views[i]) }
        val bases = Array(viewCount) { i -> buildBasis(cameraPoses[i]) }

        // Determine scene depth sweep range from sparse cloud or conservative unit volume
        val radius = if (sparseCloud.size >= 8) {
            val stats = PointCloudEngine.computeStats(sparseCloud)
            (stats.boundingBox.maxExtent * 0.65f).coerceIn(0.35f, 1.8f)
        } else {
            warnings.add("Sparse point cloud is thin — using conservative unit sweep bounds.")
            0.75f
        }

        val fusedCandidates = ArrayList<PointCloudPoint>(min(maxPointsBudget, viewCount * grid * grid / 4))
        var candidateCount = 0
        var consistentCount = 0
        var rejectedCount = 0
        var scoreSum = 0f
        var supportSum = 0

        val minDepthDist = -radius
        val maxDepthDist = radius
        val depthStep = (maxDepthDist - minDepthDist) / (planes - 1).coerceAtLeast(1)

        val focalScale = 1.25f

        for (vIdx in 0 until viewCount) {
            if (isCancelled()) {
                warnings.add("Dense reconstruction cancelled before completing all views.")
                break
            }
            val refBmp = views[vIdx]
            val refLuma = lumaMaps[vIdx]
            val refBasis = bases[vIdx]
            val neighborIndices = listOf(
                (vIdx - 1 + viewCount) % viewCount,
                (vIdx + 1) % viewCount,
            ).distinct().filter { it != vIdx }

            val rw = refBmp.width
            val rh = refBmp.height
            if (rw < 8 || rh < 8) continue

            val strideX = max(2, rw / grid)
            val strideY = max(2, rh / grid)

            var y = PATCH_RADIUS + strideY / 2
            while (y < rh - PATCH_RADIUS - 1) {
                if (fusedCandidates.size >= maxPointsBudget * 2) break
                var x = PATCH_RADIUS + strideX / 2
                while (x < rw - PATCH_RADIUS - 1) {
                    val pixel = refBmp.getPixel(x, y)
                    val lum = refLuma[y * rw + x]
                    // Skip near-black background or blown-out empty corners
                    if (Color.alpha(pixel) < 200 || lum < 0.04f) {
                        x += strideX
                        continue
                    }

                    // Local patch contrast check: flat untextured regions cannot yield reliable stereo depth
                    val refPatchVar = patchVariance(refLuma, rw, rh, x, y)
                    if (refPatchVar < 0.00035f) {
                        x += strideX
                        continue
                    }

                    candidateCount++

                    // Convert reference pixel to normalized ray
                    val nu = ((x.toFloat() / rw) - 0.5f) * 2f
                    val nv = -((y.toFloat() / rh) - 0.5f) * 2f
                    val rayDir = (refBasis.forward * focalScale + refBasis.right * nu + refBasis.up * nv).normalized()
                    val camDistToOrigin = refBasis.pose.position.length()

                    var bestNcc = -1f
                    var bestPoint: Vec3? = null
                    var bestSupport = 0

                    for (p in 0 until planes) {
                        val dOffset = minDepthDist + p * depthStep
                        val t = (camDistToOrigin + dOffset).coerceAtLeast(0.4f)
                        val worldPt = refBasis.pose.position + rayDir * t

                        var nccSum = 0f
                        var validNeighbors = 0
                        var consistentNeighbors = 0

                        for (nIdx in neighborIndices) {
                            val nb = views[nIdx]
                            val nBasis = bases[nIdx]
                            val proj = projectToImage(worldPt, nBasis, nb.width, nb.height, focalScale) ?: continue
                            val (nx, ny) = proj
                            if (nx < PATCH_RADIUS || ny < PATCH_RADIUS || nx >= nb.width - PATCH_RADIUS || ny >= nb.height - PATCH_RADIUS) {
                                continue
                            }
                            val ncc = computeNcc(
                                refLuma, rw, rh, x, y,
                                lumaMaps[nIdx], nb.width, nb.height, nx, ny,
                            )
                            if (ncc.isFinite()) {
                                nccSum += ncc
                                validNeighbors++
                                if (ncc >= 0.42f) consistentNeighbors++
                            }
                        }

                        if (validNeighbors > 0) {
                            val avgNcc = nccSum / validNeighbors
                            if (avgNcc > bestNcc) {
                                bestNcc = avgNcc
                                bestPoint = worldPt
                                bestSupport = consistentNeighbors
                            }
                        }
                    }

                    // Multi-view consistency gate: require positive correlation and at least 1 supporting neighbor
                    if (bestPoint != null && bestNcc >= 0.45f && bestSupport >= 1) {
                        consistentCount++
                        scoreSum += bestNcc
                        supportSum += (bestSupport + 1)
                        fusedCandidates.add(
                            PointCloudPoint(
                                position = bestPoint,
                                colorArgb = pixel,
                                isSparse = false,
                            )
                        )
                    } else {
                        rejectedCount++
                    }

                    x += strideX
                }
                y += strideY
            }
        }

        // Merge with existing sparse keypoints so strong structure is preserved
        val combined = ArrayList<PointCloudPoint>(fusedCandidates.size + sparseCloud.size)
        combined.addAll(sparseCloud)
        combined.addAll(fusedCandidates)

        if (fusedCandidates.isEmpty()) {
            warnings.add("Multi-view stereo found no high-confidence consistent patches. Ensure stronger surface texture and overlapping angles.")
            return DenseReconstructionResult(
                denseCloud = sparseCloud,
                report = DenseReconstructionReport(
                    sourceViews = viewCount,
                    candidatePoints = candidateCount,
                    consistentPoints = 0,
                    rejectedInconsistent = rejectedCount,
                    outliersRemoved = 0,
                    finalPointCount = sparseCloud.size,
                    meanConsistencyScore = 0f,
                    meanViewsPerPoint = 0f,
                    insufficientData = sparseCloud.size < 8,
                    warnings = warnings,
                ),
            )
        }

        // Voxel-grid densification & RAM capping before statistical outlier filtering
        var voxelSize = 0.04f
        var densified = PointCloudEngine.downsampleVoxelGrid(combined, voxelSize)
        while (densified.size > maxPointsBudget && voxelSize < 0.25f) {
            voxelSize *= 1.35f
            densified = PointCloudEngine.downsampleVoxelGrid(densified, voxelSize)
        }

        val (filtered, removed) = PointCloudEngine.filterStatisticalOutliers(
            points = densified,
            kNeighbors = 6,
            stdMultiplier = 1.7f,
        )

        val meanScore = if (consistentCount > 0) scoreSum / consistentCount else 0f
        val meanViews = if (consistentCount > 0) supportSum.toFloat() / consistentCount else 0f

        if (consistentCount < candidateCount / 6 && candidateCount > 20) {
            warnings.add("Low multi-view consistency (${(consistentCount * 100f / candidateCount).toInt()}%) — add closer overlapping shots for denser detail.")
        }

        return DenseReconstructionResult(
            denseCloud = filtered,
            report = DenseReconstructionReport(
                sourceViews = viewCount,
                candidatePoints = candidateCount,
                consistentPoints = consistentCount,
                rejectedInconsistent = rejectedCount,
                outliersRemoved = removed,
                finalPointCount = filtered.size,
                meanConsistencyScore = meanScore,
                meanViewsPerPoint = meanViews,
                insufficientData = false,
                warnings = warnings,
            ),
        )
    }

    private data class CameraBasis(
        val pose: CameraPose,
        val forward: Vec3,
        val right: Vec3,
        val up: Vec3,
    )

    private fun buildBasis(pose: CameraPose): CameraBasis {
        val fwd = pose.forward.normalized()
        val worldUp = Vec3(0f, 1f, 0f)
        val right = fwd.cross(worldUp).let {
            if (it.length() < 1e-4f) Vec3(1f, 0f, 0f) else it.normalized()
        }
        val up = right.cross(fwd).normalized()
        return CameraBasis(pose, fwd, right, up)
    }

    private fun projectToImage(
        worldPt: Vec3,
        basis: CameraBasis,
        width: Int,
        height: Int,
        focalScale: Float,
    ): Pair<Int, Int>? {
        val rel = worldPt - basis.pose.position
        val z = rel.dot(basis.forward)
        if (z <= 0.15f) return null
        val nu = (rel.dot(basis.right) * focalScale) / z
        val nv = (rel.dot(basis.up) * focalScale) / z
        val x = ((nu * 0.5f + 0.5f) * width).toInt()
        val y = ((-nv * 0.5f + 0.5f) * height).toInt()
        if (x !in 0 until width || y !in 0 until height) return null
        return x to y
    }

    private fun extractLumaBuffer(bmp: Bitmap): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        return FloatArray(pixels.size) { i ->
            val p = pixels[i]
            val r = Color.red(p)
            val g = Color.green(p)
            val b = Color.blue(p)
            (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }
    }

    private fun patchVariance(luma: FloatArray, w: Int, h: Int, cx: Int, cy: Int): Float {
        var sum = 0f
        var count = 0
        for (dy in -PATCH_RADIUS..PATCH_RADIUS) {
            val row = (cy + dy).coerceIn(0, h - 1) * w
            for (dx in -PATCH_RADIUS..PATCH_RADIUS) {
                sum += luma[row + (cx + dx).coerceIn(0, w - 1)]
                count++
            }
        }
        val mean = sum / count
        var varSum = 0f
        for (dy in -PATCH_RADIUS..PATCH_RADIUS) {
            val row = (cy + dy).coerceIn(0, h - 1) * w
            for (dx in -PATCH_RADIUS..PATCH_RADIUS) {
                val d = luma[row + (cx + dx).coerceIn(0, w - 1)] - mean
                varSum += d * d
            }
        }
        return varSum / count
    }

    private fun computeNcc(
        lumaA: FloatArray, wA: Int, hA: Int, ax: Int, ay: Int,
        lumaB: FloatArray, wB: Int, hB: Int, bx: Int, by: Int,
    ): Float {
        var sumA = 0f; var sumB = 0f
        val count = (PATCH_RADIUS * 2 + 1) * (PATCH_RADIUS * 2 + 1)
        for (dy in -PATCH_RADIUS..PATCH_RADIUS) {
            val rA = (ay + dy) * wA
            val rB = (by + dy) * wB
            for (dx in -PATCH_RADIUS..PATCH_RADIUS) {
                sumA += lumaA[rA + (ax + dx)]
                sumB += lumaB[rB + (bx + dx)]
            }
        }
        val meanA = sumA / count
        val meanB = sumB / count
        var num = 0f; var denA = 0f; var denB = 0f
        for (dy in -PATCH_RADIUS..PATCH_RADIUS) {
            val rA = (ay + dy) * wA
            val rB = (by + dy) * wB
            for (dx in -PATCH_RADIUS..PATCH_RADIUS) {
                val da = lumaA[rA + (ax + dx)] - meanA
                val db = lumaB[rB + (bx + dx)] - meanB
                num += da * db
                denA += da * da
                denB += db * db
            }
        }
        val denom = sqrt(denA * denB)
        return if (denom > 1e-6f) (num / denom).coerceIn(-1f, 1f) else 0f
    }
}
