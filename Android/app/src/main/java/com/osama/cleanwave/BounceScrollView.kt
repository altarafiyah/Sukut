package com.osama.cleanwave

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.animation.AnimationUtils
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * A scroll view that runs past either end and springs back. The page carries the speed of the
 * fling into the spring, so reaching the end never looks like a hard stop. A slow drag past the
 * end follows the finger with growing resistance.
 *
 * Only the child's drawing position moves: scrollY always stays in range, gestures are never
 * cancelled, and a child slider can still own a drag with requestDisallowInterceptTouchEvent.
 * With animations turned off in Android, the page simply stops at its end.
 */
internal class BounceScrollView(context: Context, private var maximumHeight: Int = 0) : ScrollView(context) {
    internal fun limitHeight(value: Int) { if (maximumHeight != value) { maximumHeight = value; forceLayout() } }

    private val density = resources.displayMetrics.density
    private val limit = 110 * density
    /** Finger travel past the end, before resistance. Negative above the top. */
    private var pull = 0f
    private var fingerDown = false
    // Spring: critically damped, so it settles without wobbling.
    private var springing = false
    private var springStart = 0L
    private var springFrom = 0f
    private var springSpeed = 0f
    // Speed of the current fling in px/s, measured from its own steps.
    private var flingSpeed = 0f
    private var lastStep = 0L
    /** Page offset in px, for tests: positive while the page is past its bottom end. */
    internal var offset = 0f
        private set

    init {
        // This class draws the end effect itself. Android's stretch or glow would add a second one.
        overScrollMode = OVER_SCROLL_NEVER
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val bounded = if (maximumHeight > 0) {
            val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maximumHeight
                else minOf(maximumHeight, MeasureSpec.getSize(heightMeasureSpec))
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST)
        } else heightMeasureSpec
        super.onMeasure(widthMeasureSpec, bounded)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fingerDown = true; flingSpeed = 0f; lastStep = 0L
                // Catch a moving page where it is.
                if (springing) { stopSpring(); pull = unresisted(offset) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val handled = super.dispatchTouchEvent(event)
                fingerDown = false
                if (offset != 0f) spring(0f)
                return handled
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun overScrollBy(deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int, scrollRangeX: Int, scrollRangeY: Int,
                              maxOverScrollX: Int, maxOverScrollY: Int, isTouchEvent: Boolean): Boolean {
        if (scrollRangeY <= 0 || !ValueAnimator.areAnimatorsEnabled()) return super.overScrollBy(deltaX, deltaY, scrollX, scrollY,
            scrollRangeX, scrollRangeY, maxOverScrollX, maxOverScrollY, isTouchEvent)
        var delta = deltaY
        if (isTouchEvent) {
            // Moving back first uses up the distance past the end, then scrolls as usual.
            if (pull != 0f && delta != 0 && sign(pull) != sign(delta.toFloat())) {
                val used = if (abs(delta) < abs(pull)) delta else -pull.toInt()
                pull = if (used == delta) pull + delta else 0f
                delta -= used
            }
            pull += beyond(scrollY + delta, scrollRangeY)
            show(resisted(pull))
        } else {
            val now = AnimationUtils.currentAnimationTimeMillis()
            val elapsed = now - lastStep
            val extra = beyond(scrollY + delta, scrollRangeY)
            // The step that lands exactly on the end is cut short, so it says nothing about the speed.
            val landing = scrollY + delta == if (delta > 0) scrollRangeY else 0
            if (extra == 0 && delta != 0 && elapsed in 1..100 && !(landing && flingSpeed != 0f)) flingSpeed = delta * 1000f / elapsed
            lastStep = now
            if (extra != 0 && !springing && !fingerDown) {
                val measured = if (sign(flingSpeed) == sign(extra.toFloat()) && abs(flingSpeed) > 0f) flingSpeed else extra * 60f
                spring(measured)
                flingSpeed = 0f
            }
        }
        return super.overScrollBy(deltaX, delta, scrollX, scrollY, scrollRangeX, scrollRangeY, maxOverScrollX, maxOverScrollY, isTouchEvent)
    }

    private fun beyond(position: Int, range: Int) = if (position < 0) position else if (position > range) position - range else 0
    private fun resisted(distance: Float) = sign(distance) * limit * (1f - 1f / (abs(distance) * .55f / limit + 1f))
    private fun unresisted(shown: Float): Float {
        val part = (abs(shown) / limit).coerceAtMost(.98f)
        return sign(shown) * limit / .55f * (1f / (1f - part) - 1f)
    }

    private fun show(value: Float) {
        if (offset == value) return
        offset = value
        getChildAt(0)?.translationY = -value
    }

    private val step = object : Runnable {
        override fun run() {
            if (!springing) return
            val t = ((AnimationUtils.currentAnimationTimeMillis() - springStart) / 1000f).coerceAtLeast(0f)
            val value = (springFrom + (springSpeed + STIFFNESS * springFrom) * t) * exp(-STIFFNESS * t)
            if (t > .12f && abs(value) < .5f || t > 2f) { stopSpring(); pull = 0f; show(0f); return }
            show(value)
            postOnAnimation(this)
        }
    }
    private fun spring(speed: Float) {
        // The farthest point of this spring is speed / (e * stiffness): keep it inside the limit.
        val fastest = limit * .85f * Math.E.toFloat() * STIFFNESS
        stopSpring(); pull = 0f
        springFrom = offset; springSpeed = speed.coerceIn(-fastest, fastest)
        springStart = AnimationUtils.currentAnimationTimeMillis()
        springing = true
        postOnAnimation(step)
    }
    private fun stopSpring() { springing = false; removeCallbacks(step) }

    override fun onDetachedFromWindow() {
        stopSpring(); pull = 0f; show(0f)
        super.onDetachedFromWindow()
    }

    private companion object { const val STIFFNESS = 13f }
}
