package com.abuhaiba.scanner.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.abuhaiba.scanner.engine.ImageProcessor
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class ScannerRepository(private val context: Context) {

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val docsRootDir = File(context.filesDir, "docs").apply { mkdirs() }
    private val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
    private val signaturesDir = File(context.filesDir, "signatures").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "scanner_store_v1.json")

    private val _state = MutableStateFlow(loadSnapshot())
    val state: StateFlow<ScannerStoreSnapshot> = _state.asStateFlow()

    fun getExportsDir(): File = exportsDir.apply { mkdirs() }
    fun getSignaturesDir(): File = signaturesDir.apply { mkdirs() }

    fun getDocDir(docId: String): File = File(docsRootDir, docId).apply { mkdirs() }

    fun getOriginalFile(docId: String, page: ScanPage): File =
        File(getDocDir(docId), page.originalFileName)

    fun getProcessedFile(docId: String, page: ScanPage): File =
        File(getDocDir(docId), page.processedFileName)

    fun getSignatureFile(fileName: String): File = File(signaturesDir, fileName)

    fun getDocument(docId: String): ScanDocument? =
        _state.value.documents.firstOrNull { it.id == docId }

    fun getTotalLocalBytes(): Long {
        fun dirSize(f: File): Long {
            if (!f.exists()) return 0L
            return if (f.isFile) f.length() else (f.listFiles()?.sumOf { dirSize(it) } ?: 0L)
        }
        return dirSize(docsRootDir) + dirSize(signaturesDir)
    }

    private fun loadSnapshot(): ScannerStoreSnapshot {
        return try {
            if (!indexFile.exists()) return ScannerStoreSnapshot()
            val text = indexFile.readText(Charsets.UTF_8)
            gson.fromJson(text, ScannerStoreSnapshot::class.java) ?: ScannerStoreSnapshot()
        } catch (_: Exception) {
            ScannerStoreSnapshot()
        }
    }

    fun reloadFromDisk() {
        _state.value = loadSnapshot()
    }

    private fun persist(snapshot: ScannerStoreSnapshot) {
        try {
            val tmp = File(indexFile.parentFile, "${indexFile.name}.tmp")
            tmp.writeText(gson.toJson(snapshot), Charsets.UTF_8)
            tmp.renameTo(indexFile)
        } catch (_: Exception) {
            // Keep running with in-memory state if disk write fails temporarily
        }
    }

    private fun mutate(block: (ScannerStoreSnapshot) -> ScannerStoreSnapshot) {
        _state.update { current ->
            val updated = block(current)
            persist(updated)
            updated
        }
    }

    fun generateDefaultTitle(prefix: String = "مستند"): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        return "$prefix $stamp"
    }

    suspend fun createDocumentWithBitmaps(
        title: String,
        bitmaps: List<Bitmap>,
        folderId: String = "all",
        source: DocumentSource = DocumentSource.CAMERA,
        filter: FilterType = _state.value.settings.defaultFilter,
        initialCrop: CropQuad = CropQuad.full()
    ): ScanDocument = withContext(Dispatchers.IO) {
        val docId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val pages = bitmaps.mapIndexed { idx, bmp ->
            saveNewPageFiles(docId, bmp, idx, filter, initialCrop)
        }
        val doc = ScanDocument(
            id = docId,
            title = title.ifBlank { generateDefaultTitle() },
            folderId = folderId,
            createdAt = now,
            updatedAt = now,
            source = source,
            syncState = if (_state.value.settings.accountEmail != null) SyncState.PENDING_UPLOAD else SyncState.LOCAL_ONLY,
            pages = pages
        )
        mutate { snap -> snap.copy(documents = listOf(doc) + snap.documents) }
        doc
    }

    suspend fun addPagesToDocument(
        docId: String,
        bitmaps: List<Bitmap>,
        filter: FilterType = _state.value.settings.defaultFilter
    ): ScanDocument? = withContext(Dispatchers.IO) {
        val existing = getDocument(docId) ?: return@withContext null
        val startOrder = (existing.activePages.maxOfOrNull { it.order } ?: -1) + 1
        val newPages = bitmaps.mapIndexed { idx, bmp ->
            saveNewPageFiles(docId, bmp, startOrder + idx, filter, CropQuad.full())
        }
        val now = System.currentTimeMillis()
        var updatedDoc: ScanDocument? = null
        mutate { snap ->
            snap.copy(documents = snap.documents.map { doc ->
                if (doc.id != docId) doc
                else {
                    val merged = doc.copy(
                        pages = doc.pages + newPages,
                        updatedAt = now,
                        syncState = nextPendingState(snap.settings)
                    )
                    updatedDoc = merged
                    merged
                }
            })
        }
        updatedDoc
    }

    suspend fun createDocumentWithBitmapsAndCrops(
        title: String,
        items: List<Pair<Bitmap, CropQuad>>,
        folderId: String = "all",
        source: DocumentSource = DocumentSource.GALLERY,
        filter: FilterType = _state.value.settings.defaultFilter
    ): ScanDocument = withContext(Dispatchers.IO) {
        val docId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val pages = items.mapIndexed { idx, (bmp, quad) ->
            saveNewPageFiles(docId, bmp, idx, filter, quad)
        }
        val doc = ScanDocument(
            id = docId,
            title = title.ifBlank { generateDefaultTitle() },
            folderId = folderId,
            createdAt = now,
            updatedAt = now,
            source = source,
            syncState = if (_state.value.settings.accountEmail != null) SyncState.PENDING_UPLOAD else SyncState.LOCAL_ONLY,
            pages = pages
        )
        mutate { snap -> snap.copy(documents = listOf(doc) + snap.documents) }
        doc
    }

    suspend fun addPagesWithCropsToDocument(
        docId: String,
        items: List<Pair<Bitmap, CropQuad>>,
        filter: FilterType = _state.value.settings.defaultFilter
    ): ScanDocument? = withContext(Dispatchers.IO) {
        val existing = getDocument(docId) ?: return@withContext null
        val startOrder = (existing.activePages.maxOfOrNull { it.order } ?: -1) + 1
        val newPages = items.mapIndexed { idx, (bmp, quad) ->
            saveNewPageFiles(docId, bmp, startOrder + idx, filter, quad)
        }
        val now = System.currentTimeMillis()
        var updatedDoc: ScanDocument? = null
        mutate { snap ->
            snap.copy(documents = snap.documents.map { doc ->
                if (doc.id != docId) doc
                else {
                    val merged = doc.copy(
                        pages = doc.pages + newPages,
                        updatedAt = now,
                        syncState = nextPendingState(snap.settings)
                    )
                    updatedDoc = merged
                    merged
                }
            })
        }
        updatedDoc
    }

    fun clearDocumentCloudLink(docId: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else d.copy(
                    driveFolderId = null,
                    syncState = SyncState.LOCAL_ONLY,
                    lastSyncedAt = null,
                    pages = d.pages.map { p -> p.copy(driveFileId = null, syncState = SyncState.LOCAL_ONLY) },
                    updatedAt = now
                )
            })
        }
    }

    private fun saveNewPageFiles(
        docId: String,
        bitmap: Bitmap,
        order: Int,
        filter: FilterType,
        cropQuad: CropQuad
    ): ScanPage {
        val pageId = UUID.randomUUID().toString()
        val dir = getDocDir(docId)
        val origName = "${pageId}_orig.jpg"
        val procName = "${pageId}_proc.jpg"
        val origFile = File(dir, origName)
        val procFile = File(dir, procName)

        FileOutputStream(origFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        val processed = ImageProcessor.renderPage(
            source = bitmap,
            cropQuad = cropQuad,
            filter = filter,
            brightness = 0f,
            contrast = 1f,
            rotationDegrees = 0
        )
        FileOutputStream(procFile).use { out ->
            processed.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        if (processed !== bitmap) processed.recycle()

        return ScanPage(
            id = pageId,
            order = order,
            originalFileName = origName,
            processedFileName = procName,
            cropQuad = cropQuad,
            filter = filter,
            updatedAt = System.currentTimeMillis(),
            syncState = nextPendingState(_state.value.settings)
        )
    }

    /**
     * Re-renders a page non-destructively from its preserved original image file.
     */
    suspend fun updatePageEdits(
        docId: String,
        pageId: String,
        cropQuad: CropQuad,
        filter: FilterType,
        brightness: Float,
        contrast: Float,
        rotationDegrees: Int,
        saturation: Float = 1f,
        sharpness: Float = 0f,
        flipHorizontal: Boolean = false,
        flipVertical: Boolean = false,
        applyFilterToAll: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val doc = getDocument(docId) ?: return@withContext
        val now = System.currentTimeMillis()
        val targets = if (applyFilterToAll) doc.activePages else doc.activePages.filter { it.id == pageId }

        val updatedPagesMap = mutableMapOf<String, ScanPage>()
        for (page in targets) {
            val origFile = getOriginalFile(docId, page)
            if (!origFile.exists()) continue
            val src = BitmapFactory.decodeFile(origFile.absolutePath) ?: continue
            val q = if (page.id == pageId) cropQuad else page.cropQuad
            val rot = if (page.id == pageId) rotationDegrees else page.rotationDegrees
            val fh = if (page.id == pageId) flipHorizontal else page.flipHorizontal
            val fv = if (page.id == pageId) flipVertical else page.flipVertical
            val rendered = ImageProcessor.renderPage(
                source = src,
                cropQuad = q,
                filter = filter,
                brightness = brightness,
                contrast = contrast,
                rotationDegrees = rot,
                saturation = saturation,
                sharpness = sharpness,
                flipHorizontal = fh,
                flipVertical = fv
            )
            FileOutputStream(getProcessedFile(docId, page)).use { out ->
                rendered.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
            if (rendered !== src) rendered.recycle()
            src.recycle()

            updatedPagesMap[page.id] = page.copy(
                cropQuad = q,
                filter = filter,
                brightness = brightness,
                contrast = contrast,
                saturation = saturation,
                sharpness = sharpness,
                flipHorizontal = fh,
                flipVertical = fv,
                rotationDegrees = rot,
                updatedAt = now,
                syncState = nextPendingState(_state.value.settings)
            )
        }

        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else d.copy(
                    pages = d.pages.map { p -> updatedPagesMap[p.id] ?: p },
                    updatedAt = now,
                    syncState = nextPendingState(snap.settings)
                )
            })
        }
    }

    fun updatePageOcrText(docId: String, pageId: String, ocrText: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else d.copy(
                    pages = d.pages.map { p ->
                        if (p.id == pageId) p.copy(ocrText = ocrText, updatedAt = now)
                        else p
                    },
                    updatedAt = now,
                    syncState = nextPendingState(snap.settings)
                )
            })
        }
    }

    fun softDeletePage(docId: String, pageId: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else {
                    val updated = d.pages.map { p ->
                        if (p.id == pageId) p.copy(
                            isDeleted = true,
                            deletedAt = now,
                            updatedAt = now,
                            syncState = nextPendingState(snap.settings)
                        ) else p
                    }
                    val reordered = reindexActivePages(updated)
                    d.copy(pages = reordered, updatedAt = now, syncState = nextPendingState(snap.settings))
                }
            })
        }
    }

    fun restoreDeletedPage(docId: String, pageId: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else {
                    val maxOrder = (d.activePages.maxOfOrNull { it.order } ?: -1) + 1
                    val updated = d.pages.map { p ->
                        if (p.id == pageId) p.copy(
                            isDeleted = false,
                            deletedAt = null,
                            order = maxOrder,
                            updatedAt = now,
                            syncState = nextPendingState(snap.settings)
                        ) else p
                    }
                    d.copy(pages = updated, updatedAt = now, syncState = nextPendingState(snap.settings))
                }
            })
        }
    }

    fun movePage(docId: String, pageId: String, delta: Int) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else {
                    val active = d.activePages.toMutableList()
                    val index = active.indexOfFirst { it.id == pageId }
                    val target = index + delta
                    if (index == -1 || target !in active.indices) return@map d
                    val item = active.removeAt(index)
                    active.add(target, item)
                    val orderMap = active.mapIndexed { i, p -> p.id to i }.toMap()
                    val updated = d.pages.map { p ->
                        val newOrder = orderMap[p.id]
                        if (newOrder != null) p.copy(order = newOrder, updatedAt = now) else p
                    }
                    d.copy(pages = updated, updatedAt = now, syncState = nextPendingState(snap.settings))
                }
            })
        }
    }

    fun renameDocument(docId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(title = trimmed, updatedAt = now, syncState = nextPendingState(snap.settings))
                else d
            })
        }
    }

    fun moveDocumentToFolder(docId: String, folderId: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(folderId = folderId, updatedAt = now, syncState = nextPendingState(snap.settings))
                else d
            })
        }
    }

    fun toggleDocumentLock(docId: String) {
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(isLocked = !d.isLocked, updatedAt = System.currentTimeMillis()) else d
            })
        }
    }

    fun trashDocument(docId: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(isTrashed = true, trashedAt = now, updatedAt = now) else d
            })
        }
    }

    fun trashDocuments(docIds: Set<String>) {
        if (docIds.isEmpty()) return
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id in docIds) d.copy(isTrashed = true, trashedAt = now, updatedAt = now) else d
            })
        }
    }

    fun restoreDocument(docId: String) {
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(isTrashed = false, trashedAt = null, updatedAt = now) else d
            })
        }
    }

    fun deleteDocumentPermanently(docId: String) {
        getDocDir(docId).deleteRecursively()
        mutate { snap -> snap.copy(documents = snap.documents.filterNot { it.id == docId }) }
    }

    fun attachSignatureToDocument(docId: String, signatureFileName: String?) {
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(signatureFileName = signatureFileName, updatedAt = System.currentTimeMillis())
                else d
            })
        }
    }

    fun updateWatermark(docId: String, watermark: String?) {
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(watermarkText = watermark?.takeIf { it.isNotBlank() }, updatedAt = System.currentTimeMillis())
                else d
            })
        }
    }

    fun addTagToDocument(docId: String, tag: String) {
        val clean = tag.trim()
        if (clean.isEmpty()) return
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId && clean !in d.tags) {
                    d.copy(tags = d.tags + clean, updatedAt = System.currentTimeMillis(), syncState = nextPendingState(snap.settings))
                } else d
            })
        }
    }

    fun removeTagFromDocument(docId: String, tag: String) {
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) {
                    d.copy(tags = d.tags.filterNot { it == tag }, updatedAt = System.currentTimeMillis(), syncState = nextPendingState(snap.settings))
                } else d
            })
        }
    }

    fun softDeletePages(docId: String, pageIds: Set<String>) {
        if (pageIds.isEmpty()) return
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else {
                    val updated = d.pages.map { p ->
                        if (p.id in pageIds) p.copy(
                            isDeleted = true,
                            deletedAt = now,
                            updatedAt = now,
                            syncState = nextPendingState(snap.settings)
                        ) else p
                    }
                    d.copy(pages = reindexActivePages(updated), updatedAt = now, syncState = nextPendingState(snap.settings))
                }
            })
        }
    }

    suspend fun extractPagesToNewDocument(docId: String, pageIds: Set<String>): ScanDocument? = withContext(Dispatchers.IO) {
        val sourceDoc = getDocument(docId) ?: return@withContext null
        val selectedPages = sourceDoc.activePages.filter { it.id in pageIds }
        if (selectedPages.isEmpty()) return@withContext null

        val newDocId = UUID.randomUUID().toString()
        val newDir = getDocDir(newDocId)
        val now = System.currentTimeMillis()
        val newPages = selectedPages.mapIndexed { idx, p ->
            val newPageId = UUID.randomUUID().toString()
            val newOrigName = "${newPageId}_orig.jpg"
            val newProcName = "${newPageId}_proc.jpg"
            val srcOrig = getOriginalFile(docId, p)
            val srcProc = getProcessedFile(docId, p)
            if (srcOrig.exists()) srcOrig.copyTo(File(newDir, newOrigName), overwrite = true)
            if (srcProc.exists()) srcProc.copyTo(File(newDir, newProcName), overwrite = true)
            p.copy(
                id = newPageId,
                order = idx,
                originalFileName = newOrigName,
                processedFileName = newProcName,
                updatedAt = now,
                syncState = nextPendingState(_state.value.settings),
                driveFileId = null
            )
        }
        val newDoc = ScanDocument(
            id = newDocId,
            title = "${sourceDoc.title} (مستخرج)",
            folderId = sourceDoc.folderId,
            tags = sourceDoc.tags,
            createdAt = now,
            updatedAt = now,
            source = sourceDoc.source,
            syncState = nextPendingState(_state.value.settings),
            pages = newPages,
            watermarkText = sourceDoc.watermarkText
        )
        mutate { snap -> snap.copy(documents = listOf(newDoc) + snap.documents) }
        newDoc
    }

    /**
     * Composites a freehand brush/highlight drawing onto the page's processed and original image.
     */
    suspend fun saveAnnotatedPageBitmap(docId: String, pageId: String, annotated: Bitmap) = withContext(Dispatchers.IO) {
        val doc = getDocument(docId) ?: return@withContext
        val page = doc.pages.firstOrNull { it.id == pageId } ?: return@withContext
        val origFile = getOriginalFile(docId, page)
        val procFile = getProcessedFile(docId, page)
        FileOutputStream(origFile).use { out -> annotated.compress(Bitmap.CompressFormat.JPEG, 92, out) }
        FileOutputStream(procFile).use { out -> annotated.compress(Bitmap.CompressFormat.JPEG, 90, out) }
        val now = System.currentTimeMillis()
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id != docId) d
                else d.copy(
                    pages = d.pages.map { p ->
                        if (p.id == pageId) p.copy(
                            cropQuad = CropQuad.full(),
                            rotationDegrees = 0,
                            updatedAt = now,
                            syncState = nextPendingState(snap.settings)
                        ) else p
                    },
                    updatedAt = now,
                    syncState = nextPendingState(snap.settings)
                )
            })
        }
    }

    fun addFolder(nameAr: String) {
        val clean = nameAr.trim()
        if (clean.isEmpty()) return
        val folder = DocFolder(UUID.randomUUID().toString(), clean)
        mutate { snap -> snap.copy(folders = snap.folders + folder) }
    }

    fun saveSignature(label: String, bitmap: Bitmap): SavedSignature {
        val id = UUID.randomUUID().toString()
        val fileName = "sig_${id}.png"
        FileOutputStream(File(getSignaturesDir(), fileName)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val sig = SavedSignature(id = id, label = label.ifBlank { "توقيع" }, fileName = fileName)
        mutate { snap -> snap.copy(signatures = listOf(sig) + snap.signatures) }
        return sig
    }

    fun deleteSignature(id: String) {
        val existing = _state.value.signatures.firstOrNull { it.id == id }
        if (existing != null) getSignatureFile(existing.fileName).delete()
        mutate { snap -> snap.copy(signatures = snap.signatures.filterNot { it.id == id }) }
    }

    fun updateSettings(transform: (BackupSettings) -> BackupSettings) {
        mutate { snap -> snap.copy(settings = transform(snap.settings)) }
    }

    fun setDocumentSyncState(docId: String, syncState: SyncState) {
        mutate { snap ->
            snap.copy(documents = snap.documents.map { d ->
                if (d.id == docId) d.copy(syncState = syncState) else d
            })
        }
    }

    /**
     * Merges a synced document (from Drive pull-to-refresh or restore) without silently dropping pages.
     */
    fun upsertSyncedDocument(doc: ScanDocument) {
        mutate { snap ->
            val exists = snap.documents.any { it.id == doc.id }
            val updatedList = if (exists) {
                snap.documents.map { if (it.id == doc.id) doc else it }
            } else {
                listOf(doc) + snap.documents
            }
            snap.copy(documents = updatedList)
        }
    }

    suspend fun mergeDocuments(docIds: List<String>, newTitle: String): ScanDocument? = withContext(Dispatchers.IO) {
        val sources = docIds.mapNotNull { getDocument(it) }
        if (sources.size < 2) return@withContext null
        val bitmaps = mutableListOf<Bitmap>()
        for (doc in sources) {
            for (page in doc.activePages) {
                val f = getProcessedFile(doc.id, page).takeIf { it.exists() } ?: getOriginalFile(doc.id, page)
                if (f.exists()) {
                    BitmapFactory.decodeFile(f.absolutePath)?.let { bitmaps.add(it) }
                }
            }
        }
        if (bitmaps.isEmpty()) return@withContext null
        val merged = createDocumentWithBitmaps(
            title = newTitle.ifBlank { "مستند مدمج ${generateDefaultTitle("")}".trim() },
            bitmaps = bitmaps,
            folderId = sources.first().folderId,
            source = DocumentSource.GALLERY,
            filter = FilterType.ORIGINAL
        )
        bitmaps.forEach { it.recycle() }
        merged
    }

    fun getDocumentManifestJson(doc: ScanDocument): String = gson.toJson(doc)

    fun parseDocumentManifestJson(json: String): ScanDocument? = try {
        gson.fromJson(json, ScanDocument::class.java)
    } catch (_: Exception) {
        null
    }

    private fun reindexActivePages(pages: List<ScanPage>): List<ScanPage> {
        val activeOrder = pages.filter { !it.isDeleted }.sortedBy { it.order }
            .mapIndexed { idx, p -> p.id to idx }.toMap()
        return pages.map { p ->
            val o = activeOrder[p.id]
            if (o != null) p.copy(order = o) else p
        }
    }

    private fun nextPendingState(settings: BackupSettings): SyncState =
        if (settings.accountEmail != null) SyncState.PENDING_UPLOAD else SyncState.LOCAL_ONLY
}
