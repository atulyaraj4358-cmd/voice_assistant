package com.atul.heyatul

import android.accessibilityservice.AccessibilityService
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Agent mode: looks at the screen, asks the AI for ONE next step, does it, and repeats
 * until the goal is done. Anything risky (send, post, call, delete...) needs a spoken "yes".
 */
class Agent(
    private val ctx: Context,
    private val ai: AiClient,
    private val router: CommandRouter,
    private val io: Agent.IO
) {
    interface IO {
        suspend fun confirm(question: String): Boolean
        fun stopped(): Boolean
    }

    companion object {
        private const val MAX_STEPS = 22
        private val RISKY = setOf(
            "send", "post", "publish", "share", "submit", "pay", "delete", "remove", "call",
            "buy", "order", "confirm", "follow", "unfollow", "block", "report"
        )
    }

    private fun isRisky(label: String): Boolean =
        label.lowercase().split(Regex("[^a-z]+")).any { it in RISKY }

    suspend fun run(goal: String): String {
        val acc = AtulAccessibilityService.instance ?: return "Accessibility is off. Turn it on in the app."
        val history = mutableListOf<String>()
        fun note(s: String) {
            history.add(s)
            AtlasBus.log(s)
        }
        var okToRisk = false
        var lastTyped: String? = null
        var lastSig = ""
        var repeats = 0

        for (step in 1..MAX_STEPS) {
            if (io.stopped()) return "Okay, I stopped."
            val snap = acc.snapshot()
            val o: JSONObject = try {
                withContext(Dispatchers.IO) { ai.agentStep(goal, snap.describe(), history) }
            } catch (e: Exception) {
                Prefs.put(ctx, "last_error", e.message ?: "AI error")
                return "I lost connection to the AI."
            }
            val type = o.optString("type")
            val sig = o.toString()
            repeats = if (sig == lastSig) repeats + 1 else 0
            lastSig = sig
            if (repeats >= 2) return "I got stuck, so I stopped."

            when (type) {
                "done" -> return o.optString("say", "Done")
                "fail" -> return o.optString("say", "I could not do that")
                "tap" -> {
                    val n = snap.nodes.getOrNull(o.optInt("index", -1))
                    if (n == null) {
                        note("step $step: invalid element index, look at the screen again")
                    } else {
                        if (isRisky(n.label) && !okToRisk) {
                            val typed = lastTyped
                            val q = if (typed != null) "I typed: $typed. Should I tap ${n.label.take(25)}?"
                            else "Should I tap ${n.label.take(25)}?"
                            if (!io.confirm(q)) return "Okay, I did not do it."
                            okToRisk = true
                        }
                        acc.tapNode(n)
                        if (isRisky(n.label)) okToRisk = false
                        note("step $step: tapped [${n.idx}] ${n.label.take(40)}")
                    }
                }
                "type" -> {
                    val n = snap.nodes.getOrNull(o.optInt("index", -1))
                    val text = o.optString("text")
                    if (n == null) {
                        note("step $step: invalid text field index")
                    } else {
                        acc.tapNode(n)       // real tap so the keyboard opens
                        delay(800)
                        var ok = acc.enterText(text)
                        if (!ok) {
                            delay(500)
                            ok = acc.enterText(text)
                        }
                        lastTyped = text
                        okToRisk = false
                        note(
                            if (ok) "step $step: typed \"${text.take(40)}\" into [${n.idx}] (confirmed on screen)"
                            else "step $step: FAILED to type into [${n.idx}], tap the text field again and retry"
                        )
                    }
                }
                "enter" -> {
                    acc.imeEnter()
                    note("step $step: pressed enter/search")
                }
                "scroll" -> {
                    acc.swipe(o.optString("dir", "down"))
                    note("step $step: scrolled ${o.optString("dir", "down")}")
                }
                "back" -> {
                    acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    note("step $step: pressed back")
                }
                "home" -> {
                    acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    note("step $step: went home")
                }
                "open_app" -> {
                    val app = o.optString("app")
                    router.run(Action("open_app", JSONObject().put("app", app)))
                    note("step $step: opened app $app")
                    delay(900)
                }
                "ask_confirm" -> {
                    val q = o.optString("question", "Should I continue?")
                    if (!io.confirm(q)) return "Okay, I stopped."
                    okToRisk = true
                    note("step $step: user confirmed")
                }
                "wait" -> note("step $step: waited")
                else -> note("step $step: unknown action, use the allowed ones")
            }
            delay(1000)
        }
        return "That took too many steps, so I stopped."
    }
}
