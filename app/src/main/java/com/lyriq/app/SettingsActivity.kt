package com.lyriq.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * Black, minimal settings page. A live preview at the top loops a demo song through the
 * real renderer, so every change is visible the moment you make it.
 */
class SettingsActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var preview: StageView
    private var t0 = 0L

    private val tfReg by lazy { font(420) }
    private val tfMed by lazy { font(560) }
    private val tfBold by lazy { font(800) }

    private val cText = Color.WHITE
    private val cSub = 0xFF6F6F6F.toInt()
    private val cVal = 0xFFB4B4B4.toInt()
    private val cLine = 0xFF2C2C2C.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(K.PREFS, MODE_PRIVATE)
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        }
        build()
    }

    override fun onResume() {
        super.onResume()
        preview.applyConfig(Cfg(prefs))
        Updater.resume(this)
    }

    // ------------------------------------------------------------------ page

    private fun build() {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val screenW = resources.displayMetrics.widthPixels

        preview = StageView(this).apply {
            interactive = false
            setAccess(true)
            setTrack(Track("Your song", "Lyriq preview", "", Demo.total))
            setPlaying(true)
            setLyrics(Demo.lyrics, false)
        }
        t0 = SystemClock.uptimeMillis()
        preview.timeProvider = { (SystemClock.uptimeMillis() - t0) % Demo.total + preview.leadMs }

        val card = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.BLACK); cornerRadius = dp(18f); setStroke(dp(1f).toInt(), cLine)
            }
            clipToOutline = true
            addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(label("PREVIEW", 10.5f, 0xFF4A4A4A.toInt(), tfMed, 0.22f), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                leftMargin = dp(14f).toInt(); topMargin = dp(12f).toInt()
            })
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18f).toInt(), 0, dp(16f).toInt())
            val back = label("‹", 34f, cText, tfReg).apply {
                setPadding(dp(4f).toInt(), 0, dp(16f).toInt(), dp(4f).toInt())
                setOnClickListener { finish() }
            }
            addView(back)
            addView(label("Settings", 28f, cText, tfBold, -0.02f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(updatePill())
        }

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(40f).toInt())
        }
        fill(list)
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(list, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        val pad = dp(20f).toInt()
        val root: LinearLayout
        if (land) {
            val colW = (screenW - pad * 3) / 2
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(header)
                addView(card, LinearLayout.LayoutParams(MATCH_PARENT, (colW / 2.15f).toInt()))
                addView(label("Changes show up here instantly.", 12.5f, cSub, tfReg).apply {
                    setPadding(dp(4f).toInt(), dp(12f).toInt(), 0, 0)
                })
            }
            root = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(pad, 0, pad, 0)
                addView(left, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { rightMargin = pad })
                addView(scroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            }
            scroll.setPadding(0, dp(12f).toInt(), 0, 0)
            scroll.clipToPadding = false
        } else {
            root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, 0, pad, 0)
                addView(header)
                addView(card, LinearLayout.LayoutParams(MATCH_PARENT, ((screenW - pad * 2) / 2.15f).toInt()))
                addView(View(this@SettingsActivity), LinearLayout.LayoutParams(MATCH_PARENT, dp(8f).toInt()))
                addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        }
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)
    }

    private fun fill(l: LinearLayout) {
        section(l, "Style")
        choice(l, "Lyrics style", null, listOf("Kinetic", "Classic"),
            { if (prefs.getBoolean(K.REEL, true)) 0 else 1 }, { put(K.REEL, it == 0) })
        l.addView(label("Kinetic scenes (each phrase picks the next one on)", 13f, cSub, tfReg).apply {
            setPadding(0, dp(14f).toInt(), 0, dp(2f).toInt())
        })
        val scenes = listOf(
            Triple(0, "Slam", "words crash in big and settle"),
            Triple(2, "Tilt", "slides in along a slanted line"),
            Triple(1, "Flash", "one giant word at a time"),
            Triple(4, "Cascade", "words drop from above and land"),
            Triple(3, "Vertical", "hero word stands sideways (landscape)"),
            Triple(5, "Spin zoom", "words fly in from far away"),
            Triple(6, "Typewriter", "letters typed out behind a cursor"),
            Triple(7, "Split-flap", "letters flip into place like a station board"),
            Triple(8, "Orbit", "words spiral in and out"),
        )
        for ((id, name, sub) in scenes) {
            toggle(l, name, sub, { prefs.getBoolean(K.scene(id), true) }) { on ->
                if (!on && (0 until K.SCENE_COUNT).count { prefs.getBoolean(K.scene(it), true) } <= 1) {
                    Toast.makeText(this, "Keep at least one scene on", Toast.LENGTH_SHORT).show()
                    false
                } else { put(K.scene(id), on); true }
            }
        }

        section(l, "Motion")
        slider(l, "Bounce", "how much words overshoot and wobble", 0, 100, 5, int(K.BOUNCE, 25),
            { put(K.BOUNCE, it) }) { if (it == 0) "none" else "$it" }
        slider(l, "Speed", "how fast words fly in", 50, 200, 10, int(K.SPEED, 100), { put(K.SPEED, it) }) { "$it%" }
        slider(l, "Motion amount", "rotation, skew and travel distance", 0, 150, 10, int(K.MOTION, 100),
            { put(K.MOTION, it) }) { if (it == 0) "still" else "$it%" }
        slider(l, "Exit time", "how long a finished phrase takes to leave", 150, 900, 50, int(K.EXIT, 380),
            { put(K.EXIT, it) }) { "$it ms" }
        toggle(l, "Breathing", "settled words float gently", bool(K.BREATHE, true)) { put(K.BREATHE, it); true }
        toggle(l, "Camera push-in", "slow zoom while a phrase is on screen", bool(K.DRIFT, true)) { put(K.DRIFT, it); true }

        section(l, "Text")
        fontPicker(l, "Lyrics font", "swipe for more", false, { prefs.getString(K.FONT, null) ?: "inter" }) {
            prefs.edit().putString(K.FONT, it).apply()
        }
        fontPicker(l, "Big-word font", "mix a second font for the highlighted word", true,
            { prefs.getString(K.HERO_FONT, null) ?: "" }) { prefs.edit().putString(K.HERO_FONT, it).apply() }
        slider(l, "Text size", null, 70, 140, 5, int(K.TEXT_SIZE, 100), { put(K.TEXT_SIZE, it) }) { "$it%" }
        slider(l, "Weight", "thickness of the main words", 400, 900, 20, int(K.WEIGHT, 780),
            { put(K.WEIGHT, it) }) { weightName(it) }
        slider(l, "Letter spacing", null, -5, 10, 1, int(K.TRACKING, 0), { put(K.TRACKING, it) }) {
            when { it == 0 -> "normal"; it > 0 -> "+$it"; else -> "$it" }
        }
        slider(l, "Album colour", "how much the cover's colour tints the big word", 0, 100, 5, int(K.TINT, 30),
            { put(K.TINT, it) }) { if (it == 0) "white" else "$it%" }
        slider(l, "Fade sung words", "how far earlier words step back", 0, 90, 5, int(K.DIM, 50),
            { put(K.DIM, it) }) { if (it == 0) "off" else "$it%" }
        slider(l, "Brightness", null, 30, 100, 5, int(K.BRIGHT, 100), { put(K.BRIGHT, it) }) { "$it%" }
        slider(l, "Album glow", "a dim wash of the cover's colour behind the words", 0, 40, 2, int(K.BACKDROP, 14),
            { put(K.BACKDROP, it) }) { if (it == 0) "pure black" else "$it%" }
        toggle(l, "Hinglish", "show Hindi (Devanagari) lyrics in Roman letters: दिल → dil", bool(K.HINGLISH, false)) {
            put(K.HINGLISH, it); true
        }
        toggle(l, "Glow on held notes", null, bool(K.GLOW, true)) { put(K.GLOW, it); true }
        toggle(l, "Letter wave on held notes", null, bool(K.WAVE, true)) { put(K.WAVE, it); true }
        toggle(l, "Small words in caps", "the, and, you… as light tracked capitals", bool(K.CAPS, true)) { put(K.CAPS, it); true }
        toggle(l, "Show next line", "faint preview at the bottom", bool(K.NEXT, true)) { put(K.NEXT, it); true }
        toggle(l, "Song title intro", "title shown before the first line", bool(K.INTRO, true)) { put(K.INTRO, it); true }

        section(l, "Timing")
        slider(l, "Animation lead", "lyrics run this far ahead so each animation lands on the beat",
            0, 1000, 50, int(K.LEAD, 500), { put(K.LEAD, it) }) { "$it ms" }
        val dev = Output.current(this)
        val perDev = prefs.getBoolean(K.PER_DEVICE, true)
        slider(l, if (perDev) "Sync offset  \u00B7  ${dev.name}" else "Sync offset",
            "nudge if lyrics run early or late (Bluetooth lag)", -5000, 5000, 50,
            { Offsets.get(prefs, dev).toInt() }, { Offsets.set(prefs, dev, it.toLong()) }) {
            String.format(Locale.US, "%+.2f s", it / 1000f)
        }
        toggle(l, "Separate sync per speaker", "each Bluetooth speaker or headphone remembers its own offset and switches automatically",
            bool(K.PER_DEVICE, true)) { put(K.PER_DEVICE, it); recreate(); true }
        if (perDev) {
            val saved = Offsets.saved(prefs)
            if (saved.isNotEmpty()) {
                l.addView(label(saved.joinToString("\n") { (n, v) -> n + "   " + String.format(Locale.US, "%+.2f s", v / 1000f) },
                    13f, cVal, tfReg).apply { setPadding(0, dp(10f).toInt(), 0, 0); setLineSpacing(dp(4f), 1f) })
                button(l, "Forget speaker offsets", "every speaker goes back to the default offset") {
                    Offsets.forget(prefs); changed(); recreate()
                }
            }
        }

        section(l, "Screen")
        choice(l, "Orientation", null, listOf("Auto", "Landscape", "Portrait"), int(K.ORIENT, 0)) { put(K.ORIENT, it) }
        toggle(l, "Keep screen on", "while Lyriq is open", bool(K.KEEP_ON, true)) { put(K.KEEP_ON, it); true }
        choice(l, "Idle clock", null, listOf("System", "12-hour", "24-hour"), int(K.CLOCK, 0)) { put(K.CLOCK, it) }
        toggle(l, "Show date", "under the idle clock", bool(K.DATE, true)) { put(K.DATE, it); true }
        toggle(l, "Swipe to skip", "swipe left for the next song, right for the previous one", bool(K.SWIPE, true)) { put(K.SWIPE, it); true }
        toggle(l, "Lyrics on your TV", "mirror the lyrics to an HDMI or wireless (Miracast) screen when one is connected",
            bool(K.TV, true)) { put(K.TV, it); true }

        section(l, "Screen saver")
        l.addView(label("When your phone is charging and idle, Lyriq can take over as the screen saver: lyrics if music is playing, " +
            "the drifting clock if not.", 13f, cSub, tfReg).apply { setPadding(0, dp(10f).toInt(), 0, 0); setLineSpacing(dp(3f), 1f) })
        button(l, "Set Lyriq as screen saver", "Screen saver \u2192 Current screen saver \u2192 Lyriq, then pick \u201CWhile charging\u201D") {
            try { startActivity(android.content.Intent(android.provider.Settings.ACTION_DREAM_SETTINGS)) } catch (e: Exception) {
                Toast.makeText(this, "This device doesn't have screen saver settings", Toast.LENGTH_LONG).show()
            }
        }

        section(l, "Listening history")
        toggle(l, "Keep a listening history", "songs you play, with their lyrics saved for offline reading", bool(K.HISTORY, true)) {
            put(K.HISTORY, it); true
        }
        button(l, "Open history", "${History.all(this).size} songs  \u00B7  also from the lyrics screen: tap \u2192 history") {
            startActivity(android.content.Intent(this, HistoryActivity::class.java))
        }

        section(l, "Home-screen widget")
        toggle(l, "Highlight each word", "words light up as they're sung (off = whole line)", bool(K.W_WORDS, true)) { put(K.W_WORDS, it); true }
        toggle(l, "Show song title", "small title line above the lyrics", bool(K.W_TITLE, true)) { put(K.W_TITLE, it); true }
        slider(l, "Background", "how dark the widget's backdrop is", 0, 100, 5, int(K.W_BG, 82), { put(K.W_BG, it) }) {
            if (it == 0) "clear" else "$it%"
        }
        val awm = getSystemService(AppWidgetManager::class.java)
        if (awm != null && awm.isRequestPinAppWidgetSupported) {
            button(l, "Add widget to home screen", "or long-press your home screen → Widgets → Lyriq") {
                awm.requestPinAppWidget(ComponentName(this, LyricsWidget::class.java), null, null)
            }
        } else l.addView(label("Long-press your home screen → Widgets → Lyriq", 12.5f, cSub, tfReg).apply {
            setPadding(0, dp(12f).toInt(), 0, 0)
        })

        section(l, "Lyrics sources")
        toggle(l, "Musixmatch", "word sync, biggest catalogue", bool(K.SRC_MXM, true)) { put(K.SRC_MXM, it); true }
        toggle(l, "LRCLIB", "open database, word and line sync", bool(K.SRC_LRCLIB, true)) { put(K.SRC_LRCLIB, it); true }
        toggle(l, "NetEase", "great for Asian and lots of Indian music", bool(K.SRC_NETEASE, true)) { put(K.SRC_NETEASE, it); true }
        button(l, "Clear saved lyrics", "fetch everything fresh next time") {
            LyricsRepo.clearCache(this)
            Toast.makeText(this, "Saved lyrics cleared", Toast.LENGTH_SHORT).show()
        }

        section(l, "Updates")
        toggle(l, "Check for updates automatically", "looks for a new release when you open Lyriq (at most every 30 minutes)",
            bool(K.UPDATE_AUTO, true)) { put(K.UPDATE_AUTO, it); true }
        button(l, "Check for updates now", "you're on ${Updater.currentVersion(this)}  ·  releases come from github.com/${Updater.REPO}") {
            Updater.check(this, manual = true)
        }

        section(l, "")
        button(l, "Reset everything to defaults", null) {
            val e = prefs.edit()
            K.ALL.forEach { e.remove(it) }
            e.apply()
            Offsets.forget(prefs)
            WidgetEngine.get(this).kick(true)
            Toast.makeText(this, "Back to defaults", Toast.LENGTH_SHORT).show()
            recreate()
        }
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }
        l.addView(label("Lyriq $ver  ·  tap the lyrics screen, then the gear icon, to come back here", 12f, 0xFF4A4A4A.toInt(), tfReg).apply {
            setPadding(0, dp(22f).toInt(), 0, 0)
        })
    }

    /** Top-right pill: shows the version, turns into "Update to x.y" when GitHub has a newer one. Tap = check now. */
    private fun updatePill(): TextView {
        val cur = Updater.currentVersion(this)
        val pill = label("v$cur  \u00B7  check for updates", 12.5f, cVal, tfMed).apply {
            setPadding(dp(14f).toInt(), dp(8f).toInt(), dp(14f).toInt(), dp(8f).toInt())
            background = GradientDrawable().apply { cornerRadius = dp(100f); setStroke(dp(1f).toInt(), 0xFF3A3A3A.toInt()) }
            setOnClickListener { Updater.check(this@SettingsActivity, manual = true) }
        }
        Updater.peek(this) { r ->
            if (isFinishing || isDestroyed || r == null) return@peek
            pill.text = "Update to ${r.version}"
            pill.setTextColor(Color.BLACK)
            pill.background = GradientDrawable().apply { cornerRadius = dp(100f); setColor(Color.WHITE) }
        }
        return pill
    }

    // ---------------------------------------------------------------- prefs

    private fun changed() {
        preview.applyConfig(Cfg(prefs))
        WidgetEngine.get(this).kick(true)
    }
    private fun put(k: String, v: Int) = prefs.edit().putInt(k, v).apply()
    private fun put(k: String, v: Boolean) = prefs.edit().putBoolean(k, v).apply()
    private fun int(k: String, d: Int): () -> Int = { prefs.getInt(k, d) }
    private fun bool(k: String, d: Boolean): () -> Boolean = { prefs.getBoolean(k, d) }

    private fun weightName(w: Int) = when {
        w < 480 -> "regular"
        w < 580 -> "medium"
        w < 680 -> "semibold"
        w < 820 -> "bold"
        else -> "black"
    } + "  $w"

    // -------------------------------------------------------------- widgets

    private fun section(l: LinearLayout, title: String) {
        l.addView(View(this).apply { setBackgroundColor(cLine) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1f).toInt()).apply {
            topMargin = dp(26f).toInt()
        })
        if (title.isNotEmpty()) l.addView(label(title.uppercase(Locale.getDefault()), 11.5f, 0xFF8A8A8A.toInt(), tfMed, 0.2f).apply {
            setPadding(0, dp(18f).toInt(), 0, dp(4f).toInt())
        })
    }

    private fun titleBlock(name: String, sub: String?): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(name, 16.5f, cText, tfMed))
        if (sub != null) addView(label(sub, 12.5f, cSub, tfReg).apply { setPadding(0, dp(3f).toInt(), 0, 0) })
    }

    private fun slider(
        l: LinearLayout, name: String, sub: String?, min: Int, max: Int, step: Int,
        get: () -> Int, set: (Int) -> Unit, fmt: (Int) -> String,
    ) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14f).toInt(), 0, 0)
        }
        val value = label(fmt(get()), 14.5f, cVal, tfMed)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(titleBlock(name, sub), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(value, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(12f).toInt() })
        }
        box.addView(top)
        val bar = SeekBar(this).apply {
            this.max = (max - min) / step
            progress = ((get() - min) / step).coerceIn(0, this.max)
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF3A3A3A.toInt())
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            splitTrack = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = min + p * step
                    set(v)
                    value.text = fmt(v)
                    changed()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, dp(40f).toInt()).apply {
            leftMargin = -dp(14f).toInt(); rightMargin = -dp(14f).toInt()
        })
        l.addView(box)
    }

    private fun toggle(l: LinearLayout, name: String, sub: String?, get: () -> Boolean, set: (Boolean) -> Boolean) {
        val sw = Switch(this).apply {
            isChecked = get()
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, 0xFF6A6A6A.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0xFF8C8C8C.toInt(), 0xFF2E2E2E.toInt()))
            setOnCheckedChangeListener { b, on ->
                if (!set(on)) b.isChecked = !on else changed()
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f).toInt(), 0, dp(4f).toInt())
            addView(titleBlock(name, sub), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
        l.addView(row)
    }

    /** Swipeable row of cards, each showing "Aa" in its own font. [same] adds a "Same as lyrics" card (id ""). */
    private fun fontPicker(l: LinearLayout, name: String, sub: String?, same: Boolean, get: () -> String, set: (String) -> Unit) {
        l.addView(titleBlock(name, sub).apply { setPadding(0, dp(16f).toInt(), 0, dp(10f).toInt()) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cards = ArrayList<Pair<String, LinearLayout>>()
        fun paint(sel: String) {
            for ((id, card) in cards) {
                val on = id == sel
                card.background = GradientDrawable().apply {
                    cornerRadius = dp(16f)
                    setColor(if (on) 0xFF1A1A1A.toInt() else Color.BLACK)
                    setStroke(dp(if (on) 2f else 1f).toInt(), if (on) Color.WHITE else 0xFF2E2E2E.toInt())
                }
            }
        }
        val opts = (if (same) listOf<FontDef?>(null) else emptyList()) + Fonts.ALL
        for (def in opts) {
            val id = def?.id ?: ""
            val face = Fonts.face(this, def ?: Fonts.of(prefs.getString(K.FONT, null)), 760)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt())
                addView(label(if (def == null) "=" else "Aa", 30f, cText, face).apply { gravity = Gravity.CENTER })
                addView(label(def?.name ?: "Same", 12f, cText, tfMed).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(8f).toInt(), 0, 0); maxLines = 1
                })
                addView(label(def?.vibe ?: "as lyrics", 10.5f, cSub, tfReg).apply { gravity = Gravity.CENTER; maxLines = 1 })
                setOnClickListener { set(id); paint(id); changed() }
            }
            cards += id to card
            row.addView(card, LinearLayout.LayoutParams(dp(104f).toInt(), WRAP_CONTENT).apply { rightMargin = dp(8f).toInt() })
        }
        paint(get())
        l.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
    }

    private fun choice(l: LinearLayout, name: String, sub: String?, opts: List<String>, get: () -> Int, set: (Int) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14f).toInt(), 0, dp(4f).toInt())
            addView(titleBlock(name, sub))
        }
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply { cornerRadius = dp(100f); setStroke(dp(1f).toInt(), 0xFF333333.toInt()) }
            setPadding(dp(3f).toInt(), dp(3f).toInt(), dp(3f).toInt(), dp(3f).toInt())
        }
        val items = ArrayList<TextView>()
        fun paint(sel: Int) {
            for ((i, tv) in items.withIndex()) {
                val on = i == sel
                tv.setTextColor(if (on) Color.BLACK else cVal)
                tv.background = if (on) GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(100f) } else null
            }
        }
        for ((i, o) in opts.withIndex()) {
            val tv = label(o, 14f, cVal, tfMed).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(9f).toInt(), 0, dp(9f).toInt())
                setOnClickListener { set(i); paint(i); changed() }
            }
            items += tv
            seg.addView(tv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        paint(get())
        box.addView(seg, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10f).toInt() })
        l.addView(box)
    }

    private fun button(l: LinearLayout, name: String, sub: String?, action: () -> Unit) {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(14f); setStroke(dp(1f).toInt(), 0xFF333333.toInt()) }
            setPadding(dp(16f).toInt(), dp(13f).toInt(), dp(16f).toInt(), dp(13f).toInt())
            addView(titleBlock(name, sub))
            setOnClickListener { action() }
        }
        l.addView(b, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16f).toInt() })
    }

    private fun label(s: String, sp: Float, color: Int, tf: Typeface, tracking: Float = 0f) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = tf
        letterSpacing = tracking
        includeFontPadding = false
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun font(w: Int): Typeface = try {
        Typeface.Builder(assets, "fonts/InterTight.ttf").setFontVariationSettings("'wght' $w").setWeight(w).build()
    } catch (e: Throwable) {
        Typeface.DEFAULT
    }
}

/** A short made-up song with word timing, looped by the settings preview. */
object Demo {
    private val phrases = listOf(
        "Turn the lights down*, let it play",
        "Every word* lands right on the beat",
        "Hold on to this moment*",
        "We were dancing in the glow*",
        "Sing it louder*, sing it slow",
        "Nothing else but you and me*",
    )

    val lyrics: Lyrics
    val total: Long

    init {
        val lines = ArrayList<Line>()
        var t = 1600L
        for (p in phrases) {
            val toks = p.split(" ")
            val ws = ArrayList<Word>()
            val start = t
            for ((i, raw) in toks.withIndex()) {
                val held = raw.contains('*')
                val dur = if (held) 1150L else 310L
                ws += Word(raw.replace("*", ""), t, t + dur - 20, i < toks.size - 1)
                t += dur
            }
            lines += Line(start, t, ws)
            t += 450
        }
        lyrics = Lyrics(lines, Sync.WORD, "preview", 0)
        total = t + 900
    }
}
