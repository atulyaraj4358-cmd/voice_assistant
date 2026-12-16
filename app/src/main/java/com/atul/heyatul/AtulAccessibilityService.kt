package com.atul.heyatul

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** The "hands" of Atul: taps, types, scrolls and reads the screen. */
class AtulAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AtulAccessibilityService? = null
    }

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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    fun clickText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByText(text)
        for (n in nodes) {
            var cur: AccessibilityNodeInfo? = n
            var depth = 0
            while (cur != null && depth < 6) {
                if (cur.isClickable && cur.isEnabled) {
                    if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                }
                cur = cur.parent
                depth++
            }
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

    fun screenText(): String {
        val root = rootInActiveWindow ?: return "Screen khaali hai ya padhi nahi ja sakti"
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
