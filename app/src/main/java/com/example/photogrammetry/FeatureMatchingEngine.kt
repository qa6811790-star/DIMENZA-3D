package com.example.photogrammetry

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.example.core.reconstruction.Keypoint
import com.example.core.reconstruction.MultiPhotoReconstructor
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class MatchedPointPair(
    val kpA: Keypoint,
    val kpB: Keypoint,
    val hammingDistance: Int,
    val ratioScore: Float,
    val isInlier: Boolean,
)

data class ImagePairMatchResult(
    val viewA: Int,
    val viewB: Int,
    val widthA: Int,
    val heightA: Int,
    val widthB: Int,
    val heightB: Int,
    val totalKeypointsA: Int,
    val totalKeypointsB: Int,
    val rawCandidateMatches: Int,
    val matches: List<MatchedPointPair>,
    val inlierCount: Int,
    val outlierCount: Int,
    val confidence: Float,          // 0..1 combined inlier ratio & geometric consistency
    val geometricConsistency: Float, // 0..1 fraction surviving geometric outlier rejection
)

/**
 * STEP 17 — Image Feature Matching Engine.
 * Performs real Harris corner detection + 64-bit BRIEF descriptors, symmetric cross-check
 * matching with Lowe's ratio test, MAD/RANSAC displacement & geometric outlier rejection,
 * confidence scoring, and side-by-side feature match visualization.
 */
object FeatureMatchingEngine {

    fun extractFeatures(bitmap: Bitmap, maxPoints: Int = 220): List<Keypoint> {
        return MultiPhotoReconstructor.extractKeypoints(bitmap, maxPoints = maxPoints)
    }

    fun matchImagePair(
        viewA: Int,
        kpsA: List<Keypoint>,
        widthA: Int,
        heightA: Int,
        viewB: Int,
        kpsB: List<Keypoint>,
        widthB: Int,
        heightB: Int,
    ): ImagePairMatchResult {
        if (kpsA.isEmpty() || kpsB.isEmpty()) {
            return ImagePairMatchResult(viewA, viewB, widthA, heightA, widthB, heightB, kpsA.size, kpsB.size, 0, emptyList(), 0, 0, 0f, 0f)
        }

        // 1. Forward Lowe's ratio matching (A -> B)
        val bestBForA = IntArray(kpsA.size) { -1 }
        val bestDistForA = IntArray(kpsA.size) { 65 }
        val ratioForA = FloatArray(kpsA.size) { 1f }
        var rawCandidates = 0

        for (i in kpsA.indices) {
            val da = kpsA[i].descriptor
            var best = 65; var second = 65; var bestIdx = -1
            for (j in kpsB.indices) {
                val dist = java.lang.Long.bitCount(da xor kpsB[j].descriptor)
                if (dist < best) {
                    second = best; best = dist; bestIdx = j
                } else if (dist < second) {
                    second = dist
                }
            }
            if (best <= 24) rawCandidates++
            val ratio = if (second > 0) best.toFloat() / second else 1f
            if (bestIdx >= 0 && best <= 22 && ratio <= 0.84f) {
                bestBForA[i] = bestIdx
                bestDistForA[i] = best
                ratioForA[i] = ratio
            }
        }

        // 2. Reverse nearest check (B -> A) for symmetric cross-check consistency
        val bestAForB = IntArray(kpsB.size) { -1 }
        for (j in kpsB.indices) {
            val db = kpsB[j].descriptor
            var best = 65; var bestIdx = -1
            for (i in kpsA.indices) {
                val dist = java.lang.Long.bitCount(db xor kpsA[i].descriptor)
                if (dist < best) { best = dist; bestIdx = i }
            }
            bestAForB[j] = bestIdx
        }

        val candidates = ArrayList<MatchedPointPair>()
        for (i in kpsA.indices) {
            val j = bestBForA[i]
            if (j >= 0 && (bestAForB[j] == i || bestDistForA[i] <= 12)) {
                candidates.add(
                    MatchedPointPair(
                        kpA = kpsA[i],
                        kpB = kpsB[j],
                        hammingDistance = bestDistForA[i],
                        ratioScore = ratioForA[i],
                        isInlier = true,
                    )
                )
            }
        }

        if (candidates.size < 4) {
            val conf = (candidates.size / 12f).coerceIn(0f, 1f) * 0.4f
            return ImagePairMatchResult(
                viewA = viewA, viewB = viewB,
                widthA = widthA, heightA = heightA,
                widthB = widthB, heightB = heightB,
                totalKeypointsA = kpsA.size, totalKeypointsB = kpsB.size,
                rawCandidateMatches = rawCandidates,
                matches = candidates,
                inlierCount = candidates.size,
                outlierCount = 0,
                confidence = conf,
                geometricConsistency = if (candidates.isEmpty()) 0f else 1f,
            )
        }

        // 3. Geometric outlier rejection: normalized displacement vector RANSAC consensus
        // Rejects false matches whose motion disagrees sharply with the dominant inter-view shift.
        val n = candidates.size
        val dx = FloatArray(n)
        val dy = FloatArray(n)
        val wA = widthA.coerceAtLeast(1).toFloat()
        val hA = heightA.coerceAtLeast(1).toFloat()
        val wB = widthB.coerceAtLeast(1).toFloat()
        val hB = heightB.coerceAtLeast(1).toFloat()

        for (i in 0 until n) {
            val m = candidates[i]
            dx[i] = (m.kpB.x / wB) - (m.kpA.x / wA)
            dy[i] = (m.kpB.y / hB) - (m.kpA.y / hA)
        }

        var bestInliers = BooleanArray(n)
        var bestCount = 0
        val thresh = 0.24f // allows perspective foreshortening across ~30-50° orbit views
        for (seed in 0 until n) {
            val rx = dx[seed]; val ry = dy[seed]
            val mask = BooleanArray(n)
            var count = 0
            for (k in 0 until n) {
                if (hypot(dx[k] - rx, dy[k] - ry) <= thresh) {
                    mask[k] = true
                    count++
                }
            }
            if (count > bestCount) {
                bestCount = count
                bestInliers = mask
            }
        }

        val finalMatches = candidates.mapIndexed { idx, pair ->
            pair.copy(isInlier = bestInliers[idx])
        }.sortedWith(compareByDescending<MatchedPointPair> { it.isInlier }.thenBy { it.hammingDistance })

        val inliers = finalMatches.count { it.isInlier }
        val outliers = finalMatches.size - inliers
        val geomRatio = inliers.toFloat() / finalMatches.size.coerceAtLeast(1)
        val overlapNorm = (inliers.toFloat() / min(kpsA.size, kpsB.size).coerceAtLeast(1) * 3.0f).coerceIn(0f, 1f)
        val confidence = (geomRatio * 0.45f + overlapNorm * 0.55f).coerceIn(0f, 1f)

        return ImagePairMatchResult(
            viewA = viewA,
            viewB = viewB,
            widthA = widthA,
            heightA = heightA,
            widthB = widthB,
            heightB = heightB,
            totalKeypointsA = kpsA.size,
            totalKeypointsB = kpsB.size,
            rawCandidateMatches = rawCandidates,
            matches = finalMatches,
            inlierCount = inliers,
            outlierCount = outliers,
            confidence = confidence,
            geometricConsistency = geomRatio,
        )
    }

