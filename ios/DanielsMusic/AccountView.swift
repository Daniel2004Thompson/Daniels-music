import SwiftUI
import UIKit

struct NotConfiguredView: View {
    var body: some View {
        ZStack {
            Theme.background.ignoresSafeArea()
            VStack(spacing: 14) {
                Image(systemName: "person.crop.circle.badge.exclamationmark")
                    .font(.system(size: 48))
                    .foregroundStyle(Theme.accent)
                Text("Account isn't configured")
                    .font(.title2.bold())
                    .foregroundStyle(Theme.textPrimary)
                Text(
                    "This build doesn't have NEON_AUTH_URL set, so sign-in and cloud sync " +
                    "aren't available. Configure accounts to continue."
                )
                .font(.subheadline)
                .foregroundStyle(Theme.textMuted)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)
            }
        }
    }
}

struct AccountGateView: View {
    @ObservedObject var auth: AuthViewModel

    var body: some View {
        ZStack {
            Theme.background.ignoresSafeArea()
            switch auth.state.screen {
            case .signUp:
                SignUpView(auth: auth)
            case .verifyEmail:
                VerifyCodeView(auth: auth, isSignInCode: false)
            case .verifySignInOtp:
                VerifyCodeView(auth: auth, isSignInCode: true)
            case .forgotPassword:
                ForgotPasswordView(auth: auth)
            case .resetPassword:
                ResetPasswordView(auth: auth)
            case .signIn, .account:
                SignInView(auth: auth)
            }
        }
    }
}

// MARK: - Shared auth UI

private struct AuthPage<Content: View>: View {
    let title: String
    let subtitle: String?
    let onBack: (() -> Void)?
    let content: Content

    init(
        title: String,
        subtitle: String?,
        onBack: (() -> Void)?,
        @ViewBuilder content: () -> Content
    ) {
        self.title = title
        self.subtitle = subtitle
        self.onBack = onBack
        self.content = content()
    }

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [Theme.background, Theme.card, Color(hex: 0x1A1030)],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let onBack = onBack {
                        Button(action: onBack) {
                            Label("Back", systemImage: "chevron.left")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(Theme.accent)
                        }
                        .buttonStyle(.plain)
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        Text(title)
                            .font(.largeTitle.bold())
                            .foregroundStyle(Theme.textPrimary)
                        if let subtitle = subtitle, !subtitle.isEmpty {
                            Text(subtitle)
                                .font(.subheadline)
                                .foregroundStyle(Theme.textMuted)
                        }
                    }
                    content
                    Spacer(minLength: 18)
                }
                .padding(.horizontal, 18)
                .padding(.top, 18)
            }
        }
    }
}

private struct StatusMessages: View {
    let errorMessage: String?
    let infoMessage: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let errorMessage = errorMessage, !errorMessage.isEmpty {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "exclamationmark.triangle")
                        .foregroundStyle(.red)
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.red.opacity(0.12))
                .clipShape(RoundedRectangle(cornerRadius: 14))
            }
            if let infoMessage = infoMessage, !infoMessage.isEmpty {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "info.circle")
                        .foregroundStyle(Theme.accent)
                    Text(infoMessage)
                        .font(.footnote)
                        .foregroundStyle(Theme.textPrimary)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.teal.opacity(0.14))
                .clipShape(RoundedRectangle(cornerRadius: 14))
            }
        }
    }
}

private struct AuthCard<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            content
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .overlay(
            RoundedRectangle(cornerRadius: 20)
                .stroke(Color.white.opacity(0.08), lineWidth: 1)
        )
    }
}

private struct AuthField: View {
    let title: String
    @Binding var text: String
    var secure: Bool = false
    var keyboard: UIKeyboardType = .default
    var capitalization: TextInputAutocapitalization = .never
    var enabled: Bool = true
    @State private var reveal = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.caption)
                .foregroundStyle(Theme.textMuted)
            HStack(spacing: 8) {
                if secure && !reveal {
                    SecureField(title, text: $text)
                        .textContentType(.password)
                        .disabled(!enabled)
                } else {
                    TextField(title, text: $text)
                        .keyboardType(keyboard)
                        .textInputAutocapitalization(capitalization)
                        .autocorrectionDisabled()
                        .disabled(!enabled)
                }
                if secure {
                    Button {
                        reveal.toggle()
                    } label: {
                        Image(systemName: reveal ? "eye.slash" : "eye")
                            .foregroundStyle(Theme.textMuted)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(12)
            .background(Theme.cardHigh)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .foregroundStyle(Theme.textPrimary)
        }
    }
}

