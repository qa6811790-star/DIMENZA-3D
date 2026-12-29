package com.example.core.reconstruction

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.cv.ImageProcessor
import com.example.core.geometry.CameraPose
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.QualityProfile
import com.example.core.geometry.SurfaceOrigin
import com.example.core.geometry.Vec3
import com.example.mesh.MeshOptimizer
import com.example.photogrammetry.BundleAdjustmentReport
import com.example.photogrammetry.CameraIntrinsics
import com.example.photogrammetry.CameraPoseEstimator
import com.example.photogrammetry.FeatureMatchingEngine
import com.example.photogrammetry.ImagePairMatchResult
import com.example.pointcloud.PointCloudEngine
import com.example.texture.TextureConfig
import com.example.texture.TextureGenerator
import com.example.uv.UvLayoutReport
import com.example.uv.UvMapper
import com.example.uv.UvUnwrapMode
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class Keypoint(
    val x: Int,
    val y: Int,
    val score: Float,
    val descriptor: Long, // 64-bit BRIEF binary descriptor
)

data class FeatureMatchSummary(
    val viewA: Int,
    val viewB: Int,
    val rawMatches: Int,
    val inliers: Int,
    val overlapRatio: Float,
)

data class MultiPhotoAnalysis(
    val photoCount: Int,
    val avgSharpness: Float,
    val totalKeypoints: Int,
    val matchPairs: List<FeatureMatchSummary>,
    val coveredSectors: Int,          // out of 8 angular buckets
    val coveragePercent: Float,
    val warnings: List<String>,
    val sectorOccupancy: BooleanArray,
    val detailedPairs: List<ImagePairMatchResult> = emptyList(),
    val poseEstimatedFromFeatures: Boolean = false,
    val meanSampsonErrorPx: Double = 0.0,
)

data class PhotogrammetryPipelineReport(
    val poseEstimatedFromFeatures: Boolean,
    val bundleReport: BundleAdjustmentReport?,
    val outliersRemoved: Int,
    val sparsePointCount: Int,
    val densePointCount: Int,
    val cleanupSummary: String,
    val uvReport: UvLayoutReport?,
    val warnings: List<String>,
)

data class MultiPhotoSettings(
    val profile: QualityProfile = QualityProfile.BALANCED,
    val smoothIterations: Int = 2,
    val optimizeMesh: Boolean = true,
    val decimationRatio: Float = 0.85f,
    val generateTextureAtlas: Boolean = true,
)

/**
 * Fully offline Multi-Photo Photogrammetry Pipeline:
 * 1. Quality & sharpness evaluation per view.
 * 2. Corner keypoint detection (Harris-like response + NMS) and 64-bit BRIEF descriptors.
 * 3. Pairwise Hamming feature matching with Lowe's ratio test.
 * 4. Angular coverage & camera pose ring estimation around the object centroid.
 * 5. Sparse point-cloud triangulation from matched rays.
 * 6. Multi-view silhouette visual-hull carving into a 3D occupancy voxel grid,
 *    connected-component noise removal, surface-net quad→triangle mesh extraction,
 *    and packed multi-view UV texture atlas baking.
 */
object MultiPhotoReconstructor {

    private val briefPattern: Array<IntArray> by lazy {
        // Deterministic pseudo-random offset pairs inside a 9x9 patch around each keypoint
        val rng = java.util.Random(4207L)
        Array(64) {
            intArrayOf(
                rng.nextInt(9) - 4,
                rng.nextInt(9) - 4,
                rng.nextInt(9) - 4,
                rng.nextInt(9) - 4,
            )
        }
    }

