package com.example.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic Credential, Rate-Limiting & Encrypted Session Manager for MoonAsk Store.
 *
 * Security Guarantees:
 * 1. Passwords are NEVER stored or synced in plaintext; hashed with PBKDF2 + 16-byte random salt.
 * 2. Password & HMAC comparisons use constant-time MessageDigest.isEqual().
 * 3. Sessions are AES-256-GCM encrypted using Android Keystore (with HMAC integrity envelope fallback in JVM tests).
 * 4. Brute-force protection locks out identifiers after 5 failed attempts in a 15-minute window.
 * 5. Enforces strict Super Admin email exclusivity and separate Admin session TTL.
 */
object AuthSecurityManager {
    private const val TAG = "AuthSecurityManager"

    const val SUPER_ADMIN_EMAIL = "uddinsknijam102@gmail.com"
    const val SECONDARY_SUPER_ADMIN_EMAIL = "nmd770824@gmail.com"
    val SUPER_ADMIN_EMAILS: Set<String> = setOf(
        SUPER_ADMIN_EMAIL.lowercase(),
        SECONDARY_SUPER_ADMIN_EMAIL.lowercase()
    )

    fun isSuperAdminEmail(email: String?): Boolean {
        val norm = email?.trim()?.lowercase().orEmpty()
        return norm.isNotBlank() && norm in SUPER_ADMIN_EMAILS
    }
    private const val SUPER_ADMIN_INITIAL_HASH_PEPPER = "moonask_sa_bootstrap_v1"

    private const val PBKDF2_ITERATIONS = 120_000
    private const val PBKDF2_KEY_BITS = 256
    private const val SALT_BYTES = 16

    private const val MAX_FAILED_ATTEMPTS = 5
    private const val ATTEMPT_WINDOW_MS = 15L * 60L * 1000L // 15 minutes
    private const val LOCKOUT_DURATION_MS = 5L * 60L * 1000L // 5 minutes

    const val STANDARD_SESSION_TTL_MS = 7L * 24L * 60L * 60L * 1000L // 7 days
    const val ADMIN_SESSION_TTL_MS = 12L * 60L * 60L * 1000L // 12 hours

    private const val KEYSTORE_ALIAS = "moonask_session_aes_gcm_v1"
    private const val SESSION_FILE_NAME = "moonask_secure_session.enc"
    private const val RATE_LIMIT_FILE_NAME = "moonask_auth_rate_limits.json"
    private const val SUPER_ADMIN_HASH_FILE_NAME = "moonask_sa_cred.enc"
    private const val FALLBACK_HMAC_KEY_FILE_NAME = "moonask_device_hmac.key"

    private val secureRandom = SecureRandom()
    private val inMemoryAttempts = mutableMapOf<String, AttemptRecord>()

    data class AttemptRecord(
        val count: Int,
        val firstAttemptAt: Long,
        val lockedUntil: Long
    )

    data class SessionMetadata(
        val sessionId: String,
        val authProvider: String,
        val issuedAt: Long,
        val expiresAt: Long,
        val superAdminVerified: Boolean
    )

    data class DecryptedSession(
        val user: UserAccount,
        val metadata: SessionMetadata
    )

    // =========================================================================
    // INPUT & PASSWORD VALIDATION
    // =========================================================================

    private val EMAIL_REGEX = Regex(
        "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$"
    )

    fun isValidEmail(email: String): Boolean {
        val trimmed = email.trim()
        return trimmed.length in 5..254 && EMAIL_REGEX.matches(trimmed)
    }

    fun normalizeEmail(email: String): String = email.trim().lowercase()

    /**
     * Normalizes a mobile number + country code into E.164 format (+<country><number>).
     * Returns null if invalid.
     */
    fun normalizePhoneToE164(countryCode: String, rawPhone: String): String? {
        val rawTrimmed = rawPhone.trim()
        if (rawTrimmed.startsWith("+")) {
            val digitsOnly = rawTrimmed.drop(1).filter { it.isDigit() }
            return if (digitsOnly.length in 10..15) "+$digitsOnly" else null
        }
        val codeDigits = countryCode.filter { it.isDigit() }.ifBlank { "91" }
        var phoneDigits = rawTrimmed.filter { it.isDigit() }
        if (phoneDigits.startsWith("0") && phoneDigits.length > 10) {
            phoneDigits = phoneDigits.trimStart('0')
        }
        if (phoneDigits.length !in 8..13) return null
        val combined = "$codeDigits$phoneDigits"
        return if (combined.length in 10..15) "+$combined" else null
    }

