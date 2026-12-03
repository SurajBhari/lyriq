package com.lyriq.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

/** Renders the reel animation frame by frame so it can be encoded to a video. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class VideoTest {
    @Test fun frames() {
        val tr = Track(System.getProperty("vt.title") ?: "Blinding Lights", System.getProperty("vt.artist") ?: "The Weeknd", "", (System.getProperty("vt.dur") ?: "200040").toLong())
        val lyr = Sources.lrclib(tr)!!
        val from = (System.getProperty("vt.from") ?: "24500").toLong()
        val to = (System.getProperty("vt.to") ?: "40000").toLong()
        val out = File(System.getProperty("vt.out") ?: "/tmp/frames").apply { deleteRecursively(); mkdirs() }
        val w = 1280; val h = 576
        val v = StageView(RuntimeEnvironment.getApplication())
        var t = from
        v.timeProvider = { t + 500 }
        v.leadMs = 500
        v.setAccess(true); v.setTrack(tr); v.setPlaying(true); v.setLyrics(lyr, false)
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // warm up (fade-ins) before recording
        repeat(60) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); v.draw(c) }
        var i = 0
        while (t < to) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(33)); t += 33
            v.draw(c)
            File(out, "f%05d.png".format(i++)).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
