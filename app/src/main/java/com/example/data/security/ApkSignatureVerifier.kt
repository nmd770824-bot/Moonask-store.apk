package com.example.data.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.example.data.installer.DiagnosticLevel
import com.example.data.installer.InstallDiagnosticsLogger
import com.example.data.storage.ApkValidationError
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.zip.ZipFile

data class ExtractedApkSignatures(
    val packageName: String = "",
    val versionCode: Int = 0,
    val versionName: String = "",
    val primaryCertSha256: String = "",
    val allCertSha256s: List<String> = emptyList(),
    val signingSchemes: List<String> = emptyList(),
    val certSubject: String = "",
    val hasMalformedSigningBlock: Boolean = false
)

data class ExpectedReleaseSignature(
    val releaseId: String = "",
    val appId: String = "",
    val versionCode: Int = 0,
    val signingCertSha256: String = "",
    val fileSha256: String = "",
    val source: String = "",
    val verifiedFromCatalog: Boolean = false
)

sealed interface ApkSignatureVerificationResult {
    val isAllowedToInstall: Boolean
        get() = this is Verified || this is VerifiedSelfSignedOnly

    val failureMessage: String
        get() = when (this) {
            is Verified -> ""
            is VerifiedSelfSignedOnly -> ""
            is SignatureMismatch -> reason
            is MissingApkSignature -> reason
            is MissingExpectedReleaseFingerprint -> reason
            is ArchiveInvalid -> reason
        }

    data class Verified(
        val matchedCertSha256: String,
        val formattedFingerprint: String,
        val signingSchemes: List<String>,
        val certSubject: String,
        val releaseSource: String,
        val verifiedAgainstReleaseMetadata: Boolean
    ) : ApkSignatureVerificationResult

    data class VerifiedSelfSignedOnly(
        val certSha256: String,
        val formattedFingerprint: String,
        val signingSchemes: List<String>,
        val certSubject: String,
        val reason: String
    ) : ApkSignatureVerificationResult

    data class SignatureMismatch(
        val expectedSha256: String,
        val actualSha256: String,
        val extractedCerts: List<String>,
        val releaseSource: String,
        val reason: String
    ) : ApkSignatureVerificationResult

    data class MissingApkSignature(
        val reason: String
    ) : ApkSignatureVerificationResult

    data class MissingExpectedReleaseFingerprint(
        val actualCertSha256: String,
        val reason: String
    ) : ApkSignatureVerificationResult

    data class ArchiveInvalid(
        val reason: String,
        val errorCategory: ApkValidationError
    ) : ApkSignatureVerificationResult
}

/**
 * Dedicated APK digital signature verification module for MoonAsk Store.
 *
 * Extracts signing certificates across APK Signature Scheme v1 (JAR META-INF), v2, v3, v3.1,
 * and Android PackageManager, then compares the normalized SHA-256 certificate fingerprint
 * against the trusted hash stored on the release metadata before any installer launch.
 */
