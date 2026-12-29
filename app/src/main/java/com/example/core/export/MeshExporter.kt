package com.example.core.export

import android.graphics.Color
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.MeshData
import com.example.core.geometry.MeshProcessor
import com.example.core.geometry.MeshValidationReport
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Spec-compliant offline 3D exporters for GLB (binary glTF 2.0), glTF 2.0 (.gltf + .bin),
 * and Wavefront OBJ (+ .mtl), with post-write file validation before reporting success.
 */
object MeshExporter {

    private const val GLB_MAGIC = 0x46546C67     // "glTF"
    private const val GLB_VERSION = 2
    private const val CHUNK_JSON = 0x4E4F534A    // "JSON"
    private const val CHUNK_BIN = 0x004E4942     // "BIN\0"

    fun estimateExportSizeBytes(
        mesh: MeshData,
        format: ExportFormat,
        includeTextures: Boolean,
    ): Long {
        val vCount = mesh.vertexCount.toLong()
        val tCount = mesh.triangleCount.toLong()
        val texBytes = if (includeTextures && mesh.texturePngPath != null) {
            File(mesh.texturePngPath).let { if (it.exists()) it.length() else 0L }
        } else 0L
        return when (format) {
            ExportFormat.GLB -> (vCount * 36L) + (tCount * 12L) + texBytes + 2048L
            ExportFormat.GLTF -> (vCount * 36L) + (tCount * 12L) + texBytes + 4096L
            ExportFormat.OBJ -> (vCount * 128L) + (tCount * 42L) + texBytes + 512L
        }
    }

    fun exportAndValidate(
        mesh: MeshData,
        format: ExportFormat,
        outputDir: File,
        baseName: String,
        includeTextures: Boolean,
    ): MeshValidationReport {
        outputDir.mkdirs()
        val safeName = baseName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "polyforge_scan" }
        val textureBytes = if (includeTextures && mesh.texturePngPath != null) {
            val f = File(mesh.texturePngPath)
            if (f.exists() && f.length() > 0) f.readBytes() else null
        } else {
            null
        }

        val outFile = when (format) {
            ExportFormat.GLB -> exportGlb(mesh, File(outputDir, "$safeName.glb"), textureBytes)
            ExportFormat.GLTF -> exportGltf(mesh, outputDir, safeName, textureBytes)
            ExportFormat.OBJ -> exportObj(mesh, outputDir, safeName, textureBytes)
        }

