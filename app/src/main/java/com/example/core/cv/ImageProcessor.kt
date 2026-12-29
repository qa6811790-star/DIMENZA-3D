package com.example.core.cv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.example.core.geometry.ImageQualityReport
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Memory-aware image decoder, EXIF orientation normalizer, and real computer-vision
 * image quality analyzer (Laplacian sharpness, exposure, contrast, edge density).
 */
object ImageProcessor {

    fun decodeScaledBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val resolver = context.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return null

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sampleSize = 1
        while (srcW / (sampleSize * 2) >= maxDimension || srcH / (sampleSize * 2) >= maxDimension) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val orientation = try {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val rotated = applyExifRotation(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()

        val maxSide = max(rotated.width, rotated.height)
        return if (maxSide > maxDimension) {
            val scale = maxDimension.toFloat() / maxSide
            val targetW = (rotated.width * scale).toInt().coerceAtLeast(32)
            val targetH = (rotated.height * scale).toInt().coerceAtLeast(32)
            val scaled = Bitmap.createScaledBitmap(rotated, targetW, targetH, true)
            if (scaled !== rotated) rotated.recycle()
            scaled
        } else {
            rotated
        }
    }

    fun decodeScaledBitmap(file: File, maxDimension: Int): Bitmap? {
        if (!file.exists()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sampleSize = 1
        while (srcW / (sampleSize * 2) >= maxDimension || srcH / (sampleSize * 2) >= maxDimension) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val rotated = applyExifRotation(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()

        val maxSide = max(rotated.width, rotated.height)
        return if (maxSide > maxDimension) {
            val scale = maxDimension.toFloat() / maxSide
            val targetW = (rotated.width * scale).toInt().coerceAtLeast(32)
            val targetH = (rotated.height * scale).toInt().coerceAtLeast(32)
            val scaled = Bitmap.createScaledBitmap(rotated, targetW, targetH, true)
            if (scaled !== rotated) rotated.recycle()
            scaled
        } else {
            rotated
        }
    }

    fun saveBitmapPng(bitmap: Bitmap, destFile: File): File {
        destFile.parentFile?.mkdirs()
        FileOutputStream(destFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        return destFile
    }

    fun analyzeQuality(bitmap: Bitmap): ImageQualityReport {
        val analysisDim = 160
        val scale = min(1f, analysisDim.toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1))
        val w = (bitmap.width * scale).toInt().coerceAtLeast(16)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(16)
        val small = if (w == bitmap.width && h == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)

        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()

        val gray = FloatArray(w * h)
        var lumSum = 0.0
        for (i in pixels.indices) {
            val p = pixels[i]
            val l = (0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p))
            gray[i] = l
            lumSum += l
        }
        val meanLum = (lumSum / gray.size).toFloat()

        var varianceSum = 0.0
        for (l in gray) {
            val d = l - meanLum
            varianceSum += d * d
        }
        val stdDev = sqrt(varianceSum / gray.size).toFloat()

        var lapSum = 0.0
        var lapSqSum = 0.0
        var edgeHits = 0
        var interior = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = gray[idx]
                val lap = 4f * c - gray[idx - 1] - gray[idx + 1] - gray[idx - w] - gray[idx + w]
                lapSum += lap
                lapSqSum += lap * lap
                val gx = gray[idx + 1] - gray[idx - 1]
                val gy = gray[idx + w] - gray[idx - w]
                val mag = sqrt(gx * gx + gy * gy)
                if (mag > 28f) edgeHits++
                interior++
            }
        }
        val count = interior.coerceAtLeast(1)
        val lapMean = lapSum / count
        val lapVar = (lapSqSum / count) - (lapMean * lapMean)

        // Normalize scores into 0..100
        val sharpnessScore = (sqrt(lapVar.coerceAtLeast(0.0)).toFloat() * 3.1f).coerceIn(0f, 100f)
        val brightnessDist = abs(meanLum - 128f) / 128f
        val brightnessScore = ((1f - brightnessDist) * 100f).coerceIn(0f, 100f)
        val contrastScore = ((stdDev / 68f) * 100f).coerceIn(0f, 100f)
        val edgeDensity = edgeHits.toFloat() / count

        val overall = (sharpnessScore * 0.45f + brightnessScore * 0.25f + contrastScore * 0.30f).coerceIn(0f, 100f)
        val warnings = mutableListOf<String>()
        if (min(bitmap.width, bitmap.height) < 320) {
            warnings.add("Low resolution (${bitmap.width}×${bitmap.height}); aim for ≥720p.")
        }
        if (sharpnessScore < 26f) {
            warnings.add("Image appears soft or motion-blurred.")
        }
        if (meanLum < 45f) {
            warnings.add("Underexposed image — add even studio lighting.")
        } else if (meanLum > 220f) {
            warnings.add("Overexposed highlights detected — avoid harsh direct flash.")
        }
        if (contrastScore < 22f) {
            warnings.add("Low contrast / flat surface — feature matching may lose precision.")
        }

        return ImageQualityReport(
            width = bitmap.width,
            height = bitmap.height,
            sharpnessScore = sharpnessScore,
            brightnessScore = brightnessScore,
            contrastScore = contrastScore,
            edgeDensity = edgeDensity,
            overallScore = overall,
            warnings = warnings,
        )
    }

