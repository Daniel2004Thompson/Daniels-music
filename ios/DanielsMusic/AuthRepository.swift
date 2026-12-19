import Foundation
import Security

struct AuthUser: Codable, Equatable {
    let id: String
    let name: String
    let email: String
    let emailVerified: Bool
}

struct StoredAuthSession: Codable, Equatable {
    let user: AuthUser
    let cookies: [String: String]
}

struct SignUpOutcome {
    let user: AuthUser
    let signedIn: Bool
}

struct VerifyEmailOutcome {
    let user: AuthUser
    let signedIn: Bool
}

enum OtpType: String, Equatable {
    case emailVerification = "email-verification"
    case signIn = "sign-in"
    case forgetPassword = "forget-password"
}

struct AuthException: LocalizedError {
    let code: String?
    let message: String
    let isNetwork: Bool
    let httpStatus: Int?

    init(
        code: String?,
        message: String,
        isNetwork: Bool = false,
        httpStatus: Int? = nil
    ) {
        self.code = code
        self.message = message
        self.isNetwork = isNetwork
        self.httpStatus = httpStatus
    }

    var errorDescription: String? { message }
}

final class KeychainAuthStore {
    private let service = "com.daniel.danielsmusic.auth"
    private let account = "session-v1"

    private var baseQuery: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    func load() -> StoredAuthSession? {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            if status != errSecItemNotFound {
                clear()
            }
            return nil
        }
        guard let session = try? JSONDecoder().decode(StoredAuthSession.self, from: data) else {
            clear()
            return nil
        }
        return session
    }

    func save(_ session: StoredAuthSession) {
        guard let data = try? JSONEncoder().encode(session) else { return }
        clear()
        var query = baseQuery
        query[kSecValueData as String] = data
        query[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(query as CFDictionary, nil)
        if status != errSecSuccess {
            clear()
        }
    }

    func clear() {
        SecItemDelete(baseQuery as CFDictionary)
    }
}

final class NeonAuthRepository {
    private let baseUrl: String?
    private let store: KeychainAuthStore
    private let sessionLock = NSLock()
    private var session: StoredAuthSession?
    private var sessionEpoch: Int64 = 0
    private let urlSession: URLSession
    private let revokeURLSession: URLSession

    let isConfigured: Bool

    init() {
        let keychainStore = KeychainAuthStore()
        store = keychainStore
        let rawBase = AppConfig.neonAuthURL.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let resolvedBase: String?
        if let components = URLComponents(string: rawBase),
           let scheme = components.scheme?.lowercased(),
           scheme == "http" || scheme == "https",
           let host = components.host,
           !host.isEmpty {
            resolvedBase = rawBase
        } else {
            resolvedBase = nil
        }
        baseUrl = resolvedBase
        isConfigured = resolvedBase != nil

        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 30
        urlSession = URLSession(configuration: config)

        let revokeConfig = URLSessionConfiguration.ephemeral
        revokeConfig.httpCookieStorage = nil
        revokeConfig.httpShouldSetCookies = false
        revokeConfig.httpCookieAcceptPolicy = .never
        revokeConfig.requestCachePolicy = .reloadIgnoringLocalCacheData
        revokeConfig.timeoutIntervalForRequest = 5
        revokeConfig.timeoutIntervalForResource = 5
        revokeURLSession = URLSession(configuration: revokeConfig)

        session = keychainStore.load()
    }

    func cachedUser() -> AuthUser? {
        sessionLock.lock()
        defer { sessionLock.unlock() }
        return session?.user
    }

    func hasStoredSession() -> Bool {
        sessionLock.lock()
        defer { sessionLock.unlock() }
        return !(session?.cookies.isEmpty ?? true)
    }

