package com.example.data.ai

import android.util.Log
import com.example.data.model.StoreApp
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

sealed interface AiUiState {
    data object Idle : AiUiState
    data object Loading : AiUiState
    data class Streaming(val text: String) : AiUiState
    data class Success(val text: String) : AiUiState
    data class Error(val message: String) : AiUiState
}

data class StoreListingOptimization(
    val suggestedCategory: String,
    val optimizedShortDesc: String,
    val optimizedFullDesc: String,
    val seoKeywords: List<String>,
    val distributionTips: String
)

class GeminiStoreAssistant {

    private val primaryStoreModel by lazy {
        createGeneralModel(
            modelName = PRIMARY_MODEL,
            level = ThinkingLevel.LOW,
            systemPrompt = STORE_ASSISTANT_SYSTEM_PROMPT
        )
    }

    private val fallbackStoreModel by lazy {
        createGeneralModel(
            modelName = FALLBACK_MODEL,
            level = ThinkingLevel.MINIMAL,
            systemPrompt = STORE_ASSISTANT_SYSTEM_PROMPT
        )
    }

    private val primaryAuditModel by lazy {
        createGeneralModel(
            modelName = PRIMARY_MODEL,
            level = ThinkingLevel.LOW,
            systemPrompt = SECURITY_AUDIT_SYSTEM_PROMPT
        )
    }

    private val fallbackAuditModel by lazy {
        createGeneralModel(
            modelName = FALLBACK_MODEL,
            level = ThinkingLevel.MINIMAL,
            systemPrompt = SECURITY_AUDIT_SYSTEM_PROMPT
        )
    }

    private val primaryListingModel by lazy {
        createListingModel(
            modelName = PRIMARY_MODEL,
            level = ThinkingLevel.LOW
        )
    }

    private val fallbackListingModel by lazy {
        createListingModel(
            modelName = FALLBACK_MODEL,
            level = ThinkingLevel.MINIMAL
        )
    }

