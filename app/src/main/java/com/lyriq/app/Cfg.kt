package com.lyriq.app

import android.content.SharedPreferences

/** Every user setting, read once from SharedPreferences. Defaults live here and only here. */
class Cfg(p: SharedPreferences) {
    // style
    val reel = p.getBoolean(K.REEL, true)
    val scenes: IntArray = (0 until K.SCENE_COUNT).filter { p.getBoolean(K.scene(it), true) }.toIntArray()

    // motion
    val bounce = p.getInt(K.BOUNCE, 25)          // 0..100   how much words overshoot and wobble
    val speed = p.getInt(K.SPEED, 100)           // 50..200  % animation speed
    val motion = p.getInt(K.MOTION, 100)         // 0..150   % rotation / skew / travel
    val exitMs = p.getInt(K.EXIT, 380)           // 150..900 how long a phrase takes to leave
    val breathe = p.getBoolean(K.BREATHE, true)  // settled words float gently
    val drift = p.getBoolean(K.DRIFT, true)      // slow camera push-in over a phrase

    // look
    val textSize = p.getInt(K.TEXT_SIZE, 100)    // 70..140 %
    val weight = p.getInt(K.WEIGHT, 780)         // 400..900 main-word weight
    val font: String = p.getString(K.FONT, null) ?: "inter"        // lyrics typeface id (Fonts.ALL)
    val heroFont: String = p.getString(K.HERO_FONT, null) ?: ""    // big-word typeface id, "" = same
    val tracking = p.getInt(K.TRACKING, 0)       // -5..10  hundredths of an em added to letter spacing
    val tint = p.getInt(K.TINT, 30)              // 0..100 % album colour mixed into the hero word
    val dim = p.getInt(K.DIM, 50)                // 0..90 % how much sung words fade back
    val bright = p.getInt(K.BRIGHT, 100)         // 30..100 % overall brightness
    val glow = p.getBoolean(K.GLOW, true)
    val wave = p.getBoolean(K.WAVE, true)
    val caps = p.getBoolean(K.CAPS, true)
    val nextLine = p.getBoolean(K.NEXT, true)
    val intro = p.getBoolean(K.INTRO, true)
    val backdrop = p.getInt(K.BACKDROP, 14)       // 0..40 % album-colour glow behind the lyrics
    val hinglish = p.getBoolean(K.HINGLISH, false) // Hindi lyrics in Roman letters

    // timing
    val lead = p.getInt(K.LEAD, 500)             // 0..1000 ms lyrics run ahead of audio
    val offset = p.getLong(K.OFFSET, 0)          // -5000..5000 ms sync nudge (default for every speaker)
    val perDevice = p.getBoolean(K.PER_DEVICE, true) // remember a separate offset per speaker

    // screen
    val orient = p.getInt(K.ORIENT, 0)           // 0 auto, 1 landscape, 2 portrait
    val keepOn = p.getBoolean(K.KEEP_ON, true)
    val clock = p.getInt(K.CLOCK, 0)             // 0 system, 1 12-hour, 2 24-hour
    val date = p.getBoolean(K.DATE, true)
    val swipe = p.getBoolean(K.SWIPE, true)      // swipe sideways to skip songs
    val tv = p.getBoolean(K.TV, true)            // mirror lyrics to a connected TV / second screen
    val history = p.getBoolean(K.HISTORY, true)  // keep a listening history

    // sources
    val srcMxm = p.getBoolean(K.SRC_MXM, true)
    val srcLrclib = p.getBoolean(K.SRC_LRCLIB, true)
    val srcNetease = p.getBoolean(K.SRC_NETEASE, true)
}

object K {
    const val PREFS = "lyriq"
    const val REEL = "reel"
    const val BOUNCE = "bounce"
    const val SPEED = "speed"
    const val MOTION = "motion"
    const val EXIT = "exit_ms"
    const val BREATHE = "breathe"
    const val DRIFT = "drift"
    const val TEXT_SIZE = "text_size"
    const val WEIGHT = "weight"
    const val FONT = "font"
    const val HERO_FONT = "hero_font"
    const val TRACKING = "tracking"
    const val TINT = "tint"
    const val DIM = "dim"
    const val BRIGHT = "bright"
    const val GLOW = "glow"
    const val WAVE = "wave"
    const val CAPS = "caps"
    const val NEXT = "next_line"
    const val INTRO = "intro"
    const val LEAD = "lead"
    const val OFFSET = "offset"
    const val ORIENT = "orient"
    const val KEEP_ON = "keep_on"
    const val CLOCK = "clock"
    const val DATE = "date"
    const val SRC_MXM = "src_mxm"
    const val SRC_LRCLIB = "src_lrclib"
    const val SRC_NETEASE = "src_netease"
    const val CACHE_GEN = "cache_gen"
    const val W_WORDS = "widget_words"
    const val W_BG = "widget_bg"
    const val W_TITLE = "widget_title"
    const val UPDATE_AUTO = "update_auto"
    const val UPDATE_LAST = "update_last_check"
    const val UPDATE_SKIP = "update_skip"
    const val UPDATE_PENDING = "update_pending"
    const val BACKDROP = "backdrop"
    const val HINGLISH = "hinglish"
    const val PER_DEVICE = "per_device_sync"
    const val SWIPE = "swipe"
    const val TV = "tv_mirror"
    const val HISTORY = "history_on"
    const val SCENE_COUNT = 9
    fun scene(i: Int) = "scene_$i"

    /** Keys that "reset to defaults" wipes (tokens and caches are left alone). */
    val ALL = listOf(
        REEL, BOUNCE, SPEED, MOTION, EXIT, BREATHE, DRIFT, TEXT_SIZE, WEIGHT, FONT, HERO_FONT, TRACKING, TINT, DIM, BRIGHT, GLOW, WAVE,
        CAPS, NEXT, INTRO, LEAD, OFFSET, ORIENT, KEEP_ON, CLOCK, DATE, SRC_MXM, SRC_LRCLIB, SRC_NETEASE,
        W_WORDS, W_BG, W_TITLE, UPDATE_AUTO, UPDATE_SKIP, BACKDROP, HINGLISH, PER_DEVICE, SWIPE, TV, HISTORY
    ) + (0 until SCENE_COUNT).map { scene(it) }
}
