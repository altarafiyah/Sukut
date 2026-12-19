package com.osama.cleanwave

import android.media.AudioDeviceInfo as Device

internal object PlaybackRoute {
    // Prefer an attached cable. Never infer an active Bluetooth endpoint from SCO alone.
    private val priority = listOf(Device.TYPE_WIRED_HEADSET, Device.TYPE_WIRED_HEADPHONES,
        Device.TYPE_USB_HEADSET, Device.TYPE_USB_DEVICE, Device.TYPE_BLUETOOTH_A2DP)
    private val blocked = setOf(Device.TYPE_BLUETOOTH_SCO, Device.TYPE_HEARING_AID,
        Device.TYPE_HDMI, Device.TYPE_LINE_ANALOG, Device.TYPE_HDMI_ARC, Device.TYPE_LINE_DIGITAL)

    fun choose(api: Int, types: List<Int>): Int {
        if (api != 30) return -1
        for (type in priority) {
            val index = types.indexOf(type)
            if (index >= 0) return if (index == types.lastIndexOf(type)) index else -1
        }
        return if (types.any { it in blocked }) -1 else types.indexOf(Device.TYPE_BUILTIN_SPEAKER)
    }
}
