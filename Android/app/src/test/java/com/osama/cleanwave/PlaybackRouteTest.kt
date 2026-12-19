package com.osama.cleanwave

import android.media.AudioDeviceInfo as Device
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRouteTest {
    private val speaker = Device.TYPE_BUILTIN_SPEAKER
    private val bt = Device.TYPE_BLUETOOTH_A2DP
    @Test fun android11Only() {
        for (api in listOf(29,31,32,33,34,35,36,37)) assertEquals(-1, PlaybackRoute.choose(api, listOf(speaker, bt)))
        assertEquals(0, PlaybackRoute.choose(30, listOf(speaker)))
    }
    @Test fun physicalCableThenStereoBluetoothThenSpeaker() {
        for (d in listOf(Device.TYPE_WIRED_HEADSET,Device.TYPE_WIRED_HEADPHONES,Device.TYPE_USB_DEVICE,Device.TYPE_USB_HEADSET)) {
            assertEquals(2,PlaybackRoute.choose(30,listOf(speaker,bt,d)))
        }
        assertEquals(1,PlaybackRoute.choose(30,listOf(speaker,bt,Device.TYPE_BLUETOOTH_SCO)))
    }
    @Test fun noUnintendedSpeakerFallback() {
        for (d in listOf(Device.TYPE_BLUETOOTH_SCO,Device.TYPE_HEARING_AID,Device.TYPE_HDMI))
            assertEquals(-1, PlaybackRoute.choose(30,listOf(speaker,d)))
        assertEquals(-1, PlaybackRoute.choose(30,listOf(speaker,bt,bt)))
        assertEquals(-1, PlaybackRoute.choose(30,emptyList()))
    }
}
