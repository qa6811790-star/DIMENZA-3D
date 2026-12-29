package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.core.cv.CalibrationSampleGenerator
import com.example.core.geometry.MeshData
import com.example.core.geometry.PointCloudPoint
import com.example.core.geometry.QualityProfile
import com.example.core.geometry.SurfaceOrigin
import com.example.core.geometry.Vec3
import com.example.core.reconstruction.MultiPhotoReconstructor
import com.example.core.reconstruction.MultiPhotoSettings
import com.example.depthestimation.DepthMapEngine
import com.example.geometry.CoordinateSystem
import com.example.geometry.GeometryEngine
import com.example.mesh.MeshGenerator
import com.example.mesh.MeshOptimizer
import com.example.photogrammetry.CameraIntrinsics
import com.example.photogrammetry.CameraPoseEstimator
import com.example.photogrammetry.FeatureMatchingEngine
import com.example.photogrammetry.MatchedPointPair
import com.example.pointcloud.PointCloudEngine
import com.example.segmentation.ObjectSegmenter
import com.example.texture.TextureConfig
import com.example.texture.TextureFormat
import com.example.texture.TextureGenerator
import com.example.uv.UvMapper
import com.example.uv.UvUnwrapMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DimenzaAdvancedPipelineTest {

    private fun buildCubeMeshWithOpenTop(): MeshData {
        // 8 vertices of a unit cube, 5 faces (10 triangles) — top face missing = 4-edge hole!
        val p = floatArrayOf(
            -1f, -1f, -1f,  1f, -1f, -1f,  1f,  1f, -1f, -1f,  1f, -1f,
            -1f, -1f,  1f,  1f, -1f,  1f,  1f,  1f,  1f, -1f,  1f,  1f,
        )
        val idx = intArrayOf(
            // Bottom
            0, 1, 5, 0, 5, 4,
            // Front (+Z)
            4, 5, 6, 4, 6, 7,
            // Back (-Z)
            1, 0, 3, 1, 3, 2,
            // Right (+X)
            5, 1, 2, 5, 2, 6,
            // Left (-X)
            0, 4, 7, 0, 7, 3,
        )
        return MeshData(
            positions = p,
            normals = FloatArray(p.size),
            uvs = FloatArray(16) { 0.5f },
            vertexColors = IntArray(8) { Color.CYAN },
            indices = idx,
            faceOrigins = ByteArray(idx.size / 3) { SurfaceOrigin.PHOTOGRAPHED.code },
        )
    }

    private fun buildTexturedTestImage(shiftX: Float = 0f): Bitmap {
        val w = 220; val h = 220
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(225, 230, 238))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // High-contrast checkerboard-patterned blocks so Harris corners detect reliably
        val colors = intArrayOf(Color.rgb(25, 40, 65), Color.rgb(12, 165, 200), Color.rgb(225, 150, 30), Color.rgb(235, 240, 245))
        for (gy in 0..5) {
            for (gx in 0..5) {
                p.color = colors[(gx + gy * 2) % colors.size]
                val x = 45f + shiftX + gx * 22f
                val y = 45f + gy * 22f
                c.drawRect(x, y, x + 20f, y + 20f, p)
            }
        }
        return bmp
    }

    @Test
    fun step11And12_geometryEngineSubdivisionAndPointCloudSurfaceWork() {
        val cube = buildCubeMeshWithOpenTop()
        val geo = GeometryEngine.fromMeshData(cube)
        assertEquals(8, geo.vertices.size)
        assertEquals(10, geo.faces.size)
        assertTrue(geo.edges.size >= 15)

        val valid = GeometryEngine.validate(geo)
        assertTrue("Expected valid geometry: ${valid.issues}", valid.isValid)

        // Coplanar triangles merge into quads cleanly
        val quads = GeometryEngine.mergeCoplanarTrianglesToQuads(geo)
        assertEquals("5 cube sides should merge into 5 quads", 5, quads.size)

        // Coordinate system round-trip RH_Y_UP -> RH_Z_UP -> RH_Y_UP
        val zUp = GeometryEngine.convertCoordinateSystem(geo, CoordinateSystem.RIGHT_HANDED_Z_UP)
        val back = GeometryEngine.convertCoordinateSystem(zUp, CoordinateSystem.RIGHT_HANDED_Y_UP)
        assertEquals(geo.vertices[2].x, back.vertices[2].x, 1e-4f)
        assertEquals(geo.vertices[2].y, back.vertices[2].y, 1e-4f)
        assertEquals(geo.vertices[2].z, back.vertices[2].z, 1e-4f)

        // Depth map -> Geometry conversion
        val img = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        Canvas(img).apply {
            drawColor(Color.rgb(238, 240, 244))
            drawCircle(48f, 48f, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 125, 160) })
        }
        val mask = ObjectSegmenter.segmentWithinRegion(img, null, outSize = 48)
        val depth = DepthMapEngine.estimate(img, mask)
        val depthGeo = GeometryEngine.fromDepthMap(depth, mask, depthScale = 0.8f, step = 1)
        assertTrue("Expected > 20 depth vertices (got ${depthGeo.vertices.size})", depthGeo.vertices.size > 20)
        assertTrue("Expected > 20 depth faces (got ${depthGeo.faces.size})", depthGeo.faces.size > 20)

        // Step 12: 1-to-4 midpoint subdivision quadruples triangle count
        val sub = MeshGenerator.subdivideMidpoint(cube, smoothAfter = false)
        assertEquals(cube.triangleCount * 4, sub.triangleCount)
        val conn = MeshGenerator.buildVertexConnectivity(sub)
        assertTrue(conn.avgValence > 2.5f)

        // Point cloud -> Surface mesh
        val cloud = listOf(
            PointCloudPoint(Vec3(-0.5f, -0.5f, -0.5f), Color.RED, false),
            PointCloudPoint(Vec3(0.5f, -0.5f, -0.5f), Color.GREEN, false),
            PointCloudPoint(Vec3(0f, 0.5f, 0f), Color.BLUE, false),
            PointCloudPoint(Vec3(0f, 0f, 0.5f), Color.CYAN, true),
        )
        val surf = MeshGenerator.fromPointCloudSurface(cloud, voxelRes = 14, smoothIterations = 1, dilatePasses = 1)
        assertTrue("Expected triangles from point cloud surface", surf.triangleCount > 12)
    }

    @Test
    fun step13And14_textureAtlasAndUvMappingPersistAndDetectOverlaps() {
        val tempDir = Files.createTempDirectory("dimenza_tex_uv_test").toFile()
        try {
            val v1 = buildTexturedTestImage(0f)
            val v2 = buildTexturedTestImage(8f)
            val cube = buildCubeMeshWithOpenTop()

            // Step 13: Single + multi-view atlas generation
            val singleTex = TextureGenerator.generateSingleViewTexture(
                v1, File(tempDir, "single.png"), TextureConfig(resolution = 256, format = TextureFormat.PNG), cube
            )
            assertTrue(File(singleTex.filePath).length() > 0L)

            val atlasTex = TextureGenerator.generateMultiViewAtlas(
                listOf(v1, v2), File(tempDir, "atlas.jpg"), TextureConfig(resolution = 512, format = TextureFormat.JPEG, compressionQuality = 85), cube
            )
            assertTrue(File(atlasTex.filePath).length() > 0L)
            assertNotNull(TextureGenerator.loadTexturePreview(atlasTex.filePath))

            // Step 14: UV unwrap modes, transforms, preview, binary save/load
            val (boxMesh, boxRep) = UvMapper.generateUvMap(cube, UvUnwrapMode.AUTO_BOX)
            assertTrue(boxRep.islandCount >= 1)
            assertEquals(0, boxRep.outOfBoundsVerts)

            val (cylMesh, _) = UvMapper.generateUvMap(cube, UvUnwrapMode.CYLINDRICAL)
            val transformed = UvMapper.transformUvs(cylMesh, scaleU = 0.8f, scaleV = 0.8f, rotationDeg = 25f)
            val uvFile = File(tempDir, "map.pfuv")
            UvMapper.saveUvMapBinary(transformed.uvs, uvFile)
            val loadedUvs = UvMapper.loadUvMapBinary(uvFile)
            assertNotNull(loadedUvs)
            assertEquals(transformed.uvs.size, loadedUvs!!.size)
            assertEquals(transformed.uvs[0], loadedUvs[0], 1e-5f)

            val uvPreview = UvMapper.renderUvLayoutBitmap(boxMesh, size = 192)
            assertEquals(192, uvPreview.width)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun step15_meshOptimizerWeldsDuplicatesAndFillsHoles() {
        val base = buildCubeMeshWithOpenTop()
        // Append a duplicate vertex referencing the same coordinates as vertex 0
        val dupPos = base.positions + floatArrayOf(-1f, -1f, -1f)
        val dupMesh = base.copy(
            positions = dupPos,
            normals = FloatArray(dupPos.size),
            uvs = base.uvs + floatArrayOf(0.5f, 0.5f),
            vertexColors = base.vertexColors + intArrayOf(Color.CYAN),
        )
        val (cleaned, report) = MeshOptimizer.runFullCleanupAndOptimize(dupMesh, weldEpsilon = 1e-3f, fillSmallHoles = true)
        assertTrue("Expected at least 1 duplicate vertex welded", report.duplicatesWelded >= 1)
        assertEquals("Open top cube should detect 1 boundary loop hole", 1, report.holesDetected)
        assertEquals("Open top cube hole should be filled", 1, report.holesFilled)
        assertTrue("Filled mesh should have 4 more triangles than 10", cleaned.triangleCount == 14)
    }

    @Test
    fun step17And18And19_matchingPoseBundleAndPointCloudFilterWork() {
        val tempDir = Files.createTempDirectory("dimenza_sfm_test").toFile()
        try {
            // Step 17: Feature matching across shifted views
            val bmpA = buildTexturedTestImage(0f)
            val bmpB = buildTexturedTestImage(10f)
            val kpsA = FeatureMatchingEngine.extractFeatures(bmpA, maxPoints = 120)
            val kpsB = FeatureMatchingEngine.extractFeatures(bmpB, maxPoints = 120)
            assertTrue("Expected corners detected in textured image", kpsA.size >= 10)
            val pair = FeatureMatchingEngine.matchImagePair(0, kpsA, bmpA.width, bmpA.height, 1, kpsB, bmpB.width, bmpB.height)
            assertTrue("Expected real matched inliers across shifted views", pair.inlierCount >= 4)
            val matchBmp = FeatureMatchingEngine.renderFeatureMatchesBitmap(bmpA, bmpB, pair)
            assertTrue(matchBmp.width > bmpA.width)

            // Step 18: Fundamental/Essential matrix on clean synthetic matches
            val synthMatches = pair.matches.take(12).ifEmpty { emptyList() }
            if (synthMatches.size >= 8) {
                val kA = CameraIntrinsics.estimateFromSize(bmpA.width, bmpA.height)
                val fRes = CameraPoseEstimator.estimateFundamentalAndEssential(synthMatches, kA, kA)
                assertEquals(9, fRes.matrixF.size)
                assertEquals(9, fRes.essentialE.size)
            }

            // Insufficient overlap honestly reports poseEstimated = false
            val (_, okEmpty) = CameraPoseEstimator.estimateCameraPoses(4, emptyList())
            assertTrue("Should not claim epipolar pose success with zero matches", !okEmpty)

            // Step 19: SOR outlier filter removes distant spike + voxel downsample + .pfcloud round-trip
            val cloud = MutableList(30) { i ->
                PointCloudPoint(Vec3((i % 5) * 0.1f, ((i / 5) % 6) * 0.1f, 0f), Color.CYAN, false)
            }
            cloud.add(PointCloudPoint(Vec3(12f, 12f, 12f), Color.RED, true)) // clear outlier spike
            val (filtered, removed) = PointCloudEngine.filterStatisticalOutliers(cloud, kNeighbors = 4, stdMultiplier = 1.5f)
            assertTrue("Expected distant outlier removed", removed >= 1 && filtered.size < cloud.size)

            val down = PointCloudEngine.downsampleVoxelGrid(filtered, voxelSize = 0.25f)
            assertTrue(down.size <= filtered.size)

            val cloudFile = File(tempDir, "cloud.pfcloud")
            PointCloudEngine.savePointCloudBinary(filtered, cloudFile)
            val reloaded = PointCloudEngine.loadPointCloudBinary(cloudFile)
            assertNotNull(reloaded)
            assertEquals(filtered.size, reloaded!!.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun step20_fullMultiPhotoPhotogrammetryPipelineRunsEndToEnd() = runBlocking {
        val tempDir = Files.createTempDirectory("dimenza_p20_test").toFile()
        try {
            val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            val files = CalibrationSampleGenerator.generateMultiViewSamples(ctx, viewCount = 6)
            val bitmaps = files.map { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }
            val analysis = MultiPhotoReconstructor.analyzePhotoSet(bitmaps)
            assertEquals(6, analysis.photoCount)
            assertEquals(6, analysis.detailedPairs.size)

            val atlasFile = File(tempDir, "atlas.png")
            val mesh = MultiPhotoReconstructor.reconstruct(
                bitmaps = bitmaps,
                settings = MultiPhotoSettings(
                    profile = QualityProfile.ECO,
                    smoothIterations = 1,
                    optimizeMesh = false,
                    generateTextureAtlas = true,
                ),
                atlasPngOutput = { bmp ->
                    java.io.FileOutputStream(atlasFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                    atlasFile.absolutePath
                },
                onProgress = { _, _ -> },
            )
            assertTrue("Photogrammetry should produce vertices", mesh.vertexCount > 24)
            assertTrue("Photogrammetry should produce triangles", mesh.triangleCount > 24)
            assertTrue("Camera poses should match input count", mesh.cameraPoses.size == 6)
            assertTrue("Texture atlas PNG should exist", atlasFile.exists() && atlasFile.length() > 0L)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
