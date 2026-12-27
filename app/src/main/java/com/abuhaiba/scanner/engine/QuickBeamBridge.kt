package com.abuhaiba.scanner.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Integrates directly with ABU HAIBA QuickBeam (com.abuhaiba.quickbeam) when installed,
 * and falls back gracefully to the standard Android share sheet.
 */
object QuickBeamBridge {
    private const val QUICKBEAM_PACKAGE = "com.abuhaiba.quickbeam"

    fun isQuickBeamInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(QUICKBEAM_PACKAGE, 0)
        true
    } catch (_: Exception) {
        false
    }

    fun shareFile(context: Context, file: File, mimeType: String, preferQuickBeam: Boolean = false) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val baseIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (preferQuickBeam && isQuickBeamInstalled(context)) {
            baseIntent.setPackage(QUICKBEAM_PACKAGE)
            try {
                context.startActivity(baseIntent)
                return
            } catch (_: Exception) {
                baseIntent.setPackage(null)
            }
        }
        context.startActivity(Intent.createChooser(baseIntent, "مشاركة المستند"))
    }
}
