package com.osama.cleanwave

import android.content.Intent
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Interactive API 30 AVD check. The operator approves Android's prompts on each start. */
@RunWith(AndroidJUnit4::class)
class Android11SpeakerModeTest {
    @Test fun twoSessionsWithRealConsent() {
        assumeTrue(Build.VERSION.SDK_INT == 30 && Build.HARDWARE.startsWith("ranchu") &&
            InstrumentationRegistry.getArguments().getString("speakerConsent") == "interactive")
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val audio = ctx.getSystemService(AudioManager::class.java)
        val initial = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val call = audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
        check(initial > 0)
        val prefs = ctx.getSharedPreferences("cleanwave_ui", 0)
        val keys = listOf("sukut_setup_v1", "use_android11_playback")
        val before = prefs.all
        prefs.edit().putBoolean(keys[0], true).remove(keys[1]).apply()
        fun await(timeout: Long, predicate: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + timeout
            while (SystemClock.elapsedRealtime() < end && !predicate()) SystemClock.sleep(100)
            assertTrue("State=" + CleanerPrefs.status(ctx) + " " + CleanerPrefs.error(ctx), predicate())
        }
        var page: MainActivity? = null
        try {
            val home = ins.startActivitySync(Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            page = home
            await(15000) { home.hasWindowFocus() && WorkerConnection.ready }
            val power = requireNotNull(home.window.decorView.findViewWithTag<PowerButton>("power_button"))
            ins.runOnMainSync { power.performClick() }
            await(35000) { !CleanerService.isAlive && ErrorText.captureBlocked(CleanerPrefs.error(ctx)) }
            repeat(2) { cycle ->
                await(10000) { home.hasWindowFocus() && !CleanerService.isAlive }
                ins.runOnMainSync { power.performClick() }
                Log.i("SukutSpeakerQA", "Awaiting consent cycle=" + cycle)
                await(110000) { CleanerPrefs.status(ctx) == "Active" }
                assertTrue(audio.isStreamMute(AudioManager.STREAM_MUSIC))
                val sessionAction = requireNotNull(home.window.decorView.findViewWithTag<android.view.View>("home_audio_action"))
                ins.runOnMainSync { sessionAction.performClick() }
                await(10000) { CleanerPrefs.status(ctx) == CleanerService.PAUSED && !audio.isStreamMute(AudioManager.STREAM_MUSIC) }
                assertEquals(initial, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                ins.runOnMainSync { sessionAction.performClick() }
                await(20000) { CleanerPrefs.status(ctx) == "Active" && audio.isStreamMute(AudioManager.STREAM_MUSIC) }
                Log.i("SukutSpeakerQA", "Resumed without another approval cycle=" + cycle)
                val sample = MediaPlayer.create(ctx, R.raw.speaker_check)
                val probe = GapProbe()
                try {
                    ins.runOnMainSync { CleanerService.speakerProbe = probe }
                    sample.isLooping = true
                    sample.start()
                    await(25000) { probe.packets > 20 && probe.speakerSignal }
                    Log.i("SukutSpeakerQA", "Active cycle=" + cycle + " blocks=" + probe.packets)
                    SystemClock.sleep(4500)
                    assertEquals("Active", CleanerPrefs.status(ctx))
                } finally {
                    sample.release()
                    ins.runOnMainSync { CleanerService.speakerProbe = null }
                }
                ins.runOnMainSync { power.performClick() }
                await(10000) { !CleanerService.isAlive && !audio.isStreamMute(AudioManager.STREAM_MUSIC) }
                assertEquals(initial, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                assertEquals(call, audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL))
                Log.i("SukutSpeakerQA", "Restored volumes cycle=" + cycle)
            }
        } finally {
            ins.runOnMainSync {
                if (CleanerService.isAlive) PlaybackController.disable(ctx)
                page?.finish()
                val edit = prefs.edit()
                for (key in keys) {
                    val old = before[key] as? Boolean
                    if (old == null) edit.remove(key) else edit.putBoolean(key, old)
                }
                edit.apply()
            }
        }
    }
}
