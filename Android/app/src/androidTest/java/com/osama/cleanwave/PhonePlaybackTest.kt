package com.osama.cleanwave

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Plays quiet speech through Sukut on a personal phone. Opt in with -e phonePlayback true.
 * Unlike PlaybackStressTest it leaves brightness, battery state, volume and other apps alone.
 */
class PhonePlaybackTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val app = tools.targetContext

    @Test fun speechPlaysThroughTheServiceAndTurnsOffCleanly() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Needs phonePlayback=true", args.getString("phonePlayback") == "true")
        assumeTrue("Needs an activated Sukut", waitUntil(10_000) { WorkerConnection.ready })
        assertFalse("Sukut is already on", CleanerService.isAlive || CleanerPrefs.startPending(app))
        assertTrue("Media volume is zero", app.getSystemService(AudioManager::class.java)
            .getStreamVolume(AudioManager.STREAM_MUSIC) > 0)

        val worker = WorkerConnection.workerPid
        val source = CleanerPrefs.sourceApp(app)
        val buffering = CleanerPrefs.buffering(app)
        val speech = tools.context.assets.open("clean-speech-reference.wav").use { it.readBytes() }
        val bytes = LOOP_FRAMES * 4
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(bytes).build()
        val page = tools.startActivitySync(Intent(app, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            assertEquals(bytes, track.write(speech, speech.size - bytes, bytes))
            assertEquals(0, track.setLoopPoints(0, LOOP_FRAMES, -1))
            track.setVolume(.2f)
            tools.runOnMainSync {
                CleanerPrefs.setSourceApp(app, app.packageName)
                CleanerPrefs.setBuffering(app, args.getString("buffer")?.toInt() ?: buffering)
                PlaybackController.enable(app)
            }
            assertTrue("Did not turn on: ${CleanerPrefs.status(app)}",
                waitUntil(20_000) { CleanerPrefs.status(app) == "Active" })
            val generation = CleanerService.routeGeneration
            track.play()
            var packets = -1L
            // Amplification changes while playing must reach the engine without a restart.
            val louder = mapOf(3 to 20, 6 to 0)
            val amplified = listOf(CleanerPrefs.amplificationOn(app), CleanerPrefs.amplificationWithoutEffects(app))
            val level = CleanerPrefs.amplificationLevel(app)
            try {
            repeat(args.getString("seconds")?.toInt() ?: 30) { second ->
                louder[second]?.let { db -> tools.runOnMainSync { CleanerPrefs.setAmplification(app, on = db > 0, db = 20, withoutEffects = false) } }
                if (second == PAUSE_AT) track.pause()
                if (second == PAUSE_AT + 2) track.play()
                SystemClock.sleep(1000)
                val health = EngineHealth.parse(requireNotNull(WorkerConnection.api).healthSnapshot)
                val values = health.metrics.split("; ")
                    .associate { it.substringBefore("=") to it.substringAfter("=") }
                val now = values.getValue("packets").toLong()
                Log.i("SukutPhonePlayback", "s=$second packets=$now underruns=${values["output_underruns"]} " +
                    "fallback=${values["fallback_events"]} ms=${values["avg_ms"]} route=${values["route"]}")
                if (second in louder) assertEquals("Amplification", louder.getValue(second).toString(), values["amplification_db"])
                assertTrue("Stopped at $second: ${health.detail}", health.running)
                assertEquals("Worker restarted", worker, WorkerConnection.workerPid)
                assertTrue("Service restarted", CleanerService.isAlive && CleanerService.routeGeneration == generation)
                if (second !in PAUSE_AT - 1..PAUSE_AT + 4) assertTrue("No progress at $second", now > packets)
                packets = now
            }
            } finally { tools.runOnMainSync { CleanerPrefs.setAmplification(app, amplified[0], level, amplified[1]) } }
        } finally {
            track.release()
            tools.runOnMainSync { PlaybackController.disable(app) }
            val stopped = waitUntil(8_000) { !CleanerService.isAlive }
            tools.runOnMainSync {
                CleanerPrefs.setSourceApp(app, source)
                CleanerPrefs.setBuffering(app, buffering)
                page.finish()
            }
            assertTrue("Did not turn off", stopped)
        }
    }

    private fun waitUntil(limit: Long, done: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + limit
        while (!done()) {
            if (SystemClock.elapsedRealtime() > end) return false
            SystemClock.sleep(100)
        }
        return true
    }

    private companion object {
        const val LOOP_FRAMES = 480_000
        const val PAUSE_AT = 12
    }
}
