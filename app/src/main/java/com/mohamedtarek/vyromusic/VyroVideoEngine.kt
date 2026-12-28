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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATA
        )
        runCatching {
            context.contentResolver.query(
                uri,
                projection,
                "${MediaStore.Video.Media.DURATION} > 0",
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
                val dataCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(uri, id)
                    val w = c.getInt(wCol)
                    val h = c.getInt(hCol)
                    val resLabel = when {
                        maxOf(w, h) >= 3800 -> "4K"
                        maxOf(w, h) >= 1900 -> "1080p"
                        maxOf(w, h) >= 1200 -> "720p"
                        w > 0 && h > 0 -> "${minOf(w, h)}p"
                        else -> "HD"
                    }
                    val folder = File(c.getString(dataCol) ?: "").parentFile?.name ?: "Videos"
                    list.add(
                        VideoItem(
                            id = id,
                            title = c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "فيديو",
                            durationMs = c.getLong(durCol),
                            uriString = contentUri.toString(),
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
                    context.contentResolver.loadThumbnail(Uri.parse(video.uriString), Size(420, 240), null)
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

@Composable
fun VyroVideosScreen(
    context: Context,
    onOpenVideo: (VideoItem) -> Unit,
    onPlayBackgroundAudio: (VideoItem) -> Unit
) {
    val videos by VyroVideoLibrary.videos.collectAsState()
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var selectedFolder by remember { mutableStateOf("الكل") }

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
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("مشغل الفيديو الشامل", color = VyroColors.TextPrimary, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Text("${videos.size} فيديو • فك هجين HW/SW + 8D + خلفية", color = VyroColors.TextSecondary, fontSize = 12.sp)
                }
                IconButton(onClick = {
                    scope.launch { VyroVideoLibrary.scanDeviceVideos(context) }
                }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "تحديث الفيديوهات", tint = VyroColors.VioletSoft)
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("ابحث في الفيديوهات...", color = VyroColors.TextSecondary) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = VyroColors.TextSecondary) },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = VyroColors.Violet,
                    unfocusedBorderColor = VyroColors.Border,
                    focusedTextColor = VyroColors.TextPrimary,
                    unfocusedTextColor = VyroColors.TextPrimary,
                    focusedContainerColor = VyroColors.Glass,
                    unfocusedContainerColor = VyroColors.Glass
                )
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(folders) { folder ->
                    val selected = folder == selectedFolder
                    FilterChip(
                        selected = selected,
                        onClick = { selectedFolder = folder },
                        label = { Text(folder, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = VyroColors.Violet.copy(alpha = 0.28f),
                            selectedLabelColor = VyroColors.TextPrimary,
                            containerColor = VyroColors.Glass,
                            labelColor = VyroColors.TextSecondary
                        )
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                VyroGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "لم يتم العثور على فيديوهات في هذا المجلد. تأكد من منح صلاحية الوسائط.",
                        color = VyroColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { video ->
                VideoRowCard(
                    video = video,
                    onClick = { onOpenVideo(video) },
                    onBackgroundAudio = { onPlayBackgroundAudio(video) }
                )
            }
        }
    }
}

@Composable
private fun VideoRowCard(
    video: VideoItem,
    onClick: () -> Unit,
    onBackgroundAudio: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(video.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(video.id) {
        thumb = VyroVideoLibrary.loadThumbnail(context, video)
    }

    VyroGlassCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(114.dp)
                    .height(68.dp)
                    .clip(RoundedCornerShape(13.dp))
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
                    Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = VyroColors.VioletSoft, modifier = Modifier.size(30.dp))
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xC8000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(formatDuration(video.durationMs), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(VyroColors.Violet.copy(alpha = 0.85f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(video.resolution, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    video.title,
                    color = VyroColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${video.folderName} • ${formatFileSize(video.sizeBytes)}",
                    color = VyroColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }

            IconButton(onClick = onBackgroundAudio) {
                Icon(Icons.Rounded.Headphones, contentDescription = "تشغيل في الخلفية", tint = VyroColors.Cyan)
            }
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
    val video8DProcessor = remember { Vyro8DAudioProcessor() }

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
    var savedSeekPos by remember { mutableStateOf(0L) }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    // Pause background music when opening video player
    LaunchedEffect(video.id) {
        VyroPlayerHost.pauseIfPlaying()
    }

    // Rebuild player cleanly if user toggles HW <-> SW decoder
    val exoPlayer = remember(video.uriString, preferSoftware) {
        val factory = VyroRenderersFactory(
            context = context,
            processor8D = video8DProcessor,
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
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && exoPlayer.duration > 0L) {
                    durationMs = exoPlayer.duration
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            savedSeekPos = exoPlayer.currentPosition
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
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

        // Left / Right vertical gesture overlays (Brightness & Volume)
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

        // Gesture HUD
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
                    Icon(Icons.Rounded.Lock, contentDescription = "فتح القفل", tint = VyroColors.VioletSoft)
                }
            } else {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color(0xD9000000), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                    // HW / SW Decoder Toggle
                    Surface(
                        color = if (preferSoftware) VyroColors.Amber.copy(alpha = 0.25f) else VyroColors.Violet.copy(alpha = 0.28f),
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
                            color = if (preferSoftware) VyroColors.Amber else VyroColors.VioletSoft,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    // 8D Toggle on Video
                    Surface(
                        color = if (is8DOn) VyroColors.Cyan.copy(alpha = 0.28f) else Color(0x44FFFFFF),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.clickable {
                            is8DOn = !is8DOn
                            video8DProcessor.enabled8D = is8DOn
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
                    // Background audio button
                    IconButton(onClick = {
                        val pos = exoPlayer.currentPosition
                        onHandOffToBackgroundAudio(video, pos)
                    }) {
                        Icon(Icons.Rounded.Headphones, contentDescription = "تشغيل في الخلفية", tint = VyroColors.Cyan)
                    }
                }

                // Center Play Controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color(0x88000000))
                    ) {
                        Icon(Icons.Rounded.FastRewind, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                    IconButton(
                        onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(VyroColors.Violet.copy(alpha = 0.9f))
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "تشغيل/إيقاف",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                    IconButton(
                        onClick = { exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(durationMs)) },
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color(0x88000000))
                    ) {
                        Icon(Icons.Rounded.FastForward, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }

                // Bottom Bar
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
                            thumbColor = VyroColors.VioletSoft,
                            activeTrackColor = VyroColors.Violet,
                            inactiveTrackColor = Color(0x55FFFFFF)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${formatDuration(positionMs)} / ${formatDuration(durationMs)}",
                            color = Color.White,
                            fontSize = 12.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                val next = when (speed) {
                                    1.0f -> 1.25f
                                    1.25f -> 1.5f
                                    1.5f -> 2.0f
                                    2.0f -> 0.5f
                                    0.5f -> 0.75f
                                    else -> 1.0f
                                }
                                speed = next
                                exoPlayer.playbackParameters = PlaybackParameters(next)
                            }) {
                                Text("${speed}x", color = VyroColors.VioletSoft, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            IconButton(onClick = {
                                resizeMode = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                            }) {
                                Icon(Icons.Rounded.AspectRatio, contentDescription = "الأبعاد", tint = Color.White)
                            }
                            IconButton(onClick = { isLocked = true }) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = "قفل", tint = Color.White)
                            }
                            IconButton(onClick = {
                                val cur = activity?.requestedOrientation
                                activity?.requestedOrientation = if (cur == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                }
                            }) {
                                Icon(Icons.Rounded.Fullscreen, contentDescription = "تدوير", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}
