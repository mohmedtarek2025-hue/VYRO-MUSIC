package com.mohamedtarek.vyromusic

import android.app.Activity
import android.app.PictureInPictureParams
import android.util.Rational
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.ImageBitmap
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
import androidx.media3.common.PlaybackException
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
    private val thumbImgCache = LruCache<Long, ImageBitmap>(90)
    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(2)
    fun getCachedThumb(videoId: Long): ImageBitmap? = thumbImgCache.get(videoId)

    suspend fun scanDeviceVideos(context: Context) = withContext(Dispatchers.IO) {
        val list = mutableListOf<VideoItem>()
        val uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = buildList {
            add(MediaStore.Video.Media._ID); add(MediaStore.Video.Media.TITLE)
            add(MediaStore.Video.Media.DURATION); add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.WIDTH); add(MediaStore.Video.Media.HEIGHT)
            add(MediaStore.Video.Media.MIME_TYPE); add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Video.Media.IS_TRASHED); add(MediaStore.Video.Media.IS_PENDING)
            }
        }.toTypedArray()

        runCatching {
            context.contentResolver.query(uri, projection, "${MediaStore.Video.Media.DURATION} > 0 AND ${MediaStore.Video.Media.SIZE} > 0", null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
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
                    val exists = if (!path.isNullOrBlank() && File(path).exists()) true
                    else runCatching { context.contentResolver.openAssetFileDescriptor(contentUri, "r")?.use { true } ?: false }.getOrDefault(false)
                    if (!exists) continue
                    val w = c.getInt(wCol); val h = c.getInt(hCol)
                    val resLabel = when {
                        maxOf(w, h) >= 3800 -> "4K"; maxOf(w, h) >= 1900 -> "1080p"
                        maxOf(w, h) >= 1200 -> "720p"; w > 0 && h > 0 -> "${minOf(w, h)}p"; else -> "HD"
                    }
                    val folder = if (!path.isNullOrBlank()) File(path).parentFile?.name ?: "Videos" else "Videos"
                    list.add(VideoItem(id, c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Video", c.getLong(durCol), contentUri.toString(), path, c.getLong(sizeCol), resLabel, c.getString(mimeCol) ?: "video/mp4", folder, c.getLong(dateCol)))
                }
            }
        }
        _videos.value = list
    }

    suspend fun loadThumbnailImage(context: Context, video: VideoItem): ImageBitmap? {
        thumbImgCache.get(video.id)?.let { return it }
        return withContext(thumbDispatcher) {
            thumbImgCache.get(video.id)?.let { return@withContext it }
            val bmp = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(Uri.parse(video.uriString), Size(320, 190), null)
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, video.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                }
            }.getOrNull()
            val img = bmp?.asImageBitmap()
            if (img != null) thumbImgCache.put(video.id, img)
            img
        }
    }
}

