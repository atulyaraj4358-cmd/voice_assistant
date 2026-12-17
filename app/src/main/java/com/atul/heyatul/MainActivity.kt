package com.atul.heyatul

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import java.io.File
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var keysBox: EditText
    private lateinit var detected: TextView
    private lateinit var progress: ProgressBar
    private lateinit var preview: EyeView
    private lateinit var speaker: Speaker

    private val voiceChips = mutableListOf<Button>()
    private val sizeChips = mutableListOf<Button>()
    private val engineChips = mutableListOf<Button>()
    private val voices = Speaker.Voice.values()
    private val sizes = listOf("S", "M", "L")
    private val engines = listOf("phone", "gemini")
    private var previewState = 0

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) saveAvatar(uri)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1018"))
            addView(col)
        })

        // header + animated preview (tap it to see every state)
        col.addView(TextView(this).apply {
            text = "ATLAS"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = "Say \"Hey Atlas\" and your phone obeys"
            textSize = 14f
            setTextColor(Color.parseColor("#9AA3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        })
        preview = EyeView(this)
        preview.layoutParams = LinearLayout.LayoutParams(dp(130), dp(130)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        preview.setOnClickListener {
            previewState = (previewState + 1) % 4
            preview.setState(EyeView.State.values()[previewState])
        }
        col.addView(preview)
        col.addView(TextView(this).apply {
            text = "Tap the avatar to preview its animations"
            textSize = 12f
            setTextColor(Color.parseColor("#6B7390"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })
        loadPreviewAvatar()

        status = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(Color.parseColor("#1A1E2C"))
        }
        col.addView(status)

        // setup
        col.addView(label("SETUP (top to bottom)"))
        col.addView(button("1. Overlay permission") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        col.addView(button("2. Mic, Call and Contacts permission") {
            val p = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS
            )
            if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(p.toTypedArray(), 1)
        })
        col.addView(button("3. Turn ON Accessibility (Atlas)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(button("4. Turn ON Notification access (Atlas)") {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        })
        col.addView(button("5. Download voice model (~40 MB, once)") { downloadModel() })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        col.addView(progress)

        // keys
        col.addView(label("API KEYS"))
        keysBox = EditText(this).apply {
            hint = "Paste your API keys here, one per line"
            setText(Prefs.get(this@MainActivity, Prefs.KEYS))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6B7390"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
        }
        col.addView(keysBox)
        detected = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#45E08A"))
            setPadding(0, dp(6), 0, 0)
            text = KeyPool.summary(this@MainActivity)
        }
        col.addView(detected)
        col.addView(button("Save and detect keys") {
            saveKeys()
            Toast.makeText(this, detected.text, Toast.LENGTH_SHORT).show()
        })

        // avatar
        col.addView(label("YOUR IMAGE"))
        col.addView(button("Choose image from gallery") { pickImage.launch("image/*") })
        col.addView(button("Remove image (use the eye)") {
            File(filesDir, Prefs.AVATAR_FILE).delete()
            preview.setAvatar(null)
            Toast.makeText(this, "Removed. Restart Atlas to apply.", Toast.LENGTH_SHORT).show()
        })
        col.addView(row(listOf("Small", "Medium", "Large"), sizeChips) { i ->
            Prefs.put(this, Prefs.SIZE, sizes[i])
            mark(sizeChips, i)
        })

        // voice
        col.addView(label("VOICE"))
        col.addView(row(voices.map { it.label }, voiceChips) { i ->
            Prefs.put(this, Prefs.VOICE, voices[i].name)
            mark(voiceChips, i)
        })
        col.addView(row(listOf("Phone voice", "Gemini voice"), engineChips) { i ->
            Prefs.put(this, Prefs.ENGINE, engines[i])
            mark(engineChips, i)
        })
        col.addView(button("Test voice") {
            saveKeys()
            preview.speaking()
            speaker.speak("Hello, I am Atlas. How can I help you?") { preview.sleep() }
        })

        // run
        col.addView(label("RUN"))
        col.addView(button("START ATLAS") { startAtlas() }.apply {
            setBackgroundColor(Color.parseColor("#1F8A5B"))
        })
        col.addView(button("STOP ATLAS") {
            stopService(Intent(this, EyeOverlayService::class.java))
        })

        // restore selections
        mark(sizeChips, max(0, sizes.indexOf(Prefs.get(this, Prefs.SIZE, "M"))))
        mark(voiceChips, max(0, voices.indexOfFirst { it.name == Prefs.get(this, Prefs.VOICE, Speaker.Voice.MALE.name) }))
        mark(engineChips, max(0, engines.indexOf(Prefs.get(this, Prefs.ENGINE, "phone"))))

        // entrance animation
        for (i in 0 until col.childCount) {
            val v = col.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(24).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 40L).setDuration(350).start()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        speaker.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        fun tick(b: Boolean) = if (b) "✅" else "❌"
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notif = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        status.text = listOf(
            "Overlay: ${tick(Settings.canDrawOverlays(this))}",
            "Mic permission: ${tick(mic)}",
            "Accessibility: ${tick(AtulAccessibilityService.instance != null)}",
            "Notification access: ${tick(notif)}",
            "Voice model: ${tick(VoskModel.ready(this))}",
            "API keys: ${tick(KeyPool.all(this).isNotEmpty())}"
        ).joinToString("\n")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun saveKeys() {
        Prefs.put(this, Prefs.KEYS, keysBox.text.toString())
        detected.text = KeyPool.summary(this)
        refresh()
    }

    private fun downloadModel() {
        if (VoskModel.ready(this)) {
            toast("Voice model is already downloaded")
            return
        }
        progress.progress = 0
        progress.visibility = View.VISIBLE
        toast("Downloading...")
        Thread {
            try {
                VoskModel.download(this) { p -> runOnUiThread { progress.progress = p } }
                runOnUiThread {
                    progress.visibility = View.GONE
                    refresh()
                    toast("Voice model ready")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.visibility = View.GONE
                    refresh()
                    toast("Download error: ${e.message}")
                }
            }
        }.start()
    }

    private fun startAtlas() {
        saveKeys()
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            !Settings.canDrawOverlays(this) -> toast("Give the Overlay permission first")
            !mic -> toast("Give the Mic permission first")
            !VoskModel.ready(this) -> toast("Download the voice model first")
            KeyPool.all(this).isEmpty() -> toast("Add at least one API key first")
            else -> {
                startForegroundService(Intent(this, EyeOverlayService::class.java))
                toast("Atlas is running. Your avatar is on the screen")
            }
        }
    }

    private fun loadPreviewAvatar() {
        val f = File(filesDir, Prefs.AVATAR_FILE)
        preview.setAvatar(if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null)
    }

    private fun saveAvatar(uri: Uri) {
        Thread {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > 700) sample *= 2
                val o = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                if (bmp == null) {
                    runOnUiThread { toast("Could not read that image") }
                    return@Thread
                }
                File(filesDir, Prefs.AVATAR_FILE).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                runOnUiThread {
                    loadPreviewAvatar()
                    toast("Image saved. Restart Atlas to apply it.")
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Image error: ${e.message}") }
            }
        }.start()
    }

    // ---------- small UI helpers ----------

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun bounce(v: View) {
        v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }

    private fun mark(list: List<Button>, selected: Int) {
        list.forEachIndexed { i, b ->
            b.setBackgroundColor(Color.parseColor(if (i == selected) "#27D6FF" else "#2A3050"))
            b.setTextColor(if (i == selected) Color.BLACK else Color.WHITE)
        }
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(Color.parseColor("#27D6FF"))
        setPadding(0, dp(20), 0, dp(6))
    }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.parseColor("#2A3050"))
        setOnClickListener {
            bounce(this)
            onClick()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun row(labels: List<String>, out: MutableList<Button>, onClick: (Int) -> Unit): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        labels.forEachIndexed { i, t ->
            val b = Button(this).apply {
                text = t
                isAllCaps = false
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2A3050"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(3), dp(6), dp(3), 0) }
                setOnClickListener {
                    bounce(this)
                    onClick(i)
                }
            }
            out.add(b)
            r.addView(b)
        }
        return r
    }
}
