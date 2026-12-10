package com.osama.cleanwave

/**
 * On the intervening hop, estimate stems from the current spectrum using the
 * previous hop's relative source powers. Both channels share the same gains.
 * No old PCM or phase is replayed. Unclassified bins default to the music stem.
 */
internal class LowCpuMask {
    private val voiceShare = FloatArray(SeparatorCore.MODEL_BINS)
    private val musicShare = FloatArray(SeparatorCore.MODEL_BINS)

    fun learn(left: FloatArray, right: FloatArray, voiceL: FloatArray, voiceR: FloatArray,
              musicL: FloatArray, musicR: FloatArray) {
        for (bin in voiceShare.indices) {
            var voice = 0f
            var music = 0f
            var other = 0f
            for (i in bin * 2..bin * 2 + 1) {
                val residualL = left[i] - voiceL[i] - musicL[i]
                val residualR = right[i] - voiceR[i] - musicR[i]
                voice += voiceL[i] * voiceL[i] + voiceR[i] * voiceR[i]
                music += musicL[i] * musicL[i] + musicR[i] * musicR[i]
                other += residualL * residualL + residualR * residualR
            }
            val total = voice + music + other
            voiceShare[bin] = if (total > 0f) voice / total else 0f
            musicShare[bin] = if (total > 0f) music / total else 1f
        }
    }

    fun apply(input: FloatArray, voice: FloatArray, music: FloatArray) {
        for (i in input.indices) {
            voice[i] = input[i] * voiceShare[i / 2]
            music[i] = input[i] * musicShare[i / 2]
        }
    }
}