private struct PrimaryButton: View {
    let title: String
    var busyTitle: String? = nil
    var busy: Bool = false
    var enabled: Bool = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(busy ? (busyTitle ?? title) : title)
                .font(.headline)
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 13)
                .background(Theme.brandGradient)
                .clipShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .disabled(busy || !enabled)
        .opacity((busy || !enabled) ? 0.55 : 1)
    }
}

private struct LinkButton: View {
    let title: String
    var enabled: Bool = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.5)
    }
}

// MARK: - Auth screens

private struct SignInView: View {
    @ObservedObject var auth: AuthViewModel
    @State private var email = ""
    @State private var password = ""

    var body: some View {
        let state = auth.state
        let busy = state.isBusy
        AuthPage(
            title: "Sign in",
            subtitle: "Sign in with your password, then confirm the 6-digit code we email you.",
            onBack: nil
        ) {
            StatusMessages(errorMessage: state.errorMessage, infoMessage: state.infoMessage)
            AuthCard {
                AuthField(
                    title: "Email",
                    text: $email,
                    keyboard: .emailAddress,
                    enabled: !busy
                )
                .onChange(of: email) { _ in auth.clearError() }
                AuthField(
                    title: "Password",
                    text: $password,
                    secure: true,
                    enabled: !busy
                )
                .onChange(of: password) { _ in auth.clearError() }
                PrimaryButton(
                    title: "Continue",
                    busyTitle: "Checking password...",
                    busy: busy,
                    action: { auth.signIn(email: email, password: password) }
                )
                LinkButton(
                    title: "Forgot password?",
                    enabled: !busy,
                    action: { auth.showForgotPassword(email: email) }
                )
            }
            Text("For your security, we'll email a 6-digit code after checking your password.")
                .font(.footnote)
                .foregroundStyle(Theme.textMuted)
            HStack(spacing: 4) {
                Text("New to Daniels Music?")
                    .font(.footnote)
                    .foregroundStyle(Theme.textMuted)
                Button("Create account") {
                    auth.showSignUp()
                }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .disabled(busy)
            }
            .frame(maxWidth: .infinity)
        }
        .onAppear {
            if email.isEmpty {
                email = auth.state.suggestedEmail ?? ""
            }
        }
    }
}

private struct SignUpView: View {
    @ObservedObject var auth: AuthViewModel
    @State private var name = ""
    @State private var email = ""
    @State private var password = ""
    @State private var confirmPassword = ""

    var body: some View {
        let state = auth.state
        let busy = state.isBusy
        AuthPage(
            title: "Create account",
            subtitle: "Create your Daniels Music account. We'll email a 6-digit code to verify it.",
            onBack: { auth.backToSignIn() }
        ) {
            StatusMessages(errorMessage: state.errorMessage, infoMessage: state.infoMessage)
            AuthCard {
                AuthField(
                    title: "Name",
                    text: $name,
                    capitalization: .words,
                    enabled: !busy
                )
                .onChange(of: name) { _ in auth.clearError() }
                AuthField(
                    title: "Email",
                    text: $email,
                    keyboard: .emailAddress,
                    enabled: !busy
                )
                .onChange(of: email) { _ in auth.clearError() }
                AuthField(
                    title: "Password",
                    text: $password,
                    secure: true,
                    enabled: !busy
                )
                .onChange(of: password) { _ in auth.clearError() }
                Text("Use at least 8 characters.")
                    .font(.caption)
                    .foregroundStyle(Theme.textMuted)
                AuthField(
                    title: "Confirm password",
                    text: $confirmPassword,
                    secure: true,
                    enabled: !busy
                )
                .onChange(of: confirmPassword) { _ in auth.clearError() }
                PrimaryButton(
                    title: "Create account",
                    busyTitle: "Creating account...",
                    busy: busy,
                    action: {
                        auth.signUp(
                            name: name,
                            email: email,
                            password: password,
                            confirmPassword: confirmPassword
                        )
                    }
                )
            }
            HStack(spacing: 4) {
                Text("Already have an account?")
                    .font(.footnote)
                    .foregroundStyle(Theme.textMuted)
                Button("Sign in") {
                    auth.showSignIn()
                }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .disabled(busy)
            }
            .frame(maxWidth: .infinity)
        }
    }
}

private struct VerifyCodeView: View {
    @ObservedObject var auth: AuthViewModel
    let isSignInCode: Bool
    @State private var code = ""

