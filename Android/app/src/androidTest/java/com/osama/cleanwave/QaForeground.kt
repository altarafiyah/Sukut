package com.osama.cleanwave

// Some tablets require a visible app before instrumentation can launch internal activities.
internal fun android.app.Instrumentation.openQaScreen(intent: android.content.Intent): android.app.Activity {
    if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("foreground") == "true") {
        val pkg = targetContext.packageName
        val launcher = requireNotNull(targetContext.packageManager.getLaunchIntentForPackage(pkg)?.component)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(
            "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${launcher.flattenToString()}"
        )).use { it.readBytes() }
        android.os.SystemClock.sleep(750)
    }
    return startActivitySync(intent)
}

/** Sukut's own window showing [text]. On tablets the taskbar can be Android's "active" window. */
internal fun android.app.Instrumentation.sukutWindowWith(text: String): android.view.accessibility.AccessibilityNodeInfo? {
    uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
        flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
    }
    return uiAutomation.windows.mapNotNull { it.root }
        .firstOrNull { it.packageName == targetContext.packageName && it.findAccessibilityNodeInfosByText(text).isNotEmpty() }
}

/** The engine settings on a page of their own. Setup no longer shows them; Home opens them in a sheet. */
internal fun android.app.Instrumentation.showPerformanceOn(page: android.app.Activity): android.app.Activity {
    runOnMainSync { page.setContentView(MobileUi(page).run { scroll(root().apply { addView(EnginePerformance.choices(page)); addView(EnginePerformance.effectsCard(page)) }) }) }
    waitForIdleSync(); return page
}
