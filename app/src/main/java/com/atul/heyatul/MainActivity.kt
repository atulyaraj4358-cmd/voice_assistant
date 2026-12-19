package com.atul.heyatul

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.random.Random
import kotlin.math.min

private class Perm(val name: String, val ok: () -> Boolean, val act: () -> Unit, val verb: String) {
    val states = mutableListOf<TextView>()
}

class MainActivity : AppCompatActivity() {

    private lateinit var pill: StatusPill
    private lateinit var titleView: GradientTextView
    private lateinit var ring: SetupRing
    private lateinit var core: AtlasCoreView
    private lateinit var reticle: ReticleView
    private lateinit var strip: TextView
    private lateinit var errCard: HudCard
    private lateinit var errHead: TextView
    private lateinit var errBody: TextView
    private lateinit var keyBox: EditText
    private lateinit var badge: TextView
    private lateinit var keysList: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var speaker: Speaker
    private lateinit var root: FrameLayout
    private lateinit var jarvis: FrameLayout
    private lateinit var jarvisHud: JarvisHudView
    private lateinit var jarvisCore: AtlasCoreView
    private lateinit var flash: View
    private lateinit var sheetHeader: TextView
    private lateinit var sheetBody: LinearLayout
    private var onboarding: FrameLayout? = null
    private var obCore: AtlasCoreView? = null

    private val perms = mutableListOf<Perm>()
    private val handler = Handler(Looper.getMainLooper())
    private val busListener: () -> Unit = { onBus() }
    private var ticking = false

    private val voiceChips = mutableListOf<HudButton>()
    private val sizeChips = mutableListOf<HudButton>()
    private val engineChips = mutableListOf<HudButton>()
    private val wakeChips = mutableListOf<HudButton>()
    private val musicChips = mutableListOf<HudButton>()
    private val voices = Speaker.Voice.values()
    private val sizes = listOf("S", "M", "L")
    private val engines = listOf("phone", "gemini")
    private val wakeModes = listOf("S", "N", "R")
    private val musicApps = listOf("Auto", "Echo", "Spotify", "YT Music")

