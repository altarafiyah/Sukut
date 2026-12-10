package com.osama.cleanwave

/** Pair the last two blocks of each 5, 4, 3 or 2 block cycle. Never reuse twice in a row. */
internal class CpuCadence {
    private var previous = 0
    private var singles = 0
    fun pairNext(level: Int, eligible: Boolean): Boolean {
        if (previous != level || !eligible) singles = 0
        previous = level
        if (!eligible || level == 0) return false
        if (singles < 4 - level) { singles++; return false }
        singles = 0
        return true
    }
}
