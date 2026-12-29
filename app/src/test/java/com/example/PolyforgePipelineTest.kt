package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.example.core.cv.CalibrationSampleGenerator
import com.example.core.cv.ImageProcessor
import com.example.core.export.MeshExporter
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.QualityProfile
import com.example.core.reconstruction.MultiPhotoReconstructor
import com.example.core.reconstruction.MultiPhotoSettings
import com.example.core.reconstruction.SinglePhotoReconstructor
import com.example.core.reconstruction.SinglePhotoSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PolyforgePipelineTest {

    private fun createTestSubjectBitmap(size: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(18, 22, 31))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(220, 232, 240)
        canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.30f, paint)
        paint.color = Color.rgb(245, 158, 11)
        canvas.drawRect(size * 0.35f, size * 0.42f, size * 0.65f, size * 0.55f, paint)
        paint.color = Color.rgb(34, 211, 238)
        canvas.drawCircle(size * 0.44f, size * 0.38f, size * 0.06f, paint)
        return bmp
    }

    @Test
    fun `image quality analysis and foreground segmentation work locally`() {
        val bmp = createTestSubjectBitmap(128)
        val quality = ImageProcessor.analyzeQuality(bmp)
        assertEquals(128, quality.width)
        assertEquals(128, quality.height)
        assertTrue("Expected positive sharpness", quality.sharpnessScore > 0f)

        val mask = ImageProcessor.segmentForeground(bmp, 48, 48)
        val fgRatio = mask.count { it > 0.5f }.toFloat() / mask.size
        assertTrue("Foreground mask should cover center object ($fgRatio)", fgRatio in 0.10f..0.75f)
        bmp.recycle()
    }

    @Test
    fun `single photo reconstruction builds closed mesh with photographed and inferred faces`() = runTest {
        val bmp = createTestSubjectBitmap(96)
        val mesh = SinglePhotoReconstructor.reconstruct(
            source = bmp,
            settings = SinglePhotoSettings(profile = QualityProfile.ECO, closeBackGeometry = true, smoothIterations = 1),
            texturePngPath = null,
            onProgress = { _, _ -> },
        )
        val stats = MeshProcessor.computeStats(mesh)
        assertTrue("Expected vertices > 20, got ${stats.vertexCount}", stats.vertexCount > 20)
        assertTrue("Expected triangles > 20, got ${stats.triangleCount}", stats.triangleCount > 20)
        assertTrue("Expected photographed triangles", stats.photographedTriangles > 0)
        assertTrue("Expected inferred back/side triangles", stats.inferredTriangles > 0)

        val smoothed = MeshProcessor.taubinSmooth(mesh, iterations = 1)
        assertEquals(mesh.vertexCount, smoothed.vertexCount)
        val (nonFinite, oob, _) = MeshProcessor.validateIntegrity(smoothed)
        assertEquals(0, nonFinite)
        assertEquals(0, oob)
        bmp.recycle()
    }

    @Test
    fun `multi photo calibration set reconstructs visual hull mesh and exports GLB GLTF OBJ`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val files = CalibrationSampleGenerator.generateMultiViewSamples(context, viewCount = 6)
        assertEquals(6, files.size)
        val bmps = files.mapNotNull { ImageProcessor.decodeScaledBitmap(it, 320) }
        assertEquals(6, bmps.size)

        val analysis = MultiPhotoReconstructor.analyzePhotoSet(bmps)
        assertTrue("Expected keypoints detected", analysis.totalKeypoints > 20)
        assertTrue("Expected coverage >= 75%", analysis.coveragePercent >= 75f)

        val exportDir = File(context.cacheDir, "test_exports").apply { mkdirs() }
        val atlasFile = File(exportDir, "test_atlas.png")
        val mesh = MultiPhotoReconstructor.reconstruct(
            bitmaps = bmps,
            settings = MultiPhotoSettings(profile = QualityProfile.ECO, smoothIterations = 1, optimizeMesh = false),
            atlasPngOutput = { atlas -> ImageProcessor.saveBitmapPng(atlas, atlasFile).absolutePath },
            onProgress = { _, _ -> },
        )
        assertTrue("Expected multi-view triangles > 24 (got ${mesh.triangleCount})", mesh.triangleCount > 24)
        assertEquals(6, mesh.cameraPoses.size)
        assertNotNull(mesh.texturePngPath)

        // Validate all three export formats end-to-end
        for (format in ExportFormat.entries) {
            val report = MeshExporter.exportAndValidate(
                mesh = mesh,
                format = format,
                outputDir = exportDir,
                baseName = "unit_test_${format.extension}",
                includeTextures = true,
            )
            assertTrue("Expected valid ${format.name} export: ${report.issues}", report.isValid)
            assertTrue("Expected header verified for ${format.name}", report.headerVerified)
            assertTrue("Expected non-empty file for ${format.name}", report.fileSizeBytes > 100L)
        }

        // Verify decimation reduces triangle count safely
        val decimated = MeshProcessor.decimate(mesh, 0.55f)
        assertTrue("Expected decimated triangles (${decimated.triangleCount}) <= original (${mesh.triangleCount})", decimated.triangleCount <= mesh.triangleCount)
        assertEquals(0, MeshProcessor.validateIntegrity(decimated).first)

        bmps.forEach { it.recycle() }
        exportDir.deleteRecursively()
    }
}
