package com.example.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import com.example.data.firebase.FirebaseAuthRepository
import com.example.data.firebase.FirebaseStoreManager
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SupabaseStoreService
import com.google.firebase.FirebaseException
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Pure JVM-testable OTP Challenge Lifecycle & Lockout Tracker.
 * Enforces 5-minute OTP validity, 60-second resend cooldown, and 5-attempt brute-force lockout.
 */
class OtpChallengeTracker(
    private val challengeTtlMs: Long = 5L * 60L * 1000L,
    private val resendCooldownMs: Long = 60L * 1000L,
    private val maxVerificationAttempts: Int = 5
) {
    data class ActiveChallenge(
        val phoneE164: String,
        val verificationId: String,
        val resendToken: String? = null,
        val sentAtMs: Long,
        val expiresAtMs: Long,
        val attemptsUsed: Int = 0
    )

    private var currentChallenge: ActiveChallenge? = null

    fun startChallenge(
        phoneE164: String,
        verificationId: String,
        resendToken: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveChallenge {
        val challenge = ActiveChallenge(
            phoneE164 = phoneE164,
            verificationId = verificationId,
            resendToken = resendToken,
            sentAtMs = nowMs,
            expiresAtMs = nowMs + challengeTtlMs,
            attemptsUsed = 0
        )
        currentChallenge = challenge
        return challenge
    }

    fun getCurrent(): ActiveChallenge? = currentChallenge

    fun remainingResendCooldownSeconds(nowMs: Long = System.currentTimeMillis()): Long {
        val ch = currentChallenge ?: return 0L
        val elapsed = nowMs - ch.sentAtMs
        val remainingMs = resendCooldownMs - elapsed
        return if (remainingMs > 0L) ((remainingMs + 999L) / 1000L) else 0L
    }

    fun validateOtpSubmission(
        otpCode: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<ActiveChallenge> {
        val ch = currentChallenge
            ?: return Result.failure(IllegalStateException("No active OTP session. Please request a new code."))

        if (nowMs > ch.expiresAtMs) {
            return Result.failure(IllegalStateException("Verification code expired (5 min limit). Please resend OTP."))
        }

        if (ch.attemptsUsed >= maxVerificationAttempts) {
            return Result.failure(SecurityException("Too many wrong OTP attempts. Please wait and request a new code."))
        }

        val cleaned = otpCode.trim()
        if (cleaned.length != 6 || !cleaned.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("Enter the valid 6-digit SMS verification code."))
        }

        return Result.success(ch)
    }

    fun recordFailedVerificationAttempt(): Int {
        val ch = currentChallenge ?: return 0
        val next = ch.attemptsUsed + 1
        currentChallenge = ch.copy(attemptsUsed = next)
        return (maxVerificationAttempts - next).coerceAtLeast(0)
    }

    fun clear() {
        currentChallenge = null
    }
}

/**
 * Mobile Number Verification Manager.
 * Dispatches SMS OTP requests through configured AdminBackendClient (/api/auth/phone/send-otp & verify-otp)
 * or Supabase GoTrue Phone Auth (/auth/v1/otp & /auth/v1/verify) with brute-force protection.
 */
object PhoneAuthManager {
    private const val TAG = "PhoneAuthManager"
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    val challengeTracker = OtpChallengeTracker()

    @Volatile
    private var inFlightRequestStartedAtMs: Long = 0L

    @Volatile
    private var firebaseResendToken: PhoneAuthProvider.ForceResendingToken? = null

    enum class OtpErrorReason {
        PROVIDER_DISABLED,
        INVALID_PHONE,
        RATE_LIMITED_OR_QUOTA,
        INVALID_CODE,
        SESSION_EXPIRED,
        MISSING_VERIFICATION,
        NETWORK_ERROR,
        CREDENTIAL_ALREADY_IN_USE,
        DUPLICATE_REQUEST,
        OTHER
    }

    sealed class OtpSendResult {
        data class CodeSent(val phoneE164: String, val verificationId: String) : OtpSendResult()
        data class InstantVerified(
            val uid: String,
            val phoneE164: String,
            val displayName: String = "",
            val email: String = "",
            val isNewUser: Boolean = false
        ) : OtpSendResult()
        data class Error(
            val message: String,
            val reason: OtpErrorReason = OtpErrorReason.OTHER
        ) : OtpSendResult()
    }

    data class PhoneVerifyResult(
        val uid: String,
        val phoneE164: String,
        val displayName: String,
        val email: String,
        val isNewUser: Boolean = false
    )

    fun clearInFlightLock() {
        inFlightRequestStartedAtMs = 0L
    }

    fun resetSession() {
        inFlightRequestStartedAtMs = 0L
        firebaseResendToken = null
        challengeTracker.clear()
    }

    data class ClassifiedPhoneError(
        val message: String,
        val reason: OtpErrorReason
    )

    fun findActivity(context: Context?): Activity? {
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    fun sendOtp(
        context: Context,
        countryCode: String,
        rawPhone: String,
        isResend: Boolean = false,
        onResult: (OtpSendResult) -> Unit
    ) {
        val now = System.currentTimeMillis()
        if (inFlightRequestStartedAtMs > 0L && (now - inFlightRequestStartedAtMs) < 65_000L) {
            onResult(
                OtpSendResult.Error(
                    message = "An OTP request is already in progress. Please wait before sending again.",
                    reason = OtpErrorReason.DUPLICATE_REQUEST
                )
            )
            return
        }

        val phoneE164 = AuthSecurityManager.normalizePhoneToE164(countryCode, rawPhone)
        if (phoneE164 == null) {
            onResult(
                OtpSendResult.Error(
                    message = "Enter a valid mobile number with country code (e.g., +91 9876543210).",
                    reason = OtpErrorReason.INVALID_PHONE
                )
            )
            return
        }

        val lockoutSec = AuthSecurityManager.checkLockoutSeconds(context, "otp:$phoneE164")
        if (lockoutSec > 0L) {
            onResult(
                OtpSendResult.Error(
                    message = "Too many failed attempts for $phoneE164. Try again in ${lockoutSec}s.",
                    reason = OtpErrorReason.RATE_LIMITED_OR_QUOTA
                )
            )
            return
        }

        val activePhone = challengeTracker.getCurrent()?.phoneE164
        val cooldown = challengeTracker.remainingResendCooldownSeconds()
        if (cooldown > 0L && (isResend || activePhone == phoneE164)) {
            onResult(
                OtpSendResult.Error(
                    message = "Please wait ${cooldown}s before requesting another OTP.",
                    reason = OtpErrorReason.RATE_LIMITED_OR_QUOTA
                )
            )
            return
        }

        inFlightRequestStartedAtMs = now
        val activity = findActivity(context)
        if (FirebaseStoreManager.isAvailable(context) && activity != null) {
            dispatchFirebaseOtp(
                activity = activity,
                phoneE164 = phoneE164,
                isResend = isResend,
                onResult = onResult
            )
            return
        }

        CoroutineScope(Dispatchers.Main).launch {
            val result = withContext(Dispatchers.IO) {
                dispatchOtpSend(context, phoneE164)
            }
            inFlightRequestStartedAtMs = 0L
            onResult(result)
        }
    }

    private fun dispatchFirebaseOtp(
        activity: Activity,
        phoneE164: String,
        isResend: Boolean,
        onResult: (OtpSendResult) -> Unit
    ) {
        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                CoroutineScope(Dispatchers.Main).launch {
                    val signInRes = withContext(Dispatchers.IO) {
                        FirebaseAuthRepository.signInWithPhoneCredential(credential, activity)
                    }
                    inFlightRequestStartedAtMs = 0L
                    challengeTracker.clear()
                    if (signInRes.isSuccess) {
                        val fbUser = signInRes.getOrThrow()
                        onResult(
                            OtpSendResult.InstantVerified(
                                uid = fbUser.uid,
                                phoneE164 = fbUser.phoneNumber?.ifBlank { null } ?: phoneE164,
                                displayName = fbUser.displayName.orEmpty()
                                    .ifBlank { "Mobile User (${phoneE164.takeLast(4)})" },
                                email = fbUser.email.orEmpty(),
                                isNewUser = false
                            )
                        )
                    } else {
                        val err = signInRes.exceptionOrNull() ?: Exception("Phone verification failed.")
                        val classified = classifyPhoneAuthError(err)
                        onResult(OtpSendResult.Error(classified.message, classified.reason))
                    }
                }
            }

            override fun onVerificationFailed(e: FirebaseException) {
                inFlightRequestStartedAtMs = 0L
                val classified = classifyPhoneAuthError(e)
                onResult(OtpSendResult.Error(classified.message, classified.reason))
            }

            override fun onCodeSent(
                verificationId: String,
                token: PhoneAuthProvider.ForceResendingToken
            ) {
                inFlightRequestStartedAtMs = 0L
                firebaseResendToken = token
                challengeTracker.startChallenge(
                    phoneE164 = phoneE164,
                    verificationId = verificationId,
                    resendToken = "firebase"
                )
                onResult(OtpSendResult.CodeSent(phoneE164 = phoneE164, verificationId = verificationId))
            }
        }

        val startRes = FirebaseAuthRepository.startPhoneVerification(
            activity = activity,
            phoneE164 = phoneE164,
            forceResendingToken = if (isResend) firebaseResendToken else null,
            callbacks = callbacks
        )
        if (startRes.isFailure) {
            inFlightRequestStartedAtMs = 0L
            val err = startRes.exceptionOrNull() ?: Exception("Unable to start Firebase Phone OTP.")
            val classified = classifyPhoneAuthError(err)
            onResult(OtpSendResult.Error(classified.message, classified.reason))
        }
    }

    private fun dispatchOtpSend(context: Context, phoneE164: String): OtpSendResult {
        val backendUrl = AdminBackendClient.configuredBaseUrl()
        if (backendUrl.isNotBlank()) {
            val res = runCatching {
                val payload = JSONObject().put("phone", phoneE164).toString()
                val req = Request.Builder()
                    .url("$backendUrl/api/auth/phone/send-otp")
                    .addHeader("Accept", "application/json")
                    .post(payload.toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    if (resp.isSuccessful && json?.optBoolean("sent", true) == true) {
                        val vid = json.optString("verificationId", "otp_${System.currentTimeMillis()}")
                        challengeTracker.startChallenge(phoneE164 = phoneE164, verificationId = vid, resendToken = "backend")
                        OtpSendResult.CodeSent(phoneE164 = phoneE164, verificationId = vid)
                    } else {
                        val errMsg = json?.optString("error")?.ifBlank { null }
                            ?: "SMS backend returned HTTP ${resp.code}."
                        val classified = classifyPhoneAuthError(IllegalStateException(errMsg))
                        OtpSendResult.Error(classified.message, classified.reason)
                    }
                }
            }.getOrElse { err ->
                val classified = classifyPhoneAuthError(err)
                OtpSendResult.Error(classified.message, classified.reason)
            }
            return res
        }

        val supabase = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
        if (supabase.isConfigured()) {
            return runCatching {
                val sbUrl = supabase.getSupabaseUrl()
                val sbKey = supabase.getSupabaseKey()
                val payload = JSONObject().put("phone", phoneE164).toString()
                val req = Request.Builder()
                    .url("$sbUrl/auth/v1/otp")
                    .addHeader("apikey", sbKey)
                    .addHeader("Authorization", "Bearer $sbKey")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    if (resp.isSuccessful) {
                        val vid = json?.optString("message_id").orEmpty().ifBlank { "sb_${System.currentTimeMillis()}" }
                        challengeTracker.startChallenge(phoneE164 = phoneE164, verificationId = vid, resendToken = "supabase")
                        OtpSendResult.CodeSent(phoneE164 = phoneE164, verificationId = vid)
                    } else {
                        val msg = json?.optString("msg")?.ifBlank { null }
                            ?: json?.optString("error_description")?.ifBlank { null }
                            ?: "Supabase SMS OTP returned HTTP ${resp.code}."
                        val classified = classifyPhoneAuthError(IllegalStateException(msg))
                        OtpSendResult.Error(classified.message, classified.reason)
                    }
                }
            }.getOrElse { err ->
                val classified = classifyPhoneAuthError(err)
                OtpSendResult.Error(classified.message, classified.reason)
            }
        }

        return OtpSendResult.Error(
            message = "Mobile SMS OTP requires Supabase Phone Auth or Admin Backend URL (ADMIN_BACKEND_URL) to be configured. Sign in using Email & Password or Google right now.",
            reason = OtpErrorReason.PROVIDER_DISABLED
        )
    }

    suspend fun verifyOtp(
        context: Context,
        otpCode: String,
        linkToCurrentUser: Boolean = false
    ): Result<PhoneVerifyResult> {
        val challengeCheck = challengeTracker.validateOtpSubmission(otpCode)
        if (challengeCheck.isFailure) {
            return Result.failure(challengeCheck.exceptionOrNull() ?: Exception("Invalid OTP state"))
        }

        val challenge = challengeCheck.getOrThrow()
        val lockoutSec = AuthSecurityManager.checkLockoutSeconds(context, "otp:${challenge.phoneE164}")
        if (lockoutSec > 0L) {
            return Result.failure(SecurityException("Too many failed attempts. Locked out for ${lockoutSec}s."))
        }

        return withContext(Dispatchers.IO) {
            try {
                val cleanedOtp = otpCode.trim()
                val verifyResult = when (challenge.resendToken) {
                    "firebase" -> verifyViaFirebase(context, challenge, cleanedOtp, linkToCurrentUser)
                    "backend" -> verifyViaBackend(challenge, cleanedOtp)
                    "supabase" -> verifyViaSupabase(context, challenge, cleanedOtp)
                    else -> Result.failure(IllegalStateException("OTP provider session is unavailable."))
                }
                if (verifyResult.isSuccess) {
                    AuthSecurityManager.clearFailedAttempts(context, "otp:${challenge.phoneE164}")
                    challengeTracker.clear()
                } else {
                    val err = verifyResult.exceptionOrNull() ?: Exception("OTP verification failed")
                    val classified = classifyPhoneAuthError(err)
                    val skipPenalty = classified.reason == OtpErrorReason.NETWORK_ERROR ||
                        classified.reason == OtpErrorReason.PROVIDER_DISABLED ||
                        classified.reason == OtpErrorReason.RATE_LIMITED_OR_QUOTA
                    if (!skipPenalty) {
                        val (_, lockSec) = AuthSecurityManager.recordFailedAttempt(context, "otp:${challenge.phoneE164}")
                        val remaining = challengeTracker.recordFailedVerificationAttempt()
                        val msg = when {
                            lockSec > 0L -> "Too many incorrect OTP codes. Locked for ${lockSec / 60} minutes."
                            classified.reason == OtpErrorReason.INVALID_CODE -> "${classified.message} ($remaining attempts remaining)"
                            else -> classified.message
                        }
                        return@withContext Result.failure(Exception(msg, err))
                    }
                    return@withContext Result.failure(Exception(classified.message, err))
                }
                verifyResult
            } catch (e: Exception) {
                Log.w(TAG, "OTP verification failed: ${e.message}")
                Result.failure(Exception(classifyPhoneAuthError(e).message, e))
            }
        }
    }

    private suspend fun verifyViaFirebase(
        context: Context,
        challenge: OtpChallengeTracker.ActiveChallenge,
        otpCode: String,
        linkToCurrentUser: Boolean
    ): Result<PhoneVerifyResult> {
        val credential = PhoneAuthProvider.getCredential(challenge.verificationId, otpCode)
        val authRes = if (linkToCurrentUser && FirebaseAuthRepository.currentUser(context) != null) {
            val linked = FirebaseAuthRepository.linkPhoneCredential(credential, context)
            if (linked.isSuccess) linked else FirebaseAuthRepository.signInWithPhoneCredential(credential, context)
        } else {
            FirebaseAuthRepository.signInWithPhoneCredential(credential, context)
        }
        return authRes.map { fbUser ->
            PhoneVerifyResult(
                uid = fbUser.uid,
                phoneE164 = fbUser.phoneNumber?.ifBlank { null } ?: challenge.phoneE164,
                displayName = fbUser.displayName.orEmpty()
                    .ifBlank { "Mobile User (${challenge.phoneE164.takeLast(4)})" },
                email = fbUser.email.orEmpty(),
                isNewUser = false
            )
        }
    }

    private fun verifyViaBackend(
        challenge: OtpChallengeTracker.ActiveChallenge,
        otpCode: String
    ): Result<PhoneVerifyResult> {
        val backendUrl = AdminBackendClient.configuredBaseUrl()
        if (backendUrl.isBlank()) {
            return Result.failure(IllegalStateException("Admin Backend URL is not configured."))
        }
        val payload = JSONObject().apply {
            put("phone", challenge.phoneE164)
            put("verificationId", challenge.verificationId)
            put("code", otpCode)
        }.toString()
        val req = Request.Builder()
            .url("$backendUrl/api/auth/phone/verify-otp")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (resp.isSuccessful && json?.optBoolean("verified", true) == true) {
                val uid = json.optString("uid").ifBlank { "phone_${AuthSecurityManager.normalizePhoneDigits(challenge.phoneE164)}" }
                Result.success(
                    PhoneVerifyResult(
                        uid = uid,
                        phoneE164 = json.optString("phone").ifBlank { challenge.phoneE164 },
                        displayName = json.optString("displayName").ifBlank { "Mobile User (${challenge.phoneE164.takeLast(4)})" },
                        email = json.optString("email"),
                        isNewUser = json.optBoolean("isNewUser", false)
                    )
                )
            } else {
                val msg = json?.optString("error")?.ifBlank { null } ?: "INVALID_VERIFICATION_CODE"
                Result.failure(IllegalArgumentException(msg))
            }
        }
    }

    private fun verifyViaSupabase(
        context: Context,
        challenge: OtpChallengeTracker.ActiveChallenge,
        otpCode: String
    ): Result<PhoneVerifyResult> {
        val supabase = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
        if (!supabase.isConfigured()) {
            return Result.failure(IllegalStateException("Supabase is not configured."))
        }
        val payload = JSONObject().apply {
            put("phone", challenge.phoneE164)
            put("token", otpCode)
            put("type", "sms")
        }.toString()
        val sbUrl = supabase.getSupabaseUrl()
        val sbKey = supabase.getSupabaseKey()
        val req = Request.Builder()
            .url("$sbUrl/auth/v1/verify")
            .addHeader("apikey", sbKey)
            .addHeader("Authorization", "Bearer $sbKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (resp.isSuccessful) {
                val userObj = json?.optJSONObject("user")
                val uid = userObj?.optString("id").orEmpty()
                    .ifBlank { "phone_${AuthSecurityManager.normalizePhoneDigits(challenge.phoneE164)}" }
                Result.success(
                    PhoneVerifyResult(
                        uid = uid,
                        phoneE164 = userObj?.optString("phone").orEmpty().ifBlank { challenge.phoneE164 },
                        displayName = "Mobile User (${challenge.phoneE164.takeLast(4)})",
                        email = userObj?.optString("email").orEmpty(),
                        isNewUser = false
                    )
                )
            } else {
                val msg = json?.optString("msg")?.ifBlank { null }
                    ?: json?.optString("error_description")?.ifBlank { null }
                    ?: "INVALID_VERIFICATION_CODE"
                Result.failure(IllegalArgumentException(msg))
            }
        }
    }

    fun classifyPhoneAuthError(e: Throwable): ClassifiedPhoneError {
        val raw = e.message.orEmpty()
        return when {
            raw.contains("PROVIDER_DISABLED", ignoreCase = true) ||
                raw.contains("OPERATION_NOT_ALLOWED", ignoreCase = true) ||
                raw.contains("sign-in provider is disabled", ignoreCase = true) ||
                raw.contains("PhoneAuth not configured", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "Mobile SMS OTP is not enabled on the current server. Sign in using Email & Password or Google right now.",
                    reason = OtpErrorReason.PROVIDER_DISABLED
                )
            raw.contains("network", ignoreCase = true) ||
                raw.contains("timeout", ignoreCase = true) ||
                e is java.io.IOException ->
                ClassifiedPhoneError(
                    message = "Network error while contacting SMS verification server. Check your internet connection and retry.",
                    reason = OtpErrorReason.NETWORK_ERROR
                )
            raw.contains("INVALID_PHONE_NUMBER", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "Invalid phone number format. Include country code (e.g., +91 9876543210).",
                    reason = OtpErrorReason.INVALID_PHONE
                )
            raw.contains("TOO_MANY_REQUESTS", ignoreCase = true) ||
                raw.contains("QUOTA_EXCEEDED", ignoreCase = true) ||
                raw.contains("rate limit", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "SMS verification quota or rate limit reached. Please wait before retrying.",
                    reason = OtpErrorReason.RATE_LIMITED_OR_QUOTA
                )
            raw.contains("INVALID_VERIFICATION_CODE", ignoreCase = true) ||
                raw.contains("invalid otp", ignoreCase = true) ||
                raw.contains("token has expired or is invalid", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "Incorrect 6-digit OTP code. Check the SMS code and try again.",
                    reason = OtpErrorReason.INVALID_CODE
                )
            raw.contains("SESSION_EXPIRED", ignoreCase = true) ||
                raw.contains("expired", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "OTP session expired. Tap 'Resend OTP' for a new code.",
                    reason = OtpErrorReason.SESSION_EXPIRED
                )
            raw.contains("CREDENTIAL_ALREADY_IN_USE", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "This mobile number is already linked to another MoonAsk Store account.",
                    reason = OtpErrorReason.CREDENTIAL_ALREADY_IN_USE
                )
            raw.contains("INVALID_APP_CREDENTIAL", ignoreCase = true) ||
                raw.contains("MISSING_CLIENT_IDENTIFIER", ignoreCase = true) ||
                raw.contains("SHA-1", ignoreCase = true) ->
                ClassifiedPhoneError(
                    message = "Firebase Phone Auth needs SHA-1 & SHA-256 fingerprints added in Firebase Console for com.moonask.store.",
                    reason = OtpErrorReason.PROVIDER_DISABLED
                )
            else -> ClassifiedPhoneError(
                message = e.localizedMessage ?: "Mobile OTP verification failed.",
                reason = OtpErrorReason.OTHER
            )
        }
    }
}
