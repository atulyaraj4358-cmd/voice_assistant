package com.atul.heyatul

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun View.dp(v: Int): Int = context.dp(v)

object Theme {
    val BASE = Color.parseColor("#171A2B")
    val LIGHT = Color.parseColor("#252A45")
    val DARK = Color.parseColor("#080A14")
    val CYAN = Color.parseColor("#27D6FF")
    val PURPLE = Color.parseColor("#B678FF")
    val PINK = Color.parseColor("#FF6BD6")
    val GREEN = Color.parseColor("#45E08A")
    val RED = Color.parseColor("#FF6B6B")
    val TEXT = Color.parseColor("#E8ECFF")
    val MUTED = Color.parseColor("#8E97B8")
}

/** Slowly moving aurora glow behind the whole screen. */
class AuroraView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f

    // color, base x, base y, radius factor, speed, phase
    private val blobs = listOf(
        floatArrayOf(0.10f, 0.15f, 0.55f, 1f, 0.00f),
        floatArrayOf(0.80f, 0.30f, 0.50f, 2f, 0.30f),
        floatArrayOf(0.30f, 0.60f, 0.60f, 1f, 0.55f),
        floatArrayOf(0.85f, 0.85f, 0.50f, 2f, 0.80f)
    )
    private val colors = intArrayOf(
        Color.parseColor("#12E6B0"),
        Color.parseColor("#7A5CFF"),
        Color.parseColor("#1E90FF"),
        Color.parseColor("#FF4FD8")
    )

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 26000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            if (!anim.isStarted) anim.start()
        } else {
            anim.cancel()
        }
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawColor(Color.parseColor("#090A15"))
        val twoPi = (2 * Math.PI).toFloat()
        for ((i, b) in blobs.withIndex()) {
            val ph = t * b[3] + b[4]
            val cx = w * (b[0] + 0.20f * sin(twoPi * ph))
            val cy = h * (b[1] + 0.10f * cos(twoPi * ph))
            val r = max(w, h) * b[2] * 0.55f
            val col = colors[i]
            paint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(Color.argb(120, Color.red(col), Color.green(col), Color.blue(col)), Color.argb(0, Color.red(col), Color.green(col), Color.blue(col))),
                null, Shader.TileMode.CLAMP
            )
            c.save()
            c.scale(1.8f, 0.6f, cx, cy)
            c.drawCircle(cx, cy, r, paint)
            c.restore()
        }
    }
}

/** Gradient-coloured text. */
class GradientTextView(ctx: Context) : AppCompatTextView(ctx) {
    var colors: IntArray = intArrayOf(Theme.CYAN, Theme.PURPLE, Theme.PINK)
        set(v) {
            field = v
            applyShader()
        }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        applyShader()
    }

    private fun applyShader() {
        val w = width.toFloat()
        if (w <= 0f) return
        paint.shader = LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP)
        invalidate()
    }
}

/** A soft, raised (neumorphic) card. selectedLook / pressed = pushed-in with a glowing edge. */
open class NeuCard(ctx: Context) : FrameLayout(ctx) {
    protected val m = ctx.dp(10)
    var radius = ctx.dp(22).toFloat()
    var selectedLook = false
        set(v) {
            field = v
            invalidate()
        }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        clipChildren = false
        clipToPadding = false
        setInner(dp(14), dp(12), dp(14), dp(12))
    }

    fun setInner(l: Int, t: Int, r: Int, b: Int) = setPadding(m + l, m + t, m + r, m + b)

    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val rect = RectF(m.toFloat(), m.toFloat(), (width - m).toFloat(), (height - m).toFloat())
        if (rect.width() <= 0 || rect.height() <= 0) return
        val inset = selectedLook || isPressed
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        if (!inset) {
            p.color = Theme.BASE
            p.setShadowLayer(m * 0.9f, m * 0.5f, m * 0.5f, Theme.DARK)
            c.drawRoundRect(rect, radius, radius, p)
            p.setShadowLayer(m * 0.9f, -m * 0.5f, -m * 0.5f, Theme.LIGHT)
            c.drawRoundRect(rect, radius, radius, p)
        } else {
            p.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                Color.parseColor("#0E1020"), Color.parseColor("#1D2138"), Shader.TileMode.CLAMP
            )
            c.drawRoundRect(rect, radius, radius, p)
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2).toFloat() * 0.75f
            p.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                Theme.CYAN, Theme.PURPLE, Shader.TileMode.CLAMP
            )
            p.setShadowLayer(m * 0.6f, 0f, 0f, Color.argb(130, 39, 214, 255))
            c.drawRoundRect(rect, radius, radius, p)
        }
    }
}

/** A neumorphic button with gradient text. Use select() when it works as a chip/toggle. */
class NeuButton(ctx: Context, label: String, size: Float = 15f) : NeuCard(ctx) {
    val tv = GradientTextView(ctx).apply {
        text = label
        textSize = size
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
    }

    init {
        addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setInner(dp(14), dp(14), dp(14), dp(14))
        isClickable = true
    }

    fun select(sel: Boolean) {
        selectedLook = sel
        tv.colors = if (sel) intArrayOf(Theme.CYAN, Theme.GREEN) else intArrayOf(Theme.MUTED, Theme.MUTED)
    }
}
