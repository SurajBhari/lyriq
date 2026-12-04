package com.lyriq.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Queries every source in parallel. Word-synced results are shown the moment they
 * arrive; otherwise we wait briefly for something better. A later result replaces the
 * shown one only if it is a strictly better sync level (line -> word).
 */
class LyricsRepo(ctx: Context) {
    private val app = ctx.applicationContext
    private val prefs = app.getSharedPreferences("lyriq", Context.MODE_PRIVATE)
    private val pool = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    // Kept in files/ (not cache/) so listening history can show lyrics offline.
    private val dir = dir(app)
    private var gen = 0
    private val mem = object : LinkedHashMap<String, Lyrics?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics?>) = size > 40
    }

    private var memGen = prefs.getInt(K.CACHE_GEN, 0)

    fun cancel() { gen++ }

    companion object {
        /** Deletes every saved lyric file; running repos drop their memory cache on next fetch. */
        fun clearCache(ctx: Context) {
            File(ctx.applicationContext.cacheDir, "lyrics").listFiles()?.forEach { it.delete() }
            dir(ctx).listFiles()?.forEach { it.delete() }
            val p = ctx.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)
            p.edit().putInt(K.CACHE_GEN, p.getInt(K.CACHE_GEN, 0) + 1).apply()
        }

        private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "lyrics").apply { mkdirs() }

        private fun name(key: String) =
            MessageDigest.getInstance("MD5").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } + ".json"

        /** Saved lyrics for a track key, or null. Reads the disk, so call it off the main thread. */
        fun saved(ctx: Context, key: String): Lyrics? = try {
            val f = File(dir(ctx), name(key)).takeIf { it.exists() }
                ?: File(ctx.applicationContext.cacheDir, "lyrics/" + name(key)).takeIf { it.exists() }
            f?.let { Parse.fromJson(it.readText()) }
        } catch (e: Exception) { null }

        fun hasSaved(ctx: Context, key: String) =
            File(dir(ctx), name(key)).exists() || File(ctx.applicationContext.cacheDir, "lyrics/" + name(key)).exists()
    }

    /** cb(lyricsToShow, stillSearching) — always called on the main thread. */
    fun fetch(track: Track, force: Boolean, cb: (Lyrics?, Boolean) -> Unit) {
        val my = ++gen
        val key = track.key
        val g = prefs.getInt(K.CACHE_GEN, 0)
        if (g != memGen) { memGen = g; mem.clear() }
        if (!force && mem.containsKey(key)) { cb(mem[key], false); return }
        cb(null, true)
        pool.execute {
            if (!force) {
                val cached = readDisk(key)
                if (cached != null) {
                    main.post { if (gen == my) { mem[key] = cached; cb(cached, false) } }
                    return@execute
                }
            }
            main.post { if (gen == my) Session(my, track, cb).start() }
        }
    }

    private inner class Session(val my: Int, val track: Track, val cb: (Lyrics?, Boolean) -> Unit) {
        var best: Lyrics? = null
        var shown: Lyrics? = null
        var pending = 0

        fun start() {
            val jobs = ArrayList<() -> Lyrics?>()
            if (prefs.getBoolean(K.SRC_MXM, true)) jobs += { Sources.musixmatch(track, prefs) }
            if (prefs.getBoolean(K.SRC_LRCLIB, true)) jobs += { Sources.lrclib(track) }
            if (prefs.getBoolean(K.SRC_NETEASE, true)) jobs += { Sources.netease(track) }
            if (jobs.isEmpty()) { cb(null, false); return }
            pending = jobs.size
            for (j in jobs) pool.execute {
                val r = try { j() } catch (t: Throwable) { null }
                main.post { onResult(r) }
            }
            main.postDelayed({
                val b = best
                if (gen == my && shown == null && b != null) show(b)
            }, 3500)
        }

        fun onResult(r: Lyrics?) {
            pending--
            if (gen != my) return
            if (r != null && (best == null || r.score > best!!.score)) best = r
            val b = best
            if (b != null) {
                val s = shown
                if (s == null) {
                    if (b.sync == Sync.WORD || pending == 0) show(b)
                } else if (b.sync > s.sync) show(b)
            }
            if (pending == 0) {
                mem[track.key] = best
                best?.let { l -> pool.execute { writeDisk(track.key, l) } }
                cb(shown ?: best, false)
            }
        }

        fun show(l: Lyrics) {
            shown = l
            cb(l, pending > 0)
        }
    }

    private fun file(key: String) = File(dir, name(key))

    private fun readDisk(key: String): Lyrics? = saved(app, key)

    private fun writeDisk(key: String, l: Lyrics) {
        try { file(key).writeText(Parse.toJson(l)) } catch (_: Exception) { }
    }
}
