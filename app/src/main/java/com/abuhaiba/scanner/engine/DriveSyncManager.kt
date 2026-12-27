package com.abuhaiba.scanner.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.abuhaiba.scanner.data.ScanDocument
import com.abuhaiba.scanner.data.ScanPage
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.data.SyncResult
import com.abuhaiba.scanner.data.SyncState
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Handles Google Sign-In and incremental Google Drive REST v3 backup/sync
 * inside the user's own Drive folder ("ABU HAIBA Scanner Backups").
 */
class DriveSyncManager(
    private val context: Context,
    private val repository: ScannerRepository
) {
    companion object {
        const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val ROOT_FOLDER_NAME = "ABU HAIBA Scanner Backups"
        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
    }

    fun buildSignInClient(): GoogleSignInClient {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DRIVE_SCOPE))
            .build()
        return GoogleSignIn.getClient(context, gso)
    }

    fun getSignedInAccount(): GoogleSignInAccount? = GoogleSignIn.getLastSignedInAccount(context)

    fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun fetchAccessToken(): String? {
        val account = getSignedInAccount() ?: return null
        val androidAccount = account.account ?: return null
        return try {
            GoogleAuthUtil.getToken(context, androidAccount, "oauth2:$DRIVE_SCOPE")
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Per-document sync triggered by Pull-to-Refresh inside DocumentDetailScreen.
     * Merges remote & local pages safely without silently dropping edits from either device.
     */
    suspend fun syncDocument(docId: String, forceOnMobileData: Boolean = false): SyncResult =
        withContext(Dispatchers.IO) {
            val localDoc = repository.getDocument(docId)
                ?: return@withContext SyncResult(false, "المستند غير موجود")

            val settings = repository.state.value.settings
            val account = getSignedInAccount()
            if (account == null) {
                return@withContext SyncResult(
                    success = false,
                    messageAr = "سجّل الدخول بحساب Google لتفعيل المزامنة السحابية",
                    requiresSignIn = true
                )
            }
            if (settings.wifiOnly && !forceOnMobileData && !isWifiConnected()) {
                return@withContext SyncResult(
                    success = false,
                    messageAr = "المزامنة مضبوطة على Wi-Fi فقط — اتصل بواي فاي أو غيّر الإعداد"
                )
            }

            repository.setDocumentSyncState(docId, SyncState.SYNCING)
            val token = fetchAccessToken()
                ?: run {
                    repository.setDocumentSyncState(docId, SyncState.ERROR)
                    return@withContext SyncResult(
                        success = false,
                        messageAr = "تعذر الحصول على تصريح Google Drive — أعد تسجيل الدخول",
                        requiresSignIn = true
                    )
                }

            try {
                val rootId = findOrCreateFolder(token, ROOT_FOLDER_NAME, null)
                val docFolderId = localDoc.driveFolderId ?: findOrCreateFolder(token, localDoc.id, rootId)

                val remoteManifestId = findFileInFolder(token, "manifest.json", docFolderId)
                val remoteDoc = remoteManifestId?.let { fileId ->
                    val raw = downloadBytes(token, fileId)?.toString(Charsets.UTF_8)
                    raw?.let { repository.parseDocumentManifestJson(it) }
                }

                var uploaded = 0
                var downloaded = 0
                var conflicts = 0

                // Merge local & remote page lists safely by page ID
                val mergedPagesMap = linkedMapOf<String, ScanPage>()
                localDoc.pages.forEach { mergedPagesMap[it.id] = it }

                if (remoteDoc != null) {
                    for (rPage in remoteDoc.pages) {
                        val lPage = mergedPagesMap[rPage.id]
                        if (lPage == null) {
                            // Page exists remotely (added on another device) -> download it
                            val destOrig = File(repository.getDocDir(docId), rPage.originalFileName)
                            val fileId = rPage.driveFileId ?: findFileInFolder(token, rPage.originalFileName, docFolderId)
                            if (fileId != null) {
                                downloadBytes(token, fileId)?.let { bytes ->
                                    destOrig.writeBytes(bytes)
                                    val destProc = File(repository.getDocDir(docId), rPage.processedFileName)
                                    if (!destProc.exists()) destProc.writeBytes(bytes)
                                    downloaded++
                                }
                            }
                            mergedPagesMap[rPage.id] = rPage.copy(syncState = SyncState.SYNCED)
                        } else if (rPage.updatedAt > lPage.updatedAt) {
                            conflicts++
                            mergedPagesMap[rPage.id] = rPage.copy(syncState = SyncState.SYNCED)
                        }
                    }
                }

                // Upload new or modified local pages incrementally
                val finalPages = mergedPagesMap.values.map { page ->
                    val localFile = repository.getOriginalFile(docId, page)
                    val shouldUpload = localFile.exists() &&
                        (page.driveFileId == null || page.syncState != SyncState.SYNCED)
                    if (shouldUpload) {
                        val existingFileId = page.driveFileId ?: findFileInFolder(token, page.originalFileName, docFolderId)
                        val driveId = uploadFile(
                            token = token,
                            fileName = page.originalFileName,
                            mimeType = "image/jpeg",
                            bytes = localFile.readBytes(),
                            parentId = docFolderId,
                            existingFileId = existingFileId
                        )
                        uploaded++
                        page.copy(driveFileId = driveId, syncState = SyncState.SYNCED)
                    } else {
                        page
                    }
                }

                val now = System.currentTimeMillis()
                val syncedDoc = localDoc.copy(
                    title = if (remoteDoc != null && remoteDoc.updatedAt > localDoc.updatedAt) remoteDoc.title else localDoc.title,
                    pages = finalPages,
                    driveFolderId = docFolderId,
                    lastSyncedAt = now,
                    syncState = if (conflicts > 0) SyncState.CONFLICT else SyncState.SYNCED
                )

                val manifestBytes = repository.getDocumentManifestJson(syncedDoc).toByteArray(Charsets.UTF_8)
                uploadFile(
                    token = token,
                    fileName = "manifest.json",
                    mimeType = "application/json",
                    bytes = manifestBytes,
                    parentId = docFolderId,
                    existingFileId = remoteManifestId
                )

                repository.upsertSyncedDocument(syncedDoc)
                repository.updateSettings { it.copy(lastFullSyncAt = now) }

                val msg = buildString {
                    append("تمت المزامنة بنجاح")
                    if (uploaded > 0) append(" • رفع $uploaded صفحة")
                    if (downloaded > 0) append(" • تنزيل $downloaded صفحة")
                    if (conflicts > 0) append(" • دمج $conflicts تعديل")
                }
                SyncResult(true, msg, uploaded, downloaded, conflicts)
            } catch (e: Exception) {
                repository.setDocumentSyncState(docId, SyncState.ERROR)
                SyncResult(false, "فشل الاتصال بـ Google Drive: ${e.localizedMessage ?: "خطأ غير معروف"}")
            }
        }

    suspend fun backupAllDocuments(): SyncResult = withContext(Dispatchers.IO) {
        val docs = repository.state.value.documents.filter { !it.isTrashed }
        if (docs.isEmpty()) return@withContext SyncResult(true, "لا توجد مستندات للنسخ الاحتياطي")
        var totalUp = 0
        var totalDown = 0
        var failed = 0
        for (doc in docs) {
            val res = syncDocument(doc.id, forceOnMobileData = true)
            if (res.requiresSignIn) return@withContext res
            if (res.success) {
                totalUp += res.uploadedCount
                totalDown += res.downloadedCount
            } else failed++
        }
        if (failed > 0) SyncResult(false, "اكتملت جزئياً ($failed تعثرت، تم رفع $totalUp)", totalUp, totalDown)
        else SyncResult(true, "تم النسخ الاحتياطي لـ ${docs.size} مستند بنجاح", totalUp, totalDown)
    }

    suspend fun restoreAllFromDrive(): SyncResult = withContext(Dispatchers.IO) {
        if (getSignedInAccount() == null) {
            return@withContext SyncResult(false, "سجّل الدخول بحساب Google أولاً", requiresSignIn = true)
        }
        val token = fetchAccessToken()
            ?: return@withContext SyncResult(false, "تعذر تجديد تصريح Google Drive", requiresSignIn = true)
        try {
            val rootId = findFileByName(token, ROOT_FOLDER_NAME, "application/vnd.google-apps.folder", null)
                ?: return@withContext SyncResult(true, "لا توجد نسخ احتياطية سابقة على Drive")
            val folders = listChildFolders(token, rootId)
            var restoredDocs = 0
            var restoredPages = 0
            for ((_, folderId) in folders) {
                val manifestId = findFileInFolder(token, "manifest.json", folderId) ?: continue
                val json = downloadBytes(token, manifestId)?.toString(Charsets.UTF_8) ?: continue
                val doc = repository.parseDocumentManifestJson(json) ?: continue
                val dir = repository.getDocDir(doc.id)
                for (page in doc.pages) {
                    val destOrig = File(dir, page.originalFileName)
                    if (!destOrig.exists()) {
                        val fileId = page.driveFileId ?: findFileInFolder(token, page.originalFileName, folderId)
                        if (fileId != null) {
                            downloadBytes(token, fileId)?.let { bytes ->
                                destOrig.writeBytes(bytes)
                                File(dir, page.processedFileName).writeBytes(bytes)
                                restoredPages++
                            }
                        }
                    }
                }
                repository.upsertSyncedDocument(doc.copy(syncState = SyncState.SYNCED))
                restoredDocs++
            }
            SyncResult(true, "تمت استعادة $restoredDocs مستند ($restoredPages صفحة)", downloadedCount = restoredPages)
        } catch (e: Exception) {
            SyncResult(false, "فشل الاستعادة من Drive: ${e.localizedMessage ?: "خطأ"}")
        }
    }

    /**
     * Deletes a single document's folder from Google Drive while preserving the local copy on device.
     */
    suspend fun deleteDocumentFromDrive(docId: String): SyncResult = withContext(Dispatchers.IO) {
        val doc = repository.getDocument(docId)
            ?: return@withContext SyncResult(false, "المستند غير موجود")
        val account = getSignedInAccount()
            ?: return@withContext SyncResult(false, "سجّل الدخول بحساب Google أولاً", requiresSignIn = true)
        val token = fetchAccessToken()
            ?: return@withContext SyncResult(false, "تعذر الحصول على تصريح Google Drive — أعد تسجيل الدخول", requiresSignIn = true)

        try {
            val rootFolderId = findOrCreateFolder(token, ROOT_FOLDER_NAME, null)
            val targetFolderId = doc.driveFolderId?.takeIf { it.isNotBlank() }
                ?: findFileByName(token, doc.id, "application/vnd.google-apps.folder", rootFolderId)

            if (targetFolderId == null) {
                repository.clearDocumentCloudLink(docId)
                return@withContext SyncResult(true, "المستند غير مرفوع على السحابة أصلاً")
            }

            val conn = (URL("$DRIVE_FILES_URL/$targetFolderId").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                setRequestProperty("Authorization", "Bearer $token")
            }
            val code = conn.responseCode
            conn.disconnect()

            if (code in 200..299 || code == 404) {
                repository.clearDocumentCloudLink(docId)
                SyncResult(true, "تم حذف المستند من Google Drive بنجاح (مع بقاء النسخة المحلية)")
            } else {
                SyncResult(false, "تعذر حذف المستند من السحابة (HTTP $code)")
            }
        } catch (e: Exception) {
            SyncResult(false, "فشل حذف المستند من السحابة: ${e.localizedMessage ?: "خطأ"}")
        }
    }

    private fun findOrCreateFolder(token: String, name: String, parentId: String?): String {
        findFileByName(token, name, "application/vnd.google-apps.folder", parentId)?.let { return it }
        val meta = JSONObject().apply {
            put("name", name)
            put("mimeType", "application/vnd.google-apps.folder")
            if (parentId != null) put("parents", JSONArray().put(parentId))
        }
        val conn = (URL(DRIVE_FILES_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        conn.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        val body = conn.inputStream.bufferedReader().readText()
        return JSONObject(body).getString("id")
    }

    private fun findFileInFolder(token: String, name: String, parentId: String): String? =
        findFileByName(token, name, null, parentId)

    private fun findFileByName(token: String, name: String, mimeType: String?, parentId: String?): String? {
        val parts = mutableListOf("name = '${name.replace("'", "\\'")}'", "trashed = false")
        if (mimeType != null) parts.add("mimeType = '$mimeType'")
        if (parentId != null) parts.add("'$parentId' in parents")
        val q = URLEncoder.encode(parts.joinToString(" and "), "UTF-8")
        val url = "$DRIVE_FILES_URL?q=$q&fields=files(id,name)&pageSize=1"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $token")
        }
        if (conn.responseCode !in 200..299) return null
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        val files = json.optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    private fun listChildFolders(token: String, parentId: String): List<Pair<String, String>> {
        val q = URLEncoder.encode("'$parentId' in parents and mimeType = 'application/vnd.google-apps.folder' and trashed = false", "UTF-8")
        val url = "$DRIVE_FILES_URL?q=$q&fields=files(id,name)&pageSize=100"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $token")
        }
        if (conn.responseCode !in 200..299) return emptyList()
        val files = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { i ->
            val obj = files.getJSONObject(i)
            obj.getString("name") to obj.getString("id")
        }
    }

    private fun uploadFile(
        token: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        parentId: String,
        existingFileId: String?
    ): String {
        val boundary = "----AbuHaibaBoundary${System.currentTimeMillis()}"
        val endpoint = if (existingFileId != null) {
            "$DRIVE_UPLOAD_URL/$existingFileId?uploadType=multipart"
        } else {
            "$DRIVE_UPLOAD_URL?uploadType=multipart"
        }
        val meta = JSONObject().apply {
            put("name", fileName)
            if (existingFileId == null) put("parents", JSONArray().put(parentId))
        }
        val out = ByteArrayOutputStream()
        out.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
        out.write(meta.toString().toByteArray(Charsets.UTF_8))
        out.write("\r\n--$boundary\r\nContent-Type: $mimeType\r\n\r\n".toByteArray())
        out.write(bytes)
        out.write("\r\n--$boundary--\r\n".toByteArray())

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = if (existingFileId != null) "PATCH" else "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        conn.outputStream.use { it.write(out.toByteArray()) }
        val response = conn.inputStream.bufferedReader().readText()
        return JSONObject(response).getString("id")
    }

    private fun downloadBytes(token: String, fileId: String): ByteArray? {
        val url = "$DRIVE_FILES_URL/$fileId?alt=media"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $token")
        }
        return if (conn.responseCode in 200..299) conn.inputStream.use { it.readBytes() } else null
    }
}
