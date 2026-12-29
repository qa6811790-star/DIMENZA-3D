package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.example.objectdetection.DetectedObject
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.MoltenAmber

/**
 * Interactive overlay Canvas used in Single Photo Reconstruction for:
 * 1. Viewing & tapping detected object bounding boxes (Object Detection mode).
 * 2. Painting Add / Erase foreground brush corrections directly onto the pixel segmentation mask.
 */
@Composable
fun InteractiveDetectionOverlay(
    sourceBitmap: Bitmap,
    detections: List<DetectedObject>,
    selectedId: Int?,
    onSelectDetection: (DetectedObject) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Image(
            bitmap = sourceBitmap.asImageBitmap(),
            contentDescription = "Detected objects preview",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(detections) {
                    detectTapGestures { offset ->
                        val nx = offset.x / size.width.coerceAtLeast(1)
                        val ny = offset.y / size.height.coerceAtLeast(1)
                        val hit = detections.firstOrNull { d ->
                            nx in d.bounds.left..d.bounds.right && ny in d.bounds.top..d.bounds.bottom
                        }
                        if (hit != null) onSelectDetection(hit)
                    }
                },
        ) {
            detections.forEach { det ->
                val isSel = det.id == selectedId
                val color = if (isSel) ForgeCyan else MoltenAmber.copy(alpha = 0.72f)
                val left = det.bounds.left * size.width
                val top = det.bounds.top * size.height
                val w = det.bounds.width() * size.width
                val h = det.bounds.height() * size.height
                drawRect(
                    color = color.copy(alpha = if (isSel) 0.14f else 0.05f),
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                )
                drawRect(
                    color = color,
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    style = Stroke(width = if (isSel) 3.dp.toPx() else 1.8.dp.toPx()),
                )
            }
        }
    }
}

@Composable
fun BrushMaskEditorCanvas(
    overlayBitmap: Bitmap,
    brushEnabled: Boolean,
    onBrushPoint: (normX: Float, normY: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .pointerInput(brushEnabled) {
                if (brushEnabled) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val nx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ny = (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            onBrushPoint(nx, ny)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ny = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            onBrushPoint(nx, ny)
                        },
                    )
                }
            },
    ) {
        Image(
            bitmap = overlayBitmap.asImageBitmap(),
            contentDescription = "Editable segmentation mask preview",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
