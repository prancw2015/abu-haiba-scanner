package com.abuhaiba.scanner.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowBackIos
import androidx.compose.material.icons.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.abuhaiba.scanner.engine.PdfEngine
import com.abuhaiba.scanner.engine.QuickBeamBridge
import com.abuhaiba.scanner.ui.components.FormatUtils
import com.abuhaiba.scanner.ui.components.SignaturePadDialog
import com.abuhaiba.scanner.ui.components.SyncStatusBadge
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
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
    var showMenu by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember(doc.title) { mutableStateOf(doc.title) }
    var showWatermarkDialog by remember { mutableStateOf(false) }
    var watermarkText by remember(doc.watermarkText) { mutableStateOf(doc.watermarkText.orEmpty()) }
    var showSignatureDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var selectedTargetMb by remember { mutableStateOf<Int?>(null) } // null = original quality
    var showDeletedPagesDialog by remember { mutableStateOf(false) }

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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${doc.activePages.size} صفحات • اسحب لأسفل للمزامنة",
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
                    IconButton(onClick = { triggerPullToRefreshSync() }) {
                        Icon(Icons.Default.CloudSync, contentDescription = "مزامنة الآن")
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "المزيد")
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("إعادة تسمية") },
                            onClick = { showMenu = false; showRenameDialog = true }
                        )
                        DropdownMenuItem(
                            text = { Text("علامة مائية مخصصة") },
                            onClick = { showMenu = false; showWatermarkDialog = true }
                        )
                        DropdownMenuItem(
                            text = { Text("إضافة توقيع") },
                            onClick = { showMenu = false; showSignatureDialog = true }
                        )
                        if (doc.deletedPages.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("استرجاع صفحات محذوفة (${doc.deletedPages.size})") },
                                onClick = { showMenu = false; showDeletedPagesDialog = true }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("نقل لسلة المهملات", color = Color(0xFFDC2626)) },
                            onClick = { showMenu = false; repository.trashDocument(doc.id); onBack() }
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 6.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    BottomAction(Icons.Default.AddAPhoto, "تصوير", onAddPagesViaCamera)
                    BottomAction(Icons.Default.AddPhotoAlternate, "إضافة صور") { addGalleryLauncher.launch("image/*") }
                    BottomAction(Icons.Default.Draw, "توقيع") { showSignatureDialog = true }
                    BottomAction(Icons.Default.PictureAsPdf, "PDF") { showExportDialog = true }
                    BottomAction(
                        Icons.Default.Send,
                        if (QuickBeamBridge.isQuickBeamInstalled(context)) "QuickBeam" else "مشاركة"
                    ) {
                        scope.launch {
                            val pdf = PdfEngine.exportDocumentToPdf(repository, doc)
                            QuickBeamBridge.shareFile(
                                context = context,
                                file = pdf,
                                mimeType = "application/pdf",
                                preferQuickBeam = true
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        // Pull-to-refresh inside the open document triggers per-document Google Drive sync!
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { triggerPullToRefreshSync() },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(doc.activePages, key = { _, p -> p.id }) { index, page ->
                    val imgFile = repository.getProcessedFile(doc.id, page).takeIf { it.exists() }
                        ?: repository.getOriginalFile(doc.id, page)
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        modifier = Modifier.clickable { onEditPage(page.id) }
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
                                SyncStatusBadge(
                                    state = page.syncState,
                                    compact = true,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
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
        }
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
            title = { Text("تصدير PDF (بدون علامة مائية)") },
            text = {
                Column {
                    Text("اختر الحد الأقصى لحجم الملف:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to "الأعلى", 1 to "1 MB", 2 to "2 MB", 5 to "5 MB").forEach { (mb, label) ->
                            FilterChip(
                                selected = selectedTargetMb == mb,
                                onClick = { selectedTargetMb = mb },
                                label = { Text(label, fontSize = 12.sp) }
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
                        val pdf = PdfEngine.exportDocumentToPdf(repository, doc, targetMaxBytes = maxBytes)
                        snackbarHostState.showSnackbar("تم إنشاء PDF بحجم ${FormatUtils.formatBytes(pdf.length())}")
                        QuickBeamBridge.shareFile(context, pdf, "application/pdf", preferQuickBeam = false)
                    }
                }) { Text("تصدير ومشاركة") }
            },
            dismissButton = { TextButton(onClick = { showExportDialog = false }) { Text("إلغاء") } }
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
}

@Composable
private fun BottomAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
