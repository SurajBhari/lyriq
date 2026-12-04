package com.lyriq.app

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Checks GitHub Releases for a newer Lyriq, downloads the APK and hands it to Android's
 * installer. Android refuses the update unless it's signed with the same key as the
 * installed app, so a tampered download can never replace it.
 */
object Updater {
    const val REPO = "SurajBhari/lyriq"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val AUTO_EVERY_MS = 30 * 60_000L

    class Release(val version: String, val apkUrl: String, val size: Long, val page: String)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" } catch (e: Exception) { "0" }

    /** Numeric compare: 1.10 > 1.9, 1.6.1 > 1.6. */
    fun newer(a: String, b: String): Boolean {
        val x = a.trimStart('v', 'V').split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.trimStart('v', 'V').split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    fun parse(json: String): Release? = try {
        val o = JSONObject(json)
        val tag = o.getString("tag_name")
        val assets = o.optJSONArray("assets")
        var url: String? = null
        var size = 0L
        if (assets != null) for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", true)) {
                url = a.getString("browser_download_url"); size = a.optLong("size"); break
            }
        }
        if (url == null || o.optBoolean("draft") || o.optBoolean("prerelease")) null
        else Release(tag.trimStart('v', 'V'), url, size, o.optString("html_url"))
    } catch (e: Exception) { null }

    /** Background check with no UI: calls [cb] on the main thread with the newer release, or null. */
    fun peek(ctx: Context, cb: (Release?) -> Unit) {
        val cur = currentVersion(ctx)
        io.execute {
            val r = fetchLatest()
            main.post { cb(r?.takeIf { newer(it.version, cur) }) }
        }
    }

    fun fetchLatest(): Release? = Http.get(API, mapOf("Accept" to "application/vnd.github+json"))?.let { parse(it) }

    /**
     * Automatic check (on app open): at most every 30 minutes, silent when up to date or offline,
     * and quiet about a version the user chose to skip. [manual] = from the settings button.
     */
    fun check(act: Activity, manual: Boolean = false) {
        val prefs = act.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)
        if (!manual) {
            if (!prefs.getBoolean(K.UPDATE_AUTO, true)) return
            if (System.currentTimeMillis() - prefs.getLong(K.UPDATE_LAST, 0) < AUTO_EVERY_MS) return
        }
        if (busy) return
        busy = true
        io.execute {
            val r = fetchLatest()
            main.post {
                busy = false
                if (act.isFinishing || act.isDestroyed) return@post
                val cur = currentVersion(act)
                when {
                    r == null -> if (manual) toast(act, "Couldn't reach GitHub. Try again in a bit.")
                    !newer(r.version, cur) -> {
                        prefs.edit().putLong(K.UPDATE_LAST, System.currentTimeMillis()).apply()
                        if (manual) toast(act, "You're on the latest version ($cur)")
                    }
                    !manual && prefs.getString(K.UPDATE_SKIP, null) == r.version -> {
                        prefs.edit().putLong(K.UPDATE_LAST, System.currentTimeMillis()).apply()
                    }
                    else -> {
                        prefs.edit().putLong(K.UPDATE_LAST, System.currentTimeMillis()).apply()
                        offer(act, r, cur)
                    }
                }
            }
        }
    }

    private fun offer(act: Activity, r: Release, cur: String) {
        val size = if (r.size > 0) "  ·  ${(r.size + 1023) / 1024} KB" else ""
        AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Lyriq ${r.version} is ready")
            .setMessage("You're on $cur.$size\n\nIt downloads from GitHub and installs over this version. Your settings stay.")
            .setPositiveButton("Update") { _, _ -> download(act, r) }
            .setNegativeButton("Later", null)
            .setNeutralButton("Skip this version") { _, _ ->
                act.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE).edit().putString(K.UPDATE_SKIP, r.version).apply()
            }
            .show()
    }

    private fun download(act: Activity, r: Release) {
        val dlg = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Downloading Lyriq ${r.version}")
            .setMessage("Starting…")
            .setCancelable(false)
            .show()
        val out = File(act.cacheDir, "update.apk")
        io.execute {
            var ok = false
            var c: HttpURLConnection? = null
            try {
                // GitHub redirects release downloads to its CDN; HttpURLConnection follows same-protocol redirects.
                c = URL(r.apkUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", Http.UA)
                c.instanceFollowRedirects = true
                if (c.responseCode in 200..299) {
                    val total = c.contentLengthLong.takeIf { it > 0 } ?: r.size
                    var done = 0L
                    var lastPct = -1
                    c.inputStream.use { inp ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                if (pct != lastPct) {
                                    lastPct = pct
                                    main.post { dlg.setMessage(if (pct >= 0) "$pct%" else "${done / 1024} KB") }
                                }
                            }
                        }
                    }
                    ok = out.length() > 0 && (total <= 0 || out.length() == total)
                }
            } catch (e: Exception) {
                ok = false
            } finally {
                c?.disconnect()
            }
            main.post {
                try { dlg.dismiss() } catch (_: Exception) { }
                if (!ok) { out.delete(); toast(act, "Download failed. Check your connection and try again."); return@post }
                install(act, out)
            }
        }
    }

    /** Android 8+ asks the user once to let Lyriq install apps; after that it's one tap per update. */
    private fun install(act: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            prefs(act).edit().putBoolean(K.UPDATE_PENDING, true).apply()
            AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("One-time permission")
                .setMessage("To install updates, Android needs you to allow Lyriq to install apps. Turn on \"Allow from this source\", then come back.")
                .setPositiveButton("Open settings") { _, _ ->
                    try {
                        act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                    } catch (e: Exception) {
                        toast(act, "Couldn't open settings")
                    }
                }
                .setNegativeButton("Cancel") { _, _ -> prefs(act).edit().remove(K.UPDATE_PENDING).apply() }
                .show()
            return
        }
        commit(act, apk)
    }

    /** Call from onResume: continues an update that was waiting on the install permission. */
    fun resume(act: Activity) {
        // Persisted, because granting the permission can restart the app process.
        if (!prefs(act).getBoolean(K.UPDATE_PENDING, false)) return
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) return
        prefs(act).edit().remove(K.UPDATE_PENDING).apply()
        val apk = File(act.cacheDir, "update.apk")
        if (apk.exists()) commit(act, apk)
    }

    private fun prefs(c: Context) = c.getSharedPreferences(K.PREFS, Context.MODE_PRIVATE)

    private fun commit(ctx: Context, apk: File) {
        try {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(ctx.packageName)
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                s.openWrite("lyriq.apk", 0, apk.length()).use { o ->
                    apk.inputStream().use { it.copyTo(o) }
                    s.fsync(o)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResult::class.java), flags)
                s.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            toast(ctx, "Couldn't start the install: ${e.message}")
        }
    }

    private fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
}

/** Receives the installer's answer: shows Android's confirm screen, or explains a failure. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else i.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(confirm) } catch (_: Exception) { }
            }
            PackageInstaller.STATUS_SUCCESS -> File(ctx.cacheDir, "update.apk").delete()
            PackageInstaller.STATUS_FAILURE_ABORTED -> { } // user tapped cancel
            else -> {
                val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                val hint = if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_FAILURE_CONFLICT)
                    " (the download wasn't signed with the same key as this install)" else ""
                Toast.makeText(ctx, "Update failed: $msg$hint", Toast.LENGTH_LONG).show()
            }
        }
    }
}
