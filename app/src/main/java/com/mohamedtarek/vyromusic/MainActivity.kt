package com.mohamedtarek.vyromusic

import android.Manifest
import android.bluetooth.le.ScanCallback
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        VyroPlayerHost.initPrefs(this)
        VyroCloudManager.checkExistingSignIn(this)
        val token = SessionToken(this, ComponentName(this, VyroPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VyroTheme {
                    VyroAppRoot(onExitApp = { finish() })
                }
            }
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}

@Composable
fun VyroAppRoot(onExitApp: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(VyroTab.HOME) }
    var wallpaper by remember { mutableStateOf(VyroPrefs.getWallpaper(context)) }
    var widgetStyle by remember { mutableStateOf(VyroPrefs.getWidgetStyle(context)) }
    var favorites by remember { mutableStateOf(VyroPrefs.getFavorites(context)) }
    var hiddenIds by remember { mutableStateOf(VyroPrefs.getHiddenIds(context)) }
    var playlists by remember { mutableStateOf(VyroPrefs.getPlaylists(context)) }
    var showWelcome by remember { mutableStateOf(!VyroPrefs.hasSeenWelcome(context)) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var showSoundStudio by remember { mutableStateOf(false) }
    var showBluetoothHub by remember { mutableStateOf(false) }
    var showCarMode by remember { mutableStateOf(false) }
    var lyricsTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var cutterTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var activeVideo by remember { mutableStateOf<VideoItem?>(null) }
    var infoPopup by remember { mutableStateOf<Pair<String, String>?>(null) }
    var librarySubGroup by remember { mutableStateOf<String?>(null) }
    var lastBackPressMs by remember { mutableStateOf(0L) }

    val allTracks by VyroPlayerHost.tracks.collectAsState()
    val visibleTracks = remember(allTracks, hiddenIds) { allTracks.filter { it.id !in hiddenIds } }
    val currentTrack by VyroPlayerHost.currentTrack.collectAsState()
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()
    val positionMs by VyroPlayerHost.positionMs.collectAsState()
    val accentColor by VyroPlayerHost.accentColor.collectAsState()
    val secondaryColor by VyroPlayerHost.secondaryColor.collectAsState()
    val cloudState by VyroCloudManager.state.collectAsState()
    val statsRefresh by VyroPlayerHost.statsRefresh.collectAsState()

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }.toTypedArray()
    }

    var hasMediaPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasMediaPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            results[Manifest.permission.READ_MEDIA_AUDIO] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else {
            results[Manifest.permission.READ_EXTERNAL_STORAGE] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        if (hasMediaPermission) {
            VyroPlayerHost.scanDeviceAudio(context)
            scope.launch { VyroVideoLibrary.scanDeviceVideos(context) }
        }
    }

    val googleSignInLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        VyroCloudManager.handleSignInResult(context, result.data) {
            scope.launch { VyroCloudManager.refreshCloudFiles(context) }
        }
    }

    val recoverableAuthLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        VyroCloudManager.clearRecoverableIntent()
        scope.launch { VyroCloudManager.refreshCloudFiles(context) }
    }

    LaunchedEffect(cloudState.recoverableAuthIntent) {
        cloudState.recoverableAuthIntent?.let { recoverableAuthLauncher.launch(it) }
    }

    DisposableEffect(lifecycleOwner, hasMediaPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && hasMediaPermission) {
                VyroPlayerHost.scanDeviceAudio(context)
                scope.launch { VyroVideoLibrary.scanDeviceVideos(context) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(hasMediaPermission) {
        if (hasMediaPermission) {
            VyroPlayerHost.scanDeviceAudio(context)
            VyroVideoLibrary.scanDeviceVideos(context)
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    // Complete Back Button Handler — steps back cleanly through every layer
    BackHandler(enabled = true) {
        when {
            infoPopup != null -> infoPopup = null
            showWelcome -> { showWelcome = false; VyroPrefs.markWelcomeSeen(context) }
            cutterTrack != null -> cutterTrack = null
            lyricsTrack != null -> lyricsTrack = null
            showSoundStudio -> showSoundStudio = false
            showCarMode -> showCarMode = false
            showBluetoothHub -> showBluetoothHub = false
            activeVideo != null -> activeVideo = null
            showFullPlayer -> showFullPlayer = false
            librarySubGroup != null -> librarySubGroup = null
            selectedTab != VyroTab.HOME -> selectedTab = VyroTab.HOME
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) onExitApp()
                else {
                    lastBackPressMs = now
                    Toast.makeText(context, "اضغط رجوع مرة أخرى للخروج من VYRO", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        VyroWallpaperBackdrop(
            wallpaper = wallpaper,
            accentColor = accentColor,
            secondaryColor = secondaryColor
        )

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            if (!hasMediaPermission) {
                VyroTonalCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                    onClick = { permissionLauncher.launch(requiredPermissions) }
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = VyroColors.Amber)
                        Text("اضغط هنا لمنح صلاحية الوصول للموسيقى والفيديوهات على هاتفك.", color = VyroColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    }
                }
            }

            when (selectedTab) {
                VyroTab.HOME -> VyroLibraryScreen(
                    context = context,
                    tracks = visibleTracks,
                    currentTrack = currentTrack,
                    favorites = favorites,
                    playlists = playlists,
                    statsRefresh = statsRefresh,
                    selectedSubGroup = librarySubGroup,
                    onSelectSubGroup = { librarySubGroup = it },
                    onToggleFavorite = { id ->
                        val next = if (id in favorites) favorites - id else favorites + id
                        favorites = next; VyroPrefs.saveFavorites(context, next)
                    },
                    onHideTrack = { id ->
                        val next = hiddenIds + id
                        hiddenIds = next; VyroPrefs.saveHiddenIds(context, next)
                        Toast.makeText(context, "تم إخفاء الأغنية (تقدر ترجعها من الإعدادات)", Toast.LENGTH_SHORT).show()
                    },
                    onCreatePlaylist = { name ->
                        val next = playlists + VyroPlaylist("pl_${System.currentTimeMillis()}", name, emptyList())
                        playlists = next; VyroPrefs.savePlaylists(context, next)
                    },
                    onAddTrackToPlaylist = { plId, trackId ->
                        val next = playlists.map {
                            if (it.id == plId && trackId !in it.trackIds) it.copy(trackIds = it.trackIds + trackId) else it
                        }
                        playlists = next; VyroPrefs.savePlaylists(context, next)
                    },
                    onUploadToCloud = { track ->
                        selectedTab = VyroTab.CLOUD
                        scope.launch { VyroCloudManager.uploadAudioTrack(context, track) }
                    },
                    onOpenLyrics = { lyricsTrack = it },
                    onOpenCutter = { cutterTrack = it },
                    onOpenBluetoothHub = { showBluetoothHub = true }
                )

                VyroTab.VIDEOS -> VyroVideosScreen(
                    context = context,
                    onOpenVideo = { activeVideo = it },
                    onPlayBackgroundAudio = { video ->
                        VyroPlayerHost.playVideoAsBackgroundAudio(context, video)
                        Toast.makeText(context, "جاري تشغيل صوت الفيديو في الخلفية", Toast.LENGTH_SHORT).show()
                    },
                    onShowInfo = { t, d -> infoPopup = t to d }
                )

                VyroTab.CLOUD -> VyroCloudScreen(
                    context = context,
                    localTracks = visibleTracks,
                    onSignInClick = { googleSignInLauncher.launch(VyroCloudManager.getSignInClient(context).signInIntent) },
                    onDataRestored = {
                        wallpaper = VyroPrefs.getWallpaper(context)
                        widgetStyle = VyroPrefs.getWidgetStyle(context)
                        favorites = VyroPrefs.getFavorites(context)
                        hiddenIds = VyroPrefs.getHiddenIds(context)
                        playlists = VyroPrefs.getPlaylists(context)
                        VyroWidgetProvider.updateAllWidgets(context)
                    },
                    onShowInfo = { t, d -> infoPopup = t to d }
                )

                VyroTab.SETTINGS -> VyroSettingsScreen(
                    context = context,
                    wallpaper = wallpaper,
                    widgetStyle = widgetStyle,
                    hiddenCount = hiddenIds.size,
                    statsRefresh = statsRefresh,
                    onSelectWallpaper = { wallpaper = it; VyroPrefs.setWallpaper(context, it) },
                    onResetWallpaper = {
                        VyroPrefs.resetThemeToDefault(context)
                        wallpaper = VyroPrefs.getWallpaper(context)
                        Toast.makeText(context, "تمت إعادة ضبط المظهر للافتراضي", Toast.LENGTH_SHORT).show()
                    },
                    onSelectWidget = {
                        widgetStyle = it; VyroPrefs.setWidgetStyle(context, it)
                        VyroWidgetProvider.updateAllWidgets(context)
                    },
                    onResetWidget = {
                        VyroPrefs.resetWidgetToDefault(context)
                        widgetStyle = VyroPrefs.getWidgetStyle(context)
                        VyroWidgetProvider.updateAllWidgets(context)
                        Toast.makeText(context, "تمت إعادة ضبط الويدجت للافتراضي", Toast.LENGTH_SHORT).show()
                    },
                    onRestoreAllHidden = {
                        hiddenIds = emptySet()
                        VyroPrefs.saveHiddenIds(context, emptySet())
                        Toast.makeText(context, "تم إظهار كل الأغاني المخفية", Toast.LENGTH_SHORT).show()
                    },
                    onOpenSoundStudio = { showSoundStudio = true },
                    onOpenBluetoothHub = { showBluetoothHub = true },
                    onOpenCarMode = {
                        if (currentTrack != null || visibleTracks.isNotEmpty()) {
                            if (currentTrack == null) VyroPlayerHost.playTrack(context, visibleTracks.first(), visibleTracks)
                            showCarMode = true
                        } else {
                            Toast.makeText(context, "لا توجد أغاني للتشغيل في وضع السيارة", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onShowInfo = { t, d -> infoPopup = t to d }
                )
            }
        }

        // Bottom readability scrim + MiniPlayer + Floating Capsule Nav
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC090A0F), Color(0xF5090A0F))))
        ) {
            if (currentTrack != null) {
                VyroMiniPlayerBar(
                    track = currentTrack!!,
                    isPlaying = isPlaying,
                    onClick = { showFullPlayer = true },
                    onTogglePlay = { VyroPlayerHost.smartTogglePlay(context) },
                    onNext = { VyroPlayerHost.smartNext(context) }
                )
            }
            VyroFloatingNavBar(
                selectedTab = selectedTab,
                onSelect = { selectedTab = it; librarySubGroup = null }
            )
        }

        // Full-Screen Now Playing Overlay (100% Opaque + Gallery Pager + Swipe Down + LTR + Single Sound Studio Pill)
        AnimatedVisibility(
            visible = showFullPlayer && currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
        ) {
            currentTrack?.let { track ->
                VyroNowPlayingOverlay(
                    context = context,
                    track = track,
                    isFavorite = track.id in favorites,
                    onToggleFavorite = {
                        val next = if (track.id in favorites) favorites - track.id else favorites + track.id
                        favorites = next; VyroPrefs.saveFavorites(context, next)
                    },
                    onOpenSoundStudio = { showSoundStudio = true },
                    onOpenLyrics = { lyricsTrack = track },
                    onOpenCutter = { cutterTrack = track },
                    onOpenCarMode = { showCarMode = true },
                    onUploadToCloud = {
                        showFullPlayer = false
                        selectedTab = VyroTab.CLOUD
                        scope.launch { VyroCloudManager.uploadAudioTrack(context, track) }
                    },
                    onClose = { showFullPlayer = false }
                )
            }
        }

        // Smart Bluetooth & 3D Hologram Hub Full-Screen Overlay
        AnimatedVisibility(
            visible = showBluetoothHub,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
        ) {
            SmartBluetoothHubScreen(
                context = context,
                accent = accentColor,
                onOpenCarMode = {
                    showBluetoothHub = false
                    if (currentTrack == null && visibleTracks.isNotEmpty()) {
                        VyroPlayerHost.playTrack(context, visibleTracks.first(), visibleTracks)
                    }
                    showCarMode = true
                },
                onShowInfo = { t, d -> infoPopup = t to d },
                onClose = { showBluetoothHub = false }
            )
        }

        // Car Mode Full-Screen Overlay
        if (showCarMode && currentTrack != null) {
            CarModeOverlay(
                context = context,
                track = currentTrack!!,
                isPlaying = isPlaying,
                accent = accentColor,
                onClose = { showCarMode = false }
            )
        }

        // Unified Sound Studio Bottom Sheet
        if (showSoundStudio) {
            VyroSoundStudioSheet(
                context = context,
                onDismiss = { showSoundStudio = false },
                onShowInfo = { t, d -> infoPopup = t to d }
            )
        }

        // Dynamic Auto-Synced Karaoke Lyrics Overlay (LRCLIB + Offset + Editor)
        lyricsTrack?.let { tr ->
            DynamicSyncedLyricsOverlay(
                track = tr,
                positionMs = positionMs,
                accent = accentColor,
                onSeekTo = { VyroPlayerHost.seekTo(it) },
                onShowInfo = { t, d -> infoPopup = t to d },
                onClose = { lyricsTrack = null }
            )
        }

        // Ringtone & Audio Cutter Dialog
        cutterTrack?.let { tr ->
            RingtoneCutterDialog(
                track = tr,
                onPreviewStart = { startMs ->
                    VyroPlayerHost.playTrack(context, tr, visibleTracks, seekToMs = startMs)
                },
                onSaved = { VyroPlayerHost.scanDeviceAudio(context) },
                onShowInfo = { t, d -> infoPopup = t to d },
                onDismiss = { cutterTrack = null }
            )
        }

        // Full-Screen Cinema Video Player
        activeVideo?.let { video ->
            VyroVideoPlayerOverlay(
                video = video,
                onClose = { activeVideo = null },
                onHandOffToBackgroundAudio = { vid, pos ->
                    activeVideo = null
                    VyroPlayerHost.playVideoAsBackgroundAudio(context, vid, pos)
                }
            )
        }

        if (showWelcome) {
            WelcomeVyro60Dialog(onDismiss = { showWelcome = false; VyroPrefs.markWelcomeSeen(context) })
        }

        infoPopup?.let { (title, desc) ->
            VyroInfoDialog(title = title, description = desc, onDismiss = { infoPopup = null })
        }
    }
}

