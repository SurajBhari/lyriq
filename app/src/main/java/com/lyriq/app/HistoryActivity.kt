package com.lyriq.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/** Songs you've listened to; tap one to read its lyrics (saved on the phone, works offline). */
class HistoryActivity : Activity() {
    private val cText = Color.WHITE
    private val cSub = 0xFF6F6F6F.toInt()
    private val cLine = 0xFF2C2C2C.toInt()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val tfReg by lazy { inter(420) }
    private val tfMed by lazy { inter(560) }
    private val tfBold by lazy { inter(800) }

    private var all: List<Played> = emptyList()
    private var shownList: List<Played> = emptyList()
    private var query = ""
    private var detail: View? = null
    private lateinit var root: LinearLayout
    private lateinit var listPage: View
    private lateinit var adapter: Adapter
    private lateinit var count: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        run { window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        listPage = buildList()
        root.addView(listPage, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        all = History.all(this)
        filter()
    }

    private fun filter() {
        val q = query.trim().lowercase(Locale.getDefault())
        shownList = if (q.isEmpty()) all else all.filter {
            it.title.lowercase(Locale.getDefault()).contains(q) || it.artist.lowercase(Locale.getDefault()).contains(q)
        }
        count.text = when {
            all.isEmpty() -> "Nothing yet. Songs show up here as you listen."
            q.isEmpty() -> "${all.size} songs"
            else -> "${shownList.size} of ${all.size}"
        }
        adapter.notifyDataSetChanged()
    }

    // ------------------------------------------------------------------ list

    private fun buildList(): View {
        val pad = dp(20f).toInt()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, 0) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18f).toInt(), 0, dp(10f).toInt())
            addView(label("‹", 34f, cText, tfReg).apply {
                setPadding(dp(4f).toInt(), 0, dp(16f).toInt(), dp(4f).toInt())
                setOnClickListener { finish() }
            })
            addView(label("History", 28f, cText, tfBold, -0.02f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(label("clear", 14f, cSub, tfMed).apply {
                setPadding(dp(12f).toInt(), dp(8f).toInt(), 0, dp(8f).toInt())
                setOnClickListener {
                    if (all.isEmpty()) return@setOnClickListener
                    AlertDialog.Builder(this@HistoryActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Clear listening history?")
                        .setMessage("Saved lyrics stay (clear those in Settings).")
                        .setPositiveButton("Clear") { _, _ -> History.clear(this@HistoryActivity); reload() }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            })
        }
        page.addView(header)
        val search = EditText(this).apply {
            hint = "Search songs or artists"
            setHintTextColor(0xFF555555.toInt())
            setTextColor(cText)
            typeface = tfReg
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(100f); setStroke(dp(1f).toInt(), 0xFF333333.toInt()) }
            setPadding(dp(18f).toInt(), dp(11f).toInt(), dp(18f).toInt(), dp(11f).toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; filter() }
            })
        }
        page.addView(search, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        count = label("", 12.5f, cSub, tfReg).apply { setPadding(dp(4f).toInt(), dp(14f).toInt(), 0, dp(6f).toInt()) }
        page.addView(count)
        adapter = Adapter()
        val lv = ListView(this).apply {
            divider = null
            selector = GradientDrawable().apply { setColor(0xFF141414.toInt()); cornerRadius = dp(12f) }
            isVerticalScrollBarEnabled = false
            this.adapter = this@HistoryActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> open(shownList[pos]) }
            setOnItemLongClickListener { _, _, pos, _ ->
                val p = shownList[pos]
                AlertDialog.Builder(this@HistoryActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(p.title)
                    .setItems(arrayOf("Remove from history")) { _, _ -> History.remove(this@HistoryActivity, p.key); reload() }
                    .show()
                true
            }
        }
        page.addView(lv, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return page
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = shownList.size
        override fun getItem(i: Int) = shownList[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, convert: View?, parent: ViewGroup?): View {
            val row = (convert as? LinearLayout) ?: LinearLayout(this@HistoryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4f).toInt(), dp(12f).toInt(), dp(4f).toInt(), dp(12f).toInt())
                addView(label("", 16.5f, cText, tfMed).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(label("", 12.5f, cSub, tfReg).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4f).toInt(), 0, 0) })
            }
            val p = shownList[i]
            (row.getChildAt(0) as TextView).text = p.title
            val bits = ArrayList<String>()
            if (p.artist.isNotBlank()) bits += p.artist
            if (p.count > 1) bits += "${p.count} plays"
            val now = System.currentTimeMillis()
            bits += if (now - p.lastAt < 60_000) "just now"
            else DateUtils.getRelativeTimeSpanString(p.lastAt, now, DateUtils.MINUTE_IN_MILLIS).toString().lowercase(Locale.getDefault())
            (row.getChildAt(1) as TextView).text = bits.joinToString("  ·  ")
            return row
        }
    }

    // ---------------------------------------------------------------- detail

    private fun open(p: Played) {
        val cfg = Cfg(getSharedPreferences(K.PREFS, MODE_PRIVATE))
        val pad = dp(20f).toInt()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, 0) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18f).toInt(), 0, dp(4f).toInt())
            addView(label("‹", 34f, cText, tfReg).apply {
                setPadding(dp(4f).toInt(), 0, dp(16f).toInt(), dp(4f).toInt())
                setOnClickListener { closeDetail() }
            })
            addView(LinearLayout(this@HistoryActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(p.title, 22f, cText, tfBold, -0.01f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                if (p.artist.isNotBlank()) addView(label(p.artist, 14f, cSub, tfReg).apply { setPadding(0, dp(3f).toInt(), 0, 0) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        page.addView(header)
        val status = label("Loading…", 13f, cSub, tfReg).apply { setPadding(dp(4f).toInt(), dp(14f).toInt(), 0, dp(8f).toInt()) }
        page.addView(status)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(40f).toInt()) }
        page.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        detail = page
        root.removeAllViews()
        root.addView(page, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val face: Typeface = Fonts.face(this, Fonts.of(cfg.font), 640)
        io.execute {
            val raw = LyricsRepo.saved(this, p.key)
            val l = if (cfg.hinglish) Hinglish.apply(raw) else raw
            main.post {
                if (detail !== page) return@post
                val lines = l?.lines?.filter { !it.gap && it.text.isNotBlank() }.orEmpty()
                if (lines.isEmpty()) {
                    status.text = "No saved lyrics for this one. Play it again with internet on and they'll be saved."
                    return@post
                }
                status.text = l!!.label + "  ·  tap a line to share it as a card"
                val accent = Accent.DEFAULT
                for (line in lines) {
                    val t = line.text
                    body.addView(label(t, 21f * Fonts.of(cfg.font).scale, 0xFFE6E6E6.toInt(), face).apply {
                        setPadding(dp(4f).toInt(), dp(7f).toInt(), dp(4f).toInt(), dp(7f).toInt())
                        setLineSpacing(0f, 1.05f)
                        setOnClickListener { ShareCard.share(this@HistoryActivity, cfg, t, p.track(), accent) }
                    })
                }
            }
        }
    }

    private fun closeDetail() {
        detail = null
        root.removeAllViews()
        root.addView(listPage, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        reload()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (detail != null) closeDetail() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // --------------------------------------------------------------- helpers

    private fun label(s: String, sp: Float, color: Int, tf: Typeface, tracking: Float = 0f) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = tf
        letterSpacing = tracking
        includeFontPadding = false
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun inter(w: Int) = Fonts.face(this, Fonts.DEFAULT, w)
}
