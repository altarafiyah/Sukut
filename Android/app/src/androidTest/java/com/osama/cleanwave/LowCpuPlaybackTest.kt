package com.osama.cleanwave

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sin

/** Run the packaged model on generated PCM, independent of device audio permissions. */
@RunWith(AndroidJUnit4::class)
class LowCpuPlaybackTest {
    @Test fun fourLevelsRespectBufferAndAllowManualEffects() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val c = ins.targetContext
        org.junit.Assume.assumeFalse(CleanerService.isAlive)
        val original = CleanerPrefs.lowCpuMode(c)
        val level = CleanerPrefs.cpuLevel(c)
        val buffer = CleanerPrefs.buffering(c)
        val effects = CleanerPrefs.effectsCompatibility(c)
        val custom = CleanerPrefs.customPerformance(c)
        val a = ins.startActivitySync(android.content.Intent(c, SetupActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var sheet: android.app.Dialog? = null
        try {
            ins.runOnMainSync {
                CleanerPrefs.setLowCpuMode(c, false)
                CleanerPrefs.setEnginePerformance(c, true, 3, true)
                sheet = EnginePerformance.show(a)
            }
            ins.waitForIdleSync()
            val root = sheet!!.window!!.decorView
            ins.runOnMainSync { root.findViewWithTag<SukutSwitch>("low_cpu_switch").performClick() }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                val levels = root.findViewWithTag<SegmentedChoice>("low_cpu_levels")
                val buffers = root.findViewWithTag<SegmentedChoice>("audio_buffering")
                val toggle = root.findViewWithTag<SukutSwitch>("phone_effects_switch")
                assertTrue(levels.isShown && buffers.isShown && buffers.selected == 3)
                assertTrue(!toggle.isChecked && toggle.isEnabled)
                toggle.performClick()
                for (i in 0..3) {
                    levels.getChildAt(i).performClick()
                    assertTrue(CleanerPrefs.activeCpuLevel(c) == i + 1)
                    assertTrue(CleanerPrefs.effectsCompatibility(c))
                    buffers.getChildAt(i).performClick()
                    assertTrue(CleanerPrefs.buffering(c) == i)
                }
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                val help = AudioHelp.showPerformance(a)
                val sections = help.window!!.decorView.findViewWithTag<android.view.ViewGroup>("performance_help_sections")
                assertTrue(sections.childCount == 4)
                help.dismiss()
            }
        } finally {
            ins.runOnMainSync {
                sheet?.dismiss()
                a.finish()
                CleanerPrefs.setCpuLevel(c, level)
                CleanerPrefs.setLowCpuMode(c, original)
                CleanerPrefs.setEnginePerformance(c, effects, buffer, custom)
            }
        }
    }

    @Test fun alertActionsMatchModeAndFailureSurvivesAdviceCleanup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        org.junit.Assume.assumeTrue(manager.areNotificationsEnabled() && !CleanerService.isAlive)
        val original = CleanerPrefs.lowCpuMode(context)
        fun alert() = (1..30).firstNotNullOfOrNull {
            Thread.sleep(50)
            manager.activeNotifications.firstOrNull { it.notification.channelId == "sukut_audio_alerts" }?.notification
        } ?: error("Missing alert")
        try {
            CleanerPrefs.setLowCpuMode(context, false)
            PlaybackAlerts.gaps(context)
            val action = alert().actions.single()
            if (android.os.Build.VERSION.SDK_INT >= 31) assertTrue(action.actionIntent.isImmutable)
            action.actionIntent.send()
            Thread.sleep(500)
            assertTrue(!CleanerPrefs.lowCpuMode(context) && !CleanerService.isAlive)
            assertTrue(manager.activeNotifications.none { it.notification.channelId == "sukut_audio_alerts" })
            CleanerPrefs.setLowCpuMode(context, true)
            PlaybackAlerts.gaps(context)
            assertTrue(alert().actions.isNullOrEmpty())
            PlaybackAlerts.failed(context, true)
            PlaybackAlerts.clearAdvice(context)
            Thread.sleep(300)
            assertTrue(alert().extras.getString(android.app.Notification.EXTRA_TITLE) ==
                UiPrefs.wrapLocale(context).getString(R.string.filtering_stopped))
        } finally {
            PlaybackAlerts.clearAdvice(context)
            PlaybackAlerts.recovered(context)
            CleanerPrefs.setLowCpuMode(context, original)
        }
    }

    @Test fun togglingWhilePlayingKeepsBothHopsAndHalvesInferenceCount() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        StreamingCleaner(
            AssetSeal.model(context),
            AssetSeal.bytes(context, "window_576_q15.bin"),
            AssetSeal.bytes(context, "window_960_q15.bin"),
            enforceBudget = false,
        ).use { cleaner ->
            cleaner.setSourceMix(0, -100, 0)
            val output = ByteArray(cleaner.outputFrames * 4)
            var frame = 0
            repeat(24) { hop ->
                if (hop == 4) cleaner.setLowCpuMode(true)
                if (hop == 20) cleaner.setLowCpuMode(false)
                val frames = if (hop == 0) cleaner.firstInputFrames else cleaner.inputFrames
                val input = ByteArray(frames * 4)
                for (i in 0 until frames) {
                    val sample = (9500 * sin(frame++ * 2.0 * Math.PI * 317 / 48000)).toInt()
                    input[i * 4] = sample.toByte()
                    input[i * 4 + 1] = (sample shr 8).toByte()
                    input[i * 4 + 2] = input[i * 4]
                    input[i * 4 + 3] = input[i * 4 + 1]
                }
                cleaner.process(input, hop == 0, output, 0)
                assertTrue("Silent hop $hop", output.any { it != 0.toByte() })
            }
            assertTrue(cleaner.metrics().contains("packets=24; ai_runs=16;"))
        }
    }
}
