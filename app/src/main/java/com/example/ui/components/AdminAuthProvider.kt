package com.example.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import com.example.data.auth.AdminAuthProvider as AdminAuthService
import com.example.data.auth.AdminAuthState
import com.example.data.auth.AdminBackendClient
import com.example.data.auth.AdminRecord
import com.example.data.auth.AdminVerificationStep
import com.example.data.auth.BackendAdminVerifyResult
import com.example.data.auth.GoogleAuthManager
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import com.example.ui.viewmodel.AdminAuthViewModel
import kotlinx.coroutines.launch

/**
 * Route-guard composable wrapping sensitive Super Admin dashboard routes.
 * Opens immediately for verified Super Admin sessions without email reverification loops.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminAuthProvider(
    repository: StoreRepository,
    adminAuthViewModel: AdminAuthViewModel? = null,
    onBackClick: () -> Unit,
    authorizedContent: @Composable (AdminAuthState.Authorized) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val adminService = remember(context) { AdminAuthService(context) }
    val activeViewModel = adminAuthViewModel ?: remember(context) { AdminAuthViewModel(context) }

    val currentUser by repository.currentUser.collectAsState()
    val isSuperAdminVerified by repository.isSuperAdminVerified.collectAsState()
    val currentUid = currentUser?.uid

    val effectiveState by activeViewModel.uiState.collectAsState()
    var isSigningIn by remember { mutableStateOf(false) }

    var showEmailLoginForm by remember { mutableStateOf(true) }
    var adminEmailInput by remember { mutableStateOf("") }
    var adminPassInput by remember { mutableStateOf("") }
    var showAdminPassword by remember { mutableStateOf(false) }
    var emailLoginStatus by remember { mutableStateOf<String?>(null) }

    var showBackendConfig by remember { mutableStateOf(false) }
    var backendUrlInput by remember { mutableStateOf(AdminBackendClient.getRuntimeBaseUrl(context)) }
    var isConnectingBackend by remember { mutableStateOf(false) }
    var backendStatusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentUid, isSuperAdminVerified) {
        AdminBackendClient.init(context)
        backendUrlInput = AdminBackendClient.configuredBaseUrl()
        activeViewModel.verifyOnce(currentUid)
    }

    val handleAdminGoogleSuccess: (com.example.data.model.UserAccount) -> Unit = { user ->
        scope.launch {
            repository.finalizeGoogleSignInWithClaimsSync(user, fromVerifiedGoogleIdToken = true)
            activeViewModel.retryVerification(user.uid)
            isSigningIn = false
        }
    }

    val legacyGoogleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        GoogleAuthManager.completeLegacyGoogleSignInResult(
            context = context,
            data = activityResult.data,
            scope = scope,
            onAuthSuccess = handleAdminGoogleSuccess,
            onAuthError = { msg ->
                isSigningIn = false
                activeViewModel.applyDirectState(
                    currentUid,
                    AdminAuthState.Unauthorized(
                        reason = msg,
                        requiresSignIn = true,
                        statusStep = AdminVerificationStep.FAILED
                    )
                )
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            },
            onAuthCancelled = {
                isSigningIn = false
                activeViewModel.retryVerification(currentUid)
            }
        )
    }

    val activeSuperAdminUser = currentUser?.takeIf {
        it.role == UserRole.SUPER_ADMIN &&
            StoreRepository.isSuperAdminEmail(it.email) &&
            isSuperAdminVerified
    }

    val strictEffectiveState: AdminAuthState = if (activeSuperAdminUser != null) {
        AdminAuthState.Authorized(
            record = AdminRecord(
                id = activeSuperAdminUser.uid,
                uid = activeSuperAdminUser.uid,
                email = activeSuperAdminUser.email,
                role = "SUPER_ADMIN",
                active = true,
                revoked = false,
                permissions = AdminAuthService.SUPER_ADMIN_PERMISSIONS,
                grantedBy = activeSuperAdminUser.email
            ),
            verificationSource = "super_admin_session"
        )
    } else {
        when (val current = effectiveState) {
            is AdminAuthState.Authorized -> {
                if (StoreRepository.isSuperAdminEmail(current.record.email)) {
                    current
                } else {
                    AdminAuthState.Unauthorized(
                        reason = "Access Denied (403): Admin routes are strictly restricted to ${StoreRepository.SUPER_ADMIN_EMAIL} and ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL}.",
                        requiresSignIn = false,
                        email = current.record.email,
                        uid = current.record.uid,
                        statusStep = AdminVerificationStep.PERMISSION_DENIED,
                        isPermissionDenied = true,
                        isAccessDenied = true
                    )
                }
            }
            else -> current
        }
    }

    when (strictEffectiveState) {
        is AdminAuthState.Authorized -> {
            LaunchedEffect(strictEffectiveState.record.uid, strictEffectiveState.record.role) {
                repository.syncAdminSession(strictEffectiveState)
            }
            authorizedContent(strictEffectiveState)
        }

        is AdminAuthState.Loading -> {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("Admin Access", fontWeight = FontWeight.Bold) },
                        navigationIcon = {
                            IconButton(onClick = onBackClick) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .testTag("admin_auth_loading"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator(color = MoonAskAmber)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Checking Super Admin Session",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = strictEffectiveState.step.label,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MoonAskCyanAccent,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        is AdminAuthState.Unauthorized,
        is AdminAuthState.Error -> {
            val reasonText = when (strictEffectiveState) {
                is AdminAuthState.Unauthorized -> strictEffectiveState.reason
                is AdminAuthState.Error -> strictEffectiveState.message
                else -> "Authorization check failed."
            }
            val currentStep = when (strictEffectiveState) {
                is AdminAuthState.Unauthorized -> strictEffectiveState.statusStep
                is AdminAuthState.Error -> strictEffectiveState.statusStep
                else -> AdminVerificationStep.FAILED
            }
            val isAccessDenied = (strictEffectiveState as? AdminAuthState.Unauthorized)?.let {
                it.isAccessDenied || !it.requiresSignIn
            } == true
            val isPermissionDenied = (strictEffectiveState as? AdminAuthState.Unauthorized)?.isPermissionDenied == true
            val signedInEmail = (strictEffectiveState as? AdminAuthState.Unauthorized)?.email ?: currentUser?.email

            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MoonAskAmber)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isAccessDenied) "403 • Access Denied" else "Admin Access Guard",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onBackClick) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                        .testTag("admin_auth_gate"),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 520.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, MoonAskRose.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(MoonAskRose.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Protected Admin Route",
                                    tint = MoonAskRose,
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                            if (isAccessDenied) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MoonAskRose.copy(alpha = 0.18f),
                                    modifier = Modifier.testTag("admin_access_denied_banner")
                                ) {
                                    Text(
                                        text = "HTTP 403 • ACCESS DENIED",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MoonAskRose,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            Text(
                                text = if (isAccessDenied) "Access Denied — Super Admin Only" else "Super Admin Sign-In",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isPermissionDenied) MoonAskRose.copy(alpha = 0.15f) else MoonAskCyanAccent.copy(alpha = 0.12f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_verification_status_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Status: ${currentStep.label}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isPermissionDenied) MoonAskRose else MoonAskCyanAccent
                                    )
                                    if (!signedInEmail.isNullOrBlank()) {
                                        Text(
                                            text = "Signed-in Account: $signedInEmail",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Text(
                                        text = reasonText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            OutlinedButton(
                                onClick = { showEmailLoginForm = !showEmailLoginForm },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("admin_guard_email_toggle_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (showEmailLoginForm) "Hide Admin Email Login" else "Sign in with Admin Email & Password",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (showEmailLoginForm) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = adminEmailInput,
                                            onValueChange = { adminEmailInput = it; emailLoginStatus = null },
                                            label = { Text("Admin Email") },
                                            placeholder = { Text("Enter admin email") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("admin_guard_email_input")
                                        )
                                        OutlinedTextField(
                                            value = adminPassInput,
                                            onValueChange = { adminPassInput = it; emailLoginStatus = null },
                                            label = { Text("Admin Password") },
                                            singleLine = true,
                                            visualTransformation = if (showAdminPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                            trailingIcon = {
                                                IconButton(onClick = { showAdminPassword = !showAdminPassword }) {
                                                    Icon(
                                                        imageVector = if (showAdminPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                        contentDescription = if (showAdminPassword) "Hide password" else "Show password"
                                                    )
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("admin_guard_password_input")
                                        )
                                        emailLoginStatus?.let { msg ->
                                            Text(
                                                text = msg,
                                                fontSize = 11.sp,
                                                color = MoonAskRose,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                runCatching { focusManager.clearFocus(force = true) }
                                                scope.launch {
                                                    isSigningIn = true
                                                    emailLoginStatus = null
                                                    try {
                                                        val res = repository.authenticateWithEmailAndPassword(adminEmailInput, adminPassInput)
                                                        if (res.isSuccess) {
                                                            adminPassInput = ""
                                                            showAdminPassword = false
                                                            val nextState = adminService.verifyAuthorization(forceServer = false)
                                                            activeViewModel.applyDirectState(res.getOrNull()?.uid, nextState)
                                                        } else {
                                                            emailLoginStatus = res.exceptionOrNull()?.localizedMessage
                                                                ?: "Admin authentication failed."
                                                        }
                                                    } finally {
                                                        isSigningIn = false
                                                    }
                                                }
                                            },
                                            enabled = !isSigningIn && adminEmailInput.isNotBlank() && adminPassInput.isNotBlank(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("admin_guard_email_submit_button"),
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black)
                                        ) {
                                            Text("Open Admin Console", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Button(
                                onClick = {
                                    isSigningIn = true
                                    emailLoginStatus = null
                                    val credManager = CredentialManager.create(context)
                                    GoogleAuthManager.onGoogleSignInClicked(
                                        context = context,
                                        credentialManager = credManager,
                                        scope = scope,
                                        onAuthSuccess = handleAdminGoogleSuccess,
                                        onAuthError = { msg ->
                                            isSigningIn = false
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        },
                                        onAuthCancelled = {
                                            isSigningIn = false
                                        },
                                        onLaunchLegacyFallback = { intent ->
                                            legacyGoogleLauncher.launch(intent)
                                        }
                                    )
                                },
                                enabled = !isSigningIn,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("admin_google_signin_button"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                            ) {
                                if (isSigningIn) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                } else {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Sign in with Google", fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedButton(
                                onClick = { showBackendConfig = !showBackendConfig },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("admin_backend_toggle_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Dns, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (showBackendConfig) "Hide Admin Backend Server Config" else "Connect Admin Backend Server",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (showBackendConfig) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Configure your MoonAsk Node server URL (/api/admin/login & /api/admin/verify-session).",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        OutlinedTextField(
                                            value = backendUrlInput,
                                            onValueChange = { backendUrlInput = it; backendStatusMsg = null },
                                            label = { Text("Admin Backend URL") },
                                            placeholder = { Text("https://your-admin-server.example.com") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("admin_backend_url_input")
                                        )
                                        backendStatusMsg?.let { msg ->
                                            Text(
                                                text = msg,
                                                fontSize = 11.sp,
                                                color = if (msg.contains("verified", ignoreCase = true) || msg.contains("saved", ignoreCase = true)) {
                                                    MoonAskEmerald
                                                } else {
                                                    MoonAskAmber
                                                },
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                runCatching { focusManager.clearFocus(force = true) }
                                                val saved = AdminBackendClient.setRuntimeBaseUrl(context, backendUrlInput)
                                                if (saved.isBlank()) {
                                                    backendStatusMsg = "Enter a valid http:// or https:// server URL."
                                                    return@Button
                                                }
                                                scope.launch {
                                                    isConnectingBackend = true
                                                    backendStatusMsg = null
                                                    try {
                                                        val token = AdminBackendClient.getSessionToken(context)
                                                        if (token.isBlank()) {
                                                            backendStatusMsg = "Backend URL saved. Sign in with Admin Email & Password above."
                                                        } else {
                                                            when (val verify = AdminBackendClient.verifyAdminSession(token, saved)) {
                                                                is BackendAdminVerifyResult.Verified -> {
                                                                    backendStatusMsg = "Server session verified (${verify.role})."
                                                                    activeViewModel.retryVerification(currentUid)
                                                                }
                                                                is BackendAdminVerifyResult.Denied -> {
                                                                    backendStatusMsg = verify.reason
                                                                    activeViewModel.retryVerification(currentUid)
                                                                }
                                                                is BackendAdminVerifyResult.Unavailable -> {
                                                                    backendStatusMsg = verify.reason
                                                                }
                                                            }
                                                        }
                                                    } finally {
                                                        isConnectingBackend = false
                                                    }
                                                }
                                            },
                                            enabled = !isConnectingBackend && backendUrlInput.isNotBlank(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("admin_backend_connect_button"),
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary, contentColor = Color.White)
                                        ) {
                                            if (isConnectingBackend) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                            } else {
                                                Text("Save URL & Verify Session", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { activeViewModel.retryVerification(currentUid) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("admin_reverify_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Refresh Session", fontSize = 13.sp)
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(onClick = onBackClick) {
                                Text("Return to Store")
                            }
                        }
                    }
                }
            }
        }
    }
}
