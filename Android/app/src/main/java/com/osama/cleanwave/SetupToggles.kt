package com.osama.cleanwave

import android.app.Activity
import android.os.Build
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Last setup page, also opened from Settings: what each Quick Settings toggle does, with a button to add it. Setup also offers to hide Sukut's notification. */
internal object SetupToggles {
    /** [icon] is the one the toggle shows in the panel, so it is easy to recognise there. */
    class Toggle(val service: Class<out TileService>, val name: Int, val detail: Int, val icon: Int)
    private val toggles = listOf(
        Toggle(CleanerTileService::class.java, R.string.app_name, R.string.setup_toggle_power,
            R.drawable.ic_sukut_tile),
        Toggle(ModeSwitchTileService::class.java, R.string.mode_tile_label, R.string.setup_toggle_mode,
            R.drawable.ic_sliders),
        Toggle(DeveloperOptionsTileService::class.java, R.string.dev_tile_label, R.string.setup_toggle_developer,
            R.drawable.ic_developer_tile),
    )

    /** Which toggles are in the panel, as far as Android reported. */
    fun added(activity: Activity) = toggles.map { QuickSettingsTiles.added(activity, it.service) }

    /** Before Android 13 an app cannot offer its own toggles, so the page explains how to add them. */
    fun page(activity: Activity, ui: MobileUi, canAsk: Boolean = Build.VERSION.SDK_INT >= 33,
             notification: Boolean = true) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; tag = "setup_toggles"
        addView(BackgroundPicture.toggles(activity, ui, toggles).apply { tag = "setup_toggles_picture" },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
        val manual = ui.notice(ui.palette.accentContainer).apply {
            tag = "setup_toggles_manual"
            addView(ui.text(R.string.setup_toggles_manual, 15f, color = ui.palette.onAccentContainer).apply {
                setLineSpacing(ui.dp(2).toFloat(), 1f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
            visibility = if (canAsk) View.GONE else View.VISIBLE
        }
        addView(manual, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
        for (toggle in toggles) addView(card(activity, ui, toggle, canAsk) { manual.visibility = View.VISIBLE },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
        if (notification) addView(ui.group().apply { addView(SukutNotification.row(activity, ui, card = true)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
    }

    private fun card(activity: Activity, ui: MobileUi, toggle: Toggle, canAsk: Boolean, explain: () -> Unit) = ui.card(16).apply {
        tag = "setup_toggle_${toggle.service.simpleName}"
        addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.icon(toggle.icon, ui.palette.onAccentContainer, 44).apply {
                val pad = ui.dp(10); setPadding(pad, pad, pad, pad); background = ui.circle(ui.palette.accentContainer)
            })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.text(toggle.name, 17f, true))
                addView(ui.text(toggle.detail, 14f, color = ui.secondary).apply {
                    setPadding(0, ui.dp(3), 0, 0); setLineSpacing(ui.dp(2).toFloat(), 1f)
                })
                // Coming back takes one tap after phone activation, and the computer after computer activation.
                if (toggle.service == DeveloperOptionsTileService::class.java) addView(ui.text(
                    if (DeveloperOptionsControl.usesWireless(activity)) R.string.setup_toggle_developer_phone else R.string.setup_toggle_developer_computer,
                    14f, true, ui.warning).apply {
                    tag = "setup_toggle_warning"; setPadding(0, ui.dp(8), 0, 0); setLineSpacing(ui.dp(2).toFloat(), 1f)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(14) })
        })
        if (!canAsk) return@apply
        lateinit var add: TextView
        fun show(added: Boolean) {
            add.setText(if (added) R.string.setup_toggle_added else R.string.setup_toggle_add)
            add.contentDescription = if (added) null else activity.getString(R.string.setup_toggle_add_named, activity.getString(toggle.name))
            add.isEnabled = !added; add.alpha = if (added) .7f else 1f
        }
        add = ui.button(R.string.setup_toggle_add, 0, MobileUi.Tone.TONAL) {
            QuickSettingsTiles.request(activity, toggle.service, toggle.name, toggle.icon, unavailable = explain) { added ->
                if (added) { QuickSettingsTiles.mark(activity, toggle.service, true); show(true) }
            }
        }.apply { tag = "setup_toggle_add" }
        show(QuickSettingsTiles.added(activity, toggle.service))
        addView(add, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
    }
}
