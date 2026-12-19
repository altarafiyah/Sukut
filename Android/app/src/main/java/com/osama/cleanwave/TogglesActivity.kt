package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/** The setup page about Quick Settings toggles, opened from Settings, which has its own switch for Sukut's notification. */
class TogglesActivity : Activity() {
    private lateinit var ui: MobileUi
    private lateinit var toggles: FrameLayout
    private var shown = emptyList<Boolean>()
    override fun attachBaseContext(base: Context) { super.attachBaseContext(UiPrefs.wrapLocale(base)) }
    override fun onCreate(state: Bundle?) {
        setTheme(if (UiPrefs.isDark(this)) R.style.Theme_CleanWave_Dark else R.style.Theme_CleanWave_Light)
        super.onCreate(state); AppNavigation.configurePage(this)
        ui = MobileUi(this); ui.styleBars()
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = MobileUi.systemBars(insets)
                view.setPadding(bars[0], bars[1], bars[2], bars[3])
                insets.inset(bars[0], bars[1], bars[2], bars[3])
            }
        }
        val root = AdaptiveColumn(this, ui.dp(680)).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(16))
            addView(ui.text(R.string.setup_toggles_title, 30f, true).apply { isAccessibilityHeading = true })
            addView(ui.text(R.string.setup_toggles_body, 16f, color = ui.secondary).apply {
                setPadding(0, ui.dp(8), 0, ui.dp(24)); setLineSpacing(ui.dp(3).toFloat(), 1f)
            })
            toggles = FrameLayout(this@TogglesActivity); addView(toggles, LinearLayout.LayoutParams(-1, -2))
        }
        screen.addView(ui.scroll(root), LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = AdaptiveColumn(this, ui.dp(680)).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(18))
            addView(ui.button(R.string.performance_done, 0, MobileUi.Tone.FILLED) { close() }.apply { tag = "toggles_done" },
                LinearLayout.LayoutParams(-1, -2))
        }
        screen.addView(FrameLayout(this).apply { addView(footer, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL)) })
        setContentView(screen); AppNavigation.handleBack(this) { close() }
        // The paragraphs above need their Arabic side inset back after the paddings.
        fill(); SukutTypography.apply(root)
    }
    private fun fill() {
        val now = SetupToggles.added(this)
        if (toggles.childCount > 0 && now == shown) return
        shown = now; toggles.removeAllViews()
        toggles.addView(SetupToggles.page(this, ui, notification = false).also { SukutTypography.apply(it) }, FrameLayout.LayoutParams(-1, -2))
    }
    // A toggle may have been added or removed in the panel meanwhile.
    override fun onResume() { super.onResume(); fill() }
    private fun close() = AppNavigation.closeSettings(this)
    @Deprecated("Legacy back dispatcher") override fun onBackPressed() { close() }
}
