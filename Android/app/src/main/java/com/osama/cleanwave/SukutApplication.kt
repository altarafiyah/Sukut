package com.osama.cleanwave

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Only active audio polls, less often when no app screen is visible. */
class SukutApplication : Application(), Application.ActivityLifecycleCallbacks {
    companion object {
        @Volatile var uiVisible = false
            private set
    }
    private var started = 0
    override fun onCreate() {
        super.onCreate()
        UiPrefs.prepareAppearance(this)
        CleanerPrefs.prepareNewEngine(this)
        registerActivityLifecycleCallbacks(this)
        if (android.os.Build.VERSION.SDK_INT >= 30) recovery.observe()
        // The worker came back after Sukut lost it while filtering: turn filtering on again.
        WorkerConnection.addListener { android.os.Handler(android.os.Looper.getMainLooper()).post {
            resumeIfWanted()
            if (WorkerConnection.ready && uiVisible && UiPrefs.setupCompleted(this)) DeviceCalibration.start(this)
        } }
        AppIcon.repair(this)
    }
    internal val recovery = WirelessRecovery(this)
    private fun resumeIfWanted() {
        if (!WorkerConnection.ready || !CleanerPrefs.resumeAfterWorkerPending(this) || CleanerService.isAlive) return
        // Android may refuse a background start; then the next time Home opens it starts.
        PlaybackController.enable(this) { PowerActivationRequest.request() }
    }
    override fun onActivityStarted(activity: Activity) {
        uiVisible = ++started > 0
        if (started == 1) recovery.foreground()
    }
    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0); uiVisible = started > 0
        // A new launcher icon is applied only after the user has left Sukut.
        if (started == 0 && !activity.isChangingConfigurations) AppIcon.applyPending(this)
    }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
