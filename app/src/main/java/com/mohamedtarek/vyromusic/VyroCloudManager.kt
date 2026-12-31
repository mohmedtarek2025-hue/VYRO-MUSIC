package com.mohamedtarek.vyromusic

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class VyroCloudState(
    val user: CloudUser? = null,
    val isBusy: Boolean = false,
    val progressRatio: Float = 0f,
    val progressDetail: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val cloudTracks: List<CloudTrackItem> = emptyList(),
    val storageQuota: DriveStorageQuota? = null,
    val recoverableAuthIntent: Intent? = null,
    val founderJustSignedIn: Boolean = false
)

object VyroCloudManager {
    private const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val FOLDER_NAME = "VYRO Cloud"
    private const val BACKUP_FILENAME = "vyro_backup_v6.json"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(VyroCloudState())
    val state: StateFlow<VyroCloudState> = _state.asStateFlow()
    private val cloudScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelRequested = AtomicBoolean(false)

    fun startFullBackup(context: Context, localTracks: List<AudioTrack>) {
        val appCtx = context.applicationContext
        cloudScope.launch { fullBackupToCloud(appCtx, localTracks) }
    }

    fun startFullRestore(context: Context, localTracks: List<AudioTrack>, onRestored: () -> Unit) {
        val appCtx = context.applicationContext
        cloudScope.launch { fullRestoreFromCloud(appCtx, localTracks, onRestored) }
    }

    fun cancelCurrentTask() {
        cancelRequested.set(true)
        _state.value = _state.value.copy(progressDetail = "جاري الإيقاف...")
    }

    fun consumeFounderWelcome() {
        if (_state.value.founderJustSignedIn) {
            _state.value = _state.value.copy(founderJustSignedIn = false)
        }
    }

    fun getSignInClient(context: Context): GoogleSignInClient {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
            .requestScopes(Scope(DRIVE_SCOPE))
            .build()
        return GoogleSignIn.getClient(context, gso)
    }

    fun checkExistingSignIn(context: Context) {
        val acc = GoogleSignIn.getLastSignedInAccount(context)
        if (acc != null) {
            _state.value = _state.value.copy(
                user = CloudUser(acc.displayName ?: "VYRO User", acc.email ?: "", acc.photoUrl?.toString()),
                errorMessage = null
            )
        }
    }

    fun handleSignInResult(context: Context, data: Intent?, onSuccess: () -> Unit) {
        try {
            val acc: GoogleSignInAccount = GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
            val email = acc.email ?: ""
            val isFounder = VyroFounderConfig.isFounder(email)
            VyroDevLogger.info("DRIVE", "Signed in: $email (founder=$isFounder)")
            _state.value = _state.value.copy(
                user = CloudUser(acc.displayName ?: "VYRO User", email, acc.photoUrl?.toString()),
                statusMessage = if (isFounder) "مرحباً بمؤسس VYRO الرسمي 👑 — تم تفعيل وضع المطور الملكي!" else "تم تسجيل الدخول بنجاح — جاهز للنسخ الاحتياطي والاستعادة.",
                errorMessage = null,
                recoverableAuthIntent = null,
                founderJustSignedIn = isFounder
            )
            onSuccess()
        } catch (e: ApiException) {
            val hint = when (e.statusCode) {
                10 -> "خطأ توقيع SHA-1 (رمز 10): تأكد أن التطبيق موقع بمفتاح vyro.jks."
                12501 -> "تم إلغاء تسجيل الدخول."
                else -> "تعذّر تسجيل الدخول (رمز ${e.statusCode}). تأكد من إضافة إيميلك في Test users."
            }
            _state.value = _state.value.copy(errorMessage = hint, statusMessage = null)
        }
    }

    fun clearRecoverableIntent() { _state.value = _state.value.copy(recoverableAuthIntent = null) }

    fun signOut(context: Context) {
        cancelRequested.set(true)
        getSignInClient(context).signOut()
        _state.value = VyroCloudState(statusMessage = "تم تسجيل الخروج من سحابة VYRO.")
    }

