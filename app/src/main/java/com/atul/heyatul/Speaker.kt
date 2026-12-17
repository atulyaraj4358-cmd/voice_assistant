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
 * Speaks replies. Order of preference:
 * 1) ElevenLabs sweet voice (if an "sk_" key is in Secrets.kt), 2) Gemini voice (if chosen and an AIza key exists),
 * 3) the phone's own voice (pitch/speed preset, and you can pick which installed voice).
 * Any error just falls through to the next one.
 */
class Speaker(private val ctx: Context) {

    enum class Voice(
        val label: String,
        val pitch: Float,
        val rate: Float,
        val gemini: String,
        val style: String,
        val elevenName: String,
        val elevenId: String
    ) {
        SIGMA("Sigma male", 0.55f, 0.82f, "Algenib", "in a deep, calm, confident and slow voice", "Adam", "pNInz6obpgDQGcFmaJgB"),
        MALE("Male", 0.85f, 1.0f, "Orus", "in a clear, friendly male voice", "Brian", "nPczCjzI2devNBz1zQrb"),
        GIRL("Girl", 1.15f, 1.0f, "Kore", "in a clear and friendly voice", "Sarah", "EXAVITQu4vr4xnSDxMaL"),
        SWEET("Sweet girl", 1.3f, 0.92f, "Leda", "in a very soft, sweet, warm and cheerful voice", "Jessica", "cgSgspJ2msm6clMCkdW9")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var track: AudioTrack? = null
    private val elevenIds = mutableMapOf<String, String>()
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
        val name = Prefs.get(ctx, Prefs.VOICE, Voice.SWEET.name)
        return Voice.values().firstOrNull { it.name == name } ?: Voice.SWEET
    }

    // ---------- choosing a phone voice ----------

    fun phoneVoices(): List<String> {
        val all = try {
            tts?.voices?.toList()
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return all.filter { it.locale.language == "en" }
            .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.name })
            .map { it.name }
    }

    /** Switches to the next installed English voice and returns its name. */
    fun nextPhoneVoice(): String {
        val list = phoneVoices()
        if (list.isEmpty()) return ""
        val i = list.indexOf(Prefs.get(ctx, Prefs.PHONE_VOICE)) + 1
        val next = list[if (i >= list.size) 0 else i]
        Prefs.put(ctx, Prefs.PHONE_VOICE, next)
        return next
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

    // ---------- speaking ----------

    fun speak(text: String, after: () -> Unit) {
        stop()
        val finish = once(after)
        if (text.isBlank()) {
            finish()
            return
        }
        val voice = currentVoice()
        val eleven = KeyPool.eleven(ctx)
        val useGemini = Prefs.get(ctx, Prefs.ENGINE, "phone") == "gemini" && KeyPool.gemini(ctx).isNotEmpty()
        if (eleven.isEmpty() && !useGemini) {
            phoneSpeak(text, voice, finish)
            return
        }
        Thread {
            var pcm: ByteArray? = null
            for (k in eleven.shuffled().take(2)) {
                pcm = try {
                    elevenPcm(text, voice, k)
                } catch (e: Exception) {
                    null
                }
                if (pcm != null) break
            }
            if (pcm == null && useGemini) {
                pcm = try {
                    geminiPcm(text, voice)
                } catch (e: Exception) {
                    null
                }
            }
            val out = pcm
            handler.post {
                if (out != null) playPcm(out, finish) else phoneSpeak(text, voice, finish)
            }
        }.start()
    }

    private fun phoneSpeak(text: String, voice: Voice, finish: () -> Unit) {
        val engine = tts
        if (!ready || engine == null) {
            finish()
            return
        }
        val want = Prefs.get(ctx, Prefs.PHONE_VOICE)
        if (want.isNotEmpty()) {
            try {
                engine.voices?.firstOrNull { it.name == want }?.let { engine.setVoice(it) }
            } catch (_: Exception) {
            }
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

    // ---------- ElevenLabs ----------

    private fun elevenPcm(text: String, voice: Voice, key: String): ByteArray {
        val id = elevenIds[voice.name] ?: voice.elevenId
        try {
            return elevenRequest(key, id, text.take(300))
        } catch (e: Exception) {
            val alt = elevenFindVoice(key, voice)
            if (alt == null || alt == id) throw e
            val out = elevenRequest(key, alt, text.take(300))
            elevenIds[voice.name] = alt
            return out
        }
    }

    private fun elevenRequest(key: String, voiceId: String, text: String): ByteArray {
        val body = JSONObject()
            .put("text", text)
            .put("model_id", "eleven_flash_v2_5")
            .put(
                "voice_settings",
                JSONObject().put("stability", 0.45).put("similarity_boost", 0.8)
            )
        val req = Request.Builder()
            .url("https://api.elevenlabs.io/v1/text-to-speech/$voiceId?output_format=pcm_24000")
            .header("xi-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Exception("ElevenLabs HTTP ${r.code}")
            return r.body?.bytes() ?: throw Exception("ElevenLabs empty audio")
        }
    }

    /** If the built-in voice id is not available, find a voice by name (or gender) in the account. */
    private fun elevenFindVoice(key: String, voice: Voice): String? {
        val req = Request.Builder()
            .url("https://api.elevenlabs.io/v1/voices")
            .header("xi-api-key", key)
            .get()
            .build()
        val s = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body?.string() ?: return null
        }
        val arr = JSONObject(s).optJSONArray("voices") ?: return null
        val wantFemale = voice == Voice.GIRL || voice == Voice.SWEET
        var byGender: String? = null
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            val name = v.optString("name")
            val id = v.optString("voice_id")
            val gender = v.optJSONObject("labels")?.optString("gender") ?: ""
            if (name.startsWith(voice.elevenName, ignoreCase = true)) return id
            if (byGender == null && gender == (if (wantFemale) "female" else "male")) byGender = id
        }
        return byGender
    }

    // ---------- Gemini ----------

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

    // ---------- playing raw audio (24 kHz, 16-bit, mono) ----------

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
