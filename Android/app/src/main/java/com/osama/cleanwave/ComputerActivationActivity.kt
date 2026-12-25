package com.osama.cleanwave

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * The computer opens this page before it activates the phone. It only shows the way: never issue a playback
 * command here. A guide that is open stays open, on its own page, and shows the connection itself.
 */
class ComputerActivationActivity:Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!WorkerConnection.ready) LocalActivationState.waitForComputer()
        if (!AppNavigation.resumeActivationHost(this)) startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
