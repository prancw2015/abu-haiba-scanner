package com.abuhaiba.scanner.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.abuhaiba.scanner.BuildConfig
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.ScannerStoreSnapshot
import com.abuhaiba.scanner.engine.DocAlignerOnnx
import com.abuhaiba.scanner.engine.DriveSyncManager
import com.abuhaiba.scanner.engine.LocalBackupManager
import com.abuhaiba.scanner.engine.ModelManager
import com.abuhaiba.scanner.ui.components.FormatUtils
import com.abuhaiba.scanner.updater.AppUpdater
import com.abuhaiba.scanner.updater.InstallLaunchResult
import com.abuhaiba.scanner.updater.UpdateCheckState
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.launch

@Composable
fun SettingsCloudScreen(
    snapshot: ScannerStoreSnapshot,
    repository: ScannerRepository,
    driveSync: DriveSyncManager
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var updateState by remember { mutableStateOf<UpdateCheckState>(UpdateCheckState.Idle) }
    var pendingInstallFile by remember { mutableStateOf<java.io.File?>(null) }

    var sa24Downloaded by remember { mutableStateOf(ModelManager.isSa24Downloaded(context)) }
    var sa24Downloading by remember { mutableStateOf(false) }
    var sa24Progress by remember { mutableFloatStateOf(0f) }
    var sa24Detail by remember { mutableStateOf("") }

    var ocrDownloaded by remember { mutableStateOf(ModelManager.isOcrDownloaded(context)) }
    var ocrBestDownloaded by remember { mutableStateOf(ModelManager.isOcrBestDownloaded(context)) }
    var ocrDownloading by remember { mutableStateOf(false) }
    var ocrProgress by remember { mutableFloatStateOf(0f) }
    var ocrDetail by remember { mutableStateOf("") }

    var srDownloaded by remember { mutableStateOf(ModelManager.isSrDownloaded(context)) }
    var srDownloading by remember { mutableStateOf(false) }
    var srProgress by remember { mutableFloatStateOf(0f) }
    var srDetail by remember { mutableStateOf("") }

    DisposableEffect(lifecycleOwner, pendingInstallFile) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val apk = pendingInstallFile
                if (apk != null && AppUpdater.canInstallPackages(context)) {
                    pendingInstallFile = null
                    AppUpdater.launchInstaller(context, apk)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            repository.updateSettings {
                it.copy(accountEmail = account.email, accountName = account.displayName)
            }
            statusMessage = "تم تسجيل الدخول: ${account.email}"
        } catch (e: ApiException) {
            val sha1 = getAppSha1(context)
            statusMessage = when (e.statusCode) {
                10 -> "فشل تسجيل الدخول (DEVELOPER_ERROR #10): أضف OAuth Android Client في Google Cloud Console بالباكدج ${context.packageName} والبصمة SHA-1: $sha1"
                12500 -> "فشل تسجيل الدخول (#12500): تأكد من تفعيل OAuth Consent Screen وإضافة حسابك كـ Test User وإضافة SHA-1: $sha1"
                12501 -> "تم إلغاء تسجيل الدخول"
                7 -> "لا يوجد اتصال بالإنترنت"
                else -> "تعذر تسجيل الدخول (كود الخطأ: ${e.statusCode}) • SHA-1: $sha1"
            }
        } catch (e: Exception) {
            statusMessage = "تعذر إكمال تسجيل الدخول: ${e.localizedMessage ?: "خطأ غير معروف"}"
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            isBusy = true
            scope.launch {
                val res = LocalBackupManager.exportBackupToUri(context, uri)
                isBusy = false
                statusMessage = res.fold(
                    onSuccess = { bytes -> "تم حفظ النسخة الاحتياطية المحلية بنجاح (${FormatUtils.formatBytes(bytes)})" },
                    onFailure = { err -> err.message ?: "تعذر حفظ النسخة الاحتياطية المحلية" }
                )
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isBusy = true
            scope.launch {
                val res = LocalBackupManager.importBackupFromUri(context, uri, repository)
                isBusy = false
                statusMessage = res.fold(
                    onSuccess = { count -> "تمت استعادة النسخة الاحتياطية المحلية ($count ملف)" },
                    onFailure = { err -> err.message ?: "تعذر استعادة النسخة الاحتياطية المحلية" }
                )
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "الحساب والسحابة والإعدادات",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            statusMessage?.let { msg ->
                Spacer(Modifier.height(6.dp))
                Text(msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }

        // Google Sign-In & Drive Backup Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                snapshot.settings.accountName ?: "غير مسجل الدخول",
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                snapshot.settings.accountEmail ?: "سجّل دخول بحساب Google لحفظ ملفاتك على Drive الخاص بك",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (snapshot.settings.accountEmail == null) {
                        Button(
                            onClick = { signInLauncher.launch(driveSync.buildSignInClient().signInIntent) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("تسجيل الدخول بـ Google")
                        }
                    } else {
                        Text(
                            "آخر مزامنة: ${FormatUtils.formatDate(snapshot.settings.lastFullSyncAt)}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "المساحة المحلية المستخدمة: ${FormatUtils.formatBytes(repository.getTotalLocalBytes())}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                enabled = !isBusy,
                                onClick = {
                                    isBusy = true
                                    scope.launch {
                                        val res = driveSync.backupAllDocuments()
                                        statusMessage = res.messageAr
                                        isBusy = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CloudUpload, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("نسخ الآن", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                enabled = !isBusy,
                                onClick = {
                                    isBusy = true
                                    scope.launch {
                                        val res = driveSync.restoreAllFromDrive()
                                        statusMessage = res.messageAr
                                        isBusy = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("استعادة", fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                driveSync.buildSignInClient().signOut()
                                repository.updateSettings { it.copy(accountEmail = null, accountName = null) }
                                statusMessage = "تم تسجيل الخروج"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Logout, contentDescription = null, tint = Color(0xFFDC2626))
                            Spacer(Modifier.width(6.dp))
                            Text("تسجيل الخروج", color = Color(0xFFDC2626))
                        }
                    }
                    if (isBusy) {
                        Spacer(Modifier.height(8.dp))
                        CircularProgressIndicator()
                    }
                }
            }
        }

        // Offline Local ZIP Backup & Restore Card (no account required!)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FolderZip, contentDescription = null, tint = Color(0xFF0D9488))
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("النسخ الاحتياطي المحلي (أوفلاين - ZIP)", fontWeight = FontWeight.Bold)
                            Text(
                                "احفظ كل مستنداتك وتوقيعاتك كملف ZIP بدون حساب أو إنترنت • المساحة الحالية: ${FormatUtils.formatBytes(repository.getTotalLocalBytes())}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !isBusy,
                            onClick = {
                                exportBackupLauncher.launch(LocalBackupManager.suggestedBackupFileName())
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("تصدير نسخة", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            enabled = !isBusy,
                            onClick = {
                                importBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("استعادة ZIP", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Sync Preferences Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("إعدادات المزامنة والأمان", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "المزامنة عبر Wi-Fi فقط",
                        checked = snapshot.settings.wifiOnly,
                        onCheckedChange = { checked -> repository.updateSettings { it.copy(wifiOnly = checked) } }
                    )
                    SettingSwitchRow(
                        title = "تشفير AES-256 قبل الرفع إلى Drive",
                        checked = snapshot.settings.encryptBeforeUpload,
                        onCheckedChange = { checked -> repository.updateSettings { it.copy(encryptBeforeUpload = checked) } }
                    )
                    SettingSwitchRow(
                        title = "قفل التطبيق بالبصمة / PIN",
                        checked = snapshot.settings.appLockEnabled,
                        onCheckedChange = { checked -> repository.updateSettings { it.copy(appLockEnabled = checked) } }
                    )
                }
            }
        }

        // Optional High-Accuracy AI Edge Model (FastViT-SA24)
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("نموذج الذكاء الاصطناعي لتحديد الحواف", fontWeight = FontWeight.Bold)
                            Text(
                                "الافتراضي: FastViT-T8 (مدمج وسريع • 0.9906) • الاختياري: FastViT-SA24 (أعلى دقة • 0.9937 • 83 MB)",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    if (sa24Downloading) {
                        Text("جاري تحميل FastViT-SA24...", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (sa24Progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(sa24Detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { ModelManager.cancelDownload(); sa24Downloading = false },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("إلغاء التحميل") }
                    } else if (sa24Downloaded) {
                        SettingSwitchRow(
                            title = "تفعيل نموذج الدقة القصوى FastViT-SA24",
                            checked = snapshot.settings.useHighAccuracyModel,
                            onCheckedChange = { enabled ->
                                repository.updateSettings { it.copy(useHighAccuracyModel = enabled) }
                                scope.launch {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        DocAlignerOnnx.reloadModel(context, useSa24 = enabled)
                                    }
                                    statusMessage = if (enabled) "تم تفعيل FastViT-SA24 (الدقة القصوى)" else "تم العودة إلى FastViT-T8 (السريع)"
                                }
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = {
                                ModelManager.deleteSa24(context)
                                sa24Downloaded = false
                                repository.updateSettings { it.copy(useHighAccuracyModel = false) }
                                statusMessage = "تم حذف FastViT-SA24 وتحرير المساحة"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFDC2626))
                            Spacer(Modifier.width(6.dp))
                            Text("حذف النموذج لتحرير 83 MB", color = Color(0xFFDC2626), fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = {
                                sa24Downloading = true
                                sa24Progress = 0f
                                sa24Detail = "جاري بدء التحميل..."
                                scope.launch {
                                    val res = ModelManager.downloadSa24(context) { pct, detail ->
                                        sa24Progress = pct
                                        sa24Detail = detail
                                    }
                                    sa24Downloading = false
                                    res.onSuccess {
                                        sa24Downloaded = true
                                        repository.updateSettings { it.copy(useHighAccuracyModel = true) }
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            DocAlignerOnnx.reloadModel(context, useSa24 = true)
                                        }
                                        statusMessage = "تم تحميل وتفعيل FastViT-SA24 بنجاح!"
                                    }.onFailure { err ->
                                        statusMessage = err.message ?: "تعذر تحميل النموذج"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("تحميل FastViT-SA24 (اختياري • 83 MB)", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Offline Arabic + English OCR & AI Super-Resolution Models Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        Text("الـ OCR العربي ورفع الجودة بالـ AI (أوفلاين)", fontWeight = FontWeight.Bold)
                        Text(
                            "تُحمّل مرة واحدة فقط وتعمل بعدها بدون إنترنت وبحجم خفيف جداً",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // OCR Arabic + English (High-Accuracy tessdata_best + language picker)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "استخراج النص OCR (لغة القراءة)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("ara" to "عربي فقط (الأدق)", "ara+eng" to "عربي + إنجليزي", "eng" to "إنجليزي").forEach { (code, label) ->
                                androidx.compose.material3.FilterChip(
                                    selected = snapshot.settings.ocrLanguage == code,
                                    onClick = { repository.updateSettings { it.copy(ocrLanguage = code) } },
                                    label = { Text(label, fontSize = 10.sp) }
                                )
                            }
                        }
                        if (ocrDownloading) {
                            LinearProgressIndicator(
                                progress = { (ocrProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(ocrDetail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (ocrBestDownloaded) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("✓ نموذج الدقة القصوى (tessdata_best) مفعّل", fontSize = 12.sp, color = Color(0xFF059669), fontWeight = FontWeight.Medium)
                                TextButton(onClick = {
                                    ModelManager.deleteOcr(context)
                                    ocrDownloaded = false
                                    ocrBestDownloaded = false
                                    statusMessage = "تم حذف ملفات OCR"
                                }) {
                                    Text("حذف", color = Color(0xFFDC2626), fontSize = 12.sp)
                                }
                            }
                        } else {
                            if (ocrDownloaded) {
                                Text(
                                    "مثبّت حالياً: النسخة السريعة (أقل دقة في العربي). يُنصح بالترقية لنموذج الدقة القصوى:",
                                    fontSize = 11.sp,
                                    color = Color(0xFFD97706)
                                )
                            }
                            Button(
                                onClick = {
                                    ocrDownloading = true
                                    ocrProgress = 0f
                                    ocrDetail = "جاري بدء التحميل..."
                                    scope.launch {
                                        val res = ModelManager.downloadOcrBestModels(context) { pct, detail ->
                                            ocrProgress = pct
                                            ocrDetail = detail
                                        }
                                        ocrDownloading = false
                                        res.onSuccess {
                                            ocrDownloaded = true
                                            ocrBestDownloaded = true
                                            statusMessage = "تم تثبيت OCR فائق الدقة للعربي والإنجليزي بنجاح!"
                                        }.onFailure { err ->
                                            statusMessage = err.message ?: "تعذر تحميل ملفات OCR"
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (ocrDownloaded) "ترقية إلى OCR فائق الدقة (28 MB)" else "تحميل OCR فائق الدقة (28 MB)",
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    // AI Super-Resolution (Real-ESRGAN)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "تكبير الصور بالـ AI (Real-ESRGAN • 4.9 MB — للصور فقط، وليس للنصوص الصغيرة)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (srDownloading) {
                            LinearProgressIndicator(
                                progress = { (srProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(srDetail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (srDownloaded) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("✓ جاهز للعمل أوفلاين", fontSize = 12.sp, color = Color(0xFF059669), fontWeight = FontWeight.Medium)
                                TextButton(onClick = {
                                    ModelManager.deleteSr(context)
                                    srDownloaded = false
                                    statusMessage = "تم حذف نموذج رفع الجودة"
                                }) {
                                    Text("حذف", color = Color(0xFFDC2626), fontSize = 12.sp)
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    srDownloading = true
                                    srProgress = 0f
                                    srDetail = "جاري بدء التحميل..."
                                    scope.launch {
                                        val res = ModelManager.downloadSrModel(context) { pct, detail ->
                                            srProgress = pct
                                            srDetail = detail
                                        }
                                        srDownloading = false
                                        res.onSuccess {
                                            srDownloaded = true
                                            statusMessage = "تم تثبيت نموذج رفع الجودة بالـ AI بنجاح!"
                                        }.onFailure { err ->
                                            statusMessage = err.message ?: "تعذر تحميل نموذج رفع الجودة"
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("تحميل Real-ESRGAN AI (4.9 MB)", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // In-App GitHub Updater Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("التحديث الداخلي (GitHub)", fontWeight = FontWeight.Bold)
                    Text(
                        "الإصدار الحالي: v${BuildConfig.VERSION_NAME}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))

                    when (val s = updateState) {
                        is UpdateCheckState.Idle -> {
                            OutlinedButton(
                                onClick = {
                                    updateState = UpdateCheckState.Checking
                                    scope.launch {
                                        val res = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                                        res.onSuccess { info ->
                                            if (info == null) {
                                                updateState = UpdateCheckState.UpToDate
                                                statusMessage = "تطبيقك على أحدث إصدار (v${BuildConfig.VERSION_NAME})"
                                            } else {
                                                val cached = AppUpdater.getCachedVerifiedApk(context, info)
                                                updateState = if (cached != null) {
                                                    UpdateCheckState.ReadyToInstall(info, cached)
                                                } else {
                                                    UpdateCheckState.Available(info)
                                                }
                                                statusMessage = "يتوفر تحديث جديد: v${info.versionName}"
                                            }
                                        }.onFailure { err ->
                                            updateState = UpdateCheckState.Error(
                                                err.message ?: "تعذر التحقق من التحديثات"
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.SystemUpdate, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("التحقق من وجود تحديثات")
                            }
                        }

                        is UpdateCheckState.Checking -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                                Text("جاري التحقق من التحديثات...", fontSize = 13.sp)
                            }
                        }

                        is UpdateCheckState.UpToDate -> {
                            Text(
                                "تطبيقك محدّث على آخر إصدار (v${BuildConfig.VERSION_NAME})",
                                fontSize = 13.sp,
                                color = Color(0xFF0D9488),
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { updateState = UpdateCheckState.Idle },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("إعادة التحقق")
                            }
                        }

                        is UpdateCheckState.Available -> {
                            Text(
                                "تحديث متاح: ${s.info.releaseTitle} (v${s.info.versionName})",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (s.info.releaseNotes.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    s.info.releaseNotes,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (s.info.assetSizeBytes > 0L) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "الحجم: ${FormatUtils.formatBytes(s.info.assetSizeBytes)}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    updateState = UpdateCheckState.Downloading(s.info, 0f, "جاري بدء التنزيل...")
                                    scope.launch {
                                        val res = AppUpdater.downloadAndInstall(context, s.info) { pct, detail ->
                                            updateState = UpdateCheckState.Downloading(s.info, pct, detail)
                                        }
                                        res.onSuccess { (apkFile, installRes) ->
                                            if (installRes == InstallLaunchResult.NEED_PERMISSION) {
                                                pendingInstallFile = apkFile
                                            }
                                            updateState = UpdateCheckState.ReadyToInstall(s.info, apkFile)
                                        }.onFailure { err ->
                                            updateState = UpdateCheckState.Error(
                                                err.message ?: "تعذر تنزيل التحديث"
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("تنزيل وتثبيت التحديث")
                            }
                            if (s.info.htmlUrl.isNotBlank()) {
                                TextButton(
                                    onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.info.htmlUrl)))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("فتح صفحة الإصدار", fontSize = 12.sp)
                                }
                            }
                        }

                        is UpdateCheckState.Downloading -> {
                            Text(
                                "جاري تنزيل الإصدار v${s.info.versionName}...",
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { (s.progress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                s.detail,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    AppUpdater.cancelDownload()
                                    updateState = UpdateCheckState.Available(s.info)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("إلغاء التنزيل")
                            }
                        }

                        is UpdateCheckState.ReadyToInstall -> {
                            Text(
                                "تم تنزيل الإصدار v${s.info.versionName} وهو جاهز للتثبيت",
                                fontSize = 13.sp,
                                color = Color(0xFF0D9488),
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val res = AppUpdater.launchInstaller(context, s.apkFile)
                                    if (res == InstallLaunchResult.NEED_PERMISSION) {
                                        pendingInstallFile = s.apkFile
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.SystemUpdate, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("تثبيت الآن")
                            }
                        }

                        is UpdateCheckState.Error -> {
                            Text(
                                s.message,
                                fontSize = 12.sp,
                                color = Color(0xFFDC2626)
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { updateState = UpdateCheckState.Idle },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("إعادة المحاولة")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun getAppSha1(context: android.content.Context): String {
    return try {
        val pm = context.packageManager
        val sigBytes = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        } ?: return "غير متاح"
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(sigBytes)
        digest.joinToString(":") { "%02X".format(it) }
    } catch (_: Exception) {
        "غير متاح"
    }
}
