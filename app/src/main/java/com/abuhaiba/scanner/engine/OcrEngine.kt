package com.abuhaiba.scanner.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.abuhaiba.scanner.data.FilterType
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * High-accuracy offline **Tesseract 4** OCR engine tuned for **Arabic (`ara`)** and **English (`eng`)**:
 * - Automatically prefers **`tessdata_best`** (full LSTM floating-point model, much sharper on Arabic script)
 *   when downloaded, and seamlessly falls back to `tessdata_fast`.
 * - Runs **shadow-free Illumination Normalization → Grayscale → Unsharp sharpen → White border padding**
 *   so Tesseract sees crisp ~300 DPI black text on pure white paper.
 * - Uses `OEM_LSTM_ONLY`, `user_defined_dpi = 300`, `preserve_interword_spaces = 1`, and smart
 *   `PSM_SINGLE_BLOCK` fallback when `PSM_AUTO` misses lines.
 */
object OcrEngine {

    suspend fun recognizeFile(
        context: Context,
        imageFile: File,
        languages: String = "ara"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!ModelManager.isOcrDownloaded(context)) {
            return@withContext Result.failure(IllegalStateException("NEEDS_DOWNLOAD"))
        }
        val raw = BitmapFactory.decodeFile(imageFile.absolutePath)
            ?: return@withContext Result.failure(IllegalStateException("تعذر قراءة صورة الصفحة"))
        try {
            recognizeBitmap(context, raw, languages)
        } finally {
            raw.recycle()
        }
    }

    suspend fun recognizeBitmap(
        context: Context,
        source: Bitmap,
        languages: String = "ara"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!ModelManager.isOcrDownloaded(context)) {
            return@withContext Result.failure(IllegalStateException("NEEDS_DOWNLOAD"))
        }
        var api: TessBaseAPI? = null
        var prep: Bitmap? = null
        try {
            val tessRoot = if (ModelManager.isOcrBestDownloaded(context)) {
                ModelManager.getTessBestRootDir(context)
            } else {
                ModelManager.getTessRootDir(context)
            }

            prep = preprocessForArabicOcr(source)

            api = TessBaseAPI().apply {
                val ok = init(tessRoot.absolutePath, languages, TessBaseAPI.OEM_LSTM_ONLY)
                if (!ok) {
                    return@withContext Result.failure(IllegalStateException("تعذر تهيئة محرك OCR"))
                }
                setVariable("user_defined_dpi", "300")
                setVariable("preserve_interword_spaces", "1")
                pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                setImage(prep)
            }

            var text = cleanOcrText(api.utF8Text.orEmpty())
            // Fallback to single-block segmentation if PSM_AUTO dropped text on dense Arabic pages
            if (text.length < 15) {
                api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                api.setImage(prep)
                val retry = cleanOcrText(api.utF8Text.orEmpty())
                if (retry.length > text.length) text = retry
            }

            Result.success(text)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر استخراج النص: ${e.localizedMessage ?: "خطأ غير متوقع"}"))
        } finally {
            runCatching { api?.recycle() }
            if (prep != null && prep !== source) prep.recycle()
        }
    }

    /**
     * Arabic-tuned preprocessing:
     * 1. Target crisp high-res (~1800–2400px long side)
     * 2. Illumination Normalization (removes shadows & gray paper)
     * 3. Adaptive grayscale contrast + subtle sharpening
     * 4. 28px white border padding so edge lines aren't dropped by LSTM
     */
    private fun preprocessForArabicOcr(source: Bitmap): Bitmap {
        val largest = max(source.width, source.height)
        val targetBitmap = when {
            largest > 2400 -> ImageProcessor.downscale(source, 2400)
            largest < 1500 -> {
                val scale = 1800f / largest.coerceAtLeast(1)
                Bitmap.createScaledBitmap(
                    source,
                    (source.width * scale).roundToInt().coerceAtLeast(1),
                    (source.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
            }
            else -> source
        }

        // Shadow-free illumination flattening + sharp contrast
        val flattened = ImageProcessor.applyFilter(
            targetBitmap,
            FilterType.MAGIC_COLOR,
            brightness = 4f,
            contrast = 1.15f,
            saturation = 0f
        )
        if (targetBitmap !== source && targetBitmap !== flattened) targetBitmap.recycle()

        val crisp = ImageProcessor.renderPage(
            source = flattened,
            cropQuad = com.abuhaiba.scanner.data.CropQuad.full(),
            filter = FilterType.GRAYSCALE,
            brightness = 4f,
            contrast = 1.25f,
            rotationDegrees = 0,
            saturation = 0f,
            sharpness = 0.45f
        )
        if (flattened !== source && flattened !== crisp) flattened.recycle()

        // Add clean white margin around edges for Tesseract line detector
        val pad = 28
        val padded = Bitmap.createBitmap(crisp.width + pad * 2, crisp.height + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(crisp, pad.toFloat(), pad.toFloat(), null)
        if (crisp !== source) crisp.recycle()
        return padded
    }

    private fun cleanOcrText(raw: String): String {
        return raw
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
