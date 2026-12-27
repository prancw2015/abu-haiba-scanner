package com.abuhaiba.scanner.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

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

    var filter by remember { mutableStateOf(page.filter) }
    var brightness by remember { mutableFloatStateOf(page.brightness) }
    var contrast by remember { mutableFloatStateOf(page.contrast) }
    var rotation by remember { mutableIntStateOf(page.rotationDegrees) }
    var cropQuad by remember { mutableStateOf(page.cropQuad) }
    var isCropMode by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("تعديل الصفحة") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "رجوع") }
                },
                actions = {
                    IconButton(onClick = { rotation = (rotation + 90) % 360 }) {
                        Icon(Icons.Default.RotateRight, contentDescription = "تدوير")
                    }
                    IconButton(onClick = { isCropMode = !isCropMode }) {
                        Icon(
                            Icons.Default.Crop,
                            contentDescription = "قص",
                            tint = if (isCropMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        enabled = !isSaving,
                        onClick = {
                            isSaving = true
                            scope.launch {
                                repository.updatePageEdits(
                                    docId = docId,
                                    pageId = pageId,
                                    cropQuad = cropQuad,
                                    filter = filter,
                                    brightness = brightness,
                                    contrast = contrast,
                                    rotationDegrees = rotation,
                                    applyFilterToAll = false
                                )
                                isSaving = false
                                onSaved()
                            }
                        }
                    ) {
                        Icon(Icons.Default.Check, contentDescription = "حفظ", tint = MaterialTheme.colorScheme.primary)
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
            // Image Preview / Interactive 4-point Perspective Crop Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .onSizeChanged { canvasSize = it },
                contentAlignment = Alignment.Center
            ) {
                previewBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (isCropMode && canvasSize.width > 0 && canvasSize.height > 0) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val pts = listOf(
                                            Offset(cropQuad.topLeft.x * size.width, cropQuad.topLeft.y * size.height),
                                            Offset(cropQuad.topRight.x * size.width, cropQuad.topRight.y * size.height),
                                            Offset(cropQuad.bottomRight.x * size.width, cropQuad.bottomRight.y * size.height),
                                            Offset(cropQuad.bottomLeft.x * size.width, cropQuad.bottomLeft.y * size.height)
                                        )
                                        val nearest = pts.indexOfFirst { hypot(it.x - start.x, it.y - start.y) < 110f }
                                        activeCorner = nearest
                                    },
                                    onDragEnd = { activeCorner = -1 },
                                    onDrag = { change, _ ->
                                        if (activeCorner < 0) return@detectDragGestures
                                        change.consume()
                                        val nx = (change.position.x / size.width).coerceIn(0f, 1f)
                                        val ny = (change.position.y / size.height).coerceIn(0f, 1f)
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
                        val tl = Offset(cropQuad.topLeft.x * size.width, cropQuad.topLeft.y * size.height)
                        val tr = Offset(cropQuad.topRight.x * size.width, cropQuad.topRight.y * size.height)
                        val br = Offset(cropQuad.bottomRight.x * size.width, cropQuad.bottomRight.y * size.height)
                        val bl = Offset(cropQuad.bottomLeft.x * size.width, cropQuad.bottomLeft.y * size.height)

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
                    // Filter Strip
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 10.dp)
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
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    // Brightness & Contrast Sliders
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("سطوع", fontSize = 11.sp, modifier = Modifier.width(44.dp))
                        Slider(
                            value = brightness,
                            onValueChange = { brightness = it },
                            valueRange = -60f..60f,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("تباين", fontSize = 11.sp, modifier = Modifier.width(44.dp))
                        Slider(
                            value = contrast,
                            onValueChange = { contrast = it },
                            valueRange = 0.6f..1.8f,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { cropQuad = CropQuad.full() }) {
                            Text("إعادة تعيين القص", fontSize = 12.sp)
                        }
                        TextButton(
                            enabled = !isSaving,
                            onClick = {
                                isSaving = true
                                scope.launch {
                                    repository.updatePageEdits(
                                        docId = docId,
                                        pageId = pageId,
                                        cropQuad = cropQuad,
                                        filter = filter,
                                        brightness = brightness,
                                        contrast = contrast,
                                        rotationDegrees = rotation,
                                        applyFilterToAll = true
                                    )
                                    isSaving = false
                                    onSaved()
                                }
                            }
                        ) {
                            Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تطبيق الفلتر على كل الصفحات", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
