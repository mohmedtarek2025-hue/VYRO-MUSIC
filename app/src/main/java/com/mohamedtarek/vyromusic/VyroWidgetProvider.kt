package com.mohamedtarek.vyromusic

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast

fun pinVyroWidget(context: Context) {
    val mgr = AppWidgetManager.getInstance(context)
    val provider = ComponentName(context, VyroWidgetProvider::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.isRequestPinAppWidgetSupported) {
        mgr.requestPinAppWidget(provider, null, null)
        Toast.makeText(context, "وافق على إضافة ويدجت VYRO للشاشة الرئيسية", Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(context, "اضغط مطولاً على الشاشة الرئيسية ← الأدوات المصغرة ← VYRO Music 6.0", Toast.LENGTH_LONG).show()
    }
}

class VyroWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> updateSingleWidget(context, appWidgetManager, id) }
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
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, VyroWidgetProvider::class.java))
            ids.forEach { updateSingleWidget(context, mgr, it) }
        }

        private fun updateSingleWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.vyro_widget)
            val style = VyroPrefs.getWidgetStyle(context)
            val track = VyroPlayerHost.currentTrack.value
            val isPlaying = VyroPlayerHost.isPlaying.value

            val title = track?.title ?: "VYRO Music 6.0"
            val artist = track?.artist ?: "اضغط للتشغيل"
            val playIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play

            views.setImageViewBitmap(R.id.widget_bg, createStyleBackgroundBitmap(style))
            val cachedArt = track?.let { VyroArtworkCache.getCached(it.id) }

            if (style.isSquare) {
                views.setViewVisibility(R.id.widget_wide_box, View.GONE)
                views.setViewVisibility(R.id.widget_square_box, View.VISIBLE)
                views.setTextViewText(R.id.widget_title_square, title)
                views.setTextViewText(R.id.widget_artist_square, artist)
                views.setImageViewResource(R.id.widget_play_square, playIcon)
                if (cachedArt != null) views.setImageViewBitmap(R.id.widget_art_square, shapeBitmap(cachedArt, style.isCircleCover))
                else views.setImageViewResource(R.id.widget_art_square, R.drawable.ic_vyro_fg)
            } else {
                views.setViewVisibility(R.id.widget_wide_box, View.VISIBLE)
                views.setViewVisibility(R.id.widget_square_box, View.GONE)
                views.setTextViewText(R.id.widget_title_wide, title)
                views.setTextViewText(R.id.widget_artist_wide, artist)
                views.setImageViewResource(R.id.widget_play_wide, playIcon)
                if (cachedArt != null) views.setImageViewBitmap(R.id.widget_art_wide, shapeBitmap(cachedArt, style.isCircleCover))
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

        private fun actionPendingIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, VyroWidgetProvider::class.java).apply { this.action = action }
            return PendingIntent.getBroadcast(context, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun shapeBitmap(src: Bitmap, circle: Boolean): Bitmap {
            val size = 180
            val scaled = Bitmap.createScaledBitmap(src, size, size, true)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            if (circle) c.drawCircle(size * 0.5f, size * 0.5f, size * 0.5f, paint)
            else c.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 28f, 28f, paint)
            return out
        }

        private fun createStyleBackgroundBitmap(style: VyroWidgetStyle): Bitmap {
            val w = 480
            val h = if (style.isSquare) 480 else 200
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val rect = RectF(2f, 2f, w - 2f, h - 2f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), style.startColor, style.endColor, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(rect, 44f, 44f, paint)
            return bmp
        }
    }
}
