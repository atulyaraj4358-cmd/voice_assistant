package com.atul.heyatul

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Speaks replies. "Phone voice" = Android TTS with a pitch/speed preset.
 * "Gemini voice" = natural voices from the Gemini API, falls back to phone voice on any error.
 */
class Speaker(private val ctx: Context) {

    enum class Voice(val label: String, val pitch: Float, val rate: Float, val gemini: String, val style: String) {
        SIGMA("Sigma male", 0.55f, 0.82f, "Algenib", "in a deep, calm, confident and slow voice"),
        MALE("Male", 0.85f, 1.0f, "Orus", "in a clear, friendly male voice"),
        GIRL("Girl", 1.2f, 1.02f, "Kore", "in a clear and friendly voice"),
        SWEET("Sweet girl", 1.5f, 0.96f, "Leda", "in a soft, sweet and cheerful voice")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var track: AudioTrack? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    init {
        tts = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                tts?.setLanguage(Locale.US)
            }
        }
    }

    fun currentVoice(): Voice {
        val name = Prefs.get(ctx, Prefs.VOICE, Voice.MALE.name)
        return Voice.values().firstOrNull { it.name == name } ?: Voice.MALE
    }

    private fun once(f: () -> Unit): () -> Unit {
        var done = false
        return {
            if (!done) {
                done = true
                f()
            }
        }
    }

    fun speak(text: String, after: () -> Unit) {
        stop()
        val finish = once(after)
        if (text.isBlank()) {
            finish()
            return
        }
        val voice = currentVoice()
        val useGemini = Prefs.get(ctx, Prefs.ENGINE, "phone") == "gemini" && KeyPool.gemini(ctx).isNotEmpty()
        if (useGemini) {
            Thread {
                val pcm = try {
                    geminiPcm(text, voice)
                } catch (e: Exception) {
                    null
                }
                handler.post {
                    if (pcm != null) playPcm(pcm, finish) else phoneSpeak(text, voice, finish)
                }
            }.start()
        } else {
            phoneSpeak(text, voice, finish)
        }
    }

    private fun phoneSpeak(text: String, voice: Voice, finish: () -> Unit) {
        val engine = tts
        if (!ready || engine == null) {
            finish()
            return
        }
        engine.setPitch(voice.pitch)
        engine.setSpeechRate(voice.rate)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                handler.post { finish() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post { finish() }
            }
        })
        handler.postDelayed({ finish() }, text.length * 110L + 5000L)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "atlas-" + System.currentTimeMillis())
    }

    private fun geminiPcm(text: String, voice: Voice): ByteArray {
        val keys = KeyPool.gemini(ctx).shuffled().take(2)
        val models = listOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
        var last: Exception = Exception("No Gemini key")
        for (key in keys) {
            for (model in models) {
                try {
                    return requestPcm(key, model, text, voice)
                } catch (e: Exception) {
                    last = e
                }
            }
        }
        throw last
    }

    private fun requestPcm(key: String, model: String, text: String, voice: Voice): ByteArray {
        val body = JSONObject()
            .put(
                "contents", JSONArray().put(
                    JSONObject().put(
                        "parts", JSONArray().put(JSONObject().put("text", "Say ${voice.style}: $text"))
                    )
                )
            )
            .put(
                "generationConfig", JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig", JSONObject().put(
                            "voiceConfig", JSONObject().put(
                                "prebuiltVoiceConfig", JSONObject().put("voiceName", voice.gemini)
                            )
                        )
                    )
            )
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            val data = JSONObject(s).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                .getJSONObject("inlineData").getString("data")
            return Base64.decode(data, Base64.DEFAULT)
        }
    }

    private fun playPcm(pcm: ByteArray, finish: () -> Unit) {
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(24000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track = t
            t.write(pcm, 0, pcm.size)
            val frames = pcm.size / 2
            t.setNotificationMarkerPosition((frames - 1).coerceAtLeast(1))
            t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack?) {
                    handler.post { finish() }
                }

                override fun onPeriodicNotification(track: AudioTrack?) {}
            })
            val ms = frames * 1000L / 24000L
            handler.postDelayed({ finish() }, ms + 2000L)
            t.play()
        } catch (e: Exception) {
            finish()
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        try {
            track?.stop()
            track?.release()
        } catch (_: Exception) {
        }
        track = null
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
