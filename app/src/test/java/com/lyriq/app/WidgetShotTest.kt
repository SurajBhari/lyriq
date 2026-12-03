package com.lyriq.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class WidgetShotTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val out = File("/home/user/lyriq/shots").apply { mkdirs() }

    private val act by lazy { Robolectric.buildActivity(Activity::class.java).setup().get() }

    private fun draw(v: View, w: Int, h: Int): Bitmap {
        val holder = FrameLayout(act)
        holder.addView(v, FrameLayout.LayoutParams(w, h))
        act.setContentView(holder)   // attached to a window, so TextClock ticks
        holder.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        holder.layout(0, 0, w, h)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.TRANSPARENT)
        holder.draw(Canvas(b))
        return b
    }

    private fun line(sung: Int): CharSequence {
        val ws = listOf("Maybe ", "you ", "can ", "show ", "me ", "how ", "to ", "love")
        val sb = SpannableStringBuilder()
        for ((i, w) in ws.withIndex()) {
            val s = sb.length; sb.append(w)
            val c = when { i < sung -> Color.WHITE; i == sung -> 0xFFFFD9C8.toInt(); else -> 0x61FFFFFF }
            sb.setSpan(ForegroundColorSpan(c), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    @Test fun render() {
        val d = 3 // xxhdpi
        val W = 340 * d
        val head = "Blinding Lights  ·  The Weeknd"
        val prev = "I've been on my own for long enough"
        val next = "I'm going through withdrawals"
        val cases = listOf(
            Triple("compact", WidgetUi.COMPACT, 90 * d) to WidgetUi.State.lyric(82, head, prev, line(4), next, "a"),
            Triple("medium", WidgetUi.MEDIUM, 175 * d) to WidgetUi.State.lyric(82, head, prev, line(4), next, "b"),
            Triple("large", WidgetUi.LARGE, 300 * d) to WidgetUi.State.lyric(82, head, prev, line(6), next, "c"),
            Triple("medium_gap", WidgetUi.MEDIUM, 175 * d) to WidgetUi.State.lyric(82, head, prev, "•  •  •", next, "d", dots = true),
            Triple("medium_idle", WidgetUi.MEDIUM, 175 * d) to WidgetUi.State.idle(82, null),
            Triple("compact_idle", WidgetUi.COMPACT, 90 * d) to WidgetUi.State.idle(82, null),
            Triple("medium_clear", WidgetUi.MEDIUM, 175 * d) to WidgetUi.State.lyric(25, head, prev, line(2), next, "e"),
        )
        // fake wallpaper so translucency is visible
        val pad = 60
        val totalH = cases.sumOf { it.first.third + pad } + pad
        val sheet = Bitmap.createBitmap(W + pad * 2, totalH, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawRect(0f, 0f, sheet.width.toFloat(), totalH.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, sheet.width.toFloat(), totalH.toFloat(),
                intArrayOf(0xFF2B4A7A.toInt(), 0xFF7A3B5C.toInt(), 0xFFC07A3A.toInt()), null, Shader.TileMode.CLAMP)
        })
        var y = pad
        for ((meta, st) in cases) {
            val rv = WidgetUi.build(ctx, meta.second, st)
            val v = rv.apply(ctx, FrameLayout(ctx))
            val b = draw(v, W, meta.third)
            c.drawBitmap(b, pad.toFloat(), y.toFloat(), null)
            y += meta.third + pad
        }
        File(out, "widgets.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // picker preview image for launchers older than Android 12
        val pv = LayoutInflater.from(ctx).inflate(R.layout.widget_preview, FrameLayout(ctx), false)
        val pb = draw(pv, W, 175 * d)
        val small = Bitmap.createScaledBitmap(pb, W / 2, 175 * d / 2, true)
        File(out, "widget_preview.png").outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
