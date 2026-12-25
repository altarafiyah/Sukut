package com.osama.cleanwave

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Choosing an icon keeps Settings open; the launcher alias switches after leaving Sukut. */
@RunWith(AndroidJUnit4::class)
class AppIconTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private fun views(v: View): List<View> = buildList { add(v); if (v is ViewGroup) for (i in 0 until v.childCount) addAll(views(v.getChildAt(i))) }
    private fun state(mark: String, color: String) = context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, "com.osama.cleanwave.Launcher_${mark}_$color"))
    private fun sheet() = android.view.inspector.WindowInspector.getGlobalWindowViews().single { it.findViewWithTag<View>("app_icon_picker") != null }
    private fun option(tag: String, name: Int) =
        views(sheet().findViewWithTag(tag)).single { it.isClickable && it.contentDescription == context(name) }
    private fun context(name: Int) = sheet().context.getString(name)

    @Test fun choosingAnIconDoesNotRestartAndAppliesAfterLeaving() {
        val originalMark = AppIcon.mark(context); val originalColor = AppIcon.color(context)
        // Start from the default icon, so the click below is a real change.
        AppIcon.choose(context, AppIcon.DEFAULT_MARK, AppIcon.DEFAULT_COLOR); AppIcon.applyPending(context)
        try {
            val page = ins.openQaScreen(Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ins.waitForIdleSync()
            ins.runOnMainSync {
                page.window.decorView.findViewWithTag<View>("appearance_more").performClick()
                assertTrue(page.window.decorView.findViewWithTag<View>("app_icon_row").performClick())
            }
            ins.waitForIdleSync(); SystemClock.sleep(400)
            ins.runOnMainSync {
                assertEquals(AppIcon.MARKS.size, views(sheet().findViewWithTag("app_icon_marks")).count { it.isClickable })
                val colors = views(sheet().findViewWithTag("app_icon_colors")).filter { it.isClickable }
                assertEquals(AppIcon.COLORS.size, colors.size)
                val touch = 48 * page.resources.displayMetrics.density
                assertTrue("Every choice is a full touch target", colors.all { it.width >= touch && it.height >= touch })
                // Pictures only: the names are left to screen readers.
                val shown = views(sheet()).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
                assertTrue(AppIcon.MARKS.none { context(AppIcon.markName(it)) in shown } && AppIcon.COLORS.none { context(AppIcon.colorName(it.first)) in shown })
                // The sheet reaches the edge of the screen, and its button stays clear of the navigation buttons.
                val screen = android.graphics.Point().also { @Suppress("DEPRECATION") page.windowManager.defaultDisplay.getRealSize(it) }
                val picker = sheet(); val at = IntArray(2); picker.getLocationOnScreen(at); assertEquals("down to the edge", screen.y, at[1] + picker.height)
                val bars = page.window.decorView.rootWindowInsets.let { MobileUi.systemBars(it)[3] }; val done = views(picker).single { it.tag == "app_icon_done" }; done.getLocationOnScreen(at)
                assertTrue("clear of the buttons", at[1] + done.height <= screen.y - bars)
                val list = views(picker).filterIsInstance<BounceScrollView>().first(); assertTrue("nothing is cut off", list.getChildAt(0).height <= list.height)
                // Every text is readable in full.
                for (text in views(sheet()).filterIsInstance<android.widget.TextView>().filter { it.isShown })
                    for (line in 0 until (text.layout?.lineCount ?: 0)) assertEquals("${text.text}", 0, text.layout.getEllipsisCount(line))
                assertTrue(option("app_icon_marks", R.string.icon_mark_soft).performClick())
                assertTrue(option("app_icon_colors", R.string.icon_color_navy).performClick())
            }
            ins.waitForIdleSync(); SystemClock.sleep(300)
            ins.runOnMainSync {
                assertTrue("Settings must stay the same screen", ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(page))
                assertFalse(page.isFinishing)
                assertTrue(option("app_icon_marks", R.string.icon_mark_soft).isSelected)
                assertTrue(option("app_icon_colors", R.string.icon_color_navy).isSelected)
                assertTrue(page.window.decorView.findViewWithTag<View>("app_icon_row").contentDescription.contains(page.getString(R.string.icon_color_navy)))
                views(sheet()).single { it.tag == "app_icon_done" }.performClick()
            }
            assertEquals("navy", AppIcon.color(context))
            assertEquals("soft", AppIcon.mark(context))
            assertNotEquals("The launcher must not change while Sukut is open", PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state("soft", AppIcon.color(context)))
            ins.runOnMainSync { page.finishAffinity() }
            // The switch happens once the last Sukut screen has stopped.
            val deadline = SystemClock.uptimeMillis() + 8000
            while (state("soft", AppIcon.color(context)) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(200)
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state("soft", AppIcon.color(context)))
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("blue", "black"))
        } finally {
            AppIcon.choose(context, originalMark, originalColor); AppIcon.applyPending(context)
            saved().edit().commit() // Android may stop the process right after the test; write the choice now.
        }
    }
    private fun saved() = context.getSharedPreferences("sukut_app_icon", android.content.Context.MODE_PRIVATE)

    @Test fun logoInsideFollowsTheHomeScreenIcon() {
        val originalMark = AppIcon.mark(context); val originalColor = AppIcon.color(context)
        try {
            AppIcon.choose(context, "wave", "navy"); AppIcon.applyPending(context)
            // What a restored backup or an interrupted save leaves behind.
            saved().edit().putString("mark", "soft").putString("color", "black").putBoolean("pending", false).commit()
            AppIcon.repair(context)
            assertEquals("wave", AppIcon.mark(context)); assertEquals("navy", AppIcon.color(context))
            saved().edit().clear().commit(); AppIcon.repair(context)
            assertEquals("wave", AppIcon.mark(context)); assertEquals("navy", AppIcon.color(context))
            // A choice still waiting for the user to leave must not be undone.
            AppIcon.choose(context, "gold", "teal"); AppIcon.repair(context)
            assertEquals("gold", AppIcon.mark(context)); assertEquals("teal", AppIcon.color(context))
        } finally {
            AppIcon.choose(context, originalMark, originalColor); AppIcon.applyPending(context); saved().edit().commit()
        }
    }
    @Test fun captureIconSettingsWhenRequested() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("captureSettings") == "true")
        val language = UiPrefs.language(context)
        try { for (locale in listOf("en", "ar")) {
            UiPrefs.setLanguage(context, locale)
            val page = ins.startActivitySync(Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ins.waitForIdleSync()
            fun shoot(name: String) {
                ins.waitForIdleSync(); SystemClock.sleep(600)
                val shot = requireNotNull(ins.uiAutomation.takeScreenshot())
                java.io.File(context.getExternalFilesDir("icon-settings-qa"), "$name.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
            ins.runOnMainSync { page.window.decorView.findViewWithTag<View>("appearance_more").performClick() }
            shoot("$locale-settings")
            ins.runOnMainSync { page.window.decorView.findViewWithTag<View>("app_icon_row").performClick() }
            shoot("$locale-picker")
            ins.runOnMainSync { page.finish() }; ins.waitForIdleSync()
        } } finally { UiPrefs.setLanguage(context, language) }
    }
}
