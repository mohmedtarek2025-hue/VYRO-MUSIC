package com.mohamedtarek.vyromusic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object VyroColors {
    val Oled = Color(0xFF090A0F)
    val Surface = Color(0xFF141521)
    val SurfaceElevated = Color(0xFF1B1C2B)
    val SurfaceTonal = Color(0xB8141521)
    val SurfaceSoft = Color(0x20FFFFFF)
    val Divider = Color(0x1EFFFFFF)
    val Primary = Color(0xFF8A5CF6)
    val PrimaryDeep = Color(0xFF6B3EE8)
    val PrimarySoft = Color(0xFFC4B5FD)
    val Cyan = Color(0xFF38BDF8)
    val Rose = Color(0xFFF472B6)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val TextPrimary = Color(0xFFF7F6FC)
    val TextSecondary = Color(0xFFA6A4B5)
}

private val VyroDarkColorScheme = darkColorScheme(
    primary = VyroColors.Primary,
    onPrimary = Color.White,
    secondary = VyroColors.Cyan,
    onSecondary = Color.Black,
    background = VyroColors.Oled,
    onBackground = VyroColors.TextPrimary,
    surface = VyroColors.Surface,
    onSurface = VyroColors.TextPrimary,
    surfaceVariant = VyroColors.SurfaceElevated,
    onSurfaceVariant = VyroColors.TextSecondary
)

@Composable
fun VyroTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VyroDarkColorScheme,
        content = content
    )
}

/**
 * Per-track embedded artwork extractor & cache:
 * Reads each audio file's OWN embedded picture via MediaMetadataRetriever first,
 * so different songs in the same folder NEVER share the same cover or glitch when switching.
 */
object VyroArtworkCache {
    private val bmpCache = LruCache<Long, Bitmap>(90)
    private val missingIds = mutableSetOf<Long>()
    private val colorCache = LruCache<Long, Pair<Color, Color>>(120)

    fun clear() {
        bmpCache.evictAll()
        synchronized(missingIds) { missingIds.clear() }
        colorCache.evictAll()
    }

    fun getCached(trackId: Long): Bitmap? = bmpCache.get(trackId)

    suspend fun loadTrackBitmap(context: Context, track: AudioTrack, maxDim: Int = 512): Bitmap? {
        if (track.isCloud) return null
        bmpCache.get(track.id)?.let { return it }
        synchronized(missingIds) {
            if (track.id in missingIds) return null
        }

        val loaded = withContext(Dispatchers.IO) {
            var result: Bitmap? = null
            // 1. Read unique embedded picture directly from the audio file
            val mmr = MediaMetadataRetriever()
            try {
                if (!track.filePath.isNullOrBlank() && File(track.filePath).exists()) {
                    mmr.setDataSource(track.filePath)
                } else {
                    mmr.setDataSource(context, Uri.parse(track.uriString))
                }
                val pic = mmr.embeddedPicture
                if (pic != null && pic.isNotEmpty()) {
                    result = decodeSampledBitmap(pic, maxDim)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { mmr.release() }
            }

            // 2. Fallback to Android per-song content thumbnail (Android 10+)
            if (result == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    result = context.contentResolver.loadThumbnail(
                        Uri.parse(track.uriString),
                        Size(maxDim, maxDim),
                        null
                    )
                }
            }
            result
        }

        if (loaded != null) {
            bmpCache.put(track.id, loaded)
        } else {
            synchronized(missingIds) { missingIds.add(track.id) }
        }
        return loaded
    }

    suspend fun loadTrackColors(context: Context, track: AudioTrack?): Pair<Color, Color> {
        if (track == null) return VyroColors.Primary to Color(0xFF1F1642)
        colorCache.get(track.id)?.let { return it }
        val bmp = loadTrackBitmap(context, track, maxDim = 256)
            ?: return VyroColors.Primary to Color(0xFF1F1642)
        val pair = withContext(Dispatchers.IO) {
            runCatching {
                val p = Palette.from(bmp).generate()
                val c1 = p.getVibrantColor(p.getMutedColor(0xFF8A5CF6.toInt()))
                val c2 = p.getDarkVibrantColor(p.getDarkMutedColor(0xFF1A1538.toInt()))
                Color(c1) to Color(c2)
            }.getOrDefault(VyroColors.Primary to Color(0xFF1F1642))
        }
        colorCache.put(track.id, pair)
        return pair
    }

    private fun decodeSampledBitmap(bytes: ByteArray, reqSize: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        while (opts.outWidth / sample > reqSize * 2 || opts.outHeight / sample > reqSize * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }
}

@Composable
fun TrackArtworkImage(
    track: AudioTrack,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    iconSize: Dp = 26.dp
) {
    val context = LocalContext.current
    var bmp by remember(track.id) { mutableStateOf(VyroArtworkCache.getCached(track.id)) }

    LaunchedEffect(track.id) {
        if (bmp == null) {
            bmp = VyroArtworkCache.loadTrackBitmap(context, track)
        }
    }

    val shape = RoundedCornerShape(cornerRadius)
    key(track.id) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF2B214A), Color(0xFF141521))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp!!.asImageBitmap(),
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = if (track.isCloud) Icons.Rounded.Cloud else Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = VyroColors.PrimarySoft,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

