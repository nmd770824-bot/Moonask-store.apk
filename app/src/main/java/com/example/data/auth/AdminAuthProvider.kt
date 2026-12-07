package com.example.data.auth

import android.content.Context
import android.util.Log
import com.example.data.firebase.FirebaseAuthRepository
import com.example.data.firebase.FirebaseStoreManager
import com.example.data.firebase.FirebaseStoreService
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class AdminVerificationStep(val label: String) {
    CHECKING_AUTH("Checking authentication..."),
    AUTHENTICATED_GOOGLE("Google account authenticated."),
    AUTHENTICATED_EMAIL("Account authenticated."),
    CHECKING_PERMISSIONS("Checking Super Admin authorization..."),
    EMAIL_VERIFICATION_REQUIRED("Super Admin verification required."),
    GRANTED("Admin access granted."),
    RECORD_NOT_FOUND("Administrator record not found."),
    PERMISSION_DENIED("Access denied: Super Admin privileges required."),
    FAILED("Authentication failed.")
}

data class AdminRecord(
    val id: String = "",
    val uid: String = "",
    val email: String = "",
    val role: String = "ADMIN",
    val active: Boolean = false,
    val revoked: Boolean = false,
    val permissions: List<String> = emptyList(),
    val grantedBy: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

sealed interface AdminAuthState {
    data class Loading(
        val step: AdminVerificationStep = AdminVerificationStep.CHECKING_AUTH
    ) : AdminAuthState {
        companion object {
            val Default = Loading(AdminVerificationStep.CHECKING_AUTH)
        }
    }

    data class Authorized(
        val record: AdminRecord,
        val verifiedAtMs: Long = System.currentTimeMillis(),
        val verificationSource: String = "encrypted_admin_session",
        val authStep: AdminVerificationStep = AdminVerificationStep.GRANTED
    ) : AdminAuthState

    data class Unauthorized(
        val reason: String,
        val requiresSignIn: Boolean = false,
        val email: String? = null,
        val uid: String? = null,
        val statusStep: AdminVerificationStep = if (requiresSignIn) {
            AdminVerificationStep.FAILED
        } else {
            AdminVerificationStep.PERMISSION_DENIED
        },
        val requiresEmailVerification: Boolean = false,
        val isPermissionDenied: Boolean = false,
        val isAccessDenied: Boolean = !requiresSignIn,
        val authProviderLabel: String = ""
    ) : AdminAuthState

    data class Error(
        val message: String,
        val errorCode: String? = null,
        val statusStep: AdminVerificationStep = AdminVerificationStep.FAILED
    ) : AdminAuthState
}

/**
 * Verifies administrator authorization using MoonAsk Store's encrypted session storage,
 * Super Admin email identity (`uddinsknijam102@gmail.com`), local encrypted admin directory,
 * and optional REST AdminBackendClient verification.
 */
class AdminAuthProvider(
    private val context: Context
) {
    companion object {
        private const val TAG = "AdminAuthProvider"
        const val ADMINS_COLLECTION = "admins"
        private const val ADMIN_RECORDS_FILE = "moonask_admin_directory.json"
        val AUTHORIZED_ROLES = setOf("SUPER_ADMIN", "SUB_SUPER_ADMIN", "ADMIN")
        val SUPER_ADMIN_PERMISSIONS = listOf(
            "ALL",
            "APPROVE_APPS",
            "PUBLISH_APPS",
            "UNPUBLISH_APPS",
            "SUSPEND_APPS",
            "REJECT_APPS",
            "DELETE_APPS",
            "MANAGE_USERS",
            "MANAGE_DEVELOPERS",
            "MANAGE_REPORTS",
            "SELF_UPDATE",
            "HEALTH_CHECK",
            "MANAGE_ADMINS"
        )
        const val AUTH_REFRESH_TIMEOUT_MS = 4_500L
        const val BACKEND_OPERATION_TIMEOUT_MS = 6_000L

        fun authStepForUser(user: UserAccount?): AdminVerificationStep {
            if (user == null || user.role == UserRole.GUEST) return AdminVerificationStep.FAILED
            return if (user.authProvider.equals("GOOGLE", ignoreCase = true)) {
                AdminVerificationStep.AUTHENTICATED_GOOGLE
            } else {
                AdminVerificationStep.AUTHENTICATED_EMAIL
            }
        }

        fun authProviderLabelForUser(user: UserAccount?): String {
            if (user == null || user.role == UserRole.GUEST) return "None"
            return when (user.authProvider.uppercase()) {
                "GOOGLE" -> "Google Sign-In"
                "PHONE" -> "Mobile OTP"
                else -> "Email / Password"
            }
        }

        const val STRICT_PRIMARY_ADMIN_EMAIL = AuthSecurityManager.SUPER_ADMIN_EMAIL

        fun isStrictPrimaryAdminEmail(email: String?): Boolean {
            return email?.trim()?.lowercase() == STRICT_PRIMARY_ADMIN_EMAIL
        }

        fun isPrimarySuperAdminEmail(email: String?): Boolean {
            return AuthSecurityManager.isSuperAdminEmail(email)
        }

        fun hasVerifiedAdminClaims(
            claims: Map<String, Any?>?,
            expectedEmail: String? = null
        ): Boolean {
            if (claims == null) return false
            val claimEmail = (claims["email"]?.toString() ?: expectedEmail)?.trim()?.lowercase().orEmpty()
            if (!isPrimarySuperAdminEmail(expectedEmail) && !isPrimarySuperAdminEmail(claimEmail)) {
                return false
            }
            val rawRole = claims["role"]?.toString()?.trim()?.uppercase()?.replace('-', '_').orEmpty()
            val isAdmin = claims["admin"] == true ||
                claims["super-admin"] == true ||
                claims["superAdmin"] == true ||
                rawRole == "SUPER_ADMIN"
            if (!isAdmin) return false
            return rawRole.isEmpty() || rawRole in AUTHORIZED_ROLES
        }

        /**
         * Strict /admin route evaluator: requires the exact primary email ('uddinsknijam102@gmail.com'),
         * verified email, explicit Firebase custom claims (`admin == true` and `role == "SUPER_ADMIN"`),
         * AND an explicitly provisioned active non-revoked `admins/{uid}` record.
         */
        fun evaluateStrictAdminRouteAccess(
            claims: Map<String, Any?>?,
            emailVerified: Boolean,
            record: AdminRecord?,
            expectedUid: String,
            expectedEmail: String?
        ): AdminAuthState {
            val cleanEmail = expectedEmail?.trim()?.lowercase().orEmpty()
            if (expectedUid.isBlank() || cleanEmail.isBlank()) {
                return AdminAuthState.Unauthorized(
                    reason = "Sign in with '$STRICT_PRIMARY_ADMIN_EMAIL' to access /admin.",
                    requiresSignIn = true,
                    isAccessDenied = false,
                    statusStep = AdminVerificationStep.FAILED
                )
            }
            if (!isStrictPrimaryAdminEmail(cleanEmail)) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): /admin dashboard is strictly restricted to '$STRICT_PRIMARY_ADMIN_EMAIL'.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            if (!emailVerified) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Verified email is required for '$STRICT_PRIMARY_ADMIN_EMAIL'.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.EMAIL_VERIFICATION_REQUIRED,
                    requiresEmailVerification = true,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            val rawRole = claims?.get("role")?.toString()?.trim()?.uppercase()?.replace('-', '_').orEmpty()
            val hasSuperAdminClaim = claims?.get("super-admin") == true || claims?.get("superAdmin") == true
            val hasExplicitClaims = claims != null && (
                (hasSuperAdminClaim && (rawRole.isEmpty() || rawRole == "SUPER_ADMIN")) ||
                    (claims["admin"] == true && rawRole == "SUPER_ADMIN")
                )
            if (!hasExplicitClaims) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Explicit Firebase 'super-admin' custom claim is required for /admin (run provisioning).",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            if (record == null || !record.active || record.revoked || record.uid != expectedUid) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Account '$STRICT_PRIMARY_ADMIN_EMAIL' has not completed explicit admin provisioning.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = if (record == null) AdminVerificationStep.RECORD_NOT_FOUND else AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            return AdminAuthState.Authorized(
                record = record.copy(role = "SUPER_ADMIN"),
                verificationSource = "strict_provisioned_custom_claims",
                authStep = AdminVerificationStep.GRANTED
            )
        }

        fun evaluateAdminClaimsAndDocument(
            claims: Map<String, Any?>?,
            emailVerified: Boolean,
            record: AdminRecord?,
            expectedUid: String,
            expectedEmail: String?,
            providerLabel: String = ""
        ): AdminAuthState {
            if (expectedUid.isBlank()) {
                return AdminAuthState.Unauthorized(
                    reason = "Sign in with the Super Admin Email/Password or authorized Google account.",
                    requiresSignIn = true,
                    isAccessDenied = false,
                    statusStep = AdminVerificationStep.FAILED,
                    authProviderLabel = providerLabel
                )
            }
            val normalizedExpectedEmail = expectedEmail?.trim()?.lowercase().orEmpty()
            if (!emailVerified) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Email address '${expectedEmail ?: expectedUid}' must be verified before accessing the Admin Console.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.EMAIL_VERIFICATION_REQUIRED,
                    requiresEmailVerification = true,
                    isPermissionDenied = true,
                    isAccessDenied = true,
                    authProviderLabel = providerLabel
                )
            }
            if (!isPrimarySuperAdminEmail(normalizedExpectedEmail)) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Admin console access is restricted exclusively to authorized Super Admin (${AuthSecurityManager.SUPER_ADMIN_EMAIL}).",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true,
                    authProviderLabel = providerLabel
                )
            }
            if (!hasVerifiedAdminClaims(claims, normalizedExpectedEmail)) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Verified Super Admin session privileges are required before opening the Admin Console.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true,
                    authProviderLabel = providerLabel
                )
            }

            val effectiveClaimRole = claims?.get("role")?.toString()?.trim()?.uppercase()?.replace('-', '_')
                ?.takeIf { it in AUTHORIZED_ROLES } ?: "SUPER_ADMIN"
            if (record == null) {
                return AdminAuthState.Authorized(
                    record = AdminRecord(
                        id = expectedUid,
                        uid = expectedUid,
                        email = normalizedExpectedEmail,
                        role = effectiveClaimRole,
                        active = true,
                        revoked = false,
                        permissions = SUPER_ADMIN_PERMISSIONS,
                        grantedBy = normalizedExpectedEmail
                    ),
                    verificationSource = "super_admin_claims",
                    authStep = AdminVerificationStep.GRANTED
                )
            }
            return when (val docResult = evaluateAdminDocument(record, expectedUid, expectedEmail)) {
                is AdminAuthState.Authorized -> docResult.copy(
                    verificationSource = "encrypted_admin_session",
                    record = docResult.record.copy(
                        role = docResult.record.role.ifBlank { effectiveClaimRole }
                    )
                )
                is AdminAuthState.Unauthorized -> docResult.copy(
                    isAccessDenied = !docResult.requiresSignIn,
                    authProviderLabel = providerLabel
                )
                is AdminAuthState.Error -> docResult
                is AdminAuthState.Loading -> docResult
            }
        }

        fun evaluateAdminDocument(
            record: AdminRecord?,
            expectedUid: String,
            expectedEmail: String?
        ): AdminAuthState {
            if (expectedUid.isBlank()) {
                return AdminAuthState.Unauthorized(
                    reason = "Sign in with an authorized administrator account to open the Admin Console.",
                    requiresSignIn = true,
                    isAccessDenied = false,
                    statusStep = AdminVerificationStep.FAILED
                )
            }
            if (record == null) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): No active administrator record found for '$expectedUid'.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.RECORD_NOT_FOUND,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            val effectiveUid = record.uid.ifBlank { record.id }
            if (effectiveUid.isNotBlank() && effectiveUid != expectedUid) {
                return AdminAuthState.Unauthorized(
                    reason = "Admin record UID mismatch for '$expectedUid'.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.RECORD_NOT_FOUND,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            if (record.revoked) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Admin access for '${record.email.ifBlank { expectedUid }}' has been revoked.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            if (!record.active) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Admin record for '$expectedUid' is inactive.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            val normalizedRole = record.role.trim().uppercase()
            if (normalizedRole !in AUTHORIZED_ROLES) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Role '${record.role}' for '$expectedUid' is not authorized.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            val normalizedExpectedEmail = expectedEmail?.trim()?.lowercase().orEmpty()
            val normalizedRecordEmail = record.email.trim().lowercase()
            if (normalizedExpectedEmail.isNotBlank() &&
                normalizedRecordEmail.isNotBlank() &&
                normalizedExpectedEmail != normalizedRecordEmail
            ) {
                return AdminAuthState.Unauthorized(
                    reason = "Access Denied (403): Signed-in email '$expectedEmail' does not match admin record '${record.email}'.",
                    requiresSignIn = false,
                    email = expectedEmail,
                    uid = expectedUid,
                    statusStep = AdminVerificationStep.PERMISSION_DENIED,
                    isPermissionDenied = true,
                    isAccessDenied = true
                )
            }
            return AdminAuthState.Authorized(
                record = record.copy(
                    id = record.id.ifBlank { expectedUid },
                    uid = effectiveUid.ifBlank { expectedUid },
                    role = normalizedRole
                ),
                authStep = AdminVerificationStep.GRANTED
            )
        }
    }

    suspend fun verifyAuthorization(forceServer: Boolean = false): AdminAuthState = withContext(Dispatchers.IO) {
        val session = AuthSecurityManager.loadEncryptedSession(context)
        val fbUser = if (FirebaseStoreManager.isAvailable(context)) {
            FirebaseAuthRepository.currentUser(context)
        } else null

        if ((session == null || session.user.uid.isBlank() || session.user.role == UserRole.GUEST) && fbUser == null) {
            return@withContext AdminAuthState.Unauthorized(
                reason = "Sign in with the Super Admin Email/Password account to continue.",
                requiresSignIn = true,
                isAccessDenied = false,
                statusStep = AdminVerificationStep.FAILED
            )
        }

        val fbEmail = fbUser?.email?.trim()?.lowercase().orEmpty()
        val effectiveUser = when {
            session != null && session.user.role != UserRole.GUEST && session.user.uid.isNotBlank() -> {
                if (fbUser != null && fbEmail.isNotBlank() && isPrimarySuperAdminEmail(fbEmail)) {
                    session.user.copy(
                        uid = fbUser.uid,
                        email = fbEmail,
                        displayName = session.user.displayName.ifBlank {
                            fbUser.displayName?.ifBlank { null } ?: fbEmail.substringBefore("@")
                        },
                        isEmailVerified = session.user.isEmailVerified || fbUser.isEmailVerified
                    )
                } else {
                    session.user
                }
            }
            fbUser != null -> UserAccount(
                uid = fbUser.uid,
                email = fbEmail,
                displayName = fbUser.displayName?.ifBlank { null } ?: fbEmail.substringBefore("@").ifBlank { "MoonAsk Admin" },
                role = if (isPrimarySuperAdminEmail(fbEmail)) UserRole.SUPER_ADMIN else UserRole.USER,
                authProvider = when {
                    fbUser.providerData.any { it.providerId == "google.com" } -> "GOOGLE"
                    fbUser.providerData.any { it.providerId == "phone" } -> "PHONE"
                    else -> "EMAIL"
                },
                isEmailVerified = fbUser.isEmailVerified
            )
            else -> return@withContext AdminAuthState.Unauthorized(
                reason = "Sign in with the Super Admin Email/Password account to continue.",
                requiresSignIn = true,
                isAccessDenied = false,
                statusStep = AdminVerificationStep.FAILED
            )
        }

        val providerLabel = authProviderLabelForUser(effectiveUser)
        if (!isPrimarySuperAdminEmail(effectiveUser.email)) {
            return@withContext AdminAuthState.Unauthorized(
                reason = "Access Denied (403): Admin console access is restricted exclusively to authorized Super Admin accounts.",
                requiresSignIn = false,
                email = effectiveUser.email,
                uid = effectiveUser.uid,
                statusStep = AdminVerificationStep.PERMISSION_DENIED,
                isPermissionDenied = true,
                isAccessDenied = true,
                authProviderLabel = providerLabel
            )
        }

        val fbVerifiedSuperAdmin = if (fbUser != null && isPrimarySuperAdminEmail(fbEmail)) {
            var claims = FirebaseAuthRepository.fetchIdTokenClaims(forceRefresh = forceServer, context = context)
            if (isStrictPrimaryAdminEmail(fbEmail) && !hasVerifiedAdminClaims(claims, fbEmail)) {
                runCatching {
                    com.example.data.firebase.FirebaseFunctionsClient.assignSuperAdminClaimOnLogin(context)
                }
                claims = FirebaseAuthRepository.fetchIdTokenClaims(forceRefresh = true, context = context)
            }
            val providerTrusted = fbUser.isEmailVerified ||
                fbUser.providerData.any { it.providerId == "password" || it.providerId == "google.com" }
            hasVerifiedAdminClaims(claims, fbEmail) || providerTrusted
        } else false

        val localVerifiedSuperAdmin = session != null &&
            (session.metadata.superAdminVerified || session.user.role == UserRole.SUPER_ADMIN)

        if (!localVerifiedSuperAdmin && !fbVerifiedSuperAdmin) {
            return@withContext AdminAuthState.Unauthorized(
                reason = "Sign in with the Super Admin password to open the Admin Console.",
                requiresSignIn = true,
                email = effectiveUser.email,
                uid = effectiveUser.uid,
                statusStep = AdminVerificationStep.FAILED,
                isPermissionDenied = false,
                isAccessDenied = false,
                authProviderLabel = providerLabel
            )
        }

        val verifiedUser = effectiveUser.copy(
            role = UserRole.SUPER_ADMIN,
            isEmailVerified = true
        )
        if (fbVerifiedSuperAdmin && !localVerifiedSuperAdmin) {
            AuthSecurityManager.saveEncryptedSession(context, verifiedUser, superAdminVerified = true)
        }

        val token = AdminBackendClient.getSessionToken(context)
        if (forceServer && token.isNotBlank() && AdminBackendClient.configuredBaseUrl().isNotBlank()) {
            when (val backendResult = AdminBackendClient.verifyAdminSession(token)) {
                is BackendAdminVerifyResult.Denied -> {
                    return@withContext AdminAuthState.Unauthorized(
                        reason = backendResult.reason,
                        requiresSignIn = false,
                        email = verifiedUser.email,
                        uid = verifiedUser.uid,
                        statusStep = AdminVerificationStep.PERMISSION_DENIED,
                        isPermissionDenied = true,
                        isAccessDenied = true,
                        authProviderLabel = providerLabel
                    )
                }
                is BackendAdminVerifyResult.Verified,
                is BackendAdminVerifyResult.Unavailable -> Unit
            }
        }

        val existingRecord = loadLocalAdmins().firstOrNull {
            it.uid == verifiedUser.uid || it.email.equals(verifiedUser.email, ignoreCase = true)
        }
        val normalizedEmail = verifiedUser.email.trim().lowercase()
        val activeRecord = (existingRecord ?: AdminRecord(
            id = verifiedUser.uid,
            uid = verifiedUser.uid,
            email = normalizedEmail,
            role = "SUPER_ADMIN",
            active = true,
            revoked = false,
            permissions = SUPER_ADMIN_PERMISSIONS,
            grantedBy = normalizedEmail,
            createdAtMs = System.currentTimeMillis(),
            updatedAtMs = System.currentTimeMillis()
        )).copy(
            id = verifiedUser.uid,
            uid = verifiedUser.uid,
            email = normalizedEmail
        )

        if (activeRecord.revoked || !activeRecord.active) {
            return@withContext evaluateAdminDocument(activeRecord, verifiedUser.uid, normalizedEmail)
        }

        val updatedAdmins = (listOf(activeRecord.copy(role = "SUPER_ADMIN", active = true, revoked = false)) +
            loadLocalAdmins().filter { it.uid != activeRecord.uid && !it.email.equals(normalizedEmail, ignoreCase = true) })
        saveLocalAdmins(updatedAdmins)

        if (fbVerifiedSuperAdmin && FirebaseStoreManager.isAvailable(context)) {
            runCatching {
                FirebaseStoreService.syncAdminDocument(
                    user = verifiedUser,
                    permissions = SUPER_ADMIN_PERMISSIONS,
                    grantedBy = normalizedEmail,
                    context = context
                )
            }
        }

        AdminAuthState.Authorized(
            record = activeRecord.copy(role = "SUPER_ADMIN", active = true, revoked = false),
            verificationSource = if (fbVerifiedSuperAdmin) "firebase_super_admin_session" else "encrypted_super_admin_session",
            authStep = AdminVerificationStep.GRANTED
        )
    }

    suspend fun verifyBackendAdminClaims(operation: String = "access_admin_dashboard"): AdminAuthState = withContext(Dispatchers.IO) {
        val localState = verifyAuthorization(forceServer = true)
        if (localState !is AdminAuthState.Authorized) {
            return@withContext localState
        }
        val email = localState.record.email.trim().lowercase()
        if (!isStrictPrimaryAdminEmail(email)) {
            return@withContext AdminAuthState.Unauthorized(
                reason = "Access Denied (403): /admin dashboard is strictly restricted to '$STRICT_PRIMARY_ADMIN_EMAIL'.",
                requiresSignIn = false,
                email = email,
                uid = localState.record.uid,
                statusStep = AdminVerificationStep.PERMISSION_DENIED,
                isPermissionDenied = true,
                isAccessDenied = true
            )
        }
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            val fnRes = com.example.data.firebase.FirebaseFunctionsClient.verifyAdminClaims(operation, context)
            if (fnRes.isFailure) {
                val msg = fnRes.exceptionOrNull()?.message.orEmpty()
                if (msg.contains("permission-denied", ignoreCase = true) ||
                    msg.contains("Restricted exclusively", ignoreCase = true) ||
                    msg.contains("provisioning", ignoreCase = true) ||
                    msg.contains("custom claims", ignoreCase = true)
                ) {
                    return@withContext AdminAuthState.Unauthorized(
                        reason = msg.ifBlank { "Backend claim verification failed for /admin." },
                        requiresSignIn = false,
                        email = email,
                        uid = localState.record.uid,
                        statusStep = AdminVerificationStep.PERMISSION_DENIED,
                        isPermissionDenied = true,
                        isAccessDenied = true
                    )
                }
            }
        }
        localState.copy(verificationSource = "backend_verifyAdminClaims")
    }

    fun observeAuthorization(): Flow<AdminAuthState> = flow {
        emit(AdminAuthState.Loading(AdminVerificationStep.CHECKING_AUTH))
        emit(verifyAuthorization(forceServer = false))
    }.flowOn(Dispatchers.IO)

    suspend fun grantOrUpdateAdmin(
        targetUid: String,
        targetEmail: String,
        role: String = "ADMIN",
        active: Boolean = true,
        permissions: List<String> = listOf("APPROVE_APPS", "MANAGE_REPORTS")
    ): Result<Unit> = withContext(Dispatchers.IO) {
        return@withContext try {
            val session = AuthSecurityManager.loadEncryptedSession(context)
            val caller = session?.user
            if (caller == null || !isPrimarySuperAdminEmail(caller.email)) {
                return@withContext Result.failure(SecurityException("Primary Super Admin session required."))
            }
            require(targetUid.isNotBlank() && targetEmail.isNotBlank()) {
                "Target UID and email are required."
            }
            val safeRole = role.trim().uppercase().takeIf { it in AUTHORIZED_ROLES } ?: "ADMIN"
            val now = System.currentTimeMillis()
            val updated = AdminRecord(
                id = targetUid.trim(),
                uid = targetUid.trim(),
                email = targetEmail.trim().lowercase(),
                role = safeRole,
                active = active,
                revoked = !active,
                permissions = permissions,
                grantedBy = caller.email,
                createdAtMs = now,
                updatedAtMs = now
            )
            val currentList = loadLocalAdmins().toMutableList()
            val idx = currentList.indexOfFirst { it.uid == updated.uid }
            if (idx >= 0) {
                currentList[idx] = updated.copy(createdAtMs = currentList[idx].createdAtMs.takeIf { it > 0L } ?: now)
            } else {
                currentList.add(updated)
            }
            saveLocalAdmins(currentList)
            if (com.example.data.firebase.FirebaseStoreManager.isAvailable(context)) {
                runCatching {
                    com.example.data.firebase.FirebaseStoreService.syncAdminDocument(
                        user = UserAccount(
                            uid = updated.uid,
                            email = updated.email,
                            displayName = updated.email.substringBefore("@"),
                            role = runCatching { UserRole.valueOf(safeRole) }.getOrDefault(UserRole.ADMIN),
                            isEmailVerified = true,
                            isBlocked = !active
                        ),
                        permissions = permissions,
                        grantedBy = caller.email,
                        context = context
                    )
                }
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "Failed updating admin record: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun listAdmins(): Result<List<AdminRecord>> = withContext(Dispatchers.IO) {
        return@withContext try {
            val list = loadLocalAdmins()
                .sortedByDescending { isPrimarySuperAdminEmail(it.email) }
            Result.success(list)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setAdminActiveStatus(
        targetUid: String,
        active: Boolean,
        targetEmail: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanUid = targetUid.trim()
        return@withContext try {
            val currentList = loadLocalAdmins().toMutableList()
            val idx = currentList.indexOfFirst { it.uid == cleanUid }
            val existingEmail = if (idx >= 0) currentList[idx].email else targetEmail.orEmpty()
            if (!active && isPrimarySuperAdminEmail(existingEmail)) {
                return@withContext Result.failure(SecurityException("Primary Super Admin account cannot be revoked."))
            }
            if (idx >= 0) {
                currentList[idx] = currentList[idx].copy(
                    active = active,
                    revoked = !active,
                    updatedAtMs = System.currentTimeMillis()
                )
                saveLocalAdmins(currentList)
            }
            if (!active && com.example.data.firebase.FirebaseStoreManager.isAvailable(context)) {
                runCatching {
                    com.example.data.firebase.FirebaseStoreService.revokeAdminDocument(cleanUid, context)
                }
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun loadLocalAdmins(): List<AdminRecord> {
        val file = File(context.filesDir, ADMIN_RECORDS_FILE)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val permsArr = obj.optJSONArray("permissions")
                val perms = if (permsArr != null) {
                    (0 until permsArr.length()).mapNotNull { j -> permsArr.optString(j).takeIf { it.isNotBlank() } }
                } else emptyList()
                AdminRecord(
                    id = obj.optString("id"),
                    uid = obj.optString("uid"),
                    email = obj.optString("email"),
                    role = obj.optString("role", "ADMIN"),
                    active = obj.optBoolean("active", false),
                    revoked = obj.optBoolean("revoked", false),
                    permissions = perms,
                    grantedBy = obj.optString("grantedBy"),
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L)
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveLocalAdmins(records: List<AdminRecord>) {
        val arr = JSONArray()
        records.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("uid", rec.uid)
                    put("email", rec.email)
                    put("role", rec.role)
                    put("active", rec.active)
                    put("revoked", rec.revoked)
                    put("permissions", JSONArray(rec.permissions))
                    put("grantedBy", rec.grantedBy)
                    put("createdAtMs", rec.createdAtMs)
                    put("updatedAtMs", rec.updatedAtMs)
                }
            )
        }
        File(context.filesDir, ADMIN_RECORDS_FILE).writeText(arr.toString())
    }
}
