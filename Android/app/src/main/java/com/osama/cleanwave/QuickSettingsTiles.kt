package com.osama.cleanwave

import android.app.Activity
import android.app.Dialog
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.LinearLayout
import android.widget.Toast

internal object QuickSettingsTiles {
    fun request(activity: Activity, service: Class<out TileService>, label: Int, icon: Int, result: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) { result(false); return }
        runCatching {
            activity.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(activity, service), activity.getString(label), Icon.createWithResource(activity, icon),
                activity.mainExecutor
            ) { code ->
                result(code == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                    code == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
            }
        }.onFailure { result(false) }
    }

    fun show(activity: Activity) {
        val ui = MobileUi(activity)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(12))
            addView(ui.text(R.string.quick_toggles, 24f, true).apply { isAccessibilityHeading = true })
            addView(ui.space(8))
            addView(ui.text(if (Build.VERSION.SDK_INT >= 33) R.string.quick_toggles_choose else
                R.string.quick_toggles_edit, 15f, color = ui.secondary))
            addView(ui.space(16))
        }
        fun add(service: Class<out TileService>, label: Int, button: Int, icon: Int) {
            body.addView(ui.button(button, icon) {
                request(activity, service, label, icon) { added ->
                    if (added && service == DeveloperOptionsTileService::class.java) DeveloperOptionsControl.markTileAdded(activity, true)
                    val message = if (added) R.string.quick_toggle_added else R.string.quick_toggles_edit
                    Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
                }
            })
            body.addView(ui.space(8))
        }
        add(CleanerTileService::class.java, R.string.app_name, R.string.quick_toggle_power, R.drawable.ic_power)
        add(ModeSwitchTileService::class.java, R.string.mode_tile_label, R.string.quick_toggle_mode, R.drawable.ic_sliders)
        add(DeveloperOptionsTileService::class.java, R.string.dev_tile_label, R.string.quick_toggle_developer, R.drawable.ic_developer_tile)
        var sheet: Dialog? = null
        sheet = ui.sheet(body, ui.button(R.string.performance_done) { sheet?.dismiss() })
    }
}
