package com.abuhaiba.scanner.engine

import com.abuhaiba.scanner.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val hasUpdate: Boolean,
    val latestTag: String,
    val releaseUrl: String,
    val notes: String,
    val messageAr: String
)

/**
 * Standard Abu Haiba ecosystem GitHub Releases updater.
 */
object UpdateChecker {
    private const val API_URL = "https://api.github.com/repos/prancw2015/abu-haiba-scanner/releases/latest"

    suspend fun checkForUpdates(): UpdateInfo = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) {
                return@withContext UpdateInfo(
                    hasUpdate = false,
                    latestTag = BuildConfig.VERSION_NAME,
                    releaseUrl = "",
                    notes = "",
                    messageAr = "أنت على أحدث إصدار متاح حالياً (${BuildConfig.VERSION_NAME})"
                )
            }
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val tag = json.optString("tag_name", BuildConfig.VERSION_NAME).removePrefix("v")
            val htmlUrl = json.optString("html_url", "")
            val body = json.optString("body", "")
            val hasUpdate = isNewerVersion(tag, BuildConfig.VERSION_NAME)
            UpdateInfo(
                hasUpdate = hasUpdate,
                latestTag = tag,
                releaseUrl = htmlUrl,
                notes = body,
                messageAr = if (hasUpdate) "يتوفر تحديث جديد: v$tag" else "تطبيقك محدّث (v${BuildConfig.VERSION_NAME})"
            )
        } catch (_: Exception) {
            UpdateInfo(
                hasUpdate = false,
                latestTag = BuildConfig.VERSION_NAME,
                releaseUrl = "",
                notes = "",
                messageAr = "تعذر التحقق من التحديثات — تأكد من الاتصال بالإنترنت"
            )
        }
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.split(".").mapNotNull { it.toIntOrNull() }
        val lParts = local.split(".").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }
}
