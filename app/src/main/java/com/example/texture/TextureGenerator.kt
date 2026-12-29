package com.example.texture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.example.core.geometry.MeshData
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class TextureFormat(val extension: String, val label: String) {
    PNG("png", "PNG (Lossless)"),
    JPEG("jpg", "JPEG (Compact)"),
    WEBP("webp", "WebP (Balanced)"),
}

data class TextureConfig(
    val resolution: Int = 1024,          // 256, 512, 1024, 2048
    val format: TextureFormat = TextureFormat.PNG,
    val compressionQuality: Int = 92,    // 60..100
    val autoColorCorrect: Boolean = true,
    val seamPaddingPx: Int = 4,
)

data class TextureArtifact(
    val filePath: String,
    val width: Int,
    val height: Int,
    val format: TextureFormat,
    val sizeBytes: Long,
    val sourceViewCount: Int,
    val distortionScore: Float, // 0 = low distortion, 1 = high stretch
)

/**
 * STEP 13 — Advanced Texture Generation & Processing System.
 * Handles single-view extraction, multi-view color-harmonized texture atlas baking,
 * resolution scaling, format compression, local storage, preview loading, and distortion metrics.
 */
object TextureGenerator {

    fun generateSingleViewTexture(
        source: Bitmap,
        destFile: File,
        config: TextureConfig = TextureConfig(),
        mesh: MeshData? = null,
    ): TextureArtifact {
        val target = config.resolution.coerceIn(128, 2048)
        val aspect = source.width.toFloat() / source.height.coerceAtLeast(1)
        val w = if (aspect >= 1f) target else (target * aspect).toInt().coerceAtLeast(64)
        val h = if (aspect >= 1f) (target / aspect).toInt().coerceAtLeast(64) else target

        var working = Bitmap.createScaledBitmap(source, w, h, true)
        if (config.autoColorCorrect) {
            val corrected = harmonizeToTargetLuminance(working, targetLuma = 0.50f)
            if (working !== source && working !== corrected) working.recycle()
            working = corrected
        }

        val saved = compressAndSaveTexture(working, destFile, config.format, config.compressionQuality)
        val distortion = if (mesh != null) estimateTextureDistortion(mesh) else 0f
        if (working !== source) working.recycle()

        return TextureArtifact(
            filePath = saved.absolutePath,
            width = w,
            height = h,
            format = config.format,
            sizeBytes = saved.length(),
            sourceViewCount = 1,
            distortionScore = distortion,
        )
    }

