package com.example.core.cv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates real shaded photographs of a calibration artifact (an asymmetric ceramic-metal
 * amphora/bust totem with surface texture markings) saved as PNG files on disk.
 * Used ONLY when the user explicitly taps "Load Calibration Sample" so the full real
 * CV reconstruction pipeline can be exercised even without gallery photos.
 */
object CalibrationSampleGenerator {

    fun generateSingleSample(context: Context): File {
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val file = File(dir, "calibration_single.png")
        val bmp = renderArtifactView(azimuthDeg = 22f, elevationDeg = 12f, size = 384)
        ImageProcessor.saveBitmapPng(bmp, file)
        bmp.recycle()
        return file
    }

    fun generateMultiViewSamples(context: Context, viewCount: Int = 8): List<File> {
        val dir = File(context.cacheDir, "captures/multi_calibration").apply { mkdirs() }
        return (0 until viewCount).map { i ->
            val az = i * (360f / viewCount)
            val elev = if (i % 2 == 0) 14f else 4f
            val file = File(dir, "calib_view_${i.toString().padStart(2, '0')}.png")
            val bmp = renderArtifactView(azimuthDeg = az, elevationDeg = elev, size = 320)
            ImageProcessor.saveBitmapPng(bmp, file)
            bmp.recycle()
            file
        }
    }

    private fun renderArtifactView(azimuthDeg: Float, elevationDeg: Float, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        val az = Math.toRadians(azimuthDeg.toDouble())
        val el = Math.toRadians(elevationDeg.toDouble())
        val cosA = cos(az).toFloat(); val sinA = sin(az).toFloat()
        val cosE = cos(el).toFloat(); val sinE = sin(el).toFloat()

        // Background studio backdrop (uniform cool dark slate for crisp segmentation)
        val bgColor = Color.rgb(18, 22, 31)
        pixels.fill(bgColor)

        val lightX = 0.55f; val lightY = 0.65f; val lightZ = 0.52f
        val lightLen = sqrt(lightX * lightX + lightY * lightY + lightZ * lightZ)
        val lx = lightX / lightLen; val ly = lightY / lightLen; val lz = lightZ / lightLen

        for (py in 0 until size) {
            val ny = 1f - (py / (size - 1f)) * 2f // -1..1 up
            for (px in 0 until size) {
                val nx = (px / (size - 1f)) * 2f - 1f // -1..1 right

                // Camera ray in camera space looking along -Z
                val oxC = nx * 1.15f
                val oyC = ny * 1.15f
                val ozC = 2.6f

                // Rotate camera position & ray by elevation (+Y above object looking down) then azimuth
                val ox1 = oxC; val oy1 = oyC * cosE + ozC * sinE; val oz1 = -oyC * sinE + ozC * cosE
                val dx1 = 0f; val dy1 = -sinE; val dz1 = -cosE

                val ox = ox1 * cosA + oz1 * sinA
                val oy = oy1
                val oz = -ox1 * sinA + oz1 * cosA

                val dx = dx1 * cosA + dz1 * sinA
                val dy = dy1
                val dz = -dx1 * sinA + dz1 * cosA

                // Sphere-march signed distance function of our sculpted calibration artifact
                var t = 0.8f
                var hit = false
                var hx = 0f; var hy = 0f; var hz = 0f
                for (step in 0 until 40) {
                    hx = ox + dx * t
                    hy = oy + dy * t
                    hz = oz + dz * t
                    val d = artifactSdf(hx, hy, hz)
                    if (d < 0.008f) {
                        hit = true
                        break
                    }
                    t += max(d, 0.015f)
                    if (t > 4.2f) break
                }

                if (hit) {
                    val eps = 0.012f
                    val gx = artifactSdf(hx + eps, hy, hz) - artifactSdf(hx - eps, hy, hz)
                    val gy = artifactSdf(hx, hy + eps, hz) - artifactSdf(hx, hy - eps, hz)
                    val gz = artifactSdf(hx, hy, hz + eps) - artifactSdf(hx, hy, hz - eps)
                    val gl = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1e-5f)
                    val nmx = gx / gl; val nmy = gy / gl; val nmz = gz / gl

                    val diff = (nmx * lx + nmy * ly + nmz * lz).coerceIn(0f, 1f)
                    val rim = (1f - abs(nmx * dx + nmy * dy + nmz * dz)).coerceIn(0f, 1f)
                    val ambient = 0.24f

                    // Crisp high-contrast geometric marker bands for feature matching
                    val stripe = if (sin(hy * 18f) * sin(Math.atan2(hz.toDouble(), hx.toDouble()).toFloat() * 6f) > 0.2f) 1f else 0f
                    val isGoldBand = abs(hy - 0.12f) < 0.08f || abs(hy + 0.38f) < 0.05f
                    val isFin = hx > 0.26f && abs(hz) < 0.20f

                    val baseR = when {
                        isGoldBand -> 238f
                        isFin -> 62f
                        stripe > 0.5f -> 208f
                        else -> 132f
                    }
                    val baseG = when {
                        isGoldBand -> 165f
                        isFin -> 196f
                        stripe > 0.5f -> 222f
                        else -> 160f
                    }
                    val baseB = when {
                        isGoldBand -> 48f
                        isFin -> 232f
                        stripe > 0.5f -> 238f
                        else -> 186f
                    }

                    val shade = ambient + diff * 0.85f + rim * rim * 0.32f
                    val r = (baseR * shade).toInt().coerceIn(0, 255)
                    val g = (baseG * shade).toInt().coerceIn(0, 255)
                    val b = (baseB * shade).toInt().coerceIn(0, 255)
                    pixels[py * size + px] = Color.rgb(r, g, b)
                }
            }
        }

        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return bmp
    }

    /**
     * Sculpted asymmetric calibration totem (pedestal + ribbed amphora torso + crest + side handle fin)
     * so every camera angle has a distinct silhouette and high-frequency feature points.
     */
    private fun artifactSdf(x: Float, y: Float, z: Float): Float {
        // Main lathe profile radius as a function of height y in [-0.75, 0.75]
        val radial = sqrt(x * x + z * z)
        val profile = 0.28f + 0.18f * cos(y * 3.1f) + 0.08f * sin(y * 7.5f) - (if (y > 0.45f) (y - 0.45f) * 0.65f else 0f)
        val body = max(radial - profile.coerceAtLeast(0.10f), abs(y) - 0.74f)

        // Asymmetric side crest / fin so front/back/left/right silhouettes differ
        val fin = sqrt(max(0f, abs(x - 0.38f) - 0.14f).let { it * it } +
            max(0f, abs(y - 0.12f) - 0.26f).let { it * it } +
            max(0f, abs(z) - 0.09f).let { it * it }) - 0.04f

        // Base plinth disc
        val base = max(radial - 0.48f, abs(y + 0.66f) - 0.09f)

        // Top sphere finial
        val finial = sqrt(x * x + (y - 0.72f) * (y - 0.72f) + z * z) - 0.15f

        return minOf(minOf(body, fin), minOf(base, finial))
    }
}
