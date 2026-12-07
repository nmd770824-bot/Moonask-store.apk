package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.util.StoreNotificationManager
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Handles FCM topic pushes ("store_updates") for MoonAsk Store self-updates.
 * Guarantees each published versionCode triggers at most ONE local update notification.
 */
class MoonAskMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        subscribeToStoreUpdatesTopic(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val type = data["type"].orEmpty()
        if (type == "STORE_SELF_UPDATE" || message.from == "/topics/$TOPIC_STORE_UPDATES") {
            val versionCode = data["versionCode"]?.toIntOrNull() ?: 0
            val versionName = data["versionName"]?.ifBlank { null } ?: "Latest"
            val body = message.notification?.body
                ?: "MoonAsk Store v$versionName (Code $versionCode) is ready to update."
            val persistence = StoreLocalPersistenceManager(applicationContext)
            val alreadyNotified = persistence.loadLastNotifiedStoreUpdateVersion()
            if (versionCode <= 0 || alreadyNotified < versionCode) {
                if (versionCode > 0) {
                    persistence.saveLastNotifiedStoreUpdateVersion(versionCode)
                }
                StoreNotificationManager.showStoreSelfUpdateNotification(
                    context = applicationContext,
                    latestVersionName = versionName,
                    latestVersionCode = versionCode,
                    releaseNotes = body
                )
            }
        }
    }

    companion object {
        private const val TAG = "MoonAskMessaging"
        const val TOPIC_STORE_UPDATES = "store_updates"

        fun subscribeToStoreUpdatesTopic(context: Context? = null) {
            try {
                if (!FirebaseStoreManager.isAvailable(context)) return
                FirebaseMessaging.getInstance().subscribeToTopic(TOPIC_STORE_UPDATES)
                    .addOnSuccessListener {
                        Log.d(TAG, "Subscribed to FCM topic: $TOPIC_STORE_UPDATES")
                    }
                    .addOnFailureListener { exc ->
                        Log.w(TAG, "FCM topic subscription notice: ${exc.message}")
                    }
            } catch (t: Throwable) {
                Log.w(TAG, "FCM topic subscription skipped: ${t.message}")
            }
        }
    }
}