    /**
     * Renders a crisp side-by-side visualization drawing matched inlier corridors (cyan/green)
     * and rejected geometric outliers (coral red) between two photographs.
     */
    fun renderFeatureMatchesBitmap(
        bmpA: Bitmap,
        bmpB: Bitmap,
        result: ImagePairMatchResult,
        maxDrawn: Int = 48,
        panelHeight: Int = 240,
    ): Bitmap {
        val scaleA = panelHeight.toFloat() / bmpA.height.coerceAtLeast(1)
        val wA = (bmpA.width * scaleA).toInt().coerceAtLeast(64)
        val scaleB = panelHeight.toFloat() / bmpB.height.coerceAtLeast(1)
        val wB = (bmpB.width * scaleB).toInt().coerceAtLeast(64)
        val gap = 6
        val out = Bitmap.createBitmap(wA + wB + gap, panelHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(11, 14, 20))

        val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmpA, null, Rect(0, 0, wA, panelHeight), filterPaint)
        canvas.drawBitmap(bmpB, null, Rect(wA + gap, 0, wA + gap + wB, panelHeight), filterPaint)

        val inlierLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 16, 185, 129) // Emerald
            strokeWidth = 1.6f
        }
        val outlierLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 244, 63, 94) // Coral
            strokeWidth = 1.2f
        }
        val dotA = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(6, 182, 212) }
        val dotB = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(245, 158, 11) }

        result.matches.take(maxDrawn).forEach { m ->
            val x1 = m.kpA.x * scaleA
            val y1 = m.kpA.y * scaleA
            val x2 = wA + gap + m.kpB.x * scaleB
            val y2 = m.kpB.y * scaleB
            canvas.drawLine(x1, y1, x2, y2, if (m.isInlier) inlierLine else outlierLine)
            canvas.drawCircle(x1, y1, 3f, dotA)
            canvas.drawCircle(x2, y2, 3f, dotB)
        }
        return out
    }
}
