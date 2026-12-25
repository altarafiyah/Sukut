package com.osama.cleanwave

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class FileAudioTest {
    private fun tone(rate: Int, hz: Double, frames: Int) = FloatArray(frames * 2) { (.5 * sin(2 * PI * hz * (it / 2) / rate)).toFloat() }
    private fun convert(rate: Int, input: FloatArray, block: Int): FloatArray {
        val change = RateConverter(rate); var out = FloatArray(0); var at = 0
        while (at < input.size) { val end = minOf(input.size, at + block * 2); out += change.push(input.copyOfRange(at, end)); at = end }
        return out + change.finish()
    }

    @Test fun convertedSoundKeepsItsPositionAndLength() {
        for (rate in intArrayOf(8000, 11025, 16000, 22050, 32000, 44100, 48000, 88200, 96000)) {
            val out = convert(rate, tone(rate, 1000.0, rate), 1024)
            assertTrue("$rate ${out.size / 2}", abs(out.size / 2 - 48000) <= 1)
            var error = 0.0
            for (i in 4800 until 43200) error += (out[2 * i] - .5 * sin(2 * PI * 1000 * i / 48000)).let { it * it }
            val db = 10 * log10(error / 38400 / .125)
            assertTrue("$rate error $db dB", db < -70)
        }
    }
    @Test fun blockSizeDoesNotChangeTheResult() {
        val input = tone(44100, 777.0, 20000)
        val whole = convert(44100, input, 20000)
        for (block in intArrayOf(1, 37, 1152)) assertArrayEquals(whole, convert(44100, input, block), 1e-5f)
    }
    @Test fun soundAboveTheNewLimitDoesNotFoldBack() {
        val out = convert(96000, tone(96000, 30000.0, 48000), 4096)
        var power = 0.0; for (i in 2000 until 20000) power += out[2 * i] * out[2 * i]
        assertTrue(20 * log10(sqrt(power / 18000) + 1e-12) < -60)
    }
    @Test fun longRecordingDoesNotDrift() {
        // Ten minutes of 44.1 kHz in small blocks, with a click near the end.
        val change = RateConverter(44100); var produced = 0L; var found = -1L; var best = 0f
        val click = 44100L * 599; var at = 0L; val total = 44100L * 600
        while (at < total) {
            val n = minOf(8192L, total - at).toInt(); val block = FloatArray(n * 2)
            if (click in at until at + n) { val i = (click - at).toInt(); block[2 * i] = 1f; block[2 * i + 1] = 1f }
            val out = change.push(block)
            for (i in 0 until out.size / 2) if (abs(out[2 * i]) > best) { best = abs(out[2 * i]); found = produced + i }
            produced += out.size / 2; at += n
        }
        produced += change.finish().size / 2
        assertEquals(48000L * 599, found); assertEquals(48000L * 600, produced)
    }

    @Test fun surroundKeepsTheVoiceInTheMiddle() {
        val six = floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f)
        val out = StereoFold.fold(1, 6) { six[it] }
        assertEquals(out[0], out[1], 0f); assertTrue(out[0] > .2f)
        for (channels in 1..8) {
            val loud = StereoFold.fold(2, channels) { 1f }
            assertTrue("$channels", loud.all { it in .5f..1.0001f })
        }
        assertArrayEquals(floatArrayOf(.25f, -.5f), StereoFold.fold(1, 2) { floatArrayOf(.25f, -.5f)[it] }, 0f)
    }

    @Test fun gapsBecomeSilenceAndRepeatsAreDropped() {
        val clock = FileClock(48000, 0)
        val block = FloatArray(1024 * 2) { 1f }
        fun us(frame: Long) = frame * 1_000_000 / 48000
        assertEquals(1024, clock.place(0, block).size / 2)
        assertEquals("rounding is ignored", 1024, clock.place(us(1024) + 9, block).size / 2)
        val gap = clock.place(us(2048 + 48000), block)
        assertEquals(48000 + 1024, gap.size / 2); assertEquals(0f, gap[0], 0f); assertEquals(1f, gap.last(), 0f)
        assertEquals("already heard", 0, clock.place(us(2048), block).size)
    }
    @Test fun startCutsInsideABlock() {
        val clock = FileClock(48000, 10_000)
        val out = clock.place(0, FloatArray(1024 * 2) { (it / 2).toFloat() })
        assertEquals(1024 - 480, out.size / 2); assertEquals(480f, out[0], 0f)
        val late = FileClock(48000, 0).place(20_000, FloatArray(2) { 1f })
        assertEquals("a late start keeps its delay", 961, late.size / 2)
    }

    /** Returns its input at the position the real engine uses: look-ahead first, then one hop per call. */
    private class Echo : AudioCleaner {
        override val sampleRate = 48000; override val inputFrames = 960; override val firstInputFrames = 1536; override val outputFrames = 960
        private var held = ByteArray(0); var calls = 0
        override fun process(input: ByteArray, first: Boolean, output: ByteArray, backlog: Int) {
            assertEquals(if (first) 1536 * 4 else 960 * 4, input.size); assertEquals(0, backlog); calls++
            if (first) held = ByteArray(0)
            held += input; held.copyInto(output, 0, 0, 3840); held = held.copyOfRange(3840, held.size)
        }
        override fun setReduction(percent: Int) = Unit
        override fun setVoiceBoost(db: Int) = Unit
        override fun isBypassed() = false
        override fun metrics() = ""
        override fun close() = Unit
    }
    @Test fun filterReturnsEveryFrameAtItsPlace() {
        for (frames in intArrayOf(1, 959, 960, 1536, 1537, 5000, 48000)) for (block in intArrayOf(1, 700, 4096)) {
            if (block == 1 && frames > 2000) continue
            val sound = ShortArray(frames * 2) { (it * 31 % 30011 - 15000).toShort() }
            val filter = FileFilter(Echo(), 100); val out = mutableListOf<Short>(); var next = 100L
            val emit: (FileHop) -> Unit = {
                assertEquals(next, it.start); next += it.original.size / 2
                assertArrayEquals(it.original, it.filtered); out += it.filtered.toList()
            }
            var at = 0
            while (at < sound.size) { val end = minOf(sound.size, at + block * 2); filter.push(sound.copyOfRange(at, end), emit); at = end }
            filter.finish(emit)
            assertArrayEquals("$frames/$block", sound, out.toShortArray())
        }
        FileFilter(Echo()).finish { throw AssertionError("empty recording") }
    }

    @Test fun modesUseTheLiveGains() {
        assertEquals(FileMix(CleanerPrefs.SOURCE_MUSIC_FILTER, 0, -100, 0), FileMix.of(CleanerPrefs.SOURCE_MUSIC_FILTER, -10))
        assertEquals(FileMix(CleanerPrefs.SOURCE_STRICT, 0, -100, -100), FileMix.of(CleanerPrefs.SOURCE_STRICT, -10, intArrayOf(1, 2, 3)))
        assertEquals(FileMix(CleanerPrefs.SOURCE_OPTIMIZED, 0, -100, -10), FileMix.of(CleanerPrefs.SOURCE_OPTIMIZED, -10))
        assertEquals(FileMix(CleanerPrefs.SOURCE_OPTIMIZED, 1, 2, 3), FileMix.of(CleanerPrefs.SOURCE_OPTIMIZED, -10, intArrayOf(1, 2, 3)))
        assertEquals(12, FileMix.of(CleanerPrefs.SOURCE_STRICT, -10, null, 12).boost); assertEquals(0, FileMix.of(CleanerPrefs.SOURCE_MUSIC_FILTER, 0).boost)
    }
    @Test fun findsHowMuchLaterASoundIs() {
        val made = SoundMatch.noise(24000)
        for (delay in intArrayOf(0, 1, 1024, 2048, 2112, 4800))
            assertEquals(delay, SoundMatch.later(made, ShortArray(delay * 2) + made, 9600, 4800))
        assertEquals(null, SoundMatch.later(made, ShortArray(made.size), 9600, 4800))
        assertEquals(null, SoundMatch.later(made, ShortArray(made.size) { ((it / 2 % 97) * 100).toShort() }, 9600, 4800))
    }
    @Test fun names() {
        assertEquals("Lecture – Sukut.mp4", FileNames.suggestion("Lecture.mkv", "mp4"))
        assertEquals("درس 1.2 – Sukut.m4a", FileNames.suggestion("درس 1.2.mp3", "m4a"))
        assertEquals("Lecture – Sukut.mp4", FileNames.suggestion("Lecture – Sukut.mp4", "mp4"))
        assertEquals("Sukut – Sukut.m4a", FileNames.suggestion("", "m4a"))
        assertEquals("0:05", FileNames.time(5_900_000)); assertEquals("1:02:03", FileNames.time(3_723_000_000))
    }
}