class ApkSignatureVerifier(
    private val context: Context,
    private val storageManager: SuperApkStorageManager = SuperApkStorageManager(context)
) {

    companion object {
        private const val TAG = "ApkSignatureVerifier"
        private const val APK_SIG_BLOCK_MAGIC = "APK Sig Block 42"
        private const val APK_SIG_V2_ID = 0x7109871a
        private const val APK_SIG_V3_ID = 0xF05368C0L.toInt()
        private const val APK_SIG_V31_ID = 0x1b93ad61

        fun normalizeSha256Fingerprint(raw: String): String {
            val cleaned = raw.trim()
                .removePrefix("sha256:")
                .removePrefix("SHA256:")
                .removePrefix("sha-256:")
                .removePrefix("SHA-256:")
                .replace(":", "")
                .replace("-", "")
                .replace(" ", "")
                .replace("\n", "")
                .replace("\r", "")
                .lowercase(Locale.US)
            return cleaned
        }

        fun isValidSha256Hex(normalized: String): Boolean {
            return normalized.length == 64 && normalized.all { it in '0'..'9' || it in 'a'..'f' }
        }

        fun formatSha256ColonHex(raw: String): String {
            val norm = normalizeSha256Fingerprint(raw).uppercase(Locale.US)
            if (norm.length != 64) return raw.trim().uppercase(Locale.US)
            return norm.chunked(2).joinToString(":")
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }

    /**
     * Extracts all X.509 signing certificate SHA-256 fingerprints from [apkFile]
     * using v2/v3 APK Signing Block, v1 JAR certificates, and Android PackageManager.
     */
    fun extractApkSigningInfo(apkFile: File): ExtractedApkSignatures {
        if (!apkFile.exists() || !apkFile.canRead() || apkFile.length() <= 1024L) {
            return ExtractedApkSignatures()
        }

        val allCerts = linkedSetOf<String>()
        val schemes = linkedSetOf<String>()
        var subject = ""
        var malformedBlock = false

        // 1. Inspect v2 / v3 / v3.1 APK Signing Block
        val blockResult = inspectApkSigningBlock(apkFile)
        schemes.addAll(blockResult.schemes)
        malformedBlock = blockResult.hasMalformedBlock
        blockResult.certSha256s.forEach { norm ->
            if (isValidSha256Hex(norm)) allCerts.add(norm)
        }
        if (subject.isBlank() && blockResult.primarySubject.isNotBlank()) {
            subject = blockResult.primarySubject
        }

        // 2. Inspect v1 JAR signature entries in META-INF
        val v1Info = extractV1JarCertificates(apkFile)
        if (v1Info.hasCompleteV1Entries) {
            schemes.add("v1")
        }
        v1Info.certSha256s.forEach { norm ->
            if (isValidSha256Hex(norm)) allCerts.add(norm)
        }
        if (subject.isBlank() && v1Info.primarySubject.isNotBlank()) {
            subject = v1Info.primarySubject
        }

        // 3. Query Android PackageManager archive certificates
        val pmInfo = extractPmSigningCertificates(apkFile)
        pmInfo.certSha256s.forEach { norm ->
            if (isValidSha256Hex(norm)) allCerts.add(norm)
        }
        if (subject.isBlank() && pmInfo.primarySubject.isNotBlank()) {
            subject = pmInfo.primarySubject
        }
        if (pmInfo.certSha256s.isNotEmpty() && schemes.isEmpty()) {
            schemes.add("Verified")
        }

        // 4. Parse package metadata from PackageManager
        var pkgName = ""
        var verName = ""
        var verCode = 0
        try {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
            if (pkgInfo != null) {
                pkgName = pkgInfo.packageName?.trim().orEmpty()
                verName = pkgInfo.versionName?.trim().orEmpty()
                verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode.toInt()
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode
                }
            }
        } catch (_: Throwable) {
        }

        val orderedCerts = allCerts.toList()
        return ExtractedApkSignatures(
            packageName = pkgName,
            versionCode = verCode,
            versionName = verName,
            primaryCertSha256 = orderedCerts.firstOrNull().orEmpty(),
            allCertSha256s = orderedCerts,
            signingSchemes = schemes.toList(),
            certSubject = subject,
            hasMalformedSigningBlock = malformedBlock
        )
    }

    /**
     * Verifies [apkFile] structure, signature presence, installed-package compatibility, and
     * exact SHA-256 certificate fingerprint match against [expectedReleaseCertSha256].
     */
    fun verifyApkSignature(
        apkFile: File,
        expectedReleaseCertSha256: String,
        expectedPackageName: String = "",
        requireExpectedHash: Boolean = false,
        releaseSource: String = "release_metadata"
    ): ApkSignatureVerificationResult {
        if (!apkFile.exists() || !apkFile.canRead() || apkFile.length() <= 1024L) {
            return ApkSignatureVerificationResult.ArchiveInvalid(
                reason = "Downloaded APK file is missing or incomplete.",
                errorCategory = ApkValidationError.FILE_NOT_READABLE
            )
        }

        val archiveValidation = storageManager.validateApkArchive(
            file = apkFile,
            expectedPackageName = expectedPackageName,
            enforceDeviceMinSdk = false
        )
        if (!archiveValidation.isValid) {
            return when (archiveValidation.errorCategory) {
                ApkValidationError.UNSIGNED_APK,
                ApkValidationError.INVALID_SIGNATURE -> ApkSignatureVerificationResult.MissingApkSignature(
                    reason = archiveValidation.reason.ifBlank {
                        "APK has no valid digital signature and cannot be installed."
                    }
                )
                ApkValidationError.SIGNATURE_CONFLICT -> ApkSignatureVerificationResult.SignatureMismatch(
                    expectedSha256 = normalizeSha256Fingerprint(expectedReleaseCertSha256),
                    actualSha256 = normalizeSha256Fingerprint(archiveValidation.signingCertSha256),
                    extractedCerts = listOfNotNull(
                        normalizeSha256Fingerprint(archiveValidation.signingCertSha256).takeIf { it.isNotBlank() }
                    ),
                    releaseSource = releaseSource,
                    reason = archiveValidation.reason
                )
                else -> ApkSignatureVerificationResult.ArchiveInvalid(
                    reason = archiveValidation.reason,
                    errorCategory = archiveValidation.errorCategory
                )
            }
        }

        val extracted = extractApkSigningInfo(apkFile)
        val candidateCerts = linkedSetOf<String>().apply {
            addAll(extracted.allCertSha256s)
            val valCert = normalizeSha256Fingerprint(archiveValidation.signingCertSha256)
            if (isValidSha256Hex(valCert)) add(valCert)
        }.toList()

        if (candidateCerts.isEmpty()) {
            return ApkSignatureVerificationResult.MissingApkSignature(
                reason = "Could not extract any X.509 signing certificate from the downloaded APK."
            )
        }

        val primaryCert = candidateCerts.first()
        val schemes = extracted.signingSchemes.ifEmpty { archiveValidation.signingSchemes }
        val subject = extracted.certSubject.ifBlank { archiveValidation.signingCertSubject }

        // Check installed-app update compatibility on this device if target package is already installed
        val targetPkg = expectedPackageName.ifBlank {
            extracted.packageName.ifBlank { archiveValidation.packageName }
        }
        if (targetPkg.isNotBlank()) {
            val (installedCompat, installedReason) = storageManager.verifyApkMatchesInstalledPackageSigner(
                apkFile = apkFile,
                targetPackageName = targetPkg
            )
            if (!installedCompat) {
                return ApkSignatureVerificationResult.SignatureMismatch(
                    expectedSha256 = normalizeSha256Fingerprint(expectedReleaseCertSha256),
                    actualSha256 = primaryCert,
                    extractedCerts = candidateCerts,
                    releaseSource = "installed_device_package",
                    reason = installedReason.ifBlank {
                        "Downloaded APK signature conflicts with the version of '$targetPkg' already installed on this device."
                    }
                )
            }
        }

        val normalizedExpected = normalizeSha256Fingerprint(expectedReleaseCertSha256)
        if (normalizedExpected.isBlank()) {
            if (requireExpectedHash) {
                return ApkSignatureVerificationResult.MissingExpectedReleaseFingerprint(
                    actualCertSha256 = primaryCert,
                    reason = "Security policy requires a signing certificate fingerprint on the release record, but none was found."
                )
            }
            return ApkSignatureVerificationResult.VerifiedSelfSignedOnly(
                certSha256 = primaryCert,
                formattedFingerprint = formatSha256ColonHex(primaryCert),
                signingSchemes = schemes,
                certSubject = subject,
                reason = "APK carries a valid digital signature (${formatSha256ColonHex(primaryCert)}); no release certificate hash was recorded."
            )
        }

        if (!isValidSha256Hex(normalizedExpected)) {
            return ApkSignatureVerificationResult.SignatureMismatch(
                expectedSha256 = normalizedExpected,
                actualSha256 = primaryCert,
                extractedCerts = candidateCerts,
                releaseSource = releaseSource,
                reason = "Release certificate fingerprint is invalid or corrupted. Installation blocked for safety."
            )
        }

        val matchedCert = candidateCerts.firstOrNull { it.equals(normalizedExpected, ignoreCase = true) }
        if (matchedCert == null) {
            val expectedPretty = formatSha256ColonHex(normalizedExpected)
            val actualPretty = formatSha256ColonHex(primaryCert)
            return ApkSignatureVerificationResult.SignatureMismatch(
                expectedSha256 = normalizedExpected,
                actualSha256 = primaryCert,
                extractedCerts = candidateCerts,
                releaseSource = releaseSource,
                reason = "APK digital signature mismatch: file may have been tampered with. Expected $expectedPretty ($releaseSource) but downloaded APK was signed with $actualPretty."
            )
        }

        return ApkSignatureVerificationResult.Verified(
            matchedCertSha256 = matchedCert,
            formattedFingerprint = formatSha256ColonHex(matchedCert),
            signingSchemes = schemes,
            certSubject = subject,
            releaseSource = releaseSource,
            verifiedAgainstReleaseMetadata = true
        )
    }

    /**
     * Verifies the downloaded APK against cached [cachedExpectedCertSha256] release metadata
     * before launching the Android installer, deleting the APK if verification fails.
     */
    suspend fun verifyCompletedDownloadBeforeInstall(
        apkFile: File,
        appId: String,
        packageName: String,
        releaseId: String = "",
        versionCode: Int = 0,
        cachedExpectedCertSha256: String = "",
        requireExpectedHash: Boolean = false,
        deleteOnFailure: Boolean = true
    ): ApkSignatureVerificationResult = withContext(Dispatchers.IO) {
        val effectiveExpectedCert = cachedExpectedCertSha256
        val sourceLabel = if (cachedExpectedCertSha256.isNotBlank()) "release_metadata" else "none"

        val result = verifyApkSignature(
            apkFile = apkFile,
            expectedReleaseCertSha256 = effectiveExpectedCert,
            expectedPackageName = packageName,
            requireExpectedHash = requireExpectedHash,
            releaseSource = sourceLabel
        )

        if (!result.isAllowedToInstall) {
            InstallDiagnosticsLogger.logStep(
                appId = appId,
                stage = "SIGNATURE_VERIFY",
                message = "Blocked APK install: ${result.failureMessage}",
                level = DiagnosticLevel.ERROR,
                details = mapOf(
                    "releaseId" to releaseId,
                    "source" to sourceLabel,
                    "expectedHash" to normalizeSha256Fingerprint(effectiveExpectedCert).take(16)
                )
            )
            if (deleteOnFailure) {
                runCatching { apkFile.delete() }
            }
        } else {
            val fp = when (result) {
                is ApkSignatureVerificationResult.Verified -> result.formattedFingerprint
                is ApkSignatureVerificationResult.VerifiedSelfSignedOnly -> result.formattedFingerprint
                else -> ""
            }
            InstallDiagnosticsLogger.logStep(
                appId = appId,
                stage = "SIGNATURE_VERIFY",
                message = if (result is ApkSignatureVerificationResult.Verified) {
                    "Verified APK certificate against $sourceLabel ($fp)"
                } else {
                    "Verified APK self-signed certificate ($fp)"
                },
                level = DiagnosticLevel.INFO
            )
        }

        result
    }

    private data class V1CertInfo(
        val hasCompleteV1Entries: Boolean,
        val certSha256s: List<String>,
        val primarySubject: String
    )

    private fun extractV1JarCertificates(file: File): V1CertInfo {
        var hasManifest = false
        var hasSf = false
        var hasCertBlock = false
        val certs = linkedSetOf<String>()
        var subject = ""
        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val upper = entry.name.uppercase(Locale.US)
                    if (upper == "META-INF/MANIFEST.MF") hasManifest = true
                    if (upper.startsWith("META-INF/") && upper.endsWith(".SF") && upper.indexOf('/', 9) < 0) {
                        hasSf = true
                    }
                    if (upper.startsWith("META-INF/") &&
                        (upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC"))
                    ) {
                        hasCertBlock = true
                        try {
                            zip.getInputStream(entry).use { stream ->
                                val cf = CertificateFactory.getInstance("X.509")
                                cf.generateCertificates(stream).forEach { cert ->
                                    val x509 = cert as? X509Certificate ?: return@forEach
                                    certs.add(sha256Hex(x509.encoded))
                                    if (subject.isBlank()) {
                                        subject = x509.subjectX500Principal?.name.orEmpty()
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "v1 cert extract notice: ${e.message}")
        }
        return V1CertInfo(
            hasCompleteV1Entries = hasManifest && hasSf && hasCertBlock,
            certSha256s = certs.toList(),
            primarySubject = subject
        )
    }

    private data class PmCertInfo(
        val certSha256s: List<String>,
        val primarySubject: String
    )

    private fun extractPmSigningCertificates(file: File): PmCertInfo {
        val pm = context.packageManager
        val rawSigs = mutableListOf<ByteArray>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signedInfo = pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
                signedInfo?.signingInfo?.apkContentsSigners?.forEach { rawSigs.add(it.toByteArray()) }
                signedInfo?.signingInfo?.signingCertificateHistory?.forEach { rawSigs.add(it.toByteArray()) }
            }
        } catch (_: Throwable) {
        }

        if (rawSigs.isEmpty()) {
            try {
                @Suppress("DEPRECATION")
                val legacyInfo = pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.GET_SIGNATURES
                )
                @Suppress("DEPRECATION")
                legacyInfo?.signatures?.forEach { rawSigs.add(it.toByteArray()) }
            } catch (_: Throwable) {
            }
        }

        val certs = linkedSetOf<String>()
        var subject = ""
        val cf = runCatching { CertificateFactory.getInstance("X.509") }.getOrNull()
        for (bytes in rawSigs) {
            certs.add(sha256Hex(bytes))
            if (subject.isBlank() && cf != null) {
                try {
                    val x509 = cf.generateCertificate(bytes.inputStream()) as? X509Certificate
                    subject = x509?.subjectX500Principal?.name.orEmpty()
                } catch (_: Throwable) {
                }
            }
        }
        return PmCertInfo(certs.toList(), subject)
    }

    private data class SigningBlockResult(
        val schemes: List<String>,
        val certSha256s: List<String>,
        val primarySubject: String,
        val hasMalformedBlock: Boolean = false
    )

    private fun inspectApkSigningBlock(file: File): SigningBlockResult {
        val schemes = linkedSetOf<String>()
        val certs = linkedSetOf<String>()
        var subject = ""
        try {
            RandomAccessFile(file, "r").use { raf ->
                val fileSize = raf.length()
                if (fileSize < 32L) return SigningBlockResult(emptyList(), emptyList(), "")

                val searchLen = minOf(fileSize, 65_557L).toInt()
                val tailOffset = fileSize - searchLen
                val tailBuf = ByteArray(searchLen)
                raf.seek(tailOffset)
                raf.readFully(tailBuf)

                var eocdIndex = -1
                for (i in searchLen - 22 downTo 0) {
                    if (tailBuf[i] == 0x50.toByte() &&
                        tailBuf[i + 1] == 0x4B.toByte() &&
                        tailBuf[i + 2] == 0x05.toByte() &&
                        tailBuf[i + 3] == 0x06.toByte()
                    ) {
                        val commentLen = (tailBuf[i + 20].toInt() and 0xFF) or
                            ((tailBuf[i + 21].toInt() and 0xFF) shl 8)
                        if (i + 22 + commentLen == searchLen) {
                            eocdIndex = i
                            break
                        }
                    }
                }
                if (eocdIndex < 0) return SigningBlockResult(emptyList(), emptyList(), "")

                val eocdBuf = ByteBuffer.wrap(tailBuf, eocdIndex, 22).slice().order(ByteOrder.LITTLE_ENDIAN)
                val centralDirOffset = eocdBuf.getInt(16).toLong() and 0xFFFFFFFFL
                if (centralDirOffset < 32L || centralDirOffset > fileSize) {
                    return SigningBlockResult(emptyList(), emptyList(), "")
                }

                val footer = ByteArray(24)
                raf.seek(centralDirOffset - 24L)
                raf.readFully(footer)
                val magic = String(footer, 8, 16, Charsets.US_ASCII)
                if (magic != APK_SIG_BLOCK_MAGIC) {
                    return SigningBlockResult(emptyList(), emptyList(), "")
                }

                val footerSize = ByteBuffer.wrap(footer, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong(0)
                if (footerSize < 24L || footerSize > centralDirOffset) {
                    return SigningBlockResult(emptyList(), emptyList(), "", hasMalformedBlock = true)
                }

                val blockStart = centralDirOffset - 8L - footerSize
                if (blockStart < 0L) {
                    return SigningBlockResult(emptyList(), emptyList(), "", hasMalformedBlock = true)
                }

                val headerSizeBuf = ByteArray(8)
                raf.seek(blockStart)
                raf.readFully(headerSizeBuf)
                val headerSize = ByteBuffer.wrap(headerSizeBuf).order(ByteOrder.LITTLE_ENDIAN).getLong(0)
                if (headerSize != footerSize) {
                    return SigningBlockResult(emptyList(), emptyList(), "", hasMalformedBlock = true)
                }

                val pairsLen = (footerSize - 24L).toInt().coerceAtMost(2 * 1024 * 1024)
                val pairsBytes = ByteArray(pairsLen)
                raf.seek(blockStart + 8L)
                raf.readFully(pairsBytes)
                val pairsBuf = ByteBuffer.wrap(pairsBytes).order(ByteOrder.LITTLE_ENDIAN)

                while (pairsBuf.remaining() >= 12) {
                    val pairLen = pairsBuf.getLong()
                    if (pairLen < 4L || pairLen > pairsBuf.remaining()) break
                    val id = pairsBuf.getInt()
                    val valLen = (pairLen - 4L).toInt()
                    val valPos = pairsBuf.position()
                    when (id) {
                        APK_SIG_V2_ID -> {
                            schemes.add("v2")
                            val extracted = extractCertsFromV2V3Value(pairsBytes, valPos, valLen)
                            certs.addAll(extracted.first)
                            if (subject.isBlank()) subject = extracted.second
                        }
                        APK_SIG_V3_ID -> {
                            schemes.add("v3")
                            val extracted = extractCertsFromV2V3Value(pairsBytes, valPos, valLen)
                            certs.addAll(extracted.first)
                            if (subject.isBlank()) subject = extracted.second
                        }
                        APK_SIG_V31_ID -> schemes.add("v3.1")
                    }
                    pairsBuf.position(valPos + valLen)
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "APK Signing Block parse notice: ${e.message}")
        }
        return SigningBlockResult(schemes.toList(), certs.toList(), subject)
    }

    private fun extractCertsFromV2V3Value(
        data: ByteArray,
        offset: Int,
        length: Int
    ): Pair<List<String>, String> {
        val certs = linkedSetOf<String>()
        var primarySubject = ""
        try {
            val buf = ByteBuffer.wrap(data, offset, length).order(ByteOrder.LITTLE_ENDIAN)
            if (buf.remaining() < 16) return emptyList<String>() to ""
            val signersLen = buf.getInt()
            if (signersLen <= 0 || signersLen > buf.remaining()) return emptyList<String>() to ""
            val signersEnd = buf.position() + signersLen
            val cf = runCatching { CertificateFactory.getInstance("X.509") }.getOrNull()

            while (buf.position() + 4 <= signersEnd) {
                val signerLen = buf.getInt()
                if (signerLen <= 0 || signerLen > signersEnd - buf.position()) break
                val signerEnd = buf.position() + signerLen
                if (buf.remaining() < 4) break
                val signedDataLen = buf.getInt()
                if (signedDataLen > 0 && signedDataLen <= signerEnd - buf.position()) {
                    val signedDataEnd = buf.position() + signedDataLen
                    val digestsLen = if (buf.remaining() >= 4) buf.getInt() else -1
                    if (digestsLen >= 0 && digestsLen <= signedDataEnd - buf.position()) {
                        buf.position(buf.position() + digestsLen)
                        if (buf.position() + 4 <= signedDataEnd) {
                            val certsLen = buf.getInt()
                            if (certsLen > 0 && certsLen <= signedDataEnd - buf.position()) {
                                val certsEnd = buf.position() + certsLen
                                while (buf.position() + 4 <= certsEnd) {
                                    val certLen = buf.getInt()
                                    if (certLen <= 0 || certLen > certsEnd - buf.position()) break
                                    val certBytes = ByteArray(certLen)
                                    buf.get(certBytes)
                                    certs.add(sha256Hex(certBytes))
                                    if (primarySubject.isBlank() && cf != null) {
                                        try {
                                            val x509 = cf.generateCertificate(certBytes.inputStream()) as? X509Certificate
                                            primarySubject = x509?.subjectX500Principal?.name.orEmpty()
                                        } catch (_: Throwable) {
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                buf.position(signerEnd)
            }
        } catch (_: Exception) {
        }
        return certs.toList() to primarySubject
    }
}
