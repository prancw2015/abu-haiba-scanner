package com.abuhaiba.scanner.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.NormalizedPoint
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Embedded **DocAligner FastViT-T8** (Hybrid Vision Transformer + Conv) neural network
 * document 4-corner detector running 100% offline inside the app via **ONNX Runtime Android**.
 *
 * Model: `assets/docaligner_fastvit_t8.onnx` (12.5 MB, Apache-2.0, SmartDoc 2015 JI: 0.9906)
 * Input: `[1, 3, 256, 256]` float32 BGR normalized `[0..1]`
 * Output: `[1, 4, hmH, hmW]` corner heatmaps (`heatmap`)
 */
object DocAlignerOnnx {

    private const val MODEL_ASSET = "docaligner_fastvit_t8.onnx"
    private const val INPUT_SIZE = 256
    private const val HEATMAP_THRESHOLD = 0.28f

    @Volatile
    private var env: OrtEnvironment? = null

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var inputName: String = "img"

    @Volatile
    private var initFailed: Boolean = false

    private val lock = Any()
    private val reusableInput = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)

    fun isAvailable(): Boolean = session != null && !initFailed

    fun warmUp(context: Context) {
        if (session != null || initFailed) return
        synchronized(lock) {
            if (session != null || initFailed) return
            try {
                val modelBytes = context.applicationContext.assets.open(MODEL_ASSET).use { it.readBytes() }
                val ortEnv = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    runCatching { addXnnpack(emptyMap()) }
                }
                val ortSession = ortEnv.createSession(modelBytes, opts)
                env = ortEnv
                session = ortSession
                inputName = ortSession.inputNames.firstOrNull() ?: "img"
            } catch (_: Exception) {
                initFailed = true
            }
        }
    }

    /**
     * Detects document 4 corners from a still [Bitmap] (used for gallery image imports!).
     * Returns normalized [CropQuad] in `[0..1]` bitmap coordinates, or `null` if no confident document found.
     */
    fun detectFromBitmap(context: Context, bitmap: Bitmap): CropQuad? {
        if (session == null && !initFailed) warmUp(context)
        val ortEnv = env ?: return null
        val ortSession = session ?: return null

        return synchronized(lock) {
            try {
                val scaled = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
                    bitmap
                } else {
                    Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
                }
                val planeSize = INPUT_SIZE * INPUT_SIZE
                val pixels = IntArray(planeSize)
                scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
                if (scaled !== bitmap) scaled.recycle()

                val bOff = 0
                val gOff = planeSize
                val rOff = planeSize * 2
                for (i in 0 until planeSize) {
                    val p = pixels[i]
                    reusableInput[bOff + i] = (p and 0xFF) / 255f
                    reusableInput[gOff + i] = ((p shr 8) and 0xFF) / 255f
                    reusableInput[rOff + i] = ((p shr 16) and 0xFF) / 255f
                }

                runInference(ortEnv, ortSession)
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Runs **DocAligner FastViT-T8** directly on a live CameraX [ImageProxy] (`YUV_420_888`).
     * Returns a normalized [CropQuad] in **rotation-corrected** display orientation `[0..1]`,
     * or `null` if no confident document is detected.
     */
    fun detectFromImageProxy(context: Context, image: ImageProxy): CropQuad? {
        if (session == null && !initFailed) warmUp(context)
        val ortEnv = env ?: return null
        val ortSession = session ?: return null

        return synchronized(lock) {
            try {
                val planes = image.planes
                if (planes.size < 3) return null
                val yPlane = planes[0]
                val uPlane = planes[1]
                val vPlane = planes[2]

                val srcW = image.width
                val srcH = image.height
                if (srcW <= 0 || srcH <= 0) return null

                val rotation = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
                val rotW = if (rotation == 90 || rotation == 270) srcH else srcW
                val rotH = if (rotation == 90 || rotation == 270) srcW else srcH

                val yBytes = ByteArray(yPlane.buffer.remaining()).also {
                    val p = yPlane.buffer.position()
                    yPlane.buffer.get(it)
                    yPlane.buffer.position(p)
                }
                val uBytes = ByteArray(uPlane.buffer.remaining()).also {
                    val p = uPlane.buffer.position()
                    uPlane.buffer.get(it)
                    uPlane.buffer.position(p)
                }
                val vBytes = ByteArray(vPlane.buffer.remaining()).also {
                    val p = vPlane.buffer.position()
                    vPlane.buffer.get(it)
                    vPlane.buffer.position(p)
                }

                val yRow = yPlane.rowStride
                val yPix = yPlane.pixelStride
                val uRow = uPlane.rowStride
                val uPix = uPlane.pixelStride
                val vRow = vPlane.rowStride
                val vPix = vPlane.pixelStride

                val planeSize = INPUT_SIZE * INPUT_SIZE
                val bOff = 0
                val gOff = planeSize
                val rOff = planeSize * 2

                for (dy in 0 until INPUT_SIZE) {
                    val ry = (dy.toFloat() / INPUT_SIZE) * rotH
                    val rowBase = dy * INPUT_SIZE
                    for (dx in 0 until INPUT_SIZE) {
                        val rx = (dx.toFloat() / INPUT_SIZE) * rotW
                        val (sx, sy) = when (rotation) {
                            90 -> ry to (srcH - 1f - rx)
                            180 -> (srcW - 1f - rx) to (srcH - 1f - ry)
                            270 -> (srcW - 1f - ry) to rx
                            else -> rx to ry
                        }
                        val ix = sx.roundToInt().coerceIn(0, srcW - 1)
                        val iy = sy.roundToInt().coerceIn(0, srcH - 1)
                        val cx = ix / 2
                        val cy = iy / 2

                        val yi = iy * yRow + ix * yPix
                        val ui = cy * uRow + cx * uPix
                        val vi = cy * vRow + cx * vPix

                        val yVal = if (yi in yBytes.indices) (yBytes[yi].toInt() and 0xFF) else 0
                        val uVal = (if (ui in uBytes.indices) (uBytes[ui].toInt() and 0xFF) else 128) - 128
                        val vVal = (if (vi in vBytes.indices) (vBytes[vi].toInt() and 0xFF) else 128) - 128

                        val r = (yVal + 1.402f * vVal).coerceIn(0f, 255f)
                        val g = (yVal - 0.344136f * uVal - 0.714136f * vVal).coerceIn(0f, 255f)
                        val b = (yVal + 1.772f * uVal).coerceIn(0f, 255f)

                        val idx = rowBase + dx
                        reusableInput[bOff + idx] = b / 255f
                        reusableInput[gOff + idx] = g / 255f
                        reusableInput[rOff + idx] = r / 255f
                    }
                }

                runInference(ortEnv, ortSession)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun runInference(ortEnv: OrtEnvironment, ortSession: OrtSession): CropQuad? {
        val shape = longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(reusableInput), shape).use { tensor ->
            ortSession.run(mapOf(inputName to tensor)).use { results ->
                val outTensor = results.get(0) as? OnnxTensor ?: return null
                val outShape = outTensor.info.shape
                if (outShape.size != 4 || outShape[1] < 4L) return null
                val hmH = outShape[2].toInt()
                val hmW = outShape[3].toInt()
                val fb = outTensor.floatBuffer
                val raw = FloatArray(fb.remaining())
                fb.get(raw)

                val pts = ArrayList<NormalizedPoint>(4)
                val hmSize = hmH * hmW

                for (c in 0 until 4) {
                    val offset = c * hmSize
                    var maxVal = 0f
                    for (i in 0 until hmSize) {
                        val v = raw[offset + i]
                        if (v > maxVal) maxVal = v
                    }
                    if (maxVal < HEATMAP_THRESHOLD) return null

                    val thresh = max(HEATMAP_THRESHOLD, maxVal * 0.45f)
                    var sumX = 0f
                    var sumY = 0f
                    var sumW = 0f
                    for (hy in 0 until hmH) {
                        val rBase = offset + hy * hmW
                        for (hx in 0 until hmW) {
                            val v = raw[rBase + hx]
                            if (v >= thresh) {
                                sumX += hx * v
                                sumY += hy * v
                                sumW += v
                            }
                        }
                    }
                    if (sumW <= 1e-4f) return null
                    val nx = ((sumX / sumW) / max(1, hmW - 1)).coerceIn(0f, 1f)
                    val ny = ((sumY / sumW) / max(1, hmH - 1)).coerceIn(0f, 1f)
                    pts.add(NormalizedPoint(nx, ny))
                }

                val quad = orderCorners(pts)
                return if (isValidQuad(quad)) quad else null
            }
        }
    }

    private fun orderCorners(pts: List<NormalizedPoint>): CropQuad {
        val sortedBySum = pts.sortedBy { it.x + it.y }
        val tl = sortedBySum.first()
        val br = sortedBySum.last()
        val remaining = pts.filter { it !== tl && it !== br }
        val tr = if (remaining.size == 2) {
            if (remaining[0].x - remaining[0].y >= remaining[1].x - remaining[1].y) remaining[0] else remaining[1]
        } else pts[1]
        val bl = if (remaining.size == 2) {
            if (remaining[0] === tr) remaining[1] else remaining[0]
        } else pts[3]
        return CropQuad(topLeft = tl, topRight = tr, bottomRight = br, bottomLeft = bl)
    }

    private fun isValidQuad(q: CropQuad): Boolean {
        val pts = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        var area = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            area += a.x * b.y - b.x * a.y
        }
        area = abs(area) * 0.5f
        if (area < 0.06f || area > 0.97f) return false

        val minSide = min(
            min(dist(q.topLeft, q.topRight), dist(q.bottomLeft, q.bottomRight)),
            min(dist(q.topLeft, q.bottomLeft), dist(q.topRight, q.bottomRight))
        )
        if (minSide < 0.12f) return false

        var pos = 0
        var neg = 0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross > 0.0005f) pos++ else if (cross < -0.0005f) neg++
        }
        return pos == 4 || neg == 4
    }

    private fun dist(a: NormalizedPoint, b: NormalizedPoint): Float =
        hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()
}
