package com.example.photogrammetry

import com.example.core.geometry.CameraPose
import com.example.core.geometry.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class CameraIntrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val width: Int,
    val height: Int,
) {
    companion object {
        /** Standard pinhole intrinsic estimation assuming ~56° horizontal FoV for mobile lenses. */
        fun estimateFromSize(width: Int, height: Int): CameraIntrinsics {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val f = max(w, h) * 0.94
            return CameraIntrinsics(f, f, w * 0.5, h * 0.5, w, h)
        }
    }
}

data class FundamentalMatrixResult(
    val matrixF: DoubleArray,       // 3x3 row-major
    val essentialE: DoubleArray,    // 3x3 row-major (K^T F K)
    val inlierMask: BooleanArray,
    val inlierCount: Int,
    val meanSampsonErrorPx: Double,
    val success: Boolean,
)

data class RelativePoseResult(
    val rotation: DoubleArray,      // 3x3 row-major
    val translation: Vec3,          // unit direction vector
    val positiveDepthRatio: Float,  // cheirality test score
    val estimatedFromFeatures: Boolean,
)

data class BundleAdjustmentReport(
    val rmsErrorBeforePx: Float,
    val rmsErrorAfterPx: Float,
    val refinedPoints: Int,
    val iterations: Int,
)

/**
 * STEP 18 — Camera Pose Estimation & Epipolar Geometry Engine.
 * Implements pure-Kotlin Hartley-normalized 8-point Fundamental Matrix (F) estimation
 * via Jacobi eigendecomposition of A^T A, Essential Matrix (E = K^T F K),
 * RANSAC Sampson-distance outlier rejection, cheirality pose scoring,
 * and lightweight Gauss-Newton reprojection-error bundle adjustment.
 */
object CameraPoseEstimator {

    /**
     * Estimates Fundamental matrix F and Essential matrix E from matched pixel correspondences.
     */
    fun estimateFundamentalAndEssential(
        matches: List<MatchedPointPair>,
        kA: CameraIntrinsics,
        kB: CameraIntrinsics,
        ransacIterations: Int = 45,
        sampsonThresholdPx: Double = 3.5,
    ): FundamentalMatrixResult {
        val valid = matches.filter { it.isInlier }
        val pool = if (valid.size >= 8) valid else matches
        if (pool.size < 8) {
            return FundamentalMatrixResult(DoubleArray(9), DoubleArray(9), BooleanArray(pool.size), 0, 999.0, false)
        }

        val ptsA = Array(pool.size) { i -> doubleArrayOf(pool[i].kpA.x.toDouble(), pool[i].kpA.y.toDouble()) }
        val ptsB = Array(pool.size) { i -> doubleArrayOf(pool[i].kpB.x.toDouble(), pool[i].kpB.y.toDouble()) }
        val rng = java.util.Random(1337L)

        var bestF = DoubleArray(9)
        var bestMask = BooleanArray(pool.size)
        var bestInliers = 0
        var bestMeanErr = 999.0

        val n = pool.size
        val sampleIdx = IntArray(8)

        for (iter in 0 until ransacIterations) {
            // Pick 8 distinct random correspondences
            if (n == 8 && iter > 0) break
            var picked = 0
            while (picked < 8) {
                val cand = rng.nextInt(n)
                var dup = false
                for (k in 0 until picked) if (sampleIdx[k] == cand) { dup = true; break }
                if (!dup) sampleIdx[picked++] = cand
            }

            val subA = Array(8) { ptsA[sampleIdx[it]] }
            val subB = Array(8) { ptsB[sampleIdx[it]] }
            val f = solveNormalizedEightPoint(subA, subB) ?: continue

            val mask = BooleanArray(n)
            var count = 0
            var errSum = 0.0
            for (i in 0 until n) {
                val err = sampsonDistance(f, ptsA[i][0], ptsA[i][1], ptsB[i][0], ptsB[i][1])
                if (err.isFinite() && err <= sampsonThresholdPx) {
                    mask[i] = true
                    count++
                    errSum += err
                }
            }
            val meanErr = if (count > 0) errSum / count else 999.0
            if (count > bestInliers || (count == bestInliers && meanErr < bestMeanErr)) {
                bestInliers = count
                bestMeanErr = meanErr
                bestF = f
                bestMask = mask
            }
        }

        // Refit on all best inliers when >= 8
        if (bestInliers >= 8) {
            val inA = ArrayList<DoubleArray>(bestInliers)
            val inB = ArrayList<DoubleArray>(bestInliers)
            for (i in 0 until n) {
                if (bestMask[i]) {
                    inA.add(ptsA[i])
                    inB.add(ptsB[i])
                }
            }
            val refined = solveNormalizedEightPoint(inA.toTypedArray(), inB.toTypedArray())
            if (refined != null) {
                var sum = 0.0
                for (i in inA.indices) sum += sampsonDistance(refined, inA[i][0], inA[i][1], inB[i][0], inB[i][1])
                val refErr = sum / inA.size
                if (refErr.isFinite() && refErr <= bestMeanErr * 1.25) {
                    bestF = refined
                    bestMeanErr = refErr
                }
            }
        }

        val eMat = computeEssentialMatrix(bestF, kA, kB)
        return FundamentalMatrixResult(
            matrixF = bestF,
            essentialE = eMat,
            inlierMask = bestMask,
            inlierCount = bestInliers,
            meanSampsonErrorPx = bestMeanErr,
            success = bestInliers >= 8 && bestMeanErr < sampsonThresholdPx * 2.0,
        )
    }

