package com.example.ticketwatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper

object Notifier {
    const val CH_ALERT = "alerts_v1"
    const val CH_WATCH = "watch_v1"

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val a = NotificationChannel(CH_ALERT, "Ticket alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(alarm, attrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 300, 500, 300, 500)
        }
        val w = NotificationChannel(CH_WATCH, "Watching status", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(a)
        nm.createNotificationChannel(w)
    }

    fun alert(ctx: Context, title: String, text: String, url: String?) {
        ensureChannels(ctx)
        val b = Notification.Builder(ctx, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
        if (!url.isNullOrBlank()) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            b.setContentIntent(
                PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.notify(System.currentTimeMillis().toInt(), b.build())

        // Also ring loudly for ~20 seconds (alarm volume)
        try {
            val r = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
            r.play()
            Handler(Looper.getMainLooper()).postDelayed({ try { r.stop() } catch (_: Exception) {} }, 20000)
        } catch (_: Exception) {}
    }
}
