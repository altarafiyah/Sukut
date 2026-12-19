package com.osama.cleanwave

import kotlin.math.abs
import kotlin.math.pow

/** Current-packet peak protection: no lookahead, new buffer, RMS makeup or soft clipping. */
internal class OutputMixer {
    @Volatile var reduction = 1f
    @Volatile var silentRecovery = true
    @Volatile private var amplification = 1f
    private var wetAmount = 1f
    private var gain = 1f
    private var wasPaused = false

    fun setAmplification(db: Int) { amplification = 10.0.pow(db.coerceIn(0, MAX_AMPLIFICATION_DB) / 20.0).toFloat() }

    fun render(dry: FloatArray, wet: FloatArray, output: ByteArray, paused: Boolean, modelAvailable: Boolean) {
        val silent = silentRecovery
        if (paused && silent && (wasPaused || !modelAvailable)) {
            output.fill(0)
            wetAmount = 0f
            wasPaused = true
            return
        }
        // Fade the final valid processed packet to silence on recovery entry.
        // Never fade or copy the original branch into a filtered mode.
        wasPaused = paused
        // Use the already allocated wet packet as scratch after DSP synthesis.
        // Filter/Strict never blend unfiltered audio into recovery.
        val target = if (paused) 0f else reduction
        // Use a 10 ms ramp at recovery boundaries, while preserving normal gain changes.
        val step = if (paused || wetAmount == 0f) 1f / 480f else .004f
        var peak = 0f
        for (frame in 0 until wet.size / 2) {
            wetAmount += (target - wetAmount).coerceIn(-step, step)
            for (channel in 0..1) {
                val at = frame * 2 + channel
                val value = if (silent) wet[at] * wetAmount
                    else wet[at] * wetAmount + dry[at] * (1f - wetAmount)
                check(value.isFinite()) { "Model returned non-finite audio" }
                wet[at] = value
                peak = maxOf(peak, abs(value))
            }
        }
        val wanted = minOf(amplification, if (peak > 0f) .999f / peak else amplification)
        // Attenuation finishes before the first sample that needs it; release is gradual.
        val startGain = gain
        val endGain = if (wanted < gain) wanted else gain + .08f * (wanted - gain)
        val ramp = if (wanted < gain) safeRamp(wet, gain, wanted) else wet.size.toFloat()
        for (i in wet.indices) {
            val scale = if (i < ramp) startGain + (endGain - startGain) * i / ramp else endGain
            val pcm = (wet[i] * scale).coerceIn(-1f, 32767f / 32768f).times(32768f).toInt()
            output[i * 2] = pcm.toByte()
            output[i * 2 + 1] = (pcm shr 8).toByte()
        }
        gain = endGain
    }

    /**
     * The longest straight fall from [from] to [to], in samples, that keeps every sample below full
     * scale. A sudden gain step at the packet edge would click, more so at high amplification.
     */
    private fun safeRamp(wet: FloatArray, from: Float, to: Float): Float {
        var length = wet.size.toFloat()
        for (i in wet.indices) {
            val level = abs(wet[i])
            if (level * from <= .999f) continue
            // Solve for the line passing through this sample's own limit.
            length = minOf(length, i * (from - to) / (from - .999f / level))
        }
        return length
    }

    companion object { const val MAX_AMPLIFICATION_DB = 20 }
}
