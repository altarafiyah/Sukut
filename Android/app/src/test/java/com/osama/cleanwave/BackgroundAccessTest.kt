package com.osama.cleanwave

import org.junit.Assert.*
import org.junit.Test

class BackgroundAccessTest {
    @Test fun eachBrandGetsItsOwnSteps() {
        for (maker in listOf("Xiaomi", "Redmi", "POCO")) assertEquals(BackgroundAccess.Family.XIAOMI, BackgroundAccess.family(maker))
        for (maker in listOf("realme", "OPPO", "OnePlus")) assertEquals(BackgroundAccess.Family.OPPO, BackgroundAccess.family(maker))
        for (maker in listOf("samsung", "Google", "vivo", "", "unknown")) assertEquals(BackgroundAccess.Family.STANDARD, BackgroundAccess.family(maker))
    }
    @Test fun pageIsSkippedOnlyWhenNothingIsLeftToDo() {
        assertFalse(BackgroundAccess.needed(BackgroundAccess.Family.STANDARD, true))
        assertTrue(BackgroundAccess.needed(BackgroundAccess.Family.STANDARD, false))
        // Autostart and the recents lock cannot be read back.
        assertTrue(BackgroundAccess.needed(BackgroundAccess.Family.XIAOMI, true))
        assertTrue(BackgroundAccess.needed(BackgroundAccess.Family.OPPO, true))
    }
}
