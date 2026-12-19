package com.osama.cleanwave

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

class ActivationWaveTest {
    @Test fun previewButton() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        if (InstrumentationRegistry.getArguments().getString("captureWave") != "true") return
        val page=ins.openQaScreen(android.content.Intent(ctx,SettingsActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val dir=java.io.File(ctx.getExternalFilesDir(null),"wave-preview").apply { mkdirs() }
        lateinit var button: PowerButton
        try {
            ins.runOnMainSync {
                button=PowerButton(page,UiPalette(page))
                page.setContentView(button,android.widget.FrameLayout.LayoutParams(320,320))
                button.show(PowerButton.State.CONNECTING,"Connecting")
            }
            val start=SystemClock.uptimeMillis()
            val bitmap=Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888)
            repeat(90) { frame ->
                SystemClock.sleep((start+frame*40L-SystemClock.uptimeMillis()).coerceAtLeast(0))
                ins.runOnMainSync {
                    if(frame==60) button.show(PowerButton.State.OFF,"Ready")
                    bitmap.eraseColor(UiPalette(page).background)
                    button.draw(Canvas(bitmap))
                }
                java.io.File(dir,"$frame.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
        } finally { ins.runOnMainSync { page.finish() } }
    }

    @Test fun centeredAndCompletes() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val wave = ActivationWave(ctx)
        fun render(motion:Boolean): Pair<Bitmap,Float> {
            val b = Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val amount = wave.draw(c,160f,160f,124f,0xff269de0.toInt(),0xff269de0.toInt(),false,motion)
            return b to amount
        }
        fun connecting(motion:Boolean): Bitmap {
            val b = Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888)
            val c=Canvas(b)
            check(wave.draw(c,160f,160f,124f,0xff269de0.toInt(),0xff269de0.toInt(),true,motion)==0f)
            return b
        }
        wave.begin()
        val fixed=connecting(false)
        val ink=ArrayList<Pair<Int,Int>>()
        for(x in 90..230) for(y in 112..208) if ((fixed.getPixel(x,y) ushr 24)>128) ink.add(x to y)
        check(ink.size>1000)
        check(kotlin.math.abs(ink.minOf{it.first}+ink.maxOf{it.first}-320)<=4)
        check(kotlin.math.abs(ink.minOf{it.second}+ink.maxOf{it.second}-320)<=4)
        SystemClock.sleep(220)
        val first=connecting(true)
        SystemClock.sleep(260)
        val second=connecting(true)
        check(!first.sameAs(second))
        check(fixed.sameAs(connecting(false)))
        wave.complete()
        SystemClock.sleep(210)
        val mid=render(true).second
        check(mid>0f && mid<1f)
        SystemClock.sleep(300)
        check(render(true).second==1f)
        wave.begin()
        wave.complete()
        check(render(false).second==1f)
    }
}
