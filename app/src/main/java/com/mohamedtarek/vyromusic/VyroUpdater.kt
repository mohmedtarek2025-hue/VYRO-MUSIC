package com.mohamedtarek.vyromusic

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(
    val latestTag: String,
    val notes: String,
    val apkUrl: String,
    val isNewer: Boolean
)

object VyroUpdater {
    private val client = OkHttpClient()
    private const val REPO_API = "https://api.github.com/repos/mohmedtarek2025-hue/VYRO-MUSIC/releases/latest"

    fun currentVersionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "6.0.2-TITAN"
    }.getOrDefault("6.0.2-TITAN")

    private fun isNewerVersion(current: String, remote: String): Boolean {
        val curNums = current.removePrefix("v").substringBefore("-").split(".").mapNotNull { it.toIntOrNull() }
        val remNums = remote.removePrefix("v").substringBefore("-").split(".").mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(curNums.size, remNums.size)) {
            val c = curNums.getOrElse(i) { 0 }
            val r = remNums.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    suspend fun checkForUpdate(context: Context): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(REPO_API).header("User-Agent", "VYRO-Music-6.0.2").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("تعذّر الاتصال بـ GitHub (${resp.code})")
                val json = JSONObject(resp.body?.string() ?: "{}")
                val tag = json.optString("tag_name", "v6.0.2-TITAN")
                val notes = json.optString("body", "تحديث جديد لـ VYRO Music")
                val assets = json.optJSONArray("assets")
                var apkUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val url = assets.getJSONObject(i).optString("browser_download_url", "")
                        if (url.endsWith(".apk", ignoreCase = true)) { apkUrl = url; break }
                    }
                }
                val isNewer = isNewerVersion(currentVersionName(context), tag) && apkUrl.isNotBlank()
                UpdateInfo(tag, notes, apkUrl, isNewer)
            }
        }
    }

    suspend fun downloadAndInstall(context: Context, apkUrl: String, onProgress: (Float) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(dir, "vyro_update.apk")
            val req = Request.Builder().url(apkUrl).header("User-Agent", "VYRO-Music-6.0.2").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("فشل تنزيل التحديث (${resp.code})")
                val body = resp.body ?: throw IllegalStateException("ملف التحديث فارغ")
                val total = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    apkFile.outputStream().use { output ->
                        val buf = ByteArray(8192)
                        var readTotal = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            readTotal += n
                            withContext(Dispatchers.Main) { onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)) }
                        }
                    }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            withContext(Dispatchers.Main) { context.startActivity(installIntent) }
        }
    }
}
