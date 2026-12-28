package com.mohamedtarek.vyromusic

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        VyroCloudManager.checkExistingSignIn(this)
        val token = SessionToken(this, ComponentName(this, VyroPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VyroTheme {
                    VyroAppRoot()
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
fun VyroAppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(VyroTab.HOME) }
    var bgStyle by remember { mutableStateOf(VyroPrefs.getBackground(context)) }
    var widgetStyle by remember { mutableStateOf(VyroPrefs.getWidgetStyle(context)) }
    var favorites by remember { mutableStateOf(VyroPrefs.getFavorites(context)) }
    var playlists by remember { mutableStateOf(VyroPrefs.getPlaylists(context)) }
    var showWelcome by remember { mutableStateOf(!VyroPrefs.hasSeenWelcome60(context)) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var activeVideo by remember { mutableStateOf<VideoItem?>(null) }

    val tracks by VyroPlayerHost.tracks.collectAsState()
    val currentTrack by VyroPlayerHost.currentTrack.collectAsState()
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()
    val accentColor by VyroPlayerHost.accentColor.collectAsState()
    val secondaryColor by VyroPlayerHost.secondaryColor.collectAsState()
    val cloudState by VyroCloudManager.state.collectAsState()

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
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
        hasMediaPermission = results.values.any { it }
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

    LaunchedEffect(hasMediaPermission) {
        if (hasMediaPermission) {
            VyroPlayerHost.scanDeviceAudio(context)
            VyroVideoLibrary.scanDeviceVideos(context)
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        VyroAmbientBackground(
            style = bgStyle,
            accentColor = accentColor,
            secondaryColor = secondaryColor
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            if (!hasMediaPermission) {
                VyroGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    onClick = { permissionLauncher.launch(requiredPermissions) }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = VyroColors.Amber)
                        Text(
                            "اضغط هنا لمنح صلاحية الوصول للموسيقى والفيديوهات على هاتفك.",
                            color = VyroColors.TextPrimary,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            when (selectedTab) {
                VyroTab.HOME -> VyroLibraryScreen(
                    context = context,
                    tracks = tracks,
                    currentTrack = currentTrack,
                    favorites = favorites,
                    playlists = playlists,
                    onToggleFavorite = { id ->
                        val next = if (id in favorites) favorites - id else favorites + id
                        favorites = next
                        VyroPrefs.saveFavorites(context, next)
                    },
                    onCreatePlaylist = { name ->
                        val next = playlists + VyroPlaylist("pl_${System.currentTimeMillis()}", name, emptyList())
                        playlists = next
                        VyroPrefs.savePlaylists(context, next)
                    },
                    onAddTrackToPlaylist = { plId, trackId ->
                        val next = playlists.map {
                            if (it.id == plId && trackId !in it.trackIds) it.copy(trackIds = it.trackIds + trackId) else it
                        }
                        playlists = next
                        VyroPrefs.savePlaylists(context, next)
                    },
                    onUploadToCloud = { track ->
                        selectedTab = VyroTab.CLOUD
                        scope.launch { VyroCloudManager.uploadAudioTrack(context, track) }
                    }
                )

                VyroTab.VIDEOS -> VyroVideosScreen(
                    context = context,
                    onOpenVideo = { activeVideo = it },
                    onPlayBackgroundAudio = { video ->
                        VyroPlayerHost.playVideoAsBackgroundAudio(context, video)
                    }
                )

                VyroTab.CLOUD -> VyroCloudScreen(
                    context = context,
                    localTracks = tracks,
                    onSignInClick = {
                        googleSignInLauncher.launch(VyroCloudManager.getSignInClient(context).signInIntent)
                    },
                    onDataRestored = {
                        bgStyle = VyroPrefs.getBackground(context)
                        widgetStyle = VyroPrefs.getWidgetStyle(context)
                        favorites = VyroPrefs.getFavorites(context)
                        playlists = VyroPrefs.getPlaylists(context)
                        VyroWidgetProvider.updateAllWidgets(context)
                    }
                )

                VyroTab.STUDIO -> VyroStudioScreen(
                    context = context,
                    bgStyle = bgStyle,
                    widgetStyle = widgetStyle,
                    onSelectBg = {
                        bgStyle = it
                        VyroPrefs.setBackground(context, it)
                    },
                    onSelectWidget = {
                        widgetStyle = it
                        VyroPrefs.setWidgetStyle(context, it)
                        VyroWidgetProvider.updateAllWidgets(context)
                    }
                )
            }
        }

        // Bottom Floating Mini-Player + Floating Capsule Navigation Bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            if (currentTrack != null) {
                VyroMiniPlayerBar(
                    track = currentTrack!!,
                    isPlaying = isPlaying,
                    accentColor = accentColor,
                    onClick = { showFullPlayer = true },
                    onTogglePlay = { VyroPlayerHost.togglePlayPause(context) },
                    onNext = { VyroPlayerHost.skipNext(context) }
                )
            }
            VyroFloatingNavBar(
                selectedTab = selectedTab,
                onSelect = { selectedTab = it }
            )
        }

        // Full-screen Now Playing Overlay
        AnimatedVisibility(
            visible = showFullPlayer && currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            currentTrack?.let { track ->
                VyroNowPlayingOverlay(
                    context = context,
                    track = track,
                    isFavorite = track.id in favorites,
                    onToggleFavorite = {
                        val next = if (track.id in favorites) favorites - track.id else favorites + track.id
                        favorites = next
                        VyroPrefs.saveFavorites(context, next)
                    },
                    onUploadToCloud = {
                        showFullPlayer = false
                        selectedTab = VyroTab.CLOUD
                        scope.launch { VyroCloudManager.uploadAudioTrack(context, track) }
                    },
                    onClose = { showFullPlayer = false }
                )
            }
        }

        // Full-screen Universal Cinema Video Player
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

        // Welcome to VYRO 6.0 Modal
        if (showWelcome) {
            WelcomeVyro60Dialog(
                onDismiss = {
                    showWelcome = false
                    VyroPrefs.markWelcome60Seen(context)
                }
            )
        }
    }
}

@Composable
private fun VyroLibraryScreen(
    context: Context,
    tracks: List<AudioTrack>,
    currentTrack: AudioTrack?,
    favorites: Set<Long>,
    playlists: List<VyroPlaylist>,
    onToggleFavorite: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddTrackToPlaylist: (String, Long) -> Unit,
    onUploadToCloud: (AudioTrack) -> Unit
) {
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var search by remember { mutableStateOf("") }
    var selectedSubGroup by remember { mutableStateOf<String?>(null) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var trackForMenu by remember { mutableStateOf<AudioTrack?>(null) }

    val displayedTracks = remember(tracks, filter, search, favorites, playlists, selectedSubGroup) {
        val base = when (filter) {
            LibraryFilter.ALL -> tracks
            LibraryFilter.FAVORITES -> tracks.filter { it.id in favorites }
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
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 165.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("VYRO", color = VyroColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Black)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(VyroColors.Violet.copy(alpha = 0.24f))
                                .border(1.dp, VyroColors.VioletSoft.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("6.0", color = VyroColors.VioletSoft, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text("${tracks.size} أغنية جاهزة على جهازك", color = VyroColors.TextSecondary, fontSize = 12.sp)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(onClick = {
                        if (tracks.isNotEmpty()) {
                            VyroPlayerHost.playTrack(context, tracks.random(), tracks.shuffled())
                        }
                    }) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = "عشوائي", tint = VyroColors.VioletSoft)
                    }
                    IconButton(onClick = { VyroPlayerHost.scanDeviceAudio(context) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "فحص", tint = VyroColors.TextSecondary)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("ابحث عن أغنية أو فنان...", color = VyroColors.TextSecondary) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = VyroColors.TextSecondary) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = VyroColors.TextSecondary)
                        }
                    }
                },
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
                items(LibraryFilter.entries) { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = {
                            filter = f
                            selectedSubGroup = null
                        },
                        label = { Text(f.label, fontSize = 12.sp) },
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

        // Sub-groups for Folders / Artists / Playlists
        if (filter == LibraryFilter.PLAYLISTS && selectedSubGroup == null) {
            item {
                Button(
                    onClick = { showNewPlaylistDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Violet)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("إنشاء قائمة تشغيل جديدة", fontWeight = FontWeight.Bold)
                }
            }
            items(playlists, key = { it.id }) { pl ->
                VyroGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                    onClick = { selectedSubGroup = pl.id }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = VyroColors.VioletSoft)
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
                VyroGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                    onClick = { selectedSubGroup = folder }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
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
                VyroGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                    onClick = { selectedSubGroup = artist }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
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
                    TextButton(onClick = { selectedSubGroup = null }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = null, tint = VyroColors.VioletSoft)
                        Spacer(Modifier.width(6.dp))
                        Text("رجوع للقائمة", color = VyroColors.VioletSoft)
                    }
                }
            }

            items(displayedTracks, key = { it.id }) { track ->
                val isCurrent = currentTrack?.id == track.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (isCurrent) VyroColors.Violet.copy(alpha = 0.18f) else VyroColors.Glass)
                        .border(
                            1.dp,
                            if (isCurrent) VyroColors.Violet.copy(alpha = 0.6f) else VyroColors.Border,
                            RoundedCornerShape(18.dp)
                        )
                        .clickable { VyroPlayerHost.playTrack(context, track, displayedTracks) }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(VyroColors.SurfaceElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Audiotrack, contentDescription = null, tint = VyroColors.VioletSoft)
                        if (track.albumArtUri != null) {
                            AsyncImage(
                                model = track.albumArtUri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            track.title,
                            color = if (isCurrent) VyroColors.VioletSoft else VyroColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${track.artist} • ${formatDuration(track.durationMs)}",
                            color = VyroColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(onClick = { onToggleFavorite(track.id) }) {
                        Icon(
                            if (track.id in favorites) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "مفضلة",
                            tint = if (track.id in favorites) VyroColors.Rose else VyroColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = { trackForMenu = track }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "خيارات", tint = VyroColors.TextSecondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }

    if (showNewPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false },
            containerColor = VyroColors.Surface,
            title = { Text("قائمة تشغيل جديدة", color = VyroColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("اسم القائمة...") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (newPlaylistName.isNotBlank()) {
                        onCreatePlaylist(newPlaylistName.trim())
                        newPlaylistName = ""
                        showNewPlaylistDialog = false
                    }
                }) { Text("إنشاء") }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylistDialog = false }) { Text("إلغاء") }
            }
        )
    }

    trackForMenu?.let { track ->
        AlertDialog(
            onDismissRequest = { trackForMenu = null },
            containerColor = VyroColors.Surface,
            title = { Text(track.title, color = VyroColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            trackForMenu = null
                            onUploadToCloud(track)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = VyroColors.Cyan)
                        Spacer(Modifier.width(8.dp))
                        Text("رفع إلى سحابة VYRO (Google Drive)", color = VyroColors.TextPrimary)
                    }
                    if (playlists.isNotEmpty()) {
                        Text("إضافة إلى قائمة تشغيل:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        playlists.forEach { pl ->
                            TextButton(
                                onClick = {
                                    onAddTrackToPlaylist(pl.id, track.id)
                                    trackForMenu = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("+ ${pl.name}", color = VyroColors.VioletSoft)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { trackForMenu = null }) { Text("إغلاق") }
            }
        )
    }
}

@Composable
private fun VyroMiniPlayerBar(
    track: AudioTrack,
    isPlaying: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xF0171529), accentColor.copy(alpha = 0.25f))
                )
            )
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(VyroColors.SurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = VyroColors.VioletSoft)
            if (track.albumArtUri != null) {
                AsyncImage(
                    model = track.albumArtUri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, color = VyroColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = VyroColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onTogglePlay) {
            Icon(
                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "تشغيل",
                tint = Color.White
            )
        }
        IconButton(onClick = onNext) {
            Icon(Icons.Rounded.SkipNext, contentDescription = "التالي", tint = VyroColors.TextPrimary)
        }
    }
}