    func signUp(name: String, email: String, password: String) async throws -> SignUpOutcome {
        let epoch = currentEpoch()
        let body: [String: Any] = [
            "name": name.trimmingCharacters(in: .whitespacesAndNewlines),
            "email": normalizeEmail(email),
            "password": password,
        ]
        let response = try await send(
            method: "POST",
            path: "/sign-up/email",
            body: body,
            withCookies: false
        )
        guard let root = parseJsonObject(response.body),
              let userObject = root["user"] as? [String: Any],
              let user = parseUser(userObject) else {
            throw AuthException(code: nil, message: "Unexpected response from the server.")
        }
        let hasSessionCookie = !applySetCookies(existing: [:], setCookieHeaders: response.setCookies).isEmpty
        let signedIn = user.emailVerified && hasSessionCookie
        if signedIn {
            try Task.checkCancellation()
            try commitSession(user: user, setCookies: response.setCookies, replaceCookies: true, epoch: epoch)
        }
        return SignUpOutcome(user: user, signedIn: signedIn)
    }

    func signInWithPassword(email: String, password: String) async throws -> AuthUser {
        let epoch = currentEpoch()
        let body: [String: Any] = [
            "email": normalizeEmail(email),
            "password": password,
        ]
        let response = try await send(
            method: "POST",
            path: "/sign-in/email",
            body: body,
            withCookies: false
        )
        guard let root = parseJsonObject(response.body),
              let userObject = root["user"] as? [String: Any],
              let user = parseUser(userObject) else {
            throw AuthException(code: nil, message: "Unexpected response from the server.")
        }
        if !user.emailVerified {
            throw AuthException(
                code: "EMAIL_NOT_VERIFIED",
                message: "Please verify your email before signing in.",
                httpStatus: response.code
            )
        }
        if applySetCookies(existing: [:], setCookieHeaders: response.setCookies).isEmpty {
            throw AuthException(
                code: "FAILED_TO_CREATE_SESSION",
                message: "Couldn't start a session. Please try again.",
                httpStatus: response.code
            )
        }
        try Task.checkCancellation()
        try commitSession(user: user, setCookies: response.setCookies, replaceCookies: true, epoch: epoch)
        return user
    }

    func verifyPasswordForSignInCode(email: String, password: String) async throws -> AuthUser {
        let body: [String: Any] = [
            "email": normalizeEmail(email),
            "password": password,
        ]
        let response = try await send(
            method: "POST",
            path: "/sign-in/email",
            body: body,
            withCookies: false
        )
        guard let root = parseJsonObject(response.body),
              let userObject = root["user"] as? [String: Any],
              let user = parseUser(userObject) else {
            throw AuthException(code: nil, message: "Unexpected response from the server.")
        }
        if !user.emailVerified {
            throw AuthException(
                code: "EMAIL_NOT_VERIFIED",
                message: "Please verify your email before signing in.",
                httpStatus: response.code
            )
        }
        let temporaryCookies = applySetCookies(existing: [:], setCookieHeaders: response.setCookies)
        if temporaryCookies.isEmpty {
            throw AuthException(
                code: "FAILED_TO_CREATE_SESSION",
                message: "Couldn't start a session. Please try again.",
                httpStatus: response.code
            )
        }
        do {
            _ = try await send(
                method: "POST",
                path: "/sign-out",
                body: [String: Any](),
                withCookies: true,
                cookiesOverride: temporaryCookies,
                useRevokeClient: true
            )
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            // Ignore revocation failures; the local session is not saved either way.
        }
        return user
    }

    func sendVerificationOtp(email: String, type: OtpType) async throws {
        let body: [String: Any] = [
            "email": normalizeEmail(email),
            "type": type.rawValue,
        ]
        _ = try await send(
            method: "POST",
            path: "/email-otp/send-verification-otp",
            body: body,
            withCookies: false
        )
    }

