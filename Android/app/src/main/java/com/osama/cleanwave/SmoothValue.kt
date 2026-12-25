package com.osama.cleanwave

import android.view.View
import android.view.animation.AnimationUtils
import kotlin.math.abs
import kotlin.math.exp

/**
 * Moves a value to 0 or 1 with a critically damped spring. Changing direction halfway keeps the
 * current position and speed, so a quick reversal never jumps or starts over.
 */
internal class SmoothValue(private val view: View, private val paint: (Float) -> Unit, private val done: () -> Unit) {
    var value = 0f
    var running = false
        private set
    private var speed = 0f
    private var target = 0f
    private var last = 0L
    private val step = object : Runnable {
        override fun run() {
            if (!running) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            // After a stalled frame the motion continues; it does not skip ahead.
            advance((now - last).coerceIn(0, 34) / 1000f)
            last = now
            if (abs(value - target) < .002f && abs(speed) < .06f) {
                value = target; running = false
                done()
            } else {
                paint(value)
                view.postOnAnimation(this)
            }
        }
    }
    internal fun advance(seconds: Float) {
        val next = next(value, speed, target, seconds)
        value = next.first; speed = next.second
    }
    fun to(goal: Float) {
        target = goal
        if (running) return
        speed = 0f; running = true
        last = AnimationUtils.currentAnimationTimeMillis()
        view.postOnAnimation(step)
    }
    fun stop() { running = false; view.removeCallbacks(step) }

    companion object {
        private const val PACE = 23f
        /** Position and speed after [seconds]; exact for any frame rate. */
        fun next(value: Float, speed: Float, target: Float, seconds: Float): Pair<Float, Float> {
            val offset = value - target
            val push = speed + PACE * offset
            val decay = exp(-PACE * seconds)
            return target + (offset + push * seconds) * decay to (speed - PACE * push * seconds) * decay
        }
    }
}
