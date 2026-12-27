package com.abuhaiba.scanner.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages optional on-demand AI models so the base APK stays compact (~45 MB):
 * 1. **DocAligner FastViT-SA24** (83 MB, SmartDoc 2015 JI: `0.9937`, max edge precision)
 * 2. **Tesseract OCR Arabic + English** (`ara.traineddata` 1.4 MB + `eng.traineddata` 4.1 MB)
 * 3. **Real-ESRGAN-General-x4v3** (4.9 MB, offline AI Super-Resolution & Denoising)
 */
object ModelManager {
    const val SA24_FILE_NAME = "fastvit_sa24_h_e_bifpn_256_fp32.onnx"
    const val SA24_DOWNLOAD_URL =
        "https://github.com/DocsaidLab/DocAligner/releases/download/1.1.1/fastvit_sa24_h_e_bifpn_256_fp32.onnx"
    const val SA24_SHA256 = "7f9f5a8935b2eb22b3ee0245d34996063f54562df390d34714af2d76928695bc"
    const val SA24_EXPECTED_BYTES = 83_084_930L

    const val OCR_ARA_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/ara.traineddata"
    const val OCR_ENG_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/eng.traineddata"
    const val OCR_ARA_EXPECTED_BYTES = 1_432_056L
    const val OCR_ENG_EXPECTED_BYTES = 4_113_088L

    const val OCR_BEST_ARA_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/ara.traineddata"
    const val OCR_BEST_ENG_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/eng.traineddata"
    const val OCR_BEST_ARA_EXPECTED_BYTES = 12_603_724L
    const val OCR_BEST_ENG_EXPECTED_BYTES = 15_400_601L

    const val SR_FILE_NAME = "realesr-general-x4v3.onnx"
    const val SR_DOWNLOAD_URL =
        "https://huggingface.co/OwlMaster/AllFilesRope/resolve/main/realesr-general-x4v3.onnx"
    const val SR_EXPECTED_BYTES = 4_871_181L

    private val cancelRequested = AtomicBoolean(false)

    fun getModelsDir(context: Context): File =
        File(context.applicationContext.filesDir, "models").apply { mkdirs() }

    fun getTessRootDir(context: Context): File =
        File(context.applicationContext.filesDir, "tesseract").apply { mkdirs() }

    fun getTessDataDir(context: Context): File =
        File(getTessRootDir(context), "tessdata").apply { mkdirs() }

    fun getTessBestRootDir(context: Context): File =
        File(context.applicationContext.filesDir, "tesseract_best").apply { mkdirs() }

    fun getTessBestDataDir(context: Context): File =
        File(getTessBestRootDir(context), "tessdata").apply { mkdirs() }

    fun getSa24File(context: Context): File = File(getModelsDir(context), SA24_FILE_NAME)
    fun getSrFile(context: Context): File = File(getModelsDir(context), SR_FILE_NAME)
    fun getOcrAraFile(context: Context): File = File(getTessDataDir(context), "ara.traineddata")
    fun getOcrEngFile(context: Context): File = File(getTessDataDir(context), "eng.traineddata")
    fun getOcrBestAraFile(context: Context): File = File(getTessBestDataDir(context), "ara.traineddata")
    fun getOcrBestEngFile(context: Context): File = File(getTessBestDataDir(context), "eng.traineddata")

    fun isSa24Downloaded(context: Context): Boolean =
        getSa24File(context).let { it.exists() && it.length() > 50_000_000L }

    fun isSrDownloaded(context: Context): Boolean =
        getSrFile(context).let { it.exists() && it.length() > 2_000_000L }

    fun isOcrDownloaded(context: Context): Boolean =
        isOcrBestDownloaded(context) || (
            getOcrAraFile(context).let { it.exists() && it.length() > 500_000L } &&
                getOcrEngFile(context).let { it.exists() && it.length() > 1_000_000L }
            )

    fun isOcrBestDownloaded(context: Context): Boolean =
        getOcrBestAraFile(context).let { it.exists() && it.length() > 8_000_000L } &&
            getOcrBestEngFile(context).let { it.exists() && it.length() > 10_000_000L }

    fun getSa24SizeBytes(context: Context): Long =
        getSa24File(context).takeIf { it.exists() }?.length() ?: 0L

    fun cancelDownload() {
        cancelRequested.set(true)
    }

    fun deleteSa24(context: Context): Boolean {
        val f = getSa24File(context)
        File(getModelsDir(context), "$SA24_FILE_NAME.part").delete()
        val deleted = if (f.exists()) f.delete() else true
        DocAlignerOnnx.reloadModel(context, useSa24 = false)
        return deleted
    }

    fun deleteSr(context: Context): Boolean {
        val f = getSrFile(context)
        File(getModelsDir(context), "$SR_FILE_NAME.part").delete()
        SuperResolutionOnnx.release()
        return if (f.exists()) f.delete() else true
    }

    fun deleteOcr(context: Context): Boolean {
        val ara = getOcrAraFile(context).delete()
        val eng = getOcrEngFile(context).delete()
        val bestAra = getOcrBestAraFile(context).delete()
        val bestEng = getOcrBestEngFile(context).delete()
        return ara || eng || bestAra || bestEng
    }

