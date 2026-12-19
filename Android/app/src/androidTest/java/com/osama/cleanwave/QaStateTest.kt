package com.osama.cleanwave

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Prepares a test device. It runs only when asked for by name. */
@RunWith(AndroidJUnit4::class)
class QaStateTest {
    /** The ARM translator in the Android 11 emulator cannot run Smart Mode's measurement. */
    @Test fun turnSmartModeOffWhenRequested() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("smart") == "off")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        CleanerPrefs.setSmart(context, false)
        context.getSharedPreferences("cleanwave_state", 0).edit().commit()
        assertFalse(CleanerPrefs.smart(context))
    }
}
