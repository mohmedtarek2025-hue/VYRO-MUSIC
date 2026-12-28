package com.mohamedtarek.vyromusic

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class AudioTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uriString: String,
    val albumArtUri: String?,
    val folderName: String,
    val sizeBytes: Long,
    val dateAdded: Long,
    val isCloud: Boolean = false,
    val cloudFileId: String? = null
)

data class VideoItem(
    val id: Long,
    val title: String,
    val durationMs: Long,
    val uriString: String,
    val sizeBytes: Long,
    val resolution: String,
    val mimeType: String,
    val folderName: String,
    val dateAdded: Long
)

data class VyroPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<Long>
)

data class CloudTrackItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val modifiedTime: String
)

data class CloudUser(
    val displayName: String,
    val email: String,
    val photoUrl: String?
)

enum class VyroTab(val label: String) {
    HOME("الموسيقى"),
    VIDEOS("الفيديو"),
    CLOUD("السحابة"),
    STUDIO("الاستوديو")
}

enum class LibraryFilter(val label: String) {
    ALL("الكل"),
    FAVORITES("المفضلة"),
    PLAYLISTS("القوائم"),
    FOLDERS("المجلدات"),
    ARTISTS("الفنانون")
}

enum class RepeatMode {
    OFF, ALL, ONE
}

enum class VyroBackground(val title: String, val subtitle: String) {
    DYNAMIC_MESH("توهّج الألبوم الحي", "يتلوّن تلقائياً من غلاف الأغنية"),
    MIDNIGHT_AURORA("شفق منتصف الليل", "تدرج بنفسجي OLED مريح للعين"),
    NEBULA_SILK("حرير السديم", "موجات ناعمة هادئة"),
    WARM_STUDIO("استوديو دافئ", "إضاءة كهرمانية خافتة"),
    PURE_OLED("أسود OLED نقي", "أقصى توفير للبطارية")
}

enum class VyroWidgetStyle(
    val id: Int,
    val label: String,
    val isSquare: Boolean,
    val startColor: Int,
    val endColor: Int,
    val accentColor: Int
) {
    OLED_GLASS(0, "زجاج OLED", false, 0xE610121C.toInt(), 0xE61B1530.toInt(), 0xFF8A5CF6.toInt()),
    VIOLET_PULSE(1, "نبض بنفسجي", false, 0xF025144D.toInt(), 0xF00D0E18.toInt(), 0xFFB794FF.toInt()),
    MINIMAL_DARK(2, "داكن هادئ", false, 0xF2121318.toInt(), 0xF2181A22.toInt(), 0xFFF7F7FA.toInt()),
    CYAN_NEBULA(3, "سديم سماوي", false, 0xEB0B1B2B.toInt(), 0xEB10121E.toInt(), 0xFF38BDF8.toInt()),
    ROSE_VELVET(4, "مخملي وردي", false, 0xEB2A1024.toInt(), 0xEB100D18.toInt(), 0xFFF472B6.toInt()),
    EMERALD_NIGHT(5, "ليل زمردي", false, 0xEB0B241E.toInt(), 0xEB0D1216.toInt(), 0xFF34D399.toInt()),
    AMBER_STUDIO(6, "استوديو دافئ", false, 0xEB26180C.toInt(), 0xEB120E10.toInt(), 0xFFFBBF24.toInt()),
    PURE_BLACK(7, "أسود نقي", false, 0xFF000000.toInt(), 0xFF08090D.toInt(), 0xFF8A5CF6.toInt()),
    SQUARE_GLOW(8, "مربع متوهج", true, 0xF01C1338.toInt(), 0xF0090A0F.toInt(), 0xFF8A5CF6.toInt()),
    SQUARE_VINYL(9, "مربع فينيل", true, 0xF214151E.toInt(), 0xF20A0B10.toInt(), 0xFFE2E8F0.toInt()),
    SQUARE_OCEAN(10, "مربع محيطي", true, 0xF00C2236.toInt(), 0xF0090C14.toInt(), 0xFF38BDF8.toInt()),
    SQUARE_CRIMSON(11, "مربع قرمزي", true, 0xF030101D.toInt(), 0xF00C0A12.toInt(), 0xFFFB7185.toInt()),
    SQUARE_GOLD(12, "مربع ذهبي", true, 0xF02B1F0B.toInt(), 0xF00D0B0A.toInt(), 0xFFFBBF24.toInt()),
    SQUARE_OLED(13, "مربع OLED", true, 0xFF000000.toInt(), 0xFF0F111A.toInt(), 0xFFA78BFA.toInt());

    companion object {
        fun fromId(id: Int): VyroWidgetStyle = entries.firstOrNull { it.id == id } ?: OLED_GLASS
    }
}

