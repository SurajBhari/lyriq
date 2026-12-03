package com.lyriq.app

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** One timed token. [space] = a space follows it when laid out. */
class Word(val text: String, val start: Long, var end: Long, var space: Boolean)

/** A lyric line. [gap] lines are instrumental breaks drawn as breathing dots. */
class Line(val start: Long, var end: Long, val words: List<Word>, val gap: Boolean = false) {
    val text: String
        get() = buildString { words.forEach { append(it.text); if (it.space) append(' ') } }.trim()
}

enum class Sync { PLAIN, LINE, WORD }

class Lyrics(val lines: List<Line>, val sync: Sync, val source: String, val priority: Int) {
    val score get() = sync.ordinal * 10 + priority
    val label
        get() = when (sync) {
            Sync.WORD -> "word sync"
            Sync.LINE -> "line sync"
            Sync.PLAIN -> "unsynced"
        } + "  ·  " + source
}

class RawWord(val text: String, val start: Long, val end: Long)
class RawLine(val start: Long, val text: String, val words: List<RawWord>? = null, val end: Long = -1)

object Parse {
    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordTag = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val yrcLine = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val yrcWord = Regex("""\((\d+),(\d+),-?\d+\)""")
    private val ws = Regex("\\s+")
    private val credit = Regex(
        """^\s*(作词|作曲|编曲|制作人|制作|混音|母带|和声|监制|出品|发行|录音|演唱|原唱|词|曲|Lyrics?\s*by|Lyricist|Composer|Composed\s*by|Producers?|Produced\s*by|Arranger|Arranged\s*by|Mix(ed)?\s*by|Master(ed)?\s*by|Written\s*by)\s*[:：]""",
        RegexOption.IGNORE_CASE
    )

