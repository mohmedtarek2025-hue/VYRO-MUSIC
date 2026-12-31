package com.mohamedtarek.vyromusic

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ============================================================
// OBSIDIAN & 24K LIQUID GOLD DEVELOPER THEME TOKENS
// ============================================================
private object DevGold {
    val Bg = Color(0xFF060503)
    val Card = Color(0xE614110A)
    val CardDeep = Color(0xF2100E09)
    val Border = Color(0x45E5B84B)
    val BorderBright = Color(0xAAFFD56B)
    val Gold = Color(0xFFF5C242)
    val GoldBright = Color(0xFFFFE599)
    val GoldDeep = Color(0xFFB87B14)
    val TextSub = Color(0xFFC2B79B)
    val Green = Color(0xFF34D399)
    val Rose = Color(0xFFFF5C7A)
    val Cyan = Color(0xFF38BDF8)

    val GoldButtonBrush = Brush.horizontalGradient(listOf(Color(0xFFC88A1E), Color(0xFFF7CE5B), Color(0xFFC88A1E)))
    val GoldBorderBrush = Brush.linearGradient(listOf(Color(0x99FFE599), Color(0x44B87B14), Color(0x99F5C242)))
}

// ============================================================
// REAL LIVE IN-APP TELEMETRY LOGGER (Feeds Debug Console!)
// ============================================================
data class DevLogEntry(
    val timestamp: String,
    val level: String,
    val tag: String,
    val message: String
)

object VyroDevLogger {
    @Volatile var enabled: Boolean = true
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _logs = MutableStateFlow<List<DevLogEntry>>(emptyList())
    val logs: StateFlow<List<DevLogEntry>> = _logs.asStateFlow()

    init {
        info("SYS", "VYRO Music v6.1.1-TITAN initialized")
        debug("AUDIO", "TITAN 16-bit PCM DSP processor ready")
        info("UI", "High refresh rate renderer active")
    }

    private fun append(level: String, tag: String, msg: String) {
        if (!enabled && level != "ERROR") return
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val next = (_logs.value + DevLogEntry(ts, level, tag, msg)).takeLast(250)
        _logs.value = next
    }

    fun info(tag: String, msg: String) = append("INFO", tag, msg)
    fun debug(tag: String, msg: String) = append("DEBUG", tag, msg)
    fun error(tag: String, msg: String) = append("ERROR", tag, msg)
    fun clear() { _logs.value = emptyList(); info("SYS", "Console cleared by developer") }

    fun exportAsText(context: Context): String {
        val sb = StringBuilder()
        sb.appendLine("=== VYRO MUSIC DEVELOPER DIAGNOSTIC LOG ===")
        sb.appendLine("Version: ${VyroUpdater.currentVersionName(context)}")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Account: ${VyroFounderConfig.FOUNDER_EMAIL}")
        sb.appendLine("-------------------------------------------")
        _logs.value.forEach { e ->
            sb.appendLine("${e.timestamp} [${e.level}] (${e.tag}) ${e.message}")
        }
        return sb.toString()
    }
}

enum class DevScreen {
    HUB,
    DASHBOARD,
    SETTINGS,
    CONSOLE,
    EXPERIMENTAL,
    BUILD_INFO,
    TOOLS,
    ABOUT
}

