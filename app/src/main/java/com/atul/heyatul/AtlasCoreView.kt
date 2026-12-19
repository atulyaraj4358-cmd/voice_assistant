package com.atul.heyatul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.Choreographer
import android.view.View
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * ATLAS quantum singularity core: a faux-3D particle sphere with neural filaments, a glowing core,
 * gyroscopic rings, an audio-reactive waveform and shockwaves. Everything is pre-allocated, so onDraw never allocates.
 * compact = true is the light version used for the floating overlay.
 */
class AtlasCoreView(ctx: Context, private val compact: Boolean = false) : View(ctx), AvatarControl {

    /** When true the view follows AtlasBus (state + loudness) by itself. */
    var followBus = false

    private var state = AvatarState.IDLE
    private var t = 0f
    private var rot = 0f
    private var ringT = 0f
    private var amp = 0f
    private var ampT = 0f
    private var acc = 0f
    private var lastNs = 0L
    private var running = false
    private val rnd = Random()
    private val d = ctx.resources.displayMetrics.density
    private val twoPi = (2 * PI).toFloat()

    // particles
    private val n = if (compact) 240 else 1000
    private val ux = FloatArray(n)
    private val uy = FloatArray(n)
    private val uz = FloatArray(n)
    private val ph = FloatArray(n)
    private val bucket = arrayOf(FloatArray(n * 2), FloatArray(n * 2), FloatArray(n * 2))
    private val bcount = IntArray(3)
    private val nodeCount = if (compact) 0 else 56
    private val nodeStride = if (nodeCount > 0) n / nodeCount else n + 1
    private val nx = FloatArray(nodeCount + 1)
    private val ny = FloatArray(nodeCount + 1)
    private val nzv = FloatArray(nodeCount + 1)
    private val fil = FloatArray(4 * 220)
    private var filCount = 0

    // rings
    private val ringCount = if (compact) 2 else 4
    private val rho = floatArrayOf(1.22f, 1.36f, 1.5f, 1.64f)
    private val tilt = floatArrayOf(0.25f, 1.05f, -0.75f, 1.4f)
    private val roll = floatArrayOf(0f, 0.9f, 2.1f, 3.3f)
    private val spd = floatArrayOf(0.55f, -0.85f, 1.15f, -0.4f)
    private val ringK = if (compact) 48 else 72
    private val ringPath = Path()
    private val ticks = FloatArray(4 * 6 * 4)
    private var tickCount = 0
    private var ox = 0f
    private var oy = 0f

    // waveform, shockwaves, lightning, dust
    private val waveN = if (compact) 32 else 64
    private val wave = FloatArray(waveN * 4)
    private val swLife = FloatArray(4) { 1f }
    private val swDir = FloatArray(4)
    private var swTimer = 0f
    private val arcs = FloatArray(3 * 7 * 4)
    private var arcTimer = 0f
    private val dustN = if (compact) 12 else 40
    private val dust = FloatArray(dustN * 2)
    private val dustA = FloatArray(dustN)
    private val dustR = FloatArray(dustN)
    private val dustS = FloatArray(dustN)

