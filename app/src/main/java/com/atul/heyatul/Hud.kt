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
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object Hud {
    val BG = Color.parseColor("#03040A")
    val CYAN = Color.parseColor("#00F5FF")
    val BLUE = Color.parseColor("#00A8FF")
    val VIOLET = Color.parseColor("#7B2CBF")
    val MAGENTA = Color.parseColor("#FF007F")
    val GOLD = Color.parseColor("#FFD166")
    val DANGER = Color.parseColor("#FF3B5C")
    val GREEN = Color.parseColor("#2CFFA6")
    val TEXT = Color.parseColor("#DDF8FF")
    val MUTED = Color.parseColor("#6E8CA0")

    fun alpha(c: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    fun mono(bold: Boolean = false): Typeface =
        if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
}

/** Dark obsidian background: drifting cyan/violet nebula, cyber grid, scanline, vignette and a faint flicker. */
class HudBackgroundView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint().apply { color = Hud.alpha(Hud.CYAN, 18); strokeWidth = 1f }
    private val rnd = Random()
    private var t = 0f
    private var m = 1f
    private var neb1: RadialGradient? = null
    private var neb2: RadialGradient? = null
    private var neb3: RadialGradient? = null
    private var vig: RadialGradient? = null
    private var scan: LinearGradient? = null
    private var grid = FloatArray(0)
    private var gridCount = 0
    private val step = ctx.dp(56)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        strokeCap = Paint.Cap.SQUARE
    }
    private var flicker = 0

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 30000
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

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        m = max(w, h).toFloat()
        neb1 = RadialGradient(0f, 0f, m * 0.7f, intArrayOf(Hud.alpha(Hud.CYAN, 64), Hud.alpha(Hud.CYAN, 0)), null, Shader.TileMode.CLAMP)
        neb2 = RadialGradient(0f, 0f, m * 0.8f, intArrayOf(Hud.alpha(Hud.VIOLET, 90), Hud.alpha(Hud.VIOLET, 0)), null, Shader.TileMode.CLAMP)
        neb3 = RadialGradient(0f, 0f, m * 0.6f, intArrayOf(Hud.alpha(Hud.BLUE, 50), Hud.alpha(Hud.BLUE, 0)), null, Shader.TileMode.CLAMP)
        vig = RadialGradient(
            w / 2f, h / 2f, m * 0.75f,
            intArrayOf(0x00000000, 0x00000000, 0xCC000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        scan = LinearGradient(0f, 0f, 0f, 160f, intArrayOf(0, Hud.alpha(Hud.CYAN, 36), 0), null, Shader.TileMode.CLAMP)
        val cols = w / step + 2
        val rows = h / step + 3
        grid = FloatArray((cols + rows) * 4)
        var k = 0
        for (i in 0 until cols) {
            val x = (i * step).toFloat()
            grid[k++] = x
            grid[k++] = -step.toFloat()
            grid[k++] = x
            grid[k++] = h.toFloat() + step
        }
        for (j in 0 until rows) {
            val y = (j * step - step).toFloat()
            grid[k++] = 0f
            grid[k++] = y
            grid[k++] = w.toFloat()
            grid[k++] = y
        }
        gridCount = k
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = (t * 2 * PI).toFloat()
        c.drawColor(Hud.BG)
        p.shader = neb1
        c.save(); c.translate(w * 0.18f + 40f * sin(s), h * 0.22f + 30f * cos(s)); c.drawCircle(0f, 0f, m * 0.7f, p); c.restore()
        p.shader = neb2
        c.save(); c.translate(w * 0.86f + 30f * cos(s), h * 0.72f + 40f * sin(s)); c.drawCircle(0f, 0f, m * 0.8f, p); c.restore()
        p.shader = neb3
        c.save(); c.translate(w * 0.5f + 50f * sin(s * 2f), h * 0.5f); c.drawCircle(0f, 0f, m * 0.6f, p); c.restore()
        c.save(); c.translate(0f, (t * step * 4f) % step); c.drawLines(grid, 0, gridCount, gridPaint); c.restore()
        p.shader = scan
        c.save(); c.translate(0f, ((t * 3f) % 1f) * (h + 320f) - 160f); c.drawRect(0f, 0f, w, 160f, p); c.restore()
        p.shader = vig
        c.drawRect(0f, 0f, w, h, p)
        val em = dp(6).toFloat()
        val el = dp(30).toFloat()
        edge.color = Hud.alpha(Hud.CYAN, 170)
        c.drawLine(em, em + el, em, em, edge); c.drawLine(em, em, em + el, em, edge)
        c.drawLine(w - em - el, em, w - em, em, edge); c.drawLine(w - em, em, w - em, em + el, edge)
        c.drawLine(em, h - em - el, em, h - em, edge); c.drawLine(em, h - em, em + el, h - em, edge)
        c.drawLine(w - em - el, h - em, w - em, h - em, edge); c.drawLine(w - em, h - em, w - em, h - em - el, edge)
        edge.color = Hud.alpha(Hud.CYAN, 36)
        c.drawLine(em + el + dp(10), em, w - em - el - dp(10), em, edge)
        c.drawLine(em + el + dp(10), h - em, w - em - el - dp(10), h - em, edge)
        if (rnd.nextInt(90) == 0) flicker = 3
        if (flicker > 0) {
            flicker--
            p.shader = null
            p.color = Color.argb(14, 0, 245, 255)
            c.drawRect(0f, 0f, w, h, p)
        }
    }
}

