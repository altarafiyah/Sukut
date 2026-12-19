package com.osama.cleanwave

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.TileService

internal object QuickSettingsTiles {
    private fun prefs(context: Context) = context.getSharedPreferences("quick_tiles", Context.MODE_PRIVATE)
    /** A backup restored on a new install must not claim toggles that this panel does not have. */
    private fun install(context: Context) = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrDefault(1L)
    /** Android has no way to ask whether a toggle is in the panel, so remember what it reported. */
    fun added(context: Context, service: Class<out TileService>) =
        prefs(context).getLong("added_${service.simpleName}", 0L).let { it != 0L && it == install(context) }
    fun mark(context: Context, service: Class<out TileService>, added: Boolean) {
        if (service == DeveloperOptionsTileService::class.java && DeveloperOptionsControl.tileAdded(context) != added)
            DeveloperOptionsControl.markTileAdded(context, added)
        if (added(context, service) == added) return
        prefs(context).edit().putLong("added_${service.simpleName}", if (added) install(context) else 0L).apply()
    }

    /** [unavailable] runs when the phone cannot show Android's question, not when the person declines. */
    fun request(activity: Activity, service: Class<out TileService>, label: Int, icon: Int,
                unavailable: () -> Unit = {}, result: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) { unavailable(); result(false); return }
        runCatching {
            activity.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(activity, service), activity.getString(label), Icon.createWithResource(activity, icon),
                activity.mainExecutor
            ) { code ->
                if (code >= StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE) unavailable()
                result(code == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                    code == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
            }
        }.onFailure { unavailable(); result(false) }
    }
}
