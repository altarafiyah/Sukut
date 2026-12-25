package com.osama.cleanwave

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Sound handling for "Filter a file". Plain arithmetic, no Android types, so it can be tested on a PC. */

/** Stereo sound for one part of a file. [start] counts 48 kHz frames from the beginning of the recording. */
internal class FileHop(val start: Long, val original: ShortArray, val filtered: ShortArray)

/** [boost] makes the filtered sound louder, in dB. Loud parts are limited, as in live filtering. */
internal data class FileMix(val mode: Int, val voice: Int, val music: Int, val background: Int, val boost: Int = 0) {
    companion object {
        /** The same gains the live modes use. */
        fun of(mode: Int, background: Int, advanced: IntArray? = null, boost: Int = 0) = when {
            mode == CleanerPrefs.SOURCE_STRICT -> FileMix(mode, 0, -100, -100, boost)
            mode == CleanerPrefs.SOURCE_OPTIMIZED && advanced != null -> FileMix(mode, advanced[0], advanced[1], advanced[2], boost)
            mode == CleanerPrefs.SOURCE_OPTIMIZED -> FileMix(mode, 0, -100, background, boost)
            else -> FileMix(CleanerPrefs.SOURCE_MUSIC_FILTER, 0, -100, 0, boost)
        }
    }
}

/** Folds any channel layout into left and right. */
internal object StereoFold {
    private const val SIDE = .7071f
    /**
     * [read] returns one interleaved sample. Android orders surround channels
     * left, right, centre, bass, back left, back right, side left, side right.
     */
    fun fold(frames: Int, channels: Int, read: (Int) -> Float): FloatArray {
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val at = i * channels
            when {
                channels == 1 -> { val v = read(at); out[2 * i] = v; out[2 * i + 1] = v }
                channels == 2 -> { out[2 * i] = read(at); out[2 * i + 1] = read(at + 1) }
                else -> {
                    var left = read(at); var right = read(at + 1); var weight = 1f
                    // Three channels: centre. Four: two at the back. Five and more: centre first.
                    if (channels != 4) { val c = read(at + 2) * SIDE; left += c; right += c; weight += SIDE }
                    var pair = when (channels) { 3 -> 3; 4 -> 2; 5 -> 3; else -> 4 }
                    while (pair + 1 < channels) {
                        left += read(at + pair) * SIDE; right += read(at + pair + 1) * SIDE
                        weight += SIDE; pair += 2
                    }
                    // Fixed scaling cannot clip and keeps the balance between scenes.
                    out[2 * i] = left / weight; out[2 * i + 1] = right / weight
                }
            }
        }
        return out
    }
}

/** Streaming change of sample rate to 48 kHz. Output frame n is the sound at n / 48000 s of the input. */
internal class RateConverter(private val from: Int, private val to: Int = StreamRate.HZ) {
    init { require(from in 4000..384000) }
    // Below the lower of the two limits, so nothing folds back into the audible range.
    private val cutoff = minOf(1.0, to.toDouble() / from) * .965
    private val reach = (32 / cutoff).toInt() + 1
    private val steps = 512
    private val table = FloatArray((steps + 1) * 2 * reach).also { table ->
        for (step in 0..steps) {
            var sum = 0.0
            val row = step * 2 * reach
            for (tap in 0 until 2 * reach) {
                val x = tap - reach + 1 - step / steps.toDouble()
                val window = if (abs(x) >= reach) 0.0 else { val u = x / reach; .42 + .5 * cos(PI * u) + .08 * cos(2 * PI * u) }
                val value = (if (abs(x) < 1e-9) cutoff else sin(PI * cutoff * x) / (PI * x)) * window
                table[row + tap] = value.toFloat(); sum += value
            }
            for (tap in 0 until 2 * reach) table[row + tap] = (table[row + tap] / sum).toFloat()
        }
    }
    private var held = FloatArray(0)
    private var heldStart = -reach.toLong()
    private var received = 0L
    private var produced = 0L
    init { held = FloatArray(reach * 2) }

    fun push(input: FloatArray): FloatArray {
        if (from == to) return input
        received += input.size / 2
        held += input
        return drain(received - reach - 1)
    }

    /** The rest of the recording: silence follows its last sample. */
    fun finish(): FloatArray {
        if (from == to) return FloatArray(0)
        held += FloatArray(reach * 2 + 2)
        return drain(received - 1)
    }

    private fun drain(lastInput: Long): FloatArray {
        // Output n needs input up to floor(n * from / to) + reach.
        val end = if (lastInput < 0) 0L else ((lastInput + 1) * to + from - 1) / from
        val count = (end - produced).coerceAtLeast(0).toInt()
        val out = FloatArray(count * 2)
        for (i in 0 until count) {
            val position = (produced + i) * from
            val whole = position / to
            val phase = (position % to).toDouble() / to * steps
            val step = phase.toInt(); val part = (phase - step).toFloat()
            val a = step * 2 * reach; val b = a + 2 * reach
            var at = ((whole - reach + 1 - heldStart) * 2).toInt()
            var left = 0f; var right = 0f
            for (tap in 0 until 2 * reach) {
                val weight = table[a + tap] + (table[b + tap] - table[a + tap]) * part
                left += held[at] * weight; right += held[at + 1] * weight
                at += 2
            }
            out[2 * i] = left; out[2 * i + 1] = right
        }
        produced += count
        val keepFrom = produced * from / to - reach + 1
        val drop = (keepFrom - heldStart).coerceAtLeast(0).coerceAtMost(held.size / 2L)
        if (drop > 0) { held = held.copyOfRange((drop * 2).toInt(), held.size); heldStart += drop }
        return out
    }
}

