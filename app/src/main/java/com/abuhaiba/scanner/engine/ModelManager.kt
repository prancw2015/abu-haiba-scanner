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
 * Manages the optional high-accuracy **DocAligner FastViT-SA24** ONNX model download.
 * Keeps the base APK lightweight (~45 MB) while letting power users download the 83 MB
 * maximum-accuracy model (SmartDoc 2015 JI: 0.9937) on demand from Settings.
 */
object ModelManager {
    const val SA24_FILE_NAME = "fastvit_sa24_h_e_bifpn_256_fp32.onnx"
    const val SA24_DOWNLOAD_URL =
        "https://github.com/DocsaidLab/DocAligner/releases/download/1.1.1/fastvit_sa24_h_e_bifpn_256_fp32.onnx"
    const val SA24_SHA256 = "7f9f5a8935b2eb22b3ee0245d34996063f54562df390d34714af2d76928695bc"
    const val SA24_EXPECTED_BYTES = 83_084_930L

    private val cancelRequested = AtomicBoolean(false)

    fun getModelsDir(context: Context): File =
        File(context.applicationContext.filesDir, "models").apply { mkdirs() }

    fun getSa24File(context: Context): File =
        File(getModelsDir(context), SA24_FILE_NAME)

    fun isSa24Downloaded(context: Context): Boolean {
        val f = getSa24File(context)
        return f.exists() && f.length() > 50_000_000L
    }

    fun getSa24SizeBytes(context: Context): Long =
        getSa24File(context).takeIf { it.exists() }?.length() ?: 0L

    fun cancelDownload() {
        cancelRequested.set(true)
    }

    fun deleteSa24(context: Context): Boolean {
        val f = getSa24File(context)
        val tmp = File(getModelsDir(context), "$SA24_FILE_NAME.part")
        tmp.delete()
        val deleted = if (f.exists()) f.delete() else true
        DocAlignerOnnx.reloadModel(context, useSa24 = false)
        return deleted
    }

    suspend fun downloadSa24(
        context: Context,
        onProgress: (percent: Float, detail: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val dest = getSa24File(context)
        val part = File(getModelsDir(context), "$SA24_FILE_NAME.part")

        var conn: HttpURLConnection? = null
        try {
            val url = URL(SA24_DOWNLOAD_URL)
            conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "ABU-HAIBA-Scanner/1.1.0")
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("فشل التحميل (HTTP $code)"))
            }

            val total = conn.contentLengthLong.takeIf { it > 0L } ?: SA24_EXPECTED_BYTES
            var downloaded = 0L
            val buffer = ByteArray(32 * 1024)
            val digest = MessageDigest.getInstance("SHA-256")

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
                        digest.update(buffer, 0, read)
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

            withContext(Dispatchers.Main) {
                onProgress(99f, "جاري التحقق من سلامة النموذج (SHA-256)...")
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(SA24_SHA256, ignoreCase = true)) {
                part.delete()
                return@withContext Result.failure(IllegalStateException("تعذر التحقق من سلامة الملف المحمّل، يرجى المحاولة مرة أخرى"))
            }

            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }

            withContext(Dispatchers.Main) {
                onProgress(100f, "تم تثبيت FastViT-SA24 بنجاح")
            }
            Result.success(dest)
        } catch (e: Exception) {
            part.delete()
            Result.failure(IllegalStateException("تعذر تحميل النموذج: ${e.localizedMessage ?: "تحقق من الإنترنت"}"))
        } finally {
            conn?.disconnect()
        }
    }
}
