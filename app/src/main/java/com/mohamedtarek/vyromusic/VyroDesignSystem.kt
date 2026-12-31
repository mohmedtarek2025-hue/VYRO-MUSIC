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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.ImageBitmap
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * Exact Color Tokens from VYRO 6.0 Showcase Board:
 * Primary #8A5CF6 | Secondary #00D4FF | Background #090A0F | Surface #13151C
 * Surface-2 #1E2128 | Text Primary #FFFFFF | Text Secondary #A0A3AD | Accent #F5A623
 */
object VyroColors {
    val Background = Color(0xFF05060A)
    val Surface = Color(0xFF11131D)
    val Surface2 = Color(0xFF1B1E2E)
    val SurfaceTonal = Color(0xE811131D)
    val Hairline = Color(0x1EFFFFFF)
    val Primary = Color(0xFF965CFF)
    val PrimarySoft = Color(0xFFD4C2FF)
    val Secondary = Color(0xFF00E5FF)
    val Accent = Color(0xFFFFB020)
    val Rose = Color(0xFFFF3878)
    val Emerald = Color(0xFF14E89B)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB4B9C9)

    val Gold = Color(0xFFFFD700)
    val GoldDeep = Color(0xFFFF9F1C)
    val GoldSoft = Color(0xFFFFEBA0)
    val GradientVioletCyan = Brush.horizontalGradient(listOf(Primary, Secondary))
    val GradientRoyalGold = Brush.horizontalGradient(listOf(Gold, GoldDeep, GoldSoft))
}

private val VyroDarkColorScheme = darkColorScheme(
    primary = VyroColors.Primary,
    onPrimary = Color.White,
    secondary = VyroColors.Secondary,
    onSecondary = Color.Black,
    background = VyroColors.Background,
    onBackground = VyroColors.TextPrimary,
    surface = VyroColors.Surface,
    onSurface = VyroColors.TextPrimary,
    surfaceVariant = VyroColors.Surface2,
    onSurfaceVariant = VyroColors.TextSecondary
)

@Composable
fun VyroTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VyroDarkColorScheme, content = content)
}

private val ArtworkPlaceholderBrush = Brush.linearGradient(listOf(Color(0xFF3E1F82), Color(0xFF141628)))
private val WallpaperScrimBrush = Brush.verticalGradient(listOf(Color(0x2405060A), Color(0x4805060A), Color(0xCC05060A)))

/**
 * Dual-Tier Zero-Jank Artwork Cache:
 * - Tier 1 (List / Mini-Player): 144px ImageBitmap cached directly in RAM (220 items),
 *   decoded on a 2-thread IO limiter so fast 90Hz/120Hz scrolling never drops frames or spikes GC.
 * - Tier 2 (Now Playing / Car Mode / Widget): 512px crisp cover cached separately (20 items).
 */
object VyroArtworkCache {
    private val thumbImageCache = LruCache<Long, ImageBitmap>(220)
    private val fullBmpCache = LruCache<Long, Bitmap>(20)
    private val fullImageCache = LruCache<Long, ImageBitmap>(20)
    private val missingIds = mutableSetOf<Long>()
    private val colorCache = LruCache<Long, Pair<Color, Color>>(120)
    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val fullDispatcher = Dispatchers.IO.limitedParallelism(2)

    fun clear() {
        thumbImageCache.evictAll()
        fullBmpCache.evictAll()
        fullImageCache.evictAll()
        synchronized(missingIds) { missingIds.clear() }
        colorCache.evictAll()
    }

    fun getCached(trackId: Long): Bitmap? = fullBmpCache.get(trackId)
    fun getCachedThumbImage(trackId: Long): ImageBitmap? = thumbImageCache.get(trackId)
    fun getCachedFullImage(trackId: Long): ImageBitmap? = fullImageCache.get(trackId)

    fun loadTrackBitmapSync(context: Context, trackId: Long, uriString: String, filePath: String?, maxDim: Int = 512): Bitmap? {
        if (trackId > 0L) fullBmpCache.get(trackId)?.let { return it }
        if (uriString.isBlank() || uriString.startsWith("http")) return null
        val result = decodeRawCoverBitmap(context, uriString, filePath, maxDim)
        if (result != null && trackId > 0L) {
            fullBmpCache.put(trackId, result)
            fullImageCache.put(trackId, result.asImageBitmap())
        }
        return result
    }

    fun getArtworkJpegBytes(context: Context, track: AudioTrack): ByteArray? {
        val bmp = getCached(track.id) ?: loadTrackBitmapSync(context, track.id, track.uriString, track.filePath, 512) ?: return null
        return runCatching {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray()
        }.getOrNull()
    }

