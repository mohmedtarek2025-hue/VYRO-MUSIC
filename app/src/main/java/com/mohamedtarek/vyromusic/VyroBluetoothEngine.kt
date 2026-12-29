package com.mohamedtarek.vyromusic

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

enum class BtDeviceCategory(val labelAr: String, val labelEn: String) {
    AIRPODS("إيربودز", "AirPods"),
    SOUNDCORE("ساوندكور", "Soundcore"),
    GALAXY_BUDS("جالكسي بودز", "Galaxy Buds"),
    SMART_EARBUDS("سماعات ذكية", "Smart Earbuds"),
    CAR_AUDIO("نظام سيارة", "Car Audio"),
    SPEAKER("سماعة خارجية", "Speaker"),
    HEADPHONES("هيدفون", "Headphones"),
    UNKNOWN("جهاز بلوتوث", "Bluetooth");
    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
}

enum class SmartTouchAction(val id: String, val labelAr: String, val labelEn: String) {
    NEXT("next", "الأغنية التالية", "Next Track"),
    PREV("prev", "الأغنية السابقة", "Previous Track"),
    TOGGLE_8D("toggle_8d", "تبديل صوت 8D", "Toggle 8D"),
    SEEK_FWD_15("seek_fwd_15", "تقديم 15 ثانية", "Forward 15s"),
    SEEK_BACK_15("seek_back_15", "ترجيع 15 ثانية", "Rewind 15s"),
    BOOST_BASS("boost_bass", "تبديل البيز القوي", "Toggle Bass");
    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
    companion object { fun fromId(id: String?): SmartTouchAction = entries.firstOrNull { it.id == id } ?: NEXT }
}

data class AirPodsBatteryInfo(
    val modelName: String, val leftPercent: Int, val rightPercent: Int, val casePercent: Int,
    val leftCharging: Boolean, val rightCharging: Boolean, val caseCharging: Boolean, val rssi: Int, val updatedAtMs: Long
)

data class BtDeviceProfile(
    val address: String,
    val autoPlayOnConnect: Boolean = true,
    val eqPresetId: String = "keep",
    val enable8D: Boolean = false,
    val doubleTapAction: SmartTouchAction = SmartTouchAction.NEXT,
    val tripleTapAction: SmartTouchAction = SmartTouchAction.PREV,
    val forceCarMusic: Boolean = true,
    val autoOpenCarMode: Boolean = false,
    val carTargetVolumePercent: Int = 85
)

data class SmartBtDevice(
    val name: String, val address: String, val category: BtDeviceCategory, val isConnected: Boolean, val batteryLevel: Int
)

object VyroBluetoothEngine {
    private const val APPLE_MANUFACTURER_ID = 0x004C
    private const val GITHUB_CATALOG_URL = "https://raw.githubusercontent.com/mohmedtarek2025-hue/VYRO-MUSIC/main/devices_catalog.json"

    @Volatile var latestAirPodsBeacon: AirPodsBatteryInfo? = null; private set
    @Volatile private var cachedCatalog: List<Pair<String, String>>? = null

    fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
    } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasConnectPermission(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else true

    fun hasScanPermission(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    } else ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun getAdapter(context: Context): BluetoothAdapter? = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    fun isBluetoothEnabled(context: Context): Boolean = runCatching { getAdapter(context)?.isEnabled == true }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun extractDeviceExtra(intent: Intent): BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    @SuppressLint("MissingPermission")
    fun classifyDevice(device: BluetoothDevice, nameOverride: String? = null): BtDeviceCategory {
        val raw = (nameOverride ?: runCatching { device.name }.getOrNull()).orEmpty().lowercase(Locale.ROOT)
        val majorClass = runCatching { device.bluetoothClass?.deviceClass }.getOrNull() ?: 0
        return when {
            raw.contains("airpod") -> BtDeviceCategory.AIRPODS
            raw.contains("soundcore") || raw.contains("anker") || raw.contains("r50i") || raw.contains("liberty") -> BtDeviceCategory.SOUNDCORE
            raw.contains("galaxy buds") || raw.contains("buds") -> BtDeviceCategory.GALAXY_BUDS
            majorClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO || isLikelyCarName(raw) -> BtDeviceCategory.CAR_AUDIO
            majorClass == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER || raw.contains("jbl") || raw.contains("speaker") -> BtDeviceCategory.SPEAKER
            majorClass == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES || raw.contains("wh-") || raw.contains("headphone") -> BtDeviceCategory.HEADPHONES
            raw.contains("pod") || raw.contains("ear") || raw.contains("tws") || raw.contains("freebuds") || raw.contains("redmi") || raw.contains("oraimo") -> BtDeviceCategory.SMART_EARBUDS
            else -> BtDeviceCategory.UNKNOWN
        }
    }

    private fun isLikelyCarName(lower: String): Boolean {
        val hints = listOf("car", "auto", "kia", "hyundai", "toyota", "mercedes", "bmw", "honda", "nissan", "chevrolet", "mg ", "chery", "byd", "peugeot", "renault", "fiat", "ford", "carplay")
        return hints.any { lower.contains(it) }
    }

    fun readClassicBatteryLevel(device: BluetoothDevice): Int = runCatching {
        val level = device.javaClass.getMethod("getBatteryLevel").invoke(device) as? Int ?: -1
        if (level in 0..100) level else -1
    }.getOrDefault(-1)

    fun isDeviceConnectedReflect(device: BluetoothDevice): Boolean = runCatching {
        (device.javaClass.getMethod("isConnected").invoke(device) as? Boolean) == true
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    fun getBondedSmartDevices(context: Context): List<SmartBtDevice> {
        if (!hasConnectPermission(context) || !isBluetoothEnabled(context)) return emptyList()
        val bonded = runCatching { getAdapter(context)?.bondedDevices }.getOrNull() ?: return emptyList()
        return bonded.map { dev ->
            val name = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: dev.address
            val connected = isDeviceConnectedReflect(dev)
            SmartBtDevice(name, dev.address, classifyDevice(dev, name), connected, if (connected) readClassicBatteryLevel(dev) else -1)
        }.sortedWith(compareByDescending<SmartBtDevice> { it.isConnected }.thenBy { it.name })
    }

    fun findConnectedAudioDevice(context: Context): SmartBtDevice? = getBondedSmartDevices(context).firstOrNull { it.isConnected }

    fun parseAirPodsBleResult(result: ScanResult): AirPodsBatteryInfo? {
        val data = result.scanRecord?.getManufacturerSpecificData(APPLE_MANUFACTURER_ID) ?: return null
        if (data.size < 15 || (data[0].toInt() and 0xFF) != 0x07) return null
        val modelCode = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        val modelName = when (modelCode) {
            0x0220 -> "AirPods (1st Gen)"; 0x0F20 -> "AirPods (2nd Gen)"; 0x1320 -> "AirPods (3rd Gen)"
            0x0E20 -> "AirPods Pro"; 0x1420 -> "AirPods Pro 2"; 0x0A20 -> "AirPods Max"; else -> "AirPods"
        }
        val b6 = data[6].toInt() and 0xFF; val b7 = data[7].toInt() and 0xFF
        val l = (b6 shr 4) and 0x0F; val r = b6 and 0x0F; val c = b7 and 0x0F; val ch = (b7 shr 4) and 0x0F
        val lp = if (l in 0..10) l * 10 else -1; val rp = if (r in 0..10) r * 10 else -1; val cp = if (c in 0..10) c * 10 else -1
        if (lp < 0 && rp < 0 && cp < 0) return null
        return AirPodsBatteryInfo(modelName, lp, rp, cp, (ch and 0x02) != 0, (ch and 0x01) != 0, (ch and 0x04) != 0, result.rssi, System.currentTimeMillis()).also { latestAirPodsBeacon = it }
    }

    @SuppressLint("MissingPermission")
    fun startAirPodsBleScanner(context: Context, onAirPodsUpdate: (AirPodsBatteryInfo) -> Unit): ScanCallback? {
        if (!hasScanPermission(context) || !isBluetoothEnabled(context)) return null
        val scanner: BluetoothLeScanner = getAdapter(context)?.bluetoothLeScanner ?: return null
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) { parseAirPodsBleResult(result)?.let(onAirPodsUpdate) }
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { r -> parseAirPodsBleResult(r)?.let(onAirPodsUpdate) } }
        }
        return runCatching { scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback); callback }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    fun stopAirPodsBleScanner(context: Context, callback: ScanCallback?) {
        if (callback == null || !hasScanPermission(context)) return
        runCatching { getAdapter(context)?.bluetoothLeScanner?.stopScan(callback) }
    }

    fun forceCarAudioMusicMode(context: Context, targetVolumePercent: Int = 85) {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION") am.isBluetoothScoOn = false
            val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val desired = ((maxV * targetVolumePercent.coerceIn(30, 100)) / 100).coerceIn(1, maxV)
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < desired) am.setStreamVolume(AudioManager.STREAM_MUSIC, desired, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun safeFileName(address: String): String = "bt_img_" + address.replace(Regex("[^A-Za-z0-9]"), "_") + ".png"
    fun getCustomPhotoFile(context: Context, address: String): File = File(File(context.filesDir, "bt_photos").apply { mkdirs() }, safeFileName(address))

    fun saveCustomPhoto(context: Context, address: String, uri: Uri): Bitmap? = runCatching {
        val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val maxDim = 640
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val r = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * r).toInt().coerceAtLeast(1), (bmp.height * r).toInt().coerceAtLeast(1), true)
        } else bmp
        FileOutputStream(getCustomPhotoFile(context, address)).use { scaled.compress(Bitmap.CompressFormat.PNG, 92, it) }
        scaled
    }.getOrNull()

    fun loadSavedDevicePhoto(context: Context, address: String): Bitmap? {
        val f = getCustomPhotoFile(context, address)
        return if (f.exists() && f.length() >= 128L) runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() else null
    }

    fun fetchGithubCatalogImageUrl(deviceName: String): String? {
        val lower = deviceName.lowercase(Locale.ROOT)
        val entries = cachedCatalog ?: runCatching {
            val conn = (URL(GITHUB_CATALOG_URL).openConnection() as HttpURLConnection).apply { connectTimeout = 7000; readTimeout = 8000; setRequestProperty("User-Agent", "VYRO-MUSIC/6.0.3") }
            if (conn.responseCode in 200..299) {
                val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val kw = o.optString("keyword", "").lowercase(Locale.ROOT); val u = o.optString("image", "")
                    if (kw.isNotBlank() && u.isNotBlank()) kw to u else null
                }.also { cachedCatalog = it }
            } else emptyList()
        }.getOrDefault(emptyList())
        return entries.firstOrNull { (kw, _) -> lower.contains(kw) }?.second
    }

    fun loadProfile(prefs: SharedPreferences, address: String, category: BtDeviceCategory): BtDeviceProfile {
        val raw = VyroSafePrefs.getString(prefs, "bt_prof_$address", "")
        if (raw.isBlank()) {
            return BtDeviceProfile(
                address = address,
                eqPresetId = when (category) {
                    BtDeviceCategory.CAR_AUDIO -> "car"
                    BtDeviceCategory.AIRPODS, BtDeviceCategory.SOUNDCORE, BtDeviceCategory.GALAXY_BUDS, BtDeviceCategory.SMART_EARBUDS -> "earbuds"
                    else -> "keep"
                },
                autoOpenCarMode = category == BtDeviceCategory.CAR_AUDIO
            )
        }
        return runCatching {
            val o = JSONObject(raw)
            BtDeviceProfile(
                address = address,
                autoPlayOnConnect = o.optBoolean("autoPlay", true),
                eqPresetId = o.optString("eqPresetId", "keep"),
                enable8D = o.optBoolean("enable8D", false),
                doubleTapAction = SmartTouchAction.fromId(o.optString("doubleTap")),
                tripleTapAction = SmartTouchAction.fromId(o.optString("tripleTap")),
                forceCarMusic = o.optBoolean("forceCarMusic", true),
                autoOpenCarMode = o.optBoolean("autoOpenCarMode", false),
                carTargetVolumePercent = o.optInt("carVol", 85).coerceIn(30, 100)
            )
        }.getOrDefault(BtDeviceProfile(address = address))
    }

    fun saveProfile(prefs: SharedPreferences, profile: BtDeviceProfile) {
        val o = JSONObject().apply {
            put("autoPlay", profile.autoPlayOnConnect); put("eqPresetId", profile.eqPresetId); put("enable8D", profile.enable8D)
            put("doubleTap", profile.doubleTapAction.id); put("tripleTap", profile.tripleTapAction.id)
            put("forceCarMusic", profile.forceCarMusic); put("autoOpenCarMode", profile.autoOpenCarMode); put("carVol", profile.carTargetVolumePercent)
        }
        prefs.edit().putString("bt_prof_${profile.address}", o.toString()).apply()
    }

    fun applyProfileToDsp(context: Context, profile: BtDeviceProfile) {
        if (profile.eqPresetId != "keep") VyroDspController.applyPresetById(profile.eqPresetId)
        VyroPlayerHost.set8DEnabled(context, profile.enable8D)
    }
}
