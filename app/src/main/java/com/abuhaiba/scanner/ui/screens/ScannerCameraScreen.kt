package com.abuhaiba.scanner.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.abuhaiba.scanner.data.DocumentSource
import com.abuhaiba.scanner.data.ScanMode
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.engine.ImageProcessor
import kotlinx.coroutines.launch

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
    val capturedBitmaps = remember { mutableStateListOf<Bitmap>() }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCameraPerm = it
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                uris.forEach { uri ->
                    ImageProcessor.decodeUriWithExif(context, uri)?.let { capturedBitmaps.add(it) }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    fun finishCapture() {
        if (capturedBitmaps.isEmpty() || isSaving) return
        isSaving = true
        scope.launch {
            val listToSave = if (mode == ScanMode.ID_CARD && capturedBitmaps.size >= 1) {
                val a4 = ImageProcessor.composeIdCardOnA4(
                    front = capturedBitmaps[0],
                    back = capturedBitmaps.getOrNull(1),
                    copies = 1
                )
                listOf(a4)
            } else {
                capturedBitmaps.toList()
            }

            val resultDocId = if (appendToDocId != null) {
                repository.addPagesToDocument(appendToDocId, listToSave)?.id ?: appendToDocId
            } else {
                repository.createDocumentWithBitmaps(
                    title = if (mode == ScanMode.ID_CARD) repository.generateDefaultTitle("بطاقة")
                    else repository.generateDefaultTitle("مسح"),
                    bitmaps = listToSave,
                    folderId = if (mode == ScanMode.ID_CARD) "ids" else "all",
                    source = if (mode == ScanMode.ID_CARD) DocumentSource.ID_CARD else DocumentSource.CAMERA
                ).id
            }
            capturedBitmaps.forEach { it.recycle() }
            capturedBitmaps.clear()
            isSaving = false
            onDone(resultDocId)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPerm) {
            val previewView = remember { PreviewView(context) }
            LaunchedEffect(lifecycleOwner, flashOn) {
                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    imageCapture.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                    try {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageCapture
                        )
                    } catch (_: Exception) { }
                }, ContextCompat.getMainExecutor(context))
            }
            DisposableEffect(Unit) {
                onDispose {
                    try {
                        ProcessCameraProvider.getInstance(context).get().unbindAll()
                    } catch (_: Exception) { }
                }
            }
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

            // Document framing guide overlay
            Canvas(modifier = Modifier.fillMaxSize()) {
                val insetX = size.width * 0.08f
                val boxW = size.width - insetX * 2
                val boxH = if (mode == ScanMode.ID_CARD) boxW * 0.63f else size.height * 0.62f
                val topY = (size.height - boxH) / 2f - 40f
                drawRect(
                    color = Color(0xFF2DD4BF),
                    topLeft = Offset(insetX, topY),
                    size = Size(boxW, boxH),
                    style = Stroke(width = 4f)
                )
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
            Surface(color = Color.Black.copy(alpha = 0.55f), shape = RoundedCornerShape(20.dp)) {
                Text(
                    text = if (mode == ScanMode.ID_CARD) {
                        if (capturedBitmaps.isEmpty()) "صوّر وجه البطاقة" else "صوّر ظهر البطاقة أو اضغط حفظ"
                    } else if (appendToDocId != null) {
                        "إضافة صفحات للمستند"
                    } else mode.labelAr,
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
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
                .background(Color.Black.copy(alpha = 0.65f))
                .padding(vertical = 14.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Mode Switcher
            if (appendToDocId == null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(bottom = 14.dp)
                ) {
                    listOf(ScanMode.SINGLE, ScanMode.BATCH, ScanMode.ID_CARD, ScanMode.BOOK).forEach { m ->
                        Text(
                            text = m.labelAr,
                            color = if (mode == m) Color(0xFF2DD4BF) else Color.White.copy(alpha = 0.7f),
                            fontWeight = if (mode == m) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable { mode = m }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Gallery import
                IconButton(
                    onClick = { galleryLauncher.launch("image/*") },
                    modifier = Modifier.size(52.dp).background(Color.White.copy(alpha = 0.16f), CircleShape)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = "المعرض", tint = Color.White)
                }

                // Shutter button
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .clickable {
                            imageCapture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        val bmp = imageProxyToBitmap(image)
                                        image.close()
                                        if (bmp != null) {
                                            capturedBitmaps.add(bmp)
                                            if (mode == ScanMode.SINGLE && appendToDocId == null) {
                                                finishCapture()
                                            }
                                        }
                                    }
                                    override fun onError(exception: ImageCaptureException) { }
                                }
                            )
                        }
                )

                // Confirm batch button
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(
                            if (capturedBitmaps.isNotEmpty()) Color(0xFF0D9488) else Color.White.copy(alpha = 0.16f),
                            CircleShape
                        )
                        .clickable(enabled = capturedBitmaps.isNotEmpty() && !isSaving) { finishCapture() },
                    contentAlignment = Alignment.Center
                ) {
                    if (capturedBitmaps.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Check, contentDescription = "تم", tint = Color.White, modifier = Modifier.size(20.dp))
                            Text("${capturedBitmaps.size}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                }
            }
        }
    }
}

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