    var body: some View {
        let state = auth.state
        let pending = state.pendingVerification
        let busy = state.isBusy
        AuthPage(
            title: isSignInCode ? "Check your email" : "Verify your email",
            subtitle: "Enter the 6-digit code sent to \(pending?.email ?? "your email").",
            onBack: { auth.backToSignIn() }
        ) {
            StatusMessages(errorMessage: state.errorMessage, infoMessage: state.infoMessage)
            AuthCard {
                AuthField(
                    title: "6-digit code",
                    text: $code,
                    keyboard: .numberPad,
                    enabled: !busy
                )
                .onChange(of: code) { newValue in
                    let filtered = String(newValue.filter { $0.isNumber }.prefix(6))
                    if filtered != newValue {
                        code = filtered
                    }
                    auth.clearError()
                }
                PrimaryButton(
                    title: isSignInCode ? "Verify & sign in" : "Verify email",
                    busyTitle: "Verifying...",
                    busy: busy,
                    enabled: pending != nil,
                    action: { auth.verifyOtp(otp: code) }
                )
                LinkButton(
                    title: state.cooldownSeconds > 0
                        ? "Resend code in \(state.cooldownSeconds)s"
                        : "Resend code",
                    enabled: !busy && pending != nil && state.cooldownSeconds == 0,
                    action: { auth.resendOtp() }
                )
            }
            if pending == nil {
                AuthCard {
                    Text("Verification details are no longer available. Go back and try again.")
                        .font(.footnote)
                        .foregroundStyle(Theme.textMuted)
                }
            }
            LinkButton(
                title: "Use a different email",
                enabled: !busy,
                action: { auth.backToSignIn() }
            )
        }
    }
}

private struct ForgotPasswordView: View {
    @ObservedObject var auth: AuthViewModel
    @State private var email = ""

    var body: some View {
        let state = auth.state
        let busy = state.isBusy
        AuthPage(
            title: "Reset password",
            subtitle: "Enter your account email and we'll send a 6-digit code to reset your password.",
            onBack: { auth.backToSignIn() }
        ) {
            StatusMessages(errorMessage: state.errorMessage, infoMessage: state.infoMessage)
            AuthCard {
                AuthField(
                    title: "Email",
                    text: $email,
                    keyboard: .emailAddress,
                    enabled: !busy
                )
                .onChange(of: email) { _ in auth.clearError() }
                PrimaryButton(
                    title: "Send reset code",
                    busyTitle: "Sending code...",
                    busy: busy,
                    action: { auth.requestPasswordReset(email: email) }
                )
            }
            Text("If an account exists for that email, you'll receive a 6-digit code. The code expires after 5 minutes.")
                .font(.footnote)
                .foregroundStyle(Theme.textMuted)
            LinkButton(
                title: "Back to sign in",
                enabled: !busy,
                action: { auth.backToSignIn() }
            )
        }
        .onAppear {
            if email.isEmpty {
                email = auth.state.suggestedEmail ?? ""
            }
        }
    }
}

private struct ResetPasswordView: View {
    @ObservedObject var auth: AuthViewModel
    @State private var code = ""
    @State private var password = ""
    @State private var confirmPassword = ""

    var body: some View {
        let state = auth.state
        let pending = state.pendingPasswordReset
        let busy = state.isBusy
        AuthPage(
            title: "Choose a new password",
            subtitle: "Enter the 6-digit code sent to \(pending?.email ?? "your email") and choose a new password.",
            onBack: { auth.backToSignIn() }
        ) {
            StatusMessages(errorMessage: state.errorMessage, infoMessage: state.infoMessage)
            AuthCard {
                AuthField(
                    title: "6-digit reset code",
                    text: $code,
                    keyboard: .numberPad,
                    enabled: !busy
                )
                .onChange(of: code) { newValue in
                    let filtered = String(newValue.filter { $0.isNumber }.prefix(6))
                    if filtered != newValue {
                        code = filtered
                    }
                    auth.clearError()
                }
                AuthField(
                    title: "New password",
                    text: $password,
                    secure: true,
                    enabled: !busy
                )
                .onChange(of: password) { _ in auth.clearError() }
                Text("Use at least 8 characters.")
                    .font(.caption)
                    .foregroundStyle(Theme.textMuted)
                AuthField(
                    title: "Confirm new password",
                    text: $confirmPassword,
                    secure: true,
                    enabled: !busy
                )
                .onChange(of: confirmPassword) { _ in auth.clearError() }
                PrimaryButton(
                    title: "Update password",
                    busyTitle: "Updating password...",
                    busy: busy,
                    enabled: pending != nil,
                    action: {
                        auth.resetPassword(
                            otp: code,
                            newPassword: password,
                            confirmPassword: confirmPassword
                        )
                    }
                )
                LinkButton(
                    title: state.cooldownSeconds > 0
                        ? "Resend code in \(state.cooldownSeconds)s"
                        : "Resend code",
                    enabled: !busy && pending != nil && state.cooldownSeconds == 0,
                    action: { auth.resendPasswordResetOtp() }
                )
            }
            if pending == nil {
                AuthCard {
                    Text("Reset details are no longer available. Start again from sign in.")
                        .font(.footnote)
                        .foregroundStyle(Theme.textMuted)
                }
            }
            LinkButton(
                title: "Use a different email",
                enabled: !busy,
                action: { auth.showForgotPassword(email: "") }
            )
        }
    }
}