internal object StreamRate {
    const val HZ = 48000
    fun frames(us: Long) = Math.floorDiv(us * 48, 1000L)
    fun us(frames: Long) = frames * 1000 / 48
    fun pcm(value: Float) = (value * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
}

/**
 * Places decoded blocks on the recording's own clock. A gap in the file becomes silence and a
 * repeated part is dropped, so the sound never drifts away from the picture.
 */
internal class FileClock(private val rate: Int, startUs: Long) {
    // Frames of the file's own rate, counted from the requested start.
    private var next = 0L
    private val origin = frames(startUs)
    private fun frames(us: Long) = Math.round(us * rate / 1_000_000.0)
    /** Returns the block trimmed or padded so that it follows the previous one exactly. */
    fun place(timeUs: Long, block: FloatArray): FloatArray {
        val count = block.size / 2
        val at = frames(timeUs) - origin
        val difference = at - next
        // Time stamps are rounded; only a real gap or overlap counts.
        val tolerance = rate / 25
        val offset = if (abs(difference) <= tolerance && next > 0) 0L else difference
        return when {
            offset > 0 -> { val gap = minOf(offset, rate * 30L).toInt(); next += gap + count; FloatArray(gap * 2) + block }
            offset < 0 -> {
                val skip = minOf(-offset, count.toLong()).toInt()
                next += count - skip
                block.copyOfRange(skip * 2, block.size)
            }
            else -> { next += count; block }
        }
    }
}

/**
 * Runs Sukut's engine over a recording. The engine returns each part at its original position, so
 * nothing has to be shifted. Every part is processed: a slow phone takes longer, it never skips.
 */
internal class FileFilter(private val cleaner: AudioCleaner, private val start: Long = 0L) {
    init { require(cleaner.sampleRate == StreamRate.HZ && cleaner.outputFrames == cleaner.inputFrames) }
    private val hop = cleaner.outputFrames
    private var waiting = ShortArray(0)
    private var sound = ShortArray(0)
    private var first = true
    private var received = 0L
    private var written = 0L
    private val output = ByteArray(hop * 4)

    fun setMix(mix: FileMix) {
        cleaner.setReduction(100)
        cleaner.setSourceMix(mix.voice, mix.music, mix.background)
        cleaner.setAmplification(mix.boost)
    }

    fun push(stereo: ShortArray, emit: (FileHop) -> Unit) {
        received += stereo.size / 2
        waiting += stereo; sound += stereo
        while (waiting.size >= need()) step(emit)
    }

    /** Processes the last part and returns exactly as many frames as were given. */
    fun finish(emit: (FileHop) -> Unit) {
        while (written < received) {
            if (waiting.size < need()) waiting = waiting.copyOf(need())
            step(emit)
        }
    }

    private fun need() = (if (first) cleaner.firstInputFrames else cleaner.inputFrames) * 2
    private fun step(emit: (FileHop) -> Unit) {
        val size = need()
        val packet = ByteArray(size * 2)
        for (i in 0 until size) { val v = waiting[i].toInt(); packet[2 * i] = v.toByte(); packet[2 * i + 1] = (v shr 8).toByte() }
        cleaner.process(packet, first, output, 0)
        waiting = waiting.copyOfRange(size, waiting.size); first = false
        val frames = minOf(hop.toLong(), received - written).toInt()
        if (frames <= 0) return
        val filtered = ShortArray(frames * 2) { ((output[2 * it].toInt() and 255) or (output[2 * it + 1].toInt() shl 8)).toShort() }
        val original = sound.copyOf(frames * 2)
        sound = sound.copyOfRange(frames * 2, sound.size)
        emit(FileHop(start + written, original, filtered))
        written += frames
    }
}

internal object FileNames {
    /** "Lecture.mp4" becomes "Lecture – Sukut.mp4". */
    fun suggestion(original: String, extension: String): String {
        val name = original.trim().ifEmpty { "Sukut" }
        val dot = name.lastIndexOf('.')
        val stem = (if (dot > 0 && name.length - dot <= 6) name.substring(0, dot) else name).trim()
        return stem.removeSuffix("– Sukut").trim().ifEmpty { "Sukut" } + " – Sukut." + extension
    }
    fun time(us: Long): String {
        val seconds = (us / 1_000_000).coerceAtLeast(0)
        val h = seconds / 3600; val m = seconds / 60 % 60; val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, s) else "%d:%02d".format(java.util.Locale.ROOT, m, s)
    }
}

/** Finds how much later one sound is than another. */
internal object SoundMatch {
    /** The same soft noise every time, stereo. It resembles itself only at the right place. */
    fun noise(frames: Int): ShortArray {
        var seed = 20_260_101; var low = 0f
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            seed = seed * 1_103_515_245 + 12_345
            low += ((seed shr 16) / 32768f - low) * .25f
            val v = (low * 16000).roundToInt().coerceIn(-32768, 32767).toShort()
            out[2 * i] = v; out[2 * i + 1] = v
        }
        return out
    }

    /** Frames by which [heard] is later than [made], up to [reach]; null when it is not the same sound. */
    fun later(made: ShortArray, heard: ShortArray, from: Int, reach: Int, window: Int = 4096): Int? {
        var best = 0; var top = 0.0
        for (shift in 0..reach) {
            if ((from + window + shift) * 2 > heard.size || (from + window) * 2 > made.size) break
            var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (i in 0 until window) {
                val a = made[(from + i) * 2].toDouble(); val b = heard[(from + i + shift) * 2].toDouble()
                ab += a * b; aa += a * a; bb += b * b
            }
            val alike = if (aa > 0 && bb > 0) ab / kotlin.math.sqrt(aa * bb) else 0.0
            if (alike > top) { top = alike; best = shift }
        }
        return best.takeIf { top > .7 }
    }
}
