package com.osama.cleanwave

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/** A row that is taken out of its list by swiping it to either side. TalkBack offers the same as an action. */
@SuppressLint("ViewConstructor")
internal class SwipeRow(context: Context, private val row: View, private val below: View, private val signs: Pair<View, View>, name: String, private val away: () -> Unit) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val quick = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 6
    private val density = resources.displayMetrics.density
    private var downX = 0f; private var downY = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null
    var swipes = true
    /** The height while the row leaves, or -1. */
    private var folded = -1

    init {
        val side = (24 * density).toInt(); val gap = (18 * density).toInt()
        addView(below, LayoutParams(-1, -1))
        // The sign on the side that is uncovered.
        addView(signs.first, LayoutParams(side, side, Gravity.LEFT or Gravity.CENTER_VERTICAL).apply { leftMargin = gap })
        addView(signs.second, LayoutParams(side, side, Gravity.RIGHT or Gravity.CENTER_VERTICAL).apply { rightMargin = gap })
        below.alpha = 0f; signs.first.alpha = 0f; signs.second.alpha = 0f
        addView(row, LayoutParams(-1, -2))
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Button"
                if (swipes) info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_DISMISS, name))
            }
            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action == AccessibilityNodeInfo.ACTION_DISMISS && swipes) { leave(1f); return true }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }

    /** Only the row decides how high this is. What lies below it takes the same place. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measureChildWithMargins(row, widthMeasureSpec, 0, heightMeasureSpec, 0)
        val tall = if (folded >= 0) folded else row.measuredHeight
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), tall)
        val width = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY); val height = MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY)
        for (child in arrayOf(below, signs.first, signs.second)) measureChildWithMargins(child, width, 0, height, 0)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!swipes) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; dragging = false; row.animate().cancel(); tracker?.recycle(); tracker = VelocityTracker.obtain().apply { addMovement(event) } }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                val x = event.x - downX
                if (abs(x) > slop && abs(x) > 1.6f * abs(event.y - downY)) {
                    dragging = true; downX = event.x - Math.signum(x) * slop * .2f
                    parent.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> end()
        }
        return false
    }
    @SuppressLint("ClickableViewAccessibility") // a click never arrives here: the row itself takes it
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return false
        tracker?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> place(event.x - downX)
            MotionEvent.ACTION_UP -> {
                val speed = tracker?.run { computeCurrentVelocity(1000); xVelocity } ?: 0f; val x = row.translationX
                if (abs(x) > width * .38f || abs(speed) > quick && speed * x > 0 && abs(x) > 36 * density) leave(Math.signum(x)) else back()
                end()
            }
            MotionEvent.ACTION_CANCEL -> { back(); end() }
        }
        return true
    }
    private fun end() { dragging = false; tracker?.recycle(); tracker = null }
    private fun place(x: Float) {
        row.translationX = x
        val shown = (abs(x) / (56 * density)).coerceIn(0f, 1f); below.alpha = shown
        signs.first.alpha = if (x > 0) shown else 0f; signs.second.alpha = if (x < 0) shown else 0f
    }
    private fun back() { row.animate().translationX(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).setUpdateListener { place(row.translationX) }.start() }
    /** Out to the side, and then the rows below close the gap. */
    private fun leave(side: Float) {
        swipes = false; isEnabled = false
        val high = height
        val fold = { android.animation.ValueAnimator.ofInt(high, 0).apply {
            duration = if (android.animation.ValueAnimator.areAnimatorsEnabled()) 150 else 0
            addUpdateListener { folded = it.animatedValue as Int; requestLayout() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(animation: android.animation.Animator) { away() } })
        }.start() }
        row.animate().translationX(side * width).setDuration(170).setInterpolator(DecelerateInterpolator()).setUpdateListener { place(row.translationX) }.withEndAction { fold() }.start()
    }
}
