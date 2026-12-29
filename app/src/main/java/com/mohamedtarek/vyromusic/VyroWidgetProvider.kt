package com.mohamedtarek.vyromusic

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import kotlin.math.abs

fun pinVyroWidget(context: Context, isAr: Boolean) {
    val mgr = AppWidgetManager.getInstance(context)
    val provider = ComponentName(context, VyroWidgetProvider::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.isRequestPinAppWidgetSupported) {
        mgr.requestPinAppWidget(provider, null, null)
        Toast.makeText(context, if (isAr) "وافق على إضافة ويدجت VYRO للشاشة الرئيسية" else "Confirm adding VYRO widget to Home Screen", Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(context, if (isAr) "اضغط مطولاً على الشاشة الرئيسية ← الأدوات المصغرة ← VYRO Music" else "Long-press Home Screen -> Widgets -> VYRO Music", Toast.LENGTH_LONG).show()
    }
}

class VyroWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> updateSingleWidget(context, appWidgetManager, id) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateSingleWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_PLAY_PAUSE -> VyroPlayerHost.smartTogglePlay(context)
            ACTION_NEXT -> VyroPlayerHost.smartNext(context)
            ACTION_PREV -> VyroPlayerHost.smartPrev(context)
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.mohamedtarek.vyromusic.WIDGET_PLAY_PAUSE"
        const val ACTION_NEXT = "com.mohamedtarek.vyromusic.WIDGET_NEXT"
        const val ACTION_PREV = "com.mohamedtarek.vyromusic.WIDGET_PREV"

        fun updateAllWidgets(context: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context)
                mgr.getAppWidgetIds(ComponentName(context, VyroWidgetProvider::class.java)).forEach { updateSingleWidget(context, mgr, it) }
            }
        }

        private fun updateSingleWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            runCatching {
                val views = RemoteViews(context.packageName, R.layout.vyro_widget)
                val style = VyroPrefs.getWidgetStyle(context)
                val track = VyroPlayerHost.currentTrack.value
                val isPlaying = VyroPlayerHost.isPlaying.value

                val title = track?.title ?: VyroPrefs.getLastTitle(context)
                val artist = track?.artist ?: VyroPrefs.getLastArtist(context)
                val playIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play

                // Load real track cover even if cache was cleared after reboot!
                val rawArt: Bitmap? = if (track != null) {
                    VyroArtworkCache.getCached(track.id) ?: VyroArtworkCache.loadTrackBitmapSync(context, track.id, track.uriString, track.filePath, 420)
                } else {
                    val lastUri = VyroPrefs.getLastUri(context)
                    val lastPath = VyroPrefs.getLastFilePath(context)
                    val lastId = VyroPrefs.getLastTrackId(context)
                    if (lastUri.isNotBlank()) VyroArtworkCache.loadTrackBitmapSync(context, lastId, lastUri, lastPath, 420) else null
                }

                // Auto-detect square vs wide based on both widget style & launcher cell size
                val opts = mgr.getAppWidgetOptions(widgetId)
                val minW = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180)
                val minH = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120)
                val useSquare = if (minH >= 130 && minW <= 250) true else if (minW >= 260 && minH < 120) false else style.isSquare
                val fullBleedCover = useSquare && (style.isFullBleed || !style.isCircleCover)

                views.setImageViewBitmap(R.id.widget_bg, createStyleBackgroundBitmap(style, rawArt, useSquare, fullBleedCover))

                if (useSquare) {
                    views.setViewVisibility(R.id.widget_wide_box, View.GONE)
                    views.setViewVisibility(R.id.widget_square_box, View.VISIBLE)
                    views.setTextViewText(R.id.widget_title_square, title)
                    views.setTextViewText(R.id.widget_artist_square, artist)
                    views.setImageViewResource(R.id.widget_play_square, playIcon)

                    if (fullBleedCover && rawArt != null) {
                        // Full-bleed cover fills the ENTIRE square card -> hide tiny inner circle!
                        views.setViewVisibility(R.id.widget_art_square, View.GONE)
                    } else {
                        views.setViewVisibility(R.id.widget_art_square, View.VISIBLE)
                        if (rawArt != null) views.setImageViewBitmap(R.id.widget_art_square, shapeBitmap(rawArt, style.isCircleCover))
                        else views.setImageViewResource(R.id.widget_art_square, R.drawable.ic_vyro_fg)
                    }
                } else {
                    views.setViewVisibility(R.id.widget_wide_box, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_square_box, View.GONE)
                    views.setTextViewText(R.id.widget_title_wide, title)
                    views.setTextViewText(R.id.widget_artist_wide, artist)
                    views.setImageViewResource(R.id.widget_play_wide, playIcon)
                    if (rawArt != null) views.setImageViewBitmap(R.id.widget_art_wide, shapeBitmap(rawArt, style.isCircleCover))
                    else views.setImageViewResource(R.id.widget_art_wide, R.drawable.ic_vyro_fg)
                }

                val openIntent = PendingIntent.getActivity(context, 100, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root, openIntent)
                val playPi = actionPendingIntent(context, ACTION_PLAY_PAUSE, 101)
                val nextPi = actionPendingIntent(context, ACTION_NEXT, 102)
                val prevPi = actionPendingIntent(context, ACTION_PREV, 103)
                views.setOnClickPendingIntent(R.id.widget_play_wide, playPi)
                views.setOnClickPendingIntent(R.id.widget_next_wide, nextPi)
                views.setOnClickPendingIntent(R.id.widget_prev_wide, prevPi)
                views.setOnClickPendingIntent(R.id.widget_play_square, playPi)
                views.setOnClickPendingIntent(R.id.widget_next_square, nextPi)
                views.setOnClickPendingIntent(R.id.widget_prev_square, prevPi)
                mgr.updateAppWidget(widgetId, views)
            }
        }

        private fun actionPendingIntent(context: Context, action: String, reqCode: Int): PendingIntent =
            PendingIntent.getBroadcast(context, reqCode, Intent(context, VyroWidgetProvider::class.java).apply { this.action = action }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        private fun centerCropBitmap(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
            val scale = maxOf(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
            val sw = (src.width * scale).toInt().coerceAtLeast(targetW)
            val sh = (src.height * scale).toInt().coerceAtLeast(targetH)
            val scaled = Bitmap.createScaledBitmap(src, sw, sh, true)
            val x = ((sw - targetW) / 2).coerceAtLeast(0)
            val y = ((sh - targetH) / 2).coerceAtLeast(0)
            return Bitmap.createBitmap(scaled, x, y, targetW, targetH)
        }

        private fun shapeBitmap(src: Bitmap, circle: Boolean): Bitmap {
            val size = 200
            val cropped = centerCropBitmap(src, size, size)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            if (circle) c.drawCircle(size * 0.5f, size * 0.5f, size * 0.5f, paint)
            else c.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 32f, 32f, paint)
            return out
        }

        private fun createStyleBackgroundBitmap(style: VyroWidgetStyle, rawArt: Bitmap?, isSquare: Boolean, fullBleedCover: Boolean): Bitmap {
            val w = if (isSquare) 440 else 620
            val h = if (isSquare) 440 else 210
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val corner = 52f

            if (fullBleedCover && rawArt != null) {
                // Full-bleed edge-to-edge album artwork filling the entire square card!
                val cropped = centerCropBitmap(rawArt, w, h)
                val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                }
                canvas.drawRoundRect(rect, corner, corner, coverPaint)

                // Smooth bottom readability scrim so title, artist & controls pop crisply
                val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, h * 0.28f, 0f, h.toFloat(),
                        intArrayOf(0x0A000000, 0xA8090A0F.toInt(), 0xEC090A0F.toInt()),
                        floatArrayOf(0f, 0.58f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, corner, corner, scrimPaint)
            } else {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), style.startColor, style.endColor, Shader.TileMode.CLAMP)
                }
                canvas.drawRoundRect(rect, corner, corner, bgPaint)
            }

            // Ultra-subtle hairline glass rim
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = 0x28FFFFFF
            }
            canvas.drawRoundRect(RectF(1.5f, 1.5f, w - 1.5f, h - 1.5f), corner, corner, rim)
            return bmp
        }
    }
}