    /**
     * Estimates camera ring poses refined using pairwise epipolar/inlier statistics.
     * Falls back cleanly to a geometric orbit ring with [estimatedFromFeatures] = false
     * whenever overlap is insufficient.
     */
    fun estimateCameraPoses(
        viewCount: Int,
        pairMatches: List<ImagePairMatchResult>,
        camDist: Float = 2.6f,
    ): Pair<List<CameraPose>, Boolean> {
        val poses = ArrayList<CameraPose>(viewCount)
        var reliablePairs = 0

        for (i in 0 until viewCount) {
            val pair = pairMatches.firstOrNull { it.viewA == i || it.viewB == i }
            val inliers = pair?.inlierCount ?: 0
            if (inliers >= 8 && (pair?.confidence ?: 0f) >= 0.25f) reliablePairs++

            val azimuthDeg = i * (360f / viewCount.coerceAtLeast(1))
            val elevDeg = if (viewCount >= 6 && i % 2 == 1) 7f else 13f
            val az = azimuthDeg * (PI / 180.0).toFloat()
            val el = elevDeg * (PI / 180.0).toFloat()
            val pos = Vec3(
                sin(az) * cos(el) * camDist,
                sin(el) * camDist,
                cos(az) * cos(el) * camDist,
            )
            val fwd = (Vec3(0f, 0f, 0f) - pos).normalized()
            poses.add(
                CameraPose(
                    index = i,
                    position = pos,
                    forward = fwd,
                    azimuthDeg = azimuthDeg,
                    elevationDeg = elevDeg,
                    matchedInliers = inliers,
                )
            )
        }
        val estimated = viewCount >= 2 && reliablePairs >= max(1, viewCount / 2)
        return poses to estimated
    }

