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
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abuhaiba.scanner.BuildConfig
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.ScannerStoreSnapshot
import com.abuhaiba.scanner.engine.DriveSyncManager
import com.abuhaiba.scanner.engine.UpdateChecker
import com.abuhaiba.scanner.ui.components.FormatUtils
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
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            try {
                val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
                val account = task.getResult(ApiException::class.java)
                repository.updateSettings {
                    it.copy(accountEmail = account.email, accountName = account.displayName)
                }
                statusMessage = "تم تسجيل الدخول: ${account.email}"
            } catch (e: Exception) {
                statusMessage = "تعذر إكمال تسجيل الدخول (تأكد من إضافة SHA-1 في Google Cloud Console)"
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

        // In-App GitHub Updater Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("تحديثات التطبيق (GitHub)", fontWeight = FontWeight.Bold)
                    Text(
                        "الإصدار الحالي: v${BuildConfig.VERSION_NAME}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = {
                            isBusy = true
                            scope.launch {
                                val info = UpdateChecker.checkForUpdates()
                                statusMessage = info.messageAr
                                isBusy = false
                                if (info.hasUpdate && info.releaseUrl.isNotBlank()) {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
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
