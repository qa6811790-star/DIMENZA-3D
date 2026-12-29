package com.example.core.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.core.geometry.ExportFormat
import java.io.File

/**
 * Secure FileProvider-backed sharing and POLYFORGE 3D ecosystem handoff intents.
 */
object ShareHelper {

    private fun contentUriFor(context: Context, file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
    }

    fun createCameraCaptureUri(context: Context, filename: String): Pair<File, Uri> {
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val file = File(dir, filename)
        return file to contentUriFor(context, file)
    }

    fun shareExportedFile(context: Context, filePath: String, format: ExportFormat): Boolean {
        val file = File(filePath)
        if (!file.exists()) return false
        return try {
            val uri = contentUriFor(context, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(intent, "Share ${format.extension.uppercase()} 3D Model")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Attempts to hand off directly to POLYFORGE 3D via ACTION_VIEW with MIME type;
     * falls back cleanly to system chooser and reports whether a compatible viewer was found.
     */
    fun openInPolyforgeOrViewer(context: Context, filePath: String, format: ExportFormat): Pair<Boolean, String> {
        val file = File(filePath)
        if (!file.exists()) return false to "Exported file not found."
        return try {
            val uri = contentUriFor(context, file)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, format.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("com.polyforge.extra.SOURCE_APP", context.packageName)
            }
            val pm = context.packageManager
            val resolved = pm.queryIntentActivities(viewIntent, 0)
            val polyforgePkg = resolved.firstOrNull {
                it.activityInfo.packageName.contains("polyforge", ignoreCase = true)
            }?.activityInfo?.packageName

            if (polyforgePkg != null) {
                viewIntent.setPackage(polyforgePkg)
                context.startActivity(viewIntent)
                true to "Opening in POLYFORGE 3D…"
            } else if (resolved.isNotEmpty()) {
                context.startActivity(
                    Intent.createChooser(viewIntent, "Open 3D Model With")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true to "POLYFORGE 3D not detected — opened compatible 3D viewer chooser."
            } else {
                // Fall back to Share sheet so user is never stuck in a dead end
                shareExportedFile(context, filePath, format)
                false to "No installed viewer claims ${format.extension.uppercase()} yet — opened Share sheet to send directly to POLYFORGE 3D."
            }
        } catch (_: Throwable) {
            false to "Unable to launch external 3D viewer intent on this device."
        }
    }

    enum class PolyforgeIntegrationStatus(val label: String, val detail: String) {
        POLYFORGE_DETECTED(
            "POLYFORGE 3D Detected",
            "Ready for direct FileProvider content:// handoff.",
        ),
        COMPATIBLE_VIEWER_FOUND(
            "Compatible 3D Viewer Found",
            "POLYFORGE 3D package not detected; another glTF/OBJ viewer can open exports.",
        ),
        NOT_INSTALLED(
            "POLYFORGE 3D Not Installed",
            "Use Share Sheet or Save to Device (SAF) to transfer GLB/OBJ files.",
        ),
    }

    fun detectPolyforgeStatus(context: Context, format: ExportFormat = ExportFormat.GLB): PolyforgeIntegrationStatus {
        return try {
            val pm = context.packageManager
            val probe = Intent(Intent.ACTION_VIEW).apply {
                type = format.mimeType
            }
            val matches = pm.queryIntentActivities(probe, 0)
            val hasPolyforge = matches.any {
                it.activityInfo.packageName.contains("polyforge", ignoreCase = true) &&
                    it.activityInfo.packageName != context.packageName
            }
            when {
                hasPolyforge -> PolyforgeIntegrationStatus.POLYFORGE_DETECTED
                matches.isNotEmpty() -> PolyforgeIntegrationStatus.COMPATIBLE_VIEWER_FOUND
                else -> PolyforgeIntegrationStatus.NOT_INSTALLED
            }
        } catch (_: Throwable) {
            PolyforgeIntegrationStatus.NOT_INSTALLED
        }
    }

    /**
     * Copies an exported local file safely to a user-selected Storage Access Framework URI
     * without requiring broad external storage permissions (Play Policy compliant).
     */
    fun copyExportToSafUri(
        context: Context,
        sourceFilePath: String,
        destUri: Uri,
        format: ExportFormat,
    ): Pair<Boolean, String> {
        val src = File(sourceFilePath)
        if (!src.exists() || src.length() == 0L) {
            return false to "Source export file not found."
        }
        return try {
            val out = context.contentResolver.openOutputStream(destUri)
                ?: return false to "Could not open destination URI for writing."
            out.use { dst ->
                src.inputStream().use { inp -> inp.copyTo(dst) }
            }
            val note = if (format == ExportFormat.OBJ) {
                "Saved OBJ (${src.length() / 1024} KB). Note: companion .mtl/.png remain in app exports — use Share for full bundle transfer."
            } else {
                "Saved ${format.extension.uppercase()} (${src.length() / 1024} KB) to device storage."
            }
            true to note
        } catch (t: Throwable) {
            false to "SAF save failed: ${t.message ?: "unknown error"}"
        }
    }
}
