package com.mohamedtarek.vyromusic

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class VyroCloudState(
    val user: CloudUser? = null,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val cloudTracks: List<CloudTrackItem> = emptyList(),
    val recoverableAuthIntent: Intent? = null
)

object VyroCloudManager {
    private const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val FOLDER_NAME = "VYRO Cloud"
    private const val BACKUP_FILENAME = "vyro_backup_v6.json"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(VyroCloudState())
    val state: StateFlow<VyroCloudState> = _state.asStateFlow()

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
                user = CloudUser(
                    displayName = acc.displayName ?: "مستخدم VYRO",
                    email = acc.email ?: "",
                    photoUrl = acc.photoUrl?.toString()
                ),
                errorMessage = null
            )
        }
    }

    fun handleSignInResult(context: Context, data: Intent?, onSuccess: () -> Unit) {
        try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(data)
            val acc: GoogleSignInAccount = task.getResult(ApiException::class.java)
            _state.value = _state.value.copy(
                user = CloudUser(
                    displayName = acc.displayName ?: "مستخدم VYRO",
                    email = acc.email ?: "",
                    photoUrl = acc.photoUrl?.toString()
                ),
                statusMessage = "تم تسجيل الدخول بنجاح — جاري تحديث سحابة VYRO...",
                errorMessage = null,
                recoverableAuthIntent = null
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

    fun clearRecoverableIntent() {
        _state.value = _state.value.copy(recoverableAuthIntent = null)
    }

    fun signOut(context: Context) {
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
                statusMessage = "امنح صلاحية Google Drive لإكمال المزامنة."
            )
            null
        } catch (e: Exception) {
            _state.value = _state.value.copy(errorMessage = "خطأ في التوثيق: ${e.localizedMessage}")
            null
        }
    }

    private fun ensureVyroFolder(token: String): String {
        val query = URLEncoder.encode(
            "name='$FOLDER_NAME' and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        client.newCall(searchReq).execute().use { resp ->
            val body = resp.body?.string() ?: "{}"
            if (resp.isSuccessful) {
                val files = JSONObject(body).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    return files.getJSONObject(0).getString("id")
                }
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

    suspend fun refreshCloudFiles(context: Context) {
        _state.value = _state.value.copy(isBusy = true, errorMessage = null)
        val token = getAccessToken(context)
        if (token == null) {
            _state.value = _state.value.copy(isBusy = false)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                val q = URLEncoder.encode("'$folderId' in parents and trashed=false", "UTF-8")
                val url = "https://www.googleapis.com/drive/v3/files?q=$q&orderBy=modifiedTime%20desc&fields=files(id,name,size,mimeType,modifiedTime)"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) throw IllegalStateException("خطأ Google Drive (${resp.code})")
                    val arr = JSONObject(raw).optJSONArray("files") ?: JSONArray()
                    val items = mutableListOf<CloudTrackItem>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val name = obj.optString("name", "")
                        if (name != BACKUP_FILENAME) {
                            items.add(
                                CloudTrackItem(
                                    id = obj.getString("id"),
                                    name = name,
                                    sizeBytes = obj.optString("size", "0").toLongOrNull() ?: 0L,
                                    mimeType = obj.optString("mimeType", "audio/mpeg"),
                                    modifiedTime = obj.optString("modifiedTime", "").take(10)
                                )
                            )
                        }
                    }
                    _state.value = _state.value.copy(
                        isBusy = false,
                        cloudTracks = items,
                        statusMessage = "تم تحديث السحابة (${items.size} ملف)"
                    )
                }
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, errorMessage = e.localizedMessage)
            }
        }
    }

    suspend fun uploadAudioTrack(context: Context, track: AudioTrack) {
        _state.value = _state.value.copy(isBusy = true, statusMessage = "جاري رفع: ${track.title}...", errorMessage = null)
        val token = getAccessToken(context)
        if (token == null) {
            _state.value = _state.value.copy(isBusy = false)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                val uri = Uri.parse(track.uriString)
                val mimeType = context.contentResolver.getType(uri) ?: "audio/mpeg"
                val ext = when {
                    mimeType.contains("flac") -> "flac"
                    mimeType.contains("wav") -> "wav"
                    mimeType.contains("ogg") -> "ogg"
                    mimeType.contains("mp4") || mimeType.contains("m4a") -> "m4a"
                    else -> "mp3"
                }
                val safeName = track.title.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".$ext"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("تعذر قراءة الملف من الهاتف.")

                val boundary = "vyro_boundary_${System.currentTimeMillis()}"
                val metaJson = JSONObject().apply {
                    put("name", safeName)
                    put("parents", JSONArray().put(folderId))
                }.toString()

                val out = ByteArrayOutputStream()
                out.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metaJson\r\n".toByteArray())
                out.write("--$boundary\r\nContent-Type: $mimeType\r\n\r\n".toByteArray())
                out.write(bytes)
                out.write("\r\n--$boundary--".toByteArray())

                val req = Request.Builder()
                    .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name")
                    .header("Authorization", "Bearer $token")
                    .post(out.toByteArray().toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("فشل الرفع (${resp.code})")
                }
                _state.value = _state.value.copy(statusMessage = "تم رفع «${track.title}» إلى سحابة VYRO!")
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, errorMessage = "فشل الرفع: ${e.localizedMessage}")
                return@withContext
            }
            refreshCloudFiles(context)
        }
    }

    suspend fun streamCloudTrack(context: Context, item: CloudTrackItem) {
        val token = getAccessToken(context) ?: return
        withContext(Dispatchers.Main) {
            VyroPlayerHost.playCloudStream(context, item, token)
            _state.value = _state.value.copy(statusMessage = "جاري التشغيل من السحابة: ${item.name}")
        }
    }

    suspend fun downloadCloudTrack(context: Context, item: CloudTrackItem) {
        _state.value = _state.value.copy(isBusy = true, statusMessage = "جاري تنزيل ${item.name}...", errorMessage = null)
        val token = getAccessToken(context)
        if (token == null) {
            _state.value = _state.value.copy(isBusy = false)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/${item.id}?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "VYRO Cloud").apply { mkdirs() }
                val dest = File(dir, item.name)
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("فشل التنزيل (${resp.code})")
                    resp.body?.byteStream()?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                _state.value = _state.value.copy(isBusy = false, statusMessage = "تم الحفظ في الهاتف: ${dest.name}")
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, errorMessage = e.localizedMessage)
            }
        }
    }

    suspend fun deleteCloudTrack(context: Context, item: CloudTrackItem) {
        _state.value = _state.value.copy(isBusy = true, errorMessage = null)
        val token = getAccessToken(context)
        if (token == null) {
            _state.value = _state.value.copy(isBusy = false)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/${item.id}")
                    .header("Authorization", "Bearer $token")
                    .delete()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 204) throw IllegalStateException("فشل الحذف (${resp.code})")
                }
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, errorMessage = e.localizedMessage)
                return@withContext
            }
            refreshCloudFiles(context)
        }
    }

    suspend fun backupSettingsToCloud(context: Context) {
        _state.value = _state.value.copy(isBusy = true, statusMessage = "جاري حفظ نسخة احتياطية...", errorMessage = null)
        val token = getAccessToken(context)
        if (token == null) {
            _state.value = _state.value.copy(isBusy = false)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                val backupData = VyroPrefs.exportBackupJson(context).toByteArray()

                val q = URLEncoder.encode("name='$BACKUP_FILENAME' and '$folderId' in parents and trashed=false", "UTF-8")
                var existingId: String? = null
                val findReq = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                client.newCall(findReq).execute().use { resp ->
                    val arr = JSONObject(resp.body?.string() ?: "{}").optJSONArray("files")
                    if (arr != null && arr.length() > 0) existingId = arr.getJSONObject(0).getString("id")
                }

                if (existingId != null) {
                    val patchReq = Request.Builder()
                        .url("https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media")
                        .header("Authorization", "Bearer $token")
                        .patch(backupData.toRequestBody("application/json".toMediaType()))
                        .build()
                    client.newCall(patchReq).execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("فشل تحديث النسخة (${resp.code})")
                    }
                } else {
                    val boundary = "vyro_bak_${System.currentTimeMillis()}"
                    val meta = JSONObject().apply {
                        put("name", BACKUP_FILENAME)
                        put("parents", JSONArray().put(folderId))
                    }.toString()
                    val out = ByteArrayOutputStream()
                    out.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n".toByteArray())
                    out.write("--$boundary\r\nContent-Type: application/json\r\n\r\n".toByteArray())
                    out.write(backupData)
                    out.write("\r\n--$boundary--".toByteArray())
                    val postReq = Request.Builder()
                        .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
                        .header("Authorization", "Bearer $token")
                        .post(out.toByteArray().toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                        .build()
                    client.newCall(postReq).execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("فشل إنشاء النسخة (${resp.code})")
                    }
                }
                _state.value = _state.value.copy(isBusy = false, statusMessage = "تم حفظ النسخة الاحتياطية على Google Drive بنجاح!")
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, errorMessage = e.localizedMessage)
            }
        }
    }

    suspend fun restoreSettingsFromCloud(context: Context, onRestored: () -> Unit) {
        _state.value = _state.value.copy(isBusy = true, statusMessage = "جاري استعادة بياناتك...", errorMessage = null)
        val token = getAccessToken(context)
        if (token == null) {
            _state.value = _state.value.copy(isBusy = false)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureVyroFolder(token)
                val q = URLEncoder.encode("name='$BACKUP_FILENAME' and '$folderId' in parents and trashed=false", "UTF-8")
                val findReq = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                var fileId: String? = null
                client.newCall(findReq).execute().use { resp ->
                    val arr = JSONObject(resp.body?.string() ?: "{}").optJSONArray("files")
                    if (arr != null && arr.length() > 0) fileId = arr.getJSONObject(0).getString("id")
                }
                if (fileId == null) throw IllegalStateException("لا توجد نسخة احتياطية محفوظة بعد.")

                val dlReq = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                client.newCall(dlReq).execute().use { resp ->
                    val json = resp.body?.string() ?: throw IllegalStateException("ملف النسخة فارغ.")
                    VyroPrefs.importBackupJson(context, json)
                }
                withContext(Dispatchers.Main) { onRestored() }
                _state.value = _state.value.copy(isBusy = false, statusMessage = "تمت استعادة قوائمك وإعداداتك بنجاح!")
            }.onFailure { e ->
                _state.value = _state.value.copy(isBusy = false, errorMessage = e.localizedMessage)
            }
        }
    }
}