@Composable
fun VyroVideosScreen(
    context: Context,
    isAr: Boolean,
    searchQuery: String,
    onOpenVideo: (VideoItem) -> Unit,
    onPlayBackgroundAudio: (VideoItem) -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val videos by VyroVideoLibrary.videos.collectAsState()
    val scope = rememberCoroutineScope()
    var selectedFolder by remember { mutableStateOf("ALL") }

    val lastVidId = remember(videos) { VyroPrefs.getLastVideoId(context) }
    val lastVidPos = remember(videos) { VyroPrefs.getLastVideoPos(context) }
    val featuredVideo = remember(videos, lastVidId) { videos.firstOrNull { it.id == lastVidId } ?: videos.firstOrNull() }

    LaunchedEffect(Unit) { if (videos.isEmpty()) VyroVideoLibrary.scanDeviceVideos(context) }

    val folders = remember(videos) { listOf("ALL") + videos.map { it.folderName }.distinct().sorted() }
    val filtered = remember(videos, searchQuery, selectedFolder) {
        videos.filter { v -> (selectedFolder == "ALL" || v.folderName == selectedFolder) && (searchQuery.isBlank() || v.title.contains(searchQuery, ignoreCase = true)) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 195.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isAr) "مشغّل الفيديو الشامل" else "All-Format Videos", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    VyroInfoButton(onClick = {
                        onShowInfo(
                            if (isAr) "مشغل الفيديو الشامل" else "All-Format Video Engine",
                            if (isAr) "يشغّل كل صيغ الفيديو بفك عتادي (HW) وبرمجي (SW) لو صيغة غير مدعومة، مع تشغيل صوت الفيديو بالخلفية وتفعيل صوت 8D الحقيقي على الفيديوهات وإيماءات السحب للسطوع والصوت."
                            else "Plays all video formats with HW/SW fallback decoding, Background Audio Play, real 8D spatial audio on videos, and brightness/volume drag gestures."
                        )
                    })
                }
                IconButton(onClick = { scope.launch { VyroVideoLibrary.scanDeviceVideos(context) } }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = VyroColors.TextSecondary)
                }
            }
        }

        if (featuredVideo != null && searchQuery.isBlank() && selectedFolder == "ALL") {
            item(key = "feat_${featuredVideo.id}") {
                FeaturedVideoCard(
                    video = featuredVideo,
                    progressRatio = if (featuredVideo.id == lastVidId && featuredVideo.durationMs > 0L) (lastVidPos.toFloat() / featuredVideo.durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                    onClick = { onOpenVideo(featuredVideo) }
                )
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(folders) { folder ->
                    val sel = folder == selectedFolder
                    val label = if (folder == "ALL") (if (isAr) "الكل" else "All") else folder
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(20.dp))
                            .background(if (sel) VyroColors.Primary else VyroColors.Surface)
                            .clickable { selectedFolder = folder }.padding(horizontal = 16.dp, vertical = 8.dp)
                    ) { Text(label, color = if (sel) Color.White else VyroColors.TextSecondary, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium) }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Text(if (isAr) "لا توجد فيديوهات على الجهاز حالياً." else "No videos found on device.", color = VyroColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(18.dp))
                }
            }
        } else {
            items(filtered, key = { it.id }, contentType = { "video_row" }) { video ->
                VideoRowClean(video = video, onClick = { onOpenVideo(video) }, onBackgroundAudio = { onPlayBackgroundAudio(video) })
            }
        }
    }
}