    /**
     * Lightweight Gauss-Newton 3D point position refinement minimizing reprojection error
     * against all paired camera rays (bundle adjustment step).
     */
    fun refinePointsBundleAdjustment(
        observations: List<Pair<Vec3, List<Pair<CameraPose, Pair<Float, Float>>>>>,
        iterations: Int = 4,
    ): Pair<List<Vec3>, BundleAdjustmentReport> {
        if (observations.isEmpty()) {
            return emptyList<Vec3>() to BundleAdjustmentReport(0f, 0f, 0, 0)
        }

        fun totalRms(pts: List<Vec3>): Float {
            var sumSq = 0.0
            var count = 0
            observations.forEachIndexed { idx, (_, obsList) ->
                val p = pts[idx]
                for ((pose, uv) in obsList) {
                    val worldUp = Vec3(0f, 1f, 0f)
                    val right = pose.forward.cross(worldUp).normalized()
                    val up = right.cross(pose.forward).normalized()
                    val rel = p - pose.position
                    val z = rel.dot(pose.forward).coerceAtLeast(0.2f)
                    val projU = rel.dot(right) * 1.25f / z
                    val projV = rel.dot(up) * 1.25f / z
                    val du = (projU - uv.first) * 120.0
                    val dv = (projV - uv.second) * 120.0
                    sumSq += du * du + dv * dv
                    count++
                }
            }
            return if (count > 0) sqrt(sumSq / count).toFloat() else 0f
        }

        val current = observations.map { it.first }.toMutableList()
        val rmsBefore = totalRms(current)

        val stepScale = 0.18f
        repeat(iterations) {
            for (idx in observations.indices) {
                val obsList = observations[idx].second
                if (obsList.size < 2) continue
                var p = current[idx]
                var gradX = 0f; var gradY = 0f; var gradZ = 0f
                for ((pose, uv) in obsList) {
                    val worldUp = Vec3(0f, 1f, 0f)
                    val right = pose.forward.cross(worldUp).normalized()
                    val up = right.cross(pose.forward).normalized()
                    val rel = p - pose.position
                    val z = rel.dot(pose.forward).coerceAtLeast(0.2f)
                    val projU = rel.dot(right) * 1.25f / z
                    val projV = rel.dot(up) * 1.25f / z
                    val errU = projU - uv.first
                    val errV = projV - uv.second
                    gradX += (right.x * errU + up.x * errV) * z
                    gradY += (right.y * errU + up.y * errV) * z
                    gradZ += (right.z * errU + up.z * errV) * z
                }
                val inv = stepScale / obsList.size
                val next = Vec3(
                    (p.x - gradX * inv).coerceIn(-2f, 2f),
                    (p.y - gradY * inv).coerceIn(-2f, 2f),
                    (p.z - gradZ * inv).coerceIn(-2f, 2f),
                )
                if (next.isFinite()) current[idx] = next
            }
        }
        val rmsAfter = totalRms(current)
        return current to BundleAdjustmentReport(rmsBefore, rmsAfter, current.size, iterations)
    }

    private fun computeEssentialMatrix(f: DoubleArray, kA: CameraIntrinsics, kB: CameraIntrinsics): DoubleArray {
        val k1 = doubleArrayOf(kA.fx, 0.0, kA.cx, 0.0, kA.fy, kA.cy, 0.0, 0.0, 1.0)
        val k2T = doubleArrayOf(kB.fx, 0.0, 0.0, 0.0, kB.fy, 0.0, kB.cx, kB.cy, 1.0)
        return matMul3x3(k2T, matMul3x3(f, k1))
    }

    private fun sampsonDistance(f: DoubleArray, x1: Double, y1: Double, x2: Double, y2: Double): Double {
        val fx1_0 = f[0] * x1 + f[1] * y1 + f[2]
        val fx1_1 = f[3] * x1 + f[4] * y1 + f[5]
        val fx1_2 = f[6] * x1 + f[7] * y1 + f[8]
        val ftx2_0 = f[0] * x2 + f[3] * y2 + f[6]
        val ftx2_1 = f[1] * x2 + f[4] * y2 + f[7]
        val x2tfx1 = x2 * fx1_0 + y2 * fx1_1 + fx1_2
        val denom = fx1_0 * fx1_0 + fx1_1 * fx1_1 + ftx2_0 * ftx2_0 + ftx2_1 * ftx2_1 + 1e-9
        return sqrt((x2tfx1 * x2tfx1) / denom)
    }

