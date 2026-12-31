package com.mohamedtarek.vyromusic

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class VyroRenderersFactory(
    context: Context,
    private val dspProcessor: VyroDspAudioProcessor,
    private val preferSoftwareVideo: Boolean = false
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        if (preferSoftwareVideo) {
            setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                if (mimeType.startsWith("video/")) all.filter { it.softwareOnly } + all.filter { !it.softwareOnly } else all
            }
        }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        val bufferProvider = DefaultAudioTrackBufferSizeProvider.Builder()
            .setMinPcmBufferDurationUs(400_000)
            .setMaxPcmBufferDurationUs(1_000_000)
            .setPcmBufferMultiplicationFactor(4)
            .build()
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioTrackBufferSizeProvider(bufferProvider)
            .setAudioProcessors(arrayOf(dspProcessor))
            .build()
    }
}

/**
 * Guarantees Android SystemUI, Samsung Now Bar, Lock Screen, Notification Shade, Bluetooth & Car controls
 * ALWAYS display and execute BOTH Previous (|<) and Next (>|) buttons seamlessly!
 */
class VyroSessionPlayer(
    private val serviceContext: Context,
    player: Player
) : ForwardingPlayer(player) {

    private fun withSkipCommands(base: Player.Commands): Player.Commands {
        return base.buildUpon()
            .addAll(
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
            )
            .build()
    }

    override fun getAvailableCommands(): Player.Commands = withSkipCommands(super.getAvailableCommands())

    override fun isCommandAvailable(command: Int): Boolean {
        return when (command) {
            COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> true
            else -> super.isCommandAvailable(command)
        }
    }

    override fun hasNextMediaItem(): Boolean = true
    override fun hasPreviousMediaItem(): Boolean = true

    override fun seekToNext() {
        VyroPlayerHost.smartNext(serviceContext)
    }

    override fun seekToNextMediaItem() {
        VyroPlayerHost.smartNext(serviceContext)
    }

    override fun seekToPrevious() {
        VyroPlayerHost.smartPrev(serviceContext)
    }

    override fun seekToPreviousMediaItem() {
        VyroPlayerHost.smartPrev(serviceContext)
    }
}

