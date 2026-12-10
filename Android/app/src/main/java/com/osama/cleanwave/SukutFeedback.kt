package com.osama.cleanwave

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Touch and sound feedback for Sukut's big moments (0.5.10):
 *  - power on: a firm rising buzz once Sukut is really on; power off: a light click
 *  - activation: a light tick when the sparks start and a soft haptic and chime
 *    (res/raw/activation_ready, made by tools/make-activation-sound.py) when the flame catches
 * The vibration motor is used directly, because many phones (Xiaomi by default) mute the
 * ordinary touch-feedback ticks. The chime plays only in normal ringer mode, on the system
 * sounds channel (USAGE_ASSISTANCE_SONIFICATION), which Sukut never captures or filters.
 */
internal object SukutFeedback {
    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    // The private callers supply only Composition.PRIMITIVE_* constants.
    @SuppressLint("WrongConstant")
    private fun vibrate(context: Context, primitives: IntArray, fallback: Int) {
        val motor = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 30 && motor.areAllPrimitivesSupported(*primitives)) {
                val composition = VibrationEffect.startComposition()
                primitives.forEachIndexed { i, p -> composition.addPrimitive(p, if (i == primitives.lastIndex) 1f else .6f, if (i == 0) 0 else 40) }
                motor.vibrate(composition.compose())
            } else motor.vibrate(VibrationEffect.createPredefined(fallback))
        }
    }

    fun powerOn(context: Context) = vibrate(context,
        intArrayOf(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, VibrationEffect.Composition.PRIMITIVE_CLICK), VibrationEffect.EFFECT_HEAVY_CLICK)
    fun powerOff(context: Context) = vibrate(context,
        intArrayOf(VibrationEffect.Composition.PRIMITIVE_CLICK), VibrationEffect.EFFECT_CLICK)
    fun sparks(context: Context) = vibrate(context,
        intArrayOf(VibrationEffect.Composition.PRIMITIVE_LOW_TICK), VibrationEffect.EFFECT_TICK)

    fun activated(context: Context) {
        vibrate(context, intArrayOf(VibrationEffect.Composition.PRIMITIVE_TICK), VibrationEffect.EFFECT_TICK)
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            MediaPlayer.create(context.applicationContext, R.raw.activation_ready,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(), audio.generateAudioSessionId())
                ?.apply {
                    setVolume(.7f, .7f)
                    setOnCompletionListener { it.release() }
                    setOnErrorListener { player, _, _ -> player.release(); true }
                    try {
                        start()
                    } catch (error: IllegalStateException) {
                        release()
                        throw error
                    }
                }
        }
    }
}
