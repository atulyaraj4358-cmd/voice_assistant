package com.atul.heyatul

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.sin

/**
 * The floating avatar. Shows your own image (or a default eye) inside a circle,
 * with a different animation for each state: sleeping, listening, thinking, speaking.
 */
class EyeView(context: Context) : View(context), AvatarControl {

    enum class State { SLEEP, LISTENING, THINKING, SPEAKING }

    private var state = State.SLEEP
    private var open = 0f
    private var phase = 0f
    private var avatar: Bitmap? = null

    private val cyan = Color.parseColor("#27D6FF")
    private val purple = Color.parseColor("#B678FF")
    private val green = Color.parseColor("#45E08A")

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val clip = Path()

    private var openAnim: ValueAnimator? = null
    private val loop = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        duration = 3600
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setAvatar(b: Bitmap?) {
        avatar = b
        invalidate()
    }

    override fun sleep() = setState(State.SLEEP, 0f)
    override fun listening() = setState(State.LISTENING, 1f)
    override fun thinking() = setState(State.THINKING, 1f)
    override fun speaking() = setState(State.SPEAKING, 1f)

    override fun setAmplitude(a: Float) {}

    fun setState(s: State) = setState(s, if (s == State.SLEEP) 0f else 1f)

    private fun setState(s: State, target: Float) {
        state = s
        loop.duration = when (s) {
            State.SLEEP -> 3600L
            State.LISTENING -> 1500L
            State.THINKING -> 1100L
            State.SPEAKING -> 900L
        }
        if (loop.isStarted) {
            loop.cancel()
            loop.start()
        }
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(open, target).apply {
            duration = 320
            addUpdateListener {
                open = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!loop.isStarted) loop.start()
    }

    override fun onDetachedFromWindow() {
        loop.cancel()
        openAnim?.cancel()
        super.onDetachedFromWindow()
    }

    private fun withAlpha(c: Int, a: Int): Int =
        Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    private fun stateColor() = when (state) {
        State.SLEEP -> Color.parseColor("#9AA3B8")
        State.LISTENING -> cyan
        State.THINKING -> purple
        State.SPEAKING -> green
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2
        val cy = h / 2
        val half = min(w, h) / 2f
        val pad = half * 0.2f
        val twoPi = (2 * Math.PI).toFloat()
        var ir = half - pad
        if (state == State.SLEEP) ir *= 1f + 0.03f * sin(phase * twoPi)

        // animated rings
        when (state) {
            State.SLEEP -> {
                ring.strokeWidth = 3f
                ring.color = withAlpha(cyan, 55)
                c.drawCircle(cx, cy, ir + pad * 0.5f, ring)
            }
            State.LISTENING -> {
                ring.strokeWidth = 4f
                for (k in 0..1) {
                    val p = (phase + k * 0.5f) % 1f
                    ring.color = withAlpha(cyan, (210 * (1f - p)).toInt())
                    c.drawCircle(cx, cy, ir + pad * p, ring)
                }
            }
            State.THINKING -> {
                val r = ir + pad * 0.5f
                ring.strokeWidth = 4f
                ring.color = withAlpha(purple, 70)
                c.drawCircle(cx, cy, r, ring)
                ring.strokeWidth = 7f
                ring.color = purple
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), phase * 360f, 110f, false, ring)
            }
            State.SPEAKING -> {
                ring.strokeWidth = 4f
                for (k in 0..2) {
                    val p = 0.5f + 0.5f * sin(phase * twoPi + k * 1.3f)
                    ring.color = withAlpha(green, (90 + 150 * p).toInt())
                    c.drawCircle(cx, cy, ir + pad * (0.25f + 0.75f * p * (k + 1) / 3f), ring)
                }
            }
        }

        // content inside a circle
        clip.reset()
        clip.addCircle(cx, cy, ir, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val bmp = avatar
        if (bmp != null) {
            val s = min(bmp.width, bmp.height)
            val src = Rect((bmp.width - s) / 2, (bmp.height - s) / 2, (bmp.width + s) / 2, (bmp.height + s) / 2)
            bmpPaint.alpha = (115 + 140 * open).toInt().coerceIn(0, 255)
            c.drawBitmap(bmp, src, RectF(cx - ir, cy - ir, cx + ir, cy + ir), bmpPaint)
        } else {
            drawEye(c, cx, cy, ir)
        }
        c.restore()

        ring.strokeWidth = 3f
        ring.color = withAlpha(stateColor(), 230)
        c.drawCircle(cx, cy, ir, ring)
    }

    private fun drawEye(c: Canvas, cx: Float, cy: Float, ir: Float) {
        fill.color = Color.argb(215, 10, 12, 20)
        c.drawCircle(cx, cy, ir, fill)

        val ew = ir * 1.5f
        val eh = ir * 0.9f * open
        if (open < 0.06f) {
            path.reset()
            path.moveTo(cx - ew / 2, cy)
            path.quadTo(cx, cy + ir * 0.25f, cx + ew / 2, cy)
            ring.strokeWidth = 4f
            ring.color = Color.argb(230, 170, 180, 205)
            c.drawPath(path, ring)
            return
        }
        val oval = RectF(cx - ew / 2, cy - eh / 2, cx + ew / 2, cy + eh / 2)
        val eyeClip = Path().apply { addOval(oval, Path.Direction.CW) }
        c.save()
        c.clipPath(eyeClip)
        fill.color = Color.WHITE
        c.drawRect(oval, fill)
        val r = eh * 0.56f
        fill.color = stateColor()
        c.drawCircle(cx, cy, r, fill)
        fill.color = Color.BLACK
        c.drawCircle(cx, cy, r * 0.5f, fill)
        fill.color = Color.WHITE
        c.drawCircle(cx - r * 0.3f, cy - r * 0.3f, r * 0.18f, fill)
        c.restore()
    }
}
