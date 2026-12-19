package com.osama.cleanwave

import android.media.*
import android.os.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

/** Physical device QA only. No PC required during playback. */
class OfflinePowerTest {
    @Test fun observePower() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val args = InstrumentationRegistry.getArguments()
        val guided = args.getString("guided") == "true"
        val seconds = if (guided) 180 else (args.getString("seconds")?.toInt() ?: 40).coerceIn(10,180)
        fun plug() = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1) ?: -1
        val until = SystemClock.elapsedRealtime()+10000
        while (!WorkerConnection.ready && SystemClock.elapsedRealtime()<until) SystemClock.sleep(100)
        val api = requireNotNull(WorkerConnection.api)
        check(!api.isRunning)
        val report = java.io.File(requireNotNull(ctx.getExternalFilesDir(null)), "sukut-power-qa.txt")
        val guide = if (guided) PowerGuide(ins) else null
        if (guide != null && !guide.waitForStart()) return
        report.writeText("")
        val start = SystemClock.elapsedRealtime()
        var phase = 0
        var consecutive = 0
        var complete = false
        var stalled = 0
        var samples = 0
        fun sample(line: String) {
            report.appendText(line+"\n")
            android.util.Log.i("SukutPower",line)
        }
        val pid = WorkerConnection.workerPid
        val data = ins.context.assets.open("clean-speech-reference.wav").use { it.readBytes() }
        val bytes = 480000*4
        val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(bytes).build()
        try {
            check(track.write(data,data.size-bytes,bytes)==bytes)
            check(track.setLoopPoints(0,480000,-1)==0)
            track.setVolume(.1f)
            api.setSmartMode(true)
            api.setProcessingMode(CleanerPrefs.processingMode(ctx))
            api.setSourceMix(0,-100,-10)
            api.setPlaybackOptions(CleanerPrefs.startingBuffer(ctx),0,true,false,ctx.applicationInfo.uid)
            check(api.startPassthrough())
            track.play()
            var last = -1L
            for (i in 0 until seconds) {
                if (guide?.cancelled == true) break
                SystemClock.sleep(1000)
                val health = EngineHealth.parse(api.healthSnapshot)
                val m = health.metrics.split("; ").associate { it.substringBefore("=") to it.substringAfter("=") }
                val frames = m.getValue("rendered_frames").toLong()
                val fields = listOf("buffering","cpu_level","output_underruns","fallback_events","avg_ms","packets").joinToString(" ") { it+"="+m[it] }
                val power = plug()
                val alive = health.running && WorkerConnection.workerPid == pid
                if (frames <= last) stalled++
                samples++
                sample("i=$i plug=$power frames=$frames $fields elapsed_ms=${SystemClock.elapsedRealtime()-start} phase=$phase alive=$alive stalled=$stalled")
                if (guide != null) {
                    if (!alive) break
                    val usb = power == BatteryManager.BATTERY_PLUGGED_USB
                    when (phase) {
                        0 -> {
                            consecutive = if (usb) consecutive+1 else 0
                            if (consecutive >= 5) { phase=1; consecutive=0 }
                            guide.show(if (phase == 1) 1 else 0,5-consecutive)
                        }
                        1 -> if (power == 0) { phase=2; consecutive=0; guide.show(2,10) }
                        2 -> {
                            if (power != 0) { phase=1; consecutive=0; guide.show(1,0) }
                            else if (++consecutive >= 10) { phase=3; consecutive=0; guide.show(3,0) }
                            else guide.show(2,10-consecutive)
                        }
                        3 -> if (usb) { phase=4; consecutive=0; guide.show(4,10) }
                        4 -> {
                            if (!usb) { phase=3; consecutive=0; guide.show(3,0) }
                            else if (++consecutive >= 10) { complete=true; break }
                            else guide.show(4,10-consecutive)
                        }
                    }
                    last=frames
                    continue
                }
                check(health.running && WorkerConnection.workerPid==pid && frames>last)
                last=frames
            }
        } finally {
            track.release()
            api.stopProcessing()
        }
        if (guide != null) {
            sample("result=${if (complete) "cycle_observed" else "incomplete"} samples=$samples stalled=$stalled")
            guide.finish(complete)
        } else sample("completed $seconds")
    }
}

