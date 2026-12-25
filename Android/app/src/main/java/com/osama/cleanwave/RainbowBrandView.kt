package com.osama.cleanwave

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewTreeObserver
import android.widget.TextView

/** One cached rainbow shader. No sparkles, particles or loop off screen. */
internal class RainbowBrandView(context: Context) : TextView(context) {
    private val colors = intArrayOf(0xFFFF919C.toInt(), 0xFFFFCF83.toInt(), 0xFF8EE0B4.toInt(), 0xFF80C9FA.toInt(), 0xFFB9A4FF.toInt(), 0xFFFF919C.toInt()).let { colors ->
        val palette = UiPalette(context)
        colors.map { ThemeColors.readableAccent(it, palette.card, palette.dark) }.toIntArray()
    }
    private val matrix = Matrix()
    private val visibleRect = Rect()
    private var shader: LinearGradient? = null
    private var spanWidth = 1f
    private var running = false
    private val frame = object : Runnable { override fun run() { if (running) { invalidate(); postDelayed(this, 33) } } }
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { updateMotion() }
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { updateMotion() }
    init {
        text = "الطرفية"; textSize = 25f; gravity = Gravity.CENTER
        textAlignment = TEXT_ALIGNMENT_CENTER; setTextColor(colors[3])
        setPadding(0, 8, 0, 8); tag = "rainbow_developer"
        SukutTypography.apply(this)
    }
    var rainbowEnabled = true
        set(value) {
            if (field == value) return
            field = value
            paint.shader = if (value) shader else null
            updateMotion()
            invalidate()
        }
    /** Blends between a plain colour (0) and the rainbow (1) while Smart mode is switched. */
    fun setRainbow(amount: Float, plain: Int) {
        val level = amount.coerceIn(0f, 1f)
        if (blend == level && plainColor == plain) return
        blend = level; plainColor = plain
        setTextColor(plain)
        rainbowEnabled = level > 0f
        buildShader()
        invalidate()
    }
    private var blend = 1f
    private var plainColor = 0
    private fun buildShader() {
        if (spanWidth <= 1f) return
        val shown = if (blend >= 1f) colors else IntArray(colors.size) { ThemeColors.mix(plainColor, colors[it], blend) }
        shader = LinearGradient(0f, 0f, spanWidth, 0f, shown, null, Shader.TileMode.REPEAT)
        paint.shader = if (rainbowEnabled) shader else null
    }
    fun smartLabel(size: Float, rtl: Boolean) = apply {
        tag = "smart_label"
        setText(R.string.smart_mode)
        textSize = size
        setPadding(0,0,0,0)
        gravity = if (rtl) Gravity.RIGHT else Gravity.LEFT
        textDirection = if (rtl) TEXT_DIRECTION_RTL else TEXT_DIRECTION_LTR
        textAlignment = TEXT_ALIGNMENT_GRAVITY
        typeface = android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)
        SukutTypography.apply(this)
    }
    private fun updateMotion() {
        val next = rainbowEnabled && isAttachedToWindow && isShown && hasWindowFocus() && getGlobalVisibleRect(visibleRect) && ValueAnimator.areAnimatorsEnabled()
        if (next == running) return
        running = next; removeCallbacks(frame)
        if (next) post(frame) else invalidate()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnScrollChangedListener(scrollListener)
        viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        updateMotion()
    }
    override fun onDetachedFromWindow() {
        running = false; removeCallbacks(frame)
        if (viewTreeObserver.isAlive) { viewTreeObserver.removeOnScrollChangedListener(scrollListener); viewTreeObserver.removeOnGlobalLayoutListener(layoutListener) }
        super.onDetachedFromWindow()
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) { super.onWindowFocusChanged(hasWindowFocus); updateMotion() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); if (isAttachedToWindow) updateMotion() }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        spanWidth = if (tag == "smart_label") paint.measureText(context.getString(R.string.smart_mode)).coerceAtLeast(1f) else maxOf(1, w).toFloat()
        buildShader()
    }
    override fun onDraw(canvas: Canvas) {
        val phase = if (running) (SystemClock.uptimeMillis() % 7000L) / 7000f else 0f
        matrix.setTranslate(phase * spanWidth, 0f); shader?.setLocalMatrix(matrix)
        super.onDraw(canvas)
    }
}
