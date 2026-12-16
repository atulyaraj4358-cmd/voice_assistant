package com.atul.heyatul

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class Action(val type: String, val args: JSONObject)
data class Plan(val say: String, val actions: List<Action>)

/** Talks to Groq first, falls back to Gemini if Groq fails or has no key. */
class AiClient(private val ctx: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json".toMediaType()

    fun plan(userText: String): Plan {
        val now = SimpleDateFormat("EEEE, dd MMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val raw = chat(PLAN_SYSTEM, "Current time: $now\nUser said: $userText")
        return parsePlan(raw)
    }

    fun answer(userText: String, phoneData: String): String {
        val raw = chat(ANSWER_SYSTEM, "User asked: $userText\n\nPhone data:\n$phoneData")
        return JSONObject(clean(raw)).optString("say", "")
    }

    private fun parsePlan(raw: String): Plan {
        val o = JSONObject(clean(raw))
        val say = o.optString("say", "")
        val arr = o.optJSONArray("actions") ?: JSONArray()
        val list = mutableListOf<Action>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val t = a.optString("type")
            if (t.isNotBlank()) list.add(Action(t, a))
        }
        return Plan(say, list)
    }

    private fun clean(s: String): String {
        var t = s.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
        val a = t.indexOf('{')
        val b = t.lastIndexOf('}')
        return if (a >= 0 && b > a) t.substring(a, b + 1) else t
    }

    private fun chat(system: String, user: String): String {
        val groqKey = Prefs.get(ctx, Prefs.GROQ_KEY).trim()
        val gemKey = Prefs.get(ctx, Prefs.GEMINI_KEY).trim()
        var lastErr = "Koi API key set nahi hai"
        if (groqKey.isNotEmpty()) {
            try {
                return groq(groqKey, system, user)
            } catch (e: Exception) {
                lastErr = "Groq: ${e.message}"
            }
        }
        if (gemKey.isNotEmpty()) {
            try {
                return gemini(gemKey, system, user)
            } catch (e: Exception) {
                lastErr = "$lastErr, Gemini: ${e.message}"
            }
        }
        throw Exception(lastErr)
    }

    private fun groq(key: String, system: String, user: String): String {
        val model = Prefs.get(ctx, Prefs.GROQ_MODEL, Prefs.DEF_GROQ_MODEL).ifBlank { Prefs.DEF_GROQ_MODEL }
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
        val req = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            return JSONObject(s).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
        }
    }

    private fun gemini(key: String, system: String, user: String): String {
        val model = Prefs.get(ctx, Prefs.GEMINI_MODEL, Prefs.DEF_GEMINI_MODEL).ifBlank { Prefs.DEF_GEMINI_MODEL }
        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", user)))
                )
            )
            .put(
                "generationConfig",
                JSONObject().put("responseMimeType", "application/json").put("temperature", 0.2)
            )
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            return JSONObject(s).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        }
    }

    companion object {
        private val PLAN_SYSTEM = """
You are Atul, a voice assistant that controls an Android phone. The user speaks Hindi, Hinglish or English.
Reply ONLY with one JSON object: {"say":"...","actions":[...]}.
- "say": a short spoken reply (max 2 short sentences) in the user's language. If the user spoke Hindi/Hinglish, write it in Hindi (Devanagari).
- "actions": ordered list of objects, each {"type":"...", ...args}. Empty list if the user is only chatting.

Action types:
open_app {app}  (app name in English as on the app drawer, e.g. WhatsApp, YouTube, Camera, Settings, Chrome)
home | back | recents | notifications_panel | lock_screen | screenshot
wake_screen  (turn the screen on)
unlock_swipe  (turn screen on and swipe up; only works when lock is plain swipe)
scroll {dir: up|down|left|right}  (direction the content moves)
click_text {text}  (tap a button/label visible on screen)
type_text {text}  (type into the focused text box)
confirm_send  (ask the user to confirm, then press Send; ALWAYS use this after type_text for messages)
read_screen  (read what is on the screen)
read_notifications  (read the latest notifications/messages)
open_last_notification {app?}  (open the latest notification, e.g. the chat of the newest WhatsApp message)
call {name}  (contact name in Latin script as likely saved, or a phone number)
alarm {hour, minute, label}  (24-hour clock)
timer {seconds}
torch {on: true|false}
volume {dir: up|down|mute}
open_settings {page: wifi|bluetooth|display|sound|battery|apps|airplane|main}
youtube_search {query}
web_search {query}
wait {ms}

Rules:
- To reply to a newest message: open_last_notification, wait 1500, type_text, confirm_send. In "say" ask "Bhej du?" style question.
- Never send a message without confirm_send.
- To only read messages/notifications use read_notifications. For questions about the screen use read_screen.
- For alarms compute hour/minute from the current time when the user says relative times.
- Never invent actions that are not in the list.
""".trimIndent()

        private val ANSWER_SYSTEM = """
You are Atul, a voice assistant on an Android phone. Using the phone data given, answer the user's request.
Reply ONLY with JSON: {"say":"..."}. Keep it short and natural for speaking, in the user's language
(Hindi in Devanagari if the user spoke Hindi/Hinglish). When reading messages say who sent what.
""".trimIndent()
    }
}
