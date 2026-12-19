package com.osama.cleanwave

/** One per route. All times are monotonic milliseconds. No PCM or device identifiers. */
internal class SmartTuner(start: Int) {
    val floor = start.coerceIn(1, 3)
    var profile = floor
        private set
    var cpu = 0
        private set
    private var lastPoll = -1L
    private var packets = 0L
    private var gaps = 0L
    private var bad = 0
    private var stable = 0L
    private var nextChange = 0L

    fun observe(now: Long, framesProcessed: Long, totalGaps: Long, idle: Boolean) {
        if (lastPoll >= 0 && now - lastPoll < 850) return
        val elapsed = now - lastPoll
        val reset = lastPoll < 0 || framesProcessed < packets || totalGaps < gaps || elapsed > 10000
        val advancing = framesProcessed > packets
        val delta = totalGaps - gaps
        lastPoll = now
        packets = framesProcessed
        gaps = totalGaps
        if (reset || !advancing || idle) {
            stable = 0
            bad = 0
            return
        }
        if (delta > 0) {
            stable = 0
            if (now < nextChange) return
            bad++
            // A burst may justify extra headroom. Require separate bad windows
            // at maximum reserve before reducing model cadence.
            if (bad < 2 && (delta < 3 || profile == 3)) return
            if (profile < 3) profile++ else cpu = (cpu + 1).coerceAtMost(3)
            bad = 0
            nextChange = now + 5000
        } else {
            stable += elapsed
            if (stable >= 8000) bad = 0
            if (stable >= (if (cpu > 0) 20000 else 45000)) {
                if (cpu > 0) cpu-- else if (profile > floor) profile--
                stable = 0
                nextChange = now + 3000
            }
        }
    }

    fun sample(now: Long, metrics: String, underruns: Int, idle: Boolean) {
        var processed = -1L
        var events = underruns.toLong()
        for (m in counters.findAll(metrics)) {
            val value = m.groupValues[2].toLongOrNull() ?: continue
            if (m.groupValues[1] == "packets") processed = value else events += value
        }
        if (processed >= 0) observe(now, processed, events, idle)
    }

    companion object {
        private val counters = Regex("""(?:^|; )(packets|fallback_events|recovery_probe_failures)=(\d+)""")
        /** Measure once, then again for each new worker process, which means Sukut was activated again. */
        fun due(measured: Boolean, measuredFor: Int, worker: Int) = !measured || (worker != 0 && worker != measuredFor)
        fun baseline(timesNs: LongArray): Int {
            require(timesNs.size >= 24)
            val sorted = timesNs.sortedArray()
            val p90 = sorted[(sorted.size * 9 - 1) / 10]
            return when {
                p90 >= 20_000_000L -> 3
                p90 >= 15_000_000L -> 2
                else -> 1
            }
        }
    }
}