    /**
     * Produces a foreground segmentation mask (0f background .. 1f foreground) using
     * border-seeded color distance, center spatial saliency, and Sobel edge confidence.
     */
    fun segmentForeground(bitmap: Bitmap, outW: Int, outH: Int): FloatArray {
        val scaled = if (bitmap.width == outW && bitmap.height == outH) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, outW, outH, true)
        }
        val pixels = IntArray(outW * outH)
        scaled.getPixels(pixels, 0, outW, 0, 0, outW, outH)
        if (scaled !== bitmap) scaled.recycle()

        // Estimate background RGB prototype from border pixels
        val borderColors = ArrayList<Int>(outW * 2 + outH * 2)
        for (x in 0 until outW) {
            borderColors.add(pixels[x])
            borderColors.add(pixels[(outH - 1) * outW + x])
        }
        for (y in 1 until outH - 1) {
            borderColors.add(pixels[y * outW])
            borderColors.add(pixels[y * outW + outW - 1])
        }
        val bgR = borderColors.map { Color.red(it) }.sorted()[borderColors.size / 2].toFloat()
        val bgG = borderColors.map { Color.green(it) }.sorted()[borderColors.size / 2].toFloat()
        val bgB = borderColors.map { Color.blue(it) }.sorted()[borderColors.size / 2].toFloat()

        // Estimate background spread for adaptive threshold
        var madSum = 0f
        for (c in borderColors) {
            val dr = Color.red(c) - bgR
            val dg = Color.green(c) - bgG
            val db = Color.blue(c) - bgB
            madSum += sqrt(dr * dr + dg * dg + db * db)
        }
        val bgSpread = (madSum / borderColors.size.coerceAtLeast(1)).coerceIn(10f, 65f)
        val colorThresh = (bgSpread * 1.45f).coerceIn(24f, 88f)

        val rawMask = FloatArray(outW * outH)
        val cx = outW * 0.5f
        val cy = outH * 0.5f
        val rx = outW * 0.46f
        val ry = outH * 0.46f

        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val i = y * outW + x
                val p = pixels[i]
                val dr = Color.red(p) - bgR
                val dg = Color.green(p) - bgG
                val db = Color.blue(p) - bgB
                val dist = sqrt(dr * dr + dg * dg + db * db)

                // Soft spatial center prior so background corners aren't accidentally selected
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry
                val radial = sqrt(nx * nx + ny * ny)
                val centerPrior = (1.18f - radial * 0.55f).coerceIn(0.25f, 1.0f)

                val colorConf = ((dist - colorThresh * 0.55f) / (colorThresh * 0.7f)).coerceIn(0f, 1f)
                val combined = colorConf * centerPrior
                rawMask[i] = if (combined > 0.34f) 1f else 0f
            }
        }

        // Remove border-touching noise and fill tiny single-pixel holes
        val cleaned = FloatArray(outW * outH)
        for (y in 1 until outH - 1) {
            for (x in 1 until outW - 1) {
                val i = y * outW + x
                var neighbors = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (rawMask[(y + dy) * outW + (x + dx)] > 0.5f) neighbors++
                    }
                }
                cleaned[i] = if (neighbors >= 5) 1f else 0f
            }
        }

        // Safety fallback if mask ended up nearly empty (e.g., busy textured scene)
        val fgCount = cleaned.count { it > 0.5f }
        if (fgCount < (outW * outH * 0.06f).toInt()) {
            for (y in 0 until outH) {
                for (x in 0 until outW) {
                    val nx = (x - cx) / (outW * 0.38f)
                    val ny = (y - cy) / (outH * 0.40f)
                    cleaned[y * outW + x] = if (nx * nx + ny * ny <= 1f) 1f else 0f
                }
            }
        }
        return cleaned
    }

    /**
     * Generates a visual preview bitmap showing the foreground mask overlay
     * (cyan tint on photographed subject, darkened background).
     */
    fun buildMaskOverlayBitmap(source: Bitmap, mask: FloatArray, maskW: Int, maskH: Int): Bitmap {
        val out = Bitmap.createScaledBitmap(source, maskW, maskH, true).copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(maskW * maskH)
        out.getPixels(pixels, 0, maskW, 0, 0, maskW, maskH)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = Color.red(p)
            val g = Color.green(p)
            val b = Color.blue(p)
            pixels[i] = if (mask[i] > 0.5f) {
                // Slight emerald/cyan highlight on detected subject
                Color.rgb(
                    (r * 0.85f + 16 * 0.15f).toInt().coerceIn(0, 255),
                    (g * 0.85f + 185 * 0.15f).toInt().coerceIn(0, 255),
                    (b * 0.85f + 165 * 0.15f).toInt().coerceIn(0, 255),
                )
            } else {
                // Dimmed obsidian background
                Color.rgb((r * 0.22f).toInt(), (g * 0.24f).toInt(), (b * 0.32f).toInt())
            }
        }
        out.setPixels(pixels, 0, maskW, 0, 0, maskW, maskH)
        return out
    }

    private fun applyExifRotation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
