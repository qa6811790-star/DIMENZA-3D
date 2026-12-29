package com.example.imageprocessing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class PreprocessingConfig(
    val autoExposure: Boolean = false,
    val autoWhiteBalance: Boolean = false,
    val denoiseStrength: Float = 0.0f,     // 0..1
    val sharpenStrength: Float = 0.2f,     // 0..1
    val contrastGain: Float = 1.0f,        // 0.7..1.5
    val brightnessOffset: Float = 0.0f,    // -0.25..0.25
    val rotationDeg: Int = 0,              // 0, 90, 180, 270
    val featureFriendlyBoost: Boolean = false,
    val maxDimension: Int = 1024,
)

data class ImageFileValidation(
    val isValid: Boolean,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val sha256Short: String,
    val warnings: List<String>,
)

data class PreprocessResult(
    val processed: Bitmap,
    val meanLuminanceBefore: Float,
    val meanLuminanceAfter: Float,
    val appliedOps: List<String>,
)

/**
 * Real offline image preprocessing pipeline.
 * Always preserves the original photograph and processes a working copy with
 * cancellation support, memory-safe sizing, exposure/color correction, denoising,
 * unsharp-mask sharpening, and SHA-256 duplicate fingerprinting.
 */
object ImagePreprocessor {

    fun computeSha256Short(context: Context, uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = stream.read(buf)
                    if (r <= 0) break
                    digest.update(buf, 0, r)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        } catch (_: Throwable) {
            "unknown"
        }
    }

    fun computeSha256Short(file: File): String {
        if (!file.exists()) return "missing"
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val r = stream.read(buf)
                if (r <= 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    fun validateImageFile(
        width: Int,
        height: Int,
        fileSizeBytes: Long,
        sha256Short: String,
        seenHashes: Set<String> = emptySet(),
    ): ImageFileValidation {
        val warnings = mutableListOf<String>()
        var valid = true
        if (width <= 0 || height <= 0) {
            valid = false
            warnings.add("Invalid or corrupted image dimensions.")
        } else if (min(width, height) < 160) {
            warnings.add("Very low resolution (${width}×${height}). Recommend ≥640px.")
        }
        if (fileSizeBytes > 32L * 1024L * 1024L) {
            warnings.add("Large image file (${fileSizeBytes / (1024 * 1024)} MB) — will be downscaled to preserve RAM.")
        }
        if (sha256Short != "unknown" && sha256Short in seenHashes) {
            warnings.add("Duplicate photograph detected (matches an already imported image).")
        }
        return ImageFileValidation(valid, width, height, fileSizeBytes, sha256Short, warnings)
    }

    fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val norm = ((degrees % 360) + 360) % 360
        if (norm == 0) return source.copy(Bitmap.Config.ARGB_8888, false)
        val matrix = Matrix().apply { postRotate(norm.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    suspend fun processCopy(
        original: Bitmap,
        config: PreprocessingConfig,
        onProgress: ((Float) -> Unit)? = null,
    ): PreprocessResult {
        val ops = mutableListOf<String>()
        currentCoroutineContext().ensureActive()

        // 1. Safe resize copy
        val maxSide = max(original.width, original.height).coerceAtLeast(1)
        var working = if (maxSide > config.maxDimension) {
            val scale = config.maxDimension.toFloat() / maxSide
            val tw = (original.width * scale).toInt().coerceAtLeast(32)
            val th = (original.height * scale).toInt().coerceAtLeast(32)
            ops.add("Resized ${original.width}×${original.height} → ${tw}×${th}")
            Bitmap.createScaledBitmap(original, tw, th, true)
        } else {
            original.copy(Bitmap.Config.ARGB_8888, true)
        }

        // 2. Manual rotation
        if (config.rotationDeg % 360 != 0) {
            val rot = rotateBitmap(working, config.rotationDeg)
            if (rot !== working) working.recycle()
            working = rot
            ops.add("Rotated ${config.rotationDeg}°")
        }
        onProgress?.invoke(0.20f)
        currentCoroutineContext().ensureActive()

        val w = working.width
        val h = working.height
        val pixels = IntArray(w * h)
        working.getPixels(pixels, 0, w, 0, 0, w, h)

        var lumSum = 0.0
        var rSum = 0.0; var gSum = 0.0; var bSum = 0.0
        for (p in pixels) {
            val r = Color.red(p)
            val g = Color.green(p)
            val b = Color.blue(p)
            rSum += r; gSum += g; bSum += b
            lumSum += 0.299 * r + 0.587 * g + 0.114 * b
        }
        val count = pixels.size.coerceAtLeast(1)
        val meanLumBefore = (lumSum / count).toFloat()

        // 3. Gray-world white balance gains
        var gainR = 1f; var gainG = 1f; var gainB = 1f
        if (config.autoWhiteBalance) {
            val avgR = (rSum / count).toFloat().coerceAtLeast(1f)
            val avgG = (gSum / count).toFloat().coerceAtLeast(1f)
            val avgB = (bSum / count).toFloat().coerceAtLeast(1f)
            val avgGray = (avgR + avgG + avgB) / 3f
            gainR = (avgGray / avgR).coerceIn(0.75f, 1.35f)
            gainG = (avgGray / avgG).coerceIn(0.75f, 1.35f)
            gainB = (avgGray / avgB).coerceIn(0.75f, 1.35f)
            ops.add("Gray-world color balance")
        }

        // 4. Auto exposure gamma
        val gamma = if (config.autoExposure && meanLumBefore in 8f..248f) {
            val norm = (meanLumBefore / 255f).coerceIn(0.05f, 0.95f)
            val g = (Math.log(0.49) / Math.log(norm.toDouble())).toFloat().coerceIn(0.55f, 1.65f)
            ops.add(String.format("Auto exposure (γ=%.2f)", g))
            g
        } else {
            1f
        }

        val contrast = if (config.featureFriendlyBoost) max(config.contrastGain, 1.18f) else config.contrastGain
        if (config.featureFriendlyBoost) ops.add("Feature-friendly contrast boost")
        if (abs(contrast - 1f) > 0.02f) ops.add(String.format("Contrast %.2fx", contrast))
        if (abs(config.brightnessOffset) > 0.01f) ops.add(String.format("Brightness %+.0f%%", config.brightnessOffset * 100f))

        val bOff = config.brightnessOffset * 255f
        for (i in pixels.indices) {
            val p = pixels[i]
            var r = Color.red(p) * gainR
            var g = Color.green(p) * gainG
            var b = Color.blue(p) * gainB
            if (gamma != 1f) {
                r = (r / 255f).coerceIn(0f, 1f).pow(gamma) * 255f
                g = (g / 255f).coerceIn(0f, 1f).pow(gamma) * 255f
                b = (b / 255f).coerceIn(0f, 1f).pow(gamma) * 255f
            }
            r = (r - 128f) * contrast + 128f + bOff
            g = (g - 128f) * contrast + 128f + bOff
            b = (b - 128f) * contrast + 128f + bOff
            pixels[i] = Color.rgb(
                r.toInt().coerceIn(0, 255),
                g.toInt().coerceIn(0, 255),
                b.toInt().coerceIn(0, 255),
            )
        }
        onProgress?.invoke(0.55f)
        currentCoroutineContext().ensureActive()

        // 5. Edge-preserving noise reduction (3x3 range-weighted blur)
        if (config.denoiseStrength > 0.05f && w >= 4 && h >= 4) {
            val blend = config.denoiseStrength.coerceIn(0f, 1f)
            val src = pixels.copyOf()
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    val idx = y * w + x
                    val c = src[idx]
                    val cr = Color.red(c); val cg = Color.green(c); val cb = Color.blue(c)
                    var sr = 0f; var sg = 0f; var sb = 0f; var sw = 0f
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val np = src[(y + dy) * w + (x + dx)]
                            val nr = Color.red(np); val ng = Color.green(np); val nb = Color.blue(np)
                            val diff = abs(nr - cr) + abs(ng - cg) + abs(nb - cb)
                            val weight = if (diff < 60) 1f else 0.15f
                            sr += nr * weight; sg += ng * weight; sb += nb * weight; sw += weight
                        }
                    }
                    val fr = (cr * (1f - blend) + (sr / sw) * blend).toInt().coerceIn(0, 255)
                    val fg = (cg * (1f - blend) + (sg / sw) * blend).toInt().coerceIn(0, 255)
                    val fb = (cb * (1f - blend) + (sb / sw) * blend).toInt().coerceIn(0, 255)
                    pixels[idx] = Color.rgb(fr, fg, fb)
                }
            }
            ops.add(String.format("Edge-safe denoise %.0f%%", blend * 100f))
        }
        onProgress?.invoke(0.75f)
        currentCoroutineContext().ensureActive()

        // 6. Unsharp-mask sharpening
        val sharpenAmt = if (config.featureFriendlyBoost) max(config.sharpenStrength, 0.35f) else config.sharpenStrength
        if (sharpenAmt > 0.05f && w >= 4 && h >= 4) {
            val k = sharpenAmt.coerceIn(0f, 1.2f)
            val src = pixels.copyOf()
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    val idx = y * w + x
                    val c = src[idx]
                    val l = src[idx - 1]; val r = src[idx + 1]
                    val u = src[idx - w]; val d = src[idx + w]
                    val avgR = (Color.red(l) + Color.red(r) + Color.red(u) + Color.red(d)) * 0.25f
                    val avgG = (Color.green(l) + Color.green(r) + Color.green(u) + Color.green(d)) * 0.25f
                    val avgB = (Color.blue(l) + Color.blue(r) + Color.blue(u) + Color.blue(d)) * 0.25f
                    val nr = (Color.red(c) + k * (Color.red(c) - avgR)).toInt().coerceIn(0, 255)
                    val ng = (Color.green(c) + k * (Color.green(c) - avgG)).toInt().coerceIn(0, 255)
                    val nb = (Color.blue(c) + k * (Color.blue(c) - avgB)).toInt().coerceIn(0, 255)
                    pixels[idx] = Color.rgb(nr, ng, nb)
                }
            }
            ops.add(String.format("Unsharp mask %.0f%%", k * 100f))
        }

        var lumAfterSum = 0.0
        for (p in pixels) {
            lumAfterSum += 0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)
        }
        val meanLumAfter = (lumAfterSum / count).toFloat()

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        if (working !== out && !working.isRecycled) working.recycle()
        onProgress?.invoke(1.0f)

        return PreprocessResult(out, meanLumBefore, meanLumAfter, ops)
    }

    suspend fun batchProcess(
        originals: List<Bitmap>,
        config: PreprocessingConfig,
        onItemProgress: (index: Int, total: Int) -> Unit,
    ): List<PreprocessResult> {
        val results = ArrayList<PreprocessResult>(originals.size)
        originals.forEachIndexed { idx, bmp ->
            currentCoroutineContext().ensureActive()
            onItemProgress(idx, originals.size)
            results.add(processCopy(bmp, config))
        }
        onItemProgress(originals.size, originals.size)
        return results
    }
}
