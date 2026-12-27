package com.abuhaiba.scanner.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.DocumentSource
import com.abuhaiba.scanner.data.FilterType
import com.abuhaiba.scanner.data.NormalizedPoint
import com.abuhaiba.scanner.data.ScanMode
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.engine.CamScannerImportEngine
import com.abuhaiba.scanner.engine.DocAlignerOnnx
import com.abuhaiba.scanner.engine.DocumentEdgeDetector
import com.abuhaiba.scanner.engine.ImageProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun ScannerCameraScreen(
    initialMode: ScanMode,
    appendToDocId: String?,
    repository: ScannerRepository,
    onDone: (docId: String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var mode by remember { mutableStateOf(initialMode) }
    var flashOn by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var autoDetectEnabled by remember { mutableStateOf(true) }
    var isPageDetected by remember { mutableStateOf(false) }
    var lastDetectionAt by remember { mutableLongStateOf(0L) }
    var lastGoodDetectionAt by remember { mutableLongStateOf(0L) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }

    // Normalized [0..1] framing quad in PreviewView coordinate space
    var frameQuad by remember { mutableStateOf(defaultFrameQuadFor(initialMode, IntSize.Zero)) }
    var activeCorner by remember { mutableStateOf(-1) }

    val capturedBitmaps = remember { mutableStateListOf<Bitmap>() }

    val sharedResolutionSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(sharedResolutionSelector)
            .build()
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    val currentAutoDetect by rememberUpdatedState(autoDetectEnabled)
    val currentPreviewSize by rememberUpdatedState(previewSize)
    val currentActiveCorner by rememberUpdatedState(activeCorner)
    val currentMode by rememberUpdatedState(mode)

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCameraPerm = it
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val croppedList = withContext(Dispatchers.Default) {
                    uris.mapNotNull { uri ->
                        val bmp = ImageProcessor.decodeUriWithExif(context, uri) ?: return@mapNotNull null
                        val detected = DocAlignerOnnx.detectFromBitmap(context, bmp)
                        if (detected != null) {
                            val warped = ImageProcessor.perspectiveCrop(bmp, detected)
                            if (warped !== bmp) bmp.recycle()
                            warped
                        } else {
                            bmp
                        }
                    }
                }
                capturedBitmaps.addAll(croppedList)
            }
        }
    }

    val pdfImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            isSaving = true
            scope.launch {
                val doc = CamScannerImportEngine.importPdfAsEditableDocument(context, repository, uri)
                isSaving = false
                if (doc != null) onDone(doc.id)
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    // Recompute responsive default frame whenever scan mode or layout size changes (if user hasn't manually dragged)
    LaunchedEffect(mode, previewSize) {
        if (previewSize.width > 0 && previewSize.height > 0 && (!isPageDetected || !autoDetectEnabled)) {
            frameQuad = defaultFrameQuadFor(mode, previewSize)
        }
    }

    fun finishCapture() {
        if (capturedBitmaps.isEmpty() || isSaving) return
        isSaving = true
        scope.launch {
            val listToSave = when (mode) {
                ScanMode.ID_CARD -> {
                    val a4 = ImageProcessor.composeIdCardOnA4(
                        front = capturedBitmaps[0],
                        back = capturedBitmaps.getOrNull(1),
                        copies = 1
                    )
                    listOf(a4)
                }
                ScanMode.PHOTO_ID -> {
                    listOf(ImageProcessor.composePassportPhotoSheet(capturedBitmaps[0]))
                }
                ScanMode.BOOK -> {
                    capturedBitmaps.flatMap { ImageProcessor.splitBookSpread(it) }
                }
                ScanMode.TIMESTAMP -> {
                    capturedBitmaps.map { ImageProcessor.stampTimestamp(it) }
                }
                else -> capturedBitmaps.toList()
            }

            val autoFilter = when (mode) {
                ScanMode.WHITEBOARD -> FilterType.BW
                ScanMode.RESTORE -> FilterType.LIGHTEN
                ScanMode.PHOTO_ID -> FilterType.ORIGINAL
                else -> repository.state.value.settings.defaultFilter
            }

            val titlePrefix = when (mode) {
                ScanMode.ID_CARD -> "بطاقة"
                ScanMode.PHOTO_ID -> "صور شخصية"
                ScanMode.BOOK -> "كتاب"
                ScanMode.WHITEBOARD -> "سبورة"
                ScanMode.TIMESTAMP -> "موثّق بالتاريخ"
                ScanMode.RESTORE -> "صورة محسّنة"
                else -> "مسح"
            }

            val resultDocId = if (appendToDocId != null) {
                repository.addPagesToDocument(appendToDocId, listToSave, filter = autoFilter)?.id ?: appendToDocId
            } else {
                repository.createDocumentWithBitmaps(
                    title = repository.generateDefaultTitle(titlePrefix),
                    bitmaps = listToSave,
                    folderId = if (mode == ScanMode.ID_CARD || mode == ScanMode.PHOTO_ID) "ids" else "all",
                    source = if (mode == ScanMode.ID_CARD) DocumentSource.ID_CARD else DocumentSource.CAMERA,
                    filter = autoFilter
                ).id
            }
            capturedBitmaps.forEach { it.recycle() }
            capturedBitmaps.clear()
            isSaving = false
            onDone(resultDocId)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { previewSize = it }
    ) {
        if (hasCameraPerm) {
            val previewView = remember {
                PreviewView(context).apply {
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
            }

            LaunchedEffect(lifecycleOwner, flashOn) {
                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    val preview = Preview.Builder()
                        .setResolutionSelector(sharedResolutionSelector)
                        .build()
                        .also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(sharedResolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysisExecutor.execute {
                        DocAlignerOnnx.warmUp(context, repository.state.value.settings.useHighAccuracyModel)
                    }
                    var consecutiveHits = 0
                    imageAnalysis.setAnalyzer(analysisExecutor) { image ->
                        try {
                            val now = System.currentTimeMillis()
                            val size = currentPreviewSize
                            if (currentAutoDetect &&
                                currentActiveCorner == -1 &&
                                size.width > 0 && size.height > 0 &&
                                now - lastDetectionAt >= 45L
                            ) {
                                lastDetectionAt = now
                                val detectedInImg = DocAlignerOnnx.detectFromImageProxy(context, image)
                                    ?: if (!DocAlignerOnnx.isAvailable()) DocumentEdgeDetector.detectFromImageProxy(image) else null
                                val rot = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
                                val imgW = (if (rot == 90 || rot == 270) image.height else image.width).toFloat()
                                val imgH = (if (rot == 90 || rot == 270) image.width else image.height).toFloat()

                                if (detectedInImg != null) {
                                    consecutiveHits++
                                    lastGoodDetectionAt = now
                                    val mappedInView = DocumentEdgeDetector.mapImageQuadToViewQuad(
                                        imageQuad = detectedInImg,
                                        viewWidth = size.width.toFloat(),
                                        viewHeight = size.height.toFloat(),
                                        imageWidth = imgW,
                                        imageHeight = imgH
                                    )
                                    val clamped = clampQuadToSafeArea(mappedInView)
                                    val confirmed = consecutiveHits >= 2
                                    ContextCompat.getMainExecutor(context).execute {
                                        if (currentAutoDetect && currentActiveCorner == -1) {
                                            frameQuad = DocumentEdgeDetector.smoothQuad(frameQuad, clamped, alpha = 0.42f)
                                            if (confirmed) isPageDetected = true
                                        }
                                    }
                                } else {
                                    consecutiveHits = 0
                                    if (now - lastGoodDetectionAt > 600L) {
                                        ContextCompat.getMainExecutor(context).execute {
                                            if (currentAutoDetect && currentActiveCorner == -1 && isPageDetected) {
                                                val fallback = defaultFrameQuadFor(currentMode, size)
                                                frameQuad = DocumentEdgeDetector.smoothQuad(frameQuad, fallback, alpha = 0.20f)
                                                isPageDetected = false
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            image.close()
                        }
                    }

                    imageCapture.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                    try {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageCapture,
                            imageAnalysis
                        )
                    } catch (_: Exception) { }
                }, ContextCompat.getMainExecutor(context))
            }

            DisposableEffect(Unit) {
                onDispose {
                    try {
                        ProcessCameraProvider.getInstance(context).get().unbindAll()
                    } catch (_: Exception) { }
                    analysisExecutor.shutdown()
                }
            }

            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

            // Interactive, responsive document framing overlay with dark mask outside the frame
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val w = previewSize.width.toFloat()
                                val h = previewSize.height.toFloat()
                                if (w <= 0f || h <= 0f) return@detectDragGestures
                                val corners = frameQuad.toOffsets(w, h)
                                val hitRadius = 86f
                                var nearest = -1
                                var bestDist = Float.MAX_VALUE
                                corners.forEachIndexed { idx, pt ->
                                    val d = hypot((offset.x - pt.x).toDouble(), (offset.y - pt.y).toDouble()).toFloat()
                                    if (d < hitRadius && d < bestDist) {
                                        bestDist = d
                                        nearest = idx
                                    }
                                }
                                activeCorner = nearest
                                if (nearest != -1) {
                                    // User is manually adjusting the frame; pause auto-detect so it doesn't fight them
                                    autoDetectEnabled = false
                                    isPageDetected = false
                                }
                            },
                            onDrag = { change, dragAmount ->
                                if (activeCorner == -1) return@detectDragGestures
                                val w = previewSize.width.toFloat()
                                val h = previewSize.height.toFloat()
                                if (w <= 0f || h <= 0f) return@detectDragGestures
                                change.consume()
                                val current = frameQuad.toList()
                                val p = current[activeCorner]
                                val nx = (p.x + dragAmount.x / w).coerceIn(0.02f, 0.98f)
                                val ny = (p.y + dragAmount.y / h).coerceIn(0.08f, 0.80f)
                                val updated = NormalizedPoint(nx, ny)
                                frameQuad = when (activeCorner) {
                                    0 -> frameQuad.copy(topLeft = updated)
                                    1 -> frameQuad.copy(topRight = updated)
                                    2 -> frameQuad.copy(bottomRight = updated)
                                    else -> frameQuad.copy(bottomLeft = updated)
                                }
                            },
                            onDragEnd = { activeCorner = -1 },
                            onDragCancel = { activeCorner = -1 }
                        )
                    }
            ) {
                val w = size.width
                val h = size.height
                val tl = Offset(frameQuad.topLeft.x * w, frameQuad.topLeft.y * h)
                val tr = Offset(frameQuad.topRight.x * w, frameQuad.topRight.y * h)
                val br = Offset(frameQuad.bottomRight.x * w, frameQuad.bottomRight.y * h)
                val bl = Offset(frameQuad.bottomLeft.x * w, frameQuad.bottomLeft.y * h)

                val quadPath = Path().apply {
                    moveTo(tl.x, tl.y)
                    lineTo(tr.x, tr.y)
                    lineTo(br.x, br.y)
                    lineTo(bl.x, bl.y)
                    close()
                }

                // Dim everything OUTSIDE the green frame so it's crystal clear what will be captured
                val maskPath = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, w, h))
                    addPath(quadPath)
                }
                drawPath(path = maskPath, color = Color.Black.copy(alpha = 0.48f))

                // Subtle highlight inside the active frame when detected
                val frameColor = if (isPageDetected) Color(0xFF10B981) else Color(0xFF2DD4BF)
                if (isPageDetected) {
                    drawPath(path = quadPath, color = frameColor.copy(alpha = 0.12f))
                }

                // Main responsive border lines
                drawPath(
                    path = quadPath,
                    color = frameColor,
                    style = Stroke(width = if (isPageDetected) 5.5f else 4f, join = StrokeJoin.Round, cap = StrokeCap.Round)
                )

                // Draggable corner handles
                val corners = listOf(tl, tr, br, bl)
                corners.forEachIndexed { idx, pt ->
                    val isDragging = activeCorner == idx
                    val radius = if (isDragging) 18f else 13f
                    drawCircle(color = Color.White, radius = radius, center = pt)
                    drawCircle(color = frameColor, radius = radius, center = pt, style = Stroke(width = 4.5f))
                }
            }

            // CamScanner-style centered Front / Back prompt in ID Card mode
            if (mode == ScanMode.ID_CARD) {
                Surface(
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Text(
                        text = if (capturedBitmaps.isEmpty()) "الأمام" else if (capturedBitmaps.size == 1) "الخلف" else "جاهز للحفظ",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("مطلوب صلاحية الكاميرا للمسح", color = Color.White)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("منح الصلاحية")
                }
            }
        }

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "رجوع", tint = Color.White)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(color = Color.Black.copy(alpha = 0.55f), shape = RoundedCornerShape(20.dp)) {
                    Text(
                        text = if (isCapturing) {
                            "جاري قص الصفحة..."
                        } else if (mode == ScanMode.ID_CARD) {
                            if (capturedBitmaps.isEmpty()) "صوّر وجه البطاقة" else "صوّر ظهر البطاقة أو اضغط حفظ"
                        } else if (appendToDocId != null) {
                            "إضافة صفحات للمستند"
                        } else if (isPageDetected && autoDetectEnabled) {
                            "تم تحديد الصفحة"
                        } else {
                            mode.labelAr
                        },
                        color = if (isPageDetected && autoDetectEnabled) Color(0xFF6EE7B7) else Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Toggle Auto Edge Detection / Manual Responsive Frame
                Surface(
                    color = if (autoDetectEnabled) Color(0xFF0D9488).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.clickable {
                        autoDetectEnabled = !autoDetectEnabled
                        if (!autoDetectEnabled) {
                            isPageDetected = false
                            frameQuad = defaultFrameQuadFor(mode, previewSize)
                        }
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = if (autoDetectEnabled) Icons.Default.AutoAwesome else Icons.Default.CropFree,
                            contentDescription = "تحديد تلقائي",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (autoDetectEnabled) "تلقائي" else "يدوي",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            IconButton(onClick = { flashOn = !flashOn }) {
                Icon(
                    if (flashOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                    contentDescription = "الفلاش",
                    tint = if (flashOn) Color(0xFFFBBF24) else Color.White
                )
            }
        }

        // Bottom Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.70f))
                .padding(vertical = 12.dp, horizontal = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Single / Batch Toggle Pill (like CamScanner)
            if (appendToDocId == null && (mode == ScanMode.SINGLE || mode == ScanMode.BATCH)) {
                Surface(
                    color = Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    Row(modifier = Modifier.padding(3.dp)) {
                        listOf(ScanMode.SINGLE to "فردي", ScanMode.BATCH to "دفعة").forEach { (m, label) ->
                            val active = mode == m
                            Surface(
                                color = if (active) Color(0xFF0D9488) else Color.Transparent,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.clickable {
                                    mode = m
                                    isPageDetected = false
                                }
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.75f),
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Scrollable Mode Carousel
            if (appendToDocId == null) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    items(ScanMode.entries) { m ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                mode = m
                                frameQuad = defaultFrameQuadFor(m, previewSize)
                                isPageDetected = false
                            }
                        ) {
                            Text(
                                text = m.labelAr,
                                color = if (mode == m) Color(0xFF2DD4BF) else Color.White.copy(alpha = 0.7f),
                                fontWeight = if (mode == m) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 13.sp
                            )
                            if (mode == m) {
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .background(Color(0xFF2DD4BF), CircleShape)
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Quick imports: PDF & Gallery
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(
                            onClick = { pdfImportLauncher.launch(arrayOf("application/pdf")) },
                            modifier = Modifier.size(46.dp).background(Color.White.copy(alpha = 0.16f), CircleShape)
                        ) {
                            Icon(Icons.Default.Description, contentDescription = "استيراد ملف", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Text("ملف PDF", color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(
                            onClick = { galleryLauncher.launch("image/*") },
                            modifier = Modifier.size(46.dp).background(Color.White.copy(alpha = 0.16f), CircleShape)
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = "استيراد صور", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Text("صور", color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp)
                    }
                }

                // Shutter button — captures and crops strictly to what is inside the green frame
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .clickable(enabled = hasCameraPerm && !isCapturing && !isSaving) {
                            isCapturing = true
                            val snapshotQuad = frameQuad
                            val snapshotSize = previewSize
                            imageCapture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        scope.launch {
                                            val cropped = withContext(Dispatchers.Default) {
                                                val raw = imageProxyToBitmap(image)
                                                image.close()
                                                if (raw == null) return@withContext null

                                                val imageQuad = DocumentEdgeDetector.mapViewQuadToImageQuad(
                                                    viewQuad = snapshotQuad,
                                                    viewWidth = snapshotSize.width.toFloat(),
                                                    viewHeight = snapshotSize.height.toFloat(),
                                                    imageWidth = raw.width.toFloat(),
                                                    imageHeight = raw.height.toFloat()
                                                )

                                                val result = ImageProcessor.perspectiveCrop(raw, imageQuad)
                                                if (result !== raw) raw.recycle()
                                                result
                                            }
                                            isCapturing = false
                                            if (cropped != null) {
                                                capturedBitmaps.add(cropped)
                                                if (mode == ScanMode.SINGLE && appendToDocId == null) {
                                                    finishCapture()
                                                }
                                            }
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        isCapturing = false
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isCapturing || isSaving) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                // Undo last shot + Confirm batch button
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (capturedBitmaps.isNotEmpty()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(
                                onClick = {
                                    val removed = capturedBitmaps.removeAt(capturedBitmaps.lastIndex)
                                    removed.recycle()
                                },
                                modifier = Modifier.size(46.dp).background(Color.White.copy(alpha = 0.16f), CircleShape)
                            ) {
                                Icon(Icons.Default.Undo, contentDescription = "تراجع", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            Text("تراجع", color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp)
                        }
                    } else {
                        Spacer(Modifier.width(46.dp))
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .background(
                                    if (capturedBitmaps.isNotEmpty()) Color(0xFF0D9488) else Color.White.copy(alpha = 0.16f),
                                    CircleShape
                                )
                                .clickable(enabled = capturedBitmaps.isNotEmpty() && !isSaving) { finishCapture() },
                            contentAlignment = Alignment.Center
                        ) {
                            if (capturedBitmaps.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Check, contentDescription = "تم", tint = Color.White, modifier = Modifier.size(18.dp))
                                    Text("${capturedBitmaps.size}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                        Text("حفظ", color = Color.White.copy(alpha = if (capturedBitmaps.isNotEmpty()) 0.9f else 0.4f), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

private fun defaultFrameQuadFor(mode: ScanMode, containerSize: IntSize): CropQuad {
    val w = containerSize.width.toFloat().takeIf { it > 0f } ?: 1080f
    val h = containerSize.height.toFloat().takeIf { it > 0f } ?: 1920f

    // Safe vertical center area between the top bar and bottom controls
    val safeTop = 0.13f
    val safeBottom = 0.78f
    val safeH = safeBottom - safeTop
    val centerY = (safeTop + safeBottom) * 0.5f

    return when (mode) {
        ScanMode.ID_CARD -> {
            val insetX = 0.08f
            val boxW = 1f - insetX * 2f
            val desiredHPx = (w * boxW) * 0.63f
            val halfHNorm = min((desiredHPx / h) * 0.5f, safeH * 0.48f)
            CropQuad(
                topLeft = NormalizedPoint(insetX, centerY - halfHNorm),
                topRight = NormalizedPoint(1f - insetX, centerY - halfHNorm),
                bottomRight = NormalizedPoint(1f - insetX, centerY + halfHNorm),
                bottomLeft = NormalizedPoint(insetX, centerY + halfHNorm)
            )
        }
        ScanMode.RECEIPT -> {
            val insetX = 0.20f
            CropQuad(
                topLeft = NormalizedPoint(insetX, safeTop + 0.02f),
                topRight = NormalizedPoint(1f - insetX, safeTop + 0.02f),
                bottomRight = NormalizedPoint(1f - insetX, safeBottom - 0.02f),
                bottomLeft = NormalizedPoint(insetX, safeBottom - 0.02f)
            )
        }
        else -> {
            val insetX = 0.08f
            val topY = safeTop + 0.03f
            val botY = safeBottom - 0.03f
            CropQuad(
                topLeft = NormalizedPoint(insetX, topY),
                topRight = NormalizedPoint(1f - insetX, topY),
                bottomRight = NormalizedPoint(1f - insetX, botY),
                bottomLeft = NormalizedPoint(insetX, botY)
            )
        }
    }
}

private fun clampQuadToSafeArea(quad: CropQuad): CropQuad {
    fun clamp(p: NormalizedPoint) = NormalizedPoint(
        x = p.x.coerceIn(0.02f, 0.98f),
        y = p.y.coerceIn(0.09f, 0.80f)
    )
    return CropQuad(
        topLeft = clamp(quad.topLeft),
        topRight = clamp(quad.topRight),
        bottomRight = clamp(quad.bottomRight),
        bottomLeft = clamp(quad.bottomLeft)
    )
}

private fun CropQuad.toList(): List<NormalizedPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)

private fun CropQuad.toOffsets(w: Float, h: Float): List<Offset> =
    listOf(
        Offset(topLeft.x * w, topLeft.y * h),
        Offset(topRight.x * w, topRight.y * h),
        Offset(bottomRight.x * w, bottomRight.y * h),
        Offset(bottomLeft.x * w, bottomLeft.y * h)
    )

private fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
    return try {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val rot = image.imageInfo.rotationDegrees
        if (rot != 0) ImageProcessor.rotateBitmap(decoded, rot).also { if (it !== decoded) decoded.recycle() }
        else decoded
    } catch (_: Exception) {
        null
    }
}
