package com.mohamedtarek.vyromusic

import android.Manifest
import android.bluetooth.le.ScanCallback
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.media.audiofx.AudioEffect
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val openUpdatesTrigger = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        requestMaxRefreshRate()

        VyroPlayerHost.initPrefs(this)
        VyroCloudManager.checkExistingSignIn(this)
        val token = SessionToken(this, ComponentName(this, VyroPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()

        VyroUpdateNotifier.schedulePeriodicCheck(this)
        val startOpenUpdates = intent?.getBooleanExtra(VyroUpdateNotifier.EXTRA_OPEN_UPDATES, false) == true

        setContent {
            VyroTheme {
                VyroAppRoot(
                    initialOpenSettings = startOpenUpdates,
                    openUpdatesTrigger = openUpdatesTrigger,
                    onExitApp = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(VyroUpdateNotifier.EXTRA_OPEN_UPDATES, false)) {
            openUpdatesTrigger.value += 1
        }
    }

    private fun requestMaxRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
            val currentMode = activeDisplay?.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.refreshRate > currentMode.refreshRate) {
                val lp = window.attributes
                lp.preferredDisplayModeId = bestMode.modeId
                window.attributes = lp
            }
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}

@Composable
fun VyroAppRoot(initialOpenSettings: Boolean = false, openUpdatesTrigger: MutableStateFlow<Int> = MutableStateFlow(0), onExitApp: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var isAr by remember { mutableStateOf(VyroPrefs.isArabic(context)) }
    var selectedTab by remember { mutableStateOf(VyroTab.MUSIC) }
    var wallpaper by remember { mutableStateOf(VyroPrefs.getWallpaper(context)) }
    var widgetStyle by remember { mutableStateOf(VyroPrefs.getWidgetStyle(context)) }
    var favorites by remember { mutableStateOf(VyroPrefs.getFavorites(context)) }
    var hiddenIds by remember { mutableStateOf(VyroPrefs.getHiddenIds(context)) }
    var playlists by remember { mutableStateOf(VyroPrefs.getPlaylists(context)) }
    var showWelcome by remember { mutableStateOf(!VyroPrefs.hasSeenWelcome(context)) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(initialOpenSettings) }
    val externalOpenUpdates by openUpdatesTrigger.collectAsState()
    LaunchedEffect(externalOpenUpdates) { if (externalOpenUpdates > 0) showSettings = true }
    var showFullPlayer by remember { mutableStateOf(false) }
    var showSoundStudio by remember { mutableStateOf(false) }
    var showUpNextSheet by remember { mutableStateOf(false) }
    var showCarMode by remember { mutableStateOf(false) }
    var lyricsTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var cutterTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var activeVideo by remember { mutableStateOf<VideoItem?>(null) }
    var infoPopup by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmAction by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    var libraryFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    var librarySort by remember { mutableStateOf(VyroPrefs.getLibrarySort(context)) }
    var librarySubGroup by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var lastBackPressMs by remember { mutableStateOf(0L) }

    val allTracks by VyroPlayerHost.tracks.collectAsState()
    val visibleTracks = remember(allTracks, hiddenIds) { allTracks.filter { it.id !in hiddenIds } }
    val queue by VyroPlayerHost.queue.collectAsState()
    val currentTrack by VyroPlayerHost.currentTrack.collectAsState()
    LaunchedEffect(currentTrack?.id) {
        val ct = currentTrack
        if (lyricsTrack != null && ct != null && lyricsTrack?.id != ct.id) {
            lyricsTrack = ct
        }
    }
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()
    val accentColor by VyroPlayerHost.accentColor.collectAsState()
    val secondaryColor by VyroPlayerHost.secondaryColor.collectAsState()
    val cloudState by VyroCloudManager.state.collectAsState()
    val statsRefresh by VyroPlayerHost.statsRefresh.collectAsState()

    val isFounder = remember(cloudState.user?.email) { VyroFounderConfig.isFounder(cloudState.user?.email) }
    var founderGoldPref by remember { mutableStateOf(VyroPrefs.isFounderGoldEnabled(context)) }
    var founderHudPref by remember { mutableStateOf(VyroPrefs.isFounderHudEnabled(context)) }
    var founderAuraPref by remember { mutableStateOf(VyroPrefs.isFounderAuraEnabled(context)) }
    val isFounderGold = isFounder && founderGoldPref
    val isFounderHud = isFounder && founderHudPref
    val isFounderAura = isFounder && founderAuraPref
    var showFounderVault by remember { mutableStateOf(false) }
    var showFounderWelcome by remember { mutableStateOf(false) }

    LaunchedEffect(cloudState.founderJustSignedIn) {
        if (cloudState.founderJustSignedIn) {
            VyroCloudManager.consumeFounderWelcome()
            VyroUpdateNotifier.playUpdateChime(context, isManualPreview = true)
            showFounderWelcome = true
        }
    }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else add(Manifest.permission.READ_EXTERNAL_STORAGE)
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
            } else ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        hasMediaPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            results[Manifest.permission.READ_MEDIA_AUDIO] == true || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else results[Manifest.permission.READ_EXTERNAL_STORAGE] == true || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (hasMediaPermission) {
            VyroPlayerHost.scanDeviceAudio(context)
            scope.launch { VyroVideoLibrary.scanDeviceVideos(context) }
        }
    }

    val googleSignInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        VyroCloudManager.handleSignInResult(context, result.data) {
            scope.launch { VyroCloudManager.refreshCloudFiles(context) }
        }
    }

    val recoverableAuthLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        VyroCloudManager.clearRecoverableIntent()
        scope.launch { VyroCloudManager.refreshCloudFiles(context) }
    }

    val localBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                val json = VyroPrefs.exportBackupJson(context)
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                Toast.makeText(context, if (isAr) "تم حفظ النسخة الاحتياطية بنجاح ✓" else "Local backup saved ✓", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, if (isAr) "تعذّر حفظ النسخة الاحتياطية" else "Backup failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val localRestoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: "{}"
                VyroPrefs.importBackupJson(context, json)
                wallpaper = VyroPrefs.getWallpaper(context)
                widgetStyle = VyroPrefs.getWidgetStyle(context)
                favorites = VyroPrefs.getFavorites(context)
                hiddenIds = VyroPrefs.getHiddenIds(context)
                playlists = VyroPrefs.getPlaylists(context)
                VyroWidgetProvider.updateAllWidgets(context)
                Toast.makeText(context, if (isAr) "تمت استعادة بياناتك بنجاح ✓" else "Backup restored ✓", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, if (isAr) "ملف النسخة غير صالح" else "Invalid backup file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(cloudState.recoverableAuthIntent) {
        cloudState.recoverableAuthIntent?.let { recoverableAuthLauncher.launch(it) }
    }

    // Silent Auto-Check for Updates on Launch (from PDF requirement #199!)
    LaunchedEffect(Unit) {
        VyroUpdater.checkForUpdate(context).onSuccess { info ->
            if (info.isNewer) {
                availableUpdate = info
                VyroUpdateNotifier.notifyIfNewUpdate(context, info, isAr)
            }
        }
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
        } else permissionLauncher.launch(requiredPermissions)
    }

    BackHandler(enabled = true) {
        when {
            confirmAction != null -> confirmAction = null
            infoPopup != null -> infoPopup = null
            showFounderWelcome -> showFounderWelcome = false
            showFounderVault -> showFounderVault = false
            showWelcome -> { showWelcome = false; VyroPrefs.markWelcomeSeen(context) }
            cutterTrack != null -> cutterTrack = null
            lyricsTrack != null -> lyricsTrack = null
            showSoundStudio -> showSoundStudio = false
            showUpNextSheet -> showUpNextSheet = false
            showCarMode -> showCarMode = false
            showSettings -> showSettings = false
            activeVideo != null -> activeVideo = null
            showFullPlayer -> showFullPlayer = false
            showSearchBar -> { showSearchBar = false; searchQuery = "" }
            librarySubGroup != null -> librarySubGroup = null
            libraryFilter != LibraryFilter.ALL && selectedTab == VyroTab.MUSIC -> libraryFilter = LibraryFilter.ALL
            selectedTab != VyroTab.MUSIC -> selectedTab = VyroTab.MUSIC
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) onExitApp()
                else {
                    lastBackPressMs = now
                    Toast.makeText(context, if (isAr) "اضغط رجوع مرة أخرى للخروج من VYRO" else "Press back again to exit VYRO", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Box(modifier = Modifier.fillMaxSize()) {
            VyroWallpaperBackdrop(wallpaper = wallpaper, accentColor = accentColor, secondaryColor = secondaryColor)

            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                // ======================================================
                // EXACT TOP HEADER FROM SHOWCASE BOARD SCREEN 1
                // ======================================================
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "VYRO",
                            color = if (isFounderGold) VyroColors.GoldSoft else Color.White,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 2.5.sp
                        )
                        if (isFounder) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(VyroColors.GradientRoyalGold)
                                    .border(1.dp, Color(0x88FFFFFF), RoundedCornerShape(14.dp))
                                    .clickable { showFounderVault = true }
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.WorkspacePremium, contentDescription = "Founder", tint = Color(0xFF0A0803), modifier = Modifier.size(14.dp))
                                Text(
                                    text = if (isAr) "المطور" else "FOUNDER",
                                    color = Color(0xFF0A0803),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (isFounderHud) {
                            FounderLiveFpsPill()
                        }
                        IconButton(onClick = { showSearchBar = !showSearchBar; if (!showSearchBar) searchQuery = "" }) {
                            Icon(if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search, contentDescription = if (isAr) "بحث" else "Search", tint = Color.White)
                        }
                        Box {
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Rounded.Settings, contentDescription = if (isAr) "الإعدادات" else "Settings", tint = Color.White)
                            }
                            if (availableUpdate != null) {
                                Box(
                                    modifier = Modifier.align(Alignment.TopEnd).padding(9.dp).size(9.dp).clip(CircleShape).background(VyroColors.Accent)
                                )
                            }
                        }
                    }
                }

                // Expandable Sleek Search Field
                AnimatedVisibility(visible = showSearchBar) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                        placeholder = { Text(if (isAr) "ابحث في الموسيقى والفيديو..." else "Search songs, artists, videos...", color = VyroColors.TextSecondary, fontSize = 14.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = VyroColors.TextSecondary) },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = VyroColors.Primary, unfocusedBorderColor = VyroColors.Hairline,
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedContainerColor = VyroColors.Surface, unfocusedContainerColor = VyroColors.Surface
                        )
                    )
                }

                if (!hasMediaPermission) {
                    VyroTonalCard(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                        onClick = { permissionLauncher.launch(requiredPermissions) }
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = VyroColors.Accent)
                            Text(
                                if (isAr) "اضغط هنا لمنح صلاحية الوصول للموسيقى والفيديوهات على هاتفك." else "Tap to allow access to Music & Videos on your device.",
                                color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Subtle Update Available Banner (when detected automatically on startup!)
                availableUpdate?.let { upd ->
                    VyroTonalCard(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                        containerColor = VyroColors.Primary.copy(alpha = 0.22f),
                        onClick = { showSettings = true }
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(20.dp))
                                Text(if (isAr) "تحديث جديد متاح (${upd.latestTag}) — اضغط للتثبيت" else "Update available (${upd.latestTag}) — Tap to install", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            IconButton(onClick = { availableUpdate = null }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = VyroColors.TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                // Active Tab Screen
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        VyroTab.MUSIC -> VyroHomeMusicScreen(
                            context = context,
                            isAr = isAr,
                            tracks = visibleTracks,
                            currentTrack = currentTrack,
                            isFounderGold = isFounderGold,
                            isFounderAura = isFounderAura,
                            favorites = favorites,
                            playlists = playlists,
                            statsRefresh = statsRefresh,
                            searchQuery = searchQuery,
                            filter = libraryFilter,
                            sort = librarySort,
                            selectedSubGroup = librarySubGroup,
                            onSelectFilter = { libraryFilter = it; librarySubGroup = null },
                            onSelectSort = { librarySort = it; VyroPrefs.setLibrarySort(context, it) },
                            onSelectSubGroup = { librarySubGroup = it },
                            onToggleFavorite = { id ->
                                val next = if (id in favorites) favorites - id else favorites + id
                                favorites = next; VyroPrefs.saveFavorites(context, next)
                            },
                            onHideTrack = { id ->
                                val next = hiddenIds + id
                                hiddenIds = next; VyroPrefs.saveHiddenIds(context, next)
                                Toast.makeText(context, if (isAr) "تم إخفاء الأغنية (تقدر ترجعها من الإعدادات)" else "Song hidden (restore in Settings)", Toast.LENGTH_SHORT).show()
                            },
                            onCreatePlaylist = { name ->
                                val next = playlists + VyroPlaylist("pl_${System.currentTimeMillis()}", name, emptyList())
                                playlists = next; VyroPrefs.savePlaylists(context, next)
                            },
                            onAddTrackToPlaylist = { plId, trackId ->
                                val next = playlists.map { if (it.id == plId && trackId !in it.trackIds) it.copy(trackIds = it.trackIds + trackId) else it }
                                playlists = next; VyroPrefs.savePlaylists(context, next)
                            },
                            onUploadToCloud = { track ->
                                selectedTab = VyroTab.CLOUD
                                scope.launch { VyroCloudManager.uploadAudioTrack(context, track) }
                            },
                            onDeletePlaylist = { pl ->
                                confirmAction = Triple(
                                    if (isAr) "حذف قائمة التشغيل" else "Delete Playlist",
                                    if (isAr) "هل تريد حذف قائمة «${pl.name}»؟" else "Delete playlist '${pl.name}'?",
                                    {
                                        val next = playlists.filterNot { it.id == pl.id }
                                        playlists = next; VyroPrefs.savePlaylists(context, next)
                                    }
                                )
                            },
                            onOpenLyrics = { lyricsTrack = it },
                            onOpenCutter = { cutterTrack = it }
                        )

                        VyroTab.VIDEOS -> VyroVideosScreen(
                            context = context,
                            isAr = isAr,
                            searchQuery = searchQuery,
                            onOpenVideo = { activeVideo = it },
                            onPlayBackgroundAudio = { video ->
                                VyroPlayerHost.playVideoAsBackgroundAudio(context, video)
                                Toast.makeText(context, if (isAr) "جاري تشغيل صوت الفيديو في الخلفية" else "Playing video audio in background", Toast.LENGTH_SHORT).show()
                            },
                            onShowInfo = { t, d -> infoPopup = t to d }
                        )

                        VyroTab.CLOUD -> VyroCloudScreen(
                            context = context,
                            isAr = isAr,
                            localTracks = visibleTracks,
                            isFounder = isFounder,
                            isFounderGold = isFounderGold,
                            onSignInClick = { googleSignInLauncher.launch(VyroCloudManager.getSignInClient(context).signInIntent) },
                            onOpenFounderVault = { showFounderVault = true },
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

                        VyroTab.DEVICES -> SmartBluetoothHubTab(
                            context = context,
                            isAr = isAr,
                            accent = accentColor,
                            onOpenCarMode = {
                                if (currentTrack == null && visibleTracks.isNotEmpty()) {
                                    VyroPlayerHost.playTrack(context, visibleTracks.first(), visibleTracks)
                                }
                                if (currentTrack != null || visibleTracks.isNotEmpty()) showCarMode = true
                            },
                            onConfirmReset = { title, msg, action -> confirmAction = Triple(title, msg, action) },
                            onShowInfo = { t, d -> infoPopup = t to d }
                        )
                    }
                }
            }

            // Bottom Mini-Player + Floating 4-Tab Nav Bar with 100% solid OLED floor behind system nav bar
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.28f to Color(0xE605060A),
                            0.60f to VyroColors.Background,
                            1.00f to VyroColors.Background
                        )
                    )
            ) {
                if (currentTrack != null) {
                    VyroMiniPlayerBar(
                        track = currentTrack!!,
                        isPlaying = isPlaying,
                        isFounderGold = isFounderGold,
                        onClick = { showFullPlayer = true },
                        onTogglePlay = { VyroPlayerHost.smartTogglePlay(context) },
                        onOpenQueue = { showUpNextSheet = true }
                    )
                }
                VyroFloatingNavBar(
                    selectedTab = selectedTab,
                    isAr = isAr,
                    isFounderGold = isFounderGold,
                    onSelect = { selectedTab = it; librarySubGroup = null }
                )
            }

            // Exact Screen 2: Now Playing Full-Screen Overlay
            AnimatedVisibility(
                visible = showFullPlayer && currentTrack != null,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                currentTrack?.let { track ->
                    VyroNowPlayingOverlay(
                        context = context,
                        isAr = isAr,
                        track = track,
                        isFavorite = track.id in favorites,
                        onToggleFavorite = {
                            val next = if (track.id in favorites) favorites - track.id else favorites + track.id
                            favorites = next; VyroPrefs.saveFavorites(context, next)
                        },
                        onOpenSoundStudio = { showSoundStudio = true },
                        onOpenLyrics = { lyricsTrack = track },
                        onOpenVideos = { showFullPlayer = false; selectedTab = VyroTab.VIDEOS },
                        onOpenUpNext = { showUpNextSheet = true },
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

            // Settings Full-Screen Overlay (via Gear icon in top bar)
            AnimatedVisibility(
                visible = showSettings,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                VyroSettingsOverlay(
                    context = context,
                    isAr = isAr,
                    wallpaper = wallpaper,
                    widgetStyle = widgetStyle,
                    hiddenCount = hiddenIds.size,
                    statsRefresh = statsRefresh,
                    preFetchedUpdate = availableUpdate,
                    isFounder = isFounder,
                    onOpenFounderVault = { showSettings = false; showFounderVault = true },
                    onToggleLanguage = { ar -> isAr = ar; VyroPrefs.setArabic(context, ar) },
                    onSelectWallpaper = { wallpaper = it; VyroPrefs.setWallpaper(context, it) },
                    onRequestResetWallpaper = {
                        confirmAction = Triple(
                            if (isAr) "إعادة ضبط الخلفية" else "Reset Appearance",
                            if (isAr) "هل أنت متأكد من إعادة الخلفية للوضع الافتراضي؟" else "Reset wallpaper to default OLED?",
                            { VyroPrefs.resetThemeToDefault(context); wallpaper = VyroPrefs.getWallpaper(context) }
                        )
                    },
                    onSelectWidget = { widgetStyle = it; VyroPrefs.setWidgetStyle(context, it); VyroWidgetProvider.updateAllWidgets(context) },
                    onRequestResetWidget = {
                        confirmAction = Triple(
                            if (isAr) "إعادة ضبط الويدجت" else "Reset Widget",
                            if (isAr) "هل أنت متأكد من إعادة تصميم الويدجت للافتراضي؟" else "Reset widget style to default?",
                            { VyroPrefs.resetWidgetToDefault(context); widgetStyle = VyroPrefs.getWidgetStyle(context); VyroWidgetProvider.updateAllWidgets(context) }
                        )
                    },
                    onRestoreAllHidden = {
                        hiddenIds = emptySet(); VyroPrefs.saveHiddenIds(context, emptySet())
                        Toast.makeText(context, if (isAr) "تم إظهار كل الأغاني المخفية" else "All hidden songs restored", Toast.LENGTH_SHORT).show()
                    },
                    onLocalBackup = { localBackupLauncher.launch("vyro_music_backup.json") },
                    onLocalRestore = { localRestoreLauncher.launch(arrayOf("application/json", "*/*")) },
                    onOpenSoundStudio = { showSoundStudio = true },
                    onOpenCarMode = {
                        showSettings = false
                        if (currentTrack == null && visibleTracks.isNotEmpty()) VyroPlayerHost.playTrack(context, visibleTracks.first(), visibleTracks)
                        if (currentTrack != null || visibleTracks.isNotEmpty()) showCarMode = true
                    },
                    onShowInfo = { t, d -> infoPopup = t to d },
                    onClose = { showSettings = false }
                )
            }

            // Up Next Queue Sheet (tapped from "Up Next • X tracks v" in Now Playing or Mini-Player)
            if (showUpNextSheet) {
                VyroUpNextSheet(
                    context = context,
                    isAr = isAr,
                    queue = queue,
                    currentTrackId = currentTrack?.id,
                    onDismiss = { showUpNextSheet = false }
                )
            }

            // Unified TITAN Sound Studio Sheet
            if (showSoundStudio) {
                VyroSoundStudioSheet(
                    context = context,
                    isAr = isAr,
                    onConfirmReset = { title, msg, action -> confirmAction = Triple(title, msg, action) },
                    onDismiss = { showSoundStudio = false },
                    onShowInfo = { t, d -> infoPopup = t to d }
                )
            }

            // Car Mode Overlay
            if (showCarMode && currentTrack != null) {
                CarModeOverlay(context = context, isAr = isAr, track = currentTrack!!, isPlaying = isPlaying, accent = accentColor, onClose = { showCarMode = false })
            }

            // LRCLIB Dynamic Synced Karaoke Lyrics
            lyricsTrack?.let { tr ->
                DynamicSyncedLyricsOverlay(
                    track = tr, accent = accentColor, isAr = isAr,
                    onSeekTo = { VyroPlayerHost.seekTo(it) },
                    onShowInfo = { t, d -> infoPopup = t to d },
                    onClose = { lyricsTrack = null }
                )
            }

            // Ringtone & Audio Cutter Dialog
            cutterTrack?.let { tr ->
                RingtoneCutterDialog(
                    track = tr, isAr = isAr,
                    onPreviewStart = { startMs -> VyroPlayerHost.playTrack(context, tr, visibleTracks, seekToMs = startMs) },
                    onSaved = { VyroPlayerHost.scanDeviceAudio(context, force = true) },
                    onShowInfo = { t, d -> infoPopup = t to d },
                    onDismiss = { cutterTrack = null }
                )
            }

            // Exact Screen 3: Cinema Video Player
            activeVideo?.let { video ->
                VyroVideoPlayerOverlay(
                    video = video, isAr = isAr,
                    onClose = { activeVideo = null },
                    onHandOffToBackgroundAudio = { vid, pos -> activeVideo = null; VyroPlayerHost.playVideoAsBackgroundAudio(context, vid, pos) }
                )
            }

            // Exact Screen 5: Welcome to VYRO 6.0
            if (showWelcome) {
                WelcomeVyro60Dialog(isAr = isAr, onDismiss = { showWelcome = false; VyroPrefs.markWelcomeSeen(context) })
            }

            // Exclusive Creator Vault Overlay (Strictly locked to mohmed.tarek2025@gmail.com)
            AnimatedVisibility(
                visible = showFounderVault && isFounder,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                VyroFounderVaultOverlay(
                    context = context,
                    isAr = isAr,
                    tracksCount = visibleTracks.size,
                    goldEnabled = founderGoldPref,
                    hudEnabled = founderHudPref,
                    auraEnabled = founderAuraPref,
                    onToggleGold = { founderGoldPref = it; VyroPrefs.setFounderGoldEnabled(context, it) },
                    onToggleHud = { founderHudPref = it; VyroPrefs.setFounderHudEnabled(context, it) },
                    onToggleAura = { founderAuraPref = it; VyroPrefs.setFounderAuraEnabled(context, it) },
                    onClose = { showFounderVault = false }
                )
            }

            if (showFounderWelcome && isFounder) {
                FounderWelcomeDialog(
                    isAr = isAr,
                    onOpenVault = { showFounderWelcome = false; showFounderVault = true },
                    onDismiss = { showFounderWelcome = false }
                )
            }

            // (i) Explanation Popup
            infoPopup?.let { (t, d) -> VyroInfoDialog(title = t, description = d, isAr = isAr, onDismiss = { infoPopup = null }) }

            // Reset Confirmation Dialog (PDF requirement #175!)
            confirmAction?.let { (t, m, act) ->
                VyroConfirmDialog(title = t, message = m, isAr = isAr, onConfirm = act, onDismiss = { confirmAction = null })
            }
        }
    }
}

