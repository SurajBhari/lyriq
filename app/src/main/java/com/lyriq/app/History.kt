package com.lyriq.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** One song you've listened to. Its lyrics stay in LyricsRepo's saved files, readable offline. */
class Played(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val key: String,
    var lastAt: Long,
    var count: Int,
) {
    fun track() = Track(title, artist, album, durationMs)
}

/**
 * Recently played songs, newest first, one entry per song (replaying bumps it to the top
 * and counts it). Capped at [MAX]. Stored as a small JSON file in the app's private files.
 */
object History {
    const val MAX = 300
    private val io = Executors.newSingleThreadExecutor()
    private var cache: MutableList<Played>? = null

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "history.json")

    @Synchronized
    fun all(ctx: Context): List<Played> = load(ctx).toList()

    @Synchronized
    private fun load(ctx: Context): MutableList<Played> {
        cache?.let { return it }
        val list = ArrayList<Played>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val a = JSONArray(f.readText())
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    list += Played(
                        o.getString("t"), o.optString("a"), o.optString("al"), o.optLong("d"),
                        o.getString("k"), o.optLong("at"), o.optInt("n", 1),
                    )
                }
            }
        } catch (_: Exception) { }
        cache = list
        return list
    }

    /** Records a play. Called on the main thread; the write happens in the background. */
    fun record(ctx: Context, t: Track) {
        if (!ctx.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE).getBoolean(K.HISTORY, true)) return
        val app = ctx.applicationContext
        io.execute {
            synchronized(this) {
                val list = load(app)
                val now = System.currentTimeMillis()
                val old = list.firstOrNull { it.key == t.key }
                // The same song re-reported within 10 minutes is still the same listen.
                if (old != null && list.indexOf(old) == 0 && now - old.lastAt < 10 * 60_000) { old.lastAt = now; save(app, list); return@execute }
                if (old != null) list.remove(old)
                list.add(0, Played(t.title, t.artist, t.album, t.durationMs, t.key, now, (old?.count ?: 0) + 1))
                while (list.size > MAX) list.removeAt(list.size - 1)
                save(app, list)
            }
        }
    }

    @Synchronized
    fun remove(ctx: Context, key: String) {
        val list = load(ctx)
        list.removeAll { it.key == key }
        val app = ctx.applicationContext
        val copy = list.toList()
        io.execute { synchronized(this) { save(app, copy) } }
    }

    @Synchronized
    fun clear(ctx: Context) {
        load(ctx).clear()
        val app = ctx.applicationContext
        io.execute { synchronized(this) { file(app).delete() } }
    }

    private fun save(ctx: Context, list: List<Played>) {
        val a = JSONArray()
        for (p in list) a.put(JSONObject().apply {
            put("t", p.title); put("a", p.artist); put("al", p.album); put("d", p.durationMs)
            put("k", p.key); put("at", p.lastAt); put("n", p.count)
        })
        try {
            val f = file(ctx)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(a.toString())
            tmp.renameTo(f)
        } catch (_: Exception) { }
    }
}
