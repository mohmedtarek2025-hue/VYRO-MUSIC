package com.mohamedtarek.vyromusic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class Vec3(val x: Float, val y: Float, val z: Float)
private data class Quad3D(val p0: Vec3, val p1: Vec3, val p2: Vec3, val p3: Vec3, val fill: Color, val stroke: Color)

object DeviceHoloImageFetcher {
    private val memCache = mutableMapOf<String, Bitmap?>()

    fun invalidate(address: String) {
        memCache.remove(address)
    }

    suspend fun fetchDeviceBitmap(context: Context, device: SmartBtDevice): Bitmap? = withContext(Dispatchers.IO) {
        memCache[device.address]?.let { return@withContext it }

        // 1. User gallery photo or cached disk photo
        VyroBluetoothEngine.loadSavedDevicePhoto(context, device.address)?.let {
            memCache[device.address] = it
            return@withContext it
        }

        // 2. GitHub catalog
        VyroBluetoothEngine.fetchGithubCatalogImageUrl(device.name)?.let { url ->
            downloadBitmap(url)?.let { bmp ->
                persist(context, device.address, bmp)
                memCache[device.address] = bmp
                return@withContext bmp
            }
        }

        // 3. Free Wikimedia Commons image search
        val query = when (device.category) {
            BtDeviceCategory.AIRPODS -> "Apple AirPods Pro"
            BtDeviceCategory.GALAXY_BUDS -> "Samsung Galaxy Buds"
            BtDeviceCategory.CAR_AUDIO -> "Car dashboard"
            BtDeviceCategory.HEADPHONES -> "${device.name} headphones"
            BtDeviceCategory.SPEAKER -> "${device.name} bluetooth speaker"
            else -> "${device.name} earbuds"
        }
        searchWikimediaImage(query)?.let { url ->
            downloadBitmap(url)?.let { bmp ->
                persist(context, device.address, bmp)
                memCache[device.address] = bmp
                return@withContext bmp
            }
        }
        null
    }

    private fun persist(context: Context, address: String, bmp: Bitmap) {
        runCatching {
            FileOutputStream(VyroBluetoothEngine.getCustomPhotoFile(context, address)).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 90, it)
            }
        }
    }

    private fun searchWikimediaImage(query: String): String? = runCatching {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=$enc&gsrlimit=3&prop=imageinfo&iiprop=url&iiurlwidth=512&format=json"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000; readTimeout = 8000
            setRequestProperty("User-Agent", "VYRO-MUSIC/6.0.2 (Android)")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return null
        val keys = pages.keys()
        while (keys.hasNext()) {
            val p = pages.optJSONObject(keys.next()) ?: continue
            val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val thumb = info.optString("thumburl", "")
            if (thumb.isNotBlank() && !thumb.endsWith(".svg", true)) return thumb
        }
        null
    }.getOrNull()

    private fun downloadBitmap(urlStr: String): Bitmap? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000; readTimeout = 9000
            setRequestProperty("User-Agent", "VYRO-MUSIC/6.0.2 (Android)")
        }
        val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
        conn.disconnect()
        bmp
    }.getOrNull()
}

