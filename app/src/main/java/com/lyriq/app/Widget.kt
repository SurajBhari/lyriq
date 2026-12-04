package com.lyriq.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

/** Home-screen widget. All the work happens in [WidgetEngine]. */
class LyricsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = WidgetEngine.get(ctx).kick(true)
    override fun onEnabled(ctx: Context) = WidgetEngine.get(ctx).kick(true)
    override fun onDisabled(ctx: Context) = WidgetEngine.get(ctx).kick(true)
    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) =
        WidgetEngine.get(ctx).kick(true)
}

/**
 * Keeps every Lyrics widget in step with what's playing. It lives in the app process, which
 * Android keeps alive while notification access is on (the [MediaListener] stays bound).
 * It only ticks while the screen is on, music is playing and synced lyrics are loaded, and
 * it wakes exactly at the next word (or line) boundary instead of polling.
 */
class WidgetEngine private constructor(ctx: Context) {
    companion object {
        @Volatile private var inst: WidgetEngine? = null
        fun get(ctx: Context): WidgetEngine =
            inst ?: synchronized(this) { inst ?: WidgetEngine(ctx.applicationContext).also { inst = it } }
    }

    private val app = ctx
    private val mgr = AppWidgetManager.getInstance(app)
    private val cn = ComponentName(app, LyricsWidget::class.java)
    private val prefs = app.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val repo = LyricsRepo(app)

    private var np: NowPlaying? = null
    private var running = false
    private var screenOn = true
    private var curKey: String? = null
    private var lyrics: Lyrics? = null
    private var searching = false
    private var accent = Color.WHITE
    private val last = HashMap<Int, String>()

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action != Intent.ACTION_SCREEN_OFF
            if (screenOn) { last.clear(); render() }
            schedule()
        }
    }

    private val tick = Runnable { render(); schedule() }

    private fun ids(): IntArray = try { mgr.getAppWidgetIds(cn) } catch (e: Exception) { IntArray(0) }

    /** Call whenever widgets, settings or access may have changed. */
    fun kick(force: Boolean = false) {
        main.post {
            if (ids().isEmpty()) { stop(); return@post }
            start()
            if (force) {
                last.clear()
                offAt = 0L
                val h = prefs.getBoolean(K.HINGLISH, false)
                if (h != hing) { hing = h; lyrics = if (h) Hinglish.apply(rawLyrics) else rawLyrics }
            }
            sync()
        }
    }

    private fun start() {
        if (!running) {
            running = true
            screenOn = app.getSystemService(PowerManager::class.java)?.isInteractive ?: true
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) }
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(screen, f)
            np = NowPlaying(app) { sync() }
        }
        np?.start() // no-op once started; retries if access was granted later
    }

    private fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(tick)
        np?.stop()
        np = null
        try { app.unregisterReceiver(screen) } catch (_: Exception) { }
        repo.cancel()
        curKey = null
        lyrics = null
        last.clear()
    }

    private fun sync() {
        if (!running) return
        val t = np?.track()
        if (t == null) {
            if (curKey != null) { curKey = null; lyrics = null; repo.cancel() }
        } else if (t.key != curKey) {
            curKey = t.key
            lyrics = null
            rawLyrics = null
            searching = true
            accent = Accent.of(np?.art())
            repo.fetch(t, false) { l, s ->
                if (t.key == curKey) {
                    if (l !== rawLyrics || hing != prefs.getBoolean(K.HINGLISH, false)) {
                        rawLyrics = l
                        hing = prefs.getBoolean(K.HINGLISH, false)
                        lyrics = if (hing) Hinglish.apply(l) else l
                    }
                    searching = s; render(); schedule()
                }
            }
        }
        render()
        schedule()
    }

    private var rawLyrics: Lyrics? = null
    private var hing = false
    private var offAt = 0L
    private var off = 0L

    /** Position + the current speaker's offset (re-checked every few seconds, it's a system call). */
    private fun pos(): Long {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - offAt > 5000) { offAt = now; off = Offsets.current(app, prefs) }
        return (np?.position() ?: 0L) + off
    }

    private fun schedule() {
        main.removeCallbacks(tick)
        val l = lyrics ?: return
        if (!running || !screenOn || np?.isPlaying() != true || l.sync == Sync.PLAIN) return
        val t = pos()
        val words = prefs.getBoolean(K.W_WORDS, true)
        var next = Long.MAX_VALUE
        for (line in l.lines) {
            if (line.start > t) { next = minOf(next, line.start); break }
            if (words && line.end > t) for (w in line.words) {
                if (w.start > t) { next = minOf(next, w.start); break }
                if (w.end > t) next = minOf(next, w.end)
            }
        }
        val d = if (next == Long.MAX_VALUE) 3000L else (next - t).coerceIn(180L, 3000L)
        main.postDelayed(tick, d)
    }

    // --------------------------------------------------------------- render

    private fun render() {
        if (!running) return
        val all = ids()
        if (all.isEmpty()) return
        val s = state()
        for (id in all) {
            val size = WidgetUi.sizeOf(mgr.getAppWidgetOptions(id))
            val sig = "$size|${s.sig}"
            if (last[id] == sig) continue
            last[id] = sig
            try { mgr.updateAppWidget(id, WidgetUi.build(app, size, s)) } catch (_: Exception) { }
        }
    }

    private fun state(): WidgetUi.State {
        val bg = prefs.getInt(K.W_BG, 82)
        val showHead = prefs.getBoolean(K.W_TITLE, true)
        val n = np
        if (n == null || !n.hasAccess()) return WidgetUi.State.idle(bg, "open Lyriq to allow notification access")
        val tr = n.track() ?: return WidgetUi.State.idle(bg, null)
        val head = if (!showHead) null else Txt.cleanTitle(tr.title) + if (tr.artist.isNotBlank()) "  ·  " + tr.artist else ""
        val l = lyrics
        if (l == null) {
            val st = if (searching) "finding lyrics…" else "no lyrics found"
            return WidgetUi.State.lyric(bg, if (showHead) tr.artist.ifBlank { null } else null, null, Txt.cleanTitle(tr.title), st, "card|$st")
        }
        if (l.sync == Sync.PLAIN) {
            val first = l.lines.firstOrNull { !it.gap }?.text ?: ""
            return WidgetUi.State.lyric(bg, head, null, first, "lyrics aren't synced for this song", "plain")
        }
        val t = pos()
        val lines = l.lines
        var idx = -1
        for (i in lines.indices) { if (lines[i].start <= t) idx = i else break }
        fun prevText(from: Int): String? { var k = from; while (k >= 0) { if (!lines[k].gap) return lines[k].text; k-- }; return null }
        fun nextText(from: Int): String? { var k = from; while (k < lines.size) { if (!lines[k].gap) return lines[k].text; k++ }; return null }
        val cur = lines.getOrNull(idx)
        if (cur == null || cur.gap || cur.words.isEmpty()) {
            return WidgetUi.State.lyric(bg, head, prevText(idx - 1), "•  •  •", nextText(idx + 1), "gap|$idx|$bg|$showHead", dots = true)
        }
        val words = prefs.getBoolean(K.W_WORDS, true)
        val now = blend(Color.WHITE, accent, 0.35f)
        val sb = SpannableStringBuilder()
        var wi = 0
        for ((k, w) in cur.words.withIndex()) {
            val st = sb.length
            sb.append(w.text)
            if (w.space) sb.append(' ')
            val col = when {
                !words || t >= w.end -> Color.WHITE
                t >= w.start -> now
                else -> 0x61FFFFFF
            }
            if (t >= w.start) wi = k + 1
            sb.setSpan(ForegroundColorSpan(col), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val inWord = if (words) cur.words.indexOfFirst { t >= it.start && t < it.end } else -1
        return WidgetUi.State.lyric(
            bg, head, prevText(idx - 1), sb.trimEnd(), nextText(idx + 1),
            "line|$idx|${if (words) "$wi/$inWord" else ""}|$bg|$showHead"
        )
    }

    private fun SpannableStringBuilder.trimEnd(): CharSequence {
        var e = length
        while (e > 0 && this[e - 1] == ' ') e--
        return subSequence(0, e)
    }

    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )
}