    suspend fun downloadSa24(
        context: Context,
        onProgress: (percent: Float, detail: String) -> Unit
    ): Result<File> = downloadFile(
        url = SA24_DOWNLOAD_URL,
        dest = getSa24File(context),
        expectedBytes = SA24_EXPECTED_BYTES,
        expectedSha256 = SA24_SHA256,
        successLabel = "تم تثبيت FastViT-SA24 بنجاح",
        onProgress = onProgress
    )

    suspend fun downloadSrModel(
        context: Context,
        onProgress: (percent: Float, detail: String) -> Unit
    ): Result<File> = downloadFile(
        url = SR_DOWNLOAD_URL,
        dest = getSrFile(context),
        expectedBytes = SR_EXPECTED_BYTES,
        expectedSha256 = null,
        successLabel = "تم تثبيت نموذج رفع الجودة بالـ AI بنجاح",
        onProgress = onProgress
    )

    suspend fun downloadOcrModels(
        context: Context,
        onProgress: (percent: Float, detail: String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val araRes = downloadFile(
            url = OCR_ARA_URL,
            dest = getOcrAraFile(context),
            expectedBytes = OCR_ARA_EXPECTED_BYTES,
            expectedSha256 = null,
            successLabel = "تم تحميل اللغة العربية...",
            onProgress = { pct, detail -> onProgress(pct * 0.35f, "العربية: $detail") }
        )
        if (araRes.isFailure) return@withContext Result.failure(araRes.exceptionOrNull()!!)

        val engRes = downloadFile(
            url = OCR_ENG_URL,
            dest = getOcrEngFile(context),
            expectedBytes = OCR_ENG_EXPECTED_BYTES,
            expectedSha256 = null,
            successLabel = "تم تثبيت OCR العربية والإنجليزية بنجاح",
            onProgress = { pct, detail -> onProgress(35f + pct * 0.65f, "الإنجليزية: $detail") }
        )
        if (engRes.isFailure) return@withContext Result.failure(engRes.exceptionOrNull()!!)

        Result.success(Unit)
    }

    suspend fun downloadOcrBestModels(
        context: Context,
        onProgress: (percent: Float, detail: String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val araRes = downloadFile(
            url = OCR_BEST_ARA_URL,
            dest = getOcrBestAraFile(context),
            expectedBytes = OCR_BEST_ARA_EXPECTED_BYTES,
            expectedSha256 = null,
            successLabel = "تم تحميل العربية فائقة الدقة...",
            onProgress = { pct, detail -> onProgress(pct * 0.45f, "العربية (Best): $detail") }
        )
        if (araRes.isFailure) return@withContext Result.failure(araRes.exceptionOrNull()!!)

        val engRes = downloadFile(
            url = OCR_BEST_ENG_URL,
            dest = getOcrBestEngFile(context),
            expectedBytes = OCR_BEST_ENG_EXPECTED_BYTES,
            expectedSha256 = null,
            successLabel = "تم تثبيت OCR فائق الدقة (tessdata_best) بنجاح!",
            onProgress = { pct, detail -> onProgress(45f + pct * 0.55f, "الإنجليزية (Best): $detail") }
        )
        if (engRes.isFailure) return@withContext Result.failure(engRes.exceptionOrNull()!!)

        Result.success(Unit)
    }

    private suspend fun downloadFile(
        url: String,
        dest: File,
        expectedBytes: Long,
        expectedSha256: String?,
        successLabel: String,
        onProgress: (percent: Float, detail: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val part = File(dest.parentFile, "${dest.name}.part")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "ABU-HAIBA-Scanner/1.1.1")
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("فشل التحميل (HTTP $code)"))
            }

            val total = conn.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
            var downloaded = 0L
            val buffer = ByteArray(32 * 1024)
            val digest = if (expectedSha256 != null) MessageDigest.getInstance("SHA-256") else null

            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    var lastReport = 0L
                    while (true) {
                        if (cancelRequested.get()) {
                            part.delete()
                            return@withContext Result.failure(IllegalStateException("تم إلغاء التحميل"))
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        digest?.update(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120L || downloaded >= total) {
                            lastReport = now
                            val pct = ((downloaded.toFloat() / total.coerceAtLeast(1L)) * 100f).coerceIn(0f, 99f)
                            val mbDone = downloaded / (1024f * 1024f)
                            val mbTotal = total / (1024f * 1024f)
                            withContext(Dispatchers.Main) {
                                onProgress(pct, String.format("%.1f / %.1f MB", mbDone, mbTotal))
                            }
                        }
                    }
                }
            }

            if (expectedSha256 != null && digest != null) {
                withContext(Dispatchers.Main) {
                    onProgress(99f, "جاري التحقق من سلامة الملف (SHA-256)...")
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
                    part.delete()
                    return@withContext Result.failure(IllegalStateException("تعذر التحقق من سلامة الملف المحمّل، يرجى المحاولة مرة أخرى"))
                }
            }

            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }

            withContext(Dispatchers.Main) { onProgress(100f, successLabel) }
            Result.success(dest)
        } catch (e: Exception) {
            part.delete()
            Result.failure(IllegalStateException("تعذر التحميل: ${e.localizedMessage ?: "تحقق من الإنترنت"}"))
        } finally {
            conn?.disconnect()
        }
    }
}
