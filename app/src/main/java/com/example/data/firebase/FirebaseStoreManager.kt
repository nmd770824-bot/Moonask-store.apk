package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Central, fail-safe Firebase SDK initializer & accessor for MoonAsk Store.
 * Configured for provisioned Firebase Project: gen-lang-client-0685686989.
 */
object FirebaseStoreManager {
    private const val TAG = "FirebaseStoreManager"

    const val PROJECT_ID = "gen-lang-client-0685686989"
    const val PROJECT_NUMBER = "507915417955"
    const val ANDROID_APP_ID = "1:507915417955:android:d06b8eb99854c4acd6fb56"
    const val PACKAGE_NAME = "com.moonask.store"
    const val DATABASE_URL = ""
    const val DEFAULT_WEB_CLIENT_ID = "507915417955-e6cir532eovgok10f1mkl0ock4e2baku.apps.googleusercontent.com"

    @Volatile
    private var appContext: Context? = null

    private val initialized = AtomicBoolean(false)
    private val rtdbPersistenceConfigured = AtomicBoolean(false)
    private val firestoreSettingsConfigured = AtomicBoolean(false)

    fun init(context: Context): Boolean {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        if (initialized.get() && isAvailable(ctx)) {
            return true
        }
        return runCatching {
            val apps = FirebaseApp.getApps(ctx)
            val app = if (apps.isNotEmpty()) {
                apps.first()
            } else {
                FirebaseApp.initializeApp(ctx)
            }
            val ok = app != null
            initialized.set(ok)
            if (ok) {
                configureFirestoreAndRtdb(ctx, app)
                Log.i(TAG, "FirebaseApp initialized for ${app!!.options.projectId ?: PROJECT_ID} (${app.options.applicationId})")
            } else {
                Log.w(TAG, "FirebaseApp.initializeApp returned null (google-services resources unavailable in this test/runtime).")
            }
            ok
        }.getOrElse { err ->
            Log.w(TAG, "Firebase initialization skipped/deferred: ${err.message}")
            false
        }
    }

    private fun resolveDatabaseId(ctx: Context?): String? {
        val targetCtx = ctx ?: appContext ?: return null
        return runCatching {
            targetCtx.getString(com.example.R.string.firestore_database_id).trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun resolveRtdbUrl(app: FirebaseApp?): String? {
        val fromOptions = app?.options?.databaseUrl?.trim()?.takeIf { it.isNotEmpty() }
        return fromOptions ?: DATABASE_URL.takeIf { it.isNotBlank() }
    }

    private fun configureFirestoreAndRtdb(ctx: Context, app: FirebaseApp?) {
        val dbId = resolveDatabaseId(ctx)
        if (dbId != null && firestoreSettingsConfigured.compareAndSet(false, true)) {
            runCatching {
                val fs = FirebaseFirestore.getInstance(dbId)
                val settings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                    .build()
                fs.firestoreSettings = settings
            }
        }
        val rtdbUrl = resolveRtdbUrl(app)
        if (rtdbUrl != null && rtdbPersistenceConfigured.compareAndSet(false, true)) {
            runCatching {
                FirebaseDatabase.getInstance(rtdbUrl).setPersistenceEnabled(true)
            }
        }
    }

    fun isAvailable(context: Context? = appContext): Boolean {
        val ctx = context?.applicationContext ?: context ?: appContext
        return runCatching {
            if (ctx != null) {
                FirebaseApp.getApps(ctx).isNotEmpty()
            } else {
                FirebaseApp.getInstance()
                true
            }
        }.getOrDefault(false)
    }

    fun authOrNull(context: Context? = appContext): FirebaseAuth? {
        val ctx = context ?: appContext
        if (!isAvailable(ctx) && ctx != null) {
            init(ctx)
        }
        if (!isAvailable(ctx)) return null
        return runCatching { FirebaseAuth.getInstance() }.getOrNull()
    }

    fun firestoreOrNull(context: Context? = appContext): FirebaseFirestore? {
        val ctx = context ?: appContext
        if (!isAvailable(ctx) && ctx != null) {
            init(ctx)
        }
        if (!isAvailable(ctx)) return null
        val dbId = resolveDatabaseId(ctx) ?: return null
        return runCatching { FirebaseFirestore.getInstance(dbId) }.getOrNull()
    }

    fun databaseOrNull(context: Context? = appContext): FirebaseDatabase? {
        val ctx = context ?: appContext
        if (!isAvailable(ctx) && ctx != null) {
            init(ctx)
        }
        if (!isAvailable(ctx)) return null
        val rtdbUrl = resolveRtdbUrl(runCatching { FirebaseApp.getInstance() }.getOrNull()) ?: return null
        return runCatching {
            if (rtdbPersistenceConfigured.compareAndSet(false, true)) {
                runCatching { FirebaseDatabase.getInstance(rtdbUrl).setPersistenceEnabled(true) }
            }
            FirebaseDatabase.getInstance(rtdbUrl)
        }.getOrNull()
    }
}

internal suspend fun <T> Task<T>.awaitResult(timeoutMs: Long = 15_000L): T {
    if (timeoutMs <= 0L) {
        return suspendCancellableCoroutine { cont ->
            addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            addOnFailureListener { exception ->
                if (cont.isActive) cont.resumeWithException(exception)
            }
            addOnCanceledListener {
                if (cont.isActive) cont.cancel()
            }
        }
    }
    return try {
        kotlinx.coroutines.withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                addOnFailureListener { exception ->
                    if (cont.isActive) cont.resumeWithException(exception)
                }
                addOnCanceledListener {
                    if (cont.isActive) cont.cancel()
                }
            }
        }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        throw java.util.concurrent.TimeoutException("Firebase operation timed out after ${timeoutMs}ms")
    }
}
