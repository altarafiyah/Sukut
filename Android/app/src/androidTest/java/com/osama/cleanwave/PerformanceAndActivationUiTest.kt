package com.osama.cleanwave

import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the UI on an idle emulator without starting a worker or changing debugging. */
@RunWith(AndroidJUnit4::class)
class PerformanceAndActivationUiTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private val ui = context.getSharedPreferences("cleanwave_ui", 0)

    private fun withAppearance(block: () -> Unit) {
        val keys = listOf("language", "theme", "activation_method", "surface_tinted", "surface_tinted_light")
        val saved = ui.all
        val audio = context.getSharedPreferences("cleanwave_state", 0)
        val savedSmart = audio.all[CleanerPrefs.SMART] as? Boolean
        audio.edit().putBoolean(CleanerPrefs.SMART,false).apply()
        val savedCpu = audio.all[CleanerPrefs.LOW_CPU_MODE] as? Boolean
        try {
            ui.edit().remove("surface_tinted").remove("surface_tinted_light").apply()
            block()
        } finally {
            if (savedSmart == null) audio.edit().remove(CleanerPrefs.SMART).apply() else CleanerPrefs.setSmart(context,savedSmart)
            if (savedCpu == null) audio.edit().remove(CleanerPrefs.LOW_CPU_MODE).apply()
            else audio.edit().putBoolean(CleanerPrefs.LOW_CPU_MODE, savedCpu).apply()
            val edit = ui.edit()
            for (key in keys) when (val value = saved[key]) {
                is Boolean -> edit.putBoolean(key, value)
                is String -> edit.putString(key, value)
                is Int -> edit.putInt(key, value)
                else -> edit.remove(key)
            }
            edit.apply()
        }
    }

    private fun capture(name: String) {
        ins.waitForIdleSync()
        SystemClock.sleep(450)
        if (InstrumentationRegistry.getArguments().getString("captureReview") != "true") return
        val image = requireNotNull(ins.uiAutomation.takeScreenshot())
        File(context.getExternalFilesDir("ui-review"), "$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    @Test fun eachThemeHasItsOwnDefaultAndOverride() = withAppearance {
        UiPrefs.setTheme(context, UiPrefs.THEME_SYSTEM)
        fun night(mode: Int) = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
        })
        val dark = night(Configuration.UI_MODE_NIGHT_YES)
        val light = night(Configuration.UI_MODE_NIGHT_NO)
        assertFalse(UiPrefs.tinted(dark))
        UiPrefs.setTinted(dark, true)
        assertTrue(UiPrefs.tinted(dark))
        assertFalse(UiPrefs.tinted(light))
        UiPrefs.setTinted(dark, false)
        UiPrefs.setTinted(light, true)
        assertFalse(UiPrefs.tinted(dark))
        assertTrue(UiPrefs.tinted(light))
        UiPrefs.setTheme(context, UiPrefs.THEME_DARK)
        assertFalse(UiPrefs.tinted(context))
        UiPrefs.setTheme(context, UiPrefs.THEME_LIGHT)
        assertTrue(UiPrefs.tinted(context))
    }

    @Test fun bothGapShortcutsAskBeforeChangingFiltering() {
        assumeTrue(!CleanerService.isAlive && !CleanerPrefs.isEnabled(context))
        val setup = ui.all["sukut_setup_v1"] as? Boolean
        val prefs = context.getSharedPreferences("cleanwave_state", 0)
        val before = prefs.all
        prefs.edit().putBoolean(CleanerPrefs.SMART,false).apply()
        // Simulate only the service status seen by Home. Never start audio or accept a live change.
        val live = CleanerService::class.java.getDeclaredField("isAlive").apply { isAccessible = true }
        UiPrefs.finishSetup(context)
        val page = ins.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            ins.runOnMainSync {
                live.setBoolean(null, true)
                prefs.edit().putInt("buffering", 3).putBoolean("enabled", true)
                    .putBoolean(CleanerPrefs.LOW_CPU_MODE, false).putBoolean("overload_tip", true).apply()
            }
            ins.waitForIdleSync()
            fun expectPrompt() {
                val title = page.getString(R.string.cpu_confirm_title)
                assertTrue((1..60).any {
                    SystemClock.sleep(50)
                    ins.sukutWindowWith(title) != null
                })
                assertFalse(CleanerPrefs.lowCpuMode(context))
                ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                ins.waitForIdleSync()
                SystemClock.sleep(350)
                assertFalse(CleanerPrefs.lowCpuMode(context))
            }
            ins.runOnMainSync {
                val button = page.window.decorView.findViewWithTag<View>("increase_buffering")
                assertTrue(button.isShown)
                button.performClick()
            }
            expectPrompt()
            context.startActivity(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(PlaybackAlerts.REVIEW_CPU_SAVINGS, true))
            expectPrompt()
        } finally {
            ins.runOnMainSync {
                live.setBoolean(null, false)
                page.finish()
                if (setup == null) ui.edit().remove("sukut_setup_v1").apply()
                else ui.edit().putBoolean("sukut_setup_v1", setup).apply()
                val edit = prefs.edit()
                for (key in listOf(CleanerPrefs.SMART,"buffering", "enabled", CleanerPrefs.LOW_CPU_MODE, "overload_tip")) {
                    when (val value = before[key]) {
                        is Boolean -> edit.putBoolean(key, value)
                        is Int -> edit.putInt(key, value)
                        else -> edit.remove(key)
                    }
                }
                edit.apply()
            }
            ins.waitForIdleSync()
        }
    }

    @Test fun recoveryOnlyShowsTheWorkerStatusOnce() = withAppearance {
        assumeTrue(!WorkerConnection.ready && !LocalActivationState.busy)
        assumeTrue(DeveloperOptionsControl.developerEnabled(context) && DeveloperOptionsControl.usbEnabled(context))
        UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
        UiPrefs.setTheme(context, UiPrefs.THEME_DARK)
        for (locale in listOf("ar", "en")) {
            UiPrefs.setLanguage(context, locale)
            val page = ins.startActivitySync(Intent(context, ReactivationActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try {
                capture("$locale-recovery")
                ins.runOnMainSync {
                    val root = page.window.decorView.findViewWithTag<ViewGroup>("recovery_activate")
                    assertNotNull(root)
                    val card = root.findViewWithTag<ViewGroup>("activation_status_pills")
                    assertEquals(1, (card.getChildAt(0) as ViewGroup).childCount)
                    assertEquals(page.getString(R.string.status_activation_needed),
                        card.findViewWithTag<TextView>("activation_status_2").text.toString())
                    assertNull(root.findViewWithTag<View>("reactivation_message"))
                    assertTrue(root.findViewWithTag<View>("recovery_guide").isShown)
                    assertEquals(3, root.childCount)
                }
            } finally {
                ins.runOnMainSync { page.finish() }
                ins.waitForIdleSync()
            }
        }
    }

    @Test fun cpuWarningAndDistinctCardsInBothThemes() = withAppearance {
        assumeTrue(!CleanerService.isAlive)
        context.getSharedPreferences("cleanwave_state", 0).edit().putBoolean(CleanerPrefs.LOW_CPU_MODE, false).apply()
        val effects = CleanerPrefs.effectsCompatibility(context)
        val buffer = CleanerPrefs.buffering(context)
        for (locale in listOf("ar", "en")) for (theme in listOf(UiPrefs.THEME_DARK, UiPrefs.THEME_LIGHT)) {
            UiPrefs.setLanguage(context, locale)
            UiPrefs.setTheme(context, theme)
            val name = if (theme == UiPrefs.THEME_DARK) "dark" else "light"
            val page = ins.startActivitySync(Intent(context, SetupActivity::class.java)
                .putExtra("page", 2).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            var sheet: Dialog? = null
            try {
                capture("$locale-$name-setup")
                ins.runOnMainSync { sheet = EnginePerformance.show(page) }
                capture("$locale-$name-performance")
                val root = sheet!!.window!!.decorView
                val levels = root.findViewWithTag<SegmentedChoice>("low_cpu_levels")
                ins.runOnMainSync {
                    val palette = UiPalette(page)
                    for (tag in listOf("buffering_card", "cpu_card", "effects_card")) {
                        val card = root.findViewWithTag<View>(tag)
                        assertTrue(card.isShown)
                        val fill = (card.background as GradientDrawable).color!!.defaultColor
                        assertEquals(palette.card, fill)
                        var parent = card.parent as View
                        while (parent.background !is GradientDrawable) parent = parent.parent as View
                        val panel = (parent.background as GradientDrawable).color!!.defaultColor
                        assertNotEquals(panel, fill)
                    }
                    assertTrue(levels.getChildAt(3).performClick())
                    assertEquals(0, levels.selected)
                }
                capture("$locale-$name-cpu")
                val popup = requireNotNull((1..60).firstNotNullOfOrNull {
                    SystemClock.sleep(50)
                    ins.sukutWindowWith(page.getString(R.string.cpu_confirm_title))
                }) { "The confirmation never opened" }
                for (id in listOf(R.string.cpu_confirm_title, R.string.cpu_confirm_advice,
                        R.string.cpu_confirm_warning, R.string.cpu_keep_off)) {
                    assertTrue("Missing $id in $locale", popup.findAccessibilityNodeInfosByText(page.getString(id)).isNotEmpty())
                }
                assertTrue(popup.findAccessibilityNodeInfosByText(page.getString(R.string.cpu_use_level,
                    page.getString(R.string.cpu_maximum))).isNotEmpty())
                ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                ins.waitForIdleSync()
                assertFalse(CleanerPrefs.lowCpuMode(context))
                assertEquals(effects, CleanerPrefs.effectsCompatibility(context))
                assertEquals(buffer, CleanerPrefs.buffering(context))
                assertEquals(0, levels.selected)
            } finally {
                ins.runOnMainSync { sheet?.dismiss(); page.finish() }
                ins.waitForIdleSync()
            }
        }
    }
}
