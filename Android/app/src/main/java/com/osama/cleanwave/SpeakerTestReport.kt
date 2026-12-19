package com.osama.cleanwave

/** Only fixed answers, aggregate counts and audio settings. No raw worker data. */
internal class GapProbe {
    @Volatile var speakerSignal = false
    var smartBuffer: Int? = null
        private set
    var smartCpu: Int? = null
        private set
    fun observeTuning(metrics: String) {
        if (!metrics.contains("; smart=true;")) return
        smartBuffer = metrics.substringAfter("; buffering=", "").substringBefore(';').toIntOrNull()?.takeIf { it in 0..3 }
        smartCpu = metrics.substringAfter("; cpu_level=", "").substringBefore(';').toIntOrNull()?.takeIf { it in 0..3 }
    }
    var samples = 0
    var underruns = 0L
    var pauses = 0L
    var retries = 0L
    var restarts = 0
    var stalls = 0
    @Volatile var packets = 0L
    private var lastPosition = -1
    private var stuck = 0
    fun position(position: Int) {
        if (position < 0) return
        stuck = if (lastPosition == position) stuck + 1 else 0
        if (stuck == 3) stalls++
        lastPosition = position
        samples++
    }
    fun record(dry: Long, paused: Long, failed: Long, advanced: Long) {
        underruns += dry.coerceAtLeast(0)
        pauses += paused.coerceAtLeast(0)
        retries += failed.coerceAtLeast(0)
        packets += advanced.coerceAtLeast(0)
    }
    fun result(filtered: Boolean) = when {
        stalls > 0 || pauses > 0 || retries > 0 || underruns > 0 || restarts > 0 -> "possible"
        samples < 12 || (filtered && packets < 100) -> "unknown"
        else -> "none observed"
    }
    fun summary(filtered: Boolean) = buildString {
        append("gap indicators=").append(result(filtered)).append(", player stalls=").append(stalls)
        append(", checks=").append(samples)
        if (filtered) append(", underruns=$underruns, filter pauses=$pauses, failed probes=$retries, route restarts=$restarts, blocks=$packets")
    }
}

internal object SpeakerTestReport {
    // Map locally. Never put a worker exception or a device identifier in the report.
    enum class StartIssue { CAPTURE_START, ENGINE_LOAD, OUTPUT, PERMISSION, CAPTURE_SETUP }

    fun startIssue(raw: String): StartIssue? = when {
        "AudioRecord did not start" in raw -> StartIssue.CAPTURE_START
        "Sukut audio engine unavailable" in raw -> StartIssue.ENGINE_LOAD
        "SecurityException" in raw -> StartIssue.PERMISSION
        "AudioTrack" in raw -> StartIssue.OUTPUT
        "AudioRecord" in raw -> StartIssue.CAPTURE_SETUP
        else -> null
    }

    enum class Failure(val title: Int) {
        STOP_FILTER(R.string.speaker_test_stop_failed),
        START_FILTER(R.string.speaker_test_start_failed),
        PLAY_SAMPLE(R.string.speaker_test_play_failed)
    }

    fun format(heardOff: Boolean?, heardOn: Boolean?, failure: Failure?, offGaps: Boolean = false, onGaps: Boolean = false,
               off: GapProbe? = null, on: GapProbe? = null, level: Int = 0, buffer: Int = 1, effects: Boolean = false,
               issue: StartIssue? = null, smart: Boolean = false) = buildString {
        appendLine("Sukut ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) speaker test")
        appendLine("Filter off: ${if (offGaps) "cuts out" else answer(heardOff)}")
        append("Filter on: ${if (onGaps) "cuts out" else answer(heardOn)}")
        if (off != null) append("\nOff: ").append(off.summary(false))
        if (on != null) {
            append("\nOn: ").append(on.summary(true))
            val label = listOf("Low", "Balanced", "High", "Maximum")[buffer.coerceIn(0,3)]
            if (smart) append("\nSmart mode, initial buffer=$label, sampled buffer=${on.smartBuffer ?: "unknown"}, CPU level=${on.smartCpu ?: "unknown"}, effects=$effects")
            else append("\nLow CPU level=$level, buffer=$label, effects=$effects")
        }
        if (failure != null) append("\nFailed step: ${failure.name}")
        if (failure == Failure.START_FILTER && issue != null) append("\nAudio start: ${issue.name}")
    }

    private fun answer(heard: Boolean?) = when (heard) {
        true -> "yes"
        false -> "no"
        null -> "unanswered"
    }
}
