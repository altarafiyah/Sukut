package com.osama.cleanwave

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Haptics only for explicit power transitions. */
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
}
