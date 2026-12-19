package com.osama.cleanwave

/** Only used with music muted. Preserve voice-dominant bins and cap extra suppression at 6 dB. */
internal object IsolationGain {
    fun forBin(voice: Float, music: Float): Float {
        if (music <= voice || music < 1e-10f) return 1f
        return 1f - .5f * (music - voice) / (music + voice)
    }
}
