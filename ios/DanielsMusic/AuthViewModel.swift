import Combine
import Foundation

enum AuthScreen {
    case account
    case signIn
    case signUp
    case verifyEmail
    case verifySignInOtp
    case forgotPassword
    case resetPassword
}

struct PendingVerification: Equatable {
    let email: String
    let purpose: OtpType
    /// Kept transiently in memory only so verification can finish with sign-in.
    let password: String?
    let name: String?
}

struct PendingPasswordReset: Equatable {
    let email: String
}

struct AuthUiState {
    var initialized: Bool = false
    var configured: Bool = true
    var user: AuthUser? = nil
    var screen: AuthScreen = .account
    var isBusy: Bool = false
    var errorMessage: String? = nil
    var infoMessage: String? = nil
    var pendingVerification: PendingVerification? = nil
    var pendingPasswordReset: PendingPasswordReset? = nil
    var cooldownSeconds: Int = 0
    /// Prefills the email field after a password reset or when moving to recovery.
    var suggestedEmail: String? = nil
    /// Incremented only on a fresh sign-in, so app-start restore does not re-push.
    var sessionGeneration: Int = 0
}

@MainActor
final class AuthViewModel: ObservableObject {
    @Published private(set) var state: AuthUiState
    @Published private(set) var syncState: CloudSyncState

    let repository: NeonAuthRepository
    let syncManager: CloudSyncManager

    private var cooldownTask: Task<Void, Never>?
    private var authTask: Task<Void, Never>?
    private var sessionRefreshTask: Task<Void, Never>?
    private var cancellables = Set<AnyCancellable>()

    init(bridge: CloudSyncBridge) {
        let repository = NeonAuthRepository()
        let syncManager = CloudSyncManager(authRepository: repository, bridge: bridge)
        self.repository = repository
        self.syncManager = syncManager
        self.syncState = syncManager.state

        let configured = repository.isConfigured
        var initial = AuthUiState(
            initialized: true,
            configured: configured,
            screen: .signIn
        )
        var cachedUser: AuthUser? = nil
        if !configured {
            initial.errorMessage = "Account sign-in isn't configured in this build."
        } else if repository.hasStoredSession(), let cached = repository.cachedUser() {
            initial.user = cached
            initial.screen = .account
            cachedUser = cached
        }
        self.state = initial

        syncManager.$state
            .receive(on: RunLoop.main)
            .sink { [weak self] newState in
                self?.syncState = newState
            }
            .store(in: &cancellables)

        if let cachedUser = cachedUser {
            syncManager.bindUser(cachedUser, freshSignIn: false)
            refreshStoredSession()
        }
    }

    // MARK: - Session restore

