package com.example.util

import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import java.net.URLEncoder

/**
 * Dynamic QR Code encoder backed by the ZXing (`com.google.zxing:core`) library.
 * Produces ISO/IEC 18004 QR matrices for app detail deep links and APK download URLs.
 */
object QrCodeGenerator {

    const val STORE_WEB_ORIGIN = "https://moonaskstore.com"

    data class QrMatrix(
        val version: Int,
        val size: Int,
        val modules: BooleanArray
    ) {
        operator fun get(row: Int, col: Int): Boolean = modules[row * size + col]

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is QrMatrix) return false
            return version == other.version && size == other.size && modules.contentEquals(other.modules)
        }

        override fun hashCode(): Int {
            var result = version
            result = 31 * result + size
            result = 31 * result + modules.contentHashCode()
            return result
        }
    }

    /**
     * Builds the canonical scannable URL pointing to an app's detail page in MoonAsk Store
     * (handled by both the web App Detail Modal via `?app=<id>` and Android deep links).
     */
    fun buildAppDetailPageUrl(appId: String, packageName: String = ""): String {
        val cleanedId = appId.trim().ifBlank { packageName.trim() }
        if (cleanedId.isBlank()) return STORE_WEB_ORIGIN
        val encodedId = URLEncoder.encode(cleanedId, Charsets.UTF_8.name())
        return "$STORE_WEB_ORIGIN/?app=$encodedId"
    }

    /**
     * Encodes [text] into a [QrMatrix] using ZXing's `Encoder` (UTF-8, ISO/IEC 18004).
     */
    fun encode(
        text: String,
        errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.L
    ): QrMatrix {
        val payload = text.trim()
        require(payload.isNotEmpty()) { "QR payload must not be blank." }

        val hints = if (payload.any { it.code > 0xFF }) {
            mapOf(EncodeHintType.CHARACTER_SET to Charsets.UTF_8.name())
        } else {
            emptyMap()
        }
        val qrCode = Encoder.encode(payload, errorCorrectionLevel, hints)
        val byteMatrix = qrCode.matrix
            ?: throw IllegalStateException("ZXing failed to allocate QR ByteMatrix.")
        val size = byteMatrix.width
        require(size == byteMatrix.height && size > 0) {
            "Unexpected non-square QR matrix (${byteMatrix.width}x${byteMatrix.height})."
        }

        val modules = BooleanArray(size * size)
        for (row in 0 until size) {
            for (col in 0 until size) {
                modules[row * size + col] = byteMatrix.get(col, row).toInt() != 0
            }
        }

        return QrMatrix(
            version = qrCode.version.versionNumber,
            size = size,
            modules = modules
        )
    }
}
