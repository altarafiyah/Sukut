package com.osama.cleanwave

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** The power symbol transitions to five rounded, mix-sensitive pillars. */
internal class PowerButton(context: Context, private val palette: UiPalette, private val sizeDp: Int = 136) : View(context) {
    enum class State { OFF, STARTING, ON, STANDBY, ATTENTION, CONNECTING, ACTIVATION_NEEDED }
    var state = State.OFF
        private set
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val activation = ActivationWave(context)
    private val glyph = context.getDrawable(R.drawable.ic_power)!!.mutate()
    private val activationGlyph = context.getDrawable(R.drawable.ic_disconnected_link)!!.mutate()
    private val sleepGlyph=context.getDrawable(R.drawable.ic_sleep)!!.mutate()
    private class Look(val base: Int, val ring: Int, val glyph: Int)
    private var modeColor = palette.accent
    private var look = target(State.OFF)
    private var animator: ValueAnimator? = null
    private val motion get() = ValueAnimator.areAnimatorsEnabled()

    /** 0 = power symbol, 1 = sound bars. */
    private var morph = 0f
    private val heights = FloatArray(BARS)
    private var phase = 0f
    private var lastFrame = 0L

    private var mode = CleanerPrefs.SOURCE_MUSIC_FILTER
    /** The selected mode: its colour, and the shape the bars settle into when on. */
    fun setMode(id: Int, color: Int) {
        val shapeChanged = mode != id
        mode = id
        if (modeColor != color || shapeChanged) {
            animator?.cancel()
            modeColor = color
            if (motion && isAttachedToWindow && isShown) {
                blend(look, target(state), 420) // together with the waves around it
            } else {
                look = target(state)
                apply(look)
                settleNow()
                invalidate()
            }
        }
    }
    init { isClickable = true; isFocusable = true; apply(look) }

    private var shown = false
    fun show(next: State, description: CharSequence) {
        contentDescription = description
        if (next == state) { shown = true; return }
        val previous = state
        state = next
        if (next == State.CONNECTING) activation.begin()
        else if (next == State.ACTIVATION_NEEDED || next == State.ATTENTION || !motion) activation.reset()
        else if (previous == State.CONNECTING && isAttachedToWindow && isShown) activation.complete()
        // Feel it when Sukut really comes on or goes off (not when Home first opens).
        if (shown && isAttachedToWindow) {
            if (next == State.ON && previous != State.STANDBY) SukutFeedback.powerOn(context)
            else if (next == State.OFF && (previous == State.ON || previous == State.STANDBY || previous == State.STARTING)) SukutFeedback.powerOff(context)
        }
        shown = true
        val from = look; val to = target(next)
        animator?.cancel()
        if (!motion || !isAttachedToWindow) { look = to; apply(to); settleNow(); invalidate(); return }
        blend(from, to)
    }

