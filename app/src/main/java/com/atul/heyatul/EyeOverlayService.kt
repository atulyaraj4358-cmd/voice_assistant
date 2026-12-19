package com.atul.heyatul

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import org.vosk.android.RecognitionListener as VoskListener

/**
 * Heart of Atlas: shows the avatar, listens for "Hey Atlas" (offline Vosk),
 * talks with you (conversation mode), runs quick actions or the step-by-step agent, and speaks replies.
 */
class EyeOverlayService : Service() {

    private lateinit var wm: WindowManager
    private var eye: AvatarControl? = null
    private var eyeView: View? = null
    private var cmdJob: kotlinx.coroutines.Job? = null
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private lateinit var ai: AiClient
    private lateinit var router: CommandRouter
    private lateinit var speaker: Speaker

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var recognizer: SpeechRecognizer? = null
    private var busy = false

    private val convo = ArrayList<String>()
    private var agentRunning = false
    private var agentStop = false

    companion object {
        @Volatile
        var running = false
        const val ACTION_WAKE = "com.atul.heyatul.WAKE"
        const val ACTION_STOP_ALL = "com.atul.heyatul.STOP_ALL"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        ai = AiClient(this)
        router = CommandRouter(this)
        speaker = Speaker(this)
        addEye()
        loadModelAndListen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_WAKE -> if (!busy) onWake()
            ACTION_STOP_ALL -> stopAll()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        stopWake()
        recognizer?.destroy()
        speaker.shutdown()
        try {
            eyeView?.let { wm.removeView(it) }
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    // ---------- setup ----------

    private fun startAsForeground() {
        val ch = "atlas"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(ch, "Atlas", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, ch)
            .setContentTitle("Atlas is listening")
            .setContentText("Say \"Hey Atlas\" or \"Hey Atul\"")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, n)
        }
    }

