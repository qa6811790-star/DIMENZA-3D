package com.example.texture

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.geometry.CameraPose
import com.example.core.geometry.MeshData
import com.example.core.geometry.Vec3
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class TextureBakeFormat(val label: String, val extension: String, val compressFormat: Bitmap.CompressFormat) {
    PNG("PNG (Lossless)", "png", Bitmap.CompressFormat.PNG),
    JPEG("JPEG (Compact)", "jpg", Bitmap.CompressFormat.JPEG),
    WEBP("WebP (Balanced)", "webp", Bitmap.CompressFormat.WEBP_LOSSY),
}

data class TextureBakeReport(
    val outputFilePath: String,
    val resolution: Int,
    val format: TextureBakeFormat,
    val fileSizeBytes: Long,
    val bakedTexels: Int,
    val uvCoveragePercent: Float,
    val viewsBlended: Int,
    val colorHarmonized: Boolean,
) {
    val summaryLine: String
        get() = "Baked ${resolution}x$resolution ${format.extension.uppercase()} · ${uvCoveragePercent.toInt()}% UV coverage · $viewsBlended view(s) · ${fileSizeBytes / 1024} KB"
}

/**
 * STEP 23 — Professional UV-Based Texture Baking Engine.
 *
 * Rasterizes mesh UV triangles into a destination atlas bitmap, interpolates 3D surface
 * positions & normals via barycentric coordinates, projects onto all available source camera
 * views weighted by view-angle dot product (normal · viewDir), performs luminance/color
 * correction, dilates seams by 1px to eliminate dark UV bleed, and saves the compressed texture.
 */
object TextureBaker {

