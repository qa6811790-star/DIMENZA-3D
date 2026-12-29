package com.example.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.core.geometry.MeshData
import com.example.core.geometry.RenderMode
import com.example.core.geometry.SurfaceOrigin
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.MoltenAmber
import com.example.ui.theme.ObsidianBg
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class ViewportCamera(
    val yawDeg: Float = 28f,
    val pitchDeg: Float = 18f,
    val zoom: Float = 1.0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val orthographic: Boolean = false,
    val lightAzimuthDeg: Float = 38f,
    val lightIntensity: Float = 1.0f,
)

/**
 * Interactive software-rasterized 3D viewport built on Compose Canvas so it runs reliably
 * on every Android device, foldable, and emulator without EGL context crashes.
 * Supports orbit, pan, pinch-zoom, studio lighting, wireframe, point-cloud, camera frustums,
 * and Photographed vs Inferred geometry confidence visualization.
 */
@Composable
fun Viewport3DCanvas(
    mesh: MeshData,
    renderMode: RenderMode,
    camera: ViewportCamera,
    onCameraChange: (ViewportCamera) -> Unit,
    showGrid: Boolean = true,
    showAxes: Boolean = true,
    panMode: Boolean = false,
    showCameraFrustums: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // Downsample triangle list softly if ultra-dense to preserve smooth 60fps mobile interaction
    val renderStep = remember(mesh.triangleCount) {
        when {
            mesh.triangleCount > 14_000 -> 3
            mesh.triangleCount > 8_000 -> 2
            else -> 1
        }
    }

    Box(
        modifier = modifier
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF172033), ObsidianBg),
                )
            )
            .pointerInput(panMode, camera) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val nextZoom = (camera.zoom * gestureZoom).coerceIn(0.42f, 3.6f)
                    if (panMode) {
                        onCameraChange(
                            camera.copy(
                                panX = (camera.panX + pan.x).coerceIn(-600f, 600f),
                                panY = (camera.panY + pan.y).coerceIn(-600f, 600f),
                                zoom = nextZoom,
                            )
                        )
                    } else {
                        val nextYaw = (camera.yawDeg + pan.x * 0.42f) % 360f
                        val nextPitch = (camera.pitchDeg + pan.y * 0.35f).coerceIn(-85f, 85f)
                        onCameraChange(
                            camera.copy(
                                yawDeg = nextYaw,
                                pitchDeg = nextPitch,
                                zoom = nextZoom,
                            )
                        )
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val cx = w * 0.5f + camera.panX
            val cy = h * 0.5f + camera.panY
            val baseScale = minOf(w, h) * 0.34f * camera.zoom
            val camDist = 4.6f

            val yaw = camera.yawDeg * (PI / 180.0).toFloat()
            val pitch = camera.pitchDeg * (PI / 180.0).toFloat()
            val cosY = cos(yaw); val sinY = sin(yaw)
            val cosP = cos(pitch); val sinP = sin(pitch)

            fun project(x: Float, y: Float, z: Float, out: FloatArray) {
                val x1 = x * cosY + z * sinY
                val z1 = -x * sinY + z * cosY
                val y2 = y * cosP - z1 * sinP
                val z2 = y * sinP + z1 * cosP
                val projScale = if (camera.orthographic) {
                    1.0f
                } else {
                    camDist / (camDist - z2).coerceAtLeast(0.6f)
                }
                out[0] = cx + x1 * baseScale * projScale
                out[1] = cy - y2 * baseScale * projScale
                out[2] = z2
            }

            val tmpA = FloatArray(3)
            val tmpB = FloatArray(3)

            // 1. Studio floor grid
            if (showGrid) {
                val gridColor = Color(0xFF1F2B40)
                val gridMajor = Color(0xFF2B3B58)
                val yFloor = -1.08f
                for (i in -5..5) {
                    val coord = i * 0.35f
                    val col = if (i == 0) gridMajor else gridColor
                    project(coord, yFloor, -1.75f, tmpA)
                    project(coord, yFloor, 1.75f, tmpB)
                    drawLine(col, Offset(tmpA[0], tmpA[1]), Offset(tmpB[0], tmpB[1]), strokeWidth = if (i == 0) 1.5f else 1f)
                    project(-1.75f, yFloor, coord, tmpA)
                    project(1.75f, yFloor, coord, tmpB)
                    drawLine(col, Offset(tmpA[0], tmpA[1]), Offset(tmpB[0], tmpB[1]), strokeWidth = if (i == 0) 1.5f else 1f)
                }
            }

            // 2. Transform all mesh vertices once
            val vCount = mesh.vertexCount
            val projX = FloatArray(vCount)
            val projY = FloatArray(vCount)
            val projZ = FloatArray(vCount)
            val pos = mesh.positions
            for (v in 0 until vCount) {
                val o = v * 3
                project(pos[o], pos[o + 1], pos[o + 2], tmpA)
                projX[v] = tmpA[0]
                projY[v] = tmpA[1]
                projZ[v] = tmpA[2]
            }

            // 3. Point Cloud Mode (sparse + dense points + estimated camera frustums)
            if (renderMode == RenderMode.POINTS) {
                val pts = mesh.pointCloud
                if (pts.isNotEmpty()) {
                    for (pt in pts) {
                        project(pt.position.x, pt.position.y, pt.position.z, tmpA)
                        val argb = pt.colorArgb
                        val color = if (pt.isSparse) MoltenAmber else Color(
                            AndroidColor.red(argb),
                            AndroidColor.green(argb),
                            AndroidColor.blue(argb),
                        )
                        drawCircle(
                            color = color,
                            radius = if (pt.isSparse) 4.2f else 2.2f,
                            center = Offset(tmpA[0], tmpA[1]),
                        )
                    }
                } else {
                    for (v in 0 until vCount step 2) {
                        val argb = if (v < mesh.vertexColors.size) mesh.vertexColors[v] else 0xFF22D3EE.toInt()
                        drawCircle(
                            color = Color(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb)),
                            radius = 2.4f,
                            center = Offset(projX[v], projY[v]),
                        )
                    }
                }
                // Draw camera pose indicators when available
                for (cam in mesh.cameraPoses) {
                    project(cam.position.x, cam.position.y, cam.position.z, tmpA)
                    val target = cam.position + cam.forward * 0.45f
                    project(target.x, target.y, target.z, tmpB)
                    drawLine(ForgeCyan.copy(alpha = 0.6f), Offset(tmpA[0], tmpA[1]), Offset(tmpB[0], tmpB[1]), strokeWidth = 1.6f)
                    drawCircle(ForgeCyan, radius = 5.5f, center = Offset(tmpA[0], tmpA[1]))
                }
            } else {
                // 4. Triangle Painter-Sorted Rasterization
                val triCount = mesh.triangleCount
                val drawList = ArrayList<Int>(triCount / renderStep + 1)
                val triDepth = FloatArray(triCount)
                val idx = mesh.indices

                for (t in 0 until triCount step renderStep) {
                    val b = t * 3
                    val a = idx[b]; val bIdx = idx[b + 1]; val c = idx[b + 2]
                    if (a !in 0 until vCount || bIdx !in 0 until vCount || c !in 0 until vCount) continue
                    triDepth[t] = (projZ[a] + projZ[bIdx] + projZ[c]) / 3f
                    drawList.add(t)
                }
                drawList.sortBy { triDepth[it] }

                // Key + rim light directions driven by interactive viewport lighting controls
                val lAz = camera.lightAzimuthDeg * (PI / 180.0).toFloat()
                val lx = sin(lAz) * 0.78f; val ly = 0.62f; val lz = cos(lAz) * 0.78f
                val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
                val lxn = lx / lLen; val lyn = ly / lLen; val lzn = lz / lLen
                val lightGain = camera.lightIntensity.coerceIn(0.35f, 1.65f)

                val path = Path()
                val drawSolid = renderMode != RenderMode.WIREFRAME
                val drawWire = renderMode == RenderMode.WIREFRAME || renderMode == RenderMode.SOLID_WIRE
                val colorByConfidence = renderMode == RenderMode.CONFIDENCE
                val normals = mesh.normals
                val colors = mesh.vertexColors

                for (t in drawList) {
                    val b = t * 3
                    val a = idx[b]; val bIdx = idx[b + 1]; val c = idx[b + 2]
                    val ax = projX[a]; val ay = projY[a]
                    val bx = projX[bIdx]; val by = projY[bIdx]
                    val cxp = projX[c]; val cyp = projY[c]

                    path.reset()
                    path.moveTo(ax, ay)
                    path.lineTo(bx, by)
                    path.lineTo(cxp, cyp)
                    path.close()

                    if (drawSolid) {
                        // Rotate averaged vertex normal into view space for studio shading
                        val n0x = (normals[a * 3] + normals[bIdx * 3] + normals[c * 3]) / 3f
                        val n0y = (normals[a * 3 + 1] + normals[bIdx * 3 + 1] + normals[c * 3 + 1]) / 3f
                        val n0z = (normals[a * 3 + 2] + normals[bIdx * 3 + 2] + normals[c * 3 + 2]) / 3f

                        val rx1 = n0x * cosY + n0z * sinY
                        val rz1 = -n0x * sinY + n0z * cosY
                        val ry2 = n0y * cosP - rz1 * sinP
                        val rz2 = n0y * sinP + rz1 * cosP

                        // Flip normal toward camera so double-sided inferred interiors stay legible
                        val sign = if (rz2 < 0f) -1f else 1f
                        val nx = rx1 * sign; val ny = ry2 * sign; val nz = rz2 * sign
                        val diff = (nx * lxn + ny * lyn + nz * lzn).coerceIn(0f, 1f)
                        val rim = (1f - nz.coerceIn(0f, 1f))
                        val shade = ((0.26f + diff * 0.68f * lightGain) + rim * rim * 0.16f).coerceIn(0.18f, 1.25f)

                        val fillColor = if (colorByConfidence) {
                            val origin = if (t < mesh.faceOrigins.size) {
                                SurfaceOrigin.fromCode(mesh.faceOrigins[t])
                            } else {
                                SurfaceOrigin.PHOTOGRAPHED
                            }
                            val base = when (origin) {
                                SurfaceOrigin.PHOTOGRAPHED -> EmeraldVerified
                                SurfaceOrigin.INFERRED_SIDE -> ForgeCyan
                                SurfaceOrigin.INFERRED_BACK -> MoltenAmber
                            }
                            Color(
                                red = (base.red * shade).coerceIn(0f, 1f),
                                green = (base.green * shade).coerceIn(0f, 1f),
                                blue = (base.blue * shade).coerceIn(0f, 1f),
                                alpha = 1f,
                            )
                        } else {
                            val ca = colors[a]; val cb = colors[bIdx]; val cc = colors[c]
                            val r = ((AndroidColor.red(ca) + AndroidColor.red(cb) + AndroidColor.red(cc)) / 3f) / 255f
                            val g = ((AndroidColor.green(ca) + AndroidColor.green(cb) + AndroidColor.green(cc)) / 3f) / 255f
                            val bl = ((AndroidColor.blue(ca) + AndroidColor.blue(cb) + AndroidColor.blue(cc)) / 3f) / 255f
                            Color(
                                red = (r * shade).coerceIn(0f, 1f),
                                green = (g * shade).coerceIn(0f, 1f),
                                blue = (bl * shade).coerceIn(0f, 1f),
                                alpha = 1f,
                            )
                        }
                        drawPath(path = path, color = fillColor)
                    }

                    if (drawWire) {
                        val wireCol = if (renderMode == RenderMode.WIREFRAME) {
                            ForgeCyan.copy(alpha = 0.72f)
                        } else {
                            Color.White.copy(alpha = 0.16f)
                        }
                        drawPath(path = path, color = wireCol, style = Stroke(width = if (renderMode == RenderMode.WIREFRAME) 1.2f else 0.7f))
                    }
                }
            }

            // 4b. Optional Camera Frustums Overlay (visible in any render mode when toggled)
            if (showCameraFrustums && renderMode != RenderMode.POINTS && mesh.cameraPoses.isNotEmpty()) {
                for (cam in mesh.cameraPoses) {
                    project(cam.position.x, cam.position.y, cam.position.z, tmpA)
                    val target = cam.position + cam.forward * 0.55f
                    project(target.x, target.y, target.z, tmpB)
                    drawLine(MoltenAmber.copy(alpha = 0.72f), Offset(tmpA[0], tmpA[1]), Offset(tmpB[0], tmpB[1]), strokeWidth = 1.8f)
                    drawCircle(MoltenAmber, radius = 5.0f, center = Offset(tmpA[0], tmpA[1]))
                }
            }

            // 5. Coordinate Axis Triad gizmo (bottom-left)
            if (showAxes) {
                val originX = 48.dp.toPx()
                val originY = h - 48.dp.toPx()
                val len = 24.dp.toPx()
                fun drawAxis(ax: Float, ay: Float, az: Float, color: Color) {
                    val x1 = ax * cosY + az * sinY
                    val z1 = -ax * sinY + az * cosY
                    val y2 = ay * cosP - z1 * sinP
                    drawLine(
                        color = color,
                        start = Offset(originX, originY),
                        end = Offset(originX + x1 * len, originY - y2 * len),
                        strokeWidth = 3f,
                        cap = StrokeCap.Round,
                    )
                }
                drawAxis(1f, 0f, 0f, Color(0xFFEF4444)) // X
                drawAxis(0f, 1f, 0f, Color(0xFF10B981)) // Y
                drawAxis(0f, 0f, 1f, ForgeCyan)         // Z
            }
        }
    }
}
