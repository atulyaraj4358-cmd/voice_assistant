package com.atul.heyatul

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var groqKey: EditText
    private lateinit var gemKey: EditText
    private lateinit var groqModel: EditText
    private lateinit var gemModel: EditText

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1018"))
            addView(col)
        }
        setContentView(scroll)

        col.addView(TextView(this).apply {
            text = "ATUL  👁"
            textSize = 28f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = "\"Hey Atul\" bolo, phone ka kaam ho jayega"
            textSize = 14f
            setTextColor(Color.parseColor("#9AA3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(16))
        })

        status = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(Color.parseColor("#1A1E2C"))
        }
        col.addView(status)

        col.addView(label("Setup (upar se neeche, ek ek karke)"))
        col.addView(button("1. Overlay permission (aankh dikhane ke liye)") {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        })
        col.addView(button("2. Mic, Call, Contacts permission") {
            val p = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS
            )
            if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(p.toTypedArray(), 1)
        })
        col.addView(button("3. Accessibility ON karo (Atul)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(button("4. Notification access ON karo (Atul)") {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        })
        col.addView(button("5. Voice model download (~40 MB, ek baar)") { downloadModel() })

        col.addView(label("AI keys (free)"))
        groqKey = field("Groq API key (gsk_...)", Prefs.GROQ_KEY)
        gemKey = field("Gemini API key (AIza...)", Prefs.GEMINI_KEY)
        groqModel = field("Groq model", Prefs.GROQ_MODEL, Prefs.DEF_GROQ_MODEL)
        gemModel = field("Gemini model", Prefs.GEMINI_MODEL, Prefs.DEF_GEMINI_MODEL)
        col.addView(groqKey)
        col.addView(gemKey)
        col.addView(groqModel)
        col.addView(gemModel)
        col.addView(button("Keys save karo") {
            Prefs.put(this, Prefs.GROQ_KEY, groqKey.text.toString().trim())
            Prefs.put(this, Prefs.GEMINI_KEY, gemKey.text.toString().trim())
            Prefs.put(this, Prefs.GROQ_MODEL, groqModel.text.toString().trim())
            Prefs.put(this, Prefs.GEMINI_MODEL, gemModel.text.toString().trim())
            Toast.makeText(this, "Save ho gaya", Toast.LENGTH_SHORT).show()
        })

        col.addView(label("Chalao"))
        col.addView(button("▶  START ATUL") { startAtul() }.apply {
            setBackgroundColor(Color.parseColor("#1F8A5B"))
        })
        col.addView(button("■  STOP ATUL") {
            stopService(Intent(this, EyeOverlayService::class.java))
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()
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
            "Voice model: ${tick(VoskModel.ready(this))}"
        ).joinToString("\n")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun downloadModel() {
        if (VoskModel.ready(this)) {
            Toast.makeText(this, "Model pehle se hai", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Download shuru...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                var last = -1
                VoskModel.download(this) { p ->
                    if (p != last && p % 10 == 0) {
                        last = p
                        runOnUiThread { status.text = "Model download: $p%" }
                    }
                }
                runOnUiThread {
                    refresh()
                    Toast.makeText(this, "Model ready", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    refresh()
                    Toast.makeText(this, "Download error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun startAtul() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            !Settings.canDrawOverlays(this) -> toast("Pehle Overlay permission do")
            !mic -> toast("Pehle Mic permission do")
            !VoskModel.ready(this) -> toast("Pehle Voice model download karo")
            else -> {
                Prefs.put(this, Prefs.GROQ_KEY, groqKey.text.toString().trim())
                Prefs.put(this, Prefs.GEMINI_KEY, gemKey.text.toString().trim())
                Prefs.put(this, Prefs.GROQ_MODEL, groqModel.text.toString().trim())
                Prefs.put(this, Prefs.GEMINI_MODEL, gemModel.text.toString().trim())
                startForegroundService(Intent(this, EyeOverlayService::class.java))
                toast("Atul chalu. Screen par aankh dikhegi")
            }
        }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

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
        setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(8)
        layoutParams = lp
    }

    private fun field(hint: String, key: String, def: String = "") = EditText(this).apply {
        this.hint = hint
        setText(Prefs.get(this@MainActivity, key, def))
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#6B7390"))
        isSingleLine = true
    }
}
