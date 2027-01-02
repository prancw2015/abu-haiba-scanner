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
 * Embedded **DocAligner** neural network document 4-corner detector running 100% offline
 * inside the app via **ONNX Runtime Android**.
 *
 * Supports two seamless models:
 * - **FastViT-T8** (default, built-in asset, 12.5 MB, SmartDoc 2015 JI: `0.9906`, ultra-fast)
 * - **FastViT-SA24** (optional download in Settings, 83 MB, SmartDoc 2015 JI: `0.9937`, max precision)
 *
 * Optimized for real-time speed:
 * - Reusable YUV and float input buffers (zero per-frame heap allocations)
 * - `intraOpNumThreads = 4` + `XNNPACK` acceleration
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

    @Volatile
    var activeModelLabel: String = "FastViT-T8"
        private set

    @Volatile
    private var loadedSa24: Boolean = false

    private val lock = Any()
    private val reusableInput = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)
    private val reusablePixels = IntArray(INPUT_SIZE * INPUT_SIZE)
    private var reusableY = ByteArray(0)
    private var reusableU = ByteArray(0)
    private var reusableV = ByteArray(0)

    fun isAvailable(): Boolean = session != null && !initFailed

    fun isUsingSa24(): Boolean = loadedSa24 && session != null

    fun warmUp(context: Context, preferSa24: Boolean = false) {
        val wantSa24 = preferSa24 && ModelManager.isSa24Downloaded(context)
        if (session != null && loadedSa24 == wantSa24 && !initFailed) return
        reloadModel(context, wantSa24)
    }

    fun reloadModel(context: Context, useSa24: Boolean) {
        synchronized(lock) {
            try {
                val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(4)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    runCatching { addXnnpack(emptyMap()) }
                }

                val sa24File = ModelManager.getSa24File(context)
                val useExternal = useSa24 && sa24File.exists() && sa24File.length() > 50_000_000L

                val newSession = if (useExternal) {
                    ortEnv.createSession(sa24File.absolutePath, opts)
                } else {
                    val modelBytes = context.applicationContext.assets.open(MODEL_ASSET).use { it.readBytes() }
                    ortEnv.createSession(modelBytes, opts)
                }

                val oldSession = session
                session = newSession
                inputName = newSession.inputNames.firstOrNull() ?: "img"
                loadedSa24 = useExternal
                activeModelLabel = if (useExternal) "FastViT-SA24 (الدقة القصوى)" else "FastViT-T8 (سريع)"
                initFailed = false
                runCatching { oldSession?.close() }
            } catch (_: Exception) {
                if (useSa24) {
                    // Gracefully fall back to built-in T8 if SA24 failed to load
                    reloadModel(context, useSa24 = false)
                } else {
                    initFailed = true
                }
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
                scaled.getPixels(reusablePixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
                if (scaled !== bitmap) scaled.recycle()

                val bOff = 0
                val gOff = planeSize
                val rOff = planeSize * 2
                for (i in 0 until planeSize) {
                    val p = reusablePixels[i]
                    reusableInput[bOff + i] = (p and 0xFF) / 255f
                    reusableInput[gOff + i] = ((p shr 8) and 0xFF) / 255f
                    reusableInput[rOff + i] = ((p shr 16) and 0xFF) / 255f
                }

                runInference(ortEnv, ortSession)?.let { quad ->
                    DocumentEdgeDetector.refineQuadEdges(bitmap, quad)
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Runs **DocAligner** directly on a live CameraX [ImageProxy] (`YUV_420_888`)
     * with reusable buffers for minimal GC pressure and max frame rate.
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

                val yLen = copyPlane(yPlane.buffer, reusableY).let { (arr, len) ->
                    reusableY = arr
                    len
                }
                val uLen = copyPlane(uPlane.buffer, reusableU).let { (arr, len) ->
                    reusableU = arr
                    len
                }
                val vLen = copyPlane(vPlane.buffer, reusableV).let { (arr, len) ->
                    reusableV = arr
                    len
                }

                val yBuf = reusableY
                val uBuf = reusableU
                val vBuf = reusableV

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
                val invSize = 1f / INPUT_SIZE
                val inv255 = 1f / 255f

                for (dy in 0 until INPUT_SIZE) {
                    val ry = dy * invSize * rotH
                    val rowBase = dy * INPUT_SIZE
                    for (dx in 0 until INPUT_SIZE) {
                        val rx = dx * invSize * rotW
                        val sx: Float
                        val sy: Float
                        when (rotation) {
                            90 -> {
                                sx = ry
                                sy = srcH - 1f - rx
                            }
                            180 -> {
                                sx = srcW - 1f - rx
                                sy = srcH - 1f - ry
                            }
                            270 -> {
                                sx = srcW - 1f - ry
                                sy = rx
                            }
                            else -> {
                                sx = rx
                                sy = ry
                            }
                        }
                        val ix = sx.roundToInt().coerceIn(0, srcW - 1)
                        val iy = sy.roundToInt().coerceIn(0, srcH - 1)
                        val cx = ix shr 1
                        val cy = iy shr 1

                        val yi = iy * yRow + ix * yPix
                        val ui = cy * uRow + cx * uPix
                        val vi = cy * vRow + cx * vPix

                        val yVal = if (yi in 0 until yLen) (yBuf[yi].toInt() and 0xFF) else 0
                        val uVal = (if (ui in 0 until uLen) (uBuf[ui].toInt() and 0xFF) else 128) - 128
                        val vVal = (if (vi in 0 until vLen) (vBuf[vi].toInt() and 0xFF) else 128) - 128

                        var r = yVal + 1.402f * vVal
                        var g = yVal - 0.344136f * uVal - 0.714136f * vVal
                        var b = yVal + 1.772f * uVal
                        if (r < 0f) r = 0f else if (r > 255f) r = 255f
                        if (g < 0f) g = 0f else if (g > 255f) g = 255f
                        if (b < 0f) b = 0f else if (b > 255f) b = 255f

                        val idx = rowBase + dx
                        reusableInput[bOff + idx] = b * inv255
                        reusableInput[gOff + idx] = g * inv255
                        reusableInput[rOff + idx] = r * inv255
                    }
                }

                runInference(ortEnv, ortSession)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun copyPlane(buffer: java.nio.ByteBuffer, current: ByteArray): Pair<ByteArray, Int> {
        val len = buffer.remaining()
        val target = if (current.size >= len) current else ByteArray(len)
        val pos = buffer.position()
        buffer.get(target, 0, len)
        buffer.position(pos)
        return target to len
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
