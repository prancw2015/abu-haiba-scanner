package com.abuhaiba.scanner.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abuhaiba.scanner.data.SyncState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SyncStatusBadge(
    state: SyncState,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val (icon, tint, bg) = when (state) {
        SyncState.SYNCED -> Triple(Icons.Default.CloudDone, Color(0xFF059669), Color(0xFFD1FAE5))
        SyncState.SYNCING -> Triple(Icons.Default.CloudSync, Color(0xFF0284C7), Color(0xFFE0F2FE))
        SyncState.PENDING_UPLOAD -> Triple(Icons.Default.CloudUpload, Color(0xFFD97706), Color(0xFFFEF3C7))
        SyncState.CONFLICT -> Triple(Icons.Default.MergeType, Color(0xFF7C3AED), Color(0xFFEDE9FE))
        SyncState.ERROR -> Triple(Icons.Default.ErrorOutline, Color(0xFFDC2626), Color(0xFFFEE2E2))
        SyncState.LOCAL_ONLY -> Triple(Icons.Default.CloudOff, Color(0xFF64748B), Color(0xFFE2E8F0))
    }

    Row(
        modifier = modifier
            .background(bg, RoundedCornerShape(99.dp))
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = state.labelAr, tint = tint, modifier = Modifier.size(13.dp))
        if (!compact) {
            Spacer(Modifier.width(4.dp))
            Text(state.labelAr, color = tint, fontSize = 10.sp)
        }
    }
}

@Composable
fun SignaturePadDialog(
    onDismiss: () -> Unit,
    onSave: (label: String, bitmap: Bitmap) -> Unit
) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var label by remember { mutableStateOf("توقيعي") }
    val padW = 720
    val padH = 280

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("رسم توقيع إلكتروني") },
        text = {
            Column {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("اسم التوقيع") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .background(Color.White, RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start -> currentStroke = listOf(start) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    currentStroke = currentStroke + change.position
                                },
                                onDragEnd = {
                                    if (currentStroke.size > 1) strokes.add(currentStroke)
                                    currentStroke = emptyList()
                                }
                            )
                        }
                ) {
                    val all = strokes + listOf(currentStroke)
                    for (stroke in all) {
                        if (stroke.size < 2) continue
                        val p = Path().apply {
                            moveTo(stroke.first().x, stroke.first().y)
                            for (pt in stroke.drop(1)) lineTo(pt.x, pt.y)
                        }
                        drawPath(
                            path = p,
                            color = Color(0xFF0F172A),
                            style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { strokes.clear(); currentStroke = emptyList() }) {
                        Text("مسح")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = strokes.isNotEmpty(),
                onClick = {
                    val bmp = Bitmap.createBitmap(padW, padH, Bitmap.Config.ARGB_8888)
                    val c = AndroidCanvas(bmp)
                    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.rgb(15, 23, 42)
                        style = AndroidPaint.Style.STROKE
                        strokeWidth = 7f
                        strokeCap = AndroidPaint.Cap.ROUND
                        strokeJoin = AndroidPaint.Join.ROUND
                    }
                    val maxX = strokes.flatten().maxOfOrNull { it.x }?.coerceAtLeast(1f) ?: 1f
                    val maxY = strokes.flatten().maxOfOrNull { it.y }?.coerceAtLeast(1f) ?: 1f
                    val sx = (padW - 40f) / maxX
                    val sy = (padH - 40f) / maxY
                    val scale = minOf(sx, sy).coerceAtMost(2.5f)
                    for (stroke in strokes) {
                        if (stroke.size < 2) continue
                        val p = AndroidPath().apply {
                            moveTo(20f + stroke.first().x * scale, 20f + stroke.first().y * scale)
                            for (pt in stroke.drop(1)) lineTo(20f + pt.x * scale, 20f + pt.y * scale)
                        }
                        c.drawPath(p, paint)
                    }
                    onSave(label, bmp)
                }
            ) {
                Text("حفظ التوقيع")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

object FormatUtils {
    fun formatDate(millis: Long?): String {
        if (millis == null) return "لم تتم بعد"
        return SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(millis))
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }
}