    suspend fun loadThumbImage(context: Context, track: AudioTrack): ImageBitmap? {
        if (track.isCloud) return null
        thumbImageCache.get(track.id)?.let { return it }
        synchronized(missingIds) { if (track.id in missingIds) return null }

        val img = withContext(thumbDispatcher) {
            thumbImageCache.get(track.id)?.let { return@withContext it }
            val bmp = decodeRawCoverBitmap(context, track.uriString, track.filePath, 144)
            bmp?.asImageBitmap()
        }
        if (img != null) {
            thumbImageCache.put(track.id, img)
        } else {
            synchronized(missingIds) { missingIds.add(track.id) }
        }
        return img
    }

    suspend fun loadFullImage(context: Context, track: AudioTrack): ImageBitmap? {
        if (track.isCloud) return null
        fullImageCache.get(track.id)?.let { return it }
        synchronized(missingIds) { if (track.id in missingIds) return null }

        val pair = withContext(fullDispatcher) {
            fullImageCache.get(track.id)?.let { return@withContext Pair<Bitmap?, ImageBitmap>(null, it) }
            val bmp = decodeRawCoverBitmap(context, track.uriString, track.filePath, 512)
            if (bmp != null) Pair(bmp, bmp.asImageBitmap()) else null
        }
        if (pair != null) {
            pair.first?.let { fullBmpCache.put(track.id, it) }
            fullImageCache.put(track.id, pair.second)
            return pair.second
        } else {
            synchronized(missingIds) { missingIds.add(track.id) }
            return null
        }
    }

    suspend fun prewarmThumbnails(context: Context, tracks: List<AudioTrack>) {
        withContext(thumbDispatcher) {
            for (t in tracks) {
                if (t.isCloud) continue
                if (thumbImageCache.get(t.id) != null) continue
                val isMissing = synchronized(missingIds) { t.id in missingIds }
                if (isMissing) continue
                val bmp = decodeRawCoverBitmap(context, t.uriString, t.filePath, 144)
                if (bmp != null) thumbImageCache.put(t.id, bmp.asImageBitmap())
                else synchronized(missingIds) { missingIds.add(t.id) }
            }
        }
    }

    suspend fun loadTrackColors(context: Context, track: AudioTrack?): Pair<Color, Color> {
        if (track == null) return VyroColors.Primary to Color(0xFF1A1538)
        colorCache.get(track.id)?.let { return it }
        val bmp = withContext(fullDispatcher) {
            fullBmpCache.get(track.id) ?: decodeRawCoverBitmap(context, track.uriString, track.filePath, 180)
        } ?: return VyroColors.Primary to Color(0xFF1A1538)
        val pair = withContext(fullDispatcher) {
            runCatching {
                val p = Palette.from(bmp).generate()
                val raw1 = p.getVibrantColor(p.getLightVibrantColor(p.getDominantColor(0xFF965CFF.toInt())))
                val raw2 = p.getDarkVibrantColor(p.getDarkMutedColor(0xFF14122B.toInt()))
                val hsv1 = FloatArray(3)
                android.graphics.Color.colorToHSV(raw1, hsv1)
                hsv1[1] = hsv1[1].coerceAtLeast(0.62f).coerceAtMost(0.95f)
                hsv1[2] = hsv1[2].coerceAtLeast(0.72f).coerceAtMost(0.96f)
                val boosted1 = android.graphics.Color.HSVToColor(hsv1)

                val hsv2 = FloatArray(3)
                android.graphics.Color.colorToHSV(raw2, hsv2)
                hsv2[1] = hsv2[1].coerceAtLeast(0.45f).coerceAtMost(0.85f)
                hsv2[2] = hsv2[2].coerceIn(0.18f, 0.36f)
                val boosted2 = android.graphics.Color.HSVToColor(hsv2)

                Color(boosted1) to Color(boosted2)
            }.getOrDefault(VyroColors.Primary to Color(0xFF1C1442))
        }
        colorCache.put(track.id, pair)
        return pair
    }

    private fun decodeRawCoverBitmap(context: Context, uriString: String, filePath: String?, maxDim: Int): Bitmap? {
        var result: Bitmap? = null
        val mmr = MediaMetadataRetriever()
        try {
            if (!filePath.isNullOrBlank() && File(filePath).exists()) mmr.setDataSource(filePath)
            else mmr.setDataSource(context, Uri.parse(uriString))
            val pic = mmr.embeddedPicture
            if (pic != null && pic.isNotEmpty()) result = decodeSampledBitmap(pic, maxDim)
        } catch (_: Throwable) {
        } finally { runCatching { mmr.release() } }

        if (result == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { result = context.contentResolver.loadThumbnail(Uri.parse(uriString), Size(maxDim, maxDim), null) }
        }
        return result
    }

