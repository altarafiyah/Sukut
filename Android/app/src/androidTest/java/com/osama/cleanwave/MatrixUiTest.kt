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
        check(ctx.getSharedPreferences("cleanwave_ui",0).edit().remove("welcome_060_seen").commit())
    }
    @Test fun updateWelcome() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val prefs = ctx.getSharedPreferences("cleanwave_ui",0)
        val saved = prefs.all
        val keys = listOf("welcome_060_seen","sukut_setup_v1","language")
        try {
            prefs.edit().remove("welcome_060_seen").putBoolean("sukut_setup_v1",false).commit()
            check(!UiPrefs.needsWelcome(ctx))
            UiPrefs.finishSetup(ctx)
            check(!UiPrefs.needsWelcome(ctx))
            prefs.edit().remove("welcome_060_seen").commit()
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