// ============================================================
// HOME LIBRARY SCREEN (Matches 1_home.png — Clean & Borderless)
// ============================================================
@Composable
private fun VyroLibraryScreen(
    context: Context,
    tracks: List<AudioTrack>,
    currentTrack: AudioTrack?,
    favorites: Set<Long>,
    playlists: List<VyroPlaylist>,
    statsRefresh: Int,
    selectedSubGroup: String?,
    onSelectSubGroup: (String?) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onHideTrack: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddTrackToPlaylist: (String, Long) -> Unit,
    onUploadToCloud: (AudioTrack) -> Unit,
    onOpenLyrics: (AudioTrack) -> Unit,
    onOpenCutter: (AudioTrack) -> Unit,
    onOpenBluetoothHub: () -> Unit
) {
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var search by remember { mutableStateOf("") }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var trackForMenu by remember { mutableStateOf<AudioTrack?>(null) }

    val recentIds = remember(statsRefresh) { VyroPrefs.getRecentIds(context) }
    val playCounts = remember(statsRefresh) { VyroPrefs.getPlayCounts(context) }

    val displayedTracks = remember(tracks, filter, search, favorites, playlists, selectedSubGroup, recentIds, playCounts) {
        val base = when (filter) {
            LibraryFilter.ALL -> tracks
            LibraryFilter.FAVORITES -> tracks.filter { it.id in favorites }
            LibraryFilter.RECENT -> recentIds.mapNotNull { id -> tracks.firstOrNull { it.id == id } }
            LibraryFilter.TOP_PLAYED -> tracks.filter { (playCounts[it.id] ?: 0) > 0 }.sortedByDescending { playCounts[it.id] ?: 0 }
            LibraryFilter.FOLDERS -> if (selectedSubGroup != null) tracks.filter { it.folderName == selectedSubGroup } else tracks
            LibraryFilter.ARTISTS -> if (selectedSubGroup != null) tracks.filter { it.artist == selectedSubGroup } else tracks
            LibraryFilter.PLAYLISTS -> {
                val pl = playlists.firstOrNull { it.id == selectedSubGroup }
                if (pl != null) tracks.filter { it.id in pl.trackIds } else emptyList()
            }
        }
        if (search.isBlank()) base else base.filter {
            it.title.contains(search, ignoreCase = true) || it.artist.contains(search, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 195.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("المكتبة", color = VyroColors.TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("VYRO 6.0 TITAN • ${tracks.size} أغنية", color = VyroColors.TextSecondary, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onOpenBluetoothHub) {
                        Icon(Icons.Rounded.BluetoothAudio, contentDescription = "البلوتوث والهولوجرام", tint = VyroColors.Cyan)
                    }
                    IconButton(onClick = {
                        if (tracks.isNotEmpty()) VyroPlayerHost.playTrack(context, tracks.random(), tracks.shuffled())
                    }) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = "تشغيل عشوائي", tint = VyroColors.PrimarySoft)
                    }
                    IconButton(onClick = {
                        VyroArtworkCache.clear()
                        VyroPlayerHost.scanDeviceAudio(context)
                        Toast.makeText(context, "تم تحديث المكتبة", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "تحديث المكتبة", tint = VyroColors.TextSecondary)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("ابحث عن أغنية أو فنان...", color = VyroColors.TextSecondary, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = VyroColors.TextSecondary) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "مسح", tint = VyroColors.TextSecondary)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = VyroColors.TextPrimary, unfocusedTextColor = VyroColors.TextPrimary,
                    focusedContainerColor = Color(0x28FFFFFF), unfocusedContainerColor = Color(0x1EFFFFFF)
                )
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(LibraryFilter.entries) { f ->
                    val selected = filter == f
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (selected) VyroColors.Primary else Color(0x22FFFFFF))
                            .clickable { filter = f; onSelectSubGroup(null) }
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(f.label, color = if (selected) Color.White else VyroColors.TextPrimary, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }

        if (filter == LibraryFilter.PLAYLISTS && selectedSubGroup == null) {
            item {
                Button(
                    onClick = { showNewPlaylistDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("إنشاء قائمة تشغيل جديدة", fontWeight = FontWeight.Bold)
                }
            }
            items(playlists, key = { it.id }) { pl ->
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, onClick = { onSelectSubGroup(pl.id) }) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = VyroColors.PrimarySoft)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pl.name, color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("${pl.trackIds.size} أغنية", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else if (filter == LibraryFilter.FOLDERS && selectedSubGroup == null) {
            val folders = tracks.groupBy { it.folderName }.entries.sortedByDescending { it.value.size }
            items(folders, key = { it.key }) { (folder, list) ->
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, onClick = { onSelectSubGroup(folder) }) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = VyroColors.Cyan)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(folder, color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("${list.size} أغنية", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else if (filter == LibraryFilter.ARTISTS && selectedSubGroup == null) {
            val artists = tracks.groupBy { it.artist }.entries.sortedByDescending { it.value.size }
            items(artists, key = { it.key }) { (artist, list) ->
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, onClick = { onSelectSubGroup(artist) }) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = VyroColors.Rose)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(artist, color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("${list.size} أغنية", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            if (selectedSubGroup != null) {
                item {
                    TextButton(onClick = { onSelectSubGroup(null) }) {
                        Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = VyroColors.PrimarySoft)
                        Spacer(Modifier.width(6.dp))
                        Text("رجوع", color = VyroColors.PrimarySoft, fontWeight = FontWeight.Bold)
                    }
                }
            }

            items(displayedTracks, key = { it.id }) { track ->
                val isCurrent = currentTrack?.id == track.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isCurrent) VyroColors.Primary.copy(alpha = 0.20f) else Color.Transparent)
                        .clickable { VyroPlayerHost.playTrack(context, track, displayedTracks) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TrackArtworkImage(track = track, modifier = Modifier.size(54.dp), cornerRadius = 14.dp, iconSize = 24.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(track.title, color = if (isCurrent) VyroColors.PrimarySoft else VyroColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${track.artist} • ${formatDuration(track.durationMs)}", color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onToggleFavorite(track.id) }) {
                        Icon(
                            if (track.id in favorites) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "مفضلة",
                            tint = if (track.id in favorites) VyroColors.Rose else VyroColors.TextSecondary.copy(alpha = 0.7f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = { trackForMenu = track }) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "خيارات", tint = VyroColors.TextSecondary, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

    if (showNewPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false },
            containerColor = VyroColors.Surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("قائمة تشغيل جديدة", color = VyroColors.TextPrimary) },
            text = { OutlinedTextField(value = newPlaylistName, onValueChange = { newPlaylistName = it }, placeholder = { Text("اسم القائمة...") }, singleLine = true) },
            confirmButton = {
                Button(onClick = {
                    if (newPlaylistName.isNotBlank()) { onCreatePlaylist(newPlaylistName.trim()); newPlaylistName = ""; showNewPlaylistDialog = false }
                }) { Text("إنشاء") }
            },
            dismissButton = { TextButton(onClick = { showNewPlaylistDialog = false }) { Text("إلغاء") } }
        )
    }

    trackForMenu?.let { track ->
        AlertDialog(
            onDismissRequest = { trackForMenu = null },
            containerColor = VyroColors.Surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text(track.title, color = VyroColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuActionBtn(Icons.Rounded.ContentCut, "قص وتعيين كنغمة رنين", VyroColors.Amber) { trackForMenu = null; onOpenCutter(track) }
                    MenuActionBtn(Icons.Rounded.Lyrics, "كلمات الأغنية المتزامنة (كاريوكي)", VyroColors.PrimarySoft) { trackForMenu = null; onOpenLyrics(track) }
                    MenuActionBtn(Icons.Rounded.CloudUpload, "رفع إلى سحابة Google Drive", VyroColors.Cyan) { trackForMenu = null; onUploadToCloud(track) }
                    MenuActionBtn(Icons.Rounded.VisibilityOff, "إخفاء الأغنية من المكتبة", VyroColors.Rose) { trackForMenu = null; onHideTrack(track.id) }
                    if (playlists.isNotEmpty()) {
                        Text("إضافة إلى قائمة تشغيل:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        playlists.forEach { pl ->
                            TextButton(
                                onClick = {
                                    onAddTrackToPlaylist(pl.id, track.id)
                                    trackForMenu = null
                                    Toast.makeText(context, "تمت الإضافة إلى ${pl.name}", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("+ ${pl.name}", color = VyroColors.PrimarySoft) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { trackForMenu = null }) { Text("إغلاق") } }
        )
    }
}

@Composable
private fun MenuActionBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = VyroColors.SurfaceElevated)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = VyroColors.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ============================================================
// MINI PLAYER BAR
// ============================================================
@Composable
private fun VyroMiniPlayerBar(
    track: AudioTrack,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xEE1D1B2E))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TrackArtworkImage(track = track, modifier = Modifier.size(46.dp), cornerRadius = 12.dp, iconSize = 20.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, color = VyroColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onTogglePlay) {
                    Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "تشغيل", tint = Color.White, modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "التالي", tint = VyroColors.TextPrimary, modifier = Modifier.size(26.dp))
                }
            }
        }
    }
}

// ============================================================
// NOW PLAYING OVERLAY (Matches 2_now_playing.png + Gallery Swipe + Swipe Down + LTR)
// ============================================================
@Composable
private fun VyroNowPlayingOverlay(
    context: Context,
    track: AudioTrack,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenSoundStudio: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenCutter: () -> Unit,
    onOpenCarMode: () -> Unit,
    onUploadToCloud: () -> Unit,
    onClose: () -> Unit
) {
    val queue by VyroPlayerHost.queue.collectAsState()
    val currentIndex by VyroPlayerHost.currentIndex.collectAsState()
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()
    val positionMs by VyroPlayerHost.positionMs.collectAsState()
    val durationMs by VyroPlayerHost.durationMs.collectAsState()
    val shuffle by VyroPlayerHost.shuffleEnabled.collectAsState()
    val repeat by VyroPlayerHost.repeatMode.collectAsState()
    val accent by VyroPlayerHost.accentColor.collectAsState()
    val secondary by VyroPlayerHost.secondaryColor.collectAsState()
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()

    val effectiveQueue = remember(queue, track) { if (queue.isNotEmpty()) queue else listOf(track) }
    val safeIndex = currentIndex.coerceIn(0, (effectiveQueue.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeIndex, pageCount = { effectiveQueue.size })

    LaunchedEffect(safeIndex, effectiveQueue.size) {
        if (pagerState.currentPage != safeIndex && safeIndex < effectiveQueue.size) {
            pagerState.animateScrollToPage(safeIndex)
        }
    }
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != safeIndex && pagerState.settledPage in effectiveQueue.indices) {
            VyroPlayerHost.jumpToQueueIndex(context, pagerState.settledPage)
        }
    }

    var dragOffsetY by remember { mutableStateOf(0f) }
    val safeDuration = durationMs.coerceAtLeast(track.durationMs).coerceAtLeast(1L)
    val is8DActive = remember(dspVer) { VyroDspController.spatial8DEnabled }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffsetY.roundToInt()) }
            .background(VyroColors.Oled)
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.44f), secondary.copy(alpha = 0.56f), Color(0xFF0A0B12))))
            .clickable(enabled = false) {}
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { if (dragOffsetY > 180f) onClose(); dragOffsetY = 0f },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { _, dragAmount -> dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f) }
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.width(38.dp).height(4.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x44FFFFFF)))
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "تصغير", tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onOpenLyrics) { Icon(Icons.Rounded.Lyrics, contentDescription = "كلمات كاريوكي", tint = Color.White, modifier = Modifier.size(21.dp)) }
                        if (!track.isCloud) {
                            IconButton(onClick = onOpenCutter) { Icon(Icons.Rounded.ContentCut, contentDescription = "قص نغمة", tint = VyroColors.Amber, modifier = Modifier.size(21.dp)) }
                        }
                        IconButton(onClick = onOpenCarMode) { Icon(Icons.Rounded.DirectionsCar, contentDescription = "وضع السيارة", tint = VyroColors.Cyan, modifier = Modifier.size(21.dp)) }
                        if (!track.isCloud) {
                            IconButton(onClick = onUploadToCloud) { Icon(Icons.Rounded.CloudUpload, contentDescription = "رفع للسحابة", tint = VyroColors.TextSecondary, modifier = Modifier.size(21.dp)) }
                        }
                    }
                }
            }

            // Gallery-style HorizontalPager for smooth artwork swiping
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth().height(310.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    pageSpacing = 18.dp
                ) { page ->
                    val pageTrack = effectiveQueue[page]
                    val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    val scale = 1f - (pageOffset * 0.08f)
                    val alpha = 1f - (pageOffset * 0.35f)
                    Box(
                        modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha },
                        contentAlignment = Alignment.Center
                    ) {
                        TrackArtworkImage(track = pageTrack, modifier = Modifier.fillMaxWidth().aspectRatio(1f), cornerRadius = 26.dp, iconSize = 90.dp)
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(track.title, color = VyroColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = VyroColors.TextSecondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "مفضلة", tint = if (isFavorite) VyroColors.Rose else Color.White, modifier = Modifier.size(28.dp))
                }
            }

            // Strictly LTR Seekbar + Transport Controls
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Slider(
                            value = positionMs.coerceIn(0L, safeDuration).toFloat(),
                            onValueChange = { VyroPlayerHost.seekTo(it.toLong()) },
                            valueRange = 0f..safeDuration.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x38FFFFFF))
                        )
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatDuration(positionMs), color = VyroColors.TextSecondary, fontSize = 12.sp)
                            Text(formatDuration(safeDuration), color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { VyroPlayerHost.toggleShuffle() }) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = "عشوائي", tint = if (shuffle) VyroColors.PrimarySoft else VyroColors.TextSecondary, modifier = Modifier.size(24.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.smartPrev(context) }) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "السابق", tint = Color.White, modifier = Modifier.size(38.dp))
                        }
                        Box(
                            modifier = Modifier.size(76.dp).clip(CircleShape).background(Color.White).clickable { VyroPlayerHost.smartTogglePlay(context) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "تشغيل", tint = VyroColors.Oled, modifier = Modifier.size(42.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.smartNext(context) }) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "التالي", tint = Color.White, modifier = Modifier.size(38.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.cycleRepeatMode() }) {
                            Icon(if (repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, contentDescription = "تكرار", tint = if (repeat != RepeatMode.OFF) VyroColors.PrimarySoft else VyroColors.TextSecondary, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }

            // Single Organized Sound Studio Pill (Matches 2_now_playing.png!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(Color(0x24FFFFFF))
                    .clickable(onClick = onOpenSoundStudio)
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (is8DActive) "استوديو الصوت TITAN • 8D مُفعّل" else "استوديو الصوت TITAN",
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

// ============================================================
// SMART BLUETOOTH & 3D HOLOGRAM HUB SCREEN (Restored 5.2.1-TITAN)
// ============================================================
@Composable
private fun SmartBluetoothHubScreen(
    context: Context,
    accent: Color,
    onOpenCarMode: () -> Unit,
    onShowInfo: (String, String) -> Unit,
    onClose: () -> Unit
) {
    val prefs = remember { VyroPrefs.prefs(context) }
    var hasPerms by remember { mutableStateOf(VyroBluetoothEngine.hasConnectPermission(context) && VyroBluetoothEngine.hasScanPermission(context)) }
    var devices by remember { mutableStateOf(VyroBluetoothEngine.getBondedSmartDevices(context)) }
    var selectedDevice by remember { mutableStateOf(devices.firstOrNull { it.isConnected } ?: devices.firstOrNull()) }
    var airPodsInfo by remember { mutableStateOf(VyroBluetoothEngine.latestAirPodsBeacon) }
    var isScanningBle by remember { mutableStateOf(false) }
    var scanCallback by remember { mutableStateOf<ScanCallback?>(null) }
    var photoRefreshKey by remember { mutableStateOf(0) }

    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPerms = VyroBluetoothEngine.hasConnectPermission(context) && VyroBluetoothEngine.hasScanPermission(context)
        devices = VyroBluetoothEngine.getBondedSmartDevices(context)
        if (selectedDevice == null) selectedDevice = devices.firstOrNull { it.isConnected } ?: devices.firstOrNull()
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val addr = selectedDevice?.address
        if (uri != null && addr != null) {
            VyroBluetoothEngine.saveCustomPhoto(context, addr, uri)
            DeviceHoloImageFetcher.invalidate(addr)
            photoRefreshKey += 1
            Toast.makeText(context, "تم حفظ صورة جهازك بنجاح", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(Unit) {
        onDispose { VyroBluetoothEngine.stopAirPodsBleScanner(context, scanCallback) }
    }

    val activeProfile = remember(selectedDevice?.address) {
        selectedDevice?.let { VyroBluetoothEngine.loadProfile(prefs, it.address, it.category) }
    }
    var profileState by remember(selectedDevice?.address) { mutableStateOf(activeProfile) }

    fun saveProf(next: BtDeviceProfile, applyNow: Boolean = false) {
        profileState = next
        VyroBluetoothEngine.saveProfile(prefs, next)
        if (applyNow) VyroBluetoothEngine.applyProfileToDsp(context, next)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VyroColors.Oled)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowForward, contentDescription = "رجوع", tint = Color.White) }
                        Text("مركز البلوتوث والهولوجرام", color = VyroColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        VyroInfoButton(onClick = {
                            onShowInfo(
                                "مركز البلوتوث الذكي والهولوجرام",
                                "يتعرف على سماعتك أو شاشة عربيتك أوتوماتيك ويعرضلك مجسّم 3D تفاعلي + نسبة بطارية كل فردة إيربودز والعلبة. كمان تقدر تحفظ لكل سماعة إعدادات صوت ولمس خاصة بيها وتشتغل لوحدها أول ما تتوصل!"
                            )
                        })
                    }
                    IconButton(onClick = {
                        devices = VyroBluetoothEngine.getBondedSmartDevices(context)
                        selectedDevice = devices.firstOrNull { it.isConnected } ?: devices.firstOrNull()
                    }) { Icon(Icons.Rounded.Refresh, contentDescription = "تحديث", tint = VyroColors.Cyan) }
                }
            }

            if (!hasPerms) {
                item {
                    VyroTonalCard(modifier = Modifier.fillMaxWidth(), onClick = { btPermLauncher.launch(VyroBluetoothEngine.requiredPermissions()) }) {
                        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, tint = VyroColors.Amber)
                            Text("اضغط هنا لمنح صلاحية البلوتوث لقراءة السماعات وبطارية الإيربودز.", color = VyroColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            selectedDevice?.let { dev ->
                item {
                    DeviceHologram3DStage(
                        device = dev,
                        airPodsInfo = airPodsInfo,
                        accent = accent,
                        photoRefreshKey = photoRefreshKey,
                        onPickCustomPhoto = { photoPickerLauncher.launch("image/*") },
                        onShowInfo = onShowInfo
                    )
                }

                // AirPods BLE Tri-Battery Scanner + Car Force Music Controls
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!hasPerms) { btPermLauncher.launch(VyroBluetoothEngine.requiredPermissions()); return@Button }
                                if (isScanningBle) {
                                    VyroBluetoothEngine.stopAirPodsBleScanner(context, scanCallback)
                                    scanCallback = null; isScanningBle = false
                                } else {
                                    scanCallback = VyroBluetoothEngine.startAirPodsBleScanner(context) { info -> airPodsInfo = info }
                                    isScanningBle = scanCallback != null
                                    Toast.makeText(context, "افتح غطاء علبة الإيربودز جنب الموبايل لقراءة البطارية", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f).height(46.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (isScanningBle) VyroColors.Cyan else VyroColors.SurfaceElevated)
                        ) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = if (isScanningBle) Color.Black else VyroColors.Emerald, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isScanningBle) "إيقاف المسح" else "فحص بطارية AirPods", color = if (isScanningBle) Color.Black else VyroColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }

                        Button(
                            onClick = {
                                VyroBluetoothEngine.forceCarAudioMusicMode(context, profileState?.carTargetVolumePercent ?: 85)
                                VyroPlayerHost.smartTogglePlay(context)
                                onOpenCarMode()
                            },
                            modifier = Modifier.weight(1f).height(46.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                        ) {
                            Icon(Icons.Rounded.DirectionsCar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("وضع السيارة", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }

                // Per-Device Audio & Smart Touch Profile
                profileState?.let { prof ->
                    item {
                        VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("بروفايل: ${dev.name}", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        VyroInfoButton(onClick = {
                                            onShowInfo("بروفايل الجهاز المخصص", "كل سماعة أو عربية تقدر تحفظلها إعدادات صوت ولمس مخصوصة، وتطبق أوتوماتيك أول ما تتوصل بالموبايل!")
                                        })
                                    }
                                    TextButton(onClick = {
                                        saveProf(BtDeviceProfile(address = dev.address), applyNow = true)
                                        Toast.makeText(context, "تمت إعادة ضبط بروفايل الجهاز", Toast.LENGTH_SHORT).show()
                                    }) { Text("تصفير", color = VyroColors.Rose, fontSize = 12.sp) }
                                }

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("تشغيل الموسيقى تلقائياً عند الاتصال", color = VyroColors.TextPrimary, fontSize = 13.sp)
                                    Switch(checked = prof.autoPlayOnConnect, onCheckedChange = { saveProf(prof.copy(autoPlayOnConnect = it)) })
                                }

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("تفعيل صوت 8D تلقائياً لهذا الجهاز", color = VyroColors.TextPrimary, fontSize = 13.sp)
                                    Switch(checked = prof.enable8D, onCheckedChange = { saveProf(prof.copy(enable8D = it), applyNow = true) })
                                }

                                Text("وضع الصوت التلقائي لهذا الجهاز:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val opts = listOf("keep" to "كما هو") + VyroDspController.presets.map { it.id to it.label }
                                    items(opts) { (id, label) ->
                                        val sel = prof.eqPresetId == id
                                        Box(
                                            modifier = Modifier.clip(RoundedCornerShape(14.dp))
                                                .background(if (sel) VyroColors.Primary else Color(0x1CFFFFFF))
                                                .clickable { saveProf(prof.copy(eqPresetId = id), applyNow = true) }
                                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                        ) { Text(label, color = Color.White, fontSize = 12.sp) }
                                    }
                                }

                                Text("وظيفة النقرة المزدوجة (Double Tap):", color = VyroColors.TextSecondary, fontSize = 12.sp)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(SmartTouchAction.entries) { act ->
                                        val sel = prof.doubleTapAction == act
                                        Box(
                                            modifier = Modifier.clip(RoundedCornerShape(14.dp))
                                                .background(if (sel) VyroColors.Cyan.copy(alpha = 0.28f) else Color(0x1CFFFFFF))
                                                .clickable {
                                                    saveProf(prof.copy(doubleTapAction = act))
                                                    VyroPlayerHost.executeSmartTouchAction(context, act)
                                                }
                                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                        ) { Text(act.labelAr, color = if (sel) VyroColors.Cyan else VyroColors.TextPrimary, fontSize = 11.sp) }
                                    }
                                }

                                if (dev.category == BtDeviceCategory.CAR_AUDIO) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("إجبار قناة الموسيقى على شاشة السيارة", color = VyroColors.TextPrimary, fontSize = 13.sp)
                                        Switch(checked = prof.forceCarMusic, onCheckedChange = { saveProf(prof.copy(forceCarMusic = it)) })
                                    }
                                    Text("مستوى صوت السيارة التلقائي: ${prof.carTargetVolumePercent}%", color = VyroColors.TextSecondary, fontSize = 12.sp)
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Slider(
                                            value = prof.carTargetVolumePercent.toFloat(),
                                            onValueChange = { saveProf(prof.copy(carTargetVolumePercent = it.toInt())) },
                                            valueRange = 30f..100f
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("أجهزتك المقترنة (${devices.size})", color = VyroColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }) {
                        Text("إعدادات البلوتوث", color = VyroColors.PrimarySoft, fontSize = 12.sp)
                    }
                }
            }

            items(devices, key = { it.address }) { dev ->
                val sel = dev.address == selectedDevice?.address
                VyroTonalCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = if (sel) VyroColors.Primary.copy(alpha = 0.22f) else VyroColors.SurfaceTonal,
                    onClick = { selectedDevice = dev }
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(
                            when (dev.category) {
                                BtDeviceCategory.CAR_AUDIO -> Icons.Rounded.DirectionsCar
                                BtDeviceCategory.HEADPHONES -> Icons.Rounded.Headphones
                                BtDeviceCategory.SPEAKER -> Icons.Rounded.Speaker
                                else -> Icons.Rounded.Earbuds
                            },
                            contentDescription = null,
                            tint = if (dev.isConnected) VyroColors.Emerald else VyroColors.TextSecondary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(dev.name, color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                "${dev.category.labelAr} • ${if (dev.isConnected) "متصل الآن" else "مقترن"}" +
                                    if (dev.batteryLevel in 0..100) " • ${dev.batteryLevel}%" else "",
                                color = if (dev.isConnected) VyroColors.Emerald else VyroColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        if (sel) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = VyroColors.PrimarySoft)
                    }
                }
            }
        }
    }
}