    fun normalizePhoneDigits(raw: String): String {
        return raw.filter { it.isDigit() }
    }

    fun phonesMatch(a: String, b: String): Boolean {
        val d1 = normalizePhoneDigits(a)
        val d2 = normalizePhoneDigits(b)
        if (d1.length < 8 || d2.length < 8) return false
        return d1 == d2 || d1.takeLast(10) == d2.takeLast(10)
    }

    fun validateRegistrationPassword(password: String): String? {
        if (password.isBlank()) return "Password cannot be blank."
        if (password != password.trim()) return "Password cannot start or end with spaces."
        if (password.length < 8) return "Password must be at least 8 characters long."
        if (password.toSet().size < 3) return "Password is too repetitive. Use a stronger mix of characters."
        val hasLetter = password.any { it.isLetter() }
        val hasDigitOrSymbol = password.any { it.isDigit() || !it.isLetterOrDigit() }
        if (!hasLetter || !hasDigitOrSymbol) {
            return "Password must include at least one letter and one number or symbol."
        }
        return null
    }

    // =========================================================================
    // SALTED PBKDF2 PASSWORD HASHING & CONSTANT-TIME VERIFICATION
    // =========================================================================

    fun hashPassword(rawPassword: String): String {
        val salt = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(salt)
        val (algName, hashBytes) = derivePbkdf2(rawPassword, salt, PBKDF2_ITERATIONS)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashB64 = Base64.encodeToString(hashBytes, Base64.NO_WRAP)
        return "$algName$$PBKDF2_ITERATIONS$$saltB64$$hashB64"
    }

    fun isHashedPassword(storedValue: String): Boolean {
        return storedValue.startsWith("pbkdf2_sha256$") || storedValue.startsWith("pbkdf2_sha1$")
    }

    fun verifyPassword(rawPassword: String, storedHash: String): Boolean {
        if (rawPassword.isEmpty() || storedHash.isBlank()) return false
        val parts = storedHash.split("$")
        if (parts.size != 4) return false
        val algTag = parts[0]
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = try {
            Base64.decode(parts[2], Base64.NO_WRAP)
        } catch (_: Exception) {
            return false
        }
        val expectedHash = try {
            Base64.decode(parts[3], Base64.NO_WRAP)
        } catch (_: Exception) {
            return false
        }

        val algorithm = when (algTag) {
            "pbkdf2_sha256" -> "PBKDF2WithHmacSHA256"
            "pbkdf2_sha1" -> "PBKDF2WithHmacSHA1"
            else -> return false
        }

        return try {
            val spec = PBEKeySpec(rawPassword.toCharArray(), salt, iterations, expectedHash.size * 8)
            val factory = SecretKeyFactory.getInstance(algorithm)
            val actualHash = factory.generateSecret(spec).encoded
            spec.clearPassword()
            MessageDigest.isEqual(expectedHash, actualHash)
        } catch (e: Exception) {
            Log.e(TAG, "Password verification error: ${e.message}")
            false
        }
    }

