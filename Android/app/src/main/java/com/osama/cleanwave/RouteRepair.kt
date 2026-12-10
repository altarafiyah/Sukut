package com.osama.cleanwave

/** Output changes and short stalls are recoverable without lowering audio quality. */
internal class RouteRepair {
    private var quietUntil = 0L
    private var nextRepair = 0L
    fun routeChanged(now: Long) { quietUntil = now + 45_000 }
    fun canAdvise(now: Long) = now >= quietUntil
    fun tryRepair(now: Long, dryWindows: Int): Boolean {
        if (dryWindows < 2 || now < nextRepair) return false
        nextRepair = now + 60_000
        routeChanged(now)
        return true
    }
}
