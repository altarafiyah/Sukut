package com.osama.cleanwave

import android.app.Dialog
import android.content.Intent
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.widget.CompoundButton
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The Smart Mode panel moves in one line, also when it is switched back and forth quickly. */
class SmartPanelMotionTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext

    @Test fun thePanelNeverJumps() {
        val buffering = CleanerPrefs.buffering(ctx); val code = UiPrefs.language(ctx)
        val setup = ctx.getSharedPreferences("cleanwave_ui", 0); val done = setup.getBoolean("sukut_setup_v1", false)
        UiPrefs.finishSetup(ctx)
        try {
            for (language in listOf("en", "ar")) {
                UiPrefs.setLanguage(ctx, language)
                val page = ins.openQaScreen(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                lateinit var dialog: Dialog; lateinit var panel: View; lateinit var switch: CompoundButton
                ins.runOnMainSync { dialog = EnginePerformance.show(page) }
                ins.waitForIdleSync(); SystemClock.sleep(1200)
                ins.runOnMainSync {
                    val root = dialog.window!!.decorView
                    panel = root.findViewWithTag("engine_performance_choices"); switch = root.findViewWithTag("smart_switch")
                }
                fun height(): Int { var h = 0; ins.runOnMainSync { h = panel.height }; return h }
                fun toggle(): List<Int> {
                    val seen = ArrayList<Int>(); val watch = object : Choreographer.FrameCallback {
                        val began = SystemClock.uptimeMillis()
                        override fun doFrame(now: Long) { seen += panel.height; if (SystemClock.uptimeMillis() - began < 1500) Choreographer.getInstance().postFrameCallback(this) }
                    }
                    ins.runOnMainSync { switch.performClick(); Choreographer.getInstance().postFrameCallback(watch) }
                    SystemClock.sleep(1900); return seen
                }
                val first = height(); val out = toggle(); val second = height(); val back = toggle()
                println("$language: $first -> $second, ${out.distinct().size} heights on the way, back ${back.distinct().size}")
                assertTrue("the panel changes its size", abs(first - second) > 40)
                assertEquals("it returns to where it was", first, height())
                for (way in listOf(out, back)) {
                    val up = way.last() > way.first(); var turned = 0
                    way.zipWithNext { a, b -> if (if (up) b < a - 1 else b > a + 1) turned++ }
                    assertEquals("never the wrong way: ${way.distinct()}", 0, turned)
                    assertTrue("no jump: ${way.distinct()}", way.zipWithNext { a, b -> abs(b - a) }.max() < abs(first - second) * .45)
                }
                repeat(7) { ins.runOnMainSync { switch.performClick() }; SystemClock.sleep(90) }
                SystemClock.sleep(1800); assertEquals("after 7 quick changes", second, height())
                ins.runOnMainSync { switch.performClick() }; SystemClock.sleep(1800); assertEquals(first, height())
                ins.runOnMainSync { dialog.dismiss(); page.finish() }; ins.waitForIdleSync()
            }
        } finally { UiPrefs.setLanguage(ctx, code); CleanerPrefs.setBuffering(ctx, buffering); if (!done) setup.edit().putBoolean("sukut_setup_v1", false).commit() }
    }
}
