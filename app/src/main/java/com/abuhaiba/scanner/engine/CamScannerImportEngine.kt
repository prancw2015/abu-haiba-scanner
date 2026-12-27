package com.abuhaiba.scanner.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.abuhaiba.scanner.data.DocumentSource
import com.abuhaiba.scanner.data.FilterType
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.zip.ZipInputStream

/**
 * Import wizard for CamScanner exports and third-party scanner archives:
 * - PDF exports -> split back into editable multi-page documents
 * - ZIP bundles of images -> extracted in sorted order into an editable document
 * - Multiple JPG/PNG images -> combined into a single editable document
 */
object CamScannerImportEngine {

    suspend fun importPdfAsEditableDocument(
        context: Context,
        repository: ScannerRepository,
        uri: Uri,
        folderId: String = "all"
    ): ScanDocument? = withContext(Dispatchers.IO) {
        val bitmaps = PdfEngine.renderPdfToBitmaps(context, uri)
        if (bitmaps.isEmpty()) return@withContext null
        val displayName = resolveDisplayName(context, uri)?.substringBeforeLast(".")
            ?: repository.generateDefaultTitle("مستورد من PDF")
        val doc = repository.createDocumentWithBitmaps(
            title = displayName,
            bitmaps = bitmaps,
            folderId = folderId,
            source = DocumentSource.CAMSCANNER_PDF,
            filter = FilterType.ORIGINAL
        )
        bitmaps.forEach { it.recycle() }
        doc
    }

    suspend fun importZipAsEditableDocument(
        context: Context,
        repository: ScannerRepository,
        uri: Uri,
        folderId: String = "all"
    ): ScanDocument? = withContext(Dispatchers.IO) {
        val entries = mutableListOf<Pair<String, ByteArray>>()
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ZipInputStream(stream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null && entries.size < 80) {
                        val lower = entry.name.lowercase()
                        if (!entry.isDirectory && (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp"))) {
                            entries.add(entry.name to zis.readBytes())
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        } catch (_: Exception) {
            return@withContext null
        }
        if (entries.isEmpty()) return@withContext null
        entries.sortBy { it.first }
        val bitmaps = entries.mapNotNull { (_, bytes) ->
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        if (bitmaps.isEmpty()) return@withContext null
        val displayName = resolveDisplayName(context, uri)?.substringBeforeLast(".")
            ?: repository.generateDefaultTitle("مستورد من CamScanner")
        val doc = repository.createDocumentWithBitmaps(
            title = displayName,
            bitmaps = bitmaps,
            folderId = folderId,
            source = DocumentSource.CAMSCANNER_ZIP,
            filter = FilterType.ORIGINAL
        )
        bitmaps.forEach { it.recycle() }
        doc
    }

    suspend fun importImagesAsDocument(
        context: Context,
        repository: ScannerRepository,
        uris: List<Uri>,
        folderId: String = "all",
        filter: FilterType = FilterType.MAGIC_COLOR
    ): ScanDocument? = withContext(Dispatchers.IO) {
        val items = uris.mapNotNull { uri ->
            val bmp = ImageProcessor.decodeUriWithExif(context, uri) ?: return@mapNotNull null
            val detected = DocAlignerOnnx.detectFromBitmap(context, bmp)
                ?: com.abuhaiba.scanner.data.CropQuad.full()
            bmp to detected
        }
        if (items.isEmpty()) return@withContext null
        val doc = repository.createDocumentWithBitmapsAndCrops(
            title = repository.generateDefaultTitle("مستند مستورد"),
            items = items,
            folderId = folderId,
            source = DocumentSource.GALLERY,
            filter = filter
        )
        items.forEach { (bmp, _) -> bmp.recycle() }
        doc
    }

    suspend fun appendImagesToDocument(
        context: Context,
        repository: ScannerRepository,
        docId: String,
        uris: List<Uri>
    ): ScanDocument? = withContext(Dispatchers.IO) {
        val items = uris.mapNotNull { uri ->
            val bmp = ImageProcessor.decodeUriWithExif(context, uri) ?: return@mapNotNull null
            val detected = DocAlignerOnnx.detectFromBitmap(context, bmp)
                ?: com.abuhaiba.scanner.data.CropQuad.full()
            bmp to detected
        }
        if (items.isEmpty()) return@withContext null
        val updated = repository.addPagesWithCropsToDocument(docId, items)
        items.forEach { (bmp, _) -> bmp.recycle() }
        updated
    }

    fun resolveDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
