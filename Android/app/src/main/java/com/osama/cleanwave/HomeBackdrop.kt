package com.osama.cleanwave

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View

/*
 * Home's quiet backdrop (0.5.10):
 *   HomeGrid     a faint line grid behind the page, softening near the bottom.
 *   HeroBackdrop the power card's fill with a soft, steady glow in the mode's colour while
 *                Sukut is on (none while off).
 */

/** Page background: the usual colour with a faint line grid, drawn with one tiled shader. */
internal class HomeGrid(private val base: Int, line: Int, spacingPx: Int, lineWidthPx: Float) : Drawable() {
    private val fill = Paint().apply { color = base }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tile: Bitmap = Bitmap.createBitmap(spacingPx, spacingPx, Bitmap.Config.ARGB_8888).also {
        val paint = Paint().apply { color = line; strokeWidth = lineWidthPx }
        val c = Canvas(it); val edge = spacingPx - lineWidthPx / 2
        c.drawLine(0f, edge, spacingPx.toFloat(), edge, paint); c.drawLine(edge, 0f, edge, spacingPx.toFloat(), paint)
    }
    override fun onBoundsChange(bounds: Rect) {
        val lines = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        // Full strength over most of the page, softening only near the bottom.
        val fade = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(),
            intArrayOf(-0x1000000, -0x1000000, 0x66000000), floatArrayOf(0f, .70f, 1f), Shader.TileMode.CLAMP)
        grid.shader = ComposeShader(lines, fade, PorterDuff.Mode.DST_IN)
    }
    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, fill)
        canvas.drawRect(bounds, grid)
    }
    override fun setAlpha(alpha: Int) { grid.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { grid.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * The power card's background: its rounded fill and a soft glow centred on the power button
 * while Sukut is on. [anchor] is the power button; its centre is read at draw time, so layout
 * changes need no bookkeeping. The glow fades in and out (0.7 s) and is otherwise still.
 */
internal class HeroBackdrop(private val card: Drawable, private val anchor: View, private val radiusPx: Float,
    initialColor: Int, private val motion: Boolean) : Drawable() {
    private var glowColor = initialColor
    private var lit = 0f            // 0 off … 1 on
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val box = RectF()
    private var litAnimator: ValueAnimator? = null
    private var shaderKey = LongArray(0)

    fun setState(on: Boolean, color: Int) {
        if (glowColor != color) { glowColor = color; invalidateSelf() }
        val target = if (on) 1f else 0f
        if (!motion) { lit = target; invalidateSelf(); return }
        if (litAnimator?.isRunning == true || lit == target) return
        litAnimator = ValueAnimator.ofFloat(lit, target).apply {
            duration = 700
            addUpdateListener { lit = it.animatedValue as Float; invalidateSelf() }
            start()
        }
    }
    fun pause() { litAnimator?.end() }

    override fun onBoundsChange(bounds: Rect) {
        card.bounds = bounds
        box.set(bounds); clip.rewind(); clip.addRoundRect(box, radiusPx, radiusPx, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        card.draw(canvas)
        if (bounds.isEmpty || lit <= .01f) return
        val cx = anchor.left + anchor.width / 2f
        val cy = anchor.top + anchor.height / 2f
        val alpha = (lit * 58).toInt()
        val r = anchor.width * 1.3f
        // Rebuilt only when the glow actually changes (fade, colour, layout), not on every redraw.
        val key = longArrayOf(cx.toBits().toLong(), cy.toBits().toLong(), r.toBits().toLong(), alpha.toLong(), glowColor.toLong())
        if (!key.contentEquals(shaderKey)) {
            shaderKey = key
            glow.shader = RadialGradient(cx, cy, r, intArrayOf(withAlpha(glowColor, alpha), withAlpha(glowColor, alpha / 3), glowColor and 0x00FFFFFF),
                floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.save(); canvas.clipPath(clip)
        canvas.drawCircle(cx, cy, r, glow)
        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Int) = (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