@Composable
fun DeviceHologram3DStage(
    device: SmartBtDevice,
    airPodsInfo: AirPodsBatteryInfo?,
    accent: Color,
    photoRefreshKey: Int,
    onPickCustomPhoto: () -> Unit,
    onShowInfo: (String, String) -> Unit
) {
    val context = LocalContext.current
    var yawDeg by remember(device.address) { mutableStateOf(24f) }
    var pitchDeg by remember(device.address) { mutableStateOf(-14f) }
    var autoSpin by remember { mutableStateOf(true) }
    var lidOpen by remember { mutableStateOf(true) }
    var showPhotoMode by remember { mutableStateOf(false) }
    var realPhoto by remember(device.address, photoRefreshKey) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(device.address, photoRefreshKey) {
        realPhoto = DeviceHoloImageFetcher.fetchDeviceBitmap(context, device)
    }

    val inf = rememberInfiniteTransition(label = "holoSpin")
    val spinAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing), AnimRepeatMode.Restart),
        label = "spin"
    )
    val floatY by inf.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), AnimRepeatMode.Reverse),
        label = "floatY"
    )

    val effectiveYaw = if (autoSpin) (yawDeg + spinAngle) % 360f else yawDeg

    VyroTonalCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 24.dp,
        containerColor = Color(0xCC111322)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.ViewInAr, contentDescription = null, tint = VyroColors.Cyan, modifier = Modifier.size(20.dp))
                    Text("هولوجرام 3D التفاعلي", color = VyroColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    VyroInfoButton(onClick = {
                        onShowInfo(
                            "هولوجرام السماعة ثلاثي الأبعاد",
                            "اسحب بإصبعك يمين وشمال أو فوق وتحت عشان تلف مجسّم جهازك بزاوية 360 درجة. تقدر كمان تبدّل بين المجسّم ثلاثي الأبعاد وبين صورة جهازك الحقيقية أو ترفع صورة سماعتك من المعرض!"
                        )
                    })
                }
                Text(device.category.labelAr, color = VyroColors.PrimarySoft, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(215.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.22f), Color(0xFF0A0C14))
                        )
                    )
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            autoSpin = false
                            yawDeg = (yawDeg + dragAmount.x * 0.55f) % 360f
                            pitchDeg = (pitchDeg - dragAmount.y * 0.4f).coerceIn(-55f, 55f)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (showPhotoMode && realPhoto != null) {
                    Image(
                        bitmap = realPhoto!!.asImageBitmap(),
                        contentDescription = device.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(165.dp)
                            .graphicsLayer {
                                translationY = floatY
                                rotationY = (effectiveYaw % 360f) * 0.12f
                            }
                            .clip(RoundedCornerShape(20.dp))
                    )
                } else {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawHologramBase(accent)
                        val quads = build3DModelForCategory(device.category, lidOpen, accent)
                        val yawRad = (effectiveYaw * PI / 180.0).toFloat()
                        val pitchRad = (pitchDeg * PI / 180.0).toFloat()
                        val scale = size.minDimension * 0.34f
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.46f + floatY

                        fun transform(v: Vec3): Vec3 {
                            val x1 = v.x * cos(yawRad) - v.z * sin(yawRad)
                            val z1 = v.x * sin(yawRad) + v.z * cos(yawRad)
                            val y2 = v.y * cos(pitchRad) - z1 * sin(pitchRad)
                            val z2 = v.y * sin(pitchRad) + z1 * cos(pitchRad)
                            return Vec3(x1, y2, z2)
                        }

                        fun project(v: Vec3): Offset {
                            val persp = 3.2f / (3.2f - v.z * 0.65f).coerceAtLeast(1.1f)
                            return Offset(cx + v.x * scale * persp, cy - v.y * scale * persp)
                        }

                        val sorted = quads.map { q ->
                            val t0 = transform(q.p0); val t1 = transform(q.p1)
                            val t2 = transform(q.p2); val t3 = transform(q.p3)
                            val avgZ = (t0.z + t1.z + t2.z + t3.z) * 0.25f
                            Triple(listOf(project(t0), project(t1), project(t2), project(t3)), q, avgZ)
                        }.sortedBy { it.third }

                        sorted.forEach { (pts, q, _) ->
                            val path = Path().apply {
                                moveTo(pts[0].x, pts[0].y)
                                lineTo(pts[1].x, pts[1].y)
                                lineTo(pts[2].x, pts[2].y)
                                lineTo(pts[3].x, pts[3].y)
                                close()
                            }
                            drawPath(path, color = q.fill)
                            drawPath(path, color = q.stroke, style = Stroke(width = 1.6f))
                        }
                    }
                }

                // Battery overlay badge if available
                val batText = airPodsInfo?.let {
                    "L ${if (it.leftPercent >= 0) "${it.leftPercent}%" else "--"} • R ${if (it.rightPercent >= 0) "${it.rightPercent}%" else "--"} • علبة ${if (it.casePercent >= 0) "${it.casePercent}%" else "--"}"
                } ?: if (device.batteryLevel in 0..100) "البطارية: ${device.batteryLevel}%" else null

                if (batText != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xBB090A0F))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(batText, color = VyroColors.Emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Stage quick controls
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HoloChip(
                    label = if (autoSpin) "دوران تلقائي" else "دوران يدوي",
                    active = autoSpin,
                    modifier = Modifier.weight(1f),
                    onClick = { autoSpin = !autoSpin }
                )
                if (device.category in listOf(BtDeviceCategory.AIRPODS, BtDeviceCategory.SOUNDCORE, BtDeviceCategory.GALAXY_BUDS, BtDeviceCategory.SMART_EARBUDS)) {
                    HoloChip(
                        label = if (lidOpen) "غلق العلبة" else "فتح العلبة",
                        active = lidOpen,
                        modifier = Modifier.weight(1f),
                        onClick = { lidOpen = !lidOpen }
                    )
                }
                HoloChip(
                    label = if (showPhotoMode) "مجسّم 3D" else "صورة حقيقية",
                    active = showPhotoMode,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (realPhoto != null) showPhotoMode = !showPhotoMode
                        else onPickCustomPhoto()
                    }
                )
                HoloChip(
                    label = "صورة",
                    active = false,
                    onClick = onPickCustomPhoto
                )
            }
        }
    }
}

