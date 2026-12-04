package com.lyriq.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

/** Renders the 1.9 features (new scenes, controls, glow, notice, share card, history) to PNGs for review. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w914dp-h411dp-land-xxhdpi")
class FeaturesShotTest {
    private val out = File("/home/user/lyriq/shots/v19").apply { mkdirs() }
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)

    private fun onlyScene(id: Int) {
        val e = prefs.edit()
        for (i in 0 until K.SCENE_COUNT) e.putBoolean(K.scene(i), i == id)
        e.apply()
    }

    private fun save(b: Bitmap, name: String) = File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun art(c: Int): Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }

    /** Plays [lyr] from tStart and saves a frame at each of [at] (song ms). */
    private fun film(prefix: String, tr: Track, lyr: Lyrics, at: List<Long>, w: Int = 2400, h: Int = 1080, setup: (StageView) -> Unit = {}) {
        val v = StageView(app)
        v.applyConfig(Cfg(prefs))
        var t = at.first() - 1200
        v.timeProvider = { t + v.leadMs }
        v.setAccess(true); v.setTrack(tr); v.setPlaying(true); v.setLyrics(lyr, false)
        setup(v)
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        repeat(40) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); v.draw(c) }
        for ((k, target) in at.withIndex()) {
            while (t < target) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); t += 16; v.draw(c) }
            save(bmp, "${prefix}_$k")
        }
    }

    @Test fun scenes() {
        val tr = Track("Your song", "Lyriq preview", "", Demo.total)
        val l = Demo.lyrics
        val s = l.lines[1].start
        val mid = listOf(s + 120, s + 420, s + 900, s + 2000, l.lines[2].start + 150)
        for ((id, name) in listOf(6 to "type", 7 to "flap", 8 to "orbit")) {
            onlyScene(id)
            film("scene_$name", tr, l, mid)
            film("scene_${name}_port", tr, l, mid, 1080, 2400)
        }
    }

    @Test fun controlsGlowNotice() {
        prefs.edit().putInt(K.BACKDROP, 22).apply()
        val tr = Track("Your song", "Lyriq preview", "", Demo.total)
        val l = Demo.lyrics
        val at = listOf(l.lines[2].start + 1500)
        film("glow", tr, l, at) { it.setArt(art(Color.rgb(230, 60, 90))) }
        film("notice", tr, l, at) { it.setArt(art(Color.rgb(40, 120, 230))); it.outputName = "JBL Flip 5" }
        // notice is timed off the real clock; post it right before the last frames
        val v = StageView(app)
        v.applyConfig(Cfg(prefs))
        var t = l.lines[3].start + 900
        v.timeProvider = { t }
        v.setAccess(true); v.setTrack(tr); v.setPlaying(true); v.setLyrics(l, false)
        v.setArt(art(Color.rgb(40, 200, 140)))
        v.outputName = "JBL Flip 5"
        v.offsetMs = 250
        for ((w, h, name) in listOf(Triple(2400, 1080, "controls_land"), Triple(1080, 2400, "controls_port"))) {
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            repeat(40) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); t += 16; v.draw(c) }
            val f = StageView::class.java.getDeclaredField("ctlUntil").apply { isAccessible = true }
            f.setLong(v, SystemClock.uptimeMillis() + 60_000)
            v.notice("JBL Flip 5  ·  sync +0.25s")
            repeat(40) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); t += 16; v.draw(c) }
            save(bmp, name)
        }
    }

    @Test fun idleIcons() {
        for ((w, h, name) in listOf(Triple(2400, 1080, "idle_land"), Triple(1080, 2400, "idle_port"))) {
            val v = StageView(app)
            v.applyConfig(Cfg(prefs))
            v.setAccess(true)
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            repeat(30) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); v.draw(c) }
            StageView::class.java.getDeclaredField("ctlUntil").apply { isAccessible = true }.setLong(v, SystemClock.uptimeMillis() + 60_000)
            repeat(40) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); v.draw(c) }
            save(bmp, name)
        }
    }

    @Test fun shareCard() {
        val cfg = Cfg(prefs)
        save(ShareCard.render(app, cfg, "I said, ooh, I'm blinded by the lights", Track("Blinding Lights", "The Weeknd", "", 0), Color.rgb(255, 120, 140)), "card_inter")
        prefs.edit().putString(K.FONT, "fraunces").putString(K.HERO_FONT, "playfair_italic").apply()
        save(ShareCard.render(app, Cfg(prefs), "Hold on to this moment\nwe were dancing in the glow", Track("Your song", "Lyriq preview", "", 0), Color.rgb(150, 180, 255)), "card_serif")
        prefs.edit().putString(K.HERO_FONT, "baloo2").apply()
        save(ShareCard.render(app, Cfg(prefs), "मैं तेनु समझावां की", Track("Main Tenu Samjhawan Ki", "Arijit Singh", "", 0), Color.rgb(255, 200, 120)), "card_hindi")
        // line picking
        val l = Demo.lyrics
        println("lineAt mid=" + ShareCard.lineAt(l, l.lines[2].start + 100).replace("\n", " / "))
    }

    @Test fun hinglishLive() {
        val kes = Track("Kesariya", "Arijit Singh", "Brahmastra", 268000)
        val raw = Sources.lrclib(kes) ?: return
        val h = Hinglish.apply(raw)!!
        val sample = h.lines.filter { !it.gap }.take(14).joinToString("\n") { it.text }
        File(out, "hinglish_kesariya.txt").writeText(raw.lines.filter { !it.gap }.take(14).joinToString("\n") { it.text } + "\n\n" + sample)
        prefs.edit().putBoolean(K.HINGLISH, true).apply()
        onlyScene(0)
        film("hinglish", kes, h, listOf(31000, 35600))
    }

    @Test fun history() {
        val names = listOf("Blinding Lights" to "The Weeknd", "Kesariya" to "Arijit Singh", "Levitating" to "Dua Lipa",
            "Tum Hi Ho" to "Arijit Singh", "As It Was" to "Harry Styles", "Apna Bana Le" to "Arijit Singh")
        for ((t, a) in names.reversed()) History.record(app, Track(t, a, "", 200000))
        Thread.sleep(500)
        val act = Robolectric.buildActivity(HistoryActivity::class.java).setup().get()
        val root = act.window.decorView
        val w = 1233; val h = 2742
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLACK)
        root.draw(Canvas(bmp))
        save(bmp, "history")
        println("history rows=" + (findList(root)?.count ?: -1))
    }

    private fun findList(v: View): ListView? {
        if (v is ListView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findList(v.getChildAt(i))?.let { return it }
        return null
    }
}