// ============================================================
// MAIN 8-SCREEN GOLD DEVELOPER MODE SUITE (mohmed.tarek2025@gmail.com)
// ============================================================
@Composable
fun VyroDeveloperModeOverlay(
    context: Context,
    isAr: Boolean,
    tracksCount: Int,
    cloudTracksCount: Int,
    statsRefresh: Int,
    goldEnabled: Boolean,
    hudEnabled: Boolean,
    auraEnabled: Boolean,
    initialScreen: DevScreen = DevScreen.HUB,
    onToggleGold: (Boolean) -> Unit,
    onToggleHud: (Boolean) -> Unit,
    onToggleAura: (Boolean) -> Unit,
    onOpenVideosTest: () -> Unit,
    onClose: () -> Unit
) {
    var currentScreen by remember { mutableStateOf(initialScreen) }
    var activeToolDialog by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = true) {
        when {
            activeToolDialog != null -> activeToolDialog = null
            currentScreen != DevScreen.HUB -> currentScreen = DevScreen.HUB
            else -> onClose()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DevGold.Bg)
            .pointerInput(Unit) {}
    ) {
        // Authentic Obsidian & 24K Liquid Gold Silk Backdrop
        Image(
            painter = painterResource(id = R.drawable.bg_dev_gold_wave),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            alpha = if (currentScreen == DevScreen.HUB || currentScreen == DevScreen.BUILD_INFO || currentScreen == DevScreen.ABOUT) 0.78f else 0.34f
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0x99060503), Color(0xCC060503), Color(0xE8060503))
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier.weight(1f),
                label = "devScreenAnim"
            ) { screen ->
                when (screen) {
                    DevScreen.HUB -> DevHubActivatedScreen(
                        context = context,
                        isAr = isAr,
                        onNavigate = { currentScreen = it },
                        onClose = onClose
                    )
                    DevScreen.DASHBOARD -> DevDashboardScreen(
                        context = context,
                        isAr = isAr,
                        tracksCount = tracksCount,
                        cloudTracksCount = cloudTracksCount,
                        statsRefresh = statsRefresh,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                    DevScreen.SETTINGS -> DevSettingsScreen(
                        context = context,
                        isAr = isAr,
                        goldEnabled = goldEnabled,
                        hudEnabled = hudEnabled,
                        auraEnabled = auraEnabled,
                        onToggleGold = onToggleGold,
                        onToggleHud = onToggleHud,
                        onToggleAura = onToggleAura,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                    DevScreen.CONSOLE -> DevConsoleScreen(
                        context = context,
                        isAr = isAr,
                        tracksCount = tracksCount,
                        cloudTracksCount = cloudTracksCount,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                    DevScreen.EXPERIMENTAL -> DevExperimentalScreen(
                        context = context,
                        isAr = isAr,
                        goldEnabled = goldEnabled,
                        hudEnabled = hudEnabled,
                        auraEnabled = auraEnabled,
                        onToggleGold = onToggleGold,
                        onToggleHud = onToggleHud,
                        onToggleAura = onToggleAura,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                    DevScreen.BUILD_INFO -> DevBuildInfoScreen(
                        context = context,
                        isAr = isAr,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                    DevScreen.TOOLS -> DevToolsScreen(
                        context = context,
                        isAr = isAr,
                        onOpenTool = { activeToolDialog = it },
                        onOpenVideosTest = onOpenVideosTest,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                    DevScreen.ABOUT -> DevAboutScreen(
                        context = context,
                        isAr = isAr,
                        onBack = { currentScreen = DevScreen.HUB }
                    )
                }
            }
        }

        // Interactive Real Diagnostic Dialogs for Developer Tools Screen
        activeToolDialog?.let { toolKey ->
            DevToolDiagnosticDialog(
                context = context,
                isAr = isAr,
                toolKey = toolKey,
                tracksCount = tracksCount,
                onDismiss = { activeToolDialog = null }
            )
        }
    }
}

// ============================================================
// SHARED GOLD HEADER & CARD HELPERS
// ============================================================
@Composable
private fun DevTopBar(
    title: String,
    isAr: Boolean,
    trailingIcon: ImageVector? = null,
    onTrailingClick: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = if (isAr) Icons.Rounded.ChevronRight else Icons.Rounded.ChevronLeft,
                contentDescription = "Back",
                tint = DevGold.GoldBright,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailingIcon != null && onTrailingClick != null) {
            IconButton(onClick = onTrailingClick) {
                Icon(trailingIcon, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(22.dp))
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun DevGoldCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val base = modifier
        .clip(shape)
        .background(DevGold.Card)
        .border(1.dp, DevGold.GoldBorderBrush, shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Column(modifier = base.padding(14.dp), content = content)
}

@Composable
private fun DevGoldSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = DevGold.Gold,
            uncheckedThumbColor = Color(0xFFB5ADA0),
            uncheckedTrackColor = Color(0xFF282520),
            uncheckedBorderColor = Color(0xFF4A4232)
        )
    )
}

// ============================================================
// SCREEN 1: DEVELOPER MODE ACTIVATED (WELCOME & GOLD HUB)
// ============================================================
@Composable
private fun DevHubActivatedScreen(
    context: Context,
    isAr: Boolean,
    onNavigate: (DevScreen) -> Unit,
    onClose: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Brand Row matching Screen 1 (Golden Play Icon + VYRO Music v6.1.1 + [👑 Dev] badge + Close)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_vyro_gold),
                        contentDescription = null,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    )
                    Column {
                        Text("VYRO Music", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
                        Text("v${VyroUpdater.currentVersionName(context)}", color = DevGold.Gold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x33F5C242))
                            .border(1.dp, DevGold.Gold, RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(15.dp))
                        Text("Dev", color = DevGold.GoldBright, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = DevGold.GoldBright)
                    }
                }
            }
        }

        // Golden Hex Code Emblem </> framed with Royal Ring (exact centerpiece of Screen 1!)
        item {
            Box(modifier = Modifier.size(134.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val outerR = size.minDimension * 0.46f
                    val hexR = size.minDimension * 0.34f

                    // Glowing aura circle
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x55F5C242), Color(0x18B87B14), Color.Transparent)),
                        radius = size.minDimension * 0.52f
                    )
                    // Royal golden laurel arc
                    drawArc(
                        brush = DevGold.GoldBorderBrush,
                        startAngle = 125f,
                        sweepAngle = 290f,
                        useCenter = false,
                        topLeft = Offset(cx - outerR, cy - outerR),
                        size = androidx.compose.ui.geometry.Size(outerR * 2f, outerR * 2f),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )
                    // Crisp golden hexagon
                    val hexPath = Path()
                    for (i in 0 until 6) {
                        val ang = (PI / 3.0) * i - PI / 2.0
                        val px = cx + (hexR * cos(ang)).toFloat()
                        val py = cy + (hexR * sin(ang)).toFloat()
                        if (i == 0) hexPath.moveTo(px, py) else hexPath.lineTo(px, py)
                    }
                    hexPath.close()
                    drawPath(hexPath, color = Color(0xCC120F08))
                    drawPath(hexPath, brush = DevGold.GoldButtonBrush, style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round))
                }
                Text(
                    text = "</>",
                    color = DevGold.GoldBright,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Title + Activated Badge + Welcome Mohamed Tarek
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = if (isAr) "وضع المطور" else "Developer Mode",
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(16.dp))
                    Text(if (isAr) "مفعّل رسمياً" else "Activated", color = DevGold.GoldBright, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.Center) {
                    Text(if (isAr) "أهلاً، " else "Welcome, ", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Mohamed Tarek", color = DevGold.Gold, fontSize = 18.sp, fontWeight = FontWeight.Black)
                }
                Text(
                    text = if (isAr) "لديك الآن صلاحية الوصول الكامل لأدوات وإعدادات المطور الحصرية في VYRO Music."
                    else "You now have access to developer features in VYRO Music.",
                    color = DevGold.TextSub,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Responsibility Notice Box
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xCC171209))
                    .border(1.dp, DevGold.Border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
                Text(
                    text = if (isAr) "استخدم هذه الأدوات بمسؤولية للاختبار والتطوير." else "Use these tools responsibly for testing and development.",
                    color = DevGold.GoldBright,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Primary Metallic Gold CTA Button ("Got it" -> Opens Dashboard)
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(DevGold.GoldButtonBrush)
                    .clickable { onNavigate(DevScreen.DASHBOARD) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isAr) "فتح لوحة المطور (Dashboard)" else "Open Developer Dashboard",
                    color = Color(0xFF120D04),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }

        // Complete Navigation Grid for ALL 7 Sub-Screens from the Showcase Board!
        item {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isAr) "أقسام وضع المطور" else "Developer Suite",
                    color = DevGold.GoldBright,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                val rows = listOf(
                    Triple(DevScreen.DASHBOARD, Icons.Rounded.BarChart, if (isAr) "لوحة الإحصائيات" else "Dashboard") to
                        Triple(DevScreen.SETTINGS, Icons.Rounded.Tune, if (isAr) "إعدادات المطور" else "Dev Settings"),
                    Triple(DevScreen.CONSOLE, Icons.Rounded.Terminal, if (isAr) "سجل التصحيح" else "Debug Console") to
                        Triple(DevScreen.EXPERIMENTAL, Icons.Rounded.Science, if (isAr) "ميزات تجريبية" else "Experimental"),
                    Triple(DevScreen.TOOLS, Icons.Rounded.Build, if (isAr) "أدوات الفحص" else "Dev Tools") to
                        Triple(DevScreen.BUILD_INFO, Icons.Rounded.Memory, if (isAr) "معلومات البناء" else "Build Info")
                )
                rows.forEach { (left, right) ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DevGoldCard(modifier = Modifier.weight(1f), onClick = { onNavigate(left.first) }) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(left.second, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(22.dp))
                                Text(left.third, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        DevGoldCard(modifier = Modifier.weight(1f), onClick = { onNavigate(right.first) }) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(right.second, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(22.dp))
                                Text(right.third, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                DevGoldCard(modifier = Modifier.fillMaxWidth(), onClick = { onNavigate(DevScreen.ABOUT) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(24.dp))
                            Column {
                                Text(if (isAr) "عن المطور • Mohamed Tarek" else "About Developer • Mohamed Tarek", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(if (isAr) "بطاقة المطور الملكية الرسمية" else "Official Founder Crest & Identity", color = DevGold.TextSub, fontSize = 11.sp)
                            }
                        }
                        Icon(if (isAr) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight, contentDescription = null, tint = DevGold.Gold)
                    }
                }
            }
        }
    }
}

