package com.lyriq.app

import android.app.Activity
import android.app.Presentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import java.util.Locale

/**
 * The brains behind a lyrics screen: follows the playing song, fetches lyrics, keeps time,
 * remembers each speaker's sync offset and handles every gesture. The app, the screen saver
 * and the TV mirror all use one of these, so they behave the same.
 *
 * [onLeave] runs after we open another screen (settings, history, share): the screen saver
 * uses it to close itself.
 */
class StageController(
    private val ctx: Context,
    private val stage: StageView,
    private val onLeave: () -> Unit = {},
) : StageView.Listener {
    private val prefs = ctx.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)
    private val np = NowPlaying(ctx) { sync() }
    private val repo = LyricsRepo(ctx)
    private val stages = arrayListOf(stage)
    private var cfg = Cfg(prefs)

    private var access = true
    private var curKey: String? = null
    private var track: Track? = null
    private var art: Bitmap? = null
    private var playing = false
    private var raw: Lyrics? = null
    private var shown: Lyrics? = null
    private var shownHing = false
    private var searching = false
    private var recordedKey: String? = null

    private var dev = Output.PHONE
    private var offsetMs = 0L
    private var unwatch: (() -> Unit)? = null

    private var lastPos = 0L
    private var lastPosKey: String? = null

    init {
        stage.listener = this
        stage.timeProvider = { time() }
    }

    /** Lyrics clock: playback position + this speaker's offset + the animation lead. */
    fun time(): Long = smoothPos() + offsetMs + cfg.lead

    /** Start following playback. Returns false if notification access is missing. */
    fun resume(): Boolean {
        cfg = Cfg(prefs)
        stages.forEach { it.applyConfig(cfg) }
        refreshDevice(false)
        if (unwatch == null) unwatch = Output.watch(ctx) { refreshDevice(true) }
        access = np.start()
        stages.forEach { it.setAccess(access) }
        if (access) sync()
        if (shownHing != cfg.hinglish) publishLyrics()
        return access
    }

    fun pause() {
        np.stop()
        unwatch?.invoke()
        unwatch = null
    }

    // ------------------------------------------------------------ mirrors

    /** Shows the same lyrics on another view (a TV), in lockstep with this one. */
    fun addMirror(v: StageView) {
        if (v in stages) return
        v.interactive = false
        v.timeProvider = { time() }
        v.applyConfig(cfg)
        v.offsetMs = offsetMs
        v.setAccess(access)
        v.setTrack(track)
        v.setArt(art)
        v.setPlaying(playing)
        v.setLyrics(shown, searching)
        stages += v
    }

    fun removeMirror(v: StageView) { stages.remove(v) }

    // -------------------------------------------------------------- state

    private fun smoothPos(): Long {
        val p = np.position()
        val k = curKey
        if (k != lastPosKey) { lastPosKey = k; lastPos = p; return p }
        if (p < lastPos && lastPos - p < 350) return lastPos
        lastPos = p
        return p
    }

    private fun sync() {
        access = true
        stages.forEach { it.setAccess(true) }
        val t = np.track()
        if (t == null) {
            if (curKey != null) { curKey = null; repo.cancel() }
            track = null
            playing = false
            stages.forEach { it.setTrack(null); it.setPlaying(false) }
            return
        }
        if (t.key != curKey) {
            curKey = t.key
            art = np.art()
            track = t
            raw = null
            stages.forEach { it.setTrack(t); it.setArt(art) }
            fetch(t, false)
        } else {
            track = t
            stages.forEach { it.setTrack(t) } // picks up late duration updates
            if (art == null) np.art()?.let { b -> art = b; stages.forEach { it.setArt(b) } }
        }
        playing = np.isPlaying()
        stages.forEach { it.setPlaying(playing) }
        if (playing && recordedKey != t.key) { recordedKey = t.key; History.record(ctx, t) }
    }

    private fun fetch(t: Track, force: Boolean) {
        repo.fetch(t, force) { l, s ->
            if (t.key == curKey) { raw = l; searching = s; publishLyrics() }
        }
    }

    /** Pushes the lyrics (Romanised if Hinglish is on) to every view, reusing the last conversion. */
    private fun publishLyrics() {
        val want = cfg.hinglish
        val r = raw
        if (shownHing != want || shownRaw !== r) {
            shown = if (want) Hinglish.apply(r) else r
            shownRaw = r
            shownHing = want
        }
        stages.forEach { it.setLyrics(shown, searching) }
    }
    private var shownRaw: Lyrics? = null

    private fun refreshDevice(announce: Boolean) {
        val d = Output.current(ctx)
        val changed = d.id != dev.id
        dev = d
        offsetMs = Offsets.get(prefs, d)
        stages.forEach { it.offsetMs = offsetMs; it.outputName = if (cfg.perDevice) d.name else "" }
        if (changed && announce && cfg.perDevice) stage.notice("${d.name}  ·  sync ${fmt(offsetMs)}")
    }

    private fun fmt(ms: Long) = String.format(Locale.US, "%+.2fs", ms / 1000f)

    // ----------------------------------------------------------- gestures

    private fun open(i: Intent) {
        if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(i); onLeave() } catch (_: Exception) { }
    }

    override fun onRequestAccess() {
        val i = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(ctx, MediaListener::class.java).flattenToString()
            )
        } else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        try {
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i); onLeave()
        } catch (e: Exception) {
            open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    override fun onOffset(deltaMs: Long) {
        offsetMs = (offsetMs + deltaMs).coerceIn(-5000, 5000)
        Offsets.set(prefs, dev, offsetMs)
        stages.forEach { it.offsetMs = offsetMs }
        WidgetEngine.get(ctx).kick(true)
    }

    override fun onStyleChanged(reel: Boolean) {
        prefs.edit().putBoolean(K.REEL, reel).apply()
    }

    override fun onOpenSettings() = open(Intent(ctx, SettingsActivity::class.java))

    override fun onOpenHistory() = open(Intent(ctx, HistoryActivity::class.java))

    override fun onRetry() {
        val t = np.track() ?: return
        curKey = t.key
        fetch(t, true)
    }

    override fun onSkip(next: Boolean) {
        if (next) np.next() else np.previous()
        stage.notice(if (next) "next  ›" else "‹  previous")
    }

    override fun onPlayPause() {
        val was = np.isPlaying()
        np.playPause()
        stage.notice(if (was) "paused" else "playing")
    }

    override fun onShare() {
        val line = ShareCard.lineAt(shown, time())
        ShareCard.share(ctx, cfg, line, track, Accent.of(art))
        if (ctx !is Activity && line.isNotBlank()) onLeave()
    }

    /** TV remotes, keyboards and game pads. */
    fun onKey(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> onSkip(false)
            KeyEvent.KEYCODE_DPAD_RIGHT -> onSkip(true)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> onPlayPause()
            KeyEvent.KEYCODE_DPAD_UP -> { onOffset(250); stage.notice("sync ${fmt(offsetMs)}") }
            KeyEvent.KEYCODE_DPAD_DOWN -> { onOffset(-250); stage.notice("sync ${fmt(offsetMs)}") }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_S -> onOpenSettings()
            KeyEvent.KEYCODE_H -> onOpenHistory()
            KeyEvent.KEYCODE_TAB -> stage.toggleStyleFromKey()
            else -> return false
        }
        return true
    }
}