    func verifyEmailOtp(email: String, otp: String) async throws -> VerifyEmailOutcome {
        let epoch = currentEpoch()
        let body: [String: Any] = [
            "email": normalizeEmail(email),
            "otp": otp.trimmingCharacters(in: .whitespacesAndNewlines),
        ]
        let response = try await send(
            method: "POST",
            path: "/email-otp/verify-email",
            body: body,
            withCookies: false
        )
        guard let root = parseJsonObject(response.body),
              let userObject = root["user"] as? [String: Any],
              let user = parseUser(userObject) else {
            throw AuthException(code: nil, message: "Unexpected response from the server.")
        }
        let appliedCookies = applySetCookies(existing: [:], setCookieHeaders: response.setCookies)
        let signedIn = !appliedCookies.isEmpty
        if signedIn {
            try Task.checkCancellation()
            let updated = StoredAuthSession(user: user, cookies: appliedCookies)
            if !saveSessionIfEpoch(updated, expectedEpoch: epoch) {
                throw CancellationError()
            }
        }
        return VerifyEmailOutcome(user: user, signedIn: signedIn)
    }

    func requestPasswordResetOtp(email: String) async throws {
        try await sendVerificationOtp(email: email, type: .forgetPassword)
    }

    func resetPasswordWithOtp(email: String, otp: String, newPassword: String) async throws {
        let body: [String: Any] = [
            "email": normalizeEmail(email),
            "otp": otp.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": newPassword,
        ]
        _ = try await send(
            method: "POST",
            path: "/email-otp/reset-password",
            body: body,
            withCookies: false
        )
    }

    func signInWithEmailOtp(email: String, otp: String, name: String?) async throws -> AuthUser {
        let epoch = currentEpoch()
        var body: [String: Any] = [
            "email": normalizeEmail(email),
            "otp": otp.trimmingCharacters(in: .whitespacesAndNewlines),
        ]
        let trimmedName = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !trimmedName.isEmpty {
            body["name"] = trimmedName
        }
        let response = try await send(
            method: "POST",
            path: "/sign-in/email-otp",
            body: body,
            withCookies: false
        )
        guard let root = parseJsonObject(response.body),
              let userObject = root["user"] as? [String: Any],
              let user = parseUser(userObject) else {
            throw AuthException(code: nil, message: "Unexpected response from the server.")
        }
        if applySetCookies(existing: [:], setCookieHeaders: response.setCookies).isEmpty {
            throw AuthException(
                code: "FAILED_TO_CREATE_SESSION",
                message: "Couldn't start a session. Please try again.",
                httpStatus: response.code
            )
        }
        try Task.checkCancellation()
        try commitSession(user: user, setCookies: response.setCookies, replaceCookies: true, epoch: epoch)
        return user
    }

    func restoreSession() async throws -> AuthUser? {
        let epoch = currentEpoch()
        let current = currentSession()
        guard let current = current else { return nil }
        if current.cookies.isEmpty {
            clearLocalSession()
            return nil
        }
        do {
            let response = try await send(
                method: "GET",
                path: "/get-session",
                body: nil,
                withCookies: true
            )
            let root = parseJsonObject(response.body)
            let dataObject = root?["data"] as? [String: Any]
            guard let userObject = (root?["user"] as? [String: Any]) ?? (dataObject?["user"] as? [String: Any]),
                  let user = parseUser(userObject) else {
                clearLocalSession()
                return nil
            }
            try Task.checkCancellation()
            let mergedCookies = applySetCookies(existing: current.cookies, setCookieHeaders: response.setCookies)
            let updated = StoredAuthSession(user: user, cookies: mergedCookies)
            if !saveSessionIfEpoch(updated, expectedEpoch: epoch) {
                return nil
            }
            return user
        } catch let error as AuthException {
            if !error.isNetwork && (error.httpStatus == 401 || Self.expiredSessionCodes.contains(error.code ?? "")) {
                clearLocalSession()
                return nil
            }
            throw error
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw AuthException(
                code: nil,
                message: "Something went wrong. Please try again."
            )
        }
    }

