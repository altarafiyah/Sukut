package com.osama.cleanwave

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The launcher icon chooser: a preview, the designs three in a row and the colours four in a row. */
internal object AppIconPicker {
    fun name(context: Context) = context.getString(AppIcon.markName(AppIcon.mark(context))) + (if (context.resources.configuration.locales[0].language == "ar") "، " else ", ") +
        context.getString(AppIcon.colorName(AppIcon.color(context)))

    fun show(activity: Activity, onChange: () -> Unit): Dialog {
        val ui = MobileUi(activity)
        val preview = ImageView(activity).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val current = ui.text("", 14f, color = ui.secondary).apply { tag = "app_icon_current" }
        val marks = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; tag = "app_icon_marks" }
        val colors = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; tag = "app_icon_colors" }
        fun fill() {
            val mark = AppIcon.mark(activity); val color = AppIcon.color(activity)
            fun choose(newMark: String, newColor: String) {
                if (newMark == mark && newColor == color) return
                AppIcon.choose(activity, newMark, newColor); fill(); onChange()
            }
            preview.setImageDrawable(AppIcon.tile(activity)); current.text = name(activity)
            grid(ui, marks, AppIcon.MARKS, 3) { key ->
                val art = ImageView(activity).apply { setImageDrawable(AppIcon.tile(activity, key, color)) }
                option(ui, art, 60, AppIcon.markName(key), key == mark) { choose(key, color) }
            }
            // A visible ring keeps the dark colours readable on a dark sheet.
            val ring = ThemeColors.mix(ui.cardColor, ui.primary, .38f)
            grid(ui, colors, AppIcon.COLORS, 4) { (key, value) ->
                val dot = ImageView(activity).apply {
                    background = ui.circle(value).apply { setStroke(ui.dp(2), if (key == color) ui.accent else ring) }
                    if (key == color) {
                        val pad = ui.dp(10); setPadding(pad, pad, pad, pad)
                        setImageResource(R.drawable.ic_check); setColorFilter(Color.WHITE)
                    }
                }
                option(ui, dot, 42, AppIcon.colorName(key), key == color) { choose(mark, key) }
            }
        }
        fill()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; tag = "app_icon_picker"
            setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(8))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(preview, LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)))
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ui.text(R.string.app_icon, 23f, true).apply { isAccessibilityHeading = true })
                    addView(current, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(18) })
            })
            addView(heading(ui, R.string.app_icon_design)); addView(marks)
            addView(heading(ui, R.string.app_icon_color)); addView(colors)
            addView(ui.text(R.string.app_icon_hint, 13f, color = ui.secondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        }
        var dialog: Dialog? = null
        val done = ui.button(R.string.performance_done, 0, MobileUi.Tone.FILLED) { dialog?.dismiss() }.apply { tag = "app_icon_done" }
        return ui.sheet(content, done).also { dialog = it }
    }

    private fun heading(ui: MobileUi, text: Int) = ui.text(text, 16f, true).apply {
        isAccessibilityHeading = true; setPadding(0, ui.dp(15), 0, ui.dp(6))
    }

    private fun <T> grid(ui: MobileUi, into: LinearLayout, items: List<T>, columns: Int, cell: (T) -> View) {
        into.removeAllViews()
        items.chunked(columns).forEachIndexed { row, line ->
            into.addView(LinearLayout(into.context).apply {
                line.forEachIndexed { i, item ->
                    addView(cell(item), LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = ui.dp(8) })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { if (row > 0) topMargin = ui.dp(4) })
        }
        SukutTypography.apply(into)
    }

    private fun option(ui: MobileUi, art: View, size: Int, name: Int, chosen: Boolean, onClick: () -> Unit) =
        LinearLayout(art.context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(4), ui.dp(9), ui.dp(4), ui.dp(8))
            background = ui.rounded(if (chosen) ui.palette.accentContainer else Color.TRANSPARENT, 18).apply {
                if (chosen) setStroke(ui.dp(2), ui.accent)
            }
            addView(art.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(ui.dp(size), ui.dp(size)))
            addView(ui.text(name, 13f, color = if (chosen) ui.palette.onAccentContainer else ui.secondary).apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
            contentDescription = context.getString(name); isSelected = chosen; isFocusable = true
            ui.springPress(this)
            setOnClickListener { ui.tap(this); onClick() }
        }
}
