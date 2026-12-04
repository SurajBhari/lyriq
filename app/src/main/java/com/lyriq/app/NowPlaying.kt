package com.lyriq.app

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService

/**
 * Exists so the user can grant notification access (needed to read media sessions). While
 * it's bound, Android keeps the app process alive, which is what lets widgets stay live.
 */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() = WidgetEngine.get(this).kick(true)
}

/** Follows whichever app is playing music and exposes its track + live position. */
class NowPlaying(private val ctx: Context, private val onChange: () -> Unit) {
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val cn = ComponentName(ctx, MediaListener::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var started = false

    // local fallback clock for players that don't report lastPositionUpdateTime
    private var lastState: PlaybackState? = null
    private var lastStateAt = 0L

    fun hasAccess(): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        pick(list ?: emptyList())
    }

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = reevaluate()
        override fun onPlaybackStateChanged(state: PlaybackState?) = reevaluate()
        override fun onSessionDestroyed() = reevaluate()
    }

    private val tick = object : Runnable {
        override fun run() {
            reevaluate()
            main.postDelayed(this, 2000)
        }
    }

    fun start(): Boolean {
        if (started) return true
        if (!hasAccess()) return false
        return try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
            started = true
            reevaluate()
            main.postDelayed(tick, 2000)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun stop() {
        if (!started) return
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) { }
        controller?.unregisterCallback(cb)
        controller = null
        main.removeCallbacks(tick)
        started = false
    }

    private fun reevaluate() {
        val list = try { msm.getActiveSessions(cn) } catch (e: SecurityException) { emptyList() }
        pick(list)
    }

    private fun pick(list: List<MediaController>) {
        val playing = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING && it.metadata != null }
        val cur = controller
        val stillCur = cur?.let { c -> list.firstOrNull { it.sessionToken == c.sessionToken } }
        val chosen = playing ?: stillCur ?: list.firstOrNull { it.metadata != null }
        if (chosen?.sessionToken != cur?.sessionToken) {
            cur?.unregisterCallback(cb)
            chosen?.registerCallback(cb, main)
            controller = chosen
            lastState = null
        }
        val st = controller?.playbackState
        if (st != null && (lastState == null || st.state != lastState!!.state || st.position != lastState!!.position)) {
            lastState = st
            lastStateAt = SystemClock.elapsedRealtime()
        }
        onChange()
    }

    fun track(): Track? {
        val m = controller?.metadata ?: return null
        val title = (m.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))?.trim()
        if (title.isNullOrEmpty()) return null
        val artist = (m.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "").trim()
        val album = m.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION)
        return Track(title, artist, album, if (dur > 0) dur else 0)
    }

    fun art(): Bitmap? {
        val m = controller?.metadata ?: return null
        return m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    }

    fun isPlaying(): Boolean {
        val s = controller?.playbackState?.state ?: return false
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
    }

    // transport (whichever app is playing)
    fun playPause() {
        val c = controller ?: return
        if (isPlaying()) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() { controller?.transportControls?.skipToNext() }

    /** Like a car stereo: restarts the song if we're more than a few seconds in. */
    fun previous() {
        val c = controller ?: return
        if (position() > 4000) c.transportControls.seekTo(0) else c.transportControls.skipToPrevious()
    }

    /** Name of the app that's playing, e.g. "Spotify". */
    fun appName(): String? {
        val pkg = controller?.packageName ?: return null
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { null }
    }

    fun position(): Long {
        val s = controller?.playbackState ?: return 0
        var p = s.position
        if (s.state == PlaybackState.STATE_PLAYING) {
            val base = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else lastStateAt
            if (base > 0) p += ((SystemClock.elapsedRealtime() - base) * s.playbackSpeed).toLong()
        }
        return p.coerceAtLeast(0)
    }
}
