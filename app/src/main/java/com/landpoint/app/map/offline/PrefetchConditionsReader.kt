package com.landpoint.app.map.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build

/**
 * Reads the radios and the battery once, into the plain [PrefetchConditions]
 * the pure gate consumes.
 *
 * Kept separate from [TilePrefetchWorker] so the platform calls live in one
 * place and the worker's body stays a short, readable sequence of "read, gate,
 * fetch". The worker also has a no-network fast path that skips even
 * constructing this, since asking the system for capabilities a process about
 * to bail out will never use is wasted work.
 *
 * Nothing here is cached. The worker runs at most every twelve hours or on a
 * manual tap, so a fresh read each time is both correct (the user may have
 * switched networks between runs) and cheap (two system service calls).
 */
class PrefetchConditionsReader(private val context: Context) {

    /**
     * The current conditions, or null when the platform reports nothing usable.
     *
     * Null rather than a `PrefetchConditions(false, …)` because the distinction
     * matters to logging: a worker that found no connectivity manager is a
     * different fault from one that found a metered connection, and folding
     * both into the same answer hides the one worth reporting.
     */
    fun read(thresholdPercent: Int): PrefetchConditions? {
        val onWifi = onUnmeteredWifi() ?: return null
        val percent = batteryPercent() ?: return null
        return PrefetchConditions(
            onUnmeteredWifi = onWifi,
            batteryPercent = percent,
            batteryThresholdPercent = thresholdPercent
        )
    }

    /**
     * True only when the active network is WiFi and the system marks it
     * unmetered.
     *
     * Both halves are required and both come from [NetworkCapabilities]: a
     * WiFi transport without `NET_CAPABILITY_NOT_METERED` is a captive hotspot
     * or a tethered phone, and treating either as free is how an app quietly
     * burns through someone's data plan. Pre-M (API 23) has no
     * `getNetworkCapabilities`, but the app's `minSdk` is 24, so the guarded
     * branch is defence in depth rather than a real code path.
     */
    private fun onUnmeteredWifi(): Boolean? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            return cm.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI
        }
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        return isWifi && isUnmetered && hasInternet
    }

    /**
     * Battery level as a whole-number percentage, the same shape the gate's
     * threshold is expressed in.
     *
     * Read from the sticky [BatteryManager] broadcast rather than registering a
     * receiver: a periodic worker only wants a one-shot reading, and a
     * registered receiver it forgot to unregister is how a worker leaks. The
     * scale guard is for older batteries that report a scale of zero, where the
     * division would otherwise throw.
     */
    private fun batteryPercent(): Int? {
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        val intent = context.registerReceiver(null, filter) ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return (level * 100) / scale
    }
}
