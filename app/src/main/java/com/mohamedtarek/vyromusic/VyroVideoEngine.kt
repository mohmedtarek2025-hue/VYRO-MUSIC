package com.mohamedtarek.vyromusic

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object VyroVideoLibrary {
    private val _videos = MutableStateFlow<List<VideoItem>>(emptyList())
    val videos: StateFlow<List<VideoItem>> = _videos.asStateFlow()

    private val thumbCache = LruCache<Long, Bitmap>(60)

    suspend fun scanDeviceVideos(context: Context) = withContext(Dispatchers.IO) {
        val list = mutableListOf<VideoItem>()
        val uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.TITLE)
            add(MediaStore.Video.Media.DURATION)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT)
            add(MediaStore.Video.Media.MIME_TYPE)
            add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Video.Media.IS_TRASHED)
                add(MediaStore.Video.Media.IS_PENDING)
            }
        }.toTypedArray()

        runCatching {
            context.contentResolver.query(
                uri,
                projection,
                "${MediaStore.Video.Media.DURATION} > 0 AND ${MediaStore.Video.Media.SIZE} > 0",
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val wCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA)
                val trashedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.getColumnIndex(MediaStore.Video.Media.IS_TRASHED) else -1
                val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.getColumnIndex(MediaStore.Video.Media.IS_PENDING) else -1

                while (c.moveToNext()) {
                    if (trashedCol >= 0 && c.getInt(trashedCol) != 0) continue
                    if (pendingCol >= 0 && c.getInt(pendingCol) != 0) continue

                    val id = c.getLong(idCol)
                    val path = if (dataCol >= 0) c.getString(dataCol) else null
                    val contentUri = ContentUris.withAppendedId(uri, id)
                    val exists = if (!path.isNullOrBlank() && File(path).exists()) {
                        true
                    } else {
                        runCatching { context.contentResolver.openAssetFileDescriptor(contentUri, "r")?.use { true } ?: false }.getOrDefault(false)
                    }
                    if (!exists) continue

                    val w = c.getInt(wCol)
                    val h = c.getInt(hCol)
                    val resLabel = when {
                        maxOf(w, h) >= 3800 -> "4K"
                        maxOf(w, h) >= 1900 -> "1080p"
                        maxOf(w, h) >= 1200 -> "720p"
                        w > 0 && h > 0 -> "${minOf(w, h)}p"
                        else -> "HD"
                    }
                    val folder = if (!path.isNullOrBlank()) File(path).parentFile?.name ?: "Videos" else "Videos"
                    list.add(
                        VideoItem(
                            id = id,
                            title = c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "فيديو",
                            durationMs = c.getLong(durCol),
                            uriString = contentUri.toString(),
                            filePath = path,
                            sizeBytes = c.getLong(sizeCol),
                            resolution = resLabel,
                            mimeType = c.getString(mimeCol) ?: "video/mp4",
                            folderName = folder,
                            dateAdded = c.getLong(dateCol)
                        )
                    )
                }
            }
        }
        _videos.value = list
    }

    suspend fun loadThumbnail(context: Context, video: VideoItem): Bitmap? {
        thumbCache.get(video.id)?.let { return it }
        return withContext(Dispatchers.IO) {
            val bmp = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(Uri.parse(video.uriString), Size(540, 320), null)
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Video.Thumbnails.getThumbnail(
                        context.contentResolver,
                        video.id,
                        MediaStore.Video.Thumbnails.MINI_KIND,
                        null
                    )
                }
            }.getOrNull()
            if (bmp != null) thumbCache.put(video.id, bmp)
            bmp
        }
    }
}

/**
 * Clean Video Screen matching 3_video.png (Featured Continue-Watching card + borderless list).
 */