/**
 * Mirrors the lyrics onto a second screen (an HDMI TV, a Miracast / wireless display, a
 * car or desktop display) whenever one is connected while Lyriq is open.
 */
class TvMirror(private val act: Activity, private val ctl: StageController) {
    private val dm = act.getSystemService(DisplayManager::class.java)
    private var shown: Presentation? = null
    private var view: StageView? = null
    private var on = false

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = update()
        override fun onDisplayRemoved(id: Int) = update()
        override fun onDisplayChanged(id: Int) = update()
    }

    fun start() {
        on = Cfg(act.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)).tv
        dm?.registerDisplayListener(listener, null)
        update()
    }

    fun stop() {
        dm?.unregisterDisplayListener(listener)
        dismiss()
    }

    private fun update() {
        val d = if (on) dm?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.firstOrNull { it.isValid } else null
        val cur = shown
        if (cur != null && cur.display.displayId == d?.displayId) return
        dismiss()
        if (d == null || act.isFinishing) return
        try {
            val p = Screen(act, d)
            p.show()
            shown = p
        } catch (e: Exception) {
            // WindowManager.InvalidDisplayException: the display went away between listing and showing
            shown = null
        }
    }

    private fun dismiss() {
        view?.let { ctl.removeMirror(it) }
        view = null
        try { shown?.dismiss() } catch (_: Exception) { }
        shown = null
    }

    private inner class Screen(a: Activity, d: Display) : Presentation(a, d) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val v = StageView(context)
            setContentView(v)
            view = v
            ctl.addMirror(v)
        }
    }
}
