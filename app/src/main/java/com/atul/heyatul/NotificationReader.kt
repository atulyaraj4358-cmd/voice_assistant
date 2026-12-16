package com.atul.heyatul

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Keeps the last few notifications so Atul can read new messages and open their chats. */
class NotificationReader : NotificationListenerService() {

    data class Note(
        val pkg: String,
        val title: String,
        val text: String,
        val time: Long,
        val pi: PendingIntent?
    )

    companion object {
        private val list = ArrayList<Note>()

        @Synchronized
        fun add(n: Note) {
            list.add(0, n)
            while (list.size > 20) list.removeAt(list.size - 1)
        }

        @Synchronized
        fun recent(n: Int): List<Note> = list.take(n)

        fun summary(n: Int): String {
            val r = recent(n)
            if (r.isEmpty()) return "Koi naya notification nahi hai"
            return r.joinToString("\n") { "[${it.pkg.substringAfterLast('.')}] ${it.title}: ${it.text}" }
        }

        fun openLatest(hint: String?): Boolean {
            val h = hint?.lowercase()?.trim().orEmpty()
            val note = recent(20).firstOrNull { h.isEmpty() || it.pkg.lowercase().contains(h) } ?: return false
            return try {
                note.pi?.send()
                note.pi != null
            } catch (e: PendingIntent.CanceledException) {
                false
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return
        add(Note(sbn.packageName, title, text, sbn.postTime, n.contentIntent))
    }
}