@Composable
fun VyroVideosScreen(
    context: Context,
    onOpenVideo: (VideoItem) -> Unit,
    onPlayBackgroundAudio: (VideoItem) -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val videos by VyroVideoLibrary.videos.collectAsState()
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var selectedFolder by remember { mutableStateOf("الكل") }

    val lastVidId = remember(videos) { VyroPrefs.getLastVideoId(context) }
    val lastVidPos = remember(videos) { VyroPrefs.getLastVideoPos(context) }
    val featuredVideo = remember(videos, lastVidId) {
        videos.firstOrNull { it.id == lastVidId } ?: videos.firstOrNull()
    }

    LaunchedEffect(Unit) {
        if (videos.isEmpty()) VyroVideoLibrary.scanDeviceVideos(context)
    }

    val folders = remember(videos) {
        listOf("الكل") + videos.map { it.folderName }.distinct().sorted()
    }
    val filtered = remember(videos, search, selectedFolder) {
        videos.filter { v ->
            (selectedFolder == "الكل" || v.folderName == selectedFolder) &&
                (search.isBlank() || v.title.contains(search, ignoreCase = true))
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
                    Text("الفيديو", color = VyroColors.TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    VyroInfoButton(onClick = {
                        onShowInfo(
                            "مشغل الفيديو الشامل",
                            "يشغّل كل صيغ الفيديو على هاتفك، ويدعم التبديل بين الفك العتادي (HW) والبرمجي (SW) لو فيديو رفض يشتغل. تقدر كمان تدوس على أيقونة السماعة لتشغيل صوت الفيديو في الخلفية والشاشة مقفولة، أو تفعّل صوت 8D جوه الفيديو."
                        )
                    })
                }
                IconButton(onClick = { scope.launch { VyroVideoLibrary.scanDeviceVideos(context) } }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "تحديث الفيديوهات", tint = VyroColors.TextSecondary)
                }
            }
        }

        // Featured Video Card (just like 3_video.png!)
        if (featuredVideo != null && search.isBlank() && selectedFolder == "الكل") {
            item(key = "featured_${featuredVideo.id}") {
                FeaturedVideoCard(
                    video = featuredVideo,
                    progressRatio = if (featuredVideo.id == lastVidId && featuredVideo.durationMs > 0L) {
                        (lastVidPos.toFloat() / featuredVideo.durationMs.toFloat()).coerceIn(0f, 1f)
                    } else 0f,
                    onClick = { onOpenVideo(featuredVideo) }
                )
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("ابحث في الفيديوهات...", color = VyroColors.TextSecondary, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = VyroColors.TextSecondary) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = VyroColors.TextPrimary,
                    unfocusedTextColor = VyroColors.TextPrimary,
                    focusedContainerColor = Color(0x28FFFFFF),
                    unfocusedContainerColor = Color(0x1EFFFFFF)
                )
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(folders) { folder ->
                    val selected = folder == selectedFolder
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (selected) VyroColors.Primary else Color(0x22FFFFFF))
                            .clickable { selectedFolder = folder }
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = folder,
                            color = if (selected) Color.White else VyroColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        item {
            Text(
                "على هذا الهاتف (${filtered.size})",
                color = VyroColors.TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        }

        if (filtered.isEmpty()) {
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "لا توجد فيديوهات في هذا المجلد حالياً.",
                        color = VyroColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { video ->
                VideoRowClean(
                    video = video,
                    onClick = { onOpenVideo(video) },
                    onBackgroundAudio = { onPlayBackgroundAudio(video) }
                )
            }
        }
    }
}