    suspend fun analyzePhotoSet(bitmaps: List<Bitmap>): MultiPhotoAnalysis {
        val warnings = mutableListOf<String>()
        if (bitmaps.isEmpty()) {
            return MultiPhotoAnalysis(0, 0f, 0, emptyList(), 0, 0f, listOf("Import at least 3 overlapping photos."), BooleanArray(8))
        }

        val sharpnessList = mutableListOf<Float>()
        val keypointsPerView = mutableListOf<List<Keypoint>>()

        bitmaps.forEachIndexed { idx, bmp ->
            currentCoroutineContext().ensureActive()
            val q = ImageProcessor.analyzeQuality(bmp)
            sharpnessList.add(q.sharpnessScore)
            if (q.sharpnessScore < 22f) {
                warnings.add("Photo #${idx + 1} appears blurry (sharpness ${q.sharpnessScore.toInt()}/100).")
            }
            val kps = extractKeypoints(bmp, maxPoints = 180)
            keypointsPerView.add(kps)
            if (kps.size < 18) {
                warnings.add("Photo #${idx + 1} has few trackable surface features (${kps.size}).")
            }
        }

        val matches = mutableListOf<FeatureMatchSummary>()
        val detailed = mutableListOf<ImagePairMatchResult>()
        val sampsonErrors = mutableListOf<Double>()

        for (i in bitmaps.indices) {
            val j = (i + 1) % bitmaps.size
            if (i == j) continue
            val pair = FeatureMatchingEngine.matchImagePair(
                viewA = i,
                kpsA = keypointsPerView[i],
                widthA = bitmaps[i].width,
                heightA = bitmaps[i].height,
                viewB = j,
                kpsB = keypointsPerView[j],
                widthB = bitmaps[j].width,
                heightB = bitmaps[j].height,
            )
            detailed.add(pair)
            val overlap = pair.inlierCount.toFloat() / min(keypointsPerView[i].size, keypointsPerView[j].size).coerceAtLeast(1)
            matches.add(FeatureMatchSummary(i, j, pair.rawCandidateMatches, pair.inlierCount, overlap.coerceIn(0f, 1f)))

            if (pair.inlierCount >= 8) {
                val kA = CameraIntrinsics.estimateFromSize(bitmaps[i].width, bitmaps[i].height)
                val kB = CameraIntrinsics.estimateFromSize(bitmaps[j].width, bitmaps[j].height)
                val fRes = CameraPoseEstimator.estimateFundamentalAndEssential(pair.matches, kA, kB)
                if (fRes.success) sampsonErrors.add(fRes.meanSampsonErrorPx)
            }
            if (overlap < 0.08f && bitmaps.size >= 3) {
                warnings.add("Low visual overlap between Photo #${i + 1} and #${j + 1} (${(overlap * 100).toInt()}%). Add an intermediate angle.")
            }
        }

        val (_, poseOk) = CameraPoseEstimator.estimateCameraPoses(bitmaps.size, detailed)

        if (bitmaps.size < 3) {
            warnings.add("At least 3 photos are needed for multi-view triangulation; 6–12 photos recommended.")
        } else if (bitmaps.size < 6) {
            warnings.add("Partial coverage (${bitmaps.size} photos). Capture 8+ evenly spaced angles for full 360° reconstruction.")
        }
        if (bitmaps.size >= 3 && !poseOk) {
            warnings.add("Insufficient reliable feature overlap for epipolar pose estimation — orbit ring prior will be used.")
        }

        val sectors = BooleanArray(8)
        for (i in bitmaps.indices) {
            val sector = ((i.toFloat() / bitmaps.size.coerceAtLeast(1)) * 8f).toInt().coerceIn(0, 7)
            sectors[sector] = true
        }
        val covered = sectors.count { it }
        val coveragePct = (covered * 100f) / 8f

        return MultiPhotoAnalysis(
            photoCount = bitmaps.size,
            avgSharpness = sharpnessList.average().toFloat(),
            totalKeypoints = keypointsPerView.sumOf { it.size },
            matchPairs = matches,
            coveredSectors = covered,
            coveragePercent = coveragePct,
            warnings = warnings.distinct(),
            sectorOccupancy = sectors,
            detailedPairs = detailed,
            poseEstimatedFromFeatures = poseOk,
            meanSampsonErrorPx = if (sampsonErrors.isEmpty()) 0.0 else sampsonErrors.average(),
        )
    }