// ============================================================
// EXACT SCREEN 1: HOME MUSIC LIBRARY (Hero Banner + Recently Played Cards + Songs)
// ============================================================
@Composable
private fun VyroHomeMusicScreen(
    context: Context,
    isAr: Boolean,
    tracks: List<AudioTrack>,
    currentTrack: AudioTrack?,
    isFounderGold: Boolean = false,
    isFounderAura: Boolean = false,
    favorites: Set<Long>,
    playlists: List<VyroPlaylist>,
    statsRefresh: Int,
    searchQuery: String,
    filter: LibraryFilter,
    sort: LibrarySort,
    selectedSubGroup: String?,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSelectSort: (LibrarySort) -> Unit,
    onSelectSubGroup: (String?) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onHideTrack: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddTrackToPlaylist: (String, Long) -> Unit,
    onUploadToCloud: (AudioTrack) -> Unit,
    onDeletePlaylist: (VyroPlaylist) -> Unit,
    onOpenLyrics: (AudioTrack) -> Unit,
    onOpenCutter: (AudioTrack) -> Unit
) {
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var trackForMenu by remember { mutableStateOf<AudioTrack?>(null) }
    var trackForInfo by remember { mutableStateOf<AudioTrack?>(null) }
    val listState = rememberLazyListState()
    val groupedFolders = remember(tracks) { tracks.groupBy { it.folderName }.entries.sortedByDescending { it.value.size } }
    val groupedArtists = remember(tracks) { tracks.groupBy { it.artist }.entries.sortedByDescending { it.value.size } }

    val recentIds = remember(statsRefresh) { VyroPrefs.getRecentIds(context) }
    val playCounts = remember(statsRefresh) { VyroPrefs.getPlayCounts(context) }
    val validTrackIds = remember(tracks) { tracks.map { it.id }.toSet() }
    val activeFavCount = remember(favorites, validTrackIds) { favorites.count { it in validTrackIds } }
    val activeRecentCount = remember(recentIds, validTrackIds) { recentIds.count { it in validTrackIds } }
    val activeTopCount = remember(playCounts, validTrackIds) { playCounts.count { (id, cnt) -> cnt > 0 && id in validTrackIds } }

    val displayedTracks = remember(tracks, filter, sort, searchQuery, favorites, playlists, selectedSubGroup, recentIds, playCounts) {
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
        val filtered = if (searchQuery.isBlank()) base else base.filter {
            it.title.contains(searchQuery, ignoreCase = true) || it.artist.contains(searchQuery, ignoreCase = true)
        }
        if (filter == LibraryFilter.RECENT || filter == LibraryFilter.TOP_PLAYED) {
            filtered
        } else {
            when (sort) {
                LibrarySort.TITLE -> filtered.sortedBy { it.title.lowercase(Locale.ROOT) }
                LibrarySort.ARTIST -> filtered.sortedBy { it.artist.lowercase(Locale.ROOT) }
                LibrarySort.DURATION -> filtered.sortedByDescending { it.durationMs }
                LibrarySort.NEWEST -> filtered.sortedByDescending { it.dateAdded }
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 172.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. COMPACT VIVID HERO BANNER (126dp — bright electric wave, immediate tracks below!)
        if (searchQuery.isBlank() && filter == LibraryFilter.ALL && selectedSubGroup == null) {
            item(key = "hero_banner", contentType = "hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(126.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .border(if (isFounderGold) 1.5.dp else 1.dp, if (isFounderGold) Color(0x99FFD700) else Color(0x3D965CFF), RoundedCornerShape(22.dp))
                        .clickable {
                            if (tracks.isNotEmpty()) VyroPlayerHost.playTrack(context, tracks.random(), tracks.shuffled())
                        }
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.hero_vyro_wave),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier.fillMaxSize().background(
                            Brush.horizontalGradient(listOf(Color(0x8805060A), Color(0x1A05060A)))
                        )
                    )
                    if (isFounderAura) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(12.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xB8090704))
                                .border(0.8.dp, VyroColors.Gold, RoundedCornerShape(10.dp))
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (isAr) "نسخة المطور الملكية • محمد طارق" else "FOUNDER EDITION • MOHAMED TAREK",
                                color = VyroColors.GoldSoft,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (isAr) "موسيقاك • عالمك" else "Your Music • Your World",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = if (isAr) "استمع • استكشف • استمتع" else "Play • Explore • Enjoy",
                            color = Color(0xFFE6E8F5),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(14.dp)
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color.White, Color(0xFFE9DDFF)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = if (isAr) "تشغيل عشوائي" else "Shuffle Play", tint = Color(0xFF0A0618), modifier = Modifier.size(28.dp))
                    }
                }
            }

            // 2. ONE UNIFIED VIBRANT COLLECTIONS ROW (ZERO DUPLICATE FILTER PILLS BELOW!)
            item(key = "smart_cards", contentType = "smart_cards") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isAr) "مكتبتك السريعة" else "Quick Collections",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            SmartCarouselCard(
                                title = if (isAr) "المفضلة" else "Favorites",
                                countText = "$activeFavCount ${if (isAr) "أغنية" else "Songs"}",
                                icon = Icons.Rounded.Favorite,
                                colors = listOf(Color(0xFFA855F7), Color(0xFF7C3AED), Color(0xFF4C1D95)),
                                onClick = { onSelectFilter(LibraryFilter.FAVORITES) }
                            )
                        }
                        item {
                            SmartCarouselCard(
                                title = if (isAr) "الأخيرة" else "Recent",
                                countText = "$activeRecentCount ${if (isAr) "أغنية" else "Songs"}",
                                icon = Icons.Rounded.History,
                                colors = listOf(Color(0xFF00E5FF), Color(0xFF0284C7), Color(0xFF0C4A6E)),
                                onClick = { onSelectFilter(LibraryFilter.RECENT) }
                            )
                        }
                        item {
                            SmartCarouselCard(
                                title = if (isAr) "الأكثر تشغيلاً" else "Most Played",
                                countText = "$activeTopCount ${if (isAr) "أغنية" else "Songs"}",
                                icon = Icons.Rounded.LocalFireDepartment,
                                colors = listOf(Color(0xFFFFB703), Color(0xFFFB5607), Color(0xFF9A2A0A)),
                                onClick = { onSelectFilter(LibraryFilter.TOP_PLAYED) }
                            )
                        }
                        item {
                            SmartCarouselCard(
                                title = if (isAr) "القوائم" else "Playlists",
                                countText = "${playlists.size} ${if (isAr) "قائمة" else "Lists"}",
                                icon = Icons.Rounded.QueueMusic,
                                colors = listOf(Color(0xFF14E89B), Color(0xFF059669), Color(0xFF064E3B)),
                                onClick = { onSelectFilter(LibraryFilter.PLAYLISTS) }
                            )
                        }
                        item {
                            SmartCarouselCard(
                                title = if (isAr) "المجلدات" else "Folders",
                                countText = "${groupedFolders.size} ${if (isAr) "مجلد" else "Folders"}",
                                icon = Icons.Rounded.Folder,
                                colors = listOf(Color(0xFF6366F1), Color(0xFF4338CA), Color(0xFF1E1B4B)),
                                onClick = { onSelectFilter(LibraryFilter.FOLDERS) }
                            )
                        }
                        item {
                            SmartCarouselCard(
                                title = if (isAr) "الفنانون" else "Artists",
                                countText = "${groupedArtists.size} ${if (isAr) "فنان" else "Artists"}",
                                icon = Icons.Rounded.Person,
                                colors = listOf(Color(0xFFFF3878), Color(0xFFDB2777), Color(0xFF701A45)),
                                onClick = { onSelectFilter(LibraryFilter.ARTISTS) }
                            )
                        }
                        items(playlists, key = { it.id }) { pl ->
                            SmartCarouselCard(
                                title = pl.name,
                                countText = "${pl.trackIds.size} ${if (isAr) "أغنية" else "Songs"}",
                                icon = Icons.Rounded.MusicNote,
                                colors = listOf(Color(0xFFE879F9), Color(0xFFA21CAF), Color(0xFF4A044E)),
                                onClick = { onSelectFilter(LibraryFilter.PLAYLISTS); onSelectSubGroup(pl.id) }
                            )
                        }
                    }
                }
            }
        } else if (filter != LibraryFilter.ALL) {
            // Active Section Header Bar (clean 1-tap return to All Songs!)
            item(key = "active_filter_header", contentType = "filter_header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(VyroColors.Primary.copy(alpha = 0.22f))
                            .border(1.dp, VyroColors.Primary.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                            .clickable { onSelectFilter(LibraryFilter.ALL) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (isAr) Icons.Rounded.ArrowForward else Icons.Rounded.ArrowBack,
                            contentDescription = if (isAr) "العودة للكل" else "Back to All",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(if (isAr) "الكل" else "All Songs", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = selectedSubGroup ?: filter.label(isAr),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Sub-groups for Playlists / Folders / Artists
        if (filter == LibraryFilter.PLAYLISTS && selectedSubGroup == null) {
            item {
                Button(
                    onClick = { showNewPlaylistDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null); Spacer(Modifier.width(6.dp))
                    Text(if (isAr) "إنشاء قائمة تشغيل جديدة" else "Create New Playlist", fontWeight = FontWeight.Bold)
                }
            }
            items(playlists, key = { it.id }) { pl ->
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), onClick = { onSelectSubGroup(pl.id) }) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = VyroColors.PrimarySoft)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pl.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("${pl.trackIds.size} ${if (isAr) "أغنية" else "tracks"}", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                        IconButton(onClick = { onDeletePlaylist(pl) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = VyroColors.Rose)
                        }
                    }
                }
            }
        } else if (filter == LibraryFilter.FOLDERS && selectedSubGroup == null) {
            items(groupedFolders, key = { it.key }, contentType = { "group_row" }) { (folder, list) ->
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), onClick = { onSelectSubGroup(folder) }) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = VyroColors.Secondary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(folder, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("${list.size} ${if (isAr) "أغنية" else "tracks"}", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else if (filter == LibraryFilter.ARTISTS && selectedSubGroup == null) {
            items(groupedArtists, key = { it.key }, contentType = { "group_row" }) { (artist, list) ->
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), onClick = { onSelectSubGroup(artist) }) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = VyroColors.Rose)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(artist, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("${list.size} ${if (isAr) "أغنية" else "tracks"}", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            if (selectedSubGroup != null) {
                item {
                    TextButton(onClick = { onSelectSubGroup(null) }) {
                        Icon(if (isAr) Icons.Rounded.ArrowForward else Icons.Rounded.ArrowBack, contentDescription = null, tint = VyroColors.PrimarySoft)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isAr) "رجوع" else "Back", color = VyroColors.PrimarySoft, fontWeight = FontWeight.Bold)
                    }
                }
            }

            item(key = "sort_bar", contentType = "sort_bar") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (filter == LibraryFilter.ALL && searchQuery.isBlank()) (if (isAr) "كل الأغاني" else "All Tracks") else filter.label(isAr),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "(${displayedTracks.size})",
                            color = VyroColors.PrimarySoft,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (filter != LibraryFilter.RECENT && filter != LibraryFilter.TOP_PLAYED) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(VyroColors.Surface)
                                .clickable {
                                    val entries = LibrarySort.entries
                                    val nextSort = entries[(entries.indexOf(sort) + 1) % entries.size]
                                    onSelectSort(nextSort)
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.Sort, contentDescription = if (isAr) "ترتيب" else "Sort", tint = VyroColors.PrimarySoft, modifier = Modifier.size(16.dp))
                            Text(sort.label(isAr), color = VyroColors.PrimarySoft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (displayedTracks.isEmpty()) {
                item(key = "empty_tracks", contentType = "empty_state") {
                    VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = VyroColors.TextSecondary, modifier = Modifier.size(32.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) (if (isAr) "لا توجد نتائج مطابقة للبحث" else "No matching tracks found")
                                else (if (isAr) "لا توجد أغاني في هذا القسم بعد" else "No tracks in this section yet"),
                                color = VyroColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // High-Performance 90Hz/120Hz Borderless Songs List
            items(displayedTracks, key = { it.id }, contentType = { "track_row" }) { track ->
                SongTrackRow(
                    track = track,
                    isCurrent = currentTrack?.id == track.id,
                    isFavorite = track.id in favorites,
                    onClick = { VyroPlayerHost.playTrack(context, track, displayedTracks) },
                    onToggleFavorite = { onToggleFavorite(track.id) },
                    onOpenMenu = { trackForMenu = track }
                )
            }
        }
    }

    if (showNewPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false }, containerColor = VyroColors.Surface, shape = RoundedCornerShape(24.dp),
            title = { Text(if (isAr) "قائمة تشغيل جديدة" else "New Playlist", color = Color.White) },
            text = { OutlinedTextField(value = newPlaylistName, onValueChange = { newPlaylistName = it }, placeholder = { Text(if (isAr) "اسم القائمة..." else "Playlist name...") }, singleLine = true) },
            confirmButton = { Button(onClick = { if (newPlaylistName.isNotBlank()) { onCreatePlaylist(newPlaylistName.trim()); newPlaylistName = ""; showNewPlaylistDialog = false } }) { Text(if (isAr) "إنشاء" else "Create") } },
            dismissButton = { TextButton(onClick = { showNewPlaylistDialog = false }) { Text(if (isAr) "إلغاء" else "Cancel") } }
        )
    }

    trackForMenu?.let { track ->
        AlertDialog(
            onDismissRequest = { trackForMenu = null }, containerColor = VyroColors.Surface, shape = RoundedCornerShape(24.dp),
            title = { Text(track.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuActionBtn(Icons.Rounded.QueuePlayNext, if (isAr) "تشغيل تالياً في القائمة" else "Play Next", VyroColors.PrimarySoft) {
                        VyroPlayerHost.addToQueueNext(track)
                        trackForMenu = null
                        Toast.makeText(context, if (isAr) "تمت الإضافة للتالي" else "Added to Play Next", Toast.LENGTH_SHORT).show()
                    }
                    MenuActionBtn(Icons.Rounded.ContentCut, if (isAr) "قص وتعيين كنغمة رنين" else "Ringtone Cutter", VyroColors.Accent) { trackForMenu = null; onOpenCutter(track) }
                    MenuActionBtn(Icons.Rounded.Lyrics, if (isAr) "كلمات متزامنة (كاريوكي)" else "Synced Karaoke Lyrics", VyroColors.PrimarySoft) { trackForMenu = null; onOpenLyrics(track) }
                    MenuActionBtn(Icons.Rounded.CloudUpload, if (isAr) "رفع إلى سحابة Google Drive" else "Upload to Google Drive", VyroColors.Secondary) { trackForMenu = null; onUploadToCloud(track) }
                    MenuActionBtn(Icons.Rounded.Share, if (isAr) "مشاركة الملف الصوتي" else "Share Audio File", VyroColors.Emerald) {
                        trackForMenu = null
                        runCatching {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "audio/*"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(track.uriString))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, track.title))
                        }
                    }
                    MenuActionBtn(Icons.Rounded.Info, if (isAr) "معلومات الملف" else "File Details", VyroColors.TextSecondary) { trackForMenu = null; trackForInfo = track }
                    MenuActionBtn(Icons.Rounded.VisibilityOff, if (isAr) "إخفاء الأغنية من المكتبة" else "Hide from Library", VyroColors.Rose) { trackForMenu = null; onHideTrack(track.id) }
                    if (playlists.isNotEmpty()) {
                        Text(if (isAr) "إضافة إلى قائمة تشغيل:" else "Add to Playlist:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        playlists.forEach { pl ->
                            TextButton(onClick = { onAddTrackToPlaylist(pl.id, track.id); trackForMenu = null; Toast.makeText(context, "+ ${pl.name}", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) {
                                Text("+ ${pl.name}", color = VyroColors.PrimarySoft)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { trackForMenu = null }) { Text(if (isAr) "إغلاق" else "Close") } }
        )
    }

    trackForInfo?.let { t ->
        val ext = t.filePath?.substringAfterLast('.', "")?.uppercase(Locale.US)?.ifBlank { "AUDIO" } ?: "AUDIO"
        AlertDialog(
            onDismissRequest = { trackForInfo = null },
            containerColor = VyroColors.Surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text(if (isAr) "معلومات الملف" else "File Details", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${if (isAr) "العنوان:" else "Title:"} ${t.title}", color = Color.White, fontSize = 13.sp)
                    Text("${if (isAr) "الفنان:" else "Artist:"} ${t.artist}", color = VyroColors.TextSecondary, fontSize = 13.sp)
                    Text("${if (isAr) "الألبوم:" else "Album:"} ${t.album}", color = VyroColors.TextSecondary, fontSize = 13.sp)
                    Text("${if (isAr) "المدة:" else "Duration:"} ${formatDuration(t.durationMs)}", color = VyroColors.TextSecondary, fontSize = 13.sp)
                    Text("${if (isAr) "الحجم والصيغة:" else "Size & Format:"} ${formatFileSize(t.sizeBytes)} • $ext", color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("${if (isAr) "المجلد:" else "Folder:"} ${t.folderName}", color = VyroColors.TextSecondary, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { trackForInfo = null }) { Text(if (isAr) "إغلاق" else "Close", color = VyroColors.PrimarySoft) } }
        )
    }
}

private val SongRowShape = RoundedCornerShape(16.dp)
private val SongRowActiveBg = VyroColors.Primary.copy(alpha = 0.22f)
private val UnfavIconTint = VyroColors.TextSecondary.copy(alpha = 0.65f)

@Composable
private fun SongTrackRow(
    track: AudioTrack,
    isCurrent: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit
) {
    val subtitle = remember(track.id, track.artist, track.durationMs) {
        "${track.artist} • ${formatDuration(track.durationMs)}"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SongRowShape)
            .background(if (isCurrent) SongRowActiveBg else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TrackArtworkImage(
            track = track,
            modifier = Modifier.size(52.dp),
            cornerRadius = 13.dp,
            iconSize = 22.dp,
            highRes = false
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = track.title,
                color = if (isCurrent) VyroColors.PrimarySoft else Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = VyroColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Favorite",
                tint = if (isFavorite) VyroColors.Rose else UnfavIconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        IconButton(onClick = onOpenMenu) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = "Options",
                tint = VyroColors.TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun SmartCarouselCard(title: String, countText: String, icon: ImageVector, colors: List<Color>, onClick: () -> Unit) {
    Column(modifier = Modifier.width(86.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(colors))
                .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0x2EFFFFFF)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }
        Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(countText, color = VyroColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun MenuActionBtn(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ============================================================
// MINI PLAYER BAR (Exact Screen 1 — Docked Above Floating Nav Bar)
// ============================================================
@Composable
private fun VyroMiniPlayerBar(
    track: AudioTrack,
    isPlaying: Boolean,
    isFounderGold: Boolean = false,
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val activeBorder = when {
        isFounderGold -> Color(0x88FFD700)
        isPlaying -> Color(0x45965CFF)
        else -> VyroColors.Hairline
    }
    val tightTextStyle = remember {
        TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(VyroColors.Surface)
            .border(1.dp, activeBorder, RoundedCornerShape(15.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TrackArtworkImage(track = track, modifier = Modifier.size(36.dp), cornerRadius = 9.dp, iconSize = 18.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                Text(
                    text = track.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = tightTextStyle
                )
                Text(
                    text = track.artist,
                    color = VyroColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = tightTextStyle
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = if (isFounderGold) VyroColors.GoldSoft else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenQueue),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.QueueMusic,
                    contentDescription = "Up Next",
                    tint = if (isFounderGold) VyroColors.Gold else VyroColors.PrimarySoft,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        MiniPlayerProgressLine(fallbackDurationMs = track.durationMs, isFounderGold = isFounderGold)
    }
}

@Composable
private fun MiniPlayerProgressLine(fallbackDurationMs: Long, isFounderGold: Boolean = false) {
    val pos by VyroPlayerHost.positionMs.collectAsState()
    val dur by VyroPlayerHost.durationMs.collectAsState()
    val safeDur = dur.coerceAtLeast(fallbackDurationMs).coerceAtLeast(1L)
    val ratio = (pos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = Modifier.fillMaxWidth().height(2.5.dp).background(Color(0x26FFFFFF))) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(ratio)
                    .fillMaxHeight()
                    .background(if (isFounderGold) VyroColors.GradientRoyalGold else VyroColors.GradientVioletCyan)
            )
        }
    }
}

// ============================================================
// EXACT SCREEN 2: NOW PLAYING OVERLAY
// - 100% Opaque #090A0F + Soft Artwork Glow
// - Gallery HorizontalPager + Swipe-Down to Close
// - Strictly LTR Violet/Cyan Progress + Large #1E2128 Play Circle
// - Exact 4-Tile Row: EQ | 8D | Lyrics | Video
// - Exact Bottom "Up Next • X tracks v" Bar
// ============================================================
@Composable
private fun VyroNowPlayingOverlay(
    context: Context,
    isAr: Boolean,
    track: AudioTrack,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenSoundStudio: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenUpNext: () -> Unit,
    onOpenCutter: () -> Unit,
    onOpenCarMode: () -> Unit,
    onUploadToCloud: () -> Unit,
    onClose: () -> Unit
) {
    val queue by VyroPlayerHost.queue.collectAsState()
    val currentIndex by VyroPlayerHost.currentIndex.collectAsState()
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()
    val shuffle by VyroPlayerHost.shuffleEnabled.collectAsState()
    val repeat by VyroPlayerHost.repeatMode.collectAsState()
    val accent by VyroPlayerHost.accentColor.collectAsState()
    val secondary by VyroPlayerHost.secondaryColor.collectAsState()
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()

    val effectiveQueue = remember(queue, track) { if (queue.isNotEmpty()) queue else listOf(track) }
    val safeIndex = currentIndex.coerceIn(0, (effectiveQueue.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeIndex, pageCount = { effectiveQueue.size })

    LaunchedEffect(safeIndex, effectiveQueue.size) {
        if (pagerState.currentPage != safeIndex && safeIndex < effectiveQueue.size) pagerState.animateScrollToPage(safeIndex)
    }
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != safeIndex && pagerState.settledPage in effectiveQueue.indices) VyroPlayerHost.jumpToQueueIndex(context, pagerState.settledPage)
    }

    var dragOffsetY by remember { mutableStateOf(0f) }
    var showOverflow by remember { mutableStateOf(false) }
    val is8DActive = remember(dspVer) { VyroDspController.spatial8DEnabled }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffsetY.roundToInt()) }
            .background(VyroColors.Background)
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.52f), secondary.copy(alpha = 0.34f), VyroColors.Background)))
            .clickable(enabled = false) {}
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { if (dragOffsetY > 180f) onClose(); dragOffsetY = 0f },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { _, drag -> dragOffsetY = (dragOffsetY + drag).coerceAtLeast(0f) }
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar (exact match to Screen 2)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleFavorite) {
                        Icon(if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Favorite", tint = if (isFavorite) VyroColors.Rose else Color.White, modifier = Modifier.size(22.dp))
                    }
                    Box {
                        IconButton(onClick = { showOverflow = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More", tint = Color.White)
                        }
                        DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }, modifier = Modifier.background(VyroColors.Surface)) {
                            if (!track.isCloud) {
                                DropdownMenuItem(
                                    text = { Text(if (isAr) "قص وتعيين نغمة رنين" else "Ringtone Cutter", color = Color.White) },
                                    leadingIcon = { Icon(Icons.Rounded.ContentCut, null, tint = VyroColors.Accent) },
                                    onClick = { showOverflow = false; onOpenCutter() }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (isAr) "وضع السيارة" else "Car Mode", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.DirectionsCar, null, tint = VyroColors.Secondary) },
                                onClick = { showOverflow = false; onOpenCarMode() }
                            )
                            if (!track.isCloud) {
                                DropdownMenuItem(
                                    text = { Text(if (isAr) "رفع إلى سحابة Drive" else "Upload to Cloud", color = Color.White) },
                                    leadingIcon = { Icon(Icons.Rounded.CloudUpload, null, tint = VyroColors.PrimarySoft) },
                                    onClick = { showOverflow = false; onUploadToCloud() }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Responsive Gallery Swipeable Album Cover (adapts cleanly so buttons NEVER overlap!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp),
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
                            TrackArtworkImage(
                                track = pageTrack,
                                modifier = Modifier
                                    .sizeIn(maxWidth = 310.dp, maxHeight = 310.dp)
                                    .fillMaxHeight(0.92f)
                                    .aspectRatio(1f, matchHeightConstraintsFirst = true),
                                cornerRadius = 24.dp,
                                iconSize = 82.dp,
                                highRes = true
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Centered Title & Artist
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                Text(track.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text(track.artist, color = VyroColors.TextSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }

            Spacer(Modifier.height(10.dp))

            // Strictly LTR Seekbar + Transport Row with generous breathing room
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    NowPlayingSeekSection(fallbackDurationMs = track.durationMs)

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { VyroPlayerHost.toggleShuffle() }) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = if (shuffle) VyroColors.Primary else VyroColors.TextSecondary, modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.smartPrev(context) }) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                        Box(
                            modifier = Modifier.size(66.dp).clip(CircleShape).background(VyroColors.Surface2)
                                .border(1.dp, Color(0x28FFFFFF), CircleShape)
                                .clickable { VyroPlayerHost.smartTogglePlay(context) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(36.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.smartNext(context) }) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                        IconButton(onClick = { VyroPlayerHost.cycleRepeatMode() }) {
                            Icon(if (repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, contentDescription = "Repeat", tint = if (repeat != RepeatMode.OFF) VyroColors.Primary else VyroColors.TextSecondary, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // 4-Tile Quick Action Row: EQ | 8D | Lyrics | Video
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NowPlayingActionTile(Icons.Rounded.GraphicEq, if (isAr) "المعادل" else "EQ", false, Modifier.weight(1f), onOpenSoundStudio)
                NowPlayingActionTile(Icons.Rounded.Headphones, "8D", is8DActive, Modifier.weight(1f)) { VyroPlayerHost.set8DEnabled(context, !is8DActive) }
                NowPlayingActionTile(Icons.Rounded.Lyrics, if (isAr) "كلمات" else "Lyrics", false, Modifier.weight(1f), onOpenLyrics)
                NowPlayingActionTile(Icons.Rounded.OndemandVideo, if (isAr) "فيديو" else "Video", false, Modifier.weight(1f), onOpenVideos)
            }

            Spacer(Modifier.height(12.dp))

            // EXACT Bottom "Up Next • X tracks v" Bar from Screen 2!
            VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, containerColor = VyroColors.Surface, onClick = onOpenUpNext) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isAr) "التالي • ${effectiveQueue.size} أغنية" else "Up Next • ${effectiveQueue.size} tracks",
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                    )
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Queue", tint = VyroColors.TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun NowPlayingSeekSection(fallbackDurationMs: Long) {
    val positionMs by VyroPlayerHost.positionMs.collectAsState()
    val durationMs by VyroPlayerHost.durationMs.collectAsState()
    val safeDuration = durationMs.coerceAtLeast(fallbackDurationMs).coerceAtLeast(1L)

    Slider(
        value = positionMs.coerceIn(0L, safeDuration).toFloat(),
        onValueChange = { VyroPlayerHost.seekTo(it.toLong()) },
        valueRange = 0f..safeDuration.toFloat(),
        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = VyroColors.Primary, inactiveTrackColor = Color(0x33FFFFFF))
    )
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatDuration(positionMs), color = VyroColors.TextSecondary, fontSize = 12.sp)
        Text(formatDuration(safeDuration), color = VyroColors.TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun NowPlayingActionTile(icon: ImageVector, label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) VyroColors.Primary.copy(alpha = 0.26f) else VyroColors.Surface)
            .border(0.8.dp, if (active) VyroColors.Primary else VyroColors.Hairline, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = if (active) VyroColors.Secondary else Color.White, modifier = Modifier.size(22.dp))
        Text(label, color = if (active) Color.White else VyroColors.TextSecondary, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

// ============================================================
// UP NEXT QUEUE BOTTOM SHEET
// ============================================================
@Composable
private fun VyroUpNextSheet(
    context: Context,
    isAr: Boolean,
    queue: List<AudioTrack>,
    currentTrackId: Long?,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = VyroColors.Surface, shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp)) {
            Text(
                if (isAr) "قائمة الانتظار (${queue.size})" else "Up Next (${queue.size} tracks)",
                color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp)
            )
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(queue, key = { idx, t -> "${t.id}_$idx" }, contentType = { _, _ -> "queue_row" }) { idx, track ->
                    val active = track.id == currentTrackId
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (active) VyroColors.Primary.copy(alpha = 0.22f) else VyroColors.Surface2)
                            .clickable { VyroPlayerHost.jumpToQueueIndex(context, idx); onDismiss() }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TrackArtworkImage(track = track, modifier = Modifier.size(42.dp), cornerRadius = 10.dp, iconSize = 18.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(track.title, color = if (active) VyroColors.PrimarySoft else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.artist, color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(formatDuration(track.durationMs), color = VyroColors.TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

// ============================================================
// 4TH TAB: DEVICES (Smart Bluetooth Hub & 3D Hologram — ZERO Fake Data!)
// ============================================================
@Composable
private fun SmartBluetoothHubTab(
    context: Context,
    isAr: Boolean,
    accent: Color,
    onOpenCarMode: () -> Unit,
    onConfirmReset: (String, String, () -> Unit) -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val prefs = remember { VyroPrefs.prefs(context) }
    var hasPerms by remember { mutableStateOf(VyroBluetoothEngine.hasConnectPermission(context) && VyroBluetoothEngine.hasScanPermission(context)) }
    var btEnabled by remember { mutableStateOf(VyroBluetoothEngine.isBluetoothEnabled(context)) }
    var devices by remember { mutableStateOf(VyroBluetoothEngine.getBondedSmartDevices(context)) }
    var selectedDevice by remember { mutableStateOf(devices.firstOrNull { it.isConnected } ?: devices.firstOrNull()) }
    var airPodsInfo by remember { mutableStateOf(VyroBluetoothEngine.latestAirPodsBeacon) }
    var isScanningBle by remember { mutableStateOf(false) }
    var scanCallback by remember { mutableStateOf<ScanCallback?>(null) }
    var photoRefreshKey by remember { mutableStateOf(0) }

    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPerms = VyroBluetoothEngine.hasConnectPermission(context) && VyroBluetoothEngine.hasScanPermission(context)
        btEnabled = VyroBluetoothEngine.isBluetoothEnabled(context)
        devices = VyroBluetoothEngine.getBondedSmartDevices(context)
        selectedDevice = devices.firstOrNull { it.isConnected } ?: devices.firstOrNull()
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val addr = selectedDevice?.address
        if (uri != null && addr != null) {
            VyroBluetoothEngine.saveCustomPhoto(context, addr, uri)
            DeviceHoloImageFetcher.invalidate(addr)
            photoRefreshKey += 1
            Toast.makeText(context, if (isAr) "تم حفظ صورة جهازك بنجاح" else "Custom device photo saved", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(Unit) { onDispose { VyroBluetoothEngine.stopAirPodsBleScanner(context, scanCallback) } }

    val activeProfile = remember(selectedDevice?.address) { selectedDevice?.let { VyroBluetoothEngine.loadProfile(prefs, it.address, it.category) } }
    var profileState by remember(selectedDevice?.address) { mutableStateOf(activeProfile) }
    fun saveProf(next: BtDeviceProfile, applyNow: Boolean = false) {
        profileState = next; VyroBluetoothEngine.saveProfile(prefs, next)
        if (applyNow) VyroBluetoothEngine.applyProfileToDsp(context, next)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 195.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isAr) "الأجهزة والبلوتوث الذكي" else "Smart Devices & Bluetooth", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    VyroInfoButton(onClick = {
                        onShowInfo(
                            if (isAr) "مركز البلوتوث والهولوجرام" else "Smart Bluetooth Hub",
                            if (isAr) "يتعرف تلقائياً على سماعتك أو سيارتك المتصلة ويعرض المجسّم ثلاثي الأبعاد، نسبة البطارية، وإعدادات الصوت المخصصة لكل جهاز."
                            else "Automatically detects connected audio devices with interactive 3D hologram, AirPods battery, per-device profiles, and Car Mode."
                        )
                    })
                }
                IconButton(onClick = {
                    btEnabled = VyroBluetoothEngine.isBluetoothEnabled(context)
                    devices = VyroBluetoothEngine.getBondedSmartDevices(context)
                    selectedDevice = devices.firstOrNull { it.isConnected } ?: devices.firstOrNull()
                }) { Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = VyroColors.Secondary) }
            }
        }

        if (!hasPerms) {
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), onClick = { btPermLauncher.launch(VyroBluetoothEngine.requiredPermissions()) }) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, tint = VyroColors.Accent)
                        Text(if (isAr) "اضغط لمنح صلاحية البلوتوث لقراءة السماعات وبطارية AirPods." else "Tap to grant Bluetooth permission.", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        } else if (!btEnabled || devices.isEmpty()) {
            // Honest Radar Empty State — ZERO fake battery / fake device! (Fixes PDF #329!)
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(modifier = Modifier.size(72.dp).clip(CircleShape).background(VyroColors.Secondary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.BluetoothDisabled, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(36.dp))
                        }
                        Text(
                            if (!btEnabled) (if (isAr) "البلوتوث مغلق حالياً" else "Bluetooth is Off")
                            else (if (isAr) "لا توجد أجهزة صوتية مقترنة" else "No Paired Audio Devices"),
                            color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (isAr) "شغّل البلوتوث ووصّل سماعتك أو سيارتك ليظهر المجسّم ثلاثي الأبعاد والبطارية الحقيقية فوراً."
                            else "Turn on Bluetooth and connect your earbuds or car to unlock the live 3D hologram & real battery.",
                            color = VyroColors.TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } },
                                modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                            ) { Text(if (isAr) "فتح البلوتوث" else "Bluetooth", color = Color.White, fontWeight = FontWeight.Bold) }
                            Button(
                                onClick = onOpenCarMode,
                                modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                            ) { Text(if (isAr) "وضع السيارة" else "Car Mode", color = Color.White, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        } else {
            selectedDevice?.let { dev ->
                item {
                    DeviceHologram3DStage(
                        device = dev, airPodsInfo = airPodsInfo, accent = accent, isAr = isAr,
                        photoRefreshKey = photoRefreshKey, onPickCustomPhoto = { photoPickerLauncher.launch("image/*") }, onShowInfo = onShowInfo
                    )
                }

                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (isScanningBle) { VyroBluetoothEngine.stopAirPodsBleScanner(context, scanCallback); scanCallback = null; isScanningBle = false }
                                else {
                                    scanCallback = VyroBluetoothEngine.startAirPodsBleScanner(context) { info -> airPodsInfo = info }
                                    isScanningBle = scanCallback != null
                                    Toast.makeText(context, if (isAr) "افتح غطاء الإيربودز بجانب الموبايل لقراءة البطارية" else "Open AirPods case near phone", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (isScanningBle) VyroColors.Secondary else VyroColors.Surface2)
                        ) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = if (isScanningBle) Color.Black else VyroColors.Emerald, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isScanningBle) (if (isAr) "إيقاف المسح" else "Stop Scan") else (if (isAr) "فحص AirPods" else "AirPods Scan"), color = if (isScanningBle) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        Button(
                            onClick = { VyroBluetoothEngine.forceCarAudioMusicMode(context, profileState?.carTargetVolumePercent ?: 85); VyroPlayerHost.smartTogglePlay(context); onOpenCarMode() },
                            modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                        ) {
                            Icon(Icons.Rounded.DirectionsCar, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                            Text(if (isAr) "وضع السيارة" else "Car Mode", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }

                profileState?.let { prof ->
                    item {
                        VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(dev.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        onConfirmReset(
                                            if (isAr) "إعادة ضبط الجهاز" else "Reset Device Profile",
                                            if (isAr) "هل أنت متأكد من تصفير إعدادات ${dev.name} فقط؟" else "Reset profile for ${dev.name}?",
                                            { saveProf(BtDeviceProfile(address = dev.address), applyNow = true) }
                                        )
                                    }) { Text(if (isAr) "تصفير" else "Reset", color = VyroColors.Rose, fontSize = 12.sp) }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isAr) "تشغيل تلقائي عند الاتصال" else "Auto-play on connect", color = Color.White, fontSize = 13.sp)
                                    Switch(checked = prof.autoPlayOnConnect, onCheckedChange = { saveProf(prof.copy(autoPlayOnConnect = it)) })
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isAr) "تفعيل 8D تلقائياً لهذا الجهاز" else "Auto 8D for this device", color = Color.White, fontSize = 13.sp)
                                    Switch(checked = prof.enable8D, onCheckedChange = { saveProf(prof.copy(enable8D = it), applyNow = true) })
                                }
                                Text(if (isAr) "وضع الصوت التلقائي:" else "Auto Sound Preset:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val opts = listOf("keep" to (if (isAr) "كما هو" else "Keep")) + VyroDspController.presets.map { it.id to it.label(isAr) }
                                    items(opts) { (id, label) ->
                                        val sel = prof.eqPresetId == id
                                        Box(modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (sel) VyroColors.Primary else VyroColors.Surface2).clickable { saveProf(prof.copy(eqPresetId = id), applyNow = true) }.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                            Text(label, color = Color.White, fontSize = 12.sp)
                                        }
                                    }
                                }
                                Text(if (isAr) "وظيفة اللمس المزدوج (Double Tap):" else "Double-Tap Action:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(SmartTouchAction.entries) { act ->
                                        val sel = prof.doubleTapAction == act
                                        Box(modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (sel) VyroColors.Secondary.copy(alpha = 0.26f) else VyroColors.Surface2).clickable { saveProf(prof.copy(doubleTapAction = act)); VyroPlayerHost.executeSmartTouchAction(context, act) }.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                            Text(act.label(isAr), color = if (sel) VyroColors.Secondary else Color.White, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${if (isAr) "أجهزتك المقترنة" else "Paired Devices"} (${devices.size})", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }) {
                        Text(if (isAr) "إعدادات البلوتوث" else "System BT", color = VyroColors.PrimarySoft, fontSize = 12.sp)
                    }
                }
            }

            items(devices, key = { it.address }) { dev ->
                val sel = dev.address == selectedDevice?.address
                VyroTonalCard(modifier = Modifier.fillMaxWidth(), containerColor = if (sel) VyroColors.Primary.copy(alpha = 0.2f) else VyroColors.SurfaceTonal, onClick = { selectedDevice = dev }) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(when (dev.category) { BtDeviceCategory.CAR_AUDIO -> Icons.Rounded.DirectionsCar; BtDeviceCategory.HEADPHONES -> Icons.Rounded.Headphones; BtDeviceCategory.SPEAKER -> Icons.Rounded.Speaker; else -> Icons.Rounded.Earbuds }, contentDescription = null, tint = if (dev.isConnected) VyroColors.Emerald else VyroColors.TextSecondary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(dev.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("${dev.category.label(isAr)} • ${if (dev.isConnected) (if (isAr) "متصل" else "Connected") else (if (isAr) "مقترن" else "Paired")}" + if (dev.isConnected && dev.batteryLevel in 0..100) " • ${dev.batteryLevel}%" else "", color = if (dev.isConnected) VyroColors.Emerald else VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                        if (sel) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = VyroColors.PrimarySoft)
                    }
                }
            }
        }
    }
}

