package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.AdminAuthProvider
import com.example.data.auth.AdminAuthState
import com.example.data.auth.AdminVerificationStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Coordinates single-run Super Admin verification per account UID so navigating or switching tabs
 * does not re-trigger verification loops or flicker between Loading and 403 states.
 */
class AdminAuthViewModel(
    private val verifyBlock: suspend (Boolean) -> AdminAuthState
) : ViewModel() {

    constructor(context: Context) : this({ _ ->
        AdminAuthProvider(context.applicationContext ?: context).verifyBackendAdminClaims("access_admin_dashboard")
    })

    companion object {
        const val VERIFICATION_TIMEOUT_MS = 10_000L
    }

    private val _uiState = MutableStateFlow<AdminAuthState>(AdminAuthState.Loading.Default)
    val uiState: StateFlow<AdminAuthState> = _uiState.asStateFlow()

    private var lastVerifiedUid: String? = null
    private var hasSettledForUid: Boolean = false
    private var inFlightJob: Job? = null

    fun verifyOnce(uid: String?, forceRetry: Boolean = false) {
        val cleanUid = uid?.trim().orEmpty()
        if (!forceRetry && hasSettledForUid && lastVerifiedUid == cleanUid && _uiState.value !is AdminAuthState.Loading) {
            return
        }
        if (!forceRetry && inFlightJob?.isActive == true && lastVerifiedUid == cleanUid) {
            return
        }
        inFlightJob?.cancel()
        lastVerifiedUid = cleanUid
        hasSettledForUid = false
        _uiState.value = AdminAuthState.Loading(AdminVerificationStep.CHECKING_AUTH)

        inFlightJob = viewModelScope.launch {
            val nextState = try {
                withTimeout(VERIFICATION_TIMEOUT_MS) {
                    verifyBlock(false)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AdminAuthState.Error(
                    message = if (t is kotlinx.coroutines.TimeoutCancellationException) {
                        "Admin verification timed out after 10 seconds. Check your connection and tap Retry."
                    } else {
                        t.localizedMessage ?: "Admin verification failed (${t.javaClass.simpleName})."
                    },
                    errorCode = if (t is kotlinx.coroutines.TimeoutCancellationException) "DEADLINE_EXCEEDED" else t.javaClass.simpleName,
                    statusStep = AdminVerificationStep.FAILED
                )
            }
            hasSettledForUid = true
            _uiState.value = nextState
        }
    }

    fun retryVerification(uid: String?) {
        verifyOnce(uid = uid, forceRetry = true)
    }

    fun applyDirectState(uid: String?, state: AdminAuthState) {
        inFlightJob?.cancel()
        lastVerifiedUid = uid?.trim().orEmpty()
        hasSettledForUid = state !is AdminAuthState.Loading
        _uiState.value = state
    }

    fun invalidate() {
        inFlightJob?.cancel()
        lastVerifiedUid = null
        hasSettledForUid = false
        _uiState.value = AdminAuthState.Loading.Default
    }
}
