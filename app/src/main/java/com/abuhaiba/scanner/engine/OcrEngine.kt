package com.abuhaiba.scanner.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.abuhaiba.scanner.data.FilterType
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Offline **Tesseract 4** OCR engine supporting **Arabic (`ara`) + English (`eng`)**
 * with zero internet required once the 5.5 MB language files are downloaded.
 */
object OcrEngine {

    /**
     * Extracts text from an image [File] (automatically runs shadow-free preprocessing for better accuracy).
     */
    suspend fun recognizeFile(
        context: Context,
        imageFile: File,
        languages: String = "ara+eng"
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
        languages: String = "ara+eng"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!ModelManager.isOcrDownloaded(context)) {
            return@withContext Result.failure(IllegalStateException("NEEDS_DOWNLOAD"))
        }
        var api: TessBaseAPI? = null
        var prep: Bitmap? = null
        try {
            val scaled = ImageProcessor.downscale(source, 2000)
            // Preprocess with grayscale contrast boost for sharper Tesseract character segmentation
            prep = ImageProcessor.applyFilter(scaled, FilterType.GRAYSCALE, brightness = 6f, contrast = 1.15f)
            if (scaled !== source) scaled.recycle()

            api = TessBaseAPI().apply {
                val ok = init(ModelManager.getTessRootDir(context).absolutePath, languages)
                if (!ok) {
                    return@withContext Result.failure(IllegalStateException("تعذر تهيئة محرك OCR"))
                }
                pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                setImage(prep)
            }
            val text = api.utF8Text?.trim().orEmpty()
            Result.success(text)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر استخراج النص: ${e.localizedMessage ?: "خطأ غير متوقع"}"))
        } finally {
            runCatching { api?.recycle() }
            if (prep != null && prep !== source) prep.recycle()
        }
    }
}
