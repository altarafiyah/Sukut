package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class ReconnectPolicyTest {
    @Test fun retriesAreBounded() {
        assertEquals(listOf(2000L,5000L,10000L,20000L,null), (0..4).map(ReconnectPolicy::delay))
    }
    @Test fun aRemovedPairingIsRecognisedQuicklyButNotFromOneAnswer() {
        fun evidence(vararg certain: Boolean) = PairingEvidence().apply { certain.forEach(::refused) }
        assertFalse(evidence().mustPair()); assertFalse(evidence(true).mustPair())
        assertTrue(evidence(true, true).mustPair()); assertTrue(evidence(true, false, false).mustPair())
        assertFalse(evidence(false, false).mustPair()); assertTrue(evidence(false, false, false).mustPair())
    }
    @Test fun oneClearRefusalDecidesWhenNoAttemptIsLeft() {
        assertFalse(PairingEvidence().mustPair(last = true))
        assertFalse(PairingEvidence().apply { refused(false) }.mustPair(last = true))
        assertTrue(PairingEvidence().apply { refused(true) }.mustPair(last = true))
    }
    @Test fun anAcceptedKeyForgetsEarlierRefusals() {
        assertFalse(PairingEvidence().apply { refused(true); accepted(); refused(true) }.mustPair())
    }
    @Test fun calibrationRunsOncePerActivation() {
        assertTrue(SmartTuner.due(measured = false, measuredFor = 0, worker = 0))
        assertFalse(SmartTuner.due(measured = true, measuredFor = 0, worker = 0))
        assertTrue(SmartTuner.due(measured = true, measuredFor = 0, worker = 41))
        assertFalse(SmartTuner.due(measured = true, measuredFor = 41, worker = 41))
        assertTrue(SmartTuner.due(measured = true, measuredFor = 41, worker = 42))
    }
    @Test fun noPcUnconfiguredDuplicateOfflineOrDeveloperOffStarts() {
        for (mask in 0..63) {
            fun bit(i:Int) = mask and (1 shl i) != 0
            assertEquals(mask == 51, ReconnectPolicy.eligible(bit(0),bit(1),bit(2),bit(3),bit(4),bit(5)))
        }
    }
    @Test fun onlyAnUnopenedRestrictedPhoneOnAndroid15OrLaterWaitsAfterBoot() {
        for (sdk in 29..37) for (mask in 0..7) {
            fun bit(i:Int) = mask and (1 shl i) != 0
            val (boot, visible, unrestricted) = Triple(bit(0), bit(1), bit(2))
            assertEquals("sdk=$sdk mask=$mask", sdk >= 35 && boot && !visible && !unrestricted,
                ReconnectPolicy.waitsForUser(sdk, boot, visible, unrestricted))
        }
    }
    @Test fun wifiAndUpdateRecoveryNeverWaitWithoutABoot() {
        for (sdk in 29..37) assertFalse(ReconnectPolicy.waitsForUser(sdk, false, false, false))
    }
}
