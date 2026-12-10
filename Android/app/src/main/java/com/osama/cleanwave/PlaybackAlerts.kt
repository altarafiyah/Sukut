package com.osama.cleanwave

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** A separate channel lets users mute advice without losing the playback controls. */
internal object PlaybackAlerts {
    private const val CHANNEL = "sukut_audio_alerts"
    private const val GAPS = 1080
    private const val FAILURE = 1081

    fun clearAdvice(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(GAPS)
    fun recovered(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(FAILURE)

    fun gaps(context: Context) {
        val low = CleanerPrefs.lowCpuMode(context)
        post(context, GAPS, R.string.audio_gaps,
            if (low) R.string.close_heavy_apps else R.string.try_low_cpu, !low)
    }

    fun failed(context: Context, started: Boolean) {
        post(context, FAILURE, if (started) R.string.filtering_stopped else R.string.filtering_start_failed,
            R.string.retry_sukut, false)
    }

    private fun post(context: Context, id: Int, title: Int, body: Int, offer: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val ui = UiPrefs.wrapLocale(context)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, ui.getString(R.string.audio_alerts),
            NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val alert = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sukut_tile).setContentTitle(ui.getString(title))
            .setContentText(ui.getString(body)).setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
        if (offer) {
            val enable = PendingIntent.getBroadcast(context, GAPS, Intent(context, LowCpuReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE)
            alert.addAction(Notification.Action.Builder(null, ui.getString(R.string.use_low_cpu), enable).build())
        }
        if (id == GAPS) alert.setTimeoutAfter(60_000L)
        try {
            manager.notify(id, alert.build())
        } catch (_: SecurityException) {
            // Notification permission can be revoked between the check and delivery.
        }
    }
}

class LowCpuReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PlaybackAlerts.clearAdvice(context)
        if (CleanerService.isAlive && CleanerPrefs.isEnabled(context)) CleanerPrefs.setLowCpuMode(context, true)
    }
}
