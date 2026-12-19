package com.osama.cleanwave

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

/** Decorative, never samples audio. */
internal class HomeRibbon(context: Context, private val motion: Boolean): View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE
        strokeWidth=resources.displayMetrics.density*1.6f
        strokeCap=Paint.Cap.ROUND
    }
    private val line=Path()
    private var live=false
    private var tint=0
    fun update(active:Boolean,color:Int) {
        if (live==active && tint==color) return
        live=active
        tint=color
        invalidate()
    }
    override fun onDraw(c:Canvas) {
        val moving=live && motion && isShown && windowVisibility==VISIBLE
        val phase=if(moving) (android.os.SystemClock.uptimeMillis()%6000)*PI/3000 else 0.0
        for(layer in 0..2) {
            ink.color=tint
            ink.alpha=if(live) 210-layer*70 else 88-layer*28
            line.rewind()
            for(i in 0..96) {
                val u=i/96.0
                val env=sin(PI*u).pow(2)
                val y=height*(.5+env*(if(live) .36 else .15)*sin(PI*5*u-phase+layer*.84)*(.75+.25*cos(phase+u*PI*4)))
                if(i==0) line.moveTo(0f,y.toFloat()) else line.lineTo((width*u).toFloat(),y.toFloat())
            }
            c.drawPath(line,ink)
        }
        if(moving) postInvalidateDelayed(40)
    }
    override fun onWindowVisibilityChanged(visibility:Int) {
        super.onWindowVisibilityChanged(visibility)
        if(visibility==VISIBLE) invalidate()
    }
}
