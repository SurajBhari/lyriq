package com.lyriq.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SettingsShotTest {
    private val out = File("/home/user/lyriq/shots").apply { mkdirs() }

    private fun find(v: View): ScrollView? {
        if (v is ScrollView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun render(name: String, w: Int, h: Int) {
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val root = act.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        for (i in 0..150) {   // let the preview animate to mid-phrase
            ShadowSystemClock.advanceBy(Duration.ofMillis(16))
            bmp.eraseColor(Color.BLACK)
            root.draw(c)
        }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // full scroll content as one tall strip
        val list = find(root)!!.getChildAt(0)
        val lb = Bitmap.createBitmap(list.width, list.height, Bitmap.Config.ARGB_8888)
        lb.eraseColor(Color.BLACK)
        list.draw(Canvas(lb))
        File(out, "${name}_list.png").outputStream().use { lb.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    @Test fun portrait() = render("settings_portrait", 1233, 2742)

    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    @Test fun landscape() = render("settings_land", 2742, 1233)
}
