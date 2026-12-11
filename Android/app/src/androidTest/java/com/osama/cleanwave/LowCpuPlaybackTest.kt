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
    @Test fun effectsRepeatConfirmationUntilUserOptsOut() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val c = ins.targetContext
        org.junit.Assume.assumeFalse(CleanerService.isAlive)
        val state = c.getSharedPreferences("cleanwave_state", 0)
        val uiState = c.getSharedPreferences("cleanwave_ui", 0)
        val saved = state.all
        val savedUi = uiState.all
        fun restoreBoolean(prefs: android.content.SharedPreferences, values: Map<String, *>, key: String) {
            prefs.edit().apply {
                val original = values[key] as? Boolean
                if (original == null) remove(key) else putBoolean(key, original)
            }.apply()
        }
        val buffer = CleanerPrefs.buffering(c)
        val effects = CleanerPrefs.effectsCompatibility(c)
        val custom = CleanerPrefs.customPerformance(c)
        var home: MainActivity? = null
        var performance: android.app.Dialog? = null
        try {
            state.edit().remove("skip_effects_confirmation").putBoolean("effects_disclosure_accepted", true).apply()
            uiState.edit().remove("surface_tinted").apply()
            assertTrue(!UiPrefs.tinted(c))
            UiPrefs.finishSetup(c)
            CleanerPrefs.setEnginePerformance(c, false, buffer, custom)
            val activity = ins.startActivitySync(android.content.Intent(c, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            home = activity as MainActivity
            assertTrue(activity.window.decorView.findViewWithTag<SukutSwitch>("phone_effects_switch") == null)
            ins.runOnMainSync { performance = EnginePerformance.show(activity) }
            ins.waitForIdleSync()
            val switch = performance!!.window!!.decorView.findViewWithTag<SukutSwitch>("phone_effects_switch")
            fun tapEffects() = ins.runOnMainSync {
                switch.requestRectangleOnScreen(android.graphics.Rect(0, 0, switch.width, switch.height), true)
                switch.performClick()
            }
            tapEffects()
            ins.waitForIdleSync()
            assertTrue(!switch.isChecked && !CleanerPrefs.effectsCompatibility(c))
            val cancel = activity.getString(R.string.cancel)
            fun clickDialogButton(label: String) {
                val node = (1..30).firstNotNullOfOrNull {
                    Thread.sleep(50)
                    ins.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                        ?.firstOrNull { it.isClickable }
                } ?: error("Missing confirmation button: $label")
                assertTrue(node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                ins.waitForIdleSync()
            }
            val skipLabel = activity.getString(R.string.effects_skip_confirmation)
            val enable = activity.getString(R.string.enable_phone_effects)
            clickDialogButton(skipLabel)
            clickDialogButton(cancel)
            assertTrue(!CleanerPrefs.skipEffectsConfirmation(c) && !CleanerPrefs.effectsCompatibility(c))

            tapEffects()
            clickDialogButton(enable)
            assertTrue(!CleanerPrefs.skipEffectsConfirmation(c) && CleanerPrefs.effectsCompatibility(c))
            tapEffects()
            assertTrue(!CleanerPrefs.effectsCompatibility(c))

            tapEffects()
            clickDialogButton(skipLabel)
            clickDialogButton(enable)
            assertTrue(CleanerPrefs.skipEffectsConfirmation(c) && CleanerPrefs.effectsCompatibility(c))

            tapEffects()
            assertTrue(!CleanerPrefs.effectsCompatibility(c))
            tapEffects()
            assertTrue(switch.isChecked && CleanerPrefs.effectsCompatibility(c))
        } finally {
            ins.runOnMainSync { performance?.dismiss(); home?.finish() }
            CleanerPrefs.setEnginePerformance(c, effects, buffer, custom)
            restoreBoolean(state, saved, "effects_disclosure_accepted")
            restoreBoolean(state, saved, "skip_effects_confirmation")
            restoreBoolean(uiState, savedUi, "surface_tinted")
            restoreBoolean(uiState, savedUi, "sukut_setup_v1")
        }
    }

    @Test fun cpuChoicesStayVisibleAndPreserveBufferAndManualEffects() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val c = ins.targetContext
        org.junit.Assume.assumeFalse(CleanerService.isAlive)
        val cpu = CleanerPrefs.activeCpuLevel(c)
        val buffer = CleanerPrefs.buffering(c)
        val effects = CleanerPrefs.effectsCompatibility(c)
        val custom = CleanerPrefs.customPerformance(c)
        val a = ins.startActivitySync(android.content.Intent(c, SetupActivity::class.java)
            .putExtra("page", 2)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var sheet: android.app.Dialog? = null
        try {
            ins.runOnMainSync {
                CleanerPrefs.setCpuLevel(c, 0)
                CleanerPrefs.setEnginePerformance(c, true, 3, true)
                val setup = a.window.decorView
                assertTrue(setup.findViewWithTag<SegmentedChoice>("low_cpu_levels").orientation == android.widget.LinearLayout.HORIZONTAL)
                assertTrue(setup.findViewWithTag<SegmentedChoice>("audio_buffering").orientation == android.widget.LinearLayout.HORIZONTAL)
                assertTrue(setup.findViewWithTag<SukutSwitch>("phone_effects_switch") == null)
                val questionMarks = arrayListOf<android.view.View>()
                setup.findViewsWithText(questionMarks, "?", android.view.View.FIND_VIEWS_WITH_TEXT)
                assertTrue(questionMarks.isEmpty())
                sheet = EnginePerformance.show(a)
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                val root = sheet!!.window!!.decorView
                val levels = root.findViewWithTag<SegmentedChoice>("low_cpu_levels")
                val buffers = root.findViewWithTag<SegmentedChoice>("audio_buffering")
                assertTrue(levels.isShown && levels.selected == 0 && levels.childCount == 4)
                assertTrue(levels.orientation == android.widget.LinearLayout.HORIZONTAL)
                assertTrue(buffers.orientation == android.widget.LinearLayout.HORIZONTAL)
                assertTrue(root.findViewWithTag<android.view.View>("performance_help").isShown)
                assertTrue(root.findViewWithTag<SukutSwitch>("phone_effects_switch").isShown)
                levels.getChildAt(1).performClick()
                assertTrue(CleanerPrefs.activeCpuLevel(c) == 1)
                assertTrue(CleanerPrefs.buffering(c) == 3 && !CleanerPrefs.effectsCompatibility(c))
                CleanerPrefs.setEnginePerformance(c, true, 3, true)
                for (i in listOf(2, 3, 0)) {
                    levels.getChildAt(i).performClick()
                    assertTrue(CleanerPrefs.activeCpuLevel(c) == i)
                    assertTrue(CleanerPrefs.effectsCompatibility(c))
                    buffers.getChildAt(i).performClick()
                    assertTrue(CleanerPrefs.buffering(c) == i)
                }
                val help = AudioHelp.showPerformance(a)
                val sections = help.window!!.decorView.findViewWithTag<android.view.ViewGroup>("performance_help_sections")
                assertTrue(sections.childCount == 4)
                help.dismiss()
            }
        } finally {
            ins.runOnMainSync {
                sheet?.dismiss()
                a.finish()
                CleanerPrefs.setCpuLevel(c, cpu)
                CleanerPrefs.setEnginePerformance(c, effects, buffer, custom)
            }
        }
    }

    @Test fun alertSuggestsBufferBeforeCpuAndFailureSurvivesAdviceCleanup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        org.junit.Assume.assumeTrue(manager.areNotificationsEnabled() && !CleanerService.isAlive)
        val original = CleanerPrefs.activeCpuLevel(context)
        val buffer = CleanerPrefs.buffering(context)
        val effects = CleanerPrefs.effectsCompatibility(context)
        val custom = CleanerPrefs.customPerformance(context)
        val ui = UiPrefs.wrapLocale(context)
        fun alert() = (1..30).firstNotNullOfOrNull {
            Thread.sleep(50)
            manager.activeNotifications.firstOrNull { it.notification.channelId == "sukut_audio_alerts" }?.notification
        } ?: error("Missing alert")
        try {
            CleanerPrefs.setCpuLevel(context, 0)
            for (profile in 0..2) {
                CleanerPrefs.setBuffering(context, profile)
                PlaybackAlerts.gaps(context)
                assertTrue(alert().actions.single().title == ui.getString(EnginePerformance.bufferAction(profile)))
            }
            CleanerPrefs.setBuffering(context, 3)
            PlaybackAlerts.gaps(context)
            val action = alert().actions.single()
            assertTrue(action.title == ui.getString(R.string.use_low_cpu))
            if (android.os.Build.VERSION.SDK_INT >= 31) assertTrue(action.actionIntent.isImmutable)
            action.actionIntent.send()
            Thread.sleep(500)
            assertTrue(!CleanerPrefs.lowCpuMode(context) && !CleanerService.isAlive)
            assertTrue(manager.activeNotifications.none { it.notification.channelId == "sukut_audio_alerts" })
            CleanerPrefs.setCpuLevel(context, 1)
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
            CleanerPrefs.setCpuLevel(context, original)
            CleanerPrefs.setEnginePerformance(context, effects, buffer, custom)
        }
    }

    @Test fun lightCpuSavingsKeepsEveryOutputBlockAndSkipsOneModelRun() {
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
            assertTrue(cleaner.metrics().contains("packets=24; ai_runs=23;"))
        }
    }
}
