package com.osama.cleanwave

import android.app.Activity
import android.app.Dialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * Hides the notification Sukut shows while it is on.
 *
 * Android requires that notification, and only the user may switch it off, in Android's own
 * settings. Sukut opens that page and shows the state it finds there. The service keeps running and
 * stays listed in Android's active apps. Activation and playback messages use their own channels,
 * so they still appear.
 *
 * Android ignores the switch until the notification has been shown once. Its channel is created at
 * that moment, so before then Sukut remembers the wish and asks after the first start.
 */
internal object SukutNotification {
    private const val WISH = "hide_notification_wish"
    private fun prefs(context: Context) = context.getSharedPreferences("cleanwave_ui", Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun channel(context: Context) = manager(context).getNotificationChannel(CleanerService.CHANNEL_ID)

    fun hidden(context: Context) = channel(context)?.importance == NotificationManager.IMPORTANCE_NONE ||
        !manager(context).areNotificationsEnabled()
    fun shownBefore(context: Context) = channel(context) != null
    fun wished(context: Context) = prefs(context).getBoolean(WISH, false)
    fun wish(context: Context, value: Boolean) { if (wished(context) != value) prefs(context).edit().putBoolean(WISH, value).apply() }

    private fun openSettings(activity: Activity) {
        val page = if (shownBefore(activity) && manager(activity).areNotificationsEnabled())
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, CleanerService.CHANNEL_ID)
        else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        val all = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        for (intent in listOf(page, all)) try {
            activity.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)); return
        } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}
    }

    /** The switch used in Settings and, with [card], in the style of the cards on the last setup page. */
    fun row(activity: Activity, ui: MobileUi, card: Boolean = false): View = object : LinearLayout(activity) {
        private val toggle = SukutSwitch(activity).apply {
            tag = "hide_notification_switch"; contentDescription = activity.getString(R.string.hide_notification)
        }
        private val detail = ui.text("", 14f, color = ui.secondary).apply { setLineSpacing(ui.dp(2).toFloat(), 1f) }
        private var refreshing = false
        init {
            tag = "hide_notification"; gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            if (card) addView(ui.icon(R.drawable.ic_notifications, ui.palette.onAccentContainer, 44).apply {
                val pad = ui.dp(10); setPadding(pad, pad, pad, pad); background = ui.circle(ui.palette.accentContainer)
            }, LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(14) })
            else addView(ui.badge(R.drawable.ic_notifications), LayoutParams(ui.dp(30), ui.dp(30)).apply { marginEnd = ui.dp(14) })
            addView(LinearLayout(activity).apply {
                orientation = VERTICAL
                addView(ui.text(R.string.hide_notification, if (card) 17f else 16f, card))
                addView(detail, LayoutParams(-1, -2).apply { topMargin = ui.dp(2) })
            }, LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(12) })
            addView(toggle, LayoutParams(-2, -2))
            toggle.setOnCheckedChangeListener { _, checked ->
                if (refreshing) return@setOnCheckedChangeListener
                if (shownBefore(activity) || hidden(activity)) openSettings(activity) else wish(activity, checked)
                refresh()
            }
            refresh()
        }
        private fun refresh() {
            refreshing = true
            val hidden = hidden(activity)
            if (hidden) wish(activity, false)
            val waiting = !hidden && !shownBefore(activity) && wished(activity)
            toggle.isChecked = hidden || waiting
            detail.setText(if (waiting) R.string.hide_notification_later else R.string.hide_notification_detail)
            refreshing = false
        }
        // Back from Android's settings page.
        override fun onWindowFocusChanged(focused: Boolean) { super.onWindowFocusChanged(focused); if (focused) refresh() }
    }

    /** True once, after the first start, for someone who asked to hide it during setup. */
    fun shouldAsk(context: Context): Boolean {
        if (!wished(context) || !CleanerService.isAlive || !shownBefore(context)) return false
        if (hidden(context)) { wish(context, false); return false }
        return true
    }

    fun ask(activity: Activity, ui: MobileUi): Dialog {
        wish(activity, false)
        lateinit var dialog: Dialog
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; tag = "hide_notification_sheet"
            setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(8))
            addView(ui.badge(R.drawable.ic_notifications, size = 48).apply {
                imageTintList = android.content.res.ColorStateList.valueOf(ui.palette.onAccentContainer)
                background = ui.rounded(ui.palette.accentContainer, 16)
            })
            addView(ui.text(R.string.hide_notification, 24f, true).apply { isAccessibilityHeading = true },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
            addView(ui.text(R.string.hide_notification_ask, 15f, color = ui.secondary).apply { setLineSpacing(ui.dp(2).toFloat(), 1f) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
        }
        val actions = LinearLayout(activity).apply {
            addView(ui.button(R.string.hide_notification_not_now, 0, MobileUi.Tone.PLAIN) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.actionGapPx })
            addView(ui.button(R.string.hide_notification_open, 0, MobileUi.Tone.FILLED) { dialog.dismiss(); openSettings(activity) }
                .apply { tag = "hide_notification_open" }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        dialog = ui.sheet(content, actions)
        return dialog
    }
}
