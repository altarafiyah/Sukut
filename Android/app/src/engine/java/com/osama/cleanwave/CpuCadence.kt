package com.osama.cleanwave

/** Share one model result between the last two blocks of each cycle. */
internal class CpuCadence {
    private var previous = 0
    private var singles = 0
    fun pairNext(level: Int, eligible: Boolean): Boolean {
        if (previous != level || !eligible) singles = 0
        previous = level
        val blocks = when (level) {
            1 -> 16
            2 -> 10
            3 -> 6
            else -> return false
        }
        if (!eligible) return false
        if (singles < blocks - 2) {
            singles++
            return false
        }
        singles = 0
        return true
    }
}
