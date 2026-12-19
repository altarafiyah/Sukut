package com.osama.cleanwave

/** One retry budget shared by stalled discovery, stale ports and failed handshakes. */
internal object ReconnectPolicy {
    private val intervals = longArrayOf(2000, 5000, 10000, 20000)
    fun delay(round: Int) = intervals.getOrNull(round)
    fun eligible(phone: Boolean, configured: Boolean, ready: Boolean, busy: Boolean,
                 wifi: Boolean, developer: Boolean) =
        phone && configured && !ready && !busy && wifi && developer
    /**
     * Android 15+ lets a boot broadcast start a service but refuses to promote a
     * shortService, which then crashes. Unrestricted battery use is a separate
     * exemption, so those phones still recover without opening Sukut.
     */
    fun waitsForUser(sdk: Int, afterBoot: Boolean, visible: Boolean, unrestricted: Boolean) =
        sdk >= 35 && afterBoot && !visible && !unrestricted
}

/**
 * Collects the signs that Android no longer knows Sukut's key, so trying again cannot work.
 * One refusal is checked once more, because debugging may just be starting. A connection that
 * only closes is a weaker sign. Phones also announce old ports where nothing answers: those
 * attempts say nothing about the key, so they leave the count as it is.
 */
internal class PairingEvidence {
    private var refusals = 0
    private var closed = 0
    fun refused(certain: Boolean) { if (certain) refusals++ else closed++ }
    /** Android accepted the key. */
    fun accepted() { refusals = 0; closed = 0 }
    /** [last]: no further attempt follows, so one clear refusal decides. */
    fun mustPair(last: Boolean = false) = refusals >= 2 || refusals + closed >= 3 || (last && refusals > 0)
    companion object { const val CHECK_AGAIN = 1000L }
}
