package com.mohamedtarek.vyromusic

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Real-time Stereo 8D Spatial Panning AudioProcessor (works live on both Music & Video).
 */
class Vyro8DAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var enabled8D: Boolean = false

    private var phase: Double = 0.0
    private var sampleRateHz: Double = 44100.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate.toDouble().coerceAtLeast(8000.0)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val out = replaceOutputBuffer(remaining)
        if (!enabled8D) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val stepPerFrame = (2.0 * PI * 0.14) / sampleRateHz // ~7 seconds per full 360-degree orbit
        var pos = inputBuffer.position()
        val limit = inputBuffer.limit()

        while (pos + 3 < limit) {
            val leftSample = inputBuffer.getShort(pos).toInt()
            val rightSample = inputBuffer.getShort(pos + 2).toInt()

            val pan = sin(phase) * 0.82 // -0.82 .. +0.82
            val angle = (pan + 1.0) * (PI / 4.0)
            val leftGain = 0.25 + 0.85 * cos(angle)
            val rightGain = 0.25 + 0.85 * sin(angle)

            val monoBlend = (leftSample + rightSample) * 0.15
            val newL = (leftSample * leftGain + monoBlend * leftGain).toInt().coerceIn(-32768, 32767)
            val newR = (rightSample * rightGain + monoBlend * rightGain).toInt().coerceIn(-32768, 32767)

            out.putShort(newL.toShort())
            out.putShort(newR.toShort())

            phase += stepPerFrame
            if (phase > 2.0 * PI) phase -= 2.0 * PI
            pos += 4
        }
        inputBuffer.position(limit)
        out.flip()
    }
}

class VyroRenderersFactory(
    context: Context,
    private val processor8D: Vyro8DAudioProcessor,
    private val preferSoftwareVideo: Boolean = false
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        if (preferSoftwareVideo) {
            setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                val all = MediaCodecSelector.DEFAULT.getDecoderInfos(
                    mimeType,
                    requiresSecureDecoder,
                    requiresTunnelingDecoder
                )
                if (mimeType.startsWith("video/")) {
                    all.filter { it.softwareOnly } + all.filter { !it.softwareOnly }
                } else {
                    all
                }
            }
        }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        return DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(processor8D))
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
    }
}

object VyroPlayerHost {
    val shared8DProcessor = Vyro8DAudioProcessor()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var pendingAction: (() -> Unit)? = null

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

    private val _is8DEnabled = MutableStateFlow(false)
    val is8DEnabled: StateFlow<Boolean> = _is8DEnabled.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _eqEnabled = MutableStateFlow(true)
    val eqEnabled: StateFlow<Boolean> = _eqEnabled.asStateFlow()

    private val _eqBands = MutableStateFlow(listOf(0, 0, 0, 0, 0)) // -1500..1500 millibels
    val eqBands: StateFlow<List<Int>> = _eqBands.asStateFlow()

    private val _bassStrength = MutableStateFlow(0) // 0..1000
    val bassStrength: StateFlow<Int> = _bassStrength.asStateFlow()

    private val _virtualizerStrength = MutableStateFlow(0) // 0..1000
    val virtualizerStrength: StateFlow<Int> = _virtualizerStrength.asStateFlow()

    private val _sleepRemainingMs = MutableStateFlow(0L)
    val sleepRemainingMs: StateFlow<Long> = _sleepRemainingMs.asStateFlow()

    private val _accentColor = MutableStateFlow(VyroColors.Violet)
    val accentColor: StateFlow<Color> = _accentColor.asStateFlow()

    private val _secondaryColor = MutableStateFlow(VyroColors.Cyan)
    val secondaryColor: StateFlow<Color> = _secondaryColor.asStateFlow()