@Composable
private fun HoloChip(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) VyroColors.Primary.copy(alpha = 0.28f) else Color(0x1CFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (active) VyroColors.PrimarySoft else VyroColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun DrawScope.drawHologramBase(accent: Color) {
    val cx = size.width * 0.5f
    val by = size.height * 0.84f
    drawOval(
        brush = Brush.radialGradient(listOf(accent.copy(alpha = 0.35f), Color.Transparent), center = Offset(cx, by), radius = size.width * 0.34f),
        topLeft = Offset(cx - size.width * 0.32f, by - 22f),
        size = androidx.compose.ui.geometry.Size(size.width * 0.64f, 44f)
    )
}

private fun addBox(out: MutableList<Quad3D>, cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, fill: Color, stroke: Color) {
    val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
    val v000 = Vec3(cx - hx, cy - hy, cz - hz); val v100 = Vec3(cx + hx, cy - hy, cz - hz)
    val v110 = Vec3(cx + hx, cy + hy, cz - hz); val v010 = Vec3(cx - hx, cy + hy, cz - hz)
    val v001 = Vec3(cx - hx, cy - hy, cz + hz); val v101 = Vec3(cx + hx, cy - hy, cz + hz)
    val v111 = Vec3(cx + hx, cy + hy, cz + hz); val v011 = Vec3(cx - hx, cy + hy, cz + hz)
    out.add(Quad3D(v001, v101, v111, v011, fill, stroke))
    out.add(Quad3D(v100, v000, v010, v110, fill.copy(alpha = fill.alpha * 0.85f), stroke))
    out.add(Quad3D(v011, v111, v110, v010, fill.copy(alpha = (fill.alpha * 1.15f).coerceAtMost(0.95f)), stroke))
    out.add(Quad3D(v000, v100, v101, v001, fill.copy(alpha = fill.alpha * 0.7f), stroke))
    out.add(Quad3D(v101, v100, v110, v111, fill.copy(alpha = fill.alpha * 0.9f), stroke))
    out.add(Quad3D(v000, v001, v011, v010, fill.copy(alpha = fill.alpha * 0.9f), stroke))
}

private fun build3DModelForCategory(category: BtDeviceCategory, lidOpen: Boolean, accent: Color): List<Quad3D> {
    val out = mutableListOf<Quad3D>()
    val bodyFill = accent.copy(alpha = 0.24f)
    val bodyStroke = accent.copy(alpha = 0.85f)
    val budFill = Color(0x5538BDF8)
    val budStroke = Color(0xFF7DD3FC)

    when (category) {
        BtDeviceCategory.CAR_AUDIO -> {
            addBox(out, 0f, -0.15f, 0f, 1.55f, 0.36f, 0.78f, bodyFill, bodyStroke)
            addBox(out, 0.05f, 0.16f, 0f, 0.86f, 0.28f, 0.68f, budFill, budStroke)
            addBox(out, -0.50f, -0.34f, 0.36f, 0.26f, 0.26f, 0.12f, Color(0x88141521), bodyStroke)
            addBox(out, 0.50f, -0.34f, 0.36f, 0.26f, 0.26f, 0.12f, Color(0x88141521), bodyStroke)
            addBox(out, -0.50f, -0.34f, -0.36f, 0.26f, 0.26f, 0.12f, Color(0x88141521), bodyStroke)
            addBox(out, 0.50f, -0.34f, -0.36f, 0.26f, 0.26f, 0.12f, Color(0x88141521), bodyStroke)
        }
        BtDeviceCategory.HEADPHONES -> {
            addBox(out, -0.62f, -0.18f, 0f, 0.28f, 0.56f, 0.42f, budFill, budStroke)
            addBox(out, 0.62f, -0.18f, 0f, 0.28f, 0.56f, 0.42f, budFill, budStroke)
            addBox(out, 0f, 0.52f, 0f, 1.24f, 0.14f, 0.22f, bodyFill, bodyStroke)
            addBox(out, -0.62f, 0.26f, 0f, 0.12f, 0.46f, 0.16f, bodyFill, bodyStroke)
            addBox(out, 0.62f, 0.26f, 0f, 0.12f, 0.46f, 0.16f, bodyFill, bodyStroke)
        }
        BtDeviceCategory.SPEAKER -> {
            addBox(out, 0f, 0f, 0f, 1.45f, 0.58f, 0.56f, bodyFill, bodyStroke)
            addBox(out, -0.40f, 0f, 0.30f, 0.38f, 0.38f, 0.06f, budFill, budStroke)
            addBox(out, 0.40f, 0f, 0.30f, 0.38f, 0.38f, 0.06f, budFill, budStroke)
        }
        else -> {
            // Earbuds charging case + twin floating earbuds when open
            addBox(out, 0f, -0.22f, 0f, 1.05f, 0.72f, 0.46f, bodyFill, bodyStroke)
            if (lidOpen) {
                addBox(out, 0f, 0.46f, -0.32f, 1.05f, 0.34f, 0.22f, bodyFill, bodyStroke)
                // Left earbud
                addBox(out, -0.26f, 0.36f, 0.02f, 0.22f, 0.22f, 0.22f, budFill, budStroke)
                addBox(out, -0.26f, 0.08f, 0.02f, 0.09f, 0.36f, 0.09f, budFill, budStroke)
                // Right earbud
                addBox(out, 0.26f, 0.36f, 0.02f, 0.22f, 0.22f, 0.22f, budFill, budStroke)
                addBox(out, 0.26f, 0.08f, 0.02f, 0.09f, 0.36f, 0.09f, budFill, budStroke)
            } else {
                addBox(out, 0f, 0.26f, 0f, 1.05f, 0.24f, 0.46f, bodyFill, bodyStroke)
            }
        }
    }
    return out
}
