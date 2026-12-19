package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class IsolationGainTest {
    @Test fun boundedAndMonotonic() {
        assertEquals(1f,IsolationGain.forBin(0f,0f),0f)
        assertEquals(1f,IsolationGain.forBin(2f,1f),0f)
        var previous=1f
        for(i in 0..100) {
            val gain=IsolationGain.forBin(1f,i.toFloat())
            assertTrue(gain in .5f..previous)
            previous=gain
        }
    }
}
