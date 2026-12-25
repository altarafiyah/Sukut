package com.osama.cleanwave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SmoothValueTest {
    private fun run(value: Float, speed: Float, target: Float, seconds: Float, step: Float): Pair<Float, Float> {
        var v = value; var s = speed; var t = 0f
        while (t < seconds - 1e-6f) { val next = SmoothValue.next(v, s, target, step); v = next.first; s = next.second; t += step }
        return v to s
    }
    @Test fun arrivesWithoutPassingTheTarget() {
        var v = 0f; var s = 0f; var before = 0f
        repeat(60) { SmoothValue.next(v, s, 1f, 1 / 60f).let { n -> v = n.first; s = n.second }; assertTrue(v >= before && v <= 1.0001f); before = v }
        assertEquals(1f, v, .001f)
    }
    @Test fun frameRateDoesNotChangeTheMotion() {
        for (at in floatArrayOf(.05f, .1f, .2f)) {
            val slow = run(0f, 0f, 1f, at, 1 / 60f).first
            // The same times, so the comparison is only about the step.
            val quick = run(0f, 0f, 1f, Math.round(at * 60) / 60f, 1 / 240f).first
            assertTrue("$slow $quick", abs(slow - quick) < .02f)
        }
    }
    @Test fun turningBackContinuesFromTheSamePlaceAndSpeed() {
        val (v, s) = run(0f, 0f, 1f, .08f, .008f)
        val next = SmoothValue.next(v, s, 0f, .001f)
        assertTrue(abs(next.first - v) < .02f); assertTrue(next.second < s)
        assertEquals(0f, run(v, s, 0f, 1f, .008f).first, .001f)
    }
}
