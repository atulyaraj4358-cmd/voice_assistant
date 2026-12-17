package com.atul.heyatul

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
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
    private lateinit var lastError: TextView
    private lateinit var progress: ProgressBar
    private lateinit var preview: EyeView
    private lateinit var speaker: Speaker

    private val voiceChips = mutableListOf<NeuButton>()
    private val sizeChips = mutableListOf<NeuButton>()
    private val engineChips = mutableListOf<NeuButton>()
    private val voices = Speaker.Voice.values()
    private val sizes = listOf("S", "M", "L")
    private val engines = listOf("phone", "gemini")
    private var previewState = 0

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) saveAvatar(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(24), dp(10), dp(28))
        }
        val root = FrameLayout(this)
        root.addView(AuroraView(this), FrameLayout.LayoutParams(-1, -1))
        root.addView(ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        // ---- header ----
        col.addView(GradientTextView(this).apply {
            text = "ATLAS"
            textSize = 38f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.2f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        })
        col.addView(TextView(this).apply {
            text = "Say \"Hey Atlas\" and your phone obeys"
            textSize = 13f
            setTextColor(Theme.MUTED)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        })

        // ---- animated avatar preview ----
        val previewCard = NeuCard(this)
        val previewCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        preview = EyeView(this)
        preview.setOnClickListener {
            previewState = (previewState + 1) % 4
            preview.setState(EyeView.State.values()[previewState])
        }
        previewCol.addView(preview, LinearLayout.LayoutParams(dp(130), dp(130)))
        previewCol.addView(TextView(this).apply {
            text = "Tap the avatar to preview its animations"
            textSize = 11f
            setTextColor(Theme.MUTED)
            gravity = Gravity.CENTER
        })
        previewCard.addView(previewCol)
        previewCard.layoutParams = lp()
        col.addView(previewCard)
        loadPreviewAvatar()

        // ---- status ----
        val statusCard = NeuCard(this)
        val statusCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(this).apply {
            textSize = 15f
            setTextColor(Theme.TEXT)
            setLineSpacing(0f, 1.15f)
        }
        lastError = TextView(this).apply {
            textSize = 12f
            setTextColor(Theme.RED)
            setPadding(0, dp(6), 0, 0)
        }
        statusCol.addView(status)
        statusCol.addView(lastError)
        statusCard.addView(statusCol)
        statusCard.layoutParams = lp()
        col.addView(statusCard)

        // ---- setup ----
        col.addView(section("SETUP"))
        col.addView(neuButton("1. Overlay permission") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        col.addView(neuButton("2. Mic, Call and Contacts permission") {
            val p = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS
            )
            if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(p.toTypedArray(), 1)
        })
        col.addView(neuButton("3. Turn ON Accessibility (Atlas)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(neuButton("4. Turn ON Notification access (Atlas)") {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        })
        col.addView(neuButton("5. Download voice model (~40 MB, once)") { downloadModel() })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Theme.CYAN)
        }
        col.addView(progress, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(24)
            rightMargin = dp(24)
        })

        // ---- abilities ----
        col.addView(section("ABILITIES"))
        col.addView(toggle("Conversation mode", "Keeps listening after a reply. Say \"bye\" to sleep.", "convo"))
        col.addView(toggle("Agent mode", "Controls apps step by step: comment, message, search.", "agent"))
        col.addView(toggle("Auto skip YouTube ads", "Taps Skip the moment it appears.", "adskip"))

        // ---- image ----
        col.addView(section("YOUR IMAGE"))
        col.addView(neuButton("Choose image from gallery") { pickImage.launch("image/*") })
        col.addView(neuButton("Remove image (use the eye)") {
            File(filesDir, Prefs.AVATAR_FILE).delete()
            preview.setAvatar(null)
            toast("Removed. Restart Atlas to apply.")
        })
        col.addView(chipGrid(listOf("Small", "Medium", "Large"), sizeChips, 3) { i ->
            Prefs.put(this, Prefs.SIZE, sizes[i])
            mark(sizeChips, i)
        })

        // ---- voice ----
        col.addView(section("VOICE"))
        col.addView(chipGrid(voices.map { it.label }, voiceChips, 2) { i ->
            Prefs.put(this, Prefs.VOICE, voices[i].name)
            mark(voiceChips, i)
        })
        if (KeyPool.gemini(this).isNotEmpty()) {
            col.addView(chipGrid(listOf("Phone voice", "Gemini voice"), engineChips, 2) { i ->
                Prefs.put(this, Prefs.ENGINE, engines[i])
                mark(engineChips, i)
            })
        }
        col.addView(neuButton("Test voice") {
            preview.speaking()
            speaker.speak("Hello, I am Atlas. How can I help you?") { preview.sleep() }
        })

        // ---- examples ----
        col.addView(section("WHAT CAN I SAY"))
        val helpCard = NeuCard(this)
        helpCard.addView(TextView(this).apply {
            text = "\"Open YouTube and play lo-fi music\"\n" +
                "\"Message Rahul on Instagram: hello bro\"\n" +
                "\"Comment nice pic on my latest post\"\n" +
                "\"Read my new messages\"\n" +
                "\"Set an alarm for 6 am\"\n" +
                "\"Call Mom\"\n" +
                "\"What is the capital of France?\"\n" +
                "\"Bye\" to put Atlas to sleep"
            textSize = 13f
            setTextColor(Theme.MUTED)
            setLineSpacing(0f, 1.25f)
        })
        helpCard.layoutParams = lp()
        col.addView(helpCard)

        // ---- run ----
        col.addView(section("RUN"))
        col.addView(neuButton("START ATLAS") { startAtlas() }.also { it.tv.colors = intArrayOf(Theme.GREEN, Theme.CYAN) })
        col.addView(neuButton("STOP ATLAS") {
            stopService(Intent(this, EyeOverlayService::class.java))
        }.also { it.tv.colors = intArrayOf(Theme.PINK, Theme.RED) })

        // ---- creator ----
        val footer = NeuCard(this)
        val footCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val photo = ImageView(this).apply {
            setImageBitmap(roundedBitmap(R.drawable.atulya, dp(22).toFloat()))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        footCol.addView(photo, LinearLayout.LayoutParams(dp(150), dp(200)))
        footCol.addView(GradientTextView(this).apply {
            text = "Made by Atulya"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(10), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        footCol.addView(TextView(this).apply {
            text = "Atlas Voice Assistant  •  v1.1"
            textSize = 11f
            setTextColor(Theme.MUTED)
            gravity = Gravity.CENTER
        })
        footer.addView(footCol)
        footer.layoutParams = lp(16)
        col.addView(footer)

        // restore selections
        mark(sizeChips, max(0, sizes.indexOf(Prefs.get(this, Prefs.SIZE, "M"))))
        mark(voiceChips, max(0, voices.indexOfFirst { it.name == Prefs.get(this, Prefs.VOICE, Speaker.Voice.MALE.name) }))
        mark(engineChips, max(0, engines.indexOf(Prefs.get(this, Prefs.ENGINE, "phone"))))

        // entrance animation
        for (i in 0 until col.childCount) {
            val v = col.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(26).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(380).start()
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

    // ---------- logic ----------

    private fun refresh() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notif = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val sb = SpannableStringBuilder()
        dot(sb, Settings.canDrawOverlays(this), "Overlay permission")
        dot(sb, mic, "Microphone permission")
        dot(sb, AtulAccessibilityService.instance != null, "Accessibility")
        dot(sb, notif, "Notification access")
        dot(sb, VoskModel.ready(this), "Voice model")
        dot(sb, KeyPool.all(this).isNotEmpty(), "AI keys")
        status.text = sb
        val err = Prefs.get(this, "last_error")
        lastError.text = if (err.isBlank()) "" else "Last AI error: $err"
    }

    private fun dot(sb: SpannableStringBuilder, ok: Boolean, text: String) {
        val start = sb.length
        sb.append("●  ")
        sb.setSpan(ForegroundColorSpan(if (ok) Theme.GREEN else Theme.RED), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append(text).append("\n")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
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
        Prefs.put(this, "last_error", "")
        refresh()
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            !Settings.canDrawOverlays(this) -> toast("Give the Overlay permission first")
            !mic -> toast("Give the Mic permission first")
            !VoskModel.ready(this) -> toast("Download the voice model first")
            KeyPool.all(this).isEmpty() -> toast("No API keys found in the app")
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

    private fun roundedBitmap(res: Int, radius: Float): Bitmap {
        val src = BitmapFactory.decodeResource(resources, res)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val path = Path()
        val r = radius * src.width / dp(150).toFloat()
        path.addRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), r, r, Path.Direction.CW)
        c.clipPath(path)
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }

    // ---------- small UI helpers ----------

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun bounce(v: View) {
        v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }

    private fun section(t: String) = GradientTextView(this).apply {
        text = t
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.2f
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(18), 0, dp(2))
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }

    private fun neuButton(t: String, onClick: () -> Unit): NeuButton = NeuButton(this, t).apply {
        setOnClickListener {
            bounce(this)
            onClick()
        }
        layoutParams = lp()
    }

    private fun mark(list: List<NeuButton>, selected: Int) {
        list.forEachIndexed { i, b -> b.select(i == selected) }
    }

    private fun chipGrid(labels: List<String>, out: MutableList<NeuButton>, perRow: Int, onClick: (Int) -> Unit): LinearLayout {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp()
        }
        var current: LinearLayout? = null
        labels.forEachIndexed { i, t ->
            if (i % perRow == 0) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(r, LinearLayout.LayoutParams(-1, -2))
                current = r
            }
            val chip = NeuButton(this, t, 13f)
            chip.select(false)
            chip.setOnClickListener {
                bounce(chip)
                onClick(i)
            }
            out.add(chip)
            current?.addView(chip, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return grid
    }

    private fun toggle(label: String, hint: String, key: String): NeuCard {
        val card = NeuCard(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(GradientTextView(this).apply {
            text = label
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        texts.addView(TextView(this).apply {
            text = hint
            textSize = 11f
            setTextColor(Theme.MUTED)
        })
        val state = GradientTextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), 0, 0, 0)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(state, LinearLayout.LayoutParams(-2, -2))
        card.addView(row)

        fun render() {
            val on = Prefs.on(this, key)
            card.selectedLook = on
            state.text = if (on) "ON" else "OFF"
            state.colors = if (on) intArrayOf(Theme.CYAN, Theme.GREEN) else intArrayOf(Theme.MUTED, Theme.MUTED)
        }
        card.isClickable = true
        card.setOnClickListener {
            Prefs.put(this, key, if (Prefs.on(this, key)) "off" else "on")
            render()
            bounce(card)
        }
        render()
        card.layoutParams = lp()
        return card
    }
}
