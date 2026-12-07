package com.example.data.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SupabaseStoreService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Background CoroutineWorker that checks local/Supabase catalog and store self-update releases
 * for newer version codes of apps installed on the user's device and triggers update notifications.
 */
class AppUpdateCheckWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    companion object {
        const val TAG = "AppUpdateCheckWorker"
        const val CHANNEL_ID = "moonask_app_updates"
        const val CHANNEL_NAME = "MoonAsk App Updates"
        const val UNIQUE_PERIODIC_WORK_NAME = "moonask_periodic_update_checker"
        const val UNIQUE_ONE_TIME_WORK_NAME = "moonask_instant_update_checker"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        Log.i(TAG, "Starting background check for installed app updates...")
        createNotificationChannel()

        val installedPackagesMap = getInstalledPackagesMap()
        val persistence = StoreLocalPersistenceManager(context)
        val publishedStoreApps = fetchPublishedStoreApps(persistence)

        var updatesFoundCount = 0

        for (storeApp in publishedStoreApps) {
            val installedVersionCode = installedPackagesMap[storeApp.packageName]
            if (installedVersionCode != null &&
                storeApp.publicationStatus == PublicationStatus.PUBLISHED &&
                storeApp.resolvedPublishedVersionCode > installedVersionCode
            ) {
                updatesFoundCount++
                postUpdateNotification(storeApp, installedVersionCode)
            }
        }

        Log.i(TAG, "App update check completed. Discovered $updatesFoundCount update(s).")
        Result.success()
    }

    private fun getInstalledPackagesMap(): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        try {
            val packages: List<PackageInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstalledPackages(0)
            }

            for (pkg in packages) {
                val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkg.longVersionCode.toInt()
                } else {
                    @Suppress("DEPRECATION")
                    pkg.versionCode
                }
                map[pkg.packageName] = code
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error enumerating installed packages: ${e.message}")
        }
        return map
    }

    private suspend fun fetchPublishedStoreApps(persistence: StoreLocalPersistenceManager): List<StoreApp> {
        val supabase = SupabaseStoreService(context, persistence)
        if (supabase.isConfigured()) {
            val remote = runCatching { supabase.fetchApps().getOrNull() }.getOrNull()
            if (!remote.isNullOrEmpty()) {
                return remote.filter { it.publicationStatus == PublicationStatus.PUBLISHED }.distinctBy { it.id }
            }
        }
        return try {
            (persistence.loadApps() ?: emptyList())
                .filter { it.publicationStatus == PublicationStatus.PUBLISHED }
                .distinctBy { it.id }
        } catch (e: Exception) {
            Log.w(TAG, "Local catalog fallback failed: ${e.message}")
            emptyList()
        }
    }

    private fun postUpdateNotification(app: StoreApp, installedVersionCode: Int) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("EXTRA_NAV_TARGET", "DETAILS")
            putExtra("EXTRA_APP_ID", app.id)
            putExtra("EXTRA_UPDATE_AVAILABLE", true)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            app.packageName.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Update Available: ${app.name} v${app.versionName}")
            .setContentText("Version ${app.versionCode} is now live in MoonAsk Store (installed: v$installedVersionCode). Tap to update now.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("${app.name} has a newer version (${app.versionCode} > $installedVersionCode) available on MoonAsk Store.\n\nWhat's new: ${app.whatsNew}\n\nTap to download and install with package installer.")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .addAction(
                android.R.drawable.ic_menu_upload,
                "Update Now",
                pendingIntent
            )
            .build()

        try {
            notificationManager.notify(app.packageName.hashCode(), notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing POST_NOTIFICATIONS permission for update notification: ${e.message}")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifies when newer version codes are published on MoonAsk Store for installed applications."
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }
}

object AppUpdateWorkScheduler {

    fun schedulePeriodicUpdateCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodicWorkRequest = PeriodicWorkRequestBuilder<AppUpdateCheckWorker>(
            6, TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            AppUpdateCheckWorker.UNIQUE_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            periodicWorkRequest
        )
        Log.i("AppUpdateScheduler", "Scheduled periodic 6-hour update check worker with WorkManager.")
    }

    fun triggerImmediateCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val oneTimeWorkRequest = OneTimeWorkRequestBuilder<AppUpdateCheckWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            AppUpdateCheckWorker.UNIQUE_ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            oneTimeWorkRequest
        )
        Log.i("AppUpdateScheduler", "Enqueued one-time update check worker with WorkManager.")
    }
}
