package com.example.data.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagnosticLevel {
    INFO,
    WARN,
    ERROR
}

data class InstallDiagnosticEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val appId: String,
    val stage: String,
    val level: DiagnosticLevel,
    val message: String,
    val details: Map<String, String> = emptyMap()
) {
    fun formatLine(): String {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
        val detailSuffix = if (details.isEmpty()) "" else " | " + details.entries.joinToString(", ") { "${it.key}=${it.value}" }
        return "[$time][${level.name}][$stage] $message$detailSuffix"
    }
}

data class UriDiagnosticReport(
    val uriString: String,
    val scheme: String,
    val isContentUri: Boolean,
    val hasPersistedReadPermission: Boolean,
    val hasRuntimeReadPermission: Boolean,
    val displayName: String,
    val sizeBytes: Long,
    val canOpenInputStream: Boolean,
    val canOpenFileDescriptor: Boolean,
    val failureReason: String = ""
) {
    val isAccessible: Boolean
        get() = isContentUri && (canOpenInputStream || canOpenFileDescriptor)

    fun toDetailMap(): Map<String, String> = linkedMapOf(
        "uri" to uriString,
        "scheme" to scheme.ifBlank { "none" },
        "persistedReadGrant" to hasPersistedReadPermission.toString(),
        "runtimeReadGrant" to hasRuntimeReadPermission.toString(),
        "displayName" to displayName.ifBlank { "unknown" },
        "sizeBytes" to sizeBytes.toString(),
        "openInputStream" to canOpenInputStream.toString(),
        "openFileDescriptor" to canOpenFileDescriptor.toString(),
        "failureReason" to failureReason.ifBlank { "none" }
    )
}

data class FileProviderDiagnosticReport(
    val filePath: String,
    val fileExists: Boolean,
    val canRead: Boolean,
    val fileSizeBytes: Long,
    val authority: String,
    val providerRegisteredInManifest: Boolean,
    val resolvedContentUri: String,
    val canRequestPackageInstalls: Boolean,
    val installerPackages: List<String>,
    val failureReason: String = ""
) {
    val isReadyForNativeInstaller: Boolean
        get() = fileExists && canRead && fileSizeBytes > 1024L && resolvedContentUri.isNotBlank()

    fun toDetailMap(): Map<String, String> = linkedMapOf(
        "filePath" to filePath,
        "exists" to fileExists.toString(),
        "canRead" to canRead.toString(),
        "sizeBytes" to fileSizeBytes.toString(),
        "authority" to authority,
        "providerRegistered" to providerRegisteredInManifest.toString(),
        "resolvedContentUri" to resolvedContentUri.ifBlank { "failed" },
        "canRequestPackageInstalls" to canRequestPackageInstalls.toString(),
        "installerHandlers" to installerPackages.joinToString(";").ifBlank { "none" },
        "failureReason" to failureReason.ifBlank { "none" }
    )
}

/**
 * Diagnostic Log Helper for the MoonAsk Store Installation flow.
 * Captures URI access permissions (persistable & runtime grants, ContentResolver stream/FD checks),
 * FileProvider resolution status, manifest provider authority checks, and PackageInstaller readiness
 * to pinpoint why a content:// URI or APK file succeeds or fails during native Android installation.
 */
object InstallDiagnosticsLogger {

    private const val TAG = "MoonAskInstallDiag"
    private const val MAX_ENTRIES = 250

    private val _logs = MutableStateFlow<List<InstallDiagnosticEntry>>(emptyList())
    val logs: StateFlow<List<InstallDiagnosticEntry>> = _logs.asStateFlow()

    private val _lastUriReport = MutableStateFlow<Map<String, UriDiagnosticReport>>(emptyMap())
    val lastUriReport: StateFlow<Map<String, UriDiagnosticReport>> = _lastUriReport.asStateFlow()

    private val _lastFileProviderReport = MutableStateFlow<Map<String, FileProviderDiagnosticReport>>(emptyMap())
    val lastFileProviderReport: StateFlow<Map<String, FileProviderDiagnosticReport>> = _lastFileProviderReport.asStateFlow()

    fun logStep(
        appId: String,
        stage: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        details: Map<String, String> = emptyMap()
    ) {
        val entry = InstallDiagnosticEntry(
            appId = appId,
            stage = stage,
            level = level,
            message = message,
            details = details
        )
        val formatted = "[app=$appId] ${entry.formatLine()}"
        when (level) {
            DiagnosticLevel.INFO -> Log.i(TAG, formatted)
            DiagnosticLevel.WARN -> Log.w(TAG, formatted)
            DiagnosticLevel.ERROR -> Log.e(TAG, formatted)
        }
        synchronized(this) {
            val updated = (_logs.value + entry).takeLast(MAX_ENTRIES)
            _logs.value = updated
        }
    }

