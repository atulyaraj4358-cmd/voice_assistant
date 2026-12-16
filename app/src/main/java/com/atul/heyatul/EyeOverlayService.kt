package com.atul.heyatul

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.util.Locale
import org.vosk.android.RecognitionListener as VoskListener

/**
 * Heart of Atul: shows the eye, listens for "Hey Atul" (offline Vosk),
 * then listens to the command, asks the AI, runs actions and speaks the reply.
 */
class EyeOverlayService : Service() {

    private lateinit var wm: WindowManager
    private var eye: EyeView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private lateinit var ai: AiClient
    private lateinit var router: CommandRouter

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var recognizer: SpeechRecognizer? = null
    private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        ai = AiClient(this)
        router = CommandRouter(this)
        addEye()
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                val r = tts?.setLanguage(Locale("hi", "IN"))
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.US)
                }
            }
        }
        loadModelAndListen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        stopWake()
        recognizer?.destroy()
        tts?.shutdown()
        try {
            eye?.let { wm.removeView(it) }
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    // ---------- setup ----------

    private fun startAsForeground() {
        val ch = "atul"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(ch, "Atul", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, ch)
            .setContentTitle("Atul sun raha hai")
            .setContentText("\"Hey Atul\" bolo")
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
        val size = (64 * d).toInt()
        val v = EyeView(this)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.x = -size / 3
        lp.y = (220 * d).toInt()
        v.setOnClickListener { if (!busy) onWake() }
        wm.addView(v, lp)
        eye = v
    }

    private fun loadModelAndListen() {
        if (!VoskModel.ready(this)) {
            Toast.makeText(this, "Pehle app me Voice model download karo", Toast.LENGTH_LONG).show()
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

    private fun isWake(text: String): Boolean {
        val t = text.lowercase()
        if (!t.contains("hey")) return false
        return listOf("tool", "at all", "actual", "tall", "will", "attitude", "atul").any { t.contains(it) }
    }

    private fun startWake() {
        val m = model ?: return
        stopWake()
        eye?.sleep()
        try {
            val grammar = "[\"hey a tool\", \"hey at all\", \"hey at tool\", \"hey actual\", " +
                "\"hey a tall\", \"hey at will\", \"hey attitude\", \"[unk]\"]"
            val rec = Recognizer(m, 16000.0f, grammar)
            val s = SpeechService(rec, 16000.0f)
            speech = s
            s.startListening(object : VoskListener {
                override fun onPartialResult(hypothesis: String?) {
                    check(hypothesis, "partial")
                }

                override fun onResult(hypothesis: String?) {
                    check(hypothesis, "text")
                }

                override fun onFinalResult(hypothesis: String?) {}

                override fun onError(exception: Exception?) {}

                override fun onTimeout() {}

                private fun check(h: String?, key: String) {
                    if (h == null) return
                    val t = try {
                        JSONObject(h).optString(key)
                    } catch (e: Exception) {
                        ""
                    }
                    if (t.isNotBlank() && isWake(t)) handler.post { onWake() }
                }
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

    // ---------- conversation ----------

    private fun onWake() {
        if (busy) return
        busy = true
        stopWake()
        eye?.listening()
        router.wake()
        scope.launch {
            delay(400)
            listenCommand(false)
        }
    }

    private fun listenCommand(confirmMode: Boolean) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("Speech recognition available nahi hai") { sleepNow() }
            return
        }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (confirmMode) {
                    router.pendingConfirm = false
                    speak("Theek hai, nahi bheja") { sleepNow() }
                } else {
                    sleepNow()
                }
            }

            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (confirmMode) handleConfirm(t) else handleCommand(t)
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
        eye?.listening()
        r.startListening(i)
    }

    private fun handleCommand(text: String) {
        if (text.isBlank()) {
            sleepNow()
            return
        }
        eye?.thinking()
        scope.launch {
            try {
                router.errors.clear()
                router.pendingConfirm = false
                val plan = withContext(Dispatchers.IO) { ai.plan(text) }
                val obs = StringBuilder()
                for (a in plan.actions) {
                    val o = router.run(a)
                    if (o != null) obs.append(o).append('\n')
                }
                var say = plan.say
                if (obs.isNotEmpty()) {
                    say = withContext(Dispatchers.IO) { ai.answer(text, obs.toString()) }
                }
                if (router.errors.isNotEmpty()) {
                    say = router.errors.joinToString(". ")
                    router.pendingConfirm = false
                }
                if (router.pendingConfirm) {
                    if (!say.contains("?")) say += " भेज दूँ?"
                    speak(say) {
                        scope.launch {
                            delay(300)
                            listenCommand(true)
                        }
                    }
                } else {
                    speak(say) { sleepNow() }
                }
            } catch (e: Exception) {
                speak("Error: ${e.message}") { sleepNow() }
            }
        }
    }

    private fun handleConfirm(text: String) {
        val t = text.lowercase()
        val yes = listOf("haan", "han", "yes", "bhej", "send", "kar do", "ok", "okay", "हाँ", "हां", "भेज", "कर दो", "ठीक")
            .any { t.contains(it) }
        if (!yes) {
            router.pendingConfirm = false
            speak("Theek hai, nahi bheja") { sleepNow() }
            return
        }
        eye?.thinking()
        scope.launch {
            val ok = router.sendNow()
            speak(if (ok) "भेज दिया" else "Send button nahi mila") { sleepNow() }
        }
    }

    private fun speak(text: String, after: () -> Unit) {
        eye?.speaking()
        val engine = tts
        if (!ttsReady || engine == null || text.isBlank()) {
            after()
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                handler.post { after() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post { after() }
            }
        })
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "atul-" + System.currentTimeMillis())
    }

    private fun sleepNow() {
        busy = false
        router.pendingConfirm = false
        recognizer?.destroy()
        recognizer = null
        eye?.sleep()
        startWake()
    }
}
