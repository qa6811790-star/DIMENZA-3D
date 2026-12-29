package com.example.segmentation

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SegmentationMask(
    val width: Int,
    val height: Int,
    val values: FloatArray, // 0f background .. 1f foreground
) {
    val foregroundRatio: Float
        get() = if (values.isEmpty()) 0f else values.count { it > 0.5f }.toFloat() / values.size

    fun copyMask(): SegmentationMask = SegmentationMask(width, height, values.copyOf())
}

/**
 * Pixel-level foreground segmentation engine connected to the selected object region.
 * Supports adaptive color segmentation, edge refinement, mask smoothing, transparent
 * PNG cutout generation, local mask save/reload, and manual Add/Erase brush correction.
 */
object ObjectSegmenter {

    fun segmentWithinRegion(
        bitmap: Bitmap,
        targetBox: RectF?,
        outSize: Int = 96,
    ): SegmentationMask {
        val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val w = if (aspect >= 1f) outSize else (outSize * aspect).toInt().coerceAtLeast(24)
        val h = if (aspect >= 1f) (outSize / aspect).toInt().coerceAtLeast(24) else outSize
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        // Prototype background color from outer border pixels
        val bR = ArrayList<Int>(w * 2 + h * 2)
        val bG = ArrayList<Int>(w * 2 + h * 2)
        val bB = ArrayList<Int>(w * 2 + h * 2)
        for (x in 0 until w) {
            val top = pixels[x]; val bot = pixels[(h - 1) * w + x]
            bR.add(Color.red(top)); bG.add(Color.green(top)); bB.add(Color.blue(top))
            bR.add(Color.red(bot)); bG.add(Color.green(bot)); bB.add(Color.blue(bot))
        }
        for (y in 1 until h - 1) {
            val l = pixels[y * w]; val r = pixels[y * w + w - 1]
            bR.add(Color.red(l)); bG.add(Color.green(l)); bB.add(Color.blue(l))
            bR.add(Color.red(r)); bG.add(Color.green(r)); bB.add(Color.blue(r))
        }
        val bgR = bR.sorted()[bR.size / 2].toFloat()
        val bgG = bG.sorted()[bG.size / 2].toFloat()
        val bgB = bB.sorted()[bB.size / 2].toFloat()

        var spreadSum = 0f
        for (i in bR.indices) {
            val dr = bR[i] - bgR; val dg = bG[i] - bgG; val db = bB[i] - bgB
            spreadSum += sqrt(dr * dr + dg * dg + db * db)
        }
        val bgSpread = (spreadSum / bR.size.coerceAtLeast(1)).coerceIn(10f, 65f)
        val thresh = (bgSpread * 1.40f).coerceIn(22f, 82f)

        val roi = targetBox ?: RectF(0.05f, 0.05f, 0.95f, 0.95f)
        val roiCx = (roi.left + roi.right) * 0.5f
        val roiCy = (roi.top + roi.bottom) * 0.5f
        val roiRx = max(0.15f, roi.width() * 0.55f)
        val roiRy = max(0.15f, roi.height() * 0.55f)

        val mask = FloatArray(w * h)
        for (y in 0 until h) {
            val ny = y.toFloat() / (h - 1).coerceAtLeast(1)
            for (x in 0 until w) {
                val nx = x.toFloat() / (w - 1).coerceAtLeast(1)
                val i = y * w + x
                val p = pixels[i]
                val dr = Color.red(p) - bgR
                val dg = Color.green(p) - bgG
                val db = Color.blue(p) - bgB
                val dist = sqrt(dr * dr + dg * dg + db * db)

                val insideBox = nx in roi.left..roi.right && ny in roi.top..roi.bottom
                val dEll = sqrt(((nx - roiCx) / roiRx).let { it * it } + ((ny - roiCy) / roiRy).let { it * it })
                val spatialPrior = if (insideBox) (1.2f - dEll * 0.40f).coerceIn(0.55f, 1f) else 0.12f

                val colorConf = ((dist - thresh * 0.52f) / (thresh * 0.65f)).coerceIn(0f, 1f)
                mask[i] = if (colorConf * spatialPrior > 0.34f) 1f else 0f
            }
        }

        val refined = smoothMask(SegmentationMask(w, h, mask))
        return if (refined.foregroundRatio < 0.04f) {
            // Safe fallback ellipse inside the selected region (not a rectangle crop)
            val fallback = FloatArray(w * h)
            for (y in 0 until h) {
                val ny = y.toFloat() / (h - 1).coerceAtLeast(1)
                for (x in 0 until w) {
                    val nx = x.toFloat() / (w - 1).coerceAtLeast(1)
                    val dx = (nx - roiCx) / max(0.12f, roi.width() * 0.44f)
                    val dy = (ny - roiCy) / max(0.12f, roi.height() * 0.44f)
                    fallback[y * w + x] = if (dx * dx + dy * dy <= 1f) 1f else 0f
                }
            }
            SegmentationMask(w, h, fallback)
        } else {
            refined
        }
    }

