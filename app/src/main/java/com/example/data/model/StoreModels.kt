package com.example.data.model

data class StoreApp(
    val id: String,
    val name: String,
    val packageName: String,
    val categoryId: String,
    val shortDescription: String,
    val fullDescription: String,
    val iconUrl: String,
    val screenshots: List<String>,
    val developerName: String,
    val developerUid: String,
    val developerEmail: String = "",
    val rating: Float = 4.5f,
    val reviewCount: Int = 120,
    val downloadCount: Int = 5400,
    val sizeMb: Float = 14.2f,
    val versionName: String = "1.0.0",
    val versionCode: Int = 1,
    val whatsNew: String = "Initial stable release on MoonAsk Store.",
    val minAndroidVersion: String = "Android 8.0 (API 26)",
    val targetAndroidVersion: String = "Android 14 (API 34)",
    val permissions: List<String> = listOf("INTERNET", "ACCESS_NETWORK_STATE"),
    val apkDownloadUrl: String = "",
    val sha256Checksum: String = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
    val isFeatured: Boolean = false,
    val isEditorChoice: Boolean = false,
    val publicationStatus: PublicationStatus = PublicationStatus.PUBLISHED,
    val rejectionReason: String = "",
    val privacyPolicyUrl: String = "https://moonask.store/privacy",
    val websiteUrl: String = "https://moonask.store",
    val supportEmail: String = "support@moonask.store",
    val submittedAt: Long = System.currentTimeMillis(),
    val isUserUploaded: Boolean = false,
    val localApkPath: String = "",
    val localApkUri: String = "",
    val isAdminSpecial: Boolean = false,
    val specialAccessPasscode: String = "",
    val storageBucketKey: String = "",
    val storageBucket: String = "apk-staging",
    val storagePath: String = "",
    val fileSizeBytes: Long = 0L,
    val currentReleaseId: String = "",
    val storageProvider: String = "MoonAsk Cloud Vault",
    val versionHistory: List<AppVersionEntry> = emptyList(),
    val apkFileName: String = "",
    val signingCertSha256: String = "",
    val signingSchemes: String = "",
    val publishedAt: Long = 0L,
    val latestPublishedVersionCode: Int = 0,
    val minSdk: Int = 24,
    val targetSdk: Int = 34,
    val supportedArchitectures: List<String> = emptyList(),
    val isSplitApkBundle: Boolean = false,
    val splitApkWarning: String = "",
    val isVisible: Boolean = true,
    val storageType: String = "",
    val isChunked: Boolean = false,
    val numChunks: Int = 0,
    val chunksCol: String = "",
    val isDemoCatalog: Boolean = false,
    val malwareScanStatus: String = "CLEAN",
    val malwareScanReport: String = "",
    val apkMetadataVerified: Boolean = true,
    val installStarted: Long = 0L,
    val installCompleted: Long = 0L,
    val uniqueInstallsCount: Long = 0L,
    val driveFileId: String = "",
    val driveOwnerEmail: String = ""
) {
    val appName: String
        get() = name

    val apkStoragePath: String
        get() = storagePath.ifBlank { storageBucketKey }

    val resolvedPublishedVersionCode: Int
        get() = if (publicationStatus != PublicationStatus.PUBLISHED) {
            0
        } else if (latestPublishedVersionCode > 0) {
            latestPublishedVersionCode
        } else {
            versionCode
        }
}

data class AppVersionEntry(
    val versionName: String,
    val versionCode: Int,
    val releaseNotes: String = "",
    val releaseDate: Long = System.currentTimeMillis(),
    val sizeMb: Float = 0f,
    val apkDownloadUrl: String = "",
    val sha256Checksum: String = "",
    val storageBucket: String = "",
    val storagePath: String = ""
)

enum class PublicationStatus {
    DRAFT,
    PENDING_REVIEW,
    CHANGES_REQUESTED,
    APPROVED,
    PUBLISHED,
    REJECTED,
    SUSPENDED
}

