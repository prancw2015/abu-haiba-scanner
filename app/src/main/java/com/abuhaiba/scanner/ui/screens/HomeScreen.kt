package com.abuhaiba.scanner.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScanMode
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.ScannerStoreSnapshot
import com.abuhaiba.scanner.ui.components.FormatUtils
import com.abuhaiba.scanner.ui.components.SyncStatusBadge

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    snapshot: ScannerStoreSnapshot,
    repository: ScannerRepository,
    onOpenDocument: (String) -> Unit,
    onStartScan: (ScanMode) -> Unit,
    onImportImages: () -> Unit,
    onImportPdf: () -> Unit,
    onImportZip: () -> Unit,
    onOpenCloudSettings: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFolderId by remember { mutableStateOf("all") }
    var isGridView by remember { mutableStateOf(true) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var docForAction by remember { mutableStateOf<ScanDocument?>(null) }

    val filteredDocs = remember(snapshot.documents, searchQuery, selectedFolderId) {
        snapshot.documents
            .filter { !it.isTrashed }
            .filter { selectedFolderId == "all" || it.folderId == selectedFolderId }
            .filter { doc ->
                val q = searchQuery.trim()
                if (q.isEmpty()) true
                else doc.title.contains(q, ignoreCase = true) ||
                    doc.ocrPreview.contains(q, ignoreCase = true) ||
                    doc.tags.any { it.contains(q, ignoreCase = true) }
            }
            .sortedByDescending { it.updatedAt }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onStartScan(ScanMode.BATCH) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape
            ) {
                Icon(Icons.Default.CameraAlt, contentDescription = "مسح جديد", modifier = Modifier.size(28.dp))
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "ABU HAIBA Scanner",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (snapshot.settings.accountEmail != null)
                            "متصل: ${snapshot.settings.accountEmail}"
                        else
                            "وضع أوفلاين • بدون إعلانات ولا علامة مائية",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row {
                    IconButton(onClick = { isGridView = !isGridView }) {
                        Icon(
                            if (isGridView) Icons.Default.ViewList else Icons.Default.GridView,
                            contentDescription = "تبديل العرض"
                        )
                    }
                    IconButton(onClick = onOpenCloudSettings) {
                        Icon(
                            Icons.Default.CloudDone,
                            contentDescription = "النسخ الاحتياطي",
                            tint = if (snapshot.settings.accountEmail != null)
                                Color(0xFF059669) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Search Bar (searches title, tags, and OCR text)
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("ابحث بالاسم أو نص داخل المستند (OCR)...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "مسح")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )

            Spacer(Modifier.height(12.dp))

            // Quick Actions strip (CamScanner style)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item { QuickActionPill("مسح مستند", Icons.Default.CameraAlt, Color(0xFF0D9488)) { onStartScan(ScanMode.SINGLE) } }
                item { QuickActionPill("بطاقة وش وضهر", Icons.Default.Badge, Color(0xFF0284C7)) { onStartScan(ScanMode.ID_CARD) } }
                item { QuickActionPill("استيراد صور", Icons.Default.PhotoLibrary, Color(0xFF7C3AED), onImportImages) }
                item { QuickActionPill("استيراد PDF", Icons.Default.PictureAsPdf, Color(0xFFDC2626), onImportPdf) }
                item { QuickActionPill("CamScanner ZIP", Icons.Default.FolderZip, Color(0xFFD97706), onImportZip) }
            }

            Spacer(Modifier.height(10.dp))

            // Folders row
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(snapshot.folders, key = { it.id }) { folder ->
                    FilterChip(
                        selected = selectedFolderId == folder.id,
                        onClick = { selectedFolderId = folder.id },
                        label = { Text(folder.nameAr, fontSize = 12.sp) }
                    )
                }
                item {
                    IconButton(onClick = { showNewFolderDialog = true }) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "مجلد جديد")
                    }
                }
            }

            // Documents list/grid
            if (filteredDocs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "لا توجد مستندات بعد",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "اضغط زر الكاميرا للمسح أو استورد PDF/ZIP من CamScanner",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        val cover = doc.activePages.firstOrNull()?.let {
                            repository.getProcessedFile(doc.id, it).takeIf { f -> f.exists() }
                                ?: repository.getOriginalFile(doc.id, it)
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onOpenDocument(doc.id) },
                                    onLongClick = { docForAction = doc }
                                ),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(0.82f)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    if (cover != null && cover.exists()) {
                                        AsyncImage(
                                            model = cover,
                                            contentDescription = doc.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            Icons.Default.Description,
                                            contentDescription = null,
                                            modifier = Modifier.align(Alignment.Center).size(40.dp),
                                            tint = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                    // Page count badge
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    ) {
                                        Text(
                                            "${doc.activePages.size} ص",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    // Sync badge
                                    SyncStatusBadge(
                                        state = doc.syncState,
                                        compact = true,
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                                    )
                                    if (doc.isLocked) {
                                        Icon(
                                            Icons.Default.Lock,
                                            contentDescription = "محمي",
                                            tint = Color.White,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                                                .padding(4.dp)
                                                .size(14.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        doc.title,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        FormatUtils.formatDate(doc.updatedAt),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        val cover = doc.activePages.firstOrNull()?.let {
                            repository.getProcessedFile(doc.id, it).takeIf { f -> f.exists() }
                                ?: repository.getOriginalFile(doc.id, it)
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onOpenDocument(doc.id) },
                                    onLongClick = { docForAction = doc }
                                ),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(62.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    if (cover != null && cover.exists()) {
                                        AsyncImage(
                                            model = cover,
                                            contentDescription = doc.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(doc.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${doc.activePages.size} صفحات • ${FormatUtils.formatDate(doc.updatedAt)}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    SyncStatusBadge(state = doc.syncState)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("مجلد جديد") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("اسم المجلد") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    repository.addFolder(newFolderName)
                    newFolderName = ""
                    showNewFolderDialog = false
                }) { Text("إنشاء") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("إلغاء") }
            }
        )
    }

    docForAction?.let { target ->
        AlertDialog(
            onDismissRequest = { docForAction = null },
            title = { Text(target.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(onClick = {
                        repository.toggleDocumentLock(target.id)
                        docForAction = null
                    }) {
                        Text(if (target.isLocked) "إلغاء قفل المستند" else "قفل المستند (خزنة)")
                    }
                    TextButton(onClick = {
                        repository.trashDocument(target.id)
                        docForAction = null
                    }) {
                        Text("نقل إلى سلة المهملات", color = Color(0xFFDC2626))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { docForAction = null }) { Text("إغلاق") }
            }
        )
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.12f),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