    /**
     * Generates a packed multi-view UV texture atlas with per-view luminance/exposure harmonization
     * and configurable seam padding to eliminate color jumps across adjacent views.
     */
    fun generateMultiViewAtlas(
        views: List<Bitmap>,
        destFile: File,
        config: TextureConfig = TextureConfig(),
        mesh: MeshData? = null,
    ): TextureArtifact {
        val count = views.size.coerceAtLeast(1)
        val cols = when {
            count <= 4 -> count
            count <= 8 -> 4
            else -> 4
        }
        val rows = (count + cols - 1) / cols
        val atlasW = config.resolution.coerceIn(256, 2048)
        val tileW = (atlasW / cols).coerceAtLeast(64)
        val tileH = tileW
        val atlasH = tileH * rows
        val pad = config.seamPaddingPx.coerceIn(0, 12)

        val atlas = Bitmap.createBitmap(tileW * cols, atlasH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        canvas.drawColor(Color.rgb(18, 22, 31))
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        // Compute global target luminance across views for seamless color matching
        val targetLuma = if (config.autoColorCorrect) {
            views.map { estimateMeanLuminance(it) }.average().toFloat().coerceIn(0.35f, 0.65f)
        } else 0.5f

        views.forEachIndexed { idx, view ->
            val col = idx % cols
            val row = idx / cols
            val innerW = (tileW - pad * 2).coerceAtLeast(32)
            val innerH = (tileH - pad * 2).coerceAtLeast(32)
            var scaled = Bitmap.createScaledBitmap(view, innerW, innerH, true)
            if (config.autoColorCorrect) {
                val balanced = harmonizeToTargetLuminance(scaled, targetLuma)
                if (scaled !== view && scaled !== balanced) scaled.recycle()
                scaled = balanced
            }
            val left = col * tileW + pad
            val top = row * tileH + pad
            // Bleed border background to reduce bilinear seam artifacts
            val bgColor = scaled.getPixel(0, 0)
            val bgPaint = Paint().apply { color = bgColor }
            canvas.drawRect(
                (col * tileW).toFloat(),
                (row * tileH).toFloat(),
                ((col + 1) * tileW).toFloat(),
                ((row + 1) * tileH).toFloat(),
                bgPaint,
            )
            canvas.drawBitmap(scaled, null, Rect(left, top, left + innerW, top + innerH), paint)
            if (scaled !== view) scaled.recycle()
        }

        val saved = compressAndSaveTexture(atlas, destFile, config.format, config.compressionQuality)
        val distortion = if (mesh != null) estimateTextureDistortion(mesh) else 0f
        atlas.recycle()

        return TextureArtifact(
            filePath = saved.absolutePath,
            width = tileW * cols,
            height = atlasH,
            format = config.format,
            sizeBytes = saved.length(),
            sourceViewCount = views.size,
            distortionScore = distortion,
        )
    }

    fun compressAndSaveTexture(
        bitmap: Bitmap,
        destFile: File,
        format: TextureFormat,
        quality: Int = 92,
    ): File {
        destFile.parentFile?.mkdirs()
        val compressFmt = when (format) {
            TextureFormat.PNG -> Bitmap.CompressFormat.PNG
            TextureFormat.JPEG -> Bitmap.CompressFormat.JPEG
            TextureFormat.WEBP -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
        FileOutputStream(destFile).use { out ->
            bitmap.compress(compressFmt, quality.coerceIn(50, 100), out)
        }
        return destFile
    }

    fun loadTexturePreview(filePath: String?, maxDim: Int = 512): Bitmap? {
        if (filePath.isNullOrBlank()) return null
        val file = File(filePath)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    /**
     * Computes UV-to-3D triangle area stretch distortion (0 = uniform, 1 = severe distortion).
     */
    fun estimateTextureDistortion(mesh: MeshData): Float {
        if (mesh.triangleCount == 0 || mesh.uvs.isEmpty()) return 0f
        val ratios = ArrayList<Float>(min(mesh.triangleCount, 800))
        val step = max(1, mesh.triangleCount / 800)
        for (t in 0 until mesh.triangleCount step step) {
            val b = t * 3
            val i0 = mesh.indices[b]; val i1 = mesh.indices[b + 1]; val i2 = mesh.indices[b + 2]
            if (i0 * 2 + 1 >= mesh.uvs.size || i1 * 2 + 1 >= mesh.uvs.size || i2 * 2 + 1 >= mesh.uvs.size) continue
            val v0 = mesh.vertexAt(i0); val v1 = mesh.vertexAt(i1); val v2 = mesh.vertexAt(i2)
            val area3d = (v1 - v0).cross(v2 - v0).length() * 0.5f
            if (area3d < 1e-6f) continue
            val du1 = mesh.uvs[i1 * 2] - mesh.uvs[i0 * 2]
            val dv1 = mesh.uvs[i1 * 2 + 1] - mesh.uvs[i0 * 2 + 1]
            val du2 = mesh.uvs[i2 * 2] - mesh.uvs[i0 * 2]
            val dv2 = mesh.uvs[i2 * 2 + 1] - mesh.uvs[i0 * 2 + 1]
            val areaUv = abs(du1 * dv2 - dv1 * du2) * 0.5f
            if (areaUv < 1e-7f) {
                ratios.add(10f)
            } else {
                ratios.add(area3d / areaUv)
            }
        }
        if (ratios.isEmpty()) return 0f
        ratios.sort()
        val median = ratios[ratios.size / 2].coerceAtLeast(1e-5f)
        var severe = 0
        for (r in ratios) {
            val rel = max(r / median, median / r.coerceAtLeast(1e-5f))
            if (rel > 2.8f) severe++
        }
        return (severe.toFloat() / ratios.size).coerceIn(0f, 1f)
    }

    private fun estimateMeanLuminance(bitmap: Bitmap): Float {
        val sample = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val px = IntArray(24 * 24)
        sample.getPixels(px, 0, 24, 0, 0, 24, 24)
        if (sample !== bitmap) sample.recycle()
        var sum = 0.0
        for (c in px) {
            sum += (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0
        }
        return (sum / px.size).toFloat()
    }

    private fun harmonizeToTargetLuminance(bitmap: Bitmap, targetLuma: Float): Bitmap {
        val w = bitmap.width; val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        var sumL = 0.0
        var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
        val step = max(1, px.size / 4096)
        var count = 0
        var i = 0
        while (i < px.size) {
            val c = px[i]
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            sumR += r; sumG += g; sumB += b
            sumL += (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            count++
            i += step
        }
        val meanL = (sumL / count.coerceAtLeast(1)).toFloat().coerceIn(0.12f, 0.90f)
        val gamma = (kotlin.math.ln(targetLuma.toDouble()) / kotlin.math.ln(meanL.toDouble()))
            .toFloat().coerceIn(0.75f, 1.35f)

        val avgGray = ((sumR + sumG + sumB) / (3.0 * count.coerceAtLeast(1))).coerceAtLeast(1.0)
        val gR = ((avgGray / (sumR / count.coerceAtLeast(1)).coerceAtLeast(1.0)) * 0.3 + 0.7).toFloat()
        val gG = ((avgGray / (sumG / count.coerceAtLeast(1)).coerceAtLeast(1.0)) * 0.3 + 0.7).toFloat()
        val gB = ((avgGray / (sumB / count.coerceAtLeast(1)).coerceAtLeast(1.0)) * 0.3 + 0.7).toFloat()

        val lutR = IntArray(256) { v -> ((v / 255f).pow(gamma) * gR * 255f).toInt().coerceIn(0, 255) }
        val lutG = IntArray(256) { v -> ((v / 255f).pow(gamma) * gG * 255f).toInt().coerceIn(0, 255) }
        val lutB = IntArray(256) { v -> ((v / 255f).pow(gamma) * gB * 255f).toInt().coerceIn(0, 255) }

        val out = IntArray(px.size)
        for (idx in px.indices) {
            val c = px[idx]
            out[idx] = (Color.alpha(c) shl 24) or
                (lutR[Color.red(c)] shl 16) or
                (lutG[Color.green(c)] shl 8) or
                lutB[Color.blue(c)]
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}
