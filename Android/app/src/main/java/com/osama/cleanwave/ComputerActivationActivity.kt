package com.osama.cleanwave

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** A USB activation request only opens Home. Never issue a playback command here. */
class ComputerActivationActivity:Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!WorkerConnection.ready && UiPrefs.setupCompleted(this)) LocalActivationState.waitForComputer()
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