@Composable
private fun FeaturedVideoCard(video: VideoItem, progressRatio: Float, onClick: () -> Unit) {
    val context = LocalContext.current
    var thumb by remember(video.id) { mutableStateOf(VyroVideoLibrary.getCachedThumb(video.id)) }
    LaunchedEffect(video.id) { if (thumb == null) thumb = VyroVideoLibrary.loadThumbnailImage(context, video) }

    VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp, onClick = onClick) {
        Box(modifier = Modifier.fillMaxWidth().height(185.dp).background(VyroColors.Surface2), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(bitmap = thumb!!, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(modifier = Modifier.fillMaxSize().background(Color(0x4A000000)))
            Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(Color(0xBB090A0F)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
            Box(modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                Text(video.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(VyroColors.Primary).padding(horizontal = 8.dp, vertical = 3.dp)) {
                Text(video.resolution, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (progressRatio > 0.02f) {
            LinearProgressIndicator(progress = { progressRatio }, modifier = Modifier.fillMaxWidth().height(3.dp), color = VyroColors.Primary, trackColor = VyroColors.Surface2)
        }
    }
}

@Composable
private fun VideoRowClean(video: VideoItem, onClick: () -> Unit, onBackgroundAudio: () -> Unit) {
    val context = LocalContext.current
    var thumb by remember(video.id) { mutableStateOf(VyroVideoLibrary.getCachedThumb(video.id)) }
    LaunchedEffect(video.id) { if (thumb == null) thumb = VyroVideoLibrary.loadThumbnailImage(context, video) }

    Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(modifier = Modifier.width(118.dp).height(70.dp).clip(RoundedCornerShape(14.dp)).background(VyroColors.Surface2), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(bitmap = thumb!!, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = VyroColors.PrimarySoft, modifier = Modifier.size(28.dp))
            Box(modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xCC000000)).padding(horizontal = 5.dp, vertical = 2.dp)) {
                Text(formatDuration(video.durationMs), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(video.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${video.resolution} • ${formatFileSize(video.sizeBytes)} • ${video.folderName}", color = VyroColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onBackgroundAudio) { Icon(Icons.Rounded.Headphones, contentDescription = "Background Audio", tint = VyroColors.Secondary) }
    }
}

/**
 * Exact Screen 3 of VYRO 6.0 Showcase Board:
 * Full-bleed video + Centered circular Play/Pause + Gradient Timeline +
 * 3 Bottom Dark Cards (HW/SW Quality • Speed/Aspect • Background Play Switch) + Full-Width 8D Audio Switch!
 */
@Composable
fun VyroVideoPlayerOverlay(
    video: VideoItem,
    isAr: Boolean,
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
    var showOverlay by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1.0f) }
    var resizeMode by remember { mutableStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var gestureHud by remember { mutableStateOf<String?>(null) }
    var savedSeekPos by remember {
        mutableStateOf(if (VyroPrefs.getLastVideoId(context) == video.id) VyroPrefs.getLastVideoPos(context) else 0L)
    }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    BackHandler(enabled = true) { if (isLocked) isLocked = false else onClose() }
    LaunchedEffect(video.id) { VyroPlayerHost.pauseIfPlaying() }

    val exoPlayer = remember(video.uriString, preferSoftware) {
        val factory = VyroRenderersFactory(context = context, dspProcessor = videoDsp, preferSoftwareVideo = preferSoftware)
        ExoPlayer.Builder(context, factory)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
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
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY && exoPlayer.duration > 0L) durationMs = exoPlayer.duration }
            override fun onPlayerError(error: PlaybackException) {
                if (!preferSoftware) {
                    savedSeekPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    preferSoftware = true
                    gestureHud = if (isAr) "تحويل تلقائي للفك البرمجي (SW)" else "Auto-switched to SW Decoder"
                } else {
                    gestureHud = if (isAr) "تعذّر تشغيل هذا الفيديو" else "Playback error"
                }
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

    DisposableEffect(Unit) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    LaunchedEffect(exoPlayer) { while (true) { positionMs = exoPlayer.currentPosition.coerceAtLeast(0L); if (exoPlayer.duration > 0L) durationMs = exoPlayer.duration; delay(350L) } }
    LaunchedEffect(gestureHud) { if (gestureHud != null) { delay(1100L); gestureHud = null } }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier = Modifier.fillMaxSize().background(VyroColors.Background)) {
            // Video Viewport Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .clickable { showOverlay = !showOverlay }
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> PlayerView(ctx).apply { useController = false; player = exoPlayer; this.resizeMode = resizeMode } },
                    update = { view -> if (view.player !== exoPlayer) view.player = exoPlayer; view.resizeMode = resizeMode }
                )

                // Left / Right Drag Gestures (Brightness & Volume)
                if (!isLocked) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                            detectVerticalDragGestures { _, drag ->
                                val win = activity?.window ?: return@detectVerticalDragGestures
                                val lp = win.attributes
                                val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                                val next = (cur - drag / 600f).coerceIn(0.05f, 1.0f)
                                lp.screenBrightness = next; win.attributes = lp
                                gestureHud = "${if (isAr) "السطوع" else "Brightness"} ${(next * 100).toInt()}%"
                            }
                        })
                        Box(modifier = Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                            detectVerticalDragGestures { _, drag ->
                                val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val curV = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val d = if (drag < -18f) 1 else if (drag > 18f) -1 else 0
                                if (d != 0) {
                                    val nv = (curV + d).coerceIn(0, maxV)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0)
                                    gestureHud = "${if (isAr) "الصوت" else "Volume"} ${(nv * 100 / maxV)}%"
                                }
                            }
                        })
                    }
                }

                gestureHud?.let { hud ->
                    Box(modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Color(0xD6090A0F)).padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(hud, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }

                if (showOverlay) {
                    // Top bar (exact match to Screen 3)
                    Row(
                        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                            .statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White) }
                        Text(video.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            resizeMode = when (resizeMode) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                            gestureHud = when (resizeMode) {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
                                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch"
                                else -> "Fit"
                            }
                        }) { Icon(Icons.Rounded.AspectRatio, contentDescription = "Aspect", tint = Color.White) }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                            IconButton(onClick = {
                                runCatching {
                                    showOverlay = false
                                    val params = PictureInPictureParams.Builder()
                                        .setAspectRatio(Rational(16, 9))
                                        .build()
                                    activity.enterPictureInPictureMode(params)
                                }
                            }) {
                                Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = if (isAr) "نافذة عائمة" else "Picture-in-Picture", tint = Color.White)
                            }
                        }
                        IconButton(onClick = { isLocked = !isLocked }) {
                            Icon(if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, contentDescription = if (isAr) "قفل الشاشة" else "Lock", tint = if (isLocked) VyroColors.Primary else Color.White)
                        }
                    }

                    // Centered Translucent Play/Pause Circle (exact match to Screen 3!)
                    if (!isLocked) {
                        Row(modifier = Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                                modifier = Modifier.size(48.dp).clip(CircleShape).background(Color(0x88090A0F))
                            ) { Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(26.dp)) }

                            IconButton(
                                onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                modifier = Modifier.size(68.dp).clip(CircleShape).background(Color(0xCC13151C))
                            ) {
                                Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(36.dp))
                            }

                            IconButton(
                                onClick = { exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(durationMs)) },
                                modifier = Modifier.size(48.dp).clip(CircleShape).background(Color(0x88090A0F))
                            ) { Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(26.dp)) }
                        }
                    }

                    // Bottom Gradient Progress Bar + Time + Fullscreen Rotate (exact match to Screen 3!)
                    Column(
                        modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6090A0F))))
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Slider(
                            value = positionMs.toFloat(),
                            onValueChange = { positionMs = it.toLong(); exoPlayer.seekTo(it.toLong()) },
                            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = VyroColors.Primary, inactiveTrackColor = Color(0x44FFFFFF))
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${formatDuration(positionMs)} / ${formatDuration(durationMs)}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            IconButton(onClick = {
                                activity?.requestedOrientation = if (activity?.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }) { Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen", tint = Color.White) }
                        }
                    }
                }
            }

            // Bottom Showcase Control Cards Panel (EXACT Screen 3 Layout!)
            if (showOverlay && !isLocked) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(VyroColors.Background)
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Card 1: Quality / HW-SW Decoder
                        VyroTonalCard(
                            modifier = Modifier.weight(1f).height(84.dp),
                            cornerRadius = 16.dp,
                            containerColor = VyroColors.Surface,
                            onClick = {
                                savedSeekPos = exoPlayer.currentPosition
                                preferSoftware = !preferSoftware
                                VyroPrefs.setPreferSoftwareVideo(context, preferSoftware)
                                gestureHud = if (preferSoftware) "SW Decoder" else "HW Decoder"
                            }
                        ) {
                            Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Text(if (preferSoftware) "SW" else video.resolution, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(if (preferSoftware) (if (isAr) "فك برمجي ▾" else "SW Mode ▾") else (if (isAr) "فك عتادي ▾" else "HW Mode ▾"), color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                        }

                        // Card 2: Speed / Playback
                        VyroTonalCard(
                            modifier = Modifier.weight(1f).height(84.dp),
                            cornerRadius = 16.dp,
                            containerColor = VyroColors.Surface,
                            onClick = {
                                speed = when (speed) { 1.0f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2.0f; 2.0f -> 0.5f; 0.5f -> 0.75f; else -> 1.0f }
                                exoPlayer.playbackParameters = PlaybackParameters(speed)
                            }
                        ) {
                            Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Text("${speed}x", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(if (isAr) "السرعة ▾" else "Speed ▾", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                        }

                        // Card 3: Background Play Switch (Exact Screen 3!)
                        VyroTonalCard(
                            modifier = Modifier.weight(1.35f).height(84.dp),
                            cornerRadius = 16.dp,
                            containerColor = VyroColors.Surface,
                            onClick = { onHandOffToBackgroundAudio(video, exoPlayer.currentPosition) }
                        ) {
                            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Text(if (isAr) "تشغيل بالخلفية" else "Background", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isAr) "صوت" else "Play", color = VyroColors.TextSecondary, fontSize = 11.sp)
                                    Switch(
                                        checked = false,
                                        onCheckedChange = { onHandOffToBackgroundAudio(video, exoPlayer.currentPosition) },
                                        modifier = Modifier.height(26.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Full-Width 8D Audio Toggle Bar (EXACT Screen 3!)
                    VyroTonalCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 16.dp,
                        containerColor = VyroColors.Surface,
                        onClick = {
                            is8DOn = !is8DOn
                            videoDsp.local8DOverride = is8DOn
                            gestureHud = if (is8DOn) "8D Audio ON" else "8D Audio OFF"
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = VyroColors.Primary)
                                Text(if (isAr) "الصوت المحيطي 8D" else "8D Audio", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Switch(
                                checked = is8DOn,
                                onCheckedChange = {
                                    is8DOn = it
                                    videoDsp.local8DOverride = it
                                    gestureHud = if (it) "8D Audio ON" else "8D Audio OFF"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
