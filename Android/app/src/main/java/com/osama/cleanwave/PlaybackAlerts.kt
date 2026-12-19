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
    const val BUFFER_AT_ALERT = "buffer_at_alert"
    const val REVIEW_CPU_SAVINGS = "review_cpu_savings"

    fun clearAdvice(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(GAPS)
    fun recovered(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(FAILURE)

    fun gaps(context: Context) {
        val buffer = CleanerPrefs.buffering(context)
        val cpuOff = !CleanerPrefs.lowCpuMode(context)
        when {
            CleanerPrefs.smart(context) -> post(context, GAPS, R.string.audio_gaps, R.string.smart_gaps)
            buffer < 3 -> post(context, GAPS, R.string.audio_gaps, R.string.buffer_delay_warning,
                EnginePerformance.bufferAction(buffer), buffer)
            cpuOff -> post(context, GAPS, R.string.audio_gaps, R.string.low_cpu_detail, R.string.use_low_cpu, buffer)
            else -> post(context, GAPS, R.string.audio_gaps, R.string.close_heavy_apps)
        }
    }

    fun failed(context: Context, started: Boolean) {
        post(context, FAILURE, if (started) R.string.filtering_stopped else R.string.filtering_start_failed,
            R.string.retry_sukut)
    }

    private fun post(context: Context, id: Int, title: Int, body: Int, action: Int = 0, buffer: Int = 0) {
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
        if (action != 0) {
            // The last step affects filtering quality and must be confirmed in the foreground.
            val change = if (buffer == 3) {
                PendingIntent.getActivity(context, GAPS + buffer, Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(REVIEW_CPU_SAVINGS, true), PendingIntent.FLAG_IMMUTABLE)
            } else {
                PendingIntent.getBroadcast(context, GAPS + buffer, Intent(context, LowCpuReceiver::class.java)
                    .putExtra(BUFFER_AT_ALERT, buffer), PendingIntent.FLAG_IMMUTABLE)
            }
            alert.addAction(Notification.Action.Builder(null, ui.getString(action), change).build())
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
        if (CleanerPrefs.smart(context) || !CleanerService.isAlive || !CleanerPrefs.isEnabled(context)) return
        val buffer = CleanerPrefs.buffering(context)
        if (intent.getIntExtra(PlaybackAlerts.BUFFER_AT_ALERT, -1) != buffer) return
        if (buffer < 3) EnginePerformance.increaseBuffering(context)
    }
}