    private fun createGeneralModel(
        modelName: String,
        level: ThinkingLevel,
        systemPrompt: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemPrompt) }
    )

    private fun createListingModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = listingOptimizationSchema
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(LISTING_OPTIMIZER_SYSTEM_PROMPT) }
    )

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $PRIMARY_MODEL timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over to $FALLBACK_MODEL", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model $PRIMARY_MODEL hit transient error; failing over to $FALLBACK_MODEL", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun queryStore(
        userPrompt: String,
        catalog: List<StoreApp>,
        onPartial: (String) -> Unit = {}
    ): Result<String> {
        val trimmedQuery = userPrompt.trim()
        if (trimmedQuery.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter a question for MoonAsk Gemini Assistant."))
        }
        val catalogSummary = buildCatalogSummary(catalog)
        val prompt = """
            User request:
            $trimmedQuery

            Current MoonAsk Store catalog (${catalog.size} apps, top entries):
            $catalogSummary
        """.trimIndent()

        return try {
            val fullText = runWithFallback(primaryStoreModel, fallbackStoreModel) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onPartial(accumulated.toString())
                    }
                }
                accumulated.toString().trim()
            }
            if (fullText.isBlank()) {
                Result.failure(IllegalStateException("Gemini returned an empty response."))
            } else {
                Result.success(fullText)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Store query timed out after fallback attempt", e)
            Result.failure(IllegalStateException("Gemini request timed out. Please try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI store query failed", e)
            Result.failure(IllegalStateException(formatReadableAiError(e), e))
        }
    }

    suspend fun analyzeApkPermissions(
        appName: String,
        permissions: List<String>,
        onPartial: (String) -> Unit = {}
    ): Result<String> {
        val safeName = appName.ifBlank { "Android App" }
        val permList = if (permissions.isEmpty()) {
            "None declared"
        } else {
            permissions.joinToString("\n- ", prefix = "- ")
        }
        val prompt = """
            Audit the declared Android permissions for "$safeName":
            $permList

            Provide:
            1. Overall safety verdict and risk score out of 10.
            2. Summary of normal vs sensitive permissions and why an app might need them.
            3. Actionable privacy advice for MoonAsk Store users before installing the APK.
        """.trimIndent()

        return try {
            val report = runWithFallback(primaryAuditModel, fallbackAuditModel) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onPartial(accumulated.toString())
                    }
                }
                accumulated.toString().trim()
            }
            if (report.isBlank()) {
                Result.failure(IllegalStateException("Gemini permission audit returned an empty report."))
            } else {
                Result.success(report)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "APK permission audit timed out after fallback attempt", e)
            Result.failure(IllegalStateException("Security audit timed out. Please try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI permission audit failed", e)
            Result.failure(IllegalStateException(formatReadableAiError(e), e))
        }
    }

    suspend fun optimizeAppListing(
        appName: String,
        rawDesc: String,
        category: String
    ): Result<StoreListingOptimization> {
        val safeName = appName.ifBlank { "My Android Application" }
        val safeCategory = category.ifBlank { "tools" }
        val prompt = """
            Optimize this MoonAsk Store Android app listing:
            - App Name: $safeName
            - Current Category: $safeCategory
            - Draft Description: ${rawDesc.ifBlank { "None provided yet" }}

            Return concise, compelling Play/MoonAsk Store copy, relevant discovery keywords, and distribution tips.
        """.trimIndent()

        return try {
            val jsonString = runWithFallback(primaryListingModel, fallbackListingModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString().trim()
            }
            if (jsonString.isBlank()) {
                Result.failure(IllegalStateException("Gemini returned empty structured listing JSON."))
            } else {
                Result.success(parseStoreListingJson(jsonString, safeCategory))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Store listing optimization timed out after fallback attempt", e)
            Result.failure(IllegalStateException("Listing optimization timed out. Please try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI listing optimization failed", e)
            Result.failure(IllegalStateException(formatReadableAiError(e), e))
        }
    }

    fun autoAdjustLogo(inputUrl: String): String {
        val trimmed = inputUrl.trim()
        if (trimmed.isEmpty()) {
            return "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=512&h=512&fit=crop&crop=faces"
        }
        return if (trimmed.contains("unsplash.com")) {
            val base = trimmed.substringBefore("?")
            "$base?w=512&h=512&fit=crop&crop=faces&q=85"
        } else {
            trimmed
        }
    }

    private fun buildCatalogSummary(catalog: List<StoreApp>): String {
        if (catalog.isEmpty()) return "No apps currently loaded in catalog."
        return catalog.take(30).joinToString(separator = "\n") { app ->
            "- ${app.name} (${app.packageName}) | category=${app.categoryId} | rating=${app.rating} | v${app.versionName} | ${app.shortDescription.take(120)}"
        }
    }

    private fun formatReadableAiError(e: Exception): String {
        val raw = e.localizedMessage?.trim().orEmpty()
        return raw.ifEmpty { "Firebase AI request failed (${e::class.java.simpleName})." }
    }

    companion object {
        private const val TAG = "GeminiStoreAssistant"
        internal const val PRIMARY_MODEL = "gemini-4-hydrogen"
        internal const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        internal const val PRIMARY_TIMEOUT_MS = 25_000L
        internal const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )

        private const val STORE_ASSISTANT_SYSTEM_PROMPT =
            "You are the MoonAsk Store AI Assistant. Help Android users discover verified apps from the provided MoonAsk Store catalog, compare features, and understand APK safety clearly and concisely. Only recommend apps present in the catalog when recommending specific titles."

        private const val SECURITY_AUDIT_SYSTEM_PROMPT =
            "You are an Android APK security analyst for MoonAsk Store. Give accurate, clear, non-alarmist explanations of declared Android permissions and privacy implications."

        private const val LISTING_OPTIMIZER_SYSTEM_PROMPT =
            "You are an Android App Store Optimization (ASO) specialist for MoonAsk Store. Produce polished, accurate listing metadata strictly matching the JSON schema."

        private val listingOptimizationSchema = Schema.obj(
            properties = mapOf(
                "suggestedCategory" to Schema.string(description = "Best fitting MoonAsk Store category slug"),
                "optimizedShortDesc" to Schema.string(description = "Concise one-line store summary under 80 characters"),
                "optimizedFullDesc" to Schema.string(description = "Well-structured store description highlighting key capabilities"),
                "seoKeywords" to Schema.array(
                    items = Schema.string(),
                    description = "5 to 8 concise ASO discovery keywords"
                ),
                "distributionTips" to Schema.string(description = "Short actionable tip to grow installs on MoonAsk Store")
            )
        )

        internal fun isTransientAiFailure(e: Exception): Boolean {
            if (e is RequestTimeoutException || e is QuotaExceededException) {
                return true
            }
            if (e is ServerException) {
                val message = e.message.orEmpty().lowercase()
                if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                    return false
                }
                return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                    TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
            }
            return false
        }

        internal fun parseStoreListingJson(
            jsonString: String,
            fallbackCategory: String
        ): StoreListingOptimization {
            val json = JSONObject(jsonString)
            val keywordsArray = json.optJSONArray("seoKeywords")
            val keywords = if (keywordsArray != null) {
                (0 until keywordsArray.length()).mapNotNull { idx ->
                    keywordsArray.optString(idx).trim().takeIf { it.isNotEmpty() }
                }
            } else {
                emptyList()
            }
            return StoreListingOptimization(
                suggestedCategory = json.optString("suggestedCategory", fallbackCategory).ifBlank { fallbackCategory },
                optimizedShortDesc = json.getString("optimizedShortDesc"),
                optimizedFullDesc = json.getString("optimizedFullDesc"),
                seoKeywords = keywords,
                distributionTips = json.getString("distributionTips")
            )
        }
    }
}
