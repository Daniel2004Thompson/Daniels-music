package com.daniel.danielsmusic.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daniel.danielsmusic.data.auth.AuthException
import com.daniel.danielsmusic.data.auth.AuthUser
import com.daniel.danielsmusic.data.auth.NeonAuthRepository
import com.daniel.danielsmusic.data.auth.OtpType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

enum class AuthScreen {
    ACCOUNT,
    SIGN_IN,
    SIGN_UP,
    VERIFY_EMAIL,
    VERIFY_SIGN_IN_OTP,
}

data class PendingVerification(
    val email: String,
    val purpose: OtpType,
    /** Kept transiently in memory only so verification can finish with an automatic sign-in. */
    val password: String? = null,
    val name: String? = null,
)

data class AuthUiState(
    val initialized: Boolean = false,
    val configured: Boolean = true,
    val user: AuthUser? = null,
    val screen: AuthScreen = AuthScreen.ACCOUNT,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val pendingVerification: PendingVerification? = null,
    val cooldownSeconds: Int = 0,
    /** Incremented only on a fresh sign-in, so app-start session restore does not re-push. */
    val sessionGeneration: Int = 0,
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = NeonAuthRepository.getInstance(application.applicationContext)
    private val _uiState = MutableStateFlow(
        AuthUiState(
            initialized = false,
            configured = repository.isConfigured,
        ),
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var cooldownJob: Job? = null
    private var authJob: Job? = null
    private var sessionRefreshJob: Job? = null

    init {
        if (!repository.isConfigured) {
            _uiState.update { it.copy(initialized = true, configured = false) }
        } else {
            val cachedUser = repository.cachedUser()
            if (cachedUser != null && repository.hasStoredSession()) {
                // Show the cached account immediately so offline launches keep working,
                // then validate/refresh the session with GET /get-session.
                _uiState.update { it.copy(user = cachedUser, initialized = true) }
                refreshStoredSession()
            } else {
                _uiState.update { it.copy(initialized = true) }
            }
        }
    }

    private fun refreshStoredSession() {
        val cachedUserId = _uiState.value.user?.id
        sessionRefreshJob?.cancel()
        sessionRefreshJob = viewModelScope.launch {
            val result = repository.restoreSession()
            if (!isActive) return@launch
            result.onSuccess { restoredUser ->
                _uiState.update { state ->
                    when {
                        restoredUser == null && state.user?.id == cachedUserId ->
                            state.copy(user = null, initialized = true)
                        restoredUser != null && state.user?.id == restoredUser.id ->
                            state.copy(initialized = true, user = restoredUser)
                        // A sign-out or different sign-in happened while /get-session was in flight.
                        else -> state.copy(initialized = true)
                    }
                }
            }.onFailure { error ->
                // Keep a cached signed-in account during temporary network failures;
                // the rest of the app continues to work offline.
                val authError = error as? AuthException
                if (authError != null && !authError.isNetwork &&
                    authError.httpStatus == 401
                ) {
                    _uiState.update { state -> state.copy(user = null, initialized = true) }
                } else {
                    _uiState.update { state -> state.copy(initialized = true) }
                }
            }
        }
    }

    fun openAccount() {
        cancelCooldown()
        authJob?.cancel()
        authJob = null
        _uiState.update { state ->
            state.copy(
                screen = AuthScreen.ACCOUNT,
                isBusy = false,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                cooldownSeconds = 0,
            )
        }
    }

    fun showSignUp() {
        if (_uiState.value.isBusy) return
        cancelCooldown()
        _uiState.update { state ->
            state.copy(
                screen = AuthScreen.SIGN_UP,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                cooldownSeconds = 0,
            )
        }
    }

    fun showSignIn() {
        if (_uiState.value.isBusy) return
        cancelCooldown()
        _uiState.update { state ->
            state.copy(
                screen = AuthScreen.SIGN_IN,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                cooldownSeconds = 0,
            )
        }
    }

    fun backToAccount() {
        cancelCooldown()
        authJob?.cancel()
        authJob = null
        _uiState.update { state ->
            state.copy(
                screen = AuthScreen.ACCOUNT,
                isBusy = false,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                cooldownSeconds = 0,
            )
        }
    }

    fun clearError() {
        if (_uiState.value.errorMessage != null || _uiState.value.infoMessage != null) {
            _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
        }
    }

    fun signUp(name: String, email: String, password: String) {
        val state = _uiState.value
        if (state.isBusy) return
        if (!state.configured) {
            _uiState.update {
                it.copy(errorMessage = "Account sign-in isn't configured in this build.")
            }
            return
        }
        val trimmedName = name.trim()
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        val validation = when {
            trimmedName.isEmpty() -> "Please enter your name."
            validateEmail(normalizedEmail) != null -> validateEmail(normalizedEmail)
            password.length < 8 -> "Password must be at least 8 characters long."
            else -> null
        }
        if (validation != null) {
            _uiState.update { it.copy(errorMessage = validation, infoMessage = null) }
            return
        }

        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            val result = repository.signUp(trimmedName, normalizedEmail, password)
            val outcome = result.getOrNull()
            if (outcome == null) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = errorMessageFor(result.exceptionOrNull()),
                    )
                }
                return@launch
            }
            if (outcome.signedIn) {
                handleSignedIn(outcome.user)
                return@launch
            }
            if (outcome.user.emailVerified) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        screen = AuthScreen.SIGN_IN,
                        errorMessage = null,
                        infoMessage = "Email verified. Please sign in to continue.",
                        pendingVerification = null,
                        cooldownSeconds = 0,
                    )
                }
                return@launch
            }
            // Managed Better Auth sends the verification code as part of sign-up.
            // Calling send-verification-otp here too would send a second email and
            // invalidate the first code.
            val pending = PendingVerification(
                email = normalizedEmail,
                purpose = OtpType.EMAIL_VERIFICATION,
                password = password,
                name = trimmedName,
            )
            _uiState.update {
                it.copy(
                    isBusy = false,
                    screen = AuthScreen.VERIFY_EMAIL,
                    errorMessage = null,
                    infoMessage = "We sent a 6-digit verification code to $normalizedEmail.",
                    pendingVerification = pending,
                    cooldownSeconds = 60,
                )
            }
            startCooldown(60)
        }
    }

    fun signIn(email: String, password: String) {
        val state = _uiState.value
        if (state.isBusy) return
        if (!state.configured) {
            _uiState.update {
                it.copy(errorMessage = "Account sign-in isn't configured in this build.")
            }
            return
        }
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        val validation = when {
            validateEmail(normalizedEmail) != null -> validateEmail(normalizedEmail)
            password.isEmpty() -> "Please enter your password."
            password.length < 8 -> "Password must be at least 8 characters long."
            else -> null
        }
        if (validation != null) {
            _uiState.update { it.copy(errorMessage = validation, infoMessage = null) }
            return
        }

        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            val result = repository.signInWithPassword(normalizedEmail, password)
            val user = result.getOrNull()
            if (user != null) {
                handleSignedIn(user)
                return@launch
            }
            val error = result.exceptionOrNull()
            if (error is AuthException &&
                (
                    error.code == "EMAIL_NOT_VERIFIED" ||
                        error.message.contains("verify your email", ignoreCase = true)
                    )
            ) {
                openVerificationAfterPasswordSignIn(normalizedEmail, password)
                return@launch
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    errorMessage = errorMessageFor(error),
                )
            }
        }
    }

    private suspend fun openVerificationAfterPasswordSignIn(
        email: String,
        password: String,
    ) {
        _uiState.update {
            it.copy(
                isBusy = true,
                screen = AuthScreen.VERIFY_EMAIL,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = PendingVerification(
                    email = email,
                    purpose = OtpType.EMAIL_VERIFICATION,
                    password = password,
                ),
                cooldownSeconds = 0,
            )
        }
        val sendResult = repository.sendVerificationOtp(email, OtpType.EMAIL_VERIFICATION)
        if (sendResult.isSuccess) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    infoMessage = "We sent a new 6-digit verification code to $email.",
                    cooldownSeconds = 60,
                )
            }
            startCooldown(60)
        } else {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    errorMessage = errorMessageFor(sendResult.exceptionOrNull()),
                )
            }
        }
    }

    fun requestEmailSignInCode(email: String) {
        val state = _uiState.value
        if (state.isBusy) return
        if (!state.configured) {
            _uiState.update {
                it.copy(errorMessage = "Account sign-in isn't configured in this build.")
            }
            return
        }
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        val validation = validateEmail(normalizedEmail)
        if (validation != null) {
            _uiState.update { it.copy(errorMessage = validation, infoMessage = null) }
            return
        }

        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            val result = repository.sendVerificationOtp(
                email = normalizedEmail,
                type = OtpType.SIGN_IN,
            )
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        screen = AuthScreen.VERIFY_SIGN_IN_OTP,
                        errorMessage = null,
                        infoMessage = "We sent a 6-digit sign-in code to $normalizedEmail.",
                        pendingVerification = PendingVerification(
                            email = normalizedEmail,
                            purpose = OtpType.SIGN_IN,
                        ),
                        cooldownSeconds = 60,
                    )
                }
                startCooldown(60)
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = errorMessageFor(result.exceptionOrNull()),
                    )
                }
            }
        }
    }

    fun verifyOtp(otp: String) {
        val state = _uiState.value
        if (state.isBusy) return
        val pending = state.pendingVerification ?: return
        val trimmedCode = otp.trim()
        if (trimmedCode.length != 6 || !trimmedCode.all { it.isDigit() }) {
            _uiState.update {
                it.copy(
                    errorMessage = "Enter the 6-digit code from your email.",
                    infoMessage = null,
                )
            }
            return
        }

        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            if (pending.purpose == OtpType.SIGN_IN) {
                val name = pending.name?.takeIf { it.isNotBlank() }
                    ?: pending.email.substringBefore('@').takeIf { it.isNotBlank() }
                val result = repository.signInWithEmailOtp(
                    email = pending.email,
                    otp = trimmedCode,
                    name = name,
                )
                val user = result.getOrNull()
                if (user != null) {
                    handleSignedIn(user)
                } else {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = errorMessageFor(result.exceptionOrNull()),
                        )
                    }
                }
                return@launch
            }

            val verifyResult = repository.verifyEmailOtp(pending.email, trimmedCode)
            val verified = verifyResult.getOrNull()
            if (verified == null) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = errorMessageFor(verifyResult.exceptionOrNull()),
                    )
                }
                return@launch
            }
            if (verified.signedIn) {
                handleSignedIn(verified.user)
                return@launch
            }

            val transientPassword = pending.password
            if (transientPassword != null) {
                val signInResult = repository.signInWithPassword(
                    email = pending.email,
                    password = transientPassword,
                )
                val user = signInResult.getOrNull()
                if (user != null) {
                    handleSignedIn(user)
                    return@launch
                }
                val error = signInResult.exceptionOrNull()
                cancelCooldown()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        screen = AuthScreen.SIGN_IN,
                        pendingVerification = null,
                        cooldownSeconds = 0,
                        infoMessage = "Email verified. Please sign in to continue.",
                        errorMessage = if (error is AuthException && error.isNetwork) {
                            error.message
                        } else {
                            null
                        },
                    )
                }
            } else {
                cancelCooldown()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        screen = AuthScreen.SIGN_IN,
                        pendingVerification = null,
                        cooldownSeconds = 0,
                        errorMessage = null,
                        infoMessage = "Email verified. Please sign in to continue.",
                    )
                }
            }
        }
    }

    fun resendOtp() {
        val state = _uiState.value
        if (state.isBusy || state.cooldownSeconds > 0) return
        val pending = state.pendingVerification ?: return
        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            val result = repository.sendVerificationOtp(
                email = pending.email,
                type = pending.purpose,
            )
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = null,
                        infoMessage = "We sent a new 6-digit code to ${pending.email}.",
                        cooldownSeconds = 60,
                    )
                }
                startCooldown(60)
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = errorMessageFor(result.exceptionOrNull()),
                    )
                }
            }
        }
    }

    fun signOut() {
        cancelCooldown()
        sessionRefreshJob?.cancel()
        sessionRefreshJob = null
        authJob?.cancel()
        authJob = null
        val detachedSession = repository.detachLocalSession()
        _uiState.update {
            it.copy(
                user = null,
                screen = AuthScreen.ACCOUNT,
                isBusy = false,
                errorMessage = null,
                infoMessage = "You're signed out. Your local library is still available.",
                pendingVerification = null,
                cooldownSeconds = 0,
            )
        }
        if (detachedSession != null) {
            viewModelScope.launch {
                repository.revokeDetachedSession(detachedSession)
            }
        }
    }

    private fun handleSignedIn(user: AuthUser) {
        cancelCooldown()
        sessionRefreshJob?.cancel()
        sessionRefreshJob = null
        _uiState.update { state ->
            state.copy(
                user = user,
                screen = AuthScreen.ACCOUNT,
                isBusy = false,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                cooldownSeconds = 0,
                sessionGeneration = state.sessionGeneration + 1,
            )
        }
    }

    private fun startCooldown(seconds: Int) {
        cooldownJob?.cancel()
        _uiState.update { it.copy(cooldownSeconds = seconds) }
        cooldownJob = viewModelScope.launch {
            var remaining = seconds
            while (remaining > 0 && isActive) {
                delay(1_000L)
                remaining -= 1
                _uiState.update { state ->
                    if (state.pendingVerification == null) state
                    else state.copy(cooldownSeconds = remaining)
                }
            }
        }
    }

    private fun cancelCooldown() {
        cooldownJob?.cancel()
        cooldownJob = null
    }

    private fun validateEmail(email: String): String? {
        if (email.isBlank()) return "Please enter your email address."
        val valid = EMAIL_PATTERN.matches(email)
        return if (valid) null else "Please enter a valid email address."
    }

    private fun errorMessageFor(error: Throwable?): String {
        val authError = error as? AuthException
        if (authError != null) return authError.message
        return error?.message?.takeIf { it.isNotBlank() }
            ?: "Something went wrong. Please try again."
    }

    override fun onCleared() {
        cooldownJob?.cancel()
        authJob?.cancel()
        sessionRefreshJob?.cancel()
        super.onCleared()
    }

    private companion object {
        val EMAIL_PATTERN = Regex(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$",
        )
    }
}
