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
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Setup as a new user meets it: little text, a sound example to try, file filtering, and the computer's activation. */
@RunWith(AndroidJUnit4::class)
class SetupPagesTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val prefs = ctx.getSharedPreferences("cleanwave_ui", 0)
    private val language = UiPrefs.language(ctx)
    private val setup = prefs.getBoolean("sukut_setup_v1", false)
    private val mode = CleanerPrefs.sourcePreset(ctx)
    private val effects = CleanerPrefs.effectsCompatibility(ctx)

    @Before fun begin() { prefs.edit().putBoolean("sukut_setup_v1", false).commit(); ins.runOnMainSync { LocalActivationState.computerReady() } }
    @After fun end() { prefs.edit().putBoolean("sukut_setup_v1", setup).commit(); UiPrefs.setLanguage(ctx, language); CleanerPrefs.setSourcePreset(ctx, mode); CleanerPrefs.setEffectsCompatibility(ctx, effects); ins.runOnMainSync { LocalActivationState.computerReady() } }

    private fun open() = ins.openQaScreen(Intent(ctx, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    private fun find(page: Activity, tag: String): View? = page.window.decorView.findViewWithTag(tag)
    private fun wait(page: Activity, tag: String): View {
        val end = SystemClock.uptimeMillis() + 15_000; var found: View? = null
        while (found == null && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); ins.runOnMainSync { found = find(page, tag)?.takeIf { it.isShown } } }
        return checkNotNull(found) { "$tag did not appear" }
    }
    private fun tap(page: Activity, tag: String) { ins.runOnMainSync { assertTrue(tag, checkNotNull(find(page, tag)) { tag }.performClick()) }; ins.waitForIdleSync() }
    private fun words(page: Activity): String { var out = ""; ins.runOnMainSync { out = (find(page, "example_words") as TextView).text.toString() }; return out }
    private fun texts(view: View): List<TextView> = if (view is ViewGroup) (0 until view.childCount).flatMap { texts(view.getChildAt(it)) } else listOfNotNull(view as? TextView)
    private fun says(page: Activity, text: Int, within: Long) {
        val wanted = page.getString(text); val end = SystemClock.uptimeMillis() + within
        while (words(page) != wanted && SystemClock.uptimeMillis() < end) SystemClock.sleep(40)
        assertEquals(wanted, words(page))
    }
    private fun effects(page: Activity): Boolean { var on = false; ins.runOnMainSync { on = (find(page, "example_effects") as android.widget.CompoundButton).isChecked }; return on }
    private fun shown(page: Activity, tag: String): Boolean { var out = false; ins.runOnMainSync { out = find(page, tag)?.isShown == true }; return out }
    private fun picture(name: String) {
        SystemClock.sleep(450); val shot = ins.uiAutomation.takeScreenshot() ?: return
        File(ctx.getExternalFilesDir(null), "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun theSoundExampleTeachesByListening() {
        for (code in listOf("en", "ar")) {
            UiPrefs.setLanguage(ctx, code); CleanerPrefs.setSourcePreset(ctx, CleanerPrefs.SOURCE_MUSIC_FILTER); CleanerPrefs.setEffectsCompatibility(ctx, false)
            val page = open()
            try {
                wait(page, "setup_welcome"); picture("setup-welcome-$code")
                tap(page, "setup_next"); wait(page, "setup_example")
                // One button, and the rest plays like a video.
                assertEquals(page.getString(R.string.demo_ready), words(page)); assertFalse(shown(page, "example_more")); SystemClock.sleep(900); picture("setup-example-$code")
                tap(page, "example_play"); says(page, R.string.demo_without, 30000); assertFalse("nothing to press", shown(page, "example_play")); SystemClock.sleep(500); picture("setup-music-$code")
                says(page, R.string.music_filter, 9000); SystemClock.sleep(900); picture("setup-filter-$code")
                says(page, R.string.strict, 14000); SystemClock.sleep(900); picture("setup-strict-$code")
                says(page, R.string.phone_effects, 9000); assertTrue(effects(page)); SystemClock.sleep(900); picture("setup-dolby-$code")
                says(page, R.string.demo_done, 9000); wait(page, "example_more"); assertFalse("Dolby is off again", effects(page)); assertFalse(CleanerPrefs.effectsCompatibility(ctx)); assertTrue(shown(page, "example_play")); SystemClock.sleep(1300); picture("setup-choose-$code")
                assertEquals("watching changes no setting", CleanerPrefs.SOURCE_MUSIC_FILTER, CleanerPrefs.sourcePreset(ctx))
                // And then everything can be tried by hand.
                tap(page, "mode_${CleanerPrefs.SOURCE_OPTIMIZED}"); assertEquals(page.getString(R.string.optimized), words(page)); wait(page, "example_background"); SystemClock.sleep(600); picture("setup-mix-$code")
                tap(page, "mode_${CleanerPrefs.SOURCE_STRICT}"); assertEquals(page.getString(R.string.strict), words(page))
                assertEquals("the mode that was liked stays", CleanerPrefs.SOURCE_STRICT, CleanerPrefs.sourcePreset(ctx))
                ins.runOnMainSync { (find(page, "example_effects") as android.widget.CompoundButton).isChecked = true }
                assertTrue(CleanerPrefs.effectsCompatibility(ctx)); SystemClock.sleep(300)
                tap(page, "setup_next"); wait(page, "setup_activate"); picture("setup-activate-$code")
            } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
        }
    }

    /** Leaving Sukut stops the demo, and it begins again from the start. Afterwards everything can be pressed. */
    @Test fun theDemoCanBeLeftAndTriedByHand() {
        UiPrefs.setLanguage(ctx, "en"); CleanerPrefs.setSourcePreset(ctx, CleanerPrefs.SOURCE_MUSIC_FILTER); CleanerPrefs.setEffectsCompatibility(ctx, false)
        val page = open()
        try {
            wait(page, "setup_welcome"); assertNull("the greeting is only a greeting", find(page, "setup_promises")); tap(page, "setup_next"); wait(page, "setup_example")
            tap(page, "example_play"); says(page, R.string.music_filter, 30000)
            ins.runOnMainSync { find(page, "example_power")!!.performClick() }; assertEquals("the button waits for the end", page.getString(R.string.music_filter), words(page))
            ins.runOnMainSync { ins.callActivityOnPause(page) }; says(page, R.string.demo_ready, 2000); assertFalse(shown(page, "example_more")); ins.runOnMainSync { ins.callActivityOnResume(page) }
            tap(page, "example_play"); says(page, R.string.demo_without, 5000); says(page, R.string.demo_done, 40000)
            tap(page, "example_power"); assertEquals(page.getString(R.string.demo_without), words(page))
            tap(page, "mode_${CleanerPrefs.SOURCE_STRICT}"); SystemClock.sleep(15000); assertEquals("the sound goes round and nothing moves on", page.getString(R.string.strict), words(page))
            tap(page, "example_play"); tap(page, "example_play"); says(page, R.string.demo_without, 3000)
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** The last page ends with the prayer, word for word, and with little else. */
    @Test fun theLastPagesAreShortAndEndWithThePrayer() {
        for (code in listOf("en", "ar")) {
            UiPrefs.setLanguage(ctx, code)
            for (number in listOf(4, 5, 2, 6)) {
                val page = ins.openQaScreen(Intent(ctx, SetupActivity::class.java).putExtra("page", number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                try {
                    val name = mapOf(4 to "background", 5 to "toggles", 2 to "files", 6 to "ready")[number]
                    if (name == "background" && page.window.decorView.findViewWithTag<View>("setup_background") == null) continue
                    wait(page, "setup_$name"); picture("setup-$name-$code")
                    if (name == "ready") ins.runOnMainSync {
                        assertEquals("ادعوا لخالي بالرَّحمة، ولزوجته بالشِّفاء،\nولجميع المسلمين.", (find(page, "setup_dua") as TextView).text.toString())
                        assertTrue("little text", texts(find(page, "setup_ready")!!).sumOf { it.text.length } < 160)
                    }
                } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
            }
        }
    }

    /** The computer starts the activation while setup is open on another page: setup stays, and shows it. */
    @Test fun theComputerDoesNotStartSetupAgain() {
        val page = open()
        try {
            wait(page, "setup_welcome"); tap(page, "setup_next"); wait(page, "setup_example")
            ins.uiAutomation.executeShellCommand("am start -f 0x10000000 -n ${ctx.packageName}/com.osama.cleanwave.ComputerActivationActivity").close()
            wait(page, "computer_arrival"); assertFalse("the same page is still there", page.isFinishing || page.isDestroyed)
            SystemClock.sleep(700); picture("setup-computer")
            ins.runOnMainSync {
                assertEquals(page.getString(R.string.auto_title), texts(find(page, "computer_arrival")!!).first().text.toString())
                assertNotNull(find(page, "setup_activate"))
                // Nothing came: after a while the usual steps are back, on the same page.
                LocalActivationState.computerReady()
            }
            SystemClock.sleep(600)
            ins.runOnMainSync { assertNull(find(page, "computer_arrival")); assertNotNull(find(page, "guide_windows")); assertFalse(page.isFinishing) }
        } finally { ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }

    /** Sukut was closed when the computer began: setup opens where the activation can be seen. */
    @Test fun setupOpensAtTheActivationForTheComputer() {
        val monitor = ins.addMonitor(SetupActivity::class.java.name, null, false)
        ins.uiAutomation.executeShellCommand("am start -f 0x10008000 -n ${ctx.packageName}/com.osama.cleanwave.ComputerActivationActivity").close()
        val page = checkNotNull(ins.waitForMonitorWithTimeout(monitor, 15_000)) { "setup did not open" }
        try { wait(page, "computer_arrival") } finally { ins.removeMonitor(monitor); ins.runOnMainSync { page.finish() }; ins.waitForIdleSync() }
    }
}
