package com.osama.cleanwave

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

internal object EnginePerformance {
    /** delay and smooth are 1..3 for the plain-language meter; 0 means "your choice". */
    data class Mode(val label: Int, val detail: Int, val icon: Int, val summary: Int, val delay: Int = 0, val smooth: Int = 0)
    val modes = listOf(
        Mode(R.string.performance_lowest, R.string.performance_lowest_detail, R.drawable.ic_fast_output, R.string.performance_lowest_short, 1, 1),
        Mode(R.string.performance_balanced, R.string.performance_balanced_detail, R.drawable.ic_buffer, R.string.performance_balanced_short, 2, 2),
        Mode(R.string.performance_wireless, R.string.performance_quality_detail, R.drawable.ic_headphones, R.string.performance_quality_short, 3, 3),
        Mode(R.string.performance_custom, R.string.performance_custom_detail, R.drawable.ic_sliders, R.string.performance_custom_short),
    )
    fun meter(context: Context, mode: Mode): CharSequence? {
        if (mode.delay == 0) return null
        fun dots(level: Int) = "●".repeat(level) + "○".repeat(3 - level)
        return context.getString(R.string.meter_delay) + "  " + dots(mode.delay) + "     " +
            context.getString(R.string.meter_smooth) + "  " + dots(mode.smooth)
    }
    fun selected(context: Context) = EnginePerformanceConfig.mode(CleanerPrefs.effectsCompatibility(context), CleanerPrefs.buffering(context), CleanerPrefs.customPerformance(context))
    fun select(context: Context, mode: Int) {
        require(mode in modes.indices)
        if (mode == EnginePerformanceConfig.CUSTOM)
            CleanerPrefs.setEnginePerformance(context, CleanerPrefs.effectsCompatibility(context), CleanerPrefs.buffering(context), custom = true)
        else EnginePerformanceConfig.presets[mode].let { CleanerPrefs.setEnginePerformance(context, it.effects, it.buffering) }
    }
    fun increaseBuffering(context: Context): Boolean {
        val next = CleanerPrefs.buffering(context) + 1
        if (next > 3) return false
        val effects = CleanerPrefs.effectsCompatibility(context)
        CleanerPrefs.setEnginePerformance(context, effects, next,
            CleanerPrefs.customPerformance(context) || EnginePerformanceConfig.mode(effects, next) == EnginePerformanceConfig.CUSTOM)
        return true
    }

    fun bufferLabel(context: Context) = context.getString(listOf(R.string.buffer_lowest, R.string.buffer_balanced, R.string.buffer_high, R.string.buffer_maximum)[CleanerPrefs.buffering(context)])
    val cpuLabels = listOf(R.string.off, R.string.cpu_light, R.string.cpu_moderate, R.string.cpu_maximum)
    fun bufferAction(profile: Int) = when (profile) {
        0 -> R.string.use_balanced
        1 -> R.string.use_high
        else -> R.string.use_maximum
    }

