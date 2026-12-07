package com.example.data.auth

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.BuildConfig
import com.example.data.firebase.FirebaseAuthRepository
import com.example.data.firebase.FirebaseStoreManager
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SupabaseStoreService
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Google Sign-In via Jetpack CredentialManager and legacy GoogleSignIn fallback,
 * verifying ID token payloads locally and syncing optionally with Supabase GoTrue.
 */
@Suppress("DEPRECATION")
object GoogleAuthManager {
    private const val TAG = "GoogleAuth"
    private const val PREFS_NAME = "moonask_google_auth_prefs"
    private const val KEY_WEB_CLIENT_ID = "google_web_client_id"

    internal fun setRuntimeWebClientId(context: Context, clientId: String) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WEB_CLIENT_ID, clientId.trim())
            .apply()
    }

    internal fun resolveDefaultWebClientId(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val persisted = prefs.getString(KEY_WEB_CLIENT_ID, "")?.trim()
        if (!persisted.isNullOrBlank()) return persisted

        val buildConfigClientId = runCatching {
            BuildConfig::class.java.getField("GOOGLE_WEB_CLIENT_ID").get(null)?.toString()?.trim()
        }.getOrNull()
        if (!buildConfigClientId.isNullOrBlank()) return buildConfigClientId

        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId != 0) {
            val resVal = runCatching { context.getString(resId).trim() }.getOrNull()
            if (!resVal.isNullOrBlank()) return resVal
        }

        return null
    }

    internal fun classifyGoogleError(
        e: Throwable,
        fallback: String = "Google Sign-In failed"
    ): String {
        if (e is ApiException) {
            return when (e.statusCode) {
                10 -> "Google Sign-In SHA-1 / OAuth configuration mismatch (DEVELOPER_ERROR 10). Register this app's SHA-1 & OAuth Web Client ID in Google Cloud Console."
                12500 -> "Google Sign-In failed (code 12500): Verify OAuth consent screen & SHA-1 fingerprint."
                GoogleSignInStatusCodes.SIGN_IN_FAILED -> "Google Sign-In failed (${e.statusCode}): Check Google Play Services & OAuth settings."
                CommonStatusCodes.NETWORK_ERROR -> "Network unavailable while contacting Google Play Services. Check internet connectivity and retry."
                else -> "Google Sign-In ApiException (${e.statusCode}): ${e.localizedMessage ?: fallback}"
            }
        }
        if (e is NoCredentialException) {
            return "No Google account credential available on this device. Add a Google account in device Settings or sign in with Email & Password."
        }
        if (e is GetCredentialProviderConfigurationException) {
            return "Google Credential Manager provider is unavailable on this device. Ensure Google Play Services is updated."
        }
        val msg = e.message.orEmpty()
        return when {
            msg.contains("Developer console is not set up correctly", ignoreCase = true) ||
                (msg.contains("10:", ignoreCase = false) && msg.contains("DEVELOPER_ERROR", ignoreCase = true)) ->
                "Google Sign-In configuration error: Verify SHA-1 fingerprint and GOOGLE_WEB_CLIENT_ID in Google Cloud OAuth."
            msg.contains("network error", ignoreCase = true) ||
                msg.contains("network unavailable", ignoreCase = true) ->
                "Network unavailable while signing in with Google. Check internet connectivity and retry."
            else -> e.localizedMessage?.ifBlank { null } ?: fallback
        }
    }

    /**
     * Silent Auto-Sign-In on App Startup using encrypted local session first, then CredentialManager.
     */
    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager,
        onAuthSuccess: (UserAccount) -> Unit,
        onUnauthenticated: () -> Unit,
        scope: CoroutineScope,
        onGoogleIdTokenReceived: (String) -> Unit = {}
    ) {
        scope.launch {
            val activeSession = withContext(Dispatchers.IO) {
                AuthSecurityManager.loadEncryptedSession(context)
            }
            if (activeSession != null && activeSession.user.role != UserRole.GUEST) {
                onAuthSuccess(activeSession.user)
                return@launch
            }

            val clientId = resolveDefaultWebClientId(context)
            if (clientId == null) {
                Log.i(TAG, "GOOGLE_WEB_CLIENT_ID not configured; skipping silent Google CredentialManager auto-sign-in.")
                onUnauthenticated()
                return@launch
            }

            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(clientId)
                .setAutoSelectEnabled(true)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            try {
                val result = credentialManager.getCredential(context, request)
                val credential = result.credential
                if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                    val userRes = processGoogleIdToken(context, googleIdToken)
                    val user = userRes.getOrNull()
                    if (user != null) {
                        onGoogleIdTokenReceived(googleIdToken)
                        onAuthSuccess(user)
                    } else {
                        onUnauthenticated()
                    }
                } else {
                    onUnauthenticated()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                onUnauthenticated()
            }
        }
    }

    /**
     * Interactive Google Sign-In / Sign-Up with CredentialManager and legacy GoogleSignIn fallback.
     */
    fun onGoogleSignInClicked(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onAuthSuccess: (UserAccount) -> Unit,
        onAuthError: (String) -> Unit,
        onAuthCancelled: () -> Unit = {},
        onGoogleIdTokenReceived: (String) -> Unit = {},
        onLaunchLegacyFallback: ((Intent) -> Unit)? = null
    ) {
        val clientId = resolveDefaultWebClientId(context)
        if (clientId == null) {
            val err = "Google Sign-In requires GOOGLE_WEB_CLIENT_ID to be configured in Secrets / .env."
            Log.e(TAG, err)
            onAuthError(err)
            return
        }

        scope.launch {
            try {
                val activity = PhoneAuthManager.findActivity(context)
                    ?: throw IllegalStateException("Context must be an Activity to display Google Sign-In sheet.")

                val googleIdOption = GetGoogleIdOption.Builder()
                    .setServerClientId(clientId)
                    .setFilterByAuthorizedAccounts(false)
                    .setAutoSelectEnabled(false)
                    .build()
                val firstRequest = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                val credential = try {
                    credentialManager.getCredential(activity, firstRequest).credential
                } catch (noCred: NoCredentialException) {
                    Log.w(TAG, "Step 1 GetGoogleIdOption returned NoCredentialException; retrying with GetSignInWithGoogleOption.", noCred)
                    val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                    val fallbackRequest = GetCredentialRequest.Builder()
                        .addCredentialOption(signInWithGoogleOption)
                        .build()
                    credentialManager.getCredential(activity, fallbackRequest).credential
                }

                if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                    completeGoogleIdTokenSignIn(
                        context = context,
                        googleIdToken = googleIdToken,
                        onAuthSuccess = onAuthSuccess,
                        onAuthError = onAuthError,
                        onGoogleIdTokenReceived = onGoogleIdTokenReceived
                    )
                } else {
                    Log.e(TAG, "Unexpected credential type returned: ${credential.type}")
                    onAuthError("Unexpected credential type returned.")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In cancelled by user.", e)
                onAuthCancelled()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "CredentialManager Google Sign-In failed (${e.javaClass.simpleName}): ${e.message}", e)
                val shouldTryLegacyFallback = onLaunchLegacyFallback != null && (
                    e is NoCredentialException ||
                        e is GetCredentialProviderConfigurationException ||
                        e is GetCredentialUnsupportedException ||
                        e.message?.contains("provider", ignoreCase = true) == true ||
                        e.message?.contains("No credentials available", ignoreCase = true) == true
                    )
                if (shouldTryLegacyFallback) {
                    val legacyIntent = buildLegacySignInIntent(context, clientId)
                    if (legacyIntent != null) {
                        Log.i(TAG, "Launching legacy GoogleSignInClient fallback intent.")
                        onLaunchLegacyFallback?.invoke(legacyIntent)
                        return@launch
                    }
                }
                onAuthError(classifyGoogleError(e))
            }
        }
    }

    fun buildLegacySignInIntent(context: Context, explicitClientId: String? = null): Intent? {
        val clientId = explicitClientId ?: resolveDefaultWebClientId(context) ?: return null
        val activity = PhoneAuthManager.findActivity(context)
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(clientId)
            .requestEmail()
            .build()
        val client = if (activity != null) {
            GoogleSignIn.getClient(activity, gso)
        } else {
            GoogleSignIn.getClient(context, gso)
        }
        return client.signInIntent
    }

    fun completeLegacyGoogleSignInResult(
        context: Context,
        data: Intent?,
        scope: CoroutineScope,
        onAuthSuccess: (UserAccount) -> Unit,
        onAuthError: (String) -> Unit,
        onAuthCancelled: () -> Unit = {},
        onGoogleIdTokenReceived: (String) -> Unit = {}
    ) {
        scope.launch {
            try {
                val task = GoogleSignIn.getSignedInAccountFromIntent(data)
                val account = task.getResult(ApiException::class.java)
                val googleIdToken = account?.idToken
                if (googleIdToken.isNullOrBlank()) {
                    Log.e(TAG, "Legacy GoogleSignIn succeeded without idToken.")
                    onAuthError("Google Sign-In returned an empty ID token. Verify GOOGLE_WEB_CLIENT_ID and SHA-1.")
                    return@launch
                }
                completeGoogleIdTokenSignIn(
                    context = context,
                    googleIdToken = googleIdToken,
                    onAuthSuccess = onAuthSuccess,
                    onAuthError = onAuthError,
                    onGoogleIdTokenReceived = onGoogleIdTokenReceived
                )
            } catch (apiEx: ApiException) {
                if (apiEx.statusCode == CommonStatusCodes.CANCELED ||
                    apiEx.statusCode == GoogleSignInStatusCodes.SIGN_IN_CANCELLED
                ) {
                    onAuthCancelled()
                } else {
                    onAuthError(classifyGoogleError(apiEx))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                onAuthError(classifyGoogleError(e))
            }
        }
    }

    private suspend fun completeGoogleIdTokenSignIn(
        context: Context,
        googleIdToken: String,
        onAuthSuccess: (UserAccount) -> Unit,
        onAuthError: (String) -> Unit,
        onGoogleIdTokenReceived: (String) -> Unit
    ) {
        val result = processGoogleIdToken(context, googleIdToken)
        result.onSuccess { user ->
            onGoogleIdTokenReceived(googleIdToken)
            onAuthSuccess(user)
        }.onFailure { err ->
            onAuthError(err.message?.ifBlank { null } ?: "Google Sign-In failed during Firebase Authentication.")
        }
    }

    internal suspend fun processGoogleIdToken(
        context: Context,
        googleIdToken: String
    ): Result<UserAccount> = withContext(Dispatchers.IO) {
        val claims = decodeJwtClaims(googleIdToken)
        var resolvedUid = ""
        var email = claims?.optString("email", "")?.trim()?.lowercase().orEmpty()
        var fullName = claims?.optString("name", "")?.trim().orEmpty()
        var givenName = claims?.optString("given_name", "")?.trim().orEmpty()
        var picture = claims?.optString("picture", "")?.trim().orEmpty()
        var emailVerified = claims?.optBoolean("email_verified", true) ?: true

        if (FirebaseStoreManager.isAvailable(context)) {
            val fbResult = FirebaseAuthRepository.signInWithGoogleIdToken(googleIdToken, context)
            val fbUser = fbResult.getOrNull()
            if (fbUser != null) {
                resolvedUid = fbUser.uid
                if (!fbUser.email.isNullOrBlank()) email = fbUser.email!!.trim().lowercase()
                if (!fbUser.displayName.isNullOrBlank()) fullName = fbUser.displayName!!.trim()
                if (fbUser.photoUrl != null) picture = fbUser.photoUrl.toString()
                emailVerified = fbUser.isEmailVerified || emailVerified
            } else {
                val err = fbResult.exceptionOrNull()
                Log.w(TAG, "Firebase Google signInWithCredential returned failure: ${err?.message}")
                return@withContext Result.failure(
                    err ?: IllegalStateException("Firebase Google Sign-In failed.")
                )
            }
        }

        if (email.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Google ID token did not contain a valid email profile.")
            )
        }
        val sub = claims?.optString("sub", "")?.trim().orEmpty()
        if (resolvedUid.isBlank()) {
            resolvedUid = "google_${sub.ifBlank { email.hashCode().toUInt().toString(16) }}"
        }

        runCatching {
            val persistence = StoreLocalPersistenceManager(context)
            val supabase = SupabaseStoreService(context, persistence)
            if (supabase.isConfigured()) {
                val sbRes = supabase.signInWithGoogleIdToken(googleIdToken)
                sbRes.getOrNull()?.let { sbUser ->
                    if (sbUser.uid.isNotBlank() && !FirebaseStoreManager.isAvailable(context)) {
                        resolvedUid = sbUser.uid
                    }
                }
            }
        }

        val displayName = fullName.ifBlank { email.substringBefore("@") }
        val firstName = givenName.ifBlank { displayName.substringBefore(" ") }
        val username = displayName.filter { it.isLetterOrDigit() || it == '_' }
            .ifBlank { "user_${resolvedUid.take(6)}" }

        Result.success(
            UserAccount(
                uid = resolvedUid,
                firstName = firstName,
                username = username,
                email = email,
                displayName = displayName,
                photoUrl = picture,
                role = UserRole.USER,
                password = "",
                passwordHash = "",
                authProvider = "GOOGLE",
                isEmailVerified = emailVerified,
                isPhoneVerified = false,
                hasFreeUpload = true,
                registeredAt = System.currentTimeMillis()
            )
        )
    }

    internal fun decodeJwtClaims(jwt: String): JSONObject? {
        val parts = jwt.trim().split(".")
        if (parts.size < 2) return null
        return try {
            val decoded = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            JSONObject(String(decoded, Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    fun signOut(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onSignOutComplete: () -> Unit
    ) {
        FirebaseAuthRepository.signOut(context)
        runCatching {
            val clientId = resolveDefaultWebClientId(context)
            if (clientId != null) {
                val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                    .requestIdToken(clientId)
                    .requestEmail()
                    .build()
                GoogleSignIn.getClient(context, gso).signOut()
            }
        }
        scope.launch {
            withContext(NonCancellable) {
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to clear credential state (${e.javaClass.simpleName}): ${e.message}", e)
                } finally {
                    onSignOutComplete()
                }
            }
        }
    }
}
