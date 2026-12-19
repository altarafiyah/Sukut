package com.osama.cleanwave

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Small pictures of the phone screens that setup talks about. They are drawn with the app's own
 * colours and words, so they follow the theme, language and text direction without image files.
 */
internal object BackgroundPicture {
    fun create(activity: Activity, ui: MobileUi, step: BackgroundAccess.Step): View = frame(activity, ui, 232) { phone ->
        val recents = step.picture == BackgroundAccess.Picture.HOLD_AND_LOCK || step.picture == BackgroundAccess.Picture.MENU_AND_LOCK
        if (recents) recents(activity, ui, phone, step) else rows(activity, ui, phone, step)
    }.apply { tag = "background_picture" }

    /** The Quick Settings panel with Sukut's toggles among the phone's own. */
    fun toggles(activity: Activity, ui: MobileUi, toggles: List<SetupToggles.Toggle>): View = frame(activity, ui, 272) { phone ->
        phone.addView(LinearLayout(activity).apply {
            repeat(4) { addView(FrameLayout(activity).apply {
                addView(View(activity).apply { background = ui.circle(faint(ui, .16f)) }, FrameLayout.LayoutParams(ui.dp(38), ui.dp(38), Gravity.CENTER))
            }, LinearLayout.LayoutParams(0, -2, 1f)) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4); bottomMargin = ui.dp(14) })
        phone.addView(LinearLayout(activity).apply {
            isBaselineAligned = false
            for (toggle in toggles) addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(FrameLayout(activity).apply {
                    addView(ui.icon(toggle.icon, ui.palette.onAccent, 56).apply {
                        val pad = ui.dp(14); setPadding(pad, pad, pad, pad); background = ui.circle(ui.palette.accent)
                    }, FrameLayout.LayoutParams(ui.dp(56), ui.dp(56), Gravity.CENTER))
                    addView(FrameLayout(activity).apply {
                        background = ui.circle(ui.palette.accentContainer).apply { setStroke(ui.dp(2), ui.palette.background) }
                        for ((w, h) in listOf(10 to 2, 2 to 10)) addView(View(activity).apply { background = ui.rounded(ui.palette.onAccentContainer, 1) },
                            FrameLayout.LayoutParams(ui.dp(w), ui.dp(h), Gravity.CENTER))
                    }, FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.BOTTOM or Gravity.END))
                }, LinearLayout.LayoutParams(ui.dp(62), ui.dp(60)))
                addView(ui.text(toggle.name, 12f, true).apply { gravity = Gravity.CENTER_HORIZONTAL },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
    }

    private fun frame(activity: Activity, ui: MobileUi, width: Int, content: (LinearLayout) -> Unit) = FrameLayout(activity).apply {
        // The text beside it already says everything the picture shows.
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        background = ui.rounded(ui.palette.cardAlt, 16)
        clipToOutline = true
        addView(phone(activity, ui).apply(content),
            FrameLayout.LayoutParams(ui.dp(width), -2, Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.dp(14); bottomMargin = -ui.dp(3) })
    }

    /** The top of a phone. Its lower edge runs into the edge of the picture. */
    private fun phone(activity: Activity, ui: MobileUi) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(ui.palette.background); setStroke(ui.dp(2), faint(ui, .35f))
            val r = ui.dp(22).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(10))
        addView(bar(activity, ui, 34, .35f), LinearLayout.LayoutParams(ui.dp(34), ui.dp(5)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(10)
        })
    }