// ============================================================
// CAR MODE OVERLAY (Giant Safe Driving Controls — Restored 5.2.1-TITAN)
// ============================================================
@Composable
private fun CarModeOverlay(
    context: Context,
    track: AudioTrack,
    isPlaying: Boolean,
    accent: Color,
    onClose: () -> Unit
) {
    BackHandler(enabled = true) { onClose() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF06070B))
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), Color(0xFF06070B))))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(22.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = VyroColors.Cyan, modifier = Modifier.size(28.dp))
                    Text("وضع السيارة", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onClose,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.SurfaceElevated)
                ) { Text("خروج", color = Color.White, fontWeight = FontWeight.Bold) }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TrackArtworkImage(track = track, modifier = Modifier.size(200.dp), cornerRadius = 28.dp, iconSize = 72.dp)
                Text(track.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = VyroColors.TextSecondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { VyroPlayerHost.smartPrev(context) }, modifier = Modifier.size(76.dp).clip(CircleShape).background(VyroColors.SurfaceElevated)) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "السابق", tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                    IconButton(onClick = { VyroPlayerHost.smartTogglePlay(context) }, modifier = Modifier.size(96.dp).clip(CircleShape).background(Color.White)) {
                        Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "تشغيل", tint = Color.Black, modifier = Modifier.size(54.dp))
                    }
                    IconButton(onClick = { VyroPlayerHost.smartNext(context) }, modifier = Modifier.size(76.dp).clip(CircleShape).background(VyroColors.SurfaceElevated)) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "التالي", tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                }
            }

            Button(
                onClick = {
                    VyroBluetoothEngine.forceCarAudioMusicMode(context, 90)
                    Toast.makeText(context, "تم إجبار قناة الموسيقى ورفع الصوت للسيارة", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
            ) {
                Icon(Icons.Rounded.VolumeUp, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("إجبار إخراج الصوت على شاشة السيارة", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ============================================================
// UNIFIED SOUND STUDIO SHEET (ALL Audio Controls in ONE Home + Independent Reset + (i))
// ============================================================
@Composable
private fun VyroSoundStudioSheet(
    context: Context,
    onDismiss: () -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()
    val speed by VyroPlayerHost.playbackSpeed.collectAsState()
    val pitch by VyroPlayerHost.playbackPitch.collectAsState()
    val sleepMs by VyroPlayerHost.sleepRemainingMs.collectAsState()

    val is8D = remember(dspVer) { VyroDspController.spatial8DEnabled }
    val eqOn = remember(dspVer) { VyroDspController.eqEnabled }
    val activePreset = remember(dspVer) { VyroDspController.activePresetId }
    val bands = remember(dspVer) { listOf(VyroDspController.band0, VyroDspController.band1, VyroDspController.band2, VyroDspController.band3, VyroDspController.band4) }
    val bass = remember(dspVer) { VyroDspController.bassStrength }
    val lux = remember(dspVer) { VyroDspController.luxuryTone }
    val vocal = remember(dspVer) { VyroDspController.vocalClarity }
    val virt = remember(dspVer) { VyroDspController.virtualizerStrength }
    val mega = remember(dspVer) { VyroDspController.loudnessGain }
    val bandLabels = listOf("62Hz", "230Hz", "910Hz", "3.6kHz", "13.5kHz")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = VyroColors.Surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("استوديو الصوت TITAN", color = VyroColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    VyroInfoButton(onClick = {
                        onShowInfo("استوديو الصوت TITAN", "محرك صوت PCM حقيقي بيعالج الصوت لحظة بلحظة بدون أي غروشة أو تشويش على كل السماعات (سماعة الموبايل، الهاندفري، الإيربودز، والسيارة).")
                    })
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "إغلاق", tint = VyroColors.TextSecondary) }
            }

            // 8D Engine
            VyroTonalCard(containerColor = VyroColors.SurfaceElevated, cornerRadius = 20.dp) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = VyroColors.Cyan, modifier = Modifier.size(26.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("الصوت المحيطي 8D", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                VyroInfoButton(onClick = {
                                    onShowInfo("الصوت المحيطي 8D", "بيخلي الموسيقى تلف حولين راسك بزاوية 360 درجة بصدى قاعة نقي كأنك في حفلة حية. ألبس السماعة عشان تحس بالفرق الكامل!")
                                })
                            }
                            Text("HRTF + تأخير بينورال + صدى قاعة نقي", color = VyroColors.TextSecondary, fontSize = 11.sp)
                        }
                    }
                    Switch(checked = is8D, onCheckedChange = { VyroPlayerHost.set8DEnabled(context, it) })
                }
            }

            // 12 Studio Presets
            VyroTonalCard(containerColor = VyroColors.SurfaceElevated, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("12 وضع صوتي جاهز", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        VyroInfoButton(onClick = { onShowInfo("الأوضاع الجاهزة", "ضبطات احترافية جاهزة لكل نوع موسيقى بضغطة واحدة (فونك، بيز عميق، صوت فخم، سينما، حفلة حية 8D، سيارة...).") })
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(VyroDspController.presets, key = { it.id }) { preset ->
                            val sel = preset.id == activePreset
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(16.dp))
                                    .background(if (sel) VyroColors.Primary else Color(0x1EFFFFFF))
                                    .clickable { VyroPlayerHost.applyPreset(context, preset) }
                                    .padding(horizontal = 14.dp, vertical = 9.dp)
                            ) { Text(preset.label, color = if (sel) Color.White else VyroColors.TextPrimary, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, maxLines = 1) }
                        }
                    }
                }
            }

            // 5-Band EQ
            VyroTonalCard(containerColor = VyroColors.SurfaceElevated, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("المعادل (5 قنوات)", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            VyroInfoButton(onClick = { onShowInfo("المعادل الصوتي", "تحكّم دقيق في كل تردد: 62Hz و230Hz للبيز، 910Hz لصوت المغني، 3.6kHz و13.5kHz للتفاصيل العالية والوضوح.") })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { VyroPlayerHost.resetEq(context) }) { Text("تصفير", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                            Switch(checked = eqOn, onCheckedChange = { VyroPlayerHost.setEqEnabled(context, it) })
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        bands.forEachIndexed { idx, v ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(bandLabels[idx], color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(56.dp))
                                Slider(value = v, onValueChange = { VyroPlayerHost.setEqBand(context, idx, it) }, valueRange = -1f..1f, enabled = eqOn, modifier = Modifier.weight(1f))
                                Text(String.format(Locale.US, "%+.1f", v * 7.5f), color = VyroColors.TextPrimary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(42.dp))
                            }
                        }
                    }
                }
            }

            // Enhancers
            VyroTonalCard(containerColor = VyroColors.SurfaceElevated, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("محسّنات TITAN بدون غروشة", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        TextButton(onClick = { VyroPlayerHost.resetEnhancers(context) }) { Text("تصفير", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                    }
                    EnhancerSliderRow("تعزيز البيز (Sub-Bass)", bass, { VyroPlayerHost.setBass(context, it) }) { onShowInfo("تعزيز البيز", "بيقوّي الدق والبيز العميق بدون تشويش.") }
                    EnhancerSliderRow("الصوت الفخم (Luxury Tone)", lux, { VyroPlayerHost.setLuxuryTone(context, it) }) { onShowInfo("الصوت الفخم", "دفء مخملي ولمعة هوائية فخمة زي سماعات الاستوديو.") }
                    EnhancerSliderRow("نقاء صوت المغني (Vocal)", vocal, { VyroPlayerHost.setVocalClarity(context, it) }) { onShowInfo("نقاء الصوت البشري", "يبرز صوت المغني والكلام بوضوح فوق المزيكا.") }
                    EnhancerSliderRow("اتساع المسرح (3D Stage)", virt, { VyroPlayerHost.setVirtualizer(context, it) }) { onShowInfo("اتساع المسرح 3D", "يوسّع مجال الصوت يمين وشمال لإحساس أرحب.") }
                    EnhancerSliderRow("الصوت المضخّم (Mega Amp)", mega, { VyroPlayerHost.setMegaAmp(context, it) }) { onShowInfo("الصوت المضخّم", "يرفع صوت الأغاني الواطية بأمان مع مانع غروشة ديناميكي.") }
                }
            }

            // Speed, Pitch & Sleep Timer
            VyroTonalCard(containerColor = VyroColors.SurfaceElevated, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("السرعة والنبرة ومؤقت النوم", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        VyroInfoButton(onClick = { onShowInfo("السرعة والنبرة ومؤقت النوم", "تحكّم في سرعة الأغنية (Slowed / Sped Up)، وتخانة الصوت (Pitch)، ومؤقت النوم عشان يقف تلقائياً.") })
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("السرعة", color = VyroColors.TextSecondary, fontSize = 13.sp)
                                Text(String.format(Locale.US, "%.2fx", speed), color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(value = speed, onValueChange = { VyroPlayerHost.setPlaybackSpeed(it) }, valueRange = 0.5f..2.0f)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("النبرة (Pitch)", color = VyroColors.TextSecondary, fontSize = 13.sp)
                                Text(String.format(Locale.US, "%.2fx", pitch), color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(value = pitch, onValueChange = { VyroPlayerHost.setPlaybackPitch(it) }, valueRange = 0.6f..1.5f)
                        }
                    }
                    Text(if (sleepMs > 0L) "مؤقت النوم: متبقي ${(sleepMs / 60000L) + 1} دقيقة" else "مؤقت النوم:", color = VyroColors.TextSecondary, fontSize = 13.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val options = listOf(0 to "إيقاف", 15 to "15 دقيقة", 30 to "30 دقيقة", 45 to "45 دقيقة", 60 to "60 دقيقة")
                        items(options) { (min, label) ->
                            val sel = (min == 0 && sleepMs == 0L) || (min > 0 && sleepMs in ((min - 14) * 60000L)..(min * 60000L))
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(14.dp))
                                    .background(if (sel) VyroColors.Primary else Color(0x1EFFFFFF))
                                    .clickable { VyroPlayerHost.setSleepTimerMinutes(min) }
                                    .padding(horizontal = 14.dp, vertical = 9.dp)
                            ) { Text(label, color = Color.White, fontSize = 12.sp, maxLines = 1) }
                        }
                    }
                }
            }

            // Independent Section Reset Button (Restored from 5.2.1-TITAN!)
            OutlinedButton(
                onClick = {
                    VyroPlayerHost.resetAllAudio(context)
                    Toast.makeText(context, "تمت إعادة ضبط استوديو الصوت فقط للافتراضي", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = VyroColors.Rose)
                Spacer(Modifier.width(8.dp))
                Text("إعادة ضبط استوديو الصوت فقط للافتراضي", color = VyroColors.Rose, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun EnhancerSliderRow(label: String, value: Int, onValueChange: (Int) -> Unit, onInfo: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, color = VyroColors.TextPrimary, fontSize = 13.sp)
                VyroInfoButton(onClick = onInfo)
            }
            Text("$value%", color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Slider(value = value.toFloat(), onValueChange = { onValueChange(it.toInt()) }, valueRange = 0f..100f)
        }
    }
}

