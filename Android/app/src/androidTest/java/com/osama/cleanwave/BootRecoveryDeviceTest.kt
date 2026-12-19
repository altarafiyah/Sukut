package com.osama.cleanwave

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The two halves of a real reboot on a dedicated emulator. The host runs "prepare",
 * reboots, then runs "verify". A simulated broadcast would not carry Android's
 * boot attribution, so it cannot stand in for this. No pairing codes are used.
 */
class BootRecoveryDeviceTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private val marker get() = context.getSharedPreferences("qa_boot", 0)
    private fun phase(name: String) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("sukutAvd") == "true" && args.getString("phase") == name)
        assumeTrue(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
    }

    /** A configured phone with a saved identity, as after a successful first pairing. */
    @Test fun prepareConfiguredPhone() {
        phase("prepare")
        UiPrefs.finishSetup(context)
        UiPrefs.dismissWelcome(context)
        UiPrefs.setActivationMethod(context, WorkerGuide.PHONE)
        LocalAdbIdentity()
        assertTrue(LocalAdbIdentity.exists())
        assertTrue(DeveloperOptionsControl.developerEnabled(context))
        assertTrue(DeveloperOptionsControl.wifiConnected(context))
        // Waits for the asynchronous preference writes above.
        assertTrue(marker.edit().putLong("prepared", System.currentTimeMillis()).commit())
        assertTrue(context.getSharedPreferences("cleanwave_ui", 0).edit().putBoolean("qa_flush", true).commit())
        SystemClock.sleep(500)
    }

    @Test fun noCrashAndNothingStuckSincePrepared() {
        phase("verify")
        val since = marker.getLong("prepared", 0)
        assertTrue("Run the prepare phase first", since > 0)
        if (Build.VERSION.SDK_INT >= 30) {
            val exits = context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, 0, 0).filter { it.timestamp > since }
            exits.forEach { Log.i("SukutBootQa", "exit reason=${it.reason} ${it.description}") }
            assertFalse("Sukut crashed", exits.any { it.reason == ApplicationExitInfo.REASON_CRASH })
        }
        assertTrue("The saved pairing identity was lost", LocalAdbIdentity.exists())
        assertFalse("Audio was enabled by a reboot", CleanerPrefs.isEnabled(context))
        assertFalse(LocalActivationState.busy)
        val notes = context.getSystemService(NotificationManager::class.java).activeNotifications
        assertTrue("Activation notice left behind: ${notes.map { it.id }}", notes.none { it.isOngoing })
    }
}
