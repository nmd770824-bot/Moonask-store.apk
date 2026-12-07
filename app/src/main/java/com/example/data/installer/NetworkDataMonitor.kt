package com.example.data.installer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.Locale

/**
 * Utility for monitoring network connection type, transfer speed, and formatting data consumption
 * during APK uploads and downloads (Mobile Data vs Wi-Fi usage).
 */
object NetworkDataMonitor {

    fun getActiveNetworkType(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "Internet"
            val activeNet = cm.activeNetwork ?: return "Mobile Data"
            val caps = cm.getNetworkCapabilities(activeNet) ?: return "Mobile Data"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Mobile Data"
            }
        } catch (_: Exception) {
            "Mobile Data"
        }
    }

    fun formatBytesToMb(bytes: Long): String {
        val mb = bytes.coerceAtLeast(0L).toFloat() / (1024f * 1024f)
        return String.format(Locale.US, "%.1f MB", mb)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe <= 0L -> "0 KB/s"
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB/s", safe.toFloat() / (1024f * 1024f))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB/s", safe.toFloat() / 1024f)
            else -> "$safe B/s"
        }
    }

    fun formatProgressSummary(downloadedBytes: Long, totalBytes: Long, networkType: String): String {
        val downloadedMb = formatBytesToMb(downloadedBytes)
        return if (totalBytes > 0L) {
            val totalMb = formatBytesToMb(totalBytes)
            "$downloadedMb / $totalMb ($networkType)"
        } else {
            "$downloadedMb ($networkType)"
        }
    }

    fun formatDataUsage(downloadedBytes: Long, totalBytes: Long, networkType: String): String {
        return formatProgressSummary(downloadedBytes, totalBytes, networkType)
    }
}
