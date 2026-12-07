package com.example.data.firebase

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import java.util.concurrent.TimeUnit

/**
 * Firebase Authentication service implementing Email/Password, Google Sign-In,
 * Phone SMS OTP, Forgot Password, Email Verification, and persistent auth sessions.
 */
object FirebaseAuthRepository {
    private const val TAG = "FirebaseAuthRepo"

    fun currentUser(context: Context? = null): FirebaseUser? {
        return FirebaseStoreManager.authOrNull(context)?.currentUser
    }

    suspend fun fetchIdTokenClaims(
        forceRefresh: Boolean = false,
        context: Context? = null
    ): Map<String, Any?> {
        val user = currentUser(context) ?: return emptyMap()
        return runCatching {
            val result = user.getIdToken(forceRefresh).awaitResult()
            result.claims
        }.getOrDefault(emptyMap())
    }

    suspend fun signInWithEmail(
        email: String,
        password: String,
        context: Context? = null
    ): Result<FirebaseUser> {
        val auth = FirebaseStoreManager.authOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Authentication is not initialized."))
        return try {
            val res = auth.signInWithEmailAndPassword(email.trim(), password).awaitResult(timeoutMs = 15_000L)
            val user = res.user ?: auth.currentUser
                ?: return Result.failure(IllegalStateException("Authentication succeeded without a user session."))
            runCatching { user.reload().awaitResult() }
            Result.success(user)
        } catch (t: Throwable) {
            Log.w(TAG, "Email sign-in failed for $email: ${t.message}")
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun registerWithEmail(
        email: String,
        password: String,
        displayName: String,
        context: Context? = null
    ): Result<FirebaseUser> {
        val auth = FirebaseStoreManager.authOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Authentication is not initialized."))
        return try {
            val res = auth.createUserWithEmailAndPassword(email.trim(), password).awaitResult(timeoutMs = 15_000L)
            val user = res.user ?: auth.currentUser
                ?: return Result.failure(IllegalStateException("Registration succeeded without a user session."))
            if (displayName.isNotBlank()) {
                runCatching {
                    val req = UserProfileChangeRequest.Builder()
                        .setDisplayName(displayName.trim())
                        .build()
                    user.updateProfile(req).awaitResult()
                }
            }
            runCatching { user.sendEmailVerification().awaitResult() }
            Result.success(user)
        } catch (t: Throwable) {
            Log.w(TAG, "Email registration failed for $email: ${t.message}")
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun sendEmailVerification(context: Context? = null): Result<Unit> {
        val user = currentUser(context)
            ?: return Result.failure(IllegalStateException("Please sign in before requesting email verification."))
        return try {
            user.sendEmailVerification().awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun reloadAndCheckEmailVerified(context: Context? = null): Result<Boolean> {
        val user = currentUser(context)
            ?: return Result.failure(IllegalStateException("No signed-in Firebase user."))
        return try {
            user.reload().awaitResult()
            Result.success(user.isEmailVerified)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun sendPasswordReset(email: String, context: Context? = null): Result<Unit> {
        val auth = FirebaseStoreManager.authOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Authentication is not initialized."))
        return try {
            auth.sendPasswordResetEmail(email.trim()).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun signInWithGoogleIdToken(
        idToken: String,
        context: Context? = null
    ): Result<FirebaseUser> {
        val auth = FirebaseStoreManager.authOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Authentication is not initialized."))
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val res = auth.signInWithCredential(credential).awaitResult(timeoutMs = 15_000L)
            val user = res.user ?: auth.currentUser
                ?: return Result.failure(IllegalStateException("Google Sign-In did not yield a Firebase user."))
            Result.success(user)
        } catch (t: Throwable) {
            Log.w(TAG, "Google sign-in failed: ${t.message}")
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    fun startPhoneVerification(
        activity: Activity,
        phoneE164: String,
        forceResendingToken: PhoneAuthProvider.ForceResendingToken?,
        callbacks: PhoneAuthProvider.OnVerificationStateChangedCallbacks
    ): Result<Unit> {
        val auth = FirebaseStoreManager.authOrNull(activity)
            ?: return Result.failure(IllegalStateException("Firebase Authentication is not initialized."))
        return try {
            val builder = PhoneAuthOptions.newBuilder(auth)
                .setPhoneNumber(phoneE164)
                .setTimeout(60L, TimeUnit.SECONDS)
                .setActivity(activity)
                .setCallbacks(callbacks)
            if (forceResendingToken != null) {
                builder.setForceResendingToken(forceResendingToken)
            }
            PhoneAuthProvider.verifyPhoneNumber(builder.build())
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun signInWithPhoneCredential(
        credential: PhoneAuthCredential,
        context: Context? = null
    ): Result<FirebaseUser> {
        val auth = FirebaseStoreManager.authOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Authentication is not initialized."))
        return try {
            val res = auth.signInWithCredential(credential).awaitResult(timeoutMs = 15_000L)
            val user = res.user ?: auth.currentUser
                ?: return Result.failure(IllegalStateException("Phone verification completed without a user."))
            Result.success(user)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun linkPhoneCredential(
        credential: PhoneAuthCredential,
        context: Context? = null
    ): Result<FirebaseUser> {
        val user = currentUser(context)
            ?: return signInWithPhoneCredential(credential, context)
        return try {
            val res = user.linkWithCredential(credential).awaitResult()
            Result.success(res.user ?: user)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun updatePassword(
        currentPassword: String?,
        newPassword: String,
        context: Context? = null
    ): Result<Unit> {
        val user = currentUser(context)
            ?: return Result.failure(IllegalStateException("No signed-in user."))
        return try {
            val email = user.email.orEmpty()
            if (!currentPassword.isNullOrBlank() && email.isNotBlank()) {
                val cred = EmailAuthProvider.getCredential(email, currentPassword)
                user.reauthenticate(cred).awaitResult()
            }
            user.updatePassword(newPassword).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    suspend fun deleteCurrentAccount(context: Context? = null): Result<Unit> {
        val user = currentUser(context) ?: return Result.success(Unit)
        return try {
            user.delete().awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(Exception(mapAuthException(t), t))
        }
    }

    fun signOut(context: Context? = null) {
        runCatching { FirebaseStoreManager.authOrNull(context)?.signOut() }
    }

    fun mapAuthException(t: Throwable): String {
        val rawMsg = t.message.orEmpty()
        if (rawMsg.contains("unauthorized-domain", ignoreCase = true) ||
            rawMsg.contains("UNAUTHORIZED_DOMAIN", ignoreCase = true)
        ) {
            return "Domain unauthorized for OAuth/Auth (auth/unauthorized-domain). Add this domain in Firebase Console -> Authentication -> Settings -> Authorized domains."
        }
        return when (t) {
            is FirebaseAuthInvalidUserException -> when (t.errorCode) {
                "ERROR_USER_DISABLED" -> "This account has been disabled by an administrator (auth/user-disabled)."
                else -> "No account found for this email. Please create a new account first (auth/user-not-found)."
            }
            is FirebaseAuthInvalidCredentialsException -> when (t.errorCode) {
                "ERROR_INVALID_VERIFICATION_CODE" -> "Invalid 6-digit SMS OTP code. Please check and try again (auth/invalid-verification-code)."
                "ERROR_SESSION_EXPIRED" -> "Verification code expired. Please resend a new OTP (auth/code-expired)."
                "ERROR_INVALID_EMAIL" -> "Please enter a valid email address (auth/invalid-email)."
                "ERROR_INVALID_CREDENTIAL" -> "Invalid or expired sign-in credential (auth/invalid-credential). Check OAuth Client ID and SHA-1/SHA-256."
                else -> "Incorrect email or password. Check your credentials or tap Forgot Password (${t.errorCode})."
            }
            is FirebaseAuthUserCollisionException ->
                "An account with this email or mobile number already exists (auth/account-exists-with-different-credential)."
            is FirebaseAuthWeakPasswordException ->
                "Password is too weak. Use at least 8 characters with letters and numbers (auth/weak-password)."
            is FirebaseTooManyRequestsException ->
                "Too many attempts in a short time. Please wait a moment and try again (auth/too-many-requests)."
            is FirebaseNetworkException ->
                "Network connection failed. Check your internet connection and retry (auth/network-request-failed)."
            is FirebaseAuthException -> when (t.errorCode) {
                "ERROR_OPERATION_NOT_ALLOWED" ->
                    "This sign-in provider is not enabled in Firebase Console -> Authentication -> Sign-in method (auth/operation-not-allowed)."
                "ERROR_UNAUTHORIZED_DOMAIN" ->
                    "Domain unauthorized for OAuth (auth/unauthorized-domain). Add it in Firebase Console Authorized Domains."
                "ERROR_MISSING_CLIENT_IDENTIFIER", "ERROR_INVALID_APP_CREDENTIAL" ->
                    "Phone/Google verification needs this app's SHA-1 & SHA-256 fingerprints in Firebase Console (${t.errorCode})."
                else -> rawMsg.ifBlank { "Authentication failed (${t.errorCode})." }
            }
            else -> rawMsg.ifBlank { "Authentication failed. Please try again." }
        }
    }
}