    private fun tagMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLong()
        val sec = m.groupValues[2].toLong()
        val f = m.groupValues[3]
        val frac = when (f.length) {
            0 -> 0L
            1 -> f.toLong() * 100
            2 -> f.toLong() * 10
            else -> f.substring(0, 3).toLong()
        }
        return min * 60_000 + sec * 1000 + frac
    }

    /** Standard LRC, including the "enhanced" <mm:ss.xx> word tags. */
    fun lrc(text: String): List<RawLine> {
        val out = ArrayList<RawLine>()
        for (raw in text.lineSequence()) {
            var rest = raw.trim()
            val times = ArrayList<Long>()
            while (true) {
                val m = timeTag.find(rest) ?: break
                if (m.range.first != 0) break
                times += tagMs(m)
                rest = rest.substring(m.range.last + 1).trimStart()
            }
            if (times.isEmpty()) continue
            var words: List<RawWord>? = null
            var lineText = rest
            val wm = wordTag.findAll(rest).toList()
            if (wm.isNotEmpty()) {
                val list = ArrayList<RawWord>()
                for ((i, m) in wm.withIndex()) {
                    val endIdx = if (i + 1 < wm.size) wm[i + 1].range.first else rest.length
                    val seg = rest.substring(m.range.last + 1, endIdx)
                    if (seg.isEmpty()) continue
                    val nextT = if (i + 1 < wm.size) tagMs(wm[i + 1]) else -1L
                    list += RawWord(seg, tagMs(m), nextT)
                }
                words = list
                lineText = wordTag.replace(rest, "")
            }
            for (t in times) out += RawLine(t, lineText.trim(), if (times.size == 1) words else null)
        }
        return out
    }

    /** NetEase YRC: [lineStart,lineDur](wordStart,wordDur,0)word... */
    fun yrc(text: String): List<RawLine> {
        val out = ArrayList<RawLine>()
        for (raw in text.lineSequence()) {
            val m = yrcLine.find(raw.trim()) ?: continue
            val ls = m.groupValues[1].toLong()
            val ld = m.groupValues[2].toLong()
            val body = m.groupValues[3]
            val tags = yrcWord.findAll(body).toList()
            val list = ArrayList<RawWord>()
            for ((i, t) in tags.withIndex()) {
                val e = if (i + 1 < tags.size) tags[i + 1].range.first else body.length
                val seg = body.substring(t.range.last + 1, e)
                if (seg.isEmpty()) continue
                val s = t.groupValues[1].toLong()
                list += RawWord(seg, s, s + t.groupValues[2].toLong())
            }
            if (list.isEmpty()) continue
            out += RawLine(ls, list.joinToString("") { it.text }.trim(), list, ls + ld)
        }
        return out
    }

    /** LRCLIB "lyricsfile" (a small YAML document with per-word timings). */
    fun lrclibYaml(doc: String): List<RawLine>? {
        // Join wrapped scalar continuation lines onto their key line first.
        val keyRe = Regex("""^(- )?[A-Za-z_]+:(\s|$)""")
        val logical = ArrayList<String>()
        for (raw in doc.lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            if (logical.isNotEmpty() && !keyRe.containsMatchIn(t) && t != "-") {
                logical[logical.size - 1] = logical.last() + " " + t
            } else logical += raw.trimEnd()
        }

        val out = ArrayList<RawLine>()
        var inLines = false
        var lineIndent = -1
        var lText: String? = null
        var lStart = -1L
        var lEnd = -1L
        var words: ArrayList<RawWord>? = null
        var wText: String? = null
        var wStart = -1L
        var wEnd = -1L

        fun flushWord() {
            val t = wText
            if (t != null && wStart >= 0) (words ?: ArrayList<RawWord>().also { words = it }).add(RawWord(t, wStart, wEnd))
            wText = null; wStart = -1; wEnd = -1
        }

        fun flushLine() {
            flushWord()
            val t = lText
            if (t != null && lStart >= 0) out += RawLine(lStart, t.trim(), words?.takeIf { it.isNotEmpty() }, lEnd)
            lText = null; lStart = -1; lEnd = -1; words = null
        }

        for (ln in logical) {
            val indent = ln.length - ln.trimStart().length
            var s = ln.trim()
            if (s.startsWith("#")) continue
            if (!inLines) {
                if (indent == 0 && s.startsWith("lines:")) inLines = true
                continue
            }
            if (indent == 0 && !s.startsWith("-")) break
            var item = false
            if (s.startsWith("- ")) { item = true; s = s.substring(2).trim() } else if (s == "-") { item = true; s = "" }
            if (item && lineIndent < 0) lineIndent = indent
            if (item) {
                if (indent == lineIndent) flushLine() else flushWord()
            }
            if (s.isEmpty()) continue
            val colon = s.indexOf(':')
            if (colon <= 0) continue
            val key = s.substring(0, colon).trim()
            val value = s.substring(colon + 1).trim()
            val wordLevel = if (item) indent != lineIndent else indent > lineIndent + 2
            val num = value.toDoubleOrNull()?.toLong() ?: -1L
            if (!wordLevel) when (key) {
                "text" -> lText = yamlScalar(value)
                "start_ms" -> lStart = num
                "end_ms" -> lEnd = num
                "words" -> { flushWord(); words = ArrayList() }
            } else when (key) {
                "text" -> wText = yamlScalar(value)
                "start_ms" -> wStart = num
                "end_ms" -> wEnd = num
            }
        }
        flushLine()
        return out.takeIf { it.isNotEmpty() }
    }

    private fun yamlScalar(v: String): String {
        if (v.length >= 2 && v.startsWith("'") && v.endsWith("'")) return v.substring(1, v.length - 1).replace("''", "'")
        if (v.length >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            return try { JSONTokener(v).nextValue() as String } catch (e: Exception) { v.substring(1, v.length - 1) }
        }
        return v
    }

    /** Musixmatch richsync body. */
    fun mxmRich(body: String): List<RawLine>? = try {
        val arr = JSONArray(body)
        val out = ArrayList<RawLine>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val ts = (o.getDouble("ts") * 1000).toLong()
            val te = (o.optDouble("te", -1.0) * 1000).toLong()
            val l = o.optJSONArray("l")
            val list = ArrayList<RawWord>()
            if (l != null) for (j in 0 until l.length()) {
                val w = l.getJSONObject(j)
                list += RawWord(w.optString("c"), ts + (w.optDouble("o", 0.0) * 1000).toLong(), -1)
            }
            out += RawLine(ts, o.optString("x"), list.takeIf { it.isNotEmpty() }, te)
        }
        out
    } catch (e: Exception) { null }

    /** Musixmatch line-synced subtitle body. */
    fun mxmSub(body: String): List<RawLine>? = try {
        val arr = JSONArray(body)
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            RawLine((o.getJSONObject("time").getDouble("total") * 1000).toLong(), o.optString("text"))
        }
    } catch (e: Exception) { null }

    // ---------------------------------------------------------------- building

    private fun isCjk(c: Char): Boolean {
        val b = Character.UnicodeBlock.of(c)
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            b == Character.UnicodeBlock.HIRAGANA ||
            b == Character.UnicodeBlock.KATAKANA ||
            b == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
            b == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
    }

    fun isCjkWord(w: Word) = w.text.isNotEmpty() && isCjk(w.text[0])

    /** Split plain text into layout tokens (CJK is split per character). */
    fun tokens(text: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        val parts = text.trim().split(ws).filter { it.isNotEmpty() }
        for ((pi, p) in parts.withIndex()) {
            val last = pi == parts.size - 1
            if (p.any { isCjk(it) }) {
                val pieces = ArrayList<String>()
                val sb = StringBuilder()
                for (ch in p) {
                    if (isCjk(ch)) {
                        if (sb.isNotEmpty()) { pieces += sb.toString(); sb.clear() }
                        pieces += ch.toString()
                    } else sb.append(ch)
                }
                if (sb.isNotEmpty()) pieces += sb.toString()
                for ((k, pc) in pieces.withIndex()) out += pc to (k == pieces.size - 1 && !last)
            } else out += p to !last
        }
        return out
    }

    private fun normWords(raw: List<RawWord>): MutableList<Word> {
        val out = ArrayList<Word>()
        for (rw in raw) {
            val t = rw.text
            if (t.isBlank()) { out.lastOrNull()?.space = true; continue }
            if (t.first().isWhitespace()) out.lastOrNull()?.space = true
            out += Word(t.trim(), rw.start, rw.end, t.last().isWhitespace())
        }
        return out
    }

    private fun synth(text: String, start: Long, end: Long): List<Word> {
        val toks = tokens(text)
        if (toks.isEmpty()) return emptyList()
        val weights = toks.map { (t, _) -> t.count { it.isLetterOrDigit() }.coerceAtLeast(1) + 1.0 }
        val total = weights.sum()
        val span = (end - start).coerceAtLeast(400)
        var acc = 0.0
        return toks.mapIndexed { i, (t, sp) ->
            val s = start + (acc / total * span).toLong()
            acc += weights[i]
            Word(t, s, start + (acc / total * span).toLong(), sp)
        }
    }

    fun build(raws: List<RawLine>, wordLevel: Boolean, source: String, priority: Int): Lyrics? {
        val timed = raws.filter { it.start >= 0 }.sortedBy { it.start }
        if (timed.isEmpty()) return null
        val lines = ArrayList<Line>()
        var anyWords = false
        for (i in timed.indices) {
            val r = timed[i]
            if (r.text.isBlank() || credit.containsMatchIn(r.text)) continue
            val next = if (i + 1 < timed.size) timed[i + 1].start else Long.MAX_VALUE
            var words: List<Word> = if (wordLevel && r.words != null) normWords(r.words) else emptyList()
            val est = (r.text.length * 95L + 700).coerceIn(1300, 9000)
            var end = when {
                r.end > r.start -> r.end
                words.isNotEmpty() && words.last().end > words.last().start -> words.last().end
                else -> minOf(next, r.start + est)
            }
            if (words.isNotEmpty()) {
                anyWords = true
                for (k in words.indices) {
                    val w = words[k]
                    val nx = if (k + 1 < words.size) words[k + 1].start else end
                    if (w.end <= w.start) w.end = maxOf(nx, w.start + 120)
                }
                if (words.last().end > end) end = words.last().end
            } else {
                words = synth(r.text, r.start, end)
            }
            if (words.isEmpty()) continue
            lines += Line(r.start, end, words)
        }
        if (lines.isEmpty()) return null
        if (lines.size <= 3 && lines.any { it.text.contains("纯音乐") }) return null
        val sync = if (anyWords) Sync.WORD else Sync.LINE
        return Lyrics(withGaps(lines, sync), sync, source, priority)
    }

    fun buildPlain(text: String, source: String, priority: Int): Lyrics? {
        val lines = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !credit.containsMatchIn(it) }
            .map { l -> Line(-1, -1, tokens(l).map { (t, sp) -> Word(t, -1, -1, sp) }) }
        return if (lines.isEmpty()) null else Lyrics(lines, Sync.PLAIN, source, priority)
    }

    private fun withGaps(lines: List<Line>, sync: Sync): List<Line> {
        val out = ArrayList<Line>()
        val first = lines[0]
        if (first.start > 5000) out += Line(400, first.start - 250, emptyList(), true)
        val minGap = if (sync == Sync.WORD) 5000 else 7000
        for (i in lines.indices) {
            val l = lines[i]
            out += l
            if (i + 1 < lines.size) {
                val n = lines[i + 1]
                val gs = l.end + 300
                if (n.start - gs > minGap) out += Line(gs, n.start - 250, emptyList(), true)
            }
        }
        return out
    }

    // ---------------------------------------------------------------- cache io

    fun toJson(l: Lyrics): String {
        val arr = JSONArray()
        for (ln in l.lines) {
            val wa = JSONArray()
            for (w in ln.words) wa.put(JSONArray().put(w.text).put(w.start).put(w.end).put(w.space))
            arr.put(JSONObject().put("s", ln.start).put("e", ln.end).put("g", ln.gap).put("w", wa))
        }
        return JSONObject().put("v", 1).put("sync", l.sync.name).put("src", l.source)
            .put("p", l.priority).put("l", arr).toString()
    }

    fun fromJson(s: String): Lyrics? = try {
        val o = JSONObject(s)
        val arr = o.getJSONArray("l")
        val lines = (0 until arr.length()).map { i ->
            val lo = arr.getJSONObject(i)
            val wa = lo.getJSONArray("w")
            val words = (0 until wa.length()).map { j ->
                val w = wa.getJSONArray(j)
                Word(w.getString(0), w.getLong(1), w.getLong(2), w.getBoolean(3))
            }
            Line(lo.getLong("s"), lo.getLong("e"), words, lo.getBoolean("g"))
        }
        Lyrics(lines, Sync.valueOf(o.getString("sync")), o.getString("src"), o.getInt("p"))
    } catch (e: Exception) { null }
}
