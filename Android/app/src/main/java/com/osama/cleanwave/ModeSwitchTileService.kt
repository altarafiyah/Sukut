package com.osama.cleanwave

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Cycles through the same three filtering modes available on Home. */
class ModeSwitchTileService : TileService() {
    override fun onTileAdded() { super.onTileAdded(); QuickSettingsTiles.mark(this, javaClass, true) }
    override fun onTileRemoved() { QuickSettingsTiles.mark(this, javaClass, false); super.onTileRemoved() }
    override fun onStartListening() { super.onStartListening(); QuickSettingsTiles.mark(this, javaClass, true); refresh() }
    override fun onClick() {
        super.onClick()
        CleanerPrefs.setSourcePreset(this, AudioModes.nextFilter(CleanerPrefs.sourcePreset(this)).id)
        if (CleanerService.isAlive && CleanerPrefs.isEnabled(this))
            runCatching { startService(Intent(this, CleanerService::class.java).setAction(CleanerService.ACTION_CONFIGURE)) }
        refresh()
        requestListeningState(this, ComponentName(this, CleanerTileService::class.java))
    }
    private fun refresh() {
        val mode = AudioModes.mode(CleanerPrefs.sourcePreset(this))
        val text = UiPrefs.wrapLocale(this)
        qsTile?.apply {
            label = text.getString(mode.label)
            subtitle = text.getString(R.string.app_name)
            icon = Icon.createWithResource(this@ModeSwitchTileService, mode.icon)
            state = if (CleanerPrefs.isEnabled(this@ModeSwitchTileService)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            contentDescription = "$label, $subtitle"
            updateTile()
        }
    }
    companion object {
        fun requestRefresh(context: Context) = runCatching { requestListeningState(context, ComponentName(context, ModeSwitchTileService::class.java)) }
    }
}
