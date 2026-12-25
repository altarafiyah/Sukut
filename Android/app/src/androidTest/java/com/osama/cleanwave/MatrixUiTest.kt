package com.osama.cleanwave

import android.content.Intent
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

/** Smoke checks on each installed AVD. Leaves theme and launcher preferences intact. */
class MatrixUiTest {
    @Test fun prepareWelcomePreview() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("previewWelcome") == "true")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(UiPrefs.setupCompleted(ctx))
        check(ctx.getSharedPreferences("cleanwave_ui",0).edit().remove("welcome_061_seen").commit())
    }
    /** Who already has 0.6.0 sees only what is new, and Smart Mode stays as it was chosen there. */
    @Test fun theWelcomeIsShortAfter060() {
        val ins = InstrumentationRegistry.getInstrumentation(); val ctx = ins.targetContext; val prefs = ctx.getSharedPreferences("cleanwave_ui", 0)
        val seen = prefs.getBoolean("welcome_060_seen", false); val smart = CleanerPrefs.smart(ctx); val language = UiPrefs.language(ctx); val done = prefs.getBoolean("welcome_061_seen", false)
        try {
            for (code in listOf("en", "ar")) for (knew in listOf(true, false)) {
                UiPrefs.setLanguage(ctx, code); prefs.edit().putBoolean("welcome_060_seen", knew).commit(); CleanerPrefs.setSmart(ctx, false)
                val page = ins.openQaScreen(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                lateinit var dialog: android.app.Dialog; ins.runOnMainSync { dialog = ReleaseWelcome.show(page, MobileUi(page)) }; android.os.SystemClock.sleep(700)
                java.io.File(ctx.getExternalFilesDir(null), "welcome-${if (knew) "news" else "older"}-$code.png").outputStream().use { ins.uiAutomation.takeScreenshot()!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                ins.runOnMainSync {
                    val root = dialog.window!!.decorView
                    check((root.findViewWithTag<View>("welcome_smart") == null) == knew)
                    val scroll = root.findViewWithTag<BounceScrollView>("welcome_060"); check(scroll.getChildAt(0).height <= scroll.height) { "it needs no scrolling" }
                    val all = ArrayList<View>(); fun walk(v: View) { all += v; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }; walk(root)
                    all.filterIsInstance<android.widget.TextView>().first { it.text.toString() == page.getString(R.string.welcome_continue_060) }.performClick()
                    check(CleanerPrefs.smart(ctx) != knew) { "Smart Mode" }; page.finish()
                }
                ins.waitForIdleSync()
            }
        } finally { UiPrefs.setLanguage(ctx, language); prefs.edit().putBoolean("welcome_060_seen", seen).putBoolean("welcome_061_seen", done).commit(); CleanerPrefs.setSmart(ctx, smart) }
    }
    @Test fun updateWelcome() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val prefs = ctx.getSharedPreferences("cleanwave_ui",0)
        val saved = prefs.all
        val keys = listOf("welcome_061_seen","sukut_setup_v1","language")
        try {
            prefs.edit().remove("welcome_061_seen").putBoolean("sukut_setup_v1",false).commit()
            check(!UiPrefs.needsWelcome(ctx))
            UiPrefs.finishSetup(ctx)
            check(!UiPrefs.needsWelcome(ctx))
            prefs.edit().remove("welcome_061_seen").commit()
            check(UiPrefs.needsWelcome(ctx))
            UiPrefs.setLanguage(ctx,"ar")
            val page=ins.openQaScreen(Intent(ctx, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            lateinit var dialog:android.app.Dialog
            ins.runOnMainSync {
                check(MobileUi(page).rtl)
                dialog=ReleaseWelcome.show(page,MobileUi(page))
            }
            ins.waitForIdleSync()
            android.os.SystemClock.sleep(600)
            val shot=requireNotNull(ins.uiAutomation.takeScreenshot())
            java.io.File(ctx.getExternalFilesDir(null),"welcome-ar.png").outputStream().use {
                shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
            ins.runOnMainSync {
                dialog.cancel()
                page.finish()
            }
            ins.waitForIdleSync()
            check(!UiPrefs.needsWelcome(ctx))
        } finally {
            val edit=prefs.edit()
            for(key in keys) when(val v=saved[key]) {
                is Boolean -> edit.putBoolean(key,v)
                is String -> edit.putString(key,v)
                else -> edit.remove(key)
            }
            edit.commit()
        }
    }

    @Test fun collapsedSettingsAndConnection() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val page=ins.openQaScreen(Intent(ctx, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            ins.waitForIdleSync()
            ins.runOnMainSync {
                val root=page.window.decorView
                val more=root.findViewWithTag<View>("appearance_more")
                val details=root.findViewWithTag<View>("appearance_details")
                check(details.visibility==View.GONE)
                check(!root.findViewWithTag<View>("background_style").isShown)
                check(root.findViewWithTag<View>("language_choice").isShown)
                check(more.performClick())
                check(details.visibility==View.VISIBLE)
                check(root.findViewWithTag<View>("app_icon_row").isShown)
                check(root.findViewWithTag<View>("background_style").isShown)
                check((root.findViewWithTag<View>("tint_color_option")?.isShown == true) == UiPrefs.tinted(page))
                check(root.findViewWithTag<View>("power_styles") == null)
                check(more.performClick() && !details.isShown)
                val power=PowerButton(page,UiPalette(page))
                for (state in listOf(PowerButton.State.CONNECTING,PowerButton.State.OFF,
                    PowerButton.State.CONNECTING,PowerButton.State.ON)) {
                    power.show(state,state.name)
                    check(power.state==state)
                    power.layout(0,0,180,180)
                    val bitmap=android.graphics.Bitmap.createBitmap(180,180,android.graphics.Bitmap.Config.ARGB_8888)
                    power.draw(android.graphics.Canvas(bitmap))
                    check(bitmap.getPixel(90,90)!=0)
                    bitmap.recycle()
                }
            }
        } finally { ins.runOnMainSync { page.finish() } }
    }
}
