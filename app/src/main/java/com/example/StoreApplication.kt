package com.example

import android.app.Application
import android.util.Log

/**
 * Custom Application class for MoonAsk Store.
 * Provides:
 * 1. Global crash guard preventing startup exits & fatal crashes.
 * 2. Safe early initialization of notification channels.
 * 3. Cache sanitization on startup to protect against corrupted JSON data.
 */
class StoreApplication : Application() {

    companion object {
        private const val TAG = "StoreApplication"
        lateinit var instance: StoreApplication
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        // 1. Install global crash guard
        setupCrashResilience()

        // 2. Initialize Firebase (Auth, Firestore, Realtime DB, Storage) safely (no App Check)
        try {
            com.example.data.firebase.FirebaseStoreManager.init(this)
        } catch (e: Throwable) {
            Log.w(TAG, "Notice during Firebase init: ${e.message}")
        }

        // 3. Initialize notification channels safely
        try {
            com.example.util.StoreNotificationManager.createNotificationChannels(this)
        } catch (e: Throwable) {
            Log.w(TAG, "Notice during notification channel creation: ${e.message}")
        }
    }

    private fun setupCrashResilience() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e(TAG, "Uncaught exception on thread ${thread.name}: ${throwable.message}", throwable)

            try {
                getSharedPreferences("moonask_crash_reporter", MODE_PRIVATE).edit()
                    .putString("pending_crash_message", "${throwable::class.java.simpleName}: ${throwable.message ?: "Uncaught exception"}")
                    .putLong("pending_crash_time", System.currentTimeMillis())
                    .apply()
            } catch (_: Exception) {}

            // If crash occurred in background thread, absorb it to keep UI alive
            if (thread != android.os.Looper.getMainLooper().thread) {
                Log.w(TAG, "Absorbed background exception on ${thread.name}: ${throwable.message}")
                return@setDefaultUncaughtExceptionHandler
            }

            // For main looper exceptions, check if corrupted cache or JSON caused it
            try {
                val isCorruptCache = throwable is org.json.JSONException ||
                        throwable.stackTrace.any { it.className.contains("StoreLocalPersistenceManager") }
                if (isCorruptCache) {
                    Log.w(TAG, "Detected persistence corruption error. Resetting cache.")
                    try {
                        deleteFile("moonask_store_apps.json")
                        deleteFile("moonask_registered_users.json")
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}

            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
