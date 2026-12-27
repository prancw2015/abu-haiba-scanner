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
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.FilterType
import com.abuhaiba.scanner.data.NormalizedPoint
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.engine.ExportEngine
import com.abuhaiba.scanner.engine.ImageProcessor
import com.abuhaiba.scanner.engine.ModelManager
import com.abuhaiba.scanner.engine.OcrEngine
import com.abuhaiba.scanner.engine.PdfEngine
import com.abuhaiba.scanner.engine.QuickBeamBridge
import com.abuhaiba.scanner.engine.SuperResolutionOnnx
import com.abuhaiba.scanner.ui.components.SignaturePadDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private enum class EditorTab { FILTERS, ADJUST, CROP, BRUSH }
private enum class BrushTool { PEN, HIGHLIGHTER, ERASER }

private data class BrushStroke(
    val points: List<NormalizedPoint>,
    val color: Color,
    val widthFactor: Float,
    val alpha: Float
)

private data class TextOverlay(
    val text: String,
    val position: NormalizedPoint,
    val color: Color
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
    val context = LocalContext.current
    val doc = repository.getDocument(docId)
    val page = doc?.pages?.firstOrNull { it.id == pageId }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    if (doc == null || page == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val activePages = doc.activePages
    val pageIndex = activePages.indexOfFirst { it.id == pageId }.coerceAtLeast(0)

    var filter by remember { mutableStateOf(page.filter) }
    var brightness by remember { mutableFloatStateOf(page.brightness) }
    var contrast by remember { mutableFloatStateOf(page.contrast) }
    var saturation by remember { mutableFloatStateOf(page.saturation) }
    var sharpness by remember { mutableFloatStateOf(page.sharpness) }
    var flipH by remember { mutableStateOf(page.flipHorizontal) }
    var flipV by remember { mutableStateOf(page.flipVertical) }
    var rotation by remember { mutableIntStateOf(page.rotationDegrees) }
    var cropQuad by remember { mutableStateOf(page.cropQuad) }
    var activeTab by remember { mutableStateOf(EditorTab.FILTERS) }
    var isSaving by remember { mutableStateOf(false) }
    var showBeforeOriginal by remember { mutableStateOf(false) }

    data class EditSnapshot(
        val filter: FilterType,
        val brightness: Float,
        val contrast: Float,
        val saturation: Float,
        val sharpness: Float,
        val flipH: Boolean,
        val flipV: Boolean,
        val rotation: Int,
        val cropQuad: CropQuad
    )

    val undoStack = remember { mutableStateListOf<EditSnapshot>() }

    fun pushUndo() {
        undoStack.add(
            EditSnapshot(filter, brightness, contrast, saturation, sharpness, flipH, flipV, rotation, cropQuad)
        )
        if (undoStack.size > 30) undoStack.removeAt(0)
    }

    val isCropMode = activeTab == EditorTab.CROP
    val isBrushMode = activeTab == EditorTab.BRUSH

    var showSignatureDialog by remember { mutableStateOf(false) }
    var showWatermarkDialog by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var showShareMenu by remember { mutableStateOf(false) }
    var showOcrDialog by remember { mutableStateOf(false) }
    var ocrResultText by remember(page.ocrText) { mutableStateOf(page.ocrText) }
    var isRunningAi by remember { mutableStateOf(false) }
    var aiProgressText by remember { mutableStateOf("") }
    var pendingText by remember { mutableStateOf("") }
    var watermarkText by remember(doc.watermarkText) { mutableStateOf(doc.watermarkText.orEmpty()) }
    var isDocLocked by remember(doc.isLocked) { mutableStateOf(doc.isLocked) }

    // Brush / Highlighter / White-Out Eraser & Free Text overlays
    val strokes = remember { mutableStateListOf<BrushStroke>() }
    val textOverlays = remember { mutableStateListOf<TextOverlay>() }
    var currentStrokePts by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }
    var brushColor by remember { mutableStateOf(Color(0xFFEF4444)) }
    var brushTool by remember { mutableStateOf(BrushTool.PEN) }

    var originalBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeCorner by remember { mutableIntStateOf(-1) }
    var loupeTouchPos by remember { mutableStateOf<Offset?>(null) }

    fun performUndo() {
        when {
            isBrushMode && strokes.isNotEmpty() -> strokes.removeAt(strokes.lastIndex)
            undoStack.isNotEmpty() -> {
                val prev = undoStack.removeAt(undoStack.lastIndex)
                filter = prev.filter
                brightness = prev.brightness
                contrast = prev.contrast
                saturation = prev.saturation
                sharpness = prev.sharpness
                flipH = prev.flipH
                flipV = prev.flipV
                rotation = prev.rotation
                cropQuad = prev.cropQuad
            }
            strokes.isNotEmpty() -> strokes.removeAt(strokes.lastIndex)
            textOverlays.isNotEmpty() -> textOverlays.removeAt(textOverlays.lastIndex)
        }
    }

    LaunchedEffect(docId, pageId) {
        withContext(Dispatchers.IO) {
            val file = repository.getOriginalFile(docId, page)
            if (file.exists()) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                originalBitmap = bmp?.let { ImageProcessor.downscale(it, 1280) }
            }
        }
    }

    LaunchedEffect(originalBitmap, filter, brightness, contrast, saturation, sharpness, flipH, flipV, rotation, cropQuad, isCropMode) {
        val src = originalBitmap ?: return@LaunchedEffect
        previewBitmap = withContext(Dispatchers.Default) {
            if (isCropMode) {
                val rot = ImageProcessor.rotateBitmap(src, rotation)
                if (flipH || flipV) {
                    ImageProcessor.flipBitmap(rot, flipH, flipV).also { if (it !== rot && rot !== src) rot.recycle() }
                } else rot
            } else {
                ImageProcessor.renderPage(
                    source = src,
                    cropQuad = cropQuad,
                    filter = filter,
                    brightness = brightness,
                    contrast = contrast,
                    rotationDegrees = rotation,
                    saturation = saturation,
                    sharpness = sharpness,
                    flipHorizontal = flipH,
                    flipVertical = flipV
                )
            }
        }
    }

    fun applySmartEnhance() {
        pushUndo()
        filter = FilterType.MAGIC_COLOR
        brightness = 6f
        contrast = 1.08f
        saturation = 1.1f
        sharpness = 0.45f
    }

    fun runOcrOnPage() {
        if (isRunningAi) return
        val bmp = previewBitmap ?: return
        isRunningAi = true
        aiProgressText = "جاري تجهيز محرك OCR..."
        scope.launch {
            if (!ModelManager.isOcrDownloaded(context)) {
                val dl = ModelManager.downloadOcrBestModels(context) { _, detail ->
                    aiProgressText = "تحميل OCR عالي الدقة: $detail"
                }
                if (dl.isFailure) {
                    isRunningAi = false
                    snackbarHostState.showSnackbar(dl.exceptionOrNull()?.message ?: "تعذر تحميل ملفات OCR")
                    return@launch
                }
            }
            aiProgressText = "جاري استخراج النص بدقة عالية..."
            val lang = repository.state.value.settings.ocrLanguage.ifBlank { "ara" }
            val res = OcrEngine.recognizeBitmap(context, bmp, languages = lang)
            isRunningAi = false
            res.onSuccess { text ->
                ocrResultText = text
                repository.updatePageOcrText(docId, pageId, text)
                showOcrDialog = true
            }.onFailure { err ->
                snackbarHostState.showSnackbar(err.message ?: "تعذر استخراج النص")
            }
        }
    }

    fun runAiSuperResolution() {
        if (isRunningAi) return
        val bmp = previewBitmap ?: return
        isRunningAi = true
        aiProgressText = "جاري تجهيز نموذج رفع الجودة بالـ AI..."
        scope.launch {
            if (!ModelManager.isSrDownloaded(context)) {
                val dl = ModelManager.downloadSrModel(context) { _, detail ->
                    aiProgressText = "تحميل نموذج Real-ESRGAN: $detail"
                }
                if (dl.isFailure) {
                    isRunningAi = false
                    snackbarHostState.showSnackbar(dl.exceptionOrNull()?.message ?: "تعذر تحميل نموذج رفع الجودة")
                    return@launch
                }
            }
            aiProgressText = "جاري رفع الجودة وتنقية الصورة بالـ AI..."
            val res = SuperResolutionOnnx.enhanceBitmap(context, bmp) { pct ->
                aiProgressText = "جاري التحسين بالـ AI... ${pct.toInt()}%"
            }
            isRunningAi = false
            res.onSuccess { enhanced ->
                repository.saveAnnotatedPageBitmap(docId, pageId, enhanced)
                originalBitmap = enhanced
                previewBitmap = enhanced
                cropQuad = CropQuad.full()
                rotation = 0
                filter = FilterType.ORIGINAL
                snackbarHostState.showSnackbar("تم رفع الجودة وتنقية الصورة بنجاح بالـ AI!")
            }.onFailure { err ->
                snackbarHostState.showSnackbar(err.message ?: "تعذر رفع الجودة بالـ AI")
            }
        }
    }

    fun saveAllChanges(applyFilterToAll: Boolean = false) {
        if (isSaving) return
        isSaving = true
        scope.launch {
            if (strokes.isNotEmpty() || textOverlays.isNotEmpty()) {
                val baked = withContext(Dispatchers.Default) {
                    val file = repository.getOriginalFile(docId, page)
                    val fullSrc = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
                    val rendered = ImageProcessor.renderPage(
                        source = fullSrc,
                        cropQuad = cropQuad,
                        filter = filter,
                        brightness = brightness,
                        contrast = contrast,
                        rotationDegrees = rotation,
                        saturation = saturation,
                        sharpness = sharpness,
                        flipHorizontal = flipH,
                        flipVertical = flipV
                    )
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
                    textOverlays.forEach { t ->
                        val tp = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            color = t.color.toArgb()
                            textSize = (min(bw, bh) * 0.045f).coerceIn(24f, 64f)
                            typeface = android.graphics.Typeface.DEFAULT_BOLD
                            textAlign = AndroidPaint.Align.CENTER
                        }
                        c.drawText(t.text, t.position.x * bw, t.position.y * bh, tp)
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
                    saturation = saturation,
                    sharpness = sharpness,
                    flipHorizontal = flipH,
                    flipVertical = flipV,
                    applyFilterToAll = applyFilterToAll
                )
            }
            isSaving = false
            onSaved()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color(0xFF090F1A),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF0F172A),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                title = {
                    Text(
                        "${pageIndex + 1} / ${activePages.size.coerceAtLeast(1)}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "رجوع") }
                },
                actions = {
                    val canUndo = undoStack.isNotEmpty() || strokes.isNotEmpty() || textOverlays.isNotEmpty()
                    IconButton(enabled = canUndo, onClick = { performUndo() }) {
                        Icon(
                            Icons.Default.Undo,
                            contentDescription = "تراجع عن التعديل",
                            tint = if (canUndo) Color.White else Color(0xFF475569)
                        )
                    }
                    IconButton(onClick = { showBeforeOriginal = !showBeforeOriginal }) {
                        Icon(
                            Icons.Default.Compare,
                            contentDescription = "مقارنة قبل وبعد",
                            tint = if (showBeforeOriginal) Color(0xFFFBBF24) else Color.White
                        )
                    }
                    Box {
                        IconButton(onClick = { showShareMenu = true }) {
                            Icon(Icons.Default.Share, contentDescription = "مشاركة الصفحة")
                        }
                        DropdownMenu(expanded = showShareMenu, onDismissRequest = { showShareMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("مشاركة هذه الصفحة كـ PDF") },
                                leadingIcon = { Icon(Icons.Default.PictureAsPdf, null) },
                                onClick = {
                                    showShareMenu = false
                                    scope.launch {
                                        val pdf = PdfEngine.exportSinglePageToPdf(repository, doc, page, pageIndex + 1)
                                        QuickBeamBridge.shareFile(context, pdf, "application/pdf", preferQuickBeam = false)
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("مشاركة هذه الصفحة كصورة (JPG)") },
                                leadingIcon = { Icon(Icons.Default.Share, null) },
                                onClick = {
                                    showShareMenu = false
                                    scope.launch {
                                        val img = ExportEngine.exportPageAsImage(repository, doc, page, pageIndex + 1, asPng = false)
                                        QuickBeamBridge.shareFile(context, img, "image/jpeg", preferQuickBeam = false)
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("حفظ الصفحة في الهاتف (PNG)") },
                                leadingIcon = { Icon(Icons.Default.Download, null) },
                                onClick = {
                                    showShareMenu = false
                                    scope.launch {
                                        val img = ExportEngine.exportPageAsImage(repository, doc, page, pageIndex + 1, asPng = true)
                                        val res = ExportEngine.saveFileToDevice(context, img, "image/png", isImage = true)
                                        snackbarHostState.showSnackbar(res.getOrElse { it.message ?: "تعذر الحفظ" })
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("حفظ الصفحة في الهاتف (PDF)") },
                                leadingIcon = { Icon(Icons.Default.Download, null) },
                                onClick = {
                                    showShareMenu = false
                                    scope.launch {
                                        val pdf = PdfEngine.exportSinglePageToPdf(repository, doc, page, pageIndex + 1)
                                        val res = ExportEngine.saveFileToDevice(context, pdf, "application/pdf", isImage = false)
                                        snackbarHostState.showSnackbar(res.getOrElse { it.message ?: "تعذر الحفظ" })
                                    }
                                }
                            )
                        }
                    }
                    TextButton(enabled = !isSaving, onClick = { saveAllChanges(false) }) {
                        Icon(Icons.Default.Check, contentDescription = "حفظ", modifier = Modifier.size(18.dp), tint = Color(0xFF2DD4BF))
                        Spacer(Modifier.width(4.dp))
                        Text("تم", fontWeight = FontWeight.Bold, color = Color(0xFF2DD4BF))
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(Color(0xFF090F1A))
        ) {
            // Image Preview / Crop + 2.5x Magnifier Loupe / Brush & Text Surface
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp)
                    .onSizeChanged { canvasSize = it },
                contentAlignment = Alignment.Center
            ) {
                val bmp = if (showBeforeOriginal) originalBitmap else previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (showBeforeOriginal) {
                        Surface(
                            color = Color(0xFFFBBF24).copy(alpha = 0.92f),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp)
                        ) {
                            Text(
                                "قبل التعديل (الأصل)",
                                color = Color(0xFF0F172A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                            )
                        }
                    }

                    val cw = canvasSize.width.toFloat()
                    val ch = canvasSize.height.toFloat()
                    val scale = if (cw > 0 && ch > 0) min(cw / bmp.width.toFloat(), ch / bmp.height.toFloat()) else 1f
                    val dw = bmp.width * scale
                    val dh = bmp.height * scale
                    val dx = (cw - dw) * 0.5f
                    val dy = (ch - dh) * 0.5f

                    // Brush / Highlighter / White-Out Eraser Layer
                    if (isBrushMode && canvasSize.width > 0 && canvasSize.height > 0) {
                        val effectiveColor = if (brushTool == BrushTool.ERASER) Color.White else brushColor
                        val effectiveWidth = when (brushTool) {
                            BrushTool.PEN -> 0.010f
                            BrushTool.HIGHLIGHTER -> 0.036f
                            BrushTool.ERASER -> 0.045f
                        }
                        val effectiveAlpha = when (brushTool) {
                            BrushTool.PEN -> 0.96f
                            BrushTool.HIGHLIGHTER -> 0.34f
                            BrushTool.ERASER -> 1.0f
                        }

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(brushColor, brushTool) {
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
                                                        color = effectiveColor,
                                                        widthFactor = effectiveWidth,
                                                        alpha = effectiveAlpha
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
                                    style = Stroke(width = widthFactor * min(dw, dh), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }

                            strokes.forEach { st -> drawStroke(st.points, st.color, st.widthFactor, st.alpha) }
                            if (currentStrokePts.size >= 2) {
                                drawStroke(currentStrokePts, effectiveColor, effectiveWidth, effectiveAlpha)
                            }
                        }
                    } else if (!isCropMode && strokes.isNotEmpty() && canvasSize.width > 0 && canvasSize.height > 0) {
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

                    // Text Overlays preview
                    if (!isCropMode && textOverlays.isNotEmpty() && dw > 0 && dh > 0) {
                        textOverlays.forEach { overlay ->
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(
                                        start = ((dx + overlay.position.x * dw) / context.resources.displayMetrics.density).dp.coerceAtLeast(0.dp),
                                        top = ((dy + overlay.position.y * dh) / context.resources.displayMetrics.density).dp.coerceAtLeast(0.dp)
                                    )
                            ) {
                                Text(
                                    overlay.text,
                                    color = overlay.color,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                            }
                        }
                    }

                    // Crop Overlay + 2.5x Magnifier Loupe
                    if (isCropMode && canvasSize.width > 0 && canvasSize.height > 0) {
                        val imgBmp = remember(bmp) { bmp.asImageBitmap() }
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
                                                if (d < 120f && d < bestDist) {
                                                    bestDist = d
                                                    nearest = idx
                                                }
                                            }
                                            activeCorner = nearest
                                            if (nearest >= 0) loupeTouchPos = pts[nearest]
                                        },
                                        onDragEnd = { activeCorner = -1; loupeTouchPos = null },
                                        onDragCancel = { activeCorner = -1; loupeTouchPos = null },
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
                                            loupeTouchPos = Offset(dx + nx * dw, dy + ny * dh)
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
                                val r = if (idx == activeCorner) 30f else 22f
                                drawCircle(Color(0xFF0D9488), radius = r, center = pt)
                                drawCircle(Color.White, radius = r - 6f, center = pt, style = Stroke(width = 4f))
                            }

                            // 2.5x Magnifier Loupe above the dragged corner
                            val targetPt = loupeTouchPos
                            if (activeCorner >= 0 && targetPt != null) {
                                val loupeR = 92f
                                val zoom = 2.5f
                                val loupeCenterY = (targetPt.y - 175f).let {
                                    if (it - loupeR < 10f) targetPt.y + 175f else it
                                }
                                val loupeCenterX = targetPt.x.coerceIn(loupeR + 12f, size.width - loupeR - 12f)
                                val loupeCenter = Offset(loupeCenterX, loupeCenterY)

                                val imgPtX = ((targetPt.x - dx) / dw).coerceIn(0f, 1f) * bmp.width
                                val imgPtY = ((targetPt.y - dy) / dh).coerceIn(0f, 1f) * bmp.height
                                val srcHalfW = (loupeR / zoom) / scale
                                val srcHalfH = (loupeR / zoom) / scale

                                val srcLeft = (imgPtX - srcHalfW).roundToInt().coerceIn(0, bmp.width - 1)
                                val srcTop = (imgPtY - srcHalfH).roundToInt().coerceIn(0, bmp.height - 1)
                                val srcRight = (imgPtX + srcHalfW).roundToInt().coerceIn(srcLeft + 1, bmp.width)
                                val srcBottom = (imgPtY + srcHalfH).roundToInt().coerceIn(srcTop + 1, bmp.height)

                                val loupeClip = Path().apply {
                                    addOval(
                                        androidx.compose.ui.geometry.Rect(
                                            loupeCenter.x - loupeR,
                                            loupeCenter.y - loupeR,
                                            loupeCenter.x + loupeR,
                                            loupeCenter.y + loupeR
                                        )
                                    )
                                }
                                drawCircle(Color.Black.copy(alpha = 0.5f), radius = loupeR + 8f, center = loupeCenter)
                                clipPath(loupeClip) {
                                    drawRect(Color(0xFF0F172A), topLeft = Offset(loupeCenter.x - loupeR, loupeCenter.y - loupeR), size = androidx.compose.ui.geometry.Size(loupeR * 2, loupeR * 2))
                                    drawImage(
                                        image = imgBmp,
                                        srcOffset = IntOffset(srcLeft, srcTop),
                                        srcSize = IntSize((srcRight - srcLeft).coerceAtLeast(1), (srcBottom - srcTop).coerceAtLeast(1)),
                                        dstOffset = IntOffset((loupeCenter.x - loupeR).roundToInt(), (loupeCenter.y - loupeR).roundToInt()),
                                        dstSize = IntSize((loupeR * 2).roundToInt(), (loupeR * 2).roundToInt())
                                    )
                                }
                                // Crisp teal ring + crosshair
                                drawCircle(Color(0xFF2DD4BF), radius = loupeR, center = loupeCenter, style = Stroke(width = 6f))
                                drawCircle(Color.White, radius = loupeR + 3f, center = loupeCenter, style = Stroke(width = 2f))
                                drawLine(Color(0xFF2DD4BF), Offset(loupeCenter.x - 18f, loupeCenter.y), Offset(loupeCenter.x + 18f, loupeCenter.y), strokeWidth = 3f)
                                drawLine(Color(0xFF2DD4BF), Offset(loupeCenter.x, loupeCenter.y - 18f), Offset(loupeCenter.x, loupeCenter.y + 18f), strokeWidth = 3f)
                            }
                        }
                    }
                }
            }

            // Bottom Studio Controls Panel
            Surface(
                color = Color(0xFF0F172A),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    when (activeTab) {
                        EditorTab.FILTERS -> {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 8.dp)
                            ) {
                                items(FilterType.entries) { f ->
                                    val selected = filter == f
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) Color(0xFF0D9488) else Color(0xFF1E293B),
                                        modifier = Modifier
                                            .border(
                                                1.dp,
                                                if (selected) Color(0xFF2DD4BF) else Color(0xFF334155),
                                                RoundedCornerShape(12.dp)
                                            )
                                            .clickable {
                                                if (filter != f) {
                                                    pushUndo()
                                                    filter = f
                                                }
                                            }
                                    ) {
                                        Text(
                                            f.labelAr,
                                            color = if (selected) Color.White else Color(0xFFCBD5E1),
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row {
                                    TextButton(onClick = { applySmartEnhance() }) {
                                        Icon(Icons.Default.AutoFixHigh, null, tint = Color(0xFF2DD4BF), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("تحسين ذكي", fontSize = 11.sp, color = Color(0xFF2DD4BF))
                                    }
                                    TextButton(enabled = !isRunningAi, onClick = { runAiSuperResolution() }) {
                                        Text("✨ دقة AI", fontSize = 11.sp, color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold)
                                    }
                                }
                                TextButton(enabled = !isSaving, onClick = { saveAllChanges(applyFilterToAll = true) }) {
                                    Icon(Icons.Default.DoneAll, null, tint = Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("على الكل", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                                }
                            }
                        }

                        EditorTab.ADJUST -> {
                            CompactSlider("سطوع", brightness, -60f..60f) { brightness = it }
                            CompactSlider("تباين", contrast, 0.6f..1.8f) { contrast = it }
                            CompactSlider("تشبّع", saturation, 0f..1.8f) { saturation = it }
                            CompactSlider("حدّة", sharpness, 0f..1f) { sharpness = it }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                TextButton(onClick = { pushUndo(); rotation = (rotation + 90) % 360 }) {
                                    Icon(Icons.Default.RotateRight, null, tint = Color(0xFF2DD4BF), modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("تدوير 90°", fontSize = 11.sp, color = Color.White)
                                }
                                TextButton(onClick = { pushUndo(); flipH = !flipH }) {
                                    Icon(Icons.Default.Flip, null, tint = if (flipH) Color(0xFF2DD4BF) else Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("عكس أفقي", fontSize = 11.sp, color = Color.White)
                                }
                                TextButton(onClick = {
                                    pushUndo()
                                    brightness = 0f; contrast = 1f; saturation = 1f; sharpness = 0f; flipH = false; flipV = false
                                }) {
                                    Text("إعادة تعيين", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                            }
                        }

                        EditorTab.CROP -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "اسحب الزوايا • عدسة مكبّرة 2.5× تلقائية",
                                    fontSize = 12.sp,
                                    color = Color(0xFFCBD5E1)
                                )
                                TextButton(onClick = { pushUndo(); cropQuad = CropQuad.full() }) {
                                    Text("كامل الصورة", fontSize = 12.sp, color = Color(0xFF2DD4BF))
                                }
                            }
                        }

                        EditorTab.BRUSH -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    listOf(Color(0xFFEF4444), Color(0xFFFACC15), Color(0xFF10B981), Color(0xFF38BDF8), Color.White, Color.Black).forEach { c ->
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .background(c, CircleShape)
                                                .border(
                                                    width = if (brushColor == c && brushTool != BrushTool.ERASER) 3.dp else 1.dp,
                                                    color = if (brushColor == c && brushTool != BrushTool.ERASER) Color(0xFF2DD4BF) else Color(0xFF475569),
                                                    shape = CircleShape
                                                )
                                                .clickable { brushColor = c; if (brushTool == BrushTool.ERASER) brushTool = BrushTool.PEN }
                                        )
                                    }
                                }
                                Row {
                                    IconButton(enabled = strokes.isNotEmpty(), onClick = { strokes.removeAt(strokes.lastIndex) }) {
                                        Icon(Icons.Default.Undo, contentDescription = "تراجع", tint = Color.White)
                                    }
                                    IconButton(enabled = strokes.isNotEmpty() || textOverlays.isNotEmpty(), onClick = { strokes.clear(); textOverlays.clear() }) {
                                        Icon(Icons.Default.DeleteSweep, contentDescription = "مسح الكل", tint = Color(0xFFF87171))
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                                BrushPill("قلم", brushTool == BrushTool.PEN) { brushTool = BrushTool.PEN }
                                BrushPill("تظليل", brushTool == BrushTool.HIGHLIGHTER) { brushTool = BrushTool.HIGHLIGHTER }
                                BrushPill("ممحاة بيضاء", brushTool == BrushTool.ERASER) { brushTool = BrushTool.ERASER }
                                BrushPill("+ نص", false) { showTextDialog = true }
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Unified Studio Tool Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorToolBtn(Icons.Default.PhotoFilter, "فلاتر", active = activeTab == EditorTab.FILTERS) { activeTab = EditorTab.FILTERS }
                        EditorToolBtn(Icons.Default.Tune, "تعديل", active = activeTab == EditorTab.ADJUST) { activeTab = EditorTab.ADJUST }
                        EditorToolBtn(Icons.Default.Crop, "قص", active = activeTab == EditorTab.CROP) { activeTab = EditorTab.CROP }
                        EditorToolBtn(Icons.Default.Brush, "رسم", active = activeTab == EditorTab.BRUSH) { activeTab = EditorTab.BRUSH }
                        EditorToolBtn(Icons.Default.TextFields, "OCR", active = false) { runOcrOnPage() }
                        EditorToolBtn(Icons.Default.Draw, "توقيع", active = false) { showSignatureDialog = true }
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

    if (isRunningAi) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("جاري المعالجة بالذكاء الاصطناعي") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(26.dp))
                    Text(aiProgressText, fontSize = 13.sp)
                }
            },
            confirmButton = {}
        )
    }

    if (showOcrDialog) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        AlertDialog(
            onDismissRequest = { showOcrDialog = false },
            title = { Text("النص المستخرج (OCR عربي + إنجليزي)") },
            text = {
                OutlinedTextField(
                    value = ocrResultText,
                    onValueChange = { ocrResultText = it },
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    placeholder = { Text("لم يُعثر على نص واضح في هذه الصفحة") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    repository.updatePageOcrText(docId, pageId, ocrResultText)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OCR Text", ocrResultText))
                    showOcrDialog = false
                    scope.launch { snackbarHostState.showSnackbar("تم حفظ النص ونسخه للحافظة") }
                }) { Text("نسخ وحفظ") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        repository.updatePageOcrText(docId, pageId, ocrResultText)
                        val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, ocrResultText)
                        }
                        context.startActivity(android.content.Intent.createChooser(sendIntent, "مشاركة النص"))
                    }) { Text("مشاركة") }
                    TextButton(onClick = { showOcrDialog = false }) { Text("إغلاق") }
                }
            }
        )
    }

    if (showTextDialog) {
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("إضافة نص على الصفحة") },
            text = {
                OutlinedTextField(
                    value = pendingText,
                    onValueChange = { pendingText = it },
                    label = { Text("اكتب النص هنا") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val clean = pendingText.trim()
                    if (clean.isNotEmpty()) {
                        textOverlays.add(TextOverlay(clean, NormalizedPoint(0.35f, 0.45f), brushColor))
                    }
                    pendingText = ""
                    showTextDialog = false
                }) { Text("إضافة") }
            },
            dismissButton = { TextButton(onClick = { showTextDialog = false }) { Text("إلغاء") } }
        )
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
private fun CompactSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(34.dp)) {
        Text(label, fontSize = 11.sp, color = Color(0xFFCBD5E1), modifier = Modifier.width(42.dp))
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun BrushPill(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (active) Color(0xFF0D9488) else Color(0xFF1E293B),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            label,
            color = if (active) Color.White else Color(0xFFCBD5E1),
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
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
    val tint = if (active) Color(0xFF2DD4BF) else Color(0xFF94A3B8)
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
