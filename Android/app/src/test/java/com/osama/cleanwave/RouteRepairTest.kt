package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class RouteRepairTest {
    @Test fun controlJitterWhileAudioAdvancesNeverRestartsTheTrack() {
        val r=RouteRepair()
        for (period in listOf(1000L,5000L)) {
            repeat(3600) { i ->
                assertFalse(r.tryRepair(i*period,true,i*period*48,i%4<2))
            }
        }
    }
    @Test fun dryStallRequiresConfirmationAndHasCooldown() {
        val r=RouteRepair()
        assertFalse(r.tryRepair(1000,true,1000,true))
        assertFalse(r.tryRepair(2000,true,1000,false))
        assertTrue(r.tryRepair(3000,true,1000,false))
        repeat(5) { assertFalse(r.tryRepair(4000L+it*1000,true,1000,true)) }
        r.resetProgress()
        repeat(10) { assertFalse(r.tryRepair(70000L+it*1000,false,1000,true)) }
        repeat(10) { assertFalse(r.tryRepair(80000L+it*1000,true,null,true)) }
    }
}