// ============================================================
// CAR MODE OVERLAY
// ============================================================
@Composable
private fun CarModeOverlay(context: Context, isAr: Boolean, track: AudioTrack, isPlaying: Boolean, accent: Color, onClose: () -> Unit) {
    BackHandler(enabled = true) { onClose() }
    Box(modifier = Modifier.fillMaxSize().background(VyroColors.Background).background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), VyroColors.Background))).pointerInput(Unit) {}.statusBarsPadding().navigationBarsPadding().padding(22.dp)) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(28.dp))
                    Text(if (isAr) "وضع السيارة" else "Car Mode", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Button(onClick = onClose, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)) {
                    Text(if (isAr) "خروج" else "Exit", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TrackArtworkImage(track = track, modifier = Modifier.size(200.dp), cornerRadius = 26.dp, iconSize = 72.dp, highRes = true)
                Text(track.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = VyroColors.TextSecondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { VyroPlayerHost.smartPrev(context) }, modifier = Modifier.size(76.dp).clip(CircleShape).background(VyroColors.Surface2)) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Prev", tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                    IconButton(onClick = { VyroPlayerHost.smartTogglePlay(context) }, modifier = Modifier.size(96.dp).clip(CircleShape).background(Color.White)) {
                        Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color.Black, modifier = Modifier.size(54.dp))
                    }
                    IconButton(onClick = { VyroPlayerHost.smartNext(context) }, modifier = Modifier.size(76.dp).clip(CircleShape).background(VyroColors.Surface2)) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                }
            }
            Button(
                onClick = { VyroBluetoothEngine.forceCarAudioMusicMode(context, 90); Toast.makeText(context, if (isAr) "تمت مزامنة الصوت مع نظام السيارة" else "Car Audio Synced", Toast.LENGTH_SHORT).show() },
                modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(22.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
            ) {
                Icon(Icons.Rounded.VolumeUp, contentDescription = null); Spacer(Modifier.width(8.dp))
                Text(if (isAr) "مزامنة الصوت مع نظام السيارة" else "Sync Car Audio Output", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ============================================================
// UNIFIED TITAN SOUND STUDIO SHEET (ALL Audio Controls Organized in ONE Place + Confirm Reset + (i))
// ============================================================
@Composable
private fun VyroSoundStudioSheet(
    context: Context,
    isAr: Boolean,
    onConfirmReset: (String, String, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()
    val speed by VyroPlayerHost.playbackSpeed.collectAsState()
    val pitch by VyroPlayerHost.playbackPitch.collectAsState()
    val crossfade by VyroPlayerHost.crossfadeSec.collectAsState()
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

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = VyroColors.Surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 36.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isAr) "استوديو الصوت TITAN" else "TITAN Sound Studio", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    VyroInfoButton(onClick = { onShowInfo("TITAN PCM Audio Engine", if (isAr) "معالج صوت PCM 16-bit عالي الدقة يعمل بسلاسة على جميع مخارج الصوت والسماعات." else "Zero-distortion 16-bit PCM DSP engine working on all outputs.") })
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = VyroColors.TextSecondary) }
            }

            VyroTonalCard(containerColor = VyroColors.Surface2, cornerRadius = 20.dp) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(26.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (isAr) "الصوت المحيطي 8D" else "8D Spatial Audio", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                VyroInfoButton(onClick = { onShowInfo(if (isAr) "الصوت المحيطي 8D" else "8D Spatial Audio", if (isAr) "يدوّر الموسيقى حول رأسك 360 درجة بصدى قاعة نقي — ارتدِ السماعة لتحس بالفرق الكامل." else "Binaural HRTF + ITD + 6-Comb Hall Reverb orbiting sound 360° around you.") })
                            }
                            Text("HRTF + ITD + Clean Hall Reverb", color = VyroColors.TextSecondary, fontSize = 11.sp)
                        }
                    }
                    Switch(checked = is8D, onCheckedChange = { VyroPlayerHost.set8DEnabled(context, it) })
                }
            }

            VyroTonalCard(containerColor = VyroColors.Surface2, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (isAr) "12 وضع صوتي جاهز" else "12 Studio Presets", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        VyroInfoButton(onClick = { onShowInfo(if (isAr) "الأوضاع الجاهزة" else "Sound Presets", if (isAr) "ضبطات صوت جاهزة لكل نوع موسيقى بضغطة واحدة." else "Instant professional EQ & enhancer profiles.") })
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(VyroDspController.presets, key = { it.id }) { preset ->
                            val sel = preset.id == activePreset
                            Box(modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (sel) VyroColors.Primary else Color(0x1EFFFFFF)).clickable { VyroPlayerHost.applyPreset(context, preset) }.padding(horizontal = 14.dp, vertical = 9.dp)) {
                                Text(preset.label(isAr), color = Color.White, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                            }
                        }
                    }
                }
            }

            VyroTonalCard(containerColor = VyroColors.Surface2, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (isAr) "المعادل (5 قنوات)" else "5-Band Equalizer", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            VyroInfoButton(onClick = { onShowInfo("5-Band EQ", if (isAr) "62Hz و230Hz للبيز، 910Hz لصوت المغني، 3.6kHz و13.5kHz للوضوح." else "Shape lows (62/230Hz), mids (910Hz), and crisp highs (3.6/13.5kHz).") })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { VyroPlayerHost.resetEq(context) }) { Text(if (isAr) "تصفير" else "Flat", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                            Switch(checked = eqOn, onCheckedChange = { VyroPlayerHost.setEqEnabled(context, it) })
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        bands.forEachIndexed { idx, v ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(bandLabels[idx], color = VyroColors.TextSecondary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(56.dp))
                                Slider(value = v, onValueChange = { VyroPlayerHost.setEqBand(context, idx, it) }, valueRange = -1f..1f, enabled = eqOn, modifier = Modifier.weight(1f))
                                Text(String.format(Locale.US, "%+.1f", v * 7.5f), color = Color.White, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(42.dp))
                            }
                        }
                    }
                }
            }

            VyroTonalCard(containerColor = VyroColors.Surface2, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (isAr) "محسّنات TITAN الصوتية" else "TITAN Sound Enhancers", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        TextButton(onClick = { VyroPlayerHost.resetEnhancers(context) }) { Text(if (isAr) "تصفير" else "Zero", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                    }
                    EnhancerSliderRow(if (isAr) "تعزيز البيز (Sub-Bass)" else "Sub-Bass Boost", bass, { VyroPlayerHost.setBass(context, it) }) { onShowInfo("Sub-Bass", if (isAr) "تعزيز عميق ومتوازن للترددات المنخفضة." else "Deep clean sub-bass.") }
                    EnhancerSliderRow(if (isAr) "الصوت الفخم (Luxury Tone)" else "Luxury Tone", lux, { VyroPlayerHost.setLuxuryTone(context, it) }) { onShowInfo("Luxury Tone", if (isAr) "دفء مخملي ولمعة استوديو راقية." else "Warm velvety studio air.") }
                    EnhancerSliderRow(if (isAr) "نقاء صوت المغني (Vocal)" else "Vocal Clarity", vocal, { VyroPlayerHost.setVocalClarity(context, it) }) { onShowInfo("Vocal Clarity", if (isAr) "يبرز صوت المغني والكلام بوضوح." else "Brings vocals forward cleanly.") }
                    EnhancerSliderRow(if (isAr) "اتساع المسرح (3D Stage)" else "3D Stereo Stage", virt, { VyroPlayerHost.setVirtualizer(context, it) }) { onShowInfo("3D Stage", if (isAr) "يوسّع مجال الصوت يمين وشمال." else "Widens stereo soundstage.") }
                    EnhancerSliderRow(if (isAr) "الصوت المضخّم (Mega Amp)" else "Mega Amp", mega, { VyroPlayerHost.setMegaAmp(context, it) }) { onShowInfo("Mega Amp", if (isAr) "تعزيز متوازن لمستوى الصوت مع حماية ديناميكية للسماعة." else "Safe dynamic loudness boost.") }
                }
            }

            VyroTonalCard(containerColor = VyroColors.Surface2, cornerRadius = 20.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (isAr) "السرعة والنبرة وCrossfade ومؤقت النوم" else "Speed, Pitch, Crossfade & Sleep", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        VyroInfoButton(onClick = { onShowInfo("Playback Controls", if (isAr) "تحكم في سرعة الأغنية، النبرة (Pitch)، الانتقال المتدرج (Crossfade)، ومؤقت النوم." else "Control speed, pitch, smooth crossfade transitions, and sleep timer.") })
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if (isAr) "السرعة" else "Speed", color = VyroColors.TextSecondary, fontSize = 13.sp)
                                Text(String.format(Locale.US, "%.2fx", speed), color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(value = speed, onValueChange = { VyroPlayerHost.setPlaybackSpeed(it) }, valueRange = 0.5f..2.0f)

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if (isAr) "النبرة (Pitch)" else "Pitch", color = VyroColors.TextSecondary, fontSize = 13.sp)
                                Text(String.format(Locale.US, "%.2fx", pitch), color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(value = pitch, onValueChange = { VyroPlayerHost.setPlaybackPitch(it) }, valueRange = 0.6f..1.5f)

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Crossfade", color = VyroColors.TextSecondary, fontSize = 13.sp)
                                Text(if (crossfade == 0) (if (isAr) "إيقاف" else "Off") else "${crossfade}s", color = VyroColors.Secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(value = crossfade.toFloat(), onValueChange = { VyroPlayerHost.setCrossfadeSec(context, it.toInt()) }, valueRange = 0f..12f, steps = 11)
                        }
                    }
                    Text(if (sleepMs > 0L) "${if (isAr) "مؤقت النوم: متبقي" else "Sleep timer:"} ${(sleepMs / 60000L) + 1}m" else (if (isAr) "مؤقت النوم:" else "Sleep Timer:"), color = VyroColors.TextSecondary, fontSize = 13.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val options = listOf(0 to (if (isAr) "إيقاف" else "Off"), 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m")
                        items(options) { (min, label) ->
                            val sel = (min == 0 && sleepMs == 0L) || (min > 0 && sleepMs in ((min - 14) * 60000L)..(min * 60000L))
                            Box(modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (sel) VyroColors.Primary else Color(0x1EFFFFFF)).clickable { VyroPlayerHost.setSleepTimerMinutes(min) }.padding(horizontal = 14.dp, vertical = 9.dp)) {
                                Text(label, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    runCatching {
                        val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                        }
                        context.startActivity(intent)
                    }.onFailure {
                        Toast.makeText(context, if (isAr) "معادل TITAN المدمج يعمل بالفعل" else "Built-in TITAN Equalizer is active", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
            ) {
                Icon(Icons.Rounded.Equalizer, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isAr) "فتح معادل النظام / Dolby Atmos" else "Open System Equalizer / Dolby", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }

            OutlinedButton(
                onClick = {
                    onConfirmReset(
                        if (isAr) "إعادة ضبط الصوت" else "Reset Audio Studio",
                        if (isAr) "هل أنت متأكد من إعادة ضبط كل إعدادات استوديو الصوت فقط للافتراضي؟" else "Reset all Audio Studio settings to defaults?",
                        { VyroPlayerHost.resetAllAudio(context); Toast.makeText(context, if (isAr) "تم التصفير ✓" else "Reset ✓", Toast.LENGTH_SHORT).show() }
                    )
                },
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = VyroColors.Rose); Spacer(Modifier.width(8.dp))
                Text(if (isAr) "إعادة ضبط استوديو الصوت فقط" else "Reset Audio Studio Only", color = VyroColors.Rose, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun EnhancerSliderRow(label: String, value: Int, onValueChange: (Int) -> Unit, onInfo: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, color = Color.White, fontSize = 13.sp); VyroInfoButton(onClick = onInfo)
            }
            Text("$value%", color = VyroColors.PrimarySoft, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Slider(value = value.toFloat(), onValueChange = { onValueChange(it.toInt()) }, valueRange = 0f..100f)
        }
    }
}

// ============================================================
// SETTINGS OVERLAY (Language • 5 Showcase Silk Wallpapers • Widgets • Stats • Update Center)
// ============================================================
@Composable
private fun VyroSettingsOverlay(
    context: Context,
    isAr: Boolean,
    wallpaper: VyroWallpaper,
    widgetStyle: VyroWidgetStyle,
    hiddenCount: Int,
    statsRefresh: Int,
    preFetchedUpdate: UpdateInfo?,
    isFounder: Boolean = false,
    onOpenFounderVault: () -> Unit = {},
    onToggleLanguage: (Boolean) -> Unit,
    onSelectWallpaper: (VyroWallpaper) -> Unit,
    onRequestResetWallpaper: () -> Unit,
    onSelectWidget: (VyroWidgetStyle) -> Unit,
    onRequestResetWidget: () -> Unit,
    onRestoreAllHidden: () -> Unit,
    onLocalBackup: () -> Unit,
    onLocalRestore: () -> Unit,
    onOpenSoundStudio: () -> Unit,
    onOpenCarMode: () -> Unit,
    onShowInfo: (String, String) -> Unit,
    onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val listenSec = remember(statsRefresh) { VyroPrefs.getListeningSeconds(context) }
    val totalPlays = remember(statsRefresh) { VyroPrefs.getTracksPlayedCount(context) }
    var preferSw by remember { mutableStateOf(VyroPrefs.getPreferSoftwareVideo(context)) }
    var updateInfo by remember(preFetchedUpdate) { mutableStateOf(preFetchedUpdate) }
    var updateStatus by remember(preFetchedUpdate) {
        mutableStateOf(preFetchedUpdate?.let { if (isAr) "تحديث جديد متاح: ${it.latestTag}" else "Update available: ${it.latestTag}" })
    }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var updateAlertsOn by remember { mutableStateOf(VyroPrefs.getUpdateAlertsEnabled(context)) }

    Box(modifier = Modifier.fillMaxSize().background(VyroColors.Background).pointerInput(Unit) {}.statusBarsPadding().navigationBarsPadding()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onClose) { Icon(if (isAr) Icons.Rounded.ArrowForward else Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White) }
                    Text(if (isAr) "الإعدادات والتخصيص" else "Settings & Customization", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 0. Exclusive Royal Founder Card (ONLY visible to mohmed.tarek2025@gmail.com!)
            if (isFounder) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF281E08), Color(0xFF14111B))))
                            .border(1.5.dp, VyroColors.GradientRoyalGold, RoundedCornerShape(22.dp))
                            .clickable(onClick = onOpenFounderVault)
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier.size(46.dp).clip(CircleShape).background(VyroColors.GradientRoyalGold),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = Color(0xFF0A0803), modifier = Modifier.size(26.dp))
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = if (isAr) "غرفة المطور الملكية (Creator Vault)" else "Royal Creator Vault",
                                    color = VyroColors.GoldSoft,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = if (isAr) "ثيم الذهب 24K • عدّاد FPS الحي • تحكم سرعة 8D • دفء الاستوديو" else "24K Gold Theme • Live FPS HUD • 8D Speed • Analog Warmth",
                                    color = VyroColors.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Icon(
                                imageVector = if (isAr) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = VyroColors.Gold
                            )
                        }
                    }
                }
            }

            // 1. Language Switcher (Arabic / English)
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.Language, contentDescription = null, tint = VyroColors.Secondary)
                            Column {
                                Text(if (isAr) "لغة التطبيق" else "App Language", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(if (isAr) "العربية (RTL)" else "English (LTR)", color = VyroColors.TextSecondary, fontSize = 12.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (isAr) VyroColors.Primary else VyroColors.Surface2).clickable { onToggleLanguage(true) }.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                Text("عربي", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (!isAr) VyroColors.Primary else VyroColors.Surface2).clickable { onToggleLanguage(false) }.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                Text("EN", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 2. 5 Showcase Silk Wallpapers + Independent Reset with Confirmation
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.Wallpaper, contentDescription = null, tint = VyroColors.PrimarySoft)
                                Text(if (isAr) "خلفيات 6.0 الحريرية" else "5 Premium Wallpapers", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                VyroInfoButton(onClick = { onShowInfo(if (isAr) "خلفيات VYRO 6.0" else "VYRO Wallpapers", if (isAr) "5 خلفيات حريرية أصلية من التصميم الرسمي مدمجة بدون إنترنت + توهّج الغلاف الحي + أسود OLED نقي." else "5 bundled silk wave wallpapers + dynamic artwork glow + pure OLED.") })
                            }
                            TextButton(onClick = onRequestResetWallpaper) { Text(if (isAr) "افتراضي" else "Reset", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(VyroWallpaper.entries) { wp ->
                                val sel = wp == wallpaper
                                Column(modifier = Modifier.width(96.dp).clickable { onSelectWallpaper(wp) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(
                                        modifier = Modifier.width(96.dp).height(144.dp).clip(RoundedCornerShape(16.dp))
                                            .background(if (wp == VyroWallpaper.DYNAMIC_GLOW) Brush.verticalGradient(listOf(VyroColors.Primary, VyroColors.Surface)) else Brush.verticalGradient(listOf(Color.Black, VyroColors.Surface)))
                                            .then(if (sel) Modifier.border(2.5.dp, VyroColors.Primary, RoundedCornerShape(16.dp)) else Modifier),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (wp.drawableRes != null) Image(painter = painterResource(id = wp.drawableRes), contentDescription = wp.title(isAr), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        else Icon(if (wp == VyroWallpaper.DYNAMIC_GLOW) Icons.Rounded.AutoAwesome else Icons.Rounded.DarkMode, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                                        if (sel) {
                                            Box(modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(VyroColors.Primary), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                    Text(wp.title(isAr), color = if (sel) VyroColors.PrimarySoft else VyroColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Quick Entries: Sound Studio & Car Mode
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VyroTonalCard(modifier = Modifier.weight(1f), onClick = onOpenSoundStudio) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = VyroColors.PrimarySoft)
                            Text(if (isAr) "استوديو الصوت" else "Sound Studio", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("8D • EQ • Crossfade", color = VyroColors.TextSecondary, fontSize = 11.sp)
                        }
                    }
                    VyroTonalCard(modifier = Modifier.weight(1f), onClick = onOpenCarMode) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = VyroColors.Secondary)
                            Text(if (isAr) "وضع السيارة" else "Car Mode", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(if (isAr) "تحكم آمن وضخم" else "Safe Driving UI", color = VyroColors.TextSecondary, fontSize = 11.sp)
                        }
                    }
                }
            }

            // 4. Stats & Hidden Songs
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Insights, contentDescription = null, tint = VyroColors.Emerald)
                            Text(if (isAr) "إحصائيات الاستماع والمخفية" else "Stats & Hidden Songs", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            VyroInfoButton(onClick = { onShowInfo(if (isAr) "الإحصائيات" else "Listening Stats", if (isAr) "يحسب ساعات الاستماع الفعلية وعدد مرات التشغيل، وتستطيع استعادة الأغاني المخفية هنا." else "Tracks real listening time and lets you restore hidden tracks.") })
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(VyroColors.Surface2).padding(12.dp)) {
                                Text(if (isAr) "وقت الاستماع" else "Listening Time", color = VyroColors.TextSecondary, fontSize = 11.sp)
                                Text(formatHoursMinutes(listenSec, isAr), color = VyroColors.Emerald, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(VyroColors.Surface2).padding(12.dp)) {
                                Text(if (isAr) "مرات التشغيل" else "Total Plays", color = VyroColors.TextSecondary, fontSize = 11.sp)
                                Text("$totalPlays", color = VyroColors.PrimarySoft, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (hiddenCount > 0) {
                            Button(onClick = onRestoreAllHidden, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)) {
                                Text(if (isAr) "إظهار الأغاني المخفية ($hiddenCount)" else "Restore Hidden Songs ($hiddenCount)", color = Color.White)
                            }
                        }
                    }
                }
            }

            // 5. Video SW Decoder Toggle
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (isAr) "محرك فك التشفير البرمجي (SW)" else "Software Video Decoder (SW)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                VyroInfoButton(onClick = { onShowInfo("HW vs SW", if (isAr) "خلّيها مقفولة (HW) لأعلى سلاسة. فعّلها (SW) لو فيديو صيغته غريبة أو غير مدعوم على جهازك." else "Use SW only for unsupported video codecs or resolutions.") })
                            }
                            Text(if (isAr) "لتشغيل الصيغ غير المدعومة على المعالج" else "For unsupported video formats", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        }
                        Switch(checked = preferSw, onCheckedChange = { preferSw = it; VyroPrefs.setPreferSoftwareVideo(context, it) })
                    }
                }
            }

            // 6. 14 Glassify Widgets + Pin + Independent Reset
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.Widgets, contentDescription = null, tint = VyroColors.Accent)
                                Text(if (isAr) "ويدجت Glassify (14 تصميم)" else "14 Glassify Widgets", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                VyroInfoButton(onClick = { onShowInfo("Glassify Widgets", if (isAr) "اختر التصميم واضغط «تثبيت على الشاشة الرئيسية»." else "Pick a style and tap Pin Widget to Home Screen.") })
                            }
                            TextButton(onClick = onRequestResetWidget) { Text(if (isAr) "افتراضي" else "Reset", color = VyroColors.PrimarySoft, fontSize = 12.sp) }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(VyroWidgetStyle.entries) { style ->
                                val sel = style == widgetStyle
                                Column(
                                    modifier = Modifier.width(136.dp).clip(RoundedCornerShape(16.dp))
                                        .background(Brush.linearGradient(listOf(Color(style.startColor), Color(style.endColor))))
                                        .then(if (sel) Modifier.border(2.dp, VyroColors.Primary, RoundedCornerShape(16.dp)) else Modifier)
                                        .clickable { onSelectWidget(style) }.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(if (style.isSquare) (if (isAr) "مربع" else "Square") else (if (isAr) "عريض" else "Wide"), color = Color(style.accentColor), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Text(style.label(isAr), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Button(onClick = { pinVyroWidget(context, isAr) }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)) {
                            Icon(Icons.Rounded.AddToHomeScreen, contentDescription = null, tint = VyroColors.PrimarySoft); Spacer(Modifier.width(8.dp))
                            Text(if (isAr) "تثبيت الويدجت على الشاشة الرئيسية" else "Pin Widget to Home Screen", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }

            // 6.5 Local Backup & System Reliability (Battery Exemption + Notification Settings)
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = VyroColors.Secondary)
                            Text(if (isAr) "النسخ المحلي واستقرار الخلفية" else "Local Backup & Background Stability", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            VyroInfoButton(onClick = {
                                onShowInfo(
                                    if (isAr) "النسخ المحلي واستقرار الخلفية" else "Local Backup & Stability",
                                    if (isAr) "احفظ نسخة احتياطية كملف JSON على جهازك بدون إنترنت، واضبط استثناء البطارية وإعدادات الإشعارات عشان النظام ميوقفش الموسيقى في الخلفية أو يكتم إشعارات التحديث."
                                    else "Export/import an offline JSON backup and configure battery exemption & notification channel settings for uninterrupted background playback."
                                )
                            })
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onLocalBackup,
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                            ) {
                                Icon(Icons.Rounded.SaveAlt, contentDescription = null, tint = VyroColors.PrimarySoft, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (isAr) "حفظ نسخة JSON" else "Export JSON", color = Color.White, fontSize = 12.sp, maxLines = 1)
                            }
                            Button(
                                onClick = onLocalRestore,
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                            ) {
                                Icon(Icons.Rounded.Restore, contentDescription = null, tint = VyroColors.Emerald, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (isAr) "استعادة JSON" else "Import JSON", color = Color.White, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                    }.onFailure {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                    }
                                },
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                            ) {
                                Icon(Icons.Rounded.BatteryStd, contentDescription = null, tint = VyroColors.Accent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (isAr) "استثناء البطارية" else "Battery", color = Color.White, fontSize = 12.sp, maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    runCatching {
                                        val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                        context.startActivity(i)
                                    }
                                },
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                            ) {
                                Icon(Icons.Rounded.Notifications, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (isAr) "إعدادات الإشعارات" else "Notifications", color = Color.White, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 7. Update Center + Developer Credit (Mohamed Tarek)
            item {
                VyroTonalCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Image(painter = painterResource(id = R.drawable.ic_vyro_brand), contentDescription = null, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("VYRO MUSIC v${VyroUpdater.currentVersionName(context)}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(if (isAr) "تطوير وبرمجة: محمد طارق (Mohamed Tarek)" else "Crafted with Innovation — Developed by Mohamed Tarek", color = VyroColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VyroColors.Surface2).padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(if (isAr) "إشعار ونغمة التحديثات" else "Update Alert & Chime", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    VyroInfoButton(onClick = {
                                        onShowInfo(
                                            if (isAr) "تنبيه التحديثات المميز" else "Update Notification & Chime",
                                            if (isAr) "عند صدور تحديث جديد لـ VYRO، يصلك إشعار عالي الأولوية بنغمة احترافية هادئة وواضحة حتى لو صوت الإشعارات منخفض، وتعمل مرة واحدة فقط لكل إصدار جديد."
                                            else "Sends a high-priority notification with a custom luxury VYRO chime once per new release, clearly audible even on low ringer volume."
                                        )
                                    })
                                }
                                Text(if (isAr) "فحص تلقائي في الخلفية بنغمة VYRO المميزة" else "Auto background check with VYRO chime", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = updateAlertsOn,
                                onCheckedChange = {
                                    updateAlertsOn = it
                                    VyroPrefs.setUpdateAlertsEnabled(context, it)
                                    if (it) VyroUpdateNotifier.schedulePeriodicCheck(context)
                                }
                            )
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    updateStatus = if (isAr) "جاري فحص أحدث إصدار..." else "Checking GitHub releases..."
                                    scope.launch {
                                        VyroUpdater.checkForUpdate(context)
                                            .onSuccess { info ->
                                                updateInfo = info
                                                if (info.isNewer) VyroUpdateNotifier.notifyIfNewUpdate(context, info, isAr)
                                                updateStatus = if (info.isNewer) "${if (isAr) "تحديث جديد متاح:" else "Update available:"} ${info.latestTag}" else "${if (isAr) "أنت على أحدث إصدار" else "Up to date"} (${info.latestTag}) ✓"
                                            }
                                            .onFailure { e -> updateStatus = e.localizedMessage }
                                    }
                                },
                                modifier = Modifier.weight(1.35f).height(46.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                            ) { Text(if (isAr) "فحص التحديثات" else "Check Updates", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1) }

                            Button(
                                onClick = {
                                    val preview = UpdateInfo(
                                        latestTag = "v${VyroUpdater.currentVersionName(context)}",
                                        notes = if (isAr) "• تصميم إشعار التحديثات الفاخر مع شعار VYRO\n• نغمة استوديو Dmaj9 حصرية وهادئة\n• أداء فائق السلاسة واستقرار كامل"
                                        else "• Luxury VYRO Update Notification\n• Exclusive Dmaj9 Studio Chime\n• Ultra-smooth performance & stability",
                                        apkUrl = "",
                                        isNewer = true
                                    )
                                    VyroUpdateNotifier.postLuxuryUpdateNotification(context, preview, isAr, playFallbackChime = true)
                                    Toast.makeText(context, if (isAr) "تم إرسال معاينة إشعار التحديث الفاخر ✓" else "Luxury update notification preview sent ✓", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Surface2)
                            ) {
                                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = VyroColors.Secondary, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (isAr) "معاينة الإشعار" else "Preview Alert", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }

                        updateStatus?.let { Text(it, color = VyroColors.TextSecondary, fontSize = 12.sp) }
                        updateInfo?.takeIf { it.isNewer }?.let { info ->
                            if (info.notes.isNotBlank()) {
                                Text(info.notes.take(400), color = VyroColors.TextSecondary, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                            Button(
                                onClick = { scope.launch { VyroUpdater.downloadAndInstall(context, info.apkUrl) { p -> downloadProgress = p } } },
                                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Emerald)
                            ) { Text(if (isAr) "تنزيل وتثبيت ${info.latestTag}" else "Download & Install ${info.latestTag}", color = Color.Black, fontWeight = FontWeight.Bold) }
                        }
                        downloadProgress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}
// ============================================================
// EXCLUSIVE FOUNDER / DEVELOPER VIP COMPONENTS (mohmed.tarek2025@gmail.com)
// ============================================================
@Composable
private fun FounderLiveFpsPill() {
    var fps by remember { mutableStateOf(60) }
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()
    val is8D = remember(dspVer) { VyroDspController.spatial8DEnabled }

    LaunchedEffect(Unit) {
        var frameCount = 0
        var lastTimeNs = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastTimeNs == 0L) {
                    lastTimeNs = now
                } else {
                    frameCount++
                    val diff = now - lastTimeNs
                    if (diff >= 650_000_000L) {
                        fps = ((frameCount * 1_000_000_000L) / diff).toInt().coerceIn(24, 144)
                        frameCount = 0
                        lastTimeNs = now
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xCC19150A))
                .border(0.8.dp, Color(0x88FFD700), RoundedCornerShape(12.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(VyroColors.Emerald))
            Text(
                text = if (is8D) "$fps FPS • 8D" else "$fps FPS",
                color = VyroColors.GoldSoft,
                fontSize = 10.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FounderWelcomeDialog(
    isAr: Boolean,
    onOpenVault: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF14110B),
        shape = RoundedCornerShape(28.dp),
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier.size(66.dp).clip(CircleShape).background(VyroColors.GradientRoyalGold),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = Color(0xFF0A0803), modifier = Modifier.size(38.dp))
                }
                Text(
                    text = if (isAr) "أهلاً بمؤسس VYRO الرسمي" else "Welcome, VYRO Founder",
                    color = VyroColors.GoldSoft,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center
                )
            }
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "mohmed.tarek2025@gmail.com",
                    color = VyroColors.Gold,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isAr) "تم التحقق من حساب المطور بنجاح! فُتحت لك الآن شارة المطور الذهبية، ثيم الذهب الملكي 24K، عدّاد الأداء الحي FPS، والتحكم الحصري في سرعة الصوت المحيطي 8D ودفء الاستوديو."
                    else "Official developer account verified! You now have exclusive access to the Gold Founder Crest, 24K Royal Gold Theme, Live FPS HUD, 8D Orbit Speed, and Studio Analog Warmth.",
                    color = Color(0xFFE5E1D6),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenVault,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Gold)
            ) {
                Text(if (isAr) "دخول غرفة المطور" else "Open Creator Vault", color = Color(0xFF0A0803), fontWeight = FontWeight.Black)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isAr) "رائع!" else "Awesome!", color = VyroColors.GoldSoft)
            }
        }
    )
}

