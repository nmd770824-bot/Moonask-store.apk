package com.example.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R

/**
 * Play Store-like Pop-Up System Notification Engine for MoonAsk Store.
 * Delivers heads-up pop-up notifications on Android mobile screens for:
 * 1. App installation success with direct "Open" action button.
 * 2. Real-time APK download progress.
 * 3. App updates available for installed apps.
 * 4. MoonAsk Store self-update alerts.
 */
object StoreNotificationManager {

    private const val TAG = "StoreNotificationMgr"

    const val CHANNEL_APP_INSTALLED = "channel_moonask_installs"
    const val CHANNEL_APP_UPDATES = "channel_moonask_updates"
    const val CHANNEL_STORE_UPDATE = "channel_moonask_self_update"
    const val CHANNEL_APK_UPLOAD = "channel_moonask_apk_uploads"

    private var channelsCreated = false

    fun createNotificationChannels(context: Context) {
        if (channelsCreated) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

            val installChannel = NotificationChannel(
                CHANNEL_APP_INSTALLED,
                "App Installations",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shows Play Store-like pop-up notifications when an app is downloaded and installed"
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
            }

            val updatesChannel = NotificationChannel(
                CHANNEL_APP_UPDATES,
                "App Updates Available",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifies when newly published updates are available for your installed apps"
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
            }

            val storeSelfChannel = NotificationChannel(
                CHANNEL_STORE_UPDATE,
                "MoonAsk Store Updates",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifies when an updated version of MoonAsk Store is ready to install"
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
            }

            val uploadChannel = NotificationChannel(
                CHANNEL_APK_UPLOAD,
                "Developer APK Uploads",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifies developers when an APK upload reaches 100% and finishes verification"
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
            }

            notificationManager.createNotificationChannels(
                listOf(installChannel, updatesChannel, storeSelfChannel, uploadChannel)
            )
            channelsCreated = true
            Log.d(TAG, "Notification channels created successfully.")
        }
    }

    /**
     * Show Play Store-style pop-up notification when an app finishes installing.
     * Features:
     * - Heads-up pop-up alert
     * - "Open" action button that immediately launches the installed app
     */
    fun showAppInstalledNotification(
        context: Context,
        appName: String,
        packageName: String,
        iconUrl: String? = null
    ) {
        try {
            createNotificationChannels(context)

            val notificationManager = NotificationManagerCompat.from(context)
            if (!notificationManager.areNotificationsEnabled()) {
                Log.w(TAG, "Notifications are disabled by user on device.")
                return
            }

            // Intent to launch the installed app directly
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            } ?: Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("EXTRA_NAV_TARGET", "HOME")
            }

            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }

            val contentPendingIntent = PendingIntent.getActivity(
                context,
                packageName.hashCode(),
                launchIntent,
                flag
            )

            val openAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                "Open",
                contentPendingIntent
            ).build()

            val notificationId = (packageName.hashCode() and 0x7FFFFFFF)

            val notification = NotificationCompat.Builder(context, CHANNEL_APP_INSTALLED)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("$appName installed")
                .setContentText("Successfully installed. Tap to open.")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$appName is now ready on your phone.\nPackage: $packageName\nTap to open the app now.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(contentPendingIntent)
                .addAction(openAction)
                .build()

            notificationManager.notify(notificationId, notification)
            Log.i(TAG, "Posted Play Store pop-up notification for installed app: $appName ($packageName)")
        } catch (e: Exception) {
            Log.e(TAG, "Error posting app installed notification: ${e.message}", e)
        }
    }

    /**
     * Show Play Store-style pop-up notification when an app update is available.
     */
    fun showAppUpdateAvailableNotification(
        context: Context,
        appId: String,
        appName: String,
        versionName: String,
        versionCode: Int,
        whatsNew: String
    ) {
        try {
            createNotificationChannels(context)

            val notificationManager = NotificationManagerCompat.from(context)
            if (!notificationManager.areNotificationsEnabled()) return

            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("EXTRA_NAV_TARGET", "DETAILS")
                putExtra("EXTRA_APP_ID", appId)
                putExtra("EXTRA_UPDATE_AVAILABLE", true)
            }

            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                (appId.hashCode() and 0x7FFFFFFF),
                intent,
                flag
            )

            val updateAction = NotificationCompat.Action.Builder(
                android.R.drawable.stat_sys_download,
                "Update Now",
                pendingIntent
            ).build()

            val notification = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Update Available: $appName")
                .setContentText("Version $versionName (Code $versionCode) is ready to install.")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$appName has an update on MoonAsk Store (v$versionName).\n\nWhat's new: ${whatsNew.ifBlank { "Performance improvements and bug fixes." }}\n\nTap to download update.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .addAction(updateAction)
                .build()

            notificationManager.notify(appId.hashCode() and 0x7FFFFFFF, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Error posting app update notification: ${e.message}", e)
        }
    }

    /**
     * Show Play Store-style pop-up notification when MoonAsk Store has a self-update available.
     */
    fun showStoreSelfUpdateNotification(
        context: Context,
        latestVersionName: String,
        latestVersionCode: Int,
        releaseNotes: String
    ) {
        try {
            createNotificationChannels(context)

            val notificationManager = NotificationManagerCompat.from(context)
            if (!notificationManager.areNotificationsEnabled()) return

            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("EXTRA_STORE_SELF_UPDATE", true)
            }

            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                8888,
                intent,
                flag
            )

            val updateAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_upload,
                "Install Store Update",
                pendingIntent
            ).build()

            val notification = NotificationCompat.Builder(context, CHANNEL_STORE_UPDATE)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("MoonAsk Store Update Available: v$latestVersionName")
                .setContentText("A new release of MoonAsk Store (Code $latestVersionCode) is live. Tap to update.")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("MoonAsk Store v$latestVersionName is ready to install on your phone.\n\nChangelog: ${releaseNotes.ifBlank { "Automatic installer optimizations & stability fixes." }}\n\nTap to update.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .addAction(updateAction)
                .build()

            notificationManager.notify(9999, notification)
            Log.i(TAG, "Posted MoonAsk Store self-update notification for v$latestVersionName")
        } catch (e: Exception) {
            Log.e(TAG, "Error posting store self update notification: ${e.message}", e)
        }
    }

    /**
     * Show notification when a developer's APK upload reaches 100% and finishes verification.
     */
    fun showApkUploadCompletedNotification(
        context: Context,
        appName: String,
        versionName: String,
        isUpdate: Boolean = false,
        pendingAdminReview: Boolean = false
    ) {
        try {
            createNotificationChannels(context)

            val notificationManager = NotificationManagerCompat.from(context)
            if (!notificationManager.areNotificationsEnabled()) return

            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("EXTRA_NAV_TARGET", "HOME")
            }

            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                ("upload_${appName}_${versionName}".hashCode() and 0x7FFFFFFF),
                intent,
                flag
            )

            val title = if (isUpdate) {
                "APK Update Uploaded (100%): $appName"
            } else {
                "APK Upload Completed (100%): $appName"
            }
            val body = when {
                pendingAdminReview -> "$appName v$versionName verified APK & metadata saved for Super Admin review."
                isUpdate -> "$appName v$versionName update published. Installed users will now see the Update button."
                else -> "$appName v$versionName verified APK uploaded and synced successfully."
            }

            val notification = NotificationCompat.Builder(context, CHANNEL_APK_UPLOAD)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            notificationManager.notify(("upload_$appName".hashCode() and 0x7FFFFFFF), notification)
            Log.i(TAG, "Posted APK upload completion notification for $appName v$versionName")
        } catch (e: Exception) {
            Log.e(TAG, "Error posting APK upload completed notification: ${e.message}", e)
        }
    }
}