/** Turns a widget state into RemoteViews, sized for the widget's current cell size. */
object WidgetUi {
    const val COMPACT = 0
    const val MEDIUM = 1
    const val LARGE = 2

    class State(
        val idle: Boolean, val bg: Int, val hint: String?, val head: String?, val prev: String?,
        val line: CharSequence, val next: String?, val dots: Boolean, val sig: String,
    ) {
        companion object {
            fun idle(bg: Int, hint: String?) = State(true, bg, hint, null, null, "", null, false, "idle|$bg|$hint")
            fun lyric(bg: Int, head: String?, prev: String?, line: CharSequence, next: String?, sig: String, dots: Boolean = false) =
                State(false, bg, null, head, prev, line, next, dots, "$sig|$head|$line|$next|$prev")
        }
    }

    fun sizeOf(o: Bundle?): Int {
        val h = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
        return when {
            h <= 0 -> MEDIUM
            h < 110 -> COMPACT
            h < 200 -> MEDIUM
            else -> LARGE
        }
    }

    fun build(ctx: Context, size: Int, s: State): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_lyrics)
        rv.setInt(R.id.bg, "setImageAlpha", (s.bg.coerceIn(0, 100) * 255 / 100))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        rv.setOnClickPendingIntent(R.id.root, open)
        fun sp(id: Int, v: Float) = rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, v)
        fun show(id: Int, on: Boolean) = rv.setViewVisibility(id, if (on) View.VISIBLE else View.GONE)

        show(R.id.idleBox, s.idle)
        show(R.id.lyricBox, !s.idle)
        if (s.idle) {
            sp(R.id.clock, when (size) { COMPACT -> 34f; MEDIUM -> 54f; else -> 76f })
            show(R.id.date, size != COMPACT)
            show(R.id.hint, s.hint != null)
            if (s.hint != null) rv.setTextViewText(R.id.hint, s.hint)
            return rv
        }

        val head = s.head != null && size != COMPACT
        show(R.id.head, head)
        if (head) rv.setTextViewText(R.id.head, s.head)
        val prev = s.prev != null && size == LARGE
        show(R.id.prev, prev)
        if (prev) rv.setTextViewText(R.id.prev, s.prev)
        val next = s.next != null && size != COMPACT
        show(R.id.next, next)
        if (next) rv.setTextViewText(R.id.next, s.next)

        rv.setTextViewText(R.id.line, s.line)
        rv.setTextColor(R.id.line, if (s.dots) 0x8CFFFFFF.toInt() else Color.WHITE)
        rv.setInt(R.id.line, "setMaxLines", when (size) { COMPACT -> 2; MEDIUM -> 2; else -> 3 })
        sp(R.id.line, when (size) { COMPACT -> 19f; MEDIUM -> 23f; else -> 29f })
        sp(R.id.next, if (size == LARGE) 16f else 14f)
        return rv
    }
}