    /**
     * Inspects a stored or selected source URI (`content://...` or `file://...`) to diagnose
     * why it can or cannot be resolved for same-device installation.
     */
    fun inspectSourceUri(
        context: Context,
        uriString: String,
        appId: String = "global"
    ): UriDiagnosticReport {
        if (uriString.isBlank()) {
            val emptyReport = UriDiagnosticReport(
                uriString = "",
                scheme = "",
                isContentUri = false,
                hasPersistedReadPermission = false,
                hasRuntimeReadPermission = false,
                displayName = "",
                sizeBytes = -1L,
                canOpenInputStream = false,
                canOpenFileDescriptor = false,
                failureReason = "No original document URI was stored for this app."
            )
            _lastUriReport.value = _lastUriReport.value + (appId to emptyReport)
            logStep(appId, "URI_INSPECT", emptyReport.failureReason, DiagnosticLevel.INFO)
            return emptyReport
        }

        val parsedUri = try {
            Uri.parse(uriString)
        } catch (e: Exception) {
            val badUriReport = UriDiagnosticReport(
                uriString = uriString,
                scheme = "",
                isContentUri = false,
                hasPersistedReadPermission = false,
                hasRuntimeReadPermission = false,
                displayName = "",
                sizeBytes = -1L,
                canOpenInputStream = false,
                canOpenFileDescriptor = false,
                failureReason = "Malformed URI string: ${e.message}"
            )
            _lastUriReport.value = _lastUriReport.value + (appId to badUriReport)
            logStep(appId, "URI_INSPECT", badUriReport.failureReason, DiagnosticLevel.ERROR, badUriReport.toDetailMap())
            return badUriReport
        }

        val scheme = parsedUri.scheme.orEmpty().lowercase(Locale.US)
        val isContentUri = scheme == "content"

        if (!isContentUri) {
            val nonContentReason = when (scheme) {
                "file" -> "URI uses file:// scheme instead of content://; check local File path directly."
                "http", "https" -> "URI is a web/cloud URL ($scheme), not a local Android content:// document URI."
                "" -> "Value has no URI scheme (treated as filesystem path instead of content:// URI)."
                else -> "Unsupported URI scheme '$scheme' for ContentResolver."
            }
            val report = UriDiagnosticReport(
                uriString = uriString,
                scheme = scheme,
                isContentUri = false,
                hasPersistedReadPermission = false,
                hasRuntimeReadPermission = false,
                displayName = parsedUri.lastPathSegment.orEmpty(),
                sizeBytes = -1L,
                canOpenInputStream = false,
                canOpenFileDescriptor = false,
                failureReason = nonContentReason
            )
            _lastUriReport.value = _lastUriReport.value + (appId to report)
            logStep(appId, "URI_INSPECT", nonContentReason, DiagnosticLevel.WARN, report.toDetailMap())
            return report
        }

        val resolver = context.contentResolver
        val hasPersistedRead = try {
            resolver.persistedUriPermissions.any { perm ->
                perm.uri == parsedUri && perm.isReadPermission
            }
        } catch (_: Exception) {
            false
        }

        val hasRuntimeRead = try {
            context.checkCallingOrSelfUriPermission(
                parsedUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            ) == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }

        var displayName = ""
        var sizeBytes = -1L
        var queryFailure = ""
        try {
            resolver.query(
                parsedUri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx != -1) displayName = cursor.getString(nameIdx).orEmpty()
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        } catch (se: SecurityException) {
            queryFailure = "SecurityException querying URI metadata (picker permission expired/revoked): ${se.message}"
        } catch (e: Exception) {
            queryFailure = "Metadata query failed (${e.javaClass.simpleName}): ${e.message}"
        }

        var canOpenFd = false
        var fdFailure = ""
        try {
            resolver.openFileDescriptor(parsedUri, "r")?.use { pfd ->
                if (sizeBytes <= 0L && pfd.statSize > 0L) {
                    sizeBytes = pfd.statSize
                }
                canOpenFd = pfd.fileDescriptor.valid()
            }
        } catch (se: SecurityException) {
            fdFailure = "SecurityException on openFileDescriptor: URI grant expired or revoked (${se.message})"
        } catch (e: Exception) {
            fdFailure = "openFileDescriptor failed (${e.javaClass.simpleName}): ${e.message}"
        }

        var canOpenStream = false
        var streamFailure = ""
        try {
            resolver.openInputStream(parsedUri)?.use { stream ->
                val probe = ByteArray(4)
                val read = stream.read(probe)
                canOpenStream = read > 0
                if (!canOpenStream) {
                    streamFailure = "ContentResolver.openInputStream returned 0 bytes (empty or truncated document)."
                }
            } ?: run {
                streamFailure = "ContentResolver.openInputStream returned null."
            }
        } catch (se: SecurityException) {
            streamFailure = "SecurityException on openInputStream: picker grant expired/revoked (${se.message})"
        } catch (e: Exception) {
            streamFailure = "openInputStream failed (${e.javaClass.simpleName}): ${e.message}"
        }

        val combinedFailure = when {
            canOpenStream || canOpenFd -> ""
            !hasPersistedRead && !hasRuntimeRead ->
                "URI read permission is missing or expired (persistedRead=$hasPersistedRead, runtimeRead=$hasRuntimeRead). ${streamFailure.ifBlank { fdFailure }}"
            else -> listOf(streamFailure, fdFailure, queryFailure).firstOrNull { it.isNotBlank() }
                ?: "Document is no longer readable from provider."
        }

        val report = UriDiagnosticReport(
            uriString = uriString,
            scheme = scheme,
            isContentUri = true,
            hasPersistedReadPermission = hasPersistedRead,
            hasRuntimeReadPermission = hasRuntimeRead,
            displayName = displayName,
            sizeBytes = sizeBytes,
            canOpenInputStream = canOpenStream,
            canOpenFileDescriptor = canOpenFd,
            failureReason = combinedFailure
        )
        _lastUriReport.value = _lastUriReport.value + (appId to report)
        logStep(
            appId = appId,
            stage = "URI_INSPECT",
            message = if (report.isAccessible) {
                "Original content:// URI is accessible (persisted=$hasPersistedRead, size=$sizeBytes bytes)"
            } else {
                "Original content:// URI failed resolution: $combinedFailure"
            },
            level = if (report.isAccessible) DiagnosticLevel.INFO else DiagnosticLevel.WARN,
            details = report.toDetailMap()
        )
        return report
    }