    private var obStyle = "Casual"
    private var obTone = "Friendly"
    private var obMusic = "Auto"
    private lateinit var obName: EditText
    private lateinit var obKey: EditText

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) saveAvatar(uri)
    }

    // =====================================================================
    //  creation
    // =====================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        setupPerms()

        root = FrameLayout(this)
        root.addView(HudBackgroundView(this), FrameLayout.LayoutParams(-1, -1))
        root.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(buildDashboard())
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        root.addView(buildSheet(), FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        jarvis = buildJarvis()
        root.addView(jarvis, FrameLayout.LayoutParams(-1, -1))
        if (Prefs.get(this, Prefs.ONBOARDED) != "1") {
            val ob = buildOnboarding()
            onboarding = ob
            root.addView(ob, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (jarvis.visibility == View.VISIBLE) {
                    exitJarvis()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        renderKeys()
        refresh()
        onBus()
    }

    override fun onStart() {
        super.onStart()
        AtlasBus.listen(busListener)
    }

    override fun onStop() {
        AtlasBus.unlisten(busListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        ticking = true
        tick()
    }

    override fun onPause() {
        ticking = false
        super.onPause()
    }

    override fun onDestroy() {
        speaker.shutdown()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // =====================================================================
    //  helpers
    // =====================================================================

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun mono(t: String, sp: Float, color: Int = Hud.MUTED, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = sp
        setTextColor(color)
        typeface = Hud.mono(bold)
        letterSpacing = 0.06f
    }

    private fun head(t: String) = GradientTextView(this).apply {
        text = "▌ $t  " + "▬".repeat(16)
        maxLines = 1
        textSize = 12f
        typeface = Hud.mono(true)
        letterSpacing = 0.15f
        setTextColor(Color.WHITE)
        colors = intArrayOf(Hud.CYAN, Hud.BLUE)
        setPadding(dp(14), dp(20), 0, dp(4))
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }

    private fun btn(label: String, accent: Int = Hud.CYAN, onClick: () -> Unit): HudButton =
        HudButton(this, label, accent).apply {
            onTap(onClick)
            layoutParams = lp(8)
        }

    private fun mark(list: List<HudButton>, selected: Int) {
        list.forEachIndexed { i, b -> b.select(i == selected) }
    }

    private fun chips(labels: List<String>, out: MutableList<HudButton>, perRow: Int, onPick: (Int) -> Unit): LinearLayout {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp(6)
        }
        var current: LinearLayout? = null
        labels.forEachIndexed { i, t ->
            if (i % perRow == 0) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(r, LinearLayout.LayoutParams(-1, -2))
                current = r
            }
            val chip = HudButton(this, t, Hud.CYAN, 11f)
            chip.select(false)
            chip.onTap { onPick(i) }
            out.add(chip)
            current?.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        return grid
    }

    private fun inputCard(hintText: String, password: Boolean): Pair<HudCard, EditText> {
        val card = HudCard(this)
        card.lit = true
        val et = EditText(this).apply {
            this.hint = hintText
            setHintTextColor(Hud.MUTED)
            setTextColor(Hud.CYAN)
            typeface = Hud.mono()
            textSize = 13f
            setBackgroundColor(Color.TRANSPARENT)
            isSingleLine = true
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        }
        card.addView(et)
        card.layoutParams = lp(6)
        return Pair(card, et)
    }

    private fun toggle(label: String, hint: String, key: String, def: String = "on"): HudCard {
        val card = HudCard(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(mono(label.uppercase(), 12f, Hud.TEXT, true))
        texts.addView(mono(hint, 10f, Hud.MUTED))
        val state = GradientTextView(this).apply {
            textSize = 13f
            typeface = Hud.mono(true)
            setTextColor(Color.WHITE)
            setPadding(dp(10), 0, 0, 0)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(state)
        card.addView(row)
        fun render() {
            val on = Prefs.on(this, key, def)
            card.lit = on
            state.text = if (on) "ON" else "OFF"
            state.colors = if (on) intArrayOf(Hud.CYAN, Hud.GREEN) else intArrayOf(Hud.MUTED, Hud.MUTED)
        }
        card.isClickable = true
        card.setOnClickListener {
            card.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            Prefs.put(this, key, if (Prefs.on(this, key, def)) "off" else "on")
            render()
        }
        render()
        card.layoutParams = lp(8)
        return card
    }

    private fun sendToService(action: String) {
        if (!EyeOverlayService.running) {
            toast("Atlas is not running. Tap START ATLAS first.")
            return
        }
        startService(Intent(this, EyeOverlayService::class.java).setAction(action))
    }

    // =====================================================================
    //  permissions / setup rows
    // =====================================================================

    private fun setupPerms() {
        perms.add(Perm("Overlay", { Settings.canDrawOverlays(this) }, {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, "ALLOW"))
        perms.add(Perm("Microphone", { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }, {
            val p = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(p.toTypedArray(), 1)
        }, "ALLOW"))
        perms.add(Perm("Accessibility", { AtulAccessibilityService.instance != null }, {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, "ENABLE"))
        perms.add(Perm("Notification access", { NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName) }, {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }, "ENABLE"))
        perms.add(Perm("Voice model", { VoskModel.ready(this) }, { downloadModel() }, "DOWNLOAD"))
        perms.add(Perm("AI key", { KeyPool.all(this).isNotEmpty() }, {
            toast("Create or paste an API key in the AI KEYS section")
        }, "ADD KEY"))
    }

    private fun permCard(): HudCard {
        val card = HudCard(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (p in perms) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(mono(p.name.uppercase(), 12f, Hud.TEXT), LinearLayout.LayoutParams(0, -2, 1f))
            val st = TextView(this).apply {
                typeface = Hud.mono(true)
                textSize = 12f
                setPadding(dp(10), dp(5), dp(10), dp(5))
            }
            row.addView(st)
            p.states.add(st)
            col.addView(row)
        }
        card.addView(col)
        card.layoutParams = lp(6)
        return card
    }

    private fun refresh() {
        var done = 0
        for (p in perms) {
            val ok = p.ok()
            if (ok) done++
            for (st in p.states) {
                if (ok) {
                    st.text = "● ONLINE"
                    st.setTextColor(Hud.GREEN)
                    st.setOnClickListener(null)
                    st.isClickable = false
                } else {
                    st.text = "[ ${p.verb} ]"
                    st.setTextColor(Hud.GOLD)
                    st.setOnClickListener { p.act() }
                }
            }
        }
        ring.set(done, perms.size)
        val err = Prefs.get(this, "last_error")
        errCard.visibility = if (err.isBlank()) View.GONE else View.VISIBLE
        errBody.text = err
    }

    // =====================================================================
    //  dashboard
    // =====================================================================

    private fun buildDashboard(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(18), dp(12), dp(120))
        }

        // top HUD bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleView = GradientTextView(this)
        titleCol.addView(titleView.apply {
            text = "ATLAS"
            textSize = 30f
            typeface = Hud.mono(true)
            letterSpacing = 0.25f
            setTextColor(Color.WHITE)
            colors = intArrayOf(Hud.CYAN, Hud.BLUE, Hud.VIOLET)
        })
        titleCol.addView(mono("STARK-CLASS PERSONAL AI", 10f, Hud.CYAN))
        bar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        pill = StatusPill(this)
        rightCol.addView(pill)
        rightCol.addView(TextClock(this).apply {
            format24Hour = "HH:mm:ss"
            format12Hour = "HH:mm:ss"
            typeface = Hud.mono(true)
            textSize = 12f
            setTextColor(Hud.TEXT)
        })
        bar.addView(rightCol)
        ring = SetupRing(this)
        bar.addView(ring, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        col.addView(bar)

        // hero: reticle + core
        val hero = FrameLayout(this)
        reticle = ReticleView(this)
        hero.addView(reticle, FrameLayout.LayoutParams(-1, -1))
        core = AtlasCoreView(this)
        core.followBus = true
        hero.addView(core, FrameLayout.LayoutParams(-1, -1))
        col.addView(hero, LinearLayout.LayoutParams(-1, dp(400)).apply { topMargin = dp(6) })

        // wake orb + Jarvis mode
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val orb = HudOrb(this)
        orb.setOnClickListener {
            orb.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (EyeOverlayService.running) sendToService(EyeOverlayService.ACTION_WAKE) else startAtlas()
        }
        actions.addView(orb)
        val jb = HudButton(this, "ENTER JARVIS MODE", Hud.GOLD, 14f)
        jb.tv.colors = intArrayOf(Hud.GOLD, Hud.CYAN)
        jb.neon(true)
        jb.onTap { enterJarvis() }
        actions.addView(jb, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        col.addView(actions, lp(2))

        // telemetry strip
        val stripCard = HudCard(this)
        strip = mono("", 10f, Hud.CYAN)
        stripCard.addView(strip)
        stripCard.layoutParams = lp(6)
        col.addView(stripCard)

        // last AI error (collapsible)
        errCard = HudCard(this, Hud.GOLD)
        val errCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        errHead = mono("▼ LAST AI ERROR", 11f, Hud.GOLD, true)
        errBody = mono("", 10f, Hud.DANGER)
        errBody.visibility = View.GONE
        errHead.setOnClickListener {
            val open = errBody.visibility == View.GONE
            errBody.visibility = if (open) View.VISIBLE else View.GONE
            errHead.text = if (open) "▲ LAST AI ERROR" else "▼ LAST AI ERROR"
        }
        errCol.addView(errHead)
        errCol.addView(errBody)
        errCard.addView(errCol)
        errCard.layoutParams = lp(6)
        col.addView(errCard)

        // run controls
        col.addView(head("CONTROL"))
        col.addView(btn("START ATLAS", Hud.GREEN) { startAtlas() })
        col.addView(btn("STOP EVERYTHING", Hud.DANGER) { sendToService(EyeOverlayService.ACTION_STOP_ALL) })
        col.addView(btn("SHUT ATLAS DOWN", Hud.MUTED) { stopService(Intent(this, EyeOverlayService::class.java)) })

        // permissions
        col.addView(head("PERMISSIONS"))
        col.addView(permCard())
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Hud.CYAN)
        }
        col.addView(progress, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(18)
            rightMargin = dp(18)
        })

        // AI keys
        col.addView(head("AI KEYS"))
        col.addView(btn("CREATE FREE API KEY (GOOGLE AI STUDIO)", Hud.GREEN) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })
        val (keyCard, kb) = inputCard("Paste an API key (masked)", true)
        keyBox = kb
        col.addView(keyCard)
        badge = mono("", 11f, Hud.GREEN, true)
        badge.setPadding(dp(14), dp(4), 0, 0)
        col.addView(badge)
        keyBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = KeyPool.tokens(s?.toString() ?: "")
                badge.text = if (t.isEmpty()) "" else "Detected: " + t.joinToString(", ") { KeyPool.labelOf(it) ?: "Unknown" }
            }
        })
        col.addView(btn("ADD KEY") { toast(addKeysFrom(keyBox.text.toString())); keyBox.setText("") })
        col.addView(btn("TEST UPLINK") { testKeys() })
        keysList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp()
        }
        col.addView(keysList)

        // music brain
        col.addView(head("MUSIC BRAIN"))
        col.addView(chips(musicApps, musicChips, 4) { i ->
            Prefs.put(this, Prefs.MUSIC_APP, musicApps[i])
            mark(musicChips, i)
        })

        // modes
        col.addView(head("MODES"))
        col.addView(toggle("Busy mode", "Mutes wake word and spoken replies. Tap the avatar to talk.", "busy", "off"))
        col.addView(toggle("Voice unlock", "Wakes the screen and swipes up (swipe lock only).", "unlock", "on"))
        col.addView(toggle("Conversation mode", "Keeps listening after a reply. Say bye to sleep.", "convo"))
        col.addView(toggle("Agent mode", "Controls apps step by step. Asks before sending.", "agent"))
        col.addView(toggle("Auto skip YouTube ads", "Taps Skip the moment it appears.", "adskip"))
        col.addView(btn("CLEAR RECENTS", Hud.VIOLET) {
            toast("Clearing recent apps...")
            Thread {
                try {
                    runBlocking { CommandRouter(this@MainActivity).run(Action("clear_recents", JSONObject())) }
                } catch (e: Exception) {
                }
            }.start()
        })

        // wake word
        col.addView(head("WAKE SENSITIVITY"))
        col.addView(chips(listOf("STRICT", "NORMAL", "RELAXED"), wakeChips, 3) { i ->
            Prefs.put(this, Prefs.WAKE, wakeModes[i])
            mark(wakeChips, i)
        })
        col.addView(mono("Strict ignores videos, music and other voices. Choose Normal if Atlas misses \"Hey Atlas\".", 10f).apply {
            setPadding(dp(14), 0, dp(14), 0)
        })

        // avatar
        col.addView(head("AVATAR"))
        col.addView(chips(listOf("SMALL", "MEDIUM", "LARGE"), sizeChips, 3) { i ->
            Prefs.put(this, Prefs.SIZE, sizes[i])
            mark(sizeChips, i)
            toast("Restart Atlas to apply the new size")
        })
        col.addView(btn("USE MY OWN PHOTO AS AVATAR") { pickImage.launch("image/*") })
        col.addView(btn("USE THE ATLAS CORE (REMOVE PHOTO)") {
            File(filesDir, Prefs.AVATAR_FILE).delete()
            toast("Removed. Restart Atlas to apply.")
        })

        // voice
        col.addView(head("VOICE"))
        col.addView(chips(voices.map { it.label.uppercase() }, voiceChips, 2) { i ->
            Prefs.put(this, Prefs.VOICE, voices[i].name)
            mark(voiceChips, i)
        })
        if (KeyPool.gemini(this).isNotEmpty()) {
            col.addView(chips(listOf("PHONE VOICE", "GEMINI VOICE"), engineChips, 2) { i ->
                Prefs.put(this, Prefs.ENGINE, engines[i])
                mark(engineChips, i)
            })
        }
        col.addView(btn("NEXT PHONE VOICE (TAP TO HEAR)") {
            val n = speaker.nextPhoneVoice()
            AtlasBus.set(AvatarState.SPEAKING)
            speaker.speak("Hi, this is how I sound. Do you like it?") { AtlasBus.set(AvatarState.IDLE) }
            toast(if (n.isEmpty()) "No other phone voice found" else "Voice: $n")
        })
        col.addView(btn("TEST VOICE") {
            AtlasBus.set(AvatarState.SPEAKING)
            speaker.speak("Hello, I am Atlas. How can I help you?") { AtlasBus.set(AvatarState.IDLE) }
        })

        // examples
        col.addView(head("TRY SAYING"))
        val help = HudCard(this)
        help.addView(mono(
            "\"Open YouTube and play lo-fi music\"\n\"Message Rahul on Instagram: hello\"\n" +
                "\"Play Arijit Singh\"  (uses your music app)\n\"Read my new messages\"\n" +
                "\"Set an alarm for 6 am\"\n\"Clear my recent apps\"\n\"Stop\"  (stops everything instantly)",
            11f
        ).apply { setLineSpacing(0f, 1.3f) })
        help.layoutParams = lp(6)
        col.addView(help)

        // about
        col.addView(head("ABOUT"))
        val about = HudCard(this)
        val aboutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        aboutRow.addView(ImageView(this).apply {
            setImageBitmap(roundedBitmap(R.drawable.atulya, dp(14).toFloat()))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(60), dp(80)))
        val aboutText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        aboutText.addView(mono("ATLAS  •  v1.4", 13f, Hud.TEXT, true))
        aboutText.addView(mono("STARK-CLASS PERSONAL AI", 10f, Hud.CYAN))
        aboutText.addView(mono("Atulya – The Founder", 9f, Hud.alpha(Hud.TEXT, 120)).apply { setPadding(0, dp(6), 0, 0) })
        aboutRow.addView(aboutText)
        about.addView(aboutRow)
        about.layoutParams = lp(6)
        col.addView(about)

        // restore chip selections
        mark(sizeChips, max(0, sizes.indexOf(Prefs.get(this, Prefs.SIZE, "M"))))
        mark(wakeChips, max(0, wakeModes.indexOf(Prefs.get(this, Prefs.WAKE, "N"))))
        mark(musicChips, max(0, musicApps.indexOf(Prefs.get(this, Prefs.MUSIC_APP, "Auto"))))
        mark(voiceChips, max(0, voices.indexOfFirst { it.name == Prefs.get(this, Prefs.VOICE, Speaker.Voice.SWEET.name) }))
        mark(engineChips, max(0, engines.indexOf(Prefs.get(this, Prefs.ENGINE, "phone"))))

        // entrance
        for (i in 0 until col.childCount) {
            val v = col.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(24).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 25L).setDuration(350).start()
        }
        return col
    }

    // =====================================================================
    //  transcript sheet
    // =====================================================================

    private fun buildSheet(): View {
        val card = HudCard(this, Hud.VIOLET)
        card.setPadding(dp(10), dp(8), dp(10), dp(8))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sheetHeader = mono("▲ TRANSCRIPT", 11f, Hud.TEXT, true)
        top.addView(sheetHeader, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(mono("Atulya – The Founder", 8f, Hud.alpha(Hud.TEXT, 100)))
        sheetBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        top.setOnClickListener {
            val open = sheetBody.visibility == View.GONE
            sheetBody.visibility = if (open) View.VISIBLE else View.GONE
            onBus()
        }
        col.addView(top)
        col.addView(sheetBody)
        card.addView(col)
        return card
    }

    private fun bubble(kind: Int, text: String): View {
        val tv = TextView(this).apply {
            typeface = Hud.mono()
            textSize = 11f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            this.text = when (kind) {
                0 -> "YOU  $text"
                1 -> "ATLAS  $text"
                else -> "› $text"
            }
            setTextColor(if (kind == 2) Hud.MUTED else Hud.TEXT)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(
                    when (kind) {
                        0 -> Hud.alpha(Hud.CYAN, 38)
                        1 -> Hud.alpha(Hud.VIOLET, 70)
                        else -> Color.TRANSPARENT
                    }
                )
            }
        }
        tv.layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(3)
            gravity = if (kind == 0) Gravity.END else Gravity.START
        }
        return tv
    }

    private fun onBus() {
        val s = AtlasBus.state
        pill.set(
            s.name,
            when (s) {
                AvatarState.IDLE -> Hud.CYAN
                AvatarState.LISTENING -> Hud.GREEN
                AvatarState.THINKING -> Hud.GOLD
                AvatarState.SPEAKING -> Hud.MAGENTA
            }
        )
        val last = AtlasBus.recent(1).firstOrNull()
        sheetHeader.text = (if (sheetBody.visibility == View.VISIBLE) "▼ TRANSCRIPT" else "▲ TRANSCRIPT") +
            (if (last != null && sheetBody.visibility != View.VISIBLE) "  •  ${last.text.take(34)}" else "")
        if (sheetBody.visibility == View.VISIBLE) {
            sheetBody.removeAllViews()
            for (l in AtlasBus.recent(8)) sheetBody.addView(bubble(l.kind, l.text))
        }
    }

    // =====================================================================
    //  telemetry
    // =====================================================================

    private fun battery(): Int {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val l = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val s = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (l < 0) -1 else l * 100 / max(1, s)
    }

    private fun network(): String {
        return try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val cap = cm.getNetworkCapabilities(cm.activeNetwork ?: return "OFFLINE") ?: return "OFFLINE"
            when {
                cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
                else -> "ONLINE"
            }
        } catch (e: Exception) {
            "N/A"
        }
    }

    private fun activeApp(): String {
        val pkg = AtulAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString() ?: return "--"
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg.substringAfterLast('.')
        }
    }

    private fun modelLabel(): String {
        val first = KeyPool.ordered(this).firstOrNull()
        val prov = if (AiClient.lastProvider.isNotEmpty()) AiClient.lastProvider else first?.provider?.label ?: "NONE"
        val model = if (AiClient.lastModel.isNotEmpty()) AiClient.lastModel else first?.provider?.model ?: "--"
        return "MODEL: ${prov.uppercase()} • ${model.uppercase().take(26)}"
    }

    private fun tick() {
        if (!ticking) return
        val bat = battery()
        val net = network()
        val app = activeApp()
        val lat = if (AiClient.lastMs > 0) "${AiClient.lastMs}ms" else "--"
        strip.text = "BAT ${if (bat >= 0) "$bat%" else "--"}  •  NET $net  •  APP ${app.take(14)}  •  LAT $lat\nHEARD ${if (AtlasBus.heard.isEmpty()) "--" else AtlasBus.heard}"
        if (Random.nextInt(6) == 0) {
            titleView.alpha = 0.6f
            handler.postDelayed({ titleView.alpha = 1f }, 80)
        }
        reticle.model = modelLabel()
        reticle.invalidate()
        refresh()
        if (jarvis.visibility == View.VISIBLE) {
            val on = { k: String, d: String -> if (Prefs.on(this, k, d)) "ON" else "OFF" }
            jarvisHud.left = arrayOf(
                "BATTERY    ${if (bat >= 0) "$bat%" else "--"}",
                "NETWORK    $net",
                "ACTIVE APP ${app.take(16)}",
                "CORE STATE ${AtlasBus.state.name}",
                "AGENT BUS  ${if (Prefs.on(this, "agent")) "ARMED" else "OFF"}",
                "CONVO      ${on("convo", "on")}"
            )
            jarvisHud.right = arrayOf(
                "PROVIDER   ${(if (AiClient.lastProvider.isNotEmpty()) AiClient.lastProvider else "--").uppercase()}",
                "MODEL      ${(if (AiClient.lastModel.isNotEmpty()) AiClient.lastModel else "--").take(18).uppercase()}",
                "LATENCY    $lat",
                "BUSY       ${on("busy", "off")}",
                "MUSIC      ${Prefs.get(this, Prefs.MUSIC_APP, "Auto").uppercase()}",
                "UNLOCK     ${on("unlock", "on")}"
            )
            jarvisHud.ticker = AtlasBus.recent(1).firstOrNull()?.text ?: "ATLAS ONLINE • AWAITING COMMAND"
        }
        handler.postDelayed({ tick() }, 1000)
    }

    // =====================================================================
    //  Jarvis mode
    // =====================================================================

    private fun buildJarvis(): FrameLayout {
        val f = FrameLayout(this)
        f.visibility = View.GONE
        f.setBackgroundColor(Hud.BG)
        f.addView(HudBackgroundView(this), FrameLayout.LayoutParams(-1, -1))
        jarvisHud = JarvisHudView(this)
        jarvisHud.onExit = { exitJarvis() }
        f.addView(jarvisHud, FrameLayout.LayoutParams(-1, -1))
        jarvisCore = AtlasCoreView(this)
        jarvisCore.followBus = true
        f.addView(jarvisCore, FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER))
        f.addView(HudButton(this, "EXIT JARVIS", Hud.CYAN, 11f).apply { onTap { exitJarvis() } },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(14), dp(14), 0) })
        f.addView(mono("DOUBLE-TAP OR BACK TO EXIT", 9f, Hud.alpha(Hud.TEXT, 110)),
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(18) })
        flash = View(this)
        flash.setBackgroundColor(Color.WHITE)
        flash.alpha = 0f
        flash.isClickable = false
        f.addView(flash, FrameLayout.LayoutParams(-1, -1))
        return f
    }

    private fun immersive(on: Boolean) {
        val ctl = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctl.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun enterJarvis() {
        immersive(true)
        jarvis.visibility = View.VISIBLE
        jarvis.alpha = 0f
        jarvis.scaleX = 1.3f
        jarvis.scaleY = 1.3f
        flash.alpha = 0.9f
        jarvis.post {
            val s = (min(jarvis.width, jarvis.height) * 0.62f).toInt()
            val p = jarvisCore.layoutParams as FrameLayout.LayoutParams
            p.width = s
            p.height = s
            p.gravity = Gravity.CENTER
            jarvisCore.layoutParams = p
        }
        jarvis.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(450).start()
        flash.animate().alpha(0f).setDuration(500).start()
        tick()
    }

    private fun exitJarvis() {
        jarvis.animate().alpha(0f).scaleX(1.15f).scaleY(1.15f).setDuration(300).withEndAction {
            jarvis.visibility = View.GONE
            immersive(false)
        }.start()
    }

    // =====================================================================
    //  onboarding
    // =====================================================================

    private fun typewriter(tv: TextView, lines: List<String>, onDone: () -> Unit) {
        val sb = StringBuilder()
        var li = 0
        var ci = 0
        val r = object : Runnable {
            override fun run() {
                if (li >= lines.size) {
                    onDone()
                    return
                }
                val line = lines[li]
                if (ci < line.length) {
                    sb.append(line[ci])
                    ci++
                    tv.text = sb.toString() + "█"
                    handler.postDelayed(this, 16)
                } else {
                    sb.append('\n')
                    li++
                    ci = 0
                    tv.text = sb.toString()
                    handler.postDelayed(this, 140)
                }
            }
        }
        handler.post(r)
    }

    private fun buildOnboarding(): FrameLayout {
        val ov = FrameLayout(this)
        ov.setBackgroundColor(Hud.BG)
        ov.isClickable = true
        ov.addView(HudBackgroundView(this), FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(24), dp(14), dp(24))
        }
        val core = AtlasCoreView(this)
        core.thinking()
        obCore = core
        col.addView(core, LinearLayout.LayoutParams(-1, dp(220)))
        val log = mono("", 11f, Hud.CYAN)
        log.setPadding(dp(8), dp(6), dp(8), dp(6))
        col.addView(log)

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0f
            visibility = View.INVISIBLE
        }
        form.addView(head("OPERATOR PROFILE"))
        val (nameCard, nameEt) = inputCard("Your name", false)
        obName = nameEt
        form.addView(nameCard)
        form.addView(mono("SIGN-OFF STYLE FOR MESSAGES", 10f).apply { setPadding(dp(14), dp(10), 0, 0) })
        val st = mutableListOf<HudButton>()
        val styles = listOf("Casual", "Formal", "Short")
        form.addView(chips(styles, st, 3) { i -> obStyle = styles[i]; mark(st, i) })
        mark(st, 0)
        form.addView(mono("PREFERRED TONE", 10f).apply { setPadding(dp(14), dp(10), 0, 0) })
        val tn = mutableListOf<HudButton>()
        val tones = listOf("Friendly", "Professional", "Playful")
        form.addView(chips(tones, tn, 3) { i -> obTone = tones[i]; mark(tn, i) })
        mark(tn, 0)
        form.addView(mono("MUSIC APP", 10f).apply { setPadding(dp(14), dp(10), 0, 0) })
        val mu = mutableListOf<HudButton>()
        form.addView(chips(musicApps, mu, 4) { i -> obMusic = musicApps[i]; mark(mu, i) })
        mark(mu, 0)

        form.addView(head("SYSTEM CHECK"))
        form.addView(permCard())

        form.addView(head("AI UPLINK"))
        form.addView(btn("CREATE FREE API KEY (GOOGLE AI STUDIO)", Hud.GREEN) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })
        val (keyCard, keyEt) = inputCard("Paste an API key (masked)", true)
        obKey = keyEt
        form.addView(keyCard)
        val obBadge = mono("", 11f, Hud.GREEN, true)
        obBadge.setPadding(dp(14), dp(4), 0, 0)
        form.addView(obBadge)
        obKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = KeyPool.tokens(s?.toString() ?: "")
                obBadge.text = if (t.isEmpty()) "" else "Detected: " + t.joinToString(", ") { KeyPool.labelOf(it) ?: "Unknown" }
            }
        })
        form.addView(btn("TEST UPLINK") {
            if (obKey.text.isNotBlank()) {
                toast(addKeysFrom(obKey.text.toString()))
                obKey.setText("")
            }
            testKeys()
        })

        val go = HudButton(this, "ACTIVATE ATLAS", Hud.GOLD, 15f)
        go.tv.colors = intArrayOf(Hud.GOLD, Hud.CYAN)
        go.neon(true)
        go.layoutParams = lp(18)
        go.onTap {
            if (obKey.text.isNotBlank()) addKeysFrom(obKey.text.toString())
            Prefs.put(this, Prefs.USER_NAME, obName.text.toString().trim())
            Prefs.put(this, Prefs.USER_PROFILE, obStyle)
            Prefs.put(this, Prefs.REPLY_TONE, obTone)
            Prefs.put(this, Prefs.MUSIC_APP, obMusic)
            Prefs.put(this, Prefs.ONBOARDED, "1")
            mark(musicChips, max(0, musicApps.indexOf(obMusic)))
            obCore?.thinking()
            flash.alpha = 0f
            ov.animate().alpha(0f).setStartDelay(900).setDuration(500).withEndAction {
                root.removeView(ov)
                onboarding = null
            }.start()
        }
        form.addView(go)
        col.addView(form)
        col.addView(mono("Atulya – The Founder", 9f, Hud.alpha(Hud.TEXT, 120)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })
        ov.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col) }, FrameLayout.LayoutParams(-1, -1))

        typewriter(
            log,
            listOf(
                "INITIALIZING ATLAS CORE...",
                "LOADING NEURAL LATTICE ........ OK",
                "CALIBRATING VOICE UPLINK ...... OK",
                "HANDSHAKE WITH AI NODE ........ STANDBY",
                "ALL SYSTEMS NOMINAL."
            )
        ) {
            core.sleep()
            form.visibility = View.VISIBLE
            form.animate().alpha(1f).setDuration(500).start()
        }
        return ov
    }

    // =====================================================================
    //  keys, model, avatar
    // =====================================================================

    private fun addKeysFrom(text: String): String {
        val found = KeyPool.tokens(text)
        if (found.isEmpty()) return "Paste a key first"
        val current = KeyPool.tokens(Prefs.get(this, Prefs.KEYS)).toMutableList()
        var added = 0
        var unknown = 0
        for (k in found) {
            if (KeyPool.labelOf(k) == null) {
                unknown++
                continue
            }
            if (k !in current) {
                current.add(k)
                added++
            }
        }
        Prefs.put(this, Prefs.KEYS, current.joinToString("\n"))
        Prefs.put(this, "last_error", "")
        renderKeys()
        refresh()
        return when {
            added > 0 -> "Added $added key(s). " + KeyPool.summary(this)
            unknown > 0 -> "Unrecognised key format"
            else -> "That key is already added"
        }
    }

    private fun removeKey(k: String) {
        val left = KeyPool.tokens(Prefs.get(this, Prefs.KEYS)).filter { it != k }
        Prefs.put(this, Prefs.KEYS, left.joinToString("\n"))
        renderKeys()
        refresh()
    }

    private fun renderKeys() {
        keysList.removeAllViews()
        val mine = KeyPool.tokens(Prefs.get(this, Prefs.KEYS))
        val shared = KeyPool.tokens(Secrets.RAW).any { KeyPool.detect(it) != null }
        if (shared) {
            keysList.addView(mono(
                "Shared free key: ${Usage.left(this)} requests left today. Add your own key so you never run out.", 10f
            ).apply { setPadding(dp(14), dp(4), dp(14), dp(4)) })
        }
        if (mine.isEmpty() && !shared) {
            keysList.addView(mono("No keys yet. Tap CREATE FREE API KEY above.", 10f).apply { setPadding(dp(14), dp(4), 0, 0) })
        }
        for (k in mine) keysList.addView(keyRow(k) { removeKey(k) })
    }

    private fun keyRow(k: String, onRemove: () -> Unit): View {
        val card = HudCard(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(mono((KeyPool.labelOf(k) ?: "Unknown").uppercase(), 12f, Hud.TEXT, true))
        row.addView(
            mono(if (k.length > 12) k.take(4) + "••••" + k.takeLast(3) else "••••", 11f).apply { setPadding(dp(10), 0, 0, 0) },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        row.addView(mono("[ REMOVE ]", 11f, Hud.DANGER, true).apply {
            setPadding(dp(8), dp(6), dp(2), dp(6))
            setOnClickListener { onRemove() }
        })
        card.addView(row)
        card.layoutParams = lp(6)
        return card
    }

    private fun testKeys() {
        toast("Testing uplink...")
        Thread {
            val msg = try {
                val p = AiClient(this).plan("Say hello in one short sentence")
                "UPLINK OK • ${AiClient.lastProvider} • ${AiClient.lastMs}ms • " + p.say.take(60)
            } catch (e: Exception) {
                Prefs.put(this, "last_error", e.message ?: "error")
                "UPLINK ERROR: " + (e.message ?: "unknown")
            }
            runOnUiThread {
                refresh()
                toast(msg)
            }
        }.start()
    }

    private fun downloadModel() {
        if (VoskModel.ready(this)) {
            toast("Voice model is already downloaded")
            return
        }
        progress.progress = 0
        progress.visibility = View.VISIBLE
        toast("Downloading voice model...")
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
            !mic -> toast("Give the Microphone permission first")
            !VoskModel.ready(this) -> toast("Download the voice model first")
            KeyPool.all(this).isEmpty() -> toast("Add an AI key first")
            else -> {
                startForegroundService(Intent(this, EyeOverlayService::class.java))
                toast("Atlas is online. Say \"Hey Atlas\".")
            }
        }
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
                runOnUiThread { toast("Photo saved. Restart Atlas to use it.") }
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
        val r = radius * src.width / dp(60).toFloat()
        path.addRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), r, r, Path.Direction.CW)
        c.clipPath(path)
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }
}
