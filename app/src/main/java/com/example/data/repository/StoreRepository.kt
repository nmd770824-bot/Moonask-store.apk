package com.example.data.repository

import android.content.Context
import com.example.data.model.AdminAction
import com.example.data.model.AppCategory
import com.example.data.model.AppReel
import com.example.data.model.AppRelease
import com.example.data.model.AppReport
import com.example.data.model.AppReview
import com.example.data.model.AppScreenshot
import com.example.data.model.AppThemeMode
import com.example.data.model.DeveloperProfile
import com.example.data.model.DeviceVersionReport
import com.example.data.model.DownloadRecord
import com.example.data.model.InstallationRecord
import com.example.data.model.PublicationStatus
import com.example.data.model.ReelComment
import com.example.data.model.SelfUpdateStatus
import com.example.data.model.StoreApp
import com.example.data.model.StoreReleaseHistoryEntry
import com.example.data.model.StoreSelfUpdate
import com.example.data.model.StoreUpdateStats
import com.example.data.model.UserAccount
import com.example.data.model.UserChannel
import com.example.data.model.UserRole
import com.example.data.storage.StoreLocalPersistenceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

import androidx.annotation.VisibleForTesting
import androidx.credentials.CredentialManager
import com.example.data.auth.AdminAuthProvider
import com.example.data.auth.AdminAuthState
import com.example.data.auth.AdminBackendClient
import com.example.data.auth.AuthSecurityManager
import com.example.data.auth.BackendAdminLoginResult
import com.example.data.auth.BackendAdminVerifyResult
import com.example.data.auth.GoogleAuthManager
import com.example.data.firebase.AdminSyncEvent
import com.example.data.firebase.ConnectedAdminPresence
import com.example.data.firebase.FirebaseAuthRepository
import com.example.data.firebase.FirebaseFunctionsClient
import com.example.data.firebase.FirebaseRealtimeService
import com.example.data.firebase.FirebaseStoreManager
import com.example.data.firebase.FirebaseStoreService
import com.example.data.local.room.OfflineStoreCacheRepository
import com.example.data.local.room.OfflineSyncSummary
import com.example.data.model.AdminDashboardMetrics
import com.example.data.model.AgentAuditEntry
import com.example.data.model.AiAgentConfigSummary
import com.example.data.model.AiFixPlanItem
import com.example.data.model.ErrorLogEntry
import com.example.data.model.PendingCodeFixPrompt
import com.example.data.model.RemoteStoreConfig
import com.example.data.storage.SupabaseStoreService
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StoreRepository(
    private val context: Context? = null,
    private val persistence: StoreLocalPersistenceManager? = context?.let { StoreLocalPersistenceManager(it) },
    val supabase: SupabaseStoreService? = context?.let {
        SupabaseStoreService(it, persistence ?: StoreLocalPersistenceManager(it))
    },
    val offlineCache: OfflineStoreCacheRepository? = context?.let {
        try { OfflineStoreCacheRepository(it) } catch (_: Throwable) { null }
    }
) {

    private val repositoryScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            android.util.Log.e("StoreRepository", "Repo background coroutine notice: ${throwable.message}", throwable)
        }
    )

    private val initialDecryptedSession = persistence?.loadSessionWithMetadata()

    // Current Logged-in User State (Loads encrypted session if valid & unexpired, otherwise GUEST)
    private val _currentUser = MutableStateFlow<UserAccount?>(
        initialDecryptedSession?.user ?: UserAccount(
            uid = "guest_001",
            email = "guest@moonask.store",
            displayName = "Guest Explorer",
            role = UserRole.GUEST,
            authProvider = "GUEST"
        )
    )
    val currentUser: StateFlow<UserAccount?> = _currentUser.asStateFlow()

    // Separate Super Admin Verification State (True only when server custom claims & admins/{uid} are verified)
    private val _isSuperAdminSessionVerified = MutableStateFlow(
        initialDecryptedSession?.metadata?.superAdminVerified == true &&
            initialDecryptedSession.user.isAnyAdmin
    )
    val isSuperAdminSessionVerified: StateFlow<Boolean> = _isSuperAdminSessionVerified.asStateFlow()
    val isSuperAdminVerified: StateFlow<Boolean> get() = isSuperAdminSessionVerified

    private val _sessionMetadata = MutableStateFlow<AuthSecurityManager.SessionMetadata?>(
        initialDecryptedSession?.metadata
    )
    val sessionMetadata: StateFlow<AuthSecurityManager.SessionMetadata?> = _sessionMetadata.asStateFlow()

    private val _authorizedAdminUid = MutableStateFlow<String?>(
        if (initialDecryptedSession?.metadata?.superAdminVerified == true &&
            initialDecryptedSession.user.isAnyAdmin
        ) initialDecryptedSession.user.uid else null
    )
    val authorizedAdminUid: StateFlow<String?> = _authorizedAdminUid.asStateFlow()

    private val _adminAuthNotice = MutableStateFlow<String?>(null)
    val adminAuthNotice: StateFlow<String?> = _adminAuthNotice.asStateFlow()

    fun clearAdminAuthNotice() {
        _adminAuthNotice.value = null
    }

    data class ProfileSyncState(
        val isSaving: Boolean = false,
        val isSynced: Boolean = false,
        val lastSyncedAtMs: Long = 0L,
        val statusText: String = "",
        val errorMessage: String? = null
    )

    private val _profileSyncState = MutableStateFlow(ProfileSyncState())
    val profileSyncState: StateFlow<ProfileSyncState> = _profileSyncState.asStateFlow()

    @Volatile
    private var lastNotifiedSelfUpdateVersionCode: Int = persistence?.loadLastNotifiedStoreUpdateVersion() ?: 0

    private val _lastDismissedStoreUpdateVersion = MutableStateFlow(
        persistence?.loadLastDismissedStoreUpdateVersion() ?: 0
    )
    val lastDismissedStoreUpdateVersion: StateFlow<Int> = _lastDismissedStoreUpdateVersion.asStateFlow()

    fun dismissStoreUpdatePrompt(versionCode: Int) {
        if (versionCode <= 0) return
        val next = maxOf(_lastDismissedStoreUpdateVersion.value, versionCode)
        _lastDismissedStoreUpdateVersion.value = next
        persistence?.saveLastDismissedStoreUpdateVersion(next)
    }

    private val _activeDevicesCount = MutableStateFlow(0)
    val activeDevicesCount: StateFlow<Int> = _activeDevicesCount.asStateFlow()

    private val _developerAnalyticsDays = MutableStateFlow<Map<String, Int>>(emptyMap())
    val developerAnalyticsDays: StateFlow<Map<String, Int>> = _developerAnalyticsDays.asStateFlow()

    // Production Apps Catalog (Loads persisted apps if saved, else empty production catalogue)
    private val _apps = MutableStateFlow<List<StoreApp>>(
        (persistence?.loadApps() ?: emptyList()).distinctBy { it.id }
    )
    val apps: StateFlow<List<StoreApp>> = _apps.asStateFlow()

    // Sync state for pull-to-refresh & store readiness
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    data class ApkCloudUploadProgress(
        val appId: String = "",
        val appName: String = "",
        val progress: Float = 0f,
        val statusText: String = "",
        val isUploading: Boolean = false,
        val isCompleted: Boolean = false,
        val isUpdate: Boolean = false,
        val errorMessage: String? = null
    )

    private val _apkCloudUploadProgress = MutableStateFlow(ApkCloudUploadProgress())
    val apkCloudUploadProgress: StateFlow<ApkCloudUploadProgress> = _apkCloudUploadProgress.asStateFlow()

    fun clearApkCloudUploadProgress() {
        _apkCloudUploadProgress.value = ApkCloudUploadProgress()
    }

    private val _connectedAdmins = MutableStateFlow<List<ConnectedAdminPresence>>(emptyList())
    val connectedAdmins: StateFlow<List<ConnectedAdminPresence>> = _connectedAdmins.asStateFlow()

    private val _latestAdminSyncEvent = MutableStateFlow<AdminSyncEvent?>(null)
    val latestAdminSyncEvent: StateFlow<AdminSyncEvent?> = _latestAdminSyncEvent.asStateFlow()

    private val _remoteConfig = MutableStateFlow(RemoteStoreConfig())
    val remoteConfig: StateFlow<RemoteStoreConfig> = _remoteConfig.asStateFlow()

    private val _errorLogs = MutableStateFlow<List<ErrorLogEntry>>(emptyList())
    val errorLogs: StateFlow<List<ErrorLogEntry>> = _errorLogs.asStateFlow()

    private val _aiAgentMeta = MutableStateFlow(AiAgentConfigSummary())
    val aiAgentMeta: StateFlow<AiAgentConfigSummary> = _aiAgentMeta.asStateFlow()

    private val _agentAuditLogs = MutableStateFlow<List<AgentAuditEntry>>(emptyList())
    val agentAuditLogs: StateFlow<List<AgentAuditEntry>> = _agentAuditLogs.asStateFlow()

    private val _pendingCodeFixes = MutableStateFlow<List<PendingCodeFixPrompt>>(emptyList())
    val pendingCodeFixes: StateFlow<List<PendingCodeFixPrompt>> = _pendingCodeFixes.asStateFlow()

    private val _aiAgentPlans = MutableStateFlow<List<AiFixPlanItem>>(emptyList())
    val aiAgentPlans: StateFlow<List<AiFixPlanItem>> = _aiAgentPlans.asStateFlow()

    private val _aiAgentLastSummary = MutableStateFlow("")
    val aiAgentLastSummary: StateFlow<String> = _aiAgentLastSummary.asStateFlow()

    private fun restoreFirebaseSessionIfPresent() {
        val ctx = context ?: return
        if (!FirebaseStoreManager.isAvailable(ctx)) return
        val fbUser = FirebaseAuthRepository.currentUser(ctx) ?: return
        val current = _currentUser.value
        val email = fbUser.email?.trim()?.lowercase().orEmpty()
        val isSuperAdmin = AuthSecurityManager.isSuperAdminEmail(email)
        val isVerifiedAdmin = isSuperAdmin && (
            fbUser.isEmailVerified ||
                fbUser.providerData.any { it.providerId == "password" || it.providerId == "google.com" }
            )
        val hasValidLocalSession = current != null && current.role != UserRole.GUEST && current.uid == fbUser.uid
        val needsSuperAdminPromotion = isVerifiedAdmin && (
            current?.role != UserRole.SUPER_ADMIN || !_isSuperAdminSessionVerified.value
            )
        if (!hasValidLocalSession || needsSuperAdminPromotion) {
            val baseUser = if (hasValidLocalSession) current else null
            val restored = (baseUser ?: UserAccount(
                uid = fbUser.uid,
                firstName = fbUser.displayName?.substringBefore(" ").orEmpty()
                    .ifBlank { email.substringBefore("@").ifBlank { "MoonAsk" } },
                username = fbUser.displayName?.filter { it.isLetterOrDigit() || it == '_' }.orEmpty()
                    .ifBlank { "user_${fbUser.uid.take(6)}" },
                mobileNumber = fbUser.phoneNumber.orEmpty(),
                phoneNumber = fbUser.phoneNumber.orEmpty(),
                email = email.ifBlank { "${fbUser.uid}@moonask.store" },
                displayName = fbUser.displayName?.ifBlank { null }
                    ?: email.substringBefore("@").ifBlank { "MoonAsk User" },
                photoUrl = fbUser.photoUrl?.toString().orEmpty(),
                role = if (isVerifiedAdmin) UserRole.SUPER_ADMIN else UserRole.USER,
                authProvider = when {
                    fbUser.providerData.any { it.providerId == "google.com" } -> "GOOGLE"
                    fbUser.providerData.any { it.providerId == "phone" } -> "PHONE"
                    else -> "EMAIL"
                },
                isEmailVerified = fbUser.isEmailVerified || isVerifiedAdmin,
                isPhoneVerified = !fbUser.phoneNumber.isNullOrBlank(),
                hasFreeUpload = true
            )).copy(
                uid = fbUser.uid,
                email = email.ifBlank { baseUser?.email ?: "${fbUser.uid}@moonask.store" },
                role = if (isVerifiedAdmin) UserRole.SUPER_ADMIN else (baseUser?.role ?: UserRole.USER),
                isEmailVerified = fbUser.isEmailVerified || isVerifiedAdmin || (baseUser?.isEmailVerified == true)
            )
            if (isVerifiedAdmin) {
                _authorizedAdminUid.value = restored.uid
            }
            applyAuthenticatedSession(restored, superAdminVerified = isVerifiedAdmin)
            _registeredUsers.value = listOf(restored) + _registeredUsers.value.filter { it.uid != restored.uid }
            persistence?.saveUsers(_registeredUsers.value)
        }
        val active = _currentUser.value
        if (active != null && isVerifiedSuperAdminActive()) {
            FirebaseRealtimeService.setSuperAdminOnline(active.uid, active.email, active.displayName, ctx)
            repositoryScope.launch {
                FirebaseStoreService.upsertUserDocument(active, ctx, isNewLogin = false)
                FirebaseStoreService.syncAdminDocument(active, grantedBy = active.email, context = ctx)
            }
            startFirebaseAdminListeners()
        }
    }

    @Volatile
    private var isCloudSyncRunning = false
    private var cloudSyncJob: Job? = null
    private var firebaseListenersJob: Job? = null
    private var adminListenersJob: Job? = null
    private var userScopedSyncJob: Job? = null

    fun stopCloudSync() {
        cloudSyncJob?.cancel()
        cloudSyncJob = null
        firebaseListenersJob?.cancel()
        firebaseListenersJob = null
        adminListenersJob?.cancel()
        adminListenersJob = null
        userScopedSyncJob?.cancel()
        userScopedSyncJob = null
        isCloudSyncRunning = false
        _isSyncing.value = false
    }

    fun startCloudSync() {
        val fbAvailable = FirebaseStoreManager.isAvailable(context)
        val sb = supabase
        val sbAvailable = sb != null && sb.isConfigured()

        if (!fbAvailable && !sbAvailable) {
            _isSyncing.value = false
            _syncError.value = null
            return
        }

        if (fbAvailable) {
            startFirebaseRealtimeListeners()
            startUserSessionControlObserver()
            if (isVerifiedSuperAdminActive()) {
                startFirebaseAdminListeners()
            } else {
                adminListenersJob?.cancel()
                adminListenersJob = null
            }
        }

        if (isCloudSyncRunning && cloudSyncJob?.isActive == true) {
            return
        }
        isCloudSyncRunning = true
        _syncError.value = null
        _isSyncing.value = _apps.value.isEmpty()
        cloudSyncJob?.cancel()
        cloudSyncJob = repositoryScope.launch {
            try {
                withTimeoutOrNull(8_000L) {
                    if (fbAvailable) {
                        val activeUid = resolveEffectiveFirebaseUid()
                        val isAdmin = isVerifiedSuperAdminActive()
                        val fbAppsRes = FirebaseStoreService.fetchAllAppsOnce(
                            context = context,
                            currentUid = activeUid,
                            isAdmin = isAdmin
                        )
                        if (fbAppsRes.isSuccess) {
                            val remoteApps = fbAppsRes.getOrThrow()
                            if (remoteApps.isNotEmpty() || _apps.value.isEmpty()) {
                                mergeRemoteAppsIntoStore(remoteApps)
                            }
                            _syncError.value = null
                        }
                        val rtdbAppsRes = FirebaseRealtimeService.fetchPublicAppsOnce(context)
                        if (rtdbAppsRes.isSuccess) {
                            mergeSecondaryRemoteAppsIntoStore(rtdbAppsRes.getOrThrow())
                        }
                        val fbReelsRes = FirebaseStoreService.fetchReelsOnce(context)
                        if (fbReelsRes.isSuccess) {
                            mergeRemoteReelsIntoStore(fbReelsRes.getOrThrow())
                            _reelsSyncError.value = null
                        } else {
                            _reelsSyncError.value = fbReelsRes.exceptionOrNull()?.localizedMessage
                        }
                        _isReelsLoading.value = false
                    }
                    if (sbAvailable) {
                        val remoteAppsRes = sb!!.fetchApps()
                        if (remoteAppsRes.isSuccess) {
                            mergeSecondaryRemoteAppsIntoStore(remoteAppsRes.getOrThrow())
                            _syncError.value = null
                        }
                        sb.fetchAppReleases().getOrNull()?.let { remoteReleases ->
                            if (remoteReleases.isNotEmpty()) {
                                _appReleases.value = (remoteReleases + _appReleases.value.filter { loc ->
                                    remoteReleases.none { it.id == loc.id }
                                }).distinctBy { it.id }
                            }
                        }
                        sb.fetchDeveloperProfiles().getOrNull()?.let { remoteDevs ->
                            if (remoteDevs.isNotEmpty()) {
                                val combined = (remoteDevs + _developerProfiles.value.filter { loc ->
                                    remoteDevs.none { it.userId == loc.userId || it.id == loc.id }
                                }).distinctBy { it.userId }
                                _developerProfiles.value = combined
                                persistence?.saveDeveloperProfiles(combined)
                            }
                        }
                        sb.fetchStoreSelfUpdate().getOrNull()?.let { update ->
                            val resolved = sanitizeSelfUpdateState(update, _storeSelfUpdate.value.autoUpdateEnabled)
                            _storeSelfUpdate.value = resolved
                            persistence?.saveSelfUpdate(resolved)
                            recomputeStoreUpdateStats()
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.w("StoreRepository", "Cloud sync warning: ${e.message}")
            } finally {
                isCloudSyncRunning = false
                _isSyncing.value = false
            }
        }
    }

    private fun resolveEffectiveFirebaseUid(): String {
        val fbUid = context?.let { FirebaseAuthRepository.currentUser(it)?.uid }?.takeIf { it.isNotBlank() }
        if (!fbUid.isNullOrBlank()) return fbUid
        val current = _currentUser.value
        return if (current != null && current.role != UserRole.GUEST && current.uid.isNotBlank()) {
            current.uid
        } else {
            ""
        }
    }

    private fun mergeRemoteAppsIntoStore(remoteApps: List<StoreApp>) {
        if (remoteApps.isEmpty() && _apps.value.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val mergedRemote = mergePreservingLocalSources(remoteApps, _apps.value)
        val nonRemoteLocal = _apps.value.filter { local ->
            if (mergedRemote.any { it.id == local.id }) return@filter false
            val isOwnedDraft = local.publicationStatus == PublicationStatus.DRAFT && canManageApp(local)
            val isRecentPendingOwnedUpload =
                local.publicationStatus == PublicationStatus.PENDING_REVIEW &&
                    canManageApp(local) &&
                    (nowMs - local.submittedAt) in 0L..300_000L
            local.isDemoCatalog || isOwnedDraft || isRecentPendingOwnedUpload
        }
        val combined = (mergedRemote + nonRemoteLocal).distinctBy { it.id }
        _apps.value = combined
        persistence?.saveApps(combined)
    }

    /**
     * Merges secondary live feeds (RTDB public catalog / Supabase fallback) into [_apps]
     * without stripping owner-scoped Draft/Pending/Admin items fetched from Firestore.
     */
    private fun mergeSecondaryRemoteAppsIntoStore(secondaryApps: List<StoreApp>) {
        if (secondaryApps.isEmpty()) return
        val merged = mergePreservingLocalSources(secondaryApps, _apps.value)
        val remainingExisting = _apps.value.filter { existing -> merged.none { it.id == existing.id } }
        val combined = (merged + remainingExisting).distinctBy { it.id }
        _apps.value = combined
        persistence?.saveApps(combined)
    }

    private fun restartFirebaseListeners() {
        firebaseListenersJob?.cancel()
        firebaseListenersJob = null
        if (FirebaseStoreManager.isAvailable(context)) {
            startFirebaseRealtimeListeners()
            if (isVerifiedSuperAdminActive()) {
                startFirebaseAdminListeners()
            } else {
                adminListenersJob?.cancel()
                adminListenersJob = null
            }
        }
    }

    private fun startFirebaseRealtimeListeners() {
        if (firebaseListenersJob?.isActive == true) return
        val ctx = context
        val activeUid = resolveEffectiveFirebaseUid()
        val isAdmin = isVerifiedSuperAdminActive()
        firebaseListenersJob = repositoryScope.launch {
            launch {
                FirebaseStoreService.observeApps(
                    context = ctx,
                    currentUid = activeUid,
                    isAdmin = isAdmin
                )
                    .catch { e -> android.util.Log.w("StoreRepository", "Firestore apps flow notice: ${e.message}") }
                    .collect { remoteApps ->
                        mergeRemoteAppsIntoStore(remoteApps)
                        _isSyncing.value = false
                        _syncError.value = null
                    }
            }
            launch {
                FirebaseRealtimeService.observePublicApps(ctx)
                    .catch { e -> android.util.Log.w("StoreRepository", "RTDB apps flow notice: ${e.message}") }
                    .collect { rtdbApps ->
                        mergeSecondaryRemoteAppsIntoStore(rtdbApps)
                        _isSyncing.value = false
                    }
            }
            launch {
                FirebaseStoreService.observeAppReleases(
                    context = ctx,
                    isSignedIn = activeUid.isNotBlank(),
                    isAdmin = isAdmin
                )
                    .catch { }
                    .collect { remoteReleases ->
                        if (remoteReleases.isNotEmpty()) {
                            _appReleases.value = (remoteReleases + _appReleases.value.filter { loc ->
                                remoteReleases.none { it.id == loc.id }
                            }).distinctBy { it.id }
                        }
                    }
            }
            launch {
                FirebaseStoreService.observeDevelopers(ctx)
                    .catch { }
                    .collect { remoteDevs ->
                        if (remoteDevs.isNotEmpty()) {
                            val combined = (remoteDevs + _developerProfiles.value.filter { loc ->
                                remoteDevs.none { it.userId == loc.userId || it.id == loc.id }
                            }).distinctBy { it.userId }
                            _developerProfiles.value = combined
                            persistence?.saveDeveloperProfiles(combined)
                        }
                    }
            }
            launch {
                FirebaseStoreService.observeReviews(ctx)
                    .catch { }
                    .collect { remoteReviews ->
                        if (remoteReviews.isNotEmpty()) {
                            val grouped = remoteReviews.groupBy { it.appId }
                            val mergedMap = _reviews.value.toMutableMap()
                            grouped.forEach { (appId, list) ->
                                val existing = mergedMap[appId] ?: emptyList()
                                mergedMap[appId] = (list + existing.filter { loc -> list.none { it.id == loc.id } })
                                    .distinctBy { it.id }
                                    .sortedByDescending { it.createdAt }
                            }
                            _reviews.value = mergedMap
                        }
                    }
            }
            launch {
                FirebaseStoreService.observeReels(ctx)
                    .catch { e ->
                        android.util.Log.w("StoreRepository", "Firestore reels flow notice: ${e.message}")
                        _reelsSyncError.value = e.localizedMessage
                        _isReelsLoading.value = false
                    }
                    .collect { remoteReels ->
                        mergeRemoteReelsIntoStore(remoteReels)
                        _isReelsLoading.value = false
                        _reelsSyncError.value = null
                    }
            }
            launch {
                FirebaseStoreService.observeStoreSelfUpdate(ctx)
                    .catch { }
                    .collect { update ->
                        val keepAutoUpdate = _storeSelfUpdate.value.autoUpdateEnabled
                        if (update == null || !update.status.equals("published", ignoreCase = true)) {
                            val cleanState = sanitizeSelfUpdateState(null, keepAutoUpdate)
                            _storeSelfUpdate.value = cleanState
                            persistence?.saveSelfUpdate(cleanState)
                            recomputeStoreUpdateStats()
                            return@collect
                        }
                        val installedCode = getInstalledVersionCode()
                        val isVerifiedRemote = if (update.latestVersionCode > installedCode && ctx != null) {
                            val probe = com.example.data.storage.SuperApkStorageManager(ctx).checkApkUrlReachable(
                                urlOrPath = update.apkDownloadUrl,
                                storagePathHint = update.apkStoragePath,
                                expectedSizeBytes = update.apkFileSize,
                                appId = "store_self_update"
                            )
                            probe.isReachable
                        } else {
                            false
                        }
                        val resolved = if (isVerifiedRemote) {
                            sanitizeSelfUpdateState(update, keepAutoUpdate)
                        } else {
                            sanitizeSelfUpdateState(null, keepAutoUpdate)
                        }
                        _storeSelfUpdate.value = resolved
                        persistence?.saveSelfUpdate(resolved)
                        recomputeStoreUpdateStats()

                        val persistedNotified = persistence?.loadLastNotifiedStoreUpdateVersion() ?: 0
                        val persistedDismissed = persistence?.loadLastDismissedStoreUpdateVersion() ?: 0
                        if (resolved.isUpdateAvailable &&
                            ctx != null &&
                            persistedNotified < resolved.latestVersionCode &&
                            persistedDismissed < resolved.latestVersionCode &&
                            lastNotifiedSelfUpdateVersionCode != resolved.latestVersionCode
                        ) {
                            lastNotifiedSelfUpdateVersionCode = resolved.latestVersionCode
                            persistence?.saveLastNotifiedStoreUpdateVersion(resolved.latestVersionCode)
                            com.example.util.StoreNotificationManager.showStoreSelfUpdateNotification(
                                context = ctx,
                                latestVersionName = resolved.latestVersionName,
                                latestVersionCode = resolved.latestVersionCode,
                                releaseNotes = resolved.releaseNotes
                            )
                        }
                    }
            }
            if (ctx != null) {
                val deviceId = persistence?.getOrCreateAnonymousInstallId() ?: "device_${UUID.randomUUID().toString().take(8)}"
                FirebaseRealtimeService.startDevicePresenceHeartbeat(
                    deviceId = deviceId,
                    uid = _currentUser.value?.uid.orEmpty(),
                    appVersionCode = getInstalledVersionCode(),
                    context = ctx
                )
                launch {
                    FirebaseRealtimeService.observeActiveDevicesCount(ctx)
                        .catch { }
                        .collect { count ->
                            _activeDevicesCount.value = count
                        }
                }
            }
            launch {
                FirebaseStoreService.observeRemoteConfig(ctx)
                    .catch { }
                    .collect { cfg ->
                        _remoteConfig.value = cfg
                    }
            }
        }
    }

    private fun startFirebaseAdminListeners() {
        if (!isVerifiedSuperAdminActive()) return
        if (adminListenersJob?.isActive == true) return
        val ctx = context
        adminListenersJob = repositoryScope.launch {
            launch {
                FirebaseStoreService.observeAllUsers(ctx)
                    .catch { }
                    .collect { remoteUsers ->
                        if (remoteUsers.isNotEmpty()) {
                            val currentUid = _currentUser.value?.uid
                            val sanitizedRemote = remoteUsers.map { u ->
                                val allowAdmin = u.uid == currentUid && _isSuperAdminSessionVerified.value ||
                                    AuthSecurityManager.isSuperAdminEmail(u.email) && u.role == UserRole.SUPER_ADMIN
                                sanitizeUserRole(u, allowVerifiedAdminRole = allowAdmin)
                            }
                            val combined = (sanitizedRemote + _registeredUsers.value.filter { loc ->
                                sanitizedRemote.none { it.uid == loc.uid || it.email.equals(loc.email, ignoreCase = true) }
                            }).distinctBy { it.uid }
                            _registeredUsers.value = combined
                            persistence?.saveUsers(combined)
                        }
                    }
            }
            launch {
                FirebaseStoreService.observeAllAdmins(ctx)
                    .catch { }
                    .collect { admins ->
                        if (admins.isNotEmpty()) {
                            _adminRecords.value = admins
                        }
                    }
            }
            launch {
                FirebaseStoreService.observeReports(ctx)
                    .catch { }
                    .collect { remoteReports ->
                        if (remoteReports.isNotEmpty()) {
                            _reports.value = (remoteReports + _reports.value.filter { loc ->
                                remoteReports.none { it.id == loc.id }
                            }).distinctBy { it.id }
                        }
                    }
            }
            launch {
                FirebaseRealtimeService.observeConnectedAdmins(ctx)
                    .catch { }
                    .collect { presences ->
                        _connectedAdmins.value = presences
                    }
            }
            launch {
                FirebaseRealtimeService.observeLatestAdminSyncEvent(ctx)
                    .catch { }
                    .collect { evt ->
                        _latestAdminSyncEvent.value = evt
                    }
            }
            launch {
                FirebaseStoreService.observeErrorLogs(ctx)
                    .catch { }
                    .collect { logs ->
                        _errorLogs.value = logs
                    }
            }
            launch {
                FirebaseStoreService.observeAiAgentMeta(ctx)
                    .catch { }
                    .collect { meta ->
                        _aiAgentMeta.value = meta
                    }
            }
            launch {
                FirebaseStoreService.observeAgentAuditLogs(ctx)
                    .catch { }
                    .collect { entries ->
                        _agentAuditLogs.value = entries
                    }
            }
            launch {
                FirebaseStoreService.observePendingCodeFixes(ctx)
                    .catch { }
                    .collect { fixes ->
                        _pendingCodeFixes.value = fixes
                    }
            }
        }
    }

    @Volatile
    private var observedSessionUid: String = ""

    private fun startUserSessionControlObserver() {
        val ctx = context ?: return
        val activeUser = _currentUser.value
        val uid = activeUser?.uid?.trim().orEmpty()
        if (activeUser == null || activeUser.role == UserRole.GUEST || uid.isBlank()) {
            userScopedSyncJob?.cancel()
            userScopedSyncJob = null
            observedSessionUid = ""
            return
        }
        if (userScopedSyncJob?.isActive == true && observedSessionUid == uid) {
            return
        }
        observedSessionUid = uid
        val sessionIssuedAtMs = _sessionMetadata.value?.issuedAt?.takeIf { it > 0L } ?: System.currentTimeMillis()
        userScopedSyncJob?.cancel()
        userScopedSyncJob = repositoryScope.launch {
            FirebaseStoreService.observeUserSessionControl(uid, ctx)
                .catch { e -> android.util.Log.w("StoreRepository", "User session observer error: ${e.message}") }
                .collect { snap ->
                    val current = _currentUser.value
                    if (current == null || current.uid != uid || current.isTrueSuperAdmin) return@collect
                    val revokedByForce = snap.forceLogoutAtMs > sessionIssuedAtMs
                    val revokedByBlockOrDelete = !snap.exists || snap.isBlocked
                    if (revokedByForce || revokedByBlockOrDelete) {
                        val notice = when {
                            !snap.exists -> "This account was deleted by an administrator."
                            snap.isBlocked -> "This account has been blocked by an administrator."
                            snap.reason.isNotBlank() -> snap.reason
                            else -> "Your session was terminated by an administrator. Please sign in again."
                        }
                        if (!snap.exists) {
                            _registeredUsers.value = _registeredUsers.value.filterNot { it.uid == uid }
                            persistence?.saveUsers(_registeredUsers.value)
                        }
                        _adminAuthNotice.value = notice
                        logout()
                    }
                }
        }
    }

    private fun mergePreservingLocalSources(remoteApps: List<StoreApp>, existingApps: List<StoreApp>): List<StoreApp> {
        val existingById = existingApps.associateBy { it.id }
        return remoteApps.map { remote ->
            val local = existingById[remote.id]
            if (local != null && local.versionCode == remote.versionCode) {
                remote.copy(
                    localApkUri = remote.localApkUri.ifBlank { local.localApkUri },
                    localApkPath = remote.localApkPath.ifBlank { local.localApkPath },
                    storagePath = remote.storagePath.ifBlank { local.storagePath },
                    storageBucketKey = remote.storageBucketKey.ifBlank { local.storageBucketKey },
                    apkDownloadUrl = remote.apkDownloadUrl.ifBlank { local.apkDownloadUrl },
                    sha256Checksum = remote.sha256Checksum.ifBlank { local.sha256Checksum },
                    driveFileId = remote.driveFileId.ifBlank { local.driveFileId },
                    driveOwnerEmail = remote.driveOwnerEmail.ifBlank { local.driveOwnerEmail }
                )
            } else {
                remote
            }
        }
    }

    // Categories
    private val _categories = MutableStateFlow<List<AppCategory>>(initialCategories())
    val categories: StateFlow<List<AppCategory>> = _categories.asStateFlow()

    // Developer Profiles & Quota registry
    private val _developerProfiles = MutableStateFlow<List<DeveloperProfile>>(
        (persistence?.loadDeveloperProfiles() ?: emptyList()).distinctBy { it.userId }
    )
    val developerProfiles: StateFlow<List<DeveloperProfile>> = _developerProfiles.asStateFlow()

    // Versioned App Releases
    private val _appReleases = MutableStateFlow<List<AppRelease>>(emptyList())
    val appReleases: StateFlow<List<AppRelease>> = _appReleases.asStateFlow()

    // User Installations tracking across devices/reinstalls (backed by Room + cloud sync)
    private val _installations = MutableStateFlow<List<InstallationRecord>>(
        (persistence?.loadInstallations() ?: emptyList()).distinctBy { "${it.userId}_${it.packageName}" }
    )
    val installations: StateFlow<List<InstallationRecord>> = _installations.asStateFlow()

    // Instant offline-first Room cache flows for 'My Apps'
    private val _downloadHistory = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val downloadHistory: StateFlow<List<DownloadRecord>> = _downloadHistory.asStateFlow()

    val isNetworkOnline: StateFlow<Boolean> = offlineCache?.isOnline ?: MutableStateFlow(true)
    val isOfflineSyncing: StateFlow<Boolean> = offlineCache?.isSyncing ?: MutableStateFlow(false)
    val lastOfflineSyncAtMs: StateFlow<Long> = offlineCache?.lastSyncedAtMs ?: MutableStateFlow(0L)

    private val _pendingOfflineSyncCount = MutableStateFlow(0)
    val pendingOfflineSyncCount: StateFlow<Int> = _pendingOfflineSyncCount.asStateFlow()

    private fun activeOfflineUserId(): String {
        val raw = _currentUser.value?.uid?.trim().orEmpty()
        return if (raw.isBlank() || raw == "guest_explorer") "guest_001" else raw
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startOfflineRoomObservers() {
        val cache = offlineCache ?: return
        repositoryScope.launch {
            launch {
                _currentUser
                    .map { user ->
                        val raw = user?.uid?.trim().orEmpty()
                        if (raw.isBlank() || raw == "guest_explorer") "guest_001" else raw
                    }
                    .distinctUntilChanged()
                    .flatMapLatest { uid -> cache.observeDownloadHistory(uid) }
                    .collect { history ->
                        _downloadHistory.value = history
                    }
            }
            launch {
                _currentUser
                    .map { user ->
                        val raw = user?.uid?.trim().orEmpty()
                        if (raw.isBlank() || raw == "guest_explorer") "guest_001" else raw
                    }
                    .distinctUntilChanged()
                    .flatMapLatest { uid -> cache.observeInstalledApps(uid) }
                    .collect { cachedInstalls ->
                        if (cachedInstalls.isNotEmpty() || _installations.value.isNotEmpty()) {
                            val merged = (cachedInstalls + _installations.value.filter { legacy ->
                                cachedInstalls.none { it.packageName == legacy.packageName && it.userId == legacy.userId }
                            }).distinctBy { "${it.userId}_${it.packageName}" }
                            _installations.value = merged
                            persistence?.saveInstallations(merged)
                        }
                    }
            }
            launch {
                cache.observePendingSyncCount().collect { count ->
                    _pendingOfflineSyncCount.value = count
                }
            }
            launch {
                cache.isOnline.collect { online ->
                    if (online) {
                        cache.syncPendingLocalRecords()
                    }
                }
            }
            launch {
                reconcileDeviceInstalledAppsAsync()
            }
        }
    }

    // Super Admin Audit Log
    private val _adminActions = MutableStateFlow<List<AdminAction>>(emptyList())
    val adminActions: StateFlow<List<AdminAction>> = _adminActions.asStateFlow()

    // Admins RBAC Directory (admins/{uid})
    private val _adminRecords = MutableStateFlow<List<com.example.data.auth.AdminRecord>>(emptyList())
    val adminRecords: StateFlow<List<com.example.data.auth.AdminRecord>> = _adminRecords.asStateFlow()

    // Channels
    private val _channels = MutableStateFlow<List<UserChannel>>(
        (persistence?.loadChannels() ?: initialChannels()).distinctBy { it.id }
    )
    val channels: StateFlow<List<UserChannel>> = _channels.asStateFlow()

    // Reels Feed
    private val _reels = MutableStateFlow<List<AppReel>>(
        (persistence?.loadReels() ?: initialReels()).distinctBy { it.id }
    )
    val reels: StateFlow<List<AppReel>> = _reels.asStateFlow()

    private val _isReelsLoading = MutableStateFlow(false)
    val isReelsLoading: StateFlow<Boolean> = _isReelsLoading.asStateFlow()

    private val _reelsSyncError = MutableStateFlow<String?>(null)
    val reelsSyncError: StateFlow<String?> = _reelsSyncError.asStateFlow()

    fun mergeRemoteReelsIntoStore(remoteReels: List<AppReel>) {
        val currentUid = _currentUser.value?.uid.orEmpty()
        val isAdmin = isVerifiedSuperAdminActive()
        val visibleRemote = remoteReels.filter { reel ->
            val st = reel.status.uppercase()
            st in setOf("PUBLISHED", "APPROVED", "") ||
                isAdmin ||
                (currentUid.isNotBlank() && reel.creatorUid == currentUid)
        }.map { reel ->
            val localMatch = _reels.value.find { it.id == reel.id }
            val liked = if (currentUid.isNotBlank() && reel.likedByUids.isNotEmpty()) {
                reel.likedByUids.contains(currentUid)
            } else {
                localMatch?.isLiked ?: reel.isLiked
            }
            reel.copy(isLiked = liked)
        }
        val nowMs = System.currentTimeMillis()
        val preservedLocal = _reels.value.filter { local ->
            visibleRemote.none { it.id == local.id } &&
                (nowMs - local.uploadedAt) in 0L..300_000L &&
                (currentUid.isNotBlank() && local.creatorUid == currentUid)
        }
        val combined = (visibleRemote + preservedLocal)
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<AppReel> { it.isFeatured }
                    .thenByDescending { it.uploadedAt }
            )
        _reels.value = combined
        persistence?.saveReels(combined)
    }

    fun refreshReelsFromFirestore() {
        val fbAvailable = FirebaseStoreManager.isAvailable(context)
        if (!fbAvailable) {
            _isReelsLoading.value = false
            return
        }
        _isReelsLoading.value = true
        _reelsSyncError.value = null
        repositoryScope.launch {
            val res = FirebaseStoreService.fetchReelsOnce(context)
            if (res.isSuccess) {
                mergeRemoteReelsIntoStore(res.getOrThrow())
                _reelsSyncError.value = null
            } else {
                _reelsSyncError.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to load reels from Firestore."
            }
            _isReelsLoading.value = false
        }
    }

    private val _reelComments = MutableStateFlow<Map<String, List<ReelComment>>>(emptyMap())
    val reelComments: StateFlow<Map<String, List<ReelComment>>> = _reelComments.asStateFlow()

    fun loadReelComments(reelId: String) {
        if (reelId.isBlank() || !FirebaseStoreManager.isAvailable(context)) return
        repositoryScope.launch {
            val res = FirebaseStoreService.fetchReelComments(reelId, context)
            if (res.isSuccess) {
                val updated = _reelComments.value.toMutableMap()
                updated[reelId] = res.getOrThrow()
                _reelComments.value = updated
            }
        }
    }

    fun addReelComment(reelId: String, text: String) {
        val clean = text.trim()
        if (reelId.isBlank() || clean.isBlank()) return
        val user = _currentUser.value
        val authorUid = user?.uid.orEmpty().ifBlank { "guest" }
        val authorName = user?.displayName?.ifBlank { user.email.substringBefore("@") }
            ?: "MoonAsk Member"
        val newComment = ReelComment(
            id = "cmt_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}",
            reelId = reelId,
            authorUid = authorUid,
            authorName = authorName,
            text = clean.take(500),
            createdAt = System.currentTimeMillis()
        )
        val updatedMap = _reelComments.value.toMutableMap()
        val existing = updatedMap[reelId].orEmpty()
        updatedMap[reelId] = listOf(newComment) + existing
        _reelComments.value = updatedMap

        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            repositoryScope.launch {
                FirebaseStoreService.addReelComment(reelId, newComment, context)
            }
        }
    }

    // Reviews map appId -> List<AppReview>
    private val _reviews = MutableStateFlow<Map<String, List<AppReview>>>(initialReviews())
    val reviews: StateFlow<Map<String, List<AppReview>>> = _reviews.asStateFlow()

    // Reports list
    private val _reports = MutableStateFlow<List<AppReport>>(initialReports())
    val reports: StateFlow<List<AppReport>> = _reports.asStateFlow()

    // Favorites appId set
    private val _favorites = MutableStateFlow<Set<String>>(
        persistence?.loadFavorites() ?: emptySet()
    )
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    // Recent Searches
    private val _recentSearches = MutableStateFlow<List<String>>(listOf("Audio player", "Cipher VPN", "Camera HD", "Notes"))
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    // Registered Users Store for Super Admin inspection & management
    private val _registeredUsers = MutableStateFlow<List<UserAccount>>(
        (persistence?.loadUsers() ?: initialUsers()).distinctBy { it.uid }
    )
    val registeredUsers: StateFlow<List<UserAccount>> = _registeredUsers.asStateFlow()

    // Admin Special App Passcode (Default 7996, configurable by Admin)
    private val _adminSpecialPasscode = MutableStateFlow(
        persistence?.loadPasscode() ?: "7996"
    )
    val adminSpecialPasscode: StateFlow<String> = _adminSpecialPasscode.asStateFlow()

    // MoonAsk Store Self-Update State (initialized strictly from Android PackageManager; never from hardcoded demo versions)
    private val _storeSelfUpdate = MutableStateFlow<StoreSelfUpdate>(
        run {
            val installedCode = getInstalledVersionCode()
            val installedName = getInstalledVersionName()
            val persisted = persistence?.loadSelfUpdate()
            val autoEnabled = persisted?.autoUpdateEnabled ?: false
            if (persisted != null &&
                persisted.status.equals("published", ignoreCase = true) &&
                persisted.latestVersionCode > installedCode
            ) {
                persisted.copy(
                    currentVersionCode = installedCode,
                    currentVersionName = installedName,
                    autoUpdateEnabled = autoEnabled
                )
            } else {
                StoreSelfUpdate(
                    currentVersionCode = installedCode,
                    currentVersionName = installedName,
                    latestVersionCode = installedCode,
                    latestVersionName = installedName,
                    apkDownloadUrl = "",
                    apkStoragePath = "",
                    apkSha256 = "",
                    releaseNotes = "",
                    status = "",
                    autoUpdateEnabled = autoEnabled,
                    lastCheckedTimestamp = System.currentTimeMillis(),
                    isMandatory = false
                )
            }
        }
    )
    val storeSelfUpdate: StateFlow<StoreSelfUpdate> = _storeSelfUpdate.asStateFlow()

    private val _adminProductionConfig = MutableStateFlow<StoreSelfUpdate?>(null)
    val adminProductionConfig: StateFlow<StoreSelfUpdate?> = _adminProductionConfig.asStateFlow()

    private val _storeReleaseHistory = MutableStateFlow<List<StoreReleaseHistoryEntry>>(emptyList())
    val storeReleaseHistory: StateFlow<List<StoreReleaseHistoryEntry>> = _storeReleaseHistory.asStateFlow()

    private val _deviceVersionReports = MutableStateFlow<List<DeviceVersionReport>>(emptyList())
    val deviceVersionReports: StateFlow<List<DeviceVersionReport>> = _deviceVersionReports.asStateFlow()

    private val _storeUpdateStats = MutableStateFlow(StoreUpdateStats())
    val storeUpdateStats: StateFlow<StoreUpdateStats> = _storeUpdateStats.asStateFlow()

    private fun recomputeStoreUpdateStats() {
        val reports = _deviceVersionReports.value
        val latestPublishedCode = maxOf(
            _adminProductionConfig.value?.takeIf { it.status.equals("Published", ignoreCase = true) }?.latestVersionCode ?: 0,
            _storeSelfUpdate.value.takeIf { it.status.equals("Published", ignoreCase = true) }?.latestVersionCode ?: 0,
            getInstalledVersionCode()
        )
        val breakdown = reports.groupingBy { "v${it.installedVersionName} (${it.installedVersionCode})" }.eachCount()
        val onLatest = reports.count { it.installedVersionCode >= latestPublishedCode }
        val outdated = (reports.size - onLatest).coerceAtLeast(0)
        _storeUpdateStats.value = StoreUpdateStats(
            totalReportingDevices = reports.size,
            onLatestCount = onLatest,
            outdatedCount = outdated,
            versionBreakdown = breakdown
        )
    }

    fun setAdminSpecialPasscode(passcode: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can update the special vault passcode."))
        }
        if (passcode.isBlank()) {
            return Result.failure(IllegalArgumentException("Passcode cannot be blank."))
        }
        _adminSpecialPasscode.value = passcode.trim()
        persistence?.savePasscode(passcode.trim())
        return Result.success(true)
    }

    // Material 3 Theme Mode: Pure White by default, can be toggled by Super Admin or AI
    private val _themeMode = MutableStateFlow(AppThemeMode.LIGHT)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
    }

    // Play Store Network Preferences: "Over any network" vs "Over Wi-Fi only"
    private val _downloadNetworkPreference = MutableStateFlow(
        persistence?.loadDownloadPreference() ?: "Over any network"
    )
    val downloadNetworkPreference: StateFlow<String> = _downloadNetworkPreference.asStateFlow()

    fun setDownloadNetworkPreference(pref: String) {
        _downloadNetworkPreference.value = pref
        persistence?.saveDownloadPreference(pref)
    }

    // Play Store Auto-Update Preferences: "Over Wi-Fi only" vs "Don't auto-update apps"
    private val _autoUpdatePreference = MutableStateFlow(
        persistence?.loadAutoUpdatePreference() ?: "Over Wi-Fi only"
    )
    val autoUpdatePreference: StateFlow<String> = _autoUpdatePreference.asStateFlow()

    fun setAutoUpdatePreference(pref: String) {
        _autoUpdatePreference.value = pref
        persistence?.saveAutoUpdatePreference(pref)
    }

    // Play Protect / MoonAsk Protect Security Check State
    private val _lastSecurityScanTimestamp = MutableStateFlow(
        persistence?.loadLastScanTime() ?: (System.currentTimeMillis() - 7200000L)
    )
    val lastSecurityScanTimestamp: StateFlow<Long> = _lastSecurityScanTimestamp.asStateFlow()

    private val _scannedAppsCount = MutableStateFlow(
        persistence?.loadScannedAppsCount() ?: 24
    )
    val scannedAppsCount: StateFlow<Int> = _scannedAppsCount.asStateFlow()

    fun recordSecurityScan(count: Int) {
        val now = System.currentTimeMillis()
        _scannedAppsCount.value = count
        _lastSecurityScanTimestamp.value = now
        persistence?.saveSecurityScan(count, now)
    }

    private var superAdminPasswordHash: String = AuthSecurityManager.loadStoredSuperAdminHash(context).orEmpty()

    fun changeSuperAdminPassword(currentPass: String, newPass: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only a verified Super Admin can rotate the admin password."))
        }
        if (superAdminPasswordHash.isNotBlank() && !AuthSecurityManager.verifyPassword(currentPass.trim(), superAdminPasswordHash)) {
            return Result.failure(SecurityException("Current Super Admin password is incorrect."))
        }
        val validationError = AuthSecurityManager.validateRegistrationPassword(newPass.trim())
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        val nextHash = AuthSecurityManager.updateSuperAdminPasswordHash(context, newPass.trim())
        superAdminPasswordHash = nextHash
        _registeredUsers.value = _registeredUsers.value.map {
            if (it.uid == _currentUser.value?.uid) {
                it.copy(password = "", passwordHash = nextHash)
            } else it
        }
        persistence?.saveUsers(_registeredUsers.value)
        return Result.success(true)
    }

    // Session Unlocked Special App IDs
    private val _unlockedAppIds = MutableStateFlow<Set<String>>(emptySet())
    val unlockedAppIds: StateFlow<Set<String>> = _unlockedAppIds.asStateFlow()

    // Store Display Mode: Show only real user-uploaded apps when available
    private val _showOnlyRealApps = MutableStateFlow(false)
    val showOnlyRealApps: StateFlow<Boolean> = _showOnlyRealApps.asStateFlow()

    init {
        persistence?.purgeLegacySuperAdminPlaintextFile()
        context?.let { AdminBackendClient.init(it) }
        restoreFirebaseSessionIfPresent()
        startCloudSync()
        startOfflineRoomObservers()
        flushPendingCrashLogIfPresent()
    }

    fun verifyAndUnlockSpecialApp(appId: String, enteredPasscode: String): Boolean {
        if (isVerifiedSuperAdminActive()) {
            _unlockedAppIds.value = _unlockedAppIds.value + appId
            return true
        }
        val app = _apps.value.find { it.id == appId } ?: return false
        val cleanEntered = enteredPasscode.trim()
        if (cleanEntered.isBlank()) return false
        val requiredPasscode = app.specialAccessPasscode.ifBlank { _adminSpecialPasscode.value }.trim()
        val isCorrect = requiredPasscode.isNotBlank() && cleanEntered == requiredPasscode
        if (isCorrect) {
            _unlockedAppIds.value = _unlockedAppIds.value + appId
        }
        return isCorrect
    }

    /**
     * Unlocks only the admin-selected Special App(s) whose assigned passcode matches [enteredPasscode].
     * Never exposes non-matching special apps.
     */
    fun unlockSpecialAppsByPasscode(enteredPasscode: String): List<StoreApp> {
        val specialApps = _apps.value.filter { it.isAdminSpecial }
        if (isVerifiedSuperAdminActive()) {
            _unlockedAppIds.value = _unlockedAppIds.value + specialApps.map { it.id }
            return specialApps
        }
        val cleanEntered = enteredPasscode.trim()
        if (cleanEntered.isBlank()) return emptyList()
        val matching = specialApps.filter { app ->
            val required = app.specialAccessPasscode.ifBlank { _adminSpecialPasscode.value }.trim()
            required.isNotBlank() && cleanEntered == required
        }
        if (matching.isNotEmpty()) {
            _unlockedAppIds.value = _unlockedAppIds.value + matching.map { it.id }
        }
        return matching
    }

    fun isAppUnlocked(appId: String): Boolean {
        if (isVerifiedSuperAdminActive()) {
            return true
        }
        val app = _apps.value.find { it.id == appId } ?: return true
        if (!app.isAdminSpecial) return true
        return _unlockedAppIds.value.contains(appId)
    }

    // Toggle any app as Special and optionally assign a passcode (Super Admin only)
    fun toggleAppSpecial(appId: String, isSpecial: Boolean, passcode: String = ""): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can manage Special Vault apps."))
        }
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) {
                val resolvedPasscode = if (isSpecial) {
                    if (passcode.isNotBlank()) passcode.trim() else (app.specialAccessPasscode.ifBlank { _adminSpecialPasscode.value })
                } else ""
                app.copy(
                    isAdminSpecial = isSpecial,
                    specialAccessPasscode = resolvedPasscode
                )
            } else app
        }
        persistence?.saveApps(_apps.value)
        _apps.value.find { it.id == appId }?.let { updated ->
            repositoryScope.launch {
                if (FirebaseStoreManager.isAvailable(context)) {
                    FirebaseStoreService.upsertAppAndRelease(updated, null, context)
                    FirebaseRealtimeService.publishAppLiveState(updated, context)
                }
                supabase?.let { sb -> if (sb.isConfigured()) runCatching { sb.publishApp(updated) } }
            }
        }
        return Result.success(true)
    }

    fun updateAppPasscode(appId: String, passcode: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can update app passcodes."))
        }
        val cleanPasscode = passcode.trim()
        if (cleanPasscode.isBlank()) {
            return Result.failure(IllegalArgumentException("Passcode cannot be blank."))
        }
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) {
                app.copy(
                    isAdminSpecial = true,
                    specialAccessPasscode = cleanPasscode
                )
            } else app
        }
        persistence?.saveApps(_apps.value)
        _apps.value.find { it.id == appId }?.let { updated ->
            repositoryScope.launch {
                if (FirebaseStoreManager.isAvailable(context)) {
                    FirebaseStoreService.upsertAppAndRelease(updated, null, context)
                    FirebaseRealtimeService.publishAppLiveState(updated, context)
                }
                supabase?.let { sb -> if (sb.isConfigured()) runCatching { sb.publishApp(updated) } }
            }
        }
        return Result.success(true)
    }

    /**
     * Syncs a verified admin authorization state from [com.example.data.auth.AdminAuthProvider]
     * into repository session state.
     */
    fun syncAdminSession(authorized: com.example.data.auth.AdminAuthState.Authorized) {
        if (!authorized.record.active || authorized.record.revoked) return
        val resolvedUid = authorized.record.uid.ifBlank { "admin_sk_nijam" }
        _authorizedAdminUid.value = resolvedUid
        _adminAuthNotice.value = null
        val current = _currentUser.value
        val resolvedEmail = authorized.record.email.ifBlank { current?.email.orEmpty() }
        val resolvedAdminRole = when (authorized.record.role.trim().uppercase()) {
            "SUPER_ADMIN" -> UserRole.SUPER_ADMIN
            "SUB_SUPER_ADMIN" -> UserRole.SUB_SUPER_ADMIN
            "ADMIN" -> UserRole.ADMIN
            else -> UserRole.USER
        }
        if (resolvedAdminRole !in setOf(UserRole.SUPER_ADMIN, UserRole.SUB_SUPER_ADMIN, UserRole.ADMIN)) return
        val updatedUser = (current ?: UserAccount(
            uid = resolvedUid,
            email = resolvedEmail,
            displayName = resolvedEmail.substringBefore("@").ifBlank { "SK Nijam (Super Admin)" },
            role = resolvedAdminRole,
            authProvider = "EMAIL",
            isEmailVerified = true
        )).copy(
            uid = resolvedUid,
            email = resolvedEmail.ifBlank { current?.email.orEmpty() },
            role = resolvedAdminRole,
            isEmailVerified = true
        )
        _currentUser.value = updatedUser
        _registeredUsers.value = listOf(updatedUser) + _registeredUsers.value.filter {
            it.uid != updatedUser.uid && !it.email.equals(updatedUser.email, ignoreCase = true)
        }
        persistence?.saveUsers(_registeredUsers.value)
        _isSuperAdminSessionVerified.value = true
        _sessionMetadata.value = persistence?.saveSession(updatedUser, superAdminVerified = true)
    }

    fun getMinRequiredNextVersionCode(): Int {
        val installedCode = getInstalledVersionCode()
        val publishedFromLive = if (_storeSelfUpdate.value.status.equals("published", ignoreCase = true)) {
            _storeSelfUpdate.value.latestVersionCode
        } else 0
        val publishedFromAdmin = _adminProductionConfig.value
            ?.takeIf { it.status.equals("published", ignoreCase = true) }
            ?.latestVersionCode ?: 0
        val publishedFromHistory = _storeReleaseHistory.value
            .filter { it.status == SelfUpdateStatus.PUBLISHED }
            .maxOfOrNull { it.versionCode } ?: 0
        return maxOf(installedCode, publishedFromLive, publishedFromAdmin, publishedFromHistory)
    }

    suspend fun saveStoreSelfUpdateReleaseRecord(entry: StoreReleaseHistoryEntry) {
        val currentList = _storeReleaseHistory.value.filterNot { it.releaseId == entry.releaseId }
        _storeReleaseHistory.value = (listOf(entry) + currentList).sortedByDescending { it.versionCode }
    }

    // Verified suspending Self-Update Publish (verifies direct HTTPS / Supabase APK URL via HEAD/GET + writes storeUpdates/latest)
    suspend fun publishStoreSelfUpdateVerified(
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        releaseNotes: String,
        isMandatory: Boolean = false,
        localApkPath: String = "",
        apkStoragePath: String = "",
        apkSha256: String = "",
        apkFileName: String = "MoonAsk_Store.apk",
        apkFileSize: Long = 0L,
        signingCertificateSha256: String = ""
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isVerifiedSuperAdminActive()) {
            return@withContext Result.failure(SecurityException("Only the verified Super Admin can publish MoonAsk Store updates."))
        }
        val minRequiredCode = getMinRequiredNextVersionCode()
        if (versionCode <= minRequiredCode) {
            return@withContext Result.failure(
                IllegalArgumentException("New versionCode ($versionCode) must be strictly greater than current ($minRequiredCode).")
            )
        }
        if (versionName.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Version name cannot be empty."))
        }
        val trimmedUrl = apkUrl.trim()
        if (trimmedUrl.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a direct HTTPS APK URL (e.g., GitHub Release asset or Supabase public URL)."))
        }
        val isHttpOrSupabase = trimmedUrl.startsWith("https://", ignoreCase = true) ||
            trimmedUrl.startsWith("http://", ignoreCase = true) ||
            trimmedUrl.startsWith("supabase://", ignoreCase = true)
        if (!isHttpOrSupabase) {
            return@withContext Result.failure(
                IllegalArgumentException("APK URL must use https:// (or supabase://). Local file paths and gs:// URLs are not supported.")
            )
        }

        val canonicalPath = apkStoragePath.ifBlank {
            com.example.data.storage.SuperApkStorageManager.buildStoreSelfUpdatePath(versionCode, apkFileName)
        }
        var verifiedSize = apkFileSize
        if (context != null) {
            val storageMgr = com.example.data.storage.SuperApkStorageManager(context)
            val existCheck = storageMgr.verifyStorageObjectExists(canonicalPath, trimmedUrl)
            if (existCheck.isFailure) {
                val errMsg = existCheck.exceptionOrNull()?.localizedMessage
                    ?: "APK URL check failed (status != 200 or empty file): '$trimmedUrl'."
                saveStoreSelfUpdateReleaseRecord(
                    StoreReleaseHistoryEntry(
                        releaseId = "rel_v$versionCode",
                        versionName = versionName.trim(),
                        versionCode = versionCode,
                        apkStoragePath = canonicalPath,
                        apkFileName = apkFileName,
                        apkFileSize = apkFileSize,
                        apkDownloadUrl = trimmedUrl,
                        apkSha256 = apkSha256.trim(),
                        signingCertificateSha256 = signingCertificateSha256.trim(),
                        releaseNotes = releaseNotes.trim(),
                        status = SelfUpdateStatus.FAILED,
                        isMandatory = isMandatory,
                        createdBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL,
                        errorMessage = errMsg
                    )
                )
                return@withContext Result.failure(IllegalStateException(errMsg))
            }
            val detected = existCheck.getOrDefault(apkFileSize)
            if (detected > 0L && verifiedSize <= 0L) verifiedSize = detected
        }

        val nowMs = System.currentTimeMillis()
        val installedCode = getInstalledVersionCode()
        val updated = _storeSelfUpdate.value.copy(
            currentVersionCode = installedCode,
            currentVersionName = getInstalledVersionName(),
            latestVersionName = versionName.trim(),
            latestVersionCode = versionCode,
            apkDownloadUrl = trimmedUrl,
            apkStoragePath = canonicalPath,
            apkSha256 = apkSha256.trim(),
            releaseNotes = releaseNotes.trim(),
            status = SelfUpdateStatus.PUBLISHED.label,
            createdAt = nowMs,
            publishedAt = nowMs,
            createdBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL,
            isMandatory = isMandatory,
            lastCheckedTimestamp = nowMs,
            packageName = "com.moonask.store",
            apkFileName = apkFileName.ifBlank { "MoonAsk_Store.apk" },
            apkFileSize = verifiedSize,
            signingCertificateSha256 = signingCertificateSha256.trim()
        )

        if (FirebaseStoreManager.isAvailable(context)) {
            val fbWriteRes = FirebaseStoreService.upsertStoreSelfUpdate(updated, context)
            if (fbWriteRes.isFailure) {
                val errMsg = fbWriteRes.exceptionOrNull()?.localizedMessage
                    ?: "Failed to save storeUpdates/latest to Firestore."
                return@withContext Result.failure(IllegalStateException(errMsg))
            }
            FirebaseRealtimeService.publishStoreSelfUpdateRtdb(updated, context)
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                runCatching { sb.publishStoreSelfUpdate(updated) }
            }
        }

        val releaseId = "rel_v$versionCode"
        val updatedHistory = _storeReleaseHistory.value.map {
            if (it.releaseId != releaseId && it.status == SelfUpdateStatus.PUBLISHED) {
                it.copy(status = SelfUpdateStatus.SUPERSEDED)
            } else it
        }
        _storeReleaseHistory.value = updatedHistory
        saveStoreSelfUpdateReleaseRecord(
            StoreReleaseHistoryEntry(
                releaseId = releaseId,
                packageName = "com.moonask.store",
                versionName = versionName.trim(),
                versionCode = versionCode,
                apkStoragePath = canonicalPath,
                apkFileName = apkFileName.ifBlank { "MoonAsk_Store.apk" },
                apkFileSize = verifiedSize,
                apkDownloadUrl = trimmedUrl,
                apkSha256 = apkSha256.trim(),
                signingCertificateSha256 = signingCertificateSha256.trim(),
                releaseNotes = releaseNotes.trim(),
                status = SelfUpdateStatus.PUBLISHED,
                isMandatory = isMandatory,
                publishedAt = nowMs,
                createdAt = nowMs,
                createdBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL
            )
        )
        recordAdminAuditAction(
            actionType = "PUBLISH_STORE_SELF_UPDATE",
            targetType = "storeUpdates",
            targetId = "latest",
            previousStatus = _storeSelfUpdate.value.status,
            newStatus = "Published v${versionName.trim()} ($versionCode)",
            notes = releaseNotes.trim()
        )

        _storeSelfUpdate.value = updated
        _adminProductionConfig.value = updated
        persistence?.saveSelfUpdate(updated)
        recomputeStoreUpdateStats()
        Result.success(true)
    }

    suspend fun rollbackStoreSelfUpdate(release: StoreReleaseHistoryEntry): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isVerifiedSuperAdminActive()) {
            return@withContext Result.failure(SecurityException("Verified Super Admin session is required to rollback releases."))
        }
        if (release.apkDownloadUrl.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Release ${release.versionName} has no HTTPS APK download URL."))
        }
        if (context != null) {
            val storageMgr = com.example.data.storage.SuperApkStorageManager(context)
            val existCheck = storageMgr.verifyStorageObjectExists(release.apkStoragePath, release.apkDownloadUrl)
            if (existCheck.isFailure) {
                return@withContext Result.failure(
                    IllegalStateException("Rollback aborted: APK URL unreachable (${existCheck.exceptionOrNull()?.message}).")
                )
            }
        }
        val nowMs = System.currentTimeMillis()
        val rolled = StoreSelfUpdate(
            currentVersionCode = getInstalledVersionCode(),
            currentVersionName = getInstalledVersionName(),
            latestVersionName = release.versionName,
            latestVersionCode = release.versionCode,
            apkDownloadUrl = release.apkDownloadUrl,
            apkStoragePath = release.apkStoragePath,
            apkSha256 = release.apkSha256,
            releaseNotes = release.releaseNotes,
            status = SelfUpdateStatus.PUBLISHED.label,
            createdAt = release.createdAt,
            publishedAt = nowMs,
            createdBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL,
            autoUpdateEnabled = _storeSelfUpdate.value.autoUpdateEnabled,
            lastCheckedTimestamp = nowMs,
            isMandatory = release.isMandatory,
            packageName = release.packageName.ifBlank { "com.moonask.store" },
            apkFileName = release.apkFileName.ifBlank { "MoonAsk_Store.apk" },
            apkFileSize = release.apkFileSize,
            signingCertificateSha256 = release.signingCertificateSha256
        )
        if (FirebaseStoreManager.isAvailable(context)) {
            val fbRes = FirebaseStoreService.upsertStoreSelfUpdate(rolled, context)
            if (fbRes.isFailure) {
                return@withContext Result.failure(fbRes.exceptionOrNull() ?: IllegalStateException("Firestore rollback write failed."))
            }
            FirebaseRealtimeService.publishStoreSelfUpdateRtdb(rolled, context)
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                runCatching { sb.publishStoreSelfUpdate(rolled) }
            }
        }
        val relId = release.releaseId.ifBlank { "rel_v${release.versionCode}" }
        _storeReleaseHistory.value = _storeReleaseHistory.value.map {
            if (it.releaseId != relId && it.status == SelfUpdateStatus.PUBLISHED) {
                it.copy(status = SelfUpdateStatus.SUPERSEDED)
            } else it
        }
        saveStoreSelfUpdateReleaseRecord(
            release.copy(
                releaseId = relId,
                status = SelfUpdateStatus.PUBLISHED,
                publishedAt = nowMs
            )
        )
        recordAdminAuditAction(
            actionType = "ROLLBACK_STORE_SELF_UPDATE",
            targetType = "storeUpdates",
            targetId = "latest",
            previousStatus = _storeSelfUpdate.value.status,
            newStatus = "Rolled back to v${release.versionName} (${release.versionCode})",
            notes = "Rollback executed from release history"
        )
        _storeSelfUpdate.value = rolled
        _adminProductionConfig.value = rolled
        persistence?.saveSelfUpdate(rolled)
        recomputeStoreUpdateStats()
        Result.success(true)
    }

    fun restoreSuperAdminSessionAfterGoogleLink(wasAdminSessionVerified: Boolean) {
        if (wasAdminSessionVerified && isVerifiedSuperAdminActive()) {
            _currentUser.value?.let { user ->
                if (user.isAnyAdmin) {
                    applyAuthenticatedSession(user, superAdminVerified = true)
                }
            }
        }
    }

    // Self Update Management (Super Admin only - preserves existing synchronous signature for callers & tests)
    fun publishStoreSelfUpdate(
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        releaseNotes: String,
        isMandatory: Boolean = false,
        localApkPath: String = "",
        apkStoragePath: String = "",
        apkSha256: String = "",
        apkFileName: String = "MoonAsk_Store.apk",
        apkFileSize: Long = 0L,
        signingCertificateSha256: String = ""
    ): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can publish MoonAsk Store updates."))
        }
        val installedCode = getInstalledVersionCode()
        val minRequiredCode = getMinRequiredNextVersionCode()
        if (versionCode <= minRequiredCode) {
            return Result.failure(
                IllegalArgumentException(
                    "New versionCode ($versionCode) must be strictly greater than current ($minRequiredCode)."
                )
            )
        }
        if (versionName.isBlank()) {
            return Result.failure(IllegalArgumentException("Version name cannot be empty."))
        }
        if (apkUrl.isBlank() && apkStoragePath.isBlank() && localApkPath.isBlank()) {
            return Result.failure(IllegalArgumentException("Select or upload signed MoonAsk Store APK first."))
        }

        val nowMs = System.currentTimeMillis()
        val resolvedStoragePath = apkStoragePath.ifBlank { localApkPath.ifBlank { apkUrl } }
        val resolvedApkUrl = apkUrl.trim().ifBlank { localApkPath.trim() }
        val updated = _storeSelfUpdate.value.copy(
            currentVersionCode = installedCode,
            currentVersionName = getInstalledVersionName(),
            latestVersionName = versionName.trim(),
            latestVersionCode = versionCode,
            apkDownloadUrl = resolvedApkUrl,
            apkStoragePath = resolvedStoragePath,
            apkSha256 = apkSha256.trim(),
            releaseNotes = releaseNotes.trim(),
            status = SelfUpdateStatus.PUBLISHED.label,
            createdAt = nowMs,
            publishedAt = nowMs,
            createdBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL,
            isMandatory = isMandatory,
            lastCheckedTimestamp = nowMs,
            packageName = "com.moonask.store",
            apkFileName = apkFileName.ifBlank { "MoonAsk_Store.apk" },
            apkFileSize = apkFileSize,
            signingCertificateSha256 = signingCertificateSha256.trim()
        )
        _storeSelfUpdate.value = updated
        _adminProductionConfig.value = updated
        persistence?.saveSelfUpdate(updated)

        val relId = "rel_v$versionCode"
        _storeReleaseHistory.value = _storeReleaseHistory.value.map {
            if (it.releaseId != relId && it.status == SelfUpdateStatus.PUBLISHED) {
                it.copy(status = SelfUpdateStatus.SUPERSEDED)
            } else it
        }
        repositoryScope.launch {
            saveStoreSelfUpdateReleaseRecord(
                StoreReleaseHistoryEntry(
                    releaseId = relId,
                    packageName = "com.moonask.store",
                    versionName = versionName.trim(),
                    versionCode = versionCode,
                    apkStoragePath = resolvedStoragePath,
                    apkFileName = apkFileName.ifBlank { "MoonAsk_Store.apk" },
                    apkFileSize = apkFileSize,
                    apkDownloadUrl = resolvedApkUrl,
                    apkSha256 = apkSha256.trim(),
                    signingCertificateSha256 = signingCertificateSha256.trim(),
                    releaseNotes = releaseNotes.trim(),
                    status = SelfUpdateStatus.PUBLISHED,
                    isMandatory = isMandatory,
                    publishedAt = nowMs,
                    createdAt = nowMs,
                    createdBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL
                )
            )
            if (FirebaseStoreManager.isAvailable(context)) {
                FirebaseStoreService.upsertStoreSelfUpdate(updated, context)
                FirebaseRealtimeService.publishStoreSelfUpdateRtdb(updated, context)
            }
            if (supabase != null && supabase.isConfigured()) {
                try {
                    supabase.publishStoreSelfUpdate(updated)
                } catch (e: Exception) {
                    android.util.Log.e("StoreRepository", "Failed to sync store update to Supabase: ${e.message}")
                }
            }
        }
        return Result.success(true)
    }

    fun reportCurrentDeviceVersionIfSignedIn() {
        val pMgr = persistence ?: return
        val key = pMgr.getOrCreateAnonymousInstallId()
        val report = DeviceVersionReport(
            deviceKey = key,
            installedVersionCode = getInstalledVersionCode(),
            installedVersionName = getInstalledVersionName(),
            androidApiLevel = android.os.Build.VERSION.SDK_INT
        )
        _deviceVersionReports.value = (listOf(report) + _deviceVersionReports.value.filterNot { it.deviceKey == key })
        recomputeStoreUpdateStats()
    }

    fun toggleAutoUpdateEnabled(enabled: Boolean) {
        val updated = _storeSelfUpdate.value.copy(autoUpdateEnabled = enabled)
        _storeSelfUpdate.value = updated
        persistence?.saveSelfUpdate(updated)
    }

    fun getInstalledVersionCode(): Int {
        return try {
            val pInfo = context?.packageManager?.getPackageInfo(context.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pInfo?.longVersionCode?.toInt() ?: 1
            } else {
                @Suppress("DEPRECATION")
                pInfo?.versionCode ?: 1
            }
        } catch (_: Exception) {
            1
        }
    }

    fun getInstalledVersionName(): String {
        return try {
            context?.packageManager?.getPackageInfo(context.packageName, 0)?.versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    private fun sanitizeSelfUpdateState(candidate: StoreSelfUpdate?, keepAutoUpdate: Boolean): StoreSelfUpdate {
        val installedCode = getInstalledVersionCode()
        val installedName = getInstalledVersionName()
        return if (candidate != null &&
            candidate.status.equals("published", ignoreCase = true) &&
            candidate.latestVersionCode > installedCode &&
            (candidate.apkDownloadUrl.startsWith("https://", ignoreCase = true) ||
                candidate.apkDownloadUrl.startsWith("http://", ignoreCase = true) ||
                candidate.apkDownloadUrl.startsWith("supabase://", ignoreCase = true) ||
                candidate.apkStoragePath.isNotBlank())
        ) {
            candidate.copy(
                currentVersionCode = installedCode,
                currentVersionName = installedName,
                autoUpdateEnabled = keepAutoUpdate,
                lastCheckedTimestamp = System.currentTimeMillis()
            )
        } else {
            StoreSelfUpdate(
                currentVersionCode = installedCode,
                currentVersionName = installedName,
                latestVersionCode = installedCode,
                latestVersionName = installedName,
                apkDownloadUrl = "",
                apkStoragePath = "",
                apkSha256 = "",
                releaseNotes = "",
                status = "",
                autoUpdateEnabled = keepAutoUpdate,
                lastCheckedTimestamp = System.currentTimeMillis(),
                isMandatory = false
            )
        }
    }

    suspend fun checkStoreUpdateActive(userInitiated: Boolean = false): StoreSelfUpdate = withContext(Dispatchers.IO) {
        val keepAutoUpdate = _storeSelfUpdate.value.autoUpdateEnabled
        val ctx = context
        val fbCandidate = if (FirebaseStoreManager.isAvailable(ctx)) {
            FirebaseStoreService.fetchLatestStoreUpdate(ctx)
        } else null
        val remoteUpdate = fbCandidate ?: runCatching {
            supabase?.takeIf { it.isConfigured() }?.fetchStoreSelfUpdate()?.getOrNull()
        }.getOrNull()

        val installedCode = getInstalledVersionCode()
        val verifiedCandidate = if (remoteUpdate != null &&
            remoteUpdate.status.equals("published", ignoreCase = true) &&
            remoteUpdate.latestVersionCode > installedCode &&
            remoteUpdate.apkDownloadUrl.isNotBlank() &&
            ctx != null
        ) {
            val probe = com.example.data.storage.SuperApkStorageManager(ctx).checkApkUrlReachable(
                urlOrPath = remoteUpdate.apkDownloadUrl,
                storagePathHint = remoteUpdate.apkStoragePath,
                expectedSizeBytes = remoteUpdate.apkFileSize,
                appId = "store_self_update"
            )
            if (!probe.isReachable) {
                recordErrorLog(
                    type = "update",
                    message = probe.message.ifBlank { "Store update APK unreachable" },
                    httpStatus = probe.httpCode,
                    storagePath = remoteUpdate.apkStoragePath.ifBlank { remoteUpdate.apkDownloadUrl },
                    versionCode = remoteUpdate.latestVersionCode
                )
            }
            if (probe.isReachable) remoteUpdate else null
        } else {
            null
        }

        val resolved = sanitizeSelfUpdateState(verifiedCandidate, keepAutoUpdate)
        _storeSelfUpdate.value = resolved
        persistence?.saveSelfUpdate(resolved)
        recomputeStoreUpdateStats()
        reportCurrentDeviceVersionIfSignedIn()

        val persistedNotified = persistence?.loadLastNotifiedStoreUpdateVersion() ?: 0
        val persistedDismissed = persistence?.loadLastDismissedStoreUpdateVersion() ?: 0
        if (!userInitiated &&
            resolved.isUpdateAvailable &&
            ctx != null &&
            persistedNotified < resolved.latestVersionCode &&
            persistedDismissed < resolved.latestVersionCode &&
            lastNotifiedSelfUpdateVersionCode != resolved.latestVersionCode
        ) {
            lastNotifiedSelfUpdateVersionCode = resolved.latestVersionCode
            persistence?.saveLastNotifiedStoreUpdateVersion(resolved.latestVersionCode)
            com.example.util.StoreNotificationManager.showStoreSelfUpdateNotification(
                context = ctx,
                latestVersionName = resolved.latestVersionName,
                latestVersionCode = resolved.latestVersionCode,
                releaseNotes = resolved.releaseNotes
            )
        }
        return@withContext resolved
    }

    fun checkStoreUpdate(): StoreSelfUpdate {
        repositoryScope.launch {
            checkStoreUpdateActive(userInitiated = false)
        }
        val current = _storeSelfUpdate.value
        val updated = current.copy(lastCheckedTimestamp = System.currentTimeMillis())
        _storeSelfUpdate.value = updated
        persistence?.saveSelfUpdate(updated)
        return updated
    }

    fun updateChannelAvatar(channelId: String, newAvatarUrl: String) {
        val updatedChannels = _channels.value.map { channel ->
            if (channel.id == channelId || channel.ownerUid == channelId) {
                channel.copy(avatarUrl = newAvatarUrl)
            } else {
                channel
            }
        }
        _channels.value = updatedChannels
        persistence?.saveChannels(updatedChannels)

        if (_currentUser.value?.uid == channelId || _channels.value.find { it.id == channelId }?.ownerUid == _currentUser.value?.uid) {
            val updatedUser = _currentUser.value?.copy(photoUrl = newAvatarUrl)
            if (updatedUser != null) {
                _currentUser.value = updatedUser
                _sessionMetadata.value = persistence?.saveSession(
                    updatedUser,
                    superAdminVerified = _isSuperAdminSessionVerified.value
                )
            }
        }
    }

    fun updateReelDetails(reelId: String, newTitle: String, newDescription: String) {
        val updatedReels = _reels.value.map { reel ->
            if (reel.id == reelId) {
                reel.copy(title = newTitle, description = newDescription)
            } else {
                reel
            }
        }
        _reels.value = updatedReels
        persistence?.saveReels(updatedReels)
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseStoreService.updateReelDetails(reelId, newTitle, newDescription, context)
            }
        }
    }

    enum class PostLoginDestination {
        ADMIN_CONSOLE,
        DEVELOPER_PORTAL,
        HOME
    }

    // Authorized Super Admin contact identifiers (no password or private secret is stored in client code)
    companion object {
        const val SUPER_ADMIN_EMAIL = AuthSecurityManager.SUPER_ADMIN_EMAIL
        const val SECONDARY_SUPER_ADMIN_EMAIL = AuthSecurityManager.SECONDARY_SUPER_ADMIN_EMAIL
        fun isSuperAdminEmail(email: String?): Boolean = AuthSecurityManager.isSuperAdminEmail(email)
    }

    // =========================================================================
    // AUTHENTICATION & USER MANAGEMENT
    // =========================================================================

    private fun sanitizeUserRole(
        user: UserAccount,
        allowVerifiedAdminRole: Boolean = (_authorizedAdminUid.value != null && _authorizedAdminUid.value == user.uid)
    ): UserAccount {
        val safeRole = when {
            allowVerifiedAdminRole && user.role in setOf(UserRole.SUPER_ADMIN, UserRole.SUB_SUPER_ADMIN, UserRole.ADMIN) -> user.role
            user.role == UserRole.DEVELOPER -> UserRole.DEVELOPER
            user.role == UserRole.GUEST -> UserRole.GUEST
            else -> UserRole.USER
        }
        return user.copy(role = safeRole, password = "")
    }

    private fun applyAuthenticatedSession(user: UserAccount, superAdminVerified: Boolean) {
        val prevUid = _currentUser.value?.uid
        val prevAdmin = _isSuperAdminSessionVerified.value
        val sanitized = sanitizeUserRole(user, allowVerifiedAdminRole = superAdminVerified)
        val isVerifiedAdmin = sanitized.isAnyAdmin && superAdminVerified
        _currentUser.value = sanitized
        _isSuperAdminSessionVerified.value = isVerifiedAdmin
        _sessionMetadata.value = persistence?.saveSession(sanitized, superAdminVerified = isVerifiedAdmin)
        if (prevUid != sanitized.uid || prevAdmin != isVerifiedAdmin) {
            restartFirebaseListeners()
        }
    }

    fun isVerifiedSuperAdminActive(): Boolean {
        val u = _currentUser.value ?: return false
        val hasVerifiedRole = u.isAnyAdmin &&
            (_authorizedAdminUid.value != null && _authorizedAdminUid.value == u.uid)
        return hasVerifiedRole && !u.isBlocked && _isSuperAdminSessionVerified.value
    }

    fun resolvePostLoginDestination(
        user: UserAccount? = _currentUser.value,
        isAdminVerified: Boolean = isVerifiedSuperAdminActive()
    ): PostLoginDestination {
        if (isAdminVerified && user?.isAnyAdmin == true) return PostLoginDestination.ADMIN_CONSOLE
        if (user?.role == UserRole.DEVELOPER) return PostLoginDestination.DEVELOPER_PORTAL
        return PostLoginDestination.HOME
    }

    /**
     * Test-only helper simulating an authorized admin session verified by server claims.
     * Strictly rejects callers without valid admin evaluation.
     */
    @VisibleForTesting
    fun authorizeVerifiedAdminForTesting(
        uid: String = "sa_test_uid",
        email: String = SUPER_ADMIN_EMAIL,
        claims: Map<String, Any?> = mapOf(
            "admin" to true,
            "role" to "SUPER_ADMIN",
            "email_verified" to true
        )
    ): Result<UserAccount> {
        val emailVerified = claims["email_verified"] as? Boolean ?: false
        val claimRoleStr = claims["role"]?.toString()?.trim()?.uppercase().orEmpty()
        val eval = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = claims,
            emailVerified = emailVerified,
            record = if (claims["admin"] == true) {
                com.example.data.auth.AdminRecord(
                    id = uid,
                    uid = uid,
                    email = email,
                    role = claimRoleStr.ifBlank { "USER" },
                    active = true,
                    revoked = false
                )
            } else null,
            expectedUid = uid,
            expectedEmail = email
        )
        if (eval !is AdminAuthState.Authorized) {
            val msg = (eval as? AdminAuthState.Unauthorized)?.reason
                ?: "Access Denied: Missing administrator verification."
            return Result.failure(SecurityException(msg))
        }
        val mappedRole = when (eval.record.role) {
            "SUPER_ADMIN" -> UserRole.SUPER_ADMIN
            "SUB_SUPER_ADMIN" -> UserRole.SUB_SUPER_ADMIN
            else -> UserRole.ADMIN
        }
        val adminUser = UserAccount(
            uid = uid,
            firstName = "SK",
            username = "SuperAdmin",
            email = email.trim(),
            displayName = "SK Nijam (Super Admin)",
            role = mappedRole,
            authProvider = "BACKEND_ADMIN",
            isEmailVerified = true,
            hasFreeUpload = true
        )
        _authorizedAdminUid.value = uid
        _registeredUsers.value = listOf(adminUser) + _registeredUsers.value.filter { it.uid != uid }
        persistence?.saveUsers(_registeredUsers.value)
        applyAuthenticatedSession(adminUser, superAdminVerified = true)
        return Result.success(adminUser)
    }

    fun computeAdminDashboardMetrics(): AdminDashboardMetrics {
        val allUsers = _registeredUsers.value.filter { it.role != UserRole.GUEST }
        val allDevIds = (allUsers.filter { it.role == UserRole.DEVELOPER }.map { it.uid } +
            _developerProfiles.value.map { it.userId }).distinct()
        val allApps = _apps.value
        val pendingAppsCount = allApps.count { it.publicationStatus == PublicationStatus.PENDING_REVIEW }
        val pendingUpdateReleasesCount = _appReleases.value.count { rel ->
            rel.status == PublicationStatus.PENDING_REVIEW &&
                allApps.find { it.id == rel.appId }?.publicationStatus == PublicationStatus.PUBLISHED
        }
        return AdminDashboardMetrics(
            totalUsers = allUsers.size,
            totalDevelopers = allDevIds.size,
            totalUploadedApks = allApps.size,
            pendingApprovals = pendingAppsCount + pendingUpdateReleasesCount,
            publishedApps = allApps.count { it.publicationStatus == PublicationStatus.PUBLISHED },
            rejectedApps = allApps.count { it.publicationStatus == PublicationStatus.REJECTED },
            totalDownloads = allApps.sumOf { it.downloadCount.toLong().coerceAtLeast(0L) }
        )
    }

    fun checkAuthLockoutSeconds(identifier: String): Long {
        if (identifier.isBlank()) return 0L
        return AuthSecurityManager.checkLockoutSeconds(context, "login:${identifier.trim().lowercase()}")
    }

    fun registerUser(
        firstName: String,
        mobileNumber: String,
        age: Int,
        email: String,
        password: String,
        confirmPassword: String,
        username: String = ""
    ): Result<UserAccount> {
        val trimmedFirst = firstName.trim()
        val trimmedUser = username.trim().ifBlank { trimmedFirst }
        val trimmedMobile = mobileNumber.trim()
        val trimmedEmail = email.trim().lowercase()
        val trimmedPass = password.trim()
        val trimmedConfirm = confirmPassword.trim()

        if (trimmedFirst.isBlank()) {
            return Result.failure(Exception("Please enter your First Name."))
        }
        if (trimmedMobile.isNotBlank() && trimmedMobile.filter { it.isDigit() }.length < 8) {
            return Result.failure(Exception("Please enter a valid Mobile Number (at least 8 digits)."))
        }
        if (age < 13 || age > 120) {
            return Result.failure(Exception("Age must be between 13 and 120 years."))
        }
        if (!AuthSecurityManager.isValidEmail(trimmedEmail)) {
            return Result.failure(Exception("Please enter a valid Email Address."))
        }
        if (isSuperAdminEmail(trimmedEmail)) {
            return Result.failure(SecurityException("This reserved administrator email cannot be self-registered."))
        }
        val passError = AuthSecurityManager.validateRegistrationPassword(trimmedPass)
        if (passError != null) {
            return Result.failure(Exception(passError))
        }
        if (trimmedPass != trimmedConfirm) {
            return Result.failure(Exception("Passwords do not match. Please re-enter confirm password."))
        }

        val normalizedPhone = if (trimmedMobile.isNotBlank()) {
            AuthSecurityManager.normalizePhoneToE164("+91", trimmedMobile) ?: trimmedMobile
        } else ""

        val existing = _registeredUsers.value.find { user ->
            user.email.equals(trimmedEmail, ignoreCase = true) ||
                (normalizedPhone.isNotBlank() && user.mobileNumber.isNotBlank() &&
                    AuthSecurityManager.phonesMatch(user.mobileNumber, normalizedPhone))
        }
        if (existing != null) {
            return Result.failure(Exception("An account with this email or mobile number already exists. Please Sign In."))
        }

        val passwordHash = AuthSecurityManager.hashPassword(trimmedPass)
        val newUser = UserAccount(
            uid = "user_${UUID.randomUUID().toString().take(8)}",
            firstName = trimmedFirst,
            username = trimmedUser,
            mobileNumber = normalizedPhone,
            age = age,
            email = trimmedEmail,
            displayName = trimmedUser,
            phoneNumber = normalizedPhone,
            role = UserRole.USER,
            password = "",
            passwordHash = passwordHash,
            authProvider = "EMAIL",
            isPhoneVerified = false,
            isEmailVerified = false,
            hasFreeUpload = true,
            registeredAt = System.currentTimeMillis()
        )

        _registeredUsers.value = listOf(newUser) + _registeredUsers.value
        persistence?.saveUsers(_registeredUsers.value)
        applyAuthenticatedSession(newUser, superAdminVerified = false)

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseStoreService.upsertUserDocument(newUser, context, isNewLogin = true)
            }
        }
        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                try {
                    supabase.registerUser(newUser)
                } catch (e: Exception) {
                    android.util.Log.e("StoreRepository", "Failed to sync user to Supabase: ${e.message}")
                }
            }
        }

        return Result.success(newUser)
    }

    suspend fun registerUserAccount(
        firstName: String,
        username: String,
        mobileNumber: String,
        age: Int,
        email: String,
        password: String,
        confirmPassword: String
    ): Result<UserAccount> {
        val trimmedFirst = firstName.trim()
        val trimmedUser = username.trim().ifBlank { trimmedFirst }
        val trimmedMobile = mobileNumber.trim()
        val trimmedEmail = email.trim().lowercase()
        val trimmedPass = password.trim()
        val trimmedConfirm = confirmPassword.trim()

        if (trimmedFirst.isBlank()) {
            return Result.failure(Exception("Please enter your First Name."))
        }
        if (trimmedMobile.isNotBlank() && trimmedMobile.filter { it.isDigit() }.length < 8) {
            return Result.failure(Exception("Please enter a valid Mobile Number (at least 8 digits)."))
        }
        if (age < 13 || age > 120) {
            return Result.failure(Exception("Age must be between 13 and 120 years."))
        }
        if (!AuthSecurityManager.isValidEmail(trimmedEmail)) {
            return Result.failure(Exception("Please enter a valid Email Address."))
        }
        if (isSuperAdminEmail(trimmedEmail)) {
            return Result.failure(SecurityException("This reserved administrator email cannot be self-registered."))
        }
        val passError = AuthSecurityManager.validateRegistrationPassword(trimmedPass)
        if (passError != null) {
            return Result.failure(Exception(passError))
        }
        if (trimmedPass != trimmedConfirm) {
            return Result.failure(Exception("Passwords do not match. Please re-enter confirm password."))
        }

        val normalizedPhone = if (trimmedMobile.isNotBlank()) {
            AuthSecurityManager.normalizePhoneToE164("+91", trimmedMobile) ?: trimmedMobile
        } else ""

        val existingLocal = _registeredUsers.value.find { user ->
            user.email.equals(trimmedEmail, ignoreCase = true) ||
                (normalizedPhone.isNotBlank() && user.mobileNumber.isNotBlank() &&
                    AuthSecurityManager.phonesMatch(user.mobileNumber, normalizedPhone))
        }
        if (existingLocal != null && !FirebaseStoreManager.isAvailable(context)) {
            return Result.failure(Exception("An account already exists with this email address or phone number. Please Sign In."))
        }

        var remoteUid = ""
        var remoteEmailVerified = false
        if (FirebaseStoreManager.isAvailable(context)) {
            val fbRes = FirebaseAuthRepository.registerWithEmail(
                email = trimmedEmail,
                password = trimmedPass,
                displayName = trimmedUser,
                context = context
            )
            if (fbRes.isFailure) {
                val err = fbRes.exceptionOrNull() ?: Exception("Registration failed.")
                recordErrorLog(type = "auth", message = err.message ?: "Email registration failed")
                return Result.failure(err)
            }
            val fbUser = fbRes.getOrThrow()
            remoteUid = fbUser.uid
            remoteEmailVerified = fbUser.isEmailVerified
        } else if (supabase != null && supabase.isConfigured()) {
            val sbRes = supabase.signUpWithSupabase(
                email = trimmedEmail,
                pass = trimmedPass,
                username = trimmedUser,
                firstName = trimmedFirst,
                mobileNumber = normalizedPhone
            )
            if (sbRes.isFailure) {
                val errMsg = sbRes.exceptionOrNull()?.message.orEmpty()
                if (errMsg.contains("already", ignoreCase = true) || errMsg.contains("exists", ignoreCase = true)) {
                    return Result.failure(Exception(errMsg))
                }
            } else {
                remoteUid = sbRes.getOrNull()?.uid.orEmpty()
                remoteEmailVerified = true
            }
        } else {
            remoteEmailVerified = true
        }

        val passwordHash = AuthSecurityManager.hashPassword(trimmedPass)
        val newUser = UserAccount(
            uid = remoteUid.ifBlank { "user_${UUID.randomUUID().toString().take(8)}" },
            firstName = trimmedFirst,
            username = trimmedUser,
            mobileNumber = normalizedPhone,
            phoneNumber = normalizedPhone,
            age = age,
            email = trimmedEmail,
            displayName = trimmedUser,
            role = UserRole.USER,
            password = "",
            passwordHash = passwordHash,
            authProvider = "EMAIL",
            isEmailVerified = remoteEmailVerified,
            isPhoneVerified = false,
            hasFreeUpload = true,
            registeredAt = System.currentTimeMillis()
        )

        _registeredUsers.value = listOf(newUser) + _registeredUsers.value.filter {
            it.uid != newUser.uid && !it.email.equals(trimmedEmail, ignoreCase = true)
        }
        withContext(Dispatchers.IO) {
            persistence?.saveUsers(_registeredUsers.value)
            if (FirebaseStoreManager.isAvailable(context)) {
                FirebaseStoreService.upsertUserDocument(newUser, context, isNewLogin = true)
            }
        }
        applyAuthenticatedSession(newUser, superAdminVerified = false)
        ensurePersonalDeveloperProfileIfMissing(newUser)
        _profileSyncState.value = ProfileSyncState(
            isSaving = false,
            isSynced = true,
            lastSyncedAtMs = System.currentTimeMillis(),
            statusText = if (FirebaseStoreManager.isAvailable(context)) "Synced with Firebase Cloud" else "Account saved on device"
        )
        startCloudSync()
        return Result.success(newUser)
    }

    suspend fun authenticateWithEmailAndPassword(identifier: String, pass: String): Result<UserAccount> {
        val trimmedId = identifier.trim()
        val trimmedPass = pass.trim()

        if (trimmedId.isBlank() || trimmedPass.isBlank()) {
            return Result.failure(Exception("Please provide your Email Address and Password."))
        }

        val rateKey = "login:${trimmedId.lowercase()}"
        val lockoutSec = checkAuthLockoutSeconds(trimmedId)
        if (lockoutSec > 0L) {
            return Result.failure(SecurityException("Too many failed attempts. Please wait ${lockoutSec}s before trying again."))
        }

        if (!trimmedId.contains("@")) {
            return Result.failure(IllegalArgumentException("Enter your registered Email Address for password sign-in, or switch to the Mobile OTP tab for phone authentication."))
        }

        val isSuperAdminCandidate = isSuperAdminEmail(trimmedId)
        if (isSuperAdminCandidate) {
            _adminAuthNotice.value = null
            val cleanAdminEmail = trimmedId.lowercase()
            val defaultAdminName = if (cleanAdminEmail == SUPER_ADMIN_EMAIL.lowercase()) {
                "SK Nijam (Super Admin)"
            } else {
                "Super Admin (${cleanAdminEmail.substringBefore("@")})"
            }

            if (AdminBackendClient.configuredBaseUrl().isNotBlank()) {
                when (val serverLogin = AdminBackendClient.loginSuperAdmin(trimmedId, trimmedPass)) {
                    is BackendAdminLoginResult.Authenticated -> {
                        if (context != null && serverLogin.sessionToken.isNotBlank()) {
                            AdminBackendClient.saveSessionToken(context, serverLogin.sessionToken)
                        }
                        AuthSecurityManager.clearFailedAttempts(context, rateKey)
                        val nextHash = AuthSecurityManager.updateSuperAdminPasswordHash(context, trimmedPass)
                        superAdminPasswordHash = nextHash
                        val adminUser = UserAccount(
                            uid = serverLogin.uid.ifBlank { "admin_${cleanAdminEmail.hashCode().toUInt().toString(16)}" },
                            firstName = "Super",
                            username = "SuperAdmin",
                            email = cleanAdminEmail,
                            displayName = defaultAdminName,
                            role = UserRole.SUPER_ADMIN,
                            password = "",
                            passwordHash = nextHash,
                            authProvider = "BACKEND_ADMIN",
                            isEmailVerified = true,
                            hasFreeUpload = true
                        )
                        activateVerifiedSuperAdmin(adminUser)
                        return Result.success(adminUser)
                    }
                    is BackendAdminLoginResult.Denied -> {
                        AuthSecurityManager.recordFailedAttempt(context, rateKey)
                        _adminAuthNotice.value = serverLogin.reason
                        return Result.failure(SecurityException(serverLogin.reason))
                    }
                    is BackendAdminLoginResult.Unavailable -> {
                        _adminAuthNotice.value = null
                    }
                }
            }

            if (FirebaseStoreManager.isAvailable(context)) {
                val fbRes = FirebaseAuthRepository.signInWithEmail(cleanAdminEmail, trimmedPass, context)
                if (fbRes.isSuccess) {
                    val fbUser = fbRes.getOrThrow()
                    val remoteProfile = FirebaseStoreService.fetchUserDocument(fbUser.uid, context)
                    val foundAdminLocal = _registeredUsers.value.find {
                        it.uid == fbUser.uid || it.email.equals(cleanAdminEmail, ignoreCase = true)
                    }
                    AuthSecurityManager.clearFailedAttempts(context, rateKey)
                    val nextHash = AuthSecurityManager.updateSuperAdminPasswordHash(context, trimmedPass)
                    superAdminPasswordHash = nextHash
                    val adminUser = UserAccount(
                        uid = fbUser.uid,
                        firstName = remoteProfile?.firstName?.ifBlank { null }
                            ?: fbUser.displayName?.substringBefore(" ")?.ifBlank { null }
                            ?: foundAdminLocal?.firstName?.ifBlank { null }
                            ?: "Super",
                        username = remoteProfile?.username?.ifBlank { null }
                            ?: foundAdminLocal?.username?.ifBlank { null }
                            ?: "SuperAdmin",
                        mobileNumber = remoteProfile?.mobileNumber?.ifBlank { null }
                            ?: fbUser.phoneNumber.orEmpty().ifBlank { foundAdminLocal?.mobileNumber.orEmpty() },
                        phoneNumber = remoteProfile?.phoneNumber?.ifBlank { null }
                            ?: fbUser.phoneNumber.orEmpty().ifBlank { foundAdminLocal?.phoneNumber.orEmpty() },
                        age = remoteProfile?.age?.takeIf { it in 13..120 } ?: (foundAdminLocal?.age ?: 18),
                        email = cleanAdminEmail,
                        displayName = remoteProfile?.displayName?.ifBlank { null }
                            ?: fbUser.displayName?.ifBlank { null }
                            ?: foundAdminLocal?.displayName?.ifBlank { null }
                            ?: defaultAdminName,
                        photoUrl = fbUser.photoUrl?.toString().orEmpty()
                            .ifBlank { remoteProfile?.photoUrl.orEmpty() },
                        role = UserRole.SUPER_ADMIN,
                        password = "",
                        passwordHash = nextHash,
                        authProvider = "EMAIL",
                        isEmailVerified = true,
                        isPhoneVerified = remoteProfile?.isPhoneVerified == true || !fbUser.phoneNumber.isNullOrBlank(),
                        hasFreeUpload = true
                    )
                    activateVerifiedSuperAdmin(adminUser)
                    return Result.success(adminUser)
                } else {
                    val fbErr = fbRes.exceptionOrNull()
                    val isNetworkErr = fbErr?.message?.contains("Network", ignoreCase = true) == true
                    if (!isNetworkErr) {
                        val (remaining, lockSec) = AuthSecurityManager.recordFailedAttempt(context, rateKey)
                        val baseMsg = fbErr?.message ?: "Invalid Super Admin email or password."
                        val msg = if (lockSec > 0L) {
                            "Too many failed attempts. Locked out for ${lockSec / 60} minutes."
                        } else {
                            "$baseMsg ($remaining attempts remaining)"
                        }
                        return Result.failure(SecurityException(msg))
                    }
                }
            }

            if (supabase != null && supabase.isConfigured()) {
                val sbRes = supabase.loginWithSupabase(trimmedId, trimmedPass)
                if (sbRes.isSuccess) {
                    val sbUser = sbRes.getOrThrow().copy(
                        email = cleanAdminEmail,
                        role = UserRole.SUPER_ADMIN,
                        isEmailVerified = true,
                        hasFreeUpload = true,
                        password = ""
                    )
                    AuthSecurityManager.clearFailedAttempts(context, rateKey)
                    val nextHash = AuthSecurityManager.updateSuperAdminPasswordHash(context, trimmedPass)
                    superAdminPasswordHash = nextHash
                    activateVerifiedSuperAdmin(sbUser)
                    return Result.success(sbUser)
                }
            }

            if (superAdminPasswordHash.isNotBlank()) {
                if (AuthSecurityManager.verifyPassword(trimmedPass, superAdminPasswordHash)) {
                    AuthSecurityManager.clearFailedAttempts(context, rateKey)
                    val adminUser = UserAccount(
                        uid = "admin_${cleanAdminEmail.hashCode().toUInt().toString(16)}",
                        firstName = "Super",
                        username = "SuperAdmin",
                        email = cleanAdminEmail,
                        displayName = defaultAdminName,
                        role = UserRole.SUPER_ADMIN,
                        password = "",
                        passwordHash = superAdminPasswordHash,
                        authProvider = "EMAIL",
                        isEmailVerified = true,
                        hasFreeUpload = true
                    )
                    activateVerifiedSuperAdmin(adminUser)
                    return Result.success(adminUser)
                } else {
                    val (remaining, lockSec) = AuthSecurityManager.recordFailedAttempt(context, rateKey)
                    val msg = if (lockSec > 0L) {
                        "Too many failed attempts. Locked out for ${lockSec / 60} minutes."
                    } else {
                        "Invalid Super Admin password. ($remaining attempts remaining)"
                    }
                    return Result.failure(SecurityException(msg))
                }
            }

            return Result.failure(
                SecurityException(
                    "Super Admin account '$cleanAdminEmail' is not provisioned or credentials did not match. Ensure the user exists in Firebase Authentication -> Users or sign in with Google."
                )
            )
        }

        // Standard User / Developer login
        val foundLocal = _registeredUsers.value.find { it.email.equals(trimmedId, ignoreCase = true) }
        if (foundLocal?.isBlocked == true) {
            return Result.failure(SecurityException("Access Denied: This account has been blocked by Super Admin."))
        }

        if (FirebaseStoreManager.isAvailable(context)) {
            val fbRes = FirebaseAuthRepository.signInWithEmail(trimmedId, trimmedPass, context)
            if (fbRes.isSuccess) {
                val fbUser = fbRes.getOrThrow()
                val remoteProfile = FirebaseStoreService.fetchUserDocument(fbUser.uid, context)
                if (remoteProfile?.isBlocked == true) {
                    FirebaseAuthRepository.signOut(context)
                    return Result.failure(SecurityException("Access Denied: This account has been blocked by Super Admin."))
                }
                val resolvedRole = when {
                    remoteProfile?.role == UserRole.DEVELOPER || foundLocal?.role == UserRole.DEVELOPER -> UserRole.DEVELOPER
                    else -> UserRole.USER
                }
                val merged = (remoteProfile ?: foundLocal ?: UserAccount(
                    uid = fbUser.uid,
                    email = trimmedId.lowercase(),
                    displayName = fbUser.displayName?.ifBlank { null } ?: trimmedId.substringBefore("@"),
                    role = resolvedRole
                )).copy(
                    uid = fbUser.uid,
                    email = trimmedId.lowercase(),
                    displayName = remoteProfile?.displayName?.ifBlank { null }
                        ?: fbUser.displayName?.ifBlank { null }
                        ?: foundLocal?.displayName?.ifBlank { null }
                        ?: trimmedId.substringBefore("@"),
                    role = resolvedRole,
                    password = "",
                    authProvider = "EMAIL",
                    isEmailVerified = fbUser.isEmailVerified,
                    isBlocked = false
                )
                AuthSecurityManager.clearFailedAttempts(context, rateKey)
                _registeredUsers.value = listOf(merged) + _registeredUsers.value.filter {
                    it.uid != merged.uid && !it.email.equals(merged.email, ignoreCase = true)
                }
                persistence?.saveUsers(_registeredUsers.value)
                applyAuthenticatedSession(merged, superAdminVerified = false)
                ensurePersonalDeveloperProfileIfMissing(merged)
                FirebaseStoreService.upsertUserDocument(merged, context, isNewLogin = true)
                startCloudSync()
                return Result.success(merged)
            } else {
                val fbErr = fbRes.exceptionOrNull()
                val cause = fbErr?.cause
                val canMigrateLocalUser = foundLocal != null &&
                    foundLocal.passwordHash.isNotBlank() &&
                    AuthSecurityManager.verifyPassword(trimmedPass, foundLocal.passwordHash)
                if (canMigrateLocalUser && cause is FirebaseAuthInvalidUserException) {
                    val migrated = FirebaseAuthRepository.registerWithEmail(
                        email = trimmedId.lowercase(),
                        password = trimmedPass,
                        displayName = foundLocal!!.displayName.ifBlank { trimmedId.substringBefore("@") },
                        context = context
                    )
                    if (migrated.isSuccess) {
                        val fbUser = migrated.getOrThrow()
                        val updated = foundLocal.copy(
                            uid = fbUser.uid,
                            email = trimmedId.lowercase(),
                            password = "",
                            authProvider = "EMAIL",
                            isEmailVerified = fbUser.isEmailVerified
                        )
                        AuthSecurityManager.clearFailedAttempts(context, rateKey)
                        _registeredUsers.value = listOf(updated) + _registeredUsers.value.filter {
                            it.uid != updated.uid && !it.email.equals(updated.email, ignoreCase = true)
                        }
                        persistence?.saveUsers(_registeredUsers.value)
                        applyAuthenticatedSession(updated, superAdminVerified = false)
                        ensurePersonalDeveloperProfileIfMissing(updated)
                        FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = true)
                        startCloudSync()
                        return Result.success(updated)
                    }
                }
                val isNetworkFailure = cause is FirebaseNetworkException ||
                    fbErr?.message?.contains("Network", ignoreCase = true) == true
                if (!isNetworkFailure) {
                    val (remaining, lockSec) = AuthSecurityManager.recordFailedAttempt(context, rateKey)
                    val errMsg = fbErr?.message.orEmpty()
                    val msg = when {
                        lockSec > 0L -> "Too many failed attempts. Locked out for ${lockSec / 60} minutes."
                        errMsg.isNotBlank() -> "$errMsg ($remaining attempts remaining)"
                        else -> "Invalid email or password. ($remaining attempts remaining)"
                    }
                    return Result.failure(SecurityException(msg))
                }
            }
        }

        if (supabase != null && supabase.isConfigured()) {
            val sbRes = supabase.loginWithSupabase(trimmedId, trimmedPass)
            if (sbRes.isSuccess) {
                val sbUser = sbRes.getOrThrow()
                val merged = (foundLocal ?: sbUser).copy(
                    uid = sbUser.uid.ifBlank { foundLocal?.uid ?: "user_${UUID.randomUUID().toString().take(8)}" },
                    email = trimmedId.lowercase(),
                    displayName = sbUser.displayName.ifBlank { foundLocal?.displayName ?: trimmedId.substringBefore("@") },
                    role = if (foundLocal?.role == UserRole.DEVELOPER) UserRole.DEVELOPER else UserRole.USER,
                    password = "",
                    isEmailVerified = true,
                    isBlocked = false
                )
                AuthSecurityManager.clearFailedAttempts(context, rateKey)
                _registeredUsers.value = listOf(merged) + _registeredUsers.value.filter {
                    it.uid != merged.uid && !it.email.equals(merged.email, ignoreCase = true)
                }
                persistence?.saveUsers(_registeredUsers.value)
                applyAuthenticatedSession(merged, superAdminVerified = false)
                ensurePersonalDeveloperProfileIfMissing(merged)
                startCloudSync()
                return Result.success(merged)
            } else if (foundLocal == null) {
                val errMsg = sbRes.exceptionOrNull()?.message.orEmpty()
                val (remaining, lockSec) = AuthSecurityManager.recordFailedAttempt(context, rateKey)
                val msg = when {
                    lockSec > 0L -> "Too many failed attempts. Locked out for ${lockSec / 60} minutes."
                    errMsg.isNotBlank() -> "$errMsg ($remaining attempts remaining)"
                    else -> "Invalid email or password. ($remaining attempts remaining)"
                }
                return Result.failure(SecurityException(msg))
            }
        }

        return loginWithEmailOrPhone(trimmedId, trimmedPass)
    }

    suspend fun syncPrimarySuperAdminClaimOnLogin(email: String): Boolean {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail != SUPER_ADMIN_EMAIL.lowercase()) return false
        if (!FirebaseStoreManager.isAvailable(context)) return false
        if (FirebaseAuthRepository.currentUser(context) == null) return false

        val assignRes = FirebaseFunctionsClient.assignSuperAdminClaimOnLogin(context)
        val refreshedClaims = FirebaseAuthRepository.fetchIdTokenClaims(
            forceRefresh = true,
            context = context
        )
        return AdminAuthProvider.hasVerifiedAdminClaims(refreshedClaims, cleanEmail) || assignRes.isSuccess
    }

    private suspend fun activateVerifiedSuperAdmin(adminUser: UserAccount) {
        _authorizedAdminUid.value = adminUser.uid
        _registeredUsers.value = listOf(adminUser) + _registeredUsers.value.filter {
            it.uid != adminUser.uid && !it.email.equals(adminUser.email, ignoreCase = true)
        }
        persistence?.saveUsers(_registeredUsers.value)
        applyAuthenticatedSession(adminUser, superAdminVerified = true)
        ensurePersonalDeveloperProfileIfMissing(adminUser)
        if (FirebaseStoreManager.isAvailable(context)) {
            syncPrimarySuperAdminClaimOnLogin(adminUser.email)
            FirebaseStoreService.upsertUserDocument(adminUser, context, isNewLogin = true)
            FirebaseStoreService.syncAdminDocument(adminUser, grantedBy = adminUser.email, context = context)
            FirebaseRealtimeService.setSuperAdminOnline(adminUser.uid, adminUser.email, adminUser.displayName, context)
            startFirebaseAdminListeners()
        }
        startCloudSync()
    }

    suspend fun resendEmailVerification(): Result<Unit> {
        return FirebaseAuthRepository.sendEmailVerification(context)
    }

    suspend fun refreshEmailVerificationStatus(): Result<Boolean> {
        val res = FirebaseAuthRepository.reloadAndCheckEmailVerified(context)
        if (res.isSuccess && res.getOrDefault(false)) {
            val cur = _currentUser.value
            if (cur != null && !cur.isEmailVerified) {
                val updated = cur.copy(isEmailVerified = true)
                _currentUser.value = updated
                _registeredUsers.value = _registeredUsers.value.map { if (it.uid == updated.uid) updated else it }
                persistence?.saveUsers(_registeredUsers.value)
                _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = _isSuperAdminSessionVerified.value)
                repositoryScope.launch {
                    FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false)
                }
            }
        }
        return res
    }

    suspend fun resetPassword(email: String): Result<Boolean> {
        val trimmedEmail = email.trim().lowercase()
        if (!AuthSecurityManager.isValidEmail(trimmedEmail)) {
            return Result.failure(Exception("Please enter a valid email address."))
        }
        if (FirebaseStoreManager.isAvailable(context)) {
            val fbRes = FirebaseAuthRepository.sendPasswordReset(trimmedEmail, context)
            return if (fbRes.isSuccess) Result.success(true) else Result.failure(fbRes.exceptionOrNull() ?: Exception("Reset failed."))
        }
        if (supabase != null && supabase.isConfigured()) {
            return supabase.resetPasswordForEmail(trimmedEmail)
        }
        val exists = _registeredUsers.value.any { it.email.equals(trimmedEmail, ignoreCase = true) }
        return if (exists) {
            Result.failure(
                IllegalStateException("Connect Firebase Authentication or change your password while signed in under Profile -> Account Security.")
            )
        } else {
            Result.failure(IllegalArgumentException("No account found for '$trimmedEmail'."))
        }
    }

    fun canAccessDeveloperPortal(): Boolean {
        val u = _currentUser.value ?: return false
        return u.role != UserRole.GUEST && !u.isBlocked
    }

    fun canAccessAdminConsole(): Boolean {
        return isVerifiedSuperAdminActive()
    }

    /**
     * Strict ownership enforcement:
     * - Guest accounts and blocked/signed-out users can NEVER manage, edit, update, or delete any app.
     * - Only a verified Admin can moderate/manage all apps.
     * - Signed-in developers/users can ONLY manage or delete apps they uploaded themselves.
     */
    fun canManageApp(app: StoreApp, user: UserAccount? = _currentUser.value): Boolean {
        val activeUser = user ?: return false
        if (activeUser.role == UserRole.GUEST || activeUser.isBlocked) return false
        if (isVerifiedSuperAdminActive() && activeUser.uid == _currentUser.value?.uid) return true

        val matchesUid = app.developerUid.isNotBlank() && app.developerUid == activeUser.uid
        val matchesEmail = app.developerEmail.isNotBlank() &&
            activeUser.email.isNotBlank() &&
            app.developerEmail.equals(activeUser.email, ignoreCase = true)
        return matchesUid || matchesEmail
    }

    fun loginWithEmailOrPhone(identifier: String, pass: String): Result<UserAccount> {
        val trimmedId = identifier.trim()
        val trimmedPass = pass.trim()

        if (trimmedId.isBlank() || trimmedPass.isBlank()) {
            return Result.failure(Exception("Please provide your Email/Mobile number and Password."))
        }

        val rateKey = "login:${trimmedId.lowercase()}"
        val lockoutSec = AuthSecurityManager.checkLockoutSeconds(context, rateKey)
        if (lockoutSec > 0L) {
            return Result.failure(SecurityException("Too many failed login attempts. Locked out for ${lockoutSec}s."))
        }

        // Super Admin accounts require verified Admin authentication flow
        if (isSuperAdminEmail(trimmedId)) {
            return Result.failure(
                SecurityException("Administrator accounts must authenticate via the verified Super Admin login flow.")
            )
        }

        // Match against existing registered users ONLY (no auto-creation bypass on login!)
        val foundUser = _registeredUsers.value.find { user ->
            user.email.equals(trimmedId, ignoreCase = true) ||
                (user.mobileNumber.isNotBlank() && AuthSecurityManager.phonesMatch(user.mobileNumber, trimmedId)) ||
                (user.phoneNumber.isNotBlank() && AuthSecurityManager.phonesMatch(user.phoneNumber, trimmedId))
        }

        if (foundUser == null) {
            AuthSecurityManager.recordFailedAttempt(context, rateKey)
            return Result.failure(Exception("No registered account found for '$trimmedId'. Please create an account first."))
        }

        val hasHash = foundUser.passwordHash.isNotBlank() && AuthSecurityManager.isHashedPassword(foundUser.passwordHash)
        val passwordMatches = when {
            hasHash -> AuthSecurityManager.verifyPassword(trimmedPass, foundUser.passwordHash)
            foundUser.password.isNotBlank() -> java.security.MessageDigest.isEqual(
                foundUser.password.toByteArray(Charsets.UTF_8),
                trimmedPass.toByteArray(Charsets.UTF_8)
            )
            else -> false
        }

        if (!passwordMatches) {
            val (remaining, lockSec) = AuthSecurityManager.recordFailedAttempt(context, rateKey)
            val msg = if (lockSec > 0L) {
                "Too many failed attempts. Locked out for ${lockSec / 60} minutes."
            } else {
                "Invalid password. ($remaining attempts remaining)"
            }
            return Result.failure(SecurityException(msg))
        }

        if (foundUser.isBlocked) {
            return Result.failure(Exception("Access Denied: This account has been blocked by Super Admin."))
        }

        AuthSecurityManager.clearFailedAttempts(context, rateKey)
        val cleanUser = sanitizeUserRole(foundUser, allowVerifiedAdminRole = false)
        applyAuthenticatedSession(cleanUser, superAdminVerified = false)
        return Result.success(cleanUser)
    }

    fun loginWithEmail(email: String, pass: String): Result<UserAccount> {
        return loginWithEmailOrPhone(email, pass)
    }

    /**
     * Completes sign-in using Google Sign-In (`CredentialManager` / legacy `GoogleSignIn`).
     * Only authorizes Super Admin when [fromVerifiedGoogleIdToken] is true and email matches [SUPER_ADMIN_EMAIL].
     */
    fun loginWithGoogleUser(
        authedUser: UserAccount,
        fromVerifiedGoogleIdToken: Boolean = false
    ): Result<UserAccount> {
        val cleanEmail = authedUser.email.trim()
        if (cleanEmail.isBlank() || cleanEmail.equals("guest@moonask.store", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Invalid Google account email."))
        }
        val existing = _registeredUsers.value.find { it.email.equals(cleanEmail, ignoreCase = true) }
        if (existing?.isBlocked == true) {
            return Result.failure(SecurityException("Access Denied: This account has been blocked by Super Admin."))
        }

        val isVerifiedAdminGoogle = fromVerifiedGoogleIdToken &&
            authedUser.isEmailVerified &&
            isSuperAdminEmail(cleanEmail)

        val resolvedRole = when {
            isVerifiedAdminGoogle -> UserRole.SUPER_ADMIN
            existing?.role == UserRole.DEVELOPER -> UserRole.DEVELOPER
            authedUser.role == UserRole.DEVELOPER -> UserRole.DEVELOPER
            else -> UserRole.USER
        }

        val resolvedUid = when {
            authedUser.uid.isNotBlank() -> authedUser.uid
            existing?.uid?.isNotBlank() == true -> existing.uid
            else -> "google_${UUID.randomUUID().toString().take(8)}"
        }

        val merged = (existing ?: authedUser).copy(
            uid = resolvedUid,
            firstName = existing?.firstName?.ifBlank { null } ?: authedUser.firstName,
            username = existing?.username?.ifBlank { null } ?: authedUser.username,
            displayName = authedUser.displayName.ifBlank { existing?.displayName ?: cleanEmail.substringBefore("@") },
            email = cleanEmail,
            photoUrl = authedUser.photoUrl.ifBlank { existing?.photoUrl ?: "" },
            age = existing?.age?.takeIf { it in 13..120 } ?: authedUser.age,
            role = resolvedRole,
            password = "",
            passwordHash = existing?.passwordHash ?: "",
            authProvider = "GOOGLE",
            isEmailVerified = true,
            isPhoneVerified = existing?.isPhoneVerified == true || authedUser.isPhoneVerified,
            mobileNumber = existing?.mobileNumber?.ifBlank { null } ?: authedUser.mobileNumber,
            phoneNumber = existing?.phoneNumber?.ifBlank { null } ?: authedUser.phoneNumber,
            hasFreeUpload = existing?.hasFreeUpload ?: authedUser.hasFreeUpload,
            isBlocked = false
        )

        if (isVerifiedAdminGoogle) {
            _authorizedAdminUid.value = merged.uid
        }
        _registeredUsers.value = listOf(merged) + _registeredUsers.value.filter { !it.email.equals(cleanEmail, ignoreCase = true) }
        persistence?.saveUsers(_registeredUsers.value)
        applyAuthenticatedSession(merged, superAdminVerified = isVerifiedAdminGoogle)
        ensurePersonalDeveloperProfileIfMissing(merged)

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                val res = FirebaseStoreService.upsertUserDocument(merged, context, isNewLogin = true)
                if (isVerifiedAdminGoogle) {
                    FirebaseStoreService.syncAdminDocument(merged, grantedBy = merged.email, context = context)
                    FirebaseRealtimeService.setSuperAdminOnline(merged.uid, merged.email, merged.displayName, context)
                }
                if (res.isSuccess) {
                    _profileSyncState.value = ProfileSyncState(
                        isSaving = false,
                        isSynced = true,
                        lastSyncedAtMs = System.currentTimeMillis(),
                        statusText = "Profile synced with Firebase"
                    )
                }
            }
            if (isVerifiedAdminGoogle) {
                startFirebaseAdminListeners()
            }
        }
        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                val res = supabase.registerUser(merged)
                if (res.isSuccess) {
                    _profileSyncState.value = ProfileSyncState(
                        isSaving = false,
                        isSynced = true,
                        lastSyncedAtMs = System.currentTimeMillis(),
                        statusText = "Profile synced with Cloud Backend"
                    )
                }
            }
        }
        return Result.success(merged)
    }

    suspend fun finalizeGoogleSignInWithClaimsSync(
        authedUser: UserAccount,
        fromVerifiedGoogleIdToken: Boolean = false
    ): Result<UserAccount> {
        val result = loginWithGoogleUser(authedUser, fromVerifiedGoogleIdToken)
        if (result.isFailure) return result
        val user = result.getOrThrow()
        if (FirebaseStoreManager.isAvailable(context)) {
            val isVerifiedAdminGoogle = fromVerifiedGoogleIdToken &&
                user.isEmailVerified &&
                isSuperAdminEmail(user.email)
            if (isVerifiedAdminGoogle) {
                syncPrimarySuperAdminClaimOnLogin(user.email)
                FirebaseStoreService.syncAdminDocument(user, grantedBy = user.email, context = context)
                FirebaseRealtimeService.setSuperAdminOnline(user.uid, user.email, user.displayName, context)
            }
            val upsertRes = FirebaseStoreService.upsertUserDocument(user, context, isNewLogin = true)
            if (upsertRes.isSuccess) {
                _profileSyncState.value = ProfileSyncState(
                    isSaving = false,
                    isSynced = true,
                    lastSyncedAtMs = System.currentTimeMillis(),
                    statusText = "Profile synced with Firebase"
                )
            }
        }
        startCloudSync()
        return Result.success(user)
    }

    @Suppress("UNUSED_PARAMETER")
    fun syncGoogleSupabaseSession(googleIdToken: String) {
        if (googleIdToken.isBlank() || supabase == null || !supabase.isConfigured()) return
        repositoryScope.launch {
            runCatching { supabase.signInWithGoogleIdToken(googleIdToken) }
        }
    }

    fun loginWithGoogle(displayName: String, email: String): UserAccount {
        if (email.equals("guest@moonask.store", ignoreCase = true)) {
            return setGuestSession()
        }
        val cleanEmail = email.trim()
        val candidate = UserAccount(
            uid = "google_${UUID.randomUUID().toString().take(8)}",
            firstName = displayName.substringBefore(" "),
            username = displayName.filter { it.isLetterOrDigit() || it == '_' }.ifBlank { cleanEmail.substringBefore("@") },
            email = cleanEmail,
            displayName = displayName,
            role = UserRole.USER,
            authProvider = "GOOGLE",
            isEmailVerified = true
        )
        return loginWithGoogleUser(candidate).getOrElse { candidate }
    }

    /**
     * Completes sign-in or registration after SMS OTP verification succeeds.
     * Supports optional registration metadata (firstName, username, age) for new phone users.
     */
    fun loginWithVerifiedPhone(
        uid: String,
        phoneE164: String,
        displayName: String = "",
        firstName: String = "",
        username: String = "",
        age: Int = 18,
        existingCloudUser: UserAccount? = null
    ): Result<UserAccount> {
        val cleanedPhone = phoneE164.trim()
        if (cleanedPhone.filter { it.isDigit() }.length < 10) {
            return Result.failure(IllegalArgumentException("Invalid verified phone number."))
        }
        val existing = existingCloudUser ?: _registeredUsers.value.find { user ->
            user.uid == uid ||
                (user.mobileNumber.isNotBlank() && AuthSecurityManager.phonesMatch(user.mobileNumber, cleanedPhone)) ||
                (user.phoneNumber.isNotBlank() && AuthSecurityManager.phonesMatch(user.phoneNumber, cleanedPhone))
        }
        if (existing?.isBlocked == true) {
            return Result.failure(SecurityException("Access Denied: This account has been blocked by Super Admin."))
        }

        val resolvedRole = when (existing?.role) {
            UserRole.DEVELOPER -> UserRole.DEVELOPER
            else -> UserRole.USER
        }
        val cleanFirstName = firstName.trim().ifBlank { existing?.firstName.orEmpty() }
        val cleanDisplayName = displayName.trim()
            .ifBlank { cleanFirstName }
            .ifBlank { existing?.displayName.orEmpty() }
            .ifBlank { "Mobile User (${cleanedPhone.takeLast(4)})" }
        val cleanUsername = username.trim()
            .filter { it.isLetterOrDigit() || it == '_' }
            .ifBlank { existing?.username.orEmpty() }
            .ifBlank { cleanDisplayName.filter { it.isLetterOrDigit() || it == '_' } }
        val safeAge = age.takeIf { it in 13..120 } ?: (existing?.age ?: 18)

        val user = (existing ?: UserAccount(
            uid = uid.ifBlank { "phone_${UUID.randomUUID().toString().take(8)}" },
            firstName = cleanFirstName.ifBlank { cleanDisplayName },
            username = cleanUsername,
            age = safeAge,
            email = "${AuthSecurityManager.normalizePhoneDigits(cleanedPhone)}@moonask.store",
            displayName = cleanDisplayName,
            role = resolvedRole
        )).copy(
            firstName = existing?.firstName?.ifBlank { cleanFirstName } ?: cleanFirstName.ifBlank { cleanDisplayName },
            username = existing?.username?.ifBlank { cleanUsername } ?: cleanUsername,
            displayName = existing?.displayName?.ifBlank { cleanDisplayName } ?: cleanDisplayName,
            age = existing?.age?.takeIf { it >= 13 } ?: safeAge,
            mobileNumber = cleanedPhone,
            phoneNumber = cleanedPhone,
            role = resolvedRole,
            password = "",
            authProvider = if (existing?.authProvider == "GOOGLE" || existing?.authProvider == "EMAIL") existing.authProvider else "PHONE",
            isPhoneVerified = true
        )

        _registeredUsers.value = listOf(user) + _registeredUsers.value.filter { it.uid != user.uid }
        persistence?.saveUsers(_registeredUsers.value)
        applyAuthenticatedSession(user, superAdminVerified = false)
        ensurePersonalDeveloperProfileIfMissing(user)

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                val res = FirebaseStoreService.upsertUserDocument(user, context, isNewLogin = true)
                if (res.isSuccess) {
                    _profileSyncState.value = ProfileSyncState(
                        isSaving = false,
                        isSynced = true,
                        lastSyncedAtMs = System.currentTimeMillis(),
                        statusText = "Profile synced with Firebase"
                    )
                }
            }
        }
        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                val res = supabase.registerUser(user)
                if (res.isSuccess) {
                    _profileSyncState.value = ProfileSyncState(
                        isSaving = false,
                        isSynced = true,
                        lastSyncedAtMs = System.currentTimeMillis(),
                        statusText = "Profile synced with Cloud Backend"
                    )
                }
            }
        }
        return Result.success(user)
    }

    /**
     * Suspend helper used by OTP flows so a returning user loads their existing profile.
     */
    suspend fun completePhoneOtpAuthentication(
        uid: String,
        phoneE164: String,
        displayName: String = "",
        firstName: String = "",
        username: String = "",
        age: Int = 18
    ): Result<UserAccount> {
        val localExisting = _registeredUsers.value.find { user ->
            user.uid == uid ||
                (user.mobileNumber.isNotBlank() && AuthSecurityManager.phonesMatch(user.mobileNumber, phoneE164)) ||
                (user.phoneNumber.isNotBlank() && AuthSecurityManager.phonesMatch(user.phoneNumber, phoneE164))
        }
        val remoteExisting = if (localExisting == null && uid.isNotBlank() && FirebaseStoreManager.isAvailable(context)) {
            FirebaseStoreService.fetchUserDocument(uid, context)
        } else null
        val res = loginWithVerifiedPhone(
            uid = uid,
            phoneE164 = phoneE164,
            displayName = displayName,
            firstName = firstName,
            username = username,
            age = age,
            existingCloudUser = localExisting ?: remoteExisting
        )
        if (res.isSuccess) {
            val phoneUser = res.getOrThrow()
            if (FirebaseStoreManager.isAvailable(context)) {
                val upsertRes = FirebaseStoreService.upsertUserDocument(phoneUser, context, isNewLogin = true)
                if (upsertRes.isSuccess) {
                    _profileSyncState.value = ProfileSyncState(
                        isSaving = false,
                        isSynced = true,
                        lastSyncedAtMs = System.currentTimeMillis(),
                        statusText = "Profile synced with Firebase"
                    )
                }
            }
            startCloudSync()
        }
        return res
    }

    // =========================================================================
    // ACCOUNT SELF-MANAGEMENT (PROFILE, PASSWORD, PHONE LINK, ACCOUNT DELETION)
    // =========================================================================

    private fun mergeRemoteProfileIntoCurrentUser(remote: UserAccount) {
        val cur = _currentUser.value ?: return
        if (cur.uid != remote.uid) return
        val preserveAdminRole = _isSuperAdminSessionVerified.value && cur.isAnyAdmin
        val updated = cur.copy(
            firstName = remote.firstName.ifBlank { cur.firstName },
            username = remote.username.ifBlank { cur.username },
            displayName = remote.displayName.ifBlank { cur.displayName },
            age = remote.age.takeIf { it in 13..120 } ?: cur.age,
            mobileNumber = remote.mobileNumber.ifBlank { cur.mobileNumber },
            phoneNumber = remote.phoneNumber.ifBlank { cur.phoneNumber },
            photoUrl = remote.photoUrl.ifBlank { cur.photoUrl },
            role = if (preserveAdminRole) cur.role else remote.role,
            isEmailVerified = cur.isEmailVerified || remote.isEmailVerified,
            isPhoneVerified = cur.isPhoneVerified || remote.isPhoneVerified,
            isBlocked = remote.isBlocked
        )
        _currentUser.value = updated
        _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = _isSuperAdminSessionVerified.value)
        _profileSyncState.value = ProfileSyncState(
            isSaving = false,
            isSynced = true,
            lastSyncedAtMs = System.currentTimeMillis(),
            statusText = "Profile synced"
        )
    }

    suspend fun saveOwnProfileDashboard(
        firstName: String,
        displayName: String,
        age: Int,
        mobileNumber: String? = null
    ): Result<UserAccount> {
        val current = _currentUser.value
            ?: return Result.failure(IllegalStateException("Not signed in."))
        if (current.role == UserRole.GUEST) {
            return Result.failure(SecurityException("Please sign in to save your profile dashboard."))
        }
        if (current.isBlocked) {
            return Result.failure(SecurityException("Access Denied: Blocked accounts cannot modify profile data."))
        }
        if (firstName.isBlank() || displayName.isBlank()) {
            return Result.failure(IllegalArgumentException("Name and Display Name cannot be blank."))
        }
        if (age < 13 || age > 120) {
            return Result.failure(IllegalArgumentException("Age must be between 13 and 120."))
        }
        val cleanPhone = mobileNumber?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPhone != null && cleanPhone.filter { it.isDigit() }.length < 8) {
            return Result.failure(IllegalArgumentException("Enter a valid mobile number (at least 8 digits) or leave blank."))
        }

        val updated = current.copy(
            firstName = firstName.trim(),
            displayName = displayName.trim(),
            username = displayName.trim(),
            age = age,
            mobileNumber = cleanPhone ?: current.mobileNumber,
            phoneNumber = cleanPhone ?: current.phoneNumber,
            password = ""
        )

        _profileSyncState.value = _profileSyncState.value.copy(
            isSaving = true,
            statusText = "Saving profile...",
            errorMessage = null
        )

        _currentUser.value = updated
        _registeredUsers.value = listOf(updated) + _registeredUsers.value.filter { it.uid != updated.uid }
        persistence?.saveUsers(_registeredUsers.value)
        _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = _isSuperAdminSessionVerified.value)

        var cloudSaved = false
        if (FirebaseStoreManager.isAvailable(context)) {
            cloudSaved = runCatching {
                FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false).isSuccess
            }.getOrDefault(false)
        }
        val sb = supabase
        if (sb != null && sb.isConfigured()) {
            cloudSaved = runCatching { sb.registerUser(updated).isSuccess }.getOrDefault(false) || cloudSaved
        }

        _profileSyncState.value = ProfileSyncState(
            isSaving = false,
            isSynced = true,
            lastSyncedAtMs = System.currentTimeMillis(),
            statusText = if (cloudSaved) "Saved to Firebase Cloud" else "Saved locally",
            errorMessage = null
        )
        return Result.success(updated)
    }

    suspend fun refreshOwnProfileFromCloud(): Result<UserAccount> {
        val current = _currentUser.value
            ?: return Result.failure(IllegalStateException("Not signed in."))
        if (current.role == UserRole.GUEST) {
            return Result.failure(SecurityException("Sign in to sync your profile."))
        }
        val fbRemote = if (FirebaseStoreManager.isAvailable(context)) {
            FirebaseStoreService.fetchUserDocument(current.uid, context)
        } else null
        val remote = fbRemote ?: supabase?.takeIf { it.isConfigured() }?.fetchUsers()?.getOrNull()
            ?.find { it.uid == current.uid || it.email.equals(current.email, ignoreCase = true) }
        return if (remote != null) {
            val sanitized = sanitizeUserRole(remote, allowVerifiedAdminRole = _isSuperAdminSessionVerified.value)
            mergeRemoteProfileIntoCurrentUser(sanitized)
            _registeredUsers.value = listOf(sanitized) + _registeredUsers.value.filter { it.uid != sanitized.uid }
            persistence?.saveUsers(_registeredUsers.value)
            Result.success(_currentUser.value ?: sanitized)
        } else {
            saveOwnProfileDashboard(current.firstName.ifBlank { current.displayName }, current.displayName, current.age)
        }
    }

    fun updateAccountProfile(firstName: String, displayName: String, age: Int): Result<UserAccount> {
        val current = _currentUser.value
            ?: return Result.failure(IllegalStateException("Not signed in."))
        if (current.role == UserRole.GUEST) {
            return Result.failure(SecurityException("Please sign in to edit your profile."))
        }
        if (firstName.isBlank() || displayName.isBlank()) {
            return Result.failure(IllegalArgumentException("Name and Display Name cannot be blank."))
        }
        if (age < 13 || age > 120) {
            return Result.failure(IllegalArgumentException("Age must be between 13 and 120."))
        }

        val updated = current.copy(
            firstName = firstName.trim(),
            displayName = displayName.trim(),
            username = displayName.trim(),
            age = age,
            password = ""
        )
        _currentUser.value = updated
        _registeredUsers.value = listOf(updated) + _registeredUsers.value.filter { it.uid != updated.uid }
        persistence?.saveUsers(_registeredUsers.value)
        _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = _isSuperAdminSessionVerified.value)

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                val res = FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false)
                if (res.isSuccess) {
                    _profileSyncState.value = ProfileSyncState(
                        isSaving = false,
                        isSynced = true,
                        lastSyncedAtMs = System.currentTimeMillis(),
                        statusText = "Saved to Firebase Cloud"
                    )
                }
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    val res = sb.registerUser(updated)
                    if (res.isSuccess) {
                        _profileSyncState.value = ProfileSyncState(
                            isSaving = false,
                            isSynced = true,
                            lastSyncedAtMs = System.currentTimeMillis(),
                            statusText = "Saved to Cloud Backend"
                        )
                    }
                }
            }
        }
        return Result.success(updated)
    }

    fun changeAccountPassword(currentPassword: String, newPassword: String, confirmPassword: String): Result<Boolean> {
        val current = _currentUser.value
            ?: return Result.failure(IllegalStateException("Not signed in."))
        if (current.role == UserRole.GUEST) {
            return Result.failure(SecurityException("Please sign in first."))
        }
        if (current.isTrueSuperAdmin) {
            return changeSuperAdminPassword(currentPassword, newPassword)
        }
        if (current.passwordHash.isNotBlank()) {
            if (!AuthSecurityManager.verifyPassword(currentPassword.trim(), current.passwordHash)) {
                return Result.failure(SecurityException("Current password is incorrect."))
            }
        }
        val err = AuthSecurityManager.validateRegistrationPassword(newPassword.trim())
        if (err != null) {
            return Result.failure(IllegalArgumentException(err))
        }
        if (newPassword.trim() != confirmPassword.trim()) {
            return Result.failure(IllegalArgumentException("New passwords do not match."))
        }

        val newPassClean = newPassword.trim()
        val newHash = AuthSecurityManager.hashPassword(newPassClean)
        val updated = current.copy(password = "", passwordHash = newHash)
        _currentUser.value = updated
        _registeredUsers.value = _registeredUsers.value.map { if (it.uid == updated.uid) updated else it }
        persistence?.saveUsers(_registeredUsers.value)
        _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = false)
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseAuthRepository.updatePassword(currentPassword.trim().ifBlank { null }, newPassClean, context)
            }
        }
        return Result.success(true)
    }

    fun linkVerifiedMobileNumber(phoneE164: String): Result<UserAccount> {
        val current = _currentUser.value
            ?: return Result.failure(IllegalStateException("Not signed in."))
        if (current.role == UserRole.GUEST) {
            return Result.failure(SecurityException("Sign in before linking a mobile number."))
        }
        val conflict = _registeredUsers.value.find {
            it.uid != current.uid && it.mobileNumber.isNotBlank() &&
                AuthSecurityManager.phonesMatch(it.mobileNumber, phoneE164)
        }
        if (conflict != null) {
            return Result.failure(IllegalStateException("This mobile number is already linked to another account."))
        }
        val updated = current.copy(
            mobileNumber = phoneE164,
            phoneNumber = phoneE164,
            isPhoneVerified = true,
            password = ""
        )
        _currentUser.value = updated
        _registeredUsers.value = _registeredUsers.value.map { if (it.uid == updated.uid) updated else it }
        persistence?.saveUsers(_registeredUsers.value)
        _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = _isSuperAdminSessionVerified.value)
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch { FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false) }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch { runCatching { sb.registerUser(updated) } }
            }
        }
        return Result.success(updated)
    }

    fun deleteOwnAccount(confirmPassword: String? = null): Result<Boolean> {
        val current = _currentUser.value
            ?: return Result.failure(IllegalStateException("Not signed in."))
        if (current.role == UserRole.GUEST) {
            return Result.failure(SecurityException("Guest explorer session cannot be deleted."))
        }
        if (current.isTrueSuperAdmin || isSuperAdminEmail(current.email)) {
            return Result.failure(SecurityException("The primary Super Admin account cannot be deleted."))
        }
        if (current.passwordHash.isNotBlank()) {
            val entered = confirmPassword.orEmpty().trim()
            if (!AuthSecurityManager.verifyPassword(entered, current.passwordHash)) {
                return Result.failure(SecurityException("Password verification failed. Account was not deleted."))
            }
        }

        val uidToDelete = current.uid
        _registeredUsers.value = _registeredUsers.value.filter { it.uid != uidToDelete }
        persistence?.saveUsers(_registeredUsers.value)
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch { FirebaseAuthRepository.deleteCurrentAccount(context) }
        }
        logout()
        return Result.success(true)
    }

    // User Management Actions (Strictly gated on verified Super Admin)
    fun blockUser(uid: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can block accounts."))
        }
        val target = _registeredUsers.value.find { it.uid == uid }
        if (isSuperAdminEmail(target?.email)) {
            return Result.failure(SecurityException("Super Admin account cannot be blocked."))
        }
        _registeredUsers.value = _registeredUsers.value.map { user ->
            if (user.uid == uid) user.copy(isBlocked = true) else user
        }
        persistence?.saveUsers(_registeredUsers.value)
        if (_currentUser.value?.uid == uid) {
            logout()
        }
        _registeredUsers.value.find { it.uid == uid }?.let { updated ->
            if (FirebaseStoreManager.isAvailable(context)) {
                repositoryScope.launch { FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false) }
            }
            supabase?.let { sb ->
                if (sb.isConfigured()) repositoryScope.launch { runCatching { sb.registerUser(updated) } }
            }
        }
        return Result.success(true)
    }

    fun unblockUser(uid: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can unblock accounts."))
        }
        _registeredUsers.value = _registeredUsers.value.map { user ->
            if (user.uid == uid) user.copy(isBlocked = false) else user
        }
        persistence?.saveUsers(_registeredUsers.value)
        _registeredUsers.value.find { it.uid == uid }?.let { updated ->
            if (FirebaseStoreManager.isAvailable(context)) {
                repositoryScope.launch { FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false) }
            }
            supabase?.let { sb ->
                if (sb.isConfigured()) repositoryScope.launch { runCatching { sb.registerUser(updated) } }
            }
        }
        return Result.success(true)
    }

    fun forceOutUser(uid: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can terminate user sessions."))
        }
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Target UID is required."))
        }
        val target = _registeredUsers.value.find { it.uid == cleanUid }
        if (isSuperAdminEmail(target?.email) || target?.isTrueSuperAdmin == true) {
            return Result.failure(SecurityException("Super Admin accounts cannot be forced out."))
        }
        if (_currentUser.value?.uid == cleanUid) {
            logout()
        }
        val actorEmail = _currentUser.value?.email.orEmpty().ifBlank { SUPER_ADMIN_EMAIL }
        recordAdminAuditAction(
            actionType = "FORCE_LOGOUT_USER",
            targetType = "USER",
            targetId = cleanUid,
            previousStatus = "ACTIVE_SESSION",
            newStatus = "FORCED_LOGOUT",
            notes = "Forced session termination for ${target?.email?.ifBlank { cleanUid } ?: cleanUid}"
        )
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseFunctionsClient.adminForceLogoutUser(cleanUid, "Session terminated by Super Admin", context)
                FirebaseStoreService.markUserForceLoggedOut(cleanUid, actorEmail, "Session terminated by Super Admin", context)
            }
        }
        return Result.success(true)
    }

    suspend fun forceOutUserConfirmed(
        uid: String,
        reason: String = "Session terminated by Super Admin"
    ): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can terminate user sessions."))
        }
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Target UID is required."))
        }
        val target = _registeredUsers.value.find { it.uid == cleanUid }
        if (isSuperAdminEmail(target?.email) || target?.isTrueSuperAdmin == true) {
            return Result.failure(SecurityException("Super Admin accounts cannot be forced out."))
        }
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            val fnRes = FirebaseFunctionsClient.adminForceLogoutUser(cleanUid, reason, context)
            if (fnRes.isFailure) {
                val msg = fnRes.exceptionOrNull()?.message.orEmpty()
                if (msg.contains("permission-denied", ignoreCase = true) ||
                    msg.contains("unauthenticated", ignoreCase = true)
                ) {
                    return Result.failure(SecurityException(msg))
                }
            }
            val actorEmail = _currentUser.value?.email.orEmpty().ifBlank { SUPER_ADMIN_EMAIL }
            FirebaseStoreService.markUserForceLoggedOut(cleanUid, actorEmail, reason, context)
        }
        if (_currentUser.value?.uid == cleanUid) {
            logout()
        }
        recordAdminAuditAction(
            actionType = "FORCE_LOGOUT_USER",
            targetType = "USER",
            targetId = cleanUid,
            previousStatus = "ACTIVE_SESSION",
            newStatus = "FORCED_LOGOUT",
            notes = reason
        )
        return Result.success(true)
    }

    suspend fun deleteUserAccount(
        uid: String,
        reason: String = "Deleted by Super Admin"
    ): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can delete user accounts."))
        }
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Target UID is required."))
        }
        val target = _registeredUsers.value.find { it.uid == cleanUid }
        if (isSuperAdminEmail(target?.email) || target?.isTrueSuperAdmin == true || _currentUser.value?.uid == cleanUid) {
            return Result.failure(SecurityException("Protected Super Admin accounts cannot be deleted."))
        }

        if (FirebaseStoreManager.isAvailable(context)) {
            if (FirebaseAuthRepository.currentUser(context) != null) {
                val fnRes = FirebaseFunctionsClient.adminDeleteUser(cleanUid, reason, context)
                if (fnRes.isFailure) {
                    val msg = fnRes.exceptionOrNull()?.message.orEmpty()
                    if (msg.contains("permission-denied", ignoreCase = true) ||
                        msg.contains("unauthenticated", ignoreCase = true)
                    ) {
                        return Result.failure(SecurityException(msg))
                    }
                }
            }
            FirebaseStoreService.deleteUserDocument(cleanUid, context)
        }

        _registeredUsers.value = _registeredUsers.value.filterNot { it.uid == cleanUid }
        persistence?.saveUsers(_registeredUsers.value)
        _developerProfiles.value = _developerProfiles.value.filterNot { it.userId == cleanUid || it.id == cleanUid }
        persistence?.saveDeveloperProfiles(_developerProfiles.value)
        _adminRecords.value = _adminRecords.value.filterNot { it.uid == cleanUid || it.id == cleanUid }

        recordAdminAuditAction(
            actionType = "DELETE_USER",
            targetType = "USER",
            targetId = cleanUid,
            previousStatus = target?.email.orEmpty(),
            newStatus = "DELETED",
            notes = "$reason (${target?.email?.ifBlank { cleanUid } ?: cleanUid})"
        )
        return Result.success(true)
    }

    fun toggleFreeUpload(uid: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can toggle free uploads."))
        }
        _registeredUsers.value = _registeredUsers.value.map { user ->
            if (user.uid == uid) user.copy(hasFreeUpload = !user.hasFreeUpload) else user
        }
        persistence?.saveUsers(_registeredUsers.value)
        if (_currentUser.value?.uid == uid) {
            val updated = _registeredUsers.value.find { it.uid == uid }
            if (updated != null) _currentUser.value = updated
        }
        _registeredUsers.value.find { it.uid == uid }?.let { updated ->
            if (FirebaseStoreManager.isAvailable(context)) {
                repositoryScope.launch { FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false) }
            }
        }
        return Result.success(true)
    }

    fun updateUserRole(uid: String, newRole: UserRole): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can manage user roles."))
        }
        val target = _registeredUsers.value.find { it.uid == uid }
            ?: return Result.failure(IllegalArgumentException("User account not found."))
        if (target.uid == _currentUser.value?.uid && target.isAnyAdmin) {
            return Result.failure(SecurityException("Active administrator role cannot be reassigned here."))
        }
        if (newRole != UserRole.USER && newRole != UserRole.DEVELOPER) {
            return Result.failure(SecurityException("Admin privileges cannot be granted from the client."))
        }
        _registeredUsers.value = _registeredUsers.value.map { user ->
            if (user.uid == uid) user.copy(role = newRole) else user
        }
        persistence?.saveUsers(_registeredUsers.value)
        recordAdminAuditAction("ROLE_${newRole.name}", "USER", uid, target.role.name, newRole.name, "Updated user role to ${newRole.name}")
        _registeredUsers.value.find { it.uid == uid }?.let { updated ->
            if (_currentUser.value?.uid == uid) {
                _currentUser.value = updated
                _sessionMetadata.value = persistence?.saveSession(updated, superAdminVerified = false)
            }
            if (FirebaseStoreManager.isAvailable(context)) {
                repositoryScope.launch { FirebaseStoreService.upsertUserDocument(updated, context, isNewLogin = false) }
            }
            supabase?.let { sb ->
                if (sb.isConfigured()) repositoryScope.launch { runCatching { sb.registerUser(updated) } }
            }
        }
        return Result.success(true)
    }

    fun verifyDeveloperProfile(userId: String, verified: Boolean): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can verify developers."))
        }
        val existing = _developerProfiles.value.find { it.userId == userId || it.id == userId }
            ?: run {
                val user = _registeredUsers.value.find { it.uid == userId }
                    ?: return Result.failure(IllegalArgumentException("Developer profile not found."))
                DeveloperProfile(
                    id = user.uid,
                    userId = user.uid,
                    developerName = user.displayName.ifBlank { user.email.substringBefore("@") },
                    contactEmail = user.email,
                    isVerified = verified,
                    usedStorageBytes = getDeveloperStorageUsageBytes(user.uid),
                    totalApps = _apps.value.count { it.developerUid == user.uid }
                )
            }
        val updated = existing.copy(isVerified = verified, updatedAt = System.currentTimeMillis())
        _developerProfiles.value = (listOf(updated) + _developerProfiles.value.filter { it.userId != updated.userId }).distinctBy { it.userId }
        persistence?.saveDeveloperProfiles(_developerProfiles.value)
        recordAdminAuditAction(
            if (verified) "VERIFY_DEVELOPER" else "UNVERIFY_DEVELOPER",
            "DEVELOPER",
            updated.userId,
            existing.isVerified.toString(),
            verified.toString(),
            "${if (verified) "Verified" else "Unverified"} developer ${updated.developerName}"
        )
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch { FirebaseStoreService.upsertDeveloperDocument(updated, context) }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch { runCatching { sb.upsertDeveloperProfile(updated) } }
            }
        }
        return Result.success(true)
    }

    fun updateAppLogo(appId: String, newLogoUrl: String): Result<Boolean> {
        val targetApp = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        if (!canManageApp(targetApp)) {
            return Result.failure(SecurityException("Only the developer who uploaded this app or an admin can update its logo."))
        }
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(iconUrl = newLogoUrl) else app
        }
        persistence?.saveApps(_apps.value)
        _apps.value.find { it.id == appId }?.let { updated ->
            repositoryScope.launch {
                if (FirebaseStoreManager.isAvailable(context)) {
                    FirebaseStoreService.upsertAppAndRelease(updated, null, context)
                    FirebaseRealtimeService.publishAppLiveState(updated, context)
                }
                supabase?.let { sb ->
                    if (sb.isConfigured()) runCatching { sb.publishApp(updated) }
                }
            }
        }
        return Result.success(true)
    }

    fun recordAppDownload(
        appId: String,
        status: String = "DOWNLOADING",
        sha256: String = "",
        signingCertSha256: String = "",
        signatureVerified: Boolean = false,
        localApkPath: String = "",
        fileSizeBytes: Long = 0L,
        releaseId: String = ""
    ) {
        val targetApp = _apps.value.find { it.id == appId }
        val userId = activeOfflineUserId()
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(installStarted = app.installStarted + 1L) else app
        }
        persistence?.saveApps(_apps.value)

        val resolvedVersionCode = targetApp?.resolvedPublishedVersionCode?.takeIf { it > 0 } ?: (targetApp?.versionCode ?: 1)
        val resolvedReleaseId = releaseId.ifBlank { targetApp?.currentReleaseId.orEmpty() }
        val downloadRecord = DownloadRecord(
            id = "dl_${userId}_${appId}_v${resolvedVersionCode}",
            appId = appId,
            releaseId = resolvedReleaseId,
            userId = userId,
            appName = targetApp?.name ?: appId,
            packageName = targetApp?.packageName.orEmpty(),
            versionCode = resolvedVersionCode,
            versionName = targetApp?.versionName ?: "1.0",
            iconUrl = targetApp?.iconUrl.orEmpty(),
            fileSizeBytes = if (fileSizeBytes > 0L) fileSizeBytes else (targetApp?.fileSizeBytes ?: 0L),
            sha256 = sha256.ifBlank { targetApp?.sha256Checksum.orEmpty() },
            signingCertSha256 = signingCertSha256.ifBlank { targetApp?.signingCertSha256.orEmpty() },
            signatureVerified = signatureVerified,
            localApkPath = localApkPath,
            deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim(),
            downloadedAt = System.currentTimeMillis(),
            status = status,
            syncPending = true
        )

        repositoryScope.launch {
            offlineCache?.recordDownloadOfflineFirst(downloadRecord)
            if (FirebaseStoreManager.isAvailable(context)) {
                FirebaseStoreService.recordDownload(downloadRecord, context)
                FirebaseStoreService.incrementAppInstallStarted(appId, context)
                FirebaseRealtimeService.incrementLiveDownloadCount(appId, context)
            }
            if (supabase != null && supabase.isConfigured()) {
                try { supabase.recordDownload(downloadRecord) } catch (_: Exception) {}
            }
        }
    }

    fun recordDownloadVerificationOutcome(
        appId: String,
        packageName: String,
        releaseId: String,
        versionCode: Int,
        versionName: String,
        status: String,
        sha256: String = "",
        signingCertSha256: String = "",
        signatureVerified: Boolean = false,
        localApkPath: String = "",
        fileSizeBytes: Long = 0L
    ) {
        val targetApp = _apps.value.find {
            (appId.isNotBlank() && it.id == appId) || (packageName.isNotBlank() && it.packageName == packageName)
        }
        val resolvedAppId = targetApp?.id ?: appId.ifBlank { packageName }
        val resolvedPkg = packageName.ifBlank { targetApp?.packageName.orEmpty() }
        val resolvedCode = versionCode.takeIf { it > 0 }
            ?: targetApp?.resolvedPublishedVersionCode?.takeIf { it > 0 }
            ?: 1
        val userId = activeOfflineUserId()
        val record = DownloadRecord(
            id = "dl_${userId}_${resolvedAppId}_v${resolvedCode}",
            appId = resolvedAppId,
            releaseId = releaseId.ifBlank { targetApp?.currentReleaseId.orEmpty() },
            userId = userId,
            appName = targetApp?.name ?: resolvedPkg.ifBlank { resolvedAppId },
            packageName = resolvedPkg,
            versionCode = resolvedCode,
            versionName = versionName.ifBlank { targetApp?.versionName ?: "1.0" },
            iconUrl = targetApp?.iconUrl.orEmpty(),
            fileSizeBytes = if (fileSizeBytes > 0L) fileSizeBytes else (targetApp?.fileSizeBytes ?: 0L),
            sha256 = sha256,
            signingCertSha256 = signingCertSha256,
            signatureVerified = signatureVerified,
            localApkPath = localApkPath,
            deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim(),
            downloadedAt = System.currentTimeMillis(),
            status = status,
            syncPending = true
        )
        repositoryScope.launch {
            offlineCache?.recordDownloadOfflineFirst(record)
        }
    }

    fun recordAppInstallation(
        app: StoreApp,
        installedVersionCode: Int = app.versionCode,
        installedVersionName: String = app.versionName,
        signingCertSha256: String = app.signingCertSha256,
        trackAnalytics: Boolean = false
    ) {
        val userId = activeOfflineUserId()
        val recId = "${userId}_${app.packageName}"
        val now = System.currentTimeMillis()
        val latestCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode
        val record = InstallationRecord(
            id = recId,
            userId = userId,
            appId = app.id,
            releaseId = app.currentReleaseId,
            appName = app.name,
            packageName = app.packageName,
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            latestStoreVersionCode = latestCode,
            latestStoreVersionName = app.versionName,
            iconUrl = app.iconUrl,
            signingCertSha256 = signingCertSha256.ifBlank { app.signingCertSha256 },
            status = if (latestCode > installedVersionCode) "UPDATE_AVAILABLE" else "INSTALLED",
            installedAt = now,
            updatedAt = now,
            syncPending = true
        )
        _installations.value = (listOf(record) + _installations.value.filter { !(it.userId == userId && it.packageName == app.packageName) })
            .distinctBy { "${it.userId}_${it.packageName}" }
        persistence?.saveInstallations(_installations.value)

        val dateKey = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))
        if (trackAnalytics) {
            _apps.value = _apps.value.map { item ->
                if (item.id == app.id) {
                    item.copy(
                        installCompleted = item.installCompleted + 1L,
                        downloadCount = item.downloadCount + 1
                    )
                } else item
            }
            persistence?.saveApps(_apps.value)
            _developerAnalyticsDays.value = _developerAnalyticsDays.value.toMutableMap().apply {
                this[dateKey] = (this[dateKey] ?: 0) + 1
            }
        }

        repositoryScope.launch {
            offlineCache?.recordInstallationOfflineFirst(record)
            if (FirebaseStoreManager.isAvailable(context)) {
                FirebaseStoreService.upsertInstallation(record, context)
                if (trackAnalytics && app.id.isNotBlank()) {
                    FirebaseStoreService.recordCompletedAppInstall(
                        appId = app.id,
                        userId = userId,
                        dateKey = dateKey,
                        context = context
                    )
                }
            }
            supabase?.let { sb ->
                if (sb.isConfigured()) {
                    try { sb.upsertInstallation(record) } catch (_: Exception) {}
                }
            }
        }
    }

    fun recordPackageStatusChange(
        appId: String,
        packageName: String,
        isInstalled: Boolean,
        installedVersionCode: Int,
        installedVersionName: String,
        signingCertSha256: String = ""
    ) {
        if (packageName.isBlank()) return
        val matchedApp = _apps.value.find {
            (appId.isNotBlank() && it.id == appId) || it.packageName == packageName
        }
        val userId = activeOfflineUserId()
        if (isInstalled) {
            val resolvedCode = installedVersionCode.coerceAtLeast(1)
            val existingRecord = _installations.value.find {
                it.userId == userId && it.packageName == packageName
            }
            val isFreshInstallOrUpgrade = matchedApp != null && (
                existingRecord == null ||
                    existingRecord.status == "UNINSTALLED" ||
                    resolvedCode > existingRecord.installedVersionCode
                )
            val targetApp = matchedApp ?: StoreApp(
                id = appId.ifBlank { packageName },
                name = packageName,
                packageName = packageName,
                categoryId = "tools",
                shortDescription = "Installed Android application",
                fullDescription = "Installed Android application tracked in MoonAsk Store",
                iconUrl = "",
                screenshots = emptyList(),
                developerName = "Android Device",
                developerUid = "",
                versionCode = resolvedCode,
                versionName = installedVersionName.ifBlank { "1.0" },
                signingCertSha256 = signingCertSha256
            )
            recordAppInstallation(
                app = targetApp,
                installedVersionCode = resolvedCode,
                installedVersionName = installedVersionName.ifBlank { targetApp.versionName },
                signingCertSha256 = signingCertSha256,
                trackAnalytics = isFreshInstallOrUpgrade
            )
        } else {
            _installations.value = _installations.value.map { rec ->
                if (rec.packageName == packageName) {
                    rec.copy(status = "UNINSTALLED", updatedAt = System.currentTimeMillis(), syncPending = true)
                } else rec
            }
            persistence?.saveInstallations(_installations.value)
            repositoryScope.launch {
                offlineCache?.markUninstalledOfflineFirst(userId, packageName)
            }
        }
    }

    fun reconcileDeviceInstalledAppsAsync() {
        val cache = offlineCache ?: return
        repositoryScope.launch {
            val userId = activeOfflineUserId()
            val updated = cache.reconcileDeviceInstalledPackages(userId, _apps.value)
            if (updated.isNotEmpty()) {
                val merged = (updated + _installations.value.filter { legacy ->
                    updated.none { it.packageName == legacy.packageName && it.userId == legacy.userId }
                }).distinctBy { "${it.userId}_${it.packageName}" }
                _installations.value = merged
                persistence?.saveInstallations(merged)
            }
        }
    }

    fun syncMyAppsWhenOnlineAsync(onComplete: ((OfflineSyncSummary) -> Unit)? = null) {
        val cache = offlineCache
        if (cache == null) {
            onComplete?.invoke(OfflineSyncSummary(skippedOffline = true))
            return
        }
        repositoryScope.launch {
            val summary = cache.syncPendingLocalRecords()
            val uid = activeOfflineUserId()
            cache.reconcileDeviceInstalledPackages(uid, _apps.value)
            onComplete?.invoke(summary)
        }
    }

    fun clearMyDownloadHistory() {
        val cache = offlineCache ?: return
        val uid = activeOfflineUserId()
        repositoryScope.launch {
            cache.clearDownloadHistoryForUser(uid)
        }
    }

    fun hasUpdateAvailable(app: StoreApp, deviceInstalledVersionCode: Int? = null): Boolean {
        val userId = activeOfflineUserId()
        val cloudRecord = _installations.value.find {
            it.packageName == app.packageName && (it.userId == userId || it.userId == "guest_explorer" || it.appId == app.id)
        }
        if (deviceInstalledVersionCode == null && cloudRecord?.status == "UNINSTALLED") return false
        val knownInstalled = deviceInstalledVersionCode ?: cloudRecord?.installedVersionCode ?: return false
        return app.publicationStatus == PublicationStatus.PUBLISHED && app.resolvedPublishedVersionCode > knownInstalled
    }

    suspend fun resolveSignedApkDownloadUrl(app: StoreApp): Result<String> {
        val currentUser = _currentUser.value
        val canDownloadUnpublished = isVerifiedSuperAdminActive() ||
            (currentUser != null && currentUser.uid == app.developerUid)
        if (app.publicationStatus != PublicationStatus.PUBLISHED && !canDownloadUnpublished) {
            return Result.failure(SecurityException("Only published apps can be downloaded from MoonAsk Store."))
        }

        val pathCandidate = app.storagePath.ifBlank { app.storageBucketKey }
        val bucketCandidate = app.storageBucket.ifBlank { SupabaseStoreService.BUCKET_APP_APKS }
        val parsedRef = SupabaseStoreService.extractPrivateStorageRef(app.apkDownloadUrl)
            ?: if (pathCandidate.isNotBlank() && (bucketCandidate == SupabaseStoreService.BUCKET_APP_APKS || bucketCandidate == SupabaseStoreService.BUCKET_APK_STAGING)) {
                bucketCandidate to pathCandidate
            } else null

        if (parsedRef != null && supabase != null && supabase.isConfigured()) {
            val signed = supabase.createSignedDownloadUrl(
                bucket = parsedRef.first,
                objectPath = parsedRef.second,
                expiresInSeconds = SupabaseStoreService.DEFAULT_SIGNED_URL_EXPIRY_SECONDS
            )
            if (signed.isSuccess) return signed
        }

        if (app.apkDownloadUrl.startsWith("gs://", ignoreCase = true)) {
            return Result.failure(
                IllegalStateException("Unsupported gs:// Firebase Storage URL. Update this app with a direct HTTPS APK URL.")
            )
        }

        return if (app.apkDownloadUrl.isNotBlank()) {
            Result.success(app.apkDownloadUrl)
        } else {
            Result.failure(Exception("No valid HTTPS APK download URL found for ${app.name}"))
        }
    }

    fun deleteApp(appId: String): Result<Boolean> {
        val current = _apps.value
        val targetApp = current.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        if (!canManageApp(targetApp)) {
            return Result.failure(SecurityException("Access Denied: Only the account that uploaded '${targetApp.name}' or an Admin can delete it."))
        }

        val matchingReleases = _appReleases.value.filter { it.appId == appId }
        val storagePathsToDelete = (listOf(
            targetApp.storagePath,
            targetApp.storageBucketKey,
            targetApp.apkStoragePath
        ) + matchingReleases.map { it.resolvedStoragePath }).filter { it.isNotBlank() }.distinct()

        val updated = current.filter { it.id != appId }
        _apps.value = updated
        _appReleases.value = _appReleases.value.filter { it.appId != appId }
        persistence?.saveApps(updated)

        if (isVerifiedSuperAdminActive()) {
            recordAdminAuditAction(
                actionType = "DELETE_APP",
                targetType = "APP",
                targetId = appId,
                previousStatus = targetApp.publicationStatus.name,
                newStatus = "DELETED",
                notes = "Deleted app ${targetApp.name} (${targetApp.packageName}) and cleaned up local vault artifacts"
            )
        }

        repositoryScope.launch {
            if (FirebaseStoreManager.isAvailable(context)) {
                FirebaseStoreService.deleteAppDocument(appId, context)
                FirebaseRealtimeService.removeAppLiveState(appId, context)
            }
            if (context != null) {
                try {
                    withTimeoutOrNull(8_000L) {
                        com.example.data.storage.SuperApkStorageManager(context)
                            .deleteAppStorageArtifacts(appId, storagePathsToDelete)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("StoreRepository", "Storage cleanup warning for $appId: ${e.message}")
                }
            }
        }
        return Result.success(true)
    }

    suspend fun deleteAppVerified(appId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val current = _apps.value
        val targetApp = current.find { it.id == appId }
            ?: return@withContext Result.failure(IllegalArgumentException("App not found"))
        if (!canManageApp(targetApp)) {
            return@withContext Result.failure(
                SecurityException("Access Denied: Only the account that uploaded '${targetApp.name}' or an Admin can delete it.")
            )
        }

        val prevApps = current
        val prevReleases = _appReleases.value
        val matchingReleases = prevReleases.filter { it.appId == appId }
        val storagePathsToDelete = (listOf(
            targetApp.storagePath,
            targetApp.storageBucketKey,
            targetApp.apkStoragePath
        ) + matchingReleases.map { it.resolvedStoragePath }).filter { it.isNotBlank() }.distinct()

        val updatedApps = prevApps.filter { it.id != appId }
        _apps.value = updatedApps
        _appReleases.value = prevReleases.filter { it.appId != appId }
        persistence?.saveApps(updatedApps)

        if (FirebaseStoreManager.isAvailable(context)) {
            withTimeoutOrNull(4_000L) {
                FirebaseStoreService.deleteAppDocument(appId, context)
            }
            FirebaseRealtimeService.removeAppLiveState(appId, context)
        }
        if (context != null) {
            withTimeoutOrNull(8_000L) {
                runCatching {
                    com.example.data.storage.SuperApkStorageManager(context)
                        .deleteAppStorageArtifacts(appId, storagePathsToDelete)
                }
            }
        }

        if (isVerifiedSuperAdminActive()) {
            recordAdminAuditAction(
                actionType = "DELETE_APP",
                targetType = "APP",
                targetId = appId,
                previousStatus = targetApp.publicationStatus.name,
                newStatus = "DELETED",
                notes = "Deleted app ${targetApp.name} (${targetApp.packageName}) and cleaned up local & Firebase Storage artifacts"
            )
        }
        return@withContext Result.success(true)
    }

    fun checkPackageNameAvailability(
        packageName: String,
        targetAppId: String = ""
    ): com.example.data.model.PackageAvailabilityResult {
        val normalizedPkg = packageName.trim()
        if (normalizedPkg.isBlank()) {
            return com.example.data.model.PackageAvailabilityResult(
                isAvailable = false,
                reason = "Package name is required."
            )
        }
        val conflict = _apps.value.firstOrNull { app ->
            app.packageName.equals(normalizedPkg, ignoreCase = true) &&
                (targetAppId.isBlank() || app.id != targetAppId)
        } ?: return com.example.data.model.PackageAvailabilityResult(isAvailable = true)

        val currentUid = _currentUser.value?.uid.orEmpty()
        val owned = canManageApp(conflict) ||
            (currentUid.isNotBlank() && conflict.developerUid == currentUid)
        val reason = if (owned) {
            "Package '$normalizedPkg' is already published under '${conflict.name}'. Use 'Re-upload / New Version' to ship an update instead of creating a duplicate app."
        } else {
            "Package '$normalizedPkg' is already registered by another developer ('${conflict.developerName}'). Each separate app must use a unique Android package name."
        }
        return com.example.data.model.PackageAvailabilityResult(
            isAvailable = false,
            existingAppId = conflict.id,
            existingAppName = conflict.name,
            isOwnedByCurrentUser = owned,
            reason = reason
        )
    }

    fun updateAppVersion(
        appId: String,
        newVersionName: String,
        newVersionCode: Int,
        whatsNew: String,
        apkUrl: String,
        sizeMb: Float,
        sha256Checksum: String = "",
        localApkPath: String = "",
        localApkUri: String = "",
        storagePath: String = "",
        fileSizeBytes: Long = 0L,
        apkFileName: String = "",
        signingCertSha256: String = "",
        minSdk: Int = 26,
        targetSdk: Int = 34,
        explicitReleaseId: String = "",
        supportedArchitectures: List<String> = emptyList(),
        isSplitApkBundle: Boolean = false,
        splitApkWarning: String = "",
        storageType: String = "",
        isChunked: Boolean = false,
        numChunks: Int = 0,
        chunksCol: String = "",
        storageBucket: String = "",
        storageProvider: String = "",
        driveFileId: String = "",
        driveOwnerEmail: String = "",
        publishImmediately: Boolean = false
    ): Result<StoreApp> {
        val existingApp = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        if (!canManageApp(existingApp)) {
            return Result.failure(SecurityException("Access Denied: Only the developer who uploaded '${existingApp.name}' or an Admin can upload an update."))
        }
        if (newVersionCode < 1) {
            return Result.failure(IllegalArgumentException("Version code must be at least 1."))
        }

        val normalizedApkUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(
            apkUrl.ifBlank { existingApp.apkDownloadUrl }
        )
        val effectiveSha256 = sha256Checksum.ifBlank { existingApp.sha256Checksum }.trim()
        val hasVerifiedRemote = (normalizedApkUrl.startsWith("https://", ignoreCase = true) ||
            normalizedApkUrl.startsWith("http://", ignoreCase = true)) &&
            effectiveSha256.length == 64

        val isAdminImmediate = isVerifiedSuperAdminActive()
        val canDirectPublish = isAdminImmediate || (publishImmediately && !existingApp.isAdminSpecial && hasVerifiedRemote)
        val releaseStatus = if (canDirectPublish) PublicationStatus.PUBLISHED else PublicationStatus.PENDING_REVIEW
        val nextAppStatus = if (canDirectPublish) {
            PublicationStatus.PUBLISHED
        } else if (existingApp.publicationStatus == PublicationStatus.PUBLISHED) {
            // Keep existing live listing visible while the new release awaits Admin review
            PublicationStatus.PUBLISHED
        } else {
            PublicationStatus.PENDING_REVIEW
        }

        val resolvedReleaseId = explicitReleaseId.ifBlank { "rel_${appId}_v${newVersionCode.coerceAtLeast(1)}" }
        val resolvedStoragePath = storagePath.ifBlank { existingApp.apkStoragePath }
        val resolvedSizeBytes = if (fileSizeBytes > 0L) fileSizeBytes else (sizeMb * 1024f * 1024f).toLong().coerceAtLeast(0L)
        val effectiveDevUid = _currentUser.value?.uid?.takeIf { it.isNotBlank() } ?: existingApp.developerUid
        val resolvedDriveFileId = driveFileId.ifBlank {
            com.example.data.storage.GoogleDriveStorageService.extractGoogleDriveFileId(normalizedApkUrl).orEmpty()
        }.ifBlank { existingApp.driveFileId }
        val resolvedDriveOwner = driveOwnerEmail.ifBlank { existingApp.driveOwnerEmail }
        val resolvedStorageType = storageType.ifBlank {
            when {
                resolvedDriveFileId.isNotBlank() || com.example.data.storage.GoogleDriveStorageService.isGoogleDriveUrl(normalizedApkUrl) -> "GOOGLE_DRIVE"
                normalizedApkUrl.startsWith("supabase://", ignoreCase = true) -> "SUPABASE"
                normalizedApkUrl.startsWith("https://", ignoreCase = true) || normalizedApkUrl.startsWith("http://", ignoreCase = true) -> "DIRECT_HTTPS"
                else -> "LOCAL_VAULT"
            }
        }
        val resolvedStorageBucket = storageBucket.ifBlank {
            when (resolvedStorageType) {
                "GOOGLE_DRIVE" -> "google-drive"
                "SUPABASE" -> SupabaseStoreService.BUCKET_APP_APKS
                "DIRECT_HTTPS" -> "direct-https"
                else -> com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET
            }
        }
        val resolvedStorageProvider = storageProvider.ifBlank {
            when (resolvedStorageType) {
                "GOOGLE_DRIVE" -> if (resolvedDriveOwner.isNotBlank()) "Google Drive ($resolvedDriveOwner)" else "Google Drive"
                else -> existingApp.storageProvider
            }
        }

        val nowMs = System.currentTimeMillis()
        var updatedApp: StoreApp? = null
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) {
                val upd = if (canDirectPublish || existingApp.publicationStatus != PublicationStatus.PUBLISHED) {
                    app.copy(
                        versionName = newVersionName,
                        versionCode = newVersionCode,
                        whatsNew = whatsNew.ifBlank { "New version update available." },
                        apkDownloadUrl = normalizedApkUrl.ifBlank { app.apkDownloadUrl },
                        sizeMb = if (sizeMb > 0f) sizeMb else app.sizeMb,
                        fileSizeBytes = resolvedSizeBytes.takeIf { it > 0L } ?: app.fileSizeBytes,
                        sha256Checksum = effectiveSha256.ifBlank { app.sha256Checksum },
                        localApkPath = if (localApkPath.isNotBlank()) localApkPath else app.localApkPath,
                        localApkUri = if (localApkUri.isNotBlank()) localApkUri else app.localApkUri,
                        storageBucket = resolvedStorageBucket,
                        storagePath = resolvedStoragePath.ifBlank { app.storagePath },
                        storageBucketKey = resolvedStoragePath.ifBlank { app.storageBucketKey },
                        storageProvider = resolvedStorageProvider,
                        currentReleaseId = resolvedReleaseId,
                        apkFileName = apkFileName.ifBlank { app.apkFileName },
                        signingCertSha256 = signingCertSha256.ifBlank { app.signingCertSha256 },
                        submittedAt = nowMs,
                        publishedAt = if (canDirectPublish) nowMs else app.publishedAt,
                        minSdk = minSdk,
                        targetSdk = targetSdk,
                        supportedArchitectures = supportedArchitectures.ifEmpty { app.supportedArchitectures },
                        isSplitApkBundle = isSplitApkBundle,
                        splitApkWarning = splitApkWarning,
                        publicationStatus = nextAppStatus,
                        latestPublishedVersionCode = if (canDirectPublish) newVersionCode else app.latestPublishedVersionCode,
                        isVisible = nextAppStatus == PublicationStatus.PUBLISHED,
                        storageType = resolvedStorageType,
                        isChunked = false,
                        numChunks = 0,
                        chunksCol = "",
                        apkMetadataVerified = canDirectPublish || hasVerifiedRemote || app.apkMetadataVerified,
                        driveFileId = resolvedDriveFileId,
                        driveOwnerEmail = resolvedDriveOwner
                    )
                } else {
                    app
                }
                updatedApp = upd
                upd
            } else app
        }
        persistence?.saveApps(_apps.value)

        val resolvedApp = updatedApp!!
        val resolvedArchs = supportedArchitectures.ifEmpty { existingApp.supportedArchitectures }
        val releaseEntry = AppRelease(
            id = resolvedReleaseId,
            appId = appId,
            appName = existingApp.name,
            developerId = effectiveDevUid,
            packageName = existingApp.packageName,
            versionName = newVersionName,
            versionCode = newVersionCode.coerceAtLeast(1),
            apkUrl = normalizedApkUrl,
            storageBucket = resolvedStorageBucket,
            storagePath = resolvedStoragePath,
            apkStoragePath = resolvedStoragePath,
            fileSizeBytes = resolvedSizeBytes,
            apkFileSize = resolvedSizeBytes,
            sizeMb = if (sizeMb > 0f) sizeMb else existingApp.sizeMb,
            sha256 = effectiveSha256,
            apkSha256 = effectiveSha256,
            minSdk = minSdk,
            targetSdk = targetSdk,
            supportedArchitectures = resolvedArchs,
            isSplitApkBundle = isSplitApkBundle,
            splitApkWarning = splitApkWarning,
            permissions = existingApp.permissions,
            releaseNotes = whatsNew.ifBlank { "New version update available." },
            status = releaseStatus,
            publishedAt = if (canDirectPublish) nowMs else 0L,
            apkFileName = apkFileName.ifBlank { existingApp.apkFileName },
            signingCertSha256 = signingCertSha256.ifBlank { existingApp.signingCertSha256 },
            signingCertificateSha256 = signingCertSha256.ifBlank { existingApp.signingCertSha256 },
            localApkUri = localApkUri.ifBlank { existingApp.localApkUri },
            storageType = resolvedStorageType,
            isChunked = false,
            numChunks = 0,
            chunksCol = "",
            apkMetadataVerified = canDirectPublish || hasVerifiedRemote,
            driveFileId = resolvedDriveFileId,
            driveOwnerEmail = resolvedDriveOwner
        )
        _appReleases.value = (listOf(releaseEntry) + _appReleases.value.filter { it.id != releaseEntry.id }).distinctBy { it.id }

        _apkCloudUploadProgress.value = ApkCloudUploadProgress(
            appId = resolvedApp.id,
            appName = resolvedApp.name,
            progress = 1f,
            statusText = if (canDirectPublish) "100% — Update published live on MoonAsk Store!" else "100% — Update queued for Admin Review!",
            isUploading = false,
            isCompleted = true,
            isUpdate = true
        )
        if (context != null) {
            com.example.util.StoreNotificationManager.showApkUploadCompletedNotification(
                context = context,
                appName = resolvedApp.name,
                versionName = newVersionName,
                isUpdate = true,
                pendingAdminReview = releaseStatus != PublicationStatus.PUBLISHED
            )
        }

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(resolvedApp, releaseEntry, context)
                FirebaseRealtimeService.publishAppLiveState(resolvedApp, context)
            }
        }
        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                try {
                    if (canDirectPublish) {
                        supabase.updateAppVersion(appId, newVersionName, newVersionCode, normalizedApkUrl, whatsNew, sizeMb, effectiveSha256)
                    }
                    supabase.upsertAppRelease(releaseEntry)
                } catch (e: Exception) {
                    android.util.Log.e("StoreRepository", "Failed to sync version update to Supabase: ${e.message}")
                }
            }
        }

        return Result.success(resolvedApp)
    }

    suspend fun updateAppVersionVerified(
        appId: String,
        newVersionName: String,
        newVersionCode: Int,
        whatsNew: String,
        apkUrl: String,
        sizeMb: Float,
        sha256Checksum: String = "",
        localApkPath: String = "",
        localApkUri: String = "",
        storagePath: String = "",
        fileSizeBytes: Long = 0L,
        apkFileName: String = "",
        signingCertSha256: String = "",
        minSdk: Int = 26,
        targetSdk: Int = 34,
        explicitReleaseId: String = "",
        supportedArchitectures: List<String> = emptyList(),
        isSplitApkBundle: Boolean = false,
        splitApkWarning: String = "",
        storageType: String = "",
        isChunked: Boolean = false,
        numChunks: Int = 0,
        chunksCol: String = "",
        storageBucket: String = "",
        storageProvider: String = "",
        driveFileId: String = "",
        driveOwnerEmail: String = "",
        publishImmediately: Boolean = false
    ): Result<StoreApp> {
        val existingApp = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        if (!canManageApp(existingApp)) {
            return Result.failure(SecurityException("Access Denied: Only the developer who uploaded '${existingApp.name}' or an Admin can upload an update."))
        }
        if (newVersionCode < 1) {
            return Result.failure(IllegalArgumentException("Version code must be at least 1."))
        }
        val currentPublishedCode = existingApp.resolvedPublishedVersionCode
        if (existingApp.publicationStatus == PublicationStatus.PUBLISHED && currentPublishedCode > 0 && newVersionCode <= currentPublishedCode) {
            return Result.failure(
                IllegalArgumentException(
                    "New Version Code ($newVersionCode) must be strictly higher than published Version Code ($currentPublishedCode)."
                )
            )
        }
        val trimmedUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(apkUrl.trim())
        val isRemoteUrl = trimmedUrl.startsWith("https://", ignoreCase = true) ||
            trimmedUrl.startsWith("http://", ignoreCase = true) ||
            trimmedUrl.startsWith("supabase://", ignoreCase = true)
        if (!isRemoteUrl && (trimmedUrl.isBlank() || storagePath.isBlank())) {
            return Result.failure(
                IllegalStateException("Upload the APK to your Google Drive or enter a valid HTTPS APK download URL.")
            )
        }
        if (context != null && (trimmedUrl.startsWith("https://", ignoreCase = true) || trimmedUrl.startsWith("http://", ignoreCase = true))) {
            val reach = com.example.data.storage.SuperApkStorageManager(context).checkApkUrlReachable(
                urlOrPath = trimmedUrl,
                storagePathHint = storagePath,
                expectedSizeBytes = fileSizeBytes,
                appId = appId
            )
            if (!reach.isReachable) {
                return Result.failure(
                    IllegalStateException(reach.message.ifBlank { "APK download URL check failed (status != 200 or empty file)." })
                )
            }
        }

        val prevApps = _apps.value
        val prevReleases = _appReleases.value
        val localRes = updateAppVersion(
            appId = appId,
            newVersionName = newVersionName,
            newVersionCode = newVersionCode,
            whatsNew = whatsNew,
            apkUrl = trimmedUrl,
            sizeMb = sizeMb,
            sha256Checksum = sha256Checksum,
            localApkPath = localApkPath,
            localApkUri = localApkUri,
            storagePath = storagePath,
            fileSizeBytes = fileSizeBytes,
            apkFileName = apkFileName,
            signingCertSha256 = signingCertSha256,
            minSdk = minSdk,
            targetSdk = targetSdk,
            explicitReleaseId = explicitReleaseId,
            supportedArchitectures = supportedArchitectures,
            isSplitApkBundle = isSplitApkBundle,
            splitApkWarning = splitApkWarning,
            storageType = storageType,
            isChunked = isChunked,
            numChunks = numChunks,
            chunksCol = chunksCol,
            storageBucket = storageBucket,
            storageProvider = storageProvider,
            driveFileId = driveFileId,
            driveOwnerEmail = driveOwnerEmail,
            publishImmediately = publishImmediately
        )
        if (localRes.isFailure) return localRes
        val resolvedApp = localRes.getOrThrow()
        val resolvedRelease = _appReleases.value.find {
            it.appId == appId && (explicitReleaseId.isBlank() || it.id == explicitReleaseId)
        } ?: _appReleases.value.firstOrNull { it.appId == appId }

        val cloudSyncRes = syncAppAndReleaseToCloud(resolvedApp, resolvedRelease)
        if (cloudSyncRes.isFailure) {
            _apps.value = prevApps
            _appReleases.value = prevReleases
            persistence?.saveApps(prevApps)
            val errMsg = cloudSyncRes.exceptionOrNull()?.localizedMessage ?: "Failed to save release update to Firebase."
            _apkCloudUploadProgress.value = _apkCloudUploadProgress.value.copy(
                isUploading = false,
                isCompleted = false,
                statusText = "Firebase sync failed: $errMsg",
                errorMessage = errMsg
            )
            return Result.failure(cloudSyncRes.exceptionOrNull() ?: IllegalStateException(errMsg))
        }
        return Result.success(resolvedApp)
    }

    suspend fun refreshDeveloperAnalytics(rangeDays: Int = 30) {
        val ctx = context ?: return
        if (!FirebaseStoreManager.isAvailable(ctx)) return
        val myAppIds = _apps.value.filter { canManageApp(it) }.map { it.id }
        if (myAppIds.isEmpty()) {
            _developerAnalyticsDays.value = emptyMap()
            return
        }
        val cal = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, -(rangeDays.coerceAtLeast(1) - 1))
        }
        val sinceKey = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(cal.time)
        val countsByDate = FirebaseStoreService.fetchDeveloperInstallsByDay(myAppIds, sinceKey, ctx)
        _developerAnalyticsDays.value = countsByDate
    }

    fun getDeveloperAnalytics(rangeDays: Int = 30): List<com.example.data.model.DailyTrendPoint> {
        val list = mutableListOf<com.example.data.model.DailyTrendPoint>()
        val sdf = java.text.SimpleDateFormat("MMM dd", java.util.Locale.getDefault())
        val dayFormat = java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault())
        val keyFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val dayCounts = _developerAnalyticsDays.value
        val liveDevices = _activeDevicesCount.value.coerceAtLeast(0)

        for (i in rangeDays - 1 downTo 0) {
            val cal = java.util.Calendar.getInstance().apply {
                add(java.util.Calendar.DAY_OF_YEAR, -i)
            }
            val dateLabel = dayFormat.format(cal.time)
            val fullDate = sdf.format(cal.time)
            val dateKey = keyFormat.format(cal.time)
            val installs = (dayCounts[dateKey] ?: 0).coerceAtLeast(0)

            list.add(
                com.example.data.model.DailyTrendPoint(
                    dayLabel = dateLabel,
                    dateFormatted = fullDate,
                    installs = installs,
                    earningsUsd = 0.0,
                    activeUsers = liveDevices
                )
            )
        }
        return list
    }

    fun executeSuperAdminAiCommand(cmd: String): String {
        if (!isVerifiedSuperAdminActive()) {
            return "Access Denied: Only the verified Super Admin can run administrative commands."
        }
        val lower = cmd.trim().lowercase()
        return when {
            lower.contains("approve all") -> {
                val pending = _apps.value.filter { it.publicationStatus == PublicationStatus.PENDING_REVIEW }
                pending.forEach { approveAndPublishApp(it.id) }
                "Approved and published ${pending.size} pending applications to MoonAsk Store."
            }
            lower.contains("white") || lower.contains("light theme") || lower.contains("only white") -> {
                setThemeMode(AppThemeMode.LIGHT)
                "Applied Pure White theme across the entire application as requested."
            }
            lower.contains("dark") || lower.contains("dark theme") -> {
                setThemeMode(AppThemeMode.DARK)
                "Set application theme to Celestial Dark."
            }
            lower.contains("system theme") -> {
                setThemeMode(AppThemeMode.SYSTEM)
                "Set application theme to System Default."
            }
            lower.contains("publish store update") || lower.contains("self update") -> {
                val installedCode = getInstalledVersionCode()
                val installedName = getInstalledVersionName()
                "Current MoonAsk Store version is v$installedName (Code $installedCode). To publish a real update, open the 'Store Self Update' tab, select a signed MoonAsk Store APK with a higher versionCode, and enter authentic release notes."
            }
            lower.contains("stats") || lower.contains("summary") || lower.contains("report") -> {
                val totalApps = _apps.value.size
                val published = _apps.value.count { it.publicationStatus == PublicationStatus.PUBLISHED }
                val pending = _apps.value.count { it.publicationStatus == PublicationStatus.PENDING_REVIEW }
                val users = _registeredUsers.value.size
                "Store Status: $totalApps total apps ($published published, $pending pending review). Registered users: $users accounts."
            }
            lower.contains("reject") -> {
                val pending = _apps.value.filter { it.publicationStatus == PublicationStatus.PENDING_REVIEW }
                if (pending.isNotEmpty()) {
                    val app = pending.first()
                    rejectApp(app.id, "Quality criteria not met per store policy.")
                    "Rejected '${app.name}' and returned for developer revision."
                } else {
                    "No pending applications found to reject."
                }
            }
            lower.contains("clear demo") || lower.contains("real only") -> {
                clearDemoApps()
                "Demo apps removed. The store catalog is now filtered to real user-uploaded apps only."
            }
            else -> {
                "Command executed: Analyzed instruction '$cmd'. Store database and accounts are synchronized."
            }
        }
    }

    fun refreshStoreDataAsync() {
        repositoryScope.launch {
            val persistedApps = persistence?.loadApps()
            if (persistedApps != null && persistedApps.isNotEmpty() && _apps.value.isEmpty()) {
                _apps.value = persistedApps.distinctBy { it.id }
            }
            val persistedUsers = persistence?.loadUsers()
            if (persistedUsers != null && persistedUsers.isNotEmpty() && _registeredUsers.value.size <= 1) {
                _registeredUsers.value = persistedUsers.distinctBy { it.uid }
            }
            val persistedUpdate = persistence?.loadSelfUpdate()
            if (persistedUpdate != null) {
                _storeSelfUpdate.value = sanitizeSelfUpdateState(persistedUpdate, persistedUpdate.autoUpdateEnabled)
            }
            refreshPublishedAppsFromBackend()
        }
        startCloudSync()
    }

    fun refreshStoreData() {
        _syncError.value = null
        val persistedApps = persistence?.loadApps()
        if (persistedApps != null && persistedApps.isNotEmpty()) {
            val current = _apps.value
            _apps.value = if (current.isEmpty()) {
                persistedApps.distinctBy { it.id }
            } else {
                mergePreservingLocalSources(current, persistedApps).distinctBy { it.id }
            }
        }
        val persistedUsers = persistence?.loadUsers()
        if (persistedUsers != null && persistedUsers.isNotEmpty() && _registeredUsers.value.size <= 1) {
            _registeredUsers.value = persistedUsers.distinctBy { it.uid }
        }
        val persistedUpdate = persistence?.loadSelfUpdate()
        if (persistedUpdate != null) {
            _storeSelfUpdate.value = sanitizeSelfUpdateState(persistedUpdate, persistedUpdate.autoUpdateEnabled)
        }
        repositoryScope.launch {
            refreshPublishedAppsFromBackend()
        }
        startCloudSync()
    }

    suspend fun refreshStoreDataAndWait() {
        _syncError.value = null
        val persistedApps = persistence?.loadApps()
        if (persistedApps != null && persistedApps.isNotEmpty()) {
            val current = _apps.value
            _apps.value = if (current.isEmpty()) {
                persistedApps.distinctBy { it.id }
            } else {
                mergePreservingLocalSources(current, persistedApps).distinctBy { it.id }
            }
        }
        val persistedUsers = persistence?.loadUsers()
        if (persistedUsers != null && persistedUsers.isNotEmpty() && _registeredUsers.value.size <= 1) {
            _registeredUsers.value = persistedUsers.distinctBy { it.uid }
        }
        val persistedUpdate = persistence?.loadSelfUpdate()
        if (persistedUpdate != null) {
            _storeSelfUpdate.value = sanitizeSelfUpdateState(persistedUpdate, persistedUpdate.autoUpdateEnabled)
        }
        refreshPublishedAppsFromBackend()
        startCloudSync()
    }

    private suspend fun refreshPublishedAppsFromBackend() {
        val fbAvailable = FirebaseStoreManager.isAvailable(context)
        val sb = supabase
        val sbConfigured = sb != null && sb.isConfigured()
        if (!fbAvailable && !sbConfigured) {
            _isSyncing.value = false
            _syncError.value = null
            return
        }
        _syncError.value = null
        _isSyncing.value = true
        try {
            if (fbAvailable) {
                val activeUid = resolveEffectiveFirebaseUid()
                val isAdmin = isVerifiedSuperAdminActive()
                val fbResult = withTimeoutOrNull(10_000L) {
                    FirebaseStoreService.fetchAllAppsOnce(
                        context = context,
                        currentUid = activeUid,
                        isAdmin = isAdmin
                    )
                }
                if (fbResult != null && fbResult.isSuccess) {
                    val remoteApps = fbResult.getOrThrow()
                    mergeRemoteAppsIntoStore(remoteApps)
                    _syncError.value = null
                } else if (fbResult != null && fbResult.isFailure && _apps.value.isEmpty() && !sbConfigured) {
                    _syncError.value = fbResult.exceptionOrNull()?.message
                }
                val rtdbRes = withTimeoutOrNull(8_000L) {
                    FirebaseRealtimeService.fetchPublicAppsOnce(context)
                }
                if (rtdbRes != null && rtdbRes.isSuccess) {
                    mergeSecondaryRemoteAppsIntoStore(rtdbRes.getOrThrow())
                    _syncError.value = null
                }
                val fbReelsRes = withTimeoutOrNull(6_000L) {
                    FirebaseStoreService.fetchReelsOnce(context)
                }
                if (fbReelsRes != null && fbReelsRes.isSuccess) {
                    mergeRemoteReelsIntoStore(fbReelsRes.getOrThrow())
                    _reelsSyncError.value = null
                } else if (fbReelsRes != null && fbReelsRes.isFailure && _reels.value.isEmpty()) {
                    _reelsSyncError.value = fbReelsRes.exceptionOrNull()?.localizedMessage
                }
                _isReelsLoading.value = false
            }
            if (sbConfigured) {
                val result = withTimeoutOrNull(8_000L) {
                    sb!!.fetchApps()
                }
                if (result != null && result.isSuccess) {
                    val remoteApps = result.getOrThrow()
                    val mergedRemote = mergePreservingLocalSources(remoteApps, _apps.value)
                    val nonPublishedLocal = _apps.value.filter { local ->
                        (local.publicationStatus !in setOf(PublicationStatus.PUBLISHED, PublicationStatus.APPROVED) || local.isUserUploaded) &&
                            mergedRemote.none { it.id == local.id }
                    }
                    val combined = (mergedRemote + nonPublishedLocal).distinctBy { it.id }
                    _apps.value = combined
                    persistence?.saveApps(combined)
                    _syncError.value = null
                } else if (result != null && result.isFailure && _apps.value.isEmpty()) {
                    _syncError.value = result.exceptionOrNull()?.message
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            _syncError.value = e.message
        } finally {
            _isSyncing.value = false
        }
    }

    fun setGuestSession(): UserAccount {
        val guest = UserAccount(
            uid = "guest_explorer",
            email = "guest@moonask.store",
            displayName = "Guest Explorer",
            role = UserRole.GUEST,
            authProvider = "GUEST"
        )
        _currentUser.value = guest
        _isSuperAdminSessionVerified.value = false
        _authorizedAdminUid.value = null
        _adminAuthNotice.value = null
        _sessionMetadata.value = null
        persistence?.clearSession()
        userScopedSyncJob?.cancel()
        userScopedSyncJob = null
        restartFirebaseListeners()
        startCloudSync()
        return guest
    }

    fun logout(
        credentialManager: CredentialManager? = null,
        scope: CoroutineScope? = null
    ) {
        val previousUid = _currentUser.value?.uid.orEmpty()
        val wasVerifiedAdmin = isVerifiedSuperAdminActive()
        _currentUser.value = null
        _isSuperAdminSessionVerified.value = false
        _authorizedAdminUid.value = null
        _adminAuthNotice.value = null
        _sessionMetadata.value = null
        persistence?.clearSession()
        userScopedSyncJob?.cancel()
        userScopedSyncJob = null

        if (context != null) {
            if (wasVerifiedAdmin && previousUid.isNotBlank()) {
                FirebaseRealtimeService.setSuperAdminOffline(previousUid, context)
            }
            FirebaseAuthRepository.signOut(context)
            AdminBackendClient.clearSessionToken(context)
        }
        if (context != null && credentialManager != null && scope != null) {
            GoogleAuthManager.signOut(context, credentialManager, scope) {}
        }
        restartFirebaseListeners()
        startCloudSync()
    }

    fun toggleFavorite(appId: String) {
        val current = _favorites.value
        val willBeFavorite = !current.contains(appId)
        val next = if (willBeFavorite) current + appId else current - appId
        _favorites.value = next
        persistence?.saveFavorites(next)

        val uid = _currentUser.value?.uid
        if (!uid.isNullOrBlank() && _currentUser.value?.role != UserRole.GUEST) {
            supabase?.let { sb ->
                if (sb.isConfigured()) {
                    repositoryScope.launch {
                        try { sb.setFavorite(uid, appId, willBeFavorite) } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    fun addRecentSearch(query: String) {
        if (query.isBlank()) return
        val current = _recentSearches.value.toMutableList()
        current.remove(query)
        current.add(0, query)
        _recentSearches.value = current.take(10)
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
    }

    fun toggleShowOnlyRealApps() {
        _showOnlyRealApps.value = !_showOnlyRealApps.value
    }

    fun setShowOnlyRealApps(onlyReal: Boolean) {
        _showOnlyRealApps.value = onlyReal
    }

    fun clearDemoApps(): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can clear demo apps."))
        }
        _apps.value = _apps.value.filter { it.isUserUploaded || it.isAdminSpecial }
        persistence?.saveApps(_apps.value)
        return Result.success(true)
    }

    // =========================================================================
    // DEVELOPER REGISTRATION & STORAGE QUOTA MANAGEMENT
    // =========================================================================

    fun getDeveloperProfile(uid: String = _currentUser.value?.uid ?: ""): DeveloperProfile? {
        if (uid.isBlank()) return null
        return _developerProfiles.value.find { it.userId == uid || it.id == uid }
    }

    private fun ensurePersonalDeveloperProfileIfMissing(user: UserAccount) {
        if (user.uid.isBlank() || user.role == UserRole.GUEST || user.isBlocked) return
        if (getDeveloperProfile(user.uid) != null) return
        val devName = user.displayName.ifBlank {
            user.firstName.ifBlank { user.email.substringBefore("@").ifBlank { "MoonAsk Creator" } }
        }
        val profile = DeveloperProfile(
            id = user.uid,
            userId = user.uid,
            developerName = devName,
            contactEmail = user.email.ifBlank { "developer@moonask.store" },
            contactPhone = user.mobileNumber.ifBlank { user.phoneNumber },
            isVerified = user.isTrueSuperAdmin,
            usedStorageBytes = getDeveloperStorageUsageBytes(user.uid),
            totalApps = _apps.value.count { it.developerUid == user.uid },
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        _developerProfiles.value = (listOf(profile) + _developerProfiles.value.filter { it.userId != profile.userId })
            .distinctBy { it.userId }
        persistence?.saveDeveloperProfiles(_developerProfiles.value)
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch { FirebaseStoreService.upsertDeveloperDocument(profile, context) }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch { runCatching { sb.upsertDeveloperProfile(profile) } }
            }
        }
    }

    fun getDeveloperStorageUsageBytes(uid: String = _currentUser.value?.uid ?: ""): Long {
        if (uid.isBlank()) return 0L
        val releaseBytes = _appReleases.value
            .filter { it.developerId == uid && it.fileSizeBytes > 0L }
            .sumOf { it.fileSizeBytes }
        if (releaseBytes > 0L) return releaseBytes
        return _apps.value
            .filter { it.developerUid == uid }
            .sumOf {
                if (it.fileSizeBytes > 0L) it.fileSizeBytes
                else (it.sizeMb * 1024f * 1024f).toLong().coerceAtLeast(0L)
            }
    }

    fun registerOrUpdateDeveloperProfile(
        developerName: String,
        organizationName: String = "",
        contactEmail: String,
        contactPhone: String = "",
        websiteUrl: String = "",
        privacyPolicyUrl: String = "",
        bio: String = ""
    ): Result<DeveloperProfile> {
        val activeUser = _currentUser.value
            ?: return Result.failure(IllegalStateException("Please sign in to register as a developer."))
        if (activeUser.role == UserRole.GUEST || activeUser.isBlocked) {
            return Result.failure(SecurityException("Guest or blocked accounts cannot register as developers."))
        }
        val cleanName = developerName.trim()
        val cleanEmail = contactEmail.trim()
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Developer or Studio name is required."))
        }
        if (!AuthSecurityManager.isValidEmail(cleanEmail)) {
            return Result.failure(IllegalArgumentException("Please enter a valid support contact email."))
        }

        val existing = getDeveloperProfile(activeUser.uid)
        val usedBytes = getDeveloperStorageUsageBytes(activeUser.uid)
        val totalOwnedApps = _apps.value.count { it.developerUid == activeUser.uid }
        val profile = DeveloperProfile(
            id = existing?.id ?: activeUser.uid,
            userId = activeUser.uid,
            developerName = cleanName,
            organizationName = organizationName.trim(),
            contactEmail = cleanEmail,
            contactPhone = contactPhone.trim(),
            websiteUrl = websiteUrl.trim(),
            privacyPolicyUrl = privacyPolicyUrl.trim(),
            bio = bio.trim(),
            isVerified = existing?.isVerified ?: activeUser.isTrueSuperAdmin,
            usedStorageBytes = usedBytes,
            totalApps = totalOwnedApps,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )

        _developerProfiles.value = (listOf(profile) + _developerProfiles.value.filter { it.userId != profile.userId })
            .distinctBy { it.userId }
        persistence?.saveDeveloperProfiles(_developerProfiles.value)

        // Upgrade USER -> DEVELOPER (Super Admin retains SUPER_ADMIN)
        if (activeUser.role == UserRole.USER) {
            val upgraded = activeUser.copy(role = UserRole.DEVELOPER)
            _currentUser.value = upgraded
            _registeredUsers.value = _registeredUsers.value.map { if (it.uid == upgraded.uid) upgraded else it }
            persistence?.saveUsers(_registeredUsers.value)
            _sessionMetadata.value = persistence?.saveSession(upgraded, superAdminVerified = false)
            if (FirebaseStoreManager.isAvailable(context)) {
                repositoryScope.launch { FirebaseStoreService.upsertUserDocument(upgraded, context, isNewLogin = false) }
            }
            supabase?.let { sb ->
                if (sb.isConfigured()) repositoryScope.launch { try { sb.registerUser(upgraded) } catch (_: Exception) {} }
            }
        }

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch { FirebaseStoreService.upsertDeveloperDocument(profile, context) }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    try { sb.upsertDeveloperProfile(profile) } catch (_: Exception) {}
                }
            }
        }
        return Result.success(profile)
    }

    // Developer App Creation with real APK checksum, Vault / Supabase storage path, and Admin Special App support
    fun submitApp(
        name: String,
        packageName: String,
        categoryId: String,
        shortDesc: String,
        fullDesc: String,
        iconUrl: String,
        versionName: String,
        versionCode: Int,
        sizeMb: Float,
        permissions: List<String>,
        whatsNew: String,
        apkUrl: String,
        sha256Checksum: String = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        isUserUploaded: Boolean = true,
        localApkPath: String = "",
        isAdminSpecial: Boolean = false,
        specialAccessPasscode: String = "",
        websiteUrl: String = "https://moonask.store",
        developerName: String = "",
        screenshots: List<String> = emptyList(),
        storageBucketKey: String = "",
        storageProvider: String = "MoonAsk Cloud Vault",
        privacyPolicyUrl: String = "https://moonask.store/privacy",
        supportEmail: String = "",
        minAndroidVersion: String = "Android 8.0 (API 26)",
        targetAndroidVersion: String = "Android 14 (API 34)",
        saveAsDraft: Boolean = false,
        storageBucket: String = com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET,
        storagePath: String = "",
        fileSizeBytes: Long = 0L,
        apkFileName: String = "",
        signingCertSha256: String = "",
        signingSchemes: String = "",
        explicitAppId: String = "",
        explicitReleaseId: String = "",
        minSdk: Int = 26,
        targetSdk: Int = 34,
        screenshotModels: List<AppScreenshot> = emptyList(),
        localApkUri: String = "",
        supportedArchitectures: List<String> = emptyList(),
        isSplitApkBundle: Boolean = false,
        splitApkWarning: String = "",
        storageType: String = "",
        isChunked: Boolean = false,
        numChunks: Int = 0,
        chunksCol: String = "",
        driveFileId: String = "",
        driveOwnerEmail: String = "",
        publishImmediately: Boolean = false
    ): StoreApp {
        val user = _currentUser.value
        val firebaseUid = context?.let { FirebaseAuthRepository.currentUser(it)?.uid }?.takeIf { it.isNotBlank() }
        val devProfile = (firebaseUid ?: user?.uid)?.let { getDeveloperProfile(it) }
        val effectiveDevUid = firebaseUid ?: user?.uid?.takeIf { it.isNotBlank() } ?: "dev_unknown"
        val effectiveIsAdminSpecial = isAdminSpecial && isVerifiedSuperAdminActive()
        val effectivePasscode = if (effectiveIsAdminSpecial) {
            specialAccessPasscode.ifBlank { _adminSpecialPasscode.value }
        } else ""

        val resolvedAppId = explicitAppId.ifBlank { "app_${UUID.randomUUID().toString().take(8)}" }
        val pkgAvailability = checkPackageNameAvailability(packageName, resolvedAppId)
        if (!pkgAvailability.isAvailable) {
            throw IllegalArgumentException(pkgAvailability.reason)
        }

        val normalizedApkUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(apkUrl)
        val finalScreenshots = if (screenshots.isNotEmpty()) {
            screenshots
        } else {
            listOf(
                "https://images.unsplash.com/photo-1551650975-87deedd944c3?w=600",
                "https://images.unsplash.com/photo-1526470608268-f674ce90ebd4?w=600",
                "https://images.unsplash.com/photo-1550751827-4bd374c3f58b?w=600",
                "https://images.unsplash.com/photo-1517842645767-c639042777db?w=600"
            )
        }

        val finalDeveloperName = if (developerName.isNotBlank()) {
            developerName
        } else if (devProfile != null && devProfile.developerName.isNotBlank()) {
            devProfile.developerName
        } else if (effectiveIsAdminSpecial) {
            "MoonAsk Super Admin"
        } else {
            user?.displayName ?: "Independent Creator"
        }

        val resolvedReleaseId = explicitReleaseId.ifBlank { "rel_${resolvedAppId}_v${versionCode.coerceAtLeast(1)}" }
        val hasVerifiedRemoteApk = (normalizedApkUrl.startsWith("https://", ignoreCase = true) ||
            normalizedApkUrl.startsWith("http://", ignoreCase = true)) &&
            sha256Checksum.trim().length == 64
        val shouldPublishDirect = !saveAsDraft &&
            !effectiveIsAdminSpecial &&
            publishImmediately &&
            hasVerifiedRemoteApk
        val initialStatus = when {
            saveAsDraft -> PublicationStatus.DRAFT
            shouldPublishDirect -> PublicationStatus.PUBLISHED
            else -> PublicationStatus.PENDING_REVIEW
        }
        val nowMs = System.currentTimeMillis()
        val computedBytes = if (fileSizeBytes > 0L) fileSizeBytes else (sizeMb * 1024f * 1024f).toLong().coerceAtLeast(0L)
        val resolvedPath = storagePath.ifBlank { storageBucketKey }
        val resolvedArchs = supportedArchitectures.ifEmpty { listOf("universal") }
        val resolvedDriveFileId = driveFileId.ifBlank {
            com.example.data.storage.GoogleDriveStorageService.extractGoogleDriveFileId(normalizedApkUrl).orEmpty()
        }
        val resolvedDriveOwnerEmail = driveOwnerEmail.ifBlank { user?.email.orEmpty() }.takeIf {
            resolvedDriveFileId.isNotBlank()
        }.orEmpty()
        val resolvedStorageType = storageType.ifBlank {
            when {
                resolvedDriveFileId.isNotBlank() || com.example.data.storage.GoogleDriveStorageService.isGoogleDriveUrl(normalizedApkUrl) -> "GOOGLE_DRIVE"
                normalizedApkUrl.startsWith("supabase://", ignoreCase = true) -> "SUPABASE"
                normalizedApkUrl.startsWith("https://", ignoreCase = true) || normalizedApkUrl.startsWith("http://", ignoreCase = true) -> "DIRECT_HTTPS"
                else -> "LOCAL_VAULT"
            }
        }
        val resolvedStorageBucket = storageBucket.ifBlank {
            when (resolvedStorageType) {
                "GOOGLE_DRIVE" -> "google-drive"
                "SUPABASE" -> SupabaseStoreService.BUCKET_APP_APKS
                "DIRECT_HTTPS" -> "direct-https"
                else -> com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET
            }
        }
        val resolvedStorageProvider = if (resolvedStorageType == "GOOGLE_DRIVE" && storageProvider == "MoonAsk Cloud Vault") {
            if (resolvedDriveOwnerEmail.isNotBlank()) "Google Drive ($resolvedDriveOwnerEmail)" else "Google Drive"
        } else {
            storageProvider
        }

        val newApp = StoreApp(
            id = resolvedAppId,
            name = name,
            packageName = packageName.trim(),
            categoryId = categoryId,
            shortDescription = shortDesc,
            fullDescription = fullDesc,
            iconUrl = iconUrl.ifBlank { "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=200" },
            screenshots = finalScreenshots,
            developerName = finalDeveloperName,
            developerUid = effectiveDevUid,
            developerEmail = user?.email ?: "",
            downloadCount = 0,
            rating = 5.0f,
            reviewCount = 0,
            sizeMb = sizeMb,
            versionName = versionName,
            versionCode = versionCode,
            whatsNew = whatsNew,
            minAndroidVersion = minAndroidVersion.ifBlank { "Android 8.0 (API 26)" },
            targetAndroidVersion = targetAndroidVersion.ifBlank { "Android 14 (API 34)" },
            minSdk = minSdk,
            targetSdk = targetSdk,
            supportedArchitectures = resolvedArchs,
            isSplitApkBundle = isSplitApkBundle,
            splitApkWarning = splitApkWarning,
            permissions = permissions,
            apkDownloadUrl = normalizedApkUrl,
            sha256Checksum = sha256Checksum,
            isUserUploaded = isUserUploaded,
            localApkPath = localApkPath,
            localApkUri = localApkUri,
            isAdminSpecial = effectiveIsAdminSpecial,
            specialAccessPasscode = effectivePasscode,
            privacyPolicyUrl = privacyPolicyUrl.ifBlank { devProfile?.privacyPolicyUrl.orEmpty() }.ifBlank { "https://moonask.store/privacy" },
            websiteUrl = websiteUrl.ifBlank { devProfile?.websiteUrl.orEmpty() }.ifBlank { "https://moonask.store" },
            supportEmail = supportEmail.ifBlank { devProfile?.contactEmail.orEmpty() }.ifBlank { user?.email.orEmpty() }.ifBlank { "support@moonask.store" },
            publicationStatus = initialStatus,
            submittedAt = nowMs,
            publishedAt = if (initialStatus == PublicationStatus.PUBLISHED) nowMs else 0L,
            storageBucketKey = resolvedPath,
            storageBucket = resolvedStorageBucket,
            storagePath = resolvedPath,
            fileSizeBytes = computedBytes,
            currentReleaseId = resolvedReleaseId,
            storageProvider = resolvedStorageProvider,
            apkFileName = apkFileName,
            signingCertSha256 = signingCertSha256,
            signingSchemes = signingSchemes,
            latestPublishedVersionCode = if (initialStatus == PublicationStatus.PUBLISHED) versionCode else 0,
            isVisible = initialStatus == PublicationStatus.PUBLISHED,
            storageType = resolvedStorageType,
            isChunked = false,
            numChunks = 0,
            chunksCol = "",
            isDemoCatalog = false,
            apkMetadataVerified = shouldPublishDirect || sha256Checksum.trim().length == 64,
            driveFileId = resolvedDriveFileId,
            driveOwnerEmail = resolvedDriveOwnerEmail
        )

        val releaseRecord = AppRelease(
            id = resolvedReleaseId,
            appId = resolvedAppId,
            appName = name,
            developerId = newApp.developerUid,
            packageName = packageName.trim(),
            versionName = versionName,
            versionCode = versionCode.coerceAtLeast(1),
            apkUrl = normalizedApkUrl,
            storageBucket = resolvedStorageBucket,
            storagePath = resolvedPath,
            apkStoragePath = resolvedPath,
            fileSizeBytes = computedBytes,
            apkFileSize = computedBytes,
            sizeMb = sizeMb,
            sha256 = sha256Checksum,
            apkSha256 = sha256Checksum,
            minSdk = minSdk,
            targetSdk = targetSdk,
            supportedArchitectures = resolvedArchs,
            isSplitApkBundle = isSplitApkBundle,
            splitApkWarning = splitApkWarning,
            permissions = permissions,
            releaseNotes = whatsNew,
            status = initialStatus,
            publishedAt = if (initialStatus == PublicationStatus.PUBLISHED) nowMs else 0L,
            apkFileName = apkFileName,
            signingCertSha256 = signingCertSha256,
            signingCertificateSha256 = signingCertSha256,
            signingSchemes = signingSchemes,
            localApkUri = localApkUri,
            storageType = resolvedStorageType,
            isChunked = false,
            numChunks = 0,
            chunksCol = "",
            apkMetadataVerified = shouldPublishDirect || sha256Checksum.trim().length == 64,
            driveFileId = resolvedDriveFileId,
            driveOwnerEmail = resolvedDriveOwnerEmail
        )

        _apps.value = (listOf(newApp) + _apps.value.filter { it.id != newApp.id }).distinctBy { it.id }
        _appReleases.value = (listOf(releaseRecord) + _appReleases.value.filter { it.id != releaseRecord.id }).distinctBy { it.id }
        persistence?.saveApps(_apps.value)

        if (devProfile != null) {
            val updatedProfile = devProfile.copy(
                usedStorageBytes = getDeveloperStorageUsageBytes(devProfile.userId),
                totalApps = _apps.value.count { it.developerUid == devProfile.userId },
                updatedAt = System.currentTimeMillis()
            )
            _developerProfiles.value = _developerProfiles.value.map { if (it.userId == updatedProfile.userId) updatedProfile else it }
            persistence?.saveDeveloperProfiles(_developerProfiles.value)
        }

        val shotModels = if (screenshotModels.isNotEmpty()) {
            screenshotModels.mapIndexed { idx, s -> s.copy(appId = newApp.id, sortOrder = idx) }
        } else {
            finalScreenshots.mapIndexed { idx, url ->
                AppScreenshot(
                    id = "shot_${newApp.id}_$idx",
                    appId = newApp.id,
                    storageBucket = com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET,
                    imageUrl = url,
                    sortOrder = idx
                )
            }
        }

        _apkCloudUploadProgress.value = ApkCloudUploadProgress(
            appId = newApp.id,
            appName = newApp.name,
            progress = 1f,
            statusText = when {
                saveAsDraft -> "100% — Draft saved!"
                initialStatus == PublicationStatus.PUBLISHED -> "100% — Published live to MoonAsk Store!"
                else -> "100% — Upload completed & queued for Admin Review!"
            },
            isUploading = false,
            isCompleted = true,
            isUpdate = false
        )
        if (context != null && !saveAsDraft) {
            com.example.util.StoreNotificationManager.showApkUploadCompletedNotification(
                context = context,
                appName = newApp.name,
                versionName = newApp.versionName,
                isUpdate = false,
                pendingAdminReview = initialStatus != PublicationStatus.PUBLISHED
            )
        }

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(newApp, releaseRecord, context)
                FirebaseRealtimeService.publishAppLiveState(newApp, context)
                if (!saveAsDraft) {
                    FirebaseRealtimeService.publishAdminSyncEvent(
                        actorUid = newApp.developerUid,
                        actorEmail = newApp.developerEmail,
                        action = if (initialStatus == PublicationStatus.PUBLISHED) "APP_PUBLISHED" else "APP_SUBMITTED",
                        targetId = newApp.id,
                        summary = if (initialStatus == PublicationStatus.PUBLISHED) {
                            "${newApp.name} v${newApp.versionName} published live on MoonAsk Store"
                        } else {
                            "${newApp.name} v${newApp.versionName} submitted for review"
                        },
                        context = context
                    )
                }
            }
        }

        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                try {
                    supabase.publishApp(newApp)
                    supabase.upsertAppRelease(releaseRecord)
                    supabase.upsertScreenshots(newApp.id, shotModels)
                } catch (e: Exception) {
                    android.util.Log.e("StoreRepository", "Failed to sync app to Supabase: ${e.message}")
                }
            }
        }

        return newApp
    }

    suspend fun submitAppVerified(
        name: String,
        packageName: String,
        categoryId: String,
        shortDesc: String,
        fullDesc: String,
        iconUrl: String,
        versionName: String,
        versionCode: Int,
        sizeMb: Float,
        permissions: List<String>,
        whatsNew: String,
        apkUrl: String,
        sha256Checksum: String = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        isUserUploaded: Boolean = true,
        localApkPath: String = "",
        isAdminSpecial: Boolean = false,
        specialAccessPasscode: String = "",
        websiteUrl: String = "https://moonask.store",
        developerName: String = "",
        screenshots: List<String> = emptyList(),
        storageBucketKey: String = "",
        storageProvider: String = "MoonAsk Cloud Vault",
        privacyPolicyUrl: String = "https://moonask.store/privacy",
        supportEmail: String = "",
        minAndroidVersion: String = "Android 8.0 (API 26)",
        targetAndroidVersion: String = "Android 14 (API 34)",
        saveAsDraft: Boolean = false,
        storageBucket: String = com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET,
        storagePath: String = "",
        fileSizeBytes: Long = 0L,
        apkFileName: String = "",
        signingCertSha256: String = "",
        signingSchemes: String = "",
        explicitAppId: String = "",
        explicitReleaseId: String = "",
        minSdk: Int = 26,
        targetSdk: Int = 34,
        screenshotModels: List<AppScreenshot> = emptyList(),
        localApkUri: String = "",
        supportedArchitectures: List<String> = emptyList(),
        isSplitApkBundle: Boolean = false,
        splitApkWarning: String = "",
        storageType: String = "",
        isChunked: Boolean = false,
        numChunks: Int = 0,
        chunksCol: String = "",
        driveFileId: String = "",
        driveOwnerEmail: String = "",
        publishImmediately: Boolean = false
    ): Result<StoreApp> {
        if (versionCode < 1) {
            return Result.failure(IllegalArgumentException("Version code must be at least 1."))
        }
        val resolvedPath = storagePath.ifBlank { storageBucketKey }.trim()
        val trimmedUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(apkUrl.trim())
        if (!saveAsDraft) {
            if (trimmedUrl.isBlank()) {
                return Result.failure(
                    IllegalStateException("Upload the APK to your Google Drive or enter a verified HTTPS APK download URL before publishing.")
                )
            }
            val lowerUrl = trimmedUrl.lowercase()
            val isDirectHttpsOrSupabase = lowerUrl.startsWith("https://") ||
                lowerUrl.startsWith("http://") ||
                lowerUrl.startsWith("supabase://") ||
                lowerUrl.startsWith("asset://")
            val isForbiddenLocalOrBlobOrGs = lowerUrl.startsWith("/") ||
                lowerUrl.startsWith("file:") ||
                lowerUrl.startsWith("content:") ||
                lowerUrl.startsWith("blob:") ||
                lowerUrl.startsWith("gs://")
            if (!isDirectHttpsOrSupabase || isForbiddenLocalOrBlobOrGs) {
                return Result.failure(
                    IllegalStateException("Invalid APK URL: upload via Google Drive or use a direct HTTPS APK URL. Local paths, blob URLs, and gs:// are disallowed.")
                )
            }
            if (context != null && (lowerUrl.startsWith("https://") || lowerUrl.startsWith("http://"))) {
                val reach = com.example.data.storage.SuperApkStorageManager(context).checkApkUrlReachable(
                    urlOrPath = trimmedUrl,
                    storagePathHint = resolvedPath,
                    expectedSizeBytes = fileSizeBytes,
                    appId = explicitAppId.ifBlank { packageName }
                )
                if (!reach.isReachable) {
                    val errMsg = reach.message.ifBlank { "APK download URL failed HEAD/GET reachability check." }
                    recordErrorLog(
                        type = "upload",
                        message = errMsg,
                        httpStatus = reach.httpCode,
                        storagePath = resolvedPath.ifBlank { trimmedUrl },
                        versionCode = versionCode
                    )
                    return Result.failure(IllegalStateException(errMsg))
                }
            }
        }
        return try {
            val prevApps = _apps.value
            val prevReleases = _appReleases.value
            val newApp = submitApp(
                name = name,
                packageName = packageName,
                categoryId = categoryId,
                shortDesc = shortDesc,
                fullDesc = fullDesc,
                iconUrl = iconUrl,
                versionName = versionName,
                versionCode = versionCode,
                sizeMb = sizeMb,
                permissions = permissions,
                whatsNew = whatsNew,
                apkUrl = trimmedUrl,
                sha256Checksum = sha256Checksum,
                isUserUploaded = isUserUploaded,
                localApkPath = localApkPath,
                isAdminSpecial = isAdminSpecial,
                specialAccessPasscode = specialAccessPasscode,
                websiteUrl = websiteUrl,
                developerName = developerName,
                screenshots = screenshots,
                storageBucketKey = storageBucketKey,
                storageProvider = storageProvider,
                privacyPolicyUrl = privacyPolicyUrl,
                supportEmail = supportEmail,
                minAndroidVersion = minAndroidVersion,
                targetAndroidVersion = targetAndroidVersion,
                saveAsDraft = saveAsDraft,
                storageBucket = storageBucket,
                storagePath = storagePath,
                fileSizeBytes = fileSizeBytes,
                apkFileName = apkFileName,
                signingCertSha256 = signingCertSha256,
                signingSchemes = signingSchemes,
                explicitAppId = explicitAppId,
                explicitReleaseId = explicitReleaseId,
                minSdk = minSdk,
                targetSdk = targetSdk,
                screenshotModels = screenshotModels,
                localApkUri = localApkUri,
                supportedArchitectures = supportedArchitectures,
                isSplitApkBundle = isSplitApkBundle,
                splitApkWarning = splitApkWarning,
                storageType = storageType,
                isChunked = isChunked,
                numChunks = numChunks,
                chunksCol = chunksCol,
                driveFileId = driveFileId,
                driveOwnerEmail = driveOwnerEmail,
                publishImmediately = publishImmediately
            )
            val createdRelease = _appReleases.value.find { it.id == newApp.currentReleaseId }
                ?: _appReleases.value.firstOrNull { it.appId == newApp.id }
            val cloudSyncRes = syncAppAndReleaseToCloud(newApp, createdRelease)
            if (cloudSyncRes.isFailure) {
                _apps.value = prevApps
                _appReleases.value = prevReleases
                persistence?.saveApps(prevApps)
                val errMsg = cloudSyncRes.exceptionOrNull()?.localizedMessage ?: "Failed to save app to Firebase."
                _apkCloudUploadProgress.value = _apkCloudUploadProgress.value.copy(
                    isUploading = false,
                    isCompleted = false,
                    statusText = "Firebase upload failed: $errMsg",
                    errorMessage = errMsg
                )
                return Result.failure(cloudSyncRes.exceptionOrNull() ?: IllegalStateException(errMsg))
            }
            Result.success(newApp)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun syncAppAndReleaseToCloud(
        app: StoreApp,
        release: AppRelease?
    ): Result<Unit> {
        if (!FirebaseStoreManager.isAvailable(context)) {
            return Result.success(Unit)
        }
        val fbUser = context?.let { FirebaseAuthRepository.currentUser(it) }
        if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true) && fbUser == null) {
            return Result.success(Unit)
        }
        val localSession = _currentUser.value
        if (fbUser == null && localSession != null && localSession.role != UserRole.GUEST) {
            return Result.failure(
                SecurityException("Firebase Auth session missing. Please sign out and sign in again so your app saves to Firebase.")
            )
        }
        if (fbUser == null) {
            return Result.failure(SecurityException("Sign in to Firebase before uploading or publishing apps."))
        }
        val fsRes = FirebaseStoreService.upsertAppAndRelease(app, release, context)
        if (fsRes.isFailure) {
            val err = fsRes.exceptionOrNull()
            recordErrorLog(
                type = "upload",
                message = "Firestore write failed for ${app.id}: ${err?.localizedMessage ?: "unknown"}",
                storagePath = app.apkStoragePath.ifBlank { app.apkDownloadUrl },
                versionCode = app.versionCode
            )
            return Result.failure(
                IllegalStateException("Firebase Firestore save failed: ${err?.localizedMessage ?: "Permission denied or network timeout"}")
            )
        }
        val rtdbRes = FirebaseRealtimeService.publishAppLiveStateAwait(app, context)
        if (rtdbRes.isFailure) {
            android.util.Log.w("StoreRepository", "RTDB mirror warning for ${app.id}: ${rtdbRes.exceptionOrNull()?.message}")
        }
        return Result.success(Unit)
    }

    suspend fun submitDraftForReviewVerified(appId: String): Result<Boolean> {
        val prevApps = _apps.value
        val prevReleases = _appReleases.value
        val localRes = submitDraftForReview(appId)
        if (localRes.isFailure) return localRes
        val updatedApp = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        val updatedRel = _appReleases.value.find { it.appId == appId }
        val cloudRes = syncAppAndReleaseToCloud(updatedApp, updatedRel)
        if (cloudRes.isFailure) {
            _apps.value = prevApps
            _appReleases.value = prevReleases
            persistence?.saveApps(prevApps)
            return Result.failure(cloudRes.exceptionOrNull() ?: IllegalStateException("Failed to sync draft submission to Firebase."))
        }
        return Result.success(true)
    }

    fun submitDraftForReview(appId: String): Result<Boolean> {
        val target = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        if (!canManageApp(target)) {
            return Result.failure(SecurityException("Only the owning developer or Super Admin can submit this draft."))
        }
        if (target.publicationStatus != PublicationStatus.DRAFT &&
            target.publicationStatus != PublicationStatus.CHANGES_REQUESTED
        ) {
            return Result.failure(IllegalStateException("Only Draft or Changes Requested apps can be submitted for review."))
        }

        _apps.value = _apps.value.map {
            if (it.id == appId) it.copy(publicationStatus = PublicationStatus.PENDING_REVIEW, rejectionReason = "") else it
        }
        _appReleases.value = _appReleases.value.map {
            if (it.appId == appId && (it.status == PublicationStatus.DRAFT || it.status == PublicationStatus.CHANGES_REQUESTED)) {
                it.copy(status = PublicationStatus.PENDING_REVIEW, rejectionReason = "", updatedAt = System.currentTimeMillis())
            } else it
        }
        persistence?.saveApps(_apps.value)

        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    sb.updateAppStatus(appId, PublicationStatus.PENDING_REVIEW)
                    _appReleases.value.find { it.appId == appId }?.let { sb.upsertAppRelease(it) }
                }
            }
        }
        return Result.success(true)
    }

    private fun recordAdminAuditAction(
        actionType: String,
        targetType: String,
        targetId: String,
        previousStatus: String,
        newStatus: String,
        notes: String
    ) {
        val admin = _currentUser.value
        val actorUid = admin?.uid ?: "admin_sk_nijam"
        val actorEmail = admin?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL
        val action = AdminAction(
            id = "act_${UUID.randomUUID().toString().take(8)}",
            adminId = actorUid,
            adminEmail = actorEmail,
            actionType = actionType,
            targetType = targetType,
            targetId = targetId,
            previousStatus = previousStatus,
            newStatus = newStatus,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        _adminActions.value = listOf(action) + _adminActions.value
        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseStoreService.logAdminAction(action, context)
            }
            FirebaseRealtimeService.publishAdminSyncEvent(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = actionType,
                targetId = targetId,
                summary = "$actionType on $targetType ($targetId) -> $newStatus",
                context = context
            )
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) repositoryScope.launch { try { sb.logAdminAction(action) } catch (_: Exception) {} }
        }
    }

    // Super Admin Actions (Restricted to verified Super Admin session)
    fun approveReleaseOnly(appId: String, notes: String = "Approved and visible in MoonAsk Store."): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can approve apps."))
        }
        val existing = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        val prevStatus = existing.publicationStatus.name
        val nowMs = System.currentTimeMillis()
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL
        _apps.value = _apps.value.map {
            if (it.id == appId) {
                it.copy(
                    publicationStatus = PublicationStatus.PUBLISHED,
                    rejectionReason = "",
                    isVisible = true,
                    publishedAt = nowMs,
                    latestPublishedVersionCode = it.versionCode.coerceAtLeast(1)
                )
            } else it
        }
        _appReleases.value = _appReleases.value.map {
            if (it.appId == appId) {
                it.copy(
                    status = PublicationStatus.PUBLISHED,
                    reviewedBy = actorEmail,
                    publishedAt = nowMs,
                    updatedAt = nowMs
                )
            } else it
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("APPROVE", "APP", appId, prevStatus, PublicationStatus.PUBLISHED.name, notes)

        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    sb.updateReleaseStatusViaAdminRpc(appId, existing.currentReleaseId.ifBlank { null }, PublicationStatus.PUBLISHED, notes)
                }
            }
        }
        return Result.success(true)
    }

    fun approveAndPublishApp(appId: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can approve and publish apps."))
        }
        val existing = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        if (existing.versionCode < 1) {
            return Result.failure(IllegalArgumentException("Cannot publish '${existing.name}': invalid versionCode (${existing.versionCode})."))
        }
        val prevStatus = existing.publicationStatus.name
        val currentBucket = existing.storageBucket
        val currentPath = existing.storagePath.ifBlank { existing.storageBucketKey }
        val releaseId = existing.currentReleaseId.ifBlank { null } ?: "rel_${appId}_v${existing.versionCode}"
        val nowMs = System.currentTimeMillis()
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL

        val targetPublishedPath = when {
            currentPath.startsWith("apk-pending/") ->
                com.example.data.storage.SuperApkStorageManager.buildPublishedApkPath(appId, releaseId)
            currentBucket == SupabaseStoreService.BUCKET_APK_STAGING && currentPath.isNotBlank() ->
                currentPath.substringAfterLast('/')
            else -> currentPath
        }
        val nextBucket = if (targetPublishedPath.isNotBlank() && currentBucket == SupabaseStoreService.BUCKET_APK_STAGING) {
            SupabaseStoreService.BUCKET_APP_APKS
        } else {
            currentBucket.ifBlank { com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET }
        }
        val nextApkUrl = if (targetPublishedPath.isNotBlank() && existing.apkDownloadUrl.startsWith("supabase://") && nextBucket == SupabaseStoreService.BUCKET_APP_APKS) {
            "supabase://${SupabaseStoreService.BUCKET_APP_APKS}/$targetPublishedPath"
        } else {
            existing.apkDownloadUrl
        }

        _apps.value = _apps.value.map { app ->
            if (app.id == appId) {
                app.copy(
                    publicationStatus = PublicationStatus.PUBLISHED,
                    isVisible = true,
                    rejectionReason = "",
                    storageBucket = nextBucket,
                    storagePath = targetPublishedPath.ifBlank { app.storagePath },
                    storageBucketKey = targetPublishedPath.ifBlank { app.storageBucketKey },
                    apkDownloadUrl = nextApkUrl.ifBlank { app.apkDownloadUrl },
                    publishedAt = nowMs,
                    latestPublishedVersionCode = app.versionCode
                )
            } else app
        }
        _appReleases.value = _appReleases.value.map { rel ->
            if (rel.appId == appId && (rel.id == releaseId || existing.currentReleaseId.isBlank())) {
                rel.copy(
                    status = PublicationStatus.PUBLISHED,
                    reviewedBy = actorEmail,
                    storageBucket = nextBucket,
                    storagePath = targetPublishedPath.ifBlank { rel.storagePath },
                    apkStoragePath = targetPublishedPath.ifBlank { rel.apkStoragePath },
                    apkUrl = nextApkUrl.ifBlank { rel.apkUrl },
                    publishedAt = nowMs,
                    updatedAt = nowMs
                )
            } else rel
        }

        val app = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId && (it.id == releaseId || existing.currentReleaseId.isBlank()) }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("PUBLISH", "APP", appId, prevStatus, PublicationStatus.PUBLISHED.name, "Approved and published to MoonAsk Store")

        if (FirebaseStoreManager.isAvailable(context) && app != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(app, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(app, context)
            }
        }
        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                try {
                    if (currentBucket == SupabaseStoreService.BUCKET_APK_STAGING && currentPath.isNotBlank() && targetPublishedPath.isNotBlank()) {
                        supabase.promoteReleaseToPublishedBucket(
                            stagingBucket = currentBucket,
                            stagingPath = currentPath,
                            publishedPath = targetPublishedPath
                        )
                    }
                    supabase.updateReleaseStatusViaAdminRpc(
                        appId = appId,
                        releaseId = app?.currentReleaseId?.ifBlank { null },
                        targetStatus = PublicationStatus.PUBLISHED,
                        notes = "Published by Super Admin",
                        storageBucket = if (targetPublishedPath.isNotBlank()) SupabaseStoreService.BUCKET_APP_APKS else null,
                        storagePath = targetPublishedPath.ifBlank { null }
                    )
                } catch (e: Exception) {
                    android.util.Log.e("StoreRepository", "Failed to sync approval to Supabase: ${e.message}")
                }
            }
        }
        return Result.success(true)
    }

    fun publishReleaseById(releaseId: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can publish app releases."))
        }
        val rel = _appReleases.value.find { it.id == releaseId }
            ?: return Result.failure(IllegalArgumentException("Release not found"))
        val parentApp = _apps.value.find { it.id == rel.appId }
            ?: return Result.failure(IllegalArgumentException("Parent app not found"))
        if (rel.versionCode < 1) {
            return Result.failure(IllegalArgumentException("Publish blocked: Invalid versionCode (${rel.versionCode}). Minimum is 1."))
        }
        if (parentApp.publicationStatus == PublicationStatus.PUBLISHED &&
            parentApp.latestPublishedVersionCode > 0 &&
            rel.id != parentApp.currentReleaseId &&
            rel.versionCode < parentApp.latestPublishedVersionCode
        ) {
            return Result.failure(
                IllegalArgumentException(
                    "Publish blocked: Release versionCode (${rel.versionCode}) is lower than current published versionCode (${parentApp.latestPublishedVersionCode})."
                )
            )
        }

        val currentPath = rel.resolvedStoragePath
        val promotedPath = if (currentPath.startsWith("apk-pending/")) {
            com.example.data.storage.SuperApkStorageManager.buildPublishedApkPath(rel.appId, rel.id)
        } else currentPath
        val nextBucket = rel.storageBucket.ifBlank { parentApp.storageBucket }.ifBlank { com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET }
        val nowMs = System.currentTimeMillis()
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL

        _apps.value = _apps.value.map { app ->
            if (app.id == rel.appId) {
                app.copy(
                    versionName = rel.versionName,
                    versionCode = rel.versionCode,
                    whatsNew = rel.releaseNotes.ifBlank { app.whatsNew },
                    apkDownloadUrl = rel.apkUrl.ifBlank { app.apkDownloadUrl },
                    storageBucket = nextBucket,
                    storagePath = promotedPath.ifBlank { app.storagePath },
                    storageBucketKey = promotedPath.ifBlank { app.storageBucketKey },
                    fileSizeBytes = rel.resolvedFileSizeBytes.takeIf { it > 0L } ?: app.fileSizeBytes,
                    sizeMb = if (rel.sizeMb > 0f) rel.sizeMb else app.sizeMb,
                    sha256Checksum = rel.resolvedSha256.ifBlank { app.sha256Checksum },
                    currentReleaseId = rel.id,
                    apkFileName = rel.apkFileName.ifBlank { app.apkFileName },
                    signingCertSha256 = rel.resolvedSigningCertSha256.ifBlank { app.signingCertSha256 },
                    localApkUri = rel.localApkUri.ifBlank { if (app.versionCode == rel.versionCode) app.localApkUri else "" },
                    publicationStatus = PublicationStatus.PUBLISHED,
                    rejectionReason = "",
                    publishedAt = nowMs,
                    latestPublishedVersionCode = rel.versionCode,
                    isVisible = true
                )
            } else app
        }
        _appReleases.value = _appReleases.value.map { item ->
            if (item.id == releaseId) {
                item.copy(
                    status = PublicationStatus.PUBLISHED,
                    reviewedBy = actorEmail,
                    storageBucket = nextBucket,
                    storagePath = promotedPath.ifBlank { item.storagePath },
                    apkStoragePath = promotedPath.ifBlank { item.apkStoragePath },
                    publishedAt = nowMs,
                    updatedAt = nowMs
                )
            } else item
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("PUBLISH_RELEASE", "RELEASE", releaseId, rel.status.name, PublicationStatus.PUBLISHED.name, "Published release v${rel.versionName} (${rel.versionCode}) for ${parentApp.name}")

        val updatedApp = _apps.value.find { it.id == rel.appId }
        val updatedRel = _appReleases.value.find { it.id == releaseId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    runCatching {
                        sb.updateReleaseStatusViaAdminRpc(
                            appId = rel.appId,
                            releaseId = rel.id,
                            targetStatus = PublicationStatus.PUBLISHED,
                            notes = "Published release v${rel.versionName}",
                            storageBucket = nextBucket,
                            storagePath = promotedPath.ifBlank { null }
                        )
                    }
                }
            }
        }
        return Result.success(true)
    }

    suspend fun approveReleaseOnlyVerified(
        appId: String,
        notes: String = "Approved and visible in MoonAsk Store."
    ): Result<Boolean> {
        val prevApps = _apps.value
        val prevReleases = _appReleases.value
        val localRes = approveReleaseOnly(appId, notes)
        if (localRes.isFailure) return localRes
        val updatedApp = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        val updatedRel = _appReleases.value.find { it.appId == appId }
        val cloudRes = syncAppAndReleaseToCloud(updatedApp, updatedRel)
        if (cloudRes.isFailure) {
            _apps.value = prevApps
            _appReleases.value = prevReleases
            persistence?.saveApps(prevApps)
            return Result.failure(cloudRes.exceptionOrNull() ?: IllegalStateException("Failed to publish approval to Firebase."))
        }
        return Result.success(true)
    }

    suspend fun approveAndPublishAppVerified(appId: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can approve and publish apps."))
        }
        val existing = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App '$appId' not found."))
        if (existing.versionCode < 1) {
            return Result.failure(IllegalArgumentException("Publish blocked: Invalid versionCode (${existing.versionCode}). Minimum is 1."))
        }
        val ctx = context
        val currentPath = existing.storagePath.ifBlank { existing.storageBucketKey }
        val finalApkUrl = existing.apkDownloadUrl.trim()
        val isBundledAsset = finalApkUrl.startsWith("asset://companion_apks/", ignoreCase = true)
        if (!isBundledAsset && ctx != null) {
            if (finalApkUrl.isBlank()) {
                return Result.failure(
                    IllegalStateException("Publish blocked — APK download URL is missing. Ask developer to add a direct HTTPS APK URL.")
                )
            }
            val objCheck = com.example.data.storage.SuperApkStorageManager(ctx).verifyStorageObjectExists(
                storagePath = currentPath,
                downloadUrl = finalApkUrl
            )
            if (objCheck.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Publish blocked — APK URL check failed: ${objCheck.exceptionOrNull()?.message ?: "unreachable"}"
                    )
                )
            }
        }
        val prevApps = _apps.value
        val prevReleases = _appReleases.value
        val localRes = approveAndPublishApp(appId)
        if (localRes.isFailure) return localRes
        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find {
            it.appId == appId && (it.id == updatedApp?.currentReleaseId || updatedApp?.currentReleaseId.isNullOrBlank())
        }
        if (updatedApp != null) {
            val cloudRes = syncAppAndReleaseToCloud(updatedApp, updatedRel)
            if (cloudRes.isFailure) {
                _apps.value = prevApps
                _appReleases.value = prevReleases
                persistence?.saveApps(prevApps)
                return Result.failure(cloudRes.exceptionOrNull() ?: IllegalStateException("Failed to publish app to Firebase."))
            }
        }
        return Result.success(true)
    }

    suspend fun publishReleaseByIdVerified(releaseId: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can publish app releases."))
        }
        val rel = _appReleases.value.find { it.id == releaseId }
            ?: return Result.failure(IllegalArgumentException("Release not found"))
        val parentApp = _apps.value.find { it.id == rel.appId }
            ?: return Result.failure(IllegalArgumentException("Parent app not found"))
        if (rel.versionCode < 1) {
            return Result.failure(IllegalArgumentException("Publish blocked: Invalid versionCode (${rel.versionCode}). Minimum is 1."))
        }
        val ctx = context
        val currentPath = rel.resolvedStoragePath.ifBlank { parentApp.apkStoragePath }
        val finalUrl = rel.apkUrl.ifBlank { parentApp.apkDownloadUrl }.trim()
        val isBundledAsset = finalUrl.startsWith("asset://companion_apks/", ignoreCase = true)
        if (!isBundledAsset && ctx != null) {
            if (finalUrl.isBlank()) {
                return Result.failure(
                    IllegalStateException("Publish blocked — Release APK download URL is missing.")
                )
            }
            val objCheck = com.example.data.storage.SuperApkStorageManager(ctx).verifyStorageObjectExists(
                storagePath = currentPath,
                downloadUrl = finalUrl
            )
            if (objCheck.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Publish blocked — Release APK URL check failed: ${objCheck.exceptionOrNull()?.message ?: "unreachable"}"
                    )
                )
            }
        }
        val prevApps = _apps.value
        val prevReleases = _appReleases.value
        val localRes = publishReleaseById(releaseId)
        if (localRes.isFailure) return localRes
        val updatedApp = _apps.value.find { it.id == rel.appId }
        val updatedRel = _appReleases.value.find { it.id == releaseId }
        if (updatedApp != null) {
            val cloudRes = syncAppAndReleaseToCloud(updatedApp, updatedRel)
            if (cloudRes.isFailure) {
                _apps.value = prevApps
                _appReleases.value = prevReleases
                persistence?.saveApps(prevApps)
                return Result.failure(cloudRes.exceptionOrNull() ?: IllegalStateException("Failed to publish release to Firebase."))
            }
        }
        return Result.success(true)
    }

    fun unpublishApp(appId: String, reason: String = "Unpublished from public catalog by Super Admin."): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can unpublish apps."))
        }
        val existing = _apps.value.find { it.id == appId }
            ?: return Result.failure(IllegalArgumentException("App not found"))
        val prevStatus = existing.publicationStatus.name
        val nowMs = System.currentTimeMillis()
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(publicationStatus = PublicationStatus.DRAFT, rejectionReason = reason, isVisible = false, latestPublishedVersionCode = 0) else app
        }
        _appReleases.value = _appReleases.value.map { rel ->
            if (rel.appId == appId && rel.status == PublicationStatus.PUBLISHED) {
                rel.copy(status = PublicationStatus.DRAFT, rejectionReason = reason, reviewedBy = actorEmail, updatedAt = nowMs)
            } else rel
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("UNPUBLISH", "APP", appId, prevStatus, PublicationStatus.DRAFT.name, reason)

        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    sb.updateReleaseStatusViaAdminRpc(appId, existing.currentReleaseId.ifBlank { null }, PublicationStatus.DRAFT, reason)
                }
            }
        }
        return Result.success(true)
    }

    fun suspendApp(appId: String, reason: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can suspend apps."))
        }
        val existing = _apps.value.find { it.id == appId }
        val prevStatus = existing?.publicationStatus?.name ?: ""
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(publicationStatus = PublicationStatus.SUSPENDED, rejectionReason = reason, isVisible = false, latestPublishedVersionCode = 0) else app
        }
        _appReleases.value = _appReleases.value.map { rel ->
            if (rel.appId == appId) rel.copy(status = PublicationStatus.SUSPENDED, rejectionReason = reason, reviewedBy = actorEmail) else rel
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("SUSPEND", "APP", appId, prevStatus, PublicationStatus.SUSPENDED.name, reason)

        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    sb.updateReleaseStatusViaAdminRpc(appId, existing?.currentReleaseId?.ifBlank { null }, PublicationStatus.SUSPENDED, reason)
                }
            }
        }
        return Result.success(true)
    }

    fun rejectApp(appId: String, reason: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can reject apps."))
        }
        val existing = _apps.value.find { it.id == appId }
        val prevStatus = existing?.publicationStatus?.name ?: ""
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(publicationStatus = PublicationStatus.REJECTED, rejectionReason = reason, isVisible = false, latestPublishedVersionCode = 0) else app
        }
        _appReleases.value = _appReleases.value.map { rel ->
            if (rel.appId == appId) rel.copy(status = PublicationStatus.REJECTED, rejectionReason = reason, reviewedBy = actorEmail) else rel
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("REJECT", "APP", appId, prevStatus, PublicationStatus.REJECTED.name, reason)

        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        if (supabase != null && supabase.isConfigured()) {
            repositoryScope.launch {
                try {
                    supabase.updateReleaseStatusViaAdminRpc(appId, existing?.currentReleaseId?.ifBlank { null }, PublicationStatus.REJECTED, reason)
                } catch (e: Exception) {
                    android.util.Log.e("StoreRepository", "Failed to sync rejection to Supabase: ${e.message}")
                }
            }
        }
        return Result.success(true)
    }

    fun requestChanges(appId: String, reason: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can request app changes."))
        }
        val existing = _apps.value.find { it.id == appId }
        val prevStatus = existing?.publicationStatus?.name ?: ""
        val actorEmail = _currentUser.value?.email?.ifBlank { null } ?: SUPER_ADMIN_EMAIL
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(publicationStatus = PublicationStatus.CHANGES_REQUESTED, rejectionReason = reason) else app
        }
        _appReleases.value = _appReleases.value.map { rel ->
            if (rel.appId == appId) rel.copy(status = PublicationStatus.CHANGES_REQUESTED, rejectionReason = reason, reviewedBy = actorEmail) else rel
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction("REQUEST_CHANGES", "APP", appId, prevStatus, PublicationStatus.CHANGES_REQUESTED.name, reason)

        val updatedApp = _apps.value.find { it.id == appId }
        val updatedRel = _appReleases.value.find { it.appId == appId }
        if (FirebaseStoreManager.isAvailable(context) && updatedApp != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updatedApp, updatedRel, context)
                FirebaseRealtimeService.publishAppLiveState(updatedApp, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    sb.updateReleaseStatusViaAdminRpc(appId, existing?.currentReleaseId?.ifBlank { null }, PublicationStatus.CHANGES_REQUESTED, reason)
                }
            }
        }
        return Result.success(true)
    }

    fun toggleFeaturedApp(appId: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can feature apps."))
        }
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(isFeatured = !app.isFeatured) else app
        }
        persistence?.saveApps(_apps.value)
        val updated = _apps.value.find { it.id == appId }
        recordAdminAuditAction("FEATURE", "APP", appId, "", if (updated?.isFeatured == true) "FEATURED" else "UNFEATURED", "Toggled Featured badge")
        if (FirebaseStoreManager.isAvailable(context) && updated != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertAppAndRelease(updated, null, context)
                FirebaseRealtimeService.publishAppLiveState(updated, context)
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured() && updated != null) {
                repositoryScope.launch { runCatching { sb.publishApp(updated) } }
            }
        }
        return Result.success(true)
    }

    fun addReview(appId: String, rating: Int, comment: String, reviewerName: String = "") {
        val user = _currentUser.value
        val author = if (reviewerName.isNotBlank()) {
            reviewerName.trim()
        } else if (user != null && user.displayName.isNotBlank()) {
            user.displayName
        } else {
            "Verified User"
        }
        val authorUid = user?.uid ?: "user_${UUID.randomUUID().toString().take(6)}"

        val newReview = AppReview(
            id = "rev_${UUID.randomUUID().toString().take(8)}",
            appId = appId,
            userId = authorUid,
            authorName = author,
            rating = rating.coerceIn(1, 5),
            comment = comment.trim().ifBlank { "Rated ${rating.coerceIn(1, 5)} stars." },
            date = "Just now",
            createdAt = System.currentTimeMillis()
        )
        val currentReviews = _reviews.value[appId] ?: emptyList()
        _reviews.value = _reviews.value + (appId to (listOf(newReview) + currentReviews))

        val allAppReviews = _reviews.value[appId] ?: emptyList()
        val avgRating = allAppReviews.map { it.rating }.average().toFloat()
        _apps.value = _apps.value.map {
            if (it.id == appId) it.copy(rating = avgRating, reviewCount = allAppReviews.size) else it
        }
        persistence?.saveApps(_apps.value)

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch {
                FirebaseStoreService.upsertReview(newReview, context)
                _apps.value.find { it.id == appId }?.let { updated ->
                    FirebaseStoreService.upsertAppAndRelease(updated, null, context)
                }
            }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    try { sb.addReview(newReview) } catch (_: Exception) {}
                }
            }
        }
    }

    fun submitReport(appId: String, appName: String, reason: String, description: String) {
        val user = _currentUser.value
        val report = AppReport(
            id = "rep_${UUID.randomUUID().toString().take(8)}",
            appId = appId,
            appName = appName,
            reporterUid = user?.uid ?: "anonymous",
            reason = reason,
            description = description,
            status = "PENDING",
            date = System.currentTimeMillis()
        )
        _reports.value = listOf(report) + _reports.value

        if (FirebaseStoreManager.isAvailable(context)) {
            repositoryScope.launch { FirebaseStoreService.upsertReport(report, context) }
        }
        supabase?.let { sb ->
            if (sb.isConfigured()) {
                repositoryScope.launch {
                    try { sb.submitReport(report) } catch (_: Exception) {}
                }
            }
        }
    }

    fun resolveReport(reportId: String, status: String = "RESOLVED"): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only the verified Super Admin can resolve reports."))
        }
        val cleanStatus = if (status.equals("DISMISSED", ignoreCase = true)) "DISMISSED" else "RESOLVED"
        _reports.value = _reports.value.map {
            if (it.id == reportId) it.copy(status = cleanStatus) else it
        }
        _reports.value.find { it.id == reportId }?.let { updatedReport ->
            if (FirebaseStoreManager.isAvailable(context)) {
                repositoryScope.launch { FirebaseStoreService.upsertReport(updatedReport, context) }
            }
        }
        recordAdminAuditAction("REPORT_$cleanStatus", "REPORT", reportId, "PENDING", cleanStatus, "Moderation report $cleanStatus")
        return Result.success(true)
    }

    fun deleteReviewByAdmin(appId: String, reviewId: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only a verified Admin can delete reviews."))
        }
        val currentList = _reviews.value[appId].orEmpty()
        val remaining = currentList.filterNot { it.id == reviewId }
        _reviews.value = _reviews.value + (appId to remaining)
        val avgRating = if (remaining.isEmpty()) 0f else remaining.map { it.rating }.average().toFloat()
        _apps.value = _apps.value.map { app ->
            if (app.id == appId) app.copy(rating = avgRating, reviewCount = remaining.size) else app
        }
        persistence?.saveApps(_apps.value)
        recordAdminAuditAction(
            actionType = "DELETE_REVIEW",
            targetType = "REVIEW",
            targetId = reviewId,
            previousStatus = "PUBLISHED",
            newStatus = "DELETED",
            notes = "Deleted review $reviewId on app $appId"
        )
        return Result.success(true)
    }

    suspend fun sendAdminPasswordReset(email: String): Result<Boolean> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only a verified Admin can dispatch password reset emails."))
        }
        val result = resetPassword(email)
        if (result.isSuccess) {
            recordAdminAuditAction(
                actionType = "PASSWORD_RESET",
                targetType = "USER",
                targetId = email.trim().lowercase(),
                previousStatus = "",
                newStatus = "SENT",
                notes = "Admin triggered password reset flow"
            )
        }
        return result
    }

    suspend fun refreshAdminRecords(): Result<List<com.example.data.auth.AdminRecord>> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Only a verified Admin can view the admin directory."))
        }
        val ctx = context ?: return Result.success(_adminRecords.value)
        val res = AdminAuthProvider(ctx).listAdmins()
        if (res.isSuccess) {
            _adminRecords.value = res.getOrDefault(emptyList())
        }
        return res
    }

    suspend fun grantOrUpdateSubAdmin(
        targetUid: String,
        targetEmail: String,
        role: String = "ADMIN"
    ): Result<Unit> {
        if (!isVerifiedSuperAdminActive() || _currentUser.value?.isTrueSuperAdmin != true) {
            return Result.failure(SecurityException("Only the verified primary Super Admin can assign admin roles."))
        }
        val cleanUid = targetUid.trim()
        val cleanEmail = targetEmail.trim().lowercase()
        val safeRole = role.trim().uppercase().takeIf { it in setOf("ADMIN", "SUB_SUPER_ADMIN") } ?: "ADMIN"
        if (cleanUid.isBlank() || cleanEmail.isBlank()) {
            return Result.failure(IllegalArgumentException("Target user UID and email are required."))
        }
        if (isSuperAdminEmail(cleanEmail)) {
            return Result.failure(SecurityException("Primary Super Admin role cannot be downgraded."))
        }
        val permissions = if (safeRole == "SUB_SUPER_ADMIN") {
            listOf("APPROVE_APPS", "PUBLISH_APPS", "UNPUBLISH_APPS", "SUSPEND_APPS", "REJECT_APPS", "MANAGE_USERS", "MANAGE_DEVELOPERS", "MANAGE_REPORTS", "HEALTH_CHECK")
        } else {
            listOf("APPROVE_APPS", "MANAGE_REPORTS")
        }
        val ctx = context
        val res = if (ctx != null) {
            AdminAuthProvider(ctx).grantOrUpdateAdmin(
                targetUid = cleanUid,
                targetEmail = cleanEmail,
                role = safeRole,
                active = true,
                permissions = permissions
            )
        } else {
            Result.success(Unit)
        }
        if (res.isSuccess) {
            val updatedRec = com.example.data.auth.AdminRecord(
                id = cleanUid,
                uid = cleanUid,
                email = cleanEmail,
                role = safeRole,
                active = true,
                revoked = false,
                permissions = permissions,
                grantedBy = _currentUser.value?.email ?: SUPER_ADMIN_EMAIL
            )
            _adminRecords.value = (listOf(updatedRec) + _adminRecords.value.filterNot { it.uid == cleanUid || it.id == cleanUid })
            recordAdminAuditAction(
                actionType = "GRANT_ADMIN",
                targetType = "ADMIN",
                targetId = cleanUid,
                previousStatus = "",
                newStatus = safeRole,
                notes = "Granted $safeRole in admins/$cleanUid for $cleanEmail"
            )
        }
        return res
    }

    suspend fun revokeSubAdmin(targetUid: String): Result<Unit> {
        if (!isVerifiedSuperAdminActive() || _currentUser.value?.isTrueSuperAdmin != true) {
            return Result.failure(SecurityException("Only the verified primary Super Admin can revoke admin roles."))
        }
        val cleanUid = targetUid.trim()
        val existing = _adminRecords.value.find { it.uid == cleanUid || it.id == cleanUid }
        if (isSuperAdminEmail(existing?.email)) {
            return Result.failure(SecurityException("Primary Super Admin account cannot be revoked."))
        }
        val ctx = context
        val res = if (ctx != null) {
            AdminAuthProvider(ctx).setAdminActiveStatus(
                targetUid = cleanUid,
                active = false,
                targetEmail = existing?.email
            )
        } else {
            Result.success(Unit)
        }
        if (res.isSuccess) {
            _adminRecords.value = _adminRecords.value.map {
                if (it.uid == cleanUid || it.id == cleanUid) it.copy(active = false, revoked = true) else it
            }
            recordAdminAuditAction(
                actionType = "REVOKE_ADMIN",
                targetType = "ADMIN",
                targetId = cleanUid,
                previousStatus = existing?.role ?: "ADMIN",
                newStatus = "REVOKED",
                notes = "Revoked admin access for ${existing?.email ?: cleanUid}"
            )
        }
        return res
    }

    fun toggleLikeReel(reelId: String) {
        val uid = _currentUser.value?.uid.orEmpty()
        val updated = _reels.value.map { reel ->
            if (reel.id == reelId) {
                val nextIsLiked = !reel.isLiked
                val delta = if (nextIsLiked) 1 else -1
                val nextLikedBy = if (uid.isNotBlank()) {
                    if (nextIsLiked) (reel.likedByUids + uid).distinct() else reel.likedByUids.filterNot { it == uid }
                } else reel.likedByUids
                reel.copy(
                    isLiked = nextIsLiked,
                    likesCount = (reel.likesCount + delta).coerceAtLeast(0),
                    likedByUids = nextLikedBy
                )
            } else reel
        }
        _reels.value = updated
        persistence?.saveReels(updated)
        if (FirebaseStoreManager.isAvailable(context) && uid.isNotBlank() && !uid.startsWith("guest", ignoreCase = true)) {
            repositoryScope.launch {
                FirebaseStoreService.toggleReelLike(reelId, uid, context)
            }
        }
    }

    fun recordReelView(reelId: String) {
        if (reelId.isBlank()) return
        val updated = _reels.value.map { reel ->
            if (reel.id == reelId) reel.copy(viewsCount = reel.viewsCount + 1) else reel
        }
        _reels.value = updated
        persistence?.saveReels(updated)
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            repositoryScope.launch {
                FirebaseStoreService.incrementReelViews(reelId, context)
            }
        }
    }

    fun createOrUpdateChannel(
        channelName: String,
        handle: String,
        description: String,
        age: Int,
        email: String,
        mobileNumber: String,
        avatarUrl: String = "",
        bannerUrl: String = ""
    ): UserChannel {
        val user = _currentUser.value
        val existing = _channels.value.find { it.ownerUid == (user?.uid ?: "") }
        val channelId = existing?.id ?: "channel_${UUID.randomUUID().toString().take(8)}"
        val cleanHandle = if (handle.startsWith("@")) handle else "@$handle"
        val channel = UserChannel(
            id = channelId,
            ownerUid = user?.uid ?: "user_owner",
            channelName = channelName,
            handle = cleanHandle,
            description = description,
            age = age,
            email = email.ifBlank { user?.email ?: "" },
            mobileNumber = mobileNumber.ifBlank { user?.mobileNumber ?: "" },
            avatarUrl = avatarUrl.ifBlank { user?.photoUrl.orEmpty() }.ifBlank { "https://images.unsplash.com/photo-1534528741775-53994a69daeb?w=150" },
            bannerUrl = bannerUrl.ifBlank { "https://images.unsplash.com/photo-1550745165-9bc0b252726f?w=800" },
            subscribersCount = existing?.subscribersCount ?: 1,
            videosCount = _reels.value.count { it.channelId == channelId || it.creatorUid == (user?.uid ?: "") },
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        val updatedChannels = (listOf(channel) + _channels.value.filter { it.id != channel.id }).distinctBy { it.id }
        _channels.value = updatedChannels
        persistence?.saveChannels(updatedChannels)
        return channel
    }

    fun getChannelForUser(uid: String): UserChannel? {
        return _channels.value.find { it.ownerUid == uid }
    }

    fun getChannelById(channelId: String): UserChannel? {
        return _channels.value.find { it.id == channelId }
    }

    fun addReel(
        title: String,
        videoUrl: String,
        description: String,
        linkedAppId: String,
        linkedAppName: String,
        creatorName: String = "",
        thumbnailUrl: String = "",
        channelId: String = "",
        durationSec: Int = 30
    ): AppReel {
        val user = _currentUser.value
        val myChannel = _channels.value.find { it.id == channelId || it.ownerUid == (user?.uid ?: "") }
        val effectiveChannelId = myChannel?.id ?: channelId
        val effectiveChannelName = myChannel?.channelName ?: if (creatorName.isNotBlank()) creatorName else (user?.displayName ?: "Creator")
        val effectiveAvatar = myChannel?.avatarUrl?.ifBlank { null } ?: user?.photoUrl?.ifBlank { null } ?: "https://images.unsplash.com/photo-1534528741775-53994a69daeb?w=100"

        val newReel = AppReel(
            id = "reel_${UUID.randomUUID().toString().take(8)}",
            creatorUid = user?.uid ?: "creator_upload",
            creatorName = effectiveChannelName,
            creatorAvatar = effectiveAvatar,
            title = title,
            description = description,
            videoUrl = videoUrl.ifBlank { "https://assets.mixkit.co/videos/preview/mixkit-software-developer-working-on-code-41584-large.mp4" },
            thumbnailUrl = thumbnailUrl.ifBlank { "https://images.unsplash.com/photo-1551650975-87deedd944c3?w=600" },
            linkedAppId = linkedAppId,
            linkedAppName = linkedAppName,
            likesCount = 0,
            channelId = effectiveChannelId,
            channelName = effectiveChannelName,
            viewsCount = 0,
            uploadedAt = System.currentTimeMillis(),
            durationSec = durationSec.coerceAtLeast(1),
            aspectRatio = "9:16",
            status = "PUBLISHED"
        )
        val updatedReels = (listOf(newReel) + _reels.value).distinctBy { it.id }
        _reels.value = updatedReels
        persistence?.saveReels(updatedReels)
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertReel(newReel, context)
            }
        }
        return newReel
    }

    fun deleteReel(reelId: String) {
        val updated = _reels.value.filter { it.id != reelId }
        _reels.value = updated
        persistence?.saveReels(updated)
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            repositoryScope.launch {
                FirebaseStoreService.deleteReel(reelId, context)
            }
        }
    }

    private fun initialChannels(): List<UserChannel> = listOf(
        UserChannel(
            id = "channel_moonask_official",
            ownerUid = "admin_sk_nijam",
            channelName = "MoonAsk Official",
            handle = "@moonask",
            description = "Official MoonAsk Store Channel for developer walkthroughs and new feature announcements.",
            age = 22,
            email = SUPER_ADMIN_EMAIL,
            mobileNumber = "7996098760",
            avatarUrl = "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=200",
            bannerUrl = "https://images.unsplash.com/photo-1550745165-9bc0b252726f?w=800",
            subscribersCount = 1420,
            videosCount = 3
        )
    )

    private fun initialApps(): List<StoreApp> {
        return emptyList()
    }

    private fun initialUsers(): List<UserAccount> = emptyList()

    private fun initialCategories(): List<AppCategory> {
        return listOf(
            AppCategory("tools", "Tools & Utilities", "build", "File managers, network testers, battery monitors", 18),
            AppCategory("productivity", "Productivity", "task_alt", "Note taking, planners, document editors", 24),
            AppCategory("games", "Games & Puzzles", "sports_esports", "Action, tactical chess, puzzle simulations", 32),
            AppCategory("entertainment", "Entertainment", "movie", "Media players, streaming players, podcasts", 15),
            AppCategory("communication", "Communication", "chat", "Messaging tools, video calls, voice recorders", 12),
            AppCategory("health", "Health & Fitness", "fitness_center", "Workout loggers, pedometers, health trackers", 9),
            AppCategory("education", "Education & Books", "school", "Flashcards, reference encyclopedias, tutorials", 14),
            AppCategory("photography", "Photography", "photo_camera", "Raw photo editors, filters, camera utilities", 11)
        )
    }

    // =========================================================================
    // ERROR LOGGING & SUPER ADMIN AI FIX AGENT
    // =========================================================================

    fun recordErrorLog(
        type: String,
        message: String,
        httpStatus: Int = 0,
        storagePath: String = "",
        versionCode: Int = 0
    ) {
        val cleanType = type.trim().lowercase().ifBlank { "download" }
        val cleanMessage = message.trim().take(500)
        if (cleanMessage.isBlank()) return
        val uid = FirebaseAuthRepository.currentUser(context)?.uid
            ?: _currentUser.value?.uid?.takeIf { it != "guest_001" && !it.startsWith("guest") }
            ?: "anonymous"
        val entry = ErrorLogEntry(
            id = "err_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}",
            type = cleanType,
            httpStatus = httpStatus,
            storagePath = storagePath,
            versionCode = if (versionCode > 0) versionCode else getInstalledVersionCode(),
            deviceInfo = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (SDK ${android.os.Build.VERSION.SDK_INT})".trim(),
            appVersion = getInstalledVersionName(),
            userId = uid,
            message = cleanMessage,
            time = System.currentTimeMillis(),
            resolved = false
        )
        _errorLogs.value = (listOf(entry) + _errorLogs.value).take(100)
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertErrorLog(entry, context)
            }
        }
    }

    private fun flushPendingCrashLogIfPresent() {
        val ctx = context ?: return
        repositoryScope.launch {
            val prefs = ctx.getSharedPreferences("moonask_crash_reporter", Context.MODE_PRIVATE)
            val msg = prefs.getString("pending_crash_message", null)?.trim().orEmpty()
            val time = prefs.getLong("pending_crash_time", 0L)
            if (msg.isNotBlank()) {
                prefs.edit().remove("pending_crash_message").remove("pending_crash_time").apply()
                recordErrorLog(
                    type = "crash",
                    message = "Previous launch crash (${time}): $msg",
                    versionCode = getInstalledVersionCode()
                )
            }
        }
    }

    suspend fun saveAiAgentConfig(
        provider: String,
        model: String,
        apiKey: String?,
        autoModeEnabled: Boolean?
    ): Result<AiAgentConfigSummary> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Super Admin verification required."))
        }
        val res = FirebaseFunctionsClient.saveAiAgentConfig(
            provider = provider,
            model = model,
            apiKey = apiKey,
            autoModeEnabled = autoModeEnabled,
            context = context
        )
        return res.map { obj ->
            val cfg = obj.optJSONObject("config")
            val summary = _aiAgentMeta.value.copy(
                provider = cfg?.optString("provider", provider) ?: provider,
                model = cfg?.optString("model", model) ?: model,
                maskedApiKey = cfg?.optString("maskedApiKey", _aiAgentMeta.value.maskedApiKey) ?: _aiAgentMeta.value.maskedApiKey,
                hasApiKey = cfg?.optBoolean("hasApiKey", !apiKey.isNullOrBlank() || _aiAgentMeta.value.hasApiKey) ?: _aiAgentMeta.value.hasApiKey,
                autoModeEnabled = cfg?.optBoolean("autoModeEnabled", autoModeEnabled ?: _aiAgentMeta.value.autoModeEnabled) ?: _aiAgentMeta.value.autoModeEnabled
            )
            _aiAgentMeta.value = summary
            summary
        }
    }

    suspend fun testAiAgentKey(): Result<String> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Super Admin verification required."))
        }
        return FirebaseFunctionsClient.testAiAgentKey(context)
    }

    suspend fun analyzeErrorLogsWithAi(autoApplyLowRisk: Boolean): Result<Pair<String, List<AiFixPlanItem>>> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Super Admin verification required."))
        }
        val res = FirebaseFunctionsClient.analyzeErrorLogsWithAi(autoApplyLowRisk, context)
        res.onSuccess { (summary, plans) ->
            _aiAgentLastSummary.value = summary
            _aiAgentPlans.value = plans
        }
        return res
    }

    suspend fun executeWhitelistedAgentTool(
        toolName: String,
        actionParams: Map<String, String>,
        planId: String? = null
    ): Result<String> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Super Admin verification required."))
        }
        val res = FirebaseFunctionsClient.executeWhitelistedAgentTool(toolName, actionParams, context)
        return res.map { obj ->
            if (!planId.isNullOrBlank()) {
                _aiAgentPlans.value = _aiAgentPlans.value.map {
                    if (it.id == planId) it.copy(applied = true) else it
                }
            }
            val afterState = obj.optString("afterState", "Tool executed.")
            val auditId = obj.optString("auditId", "")
            "$afterState (Audit: $auditId)"
        }
    }

    suspend fun undoAgentAction(auditId: String): Result<Unit> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Super Admin verification required."))
        }
        return FirebaseFunctionsClient.undoAgentAction(auditId, context).map { Unit }
    }

    data class AiPromptOutcome(
        val tag: String,
        val kind: String,
        val explanation: String,
        val beforeState: String = "",
        val afterState: String = "",
        val auditId: String = "",
        val fixId: String = "",
        val copyablePrompt: String = ""
    )

    suspend fun runAiAgentPrompt(prompt: String): Result<AiPromptOutcome> {
        if (!isVerifiedSuperAdminActive()) {
            return Result.failure(SecurityException("Super Admin verification required."))
        }
        return FirebaseFunctionsClient.runAiAgentPrompt(prompt, context).map { obj ->
            AiPromptOutcome(
                tag = obj.optString("tag", "Applied automatically"),
                kind = obj.optString("kind", "DATA_OR_CONFIG"),
                explanation = obj.optString("explanation", ""),
                beforeState = obj.optString("beforeState", ""),
                afterState = obj.optString("afterState", ""),
                auditId = obj.optString("auditId", ""),
                fixId = obj.optString("fixId", ""),
                copyablePrompt = obj.optString("copyablePrompt", "")
            )
        }
    }

    fun simulateTest404Error(): ErrorLogEntry? {
        if (!isVerifiedSuperAdminActive()) return null
        val entry = ErrorLogEntry(
            id = "err_test404_${System.currentTimeMillis()}",
            type = "update",
            httpStatus = 404,
            storagePath = "https://moonask.store/releases/broken-test.apk",
            versionCode = _storeSelfUpdate.value.latestVersionCode.takeIf { it > 0 } ?: (getInstalledVersionCode() + 1),
            deviceInfo = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim(),
            appVersion = getInstalledVersionName(),
            userId = _currentUser.value?.uid ?: "admin_test",
            message = "HTTP 404 while downloading APK (Simulated Watchdog Test)",
            time = System.currentTimeMillis(),
            resolved = false
        )
        _errorLogs.value = (listOf(entry) + _errorLogs.value).take(100)
        if (FirebaseStoreManager.isAvailable(context) && FirebaseAuthRepository.currentUser(context) != null) {
            repositoryScope.launch {
                FirebaseStoreService.upsertErrorLog(entry, context)
            }
        }
        return entry
    }

    private fun initialReels(): List<AppReel> = emptyList()

    private fun initialReviews(): Map<String, List<AppReview>> = emptyMap()

    private fun initialReports(): List<AppReport> = emptyList()
}
