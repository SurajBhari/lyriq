package com.lyriq.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

class Track(val title: String, val artist: String, val album: String, val durationMs: Long) {
    val key = Txt.norm(title) + "|" + Txt.norm(artist)

    /** Candidate (title, artist) search pairs, best guess first. */
    val queries: List<Pair<String, String>> by lazy {
        val q = LinkedHashSet<Pair<String, String>>()
        val t = Txt.cleanTitle(title)
        val a = Txt.cleanArtist(artist)
        q += t to a
        // YouTube-style "Artist - Song | Movie | ..." titles (only if the dash survived cleaning,
        // so "Song - Remastered 2011" isn't mistaken for "Artist - Song")
        Regex("""\s[-–—]\s""").find(t)?.let { m ->
            val left = t.substring(0, m.range.first)
            val right = t.substring(m.range.last + 1)
            val rt = Txt.cleanTitle(right)
            if (rt.isNotBlank()) q += rt to Txt.firstArtist(Txt.cleanArtist(left))
        }
        val fa = Txt.firstArtist(a)
        if (fa.isNotBlank() && fa != a) q += t to fa
        q.toList()
    }
}

object Txt {
    private val brackets = Regex("""[(\[【「][^)\]】」]*[)\]】」]""")
    private val spaces = Regex("\\s+")
    private val versionSuffix = Regex("""(?i)\s[-–—]\s.*\b(remaster(ed)?|live|version|edit|mix|mono|stereo|acoustic|demo|from)\b.*$""")
    private val artistSplit = Regex("""(?i)\s*(,|&|;|/|·|\bx\b|\bfeat\.?|\bft\.?|\bwith\b|\band\b)\s*""")
    private val stop = setOf("the", "and", "feat", "ft", "with", "official")

    fun cleanTitle(t: String): String {
        var s = t.replace(brackets, " ")
        s = s.substringBefore(" | ").substringBefore(" ｜ ")
        s = s.replace(versionSuffix, "")
        s = s.replace(Regex("""(?i)\b(official\s+(music\s+)?video|lyric\s+video|full\s+song|audio)\b"""), " ")
        return s.replace(spaces, " ").trim().ifEmpty { t.trim() }
    }

    fun cleanArtist(a: String): String =
        a.replace(Regex("""(?i)\s*-\s*topic$"""), "").replace(Regex("""(?i)vevo$"""), "")
            .replace(Regex("""(?i)\s+official$"""), "").trim()

    fun firstArtist(a: String): String = a.split(artistSplit).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    fun norm(s: String): String {
        val src = s.lowercase(Locale.ROOT).replace(brackets, " ")
        val sb = StringBuilder(src.length)
        for (ch in src) {
            val ty = Character.getType(ch)
            val keep = Character.isLetterOrDigit(ch) ||
                ty == Character.NON_SPACING_MARK.toInt() ||
                ty == Character.COMBINING_SPACING_MARK.toInt()
            sb.append(if (keep) ch else ' ')
        }
        return sb.toString().trim().replace(spaces, " ")
    }

    fun titleSim(a: String, b: String): Double {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if ((x.length >= 3 && y.contains(x)) || (y.length >= 3 && x.contains(y))) return 0.85
        val tx = x.split(' ').toSet()
        val ty = y.split(' ').toSet()
        return tx.intersect(ty).size.toDouble() / tx.union(ty).size
    }

    fun artistMatch(a: String, b: String): Boolean {
        val ta = norm(a).split(' ').filter { it.length > 1 && it !in stop }.toSet()
        val tb = norm(b).split(' ').filter { it.length > 1 && it !in stop }.toSet()
        return ta.isNotEmpty() && tb.isNotEmpty() && ta.intersect(tb).isNotEmpty()
    }
}

object Http {
    const val UA = "Lyriq/1.0 (personal Android lyrics display)"

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun get(url: String, headers: Map<String, String> = emptyMap(), ua: String = UA): String? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 7000
            c.readTimeout = 9000
            c.setRequestProperty("User-Agent", ua)
            c.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (c.responseCode !in 200..299) null
            else c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }
}

