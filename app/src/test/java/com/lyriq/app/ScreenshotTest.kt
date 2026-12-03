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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class ScreenshotTest {
    private val out = File("/home/user/lyriq/shots").apply { mkdirs() }

    private fun shot(name: String, w: Int, h: Int, setup: (StageView) -> Unit, tStart: Long, tEnd: Long) {
        val v = StageView(RuntimeEnvironment.getApplication())
        var t = tStart
        v.timeProvider = { t }
        setup(v)
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val frames = 200
        for (i in 0..frames) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(16))
            t = tStart + (tEnd - tStart) * i / frames
            v.draw(c)
        }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun render() {
        val bl = Track("Blinding Lights", "The Weeknd", "After Hours", 200040)
        val blLyr = Sources.lrclib(bl)!!
        val kes = Track("Kesariya", "Arijit Singh", "Brahmastra", 268000)
        val kesLyr = Sources.lrclib(kes)!!
        val play: (StageView, Track, Lyrics?) -> Unit = { v, tr, l -> v.setAccess(true); v.setTrack(tr); v.setPlaying(true); v.setLyrics(l, l == null) }

        val reelOff: (StageView) -> Unit = { it.reel = false }
        shot("r1_reel_land_a", 2400, 1080, { play(it, bl, blLyr) }, 27300, 28200)
        shot("r2_reel_land_b", 2400, 1080, { play(it, bl, blLyr) }, 29900, 31200)
        shot("r3_reel_land_c", 2400, 1080, { play(it, bl, blLyr) }, 40500, 42300)
        shot("r4_reel_land_hindi", 2400, 1080, { play(it, kes, kesLyr) }, 31000, 35600)
        shot("r5_reel_intro", 2400, 1080, { play(it, bl, blLyr) }, 2000, 7000)
        shot("r6_reel_gap", 2400, 1080, { play(it, bl, blLyr) }, 15000, 19000)
        shot("r7_reel_portrait", 1080, 2400, { play(it, bl, blLyr) }, 29900, 31200)
        shot("r8_classic_land", 2400, 1080, { play(it, bl, blLyr); reelOff(it) }, 40000, 43400)
    }
}