data class DeveloperProfile(
    val id: String,
    val userId: String,
    val developerName: String,
    val organizationName: String = "",
    val contactEmail: String,
    val contactPhone: String = "",
    val websiteUrl: String = "",
    val privacyPolicyUrl: String = "",
    val bio: String = "",
    val isVerified: Boolean = false,
    val maxApkSizeBytes: Long = Long.MAX_VALUE, // Unlimited
    val maxStorageQuotaBytes: Long = Long.MAX_VALUE, // Unlimited
    val usedStorageBytes: Long = 0L,
    val totalApps: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class AppRelease(
    val id: String,
    val appId: String,
    val developerId: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String = "",
    val storageBucket: String = "moonask-vault",
    val storagePath: String = "",
    val apkStoragePath: String = storagePath,
    val fileSizeBytes: Long = 0L,
    val apkFileSize: Long = fileSizeBytes,
    val sizeMb: Float = 0f,
    val sha256: String = "",
    val apkSha256: String = sha256,
    val minSdk: Int = 24,
    val targetSdk: Int = 36,
    val permissions: List<String> = listOf("INTERNET", "ACCESS_NETWORK_STATE"),
    val releaseNotes: String = "",
    val status: PublicationStatus = PublicationStatus.PENDING_REVIEW,
    val rejectionReason: String = "",
    val isMandatory: Boolean = false,
    val reviewedBy: String = "",
    val submittedAt: Long = System.currentTimeMillis(),
    val publishedAt: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
    val apkFileName: String = "",
    val signingCertSha256: String = "",
    val signingCertificateSha256: String = signingCertSha256,
    val signingSchemes: String = "",
    val localApkUri: String = "",
    val appName: String = "",
    val supportedArchitectures: List<String> = emptyList(),
    val isSplitApkBundle: Boolean = false,
    val splitApkWarning: String = "",
    val storageType: String = "",
    val isChunked: Boolean = false,
    val numChunks: Int = 0,
    val chunksCol: String = "",
    val malwareScanStatus: String = "UNSCANNED",
    val malwareScanReport: String = "",
    val apkMetadataVerified: Boolean = false,
    val driveFileId: String = "",
    val driveOwnerEmail: String = ""
) {
    val downloadUrl: String
        get() = apkUrl

    val resolvedStoragePath: String
        get() = apkStoragePath.ifBlank { storagePath }

    val resolvedFileSizeBytes: Long
        get() = if (apkFileSize > 0L) apkFileSize else fileSizeBytes

    val resolvedSha256: String
        get() = apkSha256.ifBlank { sha256 }

    val resolvedSigningCertSha256: String
        get() = signingCertificateSha256.ifBlank { signingCertSha256 }
}

data class PackageAvailabilityResult(
    val isAvailable: Boolean,
    val existingAppId: String = "",
    val existingAppName: String = "",
    val isOwnedByCurrentUser: Boolean = false,
    val reason: String = ""
)

data class DeviceCompatibilityResult(
    val isCompatible: Boolean,
    val reasons: List<String> = emptyList(),
    val deviceApiLevel: Int = 0,
    val deviceAbis: List<String> = emptyList()
)

data class AppScreenshot(
    val id: String,
    val appId: String,
    val storageBucket: String = "moonask-vault",
    val storagePath: String = "",
    val imageUrl: String,
    val sortOrder: Int = 0
)

data class DownloadRecord(
    val id: String,
    val appId: String,
    val releaseId: String = "",
    val userId: String = "",
    val packageName: String = "",
    val versionCode: Int = 1,
    val deviceModel: String = "",
    val status: String = "COMPLETED",
    val downloadedAt: Long = System.currentTimeMillis(),
    val appName: String = "",
    val versionName: String = "",
    val iconUrl: String = "",
    val fileSizeBytes: Long = 0L,
    val sha256: String = "",
    val signingCertSha256: String = "",
    val signatureVerified: Boolean = false,
    val localApkPath: String = "",
    val syncPending: Boolean = false
)

data class InstallationRecord(
    val id: String,
    val userId: String,
    val appId: String,
    val releaseId: String = "",
    val packageName: String,
    val installedVersionCode: Int,
    val installedVersionName: String,
    val deviceId: String = "android_default",
    val status: String = "INSTALLED",
    val installedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val appName: String = "",
    val iconUrl: String = "",
    val signingCertSha256: String = "",
    val latestStoreVersionCode: Int = 0,
    val latestStoreVersionName: String = "",
    val syncPending: Boolean = false
)

data class AdminAction(
    val id: String,
    val adminId: String,
    val adminEmail: String,
    val actionType: String,
    val targetType: String,
    val targetId: String,
    val previousStatus: String = "",
    val newStatus: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class AppCategory(
    val id: String,
    val name: String,
    val iconName: String,
    val description: String,
    val appCount: Int = 0
)

data class AppReview(
    val id: String,
    val appId: String,
    val userId: String,
    val authorName: String,
    val rating: Int,
    val comment: String,
    val date: String,
    val createdAt: Long = System.currentTimeMillis(),
    val authorReputationPoints: Int = 0,
    val isAuthorTrustedReviewer: Boolean = false,
    val helpfulCount: Int = 0,
    val upvotedByCurrentUser: Boolean = false,
    val upvoterUids: List<String> = emptyList()
)

data class UserChannel(
    val id: String,
    val ownerUid: String,
    val channelName: String,
    val handle: String,
    val description: String = "",
    val age: Int = 18,
    val email: String = "",
    val mobileNumber: String = "",
    val avatarUrl: String = "",
    val bannerUrl: String = "",
    val subscribersCount: Int = 0,
    val videosCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

data class AppReel(
    val id: String = "",
    val creatorUid: String = "",
    val creatorName: String = "",
    val creatorAvatar: String = "",
    val title: String = "",
    val description: String = "",
    val videoUrl: String = "",
    val thumbnailUrl: String = "",
    val linkedAppId: String = "",
    val linkedAppName: String = "",
    val likesCount: Int = 0,
    val isLiked: Boolean = false,
    val channelId: String = "",
    val channelName: String = "",
    val viewsCount: Int = 0,
    val uploadedAt: Long = System.currentTimeMillis(),
    val likedByUids: List<String> = emptyList(),
    val durationSec: Int = 30,
    val aspectRatio: String = "9:16",
    val status: String = "PUBLISHED",
    val isFeatured: Boolean = false
)

data class ReelComment(
    val id: String = "",
    val reelId: String = "",
    val authorUid: String = "",
    val authorName: String = "",
    val text: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

enum class UserRole {
    GUEST,
    USER,
    DEVELOPER,
    ADMIN,
    SUB_SUPER_ADMIN,
    SUPER_ADMIN
}

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class UserAccount(
    val uid: String,
    val firstName: String = "",
    val username: String = "",
    val mobileNumber: String = "",
    val age: Int = 18,
    val email: String,
    val displayName: String,
    val role: UserRole,
    val phoneNumber: String = "",
    val photoUrl: String = "",
    val password: String = "",
    val passwordHash: String = "",
    val authProvider: String = "EMAIL",
    val isPhoneVerified: Boolean = false,
    val isEmailVerified: Boolean = false,
    val isBlocked: Boolean = false,
    val hasFreeUpload: Boolean = true,
    val registeredAt: Long = System.currentTimeMillis(),
    val reputationPoints: Int = 0,
    val isTrustedReviewer: Boolean = false
) {
    val isTrueSuperAdmin: Boolean
        get() = role == UserRole.SUPER_ADMIN &&
                com.example.data.auth.AuthSecurityManager.isSuperAdminEmail(email)

    val isAnyAdmin: Boolean
        get() = isTrueSuperAdmin ||
            role == UserRole.SUPER_ADMIN ||
            role == UserRole.SUB_SUPER_ADMIN ||
            role == UserRole.ADMIN
}

data class AdminDashboardMetrics(
    val totalUsers: Int = 0,
    val totalDevelopers: Int = 0,
    val totalUploadedApks: Int = 0,
    val pendingApprovals: Int = 0,
    val publishedApps: Int = 0,
    val rejectedApps: Int = 0,
    val totalDownloads: Long = 0L
)

data class DailyTrendPoint(
    val dayLabel: String,
    val dateFormatted: String,
    val installs: Int,
    val earningsUsd: Double,
    val activeUsers: Int
)

enum class SelfUpdateStatus(val label: String) {
    DRAFT("Draft"),
    UPLOADING("Uploading"),
    UPLOADED("Uploaded"),
    VERIFIED("Verified"),
    PUBLISHED("Published"),
    FAILED("Failed"),
    SUPERSEDED("Superseded");

    companion object {
        fun fromRaw(raw: String?): SelfUpdateStatus {
            val norm = raw.orEmpty().trim().lowercase()
            return values().firstOrNull {
                it.label.lowercase() == norm || it.name.lowercase() == norm
            } ?: DRAFT
        }
    }
}

data class StoreSelfUpdate(
    val currentVersionCode: Int = 1,
    val currentVersionName: String = "1.0",
    val latestVersionCode: Int = 0,
    val latestVersionName: String = "",
    val apkDownloadUrl: String = "",
    val apkStoragePath: String = "",
    val apkSha256: String = "",
    val releaseNotes: String = "",
    val status: String = "",
    val createdAt: Long = 0L,
    val publishedAt: Long = 0L,
    val createdBy: String = "",
    val autoUpdateEnabled: Boolean = false,
    val lastCheckedTimestamp: Long = System.currentTimeMillis(),
    val isMandatory: Boolean = false,
    val minSupportedVersionCode: Int = 1,
    val isBroken: Boolean = false,
    val brokenReason: String = "",
    val packageName: String = "com.moonask.store",
    val apkFileName: String = "MoonAsk_Store.apk",
    val apkFileSize: Long = 0L,
    val signingCertificateSha256: String = ""
) {
    val isUpdateAvailable: Boolean
        get() = status.equals("published", ignoreCase = true) &&
                latestVersionCode > currentVersionCode

    fun requiresForceUpdate(installedCode: Int = currentVersionCode): Boolean =
        isUpdateAvailable && (isMandatory || installedCode < minSupportedVersionCode)

    val hasVerifiedApkSource: Boolean
        get() = apkStoragePath.isNotBlank() || apkDownloadUrl.isNotBlank()

    val statusEnum: SelfUpdateStatus
        get() = SelfUpdateStatus.fromRaw(status)
}

data class StoreReleaseHistoryEntry(
    val releaseId: String = "",
    val packageName: String = "com.moonask.store",
    val versionName: String = "",
    val versionCode: Int = 0,
    val apkStoragePath: String = "",
    val apkFileName: String = "MoonAsk_Store.apk",
    val apkFileSize: Long = 0L,
    val apkDownloadUrl: String = "",
    val apkSha256: String = "",
    val signingCertificateSha256: String = "",
    val releaseNotes: String = "",
    val status: SelfUpdateStatus = SelfUpdateStatus.DRAFT,
    val isMandatory: Boolean = false,
    val minSupportedVersionCode: Int = 1,
    val isBroken: Boolean = false,
    val brokenReason: String = "",
    val publishedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val createdBy: String = "",
    val errorMessage: String = ""
)

data class DeviceVersionReport(
    val deviceKey: String = "",
    val installedVersionCode: Int = 1,
    val installedVersionName: String = "1.0",
    val androidApiLevel: Int = 0,
    val updatedAt: Long = 0L
)

data class StoreUpdateStats(
    val totalReportingDevices: Int = 0,
    val onLatestCount: Int = 0,
    val outdatedCount: Int = 0,
    val versionBreakdown: Map<String, Int> = emptyMap()
)

sealed interface SelfUpdateTransferState {
    data object Idle : SelfUpdateTransferState
    data object Checking : SelfUpdateTransferState
    data class Downloading(
        val targetVersionName: String,
        val targetVersionCode: Int,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : SelfUpdateTransferState
    data class Verifying(
        val targetVersionName: String,
        val targetVersionCode: Int
    ) : SelfUpdateTransferState
    data class ReadyToInstall(
        val targetVersionName: String,
        val targetVersionCode: Int,
        val apkFilePath: String,
        val contentUriString: String
    ) : SelfUpdateTransferState
    data class Installing(
        val targetVersionName: String,
        val targetVersionCode: Int
    ) : SelfUpdateTransferState
    data class PendingUserAction(
        val targetVersionName: String,
        val targetVersionCode: Int
    ) : SelfUpdateTransferState
    data class UpToDate(
        val installedVersionName: String,
        val installedVersionCode: Int
    ) : SelfUpdateTransferState
    data class Error(
        val message: String,
        val targetVersionCode: Int = 0
    ) : SelfUpdateTransferState
}

data class AppReport(
    val id: String,
    val appId: String,
    val appName: String,
    val reporterUid: String,
    val reason: String,
    val description: String,
    val status: String = "PENDING",
    val date: Long = System.currentTimeMillis()
)

data class ErrorLogEntry(
    val id: String = "",
    val type: String = "download", // download | install | update | upload | auth | permission | appcheck | crash
    val httpStatus: Int = 0,
    val storagePath: String = "",
    val versionCode: Int = 0,
    val deviceInfo: String = "",
    val appVersion: String = "",
    val userId: String = "",
    val message: String = "",
    val time: Long = System.currentTimeMillis(),
    val resolved: Boolean = false
)

data class AiAgentConfigSummary(
    val provider: String = "Gemini",
    val model: String = "gemini-2.5-flash",
    val maskedApiKey: String = "",
    val hasApiKey: Boolean = false,
    val autoModeEnabled: Boolean = false,
    val requestsToday: Int = 0,
    val dailyRequestLimit: Int = 100,
    val tokensUsedToday: Int = 0,
    val estimatedCostUsd: Double = 0.0,
    val updatedAt: Long = 0L,
    val updatedBy: String = ""
)

data class AiFixPlanItem(
    val id: String = "",
    val problem: String = "",
    val rootCause: String = "",
    val affectedUsersCount: Int = 0,
    val severity: String = "MEDIUM", // LOW | MEDIUM | HIGH | CRITICAL
    val actionTool: String = "",
    val actionParams: Map<String, String> = emptyMap(),
    val resultSummary: String = "",
    val requiresConfirmation: Boolean = true,
    val applied: Boolean = false
)

data class AgentAuditEntry(
    val id: String = "",
    val who: String = "",
    val what: String = "",
    val toolName: String = "",
    val beforeState: String = "",
    val afterState: String = "",
    val time: Long = System.currentTimeMillis(),
    val reversible: Boolean = false,
    val undone: Boolean = false
)

data class PendingCodeFixPrompt(
    val id: String = "",
    val adminRequest: String = "",
    val problem: String = "",
    val expectedBehavior: String = "",
    val affectedFiles: List<String> = emptyList(),
    val testSteps: List<String> = emptyList(),
    val copyablePrompt: String = "",
    val status: String = "NEEDS_CODE_UPDATE",
    val createdAt: Long = System.currentTimeMillis()
)

data class RemoteStoreConfig(
    val homeBannerText: String = "",
    val homeBannerEnabled: Boolean = false,
    val maintenanceMode: Boolean = false,
    val featuredAppId: String = "",
    val accentColorHex: String = "#00E5FF",
    val updatedAt: Long = 0L
)