    fun bakeTextureAtlas(
        mesh: MeshData,
        sourceViews: List<Bitmap>,
        cameraPoses: List<CameraPose>,
        outputDir: File,
        baseName: String,
        resolution: Int = 512,
        format: TextureBakeFormat = TextureBakeFormat.PNG,
        jpegOrWebpQuality: Int = 88,
        harmonizeColor: Boolean = true,
        gamma: Float = 1.0f,
    ): Pair<Bitmap, TextureBakeReport> {
        val res = resolution.coerceIn(128, 1024)
        val pixels = IntArray(res * res)
        val hitMask = BooleanArray(res * res)

        // Default background color: muted obsidian neutral so unmapped UV gutters stay unobtrusive
        val gutterColor = Color.rgb(34, 38, 44)
        pixels.fill(gutterColor)

        val viewCount = sourceViews.size
        val hasMultiViews = viewCount >= 2 && cameraPoses.size >= viewCount
        val bases = if (hasMultiViews) {
            Array(viewCount) { i -> buildBasis(cameraPoses[i]) }
        } else {
            emptyArray()
        }

        // Precompute gentle per-view gain factors when harmonizing lighting across views
        val gains = if (harmonizeColor && hasMultiViews) {
            computeLuminanceGains(sourceViews)
        } else {
            FloatArray(viewCount) { 1f }
        }

        val triCount = mesh.triangleCount
        val uvCount = mesh.uvs.size / 2
        var bakedTexels = 0

        for (t in 0 until triCount) {
            val b = t * 3
            val i0 = mesh.indices[b]; val i1 = mesh.indices[b + 1]; val i2 = mesh.indices[b + 2]
            if (i0 >= uvCount || i1 >= uvCount || i2 >= uvCount) continue

            val u0 = mesh.uvs[i0 * 2] * (res - 1); val v0 = mesh.uvs[i0 * 2 + 1] * (res - 1)
            val u1 = mesh.uvs[i1 * 2] * (res - 1); val v1 = mesh.uvs[i1 * 2 + 1] * (res - 1)
            val u2 = mesh.uvs[i2 * 2] * (res - 1); val v2 = mesh.uvs[i2 * 2 + 1] * (res - 1)

            val denom = (v1 - v2) * (u0 - u2) + (u2 - u1) * (v0 - v2)
            if (kotlin.math.abs(denom) < 1e-4f) continue
            val invDenom = 1f / denom

            val minX = floor(min(u0, min(u1, u2))).toInt().coerceIn(0, res - 1)
            val maxX = ceil(max(u0, max(u1, u2))).toInt().coerceIn(0, res - 1)
            val minY = floor(min(v0, min(v1, v2))).toInt().coerceIn(0, res - 1)
            val maxY = ceil(max(v0, max(v1, v2))).toInt().coerceIn(0, res - 1)

            val p0 = mesh.vertexAt(i0); val p1 = mesh.vertexAt(i1); val p2 = mesh.vertexAt(i2)
            val n0 = mesh.normalAt(i0); val n1 = mesh.normalAt(i1); val n2 = mesh.normalAt(i2)
            val c0 = mesh.vertexColors.getOrElse(i0) { Color.LTGRAY }
            val c1 = mesh.vertexColors.getOrElse(i1) { Color.LTGRAY }
            val c2 = mesh.vertexColors.getOrElse(i2) { Color.LTGRAY }

            for (py in minY..maxY) {
                val fy = py + 0.5f
                val rowOff = py * res
                for (px in minX..maxX) {
                    val fx = px + 0.5f
                    val w0 = ((v1 - v2) * (fx - u2) + (u2 - u1) * (fy - v2)) * invDenom
                    val w1 = ((v2 - v0) * (fx - u2) + (u0 - u2) * (fy - v2)) * invDenom
                    val w2 = 1f - w0 - w1
                    if (w0 < -0.02f || w1 < -0.02f || w2 < -0.02f) continue

                    val worldPos = p0 * w0 + p1 * w1 + p2 * w2
                    val worldN = (n0 * w0 + n1 * w1 + n2 * w2).normalized()

                    val colorArgb = if (hasMultiViews) {
                        blendFromViews(worldPos, worldN, sourceViews, bases, gains)
                            ?: interpolateVertexColor(c0, c1, c2, w0, w1, w2)
                    } else if (viewCount == 1) {
                        val bmp = sourceViews[0]
                        val sx = ((px.toFloat() / res) * (bmp.width - 1)).toInt().coerceIn(0, bmp.width - 1)
                        val sy = ((py.toFloat() / res) * (bmp.height - 1)).toInt().coerceIn(0, bmp.height - 1)
                        val sp = bmp.getPixel(sx, sy)
                        if (Color.alpha(sp) > 128) sp else interpolateVertexColor(c0, c1, c2, w0, w1, w2)
                    } else {
                        interpolateVertexColor(c0, c1, c2, w0, w1, w2)
                    }

                    val corrected = applyGamma(colorArgb, gamma)
                    val pIdx = rowOff + px
                    if (!hitMask[pIdx]) {
                        hitMask[pIdx] = true
                        bakedTexels++
                    }
                    pixels[pIdx] = corrected
                }
            }
        }

        // 1-pass seam dilation: expand valid edge texels into adjacent UV gutter pixels
        dilateUvSeams(pixels, hitMask, res)

        val bitmap = Bitmap.createBitmap(res, res, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, res, 0, 0, res, res)

        outputDir.mkdirs()
        val safeName = baseName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "dimenza_baked" }
        val outFile = File(outputDir, "${safeName}_baked.${format.extension}")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(format.compressFormat, jpegOrWebpQuality.coerceIn(60, 100), fos)
        }

        val coverage = (bakedTexels * 100f) / (res * res)
        val report = TextureBakeReport(
            outputFilePath = outFile.absolutePath,
            resolution = res,
            format = format,
            fileSizeBytes = outFile.length(),
            bakedTexels = bakedTexels,
            uvCoveragePercent = coverage,
            viewsBlended = if (hasMultiViews) viewCount else min(1, viewCount),
            colorHarmonized = harmonizeColor && hasMultiViews,
        )
        return bitmap to report
    }

    private data class CamBasis(val pose: CameraPose, val fwd: Vec3, val right: Vec3, val up: Vec3)

    private fun buildBasis(pose: CameraPose): CamBasis {
        val fwd = pose.forward.normalized()
        val right = fwd.cross(Vec3(0f, 1f, 0f)).let {
            if (it.length() < 1e-4f) Vec3(1f, 0f, 0f) else it.normalized()
        }
        val up = right.cross(fwd).normalized()
        return CamBasis(pose, fwd, right, up)
    }

    private fun blendFromViews(
        worldPt: Vec3,
        worldN: Vec3,
        views: List<Bitmap>,
        bases: Array<CamBasis>,
        gains: FloatArray,
    ): Int? {
        var rSum = 0f; var gSum = 0f; var bSum = 0f; var wSum = 0f
        val focalScale = 1.25f

        for (i in views.indices) {
            val b = bases[i]
            val toCam = (b.pose.position - worldPt).normalized()
            val facing = worldN.dot(toCam)
            if (facing <= 0.08f) continue

            val rel = worldPt - b.pose.position
            val z = rel.dot(b.fwd)
            if (z <= 0.1f) continue
            val nu = (rel.dot(b.right) * focalScale) / z
            val nv = (rel.dot(b.up) * focalScale) / z
            val bmp = views[i]
            val sx = ((nu * 0.5f + 0.5f) * bmp.width).toInt()
            val sy = ((-nv * 0.5f + 0.5f) * bmp.height).toInt()
            if (sx !in 0 until bmp.width || sy !in 0 until bmp.height) continue

            val sp = bmp.getPixel(sx, sy)
            if (Color.alpha(sp) < 180) continue

            // Cubic angle weight sharply favors straight-on views while smoothly blending seams
            val w = facing * facing * facing
            val gain = gains[i]
            rSum += (Color.red(sp) * gain).coerceIn(0f, 255f) * w
            gSum += (Color.green(sp) * gain).coerceIn(0f, 255f) * w
            bSum += (Color.blue(sp) * gain).coerceIn(0f, 255f) * w
            wSum += w
        }
        if (wSum <= 1e-4f) return null
        return Color.rgb(
            (rSum / wSum).toInt().coerceIn(0, 255),
            (gSum / wSum).toInt().coerceIn(0, 255),
            (bSum / wSum).toInt().coerceIn(0, 255),
        )
    }

    private fun interpolateVertexColor(c0: Int, c1: Int, c2: Int, w0: Float, w1: Float, w2: Float): Int {
        val cw0 = w0.coerceIn(0f, 1f); val cw1 = w1.coerceIn(0f, 1f); val cw2 = w2.coerceIn(0f, 1f)
        val sum = (cw0 + cw1 + cw2).coerceAtLeast(1e-4f)
        val r = (Color.red(c0) * cw0 + Color.red(c1) * cw1 + Color.red(c2) * cw2) / sum
        val g = (Color.green(c0) * cw0 + Color.green(c1) * cw1 + Color.green(c2) * cw2) / sum
        val b = (Color.blue(c0) * cw0 + Color.blue(c1) * cw1 + Color.blue(c2) * cw2) / sum
        return Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
    }

    private fun computeLuminanceGains(views: List<Bitmap>): FloatArray {
        val lumas = FloatArray(views.size) { i ->
            val bmp = views[i]
            var sum = 0f; var cnt = 0
            val step = max(1, min(bmp.width, bmp.height) / 16)
            var y = 0
            while (y < bmp.height) {
                var x = 0
                while (x < bmp.width) {
                    val p = bmp.getPixel(x, y)
                    if (Color.alpha(p) > 200) {
                        val lum = (0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p))
                        if (lum > 18f) { sum += lum; cnt++ }
                    }
                    x += step
                }
                y += step
            }
            if (cnt > 0) sum / cnt else 128f
        }
        val avg = lumas.average().toFloat().coerceAtLeast(32f)
        return FloatArray(views.size) { i -> (avg / lumas[i].coerceAtLeast(32f)).coerceIn(0.75f, 1.30f) }
    }

    private fun dilateUvSeams(pixels: IntArray, mask: BooleanArray, res: Int) {
        val copy = pixels.copyOf()
        for (y in 1 until res - 1) {
            val row = y * res
            for (x in 1 until res - 1) {
                val idx = row + x
                if (mask[idx]) continue
                var r = 0; var g = 0; var b = 0; var c = 0
                val neighbors = intArrayOf(idx - 1, idx + 1, idx - res, idx + res)
                for (n in neighbors) {
                    if (mask[n]) {
                        val p = copy[n]
                        r += Color.red(p); g += Color.green(p); b += Color.blue(p); c++
                    }
                }
                if (c > 0) {
                    pixels[idx] = Color.rgb(r / c, g / c, b / c)
                }
            }
        }
    }

    private fun applyGamma(argb: Int, gamma: Float): Int {
        if (kotlin.math.abs(gamma - 1.0f) < 0.02f) return argb
        val inv = (1f / gamma.coerceIn(0.5f, 2.2f)).toDouble()
        fun ch(v: Int) = ((v / 255.0).pow(inv) * 255.0).toInt().coerceIn(0, 255)
        return Color.rgb(ch(Color.red(argb)), ch(Color.green(argb)), ch(Color.blue(argb)))
    }
}
