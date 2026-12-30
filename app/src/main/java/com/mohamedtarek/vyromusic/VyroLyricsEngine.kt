package com.mohamedtarek.vyromusic

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import kotlin.math.abs

data class LyricLine(val timeMs: Long, val endTimeMs: Long, val text: String)
data class LyricsData(val synced: List<LyricLine>, val plain: String, val rawLrc: String, val source: String)

object VyroLyricsEngine {
    private val lrcRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
    private val offsetTagRegex = Regex("\\[offset\\s*:\\s*([+-]?\\d+)\\]", RegexOption.IGNORE_CASE)
    private val arabicRegex = Regex("[\\u0600-\\u06FF]")

    fun isArabicText(text: String): Boolean = arabicRegex.containsMatchIn(text)

    fun cleanTrackQuery(raw: String): String {
        return raw
            .replace(Regex("\\.(mp3|m4a|wav|flac|ogg|aac)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\([^)]*(official|video|audio|lyrics|hd|4k|hq|mv|clip|remix|bass|slowed|reverb|رسمي|حصريا|كليب|فيديو|كلمات)[^)]*\\)", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\[[^]]*\\]"), " ")
            .replace(Regex("\\b(320kbps|128kbps|mp3|feat\\.?|ft\\.?|prod\\.?)\\b", RegexOption.IGNORE_CASE), " ")
            .replace("_", " ").replace("|", " ").replace(Regex("\\s+"), " ").trim()
    }

    fun parseLrc(rawLrc: String, totalDurationMs: Long): List<LyricLine> {
        if (rawLrc.isBlank()) return emptyList()
        var fileOffsetMs = 0L
        offsetTagRegex.find(rawLrc)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            fileOffsetMs = it.coerceIn(-10_000L, 10_000L)
        }
        // Keep ALL timestamps (including empty-text instrumental break markers) so previous lines end accurately!
        val allEvents = mutableListOf<Pair<Long, String>>()
        rawLrc.lines().forEach { line ->
            val matches = lrcRegex.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val text = line.replace(lrcRegex, "").trim()
                matches.forEach { m ->
                    val mins = m.groupValues[1].toLongOrNull() ?: 0L
                    val secs = m.groupValues[2].toLongOrNull() ?: 0L
                    val fracStr = m.groupValues[3]
                    val ms = when (fracStr.length) {
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        3 -> fracStr.toLongOrNull() ?: 0L
                        else -> 0L
                    }
                    val ts = (mins * 60_000L + secs * 1000L + ms - fileOffsetMs).coerceAtLeast(0L)
                    allEvents.add(ts to text)
                }
            }
        }
        val sorted = allEvents.sortedBy { it.first }
        if (sorted.isEmpty()) return emptyList()
        val result = mutableListOf<LyricLine>()
        for (idx in sorted.indices) {
            val (timeMs, text) = sorted[idx]
            if (text.isEmpty()) continue
            val nextTime = if (idx < sorted.lastIndex) sorted[idx + 1].first else maxOf(totalDurationMs, timeMs + 4500L)
            result.add(LyricLine(timeMs = timeMs, endTimeMs = nextTime.coerceAtLeast(timeMs + 700L), text = text))
        }
        return result
    }

    fun hasVocalElongation(text: String): Boolean =
        Regex("([اويىآaeiuyo])\\1{2,}", RegexOption.IGNORE_CASE).containsMatchIn(text) || text.contains("ـ")

    fun readSidecarLyrics(filePath: String?): String? {
        if (filePath.isNullOrBlank()) return null
        return runCatching {
            val f = File(filePath); val parent = f.parentFile ?: return null; val base = f.nameWithoutExtension
            val target = listOf(File(parent, "$base.lrc"), File(parent, "$base.txt")).firstOrNull { it.exists() } ?: return null
            target.readText().trim()
        }.getOrNull()
    }

    fun loadCachedLyrics(prefs: SharedPreferences, track: AudioTrack): LyricsData? {
        val rawLrc = VyroSafePrefs.getString(prefs, "lyrics_lrc_${track.id}", "")
        val plain = VyroSafePrefs.getString(prefs, "lyrics_${track.id}", "")
        val src = VyroSafePrefs.getString(prefs, "lyrics_src_${track.id}", "Saved")
        if (rawLrc.isNotBlank()) {
            val parsed = parseLrc(rawLrc, track.durationMs)
            if (parsed.isNotEmpty()) return LyricsData(parsed, plain.ifBlank { parsed.joinToString("\n") { it.text } }, rawLrc, src)
        }
        if (plain.isNotBlank()) {
            val parsed = parseLrc(plain, track.durationMs)
            return LyricsData(parsed, plain, if (parsed.isNotEmpty()) plain else "", src)
        }
        val sidecar = readSidecarLyrics(track.filePath)
        if (!sidecar.isNullOrBlank()) {
            val parsed = parseLrc(sidecar, track.durationMs)
            return LyricsData(parsed, sidecar.replace(lrcRegex, "").trim(), if (parsed.isNotEmpty()) sidecar else "", "Local File")
        }
        return null
    }

    fun saveLyrics(prefs: SharedPreferences, trackId: Long, rawLrc: String, plain: String, source: String) {
        prefs.edit().putString("lyrics_lrc_$trackId", rawLrc).putString("lyrics_$trackId", plain).putString("lyrics_src_$trackId", source).apply()
    }

    fun getOffsetMs(prefs: SharedPreferences, trackId: Long): Long = VyroSafePrefs.getLong(prefs, "lyrics_offset_$trackId", 0L)
    fun saveOffsetMs(prefs: SharedPreferences, trackId: Long, offsetMs: Long) { prefs.edit().putLong("lyrics_offset_$trackId", offsetMs).apply() }

    suspend fun fetchOnlineLyrics(track: AudioTrack, prefs: SharedPreferences, forceRefresh: Boolean = false): LyricsData? = withContext(Dispatchers.IO) {
        if (!forceRefresh) loadCachedLyrics(prefs, track)?.let { return@withContext it }
        val cleanTitle = cleanTrackQuery(track.title)
        val rawArtist = track.artist.takeUnless { it.equals("<unknown>", true) || it.equals("unknown", true) || it.contains("Unknown", true) }.orEmpty()
        val cleanArtist = cleanTrackQuery(rawArtist)
        val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)

        if (cleanTitle.isNotBlank() && cleanArtist.isNotBlank()) {
            val exactUrl = "https://lrclib.net/api/get?track_name=${enc(cleanTitle)}&artist_name=${enc(cleanArtist)}" + if (durSec > 0L) "&duration=$durSec" else ""
            httpGetJson(exactUrl)?.let { body ->
                runCatching { JSONObject(body) }.getOrNull()?.let { obj ->
                    parseSingleLrcLibObj(obj, track)?.let { res -> saveLyrics(prefs, track.id, res.rawLrc, res.plain, res.source); return@withContext res }
                }
            }
        }

        val queries = buildList {
            if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) add("$cleanArtist $cleanTitle")
            if (cleanTitle.isNotBlank()) add(cleanTitle)
            if (cleanTitle.contains(" - ")) {
                val parts = cleanTitle.split(" - ").map { it.trim() }.filter { it.isNotBlank() }
                if (parts.size >= 2) { add("${parts[1]} ${parts[0]}"); add(parts[1]); add(parts[0]) }
            }
        }.distinct()

        for (q in queries) {
            val body = httpGetJson("https://lrclib.net/api/search?q=${enc(q)}") ?: continue
            val best = runCatching {
                val arr = JSONArray(body)
                var bestSynced: JSONObject? = null; var bestDiff = Long.MAX_VALUE; var bestPlain: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val synced = o.optString("syncedLyrics", "").trim()
                    val plain = o.optString("plainLyrics", "").trim()
                    val d = o.optDouble("duration", 0.0).toLong()
                    val diff = if (d > 0L && durSec > 0L) abs(d - durSec) else 999L
                    if (synced.isNotBlank() && synced != "null") {
                        if (diff < bestDiff) { bestDiff = diff; bestSynced = o }
                    } else if (plain.isNotBlank() && plain != "null" && bestPlain == null) {
                        bestPlain = o
                    }
                }
                bestSynced ?: bestPlain
            }.getOrNull()
            if (best != null) {
                parseSingleLrcLibObj(best, track)?.let { res -> saveLyrics(prefs, track.id, res.rawLrc, res.plain, res.source); return@withContext res }
            }
        }
        null
    }

    private fun parseSingleLrcLibObj(obj: JSONObject, track: AudioTrack): LyricsData? {
        val syncedRaw = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val plainRaw = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        if (syncedRaw.isBlank() && plainRaw.isBlank()) return null
        val parsed = parseLrc(syncedRaw, track.durationMs)
        return LyricsData(parsed, plainRaw.ifBlank { parsed.joinToString("\n") { it.text } }, syncedRaw, if (parsed.isNotEmpty()) "LRCLIB Synced" else "LRCLIB")
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun httpGetJson(urlStr: String): String? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 9000; readTimeout = 10000
            setRequestProperty("User-Agent", "VYRO-MUSIC/6.0.7 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        if (conn.responseCode !in 200..299) { conn.disconnect(); return null }
        val res = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect(); res
    }.getOrNull()
}

