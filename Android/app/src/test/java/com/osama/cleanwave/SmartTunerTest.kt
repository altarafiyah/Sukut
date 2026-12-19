package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class SmartTunerTest {
    @Test fun calibrationRejectsOutliersAndBoundsTheFloor() {
        val fast = LongArray(40) { 8_000_000 }
        fast[0] = 300_000_000
        assertEquals(1,SmartTuner.baseline(fast))
        assertEquals(2,SmartTuner.baseline(LongArray(40) { 16_000_000 }))
        assertEquals(3,SmartTuner.baseline(LongArray(40) { 21_000_000 }))
    }
    @Test fun sustainedPressureUsesBufferFirstThenRestoresFilteringFirst() {
        val t = SmartTuner(1)
        var time = 0L
        var count = 0L
        fun poll(bad: Boolean) {
            time += 1000
            count += if (bad) 5 else 0
            t.observe(time, time/20, count, false)
        }
        poll(false)
        poll(true)
        assertEquals(2,t.profile)
        repeat(5) { poll(true) }
        assertEquals(3,t.profile)
        repeat(5) { poll(true) }
        assertEquals(0,t.cpu)
        poll(true)
        assertEquals(1,t.cpu)
        repeat(100) { poll(true) }
        assertEquals(3,t.cpu)
        repeat(60) { poll(false) }
        assertEquals(0,t.cpu)
        assertEquals(3,t.profile)
        repeat(90) { poll(false) }
        assertEquals(1,t.profile)
    }
    @Test fun standbyResetsAndFrequentHealthReadsDoNotEscalate() {
        val t = SmartTuner(2)
        repeat(50) { t.observe(it*1000L, 20, it*3L, true) }
        t.observe(50000,40,0,false)
        repeat(8) { t.observe(50000+it*100L,40+it.toLong(),it.toLong(),false) }
        assertEquals(2,t.profile)
        t.observe(51000,80,1,false)
        t.observe(52000,100,1,false)
        assertEquals(2,t.profile)
        repeat(60) { t.observe(53000+it*1000L,120+it*50L,1,false) }
        assertEquals(2,t.profile)
    }
    @Test fun fallbackAndRetryCountersCountEvenWithoutDryOutput() {
        val t=SmartTuner(1)
        for (i in 0..2) t.sample(i*1000L,"engine=StereoSeparator; packets=${50*i}; fallback_events=${i/2}; recovery_probe_failures=${(i+1)/2}",0,false)
        assertEquals(2,t.profile)
        assertEquals(0,t.cpu)
    }
}
