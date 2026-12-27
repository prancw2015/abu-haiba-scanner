package com.abuhaiba.scanner.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowBackIos
import androidx.compose.material.icons.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.ScannerStoreSnapshot
import com.abuhaiba.scanner.engine.CamScannerImportEngine
import com.abuhaiba.scanner.engine.DriveSyncManager
import com.abuhaiba.scanner.engine.ExportEngine
import com.abuhaiba.scanner.engine.PdfEngine
import com.abuhaiba.scanner.engine.QuickBeamBridge
import com.abuhaiba.scanner.ui.components.FormatUtils
import com.abuhaiba.scanner.ui.components.SignaturePadDialog
import com.abuhaiba.scanner.ui.components.SyncStatusBadge
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DocumentDetailScreen(
    docId: String,
    snapshot: ScannerStoreSnapshot,
    repository: ScannerRepository,
    driveSync: DriveSyncManager,
    onEditPage: (pageId: String) -> Unit,
    onAddPagesViaCamera: () -> Unit,
    onOpenCloudSettings: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val doc = snapshot.documents.firstOrNull { it.id == docId }
    if (doc == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    var isRefreshing by remember { mutableStateOf(false) }
    var isGridView by remember { mutableStateOf(false) }
    var selectedPageIds by remember { mutableStateOf(setOf<String>()) }
    val isSelectionMode = selectedPageIds.isNotEmpty()

    var showMoreSheet by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember(doc.title) { mutableStateOf(doc.title) }
    var showTagDialog by remember { mutableStateOf(false) }
    var newTagText by remember { mutableStateOf("") }
    var showWatermarkDialog by remember { mutableStateOf(false) }
    var watermarkText by remember(doc.watermarkText) { mutableStateOf(doc.watermarkText.orEmpty()) }
    var showSignatureDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var selectedTargetMb by remember { mutableStateOf<Int?>(null) }
    var selectedPageSize by remember { mutableStateOf(com.abuhaiba.scanner.data.PdfPageSize.A4) }
    var showDeletedPagesDialog by remember { mutableStateOf(false) }
    var showCloudDeleteDialog by remember { mutableStateOf(false) }
    var showFullOcrDialog by remember { mutableStateOf(false) }
    var fullOcrText by remember { mutableStateOf("") }
    var isRunningOcr by remember { mutableStateOf(false) }

    val addGalleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                CamScannerImportEngine.appendImagesToDocument(context, repository, doc.id, uris)
                snackbarHostState.showSnackbar("تمت إضافة ${uris.size} صورة للمستند")
            }
        }
    }

    fun triggerPullToRefreshSync() {
        if (isRefreshing) return
        isRefreshing = true
        scope.launch {
            val result = driveSync.syncDocument(doc.id)
            isRefreshing = false
            val action = snackbarHostState.showSnackbar(
                message = result.messageAr,
                actionLabel = if (result.requiresSignIn) "تسجيل الدخول" else null,
                duration = SnackbarDuration.Long
            )
            if (action == SnackbarResult.ActionPerformed && result.requiresSignIn) {
                onOpenCloudSettings()
            }
        }
    }

    fun toggleSelect(pageId: String) {
        selectedPageIds = if (pageId in selectedPageIds) selectedPageIds - pageId else selectedPageIds + pageId
    }

    val firstPageThumb = doc.activePages.firstOrNull()?.let { p ->
        repository.getProcessedFile(doc.id, p).takeIf { it.exists() } ?: repository.getOriginalFile(doc.id, p)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    title = { Text("تم تحديد ${selectedPageIds.size}", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = { selectedPageIds = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "إلغاء التحديد")
                        }
                    },
                    actions = {
                        val allSelected = selectedPageIds.size == doc.activePages.size && doc.activePages.isNotEmpty()
                        TextButton(onClick = {
                            selectedPageIds = if (allSelected) emptySet() else doc.activePages.map { it.id }.toSet()
                        }) {
                            Text(if (allSelected) "إلغاء الكل" else "اختر الكل", fontWeight = FontWeight.Bold)
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    doc.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f, fill = false).clickable { showRenameDialog = true }
                                )
                                if (doc.isLocked) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.Default.Lock, contentDescription = "مقفل", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable { showTagDialog = true }
                                ) {
                                    Text(
                                        "+ بطاقة",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "${doc.activePages.size} صفحات",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(6.dp))
                                SyncStatusBadge(state = doc.syncState, compact = true)
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "رجوع") }
                    },
                    actions = {
                        IconButton(onClick = { isGridView = !isGridView }) {
                            Icon(
                                if (isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                                contentDescription = if (isGridView) "عرض متصل" else "عرض الشبكة"
                            )
                        }
                        IconButton(onClick = { triggerPullToRefreshSync() }) {
                            Icon(Icons.Default.CloudSync, contentDescription = "مزامنة الآن")
                        }
                        IconButton(onClick = { showMoreSheet = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "المزيد")
                        }
                    }
                )
            }
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 8.dp) {
                if (isSelectionMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        BottomAction(Icons.Default.ContentCut, "استخراج") {
                            val ids = selectedPageIds
                            selectedPageIds = emptySet()
                            scope.launch {
                                val newDoc = repository.extractPagesToNewDocument(doc.id, ids)
                                if (newDoc != null) {
                                    snackbarHostState.showSnackbar("تم استخراج ${ids.size} صفحة إلى مستند جديد")
                                }
                            }
                        }
                        BottomAction(Icons.Default.Share, "مشاركة") {
                            val ids = selectedPageIds
                            selectedPageIds = emptySet()
                            scope.launch {
                                val extracted = repository.extractPagesToNewDocument(doc.id, ids)
                                if (extracted != null) {
                                    val pdf = PdfEngine.exportDocumentToPdf(repository, extracted)
                                    QuickBeamBridge.shareFile(context, pdf, "application/pdf", preferQuickBeam = false)
                                }
                            }
                        }
                        BottomAction(Icons.Default.Delete, "حذف", tint = Color(0xFFDC2626)) {
                            val ids = selectedPageIds
                            selectedPageIds = emptySet()
                            repository.softDeletePages(doc.id, ids)
                            scope.launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = "تم حذف ${ids.size} صفحة",
                                    actionLabel = "تراجع",
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    ids.forEach { repository.restoreDeletedPage(doc.id, it) }
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        BottomAction(Icons.Default.AddAPhoto, "إضافة") { showAddSheet = true }
                        BottomAction(Icons.Default.Edit, "تحرير PDF") {
                            doc.activePages.firstOrNull()?.let { onEditPage(it.id) }
                        }
                        BottomAction(Icons.Default.Share, "مشاركة") {
                            scope.launch {
                                val pdf = PdfEngine.exportDocumentToPdf(repository, doc)
                                QuickBeamBridge.shareFile(context, pdf, "application/pdf", preferQuickBeam = false)
                            }
                        }
                        BottomAction(Icons.Default.PictureAsPdf, "PDF") { showExportDialog = true }
                        BottomAction(Icons.Default.MoreHoriz, "المزيد") { showMoreSheet = true }
                    }
                }
            }
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { triggerPullToRefreshSync() },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Tags strip if any tags exist
                if (doc.tags.isNotEmpty() && !isSelectionMode) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(doc.tags) { tag ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.clickable { repository.removeTagFromDocument(doc.id, tag) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.Label, contentDescription = null, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tag, fontSize = 11.sp)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.Default.Close, contentDescription = "إزالة", modifier = Modifier.size(11.dp))
                                }
                            }
                        }
                    }
                }

                if (isGridView) {
                    // CamScanner-style 2-column thumbnail grid with multi-select & page reorder
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(14.dp, 10.dp, 14.dp, 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(doc.activePages, key = { _, p -> p.id }) { index, page ->
                            val imgFile = repository.getProcessedFile(doc.id, page).takeIf { it.exists() }
                                ?: repository.getOriginalFile(doc.id, page)
                            val isSelected = page.id in selectedPageIds
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                modifier = Modifier
                                    .border(
                                        width = if (isSelected) 2.5.dp else 0.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .combinedClickable(
                                        onClick = {
                                            if (isSelectionMode) toggleSelect(page.id)
                                            else onEditPage(page.id)
                                        },
                                        onLongClick = { toggleSelect(page.id) }
                                    )
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(0.76f)
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        AsyncImage(
                                            model = imgFile,
                                            contentDescription = "صفحة ${index + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                                        ) {
                                            Text(
                                                "${index + 1}",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                        Icon(
                                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = "تحديد",
                                            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(22.dp)
                                                .clickable { toggleSelect(page.id) }
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            enabled = index > 0,
                                            onClick = { repository.movePage(doc.id, page.id, -1) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Default.ArrowForwardIos, contentDescription = "تقديم", modifier = Modifier.size(14.dp))
                                        }
                                        IconButton(
                                            onClick = { onEditPage(page.id) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "تعديل", modifier = Modifier.size(16.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                repository.softDeletePage(doc.id, page.id)
                                                scope.launch {
                                                    val res = snackbarHostState.showSnackbar(
                                                        message = "تم حذف الصفحة ${index + 1}",
                                                        actionLabel = "تراجع",
                                                        duration = SnackbarDuration.Short
                                                    )
                                                    if (res == SnackbarResult.ActionPerformed) {
                                                        repository.restoreDeletedPage(doc.id, page.id)
                                                    }
                                                }
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "حذف", tint = Color(0xFFDC2626), modifier = Modifier.size(16.dp))
                                        }
                                        IconButton(
                                            enabled = index < doc.activePages.lastIndex,
                                            onClick = { repository.movePage(doc.id, page.id, 1) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Default.ArrowBackIos, contentDescription = "تأخير", modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // CamScanner-style continuous vertical scroll mode
                    LazyColumn(
                        contentPadding = PaddingValues(14.dp, 10.dp, 14.dp, 28.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(doc.activePages, key = { _, p -> p.id }) { index, page ->
                            val imgFile = repository.getProcessedFile(doc.id, page).takeIf { it.exists() }
                                ?: repository.getOriginalFile(doc.id, page)
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                modifier = Modifier.fillMaxWidth().clickable { onEditPage(page.id) }
                            ) {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    AsyncImage(
                                        model = imgFile,
                                        contentDescription = "صفحة ${index + 1}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                                    ) {
                                        Text(
                                            "${index + 1}/${doc.activePages.size}",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Inline "+ إضافة" button right below the last page (like CamScanner)
                        item {
                            OutlinedButton(
                                onClick = { showAddSheet = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("إضافة صفحات جديدة")
                            }
                        }
                    }
                }
            }
        }
    }

    // Add pages sheet (Camera / Gallery)
    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                Text("إضافة صفحات", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(10.dp))
                SheetActionRow(Icons.Default.AddAPhoto, "التقاط بالكاميرا") {
                    showAddSheet = false
                    onAddPagesViaCamera()
                }
                SheetActionRow(Icons.Default.AddPhotoAlternate, "استيراد صور من المعرض") {
                    showAddSheet = false
                    addGalleryLauncher.launch("image/*")
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // CamScanner-style "أكثر" (More) Bottom Sheet
    if (showMoreSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    if (firstPageThumb != null && firstPageThumb.exists()) {
                        AsyncImage(
                            model = firstPageThumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                doc.title,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            IconButton(
                                onClick = { showMoreSheet = false; showRenameDialog = true },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "تعديل الاسم", modifier = Modifier.size(16.dp))
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.clickable { showMoreSheet = false; showTagDialog = true }
                        ) {
                            Text(
                                "+ بطاقة",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                HorizontalDivider()
                Spacer(Modifier.height(6.dp))

                SheetActionRow(Icons.Default.Draw, "التوقيع الإلكتروني") {
                    showMoreSheet = false
                    showSignatureDialog = true
                }
                SheetActionRow(Icons.Default.Edit, "استخراج النص من كل الصفحات (OCR عربي)") {
                    showMoreSheet = false
                    if (isRunningOcr) return@SheetActionRow
                    isRunningOcr = true
                    scope.launch {
                        if (!com.abuhaiba.scanner.engine.ModelManager.isOcrDownloaded(context)) {
                            snackbarHostState.showSnackbar("جاري تحميل OCR فائق الدقة (28 MB) لأول مرة...")
                            val dl = com.abuhaiba.scanner.engine.ModelManager.downloadOcrBestModels(context) { _, _ -> }
                            if (dl.isFailure) {
                                isRunningOcr = false
                                snackbarHostState.showSnackbar(dl.exceptionOrNull()?.message ?: "تعذر تحميل OCR")
                                return@launch
                            }
                        }
                        val lang = snapshot.settings.ocrLanguage.ifBlank { "ara" }
                        val sb = StringBuilder()
                        doc.activePages.forEachIndexed { idx, p ->
                            val f = repository.getProcessedFile(doc.id, p).takeIf { it.exists() }
                                ?: repository.getOriginalFile(doc.id, p)
                            if (f.exists()) {
                                val res = com.abuhaiba.scanner.engine.OcrEngine.recognizeFile(context, f, languages = lang)
                                val txt = res.getOrDefault("")
                                if (txt.isNotBlank()) {
                                    repository.updatePageOcrText(doc.id, p.id, txt)
                                    if (sb.isNotEmpty()) sb.append("\n\n--- صفحة ${idx + 1} ---\n")
                                    sb.append(txt)
                                }
                            }
                        }
                        isRunningOcr = false
                        fullOcrText = sb.toString()
                        showFullOcrDialog = true
                    }
                }
                SheetActionRow(Icons.Default.PictureAsPdf, "تصدير إلى Word (.doc)") {
                    showMoreSheet = false
                    scope.launch {
                        val wordFile = ExportEngine.exportDocumentToWordDoc(repository, doc)
                        snackbarHostState.showSnackbar("تم إنشاء ملف Word (${FormatUtils.formatBytes(wordFile.length())})")
                        QuickBeamBridge.shareFile(context, wordFile, "application/msword", preferQuickBeam = false)
                    }
                }
                SheetActionRow(Icons.Default.WaterDrop, "علامة مائية مخصصة") {
                    showMoreSheet = false
                    showWatermarkDialog = true
                }
                SheetActionRow(
                    if (doc.isLocked) Icons.Default.LockOpen else Icons.Default.Lock,
                    if (doc.isLocked) "إلغاء قفل المستند" else "قفل المستند"
                ) {
                    showMoreSheet = false
                    repository.toggleDocumentLock(doc.id)
                    scope.launch {
                        snackbarHostState.showSnackbar(if (doc.isLocked) "تم إلغاء قفل المستند" else "تم قفل المستند")
                    }
                }
                SheetActionRow(Icons.Default.GridView, "إعادة ترتيب / تحديد الصفحات") {
                    showMoreSheet = false
                    isGridView = true
                }
                SheetActionRow(
                    Icons.Default.Send,
                    if (QuickBeamBridge.isQuickBeamInstalled(context)) "إرسال عبر QuickBeam" else "مشاركة كـ PDF"
                ) {
                    showMoreSheet = false
                    scope.launch {
                        val pdf = PdfEngine.exportDocumentToPdf(repository, doc)
                        QuickBeamBridge.shareFile(context, pdf, "application/pdf", preferQuickBeam = true)
                    }
                }
                if (doc.deletedPages.isNotEmpty()) {
                    SheetActionRow(Icons.Default.RestoreFromTrash, "استرجاع صفحات محذوفة (${doc.deletedPages.size})") {
                        showMoreSheet = false
                        showDeletedPagesDialog = true
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                if (snapshot.settings.accountEmail != null || doc.driveFolderId != null) {
                    SheetActionRow(Icons.Default.CloudOff, "حذف المستند من السحابة (Drive)", tint = Color(0xFFD97706)) {
                        showMoreSheet = false
                        showCloudDeleteDialog = true
                    }
                }
                SheetActionRow(Icons.Default.Delete, "نقل لسلة المهملات", tint = Color(0xFFDC2626)) {
                    showMoreSheet = false
                    repository.trashDocument(doc.id)
                    onBack()
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showTagDialog) {
        AlertDialog(
            onDismissRequest = { showTagDialog = false },
            title = { Text("إضافة بطاقة / وسم") },
            text = {
                OutlinedTextField(
                    value = newTagText,
                    onValueChange = { newTagText = it },
                    label = { Text("مثال: مهم، دراسة، فواتير") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    repository.addTagToDocument(doc.id, newTagText)
                    newTagText = ""
                    showTagDialog = false
                }) { Text("إضافة") }
            },
            dismissButton = { TextButton(onClick = { showTagDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("إعادة تسمية المستند") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = { repository.renameDocument(doc.id, renameText); showRenameDialog = false }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showWatermarkDialog) {
        AlertDialog(
            onDismissRequest = { showWatermarkDialog = false },
            title = { Text("علامة مائية مخصصة (اختياري)") },
            text = {
                OutlinedTextField(
                    value = watermarkText,
                    onValueChange = { watermarkText = it },
                    label = { Text("مثال: نسخة للمعاينة فقط") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = { repository.updateWatermark(doc.id, watermarkText); showWatermarkDialog = false }) { Text("تطبيق") }
            },
            dismissButton = { TextButton(onClick = { showWatermarkDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showSignatureDialog) {
        SignaturePadDialog(
            onDismiss = { showSignatureDialog = false },
            onSave = { label, bmp ->
                val saved = repository.saveSignature(label, bmp)
                repository.attachSignatureToDocument(doc.id, saved.fileName)
                showSignatureDialog = false
                scope.launch { snackbarHostState.showSnackbar("تم إرفاق التوقيع بالصفحة الأخيرة عند تصدير PDF") }
            }
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("تصدير وحفظ PDF") },
            text = {
                Column {
                    Text("مقاس الصفحة:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.abuhaiba.scanner.data.PdfPageSize.entries.forEach { sz ->
                            FilterChip(
                                selected = selectedPageSize == sz,
                                onClick = { selectedPageSize = sz },
                                label = { Text(sz.labelAr, fontSize = 12.sp) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("الحد الأقصى لحجم الملف:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "الأعلى", 1 to "1 MB", 2 to "2 MB", 5 to "5 MB").forEach { (mb, label) ->
                            FilterChip(
                                selected = selectedTargetMb == mb,
                                onClick = { selectedTargetMb = mb },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (doc.signatureFileName != null) {
                        Text("✓ مرفق توقيع إلكتروني بالصفحة الأخيرة", fontSize = 12.sp, color = Color(0xFF059669))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showExportDialog = false
                    scope.launch {
                        val maxBytes = selectedTargetMb?.let { it.toLong() * 1024L * 1024L }
                        val pdf = PdfEngine.exportDocumentToPdf(repository, doc, targetMaxBytes = maxBytes, pageSize = selectedPageSize)
                        snackbarHostState.showSnackbar("تم إنشاء PDF بحجم ${FormatUtils.formatBytes(pdf.length())}")
                        QuickBeamBridge.shareFile(context, pdf, "application/pdf", preferQuickBeam = false)
                    }
                }) { Text("مشاركة") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        showExportDialog = false
                        scope.launch {
                            val maxBytes = selectedTargetMb?.let { it.toLong() * 1024L * 1024L }
                            val pdf = PdfEngine.exportDocumentToPdf(repository, doc, targetMaxBytes = maxBytes, pageSize = selectedPageSize)
                            val res = ExportEngine.saveFileToDevice(context, pdf, "application/pdf", isImage = false)
                            snackbarHostState.showSnackbar(res.getOrElse { it.message ?: "تعذر الحفظ" }, duration = SnackbarDuration.Long)
                        }
                    }) { Text("حفظ بالجهاز") }
                    TextButton(onClick = { showExportDialog = false }) { Text("إلغاء") }
                }
            }
        )
    }

    if (showDeletedPagesDialog) {
        AlertDialog(
            onDismissRequest = { showDeletedPagesDialog = false },
            title = { Text("صفحات محذوفة (يمكن استرجاعها)") },
            text = {
                Column {
                    doc.deletedPages.forEachIndexed { idx, p ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("صفحة محذوفة #${idx + 1} (${FormatUtils.formatDate(p.deletedAt)})", fontSize = 12.sp)
                            IconButton(onClick = { repository.restoreDeletedPage(doc.id, p.id) }) {
                                Icon(Icons.Default.RestoreFromTrash, contentDescription = "استرجاع", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDeletedPagesDialog = false }) { Text("إغلاق") } }
        )
    }

    if (showCloudDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showCloudDeleteDialog = false },
            title = { Text("حذف المستند من السحابة؟") },
            text = {
                Text(
                    "سيتم حذف «${doc.title}» من Google Drive فقط، وتبقى نسختك المحلية محفوظة على الجهاز.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCloudDeleteDialog = false
                        scope.launch {
                            val res = driveSync.deleteDocumentFromDrive(doc.id)
                            snackbarHostState.showSnackbar(res.messageAr, duration = SnackbarDuration.Long)
                        }
                    }
                ) { Text("حذف من Drive") }
            },
            dismissButton = {
                TextButton(onClick = { showCloudDeleteDialog = false }) { Text("إلغاء") }
            }
        )
    }
    if (isRunningOcr) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("جاري استخراج النص (OCR)...") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Text("يرجى الانتظار بينما تتم قراءة كل الصفحات أوفلاين...", fontSize = 13.sp)
                }
            },
            confirmButton = {}
        )
    }

    if (showFullOcrDialog) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        AlertDialog(
            onDismissRequest = { showFullOcrDialog = false },
            title = { Text("النص المستخرج من المستند") },
            text = {
                OutlinedTextField(
                    value = fullOcrText,
                    onValueChange = { fullOcrText = it },
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                    placeholder = { Text("لم يُعثر على نص واضح في الصفحات") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OCR Text", fullOcrText))
                    showFullOcrDialog = false
                    scope.launch { snackbarHostState.showSnackbar("تم نسخ النص الكامل للحافظة") }
                }) { Text("نسخ النص") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, fullOcrText)
                        }
                        context.startActivity(android.content.Intent.createChooser(sendIntent, "مشاركة النص"))
                    }) { Text("مشاركة") }
                    TextButton(onClick = { showFullOcrDialog = false }) { Text("إغلاق") }
                }
            }
        )
    }
}

@Composable
private fun BottomAction(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 14.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}
