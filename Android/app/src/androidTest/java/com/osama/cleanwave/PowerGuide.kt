package com.osama.cleanwave

import android.app.Instrumentation
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** This entire screen lives in the instrumentation APK. */
internal class PowerGuide(private val ins: Instrumentation) {
    private val page = ins.openQaScreen(Intent(ins.targetContext,SettingsActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    private val ar = page.resources.configuration.locales[0].language == "ar"
    private fun t(en:String,arabic:String) = if(ar) arabic else en
    private val start = CountDownLatch(1)
    private val done = CountDownLatch(1)
    private var stop = false
    val cancelled get() = stop || page.isFinishing || page.isDestroyed
    private lateinit var prompt: TextView
    private lateinit var note: TextView
    private lateinit var action: TextView
    fun waitForStart():Boolean {
        ins.runOnMainSync {
            val ui=MobileUi(page)
            page.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val box=LinearLayout(page).apply {
                orientation=LinearLayout.VERTICAL
                gravity=Gravity.CENTER
                setBackgroundColor(ui.background)
                setPadding(ui.dp(26),ui.dp(50),ui.dp(26),ui.dp(50))
                addView(ui.icon(R.drawable.ic_fast_output,ui.accent,52))
                addView(ui.space(18))
                addView(ui.text(t("USB charging test","اختبار الشحن عبر USB"),18f,true,ui.accent))
                addView(ui.space(22))
                prompt=ui.text(t("Keep USB connected","أبقِ الكابل موصولًا"),26f,true).apply {
                    gravity=Gravity.CENTER
                    accessibilityLiveRegion=android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                addView(prompt)
                addView(ui.space(16))
                note=ui.text(t("Listen to the sample. Wait for the unplug and reconnect prompts. Only test counters are saved.",
                    "استمع إلى المقطع وانتظر تعليمات فصل الكابل وإعادة توصيله. تُحفظ نتائج الاختبار فقط."),16f,false,ui.secondary).apply { gravity=Gravity.CENTER }
                addView(note)
                addView(ui.space(28))
                action=ui.button(R.string.cancel,0,MobileUi.Tone.FILLED) {
                    if(start.count>0) {
                        prompt.text=t("Starting…","جارٍ البدء…")
                        action.text=page.getString(R.string.cancel)
                        start.countDown()
                    } else { stop=true; done.countDown() }
                }
                action.text=t("Start test","بدء الاختبار")
                addView(action,LinearLayout.LayoutParams(-1,-2))
            }
            page.setContentView(android.widget.ScrollView(page).apply { isFillViewport=true; addView(box) })
        }
        repeat(900) {
            if(cancelled) return false
            if(start.await(1,TimeUnit.SECONDS)) return true
        }
        return false
    }
    fun show(step:Int,n:Int) {
        if(cancelled) return
        ins.runOnMainSync {
            prompt.text=when(step) {
                0 -> t("Keep USB connected","أبقِ الكابل موصولًا")
                1 -> t("Unplug USB now","افصل الكابل الآن")
                2 -> t("Stay unplugged","اترك الكابل مفصولًا")
                3 -> t("Reconnect USB now","أعِد توصيل الكابل الآن")
                else -> t("Keep USB connected","أبقِ الكابل موصولًا")
            }
            note.text=when(step) {
                1 -> t("Wait for the next instruction.","انتظر التعليمات التالية.")
                3 -> t("Use the same computer port.","استخدم المنفذ نفسه في الكمبيوتر.")
                else -> t("$n seconds remaining","الوقت المتبقي بالثواني  $n")
            }
        }
    }
    fun finish(ok:Boolean) {
        if(cancelled) return
        ins.runOnMainSync {
            prompt.text=if(ok)t("Report saved","تم حفظ التقرير") else t("Incomplete test","الاختبار غير مكتمل")
            note.text=t("Leave USB connected for review.","اترك الكابل موصولًا لقراءة التقرير.")
            action.text=t("Done","تم")
        }
        repeat(120) { if(cancelled || done.await(1,TimeUnit.SECONDS)) return }
    }
}
