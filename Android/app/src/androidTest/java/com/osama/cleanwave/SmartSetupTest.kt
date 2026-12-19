package com.osama.cleanwave

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

class SmartSetupTest {
    @Test fun restoreSpeakerBufferAfterManualBluetoothThenSmart() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = ctx.getSharedPreferences("cleanwave_state", 0)
        val keys = listOf(CleanerPrefs.SMART, CleanerPrefs.BLUETOOTH_OUTPUT_KEY, CleanerPrefs.LOW_CPU_MODE,
            "bluetooth_previous_buffering", "bluetooth_previous_effects", "bluetooth_previous_custom",
            "buffering", "effects_compatibility", "engine_performance_custom", "overload_tip", "recovery_until")
        val saved = prefs.all
        CleanerPrefs.reconcileRuntimeState(ctx)
        check(!CleanerService.isAlive && !CleanerPrefs.isEnabled(ctx))
        try {
            val edit = prefs.edit()
            keys.forEach { edit.remove(it) }
            edit.putBoolean(CleanerPrefs.SMART, false).putInt("buffering", 3).putBoolean("effects_compatibility", false).commit()
            CleanerPrefs.observeOutputRoute(ctx, 7, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            check(CleanerPrefs.buffering(ctx) == 1)
            prefs.edit().putBoolean(CleanerPrefs.SMART, true).putBoolean("effects_compatibility", true).commit()
            check(!CleanerPrefs.observeOutputRoute(ctx, 8, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
            check(CleanerPrefs.observeOutputRoute(ctx, 9, android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
            check(CleanerPrefs.buffering(ctx) == 3 && !CleanerPrefs.effectsCompatibility(ctx))
            for (auto in listOf(true,false)) {
                prefs.edit().putBoolean(CleanerPrefs.SMART,auto).putBoolean(CleanerPrefs.LOW_CPU_MODE,!auto).commit()
                check(CleanerPrefs.observeOutputRoute(ctx,10,android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
                check(CleanerPrefs.effectsCompatibility(ctx) && CleanerPrefs.buffering(ctx)==3)
                check(!CleanerPrefs.observeOutputRoute(ctx,10,android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
                check(CleanerPrefs.observeOutputRoute(ctx,11,android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
                check(!CleanerPrefs.effectsCompatibility(ctx))
            }
            check(!CleanerPrefs.bluetoothOutput(ctx))
        } finally {
            val edit = prefs.edit()
            for (key in keys) when (val old = saved[key]) {
                is Boolean -> edit.putBoolean(key, old)
                is Int -> edit.putInt(key, old)
                is Long -> edit.putLong(key, old)
                is String -> edit.putString(key, old)
                else -> edit.remove(key)
            }
            edit.commit()
        }
    }

    /** Needs an activated Sukut that is off. */
    @Test fun aNewActivationCalibratesAgainWithoutDelayingAStart() {
        val ins = InstrumentationRegistry.getInstrumentation(); val ctx = ins.targetContext
        val state = ctx.getSharedPreferences("cleanwave_state", android.content.Context.MODE_PRIVATE)
        val until = SystemClock.elapsedRealtime() + 4000
        while (!WorkerConnection.ready && SystemClock.elapsedRealtime() < until) SystemClock.sleep(100)
        org.junit.Assume.assumeTrue(WorkerConnection.ready && !CleanerService.isAlive && CleanerPrefs.smart(ctx) && !CleanerPrefs.isEnabled(ctx))
        CleanerPrefs.storeCalibration(ctx, CleanerPrefs.startingBuffer(ctx))
        state.edit().putInt(DeviceCalibration.WORKER, -1).commit()
        val page = ins.openQaScreen(Intent(ctx, SetupActivity::class.java).putExtra("page", 2)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            fun wait(limit: Long, done: () -> Boolean): Long {
                val start = SystemClock.elapsedRealtime()
                while (!done() && SystemClock.elapsedRealtime() - start < limit) SystemClock.sleep(5)
                check(done()) { "Timed out" }; return SystemClock.elapsedRealtime() - start
            }
            wait(5000) { DeviceCalibration.running }
            val took = wait(20000) { !DeviceCalibration.running }
            wait(1000) { state.getInt(DeviceCalibration.WORKER, 0) == WorkerConnection.workerPid }
            android.util.Log.i("SukutQA", "Recalibration took $took ms, buffer=${CleanerPrefs.startingBuffer(ctx)}")
            // The same activation is not measured twice.
            ins.runOnMainSync { DeviceCalibration.start(ctx) }; SystemClock.sleep(2500)
            check(!DeviceCalibration.running)
            // Turning Sukut on stops a measurement at once and keeps the last result.
            state.edit().putInt(DeviceCalibration.WORKER, -1).commit()
            ins.runOnMainSync { DeviceCalibration.start(ctx) }
            wait(5000) { DeviceCalibration.running }
            SystemClock.sleep(150)
            state.edit().putBoolean("enabled", true).commit()
            val stopped = wait(5000) { !DeviceCalibration.running }
            SystemClock.sleep(200)
            android.util.Log.i("SukutQA", "Stopped after $stopped ms")
            check(state.getInt(DeviceCalibration.WORKER, 0) == -1) { "An interrupted measurement was saved" }
        } finally {
            state.edit().putBoolean("enabled", false).commit()
            ins.runOnMainSync { page.finish() }
        }
    }

    @Test fun calibrationAndManualChoices() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val state = ctx.getSharedPreferences("cleanwave_state",0)
        val keys = listOf(CleanerPrefs.SMART, DeviceCalibration.RESULT,"buffering","effects_compatibility",CleanerPrefs.LOW_CPU_MODE,CleanerPrefs.CPU_LEVEL)
        val saved = state.all
        CleanerPrefs.reconcileRuntimeState(ctx)
        check(!CleanerService.isAlive && !CleanerPrefs.isEnabled(ctx))
        state.edit().remove(CleanerPrefs.SMART).remove(DeviceCalibration.RESULT).putInt("buffering",0)
            .putBoolean("effects_compatibility",true).putBoolean(CleanerPrefs.LOW_CPU_MODE,true)
            .putInt(CleanerPrefs.CPU_LEVEL,2).commit()
        val page=ins.openQaScreen(Intent(ctx,SetupActivity::class.java).putExtra("page",2)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val root=page.window.decorView
        try {
            val limit=SystemClock.elapsedRealtime()+30000
            while(!CleanerPrefs.calibrated(ctx) && SystemClock.elapsedRealtime()<limit) SystemClock.sleep(100)
            ins.waitForIdleSync()
            check(CleanerPrefs.calibrated(ctx)) {"No calibration"}
            val profile = CleanerPrefs.startingBuffer(ctx)
            check(profile in 1..3)
            android.util.Log.i("SukutQA","Calibrated buffer=$profile")
            ins.runOnMainSync {
                val toggle = root.findViewWithTag<SukutSwitch>("smart_switch")
                val effects = root.findViewWithTag<SukutSwitch>("phone_effects_switch")
                val manual = root.findViewWithTag<View>("manual_performance")
                check(toggle.isChecked && manual.visibility == View.GONE)
                check(effects.isShown && effects.isChecked)
                check(root.findViewWithTag<TextView>("calibration_status").text == page.getString(R.string.smart_ready))
                check(root.findViewWithTag<View>("calibrate_device") == null)
                toggle.performClick()
            }
            SystemClock.sleep(500)
            ins.runOnMainSync {
                val toggle = root.findViewWithTag<SukutSwitch>("smart_switch")
                val manual = root.findViewWithTag<View>("manual_performance")
                val effects = root.findViewWithTag<SukutSwitch>("phone_effects_switch")
                check(manual.height > 0 && manual.alpha == 1f)
                check(manual.isShown && CleanerPrefs.startingBuffer(ctx)==0)
                check(root.findViewWithTag<SegmentedChoice>("low_cpu_levels").selected==2)
                check(effects.isChecked)
                toggle.performClick()
            }
            SystemClock.sleep(500)
            ins.runOnMainSync {
                val manual = root.findViewWithTag<View>("manual_performance")
                val effects = root.findViewWithTag<SukutSwitch>("phone_effects_switch")
                check(!manual.isShown && effects.isChecked && CleanerPrefs.startingBuffer(ctx)==profile)
            }
        } finally {
            ins.runOnMainSync { page.finish() }
            val edit=state.edit()
            for(key in keys) when(val old=saved[key]) {
                is Boolean -> edit.putBoolean(key,old)
                is Int -> edit.putInt(key,old)
                else -> edit.remove(key)
            }
            edit.commit()
        }
    }
}