    private fun decodeSampledBitmap(bytes: ByteArray, reqSize: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        while (opts.outWidth / sample > reqSize && opts.outHeight / sample > reqSize) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample.coerceAtLeast(1)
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
    iconSize: Dp = 26.dp,
    highRes: Boolean = false
) {
    val context = LocalContext.current
    var img by remember(track.id, highRes) {
        mutableStateOf(
            if (highRes) {
                VyroArtworkCache.getCachedFullImage(track.id) ?: VyroArtworkCache.getCachedThumbImage(track.id)
            } else {
                VyroArtworkCache.getCachedThumbImage(track.id)
            }
        )
    }

    LaunchedEffect(track.id, highRes) {
        if (highRes) {
            if (VyroArtworkCache.getCachedFullImage(track.id) == null) {
                VyroArtworkCache.loadFullImage(context, track)?.let { img = it }
            }
        } else if (img == null) {
            img = VyroArtworkCache.loadThumbImage(context, track)
        }
    }

    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    Box(
        modifier = modifier
            .clip(shape)
            .background(ArtworkPlaceholderBrush),
        contentAlignment = Alignment.Center
    ) {
        val loaded = img
        if (loaded != null) {
            Image(
                bitmap = loaded,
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

@Composable
fun VyroWallpaperBackdrop(
    wallpaper: VyroWallpaper,
    accentColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize().background(VyroColors.Background)) {
        val resId = wallpaper.drawableRes
        if (resId != null) {
            Image(
                painter = painterResource(id = resId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(modifier = Modifier.fillMaxSize().background(WallpaperScrimBrush))
        } else if (wallpaper == VyroWallpaper.DYNAMIC_GLOW) {
            val animAccent by animateColorAsState(accentColor, tween(700), label = "wpAccent")
            val animSecondary by animateColorAsState(secondaryColor, tween(700), label = "wpSec")
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(animAccent.copy(alpha = 0.56f), animSecondary.copy(alpha = 0.30f), VyroColors.Background))
                )
            )
        }
    }
}

@Composable
fun VyroTonalCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    containerColor: Color = VyroColors.SurfaceTonal,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val base = modifier
        .clip(shape)
        .background(containerColor)
        .border(BorderStroke(0.8.dp, VyroColors.Hairline), shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Column(modifier = base, content = content)
}

@Composable
fun VyroInfoButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(Color(0x20FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text("i", color = VyroColors.PrimarySoft, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun VyroInfoDialog(title: String, description: String, isAr: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VyroColors.Surface,
        shape = RoundedCornerShape(24.dp),
        icon = {
            Box(modifier = Modifier.size(44.dp).clip(CircleShape).background(VyroColors.Primary.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = VyroColors.PrimarySoft)
            }
        },
        title = { Text(title, color = VyroColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) },
        text = { Text(description, color = VyroColors.TextSecondary, fontSize = 14.sp, lineHeight = 22.sp) },
        confirmButton = {
            Button(onClick = onDismiss, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)) {
                Text(if (isAr) "فهمت" else "Got it", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun VyroConfirmDialog(
    title: String,
    message: String,
    isAr: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VyroColors.Surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, color = VyroColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = { Text(message, color = VyroColors.TextSecondary, fontSize = 14.sp) },
        confirmButton = {
            Button(onClick = { onConfirm(); onDismiss() }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Rose)) {
                Text(if (isAr) "تأكيد" else "Confirm", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (isAr) "إلغاء" else "Cancel", color = VyroColors.TextSecondary) }
        }
    )
}

/**
 * Exact Floating Glass Bottom Nav Bar from Screen 1 of VYRO 6.0 Showcase Board:
 * Music • Videos • Cloud • Devices
 */
@Composable
fun VyroFloatingNavBar(
    selectedTab: VyroTab,
    isAr: Boolean,
    isFounderGold: Boolean = false,
    onSelect: (VyroTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Pair(VyroTab.MUSIC, Icons.Rounded.MusicNote),
        Pair(VyroTab.VIDEOS, Icons.Rounded.PlayCircleOutline),
        Pair(VyroTab.CLOUD, Icons.Rounded.CloudQueue),
        Pair(VyroTab.DEVICES, Icons.Rounded.Devices)
    )
    val activeAccent = if (isFounderGold) VyroColors.Gold else VyroColors.Primary
    val activeSoft = if (isFounderGold) VyroColors.GoldSoft else VyroColors.PrimarySoft
    val borderColor = if (isFounderGold) Color(0x55FFD700) else Color(0x24965CFF)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF511131D))
                .border(1.dp, borderColor, RoundedCornerShape(24.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (tab, icon) ->
                val selected = tab == selectedTab
                val tint by animateColorAsState(if (selected) activeSoft else VyroColors.TextSecondary, label = "navTint")
                val pillBg by animateColorAsState(if (selected) activeAccent.copy(alpha = 0.22f) else Color.Transparent, label = "navPill")
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(pillBg)
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Icon(icon, contentDescription = tab.label(isAr), tint = if (selected) activeAccent else tint, modifier = Modifier.size(21.dp))
                    Text(tab.label(isAr), color = if (selected) Color.White else tint, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/**
 * Exact Screen 5 of VYRO 6.0 Showcase Board: "Welcome to VYRO 6.0"
 * Flowing aurora/gold backdrop, top X close button, 5 violet icon cards, pinned "Got It" pill!
 */
@Composable
fun WelcomeVyro60Dialog(isAr: Boolean, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(VyroColors.Background)
        ) {
            Image(
                painter = painterResource(id = R.drawable.bg_welcome_wave),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0x55090A0F), Color(0xB8090A0F), Color(0xF2090A0F)))
                )
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top close X button (exact match to Screen 5!)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = if (isAr) "إغلاق" else "Close", tint = Color.White)
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr) "مرحباً بك في\nVYRO 6.0" else "Welcome to\nVYRO 6.0",
                        color = Color.White,
                        fontSize = 30.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isAr) "تجربة أقوى، أنقى، وأكثر أناقة — تطوير محمد طارق" else "A more powerful, more beautiful experience\nDeveloped by Mohamed Tarek",
                        color = VyroColors.TextSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )

                    Spacer(Modifier.height(6.dp))

                    WelcomeBoardRow(
                        Icons.Rounded.MusicNote,
                        if (isAr) "مشغّل شامل للصوت والفيديو" else "All-Format Player",
                        if (isAr) "تشغيل جميع صيغ الموسيقى والفيديو بـ HW/SW" else "Music & All Video Formats (HW/SW)"
                    )
                    WelcomeBoardRow(
                        Icons.Rounded.CloudDone,
                        if (isAr) "المزامنة السحابية" else "Cloud Sync",
                        if (isAr) "Google Drive لرفع الأغاني والنسخ الاحتياطي" else "Google Drive Music & Automatic Backup"
                    )
                    WelcomeBoardRow(
                        Icons.Rounded.Bluetooth,
                        if (isAr) "مركز البلوتوث والهولوجرام 3D" else "Smart Bluetooth",
                        if (isAr) "بطارية AirPods، مجسّم 3D، ووضع السيارة" else "AirPods Battery, 3D Hologram & Car Mode"
                    )
                    WelcomeBoardRow(
                        Icons.Rounded.Palette,
                        if (isAr) "5 خلفيات فاخرة وتخصيص شامل" else "Modern Design",
                        if (isAr) "واجهة OLED أنيقة، 14 ويدجت، وزر شرح (i)" else "Pure & Elegant OLED UI + 5 Wallpapers"
                    )
                    WelcomeBoardRow(
                        Icons.Rounded.Bolt,
                        if (isAr) "محرك الصوت TITAN" else "Performance Boost",
                        if (isAr) "صوت محيطي 8D نقي + كلمات متزامنة ومقص نغمات" else "True 8D PCM DSP, Karaoke Lyrics & Cutter"
                    )
                }

                Spacer(Modifier.height(14.dp))

                // Pinned bottom full-width violet pill button ("Got It" / "ابدأ الآن")
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(27.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Primary)
                ) {
                    Text(
                        text = if (isAr) "فهمت — ابدأ الآن" else "Got It",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeBoardRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xA813151C))
            .border(0.8.dp, VyroColors.Hairline, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(VyroColors.Primary.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = VyroColors.PrimarySoft, modifier = Modifier.size(22.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = VyroColors.TextSecondary, fontSize = 12.sp)
        }
    }
}

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return if (hrs > 0) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    else String.format(Locale.US, "%d:%02d", mins, secs)
}

fun formatHoursMinutes(seconds: Long, isAr: Boolean): String {
    val hrs = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    return if (isAr) {
        if (hrs > 0L) "$hrs س $mins د" else "$mins دقيقة"
    } else {
        if (hrs > 0L) "${hrs}h ${mins}m" else "${mins} min"
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format(Locale.US, "%.1f GB", mb / 1024.0)
    else String.format(Locale.US, "%.1f MB", mb)
}
