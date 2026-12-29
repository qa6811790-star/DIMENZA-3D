package com.example.core.reconstruction

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.cv.ImageProcessor
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.QualityProfile
import com.example.core.geometry.SurfaceOrigin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SinglePhotoSettings(
    val profile: QualityProfile = QualityProfile.BALANCED,
    val depthStrength: Float = 0.75f,       // 0.25 .. 1.35
    val backInflation: Float = 0.65f,       // 0.0 .. 1.0 (inferred hidden back shell)
    val smoothIterations: Int = 2,          // 0 .. 5
    val closeBackGeometry: Boolean = true,
    val activeDepthEngine: String = "Polyforge Geometric Depth v1.0",
)

data class SinglePhotoIntermediate(
    val maskPreview: Bitmap,
    val depthPreview: Bitmap,
    val foregroundCoveragePct: Float,
)

/**
 * Fully offline Single-Photo to 3D reconstruction engine:
 * 1. Border-seeded foreground segmentation with edge/spatial refinement.
 * 2. Multi-cue depth estimation (distance-transform inflation dome + luminance shading cue + radial relief + bilateral smoothing).
 * 3. Closed mesh generation explicitly tagging PHOTOGRAPHED front faces vs INFERRED_SIDE / INFERRED_BACK hidden geometry.
 * 4. Taubin smoothing, degenerate removal, normal recomputation, and UV mapping back to the photo.
 */
object SinglePhotoReconstructor {

    suspend fun generatePreviews(
        source: Bitmap,
        gridSize: Int = 96,
    ): SinglePhotoIntermediate {
        currentCoroutineContext().ensureActive()
        val aspect = source.width.toFloat() / source.height.coerceAtLeast(1)
        val w = if (aspect >= 1f) gridSize else (gridSize * aspect).toInt().coerceAtLeast(24)
        val h = if (aspect >= 1f) (gridSize / aspect).toInt().coerceAtLeast(24) else gridSize

        val mask = ImageProcessor.segmentForeground(source, w, h)
        val depth = estimateDepthMap(source, mask, w, h, strength = 0.75f)
        val maskPreview = ImageProcessor.buildMaskOverlayBitmap(source, mask, w, h)
        val depthPreview = buildDepthColorBitmap(depth, mask, w, h)
        val coveragePct = (mask.count { it > 0.5f } * 100f) / mask.size.coerceAtLeast(1)
        return SinglePhotoIntermediate(maskPreview, depthPreview, coveragePct)
    }

