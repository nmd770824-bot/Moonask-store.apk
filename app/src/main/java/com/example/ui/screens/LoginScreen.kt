package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import com.example.BuildConfig
import com.example.R
import com.example.data.auth.AuthSecurityManager
import com.example.data.auth.GoogleAuthManager
import com.example.data.auth.PhoneAuthManager
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    repository: StoreRepository,
    onBackClick: (() -> Unit)? = null,
    onAdminConsoleClick: (() -> Unit)? = null,
    onAdminLoginSuccess: (() -> Unit)? = null,
    onDeveloperLoginSuccess: (() -> Unit)? = null,
    onLoginSuccess: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    fun dismissFocusAndToolbar() {
        runCatching { focusManager.clearFocus(force = true) }
    }

    BackHandler {
        dismissFocusAndToolbar()
        if (onBackClick != null) {
            onBackClick()
        } else {
            repository.setGuestSession()
            onLoginSuccess()
        }
    }

    // 0 = Email & Google, 1 = Mobile OTP, 2 = Create Account
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Email / Google", "Mobile OTP", "Sign Up")

    // --- Email Sign In State ---
    var signInIdentifier by remember { mutableStateOf("") }
    var signInPassword by remember { mutableStateOf("") }
    var signInPasswordVisible by remember { mutableStateOf(false) }
    var signInError by remember { mutableStateOf<String?>(null) }
    var isSigningIn by remember { mutableStateOf(false) }
    var isGoogleSigningIn by remember { mutableStateOf(false) }
    val adminAuthNotice by repository.adminAuthNotice.collectAsState()

    val handleGoogleAuthSuccess: (com.example.data.model.UserAccount) -> Unit = { authedUser ->
        scope.launch {
            val loginRes = repository.finalizeGoogleSignInWithClaimsSync(authedUser, fromVerifiedGoogleIdToken = true)
            if (loginRes.isSuccess) {
                val isAdminVerified = repository.isVerifiedSuperAdminActive()
                isGoogleSigningIn = false
                val latestUser = repository.currentUser.value ?: loginRes.getOrNull()
                val dest = repository.resolvePostLoginDestination(latestUser, isAdminVerified)
                val isSuperAdminGoogleLogin = StoreRepository.isSuperAdminEmail(
                    latestUser?.email ?: authedUser.email
                )
                Toast.makeText(
                    context,
                    when {
                        dest == StoreRepository.PostLoginDestination.ADMIN_CONSOLE || isSuperAdminGoogleLogin ->
                            "Welcome Super Admin ${latestUser?.displayName ?: authedUser.displayName}! Open Profile for Admin Dashboard."
                        dest == StoreRepository.PostLoginDestination.DEVELOPER_PORTAL -> "Welcome Developer ${latestUser?.displayName ?: authedUser.displayName}!"
                        else -> "Welcome, ${authedUser.displayName}!"
                    },
                    Toast.LENGTH_SHORT
                ).show()
                when {
                    dest == StoreRepository.PostLoginDestination.ADMIN_CONSOLE ->
                        (onAdminLoginSuccess ?: onLoginSuccess).invoke()
                    dest == StoreRepository.PostLoginDestination.DEVELOPER_PORTAL ->
                        (onDeveloperLoginSuccess ?: onLoginSuccess).invoke()
                    else -> onLoginSuccess()
                }
            } else {
                isGoogleSigningIn = false
                signInError = loginRes.exceptionOrNull()?.localizedMessage ?: "Google sign-in denied."
            }
        }
    }

    val legacyGoogleSignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        GoogleAuthManager.completeLegacyGoogleSignInResult(
            context = context,
            data = activityResult.data,
            scope = scope,
            onAuthSuccess = handleGoogleAuthSuccess,
            onAuthError = { err ->
                isGoogleSigningIn = false
                signInError = "Google Sign-In failed: $err"
            },
            onAuthCancelled = {
                isGoogleSigningIn = false
            }
        )
    }

    // --- Mobile OTP State ---
    var otpIsRegisterMode by remember { mutableStateOf(false) }
    var otpFirstName by remember { mutableStateOf("") }
    var otpUsername by remember { mutableStateOf("") }
    var otpAgeText by remember { mutableStateOf("") }
    var countryCode by remember { mutableStateOf("+91") }
    var phoneInput by remember { mutableStateOf("") }
    var otpInput by remember { mutableStateOf("") }
    var otpCodeSentPhone by remember { mutableStateOf<String?>(null) }
    var otpResendSeconds by remember { mutableIntStateOf(0) }
    var isSendingOtp by remember { mutableStateOf(false) }
    var isVerifyingOtp by remember { mutableStateOf(false) }
    var otpError by remember { mutableStateOf<String?>(null) }
    var otpErrorReason by remember { mutableStateOf<PhoneAuthManager.OtpErrorReason?>(null) }
    var otpStatus by remember { mutableStateOf<String?>(null) }

    // --- Sign Up State ---
    var firstName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var mobileNumber by remember { mutableStateOf("") }
    var ageText by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var signUpPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var signUpPasswordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }
    var signUpError by remember { mutableStateOf<String?>(null) }
    var isSigningUp by remember { mutableStateOf(false) }

    // --- Forgot Password Dialog State ---
    var showForgotPasswordDialog by remember { mutableStateOf(false) }
    var resetEmail by remember { mutableStateOf("") }
    var resetMessage by remember { mutableStateOf<String?>(null) }
    var isResetting by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            PhoneAuthManager.clearInFlightLock()
        }
    }

    LaunchedEffect(otpResendSeconds) {
        while (otpResendSeconds > 0) {
            delay(1000L)
            otpResendSeconds -= 1
        }
    }

    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (selectedTab) {
                            0 -> "Sign In"
                            1 -> "Mobile Verification"
                            else -> "Create Account"
                        },
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    if (onBackClick != null) {
                        IconButton(onClick = {
                            dismissFocusAndToolbar()
                            onBackClick()
                        }) {
                            Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag("login_screen"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.moonask_logo),
                    contentDescription = "MoonAsk Store Logo",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "MoonAsk Store",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Verified Android App Distribution & Account Security",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = {
                            dismissFocusAndToolbar()
                            selectedTab = index
                            signInError = null
                            signUpError = null
                            otpError = null
                            otpErrorReason = null
                        },
                        modifier = Modifier.testTag("login_tab_$index"),
                        text = {
                            Text(
                                text = title,
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // =========================================================================
            // TAB 0: EMAIL & PASSWORD + GOOGLE SIGN-IN
            // =========================================================================
            if (selectedTab == 0) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Welcome Back",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Sign in securely with Email & Password or Google Account",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        OutlinedTextField(
                            value = signInIdentifier,
                            onValueChange = {
                                signInIdentifier = it
                                signInError = null
                                repository.clearAdminAuthNotice()
                            },
                            label = { Text("Email Address") },
                            placeholder = { Text("user@email.com") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (signInIdentifier.any { it.isLetter() || it == '@' }) Icons.Default.Email else Icons.Default.Phone,
                                    contentDescription = null
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_identifier_input")
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = signInPassword,
                            onValueChange = {
                                signInPassword = it
                                signInError = null
                                repository.clearAdminAuthNotice()
                            },
                            label = { Text("Password") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    signInPasswordVisible = !signInPasswordVisible
                                }) {
                                    Icon(
                                        imageVector = if (signInPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle password visibility"
                                    )
                                }
                            },
                            visualTransformation = if (signInPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_password_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    dismissFocusAndToolbar()
                                    resetEmail = if (signInIdentifier.contains("@")) signInIdentifier else ""
                                    resetMessage = null
                                    showForgotPasswordDialog = true
                                }
                            ) {
                                Text("Forgot Password?", fontSize = 12.sp, color = MoonAskBluePrimary)
                            }
                        }

                        if (signInError != null) {
                            AuthErrorBanner(message = signInError!!)
                        } else if (!adminAuthNotice.isNullOrBlank()) {
                            AuthErrorBanner(message = adminAuthNotice!!)
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = {
                                dismissFocusAndToolbar()
                                if (signInIdentifier.isBlank() || signInPassword.isBlank()) {
                                    signInError = "Please enter both Email Address and Password."
                                    return@Button
                                }
                                scope.launch {
                                    isSigningIn = true
                                    signInError = null
                                    val result = repository.authenticateWithEmailAndPassword(signInIdentifier, signInPassword)
                                    isSigningIn = false
                                    if (result.isSuccess) {
                                        val user = result.getOrNull()
                                        val isAdminVerified = repository.isVerifiedSuperAdminActive()
                                        val dest = repository.resolvePostLoginDestination(user, isAdminVerified)
                                        val isSuperAdminEmailLogin = StoreRepository.isSuperAdminEmail(
                                            user?.email ?: signInIdentifier.trim()
                                        )
                                        Toast.makeText(
                                            context,
                                            when {
                                                dest == StoreRepository.PostLoginDestination.ADMIN_CONSOLE || isSuperAdminEmailLogin ->
                                                    "Welcome Super Admin ${user?.displayName ?: "MoonAsk"}! Open Profile for Admin Dashboard."
                                                dest == StoreRepository.PostLoginDestination.DEVELOPER_PORTAL -> "Welcome Developer ${user?.displayName}!"
                                                else -> "Welcome back, ${user?.displayName}!"
                                            },
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        when {
                                            dest == StoreRepository.PostLoginDestination.ADMIN_CONSOLE ->
                                                (onAdminLoginSuccess ?: onLoginSuccess).invoke()
                                            dest == StoreRepository.PostLoginDestination.DEVELOPER_PORTAL ->
                                                (onDeveloperLoginSuccess ?: onLoginSuccess).invoke()
                                            else -> onLoginSuccess()
                                        }
                                    } else {
                                        signInError = result.exceptionOrNull()?.localizedMessage ?: "Invalid credentials"
                                    }
                                }
                            },
                            enabled = !isSigningIn && !isGoogleSigningIn,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("login_submit_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            if (isSigningIn) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Text("Sign In", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HorizontalDivider(modifier = Modifier.weight(1f))
                            Text(
                                text = "  OR CONTINUE WITH  ",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(modifier = Modifier.weight(1f))
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Verified CredentialManager + Google Sign-In ONLY
                        OutlinedButton(
                            onClick = {
                                dismissFocusAndToolbar()
                                isGoogleSigningIn = true
                                signInError = null
                                val credentialManager = CredentialManager.create(context)
                                GoogleAuthManager.onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onAuthSuccess = handleGoogleAuthSuccess,
                                    onAuthError = { err ->
                                        isGoogleSigningIn = false
                                        signInError = "Google Sign-In failed: $err"
                                    },
                                    onAuthCancelled = {
                                        isGoogleSigningIn = false
                                    },
                                    onLaunchLegacyFallback = { intent ->
                                        legacyGoogleSignInLauncher.launch(intent)
                                    }
                                )
                            },
                            enabled = !isSigningIn && !isGoogleSigningIn,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("google_signin_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (isGoogleSigningIn) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                    color = MoonAskBluePrimary
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(MoonAskCyanAccent.copy(alpha = 0.2f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("G", fontWeight = FontWeight.Black, fontSize = 14.sp, color = MoonAskBluePrimary)
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Continue with Google", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = {
                                dismissFocusAndToolbar()
                                otpIsRegisterMode = false
                                selectedTab = 1
                            },
                            enabled = !isSigningIn && !isGoogleSigningIn,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("quick_phone_otp_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Continue with Phone Number (OTP)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }

            // =========================================================================
            // TAB 1: MOBILE NUMBER VERIFICATION WITH SMS OTP (SIGN IN OR REGISTER)
            // =========================================================================
            if (selectedTab == 1) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = if (otpIsRegisterMode) "Register with Mobile OTP" else "Mobile Number OTP Sign-In",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (otpIsRegisterMode) {
                                "Create your MoonAsk Store profile and verify your phone number via SMS code"
                            } else {
                                "Enter your mobile number to receive a 6-digit SMS verification code"
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    otpIsRegisterMode = false
                                    otpError = null
                                    otpErrorReason = null
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("otp_mode_signin_button"),
                                shape = RoundedCornerShape(10.dp),
                                colors = if (!otpIsRegisterMode) {
                                    ButtonDefaults.outlinedButtonColors(
                                        containerColor = MoonAskBluePrimary.copy(alpha = 0.14f),
                                        contentColor = MoonAskBluePrimary
                                    )
                                } else {
                                    ButtonDefaults.outlinedButtonColors()
                                }
                            ) {
                                Text("Sign In", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    otpIsRegisterMode = true
                                    otpError = null
                                    otpErrorReason = null
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("otp_mode_register_button"),
                                shape = RoundedCornerShape(10.dp),
                                colors = if (otpIsRegisterMode) {
                                    ButtonDefaults.outlinedButtonColors(
                                        containerColor = MoonAskEmerald.copy(alpha = 0.14f),
                                        contentColor = MoonAskEmerald
                                    )
                                } else {
                                    ButtonDefaults.outlinedButtonColors()
                                }
                            ) {
                                Text("Register New", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (otpIsRegisterMode) {
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedTextField(
                                value = otpFirstName,
                                onValueChange = {
                                    otpFirstName = it
                                    otpError = null
                                },
                                label = { Text("First Name *") },
                                placeholder = { Text("e.g. Sarah") },
                                leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("otp_first_name_input")
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = otpUsername,
                                onValueChange = {
                                    otpUsername = it.filter { ch -> ch.isLetterOrDigit() || ch == '_' }
                                    otpError = null
                                },
                                label = { Text("Username") },
                                placeholder = { Text("e.g. moon_coder") },
                                leadingIcon = { Icon(Icons.Default.AccountCircle, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("otp_username_input")
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = otpAgeText,
                                onValueChange = {
                                    otpAgeText = it.filter { ch -> ch.isDigit() }.take(3)
                                    otpError = null
                                },
                                label = { Text("Age (13+) *") },
                                placeholder = { Text("e.g. 21") },
                                leadingIcon = { Icon(Icons.Default.Cake, contentDescription = null) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("otp_age_input")
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MoonAskCyanAccent.copy(alpha = 0.08f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Mobile verification uses MoonAsk SMS OTP. Email & Password or Google Sign-In also remain available.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = countryCode,
                                onValueChange = { input ->
                                    val digits = input.filter { it.isDigit() }.take(4)
                                    countryCode = if (digits.isBlank()) "+" else "+$digits"
                                    if (otpCodeSentPhone != null) {
                                        otpCodeSentPhone = null
                                        otpInput = ""
                                        otpStatus = null
                                        PhoneAuthManager.resetSession()
                                    }
                                    otpError = null
                                    otpErrorReason = null
                                },
                                label = { Text("Code") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .width(86.dp)
                                    .testTag("otp_country_code_input")
                            )
                            OutlinedTextField(
                                value = phoneInput,
                                onValueChange = {
                                    phoneInput = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' }.take(16)
                                    if (otpCodeSentPhone != null) {
                                        otpCodeSentPhone = null
                                        otpInput = ""
                                        otpStatus = null
                                        PhoneAuthManager.resetSession()
                                    }
                                    otpError = null
                                    otpErrorReason = null
                                },
                                label = { Text("Mobile Number") },
                                placeholder = { Text("9876543210") },
                                leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("otp_phone_input")
                            )
                        }

                        if (otpStatus != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MoonAskEmerald.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(otpStatus!!, fontSize = 12.sp, color = MoonAskEmerald, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        if (otpError != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            AuthErrorBanner(message = otpError!!)
                            if (otpErrorReason == PhoneAuthManager.OtpErrorReason.PROVIDER_DISABLED ||
                                otpErrorReason == PhoneAuthManager.OtpErrorReason.RATE_LIMITED_OR_QUOTA ||
                                otpErrorReason == PhoneAuthManager.OtpErrorReason.MISSING_VERIFICATION
                            ) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            otpError = null
                                            otpErrorReason = null
                                            selectedTab = 0
                                        },
                                        modifier = Modifier.weight(1f).height(48.dp)
                                    ) {
                                        Text("Use Email / Google", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            otpError = null
                                            otpErrorReason = null
                                            selectedTab = 2
                                        },
                                        modifier = Modifier.weight(1f).height(48.dp)
                                    ) {
                                        Text("Sign Up with Email", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = {
                                dismissFocusAndToolbar()
                                otpError = null
                                otpErrorReason = null
                                otpStatus = null
                                if (otpIsRegisterMode) {
                                    if (otpFirstName.isBlank()) {
                                        otpError = "Please enter your First Name to register."
                                        return@Button
                                    }
                                    val parsedAge = otpAgeText.toIntOrNull() ?: 0
                                    if (parsedAge !in 13..120) {
                                        otpError = "Please enter a valid Age (13–120)."
                                        return@Button
                                    }
                                }
                                isSendingOtp = true
                                val isResend = otpCodeSentPhone != null
                                PhoneAuthManager.sendOtp(
                                    context = context,
                                    countryCode = countryCode,
                                    rawPhone = phoneInput,
                                    isResend = isResend
                                ) { res ->
                                    isSendingOtp = false
                                    when (res) {
                                        is PhoneAuthManager.OtpSendResult.CodeSent -> {
                                            otpCodeSentPhone = res.phoneE164
                                            otpResendSeconds = 60
                                            otpStatus = "6-digit SMS OTP sent to ${res.phoneE164}."
                                        }
                                        is PhoneAuthManager.OtpSendResult.InstantVerified -> {
                                            scope.launch {
                                                val parsedAge = otpAgeText.toIntOrNull() ?: 18
                                                val verifiedRes = repository.completePhoneOtpAuthentication(
                                                    uid = res.uid,
                                                    phoneE164 = res.phoneE164,
                                                    displayName = res.displayName,
                                                    firstName = if (otpIsRegisterMode) otpFirstName else "",
                                                    username = if (otpIsRegisterMode) otpUsername else "",
                                                    age = if (otpIsRegisterMode) parsedAge else 18
                                                )
                                                if (verifiedRes.isSuccess) {
                                                    val dest = repository.resolvePostLoginDestination(
                                                        verifiedRes.getOrNull(),
                                                        repository.isVerifiedSuperAdminActive()
                                                    )
                                                    Toast.makeText(context, "Mobile number verified!", Toast.LENGTH_SHORT).show()
                                                    if (dest == StoreRepository.PostLoginDestination.DEVELOPER_PORTAL) {
                                                        (onDeveloperLoginSuccess ?: onLoginSuccess).invoke()
                                                    } else {
                                                        onLoginSuccess()
                                                    }
                                                } else {
                                                    otpError = verifiedRes.exceptionOrNull()?.localizedMessage ?: "Verification failed."
                                                    otpErrorReason = PhoneAuthManager.OtpErrorReason.OTHER
                                                }
                                            }
                                        }
                                        is PhoneAuthManager.OtpSendResult.Error -> {
                                            otpError = res.message
                                            otpErrorReason = res.reason
                                        }
                                    }
                                }
                            },
                            enabled = !isSendingOtp && !isVerifyingOtp && (otpCodeSentPhone == null || otpResendSeconds == 0),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("otp_send_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            if (isSendingOtp) {
                                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            } else {
                                val btnLabel = when {
                                    otpCodeSentPhone == null -> "Send OTP via SMS"
                                    otpResendSeconds > 0 -> "Resend OTP in ${otpResendSeconds}s"
                                    else -> "Resend OTP"
                                }
                                Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(btnLabel, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (otpCodeSentPhone != null) {
                            Spacer(modifier = Modifier.height(16.dp))
                            HorizontalDivider()
                            Spacer(modifier = Modifier.height(14.dp))

                            OutlinedTextField(
                                value = otpInput,
                                onValueChange = {
                                    otpInput = it.filter { ch -> ch.isDigit() }.take(6)
                                    otpError = null
                                },
                                label = { Text("Enter 6-Digit SMS OTP") },
                                placeholder = { Text("123456") },
                                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("otp_code_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        otpCodeSentPhone = null
                                        otpInput = ""
                                        otpStatus = null
                                        otpError = null
                                        otpErrorReason = null
                                        otpResendSeconds = 0
                                        PhoneAuthManager.resetSession()
                                    },
                                    enabled = !isVerifyingOtp && !isSendingOtp,
                                    modifier = Modifier.testTag("otp_change_number_button")
                                ) {
                                    Text("Change Number", fontSize = 12.sp, color = MoonAskBluePrimary)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Button(
                                onClick = {
                                    dismissFocusAndToolbar()
                                    if (otpIsRegisterMode) {
                                        if (otpFirstName.isBlank()) {
                                            otpError = "Please enter your First Name to complete registration."
                                            return@Button
                                        }
                                        val ageCheck = otpAgeText.toIntOrNull() ?: 0
                                        if (ageCheck !in 13..120) {
                                            otpError = "Please enter a valid Age (13–120)."
                                            return@Button
                                        }
                                    }
                                    scope.launch {
                                        isVerifyingOtp = true
                                        otpError = null
                                        val verifyRes = PhoneAuthManager.verifyOtp(
                                            context = context,
                                            otpCode = otpInput
                                        )
                                        if (verifyRes.isSuccess) {
                                            val data = verifyRes.getOrThrow()
                                            val parsedAge = otpAgeText.toIntOrNull() ?: 18
                                            val loginRes = repository.completePhoneOtpAuthentication(
                                                uid = data.uid,
                                                phoneE164 = data.phoneE164,
                                                displayName = data.displayName,
                                                firstName = if (otpIsRegisterMode) otpFirstName else "",
                                                username = if (otpIsRegisterMode) otpUsername else "",
                                                age = if (otpIsRegisterMode) parsedAge else 18
                                            )
                                            isVerifyingOtp = false
                                            if (loginRes.isSuccess) {
                                                val dest = repository.resolvePostLoginDestination(
                                                    loginRes.getOrNull(),
                                                    repository.isVerifiedSuperAdminActive()
                                                )
                                                Toast.makeText(
                                                    context,
                                                    if (otpIsRegisterMode || data.isNewUser) "Phone verified! Account ready." else "Phone verified! Signed in.",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                if (dest == StoreRepository.PostLoginDestination.DEVELOPER_PORTAL) {
                                                    (onDeveloperLoginSuccess ?: onLoginSuccess).invoke()
                                                } else {
                                                    onLoginSuccess()
                                                }
                                            } else {
                                                otpError = loginRes.exceptionOrNull()?.localizedMessage ?: "Sign-in blocked."
                                            }
                                        } else {
                                            isVerifyingOtp = false
                                            otpError = verifyRes.exceptionOrNull()?.localizedMessage ?: "OTP verification failed."
                                        }
                                    }
                                },
                                enabled = !isVerifyingOtp && otpInput.length == 6,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("otp_verify_button"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald)
                            ) {
                                if (isVerifyingOtp) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                                } else {
                                    Text(
                                        if (otpIsRegisterMode) "Verify & Create Account" else "Verify & Sign In",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // TAB 2: CREATE ACCOUNT (EMAIL & PASSWORD REGISTRATION)
            // =========================================================================
            if (selectedTab == 2) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Create Your Account",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Register with a strong password (8+ chars with letters & numbers/symbols)",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        OutlinedTextField(
                            value = firstName,
                            onValueChange = {
                                firstName = it
                                signUpError = null
                            },
                            label = { Text("First Name") },
                            placeholder = { Text("e.g. Sarah") },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_first_name_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it.filter { char -> char.isLetterOrDigit() || char == '_' }
                                signUpError = null
                            },
                            label = { Text("Username") },
                            placeholder = { Text("e.g. moon_coder") },
                            leadingIcon = { Icon(Icons.Default.AccountCircle, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_username_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = mobileNumber,
                            onValueChange = {
                                mobileNumber = it
                                signUpError = null
                            },
                            label = { Text("Mobile Number (Optional)") },
                            placeholder = { Text("e.g. +919876543210") },
                            leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_mobile_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = ageText,
                            onValueChange = {
                                ageText = it.filter { char -> char.isDigit() }
                                signUpError = null
                            },
                            label = { Text("Age (13+)") },
                            placeholder = { Text("e.g. 21") },
                            leadingIcon = { Icon(Icons.Default.Cake, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_age_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = email,
                            onValueChange = {
                                email = it
                                signUpError = null
                            },
                            label = { Text("Email Address") },
                            placeholder = { Text("e.g. user@example.com") },
                            leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_email_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = signUpPassword,
                            onValueChange = {
                                signUpPassword = it
                                signUpError = null
                            },
                            label = { Text("Password (8+ chars, letters & numbers)") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    signUpPasswordVisible = !signUpPasswordVisible
                                }) {
                                    Icon(
                                        imageVector = if (signUpPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle password visibility"
                                    )
                                }
                            },
                            visualTransformation = if (signUpPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_password_input")
                        )

                        if (signUpPassword.isNotEmpty()) {
                            val strengthIssue = AuthSecurityManager.validateRegistrationPassword(signUpPassword)
                            Text(
                                text = strengthIssue ?: "Strong password format verified.",
                                fontSize = 11.sp,
                                color = if (strengthIssue == null) MoonAskEmerald else MoonAskRose,
                                modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                signUpError = null
                            },
                            label = { Text("Confirm Password") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    confirmPasswordVisible = !confirmPasswordVisible
                                }) {
                                    Icon(
                                        imageVector = if (confirmPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle confirm password visibility"
                                    )
                                }
                            },
                            visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_confirm_password_input")
                        )

                        if (signUpError != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            AuthErrorBanner(message = signUpError!!)
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = {
                                dismissFocusAndToolbar()
                                val parsedAge = ageText.toIntOrNull() ?: 0
                                scope.launch {
                                    isSigningUp = true
                                    signUpError = null
                                    val result = repository.registerUserAccount(
                                        firstName = firstName,
                                        username = if (username.isNotBlank()) username else firstName,
                                        mobileNumber = mobileNumber,
                                        age = parsedAge,
                                        email = email,
                                        password = signUpPassword,
                                        confirmPassword = confirmPassword
                                    )
                                    isSigningUp = false
                                    if (result.isSuccess) {
                                        val createdUser = result.getOrNull()
                                        Toast.makeText(
                                            context,
                                            "Account created! Welcome to MoonAsk, ${createdUser?.displayName}!",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        onLoginSuccess()
                                    } else {
                                        signUpError = result.exceptionOrNull()?.localizedMessage ?: "Registration failed."
                                    }
                                }
                            },
                            enabled = !isSigningUp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("signup_submit_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald)
                        ) {
                            if (isSigningUp) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Text("Create Account", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = {
                                dismissFocusAndToolbar()
                                isGoogleSigningIn = true
                                signUpError = null
                                val credentialManager = CredentialManager.create(context)
                                GoogleAuthManager.onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onAuthSuccess = handleGoogleAuthSuccess,
                                    onAuthError = { err ->
                                        isGoogleSigningIn = false
                                        signUpError = "Google Sign-In failed: $err"
                                    },
                                    onAuthCancelled = {
                                        isGoogleSigningIn = false
                                    },
                                    onLaunchLegacyFallback = { intent ->
                                        legacyGoogleSignInLauncher.launch(intent)
                                    }
                                )
                            },
                            enabled = !isSigningUp && !isGoogleSigningIn,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("signup_google_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Continue with Google", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedButton(
                            onClick = {
                                dismissFocusAndToolbar()
                                otpIsRegisterMode = true
                                selectedTab = 1
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("signup_switch_to_mobile_otp_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Or Register with Mobile Number (OTP)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Already have an account?", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = {
                                dismissFocusAndToolbar()
                                selectedTab = 0
                            }) {
                                Text("Sign In", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MoonAskBluePrimary)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            TextButton(
                onClick = {
                    dismissFocusAndToolbar()
                    repository.setGuestSession()
                    onLoginSuccess()
                },
                modifier = Modifier.testTag("explore_as_guest_button")
            ) {
                Text(
                    text = "Explore as Guest (Read-Only)",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showForgotPasswordDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isResetting) {
                    runCatching { focusManager.clearFocus(force = true) }
                    showForgotPasswordDialog = false
                }
            },
            title = { Text("Reset Password", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
            text = {
                Column {
                    Text(
                        text = "Enter your registered email address to request a password reset.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = resetEmail,
                        onValueChange = {
                            resetEmail = it
                            resetMessage = null
                        },
                        label = { Text("Email Address") },
                        placeholder = { Text("user@example.com") },
                        leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (resetMessage != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = resetMessage!!,
                            color = if (resetMessage!!.contains("sent", ignoreCase = true)) MoonAskEmerald else MoonAskRose,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        dismissFocusAndToolbar()
                        if (!AuthSecurityManager.isValidEmail(resetEmail)) {
                            resetMessage = "Please enter a valid email address."
                            return@Button
                        }
                        scope.launch {
                            isResetting = true
                            val result = repository.resetPassword(resetEmail)
                            isResetting = false
                            if (result.isSuccess) {
                                resetMessage = "Password reset instructions sent to your email."
                            } else {
                                resetMessage = result.exceptionOrNull()?.localizedMessage ?: "Failed to send reset link."
                            }
                        }
                    },
                    enabled = !isResetting,
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    if (isResetting) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Text("Send Reset Link")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        dismissFocusAndToolbar()
                        showForgotPasswordDialog = false
                    },
                    enabled = !isResetting
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun AuthErrorBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MoonAskRose.copy(alpha = 0.12f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (message.contains("Locked", ignoreCase = true)) Icons.Default.Warning else Icons.Default.Info,
                contentDescription = null,
                tint = MoonAskRose,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                color = MoonAskRose,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
