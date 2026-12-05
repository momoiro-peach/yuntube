package com.yuntube.app

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings

object Connectivity {
    private fun caps(context: Context): NetworkCapabilities? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.getNetworkCapabilities(cm.activeNetwork)
    }

    /**
     * True when the active connection is metered: cellular data, a phone hotspot, or a VPN
     * running over cellular. These are the cases where downloading may cost money.
     */
    fun isOnMobileData(context: Context): Boolean {
        val c = caps(context) ?: return false
        return !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Whether a download may run now: connected, and on Wi-Fi unless mobile data is allowed. */
    fun isUsable(context: Context, allowMetered: Boolean): Boolean {
        val c = caps(context) ?: return false
        if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return allowMetered || c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Wi-Fi quick panel on Android 10+, full Wi-Fi settings before that. */
    fun wifiSettingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI)
        else Intent(Settings.ACTION_WIFI_SETTINGS)
}