    fun choices(activity: Activity, onChanged: () -> Unit = {}): View {
        val ui = MobileUi(activity)
        val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; tag = "engine_performance_choices" }
        var applying = false
        fun oneRow(choice: SegmentedChoice) = HorizontalScrollView(activity).apply {
            isFillViewport = true
            addView(choice, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val buffering = SegmentedChoice(activity,
            listOf(R.string.buffer_lowest, R.string.buffer_balanced, R.string.buffer_high, R.string.buffer_maximum).map(activity::getString),
            CleanerPrefs.buffering(activity), (0..3).map { ModeStyle.buffer(it, ui.dark) }, keepHorizontal = true) { which ->
            if (!applying) {
                CleanerPrefs.setEnginePerformance(activity, CleanerPrefs.effectsCompatibility(activity), which, custom = true)
                onChanged()
            }
        }.apply { tag = "audio_buffering" }
        val bufferIcon = ui.icon(ModeStyle.bufferIcon(CleanerPrefs.buffering(activity)), ModeStyle.buffer(CleanerPrefs.buffering(activity), ui.dark), 23).apply { tag = "buffering_icon" }
        panel.addView(ui.card(16).apply {
            addView(LinearLayout(activity).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(bufferIcon, LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)).apply { marginEnd = ui.dp(12) })
                addView(ui.text(R.string.buffering, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(ui.text(R.string.buffer_delay_warning, 13f, color = ui.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
            addView(oneRow(buffering), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        })
        val levels = SegmentedChoice(activity, cpuLabels.map(activity::getString),
            CleanerPrefs.activeCpuLevel(activity), keepHorizontal = true) { which ->
            if (!applying) { CleanerPrefs.setCpuLevel(activity, which); onChanged() }
        }.apply {
            tag = "low_cpu_levels"
        }
        panel.addView(ui.card(16).apply {
            addView(LinearLayout(activity).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(ui.icon(R.drawable.ic_fast_output, ui.accent, 23), LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)).apply { marginEnd = ui.dp(12) })
                addView(ui.text(R.string.low_cpu_mode, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(ui.text(R.string.cpu_short_explanation, 13f, color = ui.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
            addView(oneRow(levels), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
        fun refresh() {
            applying = true
            buffering.select(CleanerPrefs.buffering(activity))
            bufferIcon.setImageResource(ModeStyle.bufferIcon(buffering.selected))
            bufferIcon.imageTintList = android.content.res.ColorStateList.valueOf(ModeStyle.buffer(buffering.selected, ui.dark))
            levels.select(CleanerPrefs.activeCpuLevel(activity))
            applying = false
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "buffering" || key == CleanerPrefs.LOW_CPU_MODE || key == CleanerPrefs.CPU_LEVEL) panel.post { if (panel.isAttachedToWindow) refresh() }
        }
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                CleanerPrefs.registerListener(activity,listener)
                refresh()
            }
            override fun onViewDetachedFromWindow(view: View) {
                CleanerPrefs.unregisterListener(activity,listener)
            }
        })
        return panel
    }
    fun show(activity: Activity, onChanged: () -> Unit = {}): Dialog {
        val ui = MobileUi(activity)
        var dialog: Dialog? = null
        var help: Dialog? = null
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(20))
            addView(LinearLayout(activity).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(ui.text(R.string.engine_performance, 23f, true).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ui.text("?", 22f, true, ui.accent).apply {
                    tag = "performance_help"; gravity = android.view.Gravity.CENTER
                    contentDescription = activity.getString(R.string.performance_help_title)
                    background = ui.pressable(ui.palette.cardAlt, 24); isFocusable = true
                    setOnClickListener {
                        help?.dismiss()
                        help = showHelp(activity).also { opened -> opened.setOnDismissListener { if (help === opened) help = null } }
                    }
                }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)))
            })
            addView(ui.space(16)); addView(choices(activity, onChanged))
            addView(effectsCard(activity, onChanged), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ui.dp(12)
            })
        }
        content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {}
            override fun onViewDetachedFromWindow(view: View) { help?.dismiss(); help = null }
        })
        val done = ui.button(R.string.performance_done, 0, MobileUi.Tone.FILLED) { dialog?.dismiss() }
        return ui.sheet(content, done).also { dialog = it }
    }

    private fun effectsCard(activity: Activity, onChanged: () -> Unit): View {
        val ui = MobileUi(activity)
        val label = activity.getString(R.string.phone_effects)
        val enabled = SukutSwitch(activity).apply {
            tag = "phone_effects_switch"
            contentDescription = label
            isChecked = CleanerPrefs.effectsCompatibility(activity)
        }
        var applying = false
        var confirmation: Dialog? = null
        fun refresh() {
            applying = true
            enabled.isChecked = CleanerPrefs.effectsCompatibility(activity)
            applying = false
        }
        fun save(value: Boolean) {
            CleanerPrefs.setEnginePerformance(activity, value, CleanerPrefs.buffering(activity), custom = true)
            refresh()
            onChanged()
        }
        enabled.setOnCheckedChangeListener { _, checked ->
            if (applying) return@setOnCheckedChangeListener
            if (!checked || CleanerPrefs.skipEffectsConfirmation(activity)) {
                save(checked)
            } else {
                refresh()
                confirmation?.dismiss()
                confirmation = confirmPhoneEffects(activity) { skip ->
                    if (skip) CleanerPrefs.rememberSkipEffectsConfirmation(activity)
                    save(true)
                }.also { opened ->
                    opened.setOnDismissListener { if (confirmation === opened) confirmation = null }
                }
            }
        }
        val card = ui.card(16).apply {
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.icon(R.drawable.ic_headphones, ui.accent, 23),
                    LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)).apply { marginEnd = ui.dp(12) })
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ui.text(label, 16f, true))
                    addView(ui.text(R.string.phone_effects_summary, 13f, color = ui.secondary))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(10) })
                addView(enabled, LinearLayout.LayoutParams(-2, -2))
            })
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "effects_compatibility") card.post { if (card.isAttachedToWindow) refresh() }
        }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                CleanerPrefs.registerListener(activity, listener)
                refresh()
            }

            override fun onViewDetachedFromWindow(view: View) {
                CleanerPrefs.unregisterListener(activity, listener)
                confirmation?.dismiss()
                confirmation = null
            }
        })
        return card
    }

    private fun confirmPhoneEffects(activity: Activity, onConfirm: (Boolean) -> Unit): Dialog {
        val ui = MobileUi(activity)
        var dialog: Dialog? = null
        val skipLabel = activity.getString(R.string.effects_skip_confirmation)
        val skip = SukutSwitch(activity).apply {
            tag = "skip_phone_effects_confirmation"
            contentDescription = skipLabel
        }
        val content = LinearLayout(activity).apply {
            tag = "phone_effects_confirmation"
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(8))
            addView(ui.badge(R.drawable.ic_headphones, size = 48).apply {
                imageTintList = ColorStateList.valueOf(ui.palette.onAccentContainer)
                background = ui.rounded(ui.palette.accentContainer, 16)
            })
            addView(ui.text(TextAccents.color(activity, activity.getString(R.string.enable_phone_effects_title)), 24f, true).apply {
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
            addView(ui.text(TextAccents.color(activity, activity.getString(R.string.enable_phone_effects_message)), 15f, color = ui.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
            addView(ui.notice(ui.palette.warningContainer).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.icon(R.drawable.ic_delay, ui.warning, 22),
                    LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)).apply { marginEnd = ui.dp(10) })
                addView(ui.text(R.string.enable_phone_effects_delay, 14f, true, ui.warning),
                    LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
            addView(ui.notice(ui.palette.cardAlt).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(ui.dp(14), 0, ui.dp(14), 0)
                addView(ui.text(skipLabel, 14f), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginEnd = ui.dp(10)
                })
                addView(skip, LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
        }
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(ui.button(R.string.cancel, 0, MobileUi.Tone.PLAIN) { dialog?.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(8) })
            addView(ui.button(R.string.enable_phone_effects, 0, MobileUi.Tone.FILLED) {
                dialog?.dismiss()
                onConfirm(skip.isChecked)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return ui.sheet(content, actions).also { dialog = it }
    }

    private fun showHelp(activity: Activity): Dialog = AudioHelp.showPerformance(activity)
}
