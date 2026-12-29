package com.mohamedtarek.vyromusic

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(val latestTag: String, val notes: String, val apkUrl: String, val isNewer: Boolean)

object VyroUpdateNotifier {
    const val CHANNEL_ID = "vyro_update_chime_v1"
    const val EXTRA_OPEN_UPDATES = "com.mohamedtarek.vyromusic.OPEN_UPDATES"
    private const val NOTIF_ID = 6040
    private const val JOB_ID = 6041

    private fun chimeUri(context: Context): Uri =
        Uri.parse("android.resource://${context.packageName}/${R.raw.vyro_update_chime}")

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "تحديثات VYRO Music",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "تنبيه صوتي مميز عند توفر إصدار جديد من VYRO Music"
                    setSound(chimeUri(context), attrs)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0L, 140L, 90L, 180L)
                    enableLights(true)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    /**
     * Plays the custom luxury VYRO update chime cleanly.
     * Uses USAGE_MEDIA when the user has notification ringer turned very low ("شبه سايلنت")
     * so the chime remains crisp and clearly audible while respecting full Do-Not-Disturb silence.
     */
    fun playUpdateChime(context: Context, isManualPreview: Boolean = false) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val inTotalDnd = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                nm != null &&
                (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE ||
                    nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS)
            if (inTotalDnd && !isManualPreview) return

            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (!isManualPreview && am != null) {
                // Respect full Silent mode; play clearly on Vibrate / Low Ringer / Normal
                if (am.ringerMode == AudioManager.RINGER_MODE_SILENT) return
            }

            val mp = MediaPlayer()
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            mp.setAudioAttributes(attrs)
            mp.setDataSource(context, chimeUri(context))
            mp.setVolume(0.95f, 0.95f)
            mp.setOnCompletionListener { player -> runCatching { player.release() } }
            mp.setOnErrorListener { player, _, _ -> runCatching { player.release() }; true }
            mp.prepare()
            mp.start()
        }
    }

    /**
     * Sends high-priority notification + plays distinctive chime ONCE per new release tag.
     */
    fun notifyIfNewUpdate(context: Context, info: UpdateInfo, isAr: Boolean, forceChime: Boolean = false) {
        if (!info.isNewer) return
        if (!VyroPrefs.getUpdateAlertsEnabled(context)) return

        val lastTag = VyroPrefs.getNotifiedUpdateTag(context)
        if (!forceChime && lastTag == info.latestTag) return
        VyroPrefs.setNotifiedUpdateTag(context, info.latestTag)

        ensureChannel(context)

        // Post High-Importance Notification if permission granted
        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        if (canNotify) {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_UPDATES, true)
            }
            val pi = PendingIntent.getActivity(
                context,
                NOTIF_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = if (isAr) "تحديث جديد لـ VYRO Music (${info.latestTag})" else "New VYRO Music Update (${info.latestTag})"
            val body = if (isAr) "اضغط لتحميل وتثبيت الإصدار الجديد مباشرة بأحدث التحسينات." else "Tap to download and install the latest release directly."

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_vyro_fg)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setAutoCancel(true)
                .setSound(chimeUri(context))
                .setVibrate(longArrayOf(0L, 140L, 90L, 180L))
                .setContentIntent(pi)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIF_ID, notif)
        }

        // If notification volume is very low or vibrate ("شبه سايلنت"), play our clear luxury chime once on media stream
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val lowNotifVolume = if (am != null) {
            val cur = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION).coerceAtLeast(1)
            am.ringerMode == AudioManager.RINGER_MODE_VIBRATE || (cur * 100 / max) < 40
        } else true

        if (lowNotifVolume || !canNotify || forceChime) {
            playUpdateChime(context, isManualPreview = false)
        }
    }

    fun schedulePeriodicCheck(context: Context) {
        runCatching {
            ensureChannel(context)
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, VyroUpdateCheckJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(6L * 60L * 60L * 1000L) // Every 6 hours automatically
                .build()
            scheduler.schedule(info)
        }
    }
}

class VyroUpdateCheckJobService : JobService() {
    private val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        if (!VyroPrefs.getUpdateAlertsEnabled(this)) return false
        jobScope.launch {
            runCatching {
                VyroUpdater.checkForUpdate(applicationContext).onSuccess { info ->
                    if (info.isNewer) {
                        VyroUpdateNotifier.notifyIfNewUpdate(
                            applicationContext,
                            info,
                            VyroPrefs.isArabic(applicationContext)
                        )
                    }
                }
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        jobScope.cancel()
        return true
    }
}

object VyroUpdater {
    private val client = OkHttpClient()
    private const val REPO_API = "https://api.github.com/repos/mohmedtarek2025-hue/VYRO-MUSIC/releases/latest"

    fun currentVersionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "6.0.5-TITAN"
    }.getOrDefault("6.0.5-TITAN")

    private fun isNewerVersion(current: String, remote: String): Boolean {
        val curNums = current.removePrefix("v").substringBefore("-").split(".").mapNotNull { it.toIntOrNull() }
        val remNums = remote.removePrefix("v").substringBefore("-").split(".").mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(curNums.size, remNums.size)) {
            val c = curNums.getOrElse(i) { 0 }; val r = remNums.getOrElse(i) { 0 }
            if (r > c) return true; if (r < c) return false
        }
        return false
    }

    suspend fun checkForUpdate(context: Context): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(REPO_API).header("User-Agent", "VYRO-Music-6.0.5").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("GitHub error (${resp.code})")
                val json = JSONObject(resp.body?.string() ?: "{}")
                val tag = json.optString("tag_name", "v6.0.5-TITAN")
                val notes = json.optString("body", "VYRO Music Update")
                val assets = json.optJSONArray("assets")
                var apkUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val url = assets.getJSONObject(i).optString("browser_download_url", "")
                        if (url.endsWith(".apk", true)) { apkUrl = url; break }
                    }
                }
                UpdateInfo(tag, notes, apkUrl, isNewerVersion(currentVersionName(context), tag) && apkUrl.isNotBlank())
            }
        }
    }

    suspend fun downloadAndInstall(context: Context, apkUrl: String, onProgress: (Float) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(dir, "vyro_update.apk")
            val req = Request.Builder().url(apkUrl).header("User-Agent", "VYRO-Music-6.0.5").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Download failed (${resp.code})")
                val body = resp.body ?: throw IllegalStateException("Empty body")
                val total = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    apkFile.outputStream().use { output ->
                        val buf = ByteArray(8192); var readTotal = 0L
                        while (true) {
                            val n = input.read(buf); if (n <= 0) break
                            output.write(buf, 0, n); readTotal += n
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
