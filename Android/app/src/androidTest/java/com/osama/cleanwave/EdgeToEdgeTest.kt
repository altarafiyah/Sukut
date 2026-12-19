package com.osama.cleanwave

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Every page stays clear of the system bars at both ends of its scroll range. Captures the
 * pages too, so a run on the previous APK (-e shots before) can be compared by eye.
 * Rotation, navigation mode and font size come from the host.
 */
class EdgeToEdgeTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val shots = File(context.getExternalFilesDir(null), "edge-" + args.getString("shots", "after"))
    private val problems = mutableListOf<String>()

    @Test fun pagesAndDialogsClearTheSystemBars() {
        assumeTrue(args.getString("sukutAvd") == "true")
        shots.mkdirs()
        val language = UiPrefs.language(context); val theme = UiPrefs.theme(context)
        val welcome = context.getSharedPreferences("cleanwave_ui", 0); val method = UiPrefs.activationMethod(context)
        // Stays underneath: Android blocks launches from a test that has no visible page.
        val base = ins.openQaScreen(Intent(context, SpeakerTestActivity::class.java)
            .setAction("qa.base") // Opening this page again must create it, not reuse this one.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            // The recovery page closes itself once a worker is ready, and phone recovery would start one.
            UiPrefs.setActivationMethod(context, WorkerGuide.WINDOWS)
            context.contentResolver.call(android.net.Uri.parse("content://${context.packageName}.worker"), "deactivate", null, null)
            welcome.edit().putBoolean("sukut_setup_v1", true).putBoolean("welcome_060_seen", true).commit()
            for ((locale, mode) in listOf("en" to UiPrefs.THEME_LIGHT, "ar" to UiPrefs.THEME_DARK)) {
                UiPrefs.setLanguage(context, locale); UiPrefs.setTheme(context, mode)
                for (type in listOf(MainActivity::class.java, SettingsActivity::class.java, SetupActivity::class.java,
                    LocalActivationActivity::class.java, ReactivationActivity::class.java, SpeakerTestActivity::class.java)) {
                    val page = open(type)
                    try { check(page, "$locale-${type.simpleName}") } finally { ins.runOnMainSync { page.finish() } }
                }
                val host = open(SettingsActivity::class.java)
                try {
                    dialog(host, "$locale-Help") { AudioHelp.showHome(host) }
                    dialog(host, "$locale-Welcome") { ReleaseWelcome.show(host, MobileUi(host)) }
                } finally { ins.runOnMainSync { host.finish() } }
            }
        } finally { ins.runOnMainSync { base.finish() }; UiPrefs.setLanguage(context, language); UiPrefs.setTheme(context, theme); UiPrefs.setActivationMethod(context, method) }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun open(type: Class<out Activity>) = ins.startActivitySync(Intent(context, type)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).also { settle() }
    private fun settle() { ins.waitForIdleSync(); SystemClock.sleep(650) }

    private fun check(page: Activity, name: String) {
        val decor = page.window.decorView
        lateinit var bars: IntArray
        ins.runOnMainSync { bars = MobileUi.systemBars(decor.rootWindowInsets) }
        shoot("$name-top")
        ins.runOnMainSync { texts(decor).forEach { (label, box) -> if (box.top < bars[1]) problems += "$name: '$label' under the status bar" } }
        ins.runOnMainSync { all(decor).filterIsInstance<ScrollView>().forEach { it.scrollTo(0, it.getChildAt(0).height) } }
        settle(); shoot("$name-end")
        ins.runOnMainSync {
            val limit = decor.height - bars[3]
            texts(decor).forEach { (label, box) ->
                if (box.bottom > limit) problems += "$name: '$label' ends at ${box.bottom}, bar starts at $limit"
                if (box.left < bars[0] || box.right > decor.width - bars[2]) problems += "$name: '$label' under a side bar or cutout"
            }
        }
    }
    private fun dialog(host: Activity, name: String, show: () -> Dialog) {
        lateinit var dialog: Dialog
        ins.runOnMainSync { dialog = show() }
        settle(); shoot(name)
        ins.runOnMainSync {
            val bars = MobileUi.systemBars(host.window.decorView.rootWindowInsets)
            val screen = host.window.decorView.let { root -> IntArray(2).also(root::getLocationOnScreen)[1] + root.height }
            val root = dialog.window!!.decorView
            all(root).filter { it.isClickable && it.isShown }.forEach {
                val at = IntArray(2); it.getLocationOnScreen(at); val box = Rect()
                if (it.getGlobalVisibleRect(box) && at[1] + box.height() > screen - bars[3]) problems += "$name: a control is under the navigation bar"
            }
            dialog.dismiss()
        }
    }
    private fun all(view: View): List<View> = buildList {
        add(view); if (view is ViewGroup) for (i in 0 until view.childCount) addAll(all(view.getChildAt(i)))
    }
    /** Only what is drawn: a clipped or scrolled-away label reports its visible part. */
    private fun texts(root: View) = all(root).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotBlank() }
        .mapNotNull { view -> Rect().takeIf(view::getGlobalVisibleRect)?.let { view.text.toString().take(30) to it } }
    private fun shoot(name: String) {
        val bitmap = ins.uiAutomation.takeScreenshot() ?: return
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