/** Dark glass card: translucent body, glowing 1dp border and corner brackets. */
open class HudCard(ctx: Context, var accent: Int = Hud.CYAN) : FrameLayout(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, ctx.dp(1).toFloat())
    }
    private val brk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        strokeCap = Paint.Cap.SQUARE
    }
    private val rect = RectF()
    var lit = false
        set(v) {
            field = v
            invalidate()
        }

    private var flashV = 0f
    private var flashAnim: ValueAnimator? = null

    /** Quick neon flash, used when a button is tapped. */
    fun pulse() {
        flashAnim?.cancel()
        flashAnim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 380
            addUpdateListener {
                flashV = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    init {
        setWillNotDraw(false)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val inset = dp(1).toFloat()
        rect.set(inset, inset, width - inset, height - inset)
        val r = dp(10).toFloat()
        val on = lit || isPressed
        fill.color = if (on) Hud.alpha(accent, 46) else Color.argb(150, 6, 14, 28)
        c.drawRoundRect(rect, r, r, fill)
        if (flashV > 0.01f) {
            fill.color = Hud.alpha(accent, (flashV * 110).toInt())
            c.drawRoundRect(rect, r, r, fill)
        }
        border.color = Hud.alpha(accent, if (on) 230 else 110)
        c.drawRoundRect(rect, r, r, border)
        brk.color = accent
        val len = dp(12).toFloat()
        val l = rect.left
        val t = rect.top
        val rr = rect.right
        val b = rect.bottom
        c.drawLine(l, t + len, l, t, brk); c.drawLine(l, t, l + len, t, brk)
        c.drawLine(rr - len, t, rr, t, brk); c.drawLine(rr, t, rr, t + len, brk)
        c.drawLine(l, b - len, l, b, brk); c.drawLine(l, b, l + len, b, brk)
        c.drawLine(rr - len, b, rr, b, brk); c.drawLine(rr, b, rr, b - len, brk)
    }
}

/** Neon glass button with haptic feedback. Also works as a selectable chip (select()). */
class HudButton(ctx: Context, label: String, accent: Int = Hud.CYAN, size: Float = 13f) : HudCard(ctx, accent) {
    val tv = GradientTextView(ctx).apply {
        text = label
        textSize = size
        typeface = Hud.mono(true)
        gravity = Gravity.CENTER
        letterSpacing = 0.08f
        setTextColor(Color.WHITE)
        colors = intArrayOf(Hud.TEXT, accent)
    }
    private var pulse: ValueAnimator? = null

    init {
        addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setPadding(dp(14), dp(13), dp(14), dp(13))
        isClickable = true
    }

    fun onTap(action: () -> Unit) {
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            pulse()
            animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            action()
        }
    }

    fun select(sel: Boolean) {
        lit = sel
        tv.colors = if (sel) intArrayOf(Hud.CYAN, Hud.BLUE) else intArrayOf(Hud.MUTED, Hud.MUTED)
    }

    fun neon(on: Boolean) {
        pulse?.cancel()
        if (!on) {
            alpha = 1f
            return
        }
        pulse = ValueAnimator.ofFloat(0.78f, 1f).apply {
            duration = 900
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { this@HudButton.alpha = it.animatedValue as Float }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        pulse?.cancel()
        super.onDetachedFromWindow()
    }
}

/** Small status pill: coloured dot + monospace label. */
class StatusPill(ctx: Context) : View(ctx) {
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Hud.mono(true)
        textSize = ctx.dp(11).toFloat()
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, ctx.dp(1).toFloat())
    }
    private val rect = RectF()
    private var pt = 0f
    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pt = it.animatedValue as Float
            invalidate()
        }
    }
    private var label = "IDLE"
    private var color = Hud.CYAN

    fun set(l: String, c: Int) {
        label = l
        color = c
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pulse.start()
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(dp(112), dp(26))
    }

    override fun onDraw(c: Canvas) {
        rect.set(1f, 1f, width - 1f, height - 1f)
        ring.color = Hud.alpha(color, 200)
        c.drawRoundRect(rect, height / 2f, height / 2f, ring)
        dot.color = color
        c.drawCircle(dp(12).toFloat(), height / 2f, dp(4).toFloat() + dp(2).toFloat() * sin(pt * 2f * PI.toFloat()), dot)
        txt.color = color
        c.drawText(label, dp(24).toFloat(), height / 2f + dp(4).toFloat(), txt)
    }
}

