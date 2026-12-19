package com.atul.heyatul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen JARVIS HUD: giant rotating reactor rings, wireframe globe, orbiting data nodes,
 * telemetry panels with leader lines, live bars, radar, laser sweep, particle matrix and glitches.
 * The 3D core itself is a separate AtlasCoreView placed on top at the centre.
 */
class JarvisHudView(ctx: Context) : View(ctx) {

    var left: Array<String> = arrayOf("")
    var right: Array<String> = arrayOf("")
    var ticker: String = ""
    var onExit: (() -> Unit)? = null

    private val d = ctx.resources.displayMetrics.density
    private val twoPi = (2 * PI).toFloat()
    private val rnd = Random()
    private var running = false
    private var lastNs = 0L
    private var time = 0f
    private var amp = 0f
    private var glitch = 0
    private var cx = 0f
    private var cy = 0f
    private var mn = 1f

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d * 1.2f; strokeCap = Paint.Cap.ROUND }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.mono(); textSize = d * 10f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.mono(true); textSize = d * 10f; letterSpacing = 0.1f }
    private val rect = RectF()
    private val dashes = arrayOf(
        DashPathEffect(floatArrayOf(d * 26f, d * 12f), 0f),
        DashPathEffect(floatArrayOf(d * 6f, d * 8f), 0f),
        DashPathEffect(floatArrayOf(d * 50f, d * 20f, d * 4f, d * 20f), 0f)
    )

    // globe: 5 latitude circles + 8 meridian circles, 37 points each
    private val gk = 36
    private val gPoly = 13
    private val gp = FloatArray(gPoly * (gk + 1) * 3)
    private val gProj = FloatArray(gPoly * (gk + 1) * 2)
    private val gLines = FloatArray(gPoly * gk * 4)

    // orbiting nodes, matrix rain, radar blips, bars
    private val nodeA = FloatArray(8)
    private val matrix = FloatArray(70 * 2)
    private val matrixV = FloatArray(70)
    private val blipA = FloatArray(6)
    private val blipR = FloatArray(6)
    private val bars = FloatArray(48 * 4)
    private var laser: LinearGradient? = null

    init {
        var k = 0
        val lats = floatArrayOf(-60f, -30f, 0f, 30f, 60f)
        for (la in lats) {
            val phi = la * PI.toFloat() / 180f
            for (i in 0..gk) {
                val th = twoPi * i / gk
                gp[k++] = cos(phi) * cos(th)
                gp[k++] = sin(phi)
                gp[k++] = cos(phi) * sin(th)
            }
        }
        for (m in 0 until 8) {
            val lam = PI.toFloat() * m / 8f
            for (i in 0..gk) {
                val ph = twoPi * i / gk
                gp[k++] = cos(ph) * cos(lam)
                gp[k++] = sin(ph)
                gp[k++] = cos(ph) * sin(lam)
            }
        }
        for (i in 0 until 8) nodeA[i] = rnd.nextFloat() * twoPi
        for (i in 0 until 6) {
            blipA[i] = rnd.nextFloat() * 360f
            blipR[i] = 0.55f + rnd.nextFloat() * 0.4f
        }
        for (i in 0 until 70) matrixV[i] = 20f + rnd.nextFloat() * 60f
    }

    private val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onDoubleTap(e: MotionEvent): Boolean {
            onExit?.invoke()
            return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean = gd.onTouchEvent(e) || super.onTouchEvent(e)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        cx = w / 2f
        cy = h / 2f
        mn = min(w, h).toFloat()
        for (i in 0 until 70) {
            matrix[i * 2] = rnd.nextFloat() * w
            matrix[i * 2 + 1] = rnd.nextFloat() * h
        }
        laser = LinearGradient(0f, 0f, 0f, d * 60f, intArrayOf(0, Hud.alpha(Hud.CYAN, 90), 0), null, Shader.TileMode.CLAMP)
    }

    // ---------- loop ----------

    private val cb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastNs == 0L) 0.016f else ((frameTimeNanos - lastNs) / 1_000_000_000f).coerceAtMost(0.05f)
            lastNs = frameTimeNanos
            time += dt
            val target = AtlasBus.amp
            amp += ((if (AtlasBus.state == AvatarState.SPEAKING && target < 0.05f) 0.5f + 0.3f * sin(time * 10f) else target) - amp) * 0.3f
            for (i in 0 until 70) {
                matrix[i * 2 + 1] += matrixV[i] * dt
                if (matrix[i * 2 + 1] > height) {
                    matrix[i * 2 + 1] = 0f
                    matrix[i * 2] = rnd.nextFloat() * width
                }
            }
            if (glitch > 0) glitch-- else if (rnd.nextInt(70) == 0) glitch = 4
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun start() {
        if (!running) {
            running = true
            lastNs = 0L
            Choreographer.getInstance().postFrameCallback(cb)
        }
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(cb)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) start() else stop()
    }

    // ---------- drawing ----------

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 10f) return
        val st = AtlasBus.state
        val col = when (st) {
            AvatarState.IDLE -> Hud.CYAN
            AvatarState.LISTENING -> Hud.GREEN
            AvatarState.THINKING -> Hud.GOLD
            AvatarState.SPEAKING -> Hud.MAGENTA
        }
        val flick = if (rnd.nextInt(40) == 0) 0.7f else 1f

        // particle matrix
        fillP.color = Hud.alpha(Hud.CYAN, 70)
        line.style = Paint.Style.STROKE
        line.strokeWidth = d * 1.5f
        line.color = Hud.alpha(Hud.CYAN, 70)
        c.drawPoints(matrix, 0, matrix.size, line)

        // laser sweep
        c.save()
        c.translate(0f, ((time * 0.16f) % 1f) * (h + d * 120f) - d * 60f)
        fillP.shader = laser
        c.drawRect(0f, 0f, w, d * 60f, fillP)
        fillP.shader = null
        c.restore()

        drawGlobe(c, col)
        drawRings(c, col, flick)
        drawNodes(c, col)
        drawRadarBlips(c, col)
        drawPanels(c, col)
        drawBottom(c, col, w, h)
        drawFrame(c, w, h, col)

        // glitch bars
        if (glitch > 0) {
            fillP.color = Hud.alpha(col, 40)
            for (i in 0..2) {
                val y = rnd.nextFloat() * h
                c.drawRect(rnd.nextFloat() * 30f, y, w, y + d * 3f, fillP)
            }
        }

        // watermark
        txt.color = Hud.alpha(Hud.TEXT, 90)
        txt.textSize = d * 8f
        val wm = "ATLAS HUD  •  Designed by Atulya – The Founder"
        c.drawText(wm, w - txt.measureText(wm) - d * 14f, h - d * 10f, txt)
        txt.textSize = d * 10f
    }

    private fun drawRings(c: Canvas, col: Int, flick: Float) {
        line.style = Paint.Style.STROKE
        val speed = if (AtlasBus.state == AvatarState.THINKING) 3f else 1f
        for (i in 0..2) {
            line.pathEffect = dashes[i]
            line.strokeWidth = d * (if (i == 1) 1f else 2f)
            line.color = Hud.alpha(if (i == 1) Hud.VIOLET else col, (150 * flick).toInt())
            c.save()
            c.rotate(time * (if (i % 2 == 0) 12f else -18f) * speed, cx, cy)
            c.drawCircle(cx, cy, mn * (0.33f + 0.07f * i), line)
            c.restore()
        }
        line.pathEffect = null
    }

    private fun drawGlobe(c: Canvas, col: Int) {
        val cy2 = cos(0.4f)
        val sy2 = sin(0.4f)
        val a = time * 0.3f
        val ca = cos(a)
        val sa = sin(a)
        val gr = mn * 0.30f
        var pi = 0
        for (i in 0 until gPoly * (gk + 1)) {
            val x = gp[i * 3]
            val y = gp[i * 3 + 1]
            val z = gp[i * 3 + 2]
            val x1 = x * ca + z * sa
            val z1 = -x * sa + z * ca
            val y2 = y * cy2 - z1 * sy2
            val z2 = y * sy2 + z1 * cy2
            val pr = 3.2f / (3.2f + z2)
            gProj[pi++] = cx + x1 * pr * gr
            gProj[pi++] = cy + y2 * pr * gr
        }
        var k = 0
        for (p in 0 until gPoly) {
            val o = p * (gk + 1) * 2
            for (s in 0 until gk) {
                gLines[k++] = gProj[o + s * 2]
                gLines[k++] = gProj[o + s * 2 + 1]
                gLines[k++] = gProj[o + s * 2 + 2]
                gLines[k++] = gProj[o + s * 2 + 3]
            }
        }
        line.strokeWidth = d * 0.8f
        line.color = Hud.alpha(col, 46)
        c.drawLines(gLines, 0, k, line)
    }

    private fun drawNodes(c: Canvas, col: Int) {
        for (i in 0 until 8) {
            val a = nodeA[i] + time * (0.25f + 0.07f * i) * (if (i % 2 == 0) 1f else -1f)
            val rx = mn * (0.36f + 0.025f * i)
            val ry = rx * 0.42f
            val rot = 0.5f * i
            for (tr in 0..2) {
                val aa = a - tr * 0.12f
                val ex = cos(aa) * rx
                val ey = sin(aa) * ry
                val x = cx + ex * cos(rot) - ey * sin(rot)
                val y = cy + ex * sin(rot) + ey * cos(rot)
                fillP.color = Hud.alpha(col, 230 - tr * 90)
                c.drawCircle(x, y, d * (3.2f - tr), fillP)
            }
        }
    }

    private fun drawRadarBlips(c: Canvas, col: Int) {
        val sweepA = (time * 90f) % 360f
        for (i in 0 until 6) {
            val diff = ((sweepA - blipA[i]) % 360f + 360f) % 360f
            val b = (1f - diff / 360f)
            val r = mn * 0.47f * blipR[i]
            val x = cx + cos(Math.toRadians(blipA[i].toDouble())).toFloat() * r
            val y = cy + sin(Math.toRadians(blipA[i].toDouble())).toFloat() * r
            fillP.color = Hud.alpha(col, (255 * b * b).toInt())
            c.drawCircle(x, y, d * 3f, fillP)
        }
    }

    private fun panel(c: Canvas, x: Float, y: Float, w: Float, head: String, lines: Array<String>, col: Int, toRight: Boolean) {
        val lh = d * 15f
        val hgt = d * 26f + lines.size * lh
        rect.set(x, y, x + w, y + hgt)
        fillP.color = Color.argb(120, 4, 12, 24)
        c.drawRoundRect(rect, d * 6f, d * 6f, fillP)
        line.style = Paint.Style.STROKE
        line.strokeWidth = d
        line.color = Hud.alpha(col, 120)
        c.drawRoundRect(rect, d * 6f, d * 6f, line)
        title.color = col
        c.drawText(head, x + d * 10f, y + d * 16f, title)
        txt.color = Hud.alpha(Hud.TEXT, 220)
        for (i in lines.indices) c.drawText(lines[i], x + d * 10f, y + d * 32f + i * lh, txt)
        // leader line from the panel to the first big ring
        val sx = if (toRight) x else x + w
        val sy = y + hgt / 2f
        val ex = if (toRight) cx + mn * 0.33f else cx - mn * 0.33f
        line.color = Hud.alpha(col, 110)
        c.drawLine(sx, sy, (sx + ex) / 2f, cy, line)
        c.drawLine((sx + ex) / 2f, cy, ex, cy, line)
        fillP.color = col
        c.drawCircle(ex, cy, d * 3f, fillP)
    }

    private fun drawPanels(c: Canvas, col: Int) {
        val pw = min(width * 0.27f, d * 230f)
        panel(c, d * 14f, height * 0.2f, pw, "// SYSTEM", left, col, false)
        panel(c, width - pw - d * 14f, height * 0.2f, pw, "// AI UPLINK", right, col, true)
    }

    private fun drawBottom(c: Canvas, col: Int, w: Float, h: Float) {
        // reactive bars
        val n = 48
        val bw = w * 0.5f / n
        val x0 = w * 0.25f
        val yb = h - d * 56f
        var k = 0
        for (i in 0 until n) {
            val m = amp * (0.3f + 0.7f * abs(sin(i * 0.7f + time * 9f)))
            val hh = d * 5f + m * d * 44f
            val x = x0 + i * bw + bw / 2f
            bars[k++] = x
            bars[k++] = yb
            bars[k++] = x
            bars[k++] = yb - hh
        }
        line.strokeWidth = max(2f, bw * 0.55f)
        line.color = Hud.alpha(col, 210)
        c.drawLines(bars, 0, bars.size, line)
        // mini transcript ticker
        txt.color = Hud.alpha(col, 230)
        val tw = txt.measureText(ticker)
        val tx = w - ((time * 70f) % (w + tw))
        c.save()
        c.clipRect(w * 0.2f, h - d * 44f, w * 0.8f, h - d * 24f)
        c.drawText(ticker, tx, h - d * 30f, txt)
        c.restore()
    }

    private fun drawFrame(c: Canvas, w: Float, h: Float, col: Int) {
        line.style = Paint.Style.STROKE
        line.strokeWidth = d * 2f
        line.color = Hud.alpha(col, 200)
        val m = d * 8f
        val l = d * 26f
        c.drawLine(m, m + l, m, m, line); c.drawLine(m, m, m + l, m, line)
        c.drawLine(w - m - l, m, w - m, m, line); c.drawLine(w - m, m, w - m, m + l, line)
        c.drawLine(m, h - m - l, m, h - m, line); c.drawLine(m, h - m, m + l, h - m, line)
        c.drawLine(w - m - l, h - m, w - m, h - m, line); c.drawLine(w - m, h - m, w - m, h - m - l, line)
    }
}
