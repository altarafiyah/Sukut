package com.osama.cleanwave

import android.media.*
import android.os.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*

/** Disposable AVD only. Loop speech through the actual worker while exercising system controls. */
class PlaybackStressTest {
    @Test fun controlsDuringSpeech() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        Assume.assumeTrue(args.getString("sukutAvd")=="true" && Build.MODEL.contains("sdk",true))
        val ctx = ins.targetContext
        fun shell(cmd:String) = ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd))
            .bufferedReader().use { it.readText().trim() }
        check(shell("getprop ro.kernel.qemu")=="1")
        val old = shell("settings get system screen_brightness").toInt()
        val am=ctx.getSystemService(AudioManager::class.java)
        val original=am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val data=ins.context.assets.open("clean-speech-reference.wav").use { it.readBytes() }
        val bytes=480000*4
        val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(bytes).build()
        val deadline=SystemClock.elapsedRealtime()+10000
        while(!WorkerConnection.ready && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(100)
        val api=requireNotNull(WorkerConnection.api)
        check(!api.isRunning)
        val pid=WorkerConnection.workerPid
        val seconds=args.getString("seconds")?.toInt() ?: 50
        val service = args.getString("service") == "true"
        val oldSource = CleanerPrefs.sourceApp(ctx)
        val oldBuffer = CleanerPrefs.buffering(ctx)
        val oldEffects = CleanerPrefs.effectsCompatibility(ctx)
        var page: android.app.Activity? = null
        var generation = -1L
        check(!CleanerService.isAlive && !CleanerPrefs.startPending(ctx))
        try {
            check(track.write(data,data.size-bytes,bytes)==bytes)
            check(track.setLoopPoints(0,480000,-1)==0)
            track.setVolume(.12f)
            val buffer = args.getString("buffer")?.toInt() ?: 1
            val effects = args.getString("effects") == "true"
            if (service) {
                page = ins.startActivitySync(android.content.Intent(ctx,SettingsActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
                ins.runOnMainSync {
                    CleanerPrefs.setSourceApp(ctx,ctx.packageName)
                    CleanerPrefs.setBuffering(ctx,buffer)
                    CleanerPrefs.setEffectsCompatibility(ctx,effects)
                    PlaybackController.enable(ctx)
                }
                val until=SystemClock.elapsedRealtime()+20000
                while (CleanerPrefs.status(ctx)!="Active" && SystemClock.elapsedRealtime()<until) SystemClock.sleep(100)
                check(CleanerPrefs.status(ctx)=="Active") { CleanerPrefs.status(ctx) }
                generation = CleanerService.routeGeneration
                check(generation > 0)
            } else {
                api.setSmartMode(true)
                api.setProcessingMode(CleanerPrefs.processingMode(ctx))
                api.setSourceMix(0,-100,-10)
                api.setPlaybackOptions(buffer,0,true,effects,ctx.applicationInfo.uid)
                check(api.startPassthrough()) { api.status }
            }
            track.play()
            val actions=listOf("","media volume --stream 3 --set 3","media volume --stream 3 --set 5",
                "settings put system screen_brightness 42","settings put system screen_brightness 200",
                "dumpsys battery unplug","dumpsys battery set ac 1","dumpsys battery reset",
                "cmd statusbar expand-notifications","cmd statusbar collapse",
                "am start -a android.settings.DISPLAY_SETTINGS","input keyevent KEYCODE_HOME",
                "media volume --stream 3 --set 0","media volume --stream 3 --set 4")
            var previous=-1L
            repeat(seconds) { i ->
                val event=if(i%50 in 5..32 && i%2==1) (i%50-5)/2 else 0
                if(event in listOf(1,2,12,13)) {
                    val level=actions[event].substringAfterLast(" ").toInt()
                    am.setStreamVolume(AudioManager.STREAM_MUSIC,level,0)
                } else if(event!=0) shell(actions[event])
                if(i%50==39)api.setSourceMix(0,-100,0)
                if(i%50==42)api.setSourceMix(0,-100,-100)
                if(i%50==45)api.setSourceMix(0,-100,-10)
                if(i%50==35)track.pause()
                if(i%50==37)track.play()
                SystemClock.sleep(1000)
                val h=EngineHealth.parse(api.healthSnapshot)
                if (service) check(CleanerService.isAlive && CleanerService.routeGeneration == generation) {
                    "Unexpected service restart at $i"
                }
                check(h.running && WorkerConnection.workerPid==pid){h.detail}
                val m=h.metrics.split("; ").associate {it.substringBefore("=") to it.substringAfter("=")}
                check(m["smart"]=="true")
                val packets=m.getValue("packets").toLong()
                android.util.Log.i("SukutStress","i=$i event=$event vol=${am.getStreamVolume(3)} packets=$packets frames=${m["rendered_frames"]} underruns=${m["output_underruns"]} fallback=${m["fallback_events"]} ms=${m["avg_ms"]} route=${m["route"]} buffer=${m["buffering"]} cpu=${m["cpu_level"]} framesActive=${m["queue_frames"]} capacity=${m["output_capacity_frames"]}")
                if(i%50 !in 29..39)check(packets>previous) { "No processing progress at $i" }
                previous=packets
            }
        } finally {
            track.release()
            if (service) {
                ins.runOnMainSync { PlaybackController.disable(ctx) }
                val until = SystemClock.elapsedRealtime()+8000
                while (CleanerService.isAlive && SystemClock.elapsedRealtime()<until) SystemClock.sleep(100)
                ins.runOnMainSync {
                    CleanerPrefs.setSourceApp(ctx,oldSource)
                    CleanerPrefs.setBuffering(ctx,oldBuffer)
                    CleanerPrefs.setEffectsCompatibility(ctx,oldEffects)
                    page?.finish()
                }
            } else api.stopProcessing()
            shell("dumpsys battery reset")
            shell("cmd statusbar collapse")
            shell("settings put system screen_brightness $old")
            am.setStreamVolume(AudioManager.STREAM_MUSIC,original,0)
        }
    }
}