@Composable
fun DynamicSyncedLyricsOverlay(
    track: AudioTrack,
    accent: Color,
    isAr: Boolean,
    onSeekTo: (Long) -> Unit,
    onShowInfo: (String, String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { VyroPrefs.prefs(context) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()

    var lyrics by remember(track.id) { mutableStateOf<LyricsData?>(null) }
    var isLoading by remember(track.id) { mutableStateOf(true) }
    var offsetMs by remember(track.id) { mutableStateOf(VyroLyricsEngine.getOffsetMs(prefs, track.id)) }
    var isEditing by remember(track.id) { mutableStateOf(false) }
    var editDraft by remember(track.id) { mutableStateOf("") }
    var livePosMs by remember(track.id) { mutableStateOf(VyroPlayerHost.getLivePositionMs()) }

    BackHandler(enabled = true) { if (isEditing) isEditing = false else onClose() }

    // 50ms (20 FPS) real-time precision ticker ONLY while Lyrics screen is open -> ZERO lag vs audio!
    LaunchedEffect(track.id, isPlaying) {
        livePosMs = VyroPlayerHost.getLivePositionMs()
        while (isPlaying) {
            delay(50L)
            livePosMs = VyroPlayerHost.getLivePositionMs()
        }
    }

    fun loadLyrics(force: Boolean) {
        scope.launch {
            isLoading = true
            val res = VyroLyricsEngine.fetchOnlineLyrics(track, prefs, forceRefresh = force)
            lyrics = res
            editDraft = res?.rawLrc?.ifBlank { res.plain } ?: ""
            isLoading = false
        }
    }

    LaunchedEffect(track.id) { loadLyrics(force = false) }

    // Built-in +180ms natural visual lead compensates audio pipeline latency so vocals & text hit together!
    val effectivePos = (livePosMs + 180L + offsetMs).coerceAtLeast(0L)
    val syncedLines = lyrics?.synced.orEmpty()
    val currentIdx = remember(effectivePos, syncedLines) {
        if (syncedLines.isEmpty()) -1
        else {
            var active = -1
            for (i in syncedLines.indices) {
                if (effectivePos >= syncedLines[i].timeMs) active = i else break
            }
            active
        }
    }

    LaunchedEffect(currentIdx) {
        if (currentIdx >= 0 && syncedLines.isNotEmpty()) {
            runCatching { listState.animateScrollToItem((currentIdx - 2).coerceAtLeast(0)) }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(VyroColors.Background)
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.36f), Color(0xFF0C0D16), VyroColors.Background)))
            .pointerInput(Unit) {}
            .statusBarsPadding().navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(30.dp)) }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(lyrics?.source ?: "LRCLIB Sync", color = VyroColors.TextSecondary, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VyroInfoButton(onClick = {
                        onShowInfo(
                            if (isAr) "الكلمات المتزامنة بدقة عالية" else "Precision Synced Lyrics",
                            if (isAr) "تتزامن الكلمات لحظياً كل 50 مللي ثانية مع الصوت. لو نسخة الأغنية على هاتفك فيها مقدمة صامتة مختلفة، استخدم أزرار (+0.1ث / -0.1ث) أو (+0.5ث / -0.5ث) لضبطها بالملي وسيتم حفظ الضبط تلقائياً لهذه الأغنية."
                            else "Synced live at 50ms precision. Use -0.5s / -0.1s / +0.1s / +0.5s to fine-tune any version difference; saved automatically per song."
                        )
                    })
                    IconButton(onClick = { loadLyrics(force = true) }) { Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = VyroColors.PrimarySoft) }
                    IconButton(onClick = { isEditing = !isEditing }) { Icon(if (isEditing) Icons.Rounded.Close else Icons.Rounded.Edit, contentDescription = "Edit", tint = Color.White) }
                }
            }

            if (syncedLines.isNotEmpty() && !isEditing) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SyncChip("-0.5s", VyroColors.TextSecondary) { offsetMs -= 500L; VyroLyricsEngine.saveOffsetMs(prefs, track.id, offsetMs) }
                        Spacer(Modifier.width(5.dp))
                        SyncChip("-0.1s", accent) { offsetMs -= 100L; VyroLyricsEngine.saveOffsetMs(prefs, track.id, offsetMs) }
                        Spacer(Modifier.width(6.dp))
                        SyncChip(String.format(java.util.Locale.US, "%+.1fs", offsetMs / 1000.0), Color.White) {
                            offsetMs = 0L; VyroLyricsEngine.saveOffsetMs(prefs, track.id, 0L)
                        }
                        Spacer(Modifier.width(6.dp))
                        SyncChip("+0.1s", accent) { offsetMs += 100L; VyroLyricsEngine.saveOffsetMs(prefs, track.id, offsetMs) }
                        Spacer(Modifier.width(5.dp))
                        SyncChip("+0.5s", VyroColors.TextSecondary) { offsetMs += 500L; VyroLyricsEngine.saveOffsetMs(prefs, track.id, offsetMs) }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    isLoading -> Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = accent)
                        Text(if (isAr) "جاري تحميل الكلمات المتزامنة..." else "Loading synced lyrics...", color = VyroColors.TextSecondary, fontSize = 13.sp)
                    }
                    isEditing -> Column(modifier = Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = editDraft, onValueChange = { editDraft = it }, modifier = Modifier.weight(1f).fillMaxWidth(),
                            placeholder = { Text(if (isAr) "الصق الكلمات أو LRC هنا..." else "Paste lyrics or LRC here...") }
                        )
                        Button(
                            onClick = {
                                val trimmed = editDraft.trim()
                                val parsed = VyroLyricsEngine.parseLrc(trimmed, track.durationMs)
                                val rawLrc = if (parsed.isNotEmpty()) trimmed else ""
                                val plain = trimmed.replace(Regex("\\[\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?\\]"), "").trim()
                                VyroLyricsEngine.saveLyrics(prefs, track.id, rawLrc, plain, "Manual")
                                lyrics = LyricsData(parsed, plain, rawLrc, "Manual")
                                isEditing = false
                                Toast.makeText(context, if (isAr) "تم حفظ الكلمات" else "Lyrics saved", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                        ) { Text(if (isAr) "حفظ الكلمات" else "Save Lyrics", color = Color.White, fontWeight = FontWeight.Bold) }
                    }
                    syncedLines.isNotEmpty() -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 56.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(syncedLines) { idx, line ->
                            val isCurrent = idx == currentIdx
                            val dur = (line.endTimeMs - line.timeMs).coerceAtLeast(600L)
                            val progress = if (isCurrent) ((effectivePos - line.timeMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f) else if (idx < currentIdx) 1f else 0f
                            KaraokeLineRow(line, isCurrent, idx < currentIdx, progress, accent) {
                                val target = (line.timeMs - 180L - offsetMs).coerceAtLeast(0L)
                                livePosMs = target
                                onSeekTo(target)
                            }
                        }
                    }
                    !lyrics?.plain.isNullOrBlank() -> LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(lyrics!!.plain.lines()) { _, l ->
                            Text(l, color = Color.White, fontSize = 18.sp, lineHeight = 28.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    else -> Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = VyroColors.TextSecondary, modifier = Modifier.size(48.dp))
                        Text(if (isAr) "لم يتم العثور على كلمات تلقائية." else "No lyrics found automatically.", color = VyroColors.TextSecondary, fontSize = 14.sp)
                        Button(onClick = { isEditing = true }, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)) {
                            Text(if (isAr) "إضافة الكلمات يدوياً" else "Add Lyrics Manually", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Sleek Mini Transport Controls right inside Lyrics screen (LTR)
            if (!isEditing) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xCC13151C))
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { VyroPlayerHost.smartPrev(context) }) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.smartTogglePlay(context) }) {
                            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.smartNext(context) }) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KaraokeLineRow(line: LyricLine, isCurrent: Boolean, isPast: Boolean, progress: Float, accent: Color, onClick: () -> Unit) {
    val isRtlLine = VyroLyricsEngine.isArabicText(line.text)
    val elongated = isCurrent && VyroLyricsEngine.hasVocalElongation(line.text)
    val inf = rememberInfiniteTransition(label = "stretch")
    val stretch by inf.animateFloat(1.0f, if (elongated) 1.045f else 1.0f, infiniteRepeatable(tween(900, easing = LinearEasing), AnimRepeatMode.Reverse), label = "stretchVal")
    val splitIdx = (line.text.length * progress).toInt().coerceIn(0, line.text.length)
    val annotated = buildAnnotatedString {
        if (isCurrent) {
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.ExtraBold)) { append(line.text.substring(0, splitIdx)) }
            withStyle(SpanStyle(color = Color.White.copy(alpha = 0.45f), fontWeight = FontWeight.Bold)) { append(line.text.substring(splitIdx)) }
        } else {
            withStyle(SpanStyle(color = Color.White.copy(alpha = if (isPast) 0.38f else 0.55f), fontWeight = FontWeight.Medium)) { append(line.text) }
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides if (isRtlLine) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(if (isCurrent) accent.copy(alpha = 0.16f) else Color.Transparent)
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = if (isCurrent) 12.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(annotated, fontSize = if (isCurrent) 22.sp else 16.sp, lineHeight = if (isCurrent) 32.sp else 24.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = stretch })
            if (isCurrent) {
                Spacer(Modifier.height(6.dp))
                Box(modifier = Modifier.fillMaxWidth(0.5f).height(3.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.16f))) {
                    Box(modifier = Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent))
                }
            }
        }
    }
}