    /**
     * Morphological majority smoothing pass to remove isolated speckles and fill tiny pinholes.
     */
    fun smoothMask(input: SegmentationMask, passes: Int = 1): SegmentationMask {
        var cur = input.values.copyOf()
        val w = input.width
        val h = input.height
        repeat(passes.coerceIn(1, 3)) {
            val next = cur.copyOf()
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    val i = y * w + x
                    var count = 0
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            if (cur[(y + dy) * w + (x + dx)] > 0.5f) count++
                        }
                    }
                    next[i] = if (count >= 5) 1f else 0f
                }
            }
            cur = next
        }
        return SegmentationMask(w, h, cur)
    }

    /**
     * Snaps uncertain silhouette edge pixels using local luminance similarity to the interior.
     */
    fun refineEdges(source: Bitmap, input: SegmentationMask): SegmentationMask {
        val w = input.width; val h = input.height
        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        val cur = input.values
        val out = cur.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val isEdge = cur[i - 1] != cur[i] || cur[i + 1] != cur[i] || cur[i - w] != cur[i] || cur[i + w] != cur[i]
                if (!isEdge) continue
                val p = pixels[i]
                var fgDist = 0f; var fgN = 0
                var bgDist = 0f; var bgN = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val ni = (y + dy) * w + (x + dx)
                        val np = pixels[ni]
                        val d = abs(Color.red(p) - Color.red(np)) +
                            abs(Color.green(p) - Color.green(np)) +
                            abs(Color.blue(p) - Color.blue(np))
                        if (cur[ni] > 0.5f) {
                            fgDist += d; fgN++
                        } else {
                            bgDist += d; bgN++
                        }
                    }
                }
                if (fgN > 0 && bgN > 0) {
                    out[i] = if ((fgDist / fgN) <= (bgDist / bgN)) 1f else 0f
                }
            }
        }
        return SegmentationMask(w, h, out)
    }

    /**
     * Applies a circular Add (restore foreground) or Erase (remove background) brush dab.
     */
    fun applyBrushStroke(
        mask: SegmentationMask,
        normX: Float,
        normY: Float,
        radiusNorm: Float,
        isAdd: Boolean,
    ): SegmentationMask {
        val w = mask.width; val h = mask.height
        val out = mask.values.copyOf()
        val cx = normX * (w - 1)
        val cy = normY * (h - 1)
        val rPx = max(2f, radiusNorm * min(w, h))
        val rSq = rPx * rPx
        val targetVal = if (isAdd) 1f else 0f

        val minX = max(0, (cx - rPx).toInt())
        val maxX = min(w - 1, (cx + rPx).toInt())
        val minY = max(0, (cy - rPx).toInt())
        val maxY = min(h - 1, (cy + rPx).toInt())

        for (y in minY..maxY) {
            val dy = y - cy
            for (x in minX..maxX) {
                val dx = x - cx
                if (dx * dx + dy * dy <= rSq) {
                    out[y * w + x] = targetVal
                }
            }
        }
        return SegmentationMask(w, h, out)
    }

    /**
     * Resamples a mask cleanly to any target mesh grid size via bilinear nearest thresholding.
     */
    fun resampleMask(mask: SegmentationMask, outW: Int, outH: Int): FloatArray {
        val out = FloatArray(outW * outH)
        for (y in 0 until outH) {
            val sy = ((y.toFloat() / (outH - 1).coerceAtLeast(1)) * (mask.height - 1)).toInt().coerceIn(0, mask.height - 1)
            for (x in 0 until outW) {
                val sx = ((x.toFloat() / (outW - 1).coerceAtLeast(1)) * (mask.width - 1)).toInt().coerceIn(0, mask.width - 1)
                out[y * outW + x] = mask.values[sy * mask.width + sx]
            }
        }
        return out
    }

    /**
     * Produces a true transparent-background ARGB cutout bitmap.
     */
    fun buildTransparentCutoutBitmap(source: Bitmap, mask: SegmentationMask): Bitmap {
        val w = mask.width; val h = mask.height
        val scaled = Bitmap.createScaledBitmap(source, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val alpha = if (mask.values[i] > 0.5f) 255 else 0
            pixels[i] = Color.argb(alpha, Color.red(p), Color.green(p), Color.blue(p))
        }
        scaled.setPixels(pixels, 0, w, 0, 0, w, h)
        return scaled
    }

    fun buildOverlayBitmap(source: Bitmap, mask: SegmentationMask): Bitmap {
        val w = mask.width; val h = mask.height
        val out = Bitmap.createScaledBitmap(source, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
            pixels[i] = if (mask.values[i] > 0.5f) {
                Color.rgb(
                    (r * 0.85f + 22 * 0.15f).toInt().coerceIn(0, 255),
                    (g * 0.85f + 211 * 0.15f).toInt().coerceIn(0, 255),
                    (b * 0.85f + 238 * 0.15f).toInt().coerceIn(0, 255),
                )
            } else {
                Color.rgb((r * 0.22f).toInt(), (g * 0.22f).toInt(), (b * 0.28f).toInt())
            }
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    fun saveMaskPng(mask: SegmentationMask, destFile: File): File {
        destFile.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(mask.width, mask.height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(mask.values.size) { i ->
            val v = if (mask.values[i] > 0.5f) 255 else 0
            Color.rgb(v, v, v)
        }
        bmp.setPixels(pixels, 0, mask.width, 0, 0, mask.width, mask.height)
        FileOutputStream(destFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return destFile
    }
}
