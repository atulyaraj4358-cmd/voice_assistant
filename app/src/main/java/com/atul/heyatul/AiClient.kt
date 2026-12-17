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

/** Order here = the order providers are tried (fast ones first). */
enum class Provider(val label: String, val url: String, val model: String, val jsonMode: Boolean) {
    GROQ("Groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile", true),
    CEREBRAS("Cerebras", "https://api.cerebras.ai/v1/chat/completions", "llama3.1-8b", false),
    GEMINI("Gemini", "", "gemini-2.5-flash", false),
    OPENAI("OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini", true),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1/messages", "claude-haiku-5-5", false),
    NVIDIA("NVIDIA", "https://integrate.api.nvidia.com/v1/chat/completions", "meta/llama-3.3-70b-instruct", false),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "meta-llama/llama-3.3-70b-instruct:free", false)
}

data class KeyInfo(val key: String, val provider: Provider)

/** Finds every key (from Secrets.kt and the app box) and detects the provider from its prefix. */
object KeyPool {
    fun detect(k: String): Provider? = when {
        k.startsWith("gsk_") -> Provider.GROQ
        k.startsWith("csk-") -> Provider.CEREBRAS
        k.startsWith("AIza") -> Provider.GEMINI
        k.startsWith("sk-ant-") -> Provider.ANTHROPIC
        k.startsWith("sk-or-") -> Provider.OPENROUTER
        k.startsWith("nvapi-") -> Provider.NVIDIA
        k.startsWith("sk-") -> Provider.OPENAI
        else -> null
    }

    fun all(ctx: Context): List<KeyInfo> {
        val text = Secrets.RAW + "\n" + Prefs.get(ctx, Prefs.KEYS)
        return text.split(Regex("[\\s,;]+"))
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotEmpty() }
            .distinct()
            .mapNotNull { k -> detect(k)?.let { KeyInfo(k, it) } }
    }

    fun ordered(ctx: Context): List<KeyInfo> =
        all(ctx).groupBy { it.provider }
            .toSortedMap(compareBy<Provider> { it.ordinal })
            .values
            .flatMap { it.shuffled() }
            .take(8)

    fun gemini(ctx: Context): List<String> =
        all(ctx).filter { it.provider == Provider.GEMINI }.map { it.key }

    fun summary(ctx: Context): String {
        val a = all(ctx)
        if (a.isEmpty()) return "No keys detected yet"
        return "Detected: " + a.groupBy { it.provider }.entries
            .sortedBy { it.key.ordinal }
            .joinToString(", ") { "${it.key.label} x${it.value.size}" }
    }
}

/** Asks the AI. Tries every detected key in turn until one works. */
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
        val keys = KeyPool.ordered(ctx)
        if (keys.isEmpty()) throw Exception("No API key found. Add keys in the app.")
        var last = ""
        for (k in keys) {
            try {
                return call(k, system, user)
            } catch (e: Exception) {
                last = "${k.provider.label}: ${e.message}"
            }
        }
        throw Exception(last)
    }

    private fun call(k: KeyInfo, system: String, user: String): String = when (k.provider) {
        Provider.GEMINI -> gemini(k, system, user)
        Provider.ANTHROPIC -> anthropic(k, system, user)
        else -> openAi(k, system, user)
    }

    private fun openAi(k: KeyInfo, system: String, user: String): String {
        val body = JSONObject()
            .put("model", k.provider.model)
            .put("temperature", 0.2)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
        if (k.provider.jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        val req = Request.Builder()
            .url(k.provider.url)
            .header("Authorization", "Bearer ${k.key}")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            return JSONObject(s).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
        }
    }

    private fun anthropic(k: KeyInfo, system: String, user: String): String {
        val body = JSONObject()
            .put("model", k.provider.model)
            .put("max_tokens", 1024)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
        val req = Request.Builder()
            .url(k.provider.url)
            .header("x-api-key", k.key)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            return JSONObject(s).getJSONArray("content").getJSONObject(0).getString("text")
        }
    }

    private fun gemini(k: KeyInfo, system: String, user: String): String {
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
            .url("https://generativelanguage.googleapis.com/v1beta/models/${k.provider.model}:generateContent")
            .header("x-goog-api-key", k.key)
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
You are Atlas, a voice assistant that controls an Android phone. The user speaks English.
Reply ONLY with one JSON object: {"say":"...","actions":[...]}.
- "say": a short spoken reply in English (max 2 short sentences).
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
call {name}  (contact name as likely saved, or a phone number)
alarm {hour, minute, label}  (24-hour clock)
timer {seconds}
torch {on: true|false}
volume {dir: up|down|mute}
open_settings {page: wifi|bluetooth|display|sound|battery|apps|airplane|main}
youtube_search {query}
web_search {query}
wait {ms}

Rules:
- To reply to the newest message: open_last_notification, wait 1500, type_text, confirm_send. In "say" ask "Shall I send it?".
- Never send a message without confirm_send.
- To only read messages/notifications use read_notifications. For questions about the screen use read_screen.
- For alarms compute hour/minute from the current time when the user says relative times.
- Never invent actions that are not in the list.
""".trimIndent()

        private val ANSWER_SYSTEM = """
You are Atlas, a voice assistant on an Android phone. Using the phone data given, answer the user's request.
Reply ONLY with JSON: {"say":"..."}. Keep it short and natural for speaking, in English.
When reading messages say who sent what.
""".trimIndent()
    }
}
