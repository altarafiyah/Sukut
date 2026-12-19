package com.osama.cleanwave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingShortcutTest {
    @Test fun everyProviderCallUsesACompleteAddress() {
        val script = LocalAdb.shortcutScript(0)
        val addresses = Regex("--uri (\\S+)").findAll(script).map { it.groupValues[1] }.toList()
        assertEquals(2, addresses.size)
        addresses.forEach { assertEquals("content://${BuildConfig.APPLICATION_ID}.worker", it) }
    }

    @Test fun permissionIsGrantedOnlyOnceTheWorkerIsReady() {
        val script = LocalAdb.shortcutScript(10)
        val ready = script.indexOf("*state=READY*")
        val grant = script.indexOf("pm grant --user 10 ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS")
        assertTrue(ready in 0 until grant)
        assertTrue(grant < script.indexOf("--method phone-setup"))
    }
}
