package com.abuhaiba.scanner.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.FilterType
import com.abuhaiba.scanner.data.NormalizedPoint
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.engine.ImageProcessor
import com.abuhaiba.scanner.ui.components.SignaturePadDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min

private data class BrushStroke(
    val points: List<NormalizedPoint>,
    val color: Color,
    val widthFactor: Float,
    val alpha: Float
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorScreen(
    docId: String,
    pageId: String,
    repository: ScannerRepository,
    onSaved: () -> Unit,
    onBack: () -> Unit
) {
    val doc = repository.getDocument(docId)
    val page = doc?.pages?.firstOrNull { it.id == pageId }
    val scope = rememberCoroutineScope()

    if (doc == null || page == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val activePages = doc.activePages
    val pageIndex = activePages.indexOfFirst { it.id == pageId }.coerceAtLeast(0)

    var filter by remember { mutableStateOf(page.filter) }
    var brightness by remember { mutableFloatStateOf(page.brightness) }
    var contrast by remember { mutableFloatStateOf(page.contrast) }
    var rotation by remember { mutableIntStateOf(page.rotationDegrees) }
    var cropQuad by remember { mutableStateOf(page.cropQuad) }
    var isCropMode by remember { mutableStateOf(false) }
    var isBrushMode by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    var showSignatureDialog by remember { mutableStateOf(false) }
    var showWatermarkDialog by remember { mutableStateOf(false) }
    var watermarkText by remember(doc.watermarkText) { mutableStateOf(doc.watermarkText.orEmpty()) }
    var isDocLocked by remember(doc.isLocked) { mutableStateOf(doc.isLocked) }

    // Brush drawing state (normalized relative to displayed bitmap rect)
    val strokes = remember { mutableStateListOf<BrushStroke>() }
    var currentStrokePts by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }
    var brushColor by remember { mutableStateOf(Color(0xFFEF4444)) }
    var isHighlighter by remember { mutableStateOf(false) }

    var originalBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeCorner by remember { mutableStateOf(-1) }

    LaunchedEffect(docId, pageId) {
        withContext(Dispatchers.IO) {
            val file = repository.getOriginalFile(docId, page)
            if (file.exists()) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                originalBitmap = bmp?.let { ImageProcessor.downscale(it, 1280) }
            }
        }
    }

    LaunchedEffect(originalBitmap, filter, brightness, contrast, rotation, cropQuad, isCropMode) {
        val src = originalBitmap ?: return@LaunchedEffect
        previewBitmap = withContext(Dispatchers.Default) {
            if (isCropMode) {
                ImageProcessor.rotateBitmap(src, rotation)
            } else {
                ImageProcessor.renderPage(src, cropQuad, filter, brightness, contrast, rotation)
            }
        }
    }

    fun saveAllChanges(applyFilterToAll: Boolean = false) {
        if (isSaving) return
        isSaving = true
        scope.launch {
            if (strokes.isNotEmpty()) {
                // Bake brush annotations directly onto the rendered full page bitmap
                val baked = withContext(Dispatchers.Default) {
                    val file = repository.getOriginalFile(docId, page)
                    val fullSrc = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
                    val rendered = ImageProcessor.renderPage(fullSrc, cropQuad, filter, brightness, contrast, rotation)
                    if (fullSrc !== rendered) fullSrc.recycle()
                    val mutable = rendered.copy(Bitmap.Config.ARGB_8888, true)
                    if (rendered !== mutable) rendered.recycle()
                    val c = android.graphics.Canvas(mutable)
                    val bw = mutable.width.toFloat()
                    val bh = mutable.height.toFloat()
                    strokes.forEach { st ->
                        if (st.points.size < 2) return@forEach
                        val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            color = st.color.copy(alpha = st.alpha).toArgb()
                            style = AndroidPaint.Style.STROKE
                            strokeWidth = st.widthFactor * min(bw, bh)
                            strokeCap = AndroidPaint.Cap.ROUND
                            strokeJoin = AndroidPaint.Join.ROUND
                        }
                        val path = AndroidPath().apply {
                            moveTo(st.points.first().x * bw, st.points.first().y * bh)
                            for (i in 1 until st.points.size) {
                                lineTo(st.points[i].x * bw, st.points[i].y * bh)
                            }
                        }
                        c.drawPath(path, p)
                    }
                    mutable
                }
                if (baked != null) {
                    repository.saveAnnotatedPageBitmap(docId, pageId, baked)
                    baked.recycle()
                }
            } else {
                repository.updatePageEdits(
                    docId = docId,
                    pageId = pageId,
                    cropQuad = cropQuad,
                    filter = filter,
                    brightness = brightness,
                    contrast = contrast,
                    rotationDegrees = rotation,
                    applyFilterToAll = applyFilterToAll
                )
            }
            isSaving = false
            onSaved()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "${pageIndex + 1}/${activePages.size.coerceAtLeast(1)}",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "رجوع") }
                },
                actions = {
                    IconButton(onClick = { rotation = (rotation + 90) % 360 }) {
                        Icon(Icons.Default.RotateRight, contentDescription = "تدوير")
                    }
                    TextButton(enabled = !isSaving, onClick = { saveAllChanges(false) }) {
                        Icon(Icons.Default.Check, contentDescription = "حفظ", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تم", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(Color(0xFF0F172A))
        ) {
            // Image Preview / Crop / Brush Drawing Surface
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .onSizeChanged { canvasSize = it },
                contentAlignment = Alignment.Center
            ) {
                val bmp = previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Compute displayed image rect inside Box for accurate brush coordinate mapping
                    if (isBrushMode && canvasSize.width > 0 && canvasSize.height > 0) {
                        val cw = canvasSize.width.toFloat()
                        val ch = canvasSize.height.toFloat()
                        val scale = min(cw / bmp.width.toFloat(), ch / bmp.height.toFloat())
                        val dw = bmp.width * scale
                        val dh = bmp.height * scale
                        val dx = (cw - dw) * 0.5f
                        val dy = (ch - dh) * 0.5f

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(brushColor, isHighlighter) {
                                    detectDragGestures(
                                        onDragStart = { pos ->
                                            val nx = ((pos.x - dx) / dw).coerceIn(0f, 1f)
                                            val ny = ((pos.y - dy) / dh).coerceIn(0f, 1f)
                                            currentStrokePts = listOf(NormalizedPoint(nx, ny))
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            val nx = ((change.position.x - dx) / dw).coerceIn(0f, 1f)
                                            val ny = ((change.position.y - dy) / dh).coerceIn(0f, 1f)
                                            currentStrokePts = currentStrokePts + NormalizedPoint(nx, ny)
                                        },
                                        onDragEnd = {
                                            if (currentStrokePts.size >= 2) {
                                                strokes.add(
                                                    BrushStroke(
                                                        points = currentStrokePts,
                                                        color = brushColor,
                                                        widthFactor = if (isHighlighter) 0.036f else 0.010f,
                                                        alpha = if (isHighlighter) 0.35f else 0.95f
                                                    )
                                                )
                                            }
                                            currentStrokePts = emptyList()
                                        },
                                        onDragCancel = { currentStrokePts = emptyList() }
                                    )
                                }
                        ) {
                            fun drawStroke(pts: List<NormalizedPoint>, color: Color, widthFactor: Float, alpha: Float) {
                                if (pts.size < 2) return
                                val path = Path().apply {
                                    moveTo(dx + pts.first().x * dw, dy + pts.first().y * dh)
                                    for (i in 1 until pts.size) {
                                        lineTo(dx + pts[i].x * dw, dy + pts[i].y * dh)
                                    }
                                }
                                drawPath(
                                    path = path,
                                    color = color.copy(alpha = alpha),
                                    style = Stroke(
                                        width = widthFactor * min(dw, dh),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }

                            strokes.forEach { st -> drawStroke(st.points, st.color, st.widthFactor, st.alpha) }
                            if (currentStrokePts.size >= 2) {
                                drawStroke(
                                    currentStrokePts,
                                    brushColor,
                                    if (isHighlighter) 0.036f else 0.010f,
                                    if (isHighlighter) 0.35f else 0.95f
                                )
                            }
                        }
                    } else if (!isCropMode && strokes.isNotEmpty() && canvasSize.width > 0 && canvasSize.height > 0) {
                        // Still display drawn strokes in preview even after leaving brush mode
                        val cw = canvasSize.width.toFloat()
                        val ch = canvasSize.height.toFloat()
                        val scale = min(cw / bmp.width.toFloat(), ch / bmp.height.toFloat())
                        val dw = bmp.width * scale
                        val dh = bmp.height * scale
                        val dx = (cw - dw) * 0.5f
                        val dy = (ch - dh) * 0.5f
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            strokes.forEach { st ->
                                if (st.points.size < 2) return@forEach
                                val path = Path().apply {
                                    moveTo(dx + st.points.first().x * dw, dy + st.points.first().y * dh)
                                    for (i in 1 until st.points.size) {
                                        lineTo(dx + st.points[i].x * dw, dy + st.points[i].y * dh)
                                    }
                                }
                                drawPath(
                                    path = path,
                                    color = st.color.copy(alpha = st.alpha),
                                    style = Stroke(width = st.widthFactor * min(dw, dh), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }
                        }
                    }
                }

                if (isCropMode && bmp != null && canvasSize.width > 0 && canvasSize.height > 0) {
                    val cw = canvasSize.width.toFloat()
                    val ch = canvasSize.height.toFloat()
                    val scale = min(cw / bmp.width.toFloat(), ch / bmp.height.toFloat())
                    val dw = bmp.width * scale
                    val dh = bmp.height * scale
                    val dx = (cw - dw) * 0.5f
                    val dy = (ch - dh) * 0.5f

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(bmp.width, bmp.height, canvasSize) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val pts = listOf(
                                            Offset(dx + cropQuad.topLeft.x * dw, dy + cropQuad.topLeft.y * dh),
                                            Offset(dx + cropQuad.topRight.x * dw, dy + cropQuad.topRight.y * dh),
                                            Offset(dx + cropQuad.bottomRight.x * dw, dy + cropQuad.bottomRight.y * dh),
                                            Offset(dx + cropQuad.bottomLeft.x * dw, dy + cropQuad.bottomLeft.y * dh)
                                        )
                                        var nearest = -1
                                        var bestDist = Float.MAX_VALUE
                                        pts.forEachIndexed { idx, pt ->
                                            val d = hypot((pt.x - start.x).toDouble(), (pt.y - start.y).toDouble()).toFloat()
                                            if (d < 110f && d < bestDist) {
                                                bestDist = d
                                                nearest = idx
                                            }
                                        }
                                        activeCorner = nearest
                                    },
                                    onDragEnd = { activeCorner = -1 },
                                    onDragCancel = { activeCorner = -1 },
                                    onDrag = { change, _ ->
                                        if (activeCorner < 0) return@detectDragGestures
                                        change.consume()
                                        val nx = ((change.position.x - dx) / dw).coerceIn(0f, 1f)
                                        val ny = ((change.position.y - dy) / dh).coerceIn(0f, 1f)
                                        val np = NormalizedPoint(nx, ny)
                                        cropQuad = when (activeCorner) {
                                            0 -> cropQuad.copy(topLeft = np)
                                            1 -> cropQuad.copy(topRight = np)
                                            2 -> cropQuad.copy(bottomRight = np)
                                            3 -> cropQuad.copy(bottomLeft = np)
                                            else -> cropQuad
                                        }
                                    }
                                )
                            }
                    ) {
                        val tl = Offset(dx + cropQuad.topLeft.x * dw, dy + cropQuad.topLeft.y * dh)
                        val tr = Offset(dx + cropQuad.topRight.x * dw, dy + cropQuad.topRight.y * dh)
                        val br = Offset(dx + cropQuad.bottomRight.x * dw, dy + cropQuad.bottomRight.y * dh)
                        val bl = Offset(dx + cropQuad.bottomLeft.x * dw, dy + cropQuad.bottomLeft.y * dh)

                        val poly = Path().apply {
                            moveTo(tl.x, tl.y); lineTo(tr.x, tr.y); lineTo(br.x, br.y); lineTo(bl.x, bl.y); close()
                        }
                        drawPath(poly, Color(0xFF2DD4BF).copy(alpha = 0.16f))
                        drawPath(poly, Color(0xFF2DD4BF), style = Stroke(width = 5f))

                        listOf(tl, tr, br, bl).forEachIndexed { idx, pt ->
                            val r = if (idx == activeCorner) 28f else 20f
                            drawCircle(Color(0xFF0D9488), radius = r, center = pt)
                            drawCircle(Color.White, radius = r - 6f, center = pt, style = Stroke(width = 4f))
                        }
                    }
                }
            }

            // Bottom Controls Panel
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    if (isBrushMode) {
                        // Brush / Highlighter Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf(Color(0xFFEF4444), Color(0xFFFACC15), Color(0xFF10B981), Color(0xFF2563EB), Color.Black).forEach { c ->
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .background(c, CircleShape)
                                            .border(
                                                width = if (brushColor == c) 3.dp else 1.dp,
                                                color = if (brushColor == c) MaterialTheme.colorScheme.primary else Color.LightGray,
                                                shape = CircleShape
                                            )
                                            .clickable { brushColor = c }
                                    )
                                }
                            }
                            Row {
                                IconButton(enabled = strokes.isNotEmpty(), onClick = { strokes.removeAt(strokes.lastIndex) }) {
                                    Icon(Icons.Default.Undo, contentDescription = "تراجع")
                                }
                                IconButton(enabled = strokes.isNotEmpty(), onClick = { strokes.clear() }) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = "مسح الكل")
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                            Surface(
                                color = if (!isHighlighter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { isHighlighter = false }
                            ) {
                                Text("قلم", color = if (!isHighlighter) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                            }
                            Surface(
                                color = if (isHighlighter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { isHighlighter = true }
                            ) {
                                Text("تظليل (Highlighter)", color = if (isHighlighter) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                            }
                        }
                    } else {
                        // Filter Strip
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            items(FilterType.entries) { f ->
                                val selected = filter == f
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .border(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable { filter = f }
                                ) {
                                    Text(
                                        f.labelAr,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }

                        // Brightness & Contrast Sliders
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("سطوع", fontSize = 11.sp, modifier = Modifier.width(44.dp))
                            Slider(value = brightness, onValueChange = { brightness = it }, valueRange = -60f..60f, modifier = Modifier.weight(1f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("تباين", fontSize = 11.sp, modifier = Modifier.width(44.dp))
                            Slider(value = contrast, onValueChange = { contrast = it }, valueRange = 0.6f..1.8f, modifier = Modifier.weight(1f))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { cropQuad = CropQuad.full() }) {
                                Text("إعادة تعيين القص", fontSize = 11.sp)
                            }
                            TextButton(enabled = !isSaving, onClick = { saveAllChanges(applyFilterToAll = true) }) {
                                Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("تطبيق على الكل", fontSize = 11.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // CamScanner-style unified bottom edit tool row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorToolBtn(Icons.Default.PhotoFilter, "فلاتر", active = !isCropMode && !isBrushMode) {
                            isCropMode = false; isBrushMode = false
                        }
                        EditorToolBtn(Icons.Default.Crop, "قص", active = isCropMode) {
                            isCropMode = !isCropMode; isBrushMode = false
                        }
                        EditorToolBtn(Icons.Default.Brush, "الفرشاة", active = isBrushMode) {
                            isBrushMode = !isBrushMode; isCropMode = false
                        }
                        EditorToolBtn(Icons.Default.Draw, "التوقيع", active = false) {
                            showSignatureDialog = true
                        }
                        EditorToolBtn(Icons.Default.WaterDrop, "علامة مائية", active = false) {
                            showWatermarkDialog = true
                        }
                        EditorToolBtn(
                            if (isDocLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            if (isDocLocked) "مقفل" else "قفل",
                            active = isDocLocked
                        ) {
                            repository.toggleDocumentLock(docId)
                            isDocLocked = !isDocLocked
                        }
                    }
                }
            }
        }
    }

    if (showSignatureDialog) {
        SignaturePadDialog(
            onDismiss = { showSignatureDialog = false },
            onSave = { label, bmp ->
                val saved = repository.saveSignature(label, bmp)
                repository.attachSignatureToDocument(docId, saved.fileName)
                showSignatureDialog = false
            }
        )
    }

    if (showWatermarkDialog) {
        AlertDialog(
            onDismissRequest = { showWatermarkDialog = false },
            title = { Text("علامة مائية مخصصة") },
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
                Button(onClick = { repository.updateWatermark(docId, watermarkText); showWatermarkDialog = false }) { Text("تطبيق") }
            },
            dismissButton = { TextButton(onClick = { showWatermarkDialog = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun EditorToolBtn(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.sp, color = tint, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
    }
}