object VyroPlayerHost {
    val sharedDspProcessor = VyroDspAudioProcessor(forceLocal8D = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var pendingAction: (() -> Unit)? = null
    private var mediaObserver: ContentObserver? = null
    private var saveCounter = 0
    private var lastScanMs = 0L
    private var playJob: Job? = null
    private var playToken = 0L
    private var consecutiveErrors = 0
    private var playSessionStartMs = 0L

    private val _tracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val tracks: StateFlow<List<AudioTrack>> = _tracks.asStateFlow()

    private val _queue = MutableStateFlow<List<AudioTrack>>(emptyList())
    val queue: StateFlow<List<AudioTrack>> = _queue.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _currentTrack = MutableStateFlow<AudioTrack?>(null)
    val currentTrack: StateFlow<AudioTrack?> = _currentTrack.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
    val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    private val _dspUiVersion = MutableStateFlow(1)
    val dspUiVersion: StateFlow<Int> = _dspUiVersion.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _playbackPitch = MutableStateFlow(1.0f)
    val playbackPitch: StateFlow<Float> = _playbackPitch.asStateFlow()

    private val _crossfadeSec = MutableStateFlow(0)
    val crossfadeSec: StateFlow<Int> = _crossfadeSec.asStateFlow()

    private val _sleepRemainingMs = MutableStateFlow(0L)
    val sleepRemainingMs: StateFlow<Long> = _sleepRemainingMs.asStateFlow()

    private val _accentColor = MutableStateFlow(VyroColors.Primary)
    val accentColor: StateFlow<Color> = _accentColor.asStateFlow()

    private val _secondaryColor = MutableStateFlow(Color(0xFF1A1438))
    val secondaryColor: StateFlow<Color> = _secondaryColor.asStateFlow()

    private val _statsRefresh = MutableStateFlow(0)
    val statsRefresh: StateFlow<Int> = _statsRefresh.asStateFlow()

    fun initPrefs(context: Context) {
        appContext = context.applicationContext
        VyroDspController.loadFromPrefs(VyroPrefs.prefs(context))
        _crossfadeSec.value = VyroPrefs.getCrossfadeSec(context)
        _dspUiVersion.value = VyroDspController.version
        registerMediaObserver(context.applicationContext)
    }

    private fun registerMediaObserver(context: Context) {
        if (mediaObserver != null) return
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { scanDeviceAudio(context, force = true) }
        }
        runCatching {
            context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, obs)
            mediaObserver = obs
        }
    }

    private fun flushListeningTime() {
        val ctx = appContext ?: return
        if (playSessionStartMs > 0L) {
            val sec = (System.currentTimeMillis() - playSessionStartMs) / 1000L
            if (sec >= 2L) {
                VyroPrefs.addListeningSeconds(ctx, sec)
                _statsRefresh.value += 1
            }
            playSessionStartMs = 0L
        }
    }

    fun attachService(context: Context, exoPlayer: ExoPlayer) {
        appContext = context.applicationContext
        VyroDspController.loadFromPrefs(VyroPrefs.prefs(context))
        _crossfadeSec.value = VyroPrefs.getCrossfadeSec(context)
        _dspUiVersion.value = VyroDspController.version
        player = exoPlayer

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (isPlaying) playSessionStartMs = System.currentTimeMillis() else flushListeningTime()
                appContext?.let { ctx ->
                    _currentTrack.value?.let { t ->
                        if (!t.isCloud && t.id > 0) VyroPrefs.saveLastPlayback(ctx, t.id, exoPlayer.currentPosition, t)
                    }
                    VyroWidgetProvider.updateAllWidgets(ctx)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    consecutiveErrors = 0
                    _durationMs.value = exoPlayer.duration.coerceAtLeast(0L)
                } else if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                VyroDevLogger.error("AUDIO", "ExoPlayer error: ${error.errorCodeName}")
                val ctx = appContext ?: return
                consecutiveErrors++
                if (consecutiveErrors <= 3 && _queue.value.size > 1) {
                    smartNext(ctx)
                }
            }
        })

        pendingAction?.invoke()
        pendingAction = null
    }

    fun detachService() { flushListeningTime(); player = null }

    fun tickPlayback() {
        val p = player ?: return
        if (p.isPlaying) {
            val pos = p.currentPosition.coerceAtLeast(0L)
            val dur = p.duration.coerceAtLeast(0L)
            if (kotlin.math.abs(pos - _positionMs.value) >= 250L) _positionMs.value = pos
            if (dur > 0L) _durationMs.value = dur

            val cf = _crossfadeSec.value
            if (cf > 0 && dur > cf * 2000L) {
                val window = cf * 1000L
                val rem = dur - pos
                p.volume = when {
                    rem in 1..window -> (rem.toFloat() / window.toFloat()).coerceIn(0.12f, 1f)
                    pos in 0..window -> (pos.toFloat() / window.toFloat()).coerceIn(0.20f, 1f)
                    else -> 1f
                }
            } else if (p.volume != 1f) {
                p.volume = 1f
            }

            saveCounter++
            if (saveCounter >= 6) {
                saveCounter = 0
                val ctx = appContext
                val tr = _currentTrack.value
                if (ctx != null && tr != null && !tr.isCloud && tr.id > 0) VyroPrefs.saveLastPlayback(ctx, tr.id, pos, tr)
            }
        }
        if (_sleepRemainingMs.value > 0L) {
            val next = (_sleepRemainingMs.value - 500L).coerceAtLeast(0L)
            _sleepRemainingMs.value = next
            if (next == 0L && p.isPlaying) p.pause()
        }
    }

    fun scanDeviceAudio(context: Context, force: Boolean = false) {
        appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (!force && _tracks.value.isNotEmpty() && (now - lastScanMs) < 8_000L) return
        lastScanMs = now
        scope.launch(Dispatchers.IO) {
            val found = mutableListOf<AudioTrack>()
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = buildList {
                add(MediaStore.Audio.Media._ID); add(MediaStore.Audio.Media.TITLE)
                add(MediaStore.Audio.Media.ARTIST); add(MediaStore.Audio.Media.ALBUM)
                add(MediaStore.Audio.Media.DURATION); add(MediaStore.Audio.Media.SIZE)
                add(MediaStore.Audio.Media.DATE_ADDED); add(MediaStore.Audio.Media.DATA)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    add(MediaStore.Audio.Media.IS_TRASHED); add(MediaStore.Audio.Media.IS_PENDING)
                }
            }.toTypedArray()

            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 3000 AND ${MediaStore.Audio.Media.SIZE} > 0"
            runCatching {
                context.contentResolver.query(uri, projection, selection, null, "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                    val dataCol = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                    val trashedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.getColumnIndex(MediaStore.Audio.Media.IS_TRASHED) else -1
                    val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.getColumnIndex(MediaStore.Audio.Media.IS_PENDING) else -1

                    while (c.moveToNext()) {
                        if (trashedCol >= 0 && c.getInt(trashedCol) != 0) continue
                        if (pendingCol >= 0 && c.getInt(pendingCol) != 0) continue
                        val id = c.getLong(idCol)
                        val path = if (dataCol >= 0) c.getString(dataCol) else null
                        val contentUri = ContentUris.withAppendedId(uri, id)
                        val exists = if (!path.isNullOrBlank()) {
                            val f = File(path)
                            if (f.exists()) f.length() > 0L
                            else runCatching { context.contentResolver.openAssetFileDescriptor(contentUri, "r")?.use { true } ?: false }.getOrDefault(false)
                        } else runCatching { context.contentResolver.openAssetFileDescriptor(contentUri, "r")?.use { true } ?: false }.getOrDefault(false)
                        if (!exists) continue
                        val folder = if (!path.isNullOrBlank()) File(path).parentFile?.name ?: "Music" else "Music"
                        found.add(
                            AudioTrack(
                                id = id,
                                title = c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Audio Track",
                                artist = c.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist",
                                album = c.getString(albumCol)?.takeIf { it.isNotBlank() } ?: "Album",
                                durationMs = c.getLong(durCol),
                                uriString = contentUri.toString(),
                                filePath = path,
                                folderName = folder,
                                sizeBytes = c.getLong(sizeCol),
                                dateAdded = c.getLong(dateCol)
                            )
                        )
                    }
                }
            }

            val validIds = found.map { it.id }.toSet()
            _tracks.value = found
            if (found.isNotEmpty()) {
                scope.launch { VyroArtworkCache.prewarmThumbnails(context, found.take(24)) }
            }
            if (_queue.value.isNotEmpty()) {
                val cleaned = _queue.value.filter { it.isCloud || it.id < 0 || it.id in validIds }
                _queue.value = if (cleaned.isNotEmpty()) cleaned else found
            } else if (found.isNotEmpty()) _queue.value = found

            if (_currentTrack.value == null && found.isNotEmpty()) {
                val lastId = VyroPrefs.getLastTrackId(context)
                val lastPos = VyroPrefs.getLastPosMs(context)
                val restored = found.firstOrNull { it.id == lastId }
                if (restored != null) {
                    _queue.value = found
                    _currentTrack.value = restored
                    _currentIndex.value = found.indexOfFirst { it.id == restored.id }.coerceAtLeast(0)
                    _positionMs.value = lastPos.coerceAtMost(restored.durationMs)
                    _durationMs.value = restored.durationMs
                    updateArtworkPalette(context, restored)
                }
            }
        }
    }

    private fun ensureServiceAndRun(context: Context, action: () -> Unit) {
        appContext = context.applicationContext
        if (player != null) action()
        else {
            pendingAction = action
            runCatching { ContextCompat.startForegroundService(context.applicationContext, Intent(context.applicationContext, VyroPlaybackService::class.java)) }
        }
    }

    fun addToQueueNext(track: AudioTrack) {
        val cur = _queue.value.toMutableList()
        if (cur.isEmpty()) {
            _queue.value = listOf(track)
            return
        }
        val insertIdx = (_currentIndex.value + 1).coerceIn(0, cur.size)
        cur.add(insertIdx, track)
        _queue.value = cur
    }

    fun playTrack(context: Context, track: AudioTrack, newQueue: List<AudioTrack>? = null, seekToMs: Long = 0L) {
        if (newQueue != null && newQueue.isNotEmpty()) _queue.value = newQueue
        else if (_queue.value.size <= 1 && _tracks.value.isNotEmpty() && !track.isCloud && track.id > 0) _queue.value = _tracks.value
        else if (_queue.value.isEmpty()) _queue.value = listOf(track)

        val idx = _queue.value.indexOfFirst { it.id == track.id && it.uriString == track.uriString }
        _currentIndex.value = if (idx >= 0) idx else 0
        _currentTrack.value = track
        _positionMs.value = seekToMs
        _durationMs.value = track.durationMs
        if (!track.isCloud && track.id > 0) {
            VyroPrefs.saveLastPlayback(context, track.id, seekToMs, track)
            VyroPrefs.pushRecentId(context, track.id)
            VyroPrefs.incrementPlayCount(context, track.id)
            _statsRefresh.value += 1
        }
        updateArtworkPalette(context, track)

        // Promptly start foreground service while BroadcastReceiver/Activity is active (Android 14+ safe)
        if (player == null) {
            runCatching {
                ContextCompat.startForegroundService(
                    context.applicationContext,
                    Intent(context.applicationContext, VyroPlaybackService::class.java)
                )
            }
        }
        val token = ++playToken
        playJob?.cancel()
        playJob = scope.launch {
            val artBytes = withContext(Dispatchers.IO) {
                if (!track.isCloud) VyroArtworkCache.getArtworkJpegBytes(context, track) else null
            }
            if (token != playToken) return@launch
            ensureServiceAndRun(context) {
                if (token != playToken) return@ensureServiceAndRun
                val p = player ?: return@ensureServiceAndRun
                val metaBuilder = MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                if (artBytes != null && artBytes.isNotEmpty()) {
                    metaBuilder.setArtworkData(artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }
                val mediaItem = MediaItem.Builder()
                    .setMediaId(track.id.toString())
                    .setUri(track.uriString)
                    .setMediaMetadata(metaBuilder.build())
                    .build()
                p.volume = 1f
                p.setMediaItem(mediaItem)
                p.playbackParameters = PlaybackParameters(_playbackSpeed.value, _playbackPitch.value)
                p.prepare()
                if (seekToMs > 0L) p.seekTo(seekToMs)
                p.play()
                VyroWidgetProvider.updateAllWidgets(context)
            }
        }
    }

    fun playVideoAsBackgroundAudio(context: Context, video: VideoItem, startPosMs: Long = 0L) {
        val pseudoTrack = AudioTrack(
            id = -video.id, title = video.title, artist = "VYRO Video Audio", album = video.folderName,
            durationMs = video.durationMs, uriString = video.uriString, filePath = video.filePath,
            folderName = video.folderName, sizeBytes = video.sizeBytes, dateAdded = video.dateAdded
        )
        _currentTrack.value = pseudoTrack; _queue.value = listOf(pseudoTrack); _currentIndex.value = 0

        ensureServiceAndRun(context) {
            val p = player ?: return@ensureServiceAndRun
            p.setMediaItem(MediaItem.Builder().setUri(video.uriString).setMediaMetadata(MediaMetadata.Builder().setTitle(video.title).setArtist("VYRO Video Audio").build()).build())
            p.prepare()
            if (startPosMs > 0L) p.seekTo(startPosMs)
            p.play()
            VyroWidgetProvider.updateAllWidgets(context)
        }
    }

    fun playCloudStream(context: Context, item: CloudTrackItem, accessToken: String) {
        val streamUrl = "https://www.googleapis.com/drive/v3/files/${item.id}?alt=media"
        val cloudTrack = AudioTrack(
            id = item.id.hashCode().toLong(), title = item.name.substringBeforeLast('.'), artist = "VYRO Cloud",
            album = "Google Drive", durationMs = 0L, uriString = streamUrl, filePath = null,
            folderName = "VYRO Cloud", sizeBytes = item.sizeBytes, dateAdded = System.currentTimeMillis() / 1000L,
            isCloud = true, cloudFileId = item.id
        )
        _currentTrack.value = cloudTrack; _queue.value = listOf(cloudTrack); _currentIndex.value = 0
        _accentColor.value = VyroColors.Secondary; _secondaryColor.value = Color(0xFF132238)

        ensureServiceAndRun(context) {
            val p = player ?: return@ensureServiceAndRun
            val dsFactory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(mapOf("Authorization" to "Bearer $accessToken"))
            val mediaItem = MediaItem.Builder().setUri(streamUrl).setMediaMetadata(MediaMetadata.Builder().setTitle(cloudTrack.title).setArtist("VYRO Cloud").build()).build()
            p.setMediaSource(ProgressiveMediaSource.Factory(dsFactory).createMediaSource(mediaItem))
            p.playbackParameters = PlaybackParameters(_playbackSpeed.value, _playbackPitch.value)
            p.prepare(); p.play()
            VyroWidgetProvider.updateAllWidgets(context)
        }
    }

    private fun resolveColdFallbackTrack(context: Context): Pair<AudioTrack, Long>? {
        _currentTrack.value?.let { return it to _positionMs.value }
        _tracks.value.firstOrNull()?.let { return it to 0L }
        val lastUri = VyroPrefs.getLastUri(context)
        if (lastUri.isBlank()) return null
        val restored = AudioTrack(
            id = VyroPrefs.getLastTrackId(context).takeIf { it > 0L } ?: 1L,
            title = VyroPrefs.getLastTitle(context),
            artist = VyroPrefs.getLastArtist(context),
            album = "VYRO",
            durationMs = 0L,
            uriString = lastUri,
            filePath = VyroPrefs.getLastFilePath(context).ifBlank { null },
            folderName = "Music",
            sizeBytes = 0L,
            dateAdded = 0L
        )
        scanDeviceAudio(context, force = true)
        return restored to VyroPrefs.getLastPosMs(context)
    }

    fun smartTogglePlay(context: Context) {
        val p = player
        if (p == null) {
            val (fallback, pos) = resolveColdFallbackTrack(context) ?: return
            playTrack(context, fallback, if (_queue.value.size > 1) _queue.value else _tracks.value.ifEmpty { listOf(fallback) }, seekToMs = pos)
            return
        }
        if (p.isPlaying) p.pause()
        else if (p.mediaItemCount == 0) {
            val (fallback, pos) = resolveColdFallbackTrack(context) ?: return
            playTrack(context, fallback, if (_queue.value.size > 1) _queue.value else _tracks.value.ifEmpty { listOf(fallback) }, seekToMs = pos)
        } else p.play()
        VyroWidgetProvider.updateAllWidgets(context)
    }

    fun pauseIfPlaying() { player?.let { if (it.isPlaying) it.pause() } }

    fun smartNext(context: Context) {
        val q = if (_queue.value.size > 1) _queue.value else _tracks.value.ifEmpty { _queue.value }
        if (q.isEmpty()) {
            val (fallback, pos) = resolveColdFallbackTrack(context) ?: return
            playTrack(context, fallback, listOf(fallback), seekToMs = pos)
            return
        }
        val curIdx = q.indexOfFirst { it.id == _currentTrack.value?.id }.coerceAtLeast(_currentIndex.value)
        val nextIdx = if (_shuffleEnabled.value && q.size > 1) (q.indices - curIdx).random() else (curIdx + 1) % q.size
        playTrack(context, q[nextIdx], q)
    }

    fun smartPrev(context: Context) {
        val q = if (_queue.value.size > 1) _queue.value else _tracks.value.ifEmpty { _queue.value }
        if (q.isEmpty()) {
            val (fallback, pos) = resolveColdFallbackTrack(context) ?: return
            playTrack(context, fallback, listOf(fallback), seekToMs = pos)
            return
        }
        val curIdx = q.indexOfFirst { it.id == _currentTrack.value?.id }.coerceAtLeast(_currentIndex.value)
        val prevIdx = if (curIdx <= 0) q.lastIndex else curIdx - 1
        playTrack(context, q[prevIdx], q)
    }

    fun jumpToQueueIndex(context: Context, index: Int) {
        val q = _queue.value
        if (index !in q.indices || index == _currentIndex.value) return
        playTrack(context, q[index], q)
    }

    fun getLivePositionMs(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: _positionMs.value

    fun seekTo(ms: Long) { player?.seekTo(ms.coerceAtLeast(0L)); _positionMs.value = ms.coerceAtLeast(0L) }
    fun seekBy(deltaMs: Long) { seekTo((_positionMs.value + deltaMs).coerceIn(0L, _durationMs.value.coerceAtLeast(1L))) }
    fun toggleShuffle() { _shuffleEnabled.value = !_shuffleEnabled.value }
    fun cycleRepeatMode() {
        _repeatMode.value = when (_repeatMode.value) { RepeatMode.OFF -> RepeatMode.ALL; RepeatMode.ALL -> RepeatMode.ONE; RepeatMode.ONE -> RepeatMode.OFF }
    }

    fun setCrossfadeSec(context: Context, sec: Int) {
        val c = sec.coerceIn(0, 12)
        _crossfadeSec.value = c
        VyroPrefs.setCrossfadeSec(context, c)
    }

    fun executeSmartTouchAction(context: Context, action: SmartTouchAction) {
        when (action) {
            SmartTouchAction.NEXT -> smartNext(context)
            SmartTouchAction.PREV -> smartPrev(context)
            SmartTouchAction.TOGGLE_8D -> set8DEnabled(context, !VyroDspController.spatial8DEnabled)
            SmartTouchAction.SEEK_FWD_15 -> seekBy(15_000L)
            SmartTouchAction.SEEK_BACK_15 -> seekBy(-15_000L)
            SmartTouchAction.BOOST_BASS -> setBass(context, if (VyroDspController.bassStrength >= 60) 15 else 85)
        }
    }

    private fun commitDsp(context: Context) {
        VyroDspController.bump()
        VyroDspController.saveToPrefs(VyroPrefs.prefs(context))
        _dspUiVersion.value = VyroDspController.version
    }

    fun set8DEnabled(context: Context, enabled: Boolean) { VyroDspController.spatial8DEnabled = enabled; commitDsp(context) }
    fun set8DSpeed(context: Context, speed: Float) { VyroDspController.spatial8DSpeed = speed.coerceIn(0.3f, 3.0f); commitDsp(context) }
    fun setFounderWarmth(context: Context, enabled: Boolean) { VyroDspController.founderMasterWarmth = enabled; commitDsp(context) }
    fun setEqEnabled(context: Context, enabled: Boolean) { VyroDspController.eqEnabled = enabled; commitDsp(context) }
    fun setEqBand(context: Context, index: Int, value: Float) {
        val v = value.coerceIn(-1f, 1f)
        when (index) { 0 -> VyroDspController.band0 = v; 1 -> VyroDspController.band1 = v; 2 -> VyroDspController.band2 = v; 3 -> VyroDspController.band3 = v; 4 -> VyroDspController.band4 = v }
        VyroDspController.activePresetId = "custom"; commitDsp(context)
    }
    fun applyPreset(context: Context, preset: VyroAudioPreset) { VyroDspController.applyPreset(preset); VyroDspController.saveToPrefs(VyroPrefs.prefs(context)); _dspUiVersion.value = VyroDspController.version }
    fun setBass(context: Context, v: Int) { VyroDspController.bassStrength = v.coerceIn(0, 100); commitDsp(context) }
    fun setVirtualizer(context: Context, v: Int) { VyroDspController.virtualizerStrength = v.coerceIn(0, 100); commitDsp(context) }
    fun setLuxuryTone(context: Context, v: Int) { VyroDspController.luxuryTone = v.coerceIn(0, 100); commitDsp(context) }
    fun setVocalClarity(context: Context, v: Int) { VyroDspController.vocalClarity = v.coerceIn(0, 100); commitDsp(context) }
    fun setMegaAmp(context: Context, v: Int) { VyroDspController.loudnessGain = v.coerceIn(0, 100); commitDsp(context) }
    fun resetEq(context: Context) { VyroDspController.resetEqOnly(); VyroDspController.saveToPrefs(VyroPrefs.prefs(context)); _dspUiVersion.value = VyroDspController.version }
    fun resetEnhancers(context: Context) { VyroDspController.resetEnhancersOnly(); VyroDspController.saveToPrefs(VyroPrefs.prefs(context)); _dspUiVersion.value = VyroDspController.version }
    fun resetAllAudio(context: Context) {
        VyroDspController.resetAllAudioDefaults(); VyroDspController.saveToPrefs(VyroPrefs.prefs(context))
        setPlaybackSpeed(1.0f); setPlaybackPitch(1.0f); setSleepTimerMinutes(0); _dspUiVersion.value = VyroDspController.version
    }
    fun setPlaybackSpeed(speed: Float) { val c = speed.coerceIn(0.5f, 2.0f); _playbackSpeed.value = c; player?.playbackParameters = PlaybackParameters(c, _playbackPitch.value) }
    fun setPlaybackPitch(pitch: Float) { val c = pitch.coerceIn(0.6f, 1.5f); _playbackPitch.value = c; player?.playbackParameters = PlaybackParameters(_playbackSpeed.value, c) }
    fun setSleepTimerMinutes(minutes: Int) { _sleepRemainingMs.value = if (minutes <= 0) 0L else minutes * 60_000L }

    private fun handleTrackEnded() {
        val ctx = appContext ?: return
        when (_repeatMode.value) {
            RepeatMode.ONE -> { player?.seekTo(0L); player?.play() }
            RepeatMode.ALL -> smartNext(ctx)
            RepeatMode.OFF -> { if (_currentIndex.value in 0 until _queue.value.lastIndex) smartNext(ctx) }
        }
    }

    private fun updateArtworkPalette(context: Context, track: AudioTrack) {
        scope.launch {
            val (c1, c2) = VyroArtworkCache.loadTrackColors(context, track)
            _accentColor.value = c1; _secondaryColor.value = c2
        }
    }
}

class VyroPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val btReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context ?: return
            val action = intent?.action ?: return
            val dev = VyroBluetoothEngine.extractDeviceExtra(intent) ?: return
            val isConnected = when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> true
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED
                else -> false
            }
            if (isConnected) {
                val cat = VyroBluetoothEngine.classifyDevice(dev)
                val prof = VyroBluetoothEngine.loadProfile(VyroPrefs.prefs(ctx), dev.address, cat)
                VyroBluetoothEngine.applyProfileToDsp(ctx, prof)
                if (cat == BtDeviceCategory.CAR_AUDIO && prof.forceCarMusic) VyroBluetoothEngine.forceCarAudioMusicMode(ctx, prof.carTargetVolumePercent)
                if (prof.autoPlayOnConnect && !VyroPlayerHost.isPlaying.value) {
                    Handler(Looper.getMainLooper()).postDelayed({ VyroPlayerHost.smartTogglePlay(ctx) }, 600L)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val notifProvider = DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(R.drawable.ic_vyro_fg)
        }
        setMediaNotificationProvider(notifProvider)

        val renderersFactory = VyroRenderersFactory(this, VyroPlayerHost.sharedDspProcessor, false)
        val audioAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        val player = ExoPlayer.Builder(this, renderersFactory).setAudioAttributes(audioAttributes, true).setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_LOCAL).build()
        val openAppIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val sessionPlayer = VyroSessionPlayer(this, player)

        exoPlayer = player
        mediaSession = MediaSession.Builder(this, sessionPlayer).setSessionActivity(openAppIntent).build()
        VyroPlayerHost.attachService(this, player)

        runCatching {
            val filter = IntentFilter().apply { addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(btReceiver, filter, Context.RECEIVER_EXPORTED) else registerReceiver(btReceiver, filter)
        }
        serviceScope.launch { while (isActive) { VyroPlayerHost.tickPlayback(); delay(500L) } }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession
    override fun onTaskRemoved(rootIntent: Intent?) { val p = exoPlayer; if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf() }
    override fun onDestroy() {
        runCatching { unregisterReceiver(btReceiver) }
        serviceScope.cancel(); VyroPlayerHost.detachService()
        mediaSession?.release(); exoPlayer?.release()
        mediaSession = null; exoPlayer = null
        super.onDestroy()
    }
}