// ============================================================
// SETTINGS SCREEN (Organized Sections + Independent Resets + Pin Widget + Stats + Hidden + (i))
// ============================================================
@Composable
private fun VyroSettingsScreen(
    context: Context,
    wallpaper: VyroWallpaper,
    widgetStyle: VyroWidgetStyle,
    hiddenCount: Int,
    statsRefresh: Int,
    onSelectWallpaper: (VyroWallpaper) -> Unit,
    onResetWallpaper: () -> Unit,
    onSelectWidget: (VyroWidgetStyle) -> Unit,
    onResetWidget: () -> Unit,
    onRestoreAllHidden: () -> Unit,
    onOpenSoundStudio: () -> Unit,
    onOpenBluetoothHub: () -> Unit,
    onOpenCarMode: () -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val connectedBt = remember(statsRefresh) { VyroBluetoothEngine.findConnectedAudioDevice(context) }
    val listenSec = remember(statsRefresh) { VyroPrefs.getListeningSeconds(context) }
    val totalPlays = remember(statsRefresh) { VyroPrefs.getTracksPlayedCount(context) }
    var preferSw by remember { mutableStateOf(VyroPrefs.getPreferSoftwareVideo(context)) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 195.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("الإعدادات", color = VyroColors.TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("البلوتوث والهولوجرام، الخلفيات، الويدجت، الإحصائيات، والتحديثات", color = VyroColors.TextSecondary, fontSize = 12.sp)
        }

        // 1. Smart Bluetooth & 3D Hologram Hub + Car Mode
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.BluetoothAudio, contentDescription = null, tint = VyroColors.Cyan)
                        Text("الأجهزة الذكية والسيارة", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        VyroInfoButton(onClick = { onShowInfo("مركز البلوتوث ووضع السيارة", "إدارة الإيربودز والسماعات بمجسّم هولوجرام 3D وقراءة البطارية وبروفايل لكل جهاز، بالإضافة لوضع القيادة الآمن بالسيارة.") })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(VyroColors.SurfaceElevated)
                            .clickable(onClick = onOpenBluetoothHub).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("مركز البلوتوث والهولوجرام 3D", color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(connectedBt?.let { "متصل: ${it.name}" } ?: "بطارية AirPods • مجسّم 3D • بروفايل لكل سماعة", color = if (connectedBt != null) VyroColors.Emerald else VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = VyroColors.TextSecondary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(VyroColors.SurfaceElevated)
                            .clickable(onClick = onOpenCarMode).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("وضع السيارة (Car Mode)", color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("أزرار ضخمة للقيادة + إجبار الصوت على شاشة السيارة", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                        Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = VyroColors.Cyan)
                    }
                }
            }
        }

        // 2. Real Bundled Wallpapers + Independent Theme Reset
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Wallpaper, contentDescription = null, tint = VyroColors.PrimarySoft)
                            Text("خلفيات التطبيق الحقيقية", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            VyroInfoButton(onClick = { onShowInfo("خلفيات التطبيق", "5 خلفيات حقيقية عالية الدقة مدمجة بدون نت، بالإضافة لتوهّج الغلاف الحي وأسود OLED النقي.") })
                        }
                        TextButton(onClick = onResetWallpaper) { Text("افتراضي", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(VyroWallpaper.entries) { wp ->
                            val selected = wp == wallpaper
                            Column(modifier = Modifier.width(104.dp).clickable { onSelectWallpaper(wp) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    modifier = Modifier.width(104.dp).height(152.dp).clip(RoundedCornerShape(18.dp))
                                        .background(if (wp == VyroWallpaper.DYNAMIC_GLOW) Brush.verticalGradient(listOf(VyroColors.Primary, Color(0xFF141521))) else Brush.verticalGradient(listOf(Color.Black, Color(0xFF101118))))
                                        .then(if (selected) Modifier.border(2.5.dp, VyroColors.Primary, RoundedCornerShape(18.dp)) else Modifier),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (wp.drawableRes != null) Image(painter = painterResource(id = wp.drawableRes), contentDescription = wp.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    else Icon(if (wp == VyroWallpaper.DYNAMIC_GLOW) Icons.Rounded.AutoAwesome else Icons.Rounded.DarkMode, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                                    if (selected) {
                                        Box(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).clip(CircleShape).background(VyroColors.Primary), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                        }
                                    }
                                }
                                Text(wp.title, color = if (selected) VyroColors.PrimarySoft else VyroColors.TextSecondary, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        // 3. Single Entry to Audio Studio
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth(), onClick = onOpenSoundStudio) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(VyroColors.Primary.copy(alpha = 0.20f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = VyroColors.PrimarySoft)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("استوديو الصوت TITAN", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("8D • المعادل 5 قنوات • 12 وضع • البيز والفخم • مؤقت النوم", color = VyroColors.TextSecondary, fontSize = 12.sp)
                    }
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = VyroColors.TextSecondary)
                }
            }
        }

        // 4. Listening Statistics & Hidden Songs (Restored from 5.2.1-TITAN!)
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Insights, contentDescription = null, tint = VyroColors.Emerald)
                        Text("إحصائياتك والأغاني المخفية", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        VyroInfoButton(onClick = { onShowInfo("الإحصائيات والأغاني المخفية", "بيحسب وقت استماعك الحقيقي وعدد الأغاني اللي شغّلتها، وتقدر من هنا ترجّع أي أغنية أخفيتها من المكتبة.") })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(VyroColors.SurfaceElevated).padding(12.dp)) {
                            Text("وقت الاستماع", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            Text(formatHoursMinutes(listenSec), color = VyroColors.Emerald, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(VyroColors.SurfaceElevated).padding(12.dp)) {
                            Text("مرات التشغيل", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            Text("$totalPlays مرة", color = VyroColors.PrimarySoft, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (hiddenCount > 0) {
                        Button(
                            onClick = onRestoreAllHidden,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.SurfaceElevated)
                        ) { Text("إظهار الأغاني المخفية ($hiddenCount)", color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }

        // 5. Video Decoder Setting
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("إجبار الفك البرمجي للفيديو (SW)", color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            VyroInfoButton(onClick = { onShowInfo("الفك العتادي HW مقابل البرمجي SW", "خلّيها مقفولة في الطبيعي (HW) لأعلى سلاسة. لو فيديو صيغته غريبة أو مش شغال على موبايلك فعّلها (SW) وهيشغّله بالمعالج.") })
                        }
                        Text("لتشغيل الصيغ النادرة أو غير المدعومة على الجهاز", color = VyroColors.TextSecondary, fontSize = 12.sp)
                    }
                    Switch(checked = preferSw, onCheckedChange = { preferSw = it; VyroPrefs.setPreferSoftwareVideo(context, it) })
                }
            }
        }

        // 6. 14 Glassify Widgets + Direct Pin + Independent Reset
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Widgets, contentDescription = null, tint = VyroColors.Amber)
                            Text("ويدجت Glassify (14 تصميم)", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            VyroInfoButton(onClick = { onShowInfo("ويدجت Glassify للشاشة الرئيسية", "اختار الشكل اللي يعجبك من الـ 14 تصميم واضغط «تثبيت على الشاشة الرئيسية» عشان يظهرلك مباشرة على شاشة موبايلك.") })
                        }
                        TextButton(onClick = onResetWidget) { Text("افتراضي", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(VyroWidgetStyle.entries) { style ->
                            val selected = style == widgetStyle
                            Column(
                                modifier = Modifier.width(138.dp).clip(RoundedCornerShape(18.dp))
                                    .background(Brush.linearGradient(listOf(Color(style.startColor), Color(style.endColor))))
                                    .then(if (selected) Modifier.border(2.dp, VyroColors.Primary, RoundedCornerShape(18.dp)) else Modifier)
                                    .clickable { onSelectWidget(style) }.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(if (style.isSquare) "مربع" else "عريض", color = Color(style.accentColor), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(style.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Button(
                        onClick = { pinVyroWidget(context) },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VyroColors.SurfaceElevated)
                    ) {
                        Icon(Icons.Rounded.AddToHomeScreen, contentDescription = null, tint = VyroColors.PrimarySoft)
                        Spacer(Modifier.width(8.dp))
                        Text("تثبيت الويدجت على الشاشة الرئيسية", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        // 7. Updates & About
        item {
            VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Image(painter = painterResource(id = R.drawable.ic_vyro_brand), contentDescription = null, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("VYRO Music v${VyroUpdater.currentVersionName(context)}", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("تطوير محمد طارق • بدون إعلانات", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                    Button(
                        onClick = {
                            updateStatus = "جاري فحص أحدث إصدار على GitHub..."
                            scope.launch {
                                VyroUpdater.checkForUpdate(context)
                                    .onSuccess { info ->
                                        updateInfo = info
                                        updateStatus = if (info.isNewer) "يتوفر تحديث جديد: ${info.latestTag}" else "أنت على أحدث إصدار (${info.latestTag}) ✓"
                                    }
                                    .onFailure { e -> updateStatus = e.localizedMessage }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                    ) { Text("فحص التحديثات المباشرة", color = Color.White, fontWeight = FontWeight.Bold) }
                    updateStatus?.let { Text(it, color = VyroColors.TextSecondary, fontSize = 12.sp) }
                    updateInfo?.takeIf { it.isNewer }?.let { info ->
                        Button(
                            onClick = { scope.launch { VyroUpdater.downloadAndInstall(context, info.apkUrl) { p -> downloadProgress = p } } },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Emerald)
                        ) { Text("تنزيل وتثبيت ${info.latestTag}", color = Color.Black, fontWeight = FontWeight.Bold) }
                    }
                    downloadProgress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}