    func getJwt() async throws -> String {
        let epoch = currentEpoch()
        guard let current = currentSession(), !current.cookies.isEmpty else {
            throw AuthException(
                code: "SESSION_EXPIRED",
                message: "Your session has expired. Please sign in again."
            )
        }
        let response = try await send(
            method: "GET",
            path: "/get-session",
            body: nil,
            withCookies: true
        )
        let mergedCookies = applySetCookies(existing: current.cookies, setCookieHeaders: response.setCookies)
        guard let root = parseJsonObject(response.body) else {
            clearLocalSession()
            throw AuthException(
                code: "SESSION_EXPIRED",
                message: "Your session has expired. Please sign in again."
            )
        }
        let dataObject = root["data"] as? [String: Any]
        let userObject = (root["user"] as? [String: Any]) ?? (dataObject?["user"] as? [String: Any])
        let sessionObject = (root["session"] as? [String: Any]) ?? (dataObject?["session"] as? [String: Any])
        if userObject == nil && sessionObject == nil {
            clearLocalSession()
            throw AuthException(
                code: "SESSION_EXPIRED",
                message: "Your session has expired. Please sign in again."
            )
        }
        let updatedUser = parseUser(userObject) ?? current.user
        guard let jwt = response.jwtHeader
            ?? sessionObject.flatMap({ stringValue($0, "token") })
            ?? sessionObject.flatMap({ stringValue($0, "access_token") })
            ?? stringValue(root, "token") else {
            throw AuthException(
                code: "JWT_UNAVAILABLE",
                message: "Couldn't get a sync token. Please try again."
            )
        }
        try Task.checkCancellation()
        let updated = StoredAuthSession(user: updatedUser, cookies: mergedCookies)
        if !saveSessionIfEpoch(updated, expectedEpoch: epoch) {
            throw AuthException(
                code: "SESSION_EXPIRED",
                message: "Your session has expired. Please sign in again."
            )
        }
        return jwt
    }

    @discardableResult
    func detachLocalSession() -> StoredAuthSession? {
        return clearLocalSession()
    }

    func revokeDetachedSession(_ detached: StoredAuthSession?) async {
        guard let detached = detached, !detached.cookies.isEmpty, isConfigured else { return }
        do {
            _ = try await send(
                method: "POST",
                path: "/sign-out",
                body: [String: Any](),
                withCookies: true,
                cookiesOverride: detached.cookies,
                useRevokeClient: true
            )
        } catch {
            // Best effort; local sign-out already succeeded.
        }
    }

    @discardableResult
    func clearLocalSession() -> StoredAuthSession? {
        sessionLock.lock()
        sessionEpoch += 1
        let previous = session
        session = nil
        store.clear()
        sessionLock.unlock()
        return previous
    }

    private func currentEpoch() -> Int64 {
        sessionLock.lock()
        defer { sessionLock.unlock() }
        return sessionEpoch
    }

    private func currentSession() -> StoredAuthSession? {
        sessionLock.lock()
        defer { sessionLock.unlock() }
        return session
    }

    private func commitSession(user: AuthUser, setCookies: [String], replaceCookies: Bool, epoch: Int64) throws {
        let baseCookies = replaceCookies ? [:] : (currentSession()?.cookies ?? [:])
        let updated = StoredAuthSession(
            user: user,
            cookies: applySetCookies(existing: baseCookies, setCookieHeaders: setCookies)
        )
        if !saveSessionIfEpoch(updated, expectedEpoch: epoch) {
            throw CancellationError()
        }
    }

    private func saveSessionIfEpoch(_ updated: StoredAuthSession, expectedEpoch: Int64) -> Bool {
        sessionLock.lock()
        defer { sessionLock.unlock() }
        if sessionEpoch != expectedEpoch {
            return false
        }
        session = updated
        store.save(updated)
        return true
    }

