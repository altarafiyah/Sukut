package com.osama.cleanwave

/** Output changes and short stalls are recoverable without lowering audio quality. */
internal class RouteRepair {
    private var quietUntil = 0L
    private var nextRepair = 0L
    fun routeChanged(now: Long) { quietUntil = now + 45_000 }
    fun canAdvise(now: Long) = now >= quietUntil
    private var lastHead: Long? = null
    private var stalled = 0
    private var dry = false
    fun resetProgress() {
        lastHead = null
        stalled = 0
        dry = false
    }
    fun tryRepair(now: Long, flowing: Boolean, head: Long?, underrun: Boolean): Boolean {
        if (!flowing || head == null || head != lastHead) {
            resetProgress()
            lastHead = if (flowing) head else null
            dry = flowing && underrun
            return false
        }
        dry = dry || underrun
        stalled++
        if (!dry || stalled < 2 || now < nextRepair) return false
        resetProgress()
        nextRepair = now + 60_000
        routeChanged(now)
        return true
    }
}
