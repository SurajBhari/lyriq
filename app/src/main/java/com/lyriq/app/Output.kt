package com.lyriq.app

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Where the music is coming out of right now (phone speaker, a Bluetooth speaker, headphones…),
 * so every speaker can remember its own sync offset. Bluetooth speakers lag by different
 * amounts, which is why one global offset never quite works.
 */
class Dev(val id: String, val name: String)

object Output {
    val PHONE = Dev("phone", "Phone speaker")

    fun current(ctx: Context): Dev {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return PHONE
        // Android 13+ can tell us exactly which device media is routed to.
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
                val routed = am.getAudioDevicesForAttributes(attrs)
                routed.firstOrNull { rank(it.type) > 0 }?.let { return dev(it) }
                if (routed.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }) return PHONE
            } catch (_: Throwable) { }
        }
        val outs = try { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } catch (e: Throwable) { emptyArray() }
        val best = outs.filter { rank(it.type) > 0 }.maxByOrNull { rank(it.type) } ?: return PHONE
        return dev(best)
    }

    /** Higher wins when several outputs are connected (Android plays to the newest external one). */
    private fun rank(type: Int): Int = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 9
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> 7
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> 6
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> 5
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE -> 4
        else -> if (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) 8
        else if (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_HDMI_EARC) 5
        else 0
    }

    private fun dev(d: AudioDeviceInfo): Dev {
        val product = d.productName?.toString()?.trim().orEmpty()
        val generic = product.isEmpty() || product.equals(Build.MODEL, true)
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bt"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "usb"
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> "hdmi"
            else -> if (Build.VERSION.SDK_INT >= 31 && (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) "ble" else "out"
        }
        val name = if (!generic) product else when (kind) {
            "bt", "ble" -> "Bluetooth"
            "wired" -> "Headphones"
            "usb" -> "USB audio"
            "hdmi" -> "TV (HDMI)"
            else -> "Speaker"
        }
        return Dev(kind + ":" + name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_'), name)
    }

    /** Calls [onChange] (on the main thread) whenever an output is plugged in or drops off. */
    fun watch(ctx: Context, onChange: () -> Unit): () -> Unit {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return {}
        val main = Handler(Looper.getMainLooper())
        // Routing settles a moment after the connect event, so check again shortly after.
        val again = Runnable { onChange() }
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { onChange(); main.removeCallbacks(again); main.postDelayed(again, 1200) }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { onChange(); main.removeCallbacks(again); main.postDelayed(again, 1200) }
        }
        am.registerAudioDeviceCallback(cb, main)
        return { am.unregisterAudioDeviceCallback(cb); main.removeCallbacks(again) }
    }
}

/** Sync offsets, one per speaker. A speaker you haven't tuned yet starts from the global offset. */
object Offsets {
    private const val PREFIX = "offset@"
    private const val NAME = "offname@"

    fun get(p: SharedPreferences, d: Dev): Long {
        val global = p.getLong(K.OFFSET, 0)
        if (!p.getBoolean(K.PER_DEVICE, true)) return global
        return p.getLong(PREFIX + d.id, global)
    }

    fun set(p: SharedPreferences, d: Dev, v: Long) {
        if (!p.getBoolean(K.PER_DEVICE, true)) { p.edit().putLong(K.OFFSET, v).apply(); return }
        p.edit().putLong(PREFIX + d.id, v).putString(NAME + d.id, d.name).apply()
    }

    fun current(ctx: Context, p: SharedPreferences) = get(p, Output.current(ctx))

    /** Every speaker that has its own offset: name to milliseconds. */
    fun saved(p: SharedPreferences): List<Pair<String, Long>> = p.all.keys.filter { it.startsWith(PREFIX) }.map { k ->
        val id = k.removePrefix(PREFIX)
        (p.getString(NAME + id, null) ?: id) to p.getLong(k, 0)
    }.sortedBy { it.first.lowercase() }

    fun forget(p: SharedPreferences) {
        val e = p.edit()
        p.all.keys.filter { it.startsWith(PREFIX) || it.startsWith(NAME) }.forEach { e.remove(it) }
        e.apply()
    }
}