    private func send(
        method: String,
        path: String,
        body: Any?,
        withCookies: Bool,
        cookiesOverride: [String: String]? = nil,
        useRevokeClient: Bool = false
    ) async throws -> ApiResponse {
        guard let baseUrl = baseUrl, let url = URL(string: baseUrl + path) else {
            throw AuthException(
                code: "AUTH_NOT_CONFIGURED",
                message: "Account sign-in isn't configured in this build."
            )
        }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("http://localhost:3000", forHTTPHeaderField: "Origin")
        request.setValue(AppConfig.userAgent, forHTTPHeaderField: "User-Agent")
        if let body = body {
            guard JSONSerialization.isValidJSONObject(body),
                  let data = try? JSONSerialization.data(withJSONObject: body) else {
                throw AuthException(code: nil, message: "Something went wrong. Please try again.")
            }
            request.httpBody = data
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        if withCookies {
            let cookies = cookiesOverride ?? (currentSession()?.cookies ?? [:])
            if !cookies.isEmpty {
                let header = cookies
                    .map { "\($0.key)=\($0.value)" }
                    .sorted()
                    .joined(separator: "; ")
                request.setValue(header, forHTTPHeaderField: "Cookie")
            }
        }

        let activeSession = useRevokeClient ? revokeURLSession : urlSession
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await activeSession.data(for: request)
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as URLError {
            if error.code == .cancelled || Task.isCancelled {
                throw CancellationError()
            }
            throw AuthException(
                code: "NETWORK_ERROR",
                message: "No internet connection. Check your connection and try again.",
                isNetwork: true
            )
        } catch {
            throw AuthException(
                code: "NETWORK_ERROR",
                message: "No internet connection. Check your connection and try again.",
                isNetwork: true
            )
        }
        guard let http = response as? HTTPURLResponse else {
            throw AuthException(code: nil, message: "Something went wrong. Please try again.")
        }
        let bodyString = String(data: data, encoding: .utf8) ?? ""
        let apiResponse = ApiResponse(
            code: http.statusCode,
            body: bodyString,
            setCookies: setCookieHeaders(from: http),
            jwtHeader: headerValue(from: http, name: "set-auth-jwt")
        )
        if !(200..<300).contains(http.statusCode) {
            throw errorFromResponse(apiResponse)
        }
        return apiResponse
    }

    private func setCookieHeaders(from response: HTTPURLResponse) -> [String] {
        var result: [String] = []
        for (key, value) in response.allHeaderFields {
            guard String(describing: key).lowercased() == "set-cookie" else { continue }
            let raw = String(describing: value)
            let parts = raw.components(separatedBy: "\n")
            for part in parts {
                let split = splitCombinedSetCookie(part)
                result.append(contentsOf: split)
            }
        }
        return result
    }

    private func splitCombinedSetCookie(_ value: String) -> [String] {
        let pattern = ",\\s*(?=[A-Za-z0-9_\\-]+=)"
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [value] }
        let ns = value as NSString
        let matches = regex.matches(in: value, range: NSRange(location: 0, length: ns.length))
        if matches.isEmpty { return [value] }
        var result: [String] = []
        var start = 0
        for match in matches {
            let range = NSRange(location: start, length: match.range.location - start)
            result.append(ns.substring(with: range))
            start = match.range.location + match.range.length
        }
        result.append(ns.substring(from: start))
        return result
    }

    private func headerValue(from response: HTTPURLResponse, name: String) -> String? {
        for (key, value) in response.allHeaderFields {
            if String(describing: key).lowercased() == name.lowercased() {
                let trimmed = String(describing: value).trimmingCharacters(in: .whitespacesAndNewlines)
                return trimmed.isEmpty ? nil : trimmed
            }
        }
        return nil
    }