    private suspend fun getAccessToken(context: Context): String? = withContext(Dispatchers.IO) {
        val acc = GoogleSignIn.getLastSignedInAccount(context)?.account
        if (acc == null) {
            _state.value = _state.value.copy(errorMessage = "سجّل الدخول بحساب Google أولاً.")
            return@withContext null
        }
        try {
            GoogleAuthUtil.getToken(context, acc, "oauth2:$DRIVE_SCOPE")
        } catch (e: UserRecoverableAuthException) {
            _state.value = _state.value.copy(
                recoverableAuthIntent = e.intent,
                statusMessage = "امنح صلاحية Google Drive لإكمال العملية."
            )
            null
        } catch (e: Exception) {
            _state.value = _state.value.copy(errorMessage = "خطأ في التوثيق: ${e.localizedMessage}")
            null
        }
    }

    private fun fetchRealStorageQuota(token: String): DriveStorageQuota? = runCatching {
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/about?fields=storageQuota")
            .header("Authorization", "Bearer $token")
            .get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val sq = JSONObject(resp.body?.string() ?: "{}").optJSONObject("storageQuota") ?: return null
            val used = sq.optString("usage", "0").toLongOrNull() ?: 0L
            val limit = sq.optString("limit", "16106127360").toLongOrNull() ?: 16106127360L
            DriveStorageQuota(used, limit)
        }
    }.getOrNull()

    private fun ensureVyroFolder(token: String): String {
        val query = URLEncoder.encode("name='$FOLDER_NAME' and mimeType='application/vnd.google-apps.folder' and trashed=false", "UTF-8")
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)")
            .header("Authorization", "Bearer $token")
            .get().build()
        client.newCall(searchReq).execute().use { resp ->
            val files = JSONObject(resp.body?.string() ?: "{}").optJSONArray("files")
            if (resp.isSuccessful && files != null && files.length() > 0) {
                return files.getJSONObject(0).getString("id")
            }
        }
        val createMeta = JSONObject().apply {
            put("name", FOLDER_NAME)
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString()
        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $token")
            .post(createMeta.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(createReq).execute().use { resp ->
            val body = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) throw IllegalStateException("فشل إنشاء مجلد السحابة (${resp.code})")
            return JSONObject(body).getString("id")
        }
    }

    private fun listAllDriveFiles(token: String, folderId: String): Pair<List<CloudTrackItem>, String?> {
        val tracks = mutableListOf<CloudTrackItem>()
        var backupFileId: String? = null
        var pageToken: String? = null
        val q = URLEncoder.encode("'$folderId' in parents and trashed=false", "UTF-8")

        do {
            val ptParam = if (!pageToken.isNullOrBlank()) "&pageToken=${URLEncoder.encode(pageToken, "UTF-8")}" else ""
            val url = "https://www.googleapis.com/drive/v3/files?q=$q&pageSize=1000&orderBy=modifiedTime%20desc&fields=nextPageToken,files(id,name,size,mimeType,modifiedTime)$ptParam"
            val req = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                if (!resp.isSuccessful) throw IllegalStateException("خطأ Google Drive (${resp.code})")
                val json = JSONObject(raw)
                pageToken = json.optString("nextPageToken", "").ifBlank { null }
                val arr = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.getString("id")
                    val name = obj.optString("name", "")
                    if (name == BACKUP_FILENAME) {
                        backupFileId = id
                    } else if (name.isNotBlank()) {
                        tracks.add(
                            CloudTrackItem(
                                id = id,
                                name = name,
                                sizeBytes = obj.optString("size", "0").toLongOrNull() ?: 0L,
                                mimeType = obj.optString("mimeType", "audio/mpeg"),
                                modifiedTime = obj.optString("modifiedTime", "").take(10)
                            )
                        )
                    }
                }
            }
        } while (pageToken != null)

        return tracks to backupFileId
    }

    private fun buildSafeTrackFilename(context: Context, track: AudioTrack): Pair<String, String> {
        val uri = Uri.parse(track.uriString)
        val mimeType = context.contentResolver.getType(uri) ?: "audio/mpeg"
        val ext = when {
            mimeType.contains("flac", true) -> "flac"
            mimeType.contains("wav", true) -> "wav"
            mimeType.contains("ogg", true) -> "ogg"
            mimeType.contains("mp4", true) || mimeType.contains("m4a", true) -> "m4a"
            mimeType.contains("aac", true) -> "aac"
            else -> "mp3"
        }
        val cleanBase = track.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "track_${track.id}" }
        val finalName = if (cleanBase.lowercase(Locale.ROOT).endsWith(".$ext")) cleanBase else "$cleanBase.$ext"
        return finalName to mimeType
    }

    private fun uploadSingleTrackBlocking(context: Context, token: String, folderId: String, track: AudioTrack) {
        val uri = Uri.parse(track.uriString)
        val (safeName, mimeType) = buildSafeTrackFilename(context, track)
        val boundary = "vyro_boundary_${System.currentTimeMillis()}"
        val metaJson = JSONObject().apply {
            put("name", safeName)
            put("parents", JSONArray().put(folderId))
        }.toString()
        val streamingBody = object : RequestBody() {
            override fun contentType() = "multipart/related; boundary=$boundary".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metaJson\r\n")
                sink.writeUtf8("--$boundary\r\nContent-Type: $mimeType\r\n\r\n")
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("تعذّر قراءة: ${track.title}")
                stream.use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        sink.write(buf, 0, read)
                    }
                }
                sink.writeUtf8("\r\n--$boundary--")
            }
        }
        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name")
            .header("Authorization", "Bearer $token")
            .post(streamingBody)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("فشل رفع ${track.title} (${resp.code})")
        }
    }

    private fun uploadBackupJsonBlocking(context: Context, token: String, folderId: String, existingId: String?) {
        val backupData = VyroPrefs.exportBackupJson(context).toByteArray()
        if (existingId != null) {
            val patchReq = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media")
                .header("Authorization", "Bearer $token")
                .patch(backupData.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(patchReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("فشل تحديث بيانات الإعدادات (${resp.code})")
            }
        } else {
            val boundary = "vyro_bak_${System.currentTimeMillis()}"
            val meta = JSONObject().apply { put("name", BACKUP_FILENAME); put("parents", JSONArray().put(folderId)) }.toString()
            val out = ByteArrayOutputStream().apply {
                write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n".toByteArray())
                write("--$boundary\r\nContent-Type: application/json\r\n\r\n".toByteArray())
                write(backupData)
                write("\r\n--$boundary--".toByteArray())
            }
            val postReq = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
                .header("Authorization", "Bearer $token")
                .post(out.toByteArray().toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                .build()
            client.newCall(postReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("فشل إنشاء ملف الإعدادات (${resp.code})")
            }
        }
    }

    private fun downloadTrackToPublicMusic(context: Context, token: String, item: CloudTrackItem) {
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/${item.id}?alt=media")
            .header("Authorization", "Bearer $token")
            .get().build()
        val mime = item.mimeType.ifBlank { "audio/mpeg" }

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("فشل تنزيل ${item.name} (${resp.code})")
            val input = resp.body?.byteStream() ?: throw IllegalStateException("ملف فارغ: ${item.name}")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, item.name)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/VYRO Cloud")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val destUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("تعذّر إنشاء الملف في مجلد الموسيقى")
                try {
                    resolver.openOutputStream(destUri)?.use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    resolver.update(destUri, values, null, null)
                } catch (e: Throwable) {
                    runCatching { resolver.delete(destUri, null, null) }
                    throw e
                }
            } else {
                @Suppress("DEPRECATION")
                val pubDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "VYRO Cloud").apply { mkdirs() }
                val dest = File(pubDir, item.name)
                dest.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        output.write(buf, 0, r)
                    }
                }
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
            }
        }
    }

    suspend fun refreshCloudFiles(context: Context) {
        _state.value = _state.value.copy(isBusy = true, errorMessage = null, progressRatio = 0f, progressDetail = null)
        val token = getAccessToken(context) ?: run { _state.value = _state.value.copy(isBusy = false); return }
        withContext(Dispatchers.IO) {
            runCatching {
                val quota = fetchRealStorageQuota(token)
                val folderId = ensureVyroFolder(token)
                val (items, _) = listAllDriveFiles(token, folderId)
                _state.value = _state.value.copy(
                    isBusy = false,
                    cloudTracks = items,
                    storageQuota = quota ?: _state.value.storageQuota,
                    progressDetail = null
                )
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, progressDetail = null, errorMessage = e.localizedMessage)
            }
        }
    }

    /**
     * REAL FULL BACKUP: Uploads playlists/favorites/settings JSON + EVERY local song not already on Google Drive!
     */
    suspend fun fullBackupToCloud(context: Context, localTracks: List<AudioTrack>) {
        if (_state.value.isBusy) return
        cancelRequested.set(false)
        _state.value = _state.value.copy(
            isBusy = true,
            progressRatio = 0.02f,
            progressDetail = "جاري فحص ملفات السحابة وتجهيز النسخ الاحتياطي...",
            statusMessage = null,
            errorMessage = null
        )
        val token = getAccessToken(context) ?: run {
            _state.value = _state.value.copy(isBusy = false, progressDetail = null)
            return
        }

        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                val (existingItems, existingBackupId) = listAllDriveFiles(token, folderId)
                val existingNames = existingItems.map { it.name.lowercase(Locale.ROOT) }.toHashSet()

                // 1. Upload real settings/playlists/favorites backup JSON
                _state.value = _state.value.copy(progressRatio = 0.05f, progressDetail = "جاري حفظ القوائم والمفضلة والإعدادات...")
                uploadBackupJsonBlocking(context, token, folderId, existingBackupId)

                // 2. Upload every local audio file that isn't already stored in Drive
                val eligible = localTracks.filter { !it.isCloud }
                val pending = eligible.filter { track ->
                    val (safeName, _) = buildSafeTrackFilename(context, track)
                    safeName.lowercase(Locale.ROOT) !in existingNames
                }

                var uploaded = 0
                var failed = 0
                val totalToUpload = pending.size

                for ((idx, track) in pending.withIndex()) {
                    if (cancelRequested.get()) break
                    val ratio = 0.08f + 0.90f * (idx.toFloat() / totalToUpload.coerceAtLeast(1).toFloat())
                    _state.value = _state.value.copy(
                        progressRatio = ratio.coerceIn(0.08f, 0.98f),
                        progressDetail = "جاري رفع (${idx + 1} / $totalToUpload): ${track.title}"
                    )
                    runCatching {
                        uploadSingleTrackBlocking(context, token, folderId, track)
                        uploaded++
                    }.onFailure {
                        failed++
                    }
                }

                val quota = fetchRealStorageQuota(token)
                val (updatedItems, _) = listAllDriveFiles(token, folderId)
                val skipped = eligible.size - totalToUpload

                val summary = when {
                    cancelRequested.get() -> "تم إيقاف النسخ الاحتياطي (رُفع $uploaded أغنية • المحفوظ بالسحابة: ${updatedItems.size})"
                    totalToUpload == 0 -> "كل أغانيك (${updatedItems.size}) وإعداداتك محفوظة بالفعل على Google Drive ✓"
                    failed > 0 -> "تم رفع $uploaded أغنية (تعذّر $failed) • إجمالي السحابة: ${updatedItems.size} أغنية ✓"
                    skipped > 0 -> "تم النسخ الاحتياطي بنجاح ✓ (رُفع $uploaded جديدة + $skipped محفوظة مسبقاً)"
                    else -> "تم النسخ الاحتياطي بنجاح ✓ (رُفع $uploaded أغنية + القوائم والإعدادات على Google Drive)"
                }

                VyroDevLogger.info("DRIVE", "Backup done: uploaded=$uploaded, failed=$failed, totalCloud=${updatedItems.size}")
                _state.value = _state.value.copy(
                    isBusy = false,
                    progressRatio = 1f,
                    progressDetail = null,
                    cloudTracks = updatedItems,
                    storageQuota = quota ?: _state.value.storageQuota,
                    statusMessage = summary,
                    errorMessage = null
                )
            }.onFailure { e ->
                _state.value = _state.value.copy(
                    isBusy = false,
                    progressDetail = null,
                    errorMessage = "فشل النسخ الاحتياطي: ${e.localizedMessage}"
                )
            }
        }
    }

    /**
     * REAL FULL RESTORE: Restores playlists/favorites/settings JSON + DOWNLOADS every missing song from Drive into Music/VYRO Cloud!
     */
    suspend fun fullRestoreFromCloud(context: Context, localTracks: List<AudioTrack>, onRestored: () -> Unit) {
        if (_state.value.isBusy) return
        cancelRequested.set(false)
        _state.value = _state.value.copy(
            isBusy = true,
            progressRatio = 0.02f,
            progressDetail = "جاري فحص نسختك الاحتياطية على Google Drive...",
            statusMessage = null,
            errorMessage = null
        )
        val token = getAccessToken(context) ?: run {
            _state.value = _state.value.copy(isBusy = false, progressDetail = null)
            return
        }

        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                val (cloudItems, backupFileId) = listAllDriveFiles(token, folderId)

                var restoredSettings = false
                if (backupFileId != null) {
                    _state.value = _state.value.copy(progressRatio = 0.08f, progressDetail = "جاري استعادة القوائم والمفضلة والإعدادات...")
                    val dlReq = Request.Builder()
                        .url("https://www.googleapis.com/drive/v3/files/$backupFileId?alt=media")
                        .header("Authorization", "Bearer $token")
                        .get().build()
                    client.newCall(dlReq).execute().use { resp ->
                        val json = resp.body?.string()
                        if (resp.isSuccessful && !json.isNullOrBlank()) {
                            VyroPrefs.importBackupJson(context, json)
                            restoredSettings = true
                        }
                    }
                }

                if (cloudItems.isEmpty() && !restoredSettings) {
                    throw IllegalStateException("لا توجد نسخة احتياطية أو أغاني محفوظة في Google Drive بعد.")
                }

                // Determine which songs are already present locally (match normalized title without extension)
                val localNormTitles = localTracks.map {
                    it.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().lowercase(Locale.ROOT)
                }.toHashSet()

                val toDownload = cloudItems.filter { item ->
                    val base = item.name.substringBeforeLast('.').trim().lowercase(Locale.ROOT)
                    base !in localNormTitles
                }

                var downloaded = 0
                var failed = 0
                val totalDl = toDownload.size

                for ((idx, item) in toDownload.withIndex()) {
                    if (cancelRequested.get()) break
                    val ratio = 0.12f + 0.85f * (idx.toFloat() / totalDl.coerceAtLeast(1).toFloat())
                    _state.value = _state.value.copy(
                        progressRatio = ratio.coerceIn(0.12f, 0.97f),
                        progressDetail = "جاري تحميل (${idx + 1} / $totalDl): ${item.name.substringBeforeLast('.')}"
                    )
                    runCatching {
                        downloadTrackToPublicMusic(context, token, item)
                        downloaded++
                    }.onFailure {
                        failed++
                    }
                }

                if (downloaded > 0) {
                    VyroPlayerHost.scanDeviceAudio(context, force = true)
                }
                withContext(Dispatchers.Main) { onRestored() }

                val quota = fetchRealStorageQuota(token)
                val alreadyHave = cloudItems.size - totalDl
                val summary = when {
                    cancelRequested.get() -> "تم إيقاف الاستعادة (تم تحميل $downloaded أغنية إلى مجلد Music/VYRO Cloud)"
                    downloaded > 0 && failed == 0 -> "تمت الاستعادة بنجاح ✓ (تم تحميل $downloaded أغنية في جهازك + استعادة القوائم والإعدادات)"
                    downloaded > 0 && failed > 0 -> "تم تحميل $downloaded أغنية (تعذّر $failed) واستعادة الإعدادات ✓"
                    alreadyHave > 0 -> "تمت استعادة الإعدادات ✓ — كل الأغاني ($alreadyHave) موجودة بالفعل على هاتفك"
                    else -> "تمت استعادة القوائم والإعدادات بنجاح ✓"
                }

                VyroDevLogger.info("DRIVE", "Restore done: downloaded=$downloaded, failed=$failed")
                _state.value = _state.value.copy(
                    isBusy = false,
                    progressRatio = 1f,
                    progressDetail = null,
                    cloudTracks = cloudItems,
                    storageQuota = quota ?: _state.value.storageQuota,
                    statusMessage = summary,
                    errorMessage = null
                )
            }.onFailure { e ->
                _state.value = _state.value.copy(
                    isBusy = false,
                    progressDetail = null,
                    errorMessage = "فشلت الاستعادة: ${e.localizedMessage}"
                )
            }
        }
    }

    /** Single-track upload kept for the 3-dot track options menu */
    suspend fun uploadAudioTrack(context: Context, track: AudioTrack) {
        if (_state.value.isBusy) return
        _state.value = _state.value.copy(
            isBusy = true,
            progressRatio = 0.25f,
            progressDetail = "جاري رفع: ${track.title}...",
            errorMessage = null
        )
        val token = getAccessToken(context) ?: run {
            _state.value = _state.value.copy(isBusy = false, progressDetail = null)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                uploadSingleTrackBlocking(context, token, folderId, track)
                val quota = fetchRealStorageQuota(token)
                val (items, _) = listAllDriveFiles(token, folderId)
                _state.value = _state.value.copy(
                    isBusy = false,
                    progressRatio = 1f,
                    progressDetail = null,
                    cloudTracks = items,
                    storageQuota = quota ?: _state.value.storageQuota,
                    statusMessage = "تم رفع «${track.title}» إلى Google Drive ✓"
                )
            }.onFailure { e ->
                _state.value = _state.value.copy(
                    isBusy = false,
                    progressDetail = null,
                    errorMessage = "فشل الرفع: ${e.localizedMessage}"
                )
            }
        }
    }
}

