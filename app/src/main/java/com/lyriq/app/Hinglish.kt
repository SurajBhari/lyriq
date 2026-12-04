package com.lyriq.app

/**
 * Devanagari to everyday Roman Hindi ("Hinglish"), the way people actually type lyrics:
 * दिल → dil, प्यार → pyaar, ज़िंदगी → zindagi, धड़कन → dhadkan, समझना → samajhna.
 *
 * Fully offline and rule based: syllables are parsed, the silent inherent "a" is dropped
 * (word-final, and medially between a vowel and a following consonant+vowel, never where it
 * would pile up three consonants), and long vowels are written double only where people
 * usually do (first or closed syllables): baat, aasmaan, but hamara, kahani.
 */
object Hinglish {
    private const val A = 0      // inherent schwa
    private const val AI_ = 1    // independent अ
    private const val AA = 2
    private const val I = 3
    private const val II = 4
    private const val U = 5
    private const val UU = 6
    private const val RI = 7
    private const val E = 8
    private const val AI = 9
    private const val O = 10
    private const val AU = 11
    private const val NONE = -1

    private val cons = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'ऩ' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ऱ' to "r", 'ल' to "l", 'ळ' to "l", 'ऴ' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh", '\u095B' to "z", '\u095C' to "d", '\u095D' to "dh", '\u095E' to "f", '\u095F' to "y",
    )
    private val nuktaOf = mapOf("k" to "q", "kh" to "kh", "g" to "gh", "j" to "z", "ph" to "f", "d" to "d", "dh" to "dh")

    private val matra = mapOf(
        'ा' to AA, 'ि' to I, 'ी' to II, 'ु' to U, 'ू' to UU, 'ृ' to RI, 'ॄ' to RI,
        'ॅ' to E, 'ॆ' to E, 'े' to E, 'ै' to AI, 'ॉ' to O, 'ॊ' to O, 'ो' to O, 'ौ' to AU,
    )
    private val indep = mapOf(
        'अ' to AI_, 'आ' to AA, 'इ' to I, 'ई' to II, 'उ' to U, 'ऊ' to UU, 'ऋ' to RI,
        'ऍ' to E, 'ऎ' to E, 'ए' to E, 'ऐ' to AI, 'ऑ' to O, 'ऒ' to O, 'ओ' to O, 'औ' to AU,
    )
    private const val VIRAMA = '्'
    private const val NUKTA = '़'
    private val labial = setOf("p", "ph", "b", "bh", "m", "f")

    fun isDeva(c: Char) = c in 'ऀ'..'ॿ'

    fun hasDeva(s: String) = s.any { isDeva(it) }

    /** A piece of output and the index of the source character it came from. */
    class Piece(val text: String, val src: Int)

    private class C(var r: String, val src: Int)
    private class Syl(val cons: MutableList<C>, var v: Int, val vSrc: Int, val indep: Boolean) {
        var del = false
        var nasal = -1     // source index of ं / ँ
        var visarga = -1
    }

    fun translit(s: String): String = buildString { for (p in pieces(s)) append(p.text) }

    /** Transliterates [s]; every output piece remembers where in [s] it came from. */
    fun pieces(s: String): List<Piece> {
        val out = ArrayList<Piece>()
        var i = 0
        while (i < s.length) {
            if (!isDeva(s[i])) { out += Piece(s[i].toString(), i); i++; continue }
            var j = i
            while (j < s.length && isDeva(s[j]) && s[j] != '।' && s[j] != '॥') j++
            if (j == i) { i++; continue } // danda: dropped
            word(s, i, j, out)
            i = j
        }
        return out
    }

    private fun word(s: String, from: Int, to: Int, out: MutableList<Piece>) {
        val syls = ArrayList<Syl>()
        var cluster = ArrayList<C>()
        var i = from
        while (i < to) {
            val ch = s[i]
            val cr = cons[ch]
            when {
                cr != null -> {
                    var r = cr
                    val at = i
                    if (i + 1 < to && s[i + 1] == NUKTA) { r = nuktaOf[r] ?: r; i++ }
                    cluster.add(C(r, at))
                    val nx = if (i + 1 < to) s[i + 1] else ' '
                    when {
                        nx == VIRAMA -> i++ // stays in the cluster
                        matra[nx] != null -> { syls += Syl(cluster, matra[nx]!!, i + 1, false); cluster = ArrayList(); i++ }
                        else -> { syls += Syl(cluster, A, at, false); cluster = ArrayList() }
                    }
                }
                indep[ch] != null -> {
                    if (cluster.isNotEmpty()) { syls += Syl(cluster, NONE, -1, false); cluster = ArrayList() }
                    syls += Syl(ArrayList(), indep[ch]!!, i, true)
                }
                ch == 'ं' || ch == 'ँ' -> if (syls.isNotEmpty()) syls.last().nasal = i else out += Piece("n", i)
                ch == 'ः' -> if (syls.isNotEmpty()) syls.last().visarga = i
                ch == 'ॐ' -> out += Piece("om", i)
                ch in '०'..'९' -> out += Piece(('0' + (ch - '०')).toString(), i)
                else -> { } // avagraha, stray signs, joiners
            }
            i++
        }
        if (cluster.isNotEmpty()) syls += Syl(cluster, NONE, -1, false)
        if (syls.isEmpty()) return
        deleteSchwas(syls)
        render(syls, out)
    }

    private fun hasVowel(x: Syl) = x.v != NONE && !x.del

    private fun deleteSchwas(s: List<Syl>) {
        val n = s.size
        val last = s[n - 1]
        if (n > 1 && last.v == A && last.nasal < 0) {
            val cl = last.cons
            val keep = cl.size > 1 && cl.last().r == "y"   // satya (but fikr, sabr, umr)
            if (!keep) last.del = true
        }
        for (i in n - 2 downTo 1) {
            val x = s[i]
            if (x.v != A || x.del || x.nasal >= 0 || x.visarga >= 0 || x.cons.size != 1) continue
            val p = s[i - 1]
            val q = s[i + 1]
            if (!hasVowel(p) || p.nasal >= 0 || p.visarga >= 0) continue        // zindagi, not zindgi
            if (q.cons.size != 1 || !hasVowel(q)) continue                       // mohabbat, not mohbbat
            x.del = true
        }
    }

    private fun render(s: List<Syl>, out: MutableList<Piece>) {
        val n = s.size
        for ((i, x) in s.withIndex()) {
            val next = s.getOrNull(i + 1)
            val prev = s.getOrNull(i - 1)
            // consonants
            var k = 0
            while (k < x.cons.size) {
                val c = x.cons[k]
                val nx = x.cons.getOrNull(k + 1)
                when {
                    c.r == "ch" && nx?.r == "chh" -> { } // achchha -> achha
                    c.r == "j" && nx?.r == "n" && nx.src == c.src + 2 -> {
                        out += Piece("gy", c.src); k++                                   // ज्ञान -> gyaan
                    }
                    c.r == "v" -> out += Piece(if (k == x.cons.size - 1 && (x.v == I || x.v == II)) "v" else "w", c.src)
                    else -> out += Piece(c.r, c.src)
                }
                k++
            }
            // vowel
            if (x.v != NONE && !x.del) {
                val wordFinal = i == n - 1
                val single = n == 1
                val closed = x.nasal >= 0 || x.visarga >= 0 || (next != null && (!hasVowel(next) || next.cons.size > 1))
                val long = i == 0 || closed
                // a glide between vowels, the way it's typed: liye, bataye, jaaye
                if (x.indep && prev != null && hasVowel(prev) &&
                    ((prev.v in setOf(I, II) && x.v in setOf(E, AA, AI_)) || (prev.v in setOf(A, AA) && x.v == E))) out += Piece("y", x.vSrc)
                val v = when (x.v) {
                    A, AI_ -> "a"
                    AA -> if (wordFinal && !(single && x.nasal >= 0)) "a" else if (long) "aa" else "a"
                    II -> if (wordFinal && !(single && x.nasal >= 0)) "i" else if (long) "ee" else "i"
                    UU -> if (wordFinal && !(single && x.nasal >= 0)) "u" else if (long) "oo" else "u"
                    I -> "i"
                    U -> "u"
                    RI -> "ri"
                    E -> if (wordFinal && x.nasal >= 0) "ei" else "e"
                    AI -> "ai"
                    O -> "o"
                    AU -> "au"
                    else -> ""
                }
                if (v.isNotEmpty()) out += Piece(v, x.vSrc)
            }
            if (x.nasal >= 0) {
                val nc = next?.cons?.firstOrNull()?.r
                out += Piece(if (nc != null && nc in labial) "m" else "n", x.nasal)
            }
            if (x.visarga >= 0) out += Piece("h", x.visarga)
        }
    }

    /**
     * Rewrites any Devanagari in the lyrics, keeping every token's timing. Tokens glued into one
     * word (syllable-level sync) are transliterated together, so the silent-a rules see the
     * whole word, then the result is split back across the original tokens.
     */
    fun apply(l: Lyrics?): Lyrics? {
        if (l == null || l.lines.none { line -> line.words.any { hasDeva(it.text) } }) return l
        val lines = l.lines.map { line ->
            if (line.words.none { hasDeva(it.text) }) line else {
                val ws = line.words
                val outW = ArrayList<Word>(ws.size)
                var a = 0
                while (a < ws.size) {
                    var b = a
                    while (b < ws.size - 1 && !ws[b].space) b++
                    val text = StringBuilder()
                    val owner = ArrayList<Int>()
                    for (k in a..b) { text.append(ws[k].text); repeat(ws[k].text.length) { owner += k } }
                    val parts = Array(b - a + 1) { StringBuilder() }
                    for (p in pieces(text.toString())) parts[owner[p.src] - a].append(p.text)
                    for (k in a..b) outW += Word(parts[k - a].toString(), ws[k].start, ws[k].end, ws[k].space)
                    a = b + 1
                }
                Line(line.start, line.end, outW, line.gap)
            }
        }
        return Lyrics(lines, l.sync, l.source, l.priority)
    }
}