    private fun addEye() {
        val d = resources.displayMetrics.density
        val dp = when (Prefs.get(this, Prefs.SIZE, "M")) {
            "S" -> 56
            "L" -> 96
            else -> 72
        }
        val size = (dp * d).toInt()
        val f = File(filesDir, Prefs.AVATAR_FILE)
        val v: View
        if (f.exists()) {
            val pe = EyeView(this)
            pe.setAvatar(BitmapFactory.decodeFile(f.absolutePath))
            v = pe
            eye = pe
        } else {
            val core = AtlasCoreView(this, true)
            v = core
            eye = core
        }

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.x = -size / 6
        lp.y = (220 * d).toInt()

        // drag to move, tap to wake (or to stop the agent)
        var lastX = 0f
        var lastY = 0f
        var moved = 0f
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.rawX
                    lastY = e.rawY
                    moved = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - lastX
                    val dy = e.rawY - lastY
                    lastX = e.rawX
                    lastY = e.rawY
                    moved += abs(dx) + abs(dy)
                    lp.x -= dx.toInt()
                    lp.y += dy.toInt()
                    wm.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> {
                    if (moved < slop) {
                        if (busy || agentRunning) stopAll() else onWake()
                    }
                }
            }
            true
        }
        wm.addView(v, lp)
        eyeView = v
    }

    private fun loadModelAndListen() {
        if (!VoskModel.ready(this)) {
            Toast.makeText(this, "Download the voice model in the app first", Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            try {
                model = Model(VoskModel.dir(this).absolutePath)
                handler.post { startWake() }
            } catch (e: Exception) {
                handler.post {
                    Toast.makeText(this, "Model load error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    // ---------- wake word ----------

    private fun isWake(text: String): Boolean = text.lowercase().contains("atlas")

    private val wakeWords = listOf(
        "hey atlas", "hey at last", "hey at las", "hey a las",
        "hey atul", "hey a tool", "hey at all", "hey at tool", "hey actual"
    )

    /**
     * Decides if the wake word was said. Sensitivity (Prefs.WAKE): S strict, N normal (default), R relaxed.
     * While a video or music plays the bar is a bit higher. Shows what it heard on the dashboard.
     */
    private fun wakeOk(h: String?, partial: Boolean): Boolean {
        if (h == null) return false
        if (Prefs.on(this, "busy", "off")) return false
        return try {
            val o = JSONObject(h)
            val text = (if (partial) o.optString("partial") else o.optString("text")).trim().lowercase()
            if (text.isEmpty() || text == "[unk]") return false
            val mode = Prefs.get(this, Prefs.WAKE, "N")
            val media = (getSystemService(AUDIO_SERVICE) as AudioManager).isMusicActive
            val phrase = wakeWords.any { text.contains(it) }
            val solo = mode == "R" && text.contains("atlas")
            if (!phrase && !solo) {
                if (!partial) AtlasBus.heard = text.take(30)
                return false
            }
            if (partial) return mode == "R" || (mode == "N" && !media)
            var minConf = 1.0
            val arr = o.optJSONArray("result")
            if (arr != null && arr.length() > 0) {
                var start = Double.MAX_VALUE
                var end = 0.0
                for (i in 0 until arr.length()) {
                    val w = arr.getJSONObject(i)
                    minConf = minOf(minConf, w.optDouble("conf", 1.0))
                    start = minOf(start, w.optDouble("start", 0.0))
                    end = maxOf(end, w.optDouble("end", 0.0))
                }
                if (end - start > 3.0) return false
            }
            val need = when (mode) {
                "S" -> if (media) 0.90 else 0.80
                "R" -> if (media) 0.60 else 0.35
                else -> if (media) 0.75 else 0.55
            }
            AtlasBus.heard = text.take(24) + " @" + String.format("%.2f", minConf)
            minConf >= need
        } catch (e: Exception) {
            false
        }
    }

    private fun startWake() {
        val m = model ?: return
        stopWake()
        ui(AvatarState.IDLE)
        try {
            val grammar = "[" + (wakeWords + "[unk]").joinToString(", ") { "\"$it\"" } + "]"
            val rec = Recognizer(m, 16000.0f, grammar)
            rec.setWords(true)
            val s = SpeechService(rec, 16000.0f)
            speech = s
            s.startListening(object : VoskListener {
                override fun onPartialResult(hypothesis: String?) {
                    if (wakeOk(hypothesis, true)) handler.post { onWake() }
                }

                override fun onResult(hypothesis: String?) {
                    if (wakeOk(hypothesis, false)) handler.post { onWake() }
                }

                override fun onFinalResult(hypothesis: String?) {}

                override fun onError(exception: Exception?) {}

                override fun onTimeout() {}
            })
        } catch (e: Exception) {
            Toast.makeText(this, "Wake word error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopWake() {
        try {
            speech?.stop()
            speech?.shutdown()
        } catch (_: Exception) {
        }
        speech = null
    }

    // ---------- listening / speaking helpers ----------

    private fun recognizerIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)

    private fun makeListener(onText: (String) -> Unit, onErr: (Int) -> Unit): android.speech.RecognitionListener =
        object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                val a = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                AtlasBus.amp = a
                eye?.setAmplitude(a)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                onErr(error)
            }

            override fun onResults(results: Bundle?) {
                onText(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: "")
            }
        }

    private fun speak(text: String, after: () -> Unit) {
        AtlasBus.atlas(text)
        if (Prefs.on(this, "busy", "off")) {
            after()
            return
        }
        ui(AvatarState.SPEAKING)
        speaker.speak(text) { after() }
    }

    private suspend fun speakWait(text: String) = suspendCancellableCoroutine<Unit> { cont ->
        AtlasBus.atlas(text)
        if (Prefs.on(this, "busy", "off")) {
            if (cont.isActive) cont.resume(Unit)
        } else {
            ui(AvatarState.SPEAKING)
            speaker.speak(text) { if (cont.isActive) cont.resume(Unit) }
        }
    }

    private suspend fun listenOnce(): String = suspendCancellableCoroutine { cont ->
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(
            makeListener(
                { t -> if (cont.isActive) cont.resume(t) },
                { _ -> if (cont.isActive) cont.resume("") }
            )
        )
        cont.invokeOnCancellation {
            try {
                r.destroy()
            } catch (_: Exception) {
            }
        }
        ui(AvatarState.LISTENING)
        r.startListening(recognizerIntent())
    }

    private fun isYes(text: String): Boolean {
        val t = text.lowercase()
        return listOf("yes", "yeah", "yep", "send", "ok", "okay", "sure", "do it", "go ahead", "post", "haan", "han", "bhej", "हाँ", "हां", "भेज")
            .any { t.contains(it) }
    }

    // ---------- conversation ----------

    private fun onWake() {
        if (busy) return
        busy = true
        stopWake()
        ui(AvatarState.LISTENING)
        router.wake()
        scope.launch {
            delay(400)
            listenCommand(confirmMode = false, followUp = false)
        }
    }

    private fun listenCommand(confirmMode: Boolean, followUp: Boolean) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("Speech recognition is not available on this phone") { sleepNow() }
            return
        }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(
            makeListener(
                { t -> if (confirmMode) handleConfirm(t) else handleCommand(t) },
                { _ ->
                    if (confirmMode) {
                        router.pendingConfirm = false
                        speak("Okay, I did not send it") { afterReply() }
                    } else {
                        sleepNow()
                    }
                }
            )
        )
        ui(AvatarState.LISTENING)
        r.startListening(recognizerIntent())
    }

    private fun afterReply() {
        if (Prefs.on(this, "convo")) {
            scope.launch {
                delay(250)
                listenCommand(confirmMode = false, followUp = true)
            }
        } else {
            sleepNow()
        }
    }

    private fun handleCommand(text: String) {
        if (text.isBlank()) {
            sleepNow()
            return
        }
        val low = text.lowercase()
        AtlasBus.user(text)
        val stopWords = listOf("stop", "ruko", "band karo", "chup", "cancel", "be quiet", "quiet")
        if (stopWords.any { low.trim() == it || low.trim().startsWith("$it ") }) {
            stopAll()
            return
        }
        if (listOf("bye", "go to sleep", "that's all", "that is all", "goodbye", "stop listening").any { low.contains(it) }) {
            speak("Okay, bye") { sleepNow() }
            return
        }
        ui(AvatarState.THINKING)
        cmdJob = scope.launch {
            try {
                router.errors.clear()
                router.pendingConfirm = false
                val plan = withContext(Dispatchers.IO) { ai.plan(
                        text,
                        convo.takeLast(6).joinToString("\n"),
                        if (listOf("open", "launch", "start", "run", "kholo", "khol", "chalu", "switch").any { low.contains(it) })
                            router.appLabels().joinToString(", ")
                        else ""
                    ) }

                val hasAgent = plan.actions.any { it.type == "agent" }
                if (hasAgent && plan.say.isNotBlank()) speakWait(plan.say)

                val obs = StringBuilder()
                var agentSummary: String? = null
                for (a in plan.actions) {
                    if (a.type == "agent") {
                        if (!Prefs.on(this@EyeOverlayService, "agent")) {
                            router.errors.add("Agent mode is turned off in the app")
                        } else {
                            AtlasBus.log("Agent started")
                            agentSummary = runAgent(a.args.optString("goal", text))
                        }
                    } else {
                        val o = router.run(a)
                        AtlasBus.log(describe(a))
                        if (o != null) obs.append(o).append('\n')
                    }
                }

                var say = plan.say
                if (obs.isNotEmpty()) {
                    say = withContext(Dispatchers.IO) { ai.answer(text, obs.toString()) }
                }
                if (agentSummary != null) say = agentSummary
                if (router.errors.isNotEmpty()) {
                    say = router.errors.joinToString(". ")
                    router.pendingConfirm = false
                }
                convo.add("User: $text")
                convo.add("Atlas: $say")

                if (router.pendingConfirm) {
                    if (!say.contains("?")) say += " Shall I send it?"
                    speak(say) {
                        scope.launch {
                            delay(300)
                            listenCommand(confirmMode = true, followUp = false)
                        }
                    }
                } else {
                    speak(say) { afterReply() }
                }
            } catch (e: Exception) {
                Prefs.put(this@EyeOverlayService, "last_error", e.message ?: "unknown error")
                Toast.makeText(this@EyeOverlayService, e.message ?: "error", Toast.LENGTH_LONG).show()
                val line = if ((e.message ?: "").contains("free limit", true))
                    "Today's free limit is finished. Please add your own free key in the app."
                else "Sorry, I could not reach the AI. Open the app to see the error."
                speak(line) { sleepNow() }
            }
        }
    }

    private fun handleConfirm(text: String) {
        if (!isYes(text)) {
            router.pendingConfirm = false
            speak("Okay, I did not send it") { afterReply() }
            return
        }
        ui(AvatarState.THINKING)
        scope.launch {
            val ok = router.sendNow()
            speak(if (ok) "Sent" else "I couldn't find the send button") { afterReply() }
        }
    }

    private suspend fun runAgent(goal: String): String {
        agentRunning = true
        agentStop = false
        ui(AvatarState.THINKING)
        val agent = Agent(this, ai, router, object : Agent.IO {
            override suspend fun confirm(question: String): Boolean {
                speakWait(question)
                val reply = listenOnce()
                ui(AvatarState.THINKING)
                return isYes(reply)
            }

            override fun stopped(): Boolean = agentStop
        })
        return try {
            agent.run(goal)
        } finally {
            agentRunning = false
        }
    }

    private fun describe(a: Action): String {
        val g = a.args
        return when (a.type) {
            "open_app" -> "Opened ${g.optString("app")}"
            "type_text" -> "Typed a message"
            "confirm_send" -> "Waiting for your OK to send"
            "click_text" -> "Tapped ${g.optString("text")}"
            "youtube_play" -> "Playing ${g.optString("query")} on YouTube"
            "youtube_search" -> "Searched YouTube for ${g.optString("query")}"
            "music_play" -> "Playing ${g.optString("query")} in your music app"
            "call" -> "Calling ${g.optString("name")}"
            "alarm" -> "Set an alarm"
            "clear_recents" -> "Cleared recent apps"
            else -> "Ran ${a.type}"
        }
    }

    private fun ui(s: AvatarState) {
        AtlasBus.set(s)
        when (s) {
            AvatarState.IDLE -> eye?.sleep()
            AvatarState.LISTENING -> eye?.listening()
            AvatarState.THINKING -> eye?.thinking()
            AvatarState.SPEAKING -> eye?.speaking()
        }
    }

    /** Instant stop: kills speech, the running agent and any network call, then goes back to sleep. */
    private fun stopAll() {
        agentStop = true
        speaker.stop()
        ai.cancelAll()
        cmdJob?.cancel()
        AtlasBus.log("Stopped")
        sleepNow()
    }

    private fun sleepNow() {
        busy = false
        agentStop = false
        convo.clear()
        router.pendingConfirm = false
        recognizer?.destroy()
        recognizer = null
        ui(AvatarState.IDLE)
        startWake()
    }
}