    private func errorFromResponse(_ response: ApiResponse) -> AuthException {
        let root = parseJsonObject(response.body)
        let errorObject = root?["error"] as? [String: Any]
        let code = root.flatMap { stringValue($0, "code") }
            ?? errorObject.flatMap { stringValue($0, "code") }
        let serverMessage = root.flatMap { stringValue($0, "message") }
            ?? errorObject.flatMap { stringValue($0, "message") }
            ?? trimmedPlainText(response.body)
        return AuthException(
            code: code,
            message: friendlyMessage(code: code, serverMessage: serverMessage, httpStatus: response.code),
            httpStatus: response.code
        )
    }

    private func trimmedPlainText(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed.count > 240 || trimmed.hasPrefix("{") || trimmed.hasPrefix("[") || trimmed.hasPrefix("<") {
            return nil
        }
        return trimmed
    }

    private func friendlyMessage(code: String?, serverMessage: String?, httpStatus: Int) -> String {
        let lowerMessage = serverMessage?.lowercased() ?? ""
        let lowerCode = code?.lowercased() ?? ""
        if lowerMessage.contains("expired") &&
            (lowerCode.contains("otp") || lowerMessage.contains("code") || lowerMessage.contains("otp")) {
            return "That code has expired. Tap Resend to get a new code."
        }
        switch code {
        case "INVALID_EMAIL_OR_PASSWORD":
            return "Incorrect email or password. Please try again."
        case "EMAIL_NOT_VERIFIED":
            return "Please verify your email before signing in."
        case "USER_ALREADY_EXISTS", "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL":
            return "An account with this email already exists. Sign in instead."
        case "PASSWORD_TOO_SHORT":
            return "Password must be at least 8 characters long."
        case "PASSWORD_TOO_LONG":
            return "That password is too long. Please choose a shorter one."
        case "INVALID_EMAIL":
            return "Please enter a valid email address."
        case "INVALID_PASSWORD":
            return "Please enter your password."
        case "INVALID_OTP":
            return "That code isn't right. Check the 6-digit code and try again."
        case "OTP_EXPIRED":
            return "That code has expired. Tap Resend to get a new code."
        case "TOO_MANY_ATTEMPTS":
            return "Too many attempts. Please wait a moment, then request a new code."
        case "EMAIL_ALREADY_VERIFIED":
            return "This email is already verified. You can sign in."
        case "INVALID_TOKEN", "TOKEN_EXPIRED":
            return "That verification code or link is no longer valid. Request a new code."
        case "INVALID_ORIGIN", "MISSING_ORIGIN", "MISSING_OR_NULL_ORIGIN":
            return "This app isn't allowed to sign in with the current account configuration."
        case "EMAIL_PASSWORD_SIGN_UP_DISABLED":
            return "Account sign-up is disabled for this app."
        case "EMAIL_PASSWORD_SIGN_IN_DISABLED":
            return "Password sign-in isn't available for this app."
        case "PASSWORD_RESET_DISABLED":
            return "Password reset isn't available for this app."
        case "FAILED_TO_CREATE_SESSION":
            return "Couldn't start a session. Please try again."
        default:
            break
        }
        if lowerMessage.contains("already exists") || lowerMessage.contains("already registered") {
            return "An account with this email already exists. Sign in instead."
        }
        if lowerMessage.contains("not verified") {
            return "Please verify your email before signing in."
        }
        if lowerMessage.contains("too many") {
            return "Too many attempts. Please wait a moment, then request a new code."
        }
        if lowerMessage.contains("expired") && (lowerMessage.contains("otp") || lowerMessage.contains("code")) {
            return "That code has expired. Tap Resend to get a new code."
        }
        if (lowerMessage.contains("otp") || lowerMessage.contains("code") || lowerMessage.contains("verification")) &&
            (lowerMessage.contains("invalid") || lowerMessage.contains("incorrect")) {
            return "That code isn't right. Check the 6-digit code and try again."
        }
        if lowerMessage.contains("password") && lowerMessage.contains("incorrect") {
            return "Incorrect email or password. Please try again."
        }
        switch httpStatus {
        case 429:
            return "Too many attempts. Please wait a moment, then request a new code."
        case 401, 403:
            return "Couldn't sign in with those details. Please try again."
        default:
            if let serverMessage = serverMessage, !serverMessage.isEmpty {
                return serverMessage
            }
            return "Something went wrong. Please try again."
        }
    }