/** Ring showing how many setup items are online, e.g. 5/6. */
class SetupRing(ctx: Context) : View(ctx) {
    private val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(4).toFloat()
        color = Hud.alpha(Hud.CYAN, 40)
    }
    private val arcP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(4).toFloat()
        strokeCap = Paint.Cap.ROUND
        color = Hud.CYAN
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Hud.mono(true)
        textAlign = Paint.Align.CENTER
        color = Hud.TEXT
        textSize = ctx.dp(13).toFloat()
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Hud.mono()
        textAlign = Paint.Align.CENTER
        color = Hud.MUTED
        textSize = ctx.dp(7).toFloat()
    }
    private val rect = RectF()
    private var done = 0
    private var total = 6

    fun set(d: Int, t: Int) {
        done = d
        total = max(1, t)
        arcP.color = if (d >= t) Hud.GREEN else Hud.CYAN
        invalidate()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(dp(62), dp(62))
    }

    override fun onDraw(c: Canvas) {
        val pad = dp(5).toFloat()
        rect.set(pad, pad, width - pad, height - pad)
        c.drawArc(rect, 0f, 360f, false, bgP)
        c.drawArc(rect, -90f, 360f * done / total, false, arcP)
        c.drawText("$done/$total", width / 2f, height / 2f + dp(2).toFloat(), txt)
        c.drawText("ONLINE", width / 2f, height / 2f + dp(12).toFloat(), small)
    }
}

