package com.lyriq.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast
import java.io.File

/** Renders a lyric as a 4:5 image card in your chosen font and hands it to the share sheet. */
object ShareCard {
    const val W = 1080
    const val H = 1350

    fun render(ctx: Context, cfg: Cfg, lyric: String, t: Track?, accent: Int): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)

        // soft album-colour light behind the words
        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        glow.shader = RadialGradient(W * 0.30f, H * 0.36f, W * 0.95f,
            intArrayOf(Color.argb(92, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), glow)
        glow.shader = RadialGradient(W * 0.85f, H * 0.95f, W * 0.7f,
            intArrayOf(Color.argb(40, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), glow)

        val pad = 96f
        val boxW = (W - pad * 2).toInt()
        val def = Fonts.of(cfg.heroFont.ifEmpty { cfg.font })
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Fonts.face(ctx, def, cfg.weight)
            color = Color.WHITE
            val latin = lyric.all { it.code < 0x250 || !it.isLetter() }
            letterSpacing = if (latin) -0.02f + def.track + cfg.tracking / 100f else 0f
        }
        // biggest size that fits in the text box
        val text = lyric.trim()
        var size = 150f
        var lay: StaticLayout
        while (true) {
            tp.textSize = size * def.scale
            lay = StaticLayout.Builder.obtain(text, 0, text.length, tp, boxW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.02f)
                .setIncludePad(false)
                .build()
            val widest = (0 until lay.lineCount).maxOfOrNull { lay.getLineWidth(it) } ?: 0f
            if ((lay.height < H * 0.56f && !brokeWord(text, lay) && widest <= boxW) || size <= 48f) break
            size -= 6f
        }
        val top = H * 0.46f - lay.height / 2f
        // accent tick above the text
        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(Color.red(accent), Color.green(accent), Color.blue(accent)) }
        c.drawRoundRect(pad, top - 70f, pad + 74f, top - 62f, 4f, 4f, tick)
        c.save()
        c.translate(pad, top)
        lay.draw(c)
        c.restore()

        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.face(ctx, Fonts.DEFAULT, 600)
            textSize = 38f
            color = Color.argb(235, 255, 255, 255)
        }
        val y0 = H - pad - 64f
        if (t != null) {
            c.drawText(TextUtils.ellipsize(Txt.cleanTitle(t.title), small, W - pad * 2, TextUtils.TruncateAt.END).toString(), pad, y0, small)
            if (t.artist.isNotBlank()) {
                small.typeface = Fonts.face(ctx, Fonts.DEFAULT, 420)
                small.color = Color.argb(130, 255, 255, 255)
                c.drawText(TextUtils.ellipsize(t.artist, small, W - pad * 2 - 220f, TextUtils.TruncateAt.END).toString(), pad, y0 + 54f, small)
            }
        }
        val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.face(ctx, Fonts.DEFAULT, 800)
            textSize = 30f
            letterSpacing = 0.3f
            color = Color.argb(90, 255, 255, 255)
        }
        val m = "LYRIQ"
        c.drawText(m, W - pad - mark.measureText(m), y0 + 54f, mark)
        return bmp
    }

    /** True if the layout had to break inside a word (the font is too big for it). */
    private fun brokeWord(text: String, lay: StaticLayout): Boolean {
        for (i in 0 until lay.lineCount - 1) {
            val e = lay.getLineEnd(i)
            if (e in 1 until text.length && !text[e - 1].isWhitespace() && !text[e].isWhitespace() && text[e - 1] != '-') return true
        }
        return false
    }

    fun share(ctx: Context, cfg: Cfg, lyric: String, t: Track?, accent: Int) {
        if (lyric.isBlank()) { Toast.makeText(ctx, "No lyric on screen to share", Toast.LENGTH_SHORT).show(); return }
        try {
            val bmp = render(ctx, cfg, lyric, t, accent)
            val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "lyriq-${System.currentTimeMillis()}.png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            val uri = Uri.parse("content://${ctx.packageName}.share/${f.name}")
            val caption = if (t != null) "“$lyric”\n${Txt.cleanTitle(t.title)}" + (if (t.artist.isNotBlank()) " · ${t.artist}" else "") else lyric
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, caption)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Share lyric").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(ctx, "Couldn't make the card: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** The line being sung at [t] (or the last one sung), plus the next if it's short. */
    fun lineAt(l: Lyrics?, t: Long): String {
        val lines = l?.lines?.filter { !it.gap && it.text.isNotBlank() } ?: return ""
        if (lines.isEmpty()) return ""
        val i = if (l.sync == Sync.PLAIN) 0 else lines.indexOfLast { it.start <= t }.coerceAtLeast(0)
        val cur = lines[i].text
        if (cur.length < 22 && i + 1 < lines.size && lines[i + 1].text.length < 40) return cur + "\n" + lines[i + 1].text
        return cur
    }
}

/**
 * A tiny read-only provider for the share images (cache/share/), so other apps can read the
 * card without Lyriq needing storage permissions. Equivalent to AndroidX FileProvider.
 */
class ShareProvider : ContentProvider() {
    override fun onCreate() = true

    private fun fileFor(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        if (name.contains('/') || name.startsWith(".")) return null
        val f = File(File(ctx.cacheDir, "share"), name)
        return f.takeIf { it.exists() }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw SecurityException("read only")
        val f = fileFor(uri) ?: throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/png"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val f = fileFor(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> f?.name ?: "lyriq.png"
                OpenableColumns.SIZE -> f?.length() ?: 0L
                else -> null
            }
        }
        return MatrixCursor(cols, 1).apply { addRow(row.toTypedArray()) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
