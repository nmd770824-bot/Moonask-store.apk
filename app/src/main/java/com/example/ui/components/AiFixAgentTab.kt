package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AgentAuditEntry
import com.example.data.model.AiFixPlanItem
import com.example.data.model.ErrorLogEntry
import com.example.data.model.PendingCodeFixPrompt
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ERROR_CATEGORIES = listOf(
    "download",
    "install",
    "update",
    "upload",
    "auth",
    "permission",
    "appcheck",
    "crash"
)

private val DESTRUCTIVE_TOOLS = setOf("markBrokenOrRollback", "republishRelease")

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.aiFixAgentSection(
    repository: StoreRepository,
    isAdminSessionActive: Boolean
) {
    if (!isAdminSessionActive) return

    item(key = "ai_fix_agent_panel") {
        AiFixAgentDashboard(repository = repository)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiFixAgentDashboard(repository: StoreRepository) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val aiMeta by repository.aiAgentMeta.collectAsState()
    val errorLogs by repository.errorLogs.collectAsState()
    val agentAuditLogs by repository.agentAuditLogs.collectAsState()
    val pendingCodeFixes by repository.pendingCodeFixes.collectAsState()
    val aiPlans by repository.aiAgentPlans.collectAsState()
    val aiLastSummary by repository.aiAgentLastSummary.collectAsState()

    var providerInput by remember(aiMeta.provider) { mutableStateOf(aiMeta.provider.ifBlank { "Gemini" }) }
    var modelInput by remember(aiMeta.model) { mutableStateOf(aiMeta.model.ifBlank { "gemini-2.5-flash" }) }
    var apiKeyInput by remember { mutableStateOf("") }
    var isSavingKey by remember { mutableStateOf(false) }
    var isTestingKey by remember { mutableStateOf(false) }
    var keyTestMessage by remember { mutableStateOf<String?>(null) }

    var isAnalyzing by remember { mutableStateOf(false) }
    var isPromptBusy by remember { mutableStateOf(false) }
    var promptInput by remember { mutableStateOf("") }
    var lastPromptOutcome by remember { mutableStateOf<StoreRepository.AiPromptOutcome?>(null) }
    var promptErrorMessage by remember { mutableStateOf<String?>(null) }

    var pendingConfirmPlan by remember { mutableStateOf<AiFixPlanItem?>(null) }
    var selectedErrorCategory by remember { mutableStateOf<String?>(null) }

    val openErrors = remember(errorLogs) { errorLogs.filter { !it.resolved } }
    val groupedCounts = remember(openErrors) { openErrors.groupingBy { it.type }.eachCount() }
    val displayedErrors = remember(openErrors, selectedErrorCategory) {
        if (selectedErrorCategory == null) openErrors.take(12)
        else openErrors.filter { it.type.equals(selectedErrorCategory, ignoreCase = true) }.take(12)
    }
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ai_fix_agent_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. SETUP CARD (API Key stored ONLY via Cloud Function into admin_secrets/ai)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.45f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("AI Fix Agent Setup (Super Admin Only)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "API keys save server-side into admin_secrets/ai (client unreadable). All AI calls run via verified Admin Cloud Functions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Daily rate limit & cost counters
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Today: ${aiMeta.requestsToday}/${aiMeta.dailyRequestLimit} reqs • ${aiMeta.tokensUsedToday} tokens",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            String.format(Locale.US, "Est. $%.4f", aiMeta.estimatedCostUsd),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoonAskCyanAccent
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = providerInput,
                        onValueChange = { providerInput = it },
                        label = { Text("Provider", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(0.9f)
                            .testTag("ai_agent_provider_input")
                    )
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        label = { Text("Model", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("ai_agent_model_input")
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("gemini-2.5-flash", "gemini-2.5-pro").forEach { preset ->
                        FilterChip(
                            selected = modelInput == preset,
                            onClick = { modelInput = preset },
                            label = { Text(preset, fontSize = 11.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = {
                        Text(
                            if (aiMeta.hasApiKey) "Replace API Key (Current: ${aiMeta.maskedApiKey})"
                            else "Gemini API Key (saved only in Cloud Secret/Admin SDK)",
                            fontSize = 11.sp
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = { Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_agent_api_key_input")
                )

                if (aiMeta.hasApiKey && aiMeta.maskedApiKey.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskEmerald.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Configured Key: ${aiMeta.maskedApiKey} (${aiMeta.model})",
                                fontSize = 12.sp,
                                color = MoonAskEmerald,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            isSavingKey = true
                            keyTestMessage = null
                            scope.launch {
                                val res = repository.saveAiAgentConfig(
                                    provider = providerInput.trim().ifBlank { "Gemini" },
                                    model = modelInput.trim().ifBlank { "gemini-2.5-flash" },
                                    apiKey = apiKeyInput.trim().takeIf { it.isNotBlank() },
                                    autoModeEnabled = aiMeta.autoModeEnabled
                                )
                                isSavingKey = false
                                res.onSuccess {
                                    apiKeyInput = ""
                                    keyTestMessage = "Saved securely into admin_secrets/ai (${it.maskedApiKey.ifBlank { "settings updated" }})."
                                }.onFailure { err ->
                                    keyTestMessage = "Save error: ${err.message}"
                                }
                            }
                        },
                        enabled = !isSavingKey,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_agent_save_key_button")
                    ) {
                        Text(if (isSavingKey) "Saving..." else "Save Key & Model")
                    }

                    OutlinedButton(
                        onClick = {
                            isTestingKey = true
                            keyTestMessage = null
                            scope.launch {
                                val res = repository.testAiAgentKey()
                                isTestingKey = false
                                keyTestMessage = res.getOrElse { "Test failed: ${it.message}" }
                            }
                        },
                        enabled = !isTestingKey,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_agent_test_key_button")
                    ) {
                        Text(if (isTestingKey) "Testing..." else "Test Key")
                    }
                }

                if (!keyTestMessage.isNullOrBlank()) {
                    Text(
                        text = keyTestMessage.orEmpty(),
                        fontSize = 12.sp,
                        color = if (keyTestMessage!!.startsWith("Test failed") || keyTestMessage!!.startsWith("Save error"))
                            MoonAskRose else MoonAskEmerald
                    )
                }
            }
        }

        // 2. ERROR WATCHER & AUTO-FIX CARD
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BugReport, contentDescription = null, tint = MoonAskAmber)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Error Watcher (${openErrors.size} Open)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto Mode", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.width(6.dp))
                        Switch(
                            checked = aiMeta.autoModeEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repository.saveAiAgentConfig(
                                        provider = providerInput,
                                        model = modelInput,
                                        apiKey = null,
                                        autoModeEnabled = enabled
                                    )
                                }
                            },
                            modifier = Modifier.testTag("ai_agent_auto_mode_switch")
                        )
                    }
                }

                // Grouped counts by error type
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedErrorCategory == null,
                        onClick = { selectedErrorCategory = null },
                        label = { Text("All (${openErrors.size})", fontSize = 11.sp) }
                    )
                    ERROR_CATEGORIES.forEach { cat ->
                        val count = groupedCounts[cat] ?: 0
                        FilterChip(
                            selected = selectedErrorCategory == cat,
                            onClick = { selectedErrorCategory = if (selectedErrorCategory == cat) null else cat },
                            label = { Text("$cat: $count", fontSize = 11.sp) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            isAnalyzing = true
                            scope.launch {
                                val res = repository.analyzeErrorLogsWithAi(autoApplyLowRisk = aiMeta.autoModeEnabled)
                                isAnalyzing = false
                                res.onFailure { err ->
                                    Toast.makeText(context, "Analysis failed: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        enabled = !isAnalyzing,
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("ai_agent_analyze_button")
                    ) {
                        if (isAnalyzing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(if (isAnalyzing) "Analyzing..." else "Analyze with AI", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            val simulated = repository.simulateTest404Error()
                            if (simulated != null) {
                                Toast.makeText(context, "Logged HTTP 404 test error (${simulated.type})", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .weight(0.9f)
                            .testTag("ai_agent_simulate_404_button")
                    ) {
                        Text("Simulate 404", fontSize = 11.sp)
                    }
                }

                if (displayedErrors.isEmpty()) {
                    Text(
                        "No unresolved error logs in this view.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    displayedErrors.forEach { err ->
                        ErrorLogMiniRow(err = err, dateFmt = dateFmt)
                    }
                }

                if (aiLastSummary.isNotBlank()) {
                    HorizontalDivider()
                    Text(aiLastSummary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MoonAskCyanAccent)
                }

                if (aiPlans.isNotEmpty()) {
                    Text("Recommended Fix Plans (Problem → Action → Result):", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    aiPlans.forEach { plan ->
                        AiFixPlanCard(
                            plan = plan,
                            onExecute = {
                                if (plan.requiresConfirmation || DESTRUCTIVE_TOOLS.contains(plan.actionTool)) {
                                    pendingConfirmPlan = plan
                                } else {
                                    scope.launch {
                                        val res = repository.executeWhitelistedAgentTool(
                                            toolName = plan.actionTool,
                                            actionParams = plan.actionParams,
                                            planId = plan.id
                                        )
                                        Toast.makeText(
                                            context,
                                            res.getOrElse { "Error: ${it.message}" },
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        // 3. AI STUDIO-STYLE PROMPT BOX + PENDING CODE FIXES
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Code, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("AI Agent Prompt Box", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Text(
                    "Ask for remote config/banner changes (applied immediately via whitelisted tools) OR app code requests (saved as copyable AI Studio prompts).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    placeholder = { Text("e.g. \"Show a red maintenance banner\" or \"Add dark theme toggle to App Details\"", fontSize = 12.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_agent_prompt_input"),
                    minLines = 2,
                    maxLines = 4
                )

                Button(
                    onClick = {
                        val prompt = promptInput.trim()
                        if (prompt.isBlank()) return@Button
                        isPromptBusy = true
                        promptErrorMessage = null
                        scope.launch {
                            val res = repository.runAiAgentPrompt(prompt)
                            isPromptBusy = false
                            res.onSuccess { outcome ->
                                lastPromptOutcome = outcome
                                promptInput = ""
                            }.onFailure { err ->
                                promptErrorMessage = err.message ?: "Prompt execution failed."
                            }
                        }
                    },
                    enabled = !isPromptBusy && promptInput.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_agent_send_prompt_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isPromptBusy) "Running AI Agent..." else "Send Prompt to AI Agent")
                }

                if (!promptErrorMessage.isNullOrBlank()) {
                    Surface(shape = RoundedCornerShape(10.dp), color = MoonAskRose.copy(alpha = 0.14f)) {
                        Text(
                            text = promptErrorMessage.orEmpty(),
                            color = MoonAskRose,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                lastPromptOutcome?.let { outcome ->
                    val isAutoApplied = outcome.kind == "DATA_OR_CONFIG"
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isAutoApplied) MoonAskEmerald.copy(alpha = 0.5f) else MoonAskAmber.copy(alpha = 0.6f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (isAutoApplied) MoonAskEmerald.copy(alpha = 0.18f) else MoonAskAmber.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = outcome.tag,
                                    color = if (isAutoApplied) MoonAskEmerald else MoonAskAmber,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Text(outcome.explanation, fontSize = 12.sp)
                            if (outcome.beforeState.isNotBlank() || outcome.afterState.isNotBlank()) {
                                Text(
                                    "Before: ${outcome.beforeState}\nAfter: ${outcome.afterState}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (outcome.copyablePrompt.isNotBlank()) {
                                Text(
                                    outcome.copyablePrompt,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                        .padding(8.dp)
                                )
                                OutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(outcome.copyablePrompt))
                                        Toast.makeText(context, "Prompt copied to clipboard", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.testTag("ai_agent_copy_last_prompt_button")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Copy Prompt")
                                }
                            }
                        }
                    }
                }

                if (pendingCodeFixes.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Pending Code Fixes (${pendingCodeFixes.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    pendingCodeFixes.forEach { fix ->
                        PendingCodeFixCard(
                            fix = fix,
                            onCopy = {
                                clipboard.setText(AnnotatedString(fix.copyablePrompt))
                                Toast.makeText(context, "Copied AI Studio prompt", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        }

        // 4. AGENT AUDIT LOG WITH UNDO
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.History, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Agent Audit Log (${agentAuditLogs.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                if (agentAuditLogs.isEmpty()) {
                    Text(
                        "No AI Fix Agent actions recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    agentAuditLogs.take(20).forEach { entry ->
                        AgentAuditEntryCard(
                            entry = entry,
                            dateFmt = dateFmt,
                            onUndo = {
                                scope.launch {
                                    val res = repository.undoAgentAction(entry.id)
                                    Toast.makeText(
                                        context,
                                        if (res.isSuccess) "Action undone." else "Undo failed: ${res.exceptionOrNull()?.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    // Confirmation Dialog for Destructive Tools (delete / rollback / overwrite)
    pendingConfirmPlan?.let { plan ->
        AlertDialog(
            onDismissRequest = { pendingConfirmPlan = null },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MoonAskRose) },
            title = { Text("Confirm Destructive Action") },
            text = {
                Text(
                    "Tool: ${plan.actionTool}\n" +
                        "Problem: ${plan.problem}\n" +
                        "Result: ${plan.resultSummary}\n\n" +
                        "All actions are recorded in agent_audit_log."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toRun = plan
                        pendingConfirmPlan = null
                        scope.launch {
                            val res = repository.executeWhitelistedAgentTool(
                                toolName = toRun.actionTool,
                                actionParams = toRun.actionParams,
                                planId = toRun.id
                            )
                            Toast.makeText(
                                context,
                                res.getOrElse { "Failed: ${it.message}" },
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose),
                    modifier = Modifier.testTag("ai_agent_confirm_destructive_button")
                ) {
                    Text("Confirm & Run")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmPlan = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ErrorLogMiniRow(err: ErrorLogEntry, dateFmt: SimpleDateFormat) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "[${err.type.uppercase()}]" + if (err.httpStatus > 0) " HTTP ${err.httpStatus}" else "",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (err.httpStatus >= 400 || err.type == "crash") MoonAskRose else MoonAskAmber
                )
                Text(dateFmt.format(Date(err.time)), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(err.message, fontSize = 12.sp)
            if (err.storagePath.isNotBlank() || err.deviceInfo.isNotBlank()) {
                Text(
                    "${err.deviceInfo} • vCode ${err.versionCode} ${err.storagePath}".trim(),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AiFixPlanCard(
    plan: AiFixPlanItem,
    onExecute: () -> Unit
) {
    val isDestructive = plan.requiresConfirmation || DESTRUCTIVE_TOOLS.contains(plan.actionTool)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (isDestructive) MoonAskAmber.copy(alpha = 0.5f) else MoonAskCyanAccent.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Severity: ${plan.severity} • Users: ${plan.affectedUsersCount}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MoonAskAmber)
                if (plan.applied) {
                    Text("APPLIED", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MoonAskEmerald)
                }
            }
            Text("Problem: ${plan.problem}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("Root cause: ${plan.rootCause}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Action: ${plan.actionTool}", fontSize = 12.sp, color = MoonAskCyanAccent, fontWeight = FontWeight.Medium)
            Text("Result: ${plan.resultSummary}", fontSize = 11.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onExecute,
                enabled = !plan.applied,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isDestructive) MoonAskRose else MoonAskCyanAccent,
                    contentColor = if (isDestructive) Color.White else Color.Black
                ),
                modifier = Modifier.testTag("ai_agent_execute_plan_${plan.actionTool}")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    when {
                        plan.applied -> "Applied"
                        isDestructive -> "Review & Confirm (${plan.actionTool})"
                        else -> "Apply Safe Fix (${plan.actionTool})"
                    },
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun PendingCodeFixCard(fix: PendingCodeFixPrompt, onCopy: () -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(fix.problem.ifBlank { fix.adminRequest }, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            if (fix.affectedFiles.isNotEmpty()) {
                Text("Files: ${fix.affectedFiles.joinToString(", ")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                fix.copyablePrompt,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                    .padding(8.dp)
            )
            OutlinedButton(onClick = onCopy, modifier = Modifier.testTag("ai_agent_copy_pending_fix")) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy Prompt", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun AgentAuditEntryCard(
    entry: AgentAuditEntry,
    dateFmt: SimpleDateFormat,
    onUndo: () -> Unit
) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(entry.toolName.ifBlank { "AI_AGENT" }, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MoonAskCyanAccent)
                Text(dateFmt.format(Date(entry.time)), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Who: ${entry.who}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(entry.what, fontSize = 12.sp)
            if (entry.beforeState.isNotBlank() || entry.afterState.isNotBlank()) {
                Text(
                    "Before: ${entry.beforeState} → After: ${entry.afterState}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (entry.reversible && !entry.undone) {
                OutlinedButton(
                    onClick = onUndo,
                    modifier = Modifier.testTag("ai_agent_undo_button_${entry.id}")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo", modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Undo", fontSize = 11.sp)
                }
            } else if (entry.undone) {
                Text("UNDONE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MoonAskAmber)
            }
        }
    }
}
