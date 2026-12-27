package com.abuhaiba.scanner.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScanPage
import com.abuhaiba.scanner.data.ScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin export & conversion helpers with zero external dependencies:
 * - Export documents to Word (`.doc`)
 * - Export single page to `JPG` or `PNG`
 * - Save any file directly to device (`Downloads/ABU HAIBA Scanner` or Gallery)
 * - Convert `.docx` / `.txt` / text-based `.doc` files into clean RTL Arabic `PDF`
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

    /**
     * Exports a single scanned page as JPG or PNG.
     */
    suspend fun exportPageAsImage(
        repository: ScannerRepository,
        doc: ScanDocument,
        page: ScanPage,
        pageIndexOneBased: Int,
        asPng: Boolean = false
    ): File = withContext(Dispatchers.IO) {
        val srcFile = repository.getProcessedFile(doc.id, page).takeIf { it.exists() }
            ?: repository.getOriginalFile(doc.id, page)
        val safeTitle = doc.title.replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF _-]"), "_").ifBlank { "scan" }
        val ext = if (asPng) "png" else "jpg"
        val outFile = File(repository.getExportsDir(), "${safeTitle}_ص${pageIndexOneBased}.$ext")
        val bmp = BitmapFactory.decodeFile(srcFile.absolutePath)
            ?: throw IllegalStateException("تعذر قراءة صورة الصفحة")
        FileOutputStream(outFile).use { out ->
            if (asPng) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            } else {
                bmp.compress(Bitmap.CompressFormat.JPEG, 94, out)
            }
        }
        bmp.recycle()
        outFile
    }

    /**
     * Saves a file directly to the device Downloads folder (or Pictures for images on Android 10+).
     */
    suspend fun saveFileToDevice(
        context: Context,
        sourceFile: File,
        mimeType: String,
        isImage: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val fileName = sourceFile.name
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    val relPath = if (isImage) {
                        "${Environment.DIRECTORY_PICTURES}/ABU HAIBA Scanner"
                    } else {
                        "${Environment.DIRECTORY_DOWNLOADS}/ABU HAIBA Scanner"
                    }
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = if (isImage) {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI
                }
                val uri = context.contentResolver.insert(collection, values)
                    ?: return@withContext Result.failure(IllegalStateException("تعذر إنشاء الملف على الجهاز"))
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                val destLabel = if (isImage) "Pictures/ABU HAIBA Scanner" else "Downloads/ABU HAIBA Scanner"
                Result.success("تم الحفظ في $destLabel/$fileName")
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(
                        if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
                    ),
                    "ABU HAIBA Scanner"
                ).apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Result.success("تم الحفظ في ${dest.absolutePath}")
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر الحفظ على الجهاز: ${e.localizedMessage}"))
        }
    }

    /**
     * Converts a Word (`.docx` / `.txt` / HTML-based `.doc`) file into a clean A4 RTL Arabic PDF.
     */
    suspend fun convertWordToPdf(
        context: Context,
        repository: ScannerRepository,
        uri: Uri
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val displayName = getDisplayName(context, uri) ?: "word_document"
            val lower = displayName.lowercase()
            val baseName = displayName.substringBeforeLast(".").ifBlank { "word_document" }

            val extractedText = when {
                lower.endsWith(".docx") -> extractDocxText(context, uri)
                else -> extractPlainOrHtmlDocText(context, uri)
            }.trim()

            if (extractedText.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("لم يُعثر على نص قابل للتحويل في الملف"))
            }

            val safeName = baseName.replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF _-]"), "_").ifBlank { "document" }
            val outFile = File(repository.getExportsDir(), "${safeName}_${System.currentTimeMillis() % 10000}.pdf")

            val pageW = 595
            val pageH = 842
            val marginX = 44
            val marginY = 48
            val contentW = pageW - marginX * 2
            val contentH = pageH - marginY * 2

            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 13.5f
            }

            val layout = StaticLayout.Builder
                .obtain(extractedText, 0, extractedText.length, paint, contentW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(4f, 1.18f)
                .setIncludePad(true)
                .build()

            val pdf = PdfDocument()
            try {
                var startLine = 0
                var pageNum = 1
                while (startLine < layout.lineCount) {
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
                    val pdfPage = pdf.startPage(pageInfo)
                    val canvas = pdfPage.canvas
                    canvas.drawColor(Color.WHITE)

                    val pageTopY = layout.getLineTop(startLine)
                    var endLine = startLine
                    while (endLine < layout.lineCount && layout.getLineBottom(endLine) - pageTopY <= contentH) {
                        endLine++
                    }
                    if (endLine == startLine) endLine++ // Always advance at least 1 line

                    val startOffset = layout.getLineStart(startLine)
                    val endOffset = layout.getLineEnd(endLine - 1)
                    val chunk = extractedText.subSequence(startOffset, endOffset)
                    val pageLayout = StaticLayout.Builder
                        .obtain(chunk, 0, chunk.length, paint, contentW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(4f, 1.18f)
                        .setIncludePad(true)
                        .build()

                    canvas.save()
                    canvas.translate(marginX.toFloat(), marginY.toFloat())
                    pageLayout.draw(canvas)
                    canvas.restore()

                    pdf.finishPage(pdfPage)
                    startLine = endLine
                    pageNum++
                }
                FileOutputStream(outFile).use { out -> pdf.writeTo(out) }
            } finally {
                pdf.close()
            }

            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر تحويل الملف: ${e.localizedMessage ?: "صيغة غير مدعومة"}"))
        }
    }

    private fun extractDocxText(context: Context, uri: Uri): String {
        val sb = StringBuilder()
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
                        parser.setInput(zis, "UTF-8")
                        var event = parser.eventType
                        while (event != XmlPullParser.END_DOCUMENT) {
                            when (event) {
                                XmlPullParser.TEXT -> {
                                    val t = parser.text
                                    if (!t.isNullOrEmpty()) sb.append(t)
                                }
                                XmlPullParser.END_TAG -> {
                                    when (parser.name) {
                                        "p" -> sb.append("\n")
                                        "br" -> sb.append("\n")
                                        "tab" -> sb.append("    ")
                                    }
                                }
                            }
                            event = parser.next()
                        }
                        break
                    }
                    entry = zis.nextEntry
                }
            }
        }
        return sb.toString()
    }

    private fun extractPlainOrHtmlDocText(context: Context, uri: Uri): String {
        val raw = context.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: return ""
        return if (raw.contains("<html", ignoreCase = true) || raw.contains("<body", ignoreCase = true)) {
            raw.replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
                .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</p>|</div>|</h1>|</h2>|</h3>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
        } else {
            raw
        }
    }

    private fun getDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
