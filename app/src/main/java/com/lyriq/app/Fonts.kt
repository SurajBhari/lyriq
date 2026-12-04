package com.lyriq.app

import android.content.Context
import android.graphics.Typeface

/**
 * Lyrics typefaces. All are SIL OFL variable fonts in assets/fonts, subset to Latin (Baloo 2
 * also carries Devanagari), with every axis except weight pinned at build time.
 *
 * [track] is added to letter spacing for Latin text, [scale] evens out apparent size (script
 * fonts run small), and [caps] says whether small words look good as tracked capitals.
 */
class FontDef(
    val id: String,
    val name: String,
    val vibe: String,
    val file: String,
    val minW: Int,
    val maxW: Int,
    val track: Float = 0f,
    val scale: Float = 1f,
    val caps: Boolean = true,
) {
    fun clamp(w: Int) = w.coerceIn(minW, maxW)
}

object Fonts {
    val ALL = listOf(
        FontDef("inter", "Inter Tight", "clean", "InterTight.ttf", 100, 900),
        FontDef("bricolage", "Bricolage", "quirky", "bricolage.ttf", 200, 800, track = -0.005f),
        FontDef("syne", "Syne", "artsy", "syne.ttf", 400, 800, track = 0.005f, scale = 0.96f),
        FontDef("unbounded", "Unbounded", "wide", "unbounded.ttf", 200, 900, track = 0.01f, scale = 0.9f),
        FontDef("oswald", "Oswald", "tall", "oswald.ttf", 200, 700, track = 0.025f, scale = 1.04f),
        FontDef("spacegrotesk", "Space Grotesk", "techy", "spacegrotesk.ttf", 300, 700, track = 0.005f),
        FontDef("outfit", "Outfit", "geometric", "outfit.ttf", 100, 900, track = 0.005f),
        FontDef("fraunces", "Fraunces", "soft serif", "fraunces.ttf", 100, 900, track = 0.005f),
        FontDef("playfair", "Playfair", "editorial", "playfair.ttf", 400, 900, track = 0.01f),
        FontDef("playfair_italic", "Playfair Italic", "romantic", "playfair_italic.ttf", 400, 900, track = 0.01f),
        FontDef("caveat", "Caveat", "handwritten", "caveat.ttf", 400, 700, track = 0.02f, scale = 1.18f, caps = false),
        FontDef("baloo2", "Baloo 2", "rounded · हिंदी", "baloo2.ttf", 400, 800, track = 0.01f),
    )

    val DEFAULT = ALL[0]

    fun of(id: String?): FontDef = ALL.firstOrNull { it.id == id } ?: DEFAULT

    private val cache = HashMap<String, Typeface>()

    /** The font at a weight (clamped into its range), cached. */
    fun face(ctx: Context, def: FontDef, weight: Int): Typeface {
        val w = def.clamp(weight)
        val key = "${def.id}@$w"
        synchronized(cache) {
            cache[key]?.let { return it }
            val tf = try {
                Typeface.Builder(ctx.assets, "fonts/${def.file}")
                    .setFontVariationSettings("'wght' $w").setWeight(w).build()
            } catch (e: Throwable) {
                null
            } ?: Typeface.create(Typeface.SANS_SERIF, if (w >= 600) Typeface.BOLD else Typeface.NORMAL)
            cache[key] = tf
            return tf
        }
    }
}
