package com.osama.cleanwave

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.widget.TextView
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit opt-in only. This starts filtering on a dedicated idle API 30 emulator. */
@RunWith(AndroidJUnit4::class)
class Android11HomeAudioTest {
    private fun hasText(v: View, label: String): Boolean {
        if (!v.isShown) return false
        return (v is TextView && v.text.toString() == label) ||
            (v is ViewGroup && (0 until v.childCount).any { hasText(v.getChildAt(it), label) })
    }

    @Test fun foregroundStartOrCaptureErrorShowsRecovery() {
        assumeTrue(Build.VERSION.SDK_INT == 30 && Build.HARDWARE.startsWith("ranchu") &&
            InstrumentationRegistry.getArguments().getString("sukutAvd") == "true")
        val ins = InstrumentationRegistry.getInstrumentation()
        val context = ins.targetContext
        val prefs = context.getSharedPreferences("cleanwave_ui", 0)
        val key = "sukut_setup_v1"
        val saved = prefs.all[key] as? Boolean
        prefs.edit().putBoolean(key, true).apply()
        var page: MainActivity? = null
        try {
            val home = ins.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            page = home
            val deadline = SystemClock.elapsedRealtime() + 10000
            while ((!WorkerConnection.ready || !home.hasWindowFocus()) && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(100)
            assertTrue(home.hasWindowFocus() && WorkerConnection.ready)
            val root = home.window.decorView
            val power = requireNotNull(root.findViewWithTag<PowerButton>("power_button"))
            ins.runOnMainSync { power.performClick() }
            val timeout = SystemClock.elapsedRealtime() + 20000
            while (SystemClock.elapsedRealtime() < timeout && CleanerPrefs.status(home) !in listOf("Active", "Could not start"))
                SystemClock.sleep(100)
            SystemClock.sleep(1200)
            if (CleanerPrefs.status(home) == "Active") {
                android.util.Log.i("SukutHomeTest", "Home: active")
                return
            }
            assertTrue(CleanerPrefs.status(home), ErrorText.captureBlocked(CleanerPrefs.error(home)))
            ins.runOnMainSync {
                assertEquals(PowerButton.State.ATTENTION, power.state)
                assertTrue(hasText(root, home.getString(R.string.compat_start)))
                assertTrue(hasText(root, home.getString(R.string.error_capture_android11)))
            }
            ins.runOnMainSync { root.findViewWithTag<View>("home_audio_action").performClick() }
            ins.waitForIdleSync()
            val sheet=ins.uiAutomation.rootInActiveWindow
            assertTrue("Missing Android 11 audio explanation",sheet?.findAccessibilityNodeInfosByText(
                home.getString(R.string.compat_title))?.isNotEmpty()==true)
            ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            android.util.Log.i("SukutHomeTest", "Home: capture unavailable, setup opens")

        } finally {
            ins.runOnMainSync {
                PlaybackController.disable(context)
                page?.finish()
                if (saved == null) prefs.edit().remove(key).apply() else prefs.edit().putBoolean(key, saved).apply()
            }
        }
    }
}
