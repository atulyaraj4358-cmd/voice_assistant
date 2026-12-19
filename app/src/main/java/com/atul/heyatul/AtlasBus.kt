package com.atul.heyatul

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

enum class AvatarState { IDLE, LISTENING, THINKING, SPEAKING }

/** Anything that can show Atlas' state (the 3D core, or the photo avatar). */
interface AvatarControl {
    fun sleep()
    fun listening()
    fun thinking()
    fun speaking()
    fun setAmplitude(a: Float)
}

/** One shared place for state, loudness and the transcript / action log. */
object AtlasBus {
    class Line(val kind: Int, val text: String) // 0 you, 1 atlas, 2 action

    @Volatile
    var state = AvatarState.IDLE
        private set

    @Volatile
    var amp = 0f

    /** Last phrase the wake-word listener heard (shown on the dashboard so you can see what it hears). */
    @Volatile
    var heard = ""

    private val lines = ArrayList<Line>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun set(s: AvatarState) {
        if (state != s) {
            state = s
            amp = 0f
            fire()
        }
    }

    fun user(t: String) = add(0, t)
    fun atlas(t: String) = add(1, t)
    fun log(t: String) = add(2, t)

    @Synchronized
    private fun add(kind: Int, t: String) {
        lines.add(Line(kind, t.take(160)))
        while (lines.size > 40) lines.removeAt(0)
        fire()
    }

    @Synchronized
    fun recent(n: Int): List<Line> = lines.takeLast(n)

    fun listen(l: () -> Unit) {
        listeners.add(l)
    }

    fun unlisten(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun fire() {
        main.post { for (l in listeners) l() }
    }
}