@Composable
private fun SyncChip(label: String, color: Color, onClick: () -> Unit) {
    Box(modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.16f)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

// ---- Ringtone & Audio Cutter ----
data class CutResult(val displayPath: String, val contentUri: Uri?)

object VyroAudioCutter {
    suspend fun cutAudioSegment(context: Context, track: AudioTrack, startMs: Long, endMs: Long, asRingtone: Boolean): CutResult? = withContext(Dispatchers.IO) {
        val safeStartUs = startMs.coerceAtLeast(0L) * 1000L
        val safeEndUs = endMs.coerceAtLeast(startMs + 1000L) * 1000L
        val cleanName = track.title.replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF\\s_-]"), "").trim().ifBlank { "VYRO_Cut" }
        val fileNameBase = "${cleanName}_${if (asRingtone) "ringtone" else "cut"}_${System.currentTimeMillis() % 10000}"
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, Uri.parse(track.uriString), null)
            var audioTrackIdx = -1; var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) { audioTrackIdx = i; audioFormat = fmt; break }
            }
            if (audioTrackIdx < 0 || audioFormat == null) return@withContext null
            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val isMp3 = mime.contains("mpeg", true)
            val ext = if (isMp3) "mp3" else "m4a"
            val outMime = if (isMp3) "audio/mpeg" else "audio/mp4"
            val finalFileName = "$fileNameBase.$ext"
            val tempFile = File(context.cacheDir, finalFileName)

            extractor.selectTrack(audioTrackIdx)
            extractor.seekTo(safeStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val buf = ByteBuffer.allocate(256 * 1024)

            if (isMp3) {
                FileOutputStream(tempFile).use { fos ->
                    val arr = ByteArray(256 * 1024)
                    while (true) {
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) break
                        val ts = extractor.sampleTime
                        if (ts > safeEndUs) break
                        if (ts >= safeStartUs) { buf.position(0); buf.get(arr, 0, size); fos.write(arr, 0, size) }
                        extractor.advance()
                    }
                }
            } else {
                val muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val muxTrack = muxer.addTrack(audioFormat); muxer.start()
                    val info = MediaCodec.BufferInfo(); var firstTs = -1L
                    while (true) {
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) break
                        val ts = extractor.sampleTime
                        if (ts > safeEndUs) break
                        if (ts >= safeStartUs) {
                            if (firstTs < 0L) firstTs = ts
                            info.offset = 0; info.size = size; info.presentationTimeUs = (ts - firstTs).coerceAtLeast(0L); info.flags = extractor.sampleFlags
                            muxer.writeSampleData(muxTrack, buf, info)
                        }
                        extractor.advance()
                    }
                    muxer.stop()
                } finally { runCatching { muxer.release() } }
            }

            if (!tempFile.exists() || tempFile.length() < 1024L) return@withContext null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relDir = if (asRingtone) "${Environment.DIRECTORY_RINGTONES}/VYRO_Ringtones" else "${Environment.DIRECTORY_MUSIC}/VYRO_Cuts"
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, finalFileName)
                    put(MediaStore.Audio.Media.TITLE, fileNameBase)
                    put(MediaStore.Audio.Media.MIME_TYPE, outMime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, relDir)
                    put(MediaStore.Audio.Media.IS_RINGTONE, if (asRingtone) 1 else 0)
                    put(MediaStore.Audio.Media.IS_MUSIC, if (asRingtone) 0 else 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out -> tempFile.inputStream().use { it.copyTo(out) } }
                    tempFile.delete()
                    if (asRingtone && Settings.System.canWrite(context)) {
                        runCatching { RingtoneManager.setActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE, uri) }
                    }
                    return@withContext CutResult("$relDir/$finalFileName", uri)
                }
            }
            val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "VYRO_Cuts").apply { mkdirs() }
            val dest = File(fallbackDir, finalFileName)
            tempFile.copyTo(dest, overwrite = true); tempFile.delete()
            CutResult(dest.name, Uri.fromFile(dest))
        } catch (_: Throwable) { null } finally { runCatching { extractor.release() } }
    }
}