/**
 * Real High-Res Bundled Wallpaper Backdrop (5 real WebP wallpapers + Dynamic Glow + Pure OLED).
 */
@Composable
fun VyroWallpaperBackdrop(
    wallpaper: VyroWallpaper,
    accentColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier
) {
    val animAccent by animateColorAsState(accentColor, tween(700), label = "wpAccent")
    val animSecondary by animateColorAsState(secondaryColor, tween(700), label = "wpSec")

    Box(modifier = modifier.fillMaxSize().background(VyroColors.Oled)) {
        val resId = wallpaper.drawableRes
        if (resId != null) {
            Image(
                painter = painterResource(id = resId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Soft bottom readability scrim so text always stays ultra-legible
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x38090A0F),
                                Color(0x52090A0F),
                                Color(0xD6090A0F)
                            )
                        )
                    )
            )
        } else if (wallpaper == VyroWallpaper.DYNAMIC_GLOW) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                animAccent.copy(alpha = 0.55f),
                                animSecondary.copy(alpha = 0.35f),
                                VyroColors.Oled
                            )
                        )
                    )
            )
        }
    }
}

/**
 * Soft tonal container with ZERO harsh neon borders (follows design_spec.json).
 */
@Composable
fun VyroTonalCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    containerColor: Color = VyroColors.SurfaceTonal,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val base = modifier
        .clip(shape)
        .background(containerColor)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Column(modifier = base, content = content)
}

/**
 * Reusable (i) Info Button — tapping it explains ANY feature in crystal-clear Arabic.
 */
@Composable
fun VyroInfoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color(0x22FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "i",
            color = VyroColors.PrimarySoft,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun VyroInfoDialog(
    title: String,
    description: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VyroColors.SurfaceElevated,
        shape = RoundedCornerShape(24.dp),
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(VyroColors.Primary.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = VyroColors.PrimarySoft)
            }
        },
        title = {
            Text(
                text = title,
                color = VyroColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        },
        text = {
            Text(
                text = description,
                color = VyroColors.TextSecondary,
                fontSize = 14.sp,
                lineHeight = 22.sp
            )
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
            ) {
                Text("فهمت", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    )
}

/**
 * Floating Capsule Bottom Navigation Bar matching 1_home.png & 3_video.png (icon + crisp label below).
 */
@Composable
fun VyroFloatingNavBar(
    selectedTab: VyroTab,
    onSelect: (VyroTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(VyroTab.HOME, Icons.Rounded.MusicNote, "الموسيقى"),
        Triple(VyroTab.VIDEOS, Icons.Rounded.SmartDisplay, "الفيديو"),
        Triple(VyroTab.CLOUD, Icons.Rounded.Cloud, "السحابة"),
        Triple(VyroTab.SETTINGS, Icons.Rounded.Tune, "الإعدادات")
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(30.dp))
                .background(Color(0xF0141521))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (tab, icon, label) ->
                val isSelected = tab == selectedTab
                val tint by animateColorAsState(
                    if (isSelected) VyroColors.Primary else VyroColors.TextSecondary,
                    label = "navTint"
                )
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = tint,
                        modifier = Modifier.size(23.dp)
                    )
                    Text(
                        text = label,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Clean Scrollable "Welcome to VYRO 6.0" Dialog — button pinned safely at bottom, zero cringe copy.
 */
@Composable
fun WelcomeVyro60Dialog(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 32.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(VyroColors.Surface)
                .padding(22.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_vyro_brand),
                        contentDescription = "VYRO 6.0",
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(18.dp))
                    )

                    Text(
                        text = "مرحباً بك في VYRO 6.0",
                        color = VyroColors.TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "تطوير محمد طارق • تحديث شامل للموسيقى والفيديو والسحابة",
                        color = VyroColors.TextSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )

                    WelcomeRow(
                        Icons.Rounded.SurroundSound,
                        "محرك TITAN الصوتي + 8D حقيقي",
                        "صوت محيطي يدور حولك بدون أي تشويش، مع معادل 5 قنوات و12 وضعاً جاهزاً."
                    )
                    WelcomeRow(
                        Icons.Rounded.CloudDone,
                        "سحابة Google Drive الخاصة بك",
                        "ارفع أغانيك وشغّلها أونلاين واحفظ قوائمك ومفضلاتك تلقائياً."
                    )
                    WelcomeRow(
                        Icons.Rounded.SmartDisplay,
                        "مشغل فيديو شامل (HW / SW)",
                        "تشغيل كل الصيغ، تبديل سريع بين العتادي والبرمجي، وتشغيل الصوت في الخلفية."
                    )
                    WelcomeRow(
                        Icons.Rounded.Wallpaper,
                        "5 خلفيات حقيقية وواجهة نظيفة",
                        "تبديل فوري بين 5 خلفيات عالية الدقة، مع زر (i) لشرح كل ميزة ببساطة."
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                ) {
                    Text(
                        text = "ابدأ الاستماع الآن",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeRow(icon: ImageVector, title: String, desc: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(VyroColors.SurfaceElevated)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = VyroColors.PrimarySoft,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = VyroColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(desc, color = VyroColors.TextSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}
