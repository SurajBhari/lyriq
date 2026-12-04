package com.lyriq.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Everything on screen is drawn here: idle clock, now-playing card and the lyrics. */
private const val FUNC = 0
private const val NORMAL = 1
private const val HERO = 2
private const val SC_SLAM = 0
private const val SC_FLASH = 1
private const val SC_TILT = 2
private const val SC_VERT = 3
private const val SC_CASCADE = 4
private const val SC_ZOOM = 5
private const val SC_TYPE = 6
private const val SC_FLAP = 7
private const val SC_ORBIT = 8
private val SCENES = intArrayOf(SC_SLAM, SC_TILT, SC_FLASH, SC_CASCADE, SC_TYPE, SC_VERT, SC_ZOOM, SC_FLAP, SC_ORBIT)
private const val FLAP_POOL = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

@SuppressLint("ViewConstructor")
class StageView(ctx: Context) : View(ctx) {

    interface Listener {
        fun onRequestAccess()
        fun onOffset(deltaMs: Long)
        fun onRetry()
        fun onStyleChanged(reel: Boolean)
        fun onOpenSettings()
        fun onOpenHistory() {}
        fun onSkip(next: Boolean) {}
        fun onPlayPause() {}
        fun onShare() {}
    }

    var listener: Listener? = null
    var timeProvider: () -> Long = { 0L }
    var offsetMs = 0L

    /** The speaker whose sync offset is in use ("" = one offset for all). */
    var outputName = ""