    /**
     * Inspects FileProvider authority registration, file path eligibility in `res/xml/file_paths.xml`,
     * generated `content://` URI, `canRequestPackageInstalls()`, and system package installer activity resolution.
     */
    fun inspectFileProviderStatus(
        context: Context,
        apkFile: File,
        appId: String = "global"
    ): FileProviderDiagnosticReport {
        val authority = "${context.packageName}.provider"
        val providerRegistered = run {
            val fromFlagsApi33 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    context.packageManager.resolveContentProvider(
                        authority,
                        PackageManager.ComponentInfoFlags.of(0)
                    ) != null
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
            val fromLegacyResolve = if (!fromFlagsApi33) {
                try {
                    @Suppress("DEPRECATION")
                    context.packageManager.resolveContentProvider(authority, 0) != null
                } catch (_: Throwable) {
                    false
                }
            } else {
                true
            }
            val fromProvidersList = if (!fromLegacyResolve) {
                try {
                    @Suppress("DEPRECATION")
                    val pkgInfo = context.packageManager.getPackageInfo(
                        context.packageName,
                        PackageManager.GET_PROVIDERS
                    )
                    pkgInfo.providers?.any { provider ->
                        provider.authority?.split(';')?.contains(authority) == true
                    } == true
                } catch (_: Throwable) {
                    false
                }
            } else {
                true
            }
            val fromQueryProviders = if (!fromProvidersList) {
                try {
                    @Suppress("DEPRECATION")
                    context.packageManager.queryContentProviders(
                        context.packageName,
                        context.applicationInfo.uid,
                        0
                    ).any { provider ->
                        provider.authority?.split(';')?.contains(authority) == true
                    }
                } catch (_: Throwable) {
                    false
                }
            } else {
                true
            }
            fromQueryProviders
        }

        val canRequestInstalls = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                context.packageManager.canRequestPackageInstalls()
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }

        val fileExists = apkFile.exists()
        val canRead = apkFile.canRead()
        val sizeBytes = if (fileExists) apkFile.length() else 0L

