package com.osama.cleanwave

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Binder
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** UI-only checks: never pair, grant permissions, change debugging, or start audio. */
@RunWith(AndroidJUnit4::class)
class GuidedActivationTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext

    private fun views(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(views(view.getChildAt(index)))
    }
    private fun all(activity: Activity) = views(activity.window.decorView)
    private fun byTag(activity: Activity, tag: String) = all(activity).first { it.tag == tag }
    private fun labels(activity: Activity) = all(activity).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
    private fun click(activity: Activity, id: Int) {
        ins.runOnMainSync {
            val action = all(activity).filterIsInstance<TextView>().first { it.isShown && it.isClickable && it.text.toString() == activity.getString(id) }
            assertTrue(action.isEnabled)
            assertTrue(action.performClick())
        }
        ins.waitForIdleSync();SystemClock.sleep(250)
    }
    private fun launch(type: Class<out Activity>, page: Int? = null, startStep: Int? = null): Activity {
        val intent = Intent(context, type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (page != null) intent.putExtra("page", page)
        if (startStep != null) intent.putExtra("guide_start_step", startStep)
        return ins.startActivitySync(intent).also { ins.waitForIdleSync(); SystemClock.sleep(350) }
    }
    private fun recreated(activity: Activity): Activity {
        val type = activity.javaClass
        ins.runOnMainSync { activity.recreate() }
        ins.waitForIdleSync(); SystemClock.sleep(400)
        lateinit var result: Activity
        ins.runOnMainSync {
            result = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first { type.isInstance(it) }
        }
        return result
    }
    private fun finish(activity: Activity?) { ins.runOnMainSync { activity?.finish() }; ins.waitForIdleSync() }
    private inline fun preservingPreferences(block: () -> Unit) {
        val preferences = context.getSharedPreferences("cleanwave_ui", Context.MODE_PRIVATE)
        val originalLanguage = UiPrefs.language(context)
        val hadMethod = preferences.contains("activation_method")
        val hadSetup = preferences.contains("sukut_setup_v1")
        val originalSetup = UiPrefs.setupCompleted(context)
        val originalMethod = UiPrefs.activationMethod(context)
        try { block() }
        finally {
            UiPrefs.setLanguage(context, originalLanguage)
            if (hadMethod) UiPrefs.setActivationMethod(context, originalMethod)
            else preferences.edit().remove("activation_method").commit()
            if (hadSetup) preferences.edit().putBoolean("sukut_setup_v1", originalSetup).commit()
            else preferences.edit().remove("sukut_setup_v1").commit()
        }
    }

    @Test fun firstRunRecommendsTheSupportedActivationMethod() = preservingPreferences {
        assumeFalse("Use an inactive test installation", LocalActivationState.busy)
        val preferences = context.getSharedPreferences("cleanwave_ui", Context.MODE_PRIVATE)
        preferences.edit().remove("activation_method").putBoolean("sukut_setup_v1", true).commit()
        assertEquals(WorkerGuide.WINDOWS, UiPrefs.activationMethod(context))
        preferences.edit().remove("sukut_setup_v1").commit()
        UiPrefs.setLanguage(context, "en")
        val page = launch(SetupActivity::class.java, 3)
        val supportsWireless = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
        try {
            ins.runOnMainSync {
                val phoneCard = byTag(page, "guide_choose_phone")
                val computerCard = byTag(page, "guide_choose_computer")
                assertEquals(supportsWireless, phoneCard.isEnabled)
                assertEquals(supportsWireless, phoneCard.isSelected)
                assertEquals(!supportsWireless, computerCard.isSelected)
                val recommended = page.getString(R.string.guide_recommended)
                assertEquals(supportsWireless, phoneCard.contentDescription.contains(recommended))
                assertEquals(!supportsWireless, computerCard.contentDescription.contains(recommended))
                assertTrue(labels(page).contains(page.getString(R.string.guide_computer_benefit)))
                assertFalse(all(page).any { it.tag == "guide_step_counter" || it.tag == "guide_pair_phone" })
                assertFalse(labels(page).contains(page.getString(R.string.guide_usb_title)))
            }
            val developerOn = DeveloperOptionsControl.developerEnabled(page)
            click(page, R.string.next)
            ins.runOnMainSync {
                val expectedTitle = when {
                    !supportsWireless -> R.string.guide_get_app_title
                    developerOn && DeveloperOptionsControl.wirelessEnabled(page) -> R.string.guide_pair_title
                    developerOn -> R.string.guide_wireless_title
                    else -> R.string.guide_dev_title
                }
                assertTrue(labels(page).contains(page.getString(expectedTitle)))
                assertFalse(all(page).any { it.tag == "guide_choose_computer" })
                val footer = byTag(page, "setup_navigation")
                assertFalse(views(byTag(page, "setup_pages")).contains(footer))
            }
        } finally { finish(page) }
    }

    @Test fun phoneSelectionAndBackSurviveRecreationWithoutStartingPairing() = preservingPreferences {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 30)
        assumeFalse("Use an inactive test installation", LocalActivationState.busy)
        assumeFalse(WorkerConnection.ready)
        UiPrefs.setLanguage(context, "en"); UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
        var page: Activity? = launch(LocalActivationActivity::class.java)
        try {
            ins.runOnMainSync {
                assertTrue(byTag(page!!, "guide_choose_computer").isSelected)
                val phoneCard = byTag(page!!, "guide_choose_phone")
                assertTrue(phoneCard.contentDescription.contains(page!!.getString(R.string.guide_recommended)))
                phoneCard.performClick()
            }
            val developerOn = DeveloperOptionsControl.developerEnabled(context)
            val goesDirectlyToPair = developerOn && DeveloperOptionsControl.wirelessEnabled(context)
            click(page!!, R.string.next)
            if (!developerOn) click(page!!, R.string.next)
            page = recreated(page!!)
            ins.runOnMainSync {
                assertEquals(page!!.getString(R.string.guide_progress, if (goesDirectlyToPair) 4 else 3, 4),
                    (byTag(page!!, "guide_step_counter") as TextView).text.toString())
                assertEquals(goesDirectlyToPair, all(page!!).any { it.tag == "guide_pair_phone" })
                if (!goesDirectlyToPair) assertTrue(labels(page!!).contains(page!!.getString(R.string.guide_wireless_title)))
                assertFalse(LocalActivationState.busy)
            }
            if (goesDirectlyToPair) click(page!!, R.string.back)
            click(page!!, R.string.back)
            ins.runOnMainSync { assertTrue(labels(page!!).contains(page!!.getString(R.string.guide_dev_title))) }
            click(page!!, R.string.back)
            ins.runOnMainSync {
                assertTrue(byTag(page!!, "guide_choose_phone").isSelected)
                assertEquals(page!!.getString(R.string.guide_progress,1,4),(byTag(page!!,"guide_step_counter") as TextView).text.toString())
                assertFalse(LocalActivationState.busy)
            }
        } finally { finish(page) }
    }

    @Test fun pairingGuideOffersManualPairingOnly() = preservingPreferences {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 30)
        assumeFalse(WorkerConnection.ready)
        assumeFalse(LocalActivationState.busy)
        val page = launch(LocalActivationActivity::class.java)
        try {
            ins.runOnMainSync {
                var pairCalls = 0
                val saved = Bundle().apply {
                    putInt("guide_method", WorkerGuide.PHONE)
                    putInt("guide_step", WorkerGuide.PHONE_PAIR)
                }
                val guide = WorkerGuide.Controller(page, saved, pair = { pairCalls++ },
                    cancelPair = {}, changed = {})
                val controls = views(guide.view)
                assertEquals(page.getString(R.string.watch_phone_tutorial),
                    (controls.single { it.tag == "guide_phone_video" } as TextView).text.toString())
                assertTrue(controls.single { it.tag == "guide_pair_phone" }.performClick())
                assertFalse(controls.filterIsInstance<android.widget.TextView>().any {
                    it.text == page.getString(R.string.local_already_paired) || it.text == page.getString(R.string.local_manual_port)
                })
                assertEquals(1, pairCalls)
                assertFalse(controls.any { it.tag == "guide_pair_auto" || it.tag == "guide_pair_reader" })
                assertFalse(LocalActivationState.busy)
            }
        } finally { finish(page) }
    }

    @Test fun activationCannotAdvanceBeforeAnActualWorkerConnection() = preservingPreferences {
        assumeFalse("This check must not disconnect an active worker", WorkerConnection.ready)
        UiPrefs.setLanguage(context, "en")
        val page = launch(LocalActivationActivity::class.java)
        try {
            ins.runOnMainSync {
                var pairCalls = 0
                val saved = Bundle().apply { putInt("guide_method", WorkerGuide.WINDOWS); putInt("guide_step", 3) }
                val guide = WorkerGuide.Controller(page, saved, pair = { pairCalls++ }, cancelPair = {}, changed = {})
                assertFalse(guide.canNext)
                assertFalse(guide.next())
                assertEquals(3, guide.step)
                assertEquals(0, pairCalls)
                assertTrue(guide.back())
                assertEquals(1, guide.step)
                assertTrue(guide.canNext)
            }
        } finally { finish(page) }
    }

    @Test fun finalSummariesExplainStatusAndContainNoCleanupStep() = preservingPreferences {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 30)
        assumeFalse(WorkerConnection.ready)
        val page=launch(LocalActivationActivity::class.java)
        val binder = Binder()
        try {ins.runOnMainSync {
            val guide = WorkerGuide.Controller(page, Bundle().apply {
                putInt("guide_method", WorkerGuide.PHONE)
                putInt("guide_step", WorkerGuide.PHONE_PAIR)
            }, pair = {}, cancelPair = {}, changed = {})
            assertFalse(guide.canNext)
            WorkerConnection.attach(Bundle().apply {
                putBinder("worker", binder)
                putInt("protocol", WorkerProtocol.VERSION)
                putInt("version", BuildConfig.VERSION_CODE)
                putInt("pid", 12345)
            })
            guide.refresh()
            val all = views(guide.view)
            assertEquals(WorkerGuide.PHONE_PAIR, guide.step)
            for (index in listOf(ActivationStatus.DEVELOPER, ActivationStatus.WIRELESS, ActivationStatus.WORKER)) {
                assertEquals(1, all.count { it.tag == "activation_status_$index" })
            }
            assertFalse(all.any { it.tag?.toString()?.startsWith("activation_status_detail_") == true })
            val labels = all.filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue(page.getString(R.string.guide_phone_ready_title) in labels)
            assertFalse(all.any { it.tag == "guide_phone_video" })
            for (id in listOf(R.string.ready_start, R.string.ready_start_body, R.string.ready_reconnect,
                R.string.ready_reconnect_body, R.string.shortcut_optional_title, R.string.shortcut_optional_detail,
                R.string.dev_add_tile)) assertFalse(page.getString(id) in labels)
            assertFalse(all.filterIsInstance<TextView>().any { it.text.toString() == page.getString(R.string.ready_start_usb_body) })
            assertFalse(all.any { it.tag == "guide_pair_phone" })
            assertTrue(guide.canNext)
        }} finally {ins.runOnMainSync { WorkerConnection.clear(binder) }; finish(page)}
    }

    @Test fun computerActivationCardsAreNumberedInOrder() = preservingPreferences {
        assumeFalse(WorkerConnection.ready)
        UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
        val headings = listOf(R.string.guide_connect_title, R.string.route_open_computer,
            R.string.route_phone, R.string.route_activate)
        for (language in listOf("en", "ar")) {
            UiPrefs.setLanguage(context, language)
            val page = launch(LocalActivationActivity::class.java, startStep = 3)
            try {
                ins.runOnMainSync {
                    val text = labels(page)
                    assertEquals(1, text.count { it == page.getString(R.string.status_activation_needed) })
                    assertFalse(all(page).any { it.tag == "activation_status_detail_2" })
                    val positions = headings.mapIndexed { index, heading ->
                        text.indexOf(page.getString(R.string.guide_numbered_step, index + 1, page.getString(heading)))
                    }
                    assertTrue("A numbered PC activation card is missing in $language", positions.all { it >= 0 })
                    assertEquals(positions.sorted(), positions)
                }
                if (InstrumentationRegistry.getArguments().getString("captureGuidedActivation") == "true") {
                    val screenshot = requireNotNull(ins.uiAutomation.takeScreenshot())
                    File(context.getExternalFilesDir("guided-activation-qa"), "$language-numbered-pc.png").outputStream().use {
                        screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    screenshot.recycle()
                }
            } finally { finish(page) }
        }
    }

    @Test fun computerConnectionScreensDoNotOfferDeveloperShutdown() = preservingPreferences {
        assumeFalse(WorkerConnection.ready)
        assumeTrue("Use an emulator with Developer options and the PC shortcut permission",
            DeveloperOptionsControl.available(context) && DeveloperOptionsControl.developerEnabled(context))
        UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
        val settings = launch(SettingsActivity::class.java)
        try {
            ins.runOnMainSync {
                assertTrue(byTag(settings, "settings_audio_worker").isClickable)
                assertFalse(all(settings).any { it.tag == "settings_developer_off" })
            }
        } finally { finish(settings) }
        val page = launch(LocalActivationActivity::class.java, startStep = 3)
        val binder = Binder()
        try {
            ins.runOnMainSync {
                WorkerConnection.attach(Bundle().apply {
                    putBinder("worker", binder)
                    putInt("protocol", WorkerProtocol.VERSION)
                    putInt("version", BuildConfig.VERSION_CODE)
                    putInt("pid", 12345)
                })
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                assertTrue(labels(page).contains(page.getString(R.string.ready_start)))
                assertTrue(labels(page).contains(page.getString(R.string.dev_turn_off_note)))
                assertFalse(all(page).any { it.tag == "guide_developer_off" })
            }
        } finally {
            ins.runOnMainSync { WorkerConnection.clear(binder) }
            finish(page)
        }
    }

    @Test fun desktopLaunchResumesTheOpenGuideWithoutResettingItsStep() = preservingPreferences {
        UiPrefs.setLanguage(context,"en"); UiPrefs.setActivationMethod(context,WorkerGuide.WINDOWS)
        // First setup must still be open for the launcher to return to it.
        context.getSharedPreferences("cleanwave_ui",Context.MODE_PRIVATE).edit().putBoolean("sukut_setup_v1",false).commit()
        val page=launch(SetupActivity::class.java, 3)
        try {
            click(page,R.string.next);click(page,R.string.next)
            // PC setup skips Developer options and USB debugging when already enabled.
            val expected = when {
                DeveloperOptionsControl.readyForUsb(page) -> 5
                DeveloperOptionsControl.developerEnabled(page) -> 4
                else -> 3
            }
            ins.runOnMainSync { context.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            ins.waitForIdleSync();SystemClock.sleep(1200)
            ins.runOnMainSync {
                val resumed=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                assertTrue(resumed.contains(page))
                assertEquals(page.getString(R.string.setup_activation_progress,3,(0..9).count { i -> all(page).any { it.tag == "setup_progress_$i" } },expected,5),(byTag(page,"setup_step_counter") as TextView).text.toString())
                val segments=byTag(page,"setup_progress_2") as ViewGroup
                assertEquals(5,segments.childCount)
                assertEquals(expected,(0 until segments.childCount).count {segments.getChildAt(it).isSelected})
            }
        } finally {finish(page)}
    }
    @Test fun finishingSetupRemovesItsHistoryBehindHome() = preservingPreferences {
        val prefs=context.getSharedPreferences("cleanwave_ui",Context.MODE_PRIVATE)
        val had=prefs.contains("sukut_setup_v1");val previous=UiPrefs.setupCompleted(context)
        val asked="quick_tile_prompted_v1";val state=context.getSharedPreferences("cleanwave_state",Context.MODE_PRIVATE)
        val before=if(state.contains(asked))state.getBoolean(asked,false) else null
        state.edit().putBoolean(asked,false).commit()
        val page=launch(SetupActivity::class.java,9) // Opens the last page.
        var home:Activity?=null
        try {
            click(page,R.string.finish_setup)
            assertTrue("Home must not ask about toggles again",state.getBoolean(asked,false))
            ins.waitForIdleSync();SystemClock.sleep(250)
            ins.runOnMainSync {
                val monitor=ActivityLifecycleMonitorRegistry.getInstance()
                home=monitor.getActivitiesInStage(Stage.RESUMED).first {it is MainActivity}
                assertTrue(home!!.isTaskRoot)
                for(stage in listOf(Stage.CREATED,Stage.STARTED,Stage.RESUMED,Stage.PAUSED,Stage.STOPPED))
                    assertFalse(monitor.getActivitiesInStage(stage).any {!it.isFinishing && (it is SetupActivity || it is LocalActivationActivity)})
            }
        } finally {
            finish(home)
            if(before==null)state.edit().remove(asked).commit() else state.edit().putBoolean(asked,before).commit()
            if(had)prefs.edit().putBoolean("sukut_setup_v1",previous).commit() else prefs.edit().remove("sukut_setup_v1").commit()
        }
    }

    @Test fun anAppUidCannotAcknowledgeComputerProvisioning() {
        // Calling directly tests the provider's independent shell-UID guard too,
        // rather than relying only on the manifest's DUMP permission.
        val provider = WorkerProvider()
        try {
            provider.call("computer-setup", null, null)
            fail("The app UID must not be accepted as a computer ADB shell")
        } catch (expected: SecurityException) {
            assertTrue(expected.message.orEmpty().contains("ADB shell"))
        }
    }

    @Test fun legacyCleanupOfferAndWorkerEventsNeverRedirectHome() = preservingPreferences {
        assumeFalse(WorkerConnection.ready);assumeFalse(LocalActivationState.busy)
        val prefs=context.getSharedPreferences("cleanwave_ui",Context.MODE_PRIVATE)
        val had=prefs.contains("sukut_setup_v1");val previous=UiPrefs.setupCompleted(context)
        UiPrefs.finishSetup(context)
        context.getSharedPreferences("computer_activation",Context.MODE_PRIVATE).edit().putBoolean("offer_cleanup",true).commit()
        val page=launch(MainActivity::class.java);val fake=Binder()
        try {
            ins.runOnMainSync {WorkerConnection.attach(Bundle().apply {putBinder("worker",fake);putInt("protocol",WorkerProtocol.VERSION);putInt("version",BuildConfig.VERSION_CODE);putInt("pid",12345)})}
            ins.waitForIdleSync();SystemClock.sleep(300)
            ins.runOnMainSync {
                assertTrue(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(page))
                WorkerConnection.clear(fake)
            }
            ins.waitForIdleSync();SystemClock.sleep(300)
            ins.runOnMainSync {
                assertTrue(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(page))
            }
        } finally {
            ins.runOnMainSync {WorkerConnection.clear(fake)};finish(page)
            DeveloperOptionsControl.dismissCleanup(context)
            if(had)prefs.edit().putBoolean("sukut_setup_v1",previous).commit() else prefs.edit().remove("sukut_setup_v1").commit()
        }
    }
    @Test fun compactRecoveryDoesNotStartTheTutorialOrChangeDebugging() = preservingPreferences {
        assumeFalse(LocalActivationState.busy);assumeFalse(WorkerConnection.ready)
        ins.runOnMainSync {LocalActivationState.update(R.string.local_ready,false)} // A past success must not mask a lost worker.
        UiPrefs.setActivationMethod(context,WorkerGuide.WINDOWS)
        fun settings()=listOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,Settings.Global.ADB_ENABLED,"adb_wifi_enabled").map {Settings.Global.getString(context.contentResolver,it)}
        val original=settings();val page=launch(ReactivationActivity::class.java)
        try {ins.runOnMainSync {
            assertFalse(all(page).any {it.tag=="guide_windows" || it.tag=="guide_step_counter"})
            assertTrue(labels(page).contains(page.getString(R.string.show_activation_guide)))
            assertFalse(LocalActivationState.busy);assertEquals(original,settings())
            assertFalse(all(page).any {it.tag=="recovery_ready_card"});assertTrue(byTag(page,"recovery_back").width<=52*context.resources.displayMetrics.density)
        }} finally {finish(page);ins.runOnMainSync {LocalActivationState.update(0,false)}}
    }

    @Test fun wifiWaitOffersOnlyWifi() = preservingPreferences {
        assumeFalse(DeveloperOptionsControl.wifiConnected(context))
        assumeFalse(WorkerConnection.ready || LocalActivationState.busy)
        UiPrefs.setActivationMethod(context, WorkerGuide.PHONE)
        val page = launch(ReactivationActivity::class.java)
        try {
            ins.runOnMainSync {
                assertTrue(byTag(page, "recovery_open_wifi").isShown)
                assertFalse(all(page).any { it.tag in listOf("recovery_retry", "recovery_guide", "guide_pair_phone") })
            }
        } finally { finish(page) }
    }

    /** Start with Wi-Fi off on a dedicated emulator. The host restores Wi-Fi during this check. */
    @Test fun wifiReturnAdvancesWithoutRetry() = preservingPreferences {
        assumeTrue(InstrumentationRegistry.getArguments().getString("phase") == "wifi")
        assumeFalse(DeveloperOptionsControl.wifiConnected(context))
        assumeFalse(WorkerConnection.ready || LocalActivationState.busy)
        UiPrefs.setActivationMethod(context, WorkerGuide.PHONE)
        val page = launch(ReactivationActivity::class.java)
        try {
            ins.runOnMainSync { assertTrue(byTag(page,"recovery_open_wifi").isShown) }
            android.util.Log.i("SukutRecoveryTest", "waiting for Wi-Fi")
            val deadline = SystemClock.elapsedRealtime() + 45000
            var advanced = false
            while (!advanced && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(250)
                ins.runOnMainSync {
                    advanced = page.isFinishing || page.isDestroyed || all(page).any { it.isShown && it.tag in listOf(
                        "recovery_developer", "recovery_transport", "recovery_auto", "recovery_ready_card") }
                }
            }
            assertTrue(advanced)
        } finally { finish(page) }
    }

    @Test fun workerFailureDoesNotSuggestPairing() = preservingPreferences {
        org.junit.Assume.assumeTrue("Phone activation needs Android 11", android.os.Build.VERSION.SDK_INT >= 30)
        assumeTrue(DeveloperOptionsControl.wifiConnected(context))
        assumeFalse(WorkerConnection.ready || LocalActivationState.busy)
        UiPrefs.setActivationMethod(context, WorkerGuide.PHONE)
        val page = launch(ReactivationActivity::class.java)
        try {
            ins.runOnMainSync {
                LocalActivationState.update(R.string.local_searching, true)
                LocalActivationState.update(R.string.reconnect_worker, false)
                assertTrue(labels(page).contains(page.getString(R.string.reconnect_worker)))
                assertTrue(byTag(page, "recovery_retry").isEnabled)
                assertFalse(all(page).any { it.tag == "recovery_manual" })
            }
        } finally { finish(page); ins.runOnMainSync { LocalActivationState.update(0,false) } }
    }

    @Test fun stepBarStaysInPlaceWhileTheStepsSlide() = preservingPreferences {
        UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
        val page = launch(LocalActivationActivity::class.java)
        try {
            ins.runOnMainSync {
                val header = byTag(page, "guide_header")
                val before = IntArray(2).also(header::getLocationOnScreen)
                val counter = (byTag(page, "guide_step_counter") as TextView).text.toString()
                all(page).filterIsInstance<TextView>().first { it.isShown && it.text.toString() == page.getString(R.string.next) }.performClick()
                assertNotEquals(counter, (byTag(page, "guide_step_counter") as TextView).text.toString())
                // The steps move inside their own frame; the bar is outside every moving view.
                var parent: android.view.ViewParent? = header.parent
                while (parent is View) { assertFalse(parent is android.widget.ScrollView); assertEquals(0f, parent.translationX); parent = parent.parent }
                assertArrayEquals(before, IntArray(2).also(header::getLocationOnScreen))
                assertEquals(1, all(page).count { it.tag == "guide_header" })
            }
        } finally { finish(page) }
    }

    @Test fun removedPairingOffersPairingInsteadOfOnlyRetry() = preservingPreferences {
        org.junit.Assume.assumeTrue("Phone activation needs Android 11", android.os.Build.VERSION.SDK_INT >= 30)
        assumeFalse(WorkerConnection.ready || LocalActivationState.busy)
        assumeTrue(DeveloperOptionsControl.wifiConnected(context))
        UiPrefs.setActivationMethod(context, WorkerGuide.PHONE); context.getSharedPreferences("cleanwave_ui", Context.MODE_PRIVATE).edit().putBoolean("sukut_setup_v1", true).putBoolean("welcome_061_seen", true).commit()
        // Android's own question about adding the toggle would cover Home.
        context.getSharedPreferences("cleanwave_state", Context.MODE_PRIVATE).edit().putBoolean("quick_tile_prompted_v1", true).commit()
        val monitor = ins.addMonitor(ReactivationActivity::class.java.name, null, false)
        var home: Activity? = null; var page: Activity? = null
        val wasLost = PairingLost.get(context)
        try {
            // Already offered: nothing may happen until the pairing is found missing again.
            PairingLost.set(context, true); PairingLost.offered()
            home = launch(MainActivity::class.java)
            ins.runOnMainSync {
                PairingLost.set(context, true)
                LocalActivationState.update(R.string.reconnect_pair, false)
            }
            // Home opens the pairing page by itself.
            page = requireNotNull(ins.waitForMonitorWithTimeout(monitor, 5000)); SystemClock.sleep(500)
            ins.runOnMainSync {
                assertFalse("Offered once", PairingLost.offer(context))
                assertTrue(labels(page!!).contains(page!!.getString(R.string.pair_again_title)))
                assertEquals(page!!.getString(R.string.local_pair_button), (byTag(page!!, "recovery_manual") as TextView).text.toString())
                assertTrue(byTag(page!!, "recovery_retry").isShown)
            }
            // Back on Home it is not offered twice, and opening Sukut afresh offers it again.
            // Waiting for a monitor removes it, so each check adds its own.
            val again = ins.addMonitor(ReactivationActivity::class.java.name, null, false)
            finish(page); page = null
            assertNull("Offered again without a reason", ins.waitForMonitorWithTimeout(again, 1500))
            home?.let(::finish); PairingLost.set(context, true); SystemClock.sleep(600)
            val fresh = ins.addMonitor(ReactivationActivity::class.java.name, null, false)
            home = launch(MainActivity::class.java)
            page = requireNotNull(ins.waitForMonitorWithTimeout(fresh, 8000))
            // Nothing retries in the background while only pairing can help.
            ins.runOnMainSync { (context.applicationContext as SukutApplication).recovery.request() }
            SystemClock.sleep(700)
            assertFalse(LocalActivationState.busy)
        } finally {
            ins.removeMonitor(monitor); page?.let(::finish); home?.let(::finish)
            ins.runOnMainSync { PairingLost.set(context, wasLost); LocalActivationState.update(0, false) }
        }
    }

    @Test fun automaticFailureShowsRetryAndOpensTheRemainingWirelessStep() = preservingPreferences {
        assumeFalse(WorkerConnection.ready)
        assumeFalse(LocalActivationState.busy)
        assumeTrue(DeveloperOptionsControl.wifiConnected(context))
        assumeTrue(DeveloperOptionsControl.developerEnabled(context))
        UiPrefs.setActivationMethod(context, WorkerGuide.PHONE)
        val originalMessage = LocalActivationState.message
        // Opened the way Home and the notification open it after a failed background attempt.
        val recovery = ins.startActivitySync(Intent(context, ReactivationActivity::class.java)
            .putExtra("recovery_failure", R.string.reconnect_tls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ins.waitForIdleSync(); SystemClock.sleep(350)
        val monitor = ins.addMonitor(LocalActivationActivity::class.java.name, null, false)
        var guide: Activity? = null
        try {
            ins.runOnMainSync {
                assertTrue(byTag(recovery, "recovery_auto_failed").isShown)
                assertTrue(byTag(recovery, "recovery_retry").isEnabled)
                assertTrue(labels(recovery).contains(recovery.getString(R.string.reconnect_tls)))
                assertFalse(all(recovery).any { it.tag == "activation_status_pills" })
                assertTrue(byTag(recovery, "recovery_manual").performClick())
            }
            guide = requireNotNull(ins.waitForMonitorWithTimeout(monitor, 4000))
            ins.waitForIdleSync()
            val page = guide
            ins.runOnMainSync {
                val tag = if (DeveloperOptionsControl.wirelessEnabled(context)) "guide_pair_phone" else "guide_open_wireless"
                assertTrue(byTag(page, tag).isShown)
                assertFalse(all(page).any { it.tag == "guide_choose_phone" })
                assertFalse(LocalActivationState.busy)
            }
        } finally {
            ins.removeMonitor(monitor)
            finish(guide)
            finish(recovery)
            ins.runOnMainSync { LocalActivationState.update(originalMessage, false) }
        }
    }

    @Test fun liveWorkerReadyRemovesRecoveryHelpAndCloses() = preservingPreferences {
        assumeFalse(WorkerConnection.ready);assumeFalse(LocalActivationState.busy)
        UiPrefs.setActivationMethod(context,WorkerGuide.WINDOWS)
        val page=launch(ReactivationActivity::class.java);val binder=Binder()
        try {
            ins.runOnMainSync {WorkerConnection.attach(Bundle().apply {putBinder("worker",binder);putInt("protocol",WorkerProtocol.VERSION);putInt("version",BuildConfig.VERSION_CODE);putInt("pid",12345)})}
            ins.waitForIdleSync();SystemClock.sleep(150)
            ins.runOnMainSync {
                assertFalse(all(page).any {it.tag=="recovery_guide" || it.tag=="reactivation_start" || it.tag=="activation_status_pills"})
                assertTrue("Recovery returns to Sukut by itself once the worker is ready",page.isFinishing)
            }
        } finally {ins.runOnMainSync {WorkerConnection.clear(binder)};finish(page)}
    }
    @Test fun missingComputerPermissionCannotChangeAnyDebuggingSetting() {
        val denied = object : ContextWrapper(context) {
            override fun checkSelfPermission(permission: String): Int = if (permission == Manifest.permission.WRITE_SECURE_SETTINGS)
                PackageManager.PERMISSION_DENIED else super.checkSelfPermission(permission)
        }
        fun settings() = listOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, Settings.Global.ADB_ENABLED, "adb_wifi_enabled")
            .map { Settings.Global.getString(context.contentResolver, it) }
        val original = settings()
        assertFalse(DeveloperOptionsControl.setEnabled(denied, true))
        assertFalse(DeveloperOptionsControl.setEnabled(denied, false))
        assertEquals(original, settings())
    }

    @Test fun englishAndArabicKeepEnlargedTextScrollableAndNavigationVisible() = preservingPreferences {
        assumeFalse("Use an inactive test installation", LocalActivationState.busy)
        for (language in listOf("en", "ar")) {
            UiPrefs.setLanguage(context, language); UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
            val page = launch(SetupActivity::class.java, 3)
            try {
                ins.runOnMainSync {
                    // Exercise wrapping with enlarged labels without changing the
                    // device-wide font setting or the user's Android preferences.
                    all(page).filterIsInstance<TextView>().forEach { it.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, it.textSize * 1.6f) }
                    page.window.decorView.requestLayout()
                }
                ins.waitForIdleSync(); SystemClock.sleep(250)
                ins.runOnMainSync {
                    val footer = byTag(page, "setup_navigation")
                    val visible = Rect()
                    assertTrue(footer.getGlobalVisibleRect(visible))
                    assertTrue(visible.height() > 0)
                    val next = views(footer).filterIsInstance<TextView>().first { it.text.toString() == page.getString(R.string.next) }
                    assertTrue(next.getGlobalVisibleRect(Rect()))
                    assertTrue(next.isEnabled)
                    val text = all(page).filterIsInstance<TextView>().first { it.text.toString() == page.getString(R.string.guide_computer_benefit) }
                    assertEquals(if (language == "ar") View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR, text.textDirection)
                    assertNotNull(text.layout)
                    assertTrue(text.height >= text.layout.height + text.compoundPaddingTop + text.compoundPaddingBottom)
                    assertFalse(views(byTag(page, "setup_pages")).contains(footer))
                }
            } finally { finish(page) }
        }
    }

    @Test fun capturePolishedPhoneStepsWhenRequested() = preservingPreferences {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureGuidedActivation")=="true")
        assumeFalse(WorkerConnection.ready)
        for(language in listOf("en","ar")) {
            UiPrefs.setLanguage(context,language);UiPrefs.setActivationMethod(context,WorkerGuide.PHONE)
            val page=launch(LocalActivationActivity::class.java, startStep = WorkerGuide.PHONE_PAIR);val binder=Binder()
            fun capture(name:String) {
                ins.waitForIdleSync();SystemClock.sleep(300)
                val bitmap=requireNotNull(ins.uiAutomation.takeScreenshot())
                File(context.getExternalFilesDir("guided-activation-qa"),"$language-$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
            }
            try {
                ins.runOnMainSync {
                    val photo=byTag(page,"guide_picture_notification")
                    assertTrue((photo.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin>=12*context.resources.displayMetrics.density)
                }
                capture("pair")
                // Next waits for a real worker on the Pair page.
                ins.runOnMainSync {WorkerConnection.attach(Bundle().apply {putBinder("worker",binder);putInt("protocol",WorkerProtocol.VERSION);putInt("version",BuildConfig.VERSION_CODE);putInt("pid",12345)})}
                ins.waitForIdleSync();SystemClock.sleep(300);capture("phone-ready")
            } finally {ins.runOnMainSync {WorkerConnection.clear(binder)};finish(page)}
        }
    }

    @Test fun captureGuidedSetupScreensWhenExplicitlyRequested() = preservingPreferences {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureGuidedActivation") == "true")
        assumeFalse(LocalActivationState.busy)
        for (language in listOf("en", "ar")) {
            UiPrefs.setLanguage(context, language); UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
            val page = launch(SetupActivity::class.java, 3)
            fun capture(name: String) {
                ins.waitForIdleSync(); SystemClock.sleep(250)
                val screenshot = requireNotNull(ins.uiAutomation.takeScreenshot())
                File(context.getExternalFilesDir("guided-activation-qa"), "$language-$name.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
            }
            try {
                capture("choose")
                click(page, R.string.next); capture("get-app")
                click(page, R.string.next)
                if (!DeveloperOptionsControl.developerEnabled(page)) {
                    capture("developer")
                    click(page, R.string.next)
                }
                if (!DeveloperOptionsControl.readyForUsb(page)) {
                    capture("usb")
                    click(page, R.string.next)
                }
                capture("activate")
            } finally { finish(page) }
        }
    }
}
