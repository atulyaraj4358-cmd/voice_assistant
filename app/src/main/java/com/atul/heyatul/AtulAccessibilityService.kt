package com.atul.heyatul

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

data class UiNode(
    val idx: Int,
    val label: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val bounds: Rect,
    val info: AccessibilityNodeInfo
)

class Snapshot(val pkg: String, val nodes: List<UiNode>) {
    fun describe(): String {
        if (nodes.isEmpty()) return "App: $pkg\n(nothing readable on screen)"
        return "App: $pkg\n" + nodes.joinToString("\n") {
            val tag = when {
                it.editable -> " (text field)"
                it.scrollable && !it.clickable -> " (scrollable)"
                it.clickable -> " (tap)"
                else -> ""
            }
            "[${it.idx}] ${it.label.take(60)}$tag"
        }
    }
}

/** The "hands" of Atlas: taps, types, scrolls, reads the screen and skips YouTube ads. */
class AtulAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AtulAccessibilityService? = null
    }

    private var lastAdCheck = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.packageName?.toString() != "com.google.android.youtube") return
        val now = System.currentTimeMillis()
        if (now - lastAdCheck < 700) return
        lastAdCheck = now
        if (Prefs.get(this, "adskip", "on") != "on") return
        val root = rootInActiveWindow ?: return
        val byId = root.findAccessibilityNodeInfosByViewId("com.google.android.youtube:id/skip_ad_button")
        if (byId.isNotEmpty()) {
            clickNode(byId[0])
            return
        }
        for (n in root.findAccessibilityNodeInfosByText("Skip")) {
            val t = (n.text ?: n.contentDescription)?.toString()?.lowercase() ?: continue
            if (t.startsWith("skip") && t.length <= 14) {
                clickNode(n)
                break
            }
        }
    }

    override fun onInterrupt() {}

    // ---------- clicking and typing ----------

    fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.isEnabled) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    fun clickText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (n in root.findAccessibilityNodeInfosByText(text)) {
            if (clickNode(n)) return true
        }
        return false
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun imeEnter(): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun findEditable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (n.isEditable) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val r = findEditable(c)
            if (r != null) return r
        }
        return null
    }

    // ---------- reading the screen ----------

    fun screenText(): String {
        val root = rootInActiveWindow ?: return "The screen is empty or can't be read"
        val sb = StringBuilder()
        collect(root, sb)
        return sb.toString().take(3500)
    }

    private fun collect(n: AccessibilityNodeInfo, sb: StringBuilder) {
        if (sb.length > 4000) return
        val t = n.text ?: n.contentDescription
        if (!t.isNullOrBlank()) sb.append(t).append('\n')
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collect(c, sb)
        }
    }

    /** A numbered list of things on screen, used by agent mode. */
    fun snapshot(): Snapshot {
        val root = rootInActiveWindow ?: return Snapshot("unknown", emptyList())
        val list = mutableListOf<UiNode>()
        walk(root, list)
        return Snapshot(root.packageName?.toString() ?: "unknown", list)
    }

    private fun walk(n: AccessibilityNodeInfo, out: MutableList<UiNode>) {
        if (out.size >= 70) return
        if (n.isVisibleToUser) {
            val hint: CharSequence? = if (n.isEditable) n.hintText else null
            val text = (n.text ?: n.contentDescription ?: hint)?.toString()?.trim().orEmpty()
            val id = n.viewIdResourceName?.substringAfter("/") ?: ""
            val has = text.isNotEmpty() || id.isNotEmpty()
            val useful = n.isClickable || n.isEditable || n.isScrollable || text.isNotEmpty()
            val r = Rect()
            n.getBoundsInScreen(r)
            if (((has && useful) || n.isEditable) && !r.isEmpty) {
                val label = text.ifEmpty { id }.ifEmpty { "unlabeled" }
                out.add(UiNode(out.size, label, n.isClickable, n.isEditable, n.isScrollable, r, n))
            }
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            walk(c, out)
        }
    }

    /** A real touch tap at the element's centre (works on apps that ignore "click" actions). */
    fun tapNode(n: UiNode): Boolean {
        if (n.bounds.isEmpty) return clickNode(n.info)
        tapXY(n.bounds.exactCenterX(), n.bounds.exactCenterY())
        return true
    }

    /**
     * Types into the field that currently has focus (call after tapping the field and letting the
     * keyboard open). 1) set text, 2) if the text did not appear, paste it through the clipboard.
     */
    fun enterText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false

        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
            target.refresh()
            if (hasText(target, text)) return true
        }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("atlas", text))
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        target.refresh()
        return hasText(target, text)
    }

    private fun hasText(n: AccessibilityNodeInfo, text: String): Boolean {
        val t = n.text?.toString() ?: return false
        return t.contains(text.take(12), ignoreCase = true)
    }

    fun typeNode(n: UiNode, text: String): Boolean {
        val node = n.info
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return enterText(text)
    }

    fun tapXY(x: Float, y: Float) {
        val p = Path()
        p.moveTo(x, y)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 80))
            .build()
        dispatchGesture(g, null, null)
    }

    /** dir = direction the content moves (finger moves the opposite way). "unlock" = swipe up from bottom. */
    fun swipe(dir: String) {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val p = Path()
        when (dir) {
            "down" -> { p.moveTo(w / 2, h * 0.70f); p.lineTo(w / 2, h * 0.30f) }
            "up" -> { p.moveTo(w / 2, h * 0.30f); p.lineTo(w / 2, h * 0.70f) }
            "left" -> { p.moveTo(w * 0.25f, h / 2); p.lineTo(w * 0.75f, h / 2) }
            "right" -> { p.moveTo(w * 0.75f, h / 2); p.lineTo(w * 0.25f, h / 2) }
            else -> { p.moveTo(w / 2, h * 0.85f); p.lineTo(w / 2, h * 0.25f) }
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 350))
            .build()
        dispatchGesture(g, null, null)
    }
}