@Composable
private fun FeaturedVideoCard(
    video: VideoItem,
    progressRatio: Float,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(video.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(video.id) { thumb = VyroVideoLibrary.loadThumbnail(context, video) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(195.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(VyroColors.SurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(modifier = Modifier.fillMaxSize().background(Color(0x45000000)))
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0xAA090A0F)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
            Icon(
                Icons.Rounded.Fullscreen,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(22.dp)
            )
        }
        Text(video.title, color = VyroColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${formatDuration(video.durationMs)} • ${video.resolution}", color = VyroColors.TextSecondary, fontSize = 12.sp)
        if (progressRatio > 0.02f) {
            LinearProgressIndicator(
                progress = { progressRatio },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(4.dp)),
                color = VyroColors.Primary,
                trackColor = Color(0x33FFFFFF)
            )
        }
    }
}

@Composable
private fun VideoRowClean(
    video: VideoItem,
    onClick: () -> Unit,
    onBackgroundAudio: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(video.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(video.id) { thumb = VyroVideoLibrary.loadThumbnail(context, video) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .width(122.dp)
                .height(72.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(VyroColors.SurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = VyroColors.PrimarySoft, modifier = Modifier.size(28.dp))
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(formatDuration(video.durationMs), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                video.title,
                color = VyroColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${video.resolution} • ${formatFileSize(video.sizeBytes)} • ${video.folderName}",
                color = VyroColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(onClick = onBackgroundAudio) {
            Icon(Icons.Rounded.Headphones, contentDescription = "تشغيل صوت الفيديو في الخلفية", tint = VyroColors.Cyan)
        }
    }
}

@Composable
fun VyroVideoPlayerOverlay(
    video: VideoItem,
    onClose: () -> Unit,
    onHandOffToBackgroundAudio: (VideoItem, Long) -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val videoDsp = remember { VyroDspAudioProcessor(forceLocal8D = true) }

    var preferSoftware by remember { mutableStateOf(VyroPrefs.getPreferSoftwareVideo(context)) }
    var is8DOn by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(video.durationMs.coerceAtLeast(1L)) }
    var showControls by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1.0f) }
    var resizeMode by remember { mutableStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var gestureHud by remember { mutableStateOf<String?>(null) }
    var savedSeekPos by remember {
        mutableStateOf(if (VyroPrefs.getLastVideoId(context) == video.id) VyroPrefs.getLastVideoPos(context) else 0L)
    }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    BackHandler(enabled = true) {
        if (isLocked) {
            isLocked = false
        } else {
            onClose()
        }
    }

    LaunchedEffect(video.id) {
        VyroPlayerHost.pauseIfPlaying()
    }

    val exoPlayer = remember(video.uriString, preferSoftware) {
        val factory = VyroRenderersFactory(
            context = context,
            dspProcessor = videoDsp,
            preferSoftwareVideo = preferSoftware
        )
        ExoPlayer.Builder(context, factory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(MediaItem.fromUri(video.uriString))
                prepare()
                if (savedSeekPos > 0L) seekTo(savedSeekPos)
                playbackParameters = PlaybackParameters(speed)
                playWhenReady = true
            }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && exoPlayer.duration > 0L) durationMs = exoPlayer.duration
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            savedSeekPos = exoPlayer.currentPosition
            VyroPrefs.saveLastVideo(context, video.id, savedSeekPos)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(Unit) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (exoPlayer.duration > 0L) durationMs = exoPlayer.duration
            delay(400L)
        }
    }

    LaunchedEffect(gestureHud) {
        if (gestureHud != null) {
            delay(1100L)
            gestureHud = null
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { showControls = !showControls }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        player = exoPlayer
                        this.resizeMode = resizeMode
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) view.player = exoPlayer
                    view.resizeMode = resizeMode
                }
            )

            if (!isLocked) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures { _, dragAmount ->
                                    val win = activity?.window ?: return@detectVerticalDragGestures
                                    val lp = win.attributes
                                    val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                                    val next = (cur - dragAmount / 600f).coerceIn(0.05f, 1.0f)
                                    lp.screenBrightness = next
                                    win.attributes = lp
                                    gestureHud = "السطوع ${(next * 100).toInt()}%"
                                }
                            }
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures { _, dragAmount ->
                                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    val delta = if (dragAmount < -18f) 1 else if (dragAmount > 18f) -1 else 0
                                    if (delta != 0) {
                                        val nextVol = (curVol + delta).coerceIn(0, maxVol)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                        gestureHud = "الصوت ${(nextVol * 100 / maxVol)}%"
                                    }
                                }
                            }
                    )
                }
            }

            gestureHud?.let { hud ->
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xCC0D0E17))
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(hud, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }

            if (showControls) {
                if (isLocked) {
                    IconButton(
                        onClick = { isLocked = false },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(20.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA000000))
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = "فتح القفل", tint = VyroColors.PrimarySoft)
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xD9000000), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "رجوع", tint = Color.White)
                        }
                        Text(
                            video.title,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = if (preferSoftware) VyroColors.Amber.copy(alpha = 0.25f) else VyroColors.Primary.copy(alpha = 0.28f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.clickable {
                                savedSeekPos = exoPlayer.currentPosition
                                preferSoftware = !preferSoftware
                                VyroPrefs.setPreferSoftwareVideo(context, preferSoftware)
                                gestureHud = if (preferSoftware) "فك برمجي (SW)" else "فك عتادي (HW)"
                            }
                        ) {
                            Text(
                                text = if (preferSoftware) "SW" else "HW",
                                color = if (preferSoftware) VyroColors.Amber else VyroColors.PrimarySoft,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            color = if (is8DOn) VyroColors.Cyan.copy(alpha = 0.28f) else Color(0x38FFFFFF),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.clickable {
                                is8DOn = !is8DOn
                                videoDsp.local8DOverride = is8DOn
                                gestureHud = if (is8DOn) "تفعيل صوت 8D" else "إيقاف صوت 8D"
                            }
                        ) {
                            Text(
                                text = "8D",
                                color = if (is8DOn) VyroColors.Cyan else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        IconButton(onClick = { onHandOffToBackgroundAudio(video, exoPlayer.currentPosition) }) {
                            Icon(Icons.Rounded.Headphones, contentDescription = "خلفية", tint = VyroColors.Cyan)
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                            modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0x88000000))
                        ) {
                            Icon(Icons.Rounded.FastRewind, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                        IconButton(
                            onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                            modifier = Modifier.size(68.dp).clip(CircleShape).background(Color.White)
                        ) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "تشغيل",
                                tint = Color.Black,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        IconButton(
                            onClick = { exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(durationMs)) },
                            modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0x88000000))
                        ) {
                            Icon(Icons.Rounded.FastForward, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Slider(
                            value = positionMs.toFloat(),
                            onValueChange = {
                                positionMs = it.toLong()
                                exoPlayer.seekTo(it.toLong())
                            },
                            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color(0x55FFFFFF)
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${formatDuration(positionMs)} / ${formatDuration(durationMs)}", color = Color.White, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    val next = when (speed) {
                                        1.0f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2.0f; 2.0f -> 0.5f; 0.5f -> 0.75f; else -> 1.0f
                                    }
                                    speed = next
                                    exoPlayer.playbackParameters = PlaybackParameters(next)
                                }) {
                                    Text("${speed}x", color = VyroColors.PrimarySoft, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                IconButton(onClick = {
                                    resizeMode = when (resizeMode) {
                                        AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    }
                                }) { Icon(Icons.Rounded.AspectRatio, contentDescription = "الأبعاد", tint = Color.White) }
                                IconButton(onClick = { isLocked = true }) { Icon(Icons.Rounded.LockOpen, contentDescription = "قفل", tint = Color.White) }
                                IconButton(onClick = {
                                    val cur = activity?.requestedOrientation
                                    activity?.requestedOrientation = if (cur == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                    } else {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    }
                                }) { Icon(Icons.Rounded.Fullscreen, contentDescription = "تدوير", tint = Color.White) }
                            }
                        }
                    }
                }
            }
        }
    }
}
