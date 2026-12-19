package com.osama.cleanwave

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.provider.Settings

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as SukutApplication
        val pending = goAsync()
        app.recovery.request { pending.finish() }
    }
}

/** Coalesce system callbacks on the main thread. Never launch Settings from the background. */
internal class WirelessRecovery(private val app: SukutApplication) {
    private val main = Handler(Looper.getMainLooper())
    private val keys = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var deferred = false
    /** Started by the boot broadcast and not opened since. */
    private var afterBoot = false
    private val check = Runnable { request() }
    private var wireless = false
    fun observe() {
        wireless = DeveloperOptionsControl.wirelessEnabled(app)
        app.contentResolver.registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"), false,
            object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    val enabled = DeveloperOptionsControl.wirelessEnabled(app)
                    if (enabled && !wireless) schedule()
                    wireless = enabled
                }
            })
        val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(wifi,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { main.post { schedule() } }
                })
        }
    }

    private fun schedule() {
        main.removeCallbacks(check)
        main.postDelayed(check, 1200)
    }

    fun foreground() {
        afterBoot = false
        if (deferred) { deferred = false; schedule() }
    }
    fun bootCompleted() { if (!SukutApplication.uiVisible) afterBoot = true }
    /** Android refused the service: one new attempt the next time Sukut is opened. */
    fun deferUntilOpened() { deferred = true }

    private fun waitsForUser() = ReconnectPolicy.waitsForUser(android.os.Build.VERSION.SDK_INT, afterBoot,
        SukutApplication.uiVisible, afterBoot && BackgroundAccess.unrestricted(app))

    private fun eligible() = ReconnectPolicy.eligible(
        DeveloperOptionsControl.usesWireless(app), UiPrefs.setupCompleted(app),
        WorkerConnection.ready, LocalActivationState.busy, DeveloperOptionsControl.wifiConnected(app),
        DeveloperOptionsControl.developerEnabled(app))

    fun request(done: () -> Unit = {}) {
        if (!eligible()) { done(); return }
        // Only the user can pair again. Home and one notification already say so.
        if (PairingLost.get(app)) { done(); return }
        // Before any settings change, so nothing appears on screen after a restart.
        if (waitsForUser()) {
            deferred = true
            android.util.Log.i("SukutRecovery", "Reconnection waits until Sukut is opened after boot")
            done(); return
        }
        keys.execute {
            val saved = runCatching { LocalAdbIdentity.exists() }.getOrNull()
            main.post {
                try {
                    if (!eligible()) return@post
                    if (saved != true) { deferred = saved == null; return@post }
                    if (!DeveloperOptionsControl.wirelessEnabled(app) && DeveloperOptionsControl.available(app)) {
                        runCatching { Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 1) }
                    }
                    if (DeveloperOptionsControl.wirelessEnabled(app)) {
                        deferred = !DeveloperOptionsControl.activateQuietly(app)
                    }
                } finally { done() }
            }
        }
    }
}
