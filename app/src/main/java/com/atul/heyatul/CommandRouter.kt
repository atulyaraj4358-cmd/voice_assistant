package com.atul.heyatul

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import kotlinx.coroutines.delay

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
        if (s == null) errors.add("Accessibility on nahi hai") else s.performGlobalAction(action)
    }

    /** Returns text for "read" actions, null otherwise. */
    suspend fun run(a: Action): String? {
        val g = a.args
        try {
            when (a.type) {
                "read_screen" -> {
                    val s = acc()
                    if (s == null) {
                        errors.add("Accessibility on nahi hai")
                        return null
                    }
                    return s.screenText()
                }
                "read_notifications" -> return NotificationReader.summary(5)
                "open_app" -> {
                    val n = g.optString("app")
                    if (!openApp(n)) errors.add("$n app nahi mila")
                    delay(1200)
                }
                "open_last_notification" -> {
                    if (!NotificationReader.openLatest(g.optString("app"))) errors.add("Koi notification nahi mila")
                    delay(1200)
                }
                "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME)
                "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK)
                "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                "notifications_panel" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                "lock_screen" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                "screenshot" -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                "wake_screen" -> wake()
                "unlock_swipe" -> {
                    wake()
                    delay(800)
                    acc()?.swipe("unlock") ?: errors.add("Accessibility on nahi hai")
                }
                "scroll" -> {
                    val s = acc()
                    if (s == null) errors.add("Accessibility on nahi hai") else s.swipe(g.optString("dir", "down"))
                    delay(400)
                }
                "click_text" -> {
                    val t = g.optString("text")
                    val s = acc()
                    if (s == null) errors.add("Accessibility on nahi hai")
                    else if (!s.clickText(t)) errors.add("$t screen par nahi mila")
                    delay(600)
                }
                "type_text" -> {
                    val s = acc()
                    if (s == null) errors.add("Accessibility on nahi hai")
                    else if (!s.typeText(g.optString("text"))) errors.add("Likhne ki jagah nahi mili")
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
                "youtube_search" -> {
                    val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(g.optString("query")))
                    try {
                        launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.youtube"))
                    } catch (e: Exception) {
                        launch(Intent(Intent.ACTION_VIEW, uri))
                    }
                }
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

    private fun openApp(name: String): Boolean {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0)
        val q = name.lowercase().trim()
        if (q.isEmpty()) return false
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: apps.firstOrNull {
                val l = it.loadLabel(pm).toString().lowercase()
                l.length > 2 && q.contains(l)
            }
            ?: return false
        val i = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch(i)
        return true
    }

    private fun call(name: String) {
        val digits = name.count { it.isDigit() }
        val number = if (digits >= 5) name else lookupNumber(name)
        if (number == null) {
            errors.add("Contact nahi mila: $name")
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
        if (id == null) errors.add("Torch nahi mila") else cm.setTorchMode(id, on)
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