    private fun blend(from: Look, to: Look, time: Long = 260) {
        val colors = ArgbEvaluator()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = time
            addUpdateListener {
                val f = it.animatedFraction
                fun mix(a: Int, b: Int) = colors.evaluate(f, a, b) as Int
                look = Look(mix(from.base, to.base), mix(from.ring, to.ring), mix(from.glyph, to.glyph))
                apply(look)
            }
            start()
        }
        lastFrame = 0L; postInvalidateOnAnimation()
    }
    private fun target(state: State) = when (state) {
        State.CONNECTING -> Look(ThemeColors.mix(palette.cardAlt,modeColor,.09f), 0, modeColor)
        State.OFF -> Look(ThemeColors.mix(palette.card, modeColor, .14f), modeColor, modeColor)
        State.ON -> Look(modeColor, 0, ThemeColors.onAccent(modeColor))
        // No outlined "loading circle": the button is already the mode colour, a little dimmer.
        State.STARTING -> Look(ThemeColors.mix(palette.card, modeColor, .62f), 0, ThemeColors.onAccent(modeColor))
        State.STANDBY -> Look(modeColor,0,ThemeColors.onAccent(modeColor))
        State.ATTENTION, State.ACTIVATION_NEEDED -> Look(palette.warningContainer, palette.warning, palette.warning)
    }
    private fun apply(value: Look) {
        fill.color = value.base; ring.color = value.ring; bar.color = value.glyph
        glyph.setTint(value.glyph)
        activationGlyph.setTint(value.glyph)
        sleepGlyph.setTint(value.glyph)
        invalidate()
    }

    private fun morphTarget() = if (state == State.STARTING || state == State.ON) 1f else 0f
    private fun barTarget(i: Int): Float = when (state) {
        // Loading: each bar bounces a little behind its neighbour.
        State.STARTING -> .30f + .70f * abs(sin(phase * 2 * PI.toFloat() + i * .75f))
        // On: the mode's shape, still.
        State.ON -> shape()[i]
        else -> .08f
    }
    private fun shape() = when (mode) { CleanerPrefs.SOURCE_OPTIMIZED -> optimized; CleanerPrefs.SOURCE_STRICT -> STRICT; else -> FILTER }

    /** Optimized's bars follow its mix: the Background slider, or every Advanced mix slider. */
    private var optimized = OPTIMIZED.copyOf()
    fun setOptimizedMix(voiceDb: Int, musicDb: Int, backgroundDb: Int, advanced: Boolean) {
        fun level(db: Int) = if (db <= CleanerPrefs.MUTE_DB) .10f else .22f + .78f * ((db + 20).coerceIn(0, 30) / 30f)
        val voice = level(voiceDb); val background = level(backgroundDb)
        // Bars, outside in: background · voice · voice (peak) · music or background · background.
        val raw = floatArrayOf(background, voice * .86f, voice, if (advanced) level(musicDb) else background * .90f, background * .80f)
        val top = raw.max().coerceAtLeast(.01f)
        val next = FloatArray(BARS) { (raw[it] / top).coerceIn(.08f, 1f) }
        if (next.contentEquals(optimized)) return
        optimized = next
        if (mode == CleanerPrefs.SOURCE_OPTIMIZED && state == State.ON) { lastFrame = 0L; postInvalidateOnAnimation() }
    }
    private fun settleNow() { morph = morphTarget(); for (i in 0 until BARS) heights[i] = barTarget(i) }

    /** Moves morph and bar heights towards their targets; true while anything still moves. */
    private fun step(): Boolean {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 1f / 60 else ((now - lastFrame) / 1e9f).coerceIn(0f, .05f)
        lastFrame = now
        if (state == State.STARTING) phase = (phase + dt * .6f) % 1f
        val k = 1f - exp(-dt / .09f)
        var moving = state == State.STARTING
        val m = morphTarget()
        morph += (m - morph) * k; if (abs(m - morph) > .002f) moving = true else morph = m
        for (i in 0 until BARS) {
            val t = barTarget(i)
            heights[i] += (t - heights[i]) * k
            if (abs(t - heights[i]) > .002f) moving = true else heights[i] = t
        }
        return moving
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (sizeDp * density).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }
    override fun onDraw(canvas: Canvas) {
        val animated = motion
        val moving = if (animated) step() else { settleNow(); false }
        val cx = width / 2f; val cy = height / 2f; val radius = minOf(width, height) * .39f
        canvas.drawCircle(cx, cy, radius, fill)
        if (ring.color != 0) canvas.drawCircle(cx, cy, radius - density / 2, ring)
        val reveal = activation.draw(canvas, cx, cy, radius, look.glyph, modeColor,
            state == State.CONNECTING, animated)
        if (reveal < 1f && animated && isShown && windowVisibility == VISIBLE) postInvalidateOnAnimation()
        if (reveal == 0f) return
        // A clean hand-over: the symbol fades out first (no shrinking ring that reads as a
        // loading circle), then the bars rise; turning off reverses it.
        val symbolAlpha = reveal * (1f - morph / .35f).coerceIn(0f, 1f)
        val barsIn = reveal * ((morph - .30f) / .70f).coerceIn(0f, 1f)
        if (symbolAlpha > .001f) {
            val g = radius * .44f * (.84f + .16f * reveal)
            val symbol = when (state) {
                State.STANDBY -> sleepGlyph
                State.ATTENTION, State.ACTIVATION_NEEDED -> activationGlyph
                else -> glyph
            }
            symbol.alpha = (symbolAlpha * 255).toInt()
            symbol.setBounds((cx - g).toInt(), (cy - g).toInt(), (cx + g).toInt(), (cy + g).toInt()); symbol.draw(canvas)
            symbol.alpha = 255
        }
        if (barsIn > .001f) {
            bar.strokeWidth = radius * .105f
            bar.alpha = (barsIn * 255).toInt()
            for (i in heights.indices) {
                val x = cx + (i-2)*radius*.21f
                val half = radius*.36f*heights[i]*barsIn
                canvas.drawLine(x, cy-half, x, cy+half, bar)
            }
            bar.alpha = 255
        }
        if (animated && isShown && windowVisibility == VISIBLE) {
            if (moving) postInvalidateOnAnimation()
        }
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidate()
    }
    override fun onDetachedFromWindow() { activation.reset(); animator?.cancel(); animator = null; super.onDetachedFromWindow() }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"; info.isCheckable = true
        info.isChecked = state == State.ON || state == State.STANDBY || state == State.STARTING
    }
    private companion object {
        const val BARS = 5
        val FILTER = floatArrayOf(.38f, .70f, 1f, .70f, .38f)     // Music filter: an even wave
        val OPTIMIZED = floatArrayOf(.55f, .88f, .62f, .96f, .50f) // Optimized: voice and some background
        val STRICT = floatArrayOf(.16f, .34f, 1f, .34f, .16f)     // Strict: speech only
    }
}