object Sources {
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)

    // ------------------------------------------------------------------ LRCLIB

    fun lrclib(tr: Track): Lyrics? {
        for ((t, a) in tr.queries) {
            val js = Http.get("https://lrclib.net/api/search?track_name=${Http.enc(t)}&artist_name=${Http.enc(a)}") ?: continue
            pickLrclib(js, tr, t, strict = false)?.let { return it }
        }
        val (t0, a0) = tr.queries.first()
        val q = "$t0 ${Txt.firstArtist(a0)}".trim()
        val js = Http.get("https://lrclib.net/api/search?q=${Http.enc(q)}") ?: return null
        return pickLrclib(js, tr, t0, strict = true)
    }

    private class Cand(val o: JSONObject, val level: Int, val diff: Long)

    private fun pickLrclib(js: String, tr: Track, qTitle: String, strict: Boolean): Lyrics? {
        val arr = try { JSONArray(js) } catch (e: Exception) { return null }
        val cs = ArrayList<Cand>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("instrumental")) continue
            val dur = (o.optDouble("duration", 0.0) * 1000).toLong()
            val diff = if (tr.durationMs > 0 && dur > 0) abs(dur - tr.durationMs) else 0L
            if (strict && (diff > 5000 || Txt.titleSim(str(o, "trackName"), qTitle) < 0.7)) continue
            val level = when {
                o.optBoolean("hasWordSync") && str(o, "lyricsfile").isNotBlank() -> 3
                str(o, "syncedLyrics").isNotBlank() -> 2
                str(o, "plainLyrics").isNotBlank() -> 1
                else -> 0
            }
            if (level > 0) cs += Cand(o, level, diff)
        }
        cs.sortWith(compareBy<Cand>({ if (it.diff <= 3000) 0 else 1 }, { -it.level }, { it.diff }))
        for (c in cs) {
            if (c.level > 1 && c.diff > 15000) continue
            val synced = str(c.o, "syncedLyrics")
            val l = when (c.level) {
                3 -> Parse.lrclibYaml(str(c.o, "lyricsfile"))?.let { Parse.build(it, true, "LRCLIB", 2) }
                    ?: Parse.build(Parse.lrc(synced), true, "LRCLIB", 2)
                2 -> Parse.build(Parse.lrc(synced), true, "LRCLIB", 2)
                else -> Parse.buildPlain(str(c.o, "plainLyrics"), "LRCLIB", 2)
            }
            if (l != null) return l
        }
        return null
    }

    // ----------------------------------------------------------------- NetEase

    private val neHeaders = mapOf("Referer" to "https://music.163.com/", "Cookie" to "appver=2.0.2; os=pc")

    fun netease(tr: Track): Lyrics? {
        val seen = HashSet<Long>()
        for ((t, a) in tr.queries.take(2)) {
            val js = Http.get(
                "https://music.163.com/api/search/get?s=${Http.enc("$t $a".trim())}&type=1&limit=12",
                neHeaders, BROWSER_UA
            ) ?: continue
            val songs = try { JSONObject(js).optJSONObject("result")?.optJSONArray("songs") } catch (e: Exception) { null }
                ?: continue
            var bestId = -1L
            var bestScore = -1.0
            for (i in 0 until songs.length()) {
                val s = songs.optJSONObject(i) ?: continue
                val ts = Txt.titleSim(s.optString("name"), t)
                if (ts < 0.8) continue
                var am = false
                val arts = s.optJSONArray("artists")
                if (arts != null) for (k in 0 until arts.length()) {
                    if (Txt.artistMatch(arts.optJSONObject(k)?.optString("name").orEmpty(), a)) am = true
                }
                val d = s.optLong("duration")
                val diff = if (tr.durationMs > 0 && d > 0) abs(d - tr.durationMs) else -1L
                if (diff > 6000) continue
                if (!am && diff !in 0..1500) continue
                val score = ts + (if (am) 1.0 else 0.0) - (if (diff >= 0) diff / 10000.0 else 0.2)
                if (score > bestScore) { bestScore = score; bestId = s.optLong("id") }
            }
            if (bestId < 0 || !seen.add(bestId)) continue
            val lj = Http.get(
                "https://interface.music.163.com/api/song/lyric/v1?id=$bestId&lv=0&yv=0&tv=0&rv=0&kv=0&cp=false",
                neHeaders, BROWSER_UA
            ) ?: continue
            val o = try { JSONObject(lj) } catch (e: Exception) { continue }
            val yrc = o.optJSONObject("yrc")?.let { str(it, "lyric") }.orEmpty()
            if (yrc.isNotBlank()) Parse.build(Parse.yrc(yrc), true, "NetEase", 1)?.let { return it }
            val lrc = o.optJSONObject("lrc")?.let { str(it, "lyric") }.orEmpty()
            if (lrc.isNotBlank()) Parse.build(Parse.lrc(lrc), true, "NetEase", 1)?.let { return it }
        }
        return null
    }

    // -------------------------------------------------------------- Musixmatch

    private const val MXM = "https://apic-desktop.musixmatch.com/ws/1.1/"
    private const val MXM_APP = "web-desktop-app-v1.0"
    private const val MXM_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Musixmatch/0.19.4 Chrome/58.0.3029.110 Electron/1.7.6 Safari/537.36"
    private val mxmHeaders = mapOf("Cookie" to "AWSELB=0; AWSELBCORS=0")

    @Volatile private var mxmTok: String? = null
    @Volatile private var mxmFailAt = 0L

    private fun mxmToken(prefs: SharedPreferences): String? {
        mxmTok?.let { return it }
        val now = System.currentTimeMillis()
        prefs.getString("mxm_token", null)?.let {
            if (now - prefs.getLong("mxm_token_at", 0) < 7 * 86_400_000L) { mxmTok = it; return it }
        }
        if (now - mxmFailAt < 15 * 60_000) return null
        val js = Http.get("${MXM}token.get?app_id=$MXM_APP&format=json", mxmHeaders, MXM_UA)
        val tok = try {
            JSONObject(js ?: "").getJSONObject("message").optJSONObject("body")?.optString("user_token")
        } catch (e: Exception) { null }
        if (tok.isNullOrBlank() || tok.all { it == '0' } || tok.contains("upgrade", true)) {
            mxmFailAt = now
            return null
        }
        mxmTok = tok
        prefs.edit().putString("mxm_token", tok).putLong("mxm_token_at", now).apply()
        return tok
    }

    private fun mxmDrop(prefs: SharedPreferences) {
        mxmTok = null
        mxmFailAt = System.currentTimeMillis()
        prefs.edit().remove("mxm_token").apply()
    }

    fun musixmatch(tr: Track, prefs: SharedPreferences): Lyrics? {
        val tok = mxmToken(prefs) ?: return null
        val durS = if (tr.durationMs > 0) (tr.durationMs / 1000).toString() else ""
        for ((t, a) in tr.queries.take(2)) {
            val url = "${MXM}macro.subtitles.get?format=json&namespace=lyrics_richsynched&subtitle_format=mxm" +
                "&app_id=$MXM_APP&q_track=${Http.enc(t)}&q_artist=${Http.enc(a)}&q_artists=${Http.enc(a)}" +
                "&q_album=${Http.enc(tr.album)}&q_duration=$durS&usertoken=${Http.enc(tok)}"
            val js = Http.get(url, mxmHeaders, MXM_UA) ?: continue
            val msg = try { JSONObject(js).getJSONObject("message") } catch (e: Exception) { continue }
            val st = msg.optJSONObject("header")?.optInt("status_code") ?: 0
            if (st == 401) { mxmDrop(prefs); return null }
            val calls = msg.optJSONObject("body")?.optJSONObject("macro_calls") ?: continue
            fun body(name: String) = calls.optJSONObject(name)?.optJSONObject("message")?.optJSONObject("body")
            val trk = body("matcher.track.get")?.optJSONObject("track") ?: continue
            if (Txt.titleSim(trk.optString("track_name"), t) < 0.6) continue
            val len = trk.optLong("track_length") * 1000
            if (tr.durationMs > 0 && len > 0 && abs(len - tr.durationMs) > 8000) continue
            if (trk.optInt("instrumental") == 1) return null
            if (trk.optInt("has_richsync") == 1) {
                val rj = Http.get(
                    "${MXM}track.richsync.get?format=json&subtitle_format=mxm&app_id=$MXM_APP" +
                        "&commontrack_id=${trk.optLong("commontrack_id")}&usertoken=${Http.enc(tok)}",
                    mxmHeaders, MXM_UA
                )
                val rb = try {
                    JSONObject(rj ?: "").getJSONObject("message").optJSONObject("body")
                        ?.optJSONObject("richsync")?.optString("richsync_body")
                } catch (e: Exception) { null }
                if (!rb.isNullOrBlank()) {
                    Parse.mxmRich(rb)?.let { Parse.build(it, true, "Musixmatch", 3) }?.let { return it }
                }
            }
            val sub = body("track.subtitles.get")?.optJSONArray("subtitle_list")?.optJSONObject(0)
                ?.optJSONObject("subtitle")?.optString("subtitle_body")
            if (!sub.isNullOrBlank()) Parse.mxmSub(sub)?.let { Parse.build(it, false, "Musixmatch", 3) }?.let { return it }
            return null
        }
        return null
    }
}
