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
    FORGOT_PASSWORD,
    RESET_PASSWORD,
}

data class PendingVerification(
    val email: String,
    val purpose: OtpType,
    /** Kept transiently in memory only so verification can finish with an automatic sign-in. */
    val password: String? = null,
    val name: String? = null,
)

data class PendingPasswordReset(
    val email: String,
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
    val pendingPasswordReset: PendingPasswordReset? = null,
    val cooldownSeconds: Int = 0,
    /** Prefills the email field after a password reset or when moving to recovery. */
    val suggestedEmail: String? = null,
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
            _uiState.update {
                it.copy(
                    initialized = true,
                    configured = false,
                    screen = AuthScreen.SIGN_IN,
                    errorMessage = "Account sign-in isn't configured in this build.",
                )
            }
        } else {
            val cachedUser = repository.cachedUser()
            if (cachedUser != null && repository.hasStoredSession()) {
                // Show the cached account immediately so offline launches keep working,
                // then validate/refresh the session with GET /get-session.
                _uiState.update { it.copy(user = cachedUser, initialized = true) }
                refreshStoredSession()
            } else {
                // No saved account yet: require sign-in as the first page on launch.
                _uiState.update {
                    it.copy(initialized = true, screen = AuthScreen.SIGN_IN)
                }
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
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = null,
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
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = null,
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
                pendingPasswordReset = null,
                cooldownSeconds = 0,
            )
        }
    }

    fun showForgotPassword(email: String) {
        if (_uiState.value.isBusy) return
        cancelCooldown()
        authJob?.cancel()
        authJob = null
        val suggested = email.trim().takeIf { it.isNotEmpty() }
        _uiState.update { state ->
            state.copy(
                screen = AuthScreen.FORGOT_PASSWORD,
                isBusy = false,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = suggested,
            )
        }
    }

    fun backToSignIn() {
        cancelCooldown()
        authJob?.cancel()
        authJob = null
        val suggested = _uiState.value.pendingVerification?.email
            ?: _uiState.value.pendingPasswordReset?.email
            ?: _uiState.value.suggestedEmail
        _uiState.update { state ->
            state.copy(
                screen = AuthScreen.SIGN_IN,
                isBusy = false,
                errorMessage = null,
                infoMessage = null,
                pendingVerification = null,
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = suggested,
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
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = null,
            )
        }
    }

    fun handleBack() {
        when (_uiState.value.screen) {
            AuthScreen.ACCOUNT -> Unit
            AuthScreen.SIGN_IN,
            AuthScreen.SIGN_UP,
            AuthScreen.VERIFY_EMAIL -> backToAccount()
            AuthScreen.VERIFY_SIGN_IN_OTP -> backToSignIn()
            AuthScreen.FORGOT_PASSWORD,
            AuthScreen.RESET_PASSWORD -> backToSignIn()
        }
    }

    fun clearError() {
        if (_uiState.value.errorMessage != null || _uiState.value.infoMessage != null) {
            _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
        }
    }

    fun signUp(
        name: String,
        email: String,
        password: String,
        confirmPassword: String,
    ) {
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
            confirmPassword.isEmpty() -> "Please confirm your password."
            password != confirmPassword -> "Passwords don't match."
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
                        pendingPasswordReset = null,
                        cooldownSeconds = 0,
                        suggestedEmail = normalizedEmail,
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
            val passwordResult = repository.verifyPasswordForSignInCode(
                email = normalizedEmail,
                password = password,
            )
            if (passwordResult.isFailure) {
                val error = passwordResult.exceptionOrNull()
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
                return@launch
            }

            // The password is valid. Require the emailed code before keeping a
            // session, matching the sign-up verification flow.
            val sendResult = repository.sendVerificationOtp(
                email = normalizedEmail,
                type = OtpType.SIGN_IN,
            )
            if (sendResult.isSuccess) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        screen = AuthScreen.VERIFY_SIGN_IN_OTP,
                        errorMessage = null,
                        infoMessage = "Password confirmed. We sent a 6-digit sign-in code to " +
                            normalizedEmail + ".",
                        pendingVerification = PendingVerification(
                            email = normalizedEmail,
                            purpose = OtpType.SIGN_IN,
                        ),
                        pendingPasswordReset = null,
                        cooldownSeconds = 60,
                        suggestedEmail = normalizedEmail,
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

    fun requestPasswordReset(email: String) {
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
            val result = repository.requestPasswordResetOtp(normalizedEmail)
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        screen = AuthScreen.RESET_PASSWORD,
                        errorMessage = null,
                        infoMessage = "If an account exists for $normalizedEmail, we sent a " +
                            "6-digit reset code.",
                        pendingVerification = null,
                        pendingPasswordReset = PendingPasswordReset(normalizedEmail),
                        cooldownSeconds = 60,
                        suggestedEmail = normalizedEmail,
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

    fun resendPasswordResetOtp() {
        val state = _uiState.value
        if (state.isBusy || state.cooldownSeconds > 0) return
        val pending = state.pendingPasswordReset ?: return
        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            val result = repository.requestPasswordResetOtp(pending.email)
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = null,
                        infoMessage = "If an account exists for ${pending.email}, we sent a new " +
                            "6-digit reset code.",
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

    fun resetPassword(otp: String, newPassword: String, confirmPassword: String) {
        val state = _uiState.value
        if (state.isBusy) return
        val pending = state.pendingPasswordReset
        if (pending == null) {
            _uiState.update {
                it.copy(
                    screen = AuthScreen.FORGOT_PASSWORD,
                    isBusy = false,
                    errorMessage = "Enter your email to start a new password reset.",
                    infoMessage = null,
                    cooldownSeconds = 0,
                )
            }
            return
        }
        val trimmedCode = otp.trim()
        val validation = when {
            trimmedCode.length != 6 || !trimmedCode.all { it.isDigit() } ->
                "Enter the 6-digit code from your email."
            newPassword.length < 8 -> "Password must be at least 8 characters long."
            newPassword != confirmPassword -> "Passwords don't match."
            else -> null
        }
        if (validation != null) {
            _uiState.update { it.copy(errorMessage = validation, infoMessage = null) }
            return
        }

        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }
        authJob = viewModelScope.launch {
            val result = repository.resetPasswordWithOtp(
                email = pending.email,
                otp = trimmedCode,
                newPassword = newPassword,
            )
            if (result.isSuccess) {
                cancelCooldown()
                _uiState.update {
                    it.copy(
                        screen = AuthScreen.SIGN_IN,
                        isBusy = false,
                        errorMessage = null,
                        infoMessage = "Password updated. Sign in with your new password.",
                        pendingVerification = null,
                        pendingPasswordReset = null,
                        cooldownSeconds = 0,
                        suggestedEmail = pending.email,
                    )
                }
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
                        pendingPasswordReset = null,
                        cooldownSeconds = 60,
                        suggestedEmail = normalizedEmail,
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
                        pendingPasswordReset = null,
                        cooldownSeconds = 0,
                        suggestedEmail = pending.email,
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
                        pendingPasswordReset = null,
                        cooldownSeconds = 0,
                        suggestedEmail = pending.email,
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
                screen = AuthScreen.SIGN_IN,
                isBusy = false,
                errorMessage = null,
                infoMessage = "You're signed out. Sign in to continue.",
                pendingVerification = null,
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = null,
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
                pendingPasswordReset = null,
                cooldownSeconds = 0,
                suggestedEmail = null,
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
                    if (state.pendingVerification == null &&
                        state.pendingPasswordReset == null
                    ) {
                        state
                    } else {
                        state.copy(cooldownSeconds = remaining)
                    }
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
