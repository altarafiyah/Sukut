package com.osama.cleanwave

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.*
import android.widget.*
import kotlin.math.*

internal object ReleaseWelcome {
    fun show(activity: Activity, ui: MobileUi): Dialog {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val scroll = BounceScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            background = ui.rounded(ui.cardColor, 28)
            clipToOutline = true
            tag = "welcome_060"
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (ui.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        scroll.addView(body)
        body.addView(Cover(activity), LinearLayout.LayoutParams(-1,ui.dp(if (ui.short) 80 else 104)))
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(22),ui.dp(16),ui.dp(22),ui.dp(14))
        }
        body.addView(content)
        content.addView(ui.text(R.string.welcome_title_060,21f,true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            isAccessibilityHeading = true
        })
        fun feature(icon:Int, title:Int, description:Int, tint:Int) {
            val row = LinearLayout(activity).apply { gravity = Gravity.TOP }
            val badge = ImageView(activity).apply {
                setImageResource(icon)
                if (icon != R.drawable.ic_smart_brain) setColorFilter(tint)
                background = ui.circle(ThemeColors.mix(ui.cardColor,tint,.14f))
                setPadding(ui.dp(9),ui.dp(9),ui.dp(9),ui.dp(9))
            }
            row.addView(badge,LinearLayout.LayoutParams(ui.dp(40),ui.dp(40)).apply { marginEnd = ui.dp(12) })
            row.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.text(title,16f,true))
                addView(ui.text(description,14f,color=ui.secondary))
            },LinearLayout.LayoutParams(0,-2,1f))
            content.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin = ui.dp(14) })
        }
        // Someone who already has 0.6.0 only sees what is new since then.
        val news = UiPrefs.knew060(activity)
        feature(R.drawable.home_folder,R.string.welcome_files_060,R.string.welcome_files_body_060,ui.accent)
        if (!news) feature(R.drawable.ic_amplify,R.string.welcome_louder_060,R.string.welcome_louder_body_060,ui.accent)
        // On unless the user says otherwise: Continue applies it.
        val smart = SukutSwitch(activity).apply {
            tag = "welcome_smart"; isChecked = true
            contentDescription = activity.getString(R.string.welcome_recommended_060)
        }
        if (!news) content.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(ui.palette.accentContainer,18)
            setPaddingRelative(ui.dp(12),ui.dp(12),ui.dp(12),ui.dp(12))
            addView(ImageView(activity).apply { setImageResource(R.drawable.ic_smart_brain) },
                LinearLayout.LayoutParams(ui.dp(26),ui.dp(26)).apply { marginEnd = ui.dp(12) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.text(R.string.welcome_recommended_060,16f,true,ui.palette.onAccentContainer))
                addView(ui.text(R.string.welcome_recommended_body_060,14f,color=ui.secondary))
            },LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd = ui.dp(12) })
            addView(smart,LinearLayout.LayoutParams(-2,-2))
            setOnClickListener { smart.toggle() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(-1,-2).apply { topMargin = ui.dp(16) })
        fun done() {
            if (!news) { CleanerPrefs.setSmart(activity,smart.isChecked); if (smart.isChecked) DeviceCalibration.start(activity) }
            UiPrefs.dismissWelcome(activity); dialog.dismiss()
        }
        content.addView(ui.button(R.string.welcome_continue_060,0,MobileUi.Tone.FILLED) { done() },
            LinearLayout.LayoutParams(-1,-2).apply { topMargin=ui.dp(18) })
        content.addView(ui.button(R.string.welcome_rate_061,R.drawable.ic_rate_sukut,MobileUi.Tone.PLAIN) {
            val link=Uri.parse((if (BuildConfig.APP_GALLERY) "appmarket://details?id=" else "https://play.google.com/store/apps/details?id=")+activity.packageName)
            fun launch(pkg:String?):Boolean = try { activity.startActivity(Intent(Intent.ACTION_VIEW,link).setPackage(pkg)); true }
                catch (_: android.content.ActivityNotFoundException) { false }
            if (launch(if (BuildConfig.APP_GALLERY) "com.huawei.appmarket" else "com.android.vending") || launch(null)) done()
            else Toast.makeText(activity,if (BuildConfig.APP_GALLERY) R.string.welcome_failed_appgallery else R.string.welcome_failed_061,Toast.LENGTH_SHORT).show()
        }.apply { tag = "welcome_rate" },LinearLayout.LayoutParams(-1,-2).apply { topMargin=ui.actionGapPx })
        dialog.setContentView(scroll)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnCancelListener { UiPrefs.dismissWelcome(activity) }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.76f)
            setTitle(activity.getString(R.string.welcome_title_060))
        }
        dialog.show()
        dialog.window?.setLayout(min(ui.dp(520),activity.resources.displayMetrics.widthPixels-ui.dp(32)), -2)
        return dialog
    }

    /** A static, resolution-independent illustration using the launcher artwork. */
    private class Cover(context:Context): View(context) {
        private val mark = context.getDrawable(AppIcon.markResource(AppIcon.DEFAULT_MARK))!!.mutate()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun onDraw(c: Canvas) {
            val w=width.toFloat()
            val h=height.toFloat()
            val x=w*.5f
            val y=h*.5f
            p.shader=RadialGradient(x,y,w*.62f,0xff164268.toInt(),0xff080e22.toInt(),Shader.TileMode.CLAMP)
            c.drawRect(0f,0f,w,h,p)
            p.style=Paint.Style.STROKE
            p.shader=LinearGradient(0f,0f,w,0f,intArrayOf(0xff64f3c6.toInt(),0xff56dfff.toInt(),0xffa798ff.toInt()),null,Shader.TileMode.CLAMP)
            for (i in 0..13) {
                val k=i/13f
                p.strokeWidth=h*.009f
                p.alpha=65+i*10
                path.rewind()
                path.moveTo(-2f,h*(.37f+k*.55f))
                path.cubicTo(w*.26f,h*(-.3f+k),w*.32f,h*(1.3f-k),x,y)
                path.cubicTo(w*.72f,h*(k-.2f),w*.8f,h*(1.25f-k),w+2f,h*(.74f-k*.55f))
                c.drawPath(path,p)
            }
            p.shader=null
            p.style=Paint.Style.FILL
            p.color=0xff0a152b.toInt()
            c.drawCircle(x,y,h*.386f,p)
            p.style=Paint.Style.STROKE
            p.color=0x9963dafa.toInt()
            c.drawCircle(x,y,h*.39f,p)
            val side=(h*.56f).toInt()
            mark.setBounds(x.toInt()-side,y.toInt()-side,x.toInt()+side,y.toInt()+side)
            mark.draw(c)
        }
    }
}
