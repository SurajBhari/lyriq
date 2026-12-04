package com.lyriq.app

import android.service.dreams.DreamService
import android.view.KeyEvent

/**
 * Lyriq as the system screen saver ("Daydream"): when the phone is charging (or docked) and
 * goes idle, lyrics of whatever is playing take over, or the drifting clock when nothing is.
 * Taps and gestures work like in the app; the back gesture or power button closes it.
 */
class LyriqDream : DreamService() {
    private var ctl: StageController? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = true
        val stage = StageView(this)
        setContentView(stage)
        ctl = StageController(this, stage) { finish() }
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        ctl?.resume()
    }

    override fun onDreamingStopped() {
        super.onDreamingStopped()
        ctl?.pause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode != KeyEvent.KEYCODE_BACK &&
            ctl?.onKey(event.keyCode) == true) return true
        return super.dispatchKeyEvent(event)
    }
}