object VyroPrefs {
    private const val PREFS_NAME = "vyro_music_v6_prefs"
    private const val KEY_BG = "bg_style"
    private const val KEY_WIDGET = "widget_style"
    private const val KEY_FAVORITES = "favorite_ids"
    private const val KEY_PLAYLISTS = "playlists_json"
    private const val KEY_WELCOME_60 = "seen_welcome_6_0"
    private const val KEY_SW_VIDEO = "prefer_sw_video"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasSeenWelcome60(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WELCOME_60, false)

    fun markWelcome60Seen(context: Context) {
        prefs(context).edit().putBoolean(KEY_WELCOME_60, true).apply()
    }

    fun getBackground(context: Context): VyroBackground {
        val name = prefs(context).getString(KEY_BG, VyroBackground.DYNAMIC_MESH.name)
        return VyroBackground.entries.firstOrNull { it.name == name } ?: VyroBackground.DYNAMIC_MESH
    }

    fun setBackground(context: Context, bg: VyroBackground) {
        prefs(context).edit().putString(KEY_BG, bg.name).apply()
    }

    fun getWidgetStyle(context: Context): VyroWidgetStyle =
        VyroWidgetStyle.fromId(prefs(context).getInt(KEY_WIDGET, 0))

    fun setWidgetStyle(context: Context, style: VyroWidgetStyle) {
        prefs(context).edit().putInt(KEY_WIDGET, style.id).apply()
    }

    fun getPreferSoftwareVideo(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SW_VIDEO, false)

    fun setPreferSoftwareVideo(context: Context, preferSw: Boolean) {
        prefs(context).edit().putBoolean(KEY_SW_VIDEO, preferSw).apply()
    }

    fun getFavorites(context: Context): Set<Long> {
        val raw = prefs(context).getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet()
        return raw.mapNotNull { it.toLongOrNull() }.toSet()
    }

    fun saveFavorites(context: Context, ids: Set<Long>) {
        prefs(context).edit().putStringSet(KEY_FAVORITES, ids.map { it.toString() }.toSet()).apply()
    }

    fun getPlaylists(context: Context): List<VyroPlaylist> {
        val raw = prefs(context).getString(KEY_PLAYLISTS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val idsArr = obj.optJSONArray("trackIds") ?: JSONArray()
                val ids = (0 until idsArr.length()).map { j -> idsArr.getLong(j) }
                VyroPlaylist(
                    id = obj.optString("id", "pl_$i"),
                    name = obj.optString("name", "قائمة $i"),
                    trackIds = ids
                )
            }
        }.getOrDefault(emptyList())
    }

    fun savePlaylists(context: Context, playlists: List<VyroPlaylist>) {
        val arr = JSONArray()
        playlists.forEach { pl ->
            val obj = JSONObject()
            obj.put("id", pl.id)
            obj.put("name", pl.name)
            val idsArr = JSONArray()
            pl.trackIds.forEach { idsArr.put(it) }
            obj.put("trackIds", idsArr)
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_PLAYLISTS, arr.toString()).apply()
    }

    fun exportBackupJson(context: Context): String {
        val root = JSONObject()
        root.put("version", "6.0.0")
        root.put("background", getBackground(context).name)
        root.put("widgetStyle", getWidgetStyle(context).id)
        root.put("preferSwVideo", getPreferSoftwareVideo(context))
        val favArr = JSONArray()
        getFavorites(context).forEach { favArr.put(it) }
        root.put("favorites", favArr)
        root.put("playlists", JSONArray(prefs(context).getString(KEY_PLAYLISTS, "[]") ?: "[]"))
        return root.toString(2)
    }

    fun importBackupJson(context: Context, jsonStr: String) {
        val root = JSONObject(jsonStr)
        val bgName = root.optString("background", VyroBackground.DYNAMIC_MESH.name)
        VyroBackground.entries.firstOrNull { it.name == bgName }?.let { setBackground(context, it) }
        setWidgetStyle(context, VyroWidgetStyle.fromId(root.optInt("widgetStyle", 0)))
        setPreferSoftwareVideo(context, root.optBoolean("preferSwVideo", false))
        val favArr = root.optJSONArray("favorites")
        if (favArr != null) {
            val favs = (0 until favArr.length()).map { favArr.getLong(it) }.toSet()
            saveFavorites(context, favs)
        }
        val plArr = root.optJSONArray("playlists")
        if (plArr != null) {
            prefs(context).edit().putString(KEY_PLAYLISTS, plArr.toString()).apply()
        }
    }
}
