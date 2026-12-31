package com.mohamedtarek.vyromusic

import android.content.Context
import androidx.compose.runtime.Immutable
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

@Immutable
data class AudioTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uriString: String,
    val filePath: String?,
    val folderName: String,
    val sizeBytes: Long,
    val dateAdded: Long,
    val isCloud: Boolean = false,
    val cloudFileId: String? = null
)

@Immutable
data class VideoItem(
    val id: Long,
    val title: String,
    val durationMs: Long,
    val uriString: String,
    val filePath: String?,
    val sizeBytes: Long,
    val resolution: String,
    val mimeType: String,
    val folderName: String,
    val dateAdded: Long
)

@Immutable
data class VyroPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<Long>
)

@Immutable
data class CloudTrackItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val modifiedTime: String
)

@Immutable
data class CloudUser(
    val displayName: String,
    val email: String,
    val photoUrl: String?
)

@Immutable
data class DriveStorageQuota(
    val usedBytes: Long,
    val limitBytes: Long
) {
    val ratio: Float
        get() = if (limitBytes > 0L) (usedBytes.toDouble() / limitBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val percent: Int
        get() = (ratio * 100f).toInt().coerceIn(0, 100)
}

/**
 * Exact 4-tab structure from VYRO 6.0 Showcase Board: Music • Videos • Cloud • Devices
 */

object VyroFounderConfig {
    const val FOUNDER_EMAIL = "mohmed.tarek2025@gmail.com"
    fun isFounder(email: String?): Boolean =
        email?.trim()?.equals(FOUNDER_EMAIL, ignoreCase = true) == true
}

enum class VyroTab(val labelAr: String, val labelEn: String) {
    MUSIC("الموسيقى", "Music"),
    VIDEOS("الفيديو", "Videos"),
    CLOUD("السحابة", "Cloud"),
    DEVICES("الأجهزة", "Devices");

    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
}

enum class LibraryFilter(val labelAr: String, val labelEn: String) {
    ALL("الكل", "All"),
    FAVORITES("المفضلة", "Favorites"),
    RECENT("الأخيرة", "Recent"),
    TOP_PLAYED("الأكثر تشغيلاً", "Most Played"),
    PLAYLISTS("القوائم", "Playlists"),
    FOLDERS("المجلدات", "Folders"),
    ARTISTS("الفنانون", "Artists");

    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
}


enum class LibrarySort(val labelAr: String, val labelEn: String) {
    NEWEST("الأحدث", "Newest"),
    TITLE("الاسم (أ-ي)", "Title A-Z"),
    ARTIST("الفنان", "Artist"),
    DURATION("الأطول مدة", "Duration");

    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
}

enum class RepeatMode { OFF, ALL, ONE }

/**
 * Exact 5 Silk Wave Wallpapers extracted from Showcase Board + Dynamic Glow + Pure OLED
 */
enum class VyroWallpaper(
    val titleAr: String,
    val titleEn: String,
    val drawableRes: Int?
) {
    AURORA("شفق بنفسجي", "Violet Silk", R.drawable.bg_1_aurora),
    OBSIDIAN("حرير الأوبسيديان", "Obsidian Silk", R.drawable.bg_2_obsidian),
    EMERALD("زمردي ليلي", "Emerald Mist", R.drawable.bg_3_emerald),
    VELVET("كهرمان دافئ", "Warm Gold", R.drawable.bg_4_velvet),
    CRIMSON("مخملي قرمزي", "Deep Velvet", R.drawable.bg_5_nebula),
    DYNAMIC_GLOW("توهّج الغلاف", "Artwork Glow", null),
    PURE_OLED("أسود OLED", "Pure OLED", null);

    fun title(isAr: Boolean): String = if (isAr) titleAr else titleEn
}

enum class VyroWidgetStyle(
    val id: Int,
    val labelAr: String,
    val labelEn: String,
    val isSquare: Boolean,
    val startColor: Int,
    val endColor: Int,
    val accentColor: Int,
    val isCircleCover: Boolean = false,
    val isFullBleed: Boolean = false
) {
    SQUARE_POSTER(0, "غلاف كامل", "Full Cover", true, 0xFF13151C.toInt(), 0xFF090A0F.toInt(), 0xFF8A5CF6.toInt(), isFullBleed = true),
    OLED_GLASS(1, "زجاج OLED", "OLED Glass", false, 0xE613151C.toInt(), 0xE61E1636.toInt(), 0xFF8A5CF6.toInt()),
    VIOLET_PULSE(2, "نبض بنفسجي", "Violet Pulse", false, 0xF025144D.toInt(), 0xF0090A0F.toInt(), 0xFF8A5CF6.toInt()),
    MINIMAL_DARK(3, "داكن هادئ", "Minimal Dark", false, 0xF213151C.toInt(), 0xF21E2128.toInt(), 0xFFFFFFFF.toInt()),
    CYAN_NEBULA(4, "سماوي سيان", "Cyan Flow", false, 0xEB0B1B2B.toInt(), 0xEB090A0F.toInt(), 0xFF00D4FF.toInt()),
    ROSE_VELVET(5, "مخملي وردي", "Rose Velvet", false, 0xEB2A1024.toInt(), 0xEB090A0F.toInt(), 0xFFF472B6.toInt()),
    EMERALD_NIGHT(6, "ليل زمردي", "Emerald Night", false, 0xEB0B241E.toInt(), 0xEB090A0F.toInt(), 0xFF34D399.toInt()),
    AMBER_STUDIO(7, "استوديو دافئ", "Warm Studio", false, 0xEB26180C.toInt(), 0xEB090A0F.toInt(), 0xFFF5A623.toInt()),
    SQUARE_GLOW(8, "مربع متوهج", "Square Glow", true, 0xF01C1338.toInt(), 0xF0090A0F.toInt(), 0xFF8A5CF6.toInt(), isFullBleed = true),
    SQUARE_VINYL(9, "مربع فينيل", "Square Vinyl", true, 0xF213151C.toInt(), 0xF2090A0F.toInt(), 0xFFE2E8F0.toInt(), isCircleCover = true, isFullBleed = false),
    SQUARE_OCEAN(10, "مربع سيان", "Square Cyan", true, 0xF00C2236.toInt(), 0xF0090A0F.toInt(), 0xFF00D4FF.toInt(), isFullBleed = true),
    SQUARE_CRIMSON(11, "مربع قرمزي", "Square Crimson", true, 0xF030101D.toInt(), 0xF0090A0F.toInt(), 0xFFFB7185.toInt(), isFullBleed = true),
    SQUARE_GOLD(12, "مربع ذهبي", "Square Gold", true, 0xF02B1F0B.toInt(), 0xF0090A0F.toInt(), 0xFFF5A623.toInt(), isFullBleed = true),
    SQUARE_OLED(13, "مربع OLED", "Square OLED", true, 0xFF000000.toInt(), 0xFF13151C.toInt(), 0xFF8A5CF6.toInt(), isFullBleed = true);

    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
    companion object {
        fun fromId(id: Int): VyroWidgetStyle = entries.firstOrNull { it.id == id } ?: SQUARE_POSTER
    }
}

object VyroSafePrefs {
    private fun raw(prefs: SharedPreferences, key: String): Any? = runCatching { prefs.all[key] }.getOrNull()

    fun getString(prefs: SharedPreferences, key: String, def: String): String = when (val v = raw(prefs, key)) {
        null -> def; is String -> v; else -> v.toString()
    }

    fun getInt(prefs: SharedPreferences, key: String, def: Int): Int = when (val v = raw(prefs, key)) {
        null -> def; is Int -> v; is Number -> v.toInt()
        is String -> v.trim().toIntOrNull() ?: v.trim().toFloatOrNull()?.toInt() ?: def
        else -> def
    }

    fun getLong(prefs: SharedPreferences, key: String, def: Long): Long = when (val v = raw(prefs, key)) {
        null -> def; is Long -> v; is Number -> v.toLong()
        is String -> v.trim().toLongOrNull() ?: def
        else -> def
    }

    fun getFloat(prefs: SharedPreferences, key: String, def: Float): Float = when (val v = raw(prefs, key)) {
        null -> def; is Float -> v; is Number -> v.toFloat()
        is String -> v.trim().toFloatOrNull() ?: def
        else -> def
    }

    fun getBoolean(prefs: SharedPreferences, key: String, def: Boolean): Boolean = when (val v = raw(prefs, key)) {
        null -> def; is Boolean -> v; is Number -> v.toInt() != 0
        is String -> v.trim().equals("true", true) || v.trim() == "1"
        else -> def
    }

    fun getLongSet(prefs: SharedPreferences, key: String): Set<Long> {
        val v = raw(prefs, key) ?: return emptySet()
        return runCatching {
            when (v) {
                is Set<*> -> v.mapNotNull { it?.toString()?.trim()?.toLongOrNull() }.toSet()
                is String -> {
                    val t = v.trim()
                    if (t.startsWith("[")) {
                        val arr = JSONArray(t)
                        (0 until arr.length()).mapNotNull { arr.optString(it).toLongOrNull() }.toSet()
                    } else emptySet()
                }
                else -> emptySet()
            }
        }.getOrDefault(emptySet())
    }

    fun getLongList(prefs: SharedPreferences, key: String): List<Long> {
        val t = getString(prefs, key, "[]").trim()
        return runCatching {
            if (t.startsWith("[")) {
                val arr = JSONArray(t)
                (0 until arr.length()).mapNotNull { arr.optString(it).toLongOrNull() }
            } else emptyList()
        }.getOrDefault(emptyList())
    }

    fun getPlayCounts(prefs: SharedPreferences): Map<Long, Int> {
        val t = getString(prefs, "play_counts_json", "{}")
        return runCatching {
            val obj = JSONObject(t)
            val map = mutableMapOf<Long, Int>()
            obj.keys().forEach { k -> k.toLongOrNull()?.let { id -> map[id] = obj.optInt(k, 0) } }
            map
        }.getOrDefault(emptyMap())
    }
}

object VyroPrefs {
    private const val PREFS_NAME = "vyro_music_v6_prefs"
    private const val KEY_WALLPAPER = "wallpaper_id"
    private const val KEY_WIDGET = "widget_style"
    private const val KEY_LANG_AR = "lang_ar"
    private const val KEY_CROSSFADE = "crossfade_sec"
    private const val KEY_FAVORITES = "favorite_ids_json"
    private const val KEY_HIDDEN = "hidden_ids_json"
    private const val KEY_RECENT = "recent_ids_json"
    private const val KEY_PLAYLISTS = "playlists_json"
    private const val KEY_WELCOME_603 = "seen_welcome_603"
    private const val KEY_SW_VIDEO = "prefer_sw_video"
    private const val KEY_LAST_TRACK_ID = "last_track_id"
    private const val KEY_LAST_POS_MS = "last_pos_ms"
    private const val KEY_LAST_VIDEO_ID = "last_video_id"
    private const val KEY_LAST_VIDEO_POS = "last_video_pos"
    private const val KEY_STAT_SECONDS = "stat_listen_seconds"
    private const val KEY_STAT_TRACKS = "stat_tracks_played"
    private const val KEY_UPDATE_ALERTS = "update_alerts_enabled"
    private const val KEY_NOTIFIED_UPDATE_TAG = "notified_update_tag"
    private const val KEY_SORT_MODE = "library_sort_mode"
    private const val KEY_FOUNDER_GOLD = "founder_gold_theme"
    private const val KEY_FOUNDER_HUD = "founder_fps_hud"
    private const val KEY_FOUNDER_AURA = "founder_gold_aura"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isArabic(context: Context): Boolean {
        val p = prefs(context)
        val defaultAr = Locale.getDefault().language.equals("ar", ignoreCase = true)
        return VyroSafePrefs.getBoolean(p, KEY_LANG_AR, defaultAr)
    }

    fun setArabic(context: Context, isAr: Boolean) {
        prefs(context).edit().putBoolean(KEY_LANG_AR, isAr).apply()
    }

    fun getCrossfadeSec(context: Context): Int =
        VyroSafePrefs.getInt(prefs(context), KEY_CROSSFADE, 0).coerceIn(0, 12)

    fun setCrossfadeSec(context: Context, sec: Int) {
        prefs(context).edit().putInt(KEY_CROSSFADE, sec.coerceIn(0, 12)).apply()
    }

    fun hasSeenWelcome(context: Context): Boolean =
        VyroSafePrefs.getBoolean(prefs(context), KEY_WELCOME_603, false)

    fun markWelcomeSeen(context: Context) {
        prefs(context).edit().putBoolean(KEY_WELCOME_603, true).apply()
    }

    fun getWallpaper(context: Context): VyroWallpaper {
        val name = VyroSafePrefs.getString(prefs(context), KEY_WALLPAPER, VyroWallpaper.PURE_OLED.name)
        return VyroWallpaper.entries.firstOrNull { it.name == name } ?: VyroWallpaper.PURE_OLED
    }

    fun setWallpaper(context: Context, wp: VyroWallpaper) {
        prefs(context).edit().putString(KEY_WALLPAPER, wp.name).apply()
    }

    fun getWidgetStyle(context: Context): VyroWidgetStyle =
        VyroWidgetStyle.fromId(VyroSafePrefs.getInt(prefs(context), KEY_WIDGET, 0))

    fun setWidgetStyle(context: Context, style: VyroWidgetStyle) {
        prefs(context).edit().putInt(KEY_WIDGET, style.id).apply()
    }

    fun getPreferSoftwareVideo(context: Context): Boolean =
        VyroSafePrefs.getBoolean(prefs(context), KEY_SW_VIDEO, false)

    fun setPreferSoftwareVideo(context: Context, preferSw: Boolean) {
        prefs(context).edit().putBoolean(KEY_SW_VIDEO, preferSw).apply()
    }

    fun saveLastPlayback(context: Context, trackId: Long, positionMs: Long, track: AudioTrack? = null) {
        val ed = prefs(context).edit()
            .putLong(KEY_LAST_TRACK_ID, trackId)
            .putLong(KEY_LAST_POS_MS, positionMs.coerceAtLeast(0L))
        if (track != null) {
            ed.putString("last_title", track.title)
                .putString("last_artist", track.artist)
                .putString("last_uri", track.uriString)
                .putString("last_file_path", track.filePath ?: "")
        }
        ed.apply()
    }

    fun getLastTitle(context: Context): String = VyroSafePrefs.getString(prefs(context), "last_title", "VYRO Music")
    fun getLastArtist(context: Context): String = VyroSafePrefs.getString(prefs(context), "last_artist", "Mohamed Tarek")
    fun getLastUri(context: Context): String = VyroSafePrefs.getString(prefs(context), "last_uri", "")
    fun getLastFilePath(context: Context): String = VyroSafePrefs.getString(prefs(context), "last_file_path", "")

    fun getLastTrackId(context: Context): Long = VyroSafePrefs.getLong(prefs(context), KEY_LAST_TRACK_ID, -1L)
    fun getLastPosMs(context: Context): Long = VyroSafePrefs.getLong(prefs(context), KEY_LAST_POS_MS, 0L)

    fun saveLastVideo(context: Context, videoId: Long, positionMs: Long) {
        prefs(context).edit()
            .putLong(KEY_LAST_VIDEO_ID, videoId)
            .putLong(KEY_LAST_VIDEO_POS, positionMs.coerceAtLeast(0L))
            .apply()
    }

    fun getLastVideoId(context: Context): Long = VyroSafePrefs.getLong(prefs(context), KEY_LAST_VIDEO_ID, -1L)
    fun getLastVideoPos(context: Context): Long = VyroSafePrefs.getLong(prefs(context), KEY_LAST_VIDEO_POS, 0L)

    fun getFavorites(context: Context): Set<Long> {
        val p = prefs(context)
        return VyroSafePrefs.getLongSet(p, KEY_FAVORITES) + VyroSafePrefs.getLongSet(p, "favorite_ids")
    }

    fun saveFavorites(context: Context, ids: Set<Long>) {
        val arr = JSONArray().apply { ids.forEach { put(it) } }
        prefs(context).edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }

    fun getHiddenIds(context: Context): Set<Long> = VyroSafePrefs.getLongSet(prefs(context), KEY_HIDDEN)

    fun saveHiddenIds(context: Context, ids: Set<Long>) {
        val arr = JSONArray().apply { ids.forEach { put(it) } }
        prefs(context).edit().putString(KEY_HIDDEN, arr.toString()).apply()
    }

    fun getRecentIds(context: Context): List<Long> = VyroSafePrefs.getLongList(prefs(context), KEY_RECENT)

    fun pushRecentId(context: Context, trackId: Long): List<Long> {
        val next = (listOf(trackId) + getRecentIds(context).filter { it != trackId }).take(40)
        val arr = JSONArray().apply { next.forEach { put(it) } }
        prefs(context).edit().putString(KEY_RECENT, arr.toString()).apply()
        return next
    }

    fun getPlayCounts(context: Context): Map<Long, Int> = VyroSafePrefs.getPlayCounts(prefs(context))

    fun incrementPlayCount(context: Context, trackId: Long) {
        val map = getPlayCounts(context).toMutableMap()
        map[trackId] = (map[trackId] ?: 0) + 1
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k.toString(), v) }
        val total = VyroSafePrefs.getInt(prefs(context), KEY_STAT_TRACKS, 0) + 1
        prefs(context).edit().putString("play_counts_json", obj.toString()).putInt(KEY_STAT_TRACKS, total).apply()
    }

    fun addListeningSeconds(context: Context, deltaSec: Long) {
        if (deltaSec <= 0L || deltaSec > 10800L) return
        val cur = VyroSafePrefs.getLong(prefs(context), KEY_STAT_SECONDS, 0L)
        prefs(context).edit().putLong(KEY_STAT_SECONDS, cur + deltaSec).apply()
    }

    fun getListeningSeconds(context: Context): Long = VyroSafePrefs.getLong(prefs(context), KEY_STAT_SECONDS, 0L)
    fun getTracksPlayedCount(context: Context): Int = VyroSafePrefs.getInt(prefs(context), KEY_STAT_TRACKS, 0)

    fun getPlaylists(context: Context): List<VyroPlaylist> {
        val raw = VyroSafePrefs.getString(prefs(context), KEY_PLAYLISTS, "[]")
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val idsArr = obj.optJSONArray("trackIds") ?: JSONArray()
                VyroPlaylist(
                    id = obj.optString("id", "pl_$i"),
                    name = obj.optString("name", "قائمة $i"),
                    trackIds = (0 until idsArr.length()).map { j -> idsArr.getLong(j) }
                )
            }
        }.getOrDefault(emptyList())
    }

    fun savePlaylists(context: Context, playlists: List<VyroPlaylist>) {
        val arr = JSONArray()
        playlists.forEach { pl ->
            val obj = JSONObject()
            obj.put("id", pl.id); obj.put("name", pl.name)
            obj.put("trackIds", JSONArray().apply { pl.trackIds.forEach { put(it) } })
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_PLAYLISTS, arr.toString()).apply()
    }

    fun resetThemeToDefault(context: Context) { setWallpaper(context, VyroWallpaper.PURE_OLED) }
    fun resetWidgetToDefault(context: Context) { setWidgetStyle(context, VyroWidgetStyle.SQUARE_POSTER) }

    fun getUpdateAlertsEnabled(context: Context): Boolean =
        VyroSafePrefs.getBoolean(prefs(context), KEY_UPDATE_ALERTS, true)

    fun setUpdateAlertsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_UPDATE_ALERTS, enabled).apply()
    }

    fun getNotifiedUpdateTag(context: Context): String =
        VyroSafePrefs.getString(prefs(context), KEY_NOTIFIED_UPDATE_TAG, "")

    fun setNotifiedUpdateTag(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_NOTIFIED_UPDATE_TAG, tag).apply()
    }

    fun getLibrarySort(context: Context): LibrarySort {
        val name = VyroSafePrefs.getString(prefs(context), KEY_SORT_MODE, LibrarySort.NEWEST.name)
        return LibrarySort.entries.firstOrNull { it.name == name } ?: LibrarySort.NEWEST
    }

    fun setLibrarySort(context: Context, sort: LibrarySort) {
        prefs(context).edit().putString(KEY_SORT_MODE, sort.name).apply()
    }

    fun isFounderGoldEnabled(context: Context): Boolean = VyroSafePrefs.getBoolean(prefs(context), KEY_FOUNDER_GOLD, false)
    fun setFounderGoldEnabled(context: Context, v: Boolean) { prefs(context).edit().putBoolean(KEY_FOUNDER_GOLD, v).apply() }

    fun isFounderHudEnabled(context: Context): Boolean = VyroSafePrefs.getBoolean(prefs(context), KEY_FOUNDER_HUD, false)
    fun setFounderHudEnabled(context: Context, v: Boolean) { prefs(context).edit().putBoolean(KEY_FOUNDER_HUD, v).apply() }

    fun isFounderAuraEnabled(context: Context): Boolean = VyroSafePrefs.getBoolean(prefs(context), KEY_FOUNDER_AURA, false)
    fun setFounderAuraEnabled(context: Context, v: Boolean) { prefs(context).edit().putBoolean(KEY_FOUNDER_AURA, v).apply() }

    private const val KEY_DEV_LOGS_ENABLED = "dev_debug_logs_enabled"
    private const val KEY_DAILY_PLAYS_JSON = "stats_daily_plays_json"

    fun isDevLogsEnabled(context: Context): Boolean = VyroSafePrefs.getBoolean(prefs(context), KEY_DEV_LOGS_ENABLED, true)
    fun setDevLogsEnabled(context: Context, v: Boolean) { prefs(context).edit().putBoolean(KEY_DEV_LOGS_ENABLED, v).apply() }

    fun recordDailyPlay(context: Context) {
        runCatching {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val today = sdf.format(java.util.Date())
            val obj = JSONObject(VyroSafePrefs.getString(prefs(context), KEY_DAILY_PLAYS_JSON, "{}"))
            obj.put(today, obj.optInt(today, 0) + 1)
            prefs(context).edit().putString(KEY_DAILY_PLAYS_JSON, obj.toString()).apply()
        }
    }

    fun getLast7DaysPlays(context: Context): List<Pair<String, Int>> {
        val obj = runCatching { JSONObject(VyroSafePrefs.getString(prefs(context), KEY_DAILY_PLAYS_JSON, "{}")) }.getOrDefault(JSONObject())
        val keyFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val dayFmt = java.text.SimpleDateFormat("EEE", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -6)
        val out = mutableListOf<Pair<String, Int>>()
        for (i in 0 until 7) {
            val d = cal.time
            out.add(dayFmt.format(d) to obj.optInt(keyFmt.format(d), 0))
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return out
    }


    fun exportBackupJson(context: Context): String {
        val root = JSONObject()
        root.put("version", "6.1.1-TITAN")
        root.put("wallpaper", getWallpaper(context).name)
        root.put("widgetStyle", getWidgetStyle(context).id)
        root.put("crossfadeSec", getCrossfadeSec(context))
        root.put("preferSwVideo", getPreferSoftwareVideo(context))
        root.put("favorites", JSONArray().apply { getFavorites(context).forEach { put(it) } })
        root.put("hidden", JSONArray().apply { getHiddenIds(context).forEach { put(it) } })
        root.put("playlists", JSONArray(VyroSafePrefs.getString(prefs(context), KEY_PLAYLISTS, "[]")))
        root.put("stat_listen_seconds", getListeningSeconds(context))
        root.put("stat_tracks_played", getTracksPlayedCount(context))
        return root.toString(2)
    }

    fun importBackupJson(context: Context, jsonStr: String) {
        val root = JSONObject(jsonStr)
        VyroWallpaper.entries.firstOrNull { it.name == root.optString("wallpaper", "") }?.let { setWallpaper(context, it) }
        setWidgetStyle(context, VyroWidgetStyle.fromId(root.optInt("widgetStyle", 0)))
        setCrossfadeSec(context, root.optInt("crossfadeSec", 0))
        setPreferSoftwareVideo(context, root.optBoolean("preferSwVideo", false))
        root.optJSONArray("favorites")?.let { arr -> saveFavorites(context, (0 until arr.length()).map { arr.getLong(it) }.toSet()) }
        root.optJSONArray("hidden")?.let { arr -> saveHiddenIds(context, (0 until arr.length()).map { arr.getLong(it) }.toSet()) }
        root.optJSONArray("playlists")?.let { arr -> prefs(context).edit().putString(KEY_PLAYLISTS, arr.toString()).apply() }
    }
}
