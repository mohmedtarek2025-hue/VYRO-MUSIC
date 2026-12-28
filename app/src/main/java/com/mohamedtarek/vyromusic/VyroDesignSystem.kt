package com.mohamedtarek.vyromusic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

object VyroColors {
    val Oled = Color(0xFF090A0F)
    val Surface = Color(0xFF131520)
    val SurfaceElevated = Color(0xFF1C1F2E)
    val Glass = Color(0xB8151826)
    val Border = Color(0x24FFFFFF)
    val Violet = Color(0xFF8A5CF6)
    val VioletSoft = Color(0xFFB794FF)
    val Cyan = Color(0xFF38BDF8)
    val Rose = Color(0xFFF472B6)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val TextPrimary = Color(0xFFF7F7FA)
    val TextSecondary = Color(0xFFA0A3AD)
}

private val VyroDarkColorScheme = darkColorScheme(
    primary = VyroColors.Violet,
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

@Composable
fun VyroAmbientBackground(
    style: VyroBackground,
    accentColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier
) {
    val animatedAccent by animateColorAsState(
        targetValue = when (style) {
            VyroBackground.DYNAMIC_MESH -> accentColor
            VyroBackground.MIDNIGHT_AURORA -> VyroColors.Violet
            VyroBackground.NEBULA_SILK -> VyroColors.Cyan
            VyroBackground.WARM_STUDIO -> VyroColors.Amber
            VyroBackground.PURE_OLED -> Color.Black
        },
        animationSpec = tween(900),
        label = "bgAccent"
    )
    val animatedSecondary by animateColorAsState(
        targetValue = when (style) {
            VyroBackground.DYNAMIC_MESH -> secondaryColor
            VyroBackground.MIDNIGHT_AURORA -> Color(0xFF3B1D8A)
            VyroBackground.NEBULA_SILK -> VyroColors.Rose
            VyroBackground.WARM_STUDIO -> Color(0xFF9A3412)
            VyroBackground.PURE_OLED -> Color.Black
        },
        animationSpec = tween(900),
        label = "bgSecondary"
    )

    val transition = rememberInfiniteTransition(label = "meshDrift")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = FastOutSlowInEasing),
            repeatMode = AnimRepeatMode.Reverse
        ),
        label = "drift"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(color = if (style == VyroBackground.PURE_OLED) Color.Black else VyroColors.Oled)
        if (style != VyroBackground.PURE_OLED) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(animatedAccent.copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(w * (0.22f + drift * 0.16f), h * (0.14f + drift * 0.06f)),
                    radius = w * 0.85f
                ),
                radius = w * 0.85f,
                center = Offset(w * (0.22f + drift * 0.16f), h * (0.14f + drift * 0.06f))
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(animatedSecondary.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(w * (0.85f - drift * 0.18f), h * (0.72f - drift * 0.08f)),
                    radius = w * 0.90f
                ),
                radius = w * 0.90f,
                center = Offset(w * (0.85f - drift * 0.18f), h * (0.72f - drift * 0.08f))
            )
        }
    }
}

@Composable
fun VyroGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val baseModifier = modifier
        .clip(shape)
        .background(VyroColors.Glass)
        .border(BorderStroke(1.dp, VyroColors.Border), shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }

    Column(modifier = baseModifier, content = content)
}

@Composable
fun VyroFloatingNavBar(
    selectedTab: VyroTab,
    onSelect: (VyroTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(VyroTab.HOME, Icons.Rounded.MusicNote, "الموسيقى"),
        Triple(VyroTab.VIDEOS, Icons.Rounded.VideoLibrary, "الفيديو"),
        Triple(VyroTab.CLOUD, Icons.Rounded.Cloud, "السحابة"),
        Triple(VyroTab.STUDIO, Icons.Rounded.Tune, "الاستوديو")
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(30.dp))
                .background(Color(0xE812141F))
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(30.dp))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (tab, icon, label) ->
                val isSelected = tab == selectedTab
                val pillBg by animateColorAsState(
                    if (isSelected) VyroColors.Violet.copy(alpha = 0.22f) else Color.Transparent,
                    label = "pillBg"
                )
                val iconTint by animateColorAsState(
                    if (isSelected) VyroColors.VioletSoft else VyroColors.TextSecondary,
                    label = "iconTint"
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(pillBg)
                        .clickable { onSelect(tab) }
                        .padding(horizontal = if (isSelected) 16.dp else 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                    if (isSelected) {
                        Text(
                            text = label,
                            color = VyroColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WelcomeVyro60Dialog(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF1A1536), Color(0xFF0E1019))
                    )
                )
                .border(1.dp, VyroColors.Violet.copy(alpha = 0.45f), RoundedCornerShape(30.dp))
                .padding(24.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(VyroColors.Violet.copy(alpha = 0.22f))
                        .border(1.5.dp, VyroColors.VioletSoft, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = VyroColors.VioletSoft,
                        modifier = Modifier.size(34.dp)
                    )
                }

                Text(
                    text = "مرحباً بك في VYRO 6.0",
                    color = VyroColors.TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "جيل جديد كلياً — تصميم بشري هادئ، سحابة Google Drive خاصة بك، ومشغل فيديو شامل.",
                    color = VyroColors.TextSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    WelcomeFeatureRow(
                        Icons.Rounded.Palette,
                        "واجهة بشرية جديدة و5 خلفيات حية",
                        "توهّج متفاعل مع ألوان الغلاف وشريط تنقل عائم ناعم."
                    )
                    WelcomeFeatureRow(
                        Icons.Rounded.CloudDone,
                        "سحابة VYRO عبر Google Drive",
                        "ارفع أغانيك وشغّلها مباشرة من السحابة واحفظ قوائمك تلقائياً."
                    )
                    WelcomeFeatureRow(
                        Icons.Rounded.Movie,
                        "مشغل فيديو شامل (HW / SW)",
                        "تشغيل كل الصيغ، وضع الخلفية الصوتية، وسحب للإضاءة والصوت."
                    )
                    WelcomeFeatureRow(
                        Icons.Rounded.SurroundSound,
                        "محرك صوت 8D محيطي ومعادل حقيقي",
                        "صوت يدور حولك على الأغاني والفيديوهات مع 14 شكل ويدجت."
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VyroColors.Violet)
                ) {
                    Text(
                        text = "ابدأ التجربة الآن",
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
private fun WelcomeFeatureRow(icon: ImageVector, title: String, desc: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x16FFFFFF))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = VyroColors.VioletSoft,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = VyroColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(desc, color = VyroColors.TextSecondary, fontSize = 11.sp)
        }
    }
}

suspend fun extractArtworkColors(context: Context, uriString: String?): Pair<Color, Color> {
    if (uriString.isNullOrBlank()) return VyroColors.Violet to VyroColors.Cyan
    return withContext(Dispatchers.IO) {
        runCatching {
            val loader = ImageLoader(context)
            val request = ImageRequest.Builder(context)
                .data(uriString)
                .allowHardware(false)
                .size(160)
                .build()
            val result = loader.execute(request)
            val bmp: Bitmap? = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bmp != null) {
                val palette = Palette.from(bmp).generate()
                val primary = palette.getVibrantColor(palette.getMutedColor(0xFF8A5CF6.toInt()))
                val secondary = palette.getDarkVibrantColor(palette.getLightMutedColor(0xFF38BDF8.toInt()))
                Color(primary) to Color(secondary)
            } else {
                VyroColors.Violet to VyroColors.Cyan
            }
        }.getOrDefault(VyroColors.Violet to VyroColors.Cyan)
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
        String.format(Locale.US, "%02d:%02d", mins, secs)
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