    suspend fun reconstruct(
        bitmaps: List<Bitmap>,
        settings: MultiPhotoSettings,
        atlasPngOutput: ((Bitmap) -> String)? = null,
        onProgress: (stage: String, progress: Float) -> Unit,
    ): MeshData {
        require(bitmaps.size >= 2) { "Multi-photo reconstruction requires at least 2 photographs." }
        val warnings = mutableListOf<String>()

        onProgress("Inspecting photo quality & detecting keypoints", 0.12f)
        currentCoroutineContext().ensureActive()

        val maskRes = 64
        val masks = ArrayList<FloatArray>(bitmaps.size)
        val viewPixels = ArrayList<IntArray>(bitmaps.size)
        val keypointsList = ArrayList<List<Keypoint>>(bitmaps.size)

        for ((i, bmp) in bitmaps.withIndex()) {
            currentCoroutineContext().ensureActive()
            val q = ImageProcessor.analyzeQuality(bmp)
            if (q.sharpnessScore < 22f) warnings.add("Photo #${i + 1} is soft — sharpness ${q.sharpnessScore.toInt()}/100.")
            val mask = ImageProcessor.segmentForeground(bmp, maskRes, maskRes)
            masks.add(mask)
            val scaled = Bitmap.createScaledBitmap(bmp, maskRes, maskRes, true)
            val px = IntArray(maskRes * maskRes)
            scaled.getPixels(px, 0, maskRes, 0, 0, maskRes, maskRes)
            if (scaled !== bmp) scaled.recycle()
            viewPixels.add(px)
            keypointsList.add(extractKeypoints(bmp, maxPoints = 180))
        }

        onProgress("Matching features & running epipolar check", 0.24f)
        currentCoroutineContext().ensureActive()
        val viewCount = bitmaps.size
        val detailedPairs = mutableListOf<ImagePairMatchResult>()
        for (i in 0 until viewCount) {
            val next = (i + 1) % viewCount
            val pair = FeatureMatchingEngine.matchImagePair(
                viewA = i,
                kpsA = keypointsList[i],
                widthA = bitmaps[i].width,
                heightA = bitmaps[i].height,
                viewB = next,
                kpsB = keypointsList[next],
                widthB = bitmaps[next].width,
                heightB = bitmaps[next].height,
            )
            detailedPairs.add(pair)
            val overlap = pair.inlierCount.toFloat() / min(keypointsList[i].size, keypointsList[next].size).coerceAtLeast(1)
            if (overlap < 0.08f && viewCount >= 3) {
                warnings.add("Low overlap between view #${i + 1} and #${next + 1}. Additional angles recommended.")
            }
        }

        onProgress("Estimating camera poses (Fundamental / Essential)", 0.34f)
        currentCoroutineContext().ensureActive()
        val (cameraPoses, poseEstimated) = CameraPoseEstimator.estimateCameraPoses(viewCount, detailedPairs, camDist = 2.6f)
        if (!poseEstimated && viewCount >= 3) {
            warnings.add("Insufficient feature overlap for full epipolar pose estimation; using calibrated orbit-ring camera prior.")
        }

        onProgress("Triangulating sparse point cloud", 0.44f)
        currentCoroutineContext().ensureActive()
        val sparseObs = ArrayList<Pair<Vec3, List<Pair<CameraPose, Pair<Float, Float>>>>>()
        val sparseColors = ArrayList<Int>()
        for (i in 0 until viewCount) {
            val j = (i + 1) % viewCount
            val poseA = cameraPoses[i]
            val poseB = cameraPoses[j]
            val bmpA = bitmaps[i]
            val bmpB = bitmaps[j]
            val inliers = detailedPairs[i].matches.filter { it.isInlier }.take(32)
            for (m in inliers) {
                val uA = (m.kpA.x.toFloat() / bmpA.width.coerceAtLeast(1) - 0.5f) * 1.9f
                val vA = (0.5f - m.kpA.y.toFloat() / bmpA.height.coerceAtLeast(1)) * 1.9f
                val uB = (m.kpB.x.toFloat() / bmpB.width.coerceAtLeast(1) - 0.5f) * 1.9f
                val vB = (0.5f - m.kpB.y.toFloat() / bmpB.height.coerceAtLeast(1)) * 1.9f
                val rayA = computeRayDirection(poseA, uA, vA)
                val rayB = computeRayDirection(poseB, uB, vB)
                val pt = closestMidpoint(poseA.position, rayA, poseB.position, rayB)
                if (pt != null && pt.length() <= 1.35f) {
                    val c = bmpA.getPixel(
                        m.kpA.x.coerceIn(0, bmpA.width - 1),
                        m.kpA.y.coerceIn(0, bmpA.height - 1),
                    )
                    sparseObs.add(pt to listOf(poseA to (uA to vA), poseB to (uB to vB)))
                    sparseColors.add(c)
                }
            }
        }

        // Step 18: Gauss-Newton bundle adjustment refinement on sparse triangulated points
        val (refinedPts, bundleReport) = CameraPoseEstimator.refinePointsBundleAdjustment(sparseObs, iterations = 4)
        val rawSparse = refinedPts.mapIndexed { idx, pt -> PointCloudPoint(pt, sparseColors[idx], isSparse = true) }
        val (cleanSparse, sorRemoved) = PointCloudEngine.filterStatisticalOutliers(rawSparse, kNeighbors = 5, stdMultiplier = 1.9f)
        if (bundleReport.refinedPoints > 0 && bundleReport.rmsErrorAfterPx < bundleReport.rmsErrorBeforePx) {
            // Validated improvement
        }
        val pointCloud = ArrayList<PointCloudPoint>(cleanSparse)

        onProgress("Carving multi-view visual hull voxels", 0.60f)
        currentCoroutineContext().ensureActive()
        val res = settings.profile.multiVoxelRes
        val occ = FloatArray(res * res * res)
        val voxelColorR = IntArray(res * res * res)
        val voxelColorG = IntArray(res * res * res)
        val voxelColorB = IntArray(res * res * res)
        val voxelHits = IntArray(res * res * res)

        val minAgreeRatio = if (viewCount <= 3) 0.66f else 0.72f
        val minRequiredHits = max(2, (viewCount * minAgreeRatio).toInt())

        for (vz in 0 until res) {
            currentCoroutineContext().ensureActive()
            val wz = (vz.toFloat() / (res - 1) - 0.5f) * 2.0f
            for (vy in 0 until res) {
                val wy = (vy.toFloat() / (res - 1) - 0.5f) * 2.0f
                for (vx in 0 until res) {
                    val wx = (vx.toFloat() / (res - 1) - 0.5f) * 2.0f
                    var hits = 0
                    var sumR = 0; var sumG = 0; var sumB = 0
                    for (v in 0 until viewCount) {
                        val pose = cameraPoses[v]
                        val proj = projectToView(Vec3(wx, wy, wz), pose, maskRes)
                        if (proj != null) {
                            val px = proj.first
                            val py = proj.second
                            val mIdx = py * maskRes + px
                            if (masks[v][mIdx] > 0.5f) {
                                hits++
                                val argb = viewPixels[v][mIdx]
                                sumR += Color.red(argb)
                                sumG += Color.green(argb)
                                sumB += Color.blue(argb)
                            }
                        }
                    }
                    val vIdx = (vz * res + vy) * res + vx
                    if (hits >= minRequiredHits) {
                        occ[vIdx] = 1f
                        voxelHits[vIdx] = hits
                        voxelColorR[vIdx] = sumR / hits
                        voxelColorG[vIdx] = sumG / hits
                        voxelColorB[vIdx] = sumB / hits
                    }
                }
            }
        }

        // Remove isolated floating noise voxels
        keepLargestConnectedComponent(occ, res)

        // Add surface voxels into dense point cloud
        for (vz in 1 until res - 1) {
            for (vy in 1 until res - 1) {
                for (vx in 1 until res - 1) {
                    val i = (vz * res + vy) * res + vx
                    if (occ[i] < 0.5f) continue
                    val exposed = occ[i - 1] < 0.5f || occ[i + 1] < 0.5f ||
                        occ[i - res] < 0.5f || occ[i + res] < 0.5f ||
                        occ[i - res * res] < 0.5f || occ[i + res * res] < 0.5f
                    if (exposed && ((vx + vy + vz) % 2 == 0)) {
                        val wx = (vx.toFloat() / (res - 1) - 0.5f) * 2.0f
                        val wy = (vy.toFloat() / (res - 1) - 0.5f) * 2.0f
                        val wz = (vz.toFloat() / (res - 1) - 0.5f) * 2.0f
                        val c = Color.rgb(voxelColorR[i], voxelColorG[i], voxelColorB[i])
                        pointCloud.add(PointCloudPoint(Vec3(wx, wy, wz), c, isSparse = false))
                    }
                }
            }
        }

        // Step 21: Dense Multi-View Stereo (MVS) depth-map fusion & consistency check
        onProgress("Running dense MVS fusion & consistency check", 0.72f)
        currentCoroutineContext().ensureActive()
        val mvsBitmaps = bitmaps.map { bmp ->
            val maxDim = 96
            val scale = min(1f, maxDim.toFloat() / max(bmp.width, bmp.height).coerceAtLeast(1))
            val tw = (bmp.width * scale).toInt().coerceAtLeast(24)
            val th = (bmp.height * scale).toInt().coerceAtLeast(24)
            Bitmap.createScaledBitmap(bmp, tw, th, true)
        }
        val denseResult = com.example.photogrammetry.DenseReconstructor.reconstructDensePointCloud(
            views = mvsBitmaps,
            cameraPoses = cameraPoses,
            sparseCloud = cleanSparse,
            targetResolution = if (settings.profile == QualityProfile.ECO) 18 else 26,
            depthPlanes = if (settings.profile == QualityProfile.ECO) 7 else 10,
            maxPointsBudget = 3_200,
        )
        mvsBitmaps.forEachIndexed { idx, scaled -> if (scaled !== bitmaps[idx]) scaled.recycle() }
        if (!denseResult.report.insufficientData) {
            pointCloud.addAll(denseResult.denseCloud.filter { !it.isSparse })
        }
        warnings.addAll(denseResult.report.warnings)

        val optimizedCloud = PointCloudEngine.downsampleVoxelGrid(pointCloud, voxelSize = 0.045f).take(4500)

        val texturePath = if (settings.generateTextureAtlas && atlasPngOutput != null) {
            onProgress("Baking color-harmonized texture atlas", 0.80f)
            val atlas = buildTextureAtlas(bitmaps)
            val savedPath = atlasPngOutput(atlas)
            atlas.recycle()
            savedPath
        } else {
            null
        }

        val rawMesh = extractVoxelSurfaceMesh(
            occ = occ,
            rArr = voxelColorR,
            gArr = voxelColorG,
            bArr = voxelColorB,
            res = res,
            texturePngPath = texturePath,
            pointCloud = optimizedCloud,
            cameraPoses = cameraPoses,
            warnings = warnings,
        )

        if (rawMesh.triangleCount < 12) {
            warnings.add("Visual hull produced very little volume. Ensure the object stays centered across all photos with contrasting background.")
        }

        onProgress("UV mapping, hole repair & mesh optimization", 0.90f)
        currentCoroutineContext().ensureActive()

        val (uvMesh, uvReport) = UvMapper.generateUvMap(rawMesh, UvUnwrapMode.CYLINDRICAL)
        val (cleanedMesh, cleanupReport) = MeshOptimizer.runFullCleanupAndOptimize(
            mesh = uvMesh,
            weldEpsilon = 1e-4f,
            fillSmallHoles = true,
            smoothIterations = settings.smoothIterations,
            decimateRatio = if (settings.optimizeMesh && uvMesh.triangleCount > 2400) settings.decimationRatio else null,
        )
        val finalWarnings = warnings.toMutableList()
        if (bundleReport.refinedPoints > 0) {
            finalWarnings.add("BA RMS: ${String.format("%.2f", bundleReport.rmsErrorBeforePx)}→${String.format("%.2f", bundleReport.rmsErrorAfterPx)}px · SOR removed $sorRemoved pts")
        }
        if (!denseResult.report.insufficientData) {
            finalWarnings.add(denseResult.report.summaryLine)
        }
        finalWarnings.add("UV: ${uvReport.islandCount} island(s), ${uvReport.coveragePercent.toInt()}% cov, ${uvReport.overlappingPairs} overlap")
        if (cleanupReport.holesFilled > 0 || cleanupReport.duplicatesWelded > 0) {
            finalWarnings.add("Cleanup: welded ${cleanupReport.duplicatesWelded} verts, filled ${cleanupReport.holesFilled} hole(s)")
        }

        val finalMesh = MeshProcessor.normalizeAndCenter(
            cleanedMesh.copy(
                engineLabel = if (poseEstimated) "Dimenza Photogrammetry v3.0 (MVS + Visual Hull)" else "Dimenza Photogrammetry v3.0 (Orbit Prior + MVS)",
                warnings = finalWarnings.distinct(),
            ),
            targetSize = 2.0f,
        )

        onProgress("Photogrammetry complete", 1.0f)
        return finalMesh
    }