    private fun rows(activity: Activity, ui: MobileUi, phone: LinearLayout, step: BackgroundAccess.Step) {
        phone.addView(placeholder(activity, ui, 84))
        for (label in step.labels) phone.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(40)
            setPaddingRelative(ui.dp(12), ui.dp(7), ui.dp(10), ui.dp(7))
            background = ui.rounded(ui.palette.accentContainer, 12).apply { setStroke(ui.dp(1), ui.palette.accent) }
            addView(ui.text(label, 13f, true, ui.palette.onAccentContainer), LinearLayout.LayoutParams(0, -2, 1f))
            addView(when (step.picture) {
                BackgroundAccess.Picture.SWITCHES -> switchOn(activity, ui)
                BackgroundAccess.Picture.CHOICE -> ui.icon(R.drawable.ic_check_circle, ui.palette.accent, 20)
                else -> ui.icon(R.drawable.ic_chevron, ui.palette.accent, 16)
            }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4); bottomMargin = ui.dp(4) })
        phone.addView(placeholder(activity, ui, 112))
    }

    private fun recents(activity: Activity, ui: MobileUi, phone: LinearLayout, step: BackgroundAccess.Step) {
        phone.addView(LinearLayout(activity).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            addView(appCard(activity, ui), LinearLayout.LayoutParams(0, ui.dp(84), 1f))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER
                    setPaddingRelative(ui.dp(9), ui.dp(5), ui.dp(9), ui.dp(5))
                    background = ui.rounded(ui.palette.accent, 14)
                    addView(ui.icon(R.drawable.ic_lock, ui.palette.onAccent, 16))
                    step.labels.firstOrNull()?.let { label ->
                        addView(ui.text(label, 12f, true, ui.palette.onAccent), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(6) })
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ui.dp(6) })
                addView(FrameLayout(activity).apply {
                    background = ui.rounded(ui.palette.accentContainer, 12).apply { setStroke(ui.dp(2), ui.palette.accent) }
                    addView(ui.brandIcon(34), FrameLayout.LayoutParams(ui.dp(34), ui.dp(34), Gravity.CENTER))
                    if (step.picture == BackgroundAccess.Picture.MENU_AND_LOCK) addView(LinearLayout(activity).apply {
                        repeat(3) { dot -> addView(View(activity).apply { background = ui.circle(ui.palette.accent) },
                            LinearLayout.LayoutParams(ui.dp(4), ui.dp(4)).apply { if (dot > 0) marginStart = ui.dp(3) }) }
                    }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = ui.dp(8); marginEnd = ui.dp(8) })
                }, LinearLayout.LayoutParams(-1, ui.dp(92)))
            }, LinearLayout.LayoutParams(0, -2, 1.5f).apply { marginStart = ui.dp(10); marginEnd = ui.dp(10) })
            addView(appCard(activity, ui), LinearLayout.LayoutParams(0, ui.dp(84), 1f))
        })
    }

    private fun appCard(activity: Activity, ui: MobileUi) = View(activity).apply { background = ui.rounded(faint(ui, .16f), 12) }
    private fun placeholder(activity: Activity, ui: MobileUi, width: Int) = FrameLayout(activity).apply {
        addView(bar(activity, ui, width, .2f), FrameLayout.LayoutParams(ui.dp(width), ui.dp(8), Gravity.CENTER_VERTICAL or Gravity.START))
        setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0)
        layoutParams = LinearLayout.LayoutParams(-1, ui.dp(28))
    }
    private fun bar(activity: Activity, ui: MobileUi, width: Int, strength: Float) = View(activity).apply {
        background = ui.rounded(faint(ui, strength), 4); layoutParams = LinearLayout.LayoutParams(ui.dp(width), ui.dp(8))
    }
    private fun switchOn(activity: Activity, ui: MobileUi) = FrameLayout(activity).apply {
        background = ui.rounded(ui.palette.accent, 10)
        addView(View(activity).apply { background = ui.circle(Color.WHITE) },
            FrameLayout.LayoutParams(ui.dp(14), ui.dp(14), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(3) })
        layoutParams = LinearLayout.LayoutParams(ui.dp(34), ui.dp(20))
    }
    private fun faint(ui: MobileUi, strength: Float) = ThemeColors.mix(ui.palette.cardAlt, ui.palette.primary, strength)
}
