package com.osama.cleanwave

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioModeCycleTest {
    @Test fun cycleIncludesEveryFilterAndSkipsPowerOff() {
        assertEquals(CleanerPrefs.SOURCE_OPTIMIZED, AudioModes.nextFilter(CleanerPrefs.SOURCE_MUSIC_FILTER).id)
        assertEquals(CleanerPrefs.SOURCE_STRICT, AudioModes.nextFilter(CleanerPrefs.SOURCE_OPTIMIZED).id)
        assertEquals(CleanerPrefs.SOURCE_MUSIC_FILTER, AudioModes.nextFilter(CleanerPrefs.SOURCE_STRICT).id)
        assertEquals(CleanerPrefs.SOURCE_MUSIC_FILTER, AudioModes.nextFilter(AudioModes.OFF).id)
    }
}