@Composable
fun RingtoneCutterDialog(
    track: AudioTrack,
    isAr: Boolean,
    onPreviewStart: (Long) -> Unit,
    onSaved: () -> Unit,
    onShowInfo: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val totalMs = track.durationMs.coerceAtLeast(5000L)
    var range by remember(track.id) { mutableStateOf(0f..minOf(totalMs, 30_000L).toFloat()) }
    var isCutting by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isCutting) onDismiss() },
        containerColor = VyroColors.Surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.ContentCut, contentDescription = null, tint = VyroColors.Accent)
                    Text(if (isAr) "مقص النغمات والمقاطع" else "Ringtone Cutter", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                VyroInfoButton(onClick = {
                    onShowInfo(
                        if (isAr) "مقص وتعيين نغمات الرنين" else "Ringtone & Audio Cutter",
                        if (isAr) "حدد بداية ونهاية الحتة اللي عاجباك من الأغنية، اعمل «معاينة» عشان تسمعها، وبعدها احفظها كمقطع جديد في مكتبتك أو عيّنها فوراً كنغمة رنين لموبايلك!"
                        else "Trim any segment of your song, preview it, then save it to your music library or set it directly as your phone ringtone."
                    )
                })
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(track.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    RangeSlider(
                        value = range,
                        onValueChange = { next -> if (next.endInclusive - next.start >= 1500f) range = next },
                        valueRange = 0f..totalMs.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = VyroColors.PrimarySoft, activeTrackColor = VyroColors.Primary)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatDuration(range.start.toLong()), color = VyroColors.PrimarySoft, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(formatDuration((range.endInclusive - range.start).toLong()), color = VyroColors.TextSecondary, fontSize = 12.sp)
                    Text(formatDuration(range.endInclusive.toLong()), color = VyroColors.Secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = { onPreviewStart(range.start.toLong()) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VyroColors.PrimarySoft)
                    Spacer(Modifier.width(6.dp))
                    Text(if (isAr) "معاينة من البداية" else "Preview from Start", color = Color.White)
                }
                if (isCutting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = VyroColors.Primary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !isCutting,
                        onClick = {
                            isCutting = true
                            scope.launch {
                                val res = VyroAudioCutter.cutAudioSegment(context, track, range.start.toLong(), range.endInclusive.toLong(), false)
                                isCutting = false
                                if (res != null) { Toast.makeText(context, "Saved: ${res.displayPath}", Toast.LENGTH_LONG).show(); onSaved(); onDismiss() }
                                else Toast.makeText(context, if (isAr) "تعذر قص هذا الملف" else "Could not trim file", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                    ) { Text(if (isAr) "حفظ كمقطع" else "Save Clip", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }

                    Button(
                        enabled = !isCutting,
                        onClick = {
                            if (!Settings.System.canWrite(context)) {
                                Toast.makeText(context, if (isAr) "اسمح لـ VYRO بتعديل إعدادات النظام لتعيين النغمة" else "Allow Write Settings permission to set ringtone", Toast.LENGTH_LONG).show()
                                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))) }
                                return@Button
                            }
                            isCutting = true
                            scope.launch {
                                val res = VyroAudioCutter.cutAudioSegment(context, track, range.start.toLong(), range.endInclusive.toLong(), true)
                                isCutting = false
                                if (res != null) { Toast.makeText(context, if (isAr) "تم التعيين كنغمة رنين بنجاح ✓" else "Set as Ringtone ✓", Toast.LENGTH_LONG).show(); onSaved(); onDismiss() }
                                else Toast.makeText(context, if (isAr) "تعذر تعيين النغمة" else "Could not set ringtone", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                    ) { Text(if (isAr) "تعيين كنغمة" else "Set Ringtone", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
        },
        confirmButton = { TextButton(enabled = !isCutting, onClick = onDismiss) { Text(if (isAr) "إغلاق" else "Close", color = VyroColors.TextSecondary) } }
    )
}