    private fun derivePbkdf2(password: String, salt: ByteArray, iterations: Int): Pair<String, ByteArray> {
        val chars = password.toCharArray()
        return try {
            val spec = PBEKeySpec(chars, salt, iterations, PBKDF2_KEY_BITS)
            try {
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                "pbkdf2_sha256" to factory.generateSecret(spec).encoded
            } catch (_: Exception) {
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                "pbkdf2_sha1" to factory.generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        } finally {
            chars.fill('\u0000')
        }
    }

    // =========================================================================
    // SUPER ADMIN CREDENTIAL PROTECTION (NO PLAINTEXT PERSISTENCE)
    // =========================================================================

    fun loadStoredSuperAdminHash(context: Context?): String? {
        if (context == null) return null
        val existing = readEncryptedString(context, SUPER_ADMIN_HASH_FILE_NAME)
        return if (!existing.isNullOrBlank() && isHashedPassword(existing)) existing else null
    }

    fun updateSuperAdminPasswordHash(context: Context?, newPassword: String): String {
        val newHash = hashPassword(newPassword)
        if (context != null) {
            writeEncryptedString(context, SUPER_ADMIN_HASH_FILE_NAME, newHash)
        }
        return newHash
    }

    // =========================================================================
    // BRUTE-FORCE RATE LIMITING
    // =========================================================================

    @Synchronized
    fun checkLockoutSeconds(context: Context?, key: String, nowMs: Long = System.currentTimeMillis()): Long {
        val normalizedKey = key.trim().lowercase()
        val map = loadRateLimits(context)
        val record = map[normalizedKey] ?: return 0L
        if (record.lockedUntil > nowMs) {
            return ((record.lockedUntil - nowMs + 999L) / 1000L).coerceAtLeast(1L)
        }
        // Expired lockout -> clean up stale entry
        if (record.lockedUntil > 0L || nowMs - record.firstAttemptAt > ATTEMPT_WINDOW_MS) {
            map.remove(normalizedKey)
            saveRateLimits(context, map)
        }
        return 0L
    }

    /**
     * Records a failed login/OTP attempt. Returns Pair(attemptsRemainingBeforeLockout, lockoutSecondsIfLocked).
     */
    @Synchronized
    fun recordFailedAttempt(context: Context?, key: String, nowMs: Long = System.currentTimeMillis()): Pair<Int, Long> {
        val normalizedKey = key.trim().lowercase()
        val map = loadRateLimits(context)
        val existing = map[normalizedKey]
        if (existing != null && existing.lockedUntil > nowMs) {
            val sec = ((existing.lockedUntil - nowMs + 999L) / 1000L).coerceAtLeast(1L)
            return 0 to sec
        }

        val withinWindow = existing != null && (nowMs - existing.firstAttemptAt) <= ATTEMPT_WINDOW_MS
        val nextCount = if (withinWindow) existing!!.count + 1 else 1
        val firstAt = if (withinWindow) existing!!.firstAttemptAt else nowMs

        return if (nextCount >= MAX_FAILED_ATTEMPTS) {
            val lockedUntil = nowMs + LOCKOUT_DURATION_MS
            map[normalizedKey] = AttemptRecord(count = nextCount, firstAttemptAt = firstAt, lockedUntil = lockedUntil)
            saveRateLimits(context, map)
            0 to (LOCKOUT_DURATION_MS / 1000L)
        } else {
            map[normalizedKey] = AttemptRecord(count = nextCount, firstAttemptAt = firstAt, lockedUntil = 0L)
            saveRateLimits(context, map)
            (MAX_FAILED_ATTEMPTS - nextCount) to 0L
        }
    }

    @Synchronized
    fun clearFailedAttempts(context: Context?, key: String) {
        val normalizedKey = key.trim().lowercase()
        val map = loadRateLimits(context)
        if (map.remove(normalizedKey) != null) {
            saveRateLimits(context, map)
        }
    }

    private fun loadRateLimits(context: Context?): MutableMap<String, AttemptRecord> {
        if (context == null) return inMemoryAttempts
        val file = File(context.filesDir, RATE_LIMIT_FILE_NAME)
        if (!file.exists()) return mutableMapOf()
        return try {
            val json = JSONObject(file.readText())
            val out = mutableMapOf<String, AttemptRecord>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = json.optJSONObject(k) ?: continue
                out[k] = AttemptRecord(
                    count = obj.optInt("count", 0),
                    firstAttemptAt = obj.optLong("firstAttemptAt", 0L),
                    lockedUntil = obj.optLong("lockedUntil", 0L)
                )
            }
            out
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    private fun saveRateLimits(context: Context?, map: Map<String, AttemptRecord>) {
        if (context == null) return
        try {
            val root = JSONObject()
            map.forEach { (k, v) ->
                root.put(
                    k,
                    JSONObject().apply {
                        put("count", v.count)
                        put("firstAttemptAt", v.firstAttemptAt)
                        put("lockedUntil", v.lockedUntil)
                    }
                )
            }
            File(context.filesDir, RATE_LIMIT_FILE_NAME).writeText(root.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving rate limits: ${e.message}")
        }
    }

    // =========================================================================
    // ENCRYPTED SESSION STORAGE (AES-256-GCM ANDROID KEYSTORE + TTL)
    // =========================================================================

    fun saveEncryptedSession(
        context: Context,
        user: UserAccount,
        superAdminVerified: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): SessionMetadata? {
        if (user.role == UserRole.GUEST || user.isBlocked) {
            clearEncryptedSession(context)
            return null
        }

        val isAdminSession = user.isTrueSuperAdmin && superAdminVerified
        val ttl = if (isAdminSession) ADMIN_SESSION_TTL_MS else STANDARD_SESSION_TTL_MS
        val metadata = SessionMetadata(
            sessionId = UUID.randomUUID().toString(),
            authProvider = user.authProvider.ifBlank { "EMAIL" },
            issuedAt = nowMs,
            expiresAt = nowMs + ttl,
            superAdminVerified = isAdminSession
        )

        val json = JSONObject().apply {
            put("uid", user.uid)
            put("firstName", user.firstName)
            put("username", user.username)
            put("mobileNumber", user.mobileNumber)
            put("age", user.age)
            put("email", user.email)
            put("displayName", user.displayName)
            put("role", user.role.name)
            put("phoneNumber", user.phoneNumber)
            put("photoUrl", user.photoUrl)
            put("passwordHash", user.passwordHash)
            put("authProvider", metadata.authProvider)
            put("isPhoneVerified", user.isPhoneVerified)
            put("isEmailVerified", user.isEmailVerified)
            put("isBlocked", user.isBlocked)
            put("hasFreeUpload", user.hasFreeUpload)
            put("registeredAt", user.registeredAt)
            put("sessionId", metadata.sessionId)
            put("issuedAt", metadata.issuedAt)
            put("expiresAt", metadata.expiresAt)
            put("superAdminVerified", metadata.superAdminVerified)
        }.toString()

        writeEncryptedString(context, SESSION_FILE_NAME, json)
        return metadata
    }

    fun loadEncryptedSession(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): DecryptedSession? {
        val plain = readEncryptedString(context, SESSION_FILE_NAME)
        if (plain == null) {
            clearEncryptedSession(context)
            return null
        }
        return try {
            val obj = JSONObject(plain)
            val expiresAt = obj.optLong("expiresAt", 0L)
            if (expiresAt <= nowMs) {
                clearEncryptedSession(context)
                return null
            }

            val email = obj.optString("email", "")
            val parsedRole = try {
                UserRole.valueOf(obj.optString("role", UserRole.USER.name))
            } catch (_: Exception) {
                UserRole.USER
            }
            val wasSuperVerified = obj.optBoolean("superAdminVerified", false)
            val safeRole = when {
                wasSuperVerified && parsedRole in setOf(UserRole.SUPER_ADMIN, UserRole.SUB_SUPER_ADMIN, UserRole.ADMIN) -> parsedRole
                parsedRole == UserRole.DEVELOPER -> UserRole.DEVELOPER
                parsedRole == UserRole.GUEST -> UserRole.GUEST
                else -> UserRole.USER
            }

            val superVerified = wasSuperVerified &&
                safeRole in setOf(UserRole.SUPER_ADMIN, UserRole.SUB_SUPER_ADMIN, UserRole.ADMIN)

            val user = UserAccount(
                uid = obj.optString("uid"),
                firstName = obj.optString("firstName"),
                username = obj.optString("username"),
                mobileNumber = obj.optString("mobileNumber"),
                age = obj.optInt("age", 18),
                email = email,
                displayName = obj.optString("displayName"),
                role = safeRole,
                phoneNumber = obj.optString("phoneNumber"),
                photoUrl = obj.optString("photoUrl"),
                password = "",
                passwordHash = obj.optString("passwordHash"),
                authProvider = obj.optString("authProvider", "EMAIL"),
                isPhoneVerified = obj.optBoolean("isPhoneVerified", false),
                isEmailVerified = obj.optBoolean("isEmailVerified", false),
                isBlocked = obj.optBoolean("isBlocked", false),
                hasFreeUpload = obj.optBoolean("hasFreeUpload", true),
                registeredAt = obj.optLong("registeredAt", System.currentTimeMillis())
            )
            if (user.isBlocked || user.role == UserRole.GUEST || user.uid.isBlank()) {
                clearEncryptedSession(context)
                return null
            }
            val metadata = SessionMetadata(
                sessionId = obj.optString("sessionId"),
                authProvider = user.authProvider,
                issuedAt = obj.optLong("issuedAt", nowMs),
                expiresAt = expiresAt,
                superAdminVerified = superVerified
            )
            DecryptedSession(user = user, metadata = metadata)
        } catch (e: Exception) {
            Log.w(TAG, "Corrupt or tampered encrypted session rejected: ${e.message}")
            clearEncryptedSession(context)
            null
        }
    }

    fun clearEncryptedSession(context: Context) {
        try {
            val file = File(context.filesDir, SESSION_FILE_NAME)
            if (file.exists()) file.delete()
        } catch (_: Exception) {
        }
    }

    private fun writeEncryptedString(context: Context, fileName: String, plaintext: String) {
        val target = File(context.filesDir, fileName)
        try {
            val key = getOrCreateKeystoreAesKey()
            if (key != null) {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
                val envelope = JSONObject().apply {
                    put("v", 2)
                    put("alg", "AES-GCM-KEYSTORE")
                    put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                    put("ct", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                }
                target.writeText(envelope.toString())
                return
            }
        } catch (e: Exception) {
            Log.d(TAG, "Keystore unavailable ($fileName), using HMAC-signed local envelope: ${e.message}")
        }

        // Deterministic fallback for headless JVM/Robolectric tests without AndroidKeyStore
        val hmacKey = getOrCreateFallbackHmacKey(context)
        val payloadB64 = Base64.encodeToString(plaintext.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val sigB64 = computeHmacSha256(hmacKey, payloadB64)
        val envelope = JSONObject().apply {
            put("v", 1)
            put("alg", "HMAC-SHA256-ENVELOPE")
            put("payload", payloadB64)
            put("sig", sigB64)
        }
        target.writeText(envelope.toString())
    }

    private fun readEncryptedString(context: Context, fileName: String): String? {
        val target = File(context.filesDir, fileName)
        if (!target.exists()) return null
        return try {
            val envelope = JSONObject(target.readText())
            when (envelope.optString("alg")) {
                "AES-GCM-KEYSTORE" -> {
                    val key = getOrCreateKeystoreAesKey() ?: return null
                    val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
                    val ct = Base64.decode(envelope.getString("ct"), Base64.NO_WRAP)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    String(cipher.doFinal(ct), StandardCharsets.UTF_8)
                }
                "HMAC-SHA256-ENVELOPE" -> {
                    val payloadB64 = envelope.getString("payload")
                    val sigB64 = envelope.getString("sig")
                    val hmacKey = getOrCreateFallbackHmacKey(context)
                    val expectedSig = computeHmacSha256(hmacKey, payloadB64)
                    if (!MessageDigest.isEqual(
                            sigB64.toByteArray(StandardCharsets.UTF_8),
                            expectedSig.toByteArray(StandardCharsets.UTF_8)
                        )
                    ) {
                        Log.w(TAG, "Integrity verification failed for $fileName")
                        return null
                    }
                    String(Base64.decode(payloadB64, Base64.NO_WRAP), StandardCharsets.UTF_8)
                }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read secure file $fileName: ${e.message}")
            null
        }
    }

    private fun getOrCreateKeystoreAesKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore")
            keyStore.load(null)
            val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (_: Throwable) {
            null
        }
    }

    private fun getOrCreateFallbackHmacKey(context: Context): ByteArray {
        val file = File(context.filesDir, FALLBACK_HMAC_KEY_FILE_NAME)
        if (file.exists()) {
            try {
                val decoded = Base64.decode(file.readText().trim(), Base64.NO_WRAP)
                if (decoded.size == 32) return decoded
            } catch (_: Exception) {
            }
        }
        val keyBytes = ByteArray(32)
        secureRandom.nextBytes(keyBytes)
        try {
            file.writeText(Base64.encodeToString(keyBytes, Base64.NO_WRAP))
        } catch (_: Exception) {
        }
        return keyBytes
    }

    private fun computeHmacSha256(key: ByteArray, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val digest = mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }
}