@Composable
private fun VyroNowPlayingOverlay(
    context: Context,
    track: AudioTrack,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onUploadToCloud: () -> Unit,
    onClose: () -> Unit
) {
    val isPlaying by VyroPlayerHost.isPlaying.collectAsState()
    val positionMs by VyroPlayerHost.positionMs.collectAsState()
    val durationMs by VyroPlayerHost.durationMs.collectAsState()
    val shuffle by VyroPlayerHost.shuffleEnabled.collectAsState()
    val repeat by VyroPlayerHost.repeatMode.collectAsState()
    val is8D by VyroPlayerHost.is8DEnabled.collectAsState()
    val speed by VyroPlayerHost.playbackSpeed.collectAsState()
    val sleepMs by VyroPlayerHost.sleepRemainingMs.collectAsState()
    val accent by VyroPlayerHost.accentColor.collectAsState()

    val safeDuration = durationMs.coerceAtLeast(track.durationMs).coerceAtLeast(1L)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.42f), Color(0xFF0C0D14), Color(0xFF07080C))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "تصغير", tint = Color.White, modifier = Modifier.size(32.dp))
                }
                Text(
                    if (track.isCloud) "تشغيل مباشر من سحابة VYRO" else "قيد التشغيل الآن",
                    color = VyroColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(onClick = onUploadToCloud) {
                    Icon(Icons.Rounded.CloudUpload, contentDescription = "رفع للسحابة", tint = VyroColors.Cyan)
                }
            }

            // Artwork Card
            Box(
                modifier = Modifier
                    .size(285.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(VyroColors.SurfaceElevated)
                    .border(1.5.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(32.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = VyroColors.VioletSoft, modifier = Modifier.size(92.dp))
                if (track.albumArtUri != null) {
                    AsyncImage(
                        model = track.albumArtUri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Title & Favorite
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        color = VyroColors.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        track.artist,
                        color = VyroColors.TextSecondary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "مفضلة",
                        tint = if (isFavorite) VyroColors.Rose else VyroColors.TextSecondary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Seekbar
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = positionMs.coerceIn(0L, safeDuration).toFloat(),
                    onValueChange = { VyroPlayerHost.seekTo(it.toLong()) },
                    valueRange = 0f..safeDuration.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = VyroColors.Violet,
                        inactiveTrackColor = Color(0x38FFFFFF)
                    )
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatDuration(positionMs), color = VyroColors.TextSecondary, fontSize = 12.sp)
                    Text(formatDuration(safeDuration), color = VyroColors.TextSecondary, fontSize = 12.sp)
                }
            }

            // Primary Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { VyroPlayerHost.toggleShuffle() }) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "عشوائي",
                        tint = if (shuffle) VyroColors.VioletSoft else VyroColors.TextSecondary
                    )
                }
                IconButton(onClick = { VyroPlayerHost.skipPrevious(context) }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "السابق", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(VyroColors.Violet)
                        .clickable { VyroPlayerHost.togglePlayPause(context) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "تشغيل",
                        tint = Color.White,
                        modifier = Modifier.size(40.dp)
                    )
                }
                IconButton(onClick = { VyroPlayerHost.skipNext(context) }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "التالي", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { VyroPlayerHost.cycleRepeatMode() }) {
                    Icon(
                        if (repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "تكرار",
                        tint = if (repeat != RepeatMode.OFF) VyroColors.VioletSoft else VyroColors.TextSecondary
                    )
                }
            }

            // Quick Studio Chips (8D, Speed, Sleep Timer)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                FilterChip(
                    selected = is8D,
                    onClick = { VyroPlayerHost.set8DEnabled(!is8D) },
                    label = { Text("صوت 8D", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.SurroundSound, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = speed != 1.0f,
                    onClick = {
                        val next = when (speed) {
                            1.0f -> 1.25f
                            1.25f -> 1.5f
                            1.5f -> 0.85f
                            else -> 1.0f
                        }
                        VyroPlayerHost.setPlaybackSpeed(next)
                    },
                    label = { Text("${speed}x", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = sleepMs > 0L,
                    onClick = {
                        val nextMin = if (sleepMs > 0L) 0 else 30
                        VyroPlayerHost.setSleepTimerMinutes(nextMin)
                    },
                    label = {
                        Text(
                            if (sleepMs > 0L) "${(sleepMs / 60000L) + 1}د" else "مؤقت",
                            fontSize = 12.sp
                        )
                    },
                    leadingIcon = { Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }
        }
    }
}

@Composable
private fun VyroStudioScreen(
    context: Context,
    bgStyle: VyroBackground,
    widgetStyle: VyroWidgetStyle,
    onSelectBg: (VyroBackground) -> Unit,
    onSelectWidget: (VyroWidgetStyle) -> Unit
) {
    val scope = rememberCoroutineScope()
    val is8D by VyroPlayerHost.is8DEnabled.collectAsState()
    val eqEnabled by VyroPlayerHost.eqEnabled.collectAsState()
    val eqBands by VyroPlayerHost.eqBands.collectAsState()
    val bass by VyroPlayerHost.bassStrength.collectAsState()
    val virt by VyroPlayerHost.virtualizerStrength.collectAsState()
    val speed by VyroPlayerHost.playbackSpeed.collectAsState()
    val sleepMs by VyroPlayerHost.sleepRemainingMs.collectAsState()

    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }

    val bandLabels = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
    val presets = listOf("Flat", "Phonk", "Bass", "Vocal", "Cinema", "Electronic")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 165.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("استوديو VYRO 6.0", color = VyroColors.TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("المعادل الصوتي، صوت 8D، الخلفيات، والويدجت", color = VyroColors.TextSecondary, fontSize = 12.sp)
        }

        // 8D & Audio Engine Card
        item {
            VyroGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = VyroColors.Cyan)
                            Column {
                                Text("محرك الصوت المحيطي 8D", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text("يدور الصوت حول رأسك بسلاسة حقيقية", color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                        }
                        Switch(checked = is8D, onCheckedChange = { VyroPlayerHost.set8DEnabled(it) })
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(VyroColors.Border))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("المعادل الصوتي (5-Band EQ)", color = VyroColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Switch(checked = eqEnabled, onCheckedChange = { VyroPlayerHost.setEqEnabled(it) })
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presets) { p ->
                            OutlinedButton(
                                onClick = { VyroPlayerHost.applyEqPreset(p) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text(p, fontSize = 12.sp, color = VyroColors.VioletSoft)
                            }
                        }
                    }

                    eqBands.forEachIndexed { idx, level ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(bandLabels.getOrElse(idx) { "" }, color = VyroColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.width(46.dp))
                            Slider(
                                value = level.toFloat(),
                                onValueChange = { VyroPlayerHost.setEqBand(idx, it.toInt()) },
                                valueRange = -1200f..1200f,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(thumbColor = VyroColors.VioletSoft, activeTrackColor = VyroColors.Violet)
                            )
                            Text("${level / 100}dB", color = VyroColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.width(38.dp))
                        }
                    }

                    Text("تعزيز الباص (Bass Boost): ${bass / 10}%", color = VyroColors.TextSecondary, fontSize = 12.sp)
                    Slider(
                        value = bass.toFloat(),
                        onValueChange = { VyroPlayerHost.setBassBoost(it.toInt()) },
                        valueRange = 0f..1000f
                    )

                    Text("اتساع المسرح (Virtualizer): ${virt / 10}%", color = VyroColors.TextSecondary, fontSize = 12.sp)
                    Slider(
                        value = virt.toFloat(),
                        onValueChange = { VyroPlayerHost.setVirtualizer(it.toInt()) },
                        valueRange = 0f..1000f
                    )

                    Text("سرعة التشغيل: ${String.format(java.util.Locale.US, "%.2fx", speed)}", color = VyroColors.TextSecondary, fontSize = 12.sp)
                    Slider(
                        value = speed,
                        onValueChange = { VyroPlayerHost.setPlaybackSpeed(it) },
                        valueRange = 0.5f..2.0f
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("مؤقت النوم:", color = VyroColors.TextSecondary, fontSize = 12.sp)
                        listOf(0 to "إيقاف", 15 to "15د", 30 to "30د", 60 to "60د").forEach { (min, label) ->
                            FilterChip(
                                selected = (min == 0 && sleepMs == 0L) || (min > 0 && sleepMs > 0L && (sleepMs / 60000L) <= min && (sleepMs / 60000L) > min - 16),
                                onClick = { VyroPlayerHost.setSleepTimerMinutes(min) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }
        }

        // 5 Backgrounds Selector
        item {
            VyroGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الخلفيات الحية (5 أنماط)", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    VyroBackground.entries.forEach { bg ->
                        val active = bg == bgStyle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) VyroColors.Violet.copy(alpha = 0.22f) else Color(0x14FFFFFF))
                                .border(1.dp, if (active) VyroColors.VioletSoft else Color.Transparent, RoundedCornerShape(14.dp))
                                .clickable { onSelectBg(bg) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(bg.title, color = VyroColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(bg.subtitle, color = VyroColors.TextSecondary, fontSize = 11.sp)
                            }
                            if (active) Icon(Icons.Rounded.Check, contentDescription = null, tint = VyroColors.VioletSoft)
                        }
                    }
                }
            }
        }

        // 14 Widget Styles Selector
        item {
            VyroGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("أشكال الويدجت (14 تصميم للشاشة الرئيسية)", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(VyroWidgetStyle.entries) { style ->
                            val selected = style == widgetStyle
                            Column(
                                modifier = Modifier
                                    .width(120.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(style.startColor), Color(style.endColor))
                                        )
                                    )
                                    .border(
                                        if (selected) 2.dp else 1.dp,
                                        if (selected) VyroColors.VioletSoft else VyroColors.Border,
                                        RoundedCornerShape(16.dp)
                                    )
                                    .clickable { onSelectWidget(style) }
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    if (style.isSquare) "مربع" else "عريض",
                                    color = Color(style.accentColor),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(style.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Direct GitHub Updater & About
        item {
            VyroGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = VyroColors.Emerald)
                        Column {
                            Text("تحديثات VYRO المباشرة", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("الإصدار المثبّت: v${VyroUpdater.currentVersionName(context)} • تطوير: محمد طارق", color = VyroColors.TextSecondary, fontSize = 11.sp)
                        }
                    }

                    Button(
                        onClick = {
                            updateStatus = "جاري فحص أحدث إصدار على GitHub..."
                            scope.launch {
                                VyroUpdater.checkForUpdate(context)
                                    .onSuccess { info ->
                                        updateInfo = info
                                        updateStatus = if (info.isNewer) {
                                            "يتوفر تحديث جديد: ${info.latestTag}"
                                        } else {
                                            "أنت تستخدم أحدث إصدار (${info.latestTag}) ✓"
                                        }
                                    }
                                    .onFailure { e ->
                                        updateStatus = e.localizedMessage
                                    }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Violet)
                    ) {
                        Text("فحص التحديثات الآن", color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    updateStatus?.let { Text(it, color = VyroColors.TextSecondary, fontSize = 12.sp) }

                    updateInfo?.takeIf { it.isNewer }?.let { info ->
                        Button(
                            onClick = {
                                scope.launch {
                                    VyroUpdater.downloadAndInstall(context, info.apkUrl) { p ->
                                        downloadProgress = p
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Emerald)
                        ) {
                            Text("تنزيل وتثبيت ${info.latestTag}", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }

                    downloadProgress?.let { p ->
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
