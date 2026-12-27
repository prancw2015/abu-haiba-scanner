package com.abuhaiba.scanner.engine

import android.content.Context
import android.net.Uri
import com.abuhaiba.scanner.data.ScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin offline local backup & restore engine using standard ZIP archives.
 * Works 100% without Google Sign-In or internet connection.
 */
object LocalBackupManager {

    private const val INDEX_FILE = "scanner_store_v1.json"

    fun suggestedBackupFileName(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        return "abu-haiba-scanner-backup-$stamp.zip"
    }

    suspend fun exportBackupToUri(context: Context, destinationUri: Uri): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = context.filesDir
                val indexFile = File(root, INDEX_FILE)
                val docsDir = File(root, "docs")
                val sigsDir = File(root, "signatures")

                val outStream = context.contentResolver.openOutputStream(destinationUri)
                    ?: throw IllegalStateException("تعذر فتح مكان حفظ النسخة الاحتياطية")

                var bytesWritten = 0L
                ZipOutputStream(BufferedOutputStream(outStream)).use { zos ->
                    fun addFile(file: File, entryName: String) {
                        if (!file.exists() || !file.isFile) return
                        zos.putNextEntry(ZipEntry(entryName))
                        BufferedInputStream(FileInputStream(file)).use { bis ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = bis.read(buf)
                                if (n == -1) break
                                zos.write(buf, 0, n)
                                bytesWritten += n
                            }
                        }
                        zos.closeEntry()
                    }

                    fun addDir(dir: File, prefix: String) {
                        if (!dir.exists() || !dir.isDirectory) return
                        dir.listFiles()?.forEach { child ->
                            if (child.isDirectory) {
                                addDir(child, "$prefix/${child.name}")
                            } else {
                                addFile(child, "$prefix/${child.name}")
                            }
                        }
                    }

                    addFile(indexFile, INDEX_FILE)
                    addDir(docsDir, "docs")
                    addDir(sigsDir, "signatures")
                }
                bytesWritten
            }
        }

    suspend fun importBackupFromUri(
        context: Context,
        sourceUri: Uri,
        repository: ScannerRepository
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val root = context.filesDir
            val rootCanonical = root.canonicalPath
            val inStream = context.contentResolver.openInputStream(sourceUri)
                ?: throw IllegalStateException("تعذر قراءة ملف النسخة الاحتياطية")

            var restoredFiles = 0
            ZipInputStream(BufferedInputStream(inStream)).use { zis ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    // Allow only our known backup paths (prevents zip-slip traversal)
                    val allowed = name == INDEX_FILE ||
                        name.startsWith("docs/") ||
                        name.startsWith("signatures/")
                    if (!allowed) {
                        zis.closeEntry()
                        continue
                    }
                    val target = File(root, name)
                    if (!target.canonicalPath.startsWith(rootCanonical + File.separator)) {
                        zis.closeEntry()
                        continue
                    }
                    target.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(target)).use { bos ->
                        while (true) {
                            val n = zis.read(buf)
                            if (n == -1) break
                            bos.write(buf, 0, n)
                        }
                    }
                    restoredFiles++
                    zis.closeEntry()
                }
            }
            if (restoredFiles == 0) {
                throw IllegalStateException("الملف المختار لا يحتوي على نسخة احتياطية صالحة للتطبيق")
            }
            repository.reloadFromDisk()
            restoredFiles
        }
    }
}