        var resolvedUri = ""
        var failureReason = ""
        val installerPackages = mutableListOf<String>()

        if (!fileExists || !canRead || sizeBytes <= 1024L) {
            failureReason = "APK file is missing, unreadable, or incomplete (exists=$fileExists, canRead=$canRead, size=$sizeBytes)."
        } else {
            try {
                val uri = FileProvider.getUriForFile(context, authority, apkFile)
                resolvedUri = uri.toString()
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val resolvedActivities = context.packageManager.queryIntentActivities(
                    viewIntent,
                    PackageManager.MATCH_DEFAULT_ONLY
                )
                resolvedActivities.forEach { info ->
                    installerPackages.add(info.activityInfo.packageName)
                    try {
                        context.grantUriPermission(
                            info.activityInfo.packageName,
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (ge: Exception) {
                        Log.w(TAG, "grantUriPermission notice for ${info.activityInfo.packageName}: ${ge.message}")
                    }
                }
            } catch (iae: IllegalArgumentException) {
                failureReason = "FileProvider path mismatch: '${apkFile.absolutePath}' is outside res/xml/file_paths.xml roots (${iae.message})."
            } catch (e: Exception) {
                failureReason = "FileProvider.getUriForFile failed (${e.javaClass.simpleName}): ${e.message}"
            }
        }

        val report = FileProviderDiagnosticReport(
            filePath = apkFile.absolutePath,
            fileExists = fileExists,
            canRead = canRead,
            fileSizeBytes = sizeBytes,
            authority = authority,
            providerRegisteredInManifest = providerRegistered,
            resolvedContentUri = resolvedUri,
            canRequestPackageInstalls = canRequestInstalls,
            installerPackages = installerPackages,
            failureReason = failureReason
        )
        _lastFileProviderReport.value = _lastFileProviderReport.value + (appId to report)
        logStep(
            appId = appId,
            stage = "FILE_PROVIDER",
            message = if (report.isReadyForNativeInstaller) {
                "FileProvider URI ready ($resolvedUri); canInstall=$canRequestInstalls"
            } else {
                "FileProvider check failed: $failureReason"
            },
            level = if (report.isReadyForNativeInstaller) DiagnosticLevel.INFO else DiagnosticLevel.ERROR,
            details = report.toDetailMap()
        )
        return report
    }

    fun getLogsForApp(appId: String): List<InstallDiagnosticEntry> {
        return _logs.value.filter { it.appId == appId || it.appId == "global" }
    }

    fun getFormattedReport(appId: String? = null): String {
        val entries = if (appId.isNullOrBlank()) _logs.value else getLogsForApp(appId)
        val uriReport = appId?.let { _lastUriReport.value[it] }
        val fpReport = appId?.let { _lastFileProviderReport.value[it] }
        return buildString {
            appendLine("=== MoonAsk Installation Diagnostics ===")
            if (!appId.isNullOrBlank()) {
                appendLine("App ID: $appId")
            }
            if (uriReport != null) {
                appendLine("Source URI Status: accessible=${uriReport.isAccessible}, persisted=${uriReport.hasPersistedReadPermission}, runtime=${uriReport.hasRuntimeReadPermission}")
                if (uriReport.failureReason.isNotBlank()) {
                    appendLine("URI Failure: ${uriReport.failureReason}")
                }
            }
            if (fpReport != null) {
                appendLine("FileProvider Status: authority=${fpReport.authority}, registered=${fpReport.providerRegisteredInManifest}, uri=${fpReport.resolvedContentUri.ifBlank { "none" }}")
                appendLine("Install Permission: canRequestPackageInstalls=${fpReport.canRequestPackageInstalls}, handlers=${fpReport.installerPackages}")
                if (fpReport.failureReason.isNotBlank()) {
                    appendLine("FileProvider Failure: ${fpReport.failureReason}")
                }
            }
            appendLine("--- Timeline ---")
            entries.takeLast(40).forEach { entry ->
                appendLine(entry.formatLine())
            }
        }.trim()
    }

    fun clearLogs(appId: String? = null) {
        synchronized(this) {
            if (appId.isNullOrBlank()) {
                _logs.value = emptyList()
                _lastUriReport.value = emptyMap()
                _lastFileProviderReport.value = emptyMap()
            } else {
                _logs.value = _logs.value.filterNot { it.appId == appId }
                _lastUriReport.value = _lastUriReport.value - appId
                _lastFileProviderReport.value = _lastFileProviderReport.value - appId
            }
        }
    }
}
