package com.example.objectdetection

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DetectedObject(
    val id: Int,
    val label: String,              // Honest geometric/saliency label (never hardcoded COCO fake label)
    val bounds: RectF,              // Normalized 0..1 coordinates
    val confidence: Float,          // 0..1 computed from real contrast, edge energy & center saliency
    val areaRatio: Float,           // Fraction of image covered
    val isManual: Boolean = false,
)

/**
 * Real offline multi-object region detector using border-seeded color saliency,
 * Sobel edge energy, and BFS connected-component bounding-box extraction.
 * Transparently identifies salient foreground regions with no hardcoded fake labels.
 */
object LocalObjectDetector {

    fun detectObjects(bitmap: Bitmap, maxObjects: Int = 4): List<DetectedObject> {
        val grid = 64
        val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val w = if (aspect >= 1f) grid else (grid * aspect).toInt().coerceAtLeast(24)
        val h = if (aspect >= 1f) (grid / aspect).toInt().coerceAtLeast(24) else grid
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()

        // 1. Border background color prototype
        val borderR = ArrayList<Int>(w * 2 + h * 2)
        val borderG = ArrayList<Int>(w * 2 + h * 2)
        val borderB = ArrayList<Int>(w * 2 + h * 2)
        for (x in 0 until w) {
            val top = pixels[x]; val bot = pixels[(h - 1) * w + x]
            borderR.add(Color.red(top)); borderG.add(Color.green(top)); borderB.add(Color.blue(top))
            borderR.add(Color.red(bot)); borderG.add(Color.green(bot)); borderB.add(Color.blue(bot))
        }
        for (y in 1 until h - 1) {
            val left = pixels[y * w]; val right = pixels[y * w + w - 1]
            borderR.add(Color.red(left)); borderG.add(Color.green(left)); borderB.add(Color.blue(left))
            borderR.add(Color.red(right)); borderG.add(Color.green(right)); borderB.add(Color.blue(right))
        }
        val bgR = borderR.sorted()[borderR.size / 2].toFloat()
        val bgG = borderG.sorted()[borderG.size / 2].toFloat()
        val bgB = borderB.sorted()[borderB.size / 2].toFloat()

        // 2. Color distance + luminance edge saliency map
        val distArr = FloatArray(w * h)
        val lum = FloatArray(w * h)
        var maxDist = 1f
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
            val dr = r - bgR; val dg = g - bgG; val db = b - bgB
            val d = sqrt(dr * dr + dg * dg + db * db)
            distArr[i] = d
            if (d > maxDist) maxDist = d
        }

        val threshold = max(24f, maxDist * 0.22f)
        val fg = BooleanArray(w * h) { distArr[it] >= threshold }

        // 3. Connected-component extraction
        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()
        val results = mutableListOf<DetectedObject>()
        var nextId = 1

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val start = y * w + x
                if (!fg[start] || visited[start]) continue
                visited[start] = true
                queue.add(start)
                var minX = x; var maxX = x; var minY = y; var maxY = y
                var count = 0
                var distSum = 0f
                var edgeSum = 0f

                while (queue.isNotEmpty()) {
                    val cur = queue.removeFirst()
                    val cx = cur % w; val cy = cur / w
                    count++
                    distSum += distArr[cur]
                    if (cx in 1 until w - 1 && cy in 1 until h - 1) {
                        val gx = abs(lum[cur + 1] - lum[cur - 1])
                        val gy = abs(lum[cur + w] - lum[cur - w])
                        edgeSum += gx + gy
                    }
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    val neighbors = intArrayOf(cur - 1, cur + 1, cur - w, cur + w)
                    for (n in neighbors) {
                        if (n in fg.indices && fg[n] && !visited[n]) {
                            val nx = n % w; val ny = n / w
                            if (abs(nx - cx) + abs(ny - cy) == 1) {
                                visited[n] = true
                                queue.add(n)
                            }
                        }
                    }
                }

                val areaRatio = count.toFloat() / (w * h).toFloat()
                if (areaRatio < 0.025f) continue

                val bw = (maxX - minX + 1).toFloat() / w
                val bh = (maxY - minY + 1).toFloat() / h
                val aspectBox = bw / bh.coerceAtLeast(0.05f)
                val centerX = (minX + maxX) * 0.5f / w
                val centerY = (minY + maxY) * 0.5f / h
                val centerDist = sqrt((centerX - 0.5f) * (centerX - 0.5f) + (centerY - 0.5f) * (centerY - 0.5f))

                val avgContrast = (distSum / count / maxDist).coerceIn(0f, 1f)
                val edgeEnergy = (edgeSum / count / 90f).coerceIn(0f, 1f)
                val centerBonus = (1f - centerDist * 1.4f).coerceIn(0f, 1f)
                val confidence = (avgContrast * 0.45f + edgeEnergy * 0.25f + centerBonus * 0.30f).coerceIn(0.18f, 0.96f)

                val shapeLabel = when {
                    aspectBox > 1.45f -> "Wide Subject"
                    aspectBox < 0.68f -> "Tall Subject"
                    else -> "Compact Subject"
                }

                val pad = 0.02f
                results.add(
                    DetectedObject(
                        id = nextId++,
                        label = shapeLabel,
                        bounds = RectF(
                            (minX.toFloat() / w - pad).coerceIn(0f, 1f),
                            (minY.toFloat() / h - pad).coerceIn(0f, 1f),
                            ((maxX + 1f) / w + pad).coerceIn(0f, 1f),
                            ((maxY + 1f) / h + pad).coerceIn(0f, 1f),
                        ),
                        confidence = confidence,
                        areaRatio = areaRatio,
                    )
                )
            }
        }

        val sorted = results.sortedByDescending { it.areaRatio * 0.6f + it.confidence * 0.4f }.take(maxObjects)
        return if (sorted.isNotEmpty()) {
            sorted.mapIndexed { idx, obj ->
                if (idx == 0) obj.copy(label = "Primary (${obj.label})") else obj
            }
        } else {
            listOf(manualFallbackBox())
        }
    }

    fun manualFallbackBox(): DetectedObject = DetectedObject(
        id = 0,
        label = "Manual Center Region",
        bounds = RectF(0.12f, 0.12f, 0.88f, 0.88f),
        confidence = 0.50f,
        areaRatio = 0.57f,
        isManual = true,
    )
}