    // geometry
    private var cx = 0f
    private var cy = 0f
    private var base = 1f

    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val ptPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; xfermode = add }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; xfermode = add }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = add
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; xfermode = add }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = add }
    private val glows = arrayOfNulls<RadialGradient>(12)
    private val glowR = FloatArray(3)
    private var sweep: SweepGradient? = null

    init {
        val ga = (PI * (3.0 - sqrt(5.0))).toFloat()
        for (i in 0 until n) {
            val y = 1f - 2f * (i + 0.5f) / n
            val r = sqrt(1f - y * y)
            val th = ga * i
            ux[i] = cos(th) * r
            uy[i] = y
            uz[i] = sin(th) * r
            ph[i] = rnd.nextFloat() * twoPi
        }
        for (i in 0 until dustN) {
            dustA[i] = rnd.nextFloat() * twoPi
            dustR[i] = 0.4f + rnd.nextFloat() * 1.9f
            dustS[i] = (rnd.nextFloat() - 0.5f) * 0.5f
        }
    }

    // ---------- control ----------

    fun setState(s: AvatarState) {
        state = s
        swTimer = 0f
    }

    override fun sleep() = setState(AvatarState.IDLE)
    override fun listening() = setState(AvatarState.LISTENING)
    override fun thinking() = setState(AvatarState.THINKING)
    override fun speaking() = setState(AvatarState.SPEAKING)
    override fun setAmplitude(a: Float) {
        ampT = a.coerceIn(0f, 1f)
    }

    // ---------- lifecycle ----------

    private val cb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            var dt = if (lastNs == 0L) 0.016f else ((frameTimeNanos - lastNs) / 1_000_000_000f).coerceAtMost(0.05f)
            lastNs = frameTimeNanos
            if (compact && state == AvatarState.IDLE && !followBus) {
                acc += dt
                if (acc < 0.05f) {
                    Choreographer.getInstance().postFrameCallback(this)
                    return
                }
                dt = acc
                acc = 0f
            }
            step(dt)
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

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        cx = w / 2f
        cy = h / 2f
        base = min(w, h) / 2f * 0.58f * 0.8f
        glowR[0] = base * 0.9f
        glowR[1] = base * 1.5f
        glowR[2] = base * 2.1f
        val pal = arrayOf(
            intArrayOf(Hud.CYAN, Hud.BLUE, Hud.VIOLET),
            intArrayOf(Color.parseColor("#00FFC8"), Hud.CYAN, Color.parseColor("#00B8FF")),
            intArrayOf(Color.WHITE, Hud.CYAN, Hud.BLUE),
            intArrayOf(Hud.CYAN, Hud.MAGENTA, Hud.VIOLET)
        )
        for (s in 0 until 4) for (l in 0 until 3) {
            val c = pal[s][l]
            glows[s * 3 + l] = RadialGradient(
                0f, 0f, glowR[l],
                intArrayOf(Hud.alpha(c, 230), Hud.alpha(c, 70), Hud.alpha(c, 0)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        sweep = SweepGradient(0f, 0f, intArrayOf(0, 0, Hud.alpha(Hud.CYAN, 170)), floatArrayOf(0f, 0.72f, 1f))
    }

    // ---------- simulation ----------

    private fun mix(a: Int, b: Int, f: Float): Int {
        val k = f.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    private fun mainColor(): Int = when (state) {
        AvatarState.IDLE -> Hud.CYAN
        AvatarState.LISTENING -> Color.parseColor("#00FFC8")
        AvatarState.THINKING -> Color.parseColor("#BFF8FF")
        AvatarState.SPEAKING -> mix(Hud.CYAN, Hud.MAGENTA, amp * 1.4f)
    }

    private fun accentColor(): Int = when (state) {
        AvatarState.IDLE -> Hud.VIOLET
        AvatarState.LISTENING -> Hud.CYAN
        AvatarState.THINKING -> Hud.BLUE
        AvatarState.SPEAKING -> Hud.MAGENTA
    }

    private fun step(dt: Float) {
        t += dt
        if (followBus) {
            if (AtlasBus.state != state) setState(AtlasBus.state)
            ampT = AtlasBus.amp
        }
        val target = if (state == AvatarState.SPEAKING && ampT < 0.05f)
            (0.45f + 0.3f * sin(t * 9f) + 0.2f * sin(t * 23f + 1f)).coerceIn(0f, 1f) else ampT
        amp += (target - amp) * 0.3f

        val spin = when (state) {
            AvatarState.IDLE -> 1f
            AvatarState.LISTENING -> 1.6f
            AvatarState.THINKING -> 4f
            AvatarState.SPEAKING -> 1.4f
        }
        rot += dt * 0.35f * spin
        ringT += dt * spin

        // shockwaves
        swTimer -= dt
        if (swTimer <= 0f) {
            val interval = when (state) {
                AvatarState.IDLE -> 2.4f
                AvatarState.LISTENING -> 0.9f
                AvatarState.THINKING -> 99f
                AvatarState.SPEAKING -> 0.42f
            }
            swTimer = interval
            for (i in 0 until 4) if (swLife[i] >= 1f) {
                swLife[i] = 0f
                swDir[i] = if (state == AvatarState.LISTENING) -1f else 1f
                break
            }
        }
        val swSpeed = if (state == AvatarState.SPEAKING) 0.9f else 0.55f
        for (i in 0 until 4) if (swLife[i] < 1f) swLife[i] += dt * swSpeed

        // lightning while thinking
        if (state == AvatarState.THINKING) {
            arcTimer -= dt
            if (arcTimer <= 0f) {
                arcTimer = 0.09f
                regenArcs()
            }
        }

        // dust
        for (i in 0 until dustN) {
            dustA[i] += dustS[i] * dt
            val r = dustR[i] * base
            dust[i * 2] = cx + cos(dustA[i]) * r
            dust[i * 2 + 1] = cy + sin(dustA[i]) * r * 0.8f
        }
    }

    private fun regenArcs() {
        var k = 0
        for (j in 0 until 3) {
            val ang = rnd.nextFloat() * twoPi
            val len = base * (1.5f + rnd.nextFloat() * 0.3f)
            var px = cx
            var py = cy
            for (m in 1..7) {
                val along = m / 7f
                val qx = cx + cos(ang) * len * along + if (m == 7) 0f else (rnd.nextFloat() - 0.5f) * base * 0.22f
                val qy = cy + sin(ang) * len * along + if (m == 7) 0f else (rnd.nextFloat() - 0.5f) * base * 0.22f
                arcs[k++] = px
                arcs[k++] = py
                arcs[k++] = qx
                arcs[k++] = qy
                px = qx
                py = qy
            }
        }
    }

    private fun ringPt(a: Float, r: Float, cosR: Float, sinR: Float, cosT: Float, sinT: Float) {
        val x = cos(a)
        val y = sin(a)
        val x1 = x * cosR - y * sinR
        val y1 = x * sinR + y * cosR
        val z = y1 * sinT * r
        val pr = 2.8f / (2.8f + z)
        ox = cx + x1 * r * pr * base
        oy = cy + y1 * cosT * r * pr * base
    }

    // ---------- drawing ----------

    override fun onDraw(c: Canvas) {
        if (base <= 1f) return
        val main = mainColor()
        val accent = accentColor()
        val st = state.ordinal

        // 1) volumetric core glow
        val gs = when (state) {
            AvatarState.IDLE -> 1f + 0.05f * sin(t * 1.3f)
            AvatarState.LISTENING -> 1.08f + 0.03f * sin(t * 5f)
            AvatarState.THINKING -> 0.64f + 0.06f * sin(t * 17f)
            AvatarState.SPEAKING -> 1f + 0.35f * amp
        }
        c.save()
        c.translate(cx, cy)
        c.scale(gs, gs)
        for (l in 2 downTo 0) {
            glowPaint.shader = glows[st * 3 + l]
            c.drawCircle(0f, 0f, glowR[l], glowPaint)
        }
        c.restore()

        // 2) shockwaves
        ringPaint.strokeWidth = d * 1.6f
        for (i in 0 until 4) {
            val life = swLife[i]
            if (life >= 1f) continue
            val r = if (swDir[i] > 0f) 0.9f + 1.4f * life else 2.3f - 1.4f * life
            ringPaint.color = Hud.alpha(if (state == AvatarState.SPEAKING) Hud.MAGENTA else accent, ((1f - life) * 200f).toInt())
            c.drawCircle(cx, cy, r * base, ringPaint)
        }

        // 3) particle sphere
        projectParticles()
        ptPaint.color = main
        for (b in 0 until 3) {
            if (bcount[b] == 0) continue
            ptPaint.strokeWidth = d * (if (b == 0) 2.4f else if (b == 1) 1.7f else 1.1f)
            ptPaint.alpha = if (b == 0) 255 else if (b == 1) 170 else 90
            c.drawPoints(bucket[b], 0, bcount[b] * 2, ptPaint)
        }

        // 4) neural filaments
        if (filCount > 0) {
            linePaint.strokeWidth = d * 0.8f
            linePaint.color = Hud.alpha(accent, 110)
            c.drawLines(fil, 0, filCount, linePaint)
        }

        // 5) dust
        ptPaint.strokeWidth = d * 1.4f
        ptPaint.color = Hud.alpha(main, 120)
        c.drawPoints(dust, 0, dustN * 2, ptPaint)

        // 6) gyroscopic rings
        drawRings(c, main, accent)

        // 7) audio-reactive radial waveform
        val r0 = base * 1.78f
        var k = 0
        for (i in 0 until waveN) {
            val ang = twoPi * i / waveN
            val m = amp * (0.35f + 0.65f * abs(sin(i * 0.9f + t * 11f)))
            val len = base * (0.04f + 0.26f * m) + base * 0.02f * (0.5f + 0.5f * sin(i * 0.4f + t * 2f))
            val ca = cos(ang)
            val sa = sin(ang)
            wave[k++] = cx + ca * r0
            wave[k++] = cy + sa * r0
            wave[k++] = cx + ca * (r0 + len)
            wave[k++] = cy + sa * (r0 + len)
        }
        linePaint.strokeWidth = d * 2f
        linePaint.color = Hud.alpha(main, if (state == AvatarState.IDLE) 90 else 230)
        c.drawLines(wave, 0, waveN * 4, linePaint)

        // 8) thinking: radar sweep + lightning
        if (state == AvatarState.THINKING) {
            c.save()
            c.translate(cx, cy)
            c.rotate((t * 220f) % 360f)
            glowPaint.shader = sweep
            c.drawCircle(0f, 0f, base * 2f, glowPaint)
            c.restore()
            linePaint.strokeWidth = d * 1.8f
            linePaint.color = Hud.alpha(Color.WHITE, 230)
            c.drawLines(arcs, 0, arcs.size, linePaint)
        }
    }

    private fun projectParticles() {
        bcount[0] = 0
        bcount[1] = 0
        bcount[2] = 0
        val cosY = cos(rot)
        val sinY = sin(rot)
        val tiltX = 0.38f + 0.12f * sin(t * 0.4f)
        val cosX = cos(tiltX)
        val sinX = sin(tiltX)
        val dist = when (state) {
            AvatarState.IDLE -> 0.03f
            AvatarState.LISTENING -> 0.05f
            AvatarState.THINKING -> 0.09f
            AvatarState.SPEAKING -> 0.05f
        } + amp * 0.1f
        val breathe = if (state == AvatarState.IDLE) 0.04f * sin(t * 1.3f) else 0f
        val sphere = if (state == AvatarState.THINKING) 0.72f else 1f
        var ni = 0
        for (i in 0 until n) {
            var rad = 1f + dist * sin(ph[i] + t * 3f) + breathe
            if (state == AvatarState.LISTENING) rad *= 1f - 0.3f * ((t * 0.8f + ph[i] * 0.159f) % 1f)
            rad *= sphere
            val x = ux[i] * rad
            val y = uy[i] * rad
            val z = uz[i] * rad
            val x1 = x * cosY + z * sinY
            val z1 = -x * sinY + z * cosY
            val y2 = y * cosX - z1 * sinX
            val z2 = y * sinX + z1 * cosX
            val pr = 2.8f / (2.8f + z2)
            val sx = cx + x1 * pr * base
            val sy = cy + y2 * pr * base
            val b = if (z2 < -0.3f) 0 else if (z2 < 0.3f) 1 else 2
            val kk = bcount[b] * 2
            bucket[b][kk] = sx
            bucket[b][kk + 1] = sy
            bcount[b]++
            if (nodeCount > 0 && i % nodeStride == 0 && ni < nodeCount) {
                nx[ni] = sx
                ny[ni] = sy
                nzv[ni] = z2
                ni++
            }
        }
        filCount = 0
        if (ni > 1) {
            val thr = base * 0.55f
            val thr2 = thr * thr
            for (a in 0 until ni) {
                if (nzv[a] > 0.5f) continue
                for (b in a + 1 until ni) {
                    if (nzv[b] > 0.5f) continue
                    val dx = nx[a] - nx[b]
                    val dy = ny[a] - ny[b]
                    if (dx * dx + dy * dy < thr2 && filCount + 4 <= fil.size) {
                        fil[filCount++] = nx[a]
                        fil[filCount++] = ny[a]
                        fil[filCount++] = nx[b]
                        fil[filCount++] = ny[b]
                    }
                }
            }
        }
    }

    private fun drawRings(c: Canvas, main: Int, accent: Int) {
        tickCount = 0
        for (r in 0 until ringCount) {
            val col = if (r % 2 == 0) main else accent
            val a0 = ringT * spd[r]
            val cR = cos(roll[r])
            val sR = sin(roll[r])
            val cT = cos(tilt[r])
            val sT = sin(tilt[r])
            ringPath.reset()
            for (k in 0..ringK) {
                ringPt(a0 + twoPi * k / ringK, rho[r], cR, sR, cT, sT)
                if (k == 0) ringPath.moveTo(ox, oy) else ringPath.lineTo(ox, oy)
            }
            // multi-pass bloom
            ringPaint.strokeWidth = d * 6f
            ringPaint.color = Hud.alpha(col, 26)
            c.drawPath(ringPath, ringPaint)
            ringPaint.strokeWidth = d * 3f
            ringPaint.color = Hud.alpha(col, 70)
            c.drawPath(ringPath, ringPaint)
            ringPaint.strokeWidth = d * 1.2f
            ringPaint.color = Hud.alpha(col, 230)
            c.drawPath(ringPath, ringPaint)
            // energy packets
            for (j in 0..1) {
                ringPt(a0 * 1.9f + j * PI.toFloat(), rho[r], cR, sR, cT, sT)
                fillPaint.color = Hud.alpha(col, 70)
                c.drawCircle(ox, oy, d * 5f, fillPaint)
                fillPaint.color = Hud.alpha(Color.WHITE, 255)
                c.drawCircle(ox, oy, d * 2f, fillPaint)
            }
            // tick marks
            for (j in 0..5) {
                val ang = a0 + j * PI.toFloat() / 3f + 0.2f
                ringPt(ang, rho[r] * 0.95f, cR, sR, cT, sT)
                ticks[tickCount++] = ox
                ticks[tickCount++] = oy
                ringPt(ang, rho[r] * 1.05f, cR, sR, cT, sT)
                ticks[tickCount++] = ox
                ticks[tickCount++] = oy
            }
        }
        linePaint.strokeWidth = d * 1.2f
        linePaint.color = Hud.alpha(Hud.TEXT, 150)
        c.drawLines(ticks, 0, tickCount, linePaint)
    }
}
