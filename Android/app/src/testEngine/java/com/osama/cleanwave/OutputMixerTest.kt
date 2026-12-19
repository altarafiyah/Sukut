package com.osama.cleanwave

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputMixerTest {
    private val frames = 480
    private fun tone(level: Float, packet: Int) = FloatArray(frames * 2) { i ->
        level * sin(2 * PI * 440 * (packet * frames + i / 2) / 48000.0).toFloat()
    }
    private fun OutputMixer.play(wet: FloatArray): FloatArray {
        val out = ByteArray(wet.size * 2)
        render(FloatArray(wet.size), wet, out, paused = false, modelAvailable = true)
        return FloatArray(wet.size).also { decodeStereo(out, it) }
    }
    private fun biggestStep(samples: List<Float>) = (2 until samples.size).maxOf { abs(samples[it] - samples[it - 2]) }

    @Test fun twentyDecibelsMakesQuietSoundTenTimesLouder() {
        val mixer = OutputMixer().apply { setAmplification(20) }
        repeat(200) { mixer.play(tone(.02f, it)) }
        assertEquals(.2f, mixer.play(tone(.02f, 200)).maxOf { abs(it) }, .004f)
    }

    @Test fun aSuddenLoudPassageNeverClips() {
        val mixer = OutputMixer().apply { setAmplification(20) }
        for (packet in 0 until 260) {
            val out = mixer.play(tone(if (packet < 200) .02f else .9f, packet))
            assertTrue("clipped in $packet", out.all { abs(it) <= .9995f })
        }
        assertEquals(.999f, mixer.play(tone(.9f, 260)).maxOf { abs(it) }, .02f)
    }

    /** The gain used to drop at the first sample of the packet, which moved this output from .5 to .1 at once. */
    @Test fun loweringTheGainDoesNotClick() {
        val mixer = OutputMixer().apply { setAmplification(20) }
        val heard = mutableListOf<Float>()
        for (packet in 0..200) {
            val out = mixer.play(FloatArray(frames * 2) { i ->
                if (packet < 200) .05f else .05f + .45f * ((i / 2 - 300) / 180f).coerceIn(0f, 1f) })
            if (packet >= 199) heard.addAll(out.toList())
        }
        assertEquals(.5f, heard.first(), .01f)
        assertTrue("click: ${biggestStep(heard)}", biggestStep(heard) < .03f)
        assertTrue(heard.all { abs(it) <= .9995f })
    }

    @Test fun zeroDecibelsLeavesSoundUnchanged() {
        val mixer = OutputMixer()
        val source = tone(.5f, 0); val out = mixer.play(source.copyOf())
        for (i in source.indices) assertEquals(source[i], out[i], 1f / 16384f)
    }

    @Test fun levelStopsAtTheLimit() {
        val mixer = OutputMixer().apply { setAmplification(90) }
        repeat(200) { mixer.play(tone(.02f, it)) }
        assertTrue(mixer.play(tone(.02f, 200)).maxOf { abs(it) } < .21f)
    }
}