    private func refreshStoredSession() {
        let cachedUserId = state.user?.id
        sessionRefreshTask?.cancel()
        sessionRefreshTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                let restoredUser = try await self.repository.restoreSession()
                if Task.isCancelled { return }
                if let restoredUser = restoredUser {
                    if self.state.user?.id == restoredUser.id {
                        self.state.user = restoredUser
                    }
                    self.state.initialized = true
                } else {
                    if self.state.user?.id == cachedUserId {
                        self.state.user = nil
                        self.state.screen = .signIn
                        self.state.initialized = true
                        self.syncManager.bindUser(nil, freshSignIn: false)
                    } else {
                        self.state.initialized = true
                    }
                }
            } catch is CancellationError {
                return
            } catch {
                // Keep a cached signed-in account during temporary network
                // failures; the rest of the app continues to work offline.
                if let authError = error as? AuthException,
                   !authError.isNetwork,
                   authError.httpStatus == 401,
                   self.state.user?.id == cachedUserId {
                    self.state.user = nil
                    self.state.screen = .signIn
                    self.syncManager.bindUser(nil, freshSignIn: false)
                }
                self.state.initialized = true
            }
        }
    }

    // MARK: - Navigation

    func openAccount() {
        cancelCooldown()
        cancelAuthTask()
        state.screen = .account
        state.isBusy = false
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = nil
    }

    func showSignUp() {
        if state.isBusy { return }
        cancelCooldown()
        state.screen = .signUp
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = nil
    }

    func showSignIn() {
        if state.isBusy { return }
        cancelCooldown()
        state.screen = .signIn
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
    }

    func showForgotPassword(email: String = "") {
        if state.isBusy { return }
        cancelCooldown()
        cancelAuthTask()
        let trimmed = email.trimmingCharacters(in: .whitespacesAndNewlines)
        state.screen = .forgotPassword
        state.isBusy = false
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = trimmed.isEmpty ? nil : trimmed
    }

    func backToSignIn() {
        cancelCooldown()
        cancelAuthTask()
        let suggested = state.pendingVerification?.email
            ?? state.pendingPasswordReset?.email
            ?? state.suggestedEmail
        state.screen = .signIn
        state.isBusy = false
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = suggested
    }

    func backToAccount() {
        cancelCooldown()
        cancelAuthTask()
        state.screen = .account
        state.isBusy = false
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = nil
    }

    func clearError() {
        if state.errorMessage != nil {
            state.errorMessage = nil
        }
    }

    // MARK: - Sign up

    func signUp(name: String, email: String, password: String, confirmPassword: String) {
        if state.isBusy { return }
        if !state.configured {
            state.errorMessage = "Account sign-in isn't configured in this build."
            return
        }
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedEmail = normalizeEmail(email)
        let validation: String?
        if trimmedName.isEmpty {
            validation = "Please enter your name."
        } else if let emailError = validateEmail(normalizedEmail) {
            validation = emailError
        } else if password.count < 8 {
            validation = "Password must be at least 8 characters long."
        } else if confirmPassword.isEmpty {
            validation = "Please confirm your password."
        } else if password != confirmPassword {
            validation = "Passwords don't match."
        } else {
            validation = nil
        }
        if let validation = validation {
            state.errorMessage = validation
            state.infoMessage = nil
            return
        }

        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                let outcome = try await self.repository.signUp(
                    name: trimmedName,
                    email: normalizedEmail,
                    password: password
                )
                if Task.isCancelled { return }
                if outcome.signedIn {
                    self.handleSignedIn(outcome.user)
                    return
                }
                if outcome.user.emailVerified {
                    self.state.isBusy = false
                    self.state.screen = .signIn
                    self.state.errorMessage = nil
                    self.state.infoMessage = "Email verified. Please sign in to continue."
                    self.state.pendingVerification = nil
                    self.state.pendingPasswordReset = nil
                    self.state.cooldownSeconds = 0
                    self.state.suggestedEmail = normalizedEmail
                    return
                }
                // Managed Better Auth sends the verification code as part of
                // sign-up; calling send-verification-otp here would send a second
                // email and invalidate the first code.
                self.state.isBusy = false
                self.state.screen = .verifyEmail
                self.state.errorMessage = nil
                self.state.infoMessage = "We sent a 6-digit verification code to \(normalizedEmail)."
                self.state.pendingVerification = PendingVerification(
                    email: normalizedEmail,
                    purpose: .emailVerification,
                    password: password,
                    name: trimmedName
                )
                self.state.pendingPasswordReset = nil
                self.state.cooldownSeconds = 60
                self.startCooldown(60)
            } catch {
                self.handleFailure(error)
            }
        }
    }

    // MARK: - Sign in

    func signIn(email: String, password: String) {
        if state.isBusy { return }
        if !state.configured {
            state.errorMessage = "Account sign-in isn't configured in this build."
            return
        }
        let normalizedEmail = normalizeEmail(email)
        let validation: String?
        if let emailError = validateEmail(normalizedEmail) {
            validation = emailError
        } else if password.isEmpty {
            validation = "Please enter your password."
        } else if password.count < 8 {
            validation = "Password must be at least 8 characters long."
        } else {
            validation = nil
        }
        if let validation = validation {
            state.errorMessage = validation
            state.infoMessage = nil
            return
        }

        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                _ = try await self.repository.verifyPasswordForSignInCode(
                    email: normalizedEmail,
                    password: password
                )
            } catch is CancellationError {
                return
            } catch let error as AuthException {
                if error.code == "EMAIL_NOT_VERIFIED" ||
                    error.message.localizedCaseInsensitiveContains("verify your email") {
                    await self.openVerificationAfterPasswordSignIn(
                        email: normalizedEmail,
                        password: password
                    )
                } else {
                    self.handleFailure(error)
                }
                return
            } catch {
                self.handleFailure(error)
                return
            }

            if Task.isCancelled { return }
            do {
                try await self.repository.sendVerificationOtp(
                    email: normalizedEmail,
                    type: .signIn
                )
                if Task.isCancelled { return }
                self.state.isBusy = false
                self.state.screen = .verifySignInOtp
                self.state.errorMessage = nil
                self.state.infoMessage = "Password confirmed. We sent a 6-digit sign-in code to \(normalizedEmail)."
                self.state.pendingVerification = PendingVerification(
                    email: normalizedEmail,
                    purpose: .signIn,
                    password: nil,
                    name: nil
                )
                self.state.pendingPasswordReset = nil
                self.state.cooldownSeconds = 60
                self.state.suggestedEmail = normalizedEmail
                self.startCooldown(60)
            } catch {
                self.handleFailure(error)
            }
        }
    }

    private func openVerificationAfterPasswordSignIn(email: String, password: String) async {
        state.isBusy = true
        state.screen = .verifyEmail
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = PendingVerification(
            email: email,
            purpose: .emailVerification,
            password: password,
            name: nil
        )
        state.cooldownSeconds = 0
        do {
            try await repository.sendVerificationOtp(email: email, type: .emailVerification)
            if Task.isCancelled { return }
            state.isBusy = false
            state.infoMessage = "We sent a new 6-digit verification code to \(email)."
            state.cooldownSeconds = 60
            startCooldown(60)
        } catch {
            if error is CancellationError { return }
            handleFailure(error)
        }
    }

    // MARK: - Password reset

    func requestPasswordReset(email: String) {
        if state.isBusy { return }
        if !state.configured {
            state.errorMessage = "Account sign-in isn't configured in this build."
            return
        }
        let normalizedEmail = normalizeEmail(email)
        if let validation = validateEmail(normalizedEmail) {
            state.errorMessage = validation
            state.infoMessage = nil
            return
        }
        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                try await self.repository.requestPasswordResetOtp(email: normalizedEmail)
                if Task.isCancelled { return }
                self.state.isBusy = false
                self.state.screen = .resetPassword
                self.state.errorMessage = nil
                self.state.infoMessage = "If an account exists for \(normalizedEmail), we sent a 6-digit reset code."
                self.state.pendingVerification = nil
                self.state.pendingPasswordReset = PendingPasswordReset(email: normalizedEmail)
                self.state.cooldownSeconds = 60
                self.state.suggestedEmail = normalizedEmail
                self.startCooldown(60)
            } catch {
                self.handleFailure(error)
            }
        }
    }

    func resendPasswordResetOtp() {
        if state.isBusy || state.cooldownSeconds > 0 { return }
        guard let pending = state.pendingPasswordReset else { return }
        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                try await self.repository.requestPasswordResetOtp(email: pending.email)
                if Task.isCancelled { return }
                self.state.isBusy = false
                self.state.errorMessage = nil
                self.state.infoMessage = "If an account exists for \(pending.email), we sent a new 6-digit reset code."
                self.state.cooldownSeconds = 60
                self.startCooldown(60)
            } catch {
                self.handleFailure(error)
            }
        }
    }

    func resetPassword(otp: String, newPassword: String, confirmPassword: String) {
        if state.isBusy { return }
        guard let pending = state.pendingPasswordReset else {
            state.screen = .forgotPassword
            state.isBusy = false
            state.errorMessage = "Enter your email to start a new password reset."
            state.infoMessage = nil
            state.cooldownSeconds = 0
            return
        }
        let trimmedCode = otp.trimmingCharacters(in: .whitespacesAndNewlines)
        let validation: String?
        if trimmedCode.count != 6 || !trimmedCode.allSatisfy({ $0.isNumber }) {
            validation = "Enter the 6-digit code from your email."
        } else if newPassword.count < 8 {
            validation = "Password must be at least 8 characters long."
        } else if newPassword != confirmPassword {
            validation = "Passwords don't match."
        } else {
            validation = nil
        }
        if let validation = validation {
            state.errorMessage = validation
            state.infoMessage = nil
            return
        }
        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                try await self.repository.resetPasswordWithOtp(
                    email: pending.email,
                    otp: trimmedCode,
                    newPassword: newPassword
                )
                if Task.isCancelled { return }
                self.cancelCooldown()
                self.state.screen = .signIn
                self.state.isBusy = false
                self.state.errorMessage = nil
                self.state.infoMessage = "Password updated. Sign in with your new password."
                self.state.pendingVerification = nil
                self.state.pendingPasswordReset = nil
                self.state.cooldownSeconds = 0
                self.state.suggestedEmail = pending.email
            } catch {
                self.handleFailure(error)
            }
        }
    }

    // MARK: - Verification codes

    func verifyOtp(otp: String) {
        if state.isBusy { return }
        guard let pending = state.pendingVerification else { return }
        let trimmedCode = otp.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmedCode.count != 6 || !trimmedCode.allSatisfy({ $0.isNumber }) {
            state.errorMessage = "Enter the 6-digit code from your email."
            state.infoMessage = nil
            return
        }
        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            if pending.purpose == .signIn {
                let name: String? = {
                    if let existing = pending.name?.trimmingCharacters(in: .whitespacesAndNewlines),
                       !existing.isEmpty {
                        return existing
                    }
                    let prefix = pending.email.components(separatedBy: "@").first ?? ""
                    return prefix.isEmpty ? nil : prefix
                }()
                do {
                    let user = try await self.repository.signInWithEmailOtp(
                        email: pending.email,
                        otp: trimmedCode,
                        name: name
                    )
                    if Task.isCancelled { return }
                    self.handleSignedIn(user)
                } catch {
                    self.handleFailure(error)
                }
                return
            }

            do {
                let outcome = try await self.repository.verifyEmailOtp(
                    email: pending.email,
                    otp: trimmedCode
                )
                if Task.isCancelled { return }
                if outcome.signedIn {
                    self.handleSignedIn(outcome.user)
                    return
                }
                if let transientPassword = pending.password {
                    do {
                        let user = try await self.repository.signInWithPassword(
                            email: pending.email,
                            password: transientPassword
                        )
                        if Task.isCancelled { return }
                        self.handleSignedIn(user)
                    } catch {
                        if error is CancellationError { return }
                        let networkMessage = (error as? AuthException)?.isNetwork == true
                            ? error.localizedDescription
                            : nil
                        self.finishEmailVerificationWithoutSession(
                            email: pending.email,
                            errorMessage: networkMessage
                        )
                    }
                } else {
                    self.finishEmailVerificationWithoutSession(email: pending.email, errorMessage: nil)
                }
            } catch {
                self.handleFailure(error)
            }
        }
    }

    func resendOtp() {
        if state.isBusy || state.cooldownSeconds > 0 { return }
        guard let pending = state.pendingVerification else { return }
        state.isBusy = true
        state.errorMessage = nil
        state.infoMessage = nil
        cancelAuthTask()
        authTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            do {
                try await self.repository.sendVerificationOtp(
                    email: pending.email,
                    type: pending.purpose
                )
                if Task.isCancelled { return }
                self.state.isBusy = false
                self.state.errorMessage = nil
                self.state.infoMessage = "We sent a new 6-digit code to \(pending.email)."
                self.state.cooldownSeconds = 60
                self.startCooldown(60)
            } catch {
                self.handleFailure(error)
            }
        }
    }

    // MARK: - Sign out

    func signOut() {
        cancelCooldown()
        sessionRefreshTask?.cancel()
        sessionRefreshTask = nil
        cancelAuthTask()
        let detachedSession = repository.detachLocalSession()
        state.user = nil
        state.screen = .signIn
        state.isBusy = false
        state.errorMessage = nil
        state.infoMessage = "You're signed out. Sign in to continue."
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = nil
        syncManager.bindUser(nil, freshSignIn: false)
        if let detachedSession = detachedSession {
            let repository = repository
            Task {
                await repository.revokeDetachedSession(detachedSession)
            }
        }
    }

    // MARK: - Helpers

    private func handleSignedIn(_ user: AuthUser) {
        cancelCooldown()
        sessionRefreshTask?.cancel()
        sessionRefreshTask = nil
        state.user = user
        state.screen = .account
        state.isBusy = false
        state.errorMessage = nil
        state.infoMessage = nil
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = nil
        state.sessionGeneration += 1
        syncManager.bindUser(user, freshSignIn: true)
    }

    private func finishEmailVerificationWithoutSession(email: String, errorMessage: String?) {
        cancelCooldown()
        state.isBusy = false
        state.screen = .signIn
        state.pendingVerification = nil
        state.pendingPasswordReset = nil
        state.cooldownSeconds = 0
        state.suggestedEmail = email
        state.infoMessage = "Email verified. Please sign in to continue."
        state.errorMessage = errorMessage
    }

    private func handleFailure(_ error: Error) {
        if error is CancellationError { return }
        if Task.isCancelled { return }
        state.isBusy = false
        state.errorMessage = errorMessage(for: error)
    }

    private func errorMessage(for error: Error) -> String {
        if let authError = error as? AuthException {
            return authError.message
        }
        if let localized = error as? LocalizedError,
           let description = localized.errorDescription,
           !description.isEmpty {
            return description
        }
        let message = error.localizedDescription.trimmingCharacters(in: .whitespacesAndNewlines)
        return message.isEmpty ? "Something went wrong. Please try again." : message
    }

    private func startCooldown(_ seconds: Int) {
        cooldownTask?.cancel()
        state.cooldownSeconds = seconds
        cooldownTask = Task { @MainActor [weak self] in
            var remaining = seconds
            while remaining > 0 {
                do {
                    try await Task.sleep(nanoseconds: 1_000_000_000)
                } catch {
                    return
                }
                if Task.isCancelled { return }
                remaining -= 1
                guard let self = self else { return }
                if self.state.pendingVerification != nil || self.state.pendingPasswordReset != nil {
                    self.state.cooldownSeconds = remaining
                }
            }
        }
    }

    private func cancelCooldown() {
        cooldownTask?.cancel()
        cooldownTask = nil
    }

    private func cancelAuthTask() {
        authTask?.cancel()
        authTask = nil
    }

    private func normalizeEmail(_ email: String) -> String {
        email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private func validateEmail(_ email: String) -> String? {
        let trimmed = email.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return "Please enter your email address." }
        let valid = trimmed.range(of: Self.emailPattern, options: .regularExpression) != nil
        return valid ? nil : "Please enter a valid email address."
    }

    private static let emailPattern = #"^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$"#
}