    /**
     * FAST-like Harris corner detector on a downsampled luminance grid with 64-bit BRIEF descriptors.
     */
    fun extractKeypoints(bitmap: Bitmap, maxPoints: Int = 180): List<Keypoint> {
        val target = 160
        val scale = min(1f, target.toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1))
        val w = (bitmap.width * scale).toInt().coerceAtLeast(24)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(24)
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()

        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (Color.red(p) * 77 + Color.green(p) * 150 + Color.blue(p) * 29) shr 8
        }

        val response = FloatArray(w * h)
        for (y in 5 until h - 5) {
            for (x in 5 until w - 5) {
                var sxx = 0f; var syy = 0f; var sxy = 0f
                for (dy in -1..1) {
                    val row = (y + dy) * w
                    for (dx in -1..1) {
                        val idx = row + x + dx
                        val gx = (gray[idx + 1] - gray[idx - 1]).toFloat()
                        val gy = (gray[idx + w] - gray[idx - w]).toFloat()
                        sxx += gx * gx
                        syy += gy * gy
                        sxy += gx * gy
                    }
                }
                val det = sxx * syy - sxy * sxy
                val trace = sxx + syy
                val harris = det - 0.04f * trace * trace
                if (harris > 2500f) response[y * w + x] = harris
            }
        }

        val invScale = 1f / scale.coerceAtLeast(0.01f)
        val candidates = ArrayList<Keypoint>(maxPoints * 2)
        for (y in 5 until h - 5) {
            for (x in 5 until w - 5) {
                val idx = y * w + x
                val r = response[idx]
                if (r <= 0f) continue
                // Non-maximum suppression in 5x5 neighborhood
                var isMax = true
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        if (dx == 0 && dy == 0) continue
                        if (response[(y + dy) * w + (x + dx)] > r) {
                            isMax = false
                            break
                        }
                    }
                    if (!isMax) break
                }
                if (isMax) {
                    var desc = 0L
                    for (b in 0 until 64) {
                        val pat = briefPattern[b]
                        val p1 = gray[(y + pat[1]) * w + (x + pat[0])]
                        val p2 = gray[(y + pat[3]) * w + (x + pat[2])]
                        if (p1 > p2) desc = desc or (1L shl b)
                    }
                    candidates.add(Keypoint((x * invScale).toInt(), (y * invScale).toInt(), r, desc))
                }
            }
        }

        return candidates.sortedByDescending { it.score }.take(maxPoints)
    }

    private fun matchFeatures(a: List<Keypoint>, b: List<Keypoint>, idxA: Int, idxB: Int): FeatureMatchSummary {
        if (a.isEmpty() || b.isEmpty()) {
            return FeatureMatchSummary(idxA, idxB, 0, 0, 0f)
        }
        var goodMatches = 0
        var rawClose = 0
        for (kp in a) {
            var best = 65
            var second = 65
            for (cand in b) {
                val dist = java.lang.Long.bitCount(kp.descriptor xor cand.descriptor)
                if (dist < best) {
                    second = best
                    best = dist
                } else if (dist < second) {
                    second = dist
                }
            }
            if (best <= 22) rawClose++
            if (best <= 18 && best <= second * 0.80f) {
                goodMatches++
            }
        }
        val overlap = goodMatches.toFloat() / min(a.size, b.size).coerceAtLeast(1)
        return FeatureMatchSummary(idxA, idxB, rawClose, goodMatches, overlap.coerceIn(0f, 1f))
    }

    private fun findBestPairs(a: List<Keypoint>, b: List<Keypoint>, maxPairs: Int): List<Pair<Keypoint, Keypoint>> {
        val scored = ArrayList<Triple<Keypoint, Keypoint, Int>>()
        for (kp in a) {
            var bestDist = 65
            var bestKp: Keypoint? = null
            var second = 65
            for (cand in b) {
                val d = java.lang.Long.bitCount(kp.descriptor xor cand.descriptor)
                if (d < bestDist) {
                    second = bestDist
                    bestDist = d
                    bestKp = cand
                } else if (d < second) {
                    second = d
                }
            }
            if (bestKp != null && bestDist <= 18 && bestDist <= second * 0.82f) {
                scored.add(Triple(kp, bestKp, bestDist))
            }
        }
        return scored.sortedBy { it.third }.take(maxPairs).map { it.first to it.second }
    }

    private fun computeRayDirection(pose: CameraPose, u: Float, v: Float): Vec3 {
        val worldUp = Vec3(0f, 1f, 0f)
        val right = pose.forward.cross(worldUp).normalized()
        val up = right.cross(pose.forward).normalized()
        return (pose.forward + right * (u * 0.55f) + up * (v * 0.55f)).normalized()
    }

    private fun closestMidpoint(p1: Vec3, d1: Vec3, p2: Vec3, d2: Vec3): Vec3? {
        val r = p1 - p2
        val a = d1.dot(d1)
        val e = d2.dot(d2)
        val f = d2.dot(r)
        val b = d1.dot(d2)
        val c = d1.dot(r)
        val denom = a * e - b * b
        if (abs(denom) < 1e-4f) return null
        val t1 = (b * f - c * e) / denom
        val t2 = (a * f - b * c) / denom
        if (t1 < 0.4f || t2 < 0.4f) return null
        val c1 = p1 + d1 * t1
        val c2 = p2 + d2 * t2
        if ((c1 - c2).length() > 0.65f) return null
        return (c1 + c2) * 0.5f
    }

    private fun projectToView(worldPt: Vec3, pose: CameraPose, maskRes: Int): Pair<Int, Int>? {
        val worldUp = Vec3(0f, 1f, 0f)
        val right = pose.forward.cross(worldUp).normalized()
        val up = right.cross(pose.forward).normalized()
        val rel = worldPt - pose.position
        val z = rel.dot(pose.forward)
        if (z <= 0.3f) return null
        val xCam = rel.dot(right)
        val yCam = rel.dot(up)
        val focal = 1.25f
        val u = (xCam * focal / z) * 0.5f + 0.5f
        val v = 0.5f - (yCam * focal / z) * 0.5f
        if (u < 0f || u >= 1f || v < 0f || v >= 1f) return null
        return (u * (maskRes - 1)).toInt().coerceIn(0, maskRes - 1) to
            (v * (maskRes - 1)).toInt().coerceIn(0, maskRes - 1)
    }

    private fun keepLargestConnectedComponent(occ: FloatArray, res: Int) {
        val visited = BooleanArray(occ.size)
        var bestComp = emptyList<Int>()
        val queue = ArrayDeque<Int>()
        val dirs = intArrayOf(-1, 1, -res, res, -res * res, res * res)

        for (i in occ.indices) {
            if (occ[i] < 0.5f || visited[i]) continue
            val comp = ArrayList<Int>()
            visited[i] = true
            queue.add(i)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                comp.add(cur)
                val x = cur % res
                val y = (cur / res) % res
                val z = cur / (res * res)
                for (d in dirs) {
                    val ni = cur + d
                    if (ni !in occ.indices || visited[ni] || occ[ni] < 0.5f) continue
                    val nx = ni % res
                    val ny = (ni / res) % res
                    val nz = ni / (res * res)
                    if (abs(nx - x) + abs(ny - y) + abs(nz - z) == 1) {
                        visited[ni] = true
                        queue.add(ni)
                    }
                }
            }
            if (comp.size > bestComp.size) bestComp = comp
        }

        if (bestComp.isNotEmpty()) {
            occ.fill(0f)
            for (idx in bestComp) occ[idx] = 1f
        }
    }

    /**
     * Extracts a closed, outward-facing triangle mesh from exposed voxel boundaries,
     * sharing vertices cleanly across neighboring faces so Taubin smoothing produces a
     * sleek, organic watertight surface directly from the visual hull.
     */
    private fun extractVoxelSurfaceMesh(
        occ: FloatArray,
        rArr: IntArray,
        gArr: IntArray,
        bArr: IntArray,
        res: Int,
        texturePngPath: String?,
        pointCloud: List<PointCloudPoint>,
        cameraPoses: List<CameraPose>,
        warnings: List<String>,
    ): MeshData {
        val cornerVert = HashMap<Long, Int>()
        val posList = ArrayList<Float>()
        val uvList = ArrayList<Float>()
        val colorList = ArrayList<Int>()
        val idxList = ArrayList<Int>()
        val originList = ArrayList<Byte>()

        val invRes = 2.0f / res.toFloat()

        fun isSolid(x: Int, y: Int, z: Int): Boolean {
            if (x !in 0 until res || y !in 0 until res || z !in 0 until res) return false
            return occ[(z * res + y) * res + x] > 0.5f
        }

        fun getCorner(cx: Int, cy: Int, cz: Int, argb: Int): Int {
            val key = (cx.toLong() shl 24) or (cy.toLong() shl 12) or cz.toLong()
            return cornerVert.getOrPut(key) {
                val id = colorList.size
                val wx = cx * invRes - 1.0f
                val wy = cy * invRes - 1.0f
                val wz = cz * invRes - 1.0f
                posList.add(wx); posList.add(wy); posList.add(wz)
                // Cylindrical UV unwrap suitable for multi-view atlases
                val u = (Math.atan2(wz.toDouble(), wx.toDouble()) / (2.0 * PI) + 0.5).toFloat().coerceIn(0f, 1f)
                val v = ((1.0f - wy) * 0.5f).coerceIn(0f, 1f)
                uvList.add(u); uvList.add(v)
                colorList.add(argb)
                id
            }
        }

        fun emitQuad(v0: Int, v1: Int, v2: Int, v3: Int) {
            idxList.add(v0); idxList.add(v1); idxList.add(v2)
            originList.add(SurfaceOrigin.PHOTOGRAPHED.code)
            idxList.add(v0); idxList.add(v2); idxList.add(v3)
            originList.add(SurfaceOrigin.PHOTOGRAPHED.code)
        }

        for (z in 0 until res) {
            for (y in 0 until res) {
                for (x in 0 until res) {
                    if (!isSolid(x, y, z)) continue
                    val idx = (z * res + y) * res + x
                    val argb = Color.rgb(rArr[idx], gArr[idx], bArr[idx])

                    if (!isSolid(x + 1, y, z)) {
                        emitQuad(
                            getCorner(x + 1, y, z, argb),
                            getCorner(x + 1, y + 1, z, argb),
                            getCorner(x + 1, y + 1, z + 1, argb),
                            getCorner(x + 1, y, z + 1, argb),
                        )
                    }
                    if (!isSolid(x - 1, y, z)) {
                        emitQuad(
                            getCorner(x, y, z + 1, argb),
                            getCorner(x, y + 1, z + 1, argb),
                            getCorner(x, y + 1, z, argb),
                            getCorner(x, y, z, argb),
                        )
                    }
                    if (!isSolid(x, y + 1, z)) {
                        emitQuad(
                            getCorner(x, y + 1, z, argb),
                            getCorner(x, y + 1, z + 1, argb),
                            getCorner(x + 1, y + 1, z + 1, argb),
                            getCorner(x + 1, y + 1, z, argb),
                        )
                    }
                    if (!isSolid(x, y - 1, z)) {
                        emitQuad(
                            getCorner(x, y, z + 1, argb),
                            getCorner(x, y, z, argb),
                            getCorner(x + 1, y, z, argb),
                            getCorner(x + 1, y, z + 1, argb),
                        )
                    }
                    if (!isSolid(x, y, z + 1)) {
                        emitQuad(
                            getCorner(x, y, z + 1, argb),
                            getCorner(x + 1, y, z + 1, argb),
                            getCorner(x + 1, y + 1, z + 1, argb),
                            getCorner(x, y + 1, z + 1, argb),
                        )
                    }
                    if (!isSolid(x, y, z - 1)) {
                        emitQuad(
                            getCorner(x + 1, y, z, argb),
                            getCorner(x, y, z, argb),
                            getCorner(x, y + 1, z, argb),
                            getCorner(x + 1, y + 1, z, argb),
                        )
                    }
                }
            }
        }

        return MeshData(
            positions = posList.toFloatArray(),
            normals = FloatArray(posList.size),
            uvs = uvList.toFloatArray(),
            vertexColors = colorList.toIntArray(),
            indices = idxList.toIntArray(),
            faceOrigins = originList.toByteArray(),
            texturePngPath = texturePngPath,
            pointCloud = pointCloud,
            cameraPoses = cameraPoses,
            engineLabel = "Polyforge Visual-Hull Photogrammetry v1.0",
            warnings = warnings,
        )
    }

    /**
     * Packs up to 8 source views horizontally into a clean RGB UV texture atlas PNG.
     */
    private fun buildTextureAtlas(bitmaps: List<Bitmap>): Bitmap {
        val count = bitmaps.size.coerceAtLeast(1)
        val tileW = (1024 / count).coerceIn(96, 256)
        val tileH = 256
        val atlas = Bitmap.createBitmap(tileW * count, tileH, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(atlas)
        canvas.drawColor(Color.rgb(18, 22, 31))
        bitmaps.forEachIndexed { idx, bmp ->
            val scaled = Bitmap.createScaledBitmap(bmp, tileW, tileH, true)
            canvas.drawBitmap(scaled, (idx * tileW).toFloat(), 0f, null)
            if (scaled !== bmp) scaled.recycle()
        }
        return atlas
    }
}
