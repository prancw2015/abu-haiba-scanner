package com.abuhaiba.scanner.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.abuhaiba.scanner.data.PdfPageSize
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScanPage
import com.abuhaiba.scanner.data.ScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

object PdfEngine {
    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842

    /**
     * Exports a ScanDocument to a clean, watermark-free PDF.
     * Supports Target Size Mode (e.g. maxBytes = 2 * 1024 * 1024 for "under 2 MB")
     * and selectable page size (A4 / Letter / Original).
     */
    suspend fun exportDocumentToPdf(
        repository: ScannerRepository,
        doc: ScanDocument,
        targetMaxBytes: Long? = null,
        includeSignature: Boolean = true,
        customWatermark: String? = doc.watermarkText,
        pageSize: PdfPageSize = PdfPageSize.A4
    ): File = withContext(Dispatchers.IO) {
        exportPagesToPdf(
            repository = repository,
            doc = doc,
            pages = doc.activePages,
            titleOverride = doc.title,
            targetMaxBytes = targetMaxBytes,
            includeSignature = includeSignature,
            customWatermark = customWatermark,
            pageSize = pageSize
        )
    }

    /**
     * Exports a single ScanPage as its own standalone PDF file.
     */
    suspend fun exportSinglePageToPdf(
        repository: ScannerRepository,
        doc: ScanDocument,
        page: ScanPage,
        pageIndexOneBased: Int,
        pageSize: PdfPageSize = PdfPageSize.A4
    ): File = withContext(Dispatchers.IO) {
        exportPagesToPdf(
            repository = repository,
            doc = doc,
            pages = listOf(page),
            titleOverride = "${doc.title}_ص${pageIndexOneBased}",
            targetMaxBytes = null,
            includeSignature = false,
            customWatermark = doc.watermarkText,
            pageSize = pageSize
        )
    }

    private fun exportPagesToPdf(
        repository: ScannerRepository,
        doc: ScanDocument,
        pages: List<ScanPage>,
        titleOverride: String,
        targetMaxBytes: Long?,
        includeSignature: Boolean,
        customWatermark: String?,
        pageSize: PdfPageSize
    ): File {
        val safeName = titleOverride.replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF _-]"), "_").ifBlank { "scan" }
        val outFile = File(repository.getExportsDir(), "${safeName}_${System.currentTimeMillis() % 10000}.pdf")

        val signatureBmp = if (includeSignature && doc.signatureFileName != null) {
            val sigFile = repository.getSignatureFile(doc.signatureFileName)
            if (sigFile.exists()) BitmapFactory.decodeFile(sigFile.absolutePath) else null
        } else null

        val qualityPresets = if (targetMaxBytes != null) {
            listOf(88 to 1900, 76 to 1600, 62 to 1350, 50 to 1100, 38 to 920)
        } else {
            listOf(92 to 2100)
        }

