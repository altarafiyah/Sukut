package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class PlaybackUpgradeTest {
    @Test fun qualityLevelsNeverReuseTwoConsecutiveBlocks() {
        for (level in 0..3) {
            val cadence = CpuCadence()
            var hops = 0
            var calls = 0
            while (hops < 240) {
                hops += if (cadence.pairNext(level, true)) 2 else 1
                calls++
            }
            assertEquals(240, hops)
            assertEquals(listOf(240,225,216,200)[level], calls)
            assertFalse(cadence.pairNext(level, false))
        }
    }
    @Test fun routeRepairPrecedesAdviceAndIsRateLimited() {
        val repair = RouteRepair()
        repair.routeChanged(500)
        assertFalse(repair.tryRepair(1000,true,100,true))
        assertFalse(repair.tryRepair(2000,true,100,true))
        assertTrue(repair.tryRepair(3000,true,100,false))
        assertFalse(repair.canAdvise(46_000))
        repeat(3) { assertFalse(repair.tryRepair(48_000L+it*1000,true,200,true)) }
        assertTrue(repair.canAdvise(51_000))
        assertTrue(repair.tryRepair(64_000,true,200,true))
    }
    @Test fun speakerDataIsBoundedToTheTestAndDistinguishesMissingEvidence() {
        val off = GapProbe()
        val on = GapProbe()
        repeat(15) { off.position((it % 5) * 250); on.position(it * 250) }
        assertEquals("none observed", off.result(false))
        assertEquals("unknown", on.result(true))
        on.record(0,0,0,200)
        assertEquals("none observed", on.result(true))
        on.record(2,1,3,50)
        assertEquals("possible", on.result(true))
        repeat(6) { off.position(1000) }
        assertEquals(1,off.stalls)
        val text = SpeakerTestReport.format(true,true,null,false,true,off,on,2,3,true)
        assertTrue(text.contains("Filter on: cuts out"))
        assertTrue(text.contains("underruns=2, filter pauses=1, failed probes=3"))
        assertTrue(text.contains("level=2, buffer=Maximum, effects=true"))
    }
}
