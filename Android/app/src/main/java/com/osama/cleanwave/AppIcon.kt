package com.osama.cleanwave

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * The launcher icon the user chose: one of six marks on a rounded square of one of
 * four calm colours. Mirrors tools/export-branding.py (same ids, same order). Android can't
 * draw a launcher icon at runtime, so each pair is a manifest activity-alias with its
 * own adaptive icon; choosing one enables that alias and disables the rest.
 */
internal object AppIcon {
    val MARKS = listOf("blue", "pulse", "soft", "wave", "wordmark", "gold")
    // The colours offered: a short set of dark backgrounds.
    val COLORS = listOf("black" to 0xFF000000.toInt(), "graphite" to 0xFF2B2E33.toInt(), "navy" to 0xFF0E2238.toInt(),
        "forest" to 0xFF0F3B2E.toInt(),
        "teal" to 0xFF063C48.toInt(), "plum" to 0xFF2E1A47.toInt(),
        "burgundy" to 0xFF4A1420.toInt(), "raspberry" to 0xFF431D3B.toInt())
    // Earlier colours: still launcher entries, so a phone that chose one keeps an icon
    // until repair() moves it to black.
    private val LEGACY = listOf("orange")
    const val DEFAULT_MARK = "blue"
    const val DEFAULT_COLOR = "black"
    private const val PREFS = "sukut_app_icon"

    fun mark(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mark", DEFAULT_MARK)!!.takeIf { it in MARKS } ?: DEFAULT_MARK
    fun color(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("color", DEFAULT_COLOR)!!.takeIf { c -> COLORS.any { it.first == c } } ?: DEFAULT_COLOR
    fun colorValue(key: String) = COLORS.firstOrNull { it.first == key }?.second ?: COLORS[0].second

    fun markResource(key: String) = when (key) {
        "soft" -> R.drawable.home_soft
        "wave" -> R.drawable.home_wave
        "wordmark" -> R.drawable.home_orbit
        "gold" -> R.drawable.home_gold
        "pulse" -> R.drawable.home_seen
        else -> R.drawable.icon_mark_blue
    }

    /** A colour that is no longer offered moves to black (applied when the user next leaves Sukut). */
    fun repair(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Test builds of 0.6.0 used "pulse" for the white wave, which is "blue" again as in 0.5.14.
        if (!prefs.getBoolean("wave_is_default", false)) {
            prefs.edit().putBoolean("wave_is_default", true).apply()
            if (prefs.getString("mark", null) == "pulse") choose(context, "blue", color(context))
        }
        matchLauncher(context, prefs)
        val stored = prefs.getString("color", null) ?: return
        if (COLORS.none { it.first == stored }) choose(context, mark(context), DEFAULT_COLOR)
    }

    /**
     * Android keeps the launcher entry apart from this saved choice. A backup restored on a new
     * install brings back the choice but not the entry, and Sukut then shows another logo inside.
     * The icon on the home screen is the one people know, so the saved choice follows it.
     */
    private fun matchLauncher(context: Context, prefs: SharedPreferences) {
        if (prefs.getBoolean("pending", false)) return
        val mark = prefs.getString("mark", null) ?: DEFAULT_MARK
        val color = prefs.getString("color", null) ?: DEFAULT_COLOR
        if (shown(context, mark, color)) return
        for (m in MARKS) for (c in COLORS.map { it.first } + LEGACY) if (shown(context, m, c)) {
            prefs.edit().putString("mark", m).putString("color", c).apply(); return
        }
    }
    private fun shown(context: Context, mark: String, color: String) = runCatching {
        when (context.packageManager.getComponentEnabledSetting(alias(context, mark, color))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> mark == DEFAULT_MARK && color == DEFAULT_COLOR
            else -> false
        }
    }.getOrDefault(false)
    fun markName(key: String) = when (key) {
        "soft" -> R.string.icon_mark_soft
        "wave" -> R.string.icon_mark_wave
        "wordmark" -> R.string.icon_mark_wordmark
        "gold" -> R.string.icon_mark_gold
        "pulse" -> R.string.icon_resonance
        else -> R.string.icon_mark_blue
    }
    fun colorName(key: String) = when (key) {
        "graphite" -> R.string.icon_color_graphite
        "navy" -> R.string.icon_color_navy
        "forest" -> R.string.icon_color_forest
        "teal" -> R.string.icon_color_lagoon
        "plum" -> R.string.icon_color_plum
        "burgundy" -> R.string.icon_color_burgundy
        "raspberry" -> R.string.icon_color_berry
        else -> R.string.icon_color_black
    }

    private fun alias(context: Context, mark: String, color: String) =
        ComponentName(context.packageName, "com.osama.cleanwave.Launcher_${mark}_$color")

    /** Saves the choice from Settings. The launcher alias switches later, in [applyPending]. */
    fun choose(context: Context, mark: String, color: String) {
        // Always mark it pending: re-applying the same alias is harmless and repairs any mismatch.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mark", mark).putString("color", color).putBoolean("pending", true).apply()
    }

    /**
     * Switches the launcher alias once no Sukut screen is visible: disabling the alias
     * a running task was launched from can close the app, so it waits until the user
     * has left it. SukutApplication calls this when the last screen stops.
     */
    fun applyPending(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pending", false)) return
        prefs.edit().putBoolean("pending", false).apply()
        val mark = mark(context); val color = color(context)
        val pm = context.packageManager
        val chosen = alias(context, mark, color)
        val all = MARKS.flatMap { m -> (COLORS.map { it.first } + LEGACY).map { alias(context, m, it) } }
        // Enable first so there is never a moment without a launcher entry.
        pm.setComponentEnabledSetting(chosen, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        if (Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(all.filter { it != chosen }.map {
                PackageManager.ComponentEnabledSetting(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            })
        } else all.filter { it != chosen }.forEach {
            pm.setComponentEnabledSetting(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }

    /** The chosen icon as an in-app drawable: the same rounded square as the launcher's. */
    fun tile(context: Context, mark: String = mark(context), color: String = color(context)): Drawable =
        TileDrawable(if (mark!="blue") Bitmap.createBitmap(432,432,Bitmap.Config.ARGB_8888).also { b -> context.getDrawable(markResource(mark))!!.apply { setBounds(0,0,432,432); draw(Canvas(b)) } } else BitmapFactory.decodeResource(context.resources, markResource(mark)), colorValue(color))

    private class TileDrawable(private val mark: Bitmap, background: Int) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background }
        private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // The launcher shows the middle 72 of the 108 dp layer: draw the same region.
        private val visible = Rect(mark.width / 6, mark.height / 6, mark.width * 5 / 6, mark.height * 5 / 6)
        override fun draw(canvas: Canvas) {
            val b = RectF(bounds)
            val radius = b.width() * .225f
            canvas.drawRoundRect(b, radius, radius, fill)
            canvas.drawBitmap(mark, visible, b, art)
        }
        override fun setAlpha(alpha: Int) { fill.alpha = alpha; art.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { art.colorFilter = filter; invalidateSelf() }
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