@Composable
fun VyroCloudScreen(
    context: Context,
    localTracks: List<AudioTrack>,
    onSignInClick: () -> Unit,
    onDataRestored: () -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val cloudState by VyroCloudManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    var showUploadPicker by remember { mutableStateOf(false) }

    LaunchedEffect(cloudState.user) {
        if (cloudState.user != null && cloudState.cloudTracks.isEmpty()) {
            VyroCloudManager.refreshCloudFiles(context)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 180.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text("السحابة", color = VyroColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Text("مجلد VYRO Cloud على Google Drive", color = VyroColors.TextSecondary, fontSize = 12.sp)
                    }
                    VyroInfoButton(onClick = {
                        onShowInfo(
                            "سحابة Google Drive",
                            "الميزة دي بتخليك ترفع أغانيك على مساحة جوجل درايف المجانية الخاصة بيك (15 جيجا) وتشغّلها من أي موبايل أو توفّر مساحة على تليفونك. التطبيق مش بيوصل لأي ملفات تانية عندك — بس المجلد اللي بينشئه بنفسه باسم VYRO Cloud."
                        )
                    })
                }
                if (cloudState.user != null) {
                    IconButton(onClick = { scope.launch { VyroCloudManager.refreshCloudFiles(context) } }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "تحديث", tint = VyroColors.PrimarySoft)
                    }
                }
            }
        }

        if (cloudState.user == null) {
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(VyroColors.Cyan.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Cloud, contentDescription = null, tint = VyroColors.Cyan, modifier = Modifier.size(34.dp))
                        }
                        Text(
                            "اربط حساب Google Drive",
                            color = VyroColors.TextPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "ارفع أغانيك وشغّلها أونلاين بدون ما تستهلك مساحة الهاتف، واحفظ قوائمك وإعداداتك بنسخة احتياطية آمنة.",
                            color = VyroColors.TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        )
                        Button(
                            onClick = onSignInClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary),
                            contentPadding = PaddingValues(horizontal = 16.dp)
                        ) {
                            Icon(Icons.Rounded.Login, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "تسجيل الدخول بحساب جوجل",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        } else {
            val user = cloudState.user!!
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (user.photoUrl != null) {
                                AsyncImage(
                                    model = user.photoUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(46.dp).clip(CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(46.dp).clip(CircleShape).background(VyroColors.Primary.copy(alpha = 0.25f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Person, contentDescription = null, tint = VyroColors.PrimarySoft)
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(user.displayName, color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(user.email, color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { VyroCloudManager.signOut(context) }) {
                                Icon(Icons.Rounded.Logout, contentDescription = "خروج", tint = VyroColors.Rose)
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { showUploadPicker = true },
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                            ) {
                                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("رفع أغنية", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            Button(
                                onClick = { scope.launch { VyroCloudManager.backupSettingsToCloud(context) } },
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.SurfaceElevated)
                            ) {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp), tint = VyroColors.Cyan)
                                Spacer(Modifier.width(6.dp))
                                Text("نسخ احتياطي", fontSize = 13.sp, color = VyroColors.TextPrimary, maxLines = 1)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { scope.launch { VyroCloudManager.restoreSettingsFromCloud(context, onDataRestored) } },
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.SurfaceElevated)
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp), tint = VyroColors.Emerald)
                                Spacer(Modifier.width(6.dp))
                                Text("استعادة القوائم والإعدادات", fontSize = 12.sp, color = VyroColors.TextPrimary, maxLines = 1)
                            }
                            VyroInfoButton(onClick = {
                                onShowInfo(
                                    "النسخ الاحتياطي والاستعادة",
                                    "«نسخ احتياطي» يحفظ قوائم التشغيل والمفضلة والكلمات والخلفيات على حسابك في جوجل درايف. لو غيّرت الموبايل أو مسحت التطبيق، اضغط «استعادة» وهيرجعلك كل حاجة زي ما كانت في ثانية."
                                )
                            })
                        }
                    }
                }
            }
        }

        if (cloudState.isBusy) {
            item {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
                    color = VyroColors.Primary,
                    trackColor = VyroColors.SurfaceElevated
                )
            }
        }

        cloudState.statusMessage?.let { msg ->
            item { Text(msg, color = VyroColors.Emerald, fontSize = 12.sp) }
        }
        cloudState.errorMessage?.let { err ->
            item { Text(err, color = VyroColors.Rose, fontSize = 12.sp) }
        }

        if (cloudState.user != null) {
            item {
                Text(
                    "ملفاتك في السحابة (${cloudState.cloudTracks.size})",
                    color = VyroColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (cloudState.cloudTracks.isEmpty() && !cloudState.isBusy) {
                item {
                    VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "المجلد السحابي فارغ حالياً. اضغط «رفع أغنية» لرفع أول أغنية وتشغيلها أونلاين من أي مكان.",
                            color = VyroColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            } else {
                items(cloudState.cloudTracks, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { scope.launch { VyroCloudManager.streamCloudTrack(context, item) } }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(VyroColors.Cyan.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VyroColors.Cyan)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                item.name.substringBeforeLast('.'),
                                color = VyroColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${formatFileSize(item.sizeBytes)} • ${item.modifiedTime}",
                                color = VyroColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = { scope.launch { VyroCloudManager.downloadCloudTrack(context, item) } }) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = "تنزيل", tint = VyroColors.Emerald)
                        }
                        IconButton(onClick = { scope.launch { VyroCloudManager.deleteCloudTrack(context, item) } }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف", tint = VyroColors.Rose)
                        }
                    }
                }
            }
        }
    }

    if (showUploadPicker) {
        AlertDialog(
            onDismissRequest = { showUploadPicker = false },
            containerColor = VyroColors.Surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("اختر أغنية لرفعها للسحابة", color = VyroColors.TextPrimary, fontSize = 17.sp) },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(localTracks.take(100), key = { it.id }) { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(VyroColors.SurfaceElevated)
                                .clickable {
                                    showUploadPicker = false
                                    scope.launch { VyroCloudManager.uploadAudioTrack(context, track) }
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TrackArtworkImage(track = track, modifier = Modifier.size(40.dp), cornerRadius = 10.dp, iconSize = 18.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(track.title, color = VyroColors.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${track.artist} • ${formatFileSize(track.sizeBytes)}", color = VyroColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showUploadPicker = false }) {
                    Text("إغلاق", color = VyroColors.PrimarySoft)
                }
            }
        )
    }
}