// ============================================================
// SCREEN 2: DEVELOPER DASHBOARD (REAL STATS + GOLDEN LINE CHART + DEVICE INFO)
// ============================================================
@Composable
private fun DevDashboardScreen(
    context: Context,
    isAr: Boolean,
    tracksCount: Int,
    cloudTracksCount: Int,
    statsRefresh: Int,
    onBack: () -> Unit
) {
    val totalPlays = remember(statsRefresh) { VyroPrefs.getTracksPlayedCount(context) }
    val listenMins = remember(statsRefresh) { (VyroPrefs.getListeningSeconds(context) / 60L).toInt() }
    val dailyData = remember(statsRefresh) { VyroPrefs.getLast7DaysPlays(context) }
    val verName = remember { VyroUpdater.currentVersionName(context) }
    val verCode = remember {
        runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrDefault(29L)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(title = if (isAr) "لوحة المطور" else "Developer Dashboard", isAr = isAr, trailingIcon = Icons.Rounded.BarChart, onTrailingClick = {}, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.BarChart, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(18.dp))
                        Text(if (isAr) "إحصائيات التطبيق الحقيقية" else "App Statistics", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(DevGold.Card).border(0.8.dp, DevGold.Border, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(if (isAr) "آخر 7 أيام" else "Last 7 Days", color = DevGold.GoldBright, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // 2x2 Real Stats Cards matching Screen 2
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DevStatTile(Icons.Rounded.MusicNote, "$tracksCount", if (isAr) "الأغاني بالمكتبة" else "Local Tracks", Modifier.weight(1f))
                        DevStatTile(Icons.Rounded.PlayArrow, "$totalPlays", if (isAr) "إجمالي التشغيل" else "Total Plays", Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DevStatTile(Icons.Rounded.CloudDone, "$cloudTracksCount", if (isAr) "محفوظة بالسحابة" else "Cloud Backups", Modifier.weight(1f))
                        DevStatTile(Icons.Rounded.Schedule, "${listenMins}m", if (isAr) "دقائق الاستماع" else "Listen Mins", Modifier.weight(1f))
                    }
                }
            }

            // Glowing Golden 7-Day Activity Line Chart (Real Data!)
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isAr) "نشاط التشغيل (آخر 7 أيام)" else "Playback Activity (7 Days)",
                        color = DevGold.GoldBright,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                    val maxVal = (dailyData.maxOfOrNull { it.second } ?: 1).coerceAtLeast(4)
                    Canvas(modifier = Modifier.fillMaxWidth().height(125.dp)) {
                        val padX = 18.dp.toPx()
                        val padY = 14.dp.toPx()
                        val chartW = (size.width - padX * 2).coerceAtLeast(1f)
                        val chartH = (size.height - padY * 2).coerceAtLeast(1f)

                        // Subtle horizontal grid lines
                        for (g in 0..3) {
                            val y = padY + chartH * (g / 3f)
                            drawLine(Color(0x22FFE599), Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1.dp.toPx())
                        }

                        val pts = dailyData.mapIndexed { idx, (_, count) ->
                            val x = padX + chartW * (idx.toFloat() / (dailyData.size - 1).coerceAtLeast(1).toFloat())
                            val norm = (count.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                            val y = padY + chartH * (1f - norm)
                            Offset(x, y)
                        }

                        if (pts.size >= 2) {
                            val linePath = Path().apply {
                                moveTo(pts.first().x, pts.first().y)
                                for (i in 1 until pts.size) {
                                    val prev = pts[i - 1]; val cur = pts[i]
                                    val midX = (prev.x + cur.x) / 2f
                                    cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
                                }
                            }
                            val fillPath = Path().apply {
                                addPath(linePath)
                                lineTo(pts.last().x, padY + chartH)
                                lineTo(pts.first().x, padY + chartH)
                                close()
                            }
                            drawPath(fillPath, Brush.verticalGradient(listOf(Color(0x55F5C242), Color.Transparent), startY = padY, endY = padY + chartH))
                            drawPath(linePath, brush = DevGold.GoldButtonBrush, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                        }

                        pts.forEach { p ->
                            drawCircle(Color(0x55FFD56B), radius = 8.dp.toPx(), center = p)
                            drawCircle(DevGold.GoldBright, radius = 4.dp.toPx(), center = p)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        dailyData.forEach { (day, cnt) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(day, color = DevGold.TextSub, fontSize = 10.sp)
                                Text("$cnt", color = DevGold.Gold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Real Device Info Card matching Screen 2 bottom card!
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(18.dp))
                        Text(if (isAr) "معلومات الجهاز" else "Device Info", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    DevKeyValRow(if (isAr) "موديل الجهاز" else "Device Model", Build.MODEL)
                    DevKeyValRow(if (isAr) "إصدار أندرويد" else "Android Version", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    DevKeyValRow(if (isAr) "إصدار التطبيق" else "App Version", verName)
                    DevKeyValRow(if (isAr) "رقم البناء" else "Build Number", "$verCode")
                }
            }
        }
    }
}

@Composable
private fun DevStatTile(icon: ImageVector, value: String, label: String, modifier: Modifier = Modifier) {
    DevGoldCard(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(22.dp))
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Text(label, color = DevGold.TextSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DevKeyValRow(key: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(key, color = DevGold.TextSub, fontSize = 13.sp)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ============================================================
// SCREEN 3: DEVELOPER SETTINGS (DEBUG OPTIONS + TESTING TOOLS + ADVANCED)
// ============================================================
@Composable
private fun DevSettingsScreen(
    context: Context,
    isAr: Boolean,
    goldEnabled: Boolean,
    hudEnabled: Boolean,
    auraEnabled: Boolean,
    onToggleGold: (Boolean) -> Unit,
    onToggleHud: (Boolean) -> Unit,
    onToggleAura: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var logsOn by remember { mutableStateOf(VyroPrefs.isDevLogsEnabled(context)) }
    var cacheSizeLabel by remember { mutableStateOf(computeCacheSizeText(context)) }

    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(title = if (isAr) "إعدادات المطور" else "Developer Settings", isAr = isAr, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Card 1: Debug Options
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
                        Text(if (isAr) "خيارات التصحيح" else "Debug Options", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    DevToggleRow(
                        icon = Icons.Rounded.Article,
                        title = if (isAr) "تفعيل سجل التصحيح" else "Enable Debug Logs",
                        subtitle = if (isAr) "تسجيل أحداث الصوت والسحابة في Debug Console" else "Capture live audio & cloud telemetry logs",
                        checked = logsOn,
                        onCheckedChange = {
                            logsOn = it
                            VyroDevLogger.enabled = it
                            VyroPrefs.setDevLogsEnabled(context, it)
                        }
                    )
                    DevToggleRow(
                        icon = Icons.Rounded.Speed,
                        title = if (isAr) "إظهار عدّاد FPS الحي" else "Show FPS Overlay",
                        subtitle = if (isAr) "عرض فريمات الشاشة الحقيقية في الشريط العلوي" else "Display real-time refresh rate HUD in header",
                        checked = hudEnabled,
                        onCheckedChange = onToggleHud
                    )
                    DevToggleRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = if (isAr) "ثيم الذهب الملكي 24K" else "24K Royal Gold UI",
                        subtitle = if (isAr) "تحويل شريط التنقل والمشغّل المصغّر للذهب الملكي" else "Apply liquid 24K gold accents across the main app",
                        checked = goldEnabled,
                        onCheckedChange = onToggleGold
                    )
                }
            }

            // Card 2: Testing Tools
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(Icons.Rounded.Science, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
                        Text(if (isAr) "أدوات الاختبار" else "Testing Tools", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    DevActionRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = if (isAr) "اختبار إشعار ونغمة التحديث" else "Test Luxury Update Alert",
                        subtitle = if (isAr) "إرسال معاينة فورية للإشعار ونغمة Dmaj9" else "Fire luxury notification & studio Dmaj9 chime",
                        onClick = {
                            val info = UpdateInfo("v${VyroUpdater.currentVersionName(context)}", "Developer Mode Test Alert • VYRO TITAN", "", true)
                            VyroUpdateNotifier.postLuxuryUpdateNotification(context, info, isAr, playFallbackChime = true)
                            VyroDevLogger.info("TEST", "Fired luxury update notification preview")
                            Toast.makeText(context, if (isAr) "تم إرسال إشعار الاختبار ✓" else "Test alert dispatched ✓", Toast.LENGTH_SHORT).show()
                        }
                    )
                    DevActionRow(
                        icon = Icons.Rounded.SystemUpdate,
                        title = if (isAr) "فحص تحديثات فوري (Force Check)" else "Force Update Check",
                        subtitle = if (isAr) "الاتصال المباشر بـ GitHub Releases الآن" else "Query GitHub Releases API immediately",
                        onClick = {
                            VyroDevLogger.info("UPD", "Force checking GitHub Releases...")
                            scope.launch {
                                VyroUpdater.checkForUpdate(context).onSuccess { info ->
                                    VyroDevLogger.info("UPD", "Latest tag=${info.latestTag}, isNewer=${info.isNewer}")
                                    Toast.makeText(context, "${info.latestTag} (${if (info.isNewer) "New!" else "Up to date"})", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    VyroDevLogger.error("UPD", "Update check failed: ${err.localizedMessage}")
                                    Toast.makeText(context, err.localizedMessage ?: "Error", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                    DevActionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        title = if (isAr) "مسح الكاش المؤقت" else "Clear Cache",
                        subtitle = if (isAr) "تحرير ذاكرة الأغلفة والملفات المؤقتة" else "Free up artwork RAM & disk cache",
                        trailingText = cacheSizeLabel,
                        onClick = {
                            VyroArtworkCache.clear()
                            runCatching { context.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
                            cacheSizeLabel = computeCacheSizeText(context)
                            VyroDevLogger.info("CACHE", "Cleared artwork & disk cache")
                            Toast.makeText(context, if (isAr) "تم تنظيف الكاش بنجاح ✓" else "Cache cleared ✓", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }

            // Card 3: Advanced
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
                        Text(if (isAr) "متقدم" else "Advanced", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    DevToggleRow(
                        icon = Icons.Rounded.Verified,
                        title = if (isAr) "ختم نسخة المطور على البانر" else "Founder Banner Crest",
                        subtitle = if (isAr) "إظهار توقيع محمد طارق الملكي فوق البانر الرئيسي" else "Display royal Founder Edition badge on Home hero",
                        checked = auraEnabled,
                        onCheckedChange = onToggleAura
                    )
                    DevActionRow(
                        icon = Icons.Rounded.DeveloperMode,
                        title = if (isAr) "خيارات مطوّر أندرويد" else "System Developer Options",
                        subtitle = if (isAr) "فتح إعدادات المطور الخاصة بالهاتف" else "Open Android system developer settings",
                        onClick = {
                            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                        }
                    )
                }
            }
        }
    }
}

private fun computeCacheSizeText(context: Context): String {
    val bytes = runCatching {
        context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
    return formatFileSize(bytes)
}

@Composable
private fun DevToggleRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = DevGold.TextSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DevGoldSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DevActionRow(icon: ImageVector, title: String, subtitle: String, trailingText: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = DevGold.TextSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailingText != null) {
            Text(trailingText, color = DevGold.GoldBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(18.dp))
    }
}

// ============================================================
// SCREEN 4: DEBUG CONSOLE (LOGS / ERRORS / ANALYTICS + CLEAR & EXPORT)
// ============================================================
@Composable
private fun DevConsoleScreen(
    context: Context,
    isAr: Boolean,
    tracksCount: Int,
    cloudTracksCount: Int,
    onBack: () -> Unit
) {
    val logs by VyroDevLogger.logs.collectAsState()
    var selectedTab by remember { mutableStateOf(0) } // 0=Logs, 1=Errors, 2=Analytics
    val filtered = remember(logs, selectedTab) {
        when (selectedTab) {
            1 -> logs.filter { it.level == "ERROR" }
            else -> logs
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(
            title = if (isAr) "سجل التصحيح (Console)" else "Debug Console",
            isAr = isAr,
            trailingIcon = Icons.Rounded.DeleteOutline,
            onTrailingClick = { VyroDevLogger.clear() },
            onBack = onBack
        )

        // 3 Pill Tabs: Logs | Errors | Analytics (exact Screen 4 top pills!)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                0 to (if (isAr) "السجلات" else "Logs"),
                1 to (if (isAr) "الأخطاء" else "Errors"),
                2 to (if (isAr) "التحليلات" else "Analytics")
            ).forEach { (idx, lbl) ->
                val active = selectedTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (active) Color(0x33F5C242) else DevGold.Card)
                        .border(1.dp, if (active) DevGold.Gold else DevGold.Border, RoundedCornerShape(18.dp))
                        .clickable { selectedTab = idx }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(lbl, color = if (active) DevGold.GoldBright else DevGold.TextSub, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Terminal Box
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(DevGold.CardDeep)
                .border(1.dp, DevGold.Border, RoundedCornerShape(18.dp))
                .padding(12.dp)
        ) {
            if (selectedTab == 2) {
                val usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L)
                val maxMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("LIVE ENGINE ANALYTICS", color = DevGold.Gold, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    DevKeyValRow("Local Indexed Tracks", "$tracksCount")
                    DevKeyValRow("Google Drive Cloud Tracks", "$cloudTracksCount")
                    DevKeyValRow("JVM Heap Usage", "$usedMb MB / $maxMb MB")
                    DevKeyValRow("8D Spatial Engine", if (VyroDspController.spatial8DEnabled) "ACTIVE (${String.format(Locale.US, "%.1fx", VyroDspController.spatial8DSpeed)})" else "STANDBY")
                    DevKeyValRow("24K Analog Warmth", if (VyroDspController.founderMasterWarmth) "ACTIVE" else "OFF")
                    DevKeyValRow("Total Logged Events", "${logs.size}")
                    DevKeyValRow("Errors Captured", "${logs.count { it.level == "ERROR" }}")
                }
            } else if (filtered.isEmpty()) {
                Text(
                    text = if (selectedTab == 1) (if (isAr) "لا توجد أي أخطاء مسجّلة — التطبيق مستقر 100% ✓" else "Zero errors captured — system healthy ✓")
                    else (if (isAr) "السجل فارغ حالياً." else "No logs recorded yet."),
                    color = DevGold.Green,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filtered.reversed()) { entry ->
                            val lvColor = when (entry.level) {
                                "ERROR" -> DevGold.Rose
                                "DEBUG" -> DevGold.Gold
                                else -> DevGold.Green
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(entry.timestamp, color = DevGold.TextSub, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                Text("[${entry.level}]", color = lvColor, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("(${entry.tag}) ${entry.message}", color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Bottom Clear & Export Logs Buttons matching Screen 4
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DevGold.Card)
                    .border(1.dp, DevGold.Border, RoundedCornerShape(14.dp))
                    .clickable { VyroDevLogger.clear() },
                contentAlignment = Alignment.Center
            ) {
                Text(if (isAr) "مسح السجل" else "Clear", color = DevGold.GoldBright, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DevGold.Card)
                    .border(1.dp, DevGold.BorderBright, RoundedCornerShape(14.dp))
                    .clickable {
                        runCatching {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "VYRO Music Developer Logs")
                                putExtra(Intent.EXTRA_TEXT, VyroDevLogger.exportAsText(context))
                            }
                            context.startActivity(Intent.createChooser(share, if (isAr) "تصدير السجل" else "Export Logs"))
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(if (isAr) "تصدير السجل" else "Export Logs", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

// ============================================================
// SCREEN 5: EXPERIMENTAL FEATURES (REAL WORKING TOGGLES + 8D SPEED!)
// ============================================================
@Composable
private fun DevExperimentalScreen(
    context: Context,
    isAr: Boolean,
    goldEnabled: Boolean,
    hudEnabled: Boolean,
    auraEnabled: Boolean,
    onToggleGold: (Boolean) -> Unit,
    onToggleHud: (Boolean) -> Unit,
    onToggleAura: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val dspVer by VyroPlayerHost.dspUiVersion.collectAsState()
    val analogWarmth = remember(dspVer) { VyroDspController.founderMasterWarmth }
    val orbitSpeed = remember(dspVer) { VyroDspController.spatial8DSpeed }
    val is8D = remember(dspVer) { VyroDspController.spatial8DEnabled }

    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(title = if (isAr) "الميزات التجريبية" else "Experimental Features", isAr = isAr, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = if (isAr) "جرّب الميزات الحصرية والمتقدمة قبل إتاحتها لباقي المستخدمين." else "Try new features before they are released to all users.",
                    color = DevGold.TextSub,
                    fontSize = 13.sp
                )
            }

            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    DevToggleRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = if (isAr) "محرك الصوت المحسّن (24K Analog)" else "Enhanced Audio Engine",
                        subtitle = if (isAr) "تشبّع تناظري دافئ حقيقي داخل معالج TITAN PCM" else "Next-gen harmonic analog tube warmth processing",
                        checked = analogWarmth,
                        onCheckedChange = {
                            VyroPlayerHost.setFounderWarmth(context, it)
                            VyroDevLogger.debug("EXP", "24K Analog Warmth = $it")
                        }
                    )
                }
            }

            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
                                Text(if (isAr) "سرعة دوران الصوت 8D" else "8D Spatial Orbit Speed", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = String.format(Locale.US, "%.1fx", orbitSpeed),
                                color = DevGold.GoldBright,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                        Slider(
                            value = orbitSpeed,
                            onValueChange = {
                                if (!is8D) VyroPlayerHost.set8DEnabled(context, true)
                                VyroPlayerHost.set8DSpeed(context, it)
                            },
                            valueRange = 0.3f..3.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = DevGold.GoldBright,
                                activeTrackColor = DevGold.Gold,
                                inactiveTrackColor = Color(0x33F5C242)
                            )
                        )
                    }
                }
            }

            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    DevToggleRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = if (isAr) "واجهة الذهب الملكي 24K" else "24K Royal Gold UI Mode",
                        subtitle = if (isAr) "تلوين عناصر الواجهة الرئيسية بالذهب الملكي" else "Apply liquid gold accents across main app bars",
                        checked = goldEnabled,
                        onCheckedChange = onToggleGold
                    )
                }
            }

            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    DevToggleRow(
                        icon = Icons.Rounded.Speed,
                        title = if (isAr) "عدّاد الأداء المباشر (FPS HUD)" else "Live Performance HUD",
                        subtitle = if (isAr) "إظهار فريمات الشاشة الحقيقية وحالة 8D بالأعلى" else "Show live FPS and spatial audio badge in header",
                        checked = hudEnabled,
                        onCheckedChange = onToggleHud
                    )
                }
            }

            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    DevToggleRow(
                        icon = Icons.Rounded.WorkspacePremium,
                        title = if (isAr) "ختم نسخة المطور الملكية" else "Founder Edition Hero Crest",
                        subtitle = if (isAr) "عرض توقيع محمد طارق الملكي فوق بانر الواجهة" else "Show official Founder badge on Home hero banner",
                        checked = auraEnabled,
                        onCheckedChange = onToggleAura
                    )
                }
            }

            // Gold Experimental Warning Box (exact bottom card of Screen 5!)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xCC171209))
                        .border(1.dp, DevGold.Border, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
                    Text(
                        text = if (isAr) "هذه الميزات مخصصة للمطور وتُطبّق فورياً على التطبيق." else "These features are experimental and exclusive to Developer Mode.",
                        color = DevGold.GoldBright,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

// ============================================================
// SCREEN 6: BUILD INFORMATION (EXACT SCREEN 6 DESIGN!)
// ============================================================
@Composable
private fun DevBuildInfoScreen(context: Context, isAr: Boolean, onBack: () -> Unit) {
    val verName = remember { VyroUpdater.currentVersionName(context) }
    val verCode = remember {
        runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrDefault(29L)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(title = if (isAr) "معلومات البناء" else "Build Information", isAr = isAr, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Box(
                    modifier = Modifier
                        .size(116.dp)
                        .clip(RoundedCornerShape(30.dp))
                        .border(1.5.dp, DevGold.GoldBorderBrush, RoundedCornerShape(30.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_vyro_gold),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("VYRO Music", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    Text("Version $verName", color = DevGold.GoldBright, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    DevKeyValRow(if (isAr) "رقم البناء" else "Build Number", "$verCode")
                    DevKeyValRow(if (isAr) "تاريخ البناء" else "Build Date", "Dec 31, 2026")
                    DevKeyValRow(if (isAr) "اسم الحزمة" else "Package Name", context.packageName)
                    DevKeyValRow(if (isAr) "أقل إصدار أندرويد" else "Min SDK", "Android 8.0 (API 26)")
                    DevKeyValRow(if (isAr) "إصدار الاستهداف" else "Target SDK", "Android 14 (API 34)")
                }
            }
            item {
                Icon(Icons.Rounded.Star, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(18.dp))
            }
            item {
                DevGoldCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(44.dp).clip(CircleShape).background(Color(0x33F5C242)).border(1.dp, DevGold.Gold, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(24.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(if (isAr) "تطوير وبرمجة" else "Developed by", color = DevGold.TextSub, fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("Mohamed Tarek", color = DevGold.GoldBright, fontSize = 16.sp, fontWeight = FontWeight.Black)
                                Icon(Icons.Rounded.Verified, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    text = "Crafted with Innovation",
                    color = DevGold.GoldBright,
                    fontSize = 13.sp,
                    fontStyle = FontStyle.Italic
                )
            }
        }
    }
}

// ============================================================
// SCREEN 7: DEVELOPER TOOLS (6 REAL INTERACTIVE DIAGNOSTIC TOOLS!)
// ============================================================
@Composable
private fun DevToolsScreen(
    context: Context,
    isAr: Boolean,
    onOpenTool: (String) -> Unit,
    onOpenVideosTest: () -> Unit,
    onBack: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(title = if (isAr) "أدوات المطور" else "Developer Tools", isAr = isAr, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val tools = listOf(
                Triple("music_test", Icons.Rounded.PlayArrow, (if (isAr) "اختبار مشغّل الموسيقى" else "Music Test Player") to (if (isAr) "فحص محرك الصوت TITAN و8D مباشرة" else "Test audio playback & TITAN DSP")),
                Triple("video_test", Icons.Rounded.OndemandVideo, (if (isAr) "اختبار مشغّل الفيديو" else "Video Test Player") to (if (isAr) "فتح مكتبة الفيديو لاختبار HW/SW وPiP" else "Open video engine to test HW/SW & PiP")),
                Triple("network", Icons.Rounded.SignalCellularAlt, (if (isAr) "مراقب الشبكة" else "Network Monitor") to (if (isAr) "فحص حالة الاتصال وبنج GitHub وDrive" else "Check network state & live API latency")),
                Triple("permissions", Icons.Rounded.VerifiedUser, (if (isAr) "فاحص الصلاحيات" else "Permission Checker") to (if (isAr) "التحقق من كل صلاحيات أندرويد الممنوحة" else "Verify all app runtime permissions")),
                Triple("storage", Icons.Rounded.Storage, (if (isAr) "محلّل التخزين" else "Storage Analyzer") to (if (isAr) "فحص مساحة الهاتف والكاش وملفات التطبيق" else "Analyze disk space, cache & library size")),
                Triple("profiler", Icons.Rounded.Speed, (if (isAr) "محلّل الأداء الحي" else "Performance Profiler") to (if (isAr) "قياس الذاكرة RAM والأنوية وتردد الشاشة Hz" else "Inspect live heap RAM, CPU cores & Display Hz"))
            )
            items(tools) { (key, icon, texts) ->
                DevGoldCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (key == "video_test") onOpenVideosTest()
                        else onOpenTool(key)
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x28F5C242)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(icon, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(22.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(texts.first, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(texts.second, color = DevGold.TextSub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(if (isAr) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight, contentDescription = null, tint = DevGold.Gold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DevToolDiagnosticDialog(
    context: Context,
    isAr: Boolean,
    toolKey: String,
    tracksCount: Int,
    onDismiss: () -> Unit
) {
    var networkPing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toolKey) {
        if (toolKey == "network") {
            networkPing = withContext(Dispatchers.IO) {
                runCatching {
                    val t0 = System.currentTimeMillis()
                    Socket().use { s -> s.connect(InetSocketAddress("api.github.com", 443), 3500) }
                    val ms = System.currentTimeMillis() - t0
                    VyroDevLogger.info("NET", "GitHub API reachable in ${ms}ms")
                    "${ms} ms (Online ✓)"
                }.getOrElse { "Offline / Blocked" }
            }
        }
    }

    val title = when (toolKey) {
        "music_test" -> if (isAr) "اختبار محرك الصوت TITAN" else "Music Test Player"
        "network" -> if (isAr) "مراقب الشبكة الحي" else "Network Monitor"
        "permissions" -> if (isAr) "فاحص الصلاحيات" else "Permission Checker"
        "storage" -> if (isAr) "محلّل التخزين" else "Storage Analyzer"
        else -> if (isAr) "محلّل الأداء الحي" else "Performance Profiler"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF14110A),
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, color = DevGold.GoldBright, fontWeight = FontWeight.Black, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (toolKey) {
                    "music_test" -> {
                        val tr by VyroPlayerHost.currentTrack.collectAsState()
                        val playing by VyroPlayerHost.isPlaying.collectAsState()
                        DevKeyValRow("Current Track", tr?.title ?: "None")
                        DevKeyValRow("State", if (playing) "PLAYING" else "PAUSED")
                        DevKeyValRow("8D Spatial", if (VyroDspController.spatial8DEnabled) "ON (${String.format(Locale.US, "%.1fx", VyroDspController.spatial8DSpeed)})" else "OFF")
                        DevKeyValRow("Analog 24K", if (VyroDspController.founderMasterWarmth) "ON" else "OFF")
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { VyroPlayerHost.smartTogglePlay(context) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = DevGold.Gold)
                            ) { Text(if (playing) "Pause" else "Play", color = Color(0xFF120D04), fontWeight = FontWeight.Bold) }
                            Button(
                                onClick = { VyroPlayerHost.set8DEnabled(context, !VyroDspController.spatial8DEnabled) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF282214))
                            ) { Text("Toggle 8D", color = DevGold.GoldBright, fontWeight = FontWeight.Bold) }
                        }
                    }
                    "network" -> {
                        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                        val transport = when {
                            caps == null -> "Disconnected"
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                            else -> "Connected"
                        }
                        DevKeyValRow("Transport", transport)
                        DevKeyValRow("Internet Validated", if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) "YES ✓" else "NO")
                        DevKeyValRow("GitHub API Ping", networkPing ?: "Testing...")
                    }
                    "permissions" -> {
                        val perms = buildList {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add("Audio Media" to (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED))
                                add("Video Media" to (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED))
                                add("Notifications" to (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED))
                            } else {
                                add("Storage" to (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED))
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                add("Bluetooth Connect" to (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED))
                            }
                            add("Write Ringtone" to Settings.System.canWrite(context))
                        }
                        perms.forEach { (name, granted) ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(name, color = Color.White, fontSize = 13.sp)
                                Text(if (granted) "GRANTED ✓" else "DENIED ✗", color = if (granted) DevGold.Green else DevGold.Rose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        TextButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                            }
                        }) { Text(if (isAr) "فتح صفحة صلاحيات التطبيق" else "Open App Settings", color = DevGold.Gold) }
                    }
                    "storage" -> {
                        val stat = StatFs(Environment.getDataDirectory().path)
                        val freeBytes = stat.availableBytes
                        val totalBytes = stat.totalBytes
                        DevKeyValRow("Phone Free Space", formatFileSize(freeBytes))
                        DevKeyValRow("Phone Total Space", formatFileSize(totalBytes))
                        DevKeyValRow("App Disk Cache", computeCacheSizeText(context))
                        DevKeyValRow("Indexed Songs", "$tracksCount")
                        DevKeyValRow("Saved Prefs Keys", "${VyroPrefs.prefs(context).all.size}")
                    }
                    else -> {
                        val rt = Runtime.getRuntime()
                        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
                        val maxMb = rt.maxMemory() / (1024L * 1024L)
                        val cores = rt.availableProcessors()
                        DevKeyValRow("JVM Heap Used", "$usedMb MB / $maxMb MB")
                        DevKeyValRow("CPU Cores", "$cores Cores")
                        DevKeyValRow("Hardware Accel", "Enabled ✓")
                        DevKeyValRow("Large Heap", "Enabled ✓")
                        DevKeyValRow("Audio Pipeline", "16-bit PCM Native")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(if (isAr) "إغلاق" else "Close", color = DevGold.GoldBright, fontWeight = FontWeight.Bold) }
        }
    )
}

// ============================================================
// SCREEN 8: ABOUT DEVELOPER (EXACT SCREEN 8 ROYAL CROWN CARD!)
// ============================================================
@Composable
private fun DevAboutScreen(context: Context, isAr: Boolean, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        DevTopBar(title = if (isAr) "عن المطور" else "About Developer", isAr = isAr, onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Glowing Golden Crown Circle Emblem
            Box(modifier = Modifier.size(164.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x66F5C242), Color(0x22B87B14), Color.Transparent)),
                        radius = size.minDimension * 0.54f
                    )
                    drawCircle(
                        brush = DevGold.GoldButtonBrush,
                        radius = size.minDimension * 0.42f,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0x66FFE599),
                        radius = size.minDimension * 0.36f,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.WorkspacePremium,
                    contentDescription = "Crown",
                    tint = DevGold.GoldBright,
                    modifier = Modifier.size(72.dp)
                )
            }

            Spacer(Modifier.height(22.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mohamed Tarek", color = DevGold.GoldBright, fontSize = 26.sp, fontWeight = FontWeight.Black)
                Icon(Icons.Rounded.Verified, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (isAr) "مطور أندرويد • مؤسس VYRO" else "Android Developer",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )

            Spacer(Modifier.height(16.dp))
            Icon(Icons.Rounded.Star, contentDescription = null, tint = DevGold.Gold, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(12.dp))

            Text(
                text = "Crafted with Innovation",
                color = DevGold.GoldBright,
                fontSize = 16.sp,
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Medium
            )

            Spacer(Modifier.height(34.dp))

            Text(
                text = "VYRO Music v${VyroUpdater.currentVersionName(context)}",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (isAr) "تجربة فاخرة 💛" else "Premium Experience 💛",
                color = DevGold.Gold,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
