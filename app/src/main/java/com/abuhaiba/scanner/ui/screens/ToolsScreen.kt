package com.abuhaiba.scanner.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Portrait
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abuhaiba.scanner.data.ScanMode
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.ScannerStoreSnapshot
import com.abuhaiba.scanner.engine.ExportEngine
import com.abuhaiba.scanner.engine.QuickBeamBridge
import com.abuhaiba.scanner.ui.components.SignaturePadDialog
import kotlinx.coroutines.launch

@Composable
fun ToolsScreen(
    snapshot: ScannerStoreSnapshot,
    repository: ScannerRepository,
    onStartScan: (ScanMode) -> Unit,
    onImportPdf: () -> Unit,
    onImportZip: () -> Unit,
    onOpenDocument: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showMergeDialog by remember { mutableStateOf(false) }
    var showWordDialog by remember { mutableStateOf(false) }
    var showTrashDialog by remember { mutableStateOf(false) }
    var showSigPad by remember { mutableStateOf(false) }
    val selectedMergeIds = remember { mutableStateListOf<String>() }

    val activeDocs = snapshot.documents.filter { !it.isTrashed }
    val trashedDocs = snapshot.documents.filter { it.isTrashed }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "أدوات المسح والـ PDF",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                "كل الأدوات مجانية بالكامل، أوفلاين، وبدون علامة مائية",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
        }

        item {
            ToolCard(
                title = "مسح الكتب (تقسيم صفحتين تلقائياً)",
                subtitle = "صوّر صفحتين متقابلتين ويفصلهما تلقائياً إلى صفحتين مرتبتين",
                icon = Icons.Default.MenuBook,
                color = Color(0xFF0F766E),
                onClick = { onStartScan(ScanMode.BOOK) }
            )
        }
        item {
            ToolCard(
                title = "صانع الصور ID / جواز (8 صور A4)",
                subtitle = "يرتّب 8 نسخ من صورتك الشخصية على ورقة A4 جاهزة للطباعة",
                icon = Icons.Default.Portrait,
                color = Color(0xFF2563EB),
                onClick = { onStartScan(ScanMode.PHOTO_ID) }
            )
        }
        item {
            ToolCard(
                title = "مسح السبورة البيضاء",
                subtitle = "يزيل الانعكاس ويوضح الكتابة على السبورة تلقائياً",
                icon = Icons.Default.Tv,
                color = Color(0xFF0891B2),
                onClick = { onStartScan(ScanMode.WHITEBOARD) }
            )
        }
        item {
            ToolCard(
                title = "تصوير بطابع زمني (تاريخ ووقت)",
                subtitle = "يضيف التاريخ والوقت تلقائياً أسفل الصورة للتوثيق",
                icon = Icons.Default.Schedule,
                color = Color(0xFFCA8A04),
                onClick = { onStartScan(ScanMode.TIMESTAMP) }
            )
        }
        item {
            ToolCard(
                title = "استعادة وتحسين الصور",
                subtitle = "يفتّح ويحسّن وضوح الصور القديمة أو منخفضة الإضاءة",
                icon = Icons.Default.AutoFixHigh,
                color = Color(0xFF9333EA),
                onClick = { onStartScan(ScanMode.RESTORE) }
            )
        }
        item {
            ToolCard(
                title = "تصدير مستند إلى Word (.doc)",
                subtitle = "حوّل أي مستند ممسوح لملف Word جاهز للفتح والمشاركة",
                icon = Icons.Default.Description,
                color = Color(0xFF1D4ED8),
                onClick = { showWordDialog = true }
            )
        }
        item {
            ToolCard(
                title = "استيراد PDF من CamScanner (قابل للتعديل)",
                subtitle = "يحوّل أي ملف PDF لصفحات قابلة للتعديل والإضافة والحذف والمزامنة",
                icon = Icons.Default.PictureAsPdf,
                color = Color(0xFFDC2626),
                onClick = onImportPdf
            )
        }
        item {
            ToolCard(
                title = "استيراد أرشيف ZIP / صور",
                subtitle = "يفك ملفات ZIP المصدّرة ويرتب الصور داخل مستند واحد قابل للتعديل",
                icon = Icons.Default.FolderZip,
                color = Color(0xFFD97706),
                onClick = onImportZip
            )
        }
        item {
            ToolCard(
                title = "بطاقة رقم قومي / جواز (وش وضهر)",
                subtitle = "يجمع الوجه والظهر في صفحة A4 واحدة بمقاس الطباعة الحقيقي",
                icon = Icons.Default.Badge,
                color = Color(0xFF0284C7),
                onClick = { onStartScan(ScanMode.ID_CARD) }
            )
        }
        item {
            ToolCard(
                title = "دمج مستندين أو أكثر",
                subtitle = "ادمج عدة ملفات في مستند واحد متعدد الصفحات",
                icon = Icons.Default.MergeType,
                color = Color(0xFF7C3AED),
                onClick = { selectedMergeIds.clear(); showMergeDialog = true }
            )
        }
        item {
            ToolCard(
                title = "إدارة التوقيعات الإلكترونية",
                subtitle = "لديك ${snapshot.signatures.size} توقيع محفوظ جاهز للإرفاق بأي PDF",
                icon = Icons.Default.Draw,
                color = Color(0xFF0D9488),
                onClick = { showSigPad = true }
            )
        }
        item {
            ToolCard(
                title = "سلة المهملات (${trashedDocs.size})",
                subtitle = "استرجع المستندات المحذوفة أو امسحها نهائياً",
                icon = Icons.Default.RestoreFromTrash,
                color = Color(0xFF64748B),
                onClick = { showTrashDialog = true }
            )
        }
    }

    if (showMergeDialog) {
        AlertDialog(
            onDismissRequest = { showMergeDialog = false },
            title = { Text("اختر مستندين على الأقل للدمج") },
            text = {
                Column {
                    activeDocs.forEach { d ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (selectedMergeIds.contains(d.id)) selectedMergeIds.remove(d.id)
                                else selectedMergeIds.add(d.id)
                            }
                        ) {
                            Checkbox(
                                checked = selectedMergeIds.contains(d.id),
                                onCheckedChange = {
                                    if (it) selectedMergeIds.add(d.id) else selectedMergeIds.remove(d.id)
                                }
                            )
                            Text("${d.title} (${d.activePages.size} ص)", fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedMergeIds.size >= 2,
                    onClick = {
                        showMergeDialog = false
                        scope.launch {
                            val merged = repository.mergeDocuments(selectedMergeIds.toList(), "مستند مدمج")
                            if (merged != null) onOpenDocument(merged.id)
                        }
                    }
                ) { Text("دمج الآن") }
            },
            dismissButton = { TextButton(onClick = { showMergeDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showTrashDialog) {
        AlertDialog(
            onDismissRequest = { showTrashDialog = false },
            title = { Text("سلة المهملات") },
            text = {
                if (trashedDocs.isEmpty()) {
                    Text("السلة فارغة")
                } else {
                    Column {
                        trashedDocs.forEach { d ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(d.title, modifier = Modifier.weight(1f), fontSize = 13.sp)
                                IconButton(onClick = { repository.restoreDocument(d.id) }) {
                                    Icon(Icons.Default.RestoreFromTrash, contentDescription = "استرجاع", tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(onClick = { repository.deleteDocumentPermanently(d.id) }) {
                                    Icon(Icons.Default.DeleteForever, contentDescription = "حذف نهائي", tint = Color(0xFFDC2626))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTrashDialog = false }) { Text("إغلاق") } }
        )
    }

    if (showSigPad) {
        SignaturePadDialog(
            onDismiss = { showSigPad = false },
            onSave = { label, bmp ->
                repository.saveSignature(label, bmp)
                showSigPad = false
            }
        )
    }

    if (showWordDialog) {
        AlertDialog(
            onDismissRequest = { showWordDialog = false },
            title = { Text("اختر مستنداً لتصديره إلى Word") },
            text = {
                if (activeDocs.isEmpty()) {
                    Text("لا توجد مستندات بعد")
                } else {
                    Column {
                        activeDocs.forEach { d ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showWordDialog = false
                                        scope.launch {
                                            val docFile = ExportEngine.exportDocumentToWordDoc(repository, d)
                                            QuickBeamBridge.shareFile(context, docFile, "application/msword", preferQuickBeam = false)
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Description, contentDescription = null, tint = Color(0xFF1D4ED8))
                                Spacer(Modifier.width(10.dp))
                                Text("${d.title} (${d.activePages.size} ص)", fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showWordDialog = false }) { Text("إغلاق") } }
        )
    }
}

@Composable
private fun ToolCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Surface(
                color = color.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(46.dp)
            ) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.padding(11.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
