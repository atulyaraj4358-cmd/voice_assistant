package com.atul.heyatul

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import kotlinx.coroutines.delay
import kotlin.math.max

/** Turns AI actions into real phone operations. */
class CommandRouter(private val ctx: Context) {

    var pendingConfirm = false
    val errors = mutableListOf<String>()

    private fun acc() = AtulAccessibilityService.instance

    private fun launch(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    private fun global(action: Int) {
        val s = acc()
        if (s == null) errors.add("Accessibility is off") else s.performGlobalAction(action)
    }

    /** Returns text for "read" actions, null otherwise. */
    suspend fun run(a: Action): String? {
        val g = a.args
        try {
            when (a.type) {
                "read_screen" -> {
                    val s = acc()
                    if (s == null) {
                        errors.add("Accessibility is off")
                        return null
                    }
                    return s.screenText()
                }
                "read_notifications" -> return NotificationReader.summary(5)
                "open_app" -> {
                    val n = g.optString("app")
                    if (!openApp(n)) errors.add("I couldn't find the $n app")
                    delay(1200)
                }
                "open_last_notification" -> {
                    if (!NotificationReader.openLatest(g.optString("app"))) errors.add("No notification found")
                    delay(1200)
                }
                "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME)
                "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK)
                "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                "notifications_panel" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                "lock_screen" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                "screenshot" -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                "wake_screen" -> wake()
                "unlock_swipe" -> if (!Prefs.on(ctx, "unlock", "on")) errors.add("Voice unlock is turned off in the app") else {
                    wake()
                    delay(800)
                    acc()?.swipe("unlock") ?: errors.add("Accessibility is off")
                }
                "scroll" -> {
                    val s = acc()
                    if (s == null) errors.add("Accessibility is off") else s.swipe(g.optString("dir", "down"))
                    delay(400)
                }
                "click_text" -> {
                    val t = g.optString("text")
                    val s = acc()
                    if (s == null) errors.add("Accessibility is off")
                    else if (!s.clickText(t)) errors.add("I couldn't find $t on the screen")
                    delay(600)
                }
                "type_text" -> {
                    val s = acc()
                    if (s == null) errors.add("Accessibility is off")
                    else if (!s.typeText(g.optString("text"))) errors.add("I couldn't find a text box")
                }
                "confirm_send" -> pendingConfirm = true
                "call" -> call(g.optString("name"))
                "alarm" -> {
                    val i = Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, g.optInt("hour"))
                        .putExtra(AlarmClock.EXTRA_MINUTES, g.optInt("minute"))
                        .putExtra(AlarmClock.EXTRA_MESSAGE, g.optString("label", "Atul"))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    launch(i)
                }
                "timer" -> {
                    val i = Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, g.optInt("seconds", 60))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    launch(i)
                }
                "torch" -> torch(g.optBoolean("on", true))
                "volume" -> volume(g.optString("dir"))
                "open_settings" -> openSettings(g.optString("page"))
                "youtube_search" -> youtubeSearch(g.optString("query"))
                "youtube_play" -> {
                    youtubeSearch(g.optString("query"))
                    delay(3500)
                    if (!tapFirstVideo()) errors.add("I opened the search but could not start a video")
                }
                "music_play" -> musicPlay(g.optString("query"))
                "clear_recents" -> clearRecents()
                "web_search" -> {
                    val uri = Uri.parse("https://www.google.com/search?q=" + Uri.encode(g.optString("query")))
                    launch(Intent(Intent.ACTION_VIEW, uri))
                }
                "wait" -> delay(g.optLong("ms", 800).coerceIn(100, 5000))
                else -> {}
            }
        } catch (e: Exception) {
            errors.add("${a.type}: ${e.message}")
        }
        return null
    }

    private fun youtubeSearch(query: String) {
        val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
        try {
            launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.youtube"))
        } catch (e: Exception) {
            launch(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    /** Taps the first real video in the YouTube search results. */
    private suspend fun tapFirstVideo(): Boolean {
        val s = acc()
        if (s == null) {
            errors.add("Accessibility is off")
            return false
        }
        repeat(6) {
            val snap = s.snapshot()
            val n = snap.nodes.firstOrNull { it.label.lowercase().contains("play video") }
                ?: snap.nodes.firstOrNull {
                    val l = it.label.lowercase()
                    it.clickable && l.length > 30 && l.contains(" views") && it.bounds.height() > 200
                }
            if (n != null) {
                s.tapNode(n)
                return true
            }
            delay(1000)
        }
        return false
    }

    private fun musicPlay(query: String) {
        val pkg = when (Prefs.get(ctx, Prefs.MUSIC_APP, "Auto")) {
            "Spotify" -> "com.spotify.music"
            "YT Music" -> "com.google.android.apps.youtube.music"
            else -> null
        }
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(SearchManager.QUERY, query)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        if (pkg != null) i.setPackage(pkg)
        try {
            launch(i)
        } catch (e: Exception) {
            errors.add("I couldn't start music for $query")
        }
    }

    private suspend fun clearRecents() {
        val s = acc()
        if (s == null) {
            errors.add("Accessibility is off")
            return
        }
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        delay(1100)
        val ok = s.clickText("Clear all") || s.clickText("Close all") || s.clickText("Clear")
        if (!ok) errors.add("I could not find the Clear all button")
        delay(400)
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
    }

    suspend fun sendNow(): Boolean {
        pendingConfirm = false
        val s = acc() ?: return false
        if (s.clickText("Send") || s.clickText("भेजें")) return true
        return s.imeEnter()
    }

    fun wake() {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val wl = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "atul:wake"
        )
        wl.acquire(4000)
    }

    private val aliases = mapOf(
        "insta" to "instagram", "ig" to "instagram", "fb" to "facebook", "yt" to "youtube",
        "wa" to "whatsapp", "whatsup" to "whatsapp", "gpay" to "googlepay", "tg" to "telegram",
        "snap" to "snapchat", "cam" to "camera", "store" to "playstore", "playstor" to "playstore"
    )

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun sim(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return 1.0 - lev(a, b).toDouble() / max(a.length, b.length)
    }

    /** Names of the apps installed on the phone, so the AI can pick the exact one. */
    fun appLabels(): List<String> {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        return apps.map { it.loadLabel(pm).toString() }.filter { it.isNotBlank() }.distinct().sorted().take(220)
    }

    /** Opens the app whose name is closest to what was said (short names, typos and mis-hearings are fine). */
    private fun openApp(nameRaw: String): Boolean {
        val pm = ctx.packageManager
        var q = norm(nameRaw)
        if (q.isEmpty()) return false
        q = aliases[q] ?: q
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        var best: ResolveInfo? = null
        var bestScore = 0.0
        for (a in apps) {
            val label = a.loadLabel(pm).toString()
            val full = norm(label)
            if (full.isEmpty()) continue
            var score = when {
                full == q -> 1.0
                full.startsWith(q) || q.startsWith(full) -> 0.92
                full.length >= 3 && (full.contains(q) || q.contains(full)) -> 0.85
                else -> sim(full, q)
            }
            for (w in label.lowercase().split(Regex("[^a-z0-9]+"))) {
                if (w.length >= 3) score = maxOf(score, sim(w, q) * 0.95)
            }
            if (score > bestScore) {
                bestScore = score
                best = a
            }
        }
        val m = best ?: return false
        if (bestScore < 0.6) return false
        val i = pm.getLaunchIntentForPackage(m.activityInfo.packageName) ?: return false
        launch(i)
        return true
    }

    private fun call(name: String) {
        val digits = name.count { it.isDigit() }
        val number = if (digits >= 5) name else lookupNumber(name)
        if (number == null) {
            errors.add("Contact not found: $name")
            return
        }
        launch(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))))
    }

    private fun lookupNumber(name: String): String? {
        val c = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%$name%"),
            null
        )
        c.use {
            return if (it != null && it.moveToFirst()) it.getString(0) else null
        }
    }

    private fun torch(on: Boolean) {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (id == null) errors.add("No flashlight found") else cm.setTorchMode(id, on)
    }

    private fun volume(dir: String) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (dir) {
            "up" -> repeat(3) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            "down" -> repeat(3) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
            "mute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun openSettings(page: String) {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        launch(Intent(action))
    }
}
