package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/** A single user-approved session. No screenshots, microphone input, storage or network. */
internal class Android11Playback(private val context: Context, private val stop: () -> Unit) {
    companion object {
        const val CONSENT = "android11_playback_consent"
        const val REQUEST = 511
        const val OUTPUT = "android11_output"
        fun output(audio: AudioManager): AudioDeviceInfo? {
            if (Build.VERSION.SDK_INT != 30 || audio.mode != AudioManager.MODE_NORMAL || audio.isVolumeFixed) return null
            val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val index = PlaybackRoute.choose(Build.VERSION.SDK_INT, devices.map { it.type })
            return devices.getOrNull(index)
        }
        fun label(type: Int) = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> R.string.compat_bluetooth
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> R.string.compat_speaker
            else -> R.string.compat_headphones
        }
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var mutedHere = false
    private var prepared = false
    private var deviceId = -1
    private var paused = false
    var outputLabel = R.string.compat_speaker
        private set
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { if (projection != null) stop() }
    }
    private val watch = object : Runnable {
        override fun run() {
            if (projection == null) return
            if (paused) return
            if (!audio.isStreamMute(AudioManager.STREAM_MUSIC) || output(audio)?.id != deviceId) stop()
            else handler.postDelayed(this, 500)
        }
    }

    fun open(data: Intent, expected: Int): PrivilegedAudioService {
        val selected = requireNotNull(output(audio))
        check(selected.id == expected)
        deviceId = selected.id
        outputLabel = label(selected.type)
        val session = requireNotNull(context.getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, data))
        projection = session
        session.registerCallback(callback, handler)
        return PrivilegedAudioService(context, session, selected) { prepareOutput() }
    }

    @Synchronized private fun prepareOutput() {
        check(projection != null && output(audio)?.id == deviceId)
        paused = false
        handler.removeCallbacks(watch)
        if (prepared) check(audio.isStreamMute(AudioManager.STREAM_MUSIC))
        if (!audio.isStreamMute(AudioManager.STREAM_MUSIC)) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            mutedHere = true
        }
        check(audio.isStreamMute(AudioManager.STREAM_MUSIC))
        prepared = true
        handler.post(watch)
    }

    fun matches(id: Int) = deviceId == id
    fun canResume() = projection != null && output(audio)?.id == deviceId

    @Synchronized fun close() {
        val session = projection
        projection = null
        handler.removeCallbacks(watch)
        runCatching { session?.unregisterCallback(callback) }
        runCatching { session?.stop() }
        pause()
    }

    @Synchronized fun pause() {
        paused = true
        handler.removeCallbacks(watch)
        prepared = false
        if (mutedHere) {
            mutedHere = false
            runCatching {
                if (audio.isStreamMute(AudioManager.STREAM_MUSIC))
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            }
        }
    }
}
