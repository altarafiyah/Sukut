package com.osama.cleanwave

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The optional battery page. Opens no system setting and changes none. */
@RunWith(AndroidJUnit4::class)
class BackgroundAccessDeviceTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private fun all(view: View): List<View> = buildList {
        add(view); if (view is ViewGroup) for (i in 0 until view.childCount) addAll(all(view.getChildAt(i)))
    }
    private fun labels(page: Activity) = all(page.window.decorView).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
    private fun assertNothingCut(page: Activity) = all(page.window.decorView).filterIsInstance<TextView>().filter { it.isShown }.forEach {
        val layout = it.layout ?: return@forEach
        assertTrue("Cut text: ${it.text}", layout.height <= it.height - it.compoundPaddingTop - it.compoundPaddingBottom + 1)
    }
    private fun shoot(name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("shots") ?: return
        ins.waitForIdleSync(); SystemClock.sleep(400)
        val dir = File(context.getExternalFilesDir(null), "edge-$folder").apply { mkdirs() }
        ins.uiAutomation.takeScreenshot()?.let { b -> File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; b.recycle() }
    }
    private fun open(page: Int) = ins.startActivitySync(Intent(context, SetupActivity::class.java).putExtra("page", page)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)).also { ins.waitForIdleSync(); SystemClock.sleep(400) }

    @Test fun optionalPageSitsFourthAndNeverBlocksSetup() {
        assumeTrue(BackgroundAccess.needed(BackgroundAccess.family(), BackgroundAccess.unrestricted(context)))
        val before = UiPrefs.language(context)
        try {
            for (language in listOf("en", "ar")) {
                UiPrefs.setLanguage(context, language)
                val page = open(3)
                try {
                    shoot("$language-battery-page")
                    ins.runOnMainSync {
                        assertTrue(labels(page).contains(page.getString(R.string.background_title)))
                        assertEquals(page.getString(R.string.setup_step, 4, 6), (all(page.window.decorView).first { it.tag == "setup_step_counter" } as TextView).text)
                        assertTrue(all(page.window.decorView).first { it.tag == "background_open" }.isShown)
                        val next = all(page.window.decorView).filterIsInstance<TextView>().first { it.isClickable && it.text == page.getString(R.string.next) }
                        assertTrue("Nothing has to be changed to continue", next.isEnabled && next.performClick())
                    }
                    ins.waitForIdleSync(); SystemClock.sleep(400)
                    ins.runOnMainSync { assertTrue(labels(page).contains(page.getString(R.string.setup_ready_title))) }
                } finally { ins.runOnMainSync { page.finish() } }
            }
        } finally { UiPrefs.setLanguage(context, before) }
    }

    @Test fun everyBrandShowsItsStepsInBothLanguages() {
        val before = UiPrefs.language(context)
        try {
            for (language in listOf("en", "ar")) {
                UiPrefs.setLanguage(context, language)
                val page = open(0)
                try {
                    for (family in BackgroundAccess.Family.entries) for (done in listOf(false, true)) {
                        ins.runOnMainSync {
                            val ui = MobileUi(page)
                            page.setContentView(ui.scroll(BackgroundAccess.page(page, ui, family, done).apply { setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20)) })
                                .apply { setBackgroundColor(ui.background) })
                        }
                        ins.waitForIdleSync()
                        ins.runOnMainSync {
                            val steps = all(page.window.decorView).firstOrNull { it.tag == "background_steps" } as ViewGroup?
                            assertEquals(BackgroundAccess.needed(family, done), steps != null)
                            if (steps != null) {
                                assertEquals(family.steps.size, steps.childCount)
                                assertEquals("One picture per step", family.steps.size, all(steps).count { it.tag == "background_picture" })
                                assertEquals(1, all(steps).count { it.tag == "background_open" })
                                // The names in a picture must be the ones its step tells the person to look for.
                                for (step in family.steps) for (label in step.labels)
                                    assertTrue(page.getString(step.text).contains(page.getString(label), ignoreCase = true))
                                assertNothingCut(page)
                            }
                            assertEquals(done, all(page.window.decorView).any { it.tag == "background_done" })
                        }
                        if (!done) shoot("$language-battery-${family.name.lowercase()}")
                    }
                } finally { ins.runOnMainSync { page.finish() } }
            }
        } finally { UiPrefs.setLanguage(context, before) }
    }

    @Test fun lastPageExplainsEveryToggleAndOffersToAddIt() {
        val language = UiPrefs.language(context); val theme = UiPrefs.theme(context)
        val services = listOf(CleanerTileService::class.java, ModeSwitchTileService::class.java, DeveloperOptionsTileService::class.java)
        val added = services.map { QuickSettingsTiles.added(context, it) }
        try {
            for (tone in listOf(UiPrefs.THEME_LIGHT, UiPrefs.THEME_DARK)) for (locale in listOf("en", "ar")) {
                UiPrefs.setLanguage(context, locale); UiPrefs.setTheme(context, tone)
                services.forEach { QuickSettingsTiles.mark(context, it, false) }
                val page = open(9) // Opens the last page.
                try {
                    shoot("$locale-$tone-toggles")
                    ins.runOnMainSync {
                        val shown = labels(page)
                        assertTrue(shown.contains(page.getString(R.string.setup_toggles_title)) && shown.contains(page.getString(R.string.finish_setup)))
                        for (text in listOf(R.string.setup_toggle_power, R.string.setup_toggle_mode, R.string.setup_toggle_developer))
                            assertTrue(shown.contains(page.getString(text)))
                        assertTrue(shown.contains(page.getString(if (DeveloperOptionsControl.usesWireless(page)) R.string.setup_toggle_developer_phone else R.string.setup_toggle_developer_computer)))
                        assertTrue("Setup offers to hide the notification", all(page.window.decorView).any { it.tag == "hide_notification" })
                        val views = all(page.window.decorView); val canAsk = android.os.Build.VERSION.SDK_INT >= 33
                        assertEquals(if (canAsk) 3 else 0, views.count { it.tag == "setup_toggle_add" && it.isEnabled })
                        assertEquals(!canAsk, views.first { it.tag == "setup_toggles_manual" }.isShown)
                        assertNothingCut(page)
                    }
                    ins.runOnMainSync { all(page.window.decorView).first { it is android.widget.ScrollView }.let { (it as android.widget.ScrollView).fullScroll(View.FOCUS_DOWN) } }
                    shoot("$locale-$tone-toggles-end")
                } finally { ins.runOnMainSync { page.finish() } }
                // A toggle that is already in the panel is not offered again.
                QuickSettingsTiles.mark(context, ModeSwitchTileService::class.java, true)
                val again = open(9)
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 33) ins.runOnMainSync {
                        assertEquals(2, all(again.window.decorView).count { it.tag == "setup_toggle_add" && it.isEnabled })
                        assertTrue(labels(again).contains(again.getString(R.string.setup_toggle_added)))
                    }
                    val battery = open(0)
                    try {
                        for (family in BackgroundAccess.Family.entries) {
                            ins.runOnMainSync {
                                val ui = MobileUi(battery)
                                battery.setContentView(ui.scroll(BackgroundAccess.page(battery, ui, family, false).apply { setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20)) }).apply { setBackgroundColor(ui.background) })
                            }
                            shoot("$locale-$tone-battery-${family.name.lowercase()}")
                        }
                    } finally { ins.runOnMainSync { battery.finish() } }
                } finally { ins.runOnMainSync { again.finish() } }
            }
        } finally {
            UiPrefs.setLanguage(context, language); UiPrefs.setTheme(context, theme)
            services.forEachIndexed { i, service -> QuickSettingsTiles.mark(context, service, added[i]) }
        }
    }

    @Test fun settingsOpensTheSameTogglesPageAsSetup() {
        val page = ins.startActivitySync(Intent(context, TogglesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ins.waitForIdleSync(); SystemClock.sleep(400)
        try {
            ins.runOnMainSync {
                val views = all(page.window.decorView)
                for (tag in listOf("setup_toggles", "setup_toggles_picture", "toggles_done")) assertTrue(tag, views.any { it.tag == tag })
                assertFalse("Settings has its own switch", views.any { it.tag == "hide_notification" })
                assertTrue(labels(page).contains(page.getString(R.string.setup_toggles_title)))
                assertNothingCut(page)
                views.first { it.tag == "toggles_done" }.performClick()
                assertTrue(page.isFinishing)
            }
        } finally { ins.runOnMainSync { page.finish() } }
    }

    @Test fun androidSettingsPageIsAvailable() {
        val target = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
        assertNotNull(target.resolveActivity(context.packageManager))
    }
}