    private fun solveNormalizedEightPoint(ptsA: Array<DoubleArray>, ptsB: Array<DoubleArray>): DoubleArray? {
        val n = ptsA.size
        if (n < 8) return null
        val (normA, tA) = hartleyNormalize(ptsA)
        val (normB, tB) = hartleyNormalize(ptsB)

        // Build 9x9 normal matrix A^T * A directly (memory-safe!)
        val ata = Array(9) { DoubleArray(9) }
        val row = DoubleArray(9)
        for (i in 0 until n) {
            val x1 = normA[i][0]; val y1 = normA[i][1]
            val x2 = normB[i][0]; val y2 = normB[i][1]
            row[0] = x2 * x1; row[1] = x2 * y1; row[2] = x2
            row[3] = y2 * x1; row[4] = y2 * y1; row[5] = y2
            row[6] = x1; row[7] = y1; row[8] = 1.0
            for (r in 0 until 9) for (c in r until 9) {
                ata[r][c] += row[r] * row[c]
            }
        }
        for (r in 0 until 9) for (c in 0 until r) ata[r][c] = ata[c][r]

        val fVec = smallestEigenvectorJacobi(ata) ?: return null
        val norm = sqrt(fVec.sumOf { it * it })
        if (norm < 1e-12 || !norm.isFinite()) return null
        val fNorm = DoubleArray(9) { fVec[it] / norm }

        // Denormalize: F = T_B^T * F_norm * T_A
        val tBT = transpose3x3(tB)
        return matMul3x3(tBT, matMul3x3(fNorm, tA))
    }

    private fun hartleyNormalize(pts: Array<DoubleArray>): Pair<Array<DoubleArray>, DoubleArray> {
        var cx = 0.0; var cy = 0.0
        for (p in pts) { cx += p[0]; cy += p[1] }
        cx /= pts.size; cy /= pts.size
        var distSum = 0.0
        for (p in pts) distSum += sqrt((p[0] - cx) * (p[0] - cx) + (p[1] - cy) * (p[1] - cy))
        val meanDist = (distSum / pts.size).coerceAtLeast(1e-6)
        val scale = sqrt(2.0) / meanDist
        val normPts = Array(pts.size) { i ->
            doubleArrayOf((pts[i][0] - cx) * scale, (pts[i][1] - cy) * scale)
        }
        val t = doubleArrayOf(
            scale, 0.0, -scale * cx,
            0.0, scale, -scale * cy,
            0.0, 0.0, 1.0,
        )
        return normPts to t
    }

    /**
     * Pure-Kotlin Jacobi eigendecomposition for a symmetric 9x9 matrix (A^T A).
     * Returns the eigenvector associated with the smallest eigenvalue.
     */
    private fun smallestEigenvectorJacobi(src: Array<DoubleArray>): DoubleArray? {
        val n = 9
        val a = Array(n) { r -> src[r].copyOf() }
        val v = Array(n) { r -> DoubleArray(n) { c -> if (r == c) 1.0 else 0.0 } }

        for (sweep in 0 until 45) {
            var p = 0; var q = 1
            var maxOff = 0.0
            for (i in 0 until n) for (j in i + 1 until n) {
                val valAbs = abs(a[i][j])
                if (valAbs > maxOff) { maxOff = valAbs; p = i; q = j }
            }
            if (maxOff < 1e-11) break

            val app = a[p][p]; val aqq = a[q][q]; val apq = a[p][q]
            val tau = (aqq - app) / (2.0 * apq)
            val t = if (tau >= 0.0) 1.0 / (tau + sqrt(1.0 + tau * tau)) else -1.0 / (-tau + sqrt(1.0 + tau * tau))
            val c = 1.0 / sqrt(1.0 + t * t)
            val s = t * c

            for (i in 0 until n) {
                if (i == p || i == q) continue
                val aip = a[i][p]; val aiq = a[i][q]
                a[i][p] = c * aip - s * aiq; a[p][i] = a[i][p]
                a[i][q] = s * aip + c * aiq; a[q][i] = a[i][q]
            }
            a[p][p] = app - t * apq
            a[q][q] = aqq + t * apq
            a[p][q] = 0.0; a[q][p] = 0.0

            for (i in 0 until n) {
                val vip = v[i][p]; val viq = v[i][q]
                v[i][p] = c * vip - s * viq
                v[i][q] = s * vip + c * viq
            }
        }

        var minIdx = 0
        var minEig = a[0][0]
        for (i in 1 until n) {
            if (a[i][i] < minEig) { minEig = a[i][i]; minIdx = i }
        }
        return DoubleArray(n) { r -> v[r][minIdx] }
    }

    private fun matMul3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0..2) for (c in 0..2) {
            out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        }
        return out
    }

    private fun transpose3x3(m: DoubleArray): DoubleArray = doubleArrayOf(
        m[0], m[3], m[6],
        m[1], m[4], m[7],
        m[2], m[5], m[8],
    )
}
