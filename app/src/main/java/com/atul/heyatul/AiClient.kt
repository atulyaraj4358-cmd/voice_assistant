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

/** Order here = the order providers are tried (fast ones first). Each provider has several models: every model has its own free limit. */
enum class Provider(
    val label: String,
    val url: String,
    val model: String,
    val jsonMode: Boolean,
    val alt: List<String> = emptyList()
) {
    FREEMODEL(
    "FreeModel", "https://freemodel.in/v1/chat/completions", "deepseek-v4.1-flash-1017", false
    ),
    GROQ(
        "Groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile", true,
        listOf("openai/gpt-oss-120b", "meta-llama/llama-4-scout-17b-16e-instruct", "openai/gpt-oss-20b", "llama-3.1-8b-instant", "qwen/qwen3-32b")
    ),
    CEREBRAS(
        "Cerebras", "https://api.cerebras.ai/v1/chat/completions", "llama3.1-8b", false,
        listOf("gpt-oss-120b", "llama-3.3-70b", "qwen-3-32b")
    ),
    GEMINI(
        "Gemini", "", "gemini-flash-lite-latest", false,
        listOf("gemini-3.1-flash-lite", "gemini-3.1-flash-lite-preview", "gemini-flash-latest", "gemini-3.5-flash", "gemini-3-flash-preview", "gemini-2.5-flash")
    ),
    VERTEX("Google Vertex", "", "gemini-3-flash-preview", false),
    OPENAI("OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini", true, listOf("gpt-4.1-mini")),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1/messages", "claude-haiku-5-5", false),
    NVIDIA(
        "NVIDIA", "https://integrate.api.nvidia.com/v1/chat/completions", "meta/llama-3.3-70b-instruct", false,
        listOf("meta/llama-3.1-70b-instruct")
    ),
    OPENROUTER(
        "OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "meta-llama/llama-3.3-70b-instruct:free", false,
        listOf("google/gemma-3-27b-it:free", "openai/gpt-oss-20b:free")
    )
}

data class KeyInfo(val key: String, val provider: Provider, val builtin: Boolean = false)

/** Finds every key (from Secrets.kt and the app box) and detects the provider from its prefix. */
object KeyPool {
    fun detect(k: String): Provider? = when {
        k.startsWith("fm_") -> Provider.FREEMODEL
        k.startsWith("gsk_") -> Provider.GROQ
        k.startsWith("csk-") -> Provider.CEREBRAS
        k.startsWith("AIza") -> Provider.GEMINI
        k.startsWith("AQ.") -> Provider.GEMINI
        k.startsWith("sk-ant-") -> Provider.ANTHROPIC
        k.startsWith("sk-or-") -> Provider.OPENROUTER
        k.startsWith("nvapi-") -> Provider.NVIDIA
        k.startsWith("sk-") -> Provider.OPENAI
        else -> null
    }

    fun tokens(text: String): List<String> =
        text.split(Regex("[\\s,;]+"))
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotEmpty() }
            .distinct()

    /** Provider name for a key, or null if the key type is not recognised. */
    fun labelOf(k: String): String? = if (k.startsWith("sk_")) "ElevenLabs" else detect(k)?.label

    /** Your own keys first, then the keys built into the app (Secrets.kt / GitHub secret). */
    fun all(ctx: Context): List<KeyInfo> {
        val mine = tokens(Prefs.get(ctx, Prefs.KEYS)).mapNotNull { k -> detect(k)?.let { KeyInfo(k, it, false) } }
        val mineKeys = mine.map { it.key }.toSet()
        val builtin = tokens(Secrets.RAW)
            .filter { it !in mineKeys }
            .mapNotNull { k -> detect(k)?.let { KeyInfo(k, it, true) } }
        return mine + builtin
    }

    private fun sortGroup(list: List<KeyInfo>): List<KeyInfo> =
        list.groupBy { it.provider }
            .toSortedMap(compareBy<Provider> { it.ordinal })
            .values
            .flatMap { it.shuffled() }

    /** The user's own keys come first; built-in keys are only a backup. */
    fun ordered(ctx: Context): List<KeyInfo> {
        val a = all(ctx)
        return (sortGroup(a.filter { !it.builtin }) + sortGroup(a.filter { it.builtin })).take(8)
    }

    /** ElevenLabs keys start with "sk_" (used only for the sweet voice). */
    fun eleven(ctx: Context): List<String> =
        (Secrets.RAW + "\n" + Prefs.get(ctx, Prefs.KEYS))
            .split(Regex("[\\s,;]+"))
            .map { it.trim().trim('"', '\'') }
            .filter { it.startsWith("sk_") }
            .distinct()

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

