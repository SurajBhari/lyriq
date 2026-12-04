package com.lyriq.app

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

class MainActivity : Activity(), StageView.Listener {
    private lateinit var stage: StageView
    private lateinit var np: NowPlaying
    private lateinit var repo: LyricsRepo
    private lateinit var prefs: SharedPreferences

    private var curKey: String? = null
    private var curArt: Bitmap? = null
    private var lastPos = 0L
    private var lastPosKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(K.PREFS, MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        }

        stage = StageView(this)
        stage.listener = this
        // Lyrics run slightly ahead of the audio (the "animation lead", 500 ms by default) so
        // each word's animation has finished by the moment it is actually sung. The user's
        // +/- sync offset is added on top.
        stage.timeProvider = { smoothPos() + stage.offsetMs + stage.leadMs }
        setContentView(stage)

        np = NowPlaying(this) { sync() }
        repo = LyricsRepo(this)
    }

    override fun onResume() {
        super.onResume()
        applySettings()
        immersive()
        Updater.resume(this)
        Updater.check(this)
        val ok = np.start()
        stage.setAccess(ok)
        if (ok) sync()
    }

    private fun applySettings() {
        val c = Cfg(prefs)
        stage.applyConfig(c)
        requestedOrientation = when (c.orient) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
        if (c.keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onOpenSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    override fun onPause() {
        super.onPause()
        np.stop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    private fun immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    /** Playback position with tiny backwards jitters removed (seeks still pass through). */
    private fun smoothPos(): Long {
        val p = np.position()
        val k = curKey
        if (k != lastPosKey) { lastPosKey = k; lastPos = p; return p }
        if (p < lastPos && lastPos - p < 350) return lastPos
        lastPos = p
        return p
    }

    private fun sync() {
        stage.setAccess(true)
        val t = np.track()
        if (t == null) {
            if (curKey != null) { curKey = null; repo.cancel() }
            stage.setTrack(null)
            stage.setPlaying(false)
            return
        }
        if (t.key != curKey) {
            curKey = t.key
            curArt = np.art()
            stage.setTrack(t)
            stage.setArt(curArt)
            fetch(t, false)
        } else {
            stage.setTrack(t) // picks up late duration updates
            if (curArt == null) np.art()?.let { curArt = it; stage.setArt(it) }
        }
        stage.setPlaying(np.isPlaying())
    }

    private fun fetch(t: Track, force: Boolean) {
        repo.fetch(t, force) { l, searching -> if (t.key == curKey) stage.setLyrics(l, searching) }
    }

    override fun onRequestAccess() {
        val i = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(this, MediaListener::class.java).flattenToString()
            )
        } else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        try { startActivity(i) } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    override fun onOffset(deltaMs: Long) {
        stage.offsetMs = (stage.offsetMs + deltaMs).coerceIn(-5000, 5000)
        prefs.edit().putLong(K.OFFSET, stage.offsetMs).apply()
    }

    override fun onStyleChanged(reel: Boolean) {
        prefs.edit().putBoolean(K.REEL, reel).apply()
    }

    override fun onRetry() {
        val t = np.track() ?: return
        curKey = t.key
        fetch(t, true)
    }
}
