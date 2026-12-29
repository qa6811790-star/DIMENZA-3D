package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.aiengine.LocalAiRuntime
import com.example.aiengine.ModelCompatibilityStatus
import com.example.core.device.DeviceCapabilities
import com.example.core.device.ThermalStateLabel
import com.example.core.geometry.QualityProfile
import com.example.core.geometry.SurfaceOrigin
import com.example.core.reconstruction.SinglePhotoReconstructor
import com.example.core.reconstruction.SinglePhotoSettings
import com.example.depthestimation.DepthMapEngine
import com.example.imageprocessing.ImagePreprocessor
import com.example.imageprocessing.PreprocessingConfig
import com.example.objectdetection.LocalObjectDetector
import com.example.segmentation.ObjectSegmenter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DimenzaModulesTest {

    private fun createTestSubjectBitmap(size: Int = 160): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Bright neutral studio background
        canvas.drawColor(Color.rgb(235, 238, 242))
        // Centered high-contrast dark cyan object
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(28, 120, 148)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.28f, paint)
        // Inner specular highlight
        val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(120, 215, 235)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size * 0.44f, size * 0.44f, size * 0.08f, highlight)
        return bmp
    }

    private fun fakeCaps(availRamMb: Long = 2048L) = DeviceCapabilities(
        totalRamMb = 4096L,
        availableRamMb = availRamMb,
        maxHeapMb = 512L,
        cpuCores = 8,
        primaryAbi = "arm64-v8a",
        supportsVulkan = true,
        supportsOpenGlEs3 = true,
        supportsNnapi = false,
        thermalState = ThermalStateLabel.NOMINAL,
        recommendedProfile = QualityProfile.BALANCED,
        recommendedBackend = "CPU Multi-Thread",
    )

    @Test
    fun imagePreprocessor_validatesDetectsDuplicatesRotatesAndProcessesCopy() = runBlocking {
        val tempDir = Files.createTempDirectory("dimenza_pre_test").toFile()
        try {
            val f1 = File(tempDir, "a.bin").apply { writeBytes(ByteArray(256) { it.toByte() }) }
            val f2 = File(tempDir, "b.bin").apply { writeBytes(ByteArray(256) { it.toByte() }) }

            val h1 = ImagePreprocessor.computeSha256Short(f1)
            val h2 = ImagePreprocessor.computeSha256Short(f2)
            assertEquals("Identical files must share SHA-256 fingerprint", h1, h2)

            val dupCheck = ImagePreprocessor.validateImageFile(
                width = 640,
                height = 480,
                fileSizeBytes = f2.length(),
                sha256Short = h2,
                seenHashes = setOf(h1),
            )
            assertTrue(dupCheck.isValid)
            assertTrue(dupCheck.warnings.any { it.contains("Duplicate", ignoreCase = true) })

            val invalid = ImagePreprocessor.validateImageFile(0, 0, 0L, "unknown")
            assertFalse(invalid.isValid)

            val rect = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
            rect.eraseColor(Color.rgb(90, 95, 100))
            val rotated = ImagePreprocessor.rotateBitmap(rect, 90)
            assertEquals(80, rotated.width)
            assertEquals(120, rotated.height)

            val src = createTestSubjectBitmap(128)
            val result = ImagePreprocessor.processCopy(
                original = src,
                config = PreprocessingConfig(
                    autoExposure = true,
                    autoWhiteBalance = true,
                    denoiseStrength = 0.25f,
                    sharpenStrength = 0.35f,
                    contrastGain = 1.1f,
                    featureFriendlyBoost = true,
                    maxDimension = 96,
                ),
            )
            assertEquals(96, maxOf(result.processed.width, result.processed.height))
            assertTrue(result.appliedOps.isNotEmpty())
            assertEquals(128, src.width)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun localAiRuntime_inspectsTfliteHeaderCorruptAndMissingFiles() {
        val tempDir = Files.createTempDirectory("dimenza_ai_test").toFile()
        try {
            val missing = LocalAiRuntime.inspectWeightFile(
                filePath = File(tempDir, "missing.tflite").absolutePath,
                expectedRuntime = "TFLite",
                deviceCaps = fakeCaps(),
            )
            assertEquals(ModelCompatibilityStatus.MISSING_WEIGHTS, missing.status)

            val tfliteFile = File(tempDir, "depth.tflite").apply {
                val bytes = ByteArray(128)
                bytes[4] = 'T'.code.toByte()
                bytes[5] = 'F'.code.toByte()
                bytes[6] = 'L'.code.toByte()
                bytes[7] = '3'.code.toByte()
                writeBytes(bytes)
            }
            val validReport = LocalAiRuntime.inspectWeightFile(
                filePath = tfliteFile.absolutePath,
                expectedRuntime = "TFLite",
                deviceCaps = fakeCaps(),
            )
            assertTrue(validReport.formatDetected.contains("TFL3"))
            assertEquals(ModelCompatibilityStatus.WEIGHTS_VALID_RUNTIME_NOT_BUNDLED, validReport.status)
            assertFalse(validReport.tfliteRuntimeLinked)

            val badFile = File(tempDir, "bad.bin").apply { writeBytes(ByteArray(64) { 0x11 }) }
            val badReport = LocalAiRuntime.inspectWeightFile(
                filePath = badFile.absolutePath,
                expectedRuntime = "TFLite",
                deviceCaps = fakeCaps(),
            )
            assertEquals(ModelCompatibilityStatus.INCOMPATIBLE_FILE, badReport.status)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun objectDetectorAndSegmenter_detectBrushCutoutAndPersist() {
        val tempDir = Files.createTempDirectory("dimenza_seg_test").toFile()
        try {
            val src = createTestSubjectBitmap(160)
            val detections = LocalObjectDetector.detectObjects(src)
            assertTrue("Expected at least one detected subject region", detections.isNotEmpty())
            val primary = detections.first()
            assertTrue("Confidence should be positive", primary.confidence > 0f)

            val fallback = LocalObjectDetector.manualFallbackBox()
            assertTrue(fallback.isManual)

            val mask = ObjectSegmenter.segmentWithinRegion(src, primary.bounds, outSize = 64)
            assertTrue("Subject mask should contain foreground pixels", mask.foregroundRatio > 0.08f)

            // Corner background erased -> check Add brush restores pixel, Erase removes center pixel
            val afterAdd = ObjectSegmenter.applyBrushStroke(mask, normX = 0.05f, normY = 0.05f, radiusNorm = 0.08f, isAdd = true)
            assertEquals(1f, afterAdd.values[0], 0.01f)

            val afterErase = ObjectSegmenter.applyBrushStroke(mask, normX = 0.5f, normY = 0.5f, radiusNorm = 0.12f, isAdd = false)
            val centerIdx = (mask.height / 2) * mask.width + (mask.width / 2)
            assertEquals(0f, afterErase.values[centerIdx], 0.01f)

            val smoothed = ObjectSegmenter.smoothMask(mask, passes = 1)
            val refined = ObjectSegmenter.refineEdges(src, smoothed)
            val cutout = ObjectSegmenter.buildTransparentCutoutBitmap(src, refined)
            assertEquals(0, Color.alpha(cutout.getPixel(2, 2)))
            assertEquals(255, Color.alpha(cutout.getPixel(cutout.width / 2, cutout.height / 2)))

            val maskPng = File(tempDir, "mask.png")
            ObjectSegmenter.saveMaskPng(refined, maskPng)
            assertTrue(maskPng.exists() && maskPng.length() > 0L)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun depthMapAndSingleReconstructor_persistAndHonorCustomMask() = runBlocking {
        val tempDir = Files.createTempDirectory("dimenza_depth_test").toFile()
        try {
            val src = createTestSubjectBitmap(160)
            val mask = ObjectSegmenter.segmentWithinRegion(src, null, outSize = 64)
            val depth = DepthMapEngine.estimate(src, mask, depthScale = 0.85f)
            assertTrue("Expected positive mean depth confidence", depth.meanConfidence > 0f)

            val depthFile = File(tempDir, "depth.pfdepth")
            DepthMapEngine.saveDepthMapBinary(depth, depthFile)
            val reloaded = DepthMapEngine.loadDepthMapBinary(depthFile)
            assertNotNull(reloaded)
            assertEquals(depth.width, reloaded!!.width)
            assertEquals(depth.height, reloaded.height)
            assertEquals(depth.meanConfidence, reloaded.meanConfidence, 0.001f)

            val mesh = SinglePhotoReconstructor.reconstruct(
                source = src,
                settings = SinglePhotoSettings(
                    profile = QualityProfile.ECO,
                    depthStrength = 0.8f,
                    closeBackGeometry = true,
                    smoothIterations = 1,
                ),
                texturePngPath = null,
                customMask = mask,
                onProgress = { _, _ -> },
            )
            assertTrue("Mesh must have vertices", mesh.vertexCount > 50)
            assertTrue("Mesh must have triangles", mesh.triangleCount > 50)
            assertTrue(mesh.faceOrigins.any { it == SurfaceOrigin.PHOTOGRAPHED.code })
            assertTrue(mesh.faceOrigins.any { it == SurfaceOrigin.INFERRED_BACK.code })
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