        var finalBytes: ByteArray? = null
        for ((quality, maxDim) in qualityPresets) {
            val pdf = PdfDocument()
            try {
                for ((index, page) in pages.withIndex()) {
                    val file = repository.getProcessedFile(doc.id, page).takeIf { it.exists() }
                        ?: repository.getOriginalFile(doc.id, page)
                    if (!file.exists()) continue

                    val rawBmp = BitmapFactory.decodeFile(file.absolutePath) ?: continue
                    val resized = ImageProcessor.downscale(rawBmp, maxDim)
                    val recompressed = recompressJpeg(resized, quality)
                    if (resized !== rawBmp) resized.recycle()
                    rawBmp.recycle()

                    val (pgW, pgH) = when (pageSize) {
                        PdfPageSize.ORIGINAL -> {
                            val s = min(A4_WIDTH_PT.toFloat() / recompressed.width, 1000f / recompressed.height).coerceAtMost(1f)
                            (recompressed.width * s).toInt().coerceAtLeast(200) to
                                (recompressed.height * s).toInt().coerceAtLeast(200)
                        }
                        PdfPageSize.LETTER -> pageSize.widthPt to pageSize.heightPt
                        PdfPageSize.A4 -> A4_WIDTH_PT to A4_HEIGHT_PT
                    }

                    val pageInfo = PdfDocument.PageInfo.Builder(pgW, pgH, index + 1).create()
                    val pdfPage = pdf.startPage(pageInfo)
                    val canvas: Canvas = pdfPage.canvas
                    canvas.drawColor(Color.WHITE)

                    val margin = if (pageSize == PdfPageSize.ORIGINAL) 0 else 14
                    val availW = pgW - margin * 2
                    val availH = pgH - margin * 2
                    val scale = min(availW.toFloat() / recompressed.width, availH.toFloat() / recompressed.height)
                    val drawW = (recompressed.width * scale).toInt()
                    val drawH = (recompressed.height * scale).toInt()
                    val left = (pgW - drawW) / 2
                    val top = (pgH - drawH) / 2
                    canvas.drawBitmap(
                        recompressed,
                        null,
                        Rect(left, top, left + drawW, top + drawH),
                        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    )

                    if (!customWatermark.isNullOrBlank()) {
                        drawWatermark(canvas, customWatermark, pgW, pgH)
                    }

                    if (signatureBmp != null && index == pages.lastIndex) {
                        val sigW = 140
                        val sigH = (sigW * (signatureBmp.height.toFloat() / signatureBmp.width.coerceAtLeast(1))).toInt().coerceAtMost(80)
                        val sigLeft = pgW - sigW - 36
                        val sigTop = pgH - sigH - 36
                        canvas.drawBitmap(
                            signatureBmp,
                            null,
                            Rect(sigLeft, sigTop, sigLeft + sigW, sigTop + sigH),
                            Paint(Paint.ANTI_ALIAS_FLAG)
                        )
                    }

                    pdf.finishPage(pdfPage)
                    recompressed.recycle()
                }
                val baos = ByteArrayOutputStream()
                pdf.writeTo(baos)
                finalBytes = baos.toByteArray()
            } finally {
                pdf.close()
            }
            if (targetMaxBytes == null || (finalBytes?.size ?: Int.MAX_VALUE) <= targetMaxBytes) {
                break
            }
        }
        signatureBmp?.recycle()

        FileOutputStream(outFile).use { out ->
            out.write(finalBytes ?: ByteArray(0))
        }
        return outFile
    }

    private fun recompressJpeg(bmp: Bitmap, quality: Int): Bitmap {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(25, 95), baos)
        val bytes = baos.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: bmp
    }

    private fun drawWatermark(canvas: Canvas, text: String, pgW: Int, pgH: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(42, 30, 41, 59)
            textSize = 44f
            textAlign = Paint.Align.CENTER
        }
        canvas.save()
        canvas.rotate(-35f, pgW / 2f, pgH / 2f)
        canvas.drawText(text, pgW / 2f, pgH / 2f, paint)
        canvas.restore()
    }

    /**
     * Renders any PDF (including CamScanner exported PDFs) into editable Bitmap pages.
     */
    suspend fun renderPdfToBitmaps(context: Context, uri: Uri, maxPages: Int = 60): List<Bitmap> =
        withContext(Dispatchers.IO) {
            val tempFile = File.createTempFile("import_pdf_", ".pdf", context.cacheDir)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                } ?: return@withContext emptyList()
                val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                pfd.use {
                    val renderer = PdfRenderer(it)
                    val count = min(renderer.pageCount, maxPages)
                    val bitmaps = mutableListOf<Bitmap>()
                    for (i in 0 until count) {
                        val page = renderer.openPage(i)
                        val scale = min(1600f / page.width.coerceAtLeast(1), 2200f / page.height.coerceAtLeast(1))
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        page.close()
                        bitmaps.add(bmp)
                    }
                    renderer.close()
                    bitmaps
                }
            } catch (_: Exception) {
                emptyList()
            } finally {
                tempFile.delete()
            }
        }
}