    /** User settings. Swap in a fresh one with [applyConfig]. */
    var cfg: Cfg = Cfg(ctx.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE))
        private set

    /** false for the settings preview: it ignores touches. */
    var interactive = true

    private enum class Mode { IDLE, CARD, LYRICS }

    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    // ------------------------------------------------------------------ type
    private fun font(w: Int): Typeface = try {
        Typeface.Builder(context.assets, "fonts/InterTight.ttf")
            .setFontVariationSettings("'wght' $w").setWeight(w).build()
    } catch (e: Throwable) {
        Typeface.create(Typeface.SANS_SERIF, if (w >= 600) Typeface.BOLD else Typeface.NORMAL)
    }

    private var lf = Fonts.of(cfg.font)
    private var hf = Fonts.of(cfg.heroFont.ifEmpty { cfg.font })
    private var tfBold = Fonts.face(ctx, lf, cfg.weight)
    private val tfSemi = font(600)
    private val tfMed = font(480)
    private val tfThin = font(140)

    private fun paint(tf: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = tf; color = Color.WHITE
    }

    private val pLyric = paint(tfBold)
    private val pTitle = paint(tfBold)
    private val pSemi = paint(tfSemi)
    private val pSmall = paint(tfMed)
    private val pClock = paint(tfThin).apply { fontFeatureSettings = "'tnum'" }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)

    // ----------------------------------------------------------------- state
    private var access = true
    private var track: Track? = null
    private var playing = false
    private var pausedSince = 0L
    private var lyrics: Lyrics? = null
    private var pending: Lyrics? = null
    private var hasPending = false
    private var searching = false
    private var accent = Accent.DEFAULT
    private var glow = Color.WHITE

    private var aIdle = 1f
    private var aCard = 0f
    private var aLyr = 0f
    private var aCtl = 0f
    private var aHud = 0f
    private var aPause = 1f
    private var hudUntil = 0L
    private var ctlUntil = 0L
    private var lastFrame = 0L
    private var mode = Mode.IDLE

    // touch
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var userScroll = 0f
    private var userAt = 0L
    private val rMinus = RectF()
    private val rPlus = RectF()
    private val rRetry = RectF()
    private val rSettings = RectF()
    private val rShare = RectF()
    private val rHistory = RectF()
    private val rPrev = RectF()
    private val rPlay = RectF()
    private val rNext = RectF()

    // transient message at the top ("next ›", "JBL Flip 5 · sync +0.25s")
    private var noticeText = ""
    private var noticeAt = 0L

    /** Shows a short message at the top of the screen for a couple of seconds. */
    fun notice(text: String) {
        noticeText = text
        noticeAt = SystemClock.uptimeMillis()
        invalidate()
    }

    fun toggleStyleFromKey() {
        if (access && lyrics != null && lyrics!!.sync != Sync.PLAIN) toggleStyle()
    }

    // insets + metrics
    private var inL = 0f
    private var inT = 0f
    private var inR = 0f
    private var inB = 0f
    private var land = false
    private var ts = 40f
    private var padL = 0f
    private var padR = 0f
    private var maxW = 0f
    private var rowH = 0f
    private var gapY = 0f
    private var ascent = 0f

    // lyric layout
    private class WB(val w: Word, val x: Float, val width: Float, val row: Int)
    private class LL(val line: Line, val boxes: Array<WB>, val rows: Int) {
        var act = 0f
        var ys = Float.NaN
        var top = 0f
        var h = 0f
    }

    private var ll: Array<LL> = emptyArray()
    private var titleLayout: StaticLayout? = null

    init {
        setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 28) {
                val c = insets.displayCutout
                inL = (c?.safeInsetLeft ?: 0).toFloat()
                inT = (c?.safeInsetTop ?: 0).toFloat()
                inR = (c?.safeInsetRight ?: 0).toFloat()
                inB = (c?.safeInsetBottom ?: 0).toFloat()
            }
            computeMetrics()
            insets
        }
    }

    // ------------------------------------------------------------ public api

    fun setAccess(ok: Boolean) {
        access = ok
    }

    fun setTrack(t: Track?) {
        val old = track
        track = t
        if (t != null && (old == null || old.key != t.key)) {
            hudUntil = SystemClock.uptimeMillis() + 6000
            buildTitle()
        }
    }

    fun setArt(b: Bitmap?) {
        accent = Accent.of(b)
        glow = blend(Color.WHITE, accent, 0.45f)
        heroTint = blend(Color.WHITE, accent, cfg.tint / 100f)
    }

    fun applyConfig(c: Cfg) {
        val reweigh = c.weight != cfg.weight || c.font != cfg.font || c.heroFont != cfg.heroFont
        cfg = c
        reel = c.reel
        leadMs = c.lead.toLong()
        if (reweigh) {
            lf = Fonts.of(c.font)
            hf = Fonts.of(c.heroFont.ifEmpty { c.font })
            tfBold = Fonts.face(context, lf, c.weight)
            tfBlack = Fonts.face(context, hf, min(900, c.weight + 150))
            tfLight = Fonts.face(context, lf, 300)
            pLyric.typeface = tfBold
            pNext.typeface = Fonts.face(context, lf, 480)
        }
        heroTint = blend(Color.WHITE, accent, c.tint / 100f)
        comps.clear()
        reelIdx = Int.MIN_VALUE
        computeMetrics()
    }

    fun setPlaying(p: Boolean) {
        if (!p && playing) pausedSince = SystemClock.uptimeMillis()
        if (!p && pausedSince == 0L) pausedSince = SystemClock.uptimeMillis()
        playing = p
    }

    fun setLyrics(l: Lyrics?, stillSearching: Boolean) {
        searching = stillSearching
        val target = if (hasPending) pending else lyrics
        if (l === target) return
        if (lyrics == null && !hasPending) install(l) else { pending = l; hasPending = true }
    }

    private fun install(l: Lyrics?) {
        lyrics = l
        hasPending = false
        pending = null
        userScroll = 0f
        relayout()
    }

    // --------------------------------------------------------------- layout

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        computeMetrics()
    }

    private fun computeMetrics() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        land = w > h * 1.1f
        ts = (if (land) min(h * 0.088f, w * 0.042f) else min(w * 0.080f, h * 0.048f)) * cfg.textSize / 100f * Fonts.of(cfg.font).scale
        padL = (if (land) w * 0.085f else w * 0.08f) + inL
        padR = (if (land) w * 0.12f else w * 0.08f) + inR
        maxW = w - padL - padR
        gapY = ts * 0.62f
        relayout()
        buildTitle()
    }

    private fun relayout() {
        val l = lyrics
        if (l == null || maxW <= 0f) { ll = emptyArray(); return }
        val indic = l.lines.any { line -> line.words.any { w -> w.text.any { it in 'ऀ'..'෿' } } }
        pLyric.textSize = ts
        ascent = -pLyric.fontMetrics.ascent
        rowH = ts * (if (indic) 1.42f else 1.2f)
        val space = pLyric.measureText(" ")
        ll = Array(l.lines.size) { layoutLine(l.lines[it], space) }
        comps.clear()
        reelIdx = Int.MIN_VALUE
    }

    private fun layoutLine(line: Line, space: Float): LL {
        if (line.gap) return LL(line, emptyArray(), 0)
        val boxes = ArrayList<WB>()
        val ws = line.words
        var x = 0f
        var row = 0
        var i = 0
        while (i < ws.size) {
            // a "unit" = tokens glued together without spaces (syllables of one word)
            var j = i
            while (j < ws.size - 1 && !ws[j].space && !Parse.isCjkWord(ws[j]) && !Parse.isCjkWord(ws[j + 1])) j++
            var uw = 0f
            for (k in i..j) uw += pLyric.measureText(ws[k].text)
            if (x > 0f && x + uw > maxW) { row++; x = 0f }
            for (k in i..j) {
                val ww = pLyric.measureText(ws[k].text)
                if (x > 0f && x + ww > maxW) { row++; x = 0f }
                boxes += WB(ws[k], x, ww, row)
                x += ww
            }
            if (ws[j].space) x += space
            i = j + 1
        }
        return LL(line, boxes.toTypedArray(), row + 1)
    }

    private fun buildTitle() {
        val t = track ?: return
        if (maxW <= 0f) return
        pTitle.textSize = ts * 1.3f
        titleLayout = StaticLayout.Builder.obtain(t.title, 0, t.title.length, pTitle, maxW.toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 0.98f)
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    // ----------------------------------------------------------------- frame

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f).coerceIn(0f, 0.06f)
        lastFrame = now
        val t = timeProvider()

        val shownLyrics = if (hasPending) pending else lyrics
        mode = when {
            !access || track == null -> Mode.IDLE
            !playing && now - pausedSince > 20_000 -> Mode.IDLE
            shownLyrics != null -> Mode.LYRICS
            else -> Mode.CARD
        }

        // one scene fades out before the next fades in
        aIdle = approach(aIdle, if (mode == Mode.IDLE && aCard < 0.15f && aLyr < 0.15f) 1f else 0f, dt, 0.30f)
        aCard = approach(aCard, if (mode == Mode.CARD && aIdle < 0.15f && aLyr < 0.15f) 1f else 0f, dt, 0.28f)
        val lyrTarget = if (mode == Mode.LYRICS && !hasPending && aIdle < 0.15f && aCard < 0.15f) 1f else 0f
        aLyr = approach(aLyr, lyrTarget, dt, if (lyrTarget > 0f) 0.30f else 0.12f)
        if (hasPending && aLyr < 0.02f) install(pending)
        aCtl = approach(aCtl, if (now < ctlUntil) 1f else 0f, dt, 0.2f)
        aHud = approach(aHud, if (now < hudUntil || now < ctlUntil) 1f else 0f, dt, 0.4f)
        aPause = approach(aPause, if (playing) 1f else 0.45f, dt, 0.35f)
        if (!dragging && now - userAt > 2500) userScroll = approach(userScroll, 0f, dt, 0.35f)

        c.drawColor(Color.BLACK)
        val br = cfg.bright / 100f
        glowOn = cfg.backdrop > 0 && accent != Accent.DEFAULT
        drawBackdrop(c, max(aLyr, aCard) * br, now)
        if (aIdle > 0.004f) drawIdle(c, aIdle * br)
        if (aCard > 0.004f) drawCard(c, aCard * br, now)
        if (aLyr > 0.004f && ll.isNotEmpty()) {
            if (reelActive) drawReel(c, aLyr * aPause * br, t, dt, now) else drawLyrics(c, aLyr * aPause * br, t, dt, now)
        }
        if (aCtl > 0.01f && mode != Mode.IDLE) drawScrim(c)
        drawHud(c, t)
        if (aCtl > 0.01f && mode == Mode.IDLE) drawIdleControls(c, aCtl * br)
        drawNotice(c, now)

        if (mode == Mode.IDLE && now - noticeAt > 2600 && aCard < 0.004f && aLyr < 0.004f && aIdle > 0.995f && aCtl < 0.004f) {
            postInvalidateDelayed(80)
        } else postInvalidateOnAnimation()
    }

    // -------------------------------------------------------------- backdrop

    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var glowShader: RadialGradient? = null
    private var glowKey = 0L

    /** A dim, slowly drifting wash of the album colour behind the words (0 = pure black). */
    private fun drawBackdrop(c: Canvas, a: Float, now: Long) {
        // no cover art = no colour to show; stay pure black
        if (cfg.backdrop <= 0 || a < 0.004f || accent == Accent.DEFAULT) return
        val w = width.toFloat()
        val h = height.toFloat()
        val r = max(w, h) * 0.55f
        val key = accent.toLong() shl 32 or r.toLong()
        if (glowShader == null || key != glowKey) {
            glowKey = key
            // the accent is a light pastel (good for text); a glow on black wants the saturated hue
            val hsv = FloatArray(3)
            Color.colorToHSV(accent, hsv)
            hsv[1] = min(1f, hsv[1] * 1.7f + 0.15f)
            hsv[2] = 1f
            val col = Color.HSVToColor(hsv)
            glowShader = RadialGradient(0f, 0f, r, intArrayOf(col, withAlpha(col, 0.35f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        }
        pGlow.shader = glowShader
        val k = (cfg.backdrop / 100f).coerceAtMost(0.4f) * a
        val sec = now / 1000.0
        // two blobs on slow, unrelated orbits so it never looks like it repeats
        val x1 = w * (0.30f + 0.10f * sin(sec * 2 * PI / 47.0).toFloat())
        val y1 = h * (0.38f + 0.12f * cos(sec * 2 * PI / 61.0).toFloat())
        val x2 = w * (0.74f + 0.08f * cos(sec * 2 * PI / 53.0).toFloat())
        val y2 = h * (0.70f + 0.10f * sin(sec * 2 * PI / 71.0).toFloat())
        pGlow.alpha = a255(k)
        c.save(); c.translate(x1, y1); c.drawCircle(0f, 0f, r, pGlow); c.restore()
        pGlow.alpha = a255(k * 0.6f)
        c.save(); c.translate(x2, y2); c.scale(0.8f, 0.8f); c.drawCircle(0f, 0f, r, pGlow); c.restore()
    }

    private fun drawNotice(c: Canvas, now: Long) {
        val age = now - noticeAt
        if (noticeText.isEmpty() || age > 2600) return
        val a = min(1f, age / 150f) * min(1f, (2600 - age) / 450f) * (cfg.bright / 100f)
        val w = width.toFloat()
        val h = height.toFloat()
        pSemi.textSize = min(w, h) * 0.034f
        pSemi.letterSpacing = 0.06f
        val s = TextUtils.ellipsize(noticeText, pSemi, w * 0.8f, TextUtils.TruncateAt.END).toString()
        val tw = pSemi.measureText(s)
        val y = inT + h * 0.085f
        pFill.color = Color.rgb(24, 24, 24)
        pFill.alpha = a255(0.92f * a)
        val px = pSemi.textSize * 0.9f
        c.drawRoundRect((w - tw) / 2f - px, y - pSemi.textSize * 1.25f, (w + tw) / 2f + px, y + pSemi.textSize * 0.6f,
            pSemi.textSize, pSemi.textSize, pFill)
        pSemi.color = Color.WHITE
        pSemi.alpha = a255(0.9f * a)
        c.drawText(s, (w - tw) / 2f, y, pSemi)
        pSemi.letterSpacing = 0f
    }

    // ---------------------------------------------------------------- lyrics

    private fun drawLyrics(c: Canvas, alpha: Float, t: Long, dt: Float, now: Long) {
        val lyr = lyrics ?: return
        val lines = ll
        val plain = lyr.sync == Sync.PLAIN
        val h = height.toFloat()

        var idx = -1
        if (!plain) for (i in lines.indices) { if (lines[i].line.start <= t) idx = i else break }

        for (i in lines.indices) {
            val L = lines[i]
            L.act = approach(L.act, if (i == idx) 1f else 0f, dt, if (i == idx) 0.16f else 0.34f)
        }

        var y = 0f
        for (L in lines) {
            L.top = y
            if (L.line.gap) {
                val e = ease(L.act)
                L.h = ts * 1.05f * e
                y += L.h + gapY * e
            } else {
                L.h = L.rows * rowH
                y += L.h + gapY
            }
        }
        val contentH = y
        val focus = if (idx >= 0) idx else 0
        val anchor = h * (if (land) 0.36f else 0.33f)
        val target = if (plain) {
            val d = track?.durationMs ?: 0L
            val f = if (d > 0) (t.toFloat() / d).coerceIn(0f, 1f) else 0f
            -h * 0.3f + f * max(0f, contentH - h * 0.4f)
        } else lines[focus].top - anchor

        // each line chases the target with a slightly longer lag the further down it is:
        // this is what makes the text "flow" like a wave instead of jumping
        for (i in lines.indices) {
            val L = lines[i]
            if (L.ys.isNaN()) L.ys = target
            else {
                val k = i - focus
                val tau = 0.26f + (if (k > 0) min(k, 8) * 0.032f else 0f)
                L.ys = approach(L.ys, target, dt, tau)
            }
        }

        for (i in lines.indices) {
            val L = lines[i]
            val sy = L.top - L.ys - userScroll
            if (sy > h + rowH || sy + L.h < -rowH) continue
            val fade = edge(sy + max(L.h, rowH * 0.5f) / 2f, h)
            if (fade <= 0.01f) continue
            if (L.line.gap) { drawDots(c, L, sy, t, now, alpha * fade); continue }
            val dist = abs(i - focus)
            val base = if (plain) 0.62f
            else (if (i < focus) 0.20f else 0.30f) * (1f - 0.07f * min(dist, 6))
            val act = if (plain) 0f else L.act
            val sc = if (plain) 1f else 0.93f + 0.07f * ease(act)
            c.save()
            c.translate(padL, sy)
            if (sc != 1f) c.scale(sc, sc)
            for (b in L.boxes) drawWord(c, b, base, act, t, alpha * fade)
            c.restore()
        }
    }

    private fun drawWord(c: Canvas, b: WB, base: Float, act: Float, t: Long, mul: Float) {
        val w = b.w
        val by = b.row * rowH + ascent
        pLyric.shader = null
        if (act < 0.01f) {
            pLyric.color = gray(base * mul)
            c.drawText(w.text, b.x, by, pLyric)
            return
        }
        val dur = max(1L, w.end - w.start)
        val p = ((t - w.start).toFloat() / dur).coerceIn(0f, 1f)
        val hi = lerp(base, 1f, act)
        val lo = lerp(base, 0.34f, act)
        val lift = ts * 0.05f * easeOut(p) * act
        val g = if (cfg.glow && dur >= 900 && p > 0f && p < 1f) sin(PI.toFloat() * p) else 0f

        c.save()
        if (g > 0f) {
            val s = 1f + 0.045f * g * act
            c.scale(s, s, b.x + b.width / 2f, by - ts * 0.35f)
        }
        when {
            p >= 1f -> pLyric.color = gray(hi * mul)
            p <= 0f -> pLyric.color = gray(lo * mul)
            else -> {
                // soft-edged karaoke wipe moving through the word
                val f = ts * 0.45f
                val e = b.x - f + p * (b.width + 2f * f)
                pLyric.color = Color.WHITE
                pLyric.shader = LinearGradient(
                    e - f, 0f, e + f, 0f, gray(hi * mul), gray(lo * mul), Shader.TileMode.CLAMP
                )
            }
        }
        if (g > 0f) pLyric.setShadowLayer(ts * 0.45f * g + 0.5f, 0f, 0f, withAlpha(glow, 0.65f * g * act * mul))
        c.drawText(w.text, b.x, by - lift, pLyric)
        if (g > 0f) pLyric.clearShadowLayer()
        pLyric.shader = null
        c.restore()
    }

    private fun drawDots(c: Canvas, L: LL, sy: Float, t: Long, now: Long, mul: Float) {
        val e = ease(L.act)
        if (e < 0.02f) return
        val line = L.line
        val span = max(1L, line.end - line.start)
        val gp = ((t - line.start).toFloat() / span).coerceIn(0f, 1f)
        val tail = ((line.end - t) / 450f).coerceIn(0f, 1f)
        val breathe = 1f + 0.12f * sin((now % 1900) / 1900f * 2f * PI.toFloat())
        val r = ts * 0.12f
        val cy = sy + L.h / 2f
        for (k in 0 until 3) {
            val fill = (gp * 3f - k).coerceIn(0f, 1f)
            pFill.color = glow
            pFill.alpha = a255((0.22f + 0.78f * fill) * e * mul)
            c.drawCircle(padL + r + k * r * 3.4f, cy, r * breathe * e * (0.35f + 0.65f * tail), pFill)
        }
    }

    // ------------------------------------------------------------------ reel
    // Kinetic typography. Every phrase becomes a "scene" with its own layout and motion
    // language. Words appear only when they're sung, so nothing piles up on screen.

    /** true = kinetic "reel" typography, false = classic scrolling lyrics. */
    var reel = cfg.reel

    /** How far the clock runs ahead of the audio. Sung-moment effects subtract this. */
    var leadMs = cfg.lead.toLong()

    private val reelActive get() = reel && lyrics != null && lyrics!!.sync != Sync.PLAIN

    private var tfLight = Fonts.face(ctx, lf, 300)
    private var tfBlack = Fonts.face(ctx, hf, min(900, cfg.weight + 150))
    private val pReel = paint(tfBold)
    private val pNext = paint(Fonts.face(ctx, lf, 480))
    private val rb = Rect()
    private var heroTint = Color.WHITE

    private class RU(var text: String, val start: Long, val end: Long, val seed: Int) {
        var kind = NORMAL
        val latin = text.all { it.code < 0x250 || !it.isLetter() }
        var size = 0f
        var w = 0f
        var cx = 0f
        var base = 0f
        var rot = 0f
        var next = Long.MAX_VALUE
        var rx = 0f
        var ry = 0f
    }

    private class Row(val units: List<RU>) {
        var size = 0f
        var nat = 1f
        var funcOnly = false
        var hero = false
        var asc = 0f
        var desc = 0f
    }

    private class Scene(val units: Array<RU>, val type: Int, val start: Long, val end: Long, val tilt: Float, val cy: Float)

    private val comps = HashMap<Int, Scene>()
    private var reelIdx = Int.MIN_VALUE
    private var reelPrev = -1
    private var enterAt = 0L
    private var exitAt = 0L
    private var aDots = 0f
    private var aIntro = 0f
    private var introAt = 0L

    private val stopWords = hashSetOf(
        "a", "an", "the", "and", "or", "but", "to", "of", "in", "on", "at", "for", "with", "from", "by",
        "is", "am", "are", "was", "were", "be", "been", "i", "i'm", "im", "i've", "i'll", "i'd", "you",
        "you're", "your", "my", "me", "we", "our", "us", "it", "it's", "its", "this", "that", "so", "as",
        "if", "oh", "ooh", "yeah", "do", "just", "like", "up", "all", "no", "not", "now", "then", "when",
        "what", "into", "out", "he", "she", "his", "her", "they", "them", "got", "can", "will",
        "hai", "hain", "ka", "ki", "ke", "ko", "se", "mein", "main", "na", "ne", "toh", "bhi", "ho",
        "tu", "tum", "hum", "ye", "yeh", "wo", "woh", "jo", "par", "aur", "kya", "hi", "mera", "meri", "tera", "teri",
        "है", "हैं", "का", "की", "के", "को", "से", "में", "मैं", "ना", "ने", "तो", "भी", "हो", "तू", "तुम",
        "हम", "ये", "वो", "जो", "पर", "और", "क्या", "ही"
    )
    private val punct = ",.!?;:\"()[]-–—…‘’“”'¿¡"

    private fun isFunc(s: String): Boolean {
        val k = s.lowercase(Locale.ROOT).trim { it in punct }
        return k.length <= 1 || k in stopWords
    }

    /** Tracking breaks shaping in complex scripts (Devanagari etc.), so only Latin gets it. */
    private fun style(kind: Int, size: Float, latin: Boolean = true) {
        val tr = cfg.tracking / 100f
        when (kind) {
            FUNC -> {
                pReel.typeface = tfLight
                pReel.textSize = size * (if (latin) 0.5f else 0.62f) * lf.scale
                pReel.letterSpacing = if (!latin) 0f else (if (capsOn) 0.14f else 0.03f) + lf.track + tr
            }
            HERO -> {
                pReel.typeface = tfBlack; pReel.textSize = size * hf.scale
                pReel.letterSpacing = if (latin) -0.025f + hf.track + tr else 0f
            }
            else -> {
                pReel.typeface = tfBold; pReel.textSize = size * lf.scale
                pReel.letterSpacing = if (latin) -0.015f + lf.track + tr else 0f
            }
        }
    }

    private val capsOn get() = cfg.caps && lf.caps

    private fun measure(u: RU, size: Float): Float {
        style(u.kind, size, u.latin)
        return pReel.measureText(u.text)
    }

    /** Deterministic pseudo-random 0..1 so a phrase always animates the same way. */
    private fun rand(seed: Int, k: Int): Float {
        var x = seed * 1103515245 + k * 12345 + 0x2545F491
        x = x xor (x ushr 13); x *= 0x5bd1e995; x = x xor (x ushr 15)
        return ((x ushr 8) and 0xFFFF) / 65535f
    }

    private fun sgn(seed: Int, k: Int) = if (rand(seed, k) < 0.5f) -1f else 1f

    /**
     * Spring 0 -> 1. [damp] is the scene's natural character; the user's bounce setting
     * pulls it toward critically damped (no overshoot at all) and speed scales [freq].
     */
    private fun spring(tSec: Float, freq: Float = 2.3f, damp: Float = 0.5f): Float {
        if (tSec <= 0f) return 0f
        val k = cfg.bounce / 100f
        val z = (1f - k * (1f - damp * 0.75f)).coerceIn(0.2f, 1f)
        val w0 = 2f * PI.toFloat() * freq * cfg.speed / 100f
        if (z >= 0.999f) return 1f - exp(-w0 * tSec) * (1f + w0 * tSec)
        val wd = w0 * sqrt(1f - z * z)
        return 1f - exp(-z * w0 * tSec) * (cos(wd * tSec) + (z * w0 / wd) * sin(wd * tSec))
    }

    private var tScale = 1f

    private fun scene(i: Int): Scene? {
        comps[i]?.let { return it }
        val line = lyrics?.lines?.getOrNull(i) ?: return null
        if (line.gap || line.words.isEmpty() || width <= 0) return null
        return buildScene(line, i).also { comps[i] = it }
    }

    private fun buildScene(line: Line, idx: Int): Scene {
        val ws = line.words
        val us = ArrayList<RU>()
        var i = 0
        while (i < ws.size) {
            var j = i
            while (j < ws.size - 1 && !ws[j].space && !Parse.isCjkWord(ws[j]) && !Parse.isCjkWord(ws[j + 1])) j++
            val text = buildString { for (k in i..j) append(ws[k].text) }
            us += RU(text, ws[i].start, ws[j].end, idx * 7919 + us.size * 104729 + text.hashCode())
            i = j + 1
        }
        for (k in 0 until us.size - 1) us[k].next = us[k + 1].start
        val n = us.size
        for (u in us) u.kind = if (isFunc(u.text)) FUNC else NORMAL
        if (n == 1) us[0].kind = HERO else {
            var best = -1
            var bs = -1.0
            for ((k, u) in us.withIndex()) if (u.kind != FUNC) {
                val letters = u.text.count { it.isLetterOrDigit() }.coerceAtLeast(1)
                val sc = letters * (1.0 + (u.end - u.start) / 700.0)
                if (sc > bs) { bs = sc; best = k }
            }
            if (best >= 0) us[best].kind = HERO
        }
        if (capsOn) for (u in us) if (u.kind == FUNC && u.latin) u.text = u.text.uppercase(Locale.getDefault())

        val w = width.toFloat()
        val h = height.toFloat()
        val d = min(w, h)
        val hero = us.firstOrNull { it.kind == HERO }
        val avg = (line.end - line.start).toFloat() / max(1, n)
        fun ok(t: Int) = when (t) {
            SC_FLASH -> n <= 6 && avg >= 260f
            SC_VERT -> land && hero != null && hero.text.length >= 4 && n in 3..9
            SC_FLAP -> n <= 9 && us.sumOf { it.text.length } <= 42
            else -> true
        }
        val list = SCENES.filter { it in cfg.scenes }.ifEmpty { listOf(SC_TILT) }
        val seed = abs((track?.key ?: "").hashCode() % list.size)
        var type = -1
        for (k in list.indices) {
            val c = list[(idx + seed + k) % list.size]
            if (ok(c)) { type = c; break }
        }
        if (type < 0) type = list.firstOrNull { it != SC_VERT && it != SC_FLAP } ?: SC_TILT
        if (type == SC_FLAP) for (u in us) if (u.latin) u.text = u.text.uppercase(Locale.getDefault())
        tScale = cfg.textSize / 100f

        val cy = h * (if (land) 0.46f else 0.44f)
        val maxH = min(h * (if (land) 0.64f else 0.56f) * tScale, h * 0.80f)
        var tilt = 0f
        when (type) {
            SC_FLASH -> layoutFlash(us, w, cy, d)
            SC_VERT -> layoutVert(us, w, h, d)
            else -> {
                val frac = when (type) {
                    SC_TILT -> 0.70f
                    SC_FLAP -> if (land) 0.70f else 0.80f
                    else -> if (land) 0.76f else 0.84f
                }
                val bw = min((w - inL - inR) * frac * tScale, (w - inL - inR) * 0.94f)
                val x0 = (w - bw) / 2f
                val rows = rowsFor(us, if (land) 2 else 1, if (land) 16 else 10)
                layoutStack(rows, x0, x0 + bw, cy, maxH, if (type == SC_TILT || type == SC_TYPE) 1 else 0, d)
                if (type == SC_TILT) tilt = if (idx % 2 == 0) -7f else 6f
                if (type == SC_CASCADE) for (u in us) {
                    u.rot = (rand(u.seed, 1) - 0.5f) * 8f
                    u.cx += (rand(u.seed, 2) - 0.5f) * d * 0.02f
                }
            }
        }
        for (u in us) {
            val dx = u.cx - w / 2f
            val dy = (u.base - u.size * 0.35f) - cy
            val l = max(1f, sqrt(dx * dx + dy * dy))
            u.rx = if (l > 2f) dx / l else sgn(u.seed, 9)
            u.ry = dy / l
        }
        return Scene(us.toTypedArray(), type, line.start, line.end, tilt, cy)
    }

    /** Small words ride along with the next big word; the hero always gets its own row. */
    private fun rowsFor(us: List<RU>, maxContent: Int, maxChars: Int): List<Row> {
        val chunks = ArrayList<MutableList<RU>>()
        var pend = ArrayList<RU>()
        for (u in us) {
            pend += u
            if (u.kind != FUNC) { chunks += pend; pend = ArrayList() }
        }
        if (pend.isNotEmpty()) { if (chunks.isEmpty()) chunks += pend else chunks.last().addAll(pend) }
        val rows = ArrayList<Row>()
        var cur = ArrayList<RU>()
        var content = 0
        var chars = 0
        fun flush() {
            if (cur.isNotEmpty()) rows += Row(cur)
            cur = ArrayList(); content = 0; chars = 0
        }
        for (ch in chunks) {
            val hi = ch.indexOfFirst { it.kind == HERO }
            if (hi >= 0) {
                flush()
                val pre = ch.subList(0, hi).toList()
                val post = ch.subList(hi + 1, ch.size).toList()
                if (pre.isNotEmpty() && pre.sumOf { it.text.length } > 7) rows += Row(pre)
                rows += Row(if (pre.isNotEmpty() && pre.sumOf { it.text.length } <= 7) pre + ch[hi] else listOf(ch[hi]))
                if (post.isNotEmpty()) { cur.addAll(post); chars += post.sumOf { it.text.length } }
                continue
            }
            val cc = ch.sumOf { it.text.length }
            if (cur.isNotEmpty() && (content + 1 > maxContent || chars + cc > maxChars)) flush()
            cur.addAll(ch); content++; chars += cc
        }
        flush()
        for (r in rows) {
            r.funcOnly = r.units.all { it.kind == FUNC }
            r.hero = r.units.any { it.kind == HERO }
        }
        return rows
    }

    /** Real ascender/descender extents so stacked rows sit tight but never collide. */
    /** Measures the row's real ink extents in the chosen font, so any typeface stacks tight without collisions. */
    private fun metrics(r: Row) {
        var asc = 0f
        var desc = 0f
        for (u in r.units) {
            style(u.kind, r.size, u.latin)
            pReel.getTextBounds(u.text, 0, u.text.length, rb)
            asc = max(asc, -rb.top.toFloat())
            desc = max(desc, rb.bottom.toFloat())
        }
        r.asc = max(asc, r.size * 0.3f)
        r.desc = max(desc, r.size * 0.04f)
    }

    private fun layoutStack(rows: List<Row>, x0: Float, x1: Float, cy: Float, maxH: Float, align: Int, d: Float) {
        if (rows.isEmpty()) return
        val bw = x1 - x0
        val ref = 100f
        for (r in rows) {
            var nat = 0f
            for ((k, u) in r.units.withIndex()) {
                u.w = measure(u, ref)
                nat += u.w
                if (k > 0) nat += ref * 0.24f
            }
            r.nat = max(nat, 1f)
            val mx = d * when {
                r.hero -> if (land) 0.34f else 0.27f
                r.funcOnly -> 0.15f
                else -> if (land) 0.17f else 0.16f
            }
            r.size = (bw / r.nat * ref).coerceIn(d * 0.045f, max(d * 0.045f, mx * tScale))
        }
        val gap = d * 0.04f
        val gaps = gap * (rows.size - 1)
        fun total(): Float {
            var tt = 0f
            for (r in rows) { metrics(r); tt += r.asc + r.desc }
            return tt + gaps
        }
        var tot = total()
        if (tot > maxH) {
            val f = ((maxH - gaps) / max(1f, tot - gaps)).coerceAtLeast(0.25f)
            for (r in rows) r.size *= f
            tot = total()
        }
        var y = cy - tot / 2f
        for (r in rows) {
            val base = y + r.asc
            val rowW = r.nat * r.size / ref
            var x = if (align == 0) x0 + (bw - rowW) / 2f else x0
            for ((k, u) in r.units.withIndex()) {
                if (k > 0) x += r.size * 0.24f
                u.size = r.size
                u.w = u.w * r.size / ref
                u.cx = x + u.w / 2f
                u.base = base
                u.rot = 0f
                x += u.w
            }
            y = base + r.desc + gap
        }
    }

    private fun layoutFlash(us: List<RU>, w: Float, cy: Float, d: Float) {
        val ref = 100f
        for (u in us) {
            val nat = max(1f, measure(u, ref))
            val mx = d * when (u.kind) { HERO -> 0.46f; FUNC -> 0.60f; else -> 0.38f }
            u.size = (min(w * 0.72f * tScale, w * 0.94f) / nat * ref).coerceIn(d * 0.10f, max(d * 0.10f, mx * tScale))
            u.w = nat * u.size / ref
            val disp = if (u.kind == FUNC) u.size * (if (u.latin) 0.5f else 0.62f) else u.size
            u.cx = w / 2f
            u.base = cy + disp * 0.35f
            u.rot = sgn(u.seed, 3) * (1.5f + 3f * rand(u.seed, 4))
        }
    }

    private fun layoutVert(us: List<RU>, w: Float, h: Float, d: Float) {
        val hero = us.first { it.kind == HERO }
        val ref = 100f
        val nat = max(1f, measure(hero, ref))
        hero.size = min(min(h * 0.78f * tScale, h * 0.92f) / nat * ref, d * 0.40f * tScale)
        hero.w = nat * hero.size / ref
        val xh = inL + w * 0.07f + hero.size * 0.42f
        hero.cx = xh
        hero.base = h * 0.5f + hero.size * 0.35f
        hero.rot = -90f
        val rows = rowsFor(us.filter { it !== hero }, 2, 14)
        val x0 = xh + hero.size * 0.62f + d * 0.06f
        layoutStack(rows, x0, w - inR - w * 0.07f, h * 0.47f, h * 0.70f, 1, d)
    }

    private fun drawReel(c: Canvas, alpha: Float, t: Long, dt: Float, now: Long) {
        val lines = lyrics?.lines ?: return
        var idx = -1
        for (i in lines.indices) { if (lines[i].start <= t) idx = i else break }
        if (idx != reelIdx) {
            if (reelIdx != Int.MIN_VALUE) { reelPrev = reelIdx; exitAt = now } else exitAt = 0L
            reelIdx = idx
            enterAt = now
        }
        val cur = lines.getOrNull(idx)
        val inGap = cur == null || cur.gap
        val intro = cfg.intro && (idx < 0 || (idx == 0 && cur!!.gap))
        aDots = approach(aDots, if (inGap) 1f else 0f, dt, if (inGap) 0.25f else 0.05f)
        if (intro && aIntro < 0.02f) introAt = now
        aIntro = approach(aIntro, if (intro) 1f else 0f, dt, if (intro) 0.35f else 0.06f)

        val ex = (now - exitAt) / cfg.exitMs.toFloat()
        if (ex in 0f..1f && reelPrev >= 0 && reelPrev != idx) scene(reelPrev)?.let { drawScene(c, it, t, now, alpha, ex) }
        if (!inGap) scene(idx)?.let { drawScene(c, it, t, now, alpha, -1f) }
        if (aDots > 0.01f) drawReelDots(c, if (cur != null && cur.gap) cur else null, t, now, alpha * aDots)
        if (aIntro > 0.01f) drawIntro(c, alpha * aIntro)

        var n = idx + 1
        while (n < lines.size && lines[n].gap) n++
        if (cfg.nextLine) lines.getOrNull(n)?.let { drawNext(c, it, now, alpha * (0.26f + 0.20f * aDots)) }
    }

    private fun drawScene(c: Canvas, sc: Scene, t: Long, now: Long, alpha: Float, exit: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = min(w, h)
        val twoPi = 2f * PI.toFloat()
        val lineP = ((t - sc.start).toFloat() / max(1500L, sc.end - sc.start + 1500L)).coerceIn(0f, 1f)
        c.save()
        val zoom = if (cfg.drift) 1f + 0.03f * easeInOut(lineP) else 1f
        val m = cfg.motion / 100f
        val spd = cfg.speed / 100f
        c.scale(zoom, zoom, w / 2f, sc.cy)
        if (sc.tilt != 0f) c.rotate(sc.tilt, w / 2f, sc.cy)

        var latest = -1
        for ((k, u) in sc.units.withIndex()) if (t >= u.start) latest = k

        for ((k, u) in sc.units.withIndex()) {
            if (t < u.start) continue
            if (sc.type == SC_FLASH && k < latest - 1) continue
            val te = (t - u.start) / 1000f
            var a = alpha * (te * spd / 0.08f).coerceIn(0f, 1f)
            var tx = 0f
            var ty = 0f
            var rot = u.rot
            var skx = 0f
            var sx = 1f
            var sy = 1f
            val sg = sgn(u.seed, 5)
            val s = spring(te)
            val inv = 1f - s
            val hero = u.kind == HERO

            // entrance
            when (sc.type) {
                SC_SLAM -> if (hero) {
                    sy = spring(te, 2.0f, 0.4f)
                    sx = 1f + 0.35f * (1f - sy)
                    rot += sg * 8f * inv
                } else {
                    val f = 1f + 1.5f * inv
                    sx = f; sy = f
                    rot += sg * (16f + 12f * rand(u.seed, 6)) * inv
                    skx = -0.3f * sg * inv
                }
                SC_FLASH -> {
                    val f = 1f + 0.9f * inv
                    sx = f; sy = f
                    rot += sg * 16f * inv
                    skx = -0.35f * inv
                    if (k == latest - 1 && t >= u.next) {
                        val x = ((t - u.next) * spd / 260f).coerceIn(0f, 1f)
                        a *= 1f - x
                        sx *= 1f - 0.4f * x; sy *= 1f - 0.4f * x
                        ty -= d * 0.14f * x
                        rot += sg * 10f * x
                    }
                }
                SC_TILT -> {
                    val sl = 1f - spring(te, 2.4f, 0.8f)
                    tx = d * 0.75f * sl
                    skx = -0.6f * inv
                }
                SC_VERT -> if (hero) {
                    ty = h * 0.7f * inv
                } else {
                    val sl = 1f - spring(te, 2.4f, 0.8f)
                    tx = d * 0.6f * sl
                    skx = -0.55f * inv
                }
                SC_CASCADE -> {
                    val s2 = spring(te, 1.9f, 0.36f)
                    ty = -d * 0.8f * (1f - s2)
                    rot += sg * (35f + 35f * rand(u.seed, 7)) * (1f - s2)
                }
                SC_ZOOM -> {
                    val f = 0.1f + 0.9f * s
                    sx = f; sy = f
                    rot += sg * 50f * inv
                }
                SC_TYPE -> { } // letters appear one by one at draw time
                SC_FLAP -> ty = -d * 0.015f * inv
                SC_ORBIT -> {
                    // spirals in from outside its resting place
                    val s2 = spring(te, 1.5f, 0.75f)
                    val i2 = 1f - s2
                    val ang = sg * i2 * 2.4f
                    val vx = u.rx * d * 0.6f * i2
                    val vy = (u.ry + 0.35f * sg) * d * 0.6f * i2
                    tx += vx * cos(ang) - vy * sin(ang)
                    ty += vx * sin(ang) + vy * cos(ang)
                    val f = 0.35f + 0.65f * s2
                    sx = f; sy = f
                    rot += sg * 70f * i2
                }
            }

            // exit
            if (exit >= 0f) {
                val xe = exit * exit
                a *= (1f - exit) * (1f - exit)
                when (sc.type) {
                    SC_SLAM -> {
                        tx += u.rx * d * 0.6f * xe; ty += u.ry * d * 0.6f * xe
                        rot += sg * 50f * xe
                        sx *= 1f + 0.3f * xe; sy *= 1f + 0.3f * xe
                        a *= 1f - xe
                    }
                    SC_FLASH -> { a *= 1f - xe; sx *= 1f - 0.4f * xe; sy *= 1f - 0.4f * xe; ty -= d * 0.12f * xe }
                    SC_TILT -> { tx -= d * 1.0f * xe; skx += 0.6f * xe; a *= 1f - xe }
                    SC_VERT -> {
                        if (hero) ty -= h * 0.8f * xe else { tx += d * 0.8f * xe; skx -= 0.5f * xe }
                        a *= 1f - xe
                    }
                    SC_CASCADE -> { ty += d * 1.1f * xe; rot += sg * 70f * xe; a *= 1f - exit * xe }
                    SC_ZOOM -> { sx *= 1f + 2.2f * xe; sy *= 1f + 2.2f * xe; a *= 1f - xe }
                    SC_TYPE -> { a *= 1f - xe * 0.6f } // the line is backspaced away at draw time
                    SC_FLAP -> { sy *= max(0.02f, 1f - xe); a *= 1f - xe * 0.5f }
                    SC_ORBIT -> {
                        val ang = sg * xe * 1.8f
                        val vx = u.rx * d * 0.9f * xe
                        val vy = u.ry * d * 0.9f * xe
                        tx += vx * cos(ang) - vy * sin(ang)
                        ty += vx * sin(ang) + vy * cos(ang)
                        rot -= sg * 60f * xe
                        sx *= 1f - 0.5f * xe; sy *= 1f - 0.5f * xe
                        a *= 1f - xe
                    }
                }
            } else if (cfg.breathe && te > 0.5f) {
                // settled words keep breathing a little
                val ph = (u.seed and 0xFF) / 40f
                ty += sin(now / 1500f * twoPi + ph) * d * 0.004f
                rot += sin(now / 2300f * twoPi + ph) * 0.7f
            }
            if (m != 1f) {
                rot = u.rot + (rot - u.rot) * m
                skx *= m; tx *= m; ty *= m
                sx = 1f + (sx - 1f) * m; sy = 1f + (sy - 1f) * m
            }
            if (a < 0.004f) continue

            // the newest word is brightest; earlier ones step back
            val dimTo = 1f - cfg.dim / 100f
            var level = if (t < u.next) 1f else lerp(1f, dimTo, ((t - u.next) / 350f).coerceIn(0f, 1f))
            if (hero) level = max(level, 1f - (1f - dimTo) * 0.3f)
            if (sc.type == SC_FLASH) level = 1f

            val dur = max(1L, u.end - u.start)
            val rp = (t - leadMs - u.start).toFloat() / dur
            val long = dur >= 800
            if (long) { val st = 0.06f * easeInOut(rp.coerceIn(0f, 1f)); sx *= 1f + st }

            style(u.kind, u.size, u.latin)
            val disp = pReel.textSize
            val tw = pReel.measureText(u.text)
            val tint = if (hero) heroTint else Color.WHITE

            c.save()
            c.translate(u.cx + tx, u.base - disp * 0.35f + ty)
            if (rot != 0f) c.rotate(rot)
            if (skx != 0f) c.skew(skx, 0f)
            c.scale(sx, sy)
            pReel.shader = null
            val special = sc.type == SC_TYPE || sc.type == SC_FLAP
            if (long && rp < 1f && !special) {
                // held note: the word fills up as it is sung
                val p = rp.coerceIn(0f, 1f)
                val f = disp * 0.5f
                val e = -tw / 2f - f + p * (tw + 2f * f)
                pReel.color = Color.WHITE
                pReel.shader = LinearGradient(
                    e - f, 0f, e + f, 0f, fade(tint, level * a), fade(tint, 0.4f * level * a), Shader.TileMode.CLAMP
                )
            } else pReel.color = fade(tint, level * a)
            val g = if (cfg.glow && long && rp > 0f && rp < 1f) sin(PI.toFloat() * rp) else 0f
            if (g > 0f) pReel.setShadowLayer(disp * 0.2f * g + 0.5f, 0f, 0f, withAlpha(glow, 0.65f * g * a))
            val nn = u.text.length
            if (sc.type == SC_TYPE) {
                drawTyped(c, u, tw, disp, te, spd, exit, k == latest && exit < 0f, now, fade(tint, level * a))
            } else if (sc.type == SC_FLAP) {
                drawFlap(c, u, tw, disp, te, spd, a)
            } else if (cfg.wave && hero && u.latin && long && rp > 0f && rp < 1f && nn in 2..24) {
                val wave = rp * 1.25f - 0.12f
                val x0 = -tw / 2f
                for (q in 0 until nn) {
                    val dd = wave - q / (nn - 1f)
                    val bump = exp(-dd * dd / 0.018f)
                    val xq = x0 + pReel.getRunAdvance(u.text, 0, nn, 0, nn, false, q)
                    c.drawText(u.text, q, q + 1, xq, disp * 0.35f - bump * disp * 0.12f, pReel)
                }
            } else c.drawText(u.text, -tw / 2f, disp * 0.35f, pReel)
            if (g > 0f) pReel.clearShadowLayer()
            pReel.shader = null
            c.restore()
        }
        c.restore()
    }

    /** Typewriter: letters appear one at a time behind a block cursor; on exit they're backspaced. */
    private fun drawTyped(c: Canvas, u: RU, tw: Float, disp: Float, te: Float, spd: Float, exit: Float, cursor: Boolean, now: Long, col: Int) {
        val n = u.text.length
        val window = (min(u.next, u.start + 1200L) - u.start).coerceIn(150L, 1200L)
        val per = (window * 0.7f / max(1, n)).coerceIn(14f, 55f) / spd
        var k = if (!u.latin) n else min(n, (te * 1000f / per).toInt() + 1)
        if (exit >= 0f) k = min(k, (n * (1f - exit * 1.2f)).toInt().coerceAtLeast(0))
        pReel.color = col
        if (k > 0) c.drawText(u.text, 0, k, -tw / 2f, disp * 0.35f, pReel)
        if (cursor && (k < n || (now / 530) % 2 == 0L)) {
            val x = -tw / 2f + (if (k > 0) pReel.measureText(u.text, 0, k) else 0f) + disp * 0.05f
            pFill.color = col
            c.drawRect(x, disp * 0.35f - disp * 0.74f, x + disp * 0.085f, disp * 0.35f + disp * 0.06f, pFill)
        }
    }

    /** Split-flap board: each letter sits on its own tile and flips through the alphabet before landing. */
    private fun drawFlap(c: Canvas, u: RU, tw: Float, disp: Float, te: Float, spd: Float, a: Float) {
        val n = u.text.length
        val col = pReel.color
        val top = disp * 0.35f - disp * 0.93f
        val bot = disp * 0.35f + disp * 0.20f
        val mid = (top + bot) / 2f
        val tile = Color.rgb(24, 24, 24)
        if (!u.latin || n > 24) {
            // complex scripts can't be split into letters: the whole word flips down once
            val f = spring(te, 2.6f, 0.9f).coerceIn(0.02f, 1.2f)
            pFill.color = fade(tile, a)
            c.drawRoundRect(-tw / 2f - disp * 0.08f, top, tw / 2f + disp * 0.08f, bot, disp * 0.08f, disp * 0.08f, pFill)
            c.save(); c.scale(1f, f, 0f, mid)
            c.drawText(u.text, -tw / 2f, disp * 0.35f, pReel)
            c.restore()
            pFill.color = Color.BLACK
            c.drawRect(-tw / 2f - disp * 0.08f, mid - disp * 0.012f, tw / 2f + disp * 0.08f, mid + disp * 0.012f, pFill)
            return
        }
        val x0 = -tw / 2f
        val step = 55f / spd
        for (q in 0 until n) {
            val ch = u.text[q]
            val xq = x0 + pReel.getRunAdvance(u.text, 0, n, 0, n, false, q)
            val xr = x0 + pReel.getRunAdvance(u.text, 0, n, 0, n, false, q + 1)
            if (ch.isWhitespace()) continue
            val l = xq + disp * 0.012f
            val r = xr - disp * 0.012f
            pFill.color = fade(tile, a)
            c.drawRoundRect(l, top, r, bot, disp * 0.07f, disp * 0.07f, pFill)
            val settle = (0.20f + 0.06f * q) / spd
            pReel.color = col
            if (te < settle && ch.isLetterOrDigit()) {
                val tick = (te * 1000f / step).toInt()
                var rc = FLAP_POOL[(rand(u.seed, q * 31 + tick) * (FLAP_POOL.length - 1)).toInt()].toString()
                if (ch.isLowerCase()) rc = rc.lowercase(Locale.ROOT)
                val frac = (te * 1000f % step) / step
                c.save(); c.scale(1f, 0.3f + 0.7f * abs(cos(frac * PI.toFloat())), 0f, mid)
                c.drawText(rc, (l + r) / 2f - pReel.measureText(rc) / 2f, disp * 0.35f, pReel)
                c.restore()
            } else c.drawText(u.text, q, q + 1, xq, disp * 0.35f, pReel)
            pFill.color = Color.BLACK
            c.drawRect(l, mid - disp * 0.012f, r, mid + disp * 0.012f, pFill)
        }
    }

    private fun drawReelDots(c: Canvas, gap: Line?, t: Long, now: Long, a: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = min(w, h)
        val s = gap?.start ?: 0L
        val e = gap?.end ?: (lyrics?.lines?.firstOrNull { !it.gap }?.start ?: 1L)
        val gp = ((t - s).toFloat() / max(1L, e - s)).coerceIn(0f, 1f)
        val breathe = 1f + 0.14f * sin((now % 2000) / 2000f * 2f * PI.toFloat())
        val r = d * 0.016f
        val cy = lerp(h * 0.45f, h * 0.72f, aIntro)
        for (k in 0 until 3) {
            val fill = (gp * 3f - k).coerceIn(0f, 1f)
            val hop = max(0f, sin(now / 520f - k * 0.7f)) * r * 1.4f
            pFill.color = fade(glow, (0.22f + 0.78f * fill) * a)
            c.drawCircle(w / 2f + (k - 1) * r * 3.6f, cy - hop, r * breathe, pFill)
        }
    }

    private fun drawIntro(c: Canvas, a: Float) {
        val tr = track ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val d = min(w, h)
        val title = Txt.cleanTitle(tr.title)
        style(HERO, 100f)
        val w0 = max(1f, pReel.measureText(title))
        pReel.textSize = (w * 0.70f / w0 * 100f).coerceIn(d * 0.06f, d * 0.16f)
        val ti = easeOut(((now() - introAt) / 1600f).coerceIn(0f, 1f))
        val tLatin = title.all { it.code < 0x250 || !it.isLetter() }
        if (tLatin) pReel.letterSpacing = lerp(0.30f, -0.025f, ti)
        val bob = sin(now() / 2600f * 2f * PI.toFloat()) * d * 0.006f
        val tt = TextUtils.ellipsize(title, pReel, w * 0.86f, TextUtils.TruncateAt.END).toString()
        pReel.shader = null
        pReel.color = fade(heroTint, 0.95f * a)
        c.drawText(tt, (w - pReel.measureText(tt)) / 2f, h * 0.47f + bob, pReel)
        if (tr.artist.isNotBlank()) {
            style(FUNC, d * 0.07f)
            pReel.letterSpacing = 0.32f
            val ar = TextUtils.ellipsize(tr.artist.uppercase(Locale.getDefault()), pReel, w * 0.8f, TextUtils.TruncateAt.END).toString()
            pReel.color = gray(0.5f * a)
            c.drawText(ar, (w - pReel.measureText(ar)) / 2f, h * 0.47f + d * 0.10f, pReel)
        }
    }

    private fun drawNext(c: Canvas, line: Line, now: Long, a: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val e = easeOut(((now - enterAt - 250L) / 600f).coerceIn(0f, 1f))
        if (e <= 0f) return
        pNext.textSize = min(w, h) * 0.042f
        val s = TextUtils.ellipsize(line.text, pNext, w * 0.8f, TextUtils.TruncateAt.END).toString()
        pNext.color = gray(a * e)
        c.drawText(s, (w - pNext.measureText(s)) / 2f, h * 0.91f - inB, pNext)
    }

    private fun toggleStyle() {
        reel = !reel
        reelIdx = Int.MIN_VALUE
        aLyr = 0f
        listener?.onStyleChanged(reel)
    }

    // ------------------------------------------------------------------ card

    private fun drawCard(c: Canvas, a: Float, now: Long) {
        val tr = track ?: return
        val tl = titleLayout ?: return
        val h = height.toFloat()
        pSmall.textSize = ts * 0.58f
        val artistH = pSmall.textSize * 1.3f
        val statusSize = ts * 0.36f
        val blockH = tl.height + ts * 0.45f + artistH + ts * 1.2f + statusSize
        var y = (h - blockH) / 2f

        pFill.color = accent
        pFill.alpha = a255(0.95f * a)
        c.drawRoundRect(padL, y - ts * 0.75f, padL + ts * 0.85f, y - ts * 0.75f + 3f * dp, 2f * dp, 2f * dp, pFill)

        pTitle.alpha = a255(a)
        c.save()
        c.translate(padL, y)
        tl.draw(c)
        c.restore()
        y += tl.height + ts * 0.45f

        if (tr.artist.isNotBlank()) {
            pSmall.alpha = a255(0.58f * a)
            val art = TextUtils.ellipsize(tr.artist, pSmall, maxW, TextUtils.TruncateAt.END).toString()
            c.drawText(art, padL, y + pSmall.textSize, pSmall)
        }
        y += artistH + ts * 1.2f

        pSmall.textSize = statusSize
        pSmall.letterSpacing = 0.18f
        val status: String
        val sa: Float
        if (searching) {
            status = "FINDING LYRICS"
            sa = 0.22f + 0.22f * (0.5f + 0.5f * sin((now % 2200) / 2200f * 2f * PI.toFloat()))
        } else {
            status = "NO LYRICS FOUND  ·  TAP TO RETRY"
            sa = 0.30f
        }
        pSmall.alpha = a255(sa * a)
        c.drawText(status, padL, y + statusSize, pSmall)
        pSmall.letterSpacing = 0f
    }

    // ------------------------------------------------------------------ idle

    private val dateFmt = SimpleDateFormat("EEEE  ·  d MMMM", Locale.getDefault())

    private fun drawIdle(c: Canvas, a: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f) return
        val cal = Calendar.getInstance()
        val is24 = when (cfg.clock) { 1 -> false; 2 -> true; else -> DateFormat.is24HourFormat(context) }
        var hr = cal.get(if (is24) Calendar.HOUR_OF_DAY else Calendar.HOUR)
        if (!is24 && hr == 0) hr = 12
        val hh = if (is24) "%02d".format(hr) else hr.toString()
        val mm = "%02d".format(cal.get(Calendar.MINUTE))

        pClock.textSize = if (land) h * 0.40f else w * 0.30f
        val wH = pClock.measureText(hh)
        val wC = pClock.measureText(":")
        val wM = pClock.measureText(mm)

        // slow drift protects the AMOLED panel from burn-in
        val secs = SystemClock.elapsedRealtime() / 1000.0
        val dx = (sin(secs * 2 * PI / 97.0) * w * 0.035).toFloat()
        val dy = (cos(secs * 2 * PI / 131.0) * h * 0.035).toFloat()
        val cx = w / 2f + dx
        val cy = h / 2f + dy - (if (land) h * 0.04f else h * 0.03f)
        val base = cy + pClock.textSize * 0.36f

        var x = cx - (wH + wC + wM) / 2f
        pClock.alpha = a255(0.92f * a)
        c.drawText(hh, x, base, pClock)
        x += wH
        val ph = (System.currentTimeMillis() % 2000) / 2000f
        pClock.alpha = a255((0.30f + 0.45f * (0.5f + 0.5f * cos(ph * 2f * PI.toFloat()))) * a)
        c.drawText(":", x, base - pClock.textSize * 0.03f, pClock)
        x += wC
        pClock.alpha = a255(0.92f * a)
        c.drawText(mm, x, base, pClock)

        val small = min(w, h) * 0.030f
        pSmall.textSize = small
        pSmall.letterSpacing = 0.24f
        var ty = base + pClock.textSize * 0.20f + small * 1.6f
        if (cfg.date) {
            val date = dateFmt.format(cal.time).uppercase(Locale.getDefault())
            pSmall.alpha = a255(0.42f * a)
            c.drawText(date, cx - pSmall.measureText(date) / 2f, ty, pSmall)
        }
        pSmall.letterSpacing = 0.04f

        val tr = track
        val hints = ArrayList<Pair<String, Float>>()
        when {
            !access -> {
                hints += "tap to allow notification access" to 0.55f
                hints += "greyed out?  app info  →  ⋮  →  allow restricted settings" to 0.28f
            }
            tr != null && !playing -> hints += ("paused  ·  " + tr.title) to 0.30f
        }
        ty += small * 2.6f
        for ((s, al) in hints) {
            pSmall.alpha = a255(al * a)
            val e = TextUtils.ellipsize(s, pSmall, w * 0.8f, TextUtils.TruncateAt.END).toString()
            c.drawText(e, cx - pSmall.measureText(e) / 2f, ty, pSmall)
            ty += small * 1.8f
        }
        pSmall.letterSpacing = 0f
    }

    // ------------------------------------------------------------------- hud

    private fun drawHud(c: Canvas, t: Long) {
        val tr = track ?: return
        val w = width.toFloat()
        val h = height.toFloat()

        val ha = aLyr * (if (reelActive) aCtl * 0.8f else 0.40f + 0.50f * aHud)
        if (ha > 0.01f) {
            pSemi.textSize = ts * 0.34f
            pSmall.textSize = ts * 0.34f
            val y = inT + max(26f * dp, h * 0.05f) + pSemi.textSize
            val avail = w - padL - padR
            val title = TextUtils.ellipsize(tr.title, pSemi, avail * 0.62f, TextUtils.TruncateAt.END).toString()
            pSemi.alpha = a255(ha)
            c.drawText(title, padL, y, pSemi)
            if (tr.artist.isNotBlank()) {
                val tw = pSemi.measureText(title)
                val art = TextUtils.ellipsize("   " + tr.artist, pSmall, max(0f, avail - tw), TextUtils.TruncateAt.END).toString()
                pSmall.alpha = a255(ha * 0.55f)
                c.drawText(art, padL + tw, y, pSmall)
            }
        }

        val pa = max(aLyr * (if (reelActive) aCtl else 1f), aCard)
        val barY = h - inB - max(22f * dp, h * 0.035f)
        if (pa > 0.01f && tr.durationMs > 0) {
            val x0 = padL
            val x1 = w - padR
            pFill.color = Color.WHITE
            pFill.alpha = a255(0.10f * pa)
            c.drawRoundRect(x0, barY - dp, x1, barY + dp, dp, dp, pFill)
            val f = (t.toFloat() / tr.durationMs).coerceIn(0f, 1f)
            pFill.color = accent
            pFill.alpha = a255(0.75f * pa)
            c.drawRoundRect(x0, barY - dp, x0 + (x1 - x0) * f, barY + dp, dp, dp, pFill)
        }

        if (aCtl > 0.01f && mode != Mode.IDLE) drawControls(c, aCtl, barY)
    }

    private val iconPath = android.graphics.Path()
    private val pScrim = Paint()
    private var scrimH = 0f

    /** Darkens the lower part of the screen while the controls are up, so they read over the lyrics. */
    private fun drawScrim(c: Canvas) {
        val h = height.toFloat()
        val top = h * (if (land) 0.30f else 0.55f)
        if (scrimH != h) {
            scrimH = h
            pScrim.shader = LinearGradient(0f, top, 0f, h, intArrayOf(Color.TRANSPARENT, 0xE6000000.toInt(), 0xF2000000.toInt()),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        pScrim.alpha = a255(aCtl)
        c.drawRect(0f, top, width.toFloat(), h, pScrim)
    }

    private val pIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
    }
    private val arc = RectF()

    private fun clearHits() {
        for (r in arrayOf(rMinus, rPlus, rRetry, rSettings, rHistory, rShare, rPrev, rPlay, rNext)) r.setEmpty()
    }

    private fun drawControls(c: Canvas, a: Float, barY: Float) {
        clearHits()
        val w = width.toFloat()
        val y = barY - 30f * dp            // centre line of the main row
        val pad = 14f * dp
        val s = ts * 0.24f                 // icon half-size
        val step = ts * 1.25f              // icon spacing

        // left: sync offset for the current speaker
        pSemi.textSize = ts * 0.62f
        pSmall.textSize = ts * 0.40f
        val base = y + ts * 0.20f
        var x = padL
        pSemi.alpha = a255(0.85f * a)
        val mw = pSemi.measureText("\u2212")
        c.drawText("\u2212", x, base, pSemi)
        rMinus.set(x - pad, y - ts * 0.7f, x + mw + pad, y + ts * 0.7f)
        x += mw + 18f * dp
        val off = String.format(Locale.US, "%+.2fs", offsetMs / 1000f)
        pSmall.alpha = a255(0.75f * a)
        c.drawText(off, x, base - ts * 0.04f, pSmall)
        x += pSmall.measureText(off) + 18f * dp
        val pw = pSemi.measureText("+")
        c.drawText("+", x, base, pSemi)
        rPlus.set(x - pad, y - ts * 0.7f, x + pw + pad, y + ts * 0.7f)
        x += pw + 16f * dp
        if (outputName.isNotEmpty()) {
            pSmall.textSize = ts * 0.32f
            pSmall.alpha = a255(0.32f * a)
            val sl = TextUtils.ellipsize(outputName, pSmall, max(ts, w * 0.18f), TextUtils.TruncateAt.END).toString()
            c.drawText(sl, x, base - ts * 0.06f, pSmall)
            x += pSmall.measureText(sl)
        }
        val leftEnd = x + 20f * dp

        // right: share, history, settings, search again (as icons)
        val icons = listOf(4 to rShare, 5 to rHistory, 6 to rSettings, 7 to rRetry)
        var ix = w - padR - s
        val rightStart = w - padR - step * (icons.size - 1) - s * 2f
        for ((k, r) in icons.reversed()) {
            pIcon.alpha = a255(0.80f * a)
            drawIcon(c, k, ix, y, s)
            r.set(ix - step / 2f, y - ts * 0.7f, ix + step / 2f, y + ts * 0.7f)
            ix -= step
        }

        // transport, centred; moves up a row when the screen is too narrow for one row
        val gap = ts * 1.5f
        val hr = ts * 0.7f
        val cx = w / 2f
        var yT = y
        if (cx - gap - hr < leftEnd || cx + gap + hr > rightStart) {
            yT = y - ts * 1.5f
        }
        pFill.color = Color.WHITE
        pFill.alpha = a255(0.85f * a)
        drawIcon(c, 0, cx - gap, yT, s * 0.85f)
        drawIcon(c, if (playing) 2 else 1, cx, yT, s * 1.1f)
        drawIcon(c, 3, cx + gap, yT, s * 0.85f)
        rPrev.set(cx - gap - hr, yT - hr, cx - gap + hr, yT + hr)
        rPlay.set(cx - hr, yT - hr, cx + hr, yT + hr)
        rNext.set(cx + gap - hr, yT - hr, cx + gap + hr, yT + hr)

        // tiny source label
        pSmall.textSize = ts * 0.30f
        pSmall.alpha = a255(0.36f * a)
        val src = lyrics?.label ?: if (searching) "searching\u2026" else "no lyrics"
        c.drawText(src, padL, min(yT, y) - ts * 1.05f, pSmall)
    }

    /** With nothing on screen but the clock: a quiet row of icons (history, settings, and play if a song is paused). */
    private fun drawIdleControls(c: Canvas, a: Float) {
        clearHits()
        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h) * 0.024f
        val step = s * 5f
        val y = h - inB - max(48f * dp, h * 0.09f)
        val items = ArrayList<Pair<Int, RectF>>()
        if (track != null && access) items += (if (playing) 2 else 1) to rPlay
        items += 5 to rHistory
        items += 6 to rSettings
        var x = w / 2f - step * (items.size - 1) / 2f
        for ((k, r) in items) {
            pIcon.alpha = a255(0.6f * a)
            pFill.color = Color.WHITE
            pFill.alpha = a255(0.6f * a)
            drawIcon(c, k, x, y, s)
            r.set(x - step / 2f, y - step / 2f, x + step / 2f, y + step / 2f)
            x += step
        }
    }

    /** 0 previous, 1 play, 2 pause, 3 next; centred on (cx, cy), half-height s. */
    private fun drawIcon(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float) {
        if (kind >= 4) { drawOutline(c, kind, cx, cy, s); return }
        val p = iconPath
        p.reset()
        when (kind) {
            1 -> { p.moveTo(cx - s * 0.75f, cy - s); p.lineTo(cx + s, cy); p.lineTo(cx - s * 0.75f, cy + s); p.close() }
            2 -> {
                c.drawRoundRect(cx - s * 0.8f, cy - s, cx - s * 0.22f, cy + s, s * 0.15f, s * 0.15f, pFill)
                c.drawRoundRect(cx + s * 0.22f, cy - s, cx + s * 0.8f, cy + s, s * 0.15f, s * 0.15f, pFill)
                return
            }
            0 -> {
                c.drawRoundRect(cx - s * 1.05f, cy - s, cx - s * 0.75f, cy + s, s * 0.1f, s * 0.1f, pFill)
                p.moveTo(cx + s * 0.95f, cy - s); p.lineTo(cx - s * 0.6f, cy); p.lineTo(cx + s * 0.95f, cy + s); p.close()
            }
            3 -> {
                c.drawRoundRect(cx + s * 0.75f, cy - s, cx + s * 1.05f, cy + s, s * 0.1f, s * 0.1f, pFill)
                p.moveTo(cx - s * 0.95f, cy - s); p.lineTo(cx + s * 0.6f, cy); p.lineTo(cx - s * 0.95f, cy + s); p.close()
            }
        }
        c.drawPath(p, pFill)
    }

    /** Line icons: 4 share, 5 history, 6 settings, 7 search again. */
    private fun drawOutline(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float) {
        val p = iconPath
        p.reset()
        pIcon.strokeWidth = max(1.5f * dp, s * 0.16f)
        when (kind) {
            4 -> { // tray with an arrow leaving it
                p.moveTo(cx - s * 0.45f, cy - s * 0.15f); p.lineTo(cx - s * 0.85f, cy - s * 0.15f)
                p.lineTo(cx - s * 0.85f, cy + s * 0.95f); p.lineTo(cx + s * 0.85f, cy + s * 0.95f)
                p.lineTo(cx + s * 0.85f, cy - s * 0.15f); p.lineTo(cx + s * 0.45f, cy - s * 0.15f)
                p.moveTo(cx, cy + s * 0.35f); p.lineTo(cx, cy - s * 1.05f)
                p.moveTo(cx - s * 0.42f, cy - s * 0.63f); p.lineTo(cx, cy - s * 1.05f); p.lineTo(cx + s * 0.42f, cy - s * 0.63f)
            }
            5 -> { // clock with a turn-back arrow
                arc.set(cx - s, cy - s, cx + s, cy + s)
                p.addArc(arc, 150f, 300f)
                val ax = cx + s * cos(PI.toFloat() * 150f / 180f)
                val ay = cy + s * sin(PI.toFloat() * 150f / 180f)
                p.moveTo(ax - s * 0.42f, ay - s * 0.05f); p.lineTo(ax, ay); p.lineTo(ax + s * 0.12f, ay - s * 0.42f)
                p.moveTo(cx, cy - s * 0.52f); p.lineTo(cx, cy); p.lineTo(cx + s * 0.38f, cy + s * 0.25f)
            }
            6 -> { // gear
                val teeth = 8
                for (t in 0 until teeth) {
                    val a0 = 2f * PI.toFloat() * t / teeth
                    val pts = floatArrayOf(-0.30f, -0.17f, 0.17f, 0.30f)
                    val rad = floatArrayOf(0.74f, 1.02f, 1.02f, 0.74f)
                    for (q in 0 until 4) {
                        val ang = a0 + pts[q] * (2f * PI.toFloat() / teeth) * 1.0f
                        val px = cx + s * rad[q] * cos(ang)
                        val py = cy + s * rad[q] * sin(ang)
                        if (t == 0 && q == 0) p.moveTo(px, py) else p.lineTo(px, py)
                    }
                }
                p.close()
                p.addCircle(cx, cy, s * 0.30f, android.graphics.Path.Direction.CW)
            }
            7 -> { // circular arrow
                val r = s * 0.9f
                arc.set(cx - r, cy - r, cx + r, cy + r)
                p.addArc(arc, -20f, 290f)          // clockwise, ending at the top
                val tx = cx + s * 0.12f
                val ty = cy - r
                p.moveTo(tx - s * 0.42f, ty - s * 0.42f); p.lineTo(tx, ty); p.lineTo(tx - s * 0.42f, ty + s * 0.42f)
            }
        }
        c.drawPath(p, pIcon)
    }

    // ----------------------------------------------------------------- touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive) return false
        val now = SystemClock.uptimeMillis()
        gestures.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = e.y; lastY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - downY) > slop && mode == Mode.LYRICS && !reelActive) dragging = true
                if (dragging) { userScroll -= (e.y - lastY); userAt = now }
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) { dragging = false; userAt = now }
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; userAt = now }
        }
        return true
    }

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!dragging) onTap(e.x, e.y, SystemClock.uptimeMillis())
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            if (!dragging) listener?.onOpenSettings()
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val st = e1 ?: return false
            val dx = e2.x - st.x
            val dy = e2.y - st.y
            if (!cfg.swipe || dragging || !access || track == null) return false
            if (abs(dx) > 70f * dp && abs(dx) > abs(dy) * 1.6f && abs(vx) > 500f) {
                listener?.onSkip(dx < 0)
                return true
            }
            return false
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (access && lyrics != null && lyrics!!.sync != Sync.PLAIN) toggleStyle()
            return true
        }
    })

    private fun onTap(x: Float, y: Float, now: Long) {
        if (aCtl > 0.5f) {
            when {
                rMinus.contains(x, y) -> { listener?.onOffset(-250); ctlUntil = now + 5000 }
                rPlus.contains(x, y) -> { listener?.onOffset(250); ctlUntil = now + 5000 }
                rRetry.contains(x, y) -> { listener?.onRetry(); ctlUntil = now + 2500 }
                rSettings.contains(x, y) -> { ctlUntil = 0; listener?.onOpenSettings() }
                rHistory.contains(x, y) -> { ctlUntil = 0; listener?.onOpenHistory() }
                rShare.contains(x, y) -> { ctlUntil = now + 2500; listener?.onShare() }
                rPrev.contains(x, y) -> { listener?.onSkip(false); ctlUntil = now + 5000 }
                rPlay.contains(x, y) -> { listener?.onPlayPause(); ctlUntil = now + 5000 }
                rNext.contains(x, y) -> { listener?.onSkip(true); ctlUntil = now + 5000 }
                else -> ctlUntil = 0
            }
            return
        }
        if (!access) { ctlUntil = now + 8000; listener?.onRequestAccess(); return }
        if (mode == Mode.IDLE) { ctlUntil = now + 5000; return }
        if (mode == Mode.CARD && !searching) { listener?.onRetry(); return }
        if (track != null && mode != Mode.IDLE) { ctlUntil = now + 5000; hudUntil = now + 5000 }
    }

    // --------------------------------------------------------------- helpers

    private fun edge(y: Float, h: Float): Float {
        val top = ease(((y - inT - h * 0.09f) / (h * 0.13f)).coerceIn(0f, 1f))
        val bot = ease(((h - y - h * 0.10f) / (h * 0.20f)).coerceIn(0f, 1f))
        return top * bot
    }

    private fun approach(cur: Float, target: Float, dt: Float, tau: Float) =
        cur + (target - cur) * (1f - exp(-dt / tau))

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun ease(x: Float) = x * x * (3f - 2f * x)
    private fun easeOutBack(x: Float): Float { val c1 = 1.70158f; val y = x - 1f; return 1f + (c1 + 1f) * y * y * y + c1 * y * y }
    /** Colour at brightness [f]: opaque grey on pure black (no glyph-overlap seams), real alpha over the album glow. */
    private fun fade(c: Int, f: Float): Int = if (glowOn) withAlpha(c, f) else scaled(c, f)
    private var glowOn = false
    private fun scaled(c: Int, f: Float): Int { val k = f.coerceIn(0f, 1f); return Color.rgb((Color.red(c) * k).toInt(), (Color.green(c) * k).toInt(), (Color.blue(c) * k).toInt()) }
    private fun now() = SystemClock.uptimeMillis()
    private fun easeInOut(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).let { it * it * it } / 2f
    private fun easeOut(x: Float) = 1f - (1f - x) * (1f - x) * (1f - x)
    /** Opaque grey == white at that alpha on pure black, but without glyph-overlap seams. */
    private fun gray(f: Float): Int = fade(Color.WHITE, f)
    private fun a255(f: Float) = (f.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    private fun withAlpha(c: Int, f: Float) = Color.argb(a255(f), Color.red(c), Color.green(c), Color.blue(c))
    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )
}

