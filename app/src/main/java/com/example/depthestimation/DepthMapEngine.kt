package com.example.depthestimation

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.reconstruction.SinglePhotoReconstructor
import com.example.segmentation.SegmentationMask
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class DepthMapData(
    val width: Int,
    val height: Int,
    val depthValues: FloatArray,      // Normalized 0..1 depth inside mask
    val confidenceValues: FloatArray, // 0..1 confidence (higher in observed center, lower at boundary)
    val engineLabel: String,
    val meanConfidence: Float,
)

/**
 * Local monocular depth map engine with save/reload persistence (.pfdepth binary + PNG preview),
 * edge-preserving depth controls, and per-pixel confidence estimation.
 */
object DepthMapEngine {

    private const val MAGIC = 0x444D5A44 // "DMZD"

    fun estimate(
        source: Bitmap,
        mask: SegmentationMask,
        depthScale: Float = 0.75f,
        engineLabel: String = "Local Geometric Depth v1.0",
    ): DepthMapData {
        val w = mask.width
        val h = mask.height
        val depth = SinglePhotoReconstructor.estimateDepthMap(
            source = source,
            mask = mask.values,
            w = w,
            h = h,
            strength = depthScale,
        )

        var maxD = 0.01f
        for (i in depth.indices) {
            if (mask.values[i] > 0.5f && depth[i] > maxD) maxD = depth[i]
        }
        val normDepth = FloatArray(depth.size) { i ->
            if (mask.values[i] > 0.5f) (depth[i] / maxD).coerceIn(0f, 1f) else 0f
        }

        // Confidence heuristic: highest inside observed foreground center, lower on grazing silhouette edges
        val conf = FloatArray(depth.size)
        var confSum = 0f
        var fgCount = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (mask.values[i] <= 0.5f) continue
                val d = normDepth[i]
                val isBorder = x == 0 || y == 0 || x == w - 1 || y == h - 1 ||
                    mask.values[i - 1] <= 0.5f || mask.values[i + 1] <= 0.5f ||
                    mask.values[i - w] <= 0.5f || mask.values[i + w] <= 0.5f
                val c = (if (isBorder) 0.35f else 0.55f + d * 0.38f).coerceIn(0.20f, 0.92f)
                conf[i] = c
                confSum += c
                fgCount++
            }
        }
        val meanConf = if (fgCount > 0) confSum / fgCount else 0f

        return DepthMapData(
            width = w,
            height = h,
            depthValues = normDepth,
            confidenceValues = conf,
            engineLabel = engineLabel,
            meanConfidence = meanConf,
        )
    }

    fun renderDepthPreviewBitmap(depthMap: DepthMapData, mask: SegmentationMask): Bitmap {
        val w = depthMap.width
        val h = depthMap.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            if (mask.values[i] <= 0.5f) {
                pixels[i] = Color.rgb(11, 14, 20)
            } else {
                val d = depthMap.depthValues[i].coerceIn(0f, 1f)
                val r = (18 + d * d * 210).toInt().coerceIn(0, 255)
                val g = (38 + d * 205).toInt().coerceIn(0, 255)
                val b = (92 + d * 160).toInt().coerceIn(0, 255)
                pixels[i] = Color.rgb(r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }

    fun saveDepthMapBinary(depthMap: DepthMapData, destFile: File): File {
        destFile.parentFile?.mkdirs()
        DataOutputStream(FileOutputStream(destFile)).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(depthMap.width)
            out.writeInt(depthMap.height)
            out.writeUTF(depthMap.engineLabel)
            out.writeFloat(depthMap.meanConfidence)
            depthMap.depthValues.forEach { out.writeFloat(it) }
            depthMap.confidenceValues.forEach { out.writeFloat(it) }
        }
        return destFile
    }

    fun loadDepthMapBinary(file: File): DepthMapData? {
        if (!file.exists()) return null
        return try {
            DataInputStream(FileInputStream(file)).use { input ->
                if (input.readInt() != MAGIC) return null
                val w = input.readInt()
                val h = input.readInt()
                val engine = input.readUTF()
                val meanConf = input.readFloat()
                val count = w * h
                val depths = FloatArray(count) { input.readFloat() }
                val confs = FloatArray(count) { input.readFloat() }
                DepthMapData(w, h, depths, confs, engine, meanConf)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
