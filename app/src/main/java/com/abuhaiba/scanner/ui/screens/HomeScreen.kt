package com.abuhaiba.scanner.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.abuhaiba.scanner.R
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScanMode
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.ScannerStoreSnapshot
import com.abuhaiba.scanner.ui.components.FormatUtils
import com.abuhaiba.scanner.ui.components.SyncStatusBadge
import kotlinx.coroutines.launch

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
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFolderId by remember { mutableStateOf("all") }
    var isGridView by remember { mutableStateOf(true) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var docForAction by remember { mutableStateOf<ScanDocument?>(null) }

    // Multi-select state
    var selectedDocIds by remember { mutableStateOf(setOf<String>()) }
    val isSelectionMode = selectedDocIds.isNotEmpty()
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }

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

    fun toggleSelect(docId: String) {
        selectedDocIds = if (docId in selectedDocIds) selectedDocIds - docId else selectedDocIds + docId
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (!isSelectionMode) {
                ExtendedFloatingActionButton(
                    onClick = { onStartScan(ScanMode.BATCH) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(18.dp),
                    icon = { Icon(Icons.Default.CameraAlt, contentDescription = "مسح جديد", modifier = Modifier.size(22.dp)) },
                    text = { Text("مسح جديد", fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Header OR Multi-Select Top Action Bar
            if (isSelectionMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { selectedDocIds = emptySet() }) {
                                Icon(Icons.Default.Close, contentDescription = "إلغاء التحديد")
                            }
                            Text(
                                text = "تم تحديد ${selectedDocIds.size}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val allSelected = selectedDocIds.size == filteredDocs.size && filteredDocs.isNotEmpty()
                            TextButton(onClick = {
                                selectedDocIds = if (allSelected) emptySet() else filteredDocs.map { it.id }.toSet()
                            }) {
                                Icon(Icons.Default.SelectAll, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (allSelected) "إلغاء الكل" else "تحديد الكل", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            IconButton(onClick = { showDeleteSelectedConfirm = true }) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف المحدد", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            } else {
                // Modern Branded Header with new 3D icon
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_app_logo_3d),
                            contentDescription = "ABU HAIBA Scanner",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "ABU HAIBA Scanner",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "${filteredDocs.size} مستند • ${if (snapshot.settings.accountEmail != null) "متصل بالسحابة" else "أوفلاين مجاني"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            IconButton(onClick = { isGridView = !isGridView }, modifier = Modifier.size(38.dp)) {
                                Icon(
                                    if (isGridView) Icons.Default.ViewList else Icons.Default.GridView,
                                    contentDescription = "تبديل العرض",
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            IconButton(onClick = onOpenCloudSettings, modifier = Modifier.size(38.dp)) {
                                Icon(
                                    if (snapshot.settings.accountEmail != null) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                    contentDescription = "النسخ الاحتياطي",
                                    modifier = Modifier.size(19.dp),
                                    tint = if (snapshot.settings.accountEmail != null) Color(0xFF059669) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Polished Search Bar
            if (!isSelectionMode) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("ابحث بالاسم أو الوسوم أو النص...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "مسح", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                        focusedBorderColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )

                Spacer(Modifier.height(12.dp))

                // Quick Action Tiles (Flagship rounded card style)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item { QuickActionTile("مسح ذكي", Icons.Default.CameraAlt, Color(0xFF0B7A72)) { onStartScan(ScanMode.SINGLE) } }
                    item { QuickActionTile("بطاقة", Icons.Default.Badge, Color(0xFF0284C7)) { onStartScan(ScanMode.ID_CARD) } }
                    item { QuickActionTile("صور", Icons.Default.PhotoLibrary, Color(0xFF7C3AED), onImportImages) }
                    item { QuickActionTile("PDF", Icons.Default.PictureAsPdf, Color(0xFFE11D48), onImportPdf) }
                    item { QuickActionTile("ZIP", Icons.Default.FolderZip, Color(0xFFD97706), onImportZip) }
                }

                Spacer(Modifier.height(10.dp))

                // Folders Strip
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(snapshot.folders, key = { it.id }) { folder ->
                        val selected = selectedFolderId == folder.id
                        FilterChip(
                            selected = selected,
                            onClick = { selectedFolderId = folder.id },
                            shape = RoundedCornerShape(12.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            label = { Text(folder.nameAr, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) }
                        )
                    }
                    item {
                        IconButton(onClick = { showNewFolderDialog = true }) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "مجلد جديد", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // Documents Grid / List
            if (filteredDocs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(82.dp)
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                                        )
                                    ),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "لا توجد مستندات بعد",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "اضغط «مسح جديد» لبدء المسح الذكي أو استورد PDF/صور",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 100.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        val isSelected = doc.id in selectedDocIds
                        val cover = doc.activePages.firstOrNull()?.let {
                            repository.getProcessedFile(doc.id, it).takeIf { f -> f.exists() }
                                ?: repository.getOriginalFile(doc.id, it)
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) toggleSelect(doc.id)
                                        else onOpenDocument(doc.id)
                                    },
                                    onLongClick = { toggleSelect(doc.id) }
                                ),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 4.dp else 1.dp)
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
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    ) {
                                        Text(
                                            "${doc.activePages.size} ص",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (isSelectionMode) {
                                        Icon(
                                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = "تحديد",
                                            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(8.dp)
                                                .size(24.dp)
                                                .background(Color.Black.copy(alpha = 0.35f), CircleShape)
                                        )
                                    } else {
                                        SyncStatusBadge(
                                            state = doc.syncState,
                                            compact = true,
                                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                                        )
                                    }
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
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            doc.title,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            FormatUtils.formatDate(doc.updatedAt),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!isSelectionMode) {
                                        IconButton(onClick = { docForAction = doc }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Default.MoreVert, contentDescription = "خيارات", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 100.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        val isSelected = doc.id in selectedDocIds
                        val cover = doc.activePages.firstOrNull()?.let {
                            repository.getProcessedFile(doc.id, it).takeIf { f -> f.exists() }
                                ?: repository.getOriginalFile(doc.id, it)
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) toggleSelect(doc.id)
                                        else onOpenDocument(doc.id)
                                    },
                                    onLongClick = { toggleSelect(doc.id) }
                                ),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(62.dp)
                                        .clip(RoundedCornerShape(12.dp))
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
                                    Text(doc.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${doc.activePages.size} صفحات • ${FormatUtils.formatDate(doc.updatedAt)}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    SyncStatusBadge(state = doc.syncState)
                                }
                                if (isSelectionMode) {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = "تحديد",
                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(6.dp).size(24.dp)
                                    )
                                } else {
                                    IconButton(onClick = { docForAction = doc }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "خيارات")
                                    }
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
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showDeleteSelectedConfirm) {
        val count = selectedDocIds.size
        AlertDialog(
            onDismissRequest = { showDeleteSelectedConfirm = false },
            title = { Text("حذف $count مستند؟") },
            text = { Text("سيتم نقل المستندات المحددة إلى سلة المهملات ويمكنك استرجاعها لاحقاً.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        val ids = selectedDocIds
                        showDeleteSelectedConfirm = false
                        selectedDocIds = emptySet()
                        repository.trashDocuments(ids)
                        scope.launch {
                            val res = snackbarHostState.showSnackbar(
                                message = "تم نقل $count مستند لسلة المهملات",
                                actionLabel = "تراجع",
                                duration = SnackbarDuration.Short
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                ids.forEach { repository.restoreDocument(it) }
                            }
                        }
                    }
                ) { Text("حذف المحدد") }
            },
            dismissButton = { TextButton(onClick = { showDeleteSelectedConfirm = false }) { Text("إلغاء") } }
        )
    }

    docForAction?.let { target ->
        AlertDialog(
            onDismissRequest = { docForAction = null },
            title = { Text(target.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(onClick = {
                        selectedDocIds = setOf(target.id)
                        docForAction = null
                    }) {
                        Icon(Icons.Default.SelectAll, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("تحديد متعدد")
                    }
                    TextButton(onClick = {
                        repository.toggleDocumentLock(target.id)
                        docForAction = null
                    }) {
                        Icon(Icons.Default.Lock, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (target.isLocked) "إلغاء قفل المستند" else "قفل المستند (خزنة)")
                    }
                    TextButton(onClick = {
                        val id = target.id
                        docForAction = null
                        repository.trashDocument(id)
                        scope.launch {
                            val res = snackbarHostState.showSnackbar(
                                message = "تم حذف «${target.title}»",
                                actionLabel = "تراجع",
                                duration = SnackbarDuration.Short
                            )
                            if (res == SnackbarResult.ActionPerformed) repository.restoreDocument(id)
                        }
                    }) {
                        Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("حذف الملف (سلة المهملات)", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { docForAction = null }) { Text("إغلاق") } }
        )
    }
}

@Composable
private fun QuickActionTile(
    label: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        shadowElevation = 1.dp,
        modifier = Modifier.width(74.dp).clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(color.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
