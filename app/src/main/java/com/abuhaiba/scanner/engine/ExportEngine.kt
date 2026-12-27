package com.abuhaiba.scanner.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Pure-Kotlin export helpers for sharing scanned documents as editable Word (.doc) files
 * with zero external dependencies (opens in Microsoft Word, WPS Office, and Google Docs).
 */
object ExportEngine {

    suspend fun exportDocumentToWordDoc(
        repository: ScannerRepository,
        doc: ScanDocument
    ): File = withContext(Dispatchers.IO) {
        val safeTitle = doc.title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifBlank { "scan" }
        val outFile = File(repository.getExportsDir(), "${safeTitle}.doc")

        val sb = StringBuilder()
        sb.append(
            """
            <html xmlns:o='urn:schemas-microsoft-com:office:office'
                  xmlns:w='urn:schemas-microsoft-com:office:word'
                  xmlns='http://www.w3.org/TR/REC-html40'
                  dir='rtl' lang='ar'>
            <head>
              <meta charset='utf-8'>
              <title>${escapeHtml(doc.title)}</title>
              <style>
                body { font-family: Arial, sans-serif; direction: rtl; text-align: right; }
                h1 { color: #0D9488; font-size: 20pt; margin-bottom: 12pt; }
                .page { page-break-after: always; text-align: center; margin-bottom: 16pt; }
                .page img { max-width: 100%; height: auto; border: 1px solid #e2e8f0; }
                .ocr { text-align: right; direction: rtl; font-size: 12pt; margin-top: 10pt; white-space: pre-wrap; }
              </style>
            </head>
            <body>
              <h1>${escapeHtml(doc.title)}</h1>
            """.trimIndent()
        )

        doc.activePages.forEachIndexed { idx, page ->
            val file = repository.getProcessedFile(doc.id, page).takeIf { it.exists() }
                ?: repository.getOriginalFile(doc.id, page)
            sb.append("<div class='page'>")
            if (file.exists()) {
                val raw = BitmapFactory.decodeFile(file.absolutePath)
                if (raw != null) {
                    val scaled = ImageProcessor.downscale(raw, 1400)
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    sb.append("<p>صفحة ${idx + 1}</p>")
                    sb.append("<img src='data:image/jpeg;base64,$b64' />")
                    if (scaled !== raw) scaled.recycle()
                    raw.recycle()
                }
            }
            if (page.ocrText.isNotBlank()) {
                sb.append("<div class='ocr'>${escapeHtml(page.ocrText)}</div>")
            }
            sb.append("</div>")
        }

        sb.append("</body></html>")
        outFile.writeText(sb.toString(), Charsets.UTF_8)
        outFile
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
