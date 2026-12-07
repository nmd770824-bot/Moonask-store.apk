package com.example.data.firebase

import android.content.Context
import com.example.data.model.AiFixPlanItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight HTTPS client for MoonAsk Store Firebase Cloud Functions v2 callable endpoints.
 * Sends verified Firebase ID Token in Authorization header; never stores or exposes server secrets.
 */
object FirebaseFunctionsClient {

    private const val REGION = "asia-south1"
    private const val PROJECT_ID = "gen-lang-client-0685686989"
    private const val BASE_URL = "https://$REGION-$PROJECT_ID.cloudfunctions.net"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun callFunction(
        functionName: String,
        data: JSONObject,
        context: Context? = null
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val fbUser = FirebaseAuthRepository.currentUser(context)
                ?: return@withContext Result.failure(SecurityException("Sign in with Firebase first."))
            val idToken = fbUser.getIdToken(false).awaitResult(12_000L).token
                ?: return@withContext Result.failure(SecurityException("Unable to obtain Firebase ID Token."))

            val envelope = JSONObject().put("data", data)
            val request = Request.Builder()
                .url("$BASE_URL/$functionName")
                .addHeader("Authorization", "Bearer $idToken")
                .addHeader("Content-Type", "application/json")
                .post(envelope.toString().toRequestBody(JSON_MEDIA))
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                if (!resp.isSuccessful || parsed.has("error")) {
                    val errMsg = parsed.optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                        ?: "Cloud Function '$functionName' failed (HTTP ${resp.code})"
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val resultObj = parsed.optJSONObject("result") ?: parsed
                Result.success(resultObj)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun publishStoreUpdate(
        packageName: String,
        versionName: String,
        versionCode: Int,
        apkStoragePath: String,
        apkDownloadUrl: String,
        apkSha256: String,
        apkFileSize: Long,
        releaseNotes: String,
        isMandatory: Boolean,
        minSupportedVersionCode: Int,
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("packageName", packageName)
            put("versionName", versionName)
            put("versionCode", versionCode)
            put("apkStoragePath", apkStoragePath)
            put("apkDownloadUrl", apkDownloadUrl)
            put("apkSha256", apkSha256)
            put("apkFileSize", apkFileSize)
            put("releaseNotes", releaseNotes)
            put("isMandatory", isMandatory)
            put("minSupportedVersionCode", minSupportedVersionCode)
        }
        return callFunction("publishStoreUpdate", body, context)
    }

    suspend fun verifyAndScanApk(
        appId: String,
        releaseId: String,
        storagePath: String,
        expectedSha256: String,
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("appId", appId)
            put("releaseId", releaseId)
            put("storagePath", storagePath)
            put("expectedSha256", expectedSha256)
        }
        return callFunction("verifyAndScanApk", body, context)
    }

    suspend fun setUserRoleClaims(
        targetUid: String = "",
        targetEmail: String = "",
        role: String,
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            if (targetUid.isNotBlank()) put("targetUid", targetUid)
            if (targetEmail.isNotBlank()) put("targetEmail", targetEmail)
            put("role", role)
        }
        return callFunction("setUserRoleClaims", body, context)
    }

    suspend fun saveAiAgentConfig(
        provider: String,
        model: String,
        apiKey: String?,
        autoModeEnabled: Boolean?,
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("provider", provider)
            put("model", model)
            if (!apiKey.isNullOrBlank()) put("apiKey", apiKey)
            if (autoModeEnabled != null) put("autoModeEnabled", autoModeEnabled)
        }
        return callFunction("saveAiAgentConfig", body, context)
    }

    suspend fun testAiAgentKey(context: Context? = null): Result<String> {
        val res = callFunction("testAiAgentKey", JSONObject(), context)
        return res.map { obj ->
            val msg = obj.optString("message", "API key verified.")
            val ms = obj.optLong("latencyMs", 0L)
            if (ms > 0L) "$msg (${ms}ms)" else msg
        }
    }

    suspend fun analyzeErrorLogsWithAi(
        autoApplyLowRisk: Boolean,
        context: Context? = null
    ): Result<Pair<String, List<AiFixPlanItem>>> {
        val body = JSONObject().put("autoApplyLowRisk", autoApplyLowRisk)
        return callFunction("analyzeErrorLogsWithAi", body, context).map { obj ->
            val summary = obj.optString("summary", "Analysis completed.")
            val plansArr = obj.optJSONArray("plans") ?: JSONArray()
            val plans = mutableListOf<AiFixPlanItem>()
            for (i in 0 until plansArr.length()) {
                val p = plansArr.optJSONObject(i) ?: continue
                val paramsObj = p.optJSONObject("actionParams")
                val paramsMap = mutableMapOf<String, String>()
                paramsObj?.keys()?.forEach { k ->
                    paramsMap[k] = paramsObj.opt(k)?.toString().orEmpty()
                }
                plans.add(
                    AiFixPlanItem(
                        id = "plan_${System.currentTimeMillis()}_$i",
                        problem = p.optString("problem"),
                        rootCause = p.optString("rootCause"),
                        affectedUsersCount = p.optInt("affectedUsersCount", 1),
                        severity = p.optString("severity", "MEDIUM"),
                        actionTool = p.optString("actionTool"),
                        actionParams = paramsMap,
                        resultSummary = p.optString("resultSummary"),
                        requiresConfirmation = p.optBoolean("requiresConfirmation", true),
                        applied = p.optBoolean("applied", false)
                    )
                )
            }
            summary to plans
        }
    }

    suspend fun executeWhitelistedAgentTool(
        toolName: String,
        actionParams: Map<String, String>,
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("toolName", toolName)
            put("actionParams", JSONObject(actionParams))
        }
        return callFunction("executeWhitelistedAgentTool", body, context)
    }

    suspend fun undoAgentAction(auditId: String, context: Context? = null): Result<JSONObject> {
        return callFunction("undoAgentAction", JSONObject().put("auditId", auditId), context)
    }

    suspend fun runAiAgentPrompt(prompt: String, context: Context? = null): Result<JSONObject> {
        return callFunction("runAiAgentPrompt", JSONObject().put("prompt", prompt), context)
    }

    suspend fun assignSuperAdminClaimOnLogin(
        context: Context? = null
    ): Result<JSONObject> {
        return callFunction("assignSuperAdminClaimOnLogin", JSONObject(), context)
    }

    suspend fun verifyAdminClaims(
        operation: String = "access_admin_dashboard",
        context: Context? = null
    ): Result<JSONObject> {
        return callFunction("verifyAdminClaims", JSONObject().put("operation", operation), context)
    }

    suspend fun adminForceLogoutUser(
        targetUid: String,
        reason: String = "Session terminated by Super Admin",
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("targetUid", targetUid.trim())
            put("reason", reason.trim())
        }
        return callFunction("adminForceLogoutUser", body, context)
    }

    suspend fun adminDeleteUser(
        targetUid: String,
        reason: String = "Deleted by Super Admin",
        context: Context? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("targetUid", targetUid.trim())
            put("reason", reason.trim())
        }
        return callFunction("adminDeleteUser", body, context)
    }
}
