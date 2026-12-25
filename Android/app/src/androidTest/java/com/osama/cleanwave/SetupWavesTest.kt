package com.osama.cleanwave

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** The waves of the sound example have to be light enough for weak phones too. */
@RunWith(AndroidJUnit4::class)
class SetupWavesTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext

    private fun threadTime(): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (task in File("/proc/self/task").listFiles().orEmpty()) runCatching {
            val name = if (task.name == android.os.Process.myPid().toString()) "main" else File(task, "comm").readText().trim()
            if (name == "main" || name == "RenderThread") out[name] = (out[name] ?: 0) + File(task, "schedstat").readText().split(' ')[0].toLong()
        }
        return out
    }

    @Test fun theWavesAreLight() {
        val page = ins.openQaScreen(Intent(ctx, TogglesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val frames = ArrayList<FrameMetrics>(); val thread = android.os.HandlerThread("frames").apply { start() }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, one, _ -> synchronized(frames) { frames += FrameMetrics(one) } }
        val modes = listOf(null, CleanerPrefs.SOURCE_MUSIC_FILTER, CleanerPrefs.SOURCE_STRICT, CleanerPrefs.SOURCE_OPTIMIZED)
        /** Frames a second, and milliseconds of processor time in a second for the page and for drawing. */
        fun measure(name: String, work: () -> Unit): Triple<Long, Double, Double> {
            synchronized(frames) { frames.clear() }; val before = threadTime(); val began = SystemClock.uptimeMillis(); work(); val took = SystemClock.uptimeMillis() - began; val after = threadTime()
            SystemClock.sleep(150); val times = synchronized(frames) { frames.map { it.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6 } }.sorted()
            fun used(which: String) = ((after[which] ?: 0) - (before[which] ?: 0)) / 1e6 / took * 1000
            return Triple(times.size * 1000L / took, used("main"), used("RenderThread")).also {
                println("%-16s %3d frames a second, frame %5.1f ms (worst tenth %5.1f), processor in a second: page %5.1f ms, drawing %5.1f ms".format(name, it.first, times.getOrElse(times.size / 2) { 0.0 }, times.getOrElse(times.size * 9 / 10) { 0.0 }, it.second, it.third)) }
        }
        try {
            ins.runOnMainSync { page.window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper)) }
            for (with in listOf(false, true)) {
                lateinit var power: PowerButton; var waves: WaveView? = null
                ins.runOnMainSync {
                    val ui = MobileUi(page); power = PowerButton(page, ui.palette, 132)
                    page.setContentView(ui.scroll(ui.root().apply { addView(ui.space(60)); addView(ui.card(0).apply { addView(FrameLayout(page).apply {
                        if (with) waves = WaveView(page).apply { source = { for (i in 0..2) it[i] = abs(sin(SystemClock.uptimeMillis() / (170f + i * 60))) } }.also { addView(it, FrameLayout.LayoutParams(-1, ui.dp(150), Gravity.CENTER)) }
                        addView(power, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                    }, LinearLayout.LayoutParams(-1, -2)) }, LinearLayout.LayoutParams(-1, -2)) }))
                }
                fun show(mode: Int?) = ins.runOnMainSync {
                    val color = ModeStyle.audio(mode ?: CleanerPrefs.SOURCE_MUSIC_FILTER, MobileUi(page).dark); power.setMode(mode ?: CleanerPrefs.SOURCE_MUSIC_FILTER, color); power.show(if (mode == null) PowerButton.State.OFF else PowerButton.State.ON, "test")
                    waves?.show(if (mode == null) SoundWaves.untouched() else SoundWaves.mode(mode, true))
                }
                ins.waitForIdleSync(); show(null); ins.runOnMainSync { waves?.playing(true) }; SystemClock.sleep(1500)
                val name = if (with) "with waves" else "without"
                val change = measure("$name, changes") { repeat(8) { show(modes[(it + 1) % 4]); SystemClock.sleep(500) } }
                val plays = measure("$name, plays") { SystemClock.sleep(3000) }
                if (with) {
                    assertTrue("they move", plays.first > 10)
                    val shot = ins.uiAutomation.takeScreenshot(); File(ctx.getExternalFilesDir(null), "setup-waves.png").outputStream().use { shot!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    ins.runOnMainSync { waves!!.playing(false) }; SystemClock.sleep(1500)
                    assertEquals("nothing is drawn when the sound is paused", 0L, measure("$name, paused") { SystemClock.sleep(1500) }.first)
                    println("one frame of the waves costs %.2f ms of processor time".format((plays.second + plays.third) / plays.first)); assertTrue(change.first > 0)
                }
            }
        } finally { ins.runOnMainSync { page.window.removeOnFrameMetricsAvailableListener(listener); page.finish() }; thread.quitSafely(); ins.waitForIdleSync() }
    }
}