    fun attachService(context: Context, exoPlayer: ExoPlayer) {
        appContext = context.applicationContext
        player = exoPlayer
        setupAudioEffects(exoPlayer.audioSessionId)

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                appContext?.let { VyroWidgetProvider.updateAllWidgets(it) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    _durationMs.value = exoPlayer.duration.coerceAtLeast(0L)
                } else if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                setupAudioEffects(audioSessionId)
            }
        })

        pendingAction?.invoke()
        pendingAction = null
    }

    fun detachService() {
        releaseEffects()
        player = null
    }

    private fun setupAudioEffects(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        releaseEffects()
        runCatching {
            equalizer = Equalizer(0, sessionId).apply {
                enabled = _eqEnabled.value
                applyEqBandsInternal(this, _eqBands.value)
            }
        }
        runCatching {
            bassBoost = BassBoost(0, sessionId).apply {
                enabled = _bassStrength.value > 0
                setStrength(_bassStrength.value.toShort())
            }
        }
        runCatching {
            virtualizer = Virtualizer(0, sessionId).apply {
                enabled = _virtualizerStrength.value > 0
                setStrength(_virtualizerStrength.value.toShort())
            }
        }
    }

    private fun releaseEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
    }

    private fun applyEqBandsInternal(eq: Equalizer, levels: List<Int>) {
        val count = eq.numberOfBands.toInt().coerceAtMost(levels.size)
        val range = eq.bandLevelRange
        val minLv = range[0].toInt()
        val maxLv = range[1].toInt()
        for (i in 0 until count) {
            eq.setBandLevel(i.toShort(), levels[i].coerceIn(minLv, maxLv).toShort())
        }
    }

    fun tickPlayback() {
        val p = player ?: return
        if (p.isPlaying) {
            _positionMs.value = p.currentPosition.coerceAtLeast(0L)
            if (p.duration > 0L) _durationMs.value = p.duration
        }
        if (_sleepRemainingMs.value > 0L) {
            val next = (_sleepRemainingMs.value - 500L).coerceAtLeast(0L)
            _sleepRemainingMs.value = next
            if (next == 0L && p.isPlaying) {
                p.pause()
            }
        }
    }

    fun scanDeviceAudio(context: Context) {
        appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val found = mutableListOf<AudioTrack>()
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DATA
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 5000"
            val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

            runCatching {
                context.contentResolver.query(uri, projection, selection, null, sortOrder)?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                    val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                    val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)

                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val contentUri = ContentUris.withAppendedId(uri, id)
                        val albumId = c.getLong(albumIdCol)
                        val artUri = ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"),
                            albumId
                        ).toString()
                        val path = c.getString(dataCol) ?: ""
                        val folder = File(path).parentFile?.name ?: "Music"
                        found.add(
                            AudioTrack(
                                id = id,
                                title = c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "مقطع صوتي",
                                artist = c.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "فنان غير معروف",
                                album = c.getString(albumCol)?.takeIf { it.isNotBlank() } ?: "ألبوم عام",
                                durationMs = c.getLong(durCol),
                                uriString = contentUri.toString(),
                                albumArtUri = artUri,
                                folderName = folder,
                                sizeBytes = c.getLong(sizeCol),
                                dateAdded = c.getLong(dateCol)
                            )
                        )
                    }
                }
            }
            _tracks.value = found
            if (_queue.value.isEmpty() && found.isNotEmpty()) {
                _queue.value = found
            }
        }
    }

    private fun ensureServiceAndRun(context: Context, action: () -> Unit) {
        appContext = context.applicationContext
        if (player != null) {
            action()
        } else {
            pendingAction = action
            runCatching {
                ContextCompat.startForegroundService(
                    context.applicationContext,
                    Intent(context.applicationContext, VyroPlaybackService::class.java)
                )
            }
        }
    }

    fun playTrack(context: Context, track: AudioTrack, newQueue: List<AudioTrack>? = null) {
        if (newQueue != null && newQueue.isNotEmpty()) {
            _queue.value = newQueue
        } else if (_queue.value.isEmpty()) {
            _queue.value = listOf(track)
        }
        val idx = _queue.value.indexOfFirst { it.id == track.id && it.uriString == track.uriString }
        _currentIndex.value = if (idx >= 0) idx else 0
        _currentTrack.value = track
        updateArtworkPalette(context, track.albumArtUri)

        ensureServiceAndRun(context) {
            val p = player ?: return@ensureServiceAndRun
            val mediaItem = MediaItem.Builder()
                .setUri(track.uriString)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.artist)
                        .setAlbumTitle(track.album)
                        .setArtworkUri(track.albumArtUri?.let { Uri.parse(it) })
                        .build()
                )
                .build()
            p.setMediaItem(mediaItem)
            p.playbackParameters = PlaybackParameters(_playbackSpeed.value)
            p.prepare()
            p.play()
            VyroWidgetProvider.updateAllWidgets(context)
        }
    }

    fun playVideoAsBackgroundAudio(context: Context, video: VideoItem, startPosMs: Long = 0L) {
        val pseudoTrack = AudioTrack(
            id = -video.id,
            title = video.title,
            artist = "تشغيل صوت الفيديو في الخلفية",
            album = video.folderName,
            durationMs = video.durationMs,
            uriString = video.uriString,
            albumArtUri = null,
            folderName = video.folderName,
            sizeBytes = video.sizeBytes,
            dateAdded = video.dateAdded
        )
        _currentTrack.value = pseudoTrack
        _queue.value = listOf(pseudoTrack)
        _currentIndex.value = 0

        ensureServiceAndRun(context) {
            val p = player ?: return@ensureServiceAndRun
            val mediaItem = MediaItem.Builder()
                .setUri(video.uriString)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(video.title)
                        .setArtist("VYRO Video Background")
                        .build()
                )
                .build()
            p.setMediaItem(mediaItem)
            p.prepare()
            if (startPosMs > 0L) p.seekTo(startPosMs)
            p.play()
            VyroWidgetProvider.updateAllWidgets(context)
        }
    }

    fun playCloudStream(context: Context, item: CloudTrackItem, accessToken: String) {
        val streamUrl = "https://www.googleapis.com/drive/v3/files/${item.id}?alt=media"
        val cloudTrack = AudioTrack(
            id = item.id.hashCode().toLong(),
            title = item.name.substringBeforeLast('.'),
            artist = "سحابة VYRO (Google Drive)",
            album = "VYRO Cloud",
            durationMs = 0L,
            uriString = streamUrl,
            albumArtUri = null,
            folderName = "VYRO Cloud",
            sizeBytes = item.sizeBytes,
            dateAdded = System.currentTimeMillis() / 1000L,
            isCloud = true,
            cloudFileId = item.id
        )
        _currentTrack.value = cloudTrack
        _queue.value = listOf(cloudTrack)
        _currentIndex.value = 0
        _accentColor.value = VyroColors.Cyan
        _secondaryColor.value = VyroColors.Violet

        ensureServiceAndRun(context) {
            val p = player ?: return@ensureServiceAndRun
            val dsFactory = DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(mapOf("Authorization" to "Bearer $accessToken"))
            val mediaItem = MediaItem.Builder()
                .setUri(streamUrl)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(cloudTrack.title)
                        .setArtist("VYRO Cloud")
                        .build()
                )
                .build()
            val source = ProgressiveMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
            p.setMediaSource(source)
            p.playbackParameters = PlaybackParameters(_playbackSpeed.value)
            p.prepare()
            p.play()
            VyroWidgetProvider.updateAllWidgets(context)
        }
    }

    fun togglePlayPause(context: Context) {
        val p = player
        if (p == null) {
            val fallback = _currentTrack.value ?: _tracks.value.firstOrNull() ?: return
            playTrack(context, fallback, _tracks.value)
            return
        }
        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.mediaItemCount == 0) {
                val fallback = _currentTrack.value ?: _tracks.value.firstOrNull() ?: return
                playTrack(context, fallback, _tracks.value)
            } else {
                p.play()
            }
        }
        VyroWidgetProvider.updateAllWidgets(context)
    }

    fun pauseIfPlaying() {
        player?.let { if (it.isPlaying) it.pause() }
    }

    fun skipNext(context: Context) {
        val q = _queue.value
        if (q.isEmpty()) return
        val nextIdx = if (_shuffleEnabled.value && q.size > 1) {
            (q.indices - _currentIndex.value).random()
        } else {
            (_currentIndex.value + 1) % q.size
        }
        playTrack(context, q[nextIdx], q)
    }

    fun skipPrevious(context: Context) {
        val p = player
        if (p != null && p.currentPosition > 3500L) {
            p.seekTo(0L)
            _positionMs.value = 0L
            return
        }
        val q = _queue.value
        if (q.isEmpty()) return
        val prevIdx = if (_currentIndex.value <= 0) q.lastIndex else _currentIndex.value - 1
        playTrack(context, q[prevIdx], q)
    }

    fun seekTo(ms: Long) {
        player?.seekTo(ms.coerceAtLeast(0L))
        _positionMs.value = ms.coerceAtLeast(0L)
    }

    fun toggleShuffle() {
        _shuffleEnabled.value = !_shuffleEnabled.value
    }

    fun cycleRepeatMode() {
        _repeatMode.value = when (_repeatMode.value) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
    }

    fun set8DEnabled(enabled: Boolean) {
        _is8DEnabled.value = enabled
        shared8DProcessor.enabled8D = enabled
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _playbackSpeed.value = clamped
        player?.playbackParameters = PlaybackParameters(clamped)
    }

    fun setEqEnabled(enabled: Boolean) {
        _eqEnabled.value = enabled
        runCatching { equalizer?.enabled = enabled }
    }

    fun setEqBand(index: Int, levelMb: Int) {
        val list = _eqBands.value.toMutableList()
        if (index in list.indices) {
            list[index] = levelMb.coerceIn(-1200, 1200)
            _eqBands.value = list
            runCatching { equalizer?.let { applyEqBandsInternal(it, list) } }
        }
    }

    fun applyEqPreset(name: String) {
        val bands = when (name) {
            "Phonk" -> listOf(900, 500, -100, 300, 700)
            "Bass" -> listOf(1100, 700, 0, -100, 100)
            "Vocal" -> listOf(-200, 100, 700, 600, 200)
            "Cinema" -> listOf(600, 300, 100, 400, 800)
            "Electronic" -> listOf(700, 400, -200, 500, 900)
            else -> listOf(0, 0, 0, 0, 0)
        }
        _eqBands.value = bands
        setEqEnabled(true)
        runCatching { equalizer?.let { applyEqBandsInternal(it, bands) } }
    }

    fun setBassBoost(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        _bassStrength.value = s
        runCatching {
            bassBoost?.enabled = s > 0
            bassBoost?.setStrength(s.toShort())
        }
    }

    fun setVirtualizer(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        _virtualizerStrength.value = s
        runCatching {
            virtualizer?.enabled = s > 0
            virtualizer?.setStrength(s.toShort())
        }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        _sleepRemainingMs.value = if (minutes <= 0) 0L else minutes * 60_000L
    }

    private fun handleTrackEnded() {
        val ctx = appContext ?: return
        when (_repeatMode.value) {
            RepeatMode.ONE -> {
                player?.seekTo(0L)
                player?.play()
            }
            RepeatMode.ALL -> skipNext(ctx)
            RepeatMode.OFF -> {
                val q = _queue.value
                if (_currentIndex.value in 0 until q.lastIndex) {
                    skipNext(ctx)
                }
            }
        }
    }

    private fun updateArtworkPalette(context: Context, artUri: String?) {
        scope.launch {
            val (c1, c2) = extractArtworkColors(context, artUri)
            _accentColor.value = c1
            _secondaryColor.value = c2
        }
    }
}

class VyroPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val renderersFactory = VyroRenderersFactory(
            context = this,
            processor8D = VyroPlayerHost.shared8DProcessor,
            preferSoftwareVideo = false
        )
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        exoPlayer = player
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openAppIntent)
            .build()

        VyroPlayerHost.attachService(this, player)

        serviceScope.launch {
            while (isActive) {
                VyroPlayerHost.tickPlayback()
                delay(500L)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        VyroPlayerHost.detachService()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
        super.onDestroy()
    }
}
