package com.osama.cleanwave

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run on a dedicated emulator before and after adb install -r. No pairing codes. */
class ReconnectDeviceTest {
    @Test fun identitySurvivesReplacement() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("sukutAvd") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val marker = File(context.noBackupFilesDir, "qa-before-update")
        val before = args.getString("phase") == "before"
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val publicKey = requireNotNull(store.getCertificate("SukutLocalAdbV2")).publicKey
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
        if (before) marker.writeBytes(digest)
        else {
            LocalAdbIdentity(create = false).checkSaved(context)
            assertTrue(digest.contentEquals(marker.readBytes()))
            assertTrue(marker.delete())
        }
    }
}
