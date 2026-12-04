package com.lyriq.app

import org.junit.Assert.assertEquals
import org.junit.Test

class HinglishTest {
    private val cases = linkedMapOf(
        "दिल" to "dil", "प्यार" to "pyaar", "ज़िंदगी" to "zindagi", "धड़कन" to "dhadkan",
        "समझना" to "samajhna", "मोहब्बत" to "mohabbat", "तुम्हारा" to "tumhara", "हमारा" to "hamara",
        "आसमान" to "aasmaan", "बरसात" to "barsaat", "बात" to "baat", "रात" to "raat", "जाना" to "jaana",
        "मेरा" to "mera", "तेरी" to "teri", "में" to "mein", "हैं" to "hain", "है" to "hai",
        "आँखें" to "aankhein", "कभी" to "kabhi", "क्या" to "kya", "न" to "na", "ना" to "na",
        "अपना" to "apna", "सपना" to "sapna", "कहीं" to "kahin", "नहीं" to "nahin", "जहाँ" to "jahan",
        "नज़र" to "nazar", "बचपन" to "bachpan", "अंदर" to "andar", "मंज़िल" to "manzil", "लिए" to "liye",
        "हुआ" to "hua", "कोई" to "koi", "दीवाना" to "deewana", "ज़मीन" to "zameen", "वो" to "wo",
        "ख़्वाब" to "khwaab", "इश्क़" to "ishq", "अच्छा" to "achha", "ज्ञान" to "gyaan", "तू" to "tu",
        "फूल" to "phool", "दुनिया" to "duniya", "कमरा" to "kamra", "संग" to "sang", "हूँ" to "hoon",
        "तुझे" to "tujhe", "मुझको" to "mujhko", "चलते" to "chalte", "बारिश" to "baarish", "साथ" to "saath",
        "विश्वास" to "vishwaas", "सत्य" to "satya", "धर्म" to "dharm", "कहानी" to "kahani", "पल" to "pal",
        "बताए" to "bataye", "लगाए" to "lagaye", "फ़िक्र" to "fikr", "गए" to "gaye", "आए" to "aaye",
    )

    @Test fun words() {
        val bad = cases.filter { (k, v) -> Hinglish.translit(k) != v }.map { (k, v) -> "$k -> ${Hinglish.translit(k)} (want $v)" }
        println(cases.keys.joinToString("  ") { "$it=${Hinglish.translit(it)}" })
        assertEquals("", bad.joinToString("\n"))
    }

    @Test fun sentenceAndMixed() {
        assertEquals("tum hi ho, baby", Hinglish.translit("तुम ही हो, baby"))
    }

    @Test fun keepsTimingAcrossGluedTokens() {
        val ws = listOf(Word("धड़", 0, 100, false), Word("कन", 100, 200, true), Word("दिल", 200, 300, false))
        val l = Hinglish.apply(Lyrics(listOf(Line(0, 300, ws)), Sync.WORD, "t", 0))!!
        val out = l.lines[0].words
        assertEquals(listOf("dhad", "kan", "dil"), out.map { it.text })
        assertEquals(listOf(0L, 100L, 200L), out.map { it.start })
    }
}
