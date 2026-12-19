package com.osama.cleanwave

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.cos

/** Visual feedback only. The worker and touch targets never wait for this transition. */
internal class ActivationWave(context: Context) {
    private val seen = context.getDrawable(R.drawable.ic_sukut_tile)!!.mutate().apply {
        // Original Sukut vector. Center its ink (12.15, 11.84 in the 24-unit viewport).
        setBounds(-122, -118, 118, 122)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private var start = 0L
    private var finish = 0L
    fun begin() { start = SystemClock.uptimeMillis(); finish = 0L }
    fun complete() { finish = SystemClock.uptimeMillis() }
    fun reset() { finish = 0L }

    private fun ease(value: Float): Float {
        val v = value.coerceIn(0f,1f)
        return v*v*(3f-2f*v)
    }

    /** Returns the opacity of the next symbol. */
    fun draw(canvas: Canvas, cx: Float, cy: Float, r: Float, ink: Int, accent: Int,
             connecting: Boolean, animated: Boolean): Float {
        if (!connecting && (!animated || finish == 0L)) { reset(); return 1f }
        val now = SystemClock.uptimeMillis()
        val exit = if (connecting) 0f else ((now-finish)/460f).coerceIn(0f,1f)
        if (exit >= 1f) { reset(); return 1f }
        val t = if (animated) ((now-start)%2400L)*2.0*PI/2400.0 else 0.0
        val enter = if (animated) ease((now-start)/180f) else 1f
        val fade = ease(exit/.54f)
        val expand = 1f-(1f-exit)*(1f-exit)
        canvas.save()
        canvas.translate(cx,cy)
        line.color = if (connecting) ink else accent
        for (layer in 0..1) {
            val base = if (layer==0) .79f else .915f
            val size = base+(1.225f-base)*expand
            val amp = (if (layer==0) .047f else .028f)*enter*(1f-expand)
            path.rewind()
            for (i in 0 until COUNT) {
                val a = i*2.0*PI/COUNT
                val offset = (.68*sin(5*a-2*t+layer*.8)+.32*sin(8*a+3*t)).toFloat()
                val radius = r*(size+amp*offset)
                if (i==0) path.moveTo(radius,0f) else path.lineTo(xs[i]*radius,ys[i]*radius)
            }
            path.close()
            line.alpha = ((if (layer==0) 190 else 75)*(1f-ease(exit))*(.4f+.6f*enter)).toInt()
            line.strokeWidth = r*(if (layer==0) .035f else .022f)
            canvas.drawPath(path,line)
        }
        val scale = r*1.08f/213f*(.90f+.10f*enter-.18f*fade)
        canvas.scale(scale,scale)
        seen.setTint(ink)
        seen.alpha = (255*(1f-fade)).toInt()
        seen.draw(canvas)
        canvas.restore()
        return ease((exit-.30f)/.66f)
    }
    private companion object {
        const val COUNT = 112
        val xs = FloatArray(COUNT) { cos(it*2*PI/COUNT).toFloat() }
        val ys = FloatArray(COUNT) { sin(it*2*PI/COUNT).toFloat() }
    }
}
