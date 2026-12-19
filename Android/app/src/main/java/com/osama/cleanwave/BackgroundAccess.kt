package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * Optional setup page. The person changes the battery setting in Android's own screen:
 * asking for the exemption directly needs a permission that Google Play restricts.
 */
internal object BackgroundAccess {
    /** What the small picture under a step shows. */
    enum class Picture { ENTRY, SWITCHES, CHOICE, HOLD_AND_LOCK, MENU_AND_LOCK }
    class Step(val text: Int, val icon: Int, val picture: Picture, vararg val labels: Int)

    enum class Family(val steps: List<Step>) {
        STANDARD(listOf(
            Step(R.string.background_battery, R.drawable.ic_battery, Picture.ENTRY, R.string.background_label_battery),
            Step(R.string.background_unrestricted, R.drawable.ic_check_circle, Picture.CHOICE, R.string.background_label_unrestricted))),
        XIAOMI(listOf(
            Step(R.string.background_xiaomi_autostart, R.drawable.ic_autostart, Picture.SWITCHES, R.string.background_label_autostart),
            Step(R.string.background_xiaomi_battery, R.drawable.ic_battery, Picture.CHOICE, R.string.background_label_no_restrictions),
            Step(R.string.background_xiaomi_lock, R.drawable.ic_lock, Picture.HOLD_AND_LOCK))),
        OPPO(listOf(
            Step(R.string.background_oppo_battery, R.drawable.ic_battery, Picture.ENTRY, R.string.background_label_battery_usage),
            Step(R.string.background_oppo_allow, R.drawable.ic_autostart, Picture.SWITCHES,
                R.string.background_label_auto_launch, R.string.background_label_background),
            Step(R.string.background_oppo_lock, R.drawable.ic_lock, Picture.MENU_AND_LOCK, R.string.background_label_lock))),
    }

    fun family(maker: String = Build.MANUFACTURER) = when (maker.lowercase(java.util.Locale.ROOT)) {
        "xiaomi", "redmi", "poco" -> Family.XIAOMI
        "oppo", "realme", "oneplus" -> Family.OPPO
        else -> Family.STANDARD
    }

    fun unrestricted(context: Context) = runCatching {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    /** Autostart and the recents lock cannot be read back, so those brands always see their steps. */
    fun needed(family: Family, unrestricted: Boolean) = family != Family.STANDARD || !unrestricted

    fun page(activity: Activity, ui: MobileUi, family: Family = family(), done: Boolean = unrestricted(activity)) =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; tag = "background_access"
            if (done) addView(ui.card(14).apply {
                tag = "background_done"; orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(ui.icon(R.drawable.ic_check_circle, ui.accent, 22))
                addView(ui.text(R.string.background_done, 15f, true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(12) })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
            if (needed(family, done)) {
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL; tag = "background_steps"
                    family.steps.forEachIndexed { index, step ->
                        addView(stepCard(activity, ui, index, step), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(12) })
                    }
                })
                addView(ui.text(R.string.background_note, 13f, color = ui.secondary).apply {
                    setPadding(ui.dp(2), ui.dp(12), ui.dp(2), 0); textAlignment = View.TEXT_ALIGNMENT_CENTER
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }

    private fun stepCard(activity: Activity, ui: MobileUi, index: Int, step: Step) = ui.card(16).apply {
        val wide = resources.configuration.screenWidthDp >= 600
        val words = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.icon(step.icon, ui.palette.onAccentContainer, 40).apply {
                    val pad = ui.dp(9); setPadding(pad, pad, pad, pad); background = ui.circle(ui.palette.accentContainer)
                })
                addView(ui.text(activity.getString(R.string.guide_numbered_step, index + 1, activity.getString(step.text)), 16f).apply {
                    setLineSpacing(ui.dp(2).toFloat(), 1f)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(12) })
            })
            // The first step starts with this button, so it sits inside that step.
            if (index == 0) addView(ui.button(R.string.background_open, R.drawable.ic_settings) { AudioTools.openAppSettings(activity) }
                .apply { tag = "background_open" }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        }
        val picture = BackgroundPicture.create(activity, ui, step)
        if (wide) {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(16) })
            addView(picture, LinearLayout.LayoutParams(ui.dp(260), -2))
        } else {
            addView(words)
            addView(picture, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        }
    }
}
