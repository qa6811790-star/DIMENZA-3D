package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.core.cv.CalibrationSampleGenerator
import com.example.core.device.DeviceCapabilityManager
import com.example.core.export.MeshExporter
import com.example.core.export.ShareHelper
import com.example.core.geometry.CameraPose
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.MeshData
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.QualityProfile
import com.example.core.geometry.SurfaceOrigin
import com.example.core.geometry.Vec3
import com.example.mesh.AdvancedMeshOptimizer
import com.example.mesh.OptimizationLevel
import com.example.photogrammetry.DenseReconstructor
import com.example.texture.TextureBakeFormat
import com.example.texture.TextureBaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DimenzaFinalQaTest {

    private fun buildSubdividedCubeSphere(rings: Int = 8, segs: Int = 12): MeshData {
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val cols = ArrayList<Int>()
        val idx = ArrayList<Int>()
        val orig = ArrayList<Byte>()

        for (r in 0..rings) {
            val v = r.toFloat() / rings
            val phi = v * PI.toFloat()
            val y = cos(phi)
            val rad = sin(phi)
            for (s in 0..segs) {
                val u = s.toFloat() / segs
                val theta = u * 2f * PI.toFloat()
                val x = rad * cos(theta)
                val z = rad * sin(theta)
                pos.add(x); pos.add(y); pos.add(z)
                norm.add(x); norm.add(y); norm.add(z)
                uvs.add(u); uvs.add(v)
                cols.add(Color.rgb(90 + (u * 120).toInt(), 130, 180 + (v * 60).toInt()))
            }
        }
        val stride = segs + 1
        for (r in 0 until rings) {
            for (s in 0 until segs) {
                val a = r * stride + s
                val b = a + 1
                val c = (r + 1) * stride + s
                val d = c + 1
                idx.add(a); idx.add(c); idx.add(b)
                orig.add(SurfaceOrigin.PHOTOGRAPHED.code)
                idx.add(b); idx.add(c); idx.add(d)
                orig.add(SurfaceOrigin.PHOTOGRAPHED.code)
            }
        }
        return MeshData(
            positions = pos.toFloatArray(),
            normals = norm.toFloatArray(),
            uvs = uvs.toFloatArray(),
            vertexColors = cols.toIntArray(),
            indices = idx.toIntArray(),
            faceOrigins = orig.toByteArray(),
            engineLabel = "QA Sphere",
        )
    }

    @Test
    fun denseReconstructor_flagsInsufficientViewsHonestly() {
        val singleBmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val result = DenseReconstructor.reconstructDensePointCloud(
            views = listOf(singleBmp),
            cameraPoses = emptyList(),
            sparseCloud = emptyList(),
        )
        assertTrue(result.report.insufficientData)
        assertEquals(0, result.report.consistentPoints)
        assertTrue(result.report.warnings.isNotEmpty())
        singleBmp.recycle()
    }

    @Test
    fun denseReconstructor_runsMvsFusionOnCalibrationViews() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val viewFiles = CalibrationSampleGenerator.generateMultiViewSamples(ctx, viewCount = 4)
        val views = viewFiles.mapNotNull { BitmapFactory.decodeFile(it.absolutePath) }
        val scaledViews = views.map { Bitmap.createScaledBitmap(it, 64, 64, true) }
        val poses = scaledViews.indices.map { i ->
            val az = i * (2f * PI.toFloat() / scaledViews.size)
            val pos = Vec3(sin(az) * 2.5f, 0.35f, cos(az) * 2.5f)
            CameraPose(i, pos, (Vec3(0f, 0f, 0f) - pos).normalized(), i * 90f, 8f, 20)
        }
        val seedSparse = listOf(
            PointCloudPoint(Vec3(0f, 0f, 0f), Color.CYAN, isSparse = true),
            PointCloudPoint(Vec3(0.25f, 0.2f, 0.1f), Color.WHITE, isSparse = true),
            PointCloudPoint(Vec3(-0.25f, -0.2f, 0.1f), Color.WHITE, isSparse = true),
            PointCloudPoint(Vec3(0.1f, -0.2f, -0.25f), Color.WHITE, isSparse = true),
            PointCloudPoint(Vec3(-0.1f, 0.25f, -0.2f), Color.WHITE, isSparse = true),
            PointCloudPoint(Vec3(0.3f, 0.0f, -0.15f), Color.WHITE, isSparse = true),
            PointCloudPoint(Vec3(-0.3f, 0.1f, 0.2f), Color.WHITE, isSparse = true),
            PointCloudPoint(Vec3(0.0f, 0.3f, 0.25f), Color.WHITE, isSparse = true),
        )
        val res = DenseReconstructor.reconstructDensePointCloud(
            views = scaledViews,
            cameraPoses = poses,
            sparseCloud = seedSparse,
            targetResolution = 16,
            depthPlanes = 6,
            maxPointsBudget = 1200,
        )
        assertTrue("Expected candidate patches evaluated", res.report.candidatePoints > 0)
        assertTrue("Expected non-empty point cloud output", res.denseCloud.isNotEmpty())
        assertTrue("Expected honest finite metrics", res.report.meanConsistencyScore.isFinite())
        scaledViews.forEach { it.recycle() }
        views.forEach { it.recycle() }
    }

    @Test
    fun advancedMeshOptimizer_allPresetsProduceValidComparisonReports() {
        val sphere = buildSubdividedCubeSphere(rings = 10, segs = 14)
        for (level in OptimizationLevel.entries) {
            val (opt, report) = AdvancedMeshOptimizer.optimize(sphere, level)
            assertTrue("Preset ${level.label} should keep valid triangles", opt.triangleCount > 0)
            assertEquals(opt.vertexCount * 3, opt.positions.size)
            assertEquals(opt.vertexCount * 3, opt.normals.size)
            assertTrue("BBox delta must be finite", report.boundingBoxDelta.isFinite())
            if (level == OptimizationLevel.AGGRESSIVE) {
                assertTrue(
                    "Aggressive optimization should reduce triangles (${sphere.triangleCount} -> ${opt.triangleCount})",
                    opt.triangleCount < sphere.triangleCount,
                )
            }
        }
    }

    @Test
    fun textureBaker_rasterizesUvAtlasAndWritesValidPng() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val viewFiles = CalibrationSampleGenerator.generateMultiViewSamples(ctx, viewCount = 4)
        val views = viewFiles
            .mapNotNull { BitmapFactory.decodeFile(it.absolutePath) }
            .map { Bitmap.createScaledBitmap(it, 96, 96, true) }
        val poses = views.indices.map { i ->
            val az = i * (2f * PI.toFloat() / views.size)
            val pos = Vec3(sin(az) * 2.5f, 0.35f, cos(az) * 2.5f)
            CameraPose(i, pos, (Vec3(0f, 0f, 0f) - pos).normalized(), i * 90f, 8f, 16)
        }
        val sphere = buildSubdividedCubeSphere(rings = 8, segs = 12)
        val outDir = File(ctx.cacheDir, "qa_bake").apply { mkdirs() }
        val (bmp, report) = TextureBaker.bakeTextureAtlas(
            mesh = sphere,
            sourceViews = views,
            cameraPoses = poses,
            outputDir = outDir,
            baseName = "qa_sphere",
            resolution = 256,
            format = TextureBakeFormat.PNG,
        )
        assertEquals(256, bmp.width)
        assertTrue("Expected positive UV coverage", report.uvCoveragePercent > 20f)
        assertTrue("Expected baked file on disk", File(report.outputFilePath).exists())
        assertTrue("Expected non-empty PNG", report.fileSizeBytes > 512L)
        assertEquals(4, report.viewsBlended)
        bmp.recycle()
        views.forEach { it.recycle() }
        outDir.deleteRecursively()
    }

    @Test
    fun meshExporter_estimatesAndValidatesAllFormats() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val outDir = File(ctx.cacheDir, "qa_exports").apply { mkdirs() }
        val sphere = buildSubdividedCubeSphere(rings = 8, segs = 12)

        for (fmt in ExportFormat.entries) {
            val est = MeshExporter.estimateExportSizeBytes(sphere, fmt, includeTextures = false)
            assertTrue("Estimate for $fmt must be > 0", est > 0L)
            val rep = MeshExporter.exportAndValidate(sphere, fmt, outDir, "qa_model", includeTextures = false)
            assertTrue("Export $fmt must validate: ${rep.issues}", rep.isValid)
            assertTrue("Header verified for $fmt", rep.headerVerified)
            assertEquals(0, rep.nonFiniteCount)
            assertEquals(0, rep.outOfBoundsIndices)
        }
        outDir.deleteRecursively()
    }

    @Test
    fun deviceCapabilitiesAndPolyforgeStatus_workOffline() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val caps = DeviceCapabilityManager(ctx).inspect()
        assertTrue(caps.totalRamMb >= 512L)
        assertTrue(caps.cpuCores >= 1)
        assertTrue(caps.batteryPercent in 1..100)
        assertTrue(caps.recommendedMaxImageDimension(QualityProfile.ULTRA) in 512..1280)

        val status = ShareHelper.detectPolyforgeStatus(ctx, ExportFormat.GLB)
        assertFalse(status.label.isBlank())
    }
}
