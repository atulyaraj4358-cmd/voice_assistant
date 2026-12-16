package com.atul.heyatul

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** The floating eye: sleeps (closed line) and opens when Atul wakes. */
class EyeView(context: Context) : View(context) {

    private var open = 0f
    private var pulse = 0f
    private var irisColor = Color.parseColor("#27D6FF")

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val clip = Path()

    private var openAnim: ValueAnimator? = null
    private val pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 700
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    private fun animateOpen(to: Float) {
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(open, to).apply {
            duration = 320
            addUpdateListener {
                open = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        if (to > 0f) {
            if (!pulseAnim.isRunning) pulseAnim.start()
        } else {
            pulseAnim.cancel()
        }
    }

    fun sleep() {
        animateOpen(0f)
    }

    fun listening() {
        irisColor = Color.parseColor("#27D6FF")
        animateOpen(1f)
    }

    fun thinking() {
        irisColor = Color.parseColor("#B678FF")
        animateOpen(1f)
    }

    fun speaking() {
        irisColor = Color.parseColor("#45E08A")
        animateOpen(1f)
    }

    override fun onDetachedFromWindow() {
        pulseAnim.cancel()
        openAnim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2
        val cy = h / 2

        bg.color = Color.argb(170, 10, 12, 20)
        c.drawCircle(cx, cy, w / 2f - 2f, bg)

        val ew = w * 0.74f
        val eh = h * 0.46f * open

        if (open < 0.06f) {
            path.reset()
            path.moveTo(cx - ew / 2, cy)
            path.quadTo(cx, cy + h * 0.13f, cx + ew / 2, cy)
            stroke.color = Color.argb(230, 170, 180, 205)
            c.drawPath(path, stroke)
            return
        }

        val oval = RectF(cx - ew / 2, cy - eh / 2, cx + ew / 2, cy + eh / 2)
        clip.reset()
        clip.addOval(oval, Path.Direction.CW)

        c.save()
        c.clipPath(clip)
        fill.color = Color.WHITE
        c.drawRect(oval, fill)
        val ir = eh * 0.56f * (1f + 0.08f * pulse)
        fill.color = irisColor
        c.drawCircle(cx, cy, ir, fill)
        fill.color = Color.BLACK
        c.drawCircle(cx, cy, ir * 0.5f, fill)
        fill.color = Color.WHITE
        c.drawCircle(cx - ir * 0.3f, cy - ir * 0.3f, ir * 0.18f, fill)
        c.restore()

        stroke.color = irisColor
        c.drawOval(oval, stroke)
    }
}
