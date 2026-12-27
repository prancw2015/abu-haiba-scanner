package com.abuhaiba.scanner

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.abuhaiba.scanner.data.DocumentSource
import com.abuhaiba.scanner.data.FilterType
import com.abuhaiba.scanner.data.ScanMode
import com.abuhaiba.scanner.engine.CamScannerImportEngine
import com.abuhaiba.scanner.engine.ImageProcessor
import com.abuhaiba.scanner.ui.screens.DocumentDetailScreen
import com.abuhaiba.scanner.ui.screens.HomeScreen
import com.abuhaiba.scanner.ui.screens.PageEditorScreen
import com.abuhaiba.scanner.ui.screens.ScannerCameraScreen
import com.abuhaiba.scanner.ui.screens.SettingsCloudScreen
import com.abuhaiba.scanner.ui.screens.ToolsScreen
import com.abuhaiba.scanner.ui.theme.AbuHaibaScannerTheme
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ScannerApp

        val sharedPdfOrImageUri: Uri? = if (intent?.action == Intent.ACTION_SEND) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        } else null
        val sharedMime = intent?.type

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AbuHaibaScannerTheme {
                    val navController = rememberNavController()
                    val scope = rememberCoroutineScope()
                    val snapshot by app.repository.state.collectAsState()
                    val backStack by navController.currentBackStackEntryAsState()
                    val currentRoute = backStack?.destination?.route

                    val pdfImportLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) {
                            scope.launch {
                                val doc = CamScannerImportEngine.importPdfAsEditableDocument(this@MainActivity, app.repository, uri)
                                if (doc != null) navController.navigate("doc/${doc.id}")
                            }
                        }
                    }

                    val zipImportLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) {
                            scope.launch {
                                val doc = CamScannerImportEngine.importZipAsEditableDocument(this@MainActivity, app.repository, uri)
                                if (doc != null) navController.navigate("doc/${doc.id}")
                            }
                        }
                    }

                    val imagesImportLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.GetMultipleContents()
                    ) { uris ->
                        if (uris.isNotEmpty()) {
                            scope.launch {
                                val doc = CamScannerImportEngine.importImagesAsDocument(this@MainActivity, app.repository, uris)
                                if (doc != null) navController.navigate("doc/${doc.id}")
                            }
                        }
                    }

                    var pendingAppendDocId by remember { mutableStateOf<String?>(null) }
                    var pendingScanMode by remember { mutableStateOf(ScanMode.BATCH) }

                    val mlKitScannerLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartIntentSenderForResult()
                    ) { result ->
                        val activeMode = pendingScanMode
                        val appendTarget = pendingAppendDocId
                        pendingAppendDocId = null
                        if (result.resultCode == Activity.RESULT_OK) {
                            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                            val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
                            if (uris.isNotEmpty()) {
                                scope.launch {
                                    val rawBitmaps = uris.mapNotNull { uri ->
                                        ImageProcessor.decodeUriWithExif(this@MainActivity, uri)
                                    }
                                    if (rawBitmaps.isNotEmpty()) {
                                        val processedBitmaps = when (activeMode) {
                                            ScanMode.ID_CARD -> listOf(
                                                ImageProcessor.composeIdCardOnA4(
                                                    front = rawBitmaps[0],
                                                    back = rawBitmaps.getOrNull(1),
                                                    copies = 1
                                                )
                                            )
                                            ScanMode.PHOTO_ID -> listOf(
                                                ImageProcessor.composePassportPhotoSheet(rawBitmaps[0])
                                            )
                                            ScanMode.BOOK -> rawBitmaps.flatMap {
                                                ImageProcessor.splitBookSpread(it)
                                            }
                                            ScanMode.TIMESTAMP -> rawBitmaps.map {
                                                ImageProcessor.stampTimestamp(it)
                                            }
                                            else -> rawBitmaps
                                        }

                                        val autoFilter = when (activeMode) {
                                            ScanMode.WHITEBOARD -> FilterType.BW
                                            ScanMode.RESTORE -> FilterType.LIGHTEN
                                            else -> FilterType.ORIGINAL
                                        }

                                        val titlePrefix = when (activeMode) {
                                            ScanMode.ID_CARD -> "بطاقة"
                                            ScanMode.PHOTO_ID -> "صور شخصية"
                                            ScanMode.BOOK -> "كتاب"
                                            ScanMode.WHITEBOARD -> "سبورة"
                                            ScanMode.TIMESTAMP -> "موثّق بالتاريخ"
                                            ScanMode.RESTORE -> "صورة محسّنة"
                                            ScanMode.RECEIPT -> "إيصال"
                                            else -> "مسح"
                                        }

                                        val folderId = if (activeMode == ScanMode.ID_CARD || activeMode == ScanMode.PHOTO_ID) {
                                            "ids"
                                        } else {
                                            "all"
                                        }

                                        val docId = if (appendTarget != null) {
                                            app.repository.addPagesToDocument(
                                                appendTarget,
                                                processedBitmaps,
                                                filter = autoFilter
                                            )?.id ?: appendTarget
                                        } else {
                                            app.repository.createDocumentWithBitmaps(
                                                title = app.repository.generateDefaultTitle(titlePrefix),
                                                bitmaps = processedBitmaps,
                                                folderId = folderId,
                                                source = if (activeMode == ScanMode.ID_CARD) DocumentSource.ID_CARD else DocumentSource.CAMERA,
                                                filter = autoFilter
                                            ).id
                                        }

                                        processedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
                                        rawBitmaps.forEach { if (!it.isRecycled) it.recycle() }

                                        if (appendTarget == null) {
                                            navController.navigate("doc/$docId")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    fun launchSmartAiScanner(appendDocId: String? = null, mode: ScanMode = ScanMode.BATCH) {
                        pendingAppendDocId = appendDocId
                        pendingScanMode = mode
                        val pageLimit = when (mode) {
                            ScanMode.SINGLE, ScanMode.PHOTO_ID -> 1
                            ScanMode.ID_CARD -> 2
                            else -> 50
                        }
                        val options = GmsDocumentScannerOptions.Builder()
                            .setGalleryImportAllowed(true)
                            .setPageLimit(pageLimit)
                            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                            .build()
                        GmsDocumentScanning.getClient(options)
                            .getStartScanIntent(this@MainActivity)
                            .addOnSuccessListener { intentSender ->
                                mlKitScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                            }
                            .addOnFailureListener {
                                pendingAppendDocId = null
                                Toast.makeText(
                                    this@MainActivity,
                                    "جاري فتح الكاميرا البديلة...",
                                    Toast.LENGTH_SHORT
                                ).show()
                                navController.navigate("camera/${mode.name}/${appendDocId ?: "none"}")
                            }
                    }

                    LaunchedEffect(sharedPdfOrImageUri) {
                        if (sharedPdfOrImageUri != null) {
                            val imported = if (sharedMime == "application/pdf") {
                                CamScannerImportEngine.importPdfAsEditableDocument(this@MainActivity, app.repository, sharedPdfOrImageUri)
                            } else {
                                CamScannerImportEngine.importImagesAsDocument(this@MainActivity, app.repository, listOf(sharedPdfOrImageUri))
                            }
                            if (imported != null) navController.navigate("doc/${imported.id}")
                        }
                    }

                    val showBottomBar = currentRoute in listOf("home", "tools", "cloud")

                    Scaffold(
                        bottomBar = {
                            if (showBottomBar) {
                                NavigationBar {
                                    NavigationBarItem(
                                        selected = currentRoute == "home",
                                        onClick = { navController.navigate("home") { launchSingleTop = true } },
                                        icon = { Icon(Icons.Default.Description, contentDescription = null) },
                                        label = { Text("المستندات") }
                                    )
                                    NavigationBarItem(
                                        selected = currentRoute == "tools",
                                        onClick = { navController.navigate("tools") { launchSingleTop = true } },
                                        icon = { Icon(Icons.Default.Build, contentDescription = null) },
                                        label = { Text("الأدوات") }
                                    )
                                    NavigationBarItem(
                                        selected = currentRoute == "cloud",
                                        onClick = { navController.navigate("cloud") { launchSingleTop = true } },
                                        icon = { Icon(Icons.Default.Cloud, contentDescription = null) },
                                        label = { Text("السحابة") }
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        NavHost(
                            navController = navController,
                            startDestination = "home",
                            modifier = Modifier.padding(innerPadding)
                        ) {
                            composable("home") {
                                HomeScreen(
                                    snapshot = snapshot,
                                    repository = app.repository,
                                    onOpenDocument = { id -> navController.navigate("doc/$id") },
                                    onStartScan = { mode -> launchSmartAiScanner(null, mode) },
                                    onImportImages = { imagesImportLauncher.launch("image/*") },
                                    onImportPdf = { pdfImportLauncher.launch(arrayOf("application/pdf")) },
                                    onImportZip = { zipImportLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                                    onOpenCloudSettings = { navController.navigate("cloud") }
                                )
                            }
                            composable("tools") {
                                ToolsScreen(
                                    snapshot = snapshot,
                                    repository = app.repository,
                                    onStartScan = { mode -> launchSmartAiScanner(null, mode) },
                                    onImportPdf = { pdfImportLauncher.launch(arrayOf("application/pdf")) },
                                    onImportZip = { zipImportLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                                    onOpenDocument = { id -> navController.navigate("doc/$id") }
                                )
                            }
                            composable("cloud") {
                                SettingsCloudScreen(
                                    snapshot = snapshot,
                                    repository = app.repository,
                                    driveSync = app.driveSync
                                )
                            }
                            composable(
                                route = "camera/{mode}/{appendDocId}",
                                arguments = listOf(
                                    navArgument("mode") { type = NavType.StringType },
                                    navArgument("appendDocId") { type = NavType.StringType }
                                )
                            ) { entry ->
                                val modeName = entry.arguments?.getString("mode") ?: ScanMode.BATCH.name
                                val appendId = entry.arguments?.getString("appendDocId")?.takeIf { it != "none" }
                                ScannerCameraScreen(
                                    initialMode = runCatching { ScanMode.valueOf(modeName) }.getOrDefault(ScanMode.BATCH),
                                    appendToDocId = appendId,
                                    repository = app.repository,
                                    onDone = { docId ->
                                        navController.popBackStack()
                                        if (appendId == null) navController.navigate("doc/$docId")
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                            composable(
                                route = "doc/{docId}",
                                arguments = listOf(navArgument("docId") { type = NavType.StringType })
                            ) { entry ->
                                val docId = entry.arguments?.getString("docId") ?: return@composable
                                DocumentDetailScreen(
                                    docId = docId,
                                    snapshot = snapshot,
                                    repository = app.repository,
                                    driveSync = app.driveSync,
                                    onEditPage = { pageId -> navController.navigate("edit/$docId/$pageId") },
                                    onAddPagesViaCamera = { launchSmartAiScanner(docId, ScanMode.BATCH) },
                                    onOpenCloudSettings = { navController.navigate("cloud") },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                            composable(
                                route = "edit/{docId}/{pageId}",
                                arguments = listOf(
                                    navArgument("docId") { type = NavType.StringType },
                                    navArgument("pageId") { type = NavType.StringType }
                                )
                            ) { entry ->
                                val docId = entry.arguments?.getString("docId") ?: return@composable
                                val pageId = entry.arguments?.getString("pageId") ?: return@composable
                                PageEditorScreen(
                                    docId = docId,
                                    pageId = pageId,
                                    repository = app.repository,
                                    onSaved = { navController.popBackStack() },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
