package com.example.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.R

object WebStoreShortcutHelper {
    const val DEFAULT_WEB_STORE_URL = "https://moonaskstore.com/"
    const val SHORTCUT_ID = "moonask_store_web_pwa"
    private const val PREFS_NAME = "moonask_web_store_prefs"
    private const val KEY_WEB_URL = "web_store_url"

    fun normalizeStoreUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return DEFAULT_WEB_STORE_URL
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return if (withScheme.endsWith("/") || withScheme.contains("?")) withScheme else "$withScheme/"
    }

    fun getWebStoreUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_WEB_URL, null)
        return if (saved.isNullOrBlank()) DEFAULT_WEB_STORE_URL else normalizeStoreUrl(saved)
    }

    fun saveWebStoreUrl(context: Context, rawUrl: String): String {
        val normalized = normalizeStoreUrl(rawUrl)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WEB_URL, normalized)
            .apply()
        return normalized
    }

    fun buildShortcutLaunchUrl(baseUrl: String): String {
        val sep = if (baseUrl.contains("?")) "&" else "?"
        return "$baseUrl${sep}source=shortcut"
    }

    fun buildOpenInChromeIntent(url: String, preferChrome: Boolean = true): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (preferChrome) {
                setPackage("com.android.chrome")
            }
        }
    }

    fun openWebStoreInBrowser(context: Context, url: String = getWebStoreUrl(context)): Boolean {
        val target = normalizeStoreUrl(url)
        return try {
            context.startActivity(buildOpenInChromeIntent(target, preferChrome = true))
            true
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(buildOpenInChromeIntent(target, preferChrome = false))
                true
            } catch (_: Throwable) {
                Toast.makeText(context, "No browser found to open $target", Toast.LENGTH_SHORT).show()
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun pinWebStoreHomeShortcut(context: Context, baseUrl: String = getWebStoreUrl(context)): Boolean {
        val target = buildShortcutLaunchUrl(normalizeStoreUrl(baseUrl))
        val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, SHORTCUT_ID)
            .setShortLabel("MoonAsk Store")
            .setLongLabel("MoonAsk Store Web App")
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()

        return if (ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            val pinned = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
            if (pinned) {
                Toast.makeText(
                    context,
                    "Add MoonAsk Store shortcut to your Home screen or open Chrome ⋮ → Install app.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                openWebStoreInBrowser(context, target)
            }
            pinned
        } else {
            Toast.makeText(
                context,
                "Opening Chrome — tap ⋮ (3-dot menu) → Install app / Add to Home screen.",
                Toast.LENGTH_LONG
            ).show()
            openWebStoreInBrowser(context, target)
        }
    }
}