/** Picks a soft, light accent colour from album art (used sparingly: glow, dots, progress). */
object Accent {
    const val DEFAULT = 0xFFDDE3FF.toInt()

    fun of(src: Bitmap?): Int {
        if (src == null) return DEFAULT
        return try {
            val sw = if (Build.VERSION.SDK_INT >= 26 && src.config == Bitmap.Config.HARDWARE)
                src.copy(Bitmap.Config.ARGB_8888, false) else src
            val n = 32
            val b = Bitmap.createScaledBitmap(sw, n, n, true)
            val px = IntArray(n * n)
            b.getPixels(px, 0, n, 0, 0, n, n)
            val weight = DoubleArray(24)
            val sum = Array(24) { DoubleArray(3) }
            val hsv = FloatArray(3)
            for (p in px) {
                Color.colorToHSV(p, hsv)
                if (hsv[2] < 0.25f || hsv[1] < 0.22f) continue
                val wgt = (hsv[1] * hsv[2] * hsv[2]).toDouble()
                val k = (hsv[0] / 15f).toInt().coerceIn(0, 23)
                weight[k] += wgt
                sum[k][0] += Color.red(p) * wgt
                sum[k][1] += Color.green(p) * wgt
                sum[k][2] += Color.blue(p) * wgt
            }
            var k = 0
            for (i in 1 until 24) if (weight[i] > weight[k]) k = i
            if (weight[k] < 6.0) return DEFAULT
            val col = Color.rgb(
                (sum[k][0] / weight[k]).toInt(), (sum[k][1] / weight[k]).toInt(), (sum[k][2] / weight[k]).toInt()
            )
            Color.colorToHSV(col, hsv)
            hsv[1] = min(hsv[1], 0.55f)
            hsv[2] = 1f
            Color.HSVToColor(hsv)
        } catch (e: Throwable) {
            DEFAULT
        }
    }
}
