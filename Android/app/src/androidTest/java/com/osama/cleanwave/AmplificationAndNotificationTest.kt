package com.osama.cleanwave

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The amplification card, the end bounce, the notification option and the update welcome. */
@RunWith(AndroidJUnit4::class)
class AmplificationAndNotificationTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private val audio = context.getSharedPreferences("cleanwave_state", 0)
    private val ui = context.getSharedPreferences("cleanwave_ui", 0)
    private lateinit var audioBefore: Map<String, *>
    private lateinit var uiBefore: Map<String, *>

    @Before fun remember() {
        audioBefore = audio.all; uiBefore = ui.all
        ui.edit().putBoolean("sukut_setup_v1", true).putBoolean("welcome_061_seen", true).commit()
    }
    @After fun restore() {
        for ((prefs, saved) in listOf(audio to audioBefore, ui to uiBefore)) prefs.edit().apply {
            for (key in listOf("amplification_on", "amplification_db", "amplification_without_effects", "effects_compatibility",
                CleanerPrefs.SMART, "sukut_setup_v1", "welcome_061_seen", "hide_notification_wish", "language", "theme")) when (val v = saved[key]) {
                is Boolean -> putBoolean(key, v); is Int -> putInt(key, v); is String -> putString(key, v); else -> remove(key)
            }
        }.commit()
    }
    private fun open(type: Class<out Activity> = SettingsActivity::class.java) = ins.openQaScreen(Intent(context, type)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)).also { ins.waitForIdleSync(); SystemClock.sleep(500) }
    private fun <T : View> Activity.tagged(tag: String): T = requireNotNull(window.decorView.findViewWithTag(tag)) { tag }
    private fun onMain(block: () -> Unit) = ins.runOnMainSync(block)

    @Test fun levelSavedByAnEarlierVersionStaysOn() {
        audio.edit().remove("amplification_on").remove("amplification_without_effects").putInt("amplification_db", 9).commit()
        assertTrue(CleanerPrefs.amplificationOn(context)); assertEquals(9, CleanerPrefs.amplification(context))
        audio.edit().putInt("amplification_db", 0).commit()
        assertFalse(CleanerPrefs.amplificationOn(context)); assertEquals(0, CleanerPrefs.amplification(context))
    }

    @Test fun cardTurnsAmplificationOnAndFollowsPhoneEffects() {
        audio.edit().remove("amplification_on").remove("amplification_without_effects").remove("amplification_db")
            .putBoolean("effects_compatibility", false).commit()
        val page = open()
        try {
            onMain {
                val details = page.tagged<View>("amplification_details")
                assertEquals(View.GONE, details.visibility)
                page.tagged<SukutSwitch>("amplification_switch").performClick()
                assertEquals(View.VISIBLE, details.visibility)
                assertEquals(6, CleanerPrefs.amplification(context))
                val slider = page.tagged<SeekBar>("amplification_slider")
                assertEquals(20, slider.max); assertEquals(1, slider.min)
            }
            SystemClock.sleep(300)
            // A press at the far end of the track, as a finger does it.
            onMain {
                val slider = page.tagged<SeekBar>("amplification_slider")
                val x = if (slider.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f else slider.width - 1f
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP))
                    MotionEvent.obtain(now, now, action, x, slider.height / 2f, 0).let { slider.onTouchEvent(it); it.recycle() }
                assertEquals(20, CleanerPrefs.amplification(context))
                page.tagged<View>("amplification_without_effects").performClick()
                assertTrue(page.tagged<View>("amplification_without_effects").isSelected)
                assertFalse(page.tagged<View>("amplification_always").isSelected)
                assertEquals(20, CleanerPrefs.amplification(context))
                assertEquals(View.GONE, page.tagged<View>("amplification_waiting").visibility)
                CleanerPrefs.setEffectsCompatibility(context, true)
                assertEquals(0, CleanerPrefs.amplification(context))
                page.tagged<View>("amplification_always").performClick()
                assertEquals(20, CleanerPrefs.amplification(context))
                page.tagged<View>("amplification_without_effects").performClick()
                assertEquals(View.VISIBLE, page.tagged<View>("amplification_waiting").visibility)
                page.tagged<SukutSwitch>("amplification_switch").performClick()
                assertEquals(0, CleanerPrefs.amplification(context)); assertEquals(20, CleanerPrefs.amplificationLevel(context))
            }
        } finally { onMain { page.finish() } }
    }

    @Test fun backgroundStyleIsUnderMoreAppearanceSettings() {
        val page = open()
        try { onMain {
            assertFalse(page.tagged<View>("background_style").isShown)
            page.tagged<View>("appearance_more").performClick()
            assertTrue(page.tagged<View>("background_style").isShown); assertTrue(page.tagged<View>("app_icon_row").isShown)
        } } finally { onMain { page.finish() } }
    }

    private fun swipe(view: View, from: Float, to: Float, steps: Int) {
        val at = IntArray(2); onMain { view.getLocationOnScreen(at) }
        val x = at[0] + view.width * .03f; val down = SystemClock.uptimeMillis()
        for (i in 0..steps) {
            val y = at[1] + view.height * (from + (to - from) * i / steps)
            val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; steps -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            ins.sendPointerSync(event); event.recycle(); SystemClock.sleep(8)
        }
    }
    @Test fun fastScrollBouncesAtBothEndsAndSettles() {
        assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        val page = open()
        try {
            val scroll = page.tagged<BounceScrollView>("settings_scroll"); val content = scroll.getChildAt(0)
            var lowest = 0f; var highest = 0f
            val watch = android.view.ViewTreeObserver.OnPreDrawListener {
                lowest = minOf(lowest, content.translationY); highest = maxOf(highest, content.translationY); true }
            onMain { scroll.viewTreeObserver.addOnPreDrawListener(watch) }
            repeat(4) { swipe(scroll, .85f, .25f, 6) }; SystemClock.sleep(1800)
            onMain {
                assertFalse("Must reach the end", scroll.canScrollVertically(1))
                assertTrue("No bounce at the bottom: $lowest", lowest < -8 * page.resources.displayMetrics.density)
                assertEquals("Must settle", 0f, content.translationY, 0f)
            }
            repeat(4) { swipe(scroll, .25f, .85f, 6) }; SystemClock.sleep(1800)
            onMain {
                assertEquals(0, scroll.scrollY)
                assertTrue("No bounce at the top: $highest", highest > 8 * page.resources.displayMetrics.density)
                assertEquals("Must settle", 0f, content.translationY, 0f)
                scroll.viewTreeObserver.removeOnPreDrawListener(watch)
            }
            assertTrue("Too far", -lowest < 120 * page.resources.displayMetrics.density)
        } finally { onMain { page.finish() } }
    }

    @Test fun welcomeAppliesRecommendedPerformance() {
        val knew = ui.getBoolean("welcome_060_seen", false); val page = open()
        try {
            for (keep in listOf(true, false)) {
                audio.edit().putBoolean(CleanerPrefs.SMART, !keep).commit(); ui.edit().remove("welcome_061_seen").putBoolean("welcome_060_seen", false).commit() // someone from before 0.6.0
                onMain {
                    val dialog = ReleaseWelcome.show(page, MobileUi(page)); val root = dialog.window!!.decorView
                    val smart = root.findViewWithTag<SukutSwitch>("welcome_smart")
                    assertTrue("On by default", smart.isChecked)
                    if (!keep) smart.performClick()
                    views(root).first { (it as? android.widget.TextView)?.text == page.getString(R.string.welcome_continue_060) }.performClick()
                    assertFalse(dialog.isShowing)
                }
                assertEquals(keep, CleanerPrefs.smart(context)); assertFalse(UiPrefs.needsWelcome(context))
            }
        } finally { ui.edit().putBoolean("welcome_060_seen", knew).commit(); onMain { page.finish() } }
    }
    private fun views(v: View): List<View> = buildList { add(v); if (v is ViewGroup) for (i in 0 until v.childCount) addAll(views(v.getChildAt(i))) }

    /** Before the first start Android would ignore its own switch, so Sukut only remembers the wish. */
    @Test fun hidingBeforeTheFirstStartIsRemembered() {
        assumeTrue(!SukutNotification.shownBefore(context) && !SukutNotification.hidden(context))
        ui.edit().remove("hide_notification_wish").commit()
        val page = open()
        try { onMain {
            val toggle = page.tagged<SukutSwitch>("hide_notification_switch")
            assertFalse(toggle.isChecked); toggle.performClick()
            assertTrue(toggle.isChecked); assertTrue(SukutNotification.wished(context))
            toggle.performClick(); assertFalse(SukutNotification.wished(context))
        } } finally { onMain { page.finish() } }
    }

    @Test fun picturesWhenRequested() {
        val folder = File(context.getExternalFilesDir(null), "edge-" + (InstrumentationRegistry.getArguments().getString("shots") ?: return))
        folder.mkdirs()
        audio.edit().putBoolean("amplification_on", true).putInt("amplification_db", 14).putBoolean("amplification_without_effects", true)
            .putBoolean("effects_compatibility", false).commit()
        for ((locale, mode) in listOf("en" to UiPrefs.THEME_LIGHT, "ar" to UiPrefs.THEME_DARK)) {
            UiPrefs.setLanguage(context, locale); UiPrefs.setTheme(context, mode)
            var page = open()
            shoot(folder, "$locale-settings")
            for (tag in listOf("amplification_switch", "hide_notification")) {
                onMain { page.tagged<View>(tag).let { it.requestRectangleOnScreen(Rect(0, 0, it.width, it.height * 8), true) } }
                SystemClock.sleep(1500); shoot(folder, "$locale-$tag")
            }
            onMain { page.tagged<View>("appearance_more").performClick(); page.tagged<View>("settings_scroll").scrollTo(0, 0) }
            SystemClock.sleep(400); shoot(folder, "$locale-appearance")
            var dialog: android.app.Dialog? = null
            onMain { dialog = ReleaseWelcome.show(page, MobileUi(page)) }; SystemClock.sleep(1800); shoot(folder, "$locale-welcome"); onMain { dialog?.dismiss() }
            onMain { dialog = SukutNotification.ask(page, MobileUi(page)) }; SystemClock.sleep(1800); shoot(folder, "$locale-ask"); onMain { dialog?.dismiss() }
            onMain { page.setContentView(MobileUi(page).let { m -> m.scroll(m.root().apply { addView(SetupToggles.page(page, m)) }) }) }
            SystemClock.sleep(400)
            onMain { views(page.window.decorView).filterIsInstance<BounceScrollView>().first().let { it.scrollTo(0, it.getChildAt(0).height) } }
            SystemClock.sleep(400); shoot(folder, "$locale-toggles")
            onMain { page.finish() }
        }
    }
    private fun shoot(folder: File, name: String) {
        val bitmap = ins.uiAutomation.takeScreenshot() ?: return
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
    }
}