    private func parseJsonObject(_ raw: String?) -> [String: Any]? {
        let text = raw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if text.isEmpty || text == "null" { return nil }
        guard let data = text.data(using: .utf8) else { return nil }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }

    private func parseUser(_ json: [String: Any]?) -> AuthUser? {
        guard let json = json,
              let id = stringValue(json, "id"),
              let email = stringValue(json, "email") else { return nil }
        let verified = (json["emailVerified"] as? Bool)
            ?? (json["emailVerified"] as? NSNumber)?.boolValue
            ?? false
        return AuthUser(
            id: id,
            name: stringValue(json, "name") ?? "",
            email: email,
            emailVerified: verified
        )
    }

    private func stringValue(_ json: [String: Any], _ key: String) -> String? {
        guard let raw = json[key], !(raw is NSNull) else { return nil }
        let string: String
        if let value = raw as? String {
            string = value
        } else if let value = raw as? NSNumber {
            string = value.stringValue
        } else {
            string = String(describing: raw)
        }
        let trimmed = string.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private func normalizeEmail(_ email: String) -> String {
        email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private func applySetCookies(existing: [String: String], setCookieHeaders: [String]) -> [String: String] {
        var cookies = existing
        for header in setCookieHeaders {
            let parts = header.components(separatedBy: ";")
            guard let first = parts.first?.trimmingCharacters(in: .whitespacesAndNewlines),
                  let separator = first.firstIndex(of: "=") else { continue }
            let name = String(first[..<separator]).trimmingCharacters(in: .whitespacesAndNewlines)
            let value = String(first[first.index(after: separator)...]).trimmingCharacters(in: .whitespacesAndNewlines)
            if name.isEmpty { continue }

            var expired = value.isEmpty
            var maxAgeSeen = false
            for attribute in parts.dropFirst() {
                let trimmed = attribute.trimmingCharacters(in: .whitespacesAndNewlines)
                let pieces = trimmed.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                guard let keyPart = pieces.first else { continue }
                let key = keyPart.trimmingCharacters(in: .whitespaces).lowercased()
                let attrValue = pieces.count > 1
                    ? partsValue(pieces[1])
                    : ""
                if key == "max-age" {
                    if let maxAge = Int64(attrValue) {
                        maxAgeSeen = true
                        if maxAge <= 0 { expired = true }
                    }
                } else if key == "expires" {
                    if let expires = parseCookieDate(attrValue), expires <= currentMillis() {
                        expired = true
                    }
                }
            }
            if !maxAgeSeen && value.isEmpty {
                expired = true
            }
            if expired {
                cookies.removeValue(forKey: name)
            } else {
                cookies[name] = value
            }
        }
        return cookies
    }

    private func partsValue(_ substring: Substring) -> String {
        substring.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func parseCookieDate(_ value: String) -> Int64? {
        let formats = [
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
        ]
        for pattern in formats {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.timeZone = TimeZone(identifier: "GMT")
            formatter.dateFormat = pattern
            formatter.isLenient = true
            if let date = formatter.date(from: value) {
                return Int64(date.timeIntervalSince1970 * 1000)
            }
        }
        return nil
    }

    private func currentMillis() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    private struct ApiResponse {
        let code: Int
        let body: String
        let setCookies: [String]
        let jwtHeader: String?
    }

    private static let expiredSessionCodes: Set<String> = [
        "INVALID_TOKEN",
        "TOKEN_EXPIRED",
        "SESSION_EXPIRED",
    ]
}