/**
 * Clean, Real Cloud Backup & Restore Screen:
 * Shows ONLY Account Card (+ Royal Founder VIP Badge), Real Drive Storage Ring, and TWO real buttons: Backup & Restore!
 */
@Composable
fun VyroCloudScreen(
    context: Context,
    isAr: Boolean,
    localTracks: List<AudioTrack>,
    isFounder: Boolean,
    isFounderGold: Boolean,
    onSignInClick: () -> Unit,
    onOpenFounderVault: () -> Unit,
    onDataRestored: () -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val cloudState by VyroCloudManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    val accent = if (isFounderGold) VyroColors.Gold else VyroColors.Primary
    val accentSoft = if (isFounderGold) VyroColors.GoldSoft else VyroColors.PrimarySoft

    LaunchedEffect(cloudState.user) {
        if (cloudState.user != null && cloudState.storageQuota == null && !cloudState.isBusy) {
            VyroCloudManager.refreshCloudFiles(context)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 180.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Account Section (Sign-In Pill OR Signed-In Account Card with Founder VIP Recognition!)
        item {
            if (cloudState.user == null) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier.size(74.dp).clip(CircleShape).background(
                            Brush.radialGradient(listOf(VyroColors.Primary.copy(alpha = 0.34f), VyroColors.Secondary.copy(alpha = 0.14f), Color.Transparent))
                        ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Cloud, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(46.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (isAr) "سحابة Google Drive" else "Google Drive Backup", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        VyroInfoButton(onClick = {
                            onShowInfo(
                                if (isAr) "النسخ الاحتياطي والاستعادة" else "Cloud Backup & Restore",
                                if (isAr) "زر «نسخ احتياطي» يرفع كل أغانيك وقوائمك وإعداداتك فعلياً إلى مجلد VYRO Cloud على حسابك في Google Drive، وزر «استعادة» يعيد تحميل أغانيك إلى مجلد الموسيقى في هاتفك مع استعادة كل قوائمك وإعداداتك."
                                else "Backup uploads all your local tracks, playlists, and settings to your private Google Drive folder (VYRO Cloud). Restore downloads your tracks straight back into Music/VYRO Cloud and restores all playlists and preferences."
                            )
                        })
                    }
                    Button(
                        onClick = onSignInClick,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(27.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White)
                    ) {
                        Box(
                            modifier = Modifier.size(24.dp).clip(CircleShape).background(Color(0xFF4285F4)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("G", color = Color.White, fontWeight = FontWeight.Black, fontSize = 14.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (isAr) "تسجيل الدخول بحساب Google" else "Sign in with Google",
                            color = Color(0xFF111318), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1
                        )
                    }
                }
            } else {
                val user = cloudState.user!!
                val cardShape = RoundedCornerShape(22.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(
                            if (isFounder) Brush.linearGradient(listOf(Color(0xFF211A0A), VyroColors.Surface, Color(0xFF191522)))
                            else Brush.linearGradient(listOf(VyroColors.Surface, VyroColors.Surface))
                        )
                        .border(
                            width = if (isFounder) 1.5.dp else 0.8.dp,
                            brush = if (isFounder) VyroColors.GradientRoyalGold else Brush.linearGradient(listOf(VyroColors.Hairline, VyroColors.Hairline)),
                            shape = cardShape
                        )
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .border(if (isFounder) 2.dp else 1.dp, if (isFounder) VyroColors.Gold else VyroColors.Primary, CircleShape)
                                    .padding(2.dp)
                            ) {
                                if (user.photoUrl != null) {
                                    AsyncImage(model = user.photoUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                } else {
                                    Box(modifier = Modifier.fillMaxSize().clip(CircleShape).background(accent.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Person, contentDescription = null, tint = accentSoft)
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(user.displayName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (isFounder) {
                                        Icon(Icons.Rounded.Verified, contentDescription = "Founder", tint = VyroColors.Gold, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Text(user.email, color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (isFounder) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(VyroColors.GradientRoyalGold)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = if (isAr) "المطور الرسمي • FOUNDER VIP" else "OFFICIAL DEVELOPER • FOUNDER VIP",
                                            color = Color(0xFF0A0803),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { VyroCloudManager.signOut(context) }) {
                                Icon(Icons.Rounded.Logout, contentDescription = if (isAr) "خروج" else "Sign out", tint = VyroColors.Rose)
                            }
                        }

                        if (isFounder) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x24FFD700))
                                    .border(1.dp, Color(0x66FFD700), RoundedCornerShape(14.dp))
                                    .clickable(onClick = onOpenFounderVault)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = VyroColors.Gold, modifier = Modifier.size(20.dp))
                                    Text(
                                        text = if (isAr) "فتح غرفة المطور الحصرية (Creator Vault)" else "Open Exclusive Creator Vault",
                                        color = VyroColors.GoldSoft,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Icon(
                                    imageVector = if (isAr) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = VyroColors.Gold,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Real Google Drive Storage Ring + Saved Tracks Count
        item {
            val quota = cloudState.storageQuota
            val ringProgress = quota?.ratio ?: 0f
            val pctText = if (quota != null) "${quota.percent}%" else if (cloudState.user != null) "..." else "Drive"
            val spaceText = if (quota != null) {
                "${formatFileSize(quota.usedBytes)} / ${formatFileSize(quota.limitBytes)}"
            } else {
                if (isAr) "15 GB مجاناً على Google Drive" else "15 GB Free on Google Drive"
            }
            val ringColors = if (isFounderGold) listOf(VyroColors.Gold, VyroColors.GoldDeep, VyroColors.Gold)
            else listOf(VyroColors.Primary, VyroColors.Secondary, VyroColors.Primary)

            VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(134.dp), contentAlignment = Alignment.Center) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                            drawArc(
                                color = VyroColors.Surface2,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
                            )
                            val sweep = if (quota != null) (ringProgress * 360f).coerceAtLeast(10f) else 90f
                            drawArc(
                                brush = Brush.sweepGradient(ringColors),
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(pctText, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                            Text(if (isAr) "المساحة" else "Storage", color = VyroColors.TextSecondary, fontSize = 11.sp)
                        }
                    }

                    Text(spaceText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (cloudState.user != null) {
                        Text(
                            text = if (isAr) "في السحابة: ${cloudState.cloudTracks.size} أغنية  •  على هاتفك: ${localTracks.count { !it.isCloud }} أغنية"
                            else "In Cloud: ${cloudState.cloudTracks.size} songs  •  On Phone: ${localTracks.count { !it.isCloud }} songs",
                            color = accentSoft,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        // 3. ONLY TWO REAL WORKING BUTTONS: BACKUP & RESTORE
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        if (cloudState.user == null) onSignInClick()
                        else VyroCloudManager.startFullBackup(context, localTracks)
                    },
                    enabled = !cloudState.isBusy,
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        disabledContainerColor = accent.copy(alpha = 0.45f)
                    )
                ) {
                    Icon(
                        Icons.Rounded.CloudUpload,
                        contentDescription = null,
                        tint = if (isFounderGold) Color(0xFF0A0803) else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (isAr) "نسخ احتياطي" else "Backup",
                        color = if (isFounderGold) Color(0xFF0A0803) else Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }

                Button(
                    onClick = {
                        if (cloudState.user == null) onSignInClick()
                        else VyroCloudManager.startFullRestore(context, localTracks, onDataRestored)
                    },
                    enabled = !cloudState.isBusy,
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VyroColors.Surface2,
                        disabledContainerColor = VyroColors.Surface2.copy(alpha = 0.45f)
                    )
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = VyroColors.Emerald, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (isAr) "استعادة" else "Restore",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }
            }
        }

        // 4. Live Real Progress Card (while uploading/downloading songs!)
        if (cloudState.isBusy) {
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = cloudState.progressDetail ?: (if (isAr) "جاري العمل..." else "Working..."),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(cloudState.progressRatio * 100f).toInt()}%",
                                color = accentSoft,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { cloudState.progressRatio.coerceIn(0.02f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(6.dp)),
                            color = accent,
                            trackColor = VyroColors.Surface2
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { VyroCloudManager.cancelCurrentTask() }) {
                                Text(if (isAr) "إيقاف العملية" else "Cancel", color = VyroColors.Rose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        cloudState.statusMessage?.let { msg ->
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
                    Text(
                        text = msg,
                        color = VyroColors.Emerald,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }
            }
        }

        cloudState.errorMessage?.let { err ->
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
                    Text(
                        text = err,
                        color = VyroColors.Rose,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }
            }
        }
    }
}
