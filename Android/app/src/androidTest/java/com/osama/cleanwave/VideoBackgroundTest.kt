package com.osama.cleanwave

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.SurfaceView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/** A real decoder and SurfaceView. The media session keeps playing after the task goes Home. */
class VideoBackgroundTest {
    @Test fun videoKeepsPlayingInBackground() {
        val ins = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("sukutAvd") == "true" &&
            Build.MODEL.contains("sdk", true))
        val ctx = ins.targetContext
        fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd))
        check(shell("getprop ro.kernel.qemu").bufferedReader().use { it.readText().trim() } == "1")
        val file = java.io.File.createTempFile("video-probe", ".mp4", ctx.cacheDir)
        val page = ins.startActivitySync(Intent(ctx, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val player = MediaPlayer()
        var started = false
        try {
            shell("cat /data/local/tmp/sukut-test-video.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            lateinit var surface: SurfaceView
            ins.runOnMainSync {
                surface = SurfaceView(page)
                page.setContentView(surface)
            }
            val deadline = SystemClock.elapsedRealtime()+10000
            while ((!surface.holder.surface.isValid || !WorkerConnection.ready) && SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(100)
            check(surface.holder.surface.isValid)
            val api = requireNotNull(WorkerConnection.api)
            check(!api.isRunning)
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            player.setSurface(surface.holder.surface)
            player.setDataSource(file.path)
            player.isLooping = true
            player.setVolume(.1f,.1f)
            player.prepare()
            check(player.videoWidth > 0)
            api.setSmartMode(true)
            api.setProcessingMode(CleanerPrefs.processingMode(ctx))
            api.setSourceMix(0,-100,-10)
            val buffer = InstrumentationRegistry.getArguments().getString("buffer")?.toInt() ?: 1
            require(buffer in 1..3)
            api.setPlaybackOptions(buffer,0,true,false,ctx.applicationInfo.uid)
            check(api.startPassthrough()) { api.status }
            started = true
            val pid = WorkerConnection.workerPid
            player.start()
            var last = -1L
            var time = -1
            val seconds = InstrumentationRegistry.getArguments().getString("videoSeconds")?.toInt() ?: 12
            require(seconds in 12..600)
            repeat(seconds) { i ->
                if (i == 4) {
                    player.setSurface(null)
                    ins.runOnMainSync { check(page.moveTaskToBack(true)) }
                }
                SystemClock.sleep(1000)
                if (i > 5) check(!page.hasWindowFocus())
                check(player.isPlaying && player.currentPosition != time)
                time = player.currentPosition
                val h = EngineHealth.parse(api.healthSnapshot)
                check(h.running && WorkerConnection.workerPid == pid)
                val m = h.metrics.split("; ").associate { it.substringBefore("=") to it.substringAfter("=") }
                val frames = m.getValue("rendered_frames").toLong()
                check(frames > last)
                last = frames
                android.util.Log.i("SukutVideo","i=$i pos=$time frames=$frames underruns=${m["output_underruns"]} fallback=${m["fallback_events"]} buffer=${m["buffering"]} cpu=${m["cpu_level"]} framesActive=${m["queue_frames"]}")
            }
        } finally {
            player.release()
            file.delete()
            ins.runOnMainSync { page.finish() }
            if (started) WorkerConnection.api?.stopProcessing()
        }
    }
}
