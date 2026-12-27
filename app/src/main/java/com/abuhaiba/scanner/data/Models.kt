package com.abuhaiba.scanner.data

import java.util.UUID

enum class FilterType(val labelAr: String) {
    ORIGINAL("الأصل"),
    MAGIC_COLOR("سحري بدون ظلال"),
    BW("أبيض وأسود ذكي"),
    BW_STRONG("تباين حاد"),
    GRAYSCALE("رمادي"),
    LIGHTEN("تفتيح"),
    ECO_PRINT("توفير حبر"),
    SHARP_TEXT("نص واضح"),
    WARM_TONE("دافئ"),
    BLUE_INK("حبر أزرق")
}

enum class PdfPageSize(val labelAr: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    LETTER("Letter", 612, 792),
    ORIGINAL("الأصلي", 0, 0)
}

enum class ScanMode(val labelAr: String) {
    SINGLE("مستند"),
    BATCH("متعدد"),
    ID_CARD("بطاقة"),
    BOOK("كتاب"),
    RECEIPT("إيصال"),
    WHITEBOARD("سبورة بيضاء"),
    TIMESTAMP("طابع زمني"),
    PHOTO_ID("صور ID"),
    RESTORE("استعادة الصورة")
}

enum class SyncState(val labelAr: String) {
    LOCAL_ONLY("محلي فقط"),
    PENDING_UPLOAD("بانتظار الرفع"),
    SYNCING("جاري المزامنة..."),
    SYNCED("متزامن"),
    CONFLICT("تم دمج تعارض"),
    ERROR("تعذرت المزامنة")
}

enum class DocumentSource(val labelAr: String) {
    CAMERA("كاميرا"),
    GALLERY("المعرض"),
    ID_CARD("بطاقة"),
    CAMSCANNER_PDF("استيراد PDF / CamScanner"),
    CAMSCANNER_ZIP("استيراد ZIP / CamScanner")
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
)

data class CropQuad(
    val topLeft: NormalizedPoint = NormalizedPoint(0f, 0f),
    val topRight: NormalizedPoint = NormalizedPoint(1f, 0f),
    val bottomRight: NormalizedPoint = NormalizedPoint(1f, 1f),
    val bottomLeft: NormalizedPoint = NormalizedPoint(0f, 1f)
) {
    fun isFullImage(): Boolean =
        topLeft.x <= 0.005f && topLeft.y <= 0.005f &&
            topRight.x >= 0.995f && topRight.y <= 0.005f &&
            bottomRight.x >= 0.995f && bottomRight.y >= 0.995f &&
            bottomLeft.x <= 0.005f && bottomLeft.y >= 0.995f

    companion object {
        fun full() = CropQuad()
        fun insetDefault() = CropQuad(
            topLeft = NormalizedPoint(0.06f, 0.06f),
            topRight = NormalizedPoint(0.94f, 0.06f),
            bottomRight = NormalizedPoint(0.94f, 0.94f),
            bottomLeft = NormalizedPoint(0.06f, 0.94f)
        )
    }
}

/**
 * Non-destructive page model: the raw original image is always preserved so
 * users can re-crop, rotate, or switch filters even months later.
 */
data class ScanPage(
    val id: String = UUID.randomUUID().toString(),
    val order: Int = 0,
    val originalFileName: String = "",
    val processedFileName: String = "",
    val cropQuad: CropQuad = CropQuad.full(),
    val filter: FilterType = FilterType.MAGIC_COLOR,
    val brightness: Float = 0f, // -100..100
    val contrast: Float = 1f,   // 0.5..2.0
    val saturation: Float = 1f, // 0..2.0
    val sharpness: Float = 0f,  // 0..1.0
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val rotationDegrees: Int = 0,
    val ocrText: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: SyncState = SyncState.LOCAL_ONLY,
    val driveFileId: String? = null,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null
)

data class ScanDocument(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val folderId: String = DEFAULT_FOLDER_ID,
    val tags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isTrashed: Boolean = false,
    val trashedAt: Long? = null,
    val isLocked: Boolean = false,
    val source: DocumentSource = DocumentSource.CAMERA,
    val syncState: SyncState = SyncState.LOCAL_ONLY,
    val lastSyncedAt: Long? = null,
    val driveFolderId: String? = null,
    val pages: List<ScanPage> = emptyList(),
    val signatureFileName: String? = null,
    val watermarkText: String? = null
) {
    val activePages: List<ScanPage>
        get() = pages.filter { !it.isDeleted }.sortedBy { it.order }

    val deletedPages: List<ScanPage>
        get() = pages.filter { it.isDeleted }.sortedByDescending { it.deletedAt ?: 0L }

    val ocrPreview: String
        get() = activePages.mapNotNull { it.ocrText.takeIf { t -> t.isNotBlank() } }.joinToString(" ")

    companion object {
        const val DEFAULT_FOLDER_ID = "all"
    }
}

data class DocFolder(
    val id: String,
    val nameAr: String
)

data class BackupSettings(
    val accountEmail: String? = null,
    val accountName: String? = null,
    val autoBackupEnabled: Boolean = true,
    val wifiOnly: Boolean = true,
    val encryptBeforeUpload: Boolean = false,
    val encryptionPassphraseHint: String = "",
    val lastFullSyncAt: Long? = null,
    val appLockEnabled: Boolean = false,
    val appLockPin: String = "",
    val defaultFilter: FilterType = FilterType.MAGIC_COLOR,
    val useHighAccuracyModel: Boolean = false,
    val ocrLanguage: String = "ara"
)

data class SyncResult(
    val success: Boolean,
    val messageAr: String,
    val uploadedCount: Int = 0,
    val downloadedCount: Int = 0,
    val mergedConflicts: Int = 0,
    val requiresSignIn: Boolean = false
)

data class SavedSignature(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val fileName: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class ScannerStoreSnapshot(
    val documents: List<ScanDocument> = emptyList(),
    val folders: List<DocFolder> = listOf(
        DocFolder("all", "الكل"),
        DocFolder("ids", "بطاقات وهويات"),
        DocFolder("work", "عمل وعقود"),
        DocFolder("study", "دراسة وملاحظات"),
        DocFolder("receipts", "فواتير وإيصالات")
    ),
    val settings: BackupSettings = BackupSettings(),
    val signatures: List<SavedSignature> = emptyList()
)