/** Big glowing TALK orb. */
class HudOrb(ctx: Context) : View(ctx) {
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Hud.mono(true)
        textAlign = Paint.Align.CENTER
        color = Hud.TEXT
        textSize = ctx.dp(13).toFloat()
        letterSpacing = 0.15f
    }
    private var t = 0f
    private var shader: RadialGradient? = null
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1800
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        isClickable = true
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(dp(104), dp(104))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        shader = RadialGradient(
            0f, 0f, w / 2f,
            intArrayOf(Hud.alpha(Hud.CYAN, 200), Hud.alpha(Hud.BLUE, 90), Hud.alpha(Hud.VIOLET, 0)),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = width / 2f
        c.save()
        c.translate(cx, cy)
        val s = 0.78f + 0.06f * sin(t * 2f * PI.toFloat())
        c.scale(s, s)
        glow.shader = shader
        c.drawCircle(0f, 0f, r, glow)
        c.restore()
        ring.color = Hud.alpha(Hud.CYAN, 230)
        c.drawCircle(cx, cy, r * 0.5f, ring)
        ring.color = Hud.alpha(Hud.CYAN, ((1f - t) * 160f).toInt())
        c.drawCircle(cx, cy, r * (0.5f + 0.45f * t), ring)
        c.drawText("TALK", cx, cy + dp(5).toFloat(), txt)
    }
}

/** Rotating tick ring with three callout labels around the core. */
class ReticleView(ctx: Context) : View(ctx) {
    var model = "MODEL: --"
    private val names = AvatarState.values().map { "CORE // " + it.name }
    private val meter = Paint().apply { strokeWidth = ctx.dp(5).toFloat() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(1).toFloat()
        color = Hud.alpha(Hud.CYAN, 110)
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = ctx.dp(1).toFloat()
        color = Hud.alpha(Hud.CYAN, 190)
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Hud.mono(true)
        color = Hud.alpha(Hud.CYAN, 230)
        textSize = ctx.dp(9).toFloat()
        letterSpacing = 0.08f
    }
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 40000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f * 0.96f
        c.drawCircle(cx, cy, r, ring)
        c.save()
        c.rotate(t, cx, cy)
        for (i in 0 until 72) {
            val len = if (i % 6 == 0) dp(9).toFloat() else dp(4).toFloat()
            c.drawLine(cx, cy - r, cx, cy - r + len, tick)
            c.rotate(5f, cx, cy)
        }
        c.restore()
        // callouts with leader lines
        val lx = cx - r * 0.72f
        val ly = cy - r * 0.72f
        c.drawLine(lx, ly, lx + dp(40).toFloat(), ly, tick)
        c.drawText("NEURAL CORE", max(0f, lx - dp(8).toFloat()), ly - dp(4).toFloat(), txt)
        val rx = cx + r * 0.72f
        val ry = cy - r * 0.55f
        c.drawLine(rx - dp(40).toFloat(), ry, rx, ry, tick)
        val up = "VOICE UPLINK"
        c.drawText(up, min(width.toFloat() - txt.measureText(up), rx - dp(40).toFloat()), ry - dp(4).toFloat(), txt)
        val by = cy + r * 0.98f
        val mw = txt.measureText(model)
        c.drawText(model, max(0f, cx - mw / 2f), min(height - dp(2).toFloat(), by + dp(10).toFloat()), txt)
        // live readouts: core state + loudness meter
        val my = cy + r * 0.80f
        c.drawText(names[AtlasBus.state.ordinal], max(0f, cx - r * 0.95f), my, txt)
        var a = AtlasBus.amp
        if (AtlasBus.state == AvatarState.SPEAKING && a < 0.05f) {
            a = 0.5f + 0.4f * sin((System.currentTimeMillis() % 600L) / 600f * 6.2832f)
        }
        val lvl = (a * 10f).toInt()
        val bx = cx + r * 0.28f
        for (i in 0 until 10) {
            meter.color = if (i < lvl) Hud.alpha(Hud.CYAN, 230) else Hud.alpha(Hud.CYAN, 40)
            val x = bx + i * dp(8).toFloat()
            c.drawLine(x, my - dp(10).toFloat(), x, my, meter)
        }
    }
}