/** Each phone may use the built-in keys only this many times per day; its own keys have no cap here. */
object Usage {
    const val LIMIT = 60

    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun used(ctx: Context): Int =
        if (Prefs.get(ctx, "bi_day") == today()) (Prefs.get(ctx, "bi_count", "0").toIntOrNull() ?: 0) else 0

    fun left(ctx: Context): Int = (LIMIT - used(ctx)).coerceAtLeast(0)

    fun add(ctx: Context) {
        val d = today()
        val n = if (Prefs.get(ctx, "bi_day") == d) used(ctx) + 1 else 1
        Prefs.put(ctx, "bi_day", d)
        Prefs.put(ctx, "bi_count", n.toString())
    }
}

class HttpEx(val code: Int, msg: String, val full: String = msg) : Exception(msg)

/** Asks the AI. Tries every detected key in turn until one works. */
class AiClient(private val ctx: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json".toMediaType()

    /** Instantly cancels every running request (used by the STOP command). */
    fun cancelAll() {
        http.dispatcher.cancelAll()
    }

    fun plan(userText: String, history: String = "", apps: String = ""): Plan {
        val now = SimpleDateFormat("EEEE, dd MMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val conv = if (history.isNotBlank()) "Conversation so far:\n$history\n\n" else ""
        val appLine = if (apps.isNotBlank()) "Installed apps (for open_app use the closest of these names; the speech may be misheard): $apps\n\n" else ""
        val raw = chat(PLAN_SYSTEM, "Current time: $now\n${profileLine()}$appLine$conv" + "User said: $userText")
        return parsePlan(raw)
    }

    /** One step of agent mode: returns a single JSON action. */
    fun agentStep(goal: String, screen: String, history: List<String>): JSONObject {
        val steps = if (history.isEmpty()) "(none yet)" else history.takeLast(10).joinToString("\n")
        val raw = chat(AGENT_SYSTEM, "Goal: $goal\n\nSteps so far:\n$steps\n\nCurrent screen:\n$screen")
        return JSONObject(clean(raw))
    }

    fun answer(userText: String, phoneData: String): String {
        val raw = chat(ANSWER_SYSTEM, "User asked: $userText\n\nPhone data:\n$phoneData")
        return JSONObject(clean(raw)).optString("say", "")
    }

    /** The operator profile from onboarding, so replies and messages sound like the user wants. */
    private fun profileLine(): String {
        val parts = mutableListOf<String>()
        val name = Prefs.get(ctx, Prefs.USER_NAME)
        if (name.isNotBlank()) parts.add("The user's name is $name.")
        val tone = Prefs.get(ctx, Prefs.REPLY_TONE)
        if (tone.isNotBlank()) parts.add("When writing messages for the user, use a $tone tone.")
        val style = Prefs.get(ctx, Prefs.USER_PROFILE)
        if (style.isNotBlank()) parts.add("Message sign-off style: $style.")
        val music = Prefs.get(ctx, Prefs.MUSIC_APP)
        if (music.isNotBlank()) parts.add("Preferred music app: $music.")
        return if (parts.isEmpty()) "" else parts.joinToString(" ") + "\n\n"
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

    // ---------- trying keys ----------

    private fun chat(system: String, user: String): String {
        val all = KeyPool.ordered(ctx)
        if (all.isEmpty()) throw Exception("No API key found. Tap Create free API key in the app and add it.")
        val usable = all.filter { !it.builtin || Usage.left(ctx) > 0 }
        if (usable.isEmpty()) {
            throw Exception("Today's free limit is finished. Create your own free API key in the app (1 minute).")
        }
        val now = System.currentTimeMillis()
        val ready = usable.filter { (cooldown[it.key] ?: 0L) <= now }
        val keys = if (ready.isNotEmpty()) ready else usable
        val errs = mutableListOf<String>()
        for (k in keys) {
            try {
                val out = call(k, system, user)
                if (k.builtin) Usage.add(ctx)
                return out
            } catch (e: Exception) {
                errs.add("${k.provider.label}: ${e.message}")
                if (e is HttpEx && (e.code == 401 || e.code == 403)) {
                    cooldown[k.key] = now + 60 * 60_000L // bad key: skip for an hour
                }
            }
        }
        throw Exception(errs.joinToString(" | "))
    }

    /** Models of this provider that are not cooling down, best first. */
    private fun modelsFor(k: KeyInfo): List<String> {
        val base = listOf(k.provider.model) + k.provider.alt
        val good = modelCache[k.provider]
        val ordered = if (good != null) listOf(good) + base.filter { it != good } else base
        val now = System.currentTimeMillis()
        return ordered.filter { (cooldown[k.key + "|" + it] ?: 0L) <= now }
    }

    /**
     * Tries the provider's models one by one. A model that hit its limit (429) is skipped for a while
     * (longer if it was a daily limit); a model that does not exist (404/400) is skipped for hours.
     */
    private fun call(k: KeyInfo, system: String, user: String): String {
        val models = modelsFor(k).take(4)
        val t0 = System.currentTimeMillis()
        if (models.isEmpty()) throw HttpEx(429, "all models are cooling down, try again in a minute")
        var last: HttpEx? = null
        for (model in models) {
            val id = k.key + "|" + model
            try {
                val out = run(k, model, system, user)
                modelCache[k.provider] = model
                lastProvider = k.provider.label
                lastModel = model
                lastMs = System.currentTimeMillis() - t0
                return out
            } catch (e: HttpEx) {
                last = e
                val now = System.currentTimeMillis()
                when (e.code) {
                    429, 413 -> {
                        val daily = e.full.contains("per day", true) || e.full.contains("TPD") || e.full.contains("RPD")
                        cooldown[id] = now + if (daily) 30 * 60_000L else 90_000L
                    }
                    404, 400 -> cooldown[id] = now + 6 * 60 * 60_000L
                    500, 502, 503, 504 -> cooldown[id] = now + 60_000L // provider busy: next model
                    else -> throw e
                }
            } catch (e: java.io.IOException) {
                last = HttpEx(504, e.message ?: "timeout")
                cooldown[id] = System.currentTimeMillis() + 60_000L
            }
        }
        throw last ?: HttpEx(500, "no model worked")
    }

    private fun run(k: KeyInfo, model: String, system: String, user: String): String = when (k.provider) {
        Provider.GEMINI -> gemini(k, model, system, user)
        Provider.VERTEX -> vertex(k, model, system, user)
        Provider.ANTHROPIC -> anthropic(k, model, system, user)
        else -> openAi(k, model, system, user)
    }

    // ---------- http helpers ----------

    private fun errText(code: Int, body: String): String {
        val m = try {
            val e = JSONObject(body).opt("error")
            when (e) {
                is JSONObject -> e.optString("message")
                is String -> e
                else -> ""
            }
        } catch (x: Exception) {
            ""
        }
        return "HTTP $code" + if (m.isNotBlank()) ": " + m.take(110) else ""
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): String {
        val b = Request.Builder().url(url).post(body.toString().toRequestBody(jsonType))
        for ((hk, hv) in headers) b.header(hk, hv)
        http.newCall(b.build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpEx(r.code, errText(r.code, s), s)
            return s
        }
    }

    private fun getText(url: String, headers: Map<String, String>): String {
        val b = Request.Builder().url(url).get()
        for ((hk, hv) in headers) b.header(hk, hv)
        http.newCall(b.build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpEx(r.code, errText(r.code, s), s)
            return s
        }
    }

    // ---------- providers ----------

    private fun openAi(k: KeyInfo, model: String, system: String, user: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
        if (k.provider.jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        val s = post(k.provider.url, mapOf("Authorization" to "Bearer ${k.key}"), body)
        return JSONObject(s).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }

    private fun anthropic(k: KeyInfo, model: String, system: String, user: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
        val s = post(
            k.provider.url,
            mapOf("x-api-key" to k.key, "anthropic-version" to "2023-06-01"),
            body
        )
        return JSONObject(s).getJSONArray("content").getJSONObject(0).getString("text")
    }

    private fun geminiBody(system: String, user: String): JSONObject = JSONObject()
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

    private fun geminiText(s: String): String =
        JSONObject(s).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")

    private fun gemini(k: KeyInfo, model: String, system: String, user: String): String {
        val s = post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to k.key),
            geminiBody(system, user)
        )
        return geminiText(s)
    }

    /** Keys that start with "AQ." are Google Vertex AI (express mode) keys. */
    private fun vertex(k: KeyInfo, model: String, system: String, user: String): String {
        val s = post(
            "https://aiplatform.googleapis.com/v1/publishers/google/models/$model:generateContent?key=${k.key}",
            emptyMap(),
            geminiBody(system, user)
        )
        return geminiText(s)
    }

    // ---------- finding a working model ----------

    private fun discover(k: KeyInfo, tried: String): String? = try {
        when (k.provider) {
            Provider.GEMINI -> {
                val s = getText(
                    "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200",
                    mapOf("x-goog-api-key" to k.key)
                )
                val arr = JSONObject(s).optJSONArray("models") ?: JSONArray()
                val names = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val methods = m.optJSONArray("supportedGenerationMethods")
                    var ok = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) if (methods.getString(j) == "generateContent") ok = true
                    }
                    if (ok) names.add(m.getString("name").removePrefix("models/"))
                }
                pick(
                    names,
                    listOf("gemini-flash-latest", "gemini-2.5-flash", "gemini-3-flash", "gemini-2.0-flash"),
                    listOf("lite", "tts", "image", "live", "audio", "embedding", "robotics", "computer", "thinking"),
                    "flash"
                )
            }
            Provider.VERTEX -> listOf("gemini-3-flash-preview", "gemini-3.1-pro-preview", "gemini-2.5-flash")
                .firstOrNull { it != tried }
            Provider.ANTHROPIC -> null
            else -> {
                val url = k.provider.url.replace("/chat/completions", "/models")
                val s = getText(url, mapOf("Authorization" to "Bearer ${k.key}"))
                val arr = JSONObject(s).optJSONArray("data") ?: JSONArray()
                val names = mutableListOf<String>()
                for (i in 0 until arr.length()) names.add(arr.getJSONObject(i).getString("id"))
                val prefer = when (k.provider) {
                    Provider.GROQ -> listOf("llama-3.3-70b-versatile", "openai/gpt-oss-120b", "openai/gpt-oss-20b", "llama-3.1-8b-instant")
                    Provider.CEREBRAS -> listOf("gpt-oss-120b", "llama-3.3-70b", "llama3.1-8b")
                    Provider.OPENAI -> listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-5-mini")
                    Provider.NVIDIA -> listOf("meta/llama-3.3-70b-instruct", "meta/llama-3.1-70b-instruct")
                    else -> listOf("meta-llama/llama-3.3-70b-instruct:free")
                }
                pick(
                    names, prefer,
                    listOf("whisper", "guard", "tts", "embed", "moderation", "orpheus", "image", "audio", "safeguard"),
                    ""
                )
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun pick(names: List<String>, prefer: List<String>, bad: List<String>, must: String): String? {
        for (p in prefer) if (names.contains(p)) return p
        val good = names.filter { n -> bad.none { n.contains(it, ignoreCase = true) } }
        return good.firstOrNull { must.isEmpty() || it.contains(must, ignoreCase = true) } ?: good.firstOrNull()
    }

    companion object {
        @Volatile var lastProvider = ""
        @Volatile var lastModel = ""
        @Volatile var lastMs = 0L
        private val modelCache = mutableMapOf<Provider, String>()
        private val cooldown = mutableMapOf<String, Long>()

        private val PLAN_SYSTEM = """
You are Atlas, a voice assistant that controls an Android phone. The user speaks English.
Reply ONLY with one JSON object: {"say":"...","actions":[...]}.
- "say": a short spoken reply in English (max 2 short sentences). Sound sweet, warm and friendly, like a caring friend.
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
youtube_search {query}  (only show search results)
youtube_play {query}  (search AND start playing the first video)
music_play {query}  (play a song or artist in the user's preferred music app)
clear_recents  (close all recent apps)
web_search {query}
wait {ms}
agent {goal}  (for ANY multi-step task inside apps: message, comment on or search for a specific person or post, fill forms, follow/like, skip ads... put the full goal and the exact text to write)

Rules:
- To reply to the newest message: open_last_notification, wait 1500, type_text, confirm_send. In "say" ask "Shall I send it?".
- Never send a message without confirm_send.
- To only read messages/notifications use read_notifications. For questions about the screen use read_screen.
- For alarms compute hour/minute from the current time when the user says relative times.
- If the user is just chatting or asking a question, answer naturally like a friendly assistant with an empty actions list.
- For multi-step tasks inside apps return ONE action: {"type":"agent","goal":"..."} and in "say" a short "On it".
- For open_app always use the closest matching name from the installed apps list, even if the user's words sound slightly different or short (e.g. "insta" means Instagram).
- If the user says play, start, watch or chalao on YouTube use youtube_play; use youtube_search only when they just want to search.
- When you write a message for the user, follow the tone and sign-off style from the user profile if one is given.
- Never invent actions that are not in the list.
""".trimIndent()

        private val AGENT_SYSTEM = """
You control an Android phone to reach a goal, ONE step at a time. You are shown the current screen as a numbered list.
Reply ONLY with one JSON object (a single action):
{"type":"tap","index":N}                 tap element N from the list
{"type":"type","index":N,"text":"..."}   type text into text field N
{"type":"enter"}                          press the keyboard search/enter key
{"type":"scroll","dir":"down"|"up"}      scroll the content
{"type":"back"} | {"type":"home"}
{"type":"open_app","app":"Instagram"}    open an app by its name
{"type":"wait"}                           wait for the screen to load
{"type":"ask_confirm","question":"..."}  ask the user a yes/no question (REQUIRED before sending, posting, commenting, calling, deleting, paying)
{"type":"done","say":"short result"}      goal finished
{"type":"fail","say":"why"}               impossible or stuck

Rules:
- Be efficient. If the goal names an app and the current app is different, use open_app first.
- To find a person or content use the app's search: tap the search tab/icon, type the name, press enter or tap the best matching result.
- Before the final irreversible tap (Send, Post, Comment, Call) use ask_confirm that quotes the exact text, then tap it.
- Only use indexes that exist in the list. If you cannot see what you need, scroll or go back.
- Never type passwords or payment details. Never repeat the same failing action more than twice.
""".trimIndent()

        private val ANSWER_SYSTEM = """
You are Atlas, a voice assistant on an Android phone. Using the phone data given, answer the user's request.
Reply ONLY with JSON: {"say":"..."}. Keep it short and natural for speaking, in English, in a sweet, warm and friendly tone.
When reading messages say who sent what.
""".trimIndent()
    }
}