@Composable
private fun VyroFounderVaultOverlay(
    context: Context,
    isAr: Boolean,
    tracksCount: Int,
    goldEnabled: Boolean,
    hudEnabled: Boolean,
    auraEnabled: Boolean,
    onToggleGold: (Boolean) -> Unit,
    onToggleHud: (Boolean) -> Unit,
    onToggleAura: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()
    val orbitSpeed = remember(dspVer) { VyroDspController.spatial8DSpeed }
    val analogWarmth = remember(dspVer) { VyroDspController.founderMasterWarmth }
    val is8DOn = remember(dspVer) { VyroDspController.spatial8DEnabled }

    val deviceInfo = remember { "${Build.MANUFACTURER.uppercase(Locale.ROOT)} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" }
    val maxMemMb = remember { (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).toInt() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070604))
            .background(Brush.verticalGradient(listOf(Color(0x45FFD700), Color(0x18FF9F1C), Color(0xFF05060A))))
            .pointerInput(Unit) {}
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(VyroColors.GradientRoyalGold),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = Color(0xFF0A0803), modifier = Modifier.size(24.dp))
                        }
                        Column {
                            Text(
                                text = if (isAr) "غرفة المطور الملكية" else "Royal Creator Vault",
                                color = VyroColors.GoldSoft,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text("MOHAMED TAREK • FOUNDER VIP", color = VyroColors.Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = VyroColors.GoldSoft)
                    }
                }
            }

            // 1. Visual Prestige Exclusives
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xE614120C))
                        .border(1.2.dp, Color(0x66FFD700), RoundedCornerShape(22.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = if (isAr) "امتيازات المظهر الفخم (حصري للمطور)" else "Exclusive Visual Prestige",
                            color = VyroColors.Gold,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(if (isAr) "ثيم الذهب الملكي 24K" else "24K Royal Gold Theme", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(if (isAr) "يحوّل شريط التقدم والتبويب النشط والحدود لذهب ملكي لامع" else "Transforms active accents, nav pill & progress bar into 24K Gold", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = goldEnabled,
                                onCheckedChange = onToggleGold,
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF0A0803), checkedTrackColor = VyroColors.Gold)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(if (isAr) "عدّاد الأداء الحي (Live FPS HUD)" else "Live Real-Time FPS Telemetry", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(if (isAr) "يعرض فريمات الشاشة الحقيقية وحالة 8D في أعلى التطبيق" else "Displays live real-time FPS & 8D audio status in top bar", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = hudEnabled,
                                onCheckedChange = onToggleHud,
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF0A0803), checkedTrackColor = VyroColors.Gold)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(if (isAr) "توقيع نسخة المطور على البانر" else "Founder Edition Banner Crest", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(if (isAr) "يظهر ختم «نسخة المطور الملكية • محمد طارق» على الشاشة الرئيسية" else "Displays your gold Founder Edition crest on the Home hero", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = auraEnabled,
                                onCheckedChange = onToggleAura,
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF0A0803), checkedTrackColor = VyroColors.Gold)
                            )
                        }
                    }
                }
            }

            // 2. Exclusive TITAN Pro DSP Audio Lab
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xE614120C))
                        .border(1.2.dp, Color(0x66FFD700), RoundedCornerShape(22.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = if (isAr) "مختبر صوت المطور (TITAN OVERDRIVE)" else "Founder Audio Lab (TITAN OVERDRIVE)",
                            color = VyroColors.Gold,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(if (isAr) "دفء الاستوديو التناظري (24K Analog Warmth)" else "24K Studio Analog Tube Warmth", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(if (isAr) "تشبّع هارمونيك ناعم يعطي الصوت عمقاً دافئاً حقيقياً في محرك PCM" else "Real harmonic soft-saturation stage inside the PCM audio engine", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = analogWarmth,
                                onCheckedChange = { VyroPlayerHost.setFounderWarmth(context, it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF0A0803), checkedTrackColor = VyroColors.Gold)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = if (isAr) "سرعة دوران الصوت المحيطي 8D" else "Custom 8D Orbit Speed",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = String.format(Locale.US, "%.1fx", orbitSpeed) + if (!is8DOn) (if (isAr) " (فعّل 8D)" else " (Enable 8D)") else "",
                                    color = VyroColors.GoldSoft,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 13.sp
                                )
                            }
                            Slider(
                                value = orbitSpeed,
                                onValueChange = { VyroPlayerHost.set8DSpeed(context, it) },
                                valueRange = 0.3f..3.0f,
                                colors = SliderDefaults.colors(
                                    thumbColor = VyroColors.Gold,
                                    activeTrackColor = VyroColors.Gold,
                                    inactiveTrackColor = Color(0x33FFD700)
                                )
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0.5f to (if (isAr) "بطيء حالم" else "Hypnotic"), 1.0f to (if (isAr) "افتراضي" else "Normal"), 2.2f to (if (isAr) "سريع ناري" else "Turbo")).forEach { (spd, lbl) ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (kotlin.math.abs(orbitSpeed - spd) < 0.15f) VyroColors.Gold else VyroColors.Surface2)
                                            .clickable {
                                                if (!VyroDspController.spatial8DEnabled) VyroPlayerHost.set8DEnabled(context, true)
                                                VyroPlayerHost.set8DSpeed(context, spd)
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = lbl,
                                            color = if (kotlin.math.abs(orbitSpeed - spd) < 0.15f) Color(0xFF0A0803) else Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Live System & Engine Diagnostics Card
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xE614120C))
                        .border(1.dp, Color(0x44FFD700), RoundedCornerShape(22.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (isAr) "معلومات المحرك والجهاز (Founder Diagnostics)" else "Engine & Hardware Diagnostics",
                            color = VyroColors.Gold,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text("ID: ${VyroFounderConfig.FOUNDER_EMAIL}", color = VyroColors.GoldSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(deviceInfo, color = Color.White, fontSize = 12.sp)
                        Text(
                            text = if (isAr) "الذاكرة المخصصة: ${maxMemMb} MB  •  المكتبة: $tracksCount أغنية  •  الإصدار: v${VyroUpdater.currentVersionName(context)}"
                            else "Heap Limit: ${maxMemMb} MB  •  Library: $tracksCount tracks  •  Build: v${VyroUpdater.currentVersionName(context)}",
                            color = VyroColors.TextSecondary,
                            fontSize = 12.sp
                        )
                        Button(
                            onClick = {
                                VyroUpdateNotifier.playUpdateChime(context, isManualPreview = true)
                                Toast.makeText(context, if (isAr) "نغمة المؤسس الحصرية Dmaj9 👑" else "Founder Studio Chime Dmaj9 👑", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(44.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0x33FFD700))
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = VyroColors.Gold, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (isAr) "تشغيل نغمة الترحيب الملكية" else "Play Royal Signature Chime", color = VyroColors.GoldSoft, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