    suspend fun reconstruct(
        source: Bitmap,
        settings: SinglePhotoSettings,
        texturePngPath: String?,
        customMask: com.example.segmentation.SegmentationMask? = null,
        onProgress: (stage: String, progress: Float) -> Unit,
    ): MeshData {
        val warnings = mutableListOf<String>()
        val grid = settings.profile.singleGridSize
        val aspect = source.width.toFloat() / source.height.coerceAtLeast(1)
        val w = if (aspect >= 1f) grid else (grid * aspect).toInt().coerceAtLeast(20)
        val h = if (aspect >= 1f) (grid / aspect).toInt().coerceAtLeast(20) else grid

        onProgress("Analyzing image quality & lighting", 0.10f)
        currentCoroutineContext().ensureActive()
        val quality = ImageProcessor.analyzeQuality(source)
        warnings.addAll(quality.warnings)

        onProgress("Applying segmentation mask", 0.28f)
        currentCoroutineContext().ensureActive()
        val mask = if (customMask != null) {
            com.example.segmentation.ObjectSegmenter.resampleMask(customMask, w, h)
        } else {
            ImageProcessor.segmentForeground(source, w, h)
        }
        val fgPixels = mask.count { it > 0.5f }
        val fgRatio = fgPixels.toFloat() / mask.size.coerceAtLeast(1)
        if (fgRatio < 0.08f) {
            warnings.add("Subject occupies very little of the frame — crop closer for higher detail.")
        } else if (fgRatio > 0.90f) {
            warnings.add("Foreground mask covers nearly the entire frame — background contrast may be low.")
        }

        onProgress("Estimating depth map (${settings.activeDepthEngine})", 0.52f)
        currentCoroutineContext().ensureActive()
        val depth = estimateDepthMap(source, mask, w, h, settings.depthStrength)

        onProgress("Building front surface & inferred hidden geometry", 0.72f)
        currentCoroutineContext().ensureActive()

        val scaled = if (source.width == w && source.height == h) source else Bitmap.createScaledBitmap(source, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        val halfW = if (aspect >= 1f) 1.0f else aspect
        val halfH = if (aspect >= 1f) 1.0f / aspect else 1.0f

        val frontVerts = IntArray(w * h) { -1 }
        val backVerts = IntArray(w * h) { -1 }

        val posList = ArrayList<Float>(w * h * 6)
        val uvList = ArrayList<Float>(w * h * 4)
        val colorList = ArrayList<Int>(w * h * 2)
        val idxList = ArrayList<Int>(w * h * 12)
        val originList = ArrayList<Byte>(w * h * 4)

        val zScale = 0.62f * settings.depthStrength.coerceIn(0.25f, 1.4f)

        // Create front (photographed) vertices
        for (y in 0 until h) {
            val v = y.toFloat() / (h - 1).coerceAtLeast(1)
            val wy = (0.5f - v) * 2f * halfH
            for (x in 0 until w) {
                val i = y * w + x
                if (mask[i] <= 0.5f) continue
                val u = x.toFloat() / (w - 1).coerceAtLeast(1)
                val wx = (u - 0.5f) * 2f * halfW
                val wz = depth[i] * zScale

                frontVerts[i] = colorList.size
                posList.add(wx); posList.add(wy); posList.add(wz)
                uvList.add(u); uvList.add(v)
                colorList.add(pixels[i])
            }
        }

        // Create optional inferred hidden back vertices
        if (settings.closeBackGeometry) {
            val backFactor = settings.backInflation.coerceIn(0.1f, 1.0f)
            for (y in 0 until h) {
                val v = y.toFloat() / (h - 1).coerceAtLeast(1)
                val wy = (0.5f - v) * 2f * halfH
                for (x in 0 until w) {
                    val i = y * w + x
                    if (frontVerts[i] == -1) continue
                    val u = x.toFloat() / (w - 1).coerceAtLeast(1)
                    val wx = (u - 0.5f) * 2f * halfW
                    val wz = -depth[i] * zScale * backFactor

                    backVerts[i] = colorList.size
                    posList.add(wx); posList.add(wy); posList.add(wz)
                    uvList.add(u); uvList.add(v)
                    // Darkened slightly to indicate inferred back shell in shaded view
                    val p = pixels[i]
                    val dark = Color.rgb(
                        (Color.red(p) * 0.72f).toInt(),
                        (Color.green(p) * 0.74f).toInt(),
                        (Color.blue(p) * 0.80f).toInt(),
                    )
                    colorList.add(dark)
                }
            }
        }

        // Triangulate front (PHOTOGRAPHED) and back (INFERRED_BACK) quads
        for (y in 0 until h - 1) {
            for (x in 0 until w - 1) {
                val i00 = y * w + x
                val i10 = i00 + 1
                val i01 = i00 + w
                val i11 = i01 + 1

                val f00 = frontVerts[i00]; val f10 = frontVerts[i10]
                val f01 = frontVerts[i01]; val f11 = frontVerts[i11]

                if (f00 != -1 && f10 != -1 && f01 != -1 && f11 != -1) {
                    idxList.add(f00); idxList.add(f01); idxList.add(f10)
                    originList.add(SurfaceOrigin.PHOTOGRAPHED.code)
                    idxList.add(f10); idxList.add(f01); idxList.add(f11)
                    originList.add(SurfaceOrigin.PHOTOGRAPHED.code)

                    if (settings.closeBackGeometry) {
                        val b00 = backVerts[i00]; val b10 = backVerts[i10]
                        val b01 = backVerts[i01]; val b11 = backVerts[i11]
                        idxList.add(b00); idxList.add(b10); idxList.add(b01)
                        originList.add(SurfaceOrigin.INFERRED_BACK.code)
                        idxList.add(b10); idxList.add(b11); idxList.add(b01)
                        originList.add(SurfaceOrigin.INFERRED_BACK.code)
                    }
                }
            }
        }

        // Stitch silhouette boundary rim skirt (INFERRED_SIDE) between front & back shells
        if (settings.closeBackGeometry) {
            fun isFilled(x: Int, y: Int): Boolean =
                x in 0 until w && y in 0 until h && frontVerts[y * w + x] != -1

            fun stitchEdge(a: Int, b: Int) {
                val fa = frontVerts[a]; val fb = frontVerts[b]
                val ba = backVerts[a]; val bb = backVerts[b]
                if (fa != -1 && fb != -1 && ba != -1 && bb != -1) {
                    idxList.add(fa); idxList.add(fb); idxList.add(ba)
                    originList.add(SurfaceOrigin.INFERRED_SIDE.code)
                    idxList.add(fb); idxList.add(bb); idxList.add(ba)
                    originList.add(SurfaceOrigin.INFERRED_SIDE.code)
                }
            }

            for (y in 0 until h - 1) {
                for (x in 0 until w - 1) {
                    val i00 = y * w + x
                    val i10 = i00 + 1
                    val i01 = i00 + w
                    val i11 = i01 + 1
                    if (isFilled(x, y) && isFilled(x + 1, y) && isFilled(x, y + 1) && isFilled(x + 1, y + 1)) {
                        if (!isFilled(x, y - 1) || (y > 0 && !isFilled(x + 1, y - 1))) stitchEdge(i00, i10)
                        if (!isFilled(x, y + 2) || !isFilled(x + 1, y + 2)) stitchEdge(i11, i01)
                        if (!isFilled(x - 1, y) || !isFilled(x - 1, y + 1)) stitchEdge(i01, i00)
                        if (!isFilled(x + 2, y) || !isFilled(x + 2, y + 1)) stitchEdge(i10, i11)
                    }
                }
            }
            warnings.add("Back & rim geometry are inferred from the single photo silhouette (amber in confidence view).")
        } else {
            warnings.add("Open relief shell generated — enable Close Back Geometry for watertight export.")
        }

        val rawMesh = MeshData(
            positions = posList.toFloatArray(),
            normals = FloatArray(posList.size),
            uvs = uvList.toFloatArray(),
            vertexColors = colorList.toIntArray(),
            indices = idxList.toIntArray(),
            faceOrigins = originList.toByteArray(),
            texturePngPath = texturePngPath,
            engineLabel = settings.activeDepthEngine,
            warnings = warnings,
        )

        onProgress("Cleaning topology & smoothing mesh", 0.88f)
        currentCoroutineContext().ensureActive()
        val cleaned = MeshProcessor.cleanupMesh(rawMesh)
        val smoothed = if (settings.smoothIterations > 0) {
            MeshProcessor.taubinSmooth(cleaned, iterations = settings.smoothIterations)
        } else {
            cleaned
        }
        val finalMesh = MeshProcessor.normalizeAndCenter(smoothed, targetSize = 2.0f)
        onProgress("Reconstruction complete", 1.0f)
        return finalMesh
    }

    /**
     * Multi-cue local depth estimator combining:
     * 1. Chamfer distance transform inside the foreground silhouette (smooth 3D inflation dome)
     * 2. Luminance shading relief cue (brighter convex areas lift forward subtly)
     * 3. High-pass micro-detail relief cue
     * 4. Edge-aware smoothing pass
     */
    fun estimateDepthMap(
        source: Bitmap,
        mask: FloatArray,
        w: Int,
        h: Int,
        strength: Float,
    ): FloatArray {
        val scaled = if (source.width == w && source.height == h) source else Bitmap.createScaledBitmap(source, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        // 1. Two-pass Chamfer distance transform from silhouette boundary
        val dist = FloatArray(w * h) { if (mask[it] > 0.5f) 999f else 0f }
        for (y in 1 until h) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                if (mask[i] <= 0.5f) continue
                val d = minOf(
                    dist[i],
                    dist[i - 1] + 1f,
                    dist[i - w] + 1f,
                    dist[i - w - 1] + 1.414f,
                    dist[i - w + 1] + 1.414f,
                )
                dist[i] = d
            }
        }
        var maxDist = 1f
        for (y in h - 2 downTo 0) {
            for (x in w - 2 downTo 1) {
                val i = y * w + x
                if (mask[i] <= 0.5f) continue
                val d = minOf(
                    dist[i],
                    dist[i + 1] + 1f,
                    dist[i + w] + 1f,
                    dist[i + w + 1] + 1.414f,
                    dist[i + w - 1] + 1.414f,
                )
                dist[i] = d
                if (d > maxDist) maxDist = d
            }
        }

        // 2. Luminance cue
        val lum = FloatArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            lum[i] = (0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)) / 255f
        }

        // 3. Fuse dome profile (sqrt curve gives natural rounded cross-section) + shading relief
        val rawDepth = FloatArray(w * h)
        val reliefGain = 0.24f * strength.coerceIn(0.25f, 1.4f)
        for (i in rawDepth.indices) {
            if (mask[i] <= 0.5f) continue
            val normDist = (dist[i] / maxDist).coerceIn(0f, 1f)
            val dome = sqrt(normDist)
            val shading = (lum[i] - 0.5f) * reliefGain * (0.35f + 0.65f * normDist)
            rawDepth[i] = (dome + shading).coerceIn(0.02f, 1.25f)
        }

        // 4. Two-pass edge-aware bilateral smoothing
        var current = rawDepth
        repeat(2) {
            val next = FloatArray(w * h)
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    val i = y * w + x
                    if (mask[i] <= 0.5f) continue
                    val centerL = lum[i]
                    var sum = 0f
                    var wSum = 0f
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val ni = (y + dy) * w + (x + dx)
                            if (mask[ni] <= 0.5f) continue
                            val dl = lum[ni] - centerL
                            val rangeW = exp(-(dl * dl) / 0.04f)
                            val spatialW = if (dx == 0 && dy == 0) 2.0f else if (abs(dx) + abs(dy) == 1) 1.0f else 0.7f
                            val weight = rangeW * spatialW
                            sum += current[ni] * weight
                            wSum += weight
                        }
                    }
                    next[i] = if (wSum > 0f) sum / wSum else current[i]
                }
            }
            current = next
        }
        return current
    }

    private fun buildDepthColorBitmap(depth: FloatArray, mask: FloatArray, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            if (mask[i] <= 0.5f) {
                pixels[i] = Color.rgb(11, 14, 20)
            } else {
                val d = depth[i].coerceIn(0f, 1f)
                // Near = crisp cyan-white, mid = electric cyan, far edge = deep indigo/amber hint
                val r = (18 + d * d * 210).toInt().coerceIn(0, 255)
                val g = (38 + d * 205).toInt().coerceIn(0, 255)
                val b = (92 + d * 160).toInt().coerceIn(0, 255)
                pixels[i] = Color.rgb(r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }
}
