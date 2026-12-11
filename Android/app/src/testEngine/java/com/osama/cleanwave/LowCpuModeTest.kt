package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class LowCpuModeTest {
    @Test fun alertsStayQuietDuringRecoveryAndDoNotRepeat() {
        val gate = PlaybackAlertGate()
        assertFalse(gate.shouldAlert(0, false, 1))
        assertTrue(gate.shouldAlert(10, true, 1))
        assertFalse(gate.shouldAlert(11, true, 2))
        assertFalse(gate.shouldAlert(70_000, true, 1))
        assertTrue(gate.shouldAlert(70_001, true, 2))
        assertTrue(gate.shouldAlert(132_000, true, 3))
        assertFalse(gate.shouldAlert(175_000, false, 3))
        assertFalse(gate.shouldAlert(190_000, true, 3))
        assertTrue(gate.shouldAlert(193_000, true, 3))
    }

    @Test fun repeatedBackgroundUnderrunsTriggerAdvice() {
        val policy = PlaybackAdvicePolicy()
        for (i in 0..6) assertFalse(policy.observe(i * 5000L, i * 250L, 0, i.toLong()))
        assertTrue(policy.observe(35_000, 1750, 0, 7))
        for (i in 8..17) policy.observe(i * 5000L, i * 250L, 0, 7)
        assertFalse(policy.observe(90_000, 4500, 0, 7))
    }

    @Test fun sharesFollowCurrentStereoSamplesAndRejectUnknownBins() {
        val mask = LowCpuMask()
        val left = FloatArray(1024)
        val right = FloatArray(1024)
        val voice = FloatArray(1024)
        val music = FloatArray(1024)
        val zero = FloatArray(1024)
        // The previous hop had speech in bin 0, music in bin 1 and background in bin 2.
        left[0] = 2f
        voice[0] = 2f
        right[3] = 3f
        music[3] = 3f
        left[4] = 1f
        mask.learn(left, right, voice, zero, zero, music)
        val current = FloatArray(1024) { if (it % 2 == 0) -3f else 5f }
        mask.apply(current, voice, music)
        assertArrayEquals(floatArrayOf(-3f, 5f, 0f, 0f, 0f, 0f, 0f, 0f), voice.copyOf(8), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, -3f, 5f, 0f, 0f, -3f, 5f), music.copyOf(8), 0f)
        mask.apply(zero, voice, music)
        assertTrue(voice.all { it == 0f } && music.all { it == 0f })
    }

    @Test fun pairedHopsSurviveSlowInferenceButStillRecoverFromSustainedOverload() {
        val stats = CleanerMetrics("low-cpu", 20.0, fallbackOnBacklog = false, recoveryCooldownMs = 40.0)
        stats.overloadCreditMs = 100.0
        repeat(250) {
            stats.add(34_000_000, 0, stats.nextWork(0), hops = 2)
            assertFalse(stats.paused)
        }
        assertTrue(stats.report(1f).contains("packets=500; ai_runs=250;"))
        repeat(6) { stats.add(60_000_000, 0, stats.nextWork(0), hops = 2) }
        assertTrue(stats.paused)
        repeat(2) { stats.add(0, 0, stats.nextWork(0)) }
        repeat(2) { stats.add(33_000_000, 0, stats.nextWork(0), hops = 2) }
        assertFalse(stats.paused)
    }

    @Test fun backgroundPollingCanStillOfferHelp() {
        val policy = PlaybackAdvicePolicy()
        val interval = ControlPlanePolicy.healthInterval(visible = false)
        for (i in 0..6) assertFalse(policy.observe(i * interval, i * 250L, i.toLong(), 0))
        assertTrue(policy.observe(7 * interval, 1750, 7, 0))
    }
}
