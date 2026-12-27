package com.abuhaiba.scanner.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Offline **AI Super-Resolution & Denoising** engine powered by
 * **`Real-ESRGAN-General-x4v3`** (~4.9 MB ONNX model) via ONNX Runtime Android.
 *
 * Uses tiled inference (`128×128` patches) to enhance clarity, remove JPEG artifacts/noise,
 * and crisply upscale scanned documents & photos without running out of RAM.
 */
object SuperResolutionOnnx {
    private const val TILE_SIZE = 128
    private const val SCALE = 4
    private const val MAX_OUTPUT_DIM = 2200

    @Volatile
    private var env: OrtEnvironment? = null

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var inputName: String = "input"

    private val lock = Any()

    fun release() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
        }
    }

    private fun ensureSession(context: Context): Pair<OrtEnvironment, OrtSession>? {
        val file = ModelManager.getSrFile(context)
        if (!file.exists() || file.length() < 2_000_000L) return null
        session?.let { s ->
            env?.let { e -> return e to s }
        }
        return synchronized(lock) {
            session?.let { s ->
                env?.let { e -> return@synchronized e to s }
            }
            try {
                val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(4)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    runCatching { addXnnpack(emptyMap()) }
                }
                val ortSession = ortEnv.createSession(file.absolutePath, opts)
                env = ortEnv
                session = ortSession
                inputName = ortSession.inputNames.firstOrNull() ?: "input"
                ortEnv to ortSession
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Enhances & upscales a [Bitmap] using Real-ESRGAN-General-x4v3 ONNX in `128×128` tiles.
     * Downscales very large inputs first so processing completes in a few seconds on mobile CPUs.
     */
    suspend fun enhanceBitmap(
        context: Context,
        source: Bitmap,
        onProgress: ((percent: Float) -> Unit)? = null
    ): Result<Bitmap> = withContext(Dispatchers.Default) {
        if (!ModelManager.isSrDownloaded(context)) {
            return@withContext Result.failure(IllegalStateException("NEEDS_DOWNLOAD"))
        }
        val (ortEnv, ortSession) = ensureSession(context)
            ?: return@withContext Result.failure(IllegalStateException("تعذر تشغيل نموذج رفع الجودة"))

        val work = ImageProcessor.downscale(source, 560)
        try {
            val w = work.width
            val h = work.height
            val outW = w * SCALE
            val outH = h * SCALE
            val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

            val cols = (w + TILE_SIZE - 1) / TILE_SIZE
            val rows = (h + TILE_SIZE - 1) / TILE_SIZE
            val totalTiles = max(1, cols * rows)
            var doneTiles = 0

            val tileInPixels = IntArray(TILE_SIZE * TILE_SIZE)
            val tileInFloat = FloatArray(3 * TILE_SIZE * TILE_SIZE)
            val tileOutSize = TILE_SIZE * SCALE
            val tileOutPixels = IntArray(tileOutSize * tileOutSize)

            synchronized(lock) {
                for (r in 0 until rows) {
                    val y0 = r * TILE_SIZE
                    val th = min(TILE_SIZE, h - y0)
                    for (c in 0 until cols) {
                        val x0 = c * TILE_SIZE
                        val tw = min(TILE_SIZE, w - x0)

                        // Fill padded TILE_SIZE x TILE_SIZE patch (edge-clamp padding prevents dark seams)
                        work.getPixels(tileInPixels, 0, TILE_SIZE, x0, y0, tw, th)
                        val plane = TILE_SIZE * TILE_SIZE
                        for (ty in 0 until TILE_SIZE) {
                            val sy = min(ty, th - 1)
                            val rowBase = ty * TILE_SIZE
                            for (tx in 0 until TILE_SIZE) {
                                val sx = min(tx, tw - 1)
                                val p = tileInPixels[sy * TILE_SIZE + sx]
                                val idx = rowBase + tx
                                tileInFloat[idx] = ((p shr 16) and 0xFF) / 255f
                                tileInFloat[plane + idx] = ((p shr 8) and 0xFF) / 255f
                                tileInFloat[plane * 2 + idx] = (p and 0xFF) / 255f
                            }
                        }

                        val shape = longArrayOf(1, 3, TILE_SIZE.toLong(), TILE_SIZE.toLong())
                        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(tileInFloat), shape).use { tensor ->
                            ortSession.run(mapOf(inputName to tensor)).use { results ->
                                val outTensor = results.get(0) as? OnnxTensor ?: return@use
                                val fb = outTensor.floatBuffer
                                val outPlane = tileOutSize * tileOutSize
                                val raw = FloatArray(fb.remaining())
                                fb.get(raw)
                                val validOutW = tw * SCALE
                                val validOutH = th * SCALE
                                for (oy in 0 until validOutH) {
                                    val oBase = oy * tileOutSize
                                    for (ox in 0 until validOutW) {
                                        val idx = oBase + ox
                                        val rr = (raw[idx] * 255f).roundToInt().coerceIn(0, 255)
                                        val gg = (raw[outPlane + idx] * 255f).roundToInt().coerceIn(0, 255)
                                        val bb = (raw[outPlane * 2 + idx] * 255f).roundToInt().coerceIn(0, 255)
                                        tileOutPixels[idx] = Color.rgb(rr, gg, bb)
                                    }
                                }
                                outBmp.setPixels(tileOutPixels, 0, tileOutSize, x0 * SCALE, y0 * SCALE, validOutW, validOutH)
                            }
                        }

                        doneTiles++
                        val pct = (doneTiles.toFloat() / totalTiles) * 100f
                        onProgress?.invoke(pct)
                    }
                }
            }

            val finalBmp = ImageProcessor.downscale(outBmp, MAX_OUTPUT_DIM)
            if (finalBmp !== outBmp) outBmp.recycle()
            Result.success(finalBmp)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر تحسين الجودة: ${e.localizedMessage ?: "خطأ غير متوقع"}"))
        } finally {
            if (work !== source) work.recycle()
        }
    }
}
