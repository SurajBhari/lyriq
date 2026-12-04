package com.lyriq.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

/** One contact sheet: the same three lyric moments rendered in every font. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class FontsShotTest {
    private val ctx = RuntimeEnvironment.getApplication()

    private fun lyrics(): Lyrics {
        val phrases = listOf("Turn the lights down*, let it play", "Every word* lands right on the beat",
            "Hold on to this moment*", "तेरी मेरी कहानी* है")
        val lines = ArrayList<Line>()
        var t = 1000L
        for (p in phrases) {
            val toks = p.split(" "); val ws = ArrayList<Word>(); val st = t
            for ((i, raw) in toks.withIndex()) {
                val d = if (raw.contains('*')) 1150L else 310L
                ws += Word(raw.replace("*", ""), t, t + d - 20, i < toks.size - 1); t += d
            }
            lines += Line(st, t, ws); t += 450
        }
        return Lyrics(lines, Sync.WORD, "test", 0)
    }

    private fun frame(font: FontDef, at: Long, w: Int, h: Int): Bitmap {
        val p = ctx.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)
        p.edit().clear().putString(K.FONT, font.id).apply()
        val l = lyrics()
        val v = StageView(ctx)
        v.applyConfig(Cfg(p))
        var t = at - 2500
        v.timeProvider = { t }
        v.setAccess(true); v.setTrack(Track("Font test", "Lyriq", "", 30000)); v.setPlaying(true); v.setLyrics(l, false)
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        repeat(160) { ShadowSystemClock.advanceBy(Duration.ofMillis(16)); t += 16; v.draw(c) }
        return b
    }

    @Test fun sheet() {
        val w = 1280; val h = 576; val sw = w / 2; val sh = h / 2
        val moments = listOf(4400L, 10200L, 13400L)
        val label = 44
        val out = Bitmap.createBitmap(sw * moments.size, (sh + label) * Fonts.ALL.size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFF3A0000.toInt())
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 26f }
        for ((r, f) in Fonts.ALL.withIndex()) {
            val y = r * (sh + label)
            c.drawText("${f.name}  (${f.vibe})", 12f, y + 32f, tp)
            for ((k, m) in moments.withIndex()) {
                val b = Bitmap.createScaledBitmap(frame(f, m, w, h), sw - 4, sh - 4, true)
                c.drawBitmap(b, k * sw + 2f, y + label + 2f, null)
            }
        }
        File("/home/user/lyriq/shots/fonts.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