// MARK: - Account tab

struct AccountView: View {
    @ObservedObject var auth: AuthViewModel
    @ObservedObject var model: MusicModel

    var body: some View {
        NavigationStack {
            ZStack {
                Theme.background.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        if auth.state.user == nil {
                            NotConfiguredView()
                                .frame(minHeight: 360)
                        } else {
                            if let error = auth.state.errorMessage, !error.isEmpty {
                                StatusMessages(errorMessage: error, infoMessage: nil)
                            }
                            if let info = auth.state.infoMessage, !info.isEmpty {
                                StatusMessages(errorMessage: nil, infoMessage: info)
                            }
                            if let user = auth.state.user {
                                profileCard(user)
                            }
                            syncStatusCard
                            if auth.syncState.status != .notConfigured {
                                restoreLibraryCard
                            }
                            signOutSection
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 28)
                }
            }
            .navigationTitle("Account")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func profileCard(_ user: AuthUser) -> some View {
        let displayName = user.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "Daniels Music listener"
            : user.name
        let initials = computeInitials(displayName.isEmpty ? user.email : displayName)
        return HStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(Theme.brandGradient)
                    .frame(width: 58, height: 58)
                Text(initials)
                    .font(.headline.bold())
                    .foregroundStyle(.white)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(displayName)
                    .font(.title3.bold())
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(1)
                Text(user.email)
                    .font(.subheadline)
                    .foregroundStyle(Theme.textMuted)
                    .lineLimit(1)
                HStack(spacing: 4) {
                    Image(systemName: "checkmark")
                        .font(.caption2)
                        .foregroundStyle(user.emailVerified ? Color.teal : Color.orange)
                    Text(user.emailVerified ? "Email verified" : "Email verification pending")
                        .font(.caption2)
                        .foregroundStyle(user.emailVerified ? Color.teal : Color.orange)
                }
            }
            Spacer()
        }
        .padding(18)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .overlay(
            RoundedRectangle(cornerRadius: 20)
                .stroke(Color.white.opacity(0.08), lineWidth: 1)
        )
    }

    private var syncStatusCard: some View {
        let sync = auth.syncState
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Cloud sync")
                    .font(.headline)
                    .foregroundStyle(Theme.textPrimary)
                Spacer()
                if sync.pendingCount > 0 {
                    Text("\(sync.pendingCount) pending")
                        .font(.caption)
                        .foregroundStyle(Theme.textMuted)
                }
            }
            switch sync.status {
            case .syncing:
                HStack(spacing: 10) {
                    ProgressView()
                    Text("Syncing your library...")
                        .font(.subheadline)
                        .foregroundStyle(Theme.textMuted)
                }
            case .synced:
                statusLine("Everything is synced", systemImage: "checkmark.circle.fill", color: .teal)
            case .failed:
                statusLine(
                    sync.statusMessage ?? "Sync failed, will retry",
                    systemImage: "exclamationmark.triangle",
                    color: .red
                )
                Button {
                    auth.syncManager.retryNow()
                } label: {
                    Label("Retry now", systemImage: "arrow.clockwise")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.accent)
                }
                .buttonStyle(.plain)
            case .notConfigured:
                Text(sync.statusMessage ?? "Cloud sync isn't configured in this build.")
                    .font(.footnote)
                    .foregroundStyle(Theme.textMuted)
            case .idle:
                Text("Waiting to sync your library.")
                    .font(.footnote)
                    .foregroundStyle(Theme.textMuted)
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .overlay(
            RoundedRectangle(cornerRadius: 20)
                .stroke(Color.white.opacity(0.08), lineWidth: 1)
        )
    }

    private var restoreLibraryCard: some View {
        let sync = auth.syncState
        let downloads = sync.remoteDownloads
        let missing = downloads.filter { !model.downloadedOnlineIds.contains($0.trackId) }
        return VStack(alignment: .leading, spacing: 10) {
            Text("Restore your library")
                .font(.headline)
                .foregroundStyle(Theme.textPrimary)
            Text("Synced downloads are metadata only. Restore them here to download the audio again on this device.")
                .font(.footnote)
                .foregroundStyle(Theme.textMuted)
            if downloads.isEmpty {
                Text(emptyRestoreMessage(sync.status))
                    .font(.footnote)
                    .foregroundStyle(Theme.textMuted)
            } else {
                if missing.isEmpty {
                    statusLine(
                        "All \(downloads.count) synced downloads are on this device",
                        systemImage: "checkmark.circle.fill",
                        color: .teal
                    )
                } else {
                    Text("\(missing.count) of \(downloads.count) synced downloads are not on this device")
                        .font(.footnote)
                        .foregroundStyle(Theme.textMuted)
                    PrimaryButton(
                        title: "Restore all",
                        busyTitle: "Restoring...",
                        busy: model.isRestoring,
                        action: {
                            Task { await model.restoreAllSyncedDownloads(downloads) }
                        }
                    )
                }
                VStack(spacing: 8) {
                    ForEach(downloads, id: \.trackId) { row in
                        restoreRow(row)
                    }
                }
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .overlay(
            RoundedRectangle(cornerRadius: 20)
                .stroke(Color.white.opacity(0.08), lineWidth: 1)
        )
    }

    private func restoreRow(_ row: SyncTrackRow) -> some View {
        let isDownloaded = model.downloadedOnlineIds.contains(row.trackId)
        let progress = model.restoreProgress[row.trackId]
        let error = model.restoreErrors[row.trackId]
        return HStack(spacing: 10) {
            Image(systemName: "arrow.down.circle")
                .font(.title3)
                .foregroundStyle(Theme.accent)
            VStack(alignment: .leading, spacing: 2) {
                Text(row.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(2)
                Text(row.artist)
                    .font(.caption)
                    .foregroundStyle(Theme.textMuted)
                    .lineLimit(1)
                if isDownloaded {
                    HStack(spacing: 4) {
                        Image(systemName: "checkmark")
                            .font(.caption2)
                        Text("On this device")
                            .font(.caption2)
                    }
                    .foregroundStyle(.teal)
                } else if let progress = progress {
                    ProgressView(value: max(0, min(1, progress)))
                        .tint(.teal)
                    Text("\(Int((max(0, min(1, progress)) * 100).rounded()))%")
                        .font(.caption2)
                        .foregroundStyle(Theme.textMuted)
                } else if let error = error {
                    Text("Couldn't restore: \(error)")
                        .font(.caption2)
                        .foregroundStyle(.red)
                        .lineLimit(2)
                }
            }
            Spacer()
            if !isDownloaded && progress == nil {
                Button(error == nil ? "Download" : "Retry") {
                    Task { await model.restoreSyncedDownload(row) }
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .buttonStyle(.plain)
                .disabled(model.isRestoring)
            }
        }
        .padding(10)
        .background(Theme.cardHigh.opacity(0.6))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    private var signOutSection: some View {
        VStack(spacing: 6) {
            Button {
                auth.clearError()
                auth.signOut()
            } label: {
                Label("Sign out", systemImage: "rectangle.portrait.and.arrow.right")
                    .font(.headline)
                    .foregroundStyle(.red)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
            }
            .buttonStyle(.plain)
            .disabled(auth.state.isBusy)
            Text("Signing out keeps your local library on this device.")
                .font(.caption2)
                .foregroundStyle(Theme.textMuted)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 4)
    }

    private func statusLine(_ text: String, systemImage: String, color: Color) -> some View {
        HStack(spacing: 8) {
            Image(systemName: systemImage)
                .foregroundStyle(color)
            Text(text)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(color)
        }
    }

    private func emptyRestoreMessage(_ status: CloudSyncStatus) -> String {
        switch status {
        case .syncing:
            return "Loading synced downloads..."
        case .failed:
            return "Couldn't load synced downloads yet. They'll appear after sync retries."
        default:
            return "No synced downloads yet."
        }
    }

    private func computeInitials(_ value: String) -> String {
        let words = value.split(whereSeparator: { $0.isWhitespace }).map(String.init)
        if words.isEmpty { return "DM" }
        if words.count == 1 {
            return String(words[0].prefix(2)).uppercased()
        }
        return (String(words[0].prefix(1)) + String(words[1].prefix(1))).uppercased()
    }
}