        return validateExportedFile(mesh, format, outFile, hasTexture = textureBytes != null)
    }

    private fun exportGlb(mesh: MeshData, outFile: File, textureBytes: ByteArray?): File {
        val (binBytes, gltfJson) = buildGltfPayload(
            mesh = mesh,
            binUri = null,
            embeddedImageBytes = textureBytes,
            externalImageName = null,
        )
        val jsonRaw = gltfJson.toString().toByteArray(StandardCharsets.UTF_8)
        val jsonPadLen = (4 - (jsonRaw.size % 4)) % 4
        val jsonChunkLen = jsonRaw.size + jsonPadLen

        val binPadLen = (4 - (binBytes.size % 4)) % 4
        val binChunkLen = binBytes.size + binPadLen

        val totalLen = 12 + 8 + jsonChunkLen + 8 + binChunkLen
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(GLB_MAGIC)
            putInt(GLB_VERSION)
            putInt(totalLen)
        }
        val jsonHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(jsonChunkLen)
            putInt(CHUNK_JSON)
        }
        val binHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(binChunkLen)
            putInt(CHUNK_BIN)
        }

        FileOutputStream(outFile).use { fos ->
            fos.write(header.array())
            fos.write(jsonHeader.array())
            fos.write(jsonRaw)
            repeat(jsonPadLen) { fos.write(0x20) } // Space padding per glTF spec
            fos.write(binHeader.array())
            fos.write(binBytes)
            repeat(binPadLen) { fos.write(0x00) } // Zero padding per glTF spec
        }
        return outFile
    }

    private fun exportGltf(
        mesh: MeshData,
        outputDir: File,
        safeName: String,
        textureBytes: ByteArray?,
    ): File {
        val binFile = File(outputDir, "$safeName.bin")
        val imgName = if (textureBytes != null) "$safeName.png" else null
        if (textureBytes != null && imgName != null) {
            File(outputDir, imgName).writeBytes(textureBytes)
        }
        val (binBytes, gltfJson) = buildGltfPayload(
            mesh = mesh,
            binUri = binFile.name,
            embeddedImageBytes = null,
            externalImageName = imgName,
        )
        binFile.writeBytes(binBytes)
        val gltfFile = File(outputDir, "$safeName.gltf")
        gltfFile.writeText(gltfJson.toString(2), StandardCharsets.UTF_8)
        return gltfFile
    }

    private fun exportObj(
        mesh: MeshData,
        outputDir: File,
        safeName: String,
        textureBytes: ByteArray?,
    ): File {
        val objFile = File(outputDir, "$safeName.obj")
        val mtlFile = File(outputDir, "$safeName.mtl")
        val imgFile = if (textureBytes != null) File(outputDir, "$safeName.png") else null
        if (imgFile != null && textureBytes != null) {
            imgFile.writeBytes(textureBytes)
        }

        mtlFile.writeText(
            buildString {
                appendLine("# Exported by Polyforge Scanner (Offline)")
                appendLine("newmtl polyforge_mat")
                appendLine("Ka 0.25 0.25 0.25")
                appendLine("Kd 0.90 0.92 0.95")
                appendLine("Ks 0.20 0.20 0.20")
                appendLine("Ns 32.0")
                appendLine("d 1.0")
                if (imgFile != null) {
                    appendLine("map_Kd ${imgFile.name}")
                }
            },
            StandardCharsets.UTF_8,
        )

        objFile.bufferedWriter(StandardCharsets.UTF_8).use { w ->
            w.write("# Polyforge Scanner - Offline 3D Reconstruction\n")
            w.write("# Engine: ${mesh.engineLabel}\n")
            w.write("mtllib ${mtlFile.name}\n")
            w.write("o $safeName\n")
            w.write("usemtl polyforge_mat\n")

            val vCount = mesh.vertexCount
            for (v in 0 until vCount) {
                val po = v * 3
                val x = mesh.positions[po]
                val y = mesh.positions[po + 1]
                val z = mesh.positions[po + 2]
                val argb = if (v < mesh.vertexColors.size) mesh.vertexColors[v] else Color.LTGRAY
                val r = Color.red(argb) / 255f
                val g = Color.green(argb) / 255f
                val b = Color.blue(argb) / 255f
                w.write(String.format(java.util.Locale.US, "v %.5f %.5f %.5f %.3f %.3f %.3f\n", x, y, z, r, g, b))
            }
            for (v in 0 until vCount) {
                val to = v * 2
                val u = if (to + 1 < mesh.uvs.size) mesh.uvs[to] else 0f
                val vt = if (to + 1 < mesh.uvs.size) (1f - mesh.uvs[to + 1]) else 0f
                w.write(String.format(java.util.Locale.US, "vt %.5f %.5f\n", u, vt))
            }
            for (v in 0 until vCount) {
                val no = v * 3
                val nx = if (no + 2 < mesh.normals.size) mesh.normals[no] else 0f
                val ny = if (no + 2 < mesh.normals.size) mesh.normals[no + 1] else 1f
                val nz = if (no + 2 < mesh.normals.size) mesh.normals[no + 2] else 0f
                w.write(String.format(java.util.Locale.US, "vn %.5f %.5f %.5f\n", nx, ny, nz))
            }
            for (t in 0 until mesh.triangleCount) {
                val base = t * 3
                val a = mesh.indices[base] + 1
                val b = mesh.indices[base + 1] + 1
                val c = mesh.indices[base + 2] + 1
                w.write("f $a/$a/$a $b/$b/$b $c/$c/$c\n")
            }
        }
        return objFile
    }

    private fun buildGltfPayload(
        mesh: MeshData,
        binUri: String?,
        embeddedImageBytes: ByteArray?,
        externalImageName: String?,
    ): Pair<ByteArray, JSONObject> {
        val baos = ByteArrayOutputStream()
        fun pad4() {
            val pad = (4 - (baos.size() % 4)) % 4
            repeat(pad) { baos.write(0) }
        }

        val vCount = mesh.vertexCount
        val iCount = mesh.indices.size
        val bb = MeshProcessor.computeBoundingBox(mesh.positions)

        // 1. Positions (VEC3 FLOAT)
        val posOffset = baos.size()
        val posBuf = ByteBuffer.allocate(vCount * 12).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until vCount * 3) posBuf.putFloat(mesh.positions[i])
        baos.write(posBuf.array())
        val posLen = posBuf.capacity()
        pad4()

        // 2. Normals (VEC3 FLOAT)
        val normOffset = baos.size()
        val normBuf = ByteBuffer.allocate(vCount * 12).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until vCount * 3) {
            normBuf.putFloat(if (i < mesh.normals.size) mesh.normals[i] else 0f)
        }
        baos.write(normBuf.array())
        val normLen = normBuf.capacity()
        pad4()

        // 3. TexCoords (VEC2 FLOAT)
        val uvOffset = baos.size()
        val uvBuf = ByteBuffer.allocate(vCount * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until vCount * 2) {
            uvBuf.putFloat(if (i < mesh.uvs.size) mesh.uvs[i] else 0f)
        }
        baos.write(uvBuf.array())
        val uvLen = uvBuf.capacity()
        pad4()

        // 4. Vertex colors (VEC4 UNSIGNED_BYTE normalized)
        val colOffset = baos.size()
        val colBuf = ByteBuffer.allocate(vCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in 0 until vCount) {
            val argb = if (v < mesh.vertexColors.size) mesh.vertexColors[v] else Color.LTGRAY
            colBuf.put(Color.red(argb).toByte())
            colBuf.put(Color.green(argb).toByte())
            colBuf.put(Color.blue(argb).toByte())
            colBuf.put(0xFF.toByte())
        }
        baos.write(colBuf.array())
        val colLen = colBuf.capacity()
        pad4()

        // 5. Indices (SCALAR UNSIGNED_INT)
        val idxOffset = baos.size()
        val idxBuf = ByteBuffer.allocate(iCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in mesh.indices) idxBuf.putInt(i)
        baos.write(idxBuf.array())
        val idxLen = idxBuf.capacity()
        pad4()

        // 6. Optional embedded PNG texture inside BIN chunk (for GLB)
        var imgViewIndex: Int? = null
        val bufferViews = JSONArray()

        fun addBufferView(offset: Int, length: Int, target: Int? = null): Int {
            val view = JSONObject()
                .put("buffer", 0)
                .put("byteOffset", offset)
                .put("byteLength", length)
            if (target != null) view.put("target", target)
            val idx = bufferViews.length()
            bufferViews.put(view)
            return idx
        }

        val bvPos = addBufferView(posOffset, posLen, 34962)
        val bvNorm = addBufferView(normOffset, normLen, 34962)
        val bvUv = addBufferView(uvOffset, uvLen, 34962)
        val bvCol = addBufferView(colOffset, colLen, 34962)
        val bvIdx = addBufferView(idxOffset, idxLen, 34963)

        if (embeddedImageBytes != null) {
            val imgOffset = baos.size()
            baos.write(embeddedImageBytes)
            val imgLen = embeddedImageBytes.size
            pad4()
            imgViewIndex = addBufferView(imgOffset, imgLen, null)
        }

        val binBytes = baos.toByteArray()

        val accessors = JSONArray()
            .put(
                JSONObject()
                    .put("bufferView", bvPos)
                    .put("componentType", 5126) // FLOAT
                    .put("count", vCount)
                    .put("type", "VEC3")
                    .put("min", JSONArray().put(bb.min.x).put(bb.min.y).put(bb.min.z))
                    .put("max", JSONArray().put(bb.max.x).put(bb.max.y).put(bb.max.z))
            )
            .put(
                JSONObject()
                    .put("bufferView", bvNorm)
                    .put("componentType", 5126)
                    .put("count", vCount)
                    .put("type", "VEC3")
            )
            .put(
                JSONObject()
                    .put("bufferView", bvUv)
                    .put("componentType", 5126)
                    .put("count", vCount)
                    .put("type", "VEC2")
            )
            .put(
                JSONObject()
                    .put("bufferView", bvCol)
                    .put("componentType", 5121) // UNSIGNED_BYTE
                    .put("normalized", true)
                    .put("count", vCount)
                    .put("type", "VEC4")
            )
            .put(
                JSONObject()
                    .put("bufferView", bvIdx)
                    .put("componentType", 5125) // UNSIGNED_INT
                    .put("count", iCount)
                    .put("type", "SCALAR")
            )

        val pbr = JSONObject()
            .put("metallicFactor", 0.08)
            .put("roughnessFactor", 0.72)

        val root = JSONObject()
            .put(
                "asset",
                JSONObject()
                    .put("version", "2.0")
                    .put("generator", "Polyforge Scanner Offline Engine"),
            )
            .put("scene", 0)
            .put("scenes", JSONArray().put(JSONObject().put("nodes", JSONArray().put(0))))
            .put("nodes", JSONArray().put(JSONObject().put("mesh", 0).put("name", "PolyforgeScan")))
            .put(
                "buffers",
                JSONArray().put(
                    JSONObject().put("byteLength", binBytes.size).apply {
                        if (binUri != null) put("uri", binUri)
                    }
                ),
            )
            .put("bufferViews", bufferViews)
            .put("accessors", accessors)

        if (imgViewIndex != null) {
            root.put(
                "images",
                JSONArray().put(
                    JSONObject()
                        .put("bufferView", imgViewIndex)
                        .put("mimeType", "image/png")
                ),
            )
            root.put("textures", JSONArray().put(JSONObject().put("source", 0)))
            pbr.put("baseColorTexture", JSONObject().put("index", 0))
        } else if (externalImageName != null) {
            root.put("images", JSONArray().put(JSONObject().put("uri", externalImageName)))
            root.put("textures", JSONArray().put(JSONObject().put("source", 0)))
            pbr.put("baseColorTexture", JSONObject().put("index", 0))
        }

        root.put(
            "materials",
            JSONArray().put(
                JSONObject()
                    .put("name", "PolyforgeMaterial")
                    .put("pbrMetallicRoughness", pbr)
                    .put("doubleSided", true)
            ),
        )

        val attrs = JSONObject()
            .put("POSITION", 0)
            .put("NORMAL", 1)
            .put("TEXCOORD_0", 2)
            .put("COLOR_0", 3)

        root.put(
            "meshes",
            JSONArray().put(
                JSONObject()
                    .put("name", "PolyforgeMesh")
                    .put(
                        "primitives",
                        JSONArray().put(
                            JSONObject()
                                .put("attributes", attrs)
                                .put("indices", 4)
                                .put("material", 0)
                        ),
                    )
            ),
        )

        return binBytes to root
    }

    fun validateExportedFile(
        mesh: MeshData,
        format: ExportFormat,
        file: File,
        hasTexture: Boolean,
    ): MeshValidationReport {
        val issues = mutableListOf<String>()
        val (nonFinite, oobIndices, degenerate) = MeshProcessor.validateIntegrity(mesh)
        if (!file.exists() || file.length() == 0L) {
            issues.add("Exported file is missing or empty.")
        }
        if (mesh.vertexCount == 0 || mesh.triangleCount == 0) {
            issues.add("Mesh contains no drawable geometry.")
        }
        if (nonFinite > 0) issues.add("Detected $nonFinite NaN/Inf coordinate values.")
        if (oobIndices > 0) issues.add("Detected $oobIndices out-of-bounds triangle indices.")
        if (degenerate > 0) issues.add("Mesh still contains $degenerate degenerate triangles.")

        var headerVerified = false
        if (file.exists() && file.length() > 0L) {
            headerVerified = when (format) {
                ExportFormat.GLB -> verifyGlbHeader(file, issues)
                ExportFormat.GLTF -> verifyGltfFile(file, issues)
                ExportFormat.OBJ -> verifyObjFile(file, mesh.vertexCount, mesh.triangleCount, issues)
            }
        }

        val isValid = file.exists() && file.length() > 0L && headerVerified && nonFinite == 0 && oobIndices == 0 && mesh.triangleCount > 0

        return MeshValidationReport(
            isValid = isValid,
            format = format,
            filePath = file.absolutePath,
            fileSizeBytes = if (file.exists()) file.length() else 0L,
            vertexCount = mesh.vertexCount,
            triangleCount = mesh.triangleCount,
            hasNormals = mesh.normals.size == mesh.vertexCount * 3,
            hasUvs = mesh.uvs.size == mesh.vertexCount * 2,
            hasEmbeddedOrLinkedTexture = hasTexture,
            nonFiniteCount = nonFinite,
            outOfBoundsIndices = oobIndices,
            degenerateTriangles = degenerate,
            headerVerified = headerVerified,
            issues = issues,
        )
    }

    private fun verifyGlbHeader(file: File, issues: MutableList<String>): Boolean {
        val bytes = file.readBytes()
        if (bytes.size < 20) {
            issues.add("GLB file too short to contain header.")
            return false
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        val version = buf.int
        val declaredLen = buf.int
        val okMagic = magic == GLB_MAGIC
        val okVer = version == GLB_VERSION
        val okLen = declaredLen == bytes.size
        if (!okMagic) issues.add("Invalid GLB magic header.")
        if (!okVer) issues.add("Unexpected glTF version: $version.")
        if (!okLen) issues.add("GLB declared byte length ($declaredLen) != actual (${bytes.size}).")
        return okMagic && okVer && okLen
    }

    private fun verifyGltfFile(file: File, issues: MutableList<String>): Boolean {
        return try {
            val json = JSONObject(file.readText(StandardCharsets.UTF_8))
            val ok = json.has("asset") && json.has("meshes") && json.has("accessors")
            if (!ok) issues.add("glTF JSON missing required asset/meshes/accessors keys.")
            ok
        } catch (t: Throwable) {
            issues.add("glTF JSON parse failure: ${t.message}")
            false
        }
    }

    private fun verifyObjFile(
        file: File,
        expectedVerts: Int,
        expectedTris: Int,
        issues: MutableList<String>,
    ): Boolean {
        var vFound = 0
        var fFound = 0
        file.useLines { lines ->
            for (line in lines) {
                if (line.startsWith("v ")) vFound++
                else if (line.startsWith("f ")) fFound++
            }
        }
        val ok = vFound == expectedVerts && fFound == expectedTris
        if (!ok) issues.add("OBJ counts mismatch (found v=$vFound/$expectedVerts, f=$fFound/$expectedTris).")
        return ok
    }
}
