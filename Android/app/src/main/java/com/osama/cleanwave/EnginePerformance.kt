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

    fun bufferLabel(context: Context, level: Int = CleanerPrefs.buffering(context)) = context.getString(listOf(R.string.buffer_lowest, R.string.buffer_balanced, R.string.buffer_high, R.string.buffer_maximum)[level.coerceIn(0,3)])
    val cpuLabels = listOf(R.string.off, R.string.cpu_light, R.string.cpu_moderate, R.string.cpu_maximum)
    fun bufferAction(profile: Int) = when (profile) {
        0 -> R.string.use_balanced
        1 -> R.string.use_high
        else -> R.string.use_maximum
    }

    private fun performanceCard(ui: MobileUi, name: String) = ui.card(16).apply {
        tag = name
        if (ui.dark) background = ui.surface().apply { setStroke(ui.dp(1), ui.dividerColor) }
    }

    fun choices(activity: Activity, onChanged: () -> Unit = {}): View {
        val ui = MobileUi(activity)
        val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; tag = "engine_performance_choices" }
        var applying = false
        fun oneRow(choice: SegmentedChoice) = HorizontalScrollView(activity).apply {
            isFillViewport = true
            addView(choice, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val smart = SukutSwitch(activity).apply {
            tag = "smart_switch"
            contentDescription = activity.getString(R.string.smart_mode)
            isChecked = CleanerPrefs.smart(activity)
        }
        val brain = ui.icon(R.drawable.ic_smart_brain,ui.accent,29).apply { imageTintList = null }
        val title = RainbowBrandView(activity).smartLabel(18f,ui.rtl)
        val grey = if (ui.dark) 0xffa4a4a4.toInt() else 0xff666666.toInt()
        val brainGrey = ui.icon(R.drawable.ic_smart_brain,grey,29)
        val reserve = ui.text("",13f,true)
        val saving = ui.text("",13f,true)
        val readings = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            tag = "smart_readings"
            for (item in listOf(reserve,saving)) {
                item.compoundDrawablePadding = ui.dp(8)
                item.gravity = Gravity.CENTER_VERTICAL
                addView(item, LinearLayout.LayoutParams(-1,-2).apply { topMargin = ui.dp(6) })
            }
        }
        fun reading(item: android.widget.TextView, icon: Int, color: Int, caption: String) {
            item.text = caption
            item.setTextColor(color)
            val glyph = activity.getDrawable(icon)?.mutate()?.apply {
                setTint(color)
                setBounds(0,0,ui.dp(17),ui.dp(17))
            }
            item.setCompoundDrawablesRelative(glyph,null,null,null)
        }
        fun updateReadings() {
            val live = CleanerService.liveLevels.takeIf { CleanerService.isAlive &&
                CleanerPrefs.smart(activity) && CleanerPrefs.status(activity) == "Active" }
            // Closing details keep their size until they are gone. While audio restarts, the
            // lines keep their room so the panel does not shrink and grow again.
            if (!CleanerPrefs.smart(activity)) return
            readings.visibility = if (live != null) View.VISIBLE else if (CleanerPrefs.isEnabled(activity)) View.INVISIBLE else View.GONE
            if (live != null) {
                reading(reserve, ModeStyle.bufferIcon(live.buffer), ModeStyle.buffer(live.buffer,ui.dark),
                    activity.getString(R.string.live_buffer,bufferLabel(activity,live.buffer)))
                reading(saving, R.drawable.ic_fast_output, if (live.cpu == 0) ui.secondary else ui.accent,
                    activity.getString(R.string.cpu_level, activity.getString(cpuLabels[live.cpu])))
            }
        }
        val details = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.text(R.string.smart_summary, 14f, color = ui.secondary))
            addView(readings)
        }
        panel.addView(performanceCard(ui, "smart_card").apply {
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(android.widget.FrameLayout(activity).apply { addView(brainGrey); addView(brain) },
                    LinearLayout.LayoutParams(ui.dp(29),ui.dp(29)).apply { marginEnd = ui.dp(12) })
                addView(title,LinearLayout.LayoutParams(0,-2,1f))
                addView(smart)
            })
            addView(details)
        })
        val manual = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            tag = "manual_performance"
            visibility = if (smart.isChecked) View.GONE else View.VISIBLE
        }
        panel.addView(manual, LinearLayout.LayoutParams(-1,-2).apply { topMargin = ui.dp(12) })
        val buffering = SegmentedChoice(activity,
            listOf(R.string.buffer_lowest, R.string.buffer_balanced, R.string.buffer_high, R.string.buffer_maximum).map(activity::getString),
            CleanerPrefs.buffering(activity), (0..3).map { ModeStyle.buffer(it, ui.dark) }, keepHorizontal = true) { which ->
            if (!applying) {
                CleanerPrefs.setEnginePerformance(activity, CleanerPrefs.effectsCompatibility(activity), which, custom = true)
                onChanged()
            }
        }.apply { tag = "audio_buffering" }
        val bufferIcon = ui.icon(ModeStyle.bufferIcon(CleanerPrefs.buffering(activity)), ModeStyle.buffer(CleanerPrefs.buffering(activity), ui.dark), 23).apply { tag = "buffering_icon" }
        manual.addView(performanceCard(ui, "buffering_card").apply {
            addView(LinearLayout(activity).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(bufferIcon, LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)).apply { marginEnd = ui.dp(12) })
                addView(ui.text(R.string.buffering, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(ui.text(R.string.buffer_delay_warning, 13f, color = ui.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
            addView(oneRow(buffering), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        })
        var confirmation: Dialog? = null
        lateinit var levels: SegmentedChoice
        levels = SegmentedChoice(activity, cpuLabels.map(activity::getString),
            CleanerPrefs.activeCpuLevel(activity), keepHorizontal = true) { which ->
            if (!applying) {
                if (which > 0 && !CleanerPrefs.lowCpuMode(activity) && !CleanerPrefs.skipCpuConfirmation(activity)) {
                    // SegmentedChoice paints a tap immediately. Keep Off selected until confirmed.
                    levels.select(0)
                    confirmation?.dismiss()
                    confirmation = confirmCpuSavings(activity, which) {
                        if (panel.isAttachedToWindow && !CleanerPrefs.lowCpuMode(activity)) {
                            CleanerPrefs.setCpuLevel(activity, which)
                            levels.select(which)
                            onChanged()
                        }
                    }
                } else {
                    CleanerPrefs.setCpuLevel(activity, which)
                    onChanged()
                }
            }
        }.apply {
            tag = "low_cpu_levels"
        }
        manual.addView(performanceCard(ui, "cpu_card").apply {
            addView(LinearLayout(activity).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(ui.icon(R.drawable.ic_fast_output, ui.accent, 23), LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)).apply { marginEnd = ui.dp(12) })
                addView(ui.text(R.string.low_cpu_mode, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(ui.text(R.string.cpu_short_explanation, 13f, color = ui.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
            addView(oneRow(levels), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
        var showingSmart: Boolean? = null
        // One value moves everything: 1 is Smart mode, 0 shows the manual controls.
        var manualHeight = 0
        var detailsHeight = 0
        fun paint(smartness: Float) {
            val k = smartness.coerceIn(0f, 1f)
            fun height(view: View, value: Int) {
                if (view.layoutParams.height != value) view.layoutParams = view.layoutParams.apply { height = value }
            }
            height(details, (detailsHeight * k + .5f).toInt())
            // The gap above the manual cards opens and closes with them.
            manual.layoutParams = (manual.layoutParams as LinearLayout.LayoutParams).apply {
                height = (manualHeight * (1f - k) + .5f).toInt()
                topMargin = (ui.dp(12) * (1f - k) + .5f).toInt()
            }
            // One side fades out before the other fades in.
            details.alpha = ((k - .35f) / .65f).coerceIn(0f, 1f)
            manual.alpha = ((.75f - k) / .75f).coerceIn(0f, 1f)
            brainGrey.alpha = 1f - k
            brain.alpha = k
            title.setRainbow(k, grey)
        }
        fun settle() {
            val auto = showingSmart == true
            details.visibility = if (auto) View.VISIBLE else View.GONE
            manual.visibility = if (auto) View.GONE else View.VISIBLE
            details.layoutParams = details.layoutParams.apply { height = -2 }
            manual.layoutParams = (manual.layoutParams as LinearLayout.LayoutParams).apply { height = -2; topMargin = ui.dp(12) }
            details.alpha = 1f; manual.alpha = 1f
            brain.alpha = if (auto) 1f else 0f
            brainGrey.alpha = 1f - brain.alpha
            title.setRainbow(brain.alpha, grey)
        }
        val motion = SmoothValue(panel, ::paint, ::settle)
        fun swap(auto: Boolean) {
            if (showingSmart == auto) return
            val animate = showingSmart != null && panel.isLaidOut && ui.motion
            showingSmart = auto
            if (!animate) { motion.stop(); settle(); return }
            if (!motion.running) {
                fun measure(view: View): Int {
                    val host = view.parent as View
                    view.measure(View.MeasureSpec.makeMeasureSpec(host.width - host.paddingLeft - host.paddingRight, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    return view.measuredHeight
                }
                details.visibility = View.VISIBLE; manual.visibility = View.VISIBLE
                detailsHeight = measure(details); manualHeight = measure(manual)
                motion.value = if (auto) 0f else 1f
                paint(motion.value)
            }
            // A quick reversal keeps the current position and speed.
            motion.to(if (auto) 1f else 0f)
        }
        fun refresh() {
            applying = true
            val auto = CleanerPrefs.smart(activity)
            updateReadings()
            smart.isChecked = auto

            buffering.select(CleanerPrefs.buffering(activity))
            bufferIcon.setImageResource(ModeStyle.bufferIcon(buffering.selected))
            bufferIcon.imageTintList = android.content.res.ColorStateList.valueOf(ModeStyle.buffer(buffering.selected, ui.dark))
            levels.select(CleanerPrefs.activeCpuLevel(activity))
            swap(auto)
            applying = false
        }
        smart.setOnCheckedChangeListener { _, checked ->
            if (!applying) {
                if (checked) {
                    CleanerPrefs.setSmart(activity, true)
                    refresh()
                    DeviceCalibration.start(activity)
                    onChanged()
                } else {
                    // Asked every time. The switch stays on until the answer.
                    applying = true; smart.isChecked = true; applying = false
                    confirmation?.dismiss()
                    confirmation = confirmSmartOff(activity) {
                        if (panel.isAttachedToWindow && CleanerPrefs.smart(activity)) {
                            CleanerPrefs.setSmart(activity, false)
                            refresh()
                            onChanged()
                        }
                    }
                }
            }
        }
        val tuningChanged: () -> Unit = { updateReadings() }
        val updateCalibration: () -> Unit = { refresh() }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == CleanerPrefs.SMART || key == "enabled" || key == "status" || key == "buffering" || key == CleanerPrefs.LOW_CPU_MODE || key == CleanerPrefs.CPU_LEVEL) panel.post { if (panel.isAttachedToWindow) refresh() }
        }
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                CleanerService.levelsChanged = tuningChanged
                DeviceCalibration.listen(updateCalibration)
                CleanerPrefs.registerListener(activity,listener)
                DeviceCalibration.start(activity)
                refresh()
            }
            override fun onViewDetachedFromWindow(view: View) {
                motion.stop(); settle()
                if (CleanerService.levelsChanged === tuningChanged) CleanerService.levelsChanged = null
                DeviceCalibration.remove(updateCalibration)
                CleanerPrefs.unregisterListener(activity,listener)
                confirmation?.dismiss()
                confirmation = null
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
        }
        content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {}
            override fun onViewDetachedFromWindow(view: View) { help?.dismiss(); help = null }
        })
        val done = ui.button(R.string.performance_done, 0, MobileUi.Tone.FILLED) { dialog?.dismiss() }
        return ui.sheet(content, done, sheetColor = ui.background, resizes = true).also { dialog = it }
    }

    /** The row in Settings. Call the returned function when the choices may have changed. */
    fun settingsRow(activity: Activity, ui: MobileUi, open: () -> Unit): Pair<View, () -> Unit> {
        val title = activity.getString(R.string.engine_performance)
        val value = ui.valueText("")
        val row = ui.row(R.drawable.ic_buffer, title, value) { open() }.apply { tag = "settings_performance" }
        val icon = row.getChildAt(0) as android.widget.ImageView
        return row to {
            val smart = CleanerPrefs.smart(activity); val buffer = CleanerPrefs.buffering(activity)
            val now = if (smart) activity.getString(R.string.smart_mode) else bufferLabel(activity) + "\n" +
                activity.getString(R.string.cpu_level, activity.getString(cpuLabels[CleanerPrefs.activeCpuLevel(activity)]))
            value.text = now
            icon.setImageResource(if (smart) R.drawable.ic_smart_brain else ModeStyle.bufferIcon(buffer))
            icon.imageTintList = if (smart) null else ColorStateList.valueOf(ModeStyle.buffer(buffer, ui.dark))
            row.contentDescription = "$title, $now"
        }
    }

    /** Dolby and phone effects, on Home. */
    fun effectsCard(activity: Activity, onChanged: () -> Unit = {}): View {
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
        val card = performanceCard(ui, "effects_card").apply {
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

    private fun confirmationContent(
        activity: Activity, ui: MobileUi, icon: Int, title: Int, advice: Int, warningIcon: Int, warning: Int
    ) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(8))
        addView(ui.badge(icon, size = 48).apply {
            imageTintList = ColorStateList.valueOf(ui.palette.onAccentContainer)
            background = ui.rounded(ui.palette.accentContainer, 16)
        })
        addView(ui.text(TextAccents.color(activity, activity.getString(title)), 24f, true).apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
        addView(ui.text(TextAccents.color(activity, activity.getString(advice)), 15f, color = ui.secondary),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
        addView(ui.notice(ui.palette.warningContainer).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.icon(warningIcon, ui.warning, 22),
                LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)).apply { marginEnd = ui.dp(10) })
            addView(ui.text(warning, 14f, true, ui.warning), LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
    }

    fun confirmCpuSavings(activity: Activity, level: Int, onConfirm: () -> Unit): Dialog {
        val ui = MobileUi(activity)
        var dialog: Dialog? = null
        val content = confirmationContent(activity, ui, R.drawable.ic_fast_output,
            R.string.cpu_confirm_title, R.string.cpu_confirm_advice,
            R.drawable.ic_music_filter, R.string.cpu_confirm_warning).apply {
            tag = "cpu_confirmation"
        }
        val skip = skipSwitch(activity, ui, content, "skip_cpu_confirmation")
        val actions = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.button(R.string.cpu_keep_off, 0, MobileUi.Tone.FILLED) { dialog?.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.actionGapPx })
            addView(ui.button(R.string.cpu_use_level, 0, MobileUi.Tone.PLAIN) {
                dialog?.dismiss()
                if (skip.isChecked) CleanerPrefs.rememberSkipCpuConfirmation(activity)
                onConfirm()
            }.apply {
                text = activity.getString(R.string.cpu_use_level, activity.getString(cpuLabels[level]))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return ui.sheet(content, actions).also { dialog = it }
    }

    /** Adds "Don't show me this again" under a confirmation. */
    private fun skipSwitch(activity: Activity, ui: MobileUi, content: LinearLayout, name: String): SukutSwitch {
        val label = activity.getString(R.string.effects_skip_confirmation)
        val skip = SukutSwitch(activity).apply { tag = name; contentDescription = label }
        content.addView(ui.notice(ui.palette.cardAlt).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(ui.dp(14), 0, ui.dp(14), 0)
            addView(ui.text(label, 14f), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(10) })
            addView(skip, LinearLayout.LayoutParams(-2, -2))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
        return skip
    }

    /** Smart mode is the recommended choice, so switching it off always asks. It has no "don't show again". */
    fun confirmSmartOff(activity: Activity, onConfirm: () -> Unit): Dialog {
        val ui = MobileUi(activity)
        var dialog: Dialog? = null
        val content = confirmationContent(activity, ui, R.drawable.ic_smart_brain,
            R.string.smart_off_title, R.string.smart_off_advice,
            R.drawable.ic_music_filter, R.string.smart_off_warning).apply {
            tag = "smart_off_confirmation"
        }
        val actions = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.button(R.string.smart_keep_on, 0, MobileUi.Tone.FILLED) { dialog?.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.actionGapPx })
            addView(ui.button(R.string.smart_turn_off, 0, MobileUi.Tone.PLAIN) {
                dialog?.dismiss()
                onConfirm()
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return ui.sheet(content, actions).also { dialog = it }
    }

    private fun confirmPhoneEffects(activity: Activity, onConfirm: (Boolean) -> Unit): Dialog {
        val ui = MobileUi(activity)
        var dialog: Dialog? = null
        val content = confirmationContent(activity, ui, R.drawable.ic_headphones,
            R.string.enable_phone_effects_title, R.string.enable_phone_effects_message,
            R.drawable.ic_delay, R.string.enable_phone_effects_delay).apply {
            tag = "phone_effects_confirmation"
        }
        val skip = skipSwitch(activity, ui, content, "skip_phone_effects_confirmation")
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(ui.button(R.string.cancel, 0, MobileUi.Tone.PLAIN) { dialog?.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.actionGapPx })
            addView(ui.button(R.string.enable_phone_effects, 0, MobileUi.Tone.FILLED) {
                dialog?.dismiss()
                onConfirm(skip.isChecked)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return ui.sheet(content, actions).also { dialog = it }
    }

    private fun showHelp(activity: Activity): Dialog = AudioHelp.showPerformance(activity)
}
