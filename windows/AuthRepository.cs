using System.Globalization;
using System.IO;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace DanielsMusic;

public sealed class AuthUser
{
    public string Id { get; set; } = "";
    public string Name { get; set; } = "";
    public string Email { get; set; } = "";
    public bool EmailVerified { get; set; }
}

public sealed class StoredAuthSession
{
    public AuthUser User { get; set; } = new();
    public Dictionary<string, string> Cookies { get; set; } = new();
}

public sealed class SignUpOutcome
{
    public AuthUser User { get; init; } = new();
    public bool SignedIn { get; init; }
}

public sealed class VerifyEmailOutcome
{
    public AuthUser User { get; init; } = new();
    public bool SignedIn { get; init; }
}

public enum OtpType
{
    EmailVerification,
    SignIn,
    ForgetPassword,
}

public sealed class AuthException : Exception
{
    public string? Code { get; }
    public bool IsNetwork { get; }
    public int? HttpStatus { get; }

    public AuthException(
        string? code,
        string message,
        bool isNetwork = false,
        int? httpStatus = null)
        : base(message)
    {
        Code = code;
        IsNetwork = isNetwork;
        HttpStatus = httpStatus;
    }
}

public sealed class AuthSessionStore
{
    private readonly string _path;

    public AuthSessionStore(string? path = null)
    {
        var appDirectory = new LibraryStore().AppDirectory;
        _path = path ?? Path.Combine(appDirectory, "auth.dat");
    }

    public StoredAuthSession? Load()
    {
        try
        {
            if (!File.Exists(_path)) return null;
            var protectedBytes = File.ReadAllBytes(_path);
            var bytes = ProtectedData.Unprotect(
                protectedBytes,
                null,
                DataProtectionScope.CurrentUser
            );
            var session = JsonSerializer.Deserialize<StoredAuthSession>(bytes);
            if (session?.User == null || string.IsNullOrWhiteSpace(session.User.Id))
            {
                Clear();
                return null;
            }
            session.Cookies ??= new Dictionary<string, string>();
            return session;
        }
        catch
        {
            Clear();
            return null;
        }
    }

    public void Save(StoredAuthSession session)
    {
        try
        {
            var directory = Path.GetDirectoryName(_path);
            if (!string.IsNullOrEmpty(directory)) Directory.CreateDirectory(directory);
            var bytes = JsonSerializer.SerializeToUtf8Bytes(session);
            var protectedBytes = ProtectedData.Protect(
                bytes,
                null,
                DataProtectionScope.CurrentUser
            );
            File.WriteAllBytes(_path, protectedBytes);
        }
        catch
        {
            // Encryption is best effort; the in-memory session keeps working.
        }
    }

    public void Clear()
    {
        try
        {
            if (File.Exists(_path)) File.Delete(_path);
        }
        catch
        {
            // Ignore file cleanup errors.
        }
    }
}

public sealed class NeonAuthRepository
{
    private sealed class ApiResponse
    {
        public int Code { get; init; }
        public string Body { get; init; } = "";
        public List<string> SetCookies { get; init; } = new();
        public string? JwtHeader { get; init; }
    }

    private static readonly HashSet<string> ExpiredSessionCodes = new(StringComparer.Ordinal)
    {
        "INVALID_TOKEN",
        "TOKEN_EXPIRED",
        "SESSION_EXPIRED",
    };

    private readonly string? _baseUrl;
    private readonly AuthSessionStore _store;
    private readonly object _sessionLock = new();
    private StoredAuthSession? _session;
    private long _sessionEpoch;
    private readonly HttpClient _http;
    private readonly HttpClient _revokeHttp;

    public bool IsConfigured => _baseUrl != null;

    public NeonAuthRepository()
    {
        _store = new AuthSessionStore();
        var rawBase = AppConfig.NeonAuthUrl
            .Trim()
            .TrimEnd('/');
        string? resolvedBase = null;
        if (Uri.TryCreate(rawBase, UriKind.Absolute, out var parsed) &&
            (parsed.Scheme == Uri.UriSchemeHttp || parsed.Scheme == Uri.UriSchemeHttps) &&
            !string.IsNullOrWhiteSpace(parsed.Host))
        {
            resolvedBase = rawBase;
        }
        _baseUrl = resolvedBase;

        _http = CreateClient(TimeSpan.FromSeconds(20));
        _revokeHttp = CreateClient(TimeSpan.FromSeconds(5));
        _session = _store.Load();
    }

    private static HttpClient CreateClient(TimeSpan timeout)
    {
        var handler = new HttpClientHandler
        {
            UseCookies = false,
            AllowAutoRedirect = true,
        };
        var client = new HttpClient(handler)
        {
            Timeout = timeout,
        };
        return client;
    }

    public AuthUser? CachedUser()
    {
        lock (_sessionLock)
        {
            return _session?.User;
        }
    }

    public bool HasStoredSession()
    {
        lock (_sessionLock)
        {
            return _session != null && _session.Cookies.Count > 0;
        }
    }

    public async Task<SignUpOutcome> SignUpAsync(
        string name,
        string email,
        string password,
        CancellationToken cancellationToken = default)
    {
        var epoch = CurrentEpoch();
        var body = new Dictionary<string, object>
        {
            ["name"] = name.Trim(),
            ["email"] = NormalizeEmail(email),
            ["password"] = password,
        };
        var response = await SendAsync(
            HttpMethod.Post,
            "/sign-up/email",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
        var root = ParseJsonObject(response.Body);
        var userObject = root.HasValue ? GetObject(root.Value, "user") : null;
        var user = ParseUser(userObject);
        if (user == null)
        {
            throw new AuthException(null, "Unexpected response from the server.");
        }
        var hasSessionCookie = ApplySetCookies(
            new Dictionary<string, string>(),
            response.SetCookies
        ).Count > 0;
        var signedIn = user.EmailVerified && hasSessionCookie;
        if (signedIn)
        {
            cancellationToken.ThrowIfCancellationRequested();
            CommitSession(user, response.SetCookies, replaceCookies: true, epoch);
        }
        return new SignUpOutcome { User = user, SignedIn = signedIn };
    }

    public async Task<AuthUser> SignInWithPasswordAsync(
        string email,
        string password,
        CancellationToken cancellationToken = default)
    {
        var epoch = CurrentEpoch();
        var body = new Dictionary<string, object>
        {
            ["email"] = NormalizeEmail(email),
            ["password"] = password,
        };
        var response = await SendAsync(
            HttpMethod.Post,
            "/sign-in/email",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
        var root = ParseJsonObject(response.Body);
        var userObject = root.HasValue ? GetObject(root.Value, "user") : null;
        var user = ParseUser(userObject);
        if (user == null)
        {
            throw new AuthException(null, "Unexpected response from the server.");
        }
        if (!user.EmailVerified)
        {
            throw new AuthException(
                "EMAIL_NOT_VERIFIED",
                "Please verify your email before signing in.",
                httpStatus: response.Code
            );
        }
        var temporaryCookies = ApplySetCookies(
            new Dictionary<string, string>(),
            response.SetCookies
        );
        if (temporaryCookies.Count == 0)
        {
            throw new AuthException(
                "FAILED_TO_CREATE_SESSION",
                "Couldn't start a session. Please try again.",
                httpStatus: response.Code
            );
        }
        cancellationToken.ThrowIfCancellationRequested();
        CommitSession(user, response.SetCookies, replaceCookies: true, epoch);
        return user;
    }

    /// <summary>
    /// Validates the email/password pair and discards the temporary password
    /// session. The caller then sends a sign-in OTP and completes sign-in with
    /// the 6-digit email code.
    /// </summary>
    public async Task<AuthUser> VerifyPasswordForSignInCodeAsync(
        string email,
        string password,
        CancellationToken cancellationToken = default)
    {
        var body = new Dictionary<string, object>
        {
            ["email"] = NormalizeEmail(email),
            ["password"] = password,
        };
        var response = await SendAsync(
            HttpMethod.Post,
            "/sign-in/email",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
        var root = ParseJsonObject(response.Body);
        var userObject = root.HasValue ? GetObject(root.Value, "user") : null;
        var user = ParseUser(userObject);
        if (user == null)
        {
            throw new AuthException(null, "Unexpected response from the server.");
        }
        if (!user.EmailVerified)
        {
            throw new AuthException(
                "EMAIL_NOT_VERIFIED",
                "Please verify your email before signing in.",
                httpStatus: response.Code
            );
        }
        var temporaryCookies = ApplySetCookies(
            new Dictionary<string, string>(),
            response.SetCookies
        );
        if (temporaryCookies.Count == 0)
        {
            throw new AuthException(
                "FAILED_TO_CREATE_SESSION",
                "Couldn't start a session. Please try again.",
                httpStatus: response.Code
            );
        }
        try
        {
            await SendAsync(
                HttpMethod.Post,
                "/sign-out",
                new Dictionary<string, object>(),
                withCookies: true,
                cookiesOverride: temporaryCookies,
                useRevokeClient: true,
                cancellationToken: cancellationToken
            );
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch
        {
            // Ignore revocation failures; the local session is not saved either way.
        }
        return user;
    }

    public async Task SendVerificationOtpAsync(
        string email,
        OtpType type,
        CancellationToken cancellationToken = default)
    {
        var typeValue = type switch
        {
            OtpType.EmailVerification => "email-verification",
            OtpType.SignIn => "sign-in",
            OtpType.ForgetPassword => "forget-password",
            _ => "email-verification",
        };
        var body = new Dictionary<string, object>
        {
            ["email"] = NormalizeEmail(email),
            ["type"] = typeValue,
        };
        await SendAsync(
            HttpMethod.Post,
            "/email-otp/send-verification-otp",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
    }

    public async Task<VerifyEmailOutcome> VerifyEmailOtpAsync(
        string email,
        string otp,
        CancellationToken cancellationToken = default)
    {
        var epoch = CurrentEpoch();
        var body = new Dictionary<string, object>
        {
            ["email"] = NormalizeEmail(email),
            ["otp"] = otp.Trim(),
        };
        var response = await SendAsync(
            HttpMethod.Post,
            "/email-otp/verify-email",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
        var root = ParseJsonObject(response.Body);
        var userObject = root.HasValue ? GetObject(root.Value, "user") : null;
        var user = ParseUser(userObject);
        if (user == null)
        {
            throw new AuthException(null, "Unexpected response from the server.");
        }
        var appliedCookies = ApplySetCookies(
            new Dictionary<string, string>(),
            response.SetCookies
        );
        var signedIn = appliedCookies.Count > 0;
        if (signedIn)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var updated = new StoredAuthSession
            {
                User = user,
                Cookies = appliedCookies,
            };
            if (!SaveSessionIfEpoch(updated, epoch))
            {
                throw new OperationCanceledException();
            }
        }
        return new VerifyEmailOutcome { User = user, SignedIn = signedIn };
    }

    public Task RequestPasswordResetOtpAsync(
        string email,
        CancellationToken cancellationToken = default) =>
        SendVerificationOtpAsync(email, OtpType.ForgetPassword, cancellationToken);

    public async Task ResetPasswordWithOtpAsync(
        string email,
        string otp,
        string newPassword,
        CancellationToken cancellationToken = default)
    {
        var body = new Dictionary<string, object>
        {
            ["email"] = NormalizeEmail(email),
            ["otp"] = otp.Trim(),
            ["password"] = newPassword,
        };
        await SendAsync(
            HttpMethod.Post,
            "/email-otp/reset-password",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
    }

    public async Task<AuthUser> SignInWithEmailOtpAsync(
        string email,
        string otp,
        string? name = null,
        CancellationToken cancellationToken = default)
    {
        var epoch = CurrentEpoch();
        var body = new Dictionary<string, object>
        {
            ["email"] = NormalizeEmail(email),
            ["otp"] = otp.Trim(),
        };
        var trimmedName = name?.Trim() ?? "";
        if (trimmedName.Length > 0)
        {
            body["name"] = trimmedName;
        }
        var response = await SendAsync(
            HttpMethod.Post,
            "/sign-in/email-otp",
            body,
            withCookies: false,
            cancellationToken: cancellationToken
        );
        var root = ParseJsonObject(response.Body);
        var userObject = root.HasValue ? GetObject(root.Value, "user") : null;
        var user = ParseUser(userObject);
        if (user == null)
        {
            throw new AuthException(null, "Unexpected response from the server.");
        }
        var temporaryCookies = ApplySetCookies(
            new Dictionary<string, string>(),
            response.SetCookies
        );
        if (temporaryCookies.Count == 0)
        {
            throw new AuthException(
                "FAILED_TO_CREATE_SESSION",
                "Couldn't start a session. Please try again.",
                httpStatus: response.Code
            );
        }
        cancellationToken.ThrowIfCancellationRequested();
        CommitSession(user, response.SetCookies, replaceCookies: true, epoch);
        return user;
    }

    public async Task<AuthUser?> RestoreSessionAsync(
        CancellationToken cancellationToken = default)
    {
        var epoch = CurrentEpoch();
        var current = CurrentSession();
        if (current == null) return null;
        if (current.Cookies.Count == 0)
        {
            ClearLocalSession();
            return null;
        }
        try
        {
            var response = await SendAsync(
                HttpMethod.Get,
                "/get-session",
                body: null,
                withCookies: true,
                cancellationToken: cancellationToken
            );
            var root = ParseJsonObject(response.Body);
            var userObject = root.HasValue ? GetObject(root.Value, "user") : null;
            if (userObject == null && root.HasValue)
            {
                var dataObject = GetObject(root.Value, "data");
                if (dataObject.HasValue) userObject = GetObject(dataObject.Value, "user");
            }
            var user = ParseUser(userObject);
            if (user == null)
            {
                ClearLocalSession();
                return null;
            }
            cancellationToken.ThrowIfCancellationRequested();
            var mergedCookies = ApplySetCookies(current.Cookies, response.SetCookies);
            var updated = new StoredAuthSession
            {
                User = user,
                Cookies = mergedCookies,
            };
            return SaveSessionIfEpoch(updated, epoch) ? user : null;
        }
        catch (AuthException error)
        {
            if (!error.IsNetwork &&
                (error.HttpStatus == 401 ||
                 ExpiredSessionCodes.Contains(error.Code ?? "")))
            {
                ClearLocalSession();
                return null;
            }
            throw;
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch (Exception)
        {
            throw new AuthException(null, "Something went wrong. Please try again.");
        }
    }

    public async Task<string> GetJwtAsync(CancellationToken cancellationToken = default)
    {
        var epoch = CurrentEpoch();
        var current = CurrentSession();
        if (current == null || current.Cookies.Count == 0)
        {
            throw new AuthException(
                "SESSION_EXPIRED",
                "Your session has expired. Please sign in again."
            );
        }
        var response = await SendAsync(
            HttpMethod.Get,
            "/get-session",
            body: null,
            withCookies: true,
            cancellationToken: cancellationToken
        );
        var mergedCookies = ApplySetCookies(current.Cookies, response.SetCookies);
        var root = ParseJsonObject(response.Body);
        if (!root.HasValue)
        {
            ClearLocalSession();
            throw new AuthException(
                "SESSION_EXPIRED",
                "Your session has expired. Please sign in again."
            );
        }
        var dataObject = GetObject(root.Value, "data");
        var userObject = GetObject(root.Value, "user");
        if (!userObject.HasValue && dataObject.HasValue)
        {
            userObject = GetObject(dataObject.Value, "user");
        }
        var sessionObject = GetObject(root.Value, "session");
        if (!sessionObject.HasValue && dataObject.HasValue)
        {
            sessionObject = GetObject(dataObject.Value, "session");
        }
        if (!userObject.HasValue && !sessionObject.HasValue)
        {
            ClearLocalSession();
            throw new AuthException(
                "SESSION_EXPIRED",
                "Your session has expired. Please sign in again."
            );
        }
        var updatedUser = ParseUser(userObject) ?? current.User;
        string? jwt = !string.IsNullOrWhiteSpace(response.JwtHeader)
            ? response.JwtHeader
            : (sessionObject.HasValue
                ? (StringValue(sessionObject.Value, "token")
                   ?? StringValue(sessionObject.Value, "access_token"))
                : null);
        jwt ??= StringValue(root.Value, "token");
        if (string.IsNullOrWhiteSpace(jwt))
        {
            throw new AuthException(
                "JWT_UNAVAILABLE",
                "Couldn't get a sync token. Please try again."
            );
        }
        cancellationToken.ThrowIfCancellationRequested();
        var updated = new StoredAuthSession
        {
            User = updatedUser,
            Cookies = mergedCookies,
        };
        if (!SaveSessionIfEpoch(updated, epoch))
        {
            throw new AuthException(
                "SESSION_EXPIRED",
                "Your session has expired. Please sign in again."
            );
        }
        return jwt;
    }

    public StoredAuthSession? DetachLocalSession() => ClearLocalSession();

    public async Task RevokeDetachedSessionAsync(StoredAuthSession? detached)
    {
        if (detached == null || detached.Cookies.Count == 0 || !IsConfigured) return;
        try
        {
            await SendAsync(
                HttpMethod.Post,
                "/sign-out",
                new Dictionary<string, object>(),
                withCookies: true,
                cookiesOverride: detached.Cookies,
                useRevokeClient: true,
                cancellationToken: CancellationToken.None
            );
        }
        catch
        {
            // Best effort; local sign-out already succeeded.
        }
    }

    public StoredAuthSession? ClearLocalSession()
    {
        lock (_sessionLock)
        {
            _sessionEpoch++;
            var previous = _session;
            _session = null;
            _store.Clear();
            return previous;
        }
    }

    private long CurrentEpoch()
    {
        lock (_sessionLock)
        {
            return _sessionEpoch;
        }
    }

    private StoredAuthSession? CurrentSession()
    {
        lock (_sessionLock)
        {
            return _session;
        }
    }

    private void CommitSession(
        AuthUser user,
        List<string> setCookies,
        bool replaceCookies,
        long epoch)
    {
        var baseCookies = replaceCookies
            ? new Dictionary<string, string>()
            : (CurrentSession()?.Cookies ?? new Dictionary<string, string>());
        var updated = new StoredAuthSession
        {
            User = user,
            Cookies = ApplySetCookies(baseCookies, setCookies),
        };
        if (!SaveSessionIfEpoch(updated, epoch))
        {
            throw new OperationCanceledException();
        }
    }

    private bool SaveSessionIfEpoch(StoredAuthSession updated, long expectedEpoch)
    {
        lock (_sessionLock)
        {
            if (_sessionEpoch != expectedEpoch) return false;
            _session = updated;
            _store.Save(updated);
            return true;
        }
    }

    private async Task<ApiResponse> SendAsync(
        HttpMethod method,
        string path,
        object? body,
        bool withCookies,
        Dictionary<string, string>? cookiesOverride = null,
        bool useRevokeClient = false,
        CancellationToken cancellationToken = default)
    {
        if (_baseUrl == null)
        {
            throw new AuthException(
                "AUTH_NOT_CONFIGURED",
                "Account sign-in isn't configured in this build."
            );
        }
        var url = _baseUrl + path;
        using var request = new HttpRequestMessage(method, url);
        request.Headers.TryAddWithoutValidation("Accept", "application/json");
        request.Headers.TryAddWithoutValidation("Origin", "http://localhost:3000");
        request.Headers.TryAddWithoutValidation("User-Agent", AppConfig.UserAgent);
        if (body != null)
        {
            var json = JsonSerializer.Serialize(body);
            request.Content = new StringContent(json, Encoding.UTF8, "application/json");
        }
        if (withCookies)
        {
            var cookies = cookiesOverride ?? (CurrentSession()?.Cookies ?? new Dictionary<string, string>());
            if (cookies.Count > 0)
            {
                var header = string.Join(
                    "; ",
                    cookies.OrderBy(pair => pair.Key, StringComparer.Ordinal)
                        .Select(pair => $"{pair.Key}={pair.Value}")
                );
                request.Headers.TryAddWithoutValidation("Cookie", header);
            }
        }

        var client = useRevokeClient ? _revokeHttp : _http;
        HttpResponseMessage response;
        try
        {
            response = await client.SendAsync(
                request,
                HttpCompletionOption.ResponseContentRead,
                cancellationToken
            );
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            throw;
        }
        catch (OperationCanceledException)
        {
            throw new AuthException(
                "NETWORK_ERROR",
                "No internet connection. Check your connection and try again.",
                isNetwork: true
            );
        }
        catch (HttpRequestException)
        {
            throw new AuthException(
                "NETWORK_ERROR",
                "No internet connection. Check your connection and try again.",
                isNetwork: true
            );
        }
        catch (Exception)
        {
            throw new AuthException(
                "NETWORK_ERROR",
                "No internet connection. Check your connection and try again.",
                isNetwork: true
            );
        }

        using (response)
        {
            var responseBody = await response.Content.ReadAsStringAsync(cancellationToken);
            var setCookies = new List<string>();
            if (response.Headers.TryGetValues("Set-Cookie", out var cookieValues))
            {
                setCookies.AddRange(cookieValues);
            }
            string? jwtHeader = null;
            if (response.Headers.TryGetValues("set-auth-jwt", out var jwtValues))
            {
                jwtHeader = jwtValues.FirstOrDefault()?.Trim();
                if (string.IsNullOrEmpty(jwtHeader)) jwtHeader = null;
            }
            var apiResponse = new ApiResponse
            {
                Code = (int)response.StatusCode,
                Body = responseBody,
                SetCookies = setCookies,
                JwtHeader = jwtHeader,
            };
            if (apiResponse.Code < 200 || apiResponse.Code >= 300)
            {
                throw ErrorFromResponse(apiResponse);
            }
            return apiResponse;
        }
    }

    private static AuthException ErrorFromResponse(ApiResponse response)
    {
        var root = ParseJsonObject(response.Body);
        string? code = null;
        string? serverMessage = null;
        if (root.HasValue)
        {
            code = StringValue(root.Value, "code");
            serverMessage = StringValue(root.Value, "message");
            var errorObject = GetObject(root.Value, "error");
            if (errorObject.HasValue)
            {
                code ??= StringValue(errorObject.Value, "code");
                serverMessage ??= StringValue(errorObject.Value, "message");
            }
        }
        serverMessage ??= TrimmedPlainText(response.Body);
        return new AuthException(
            code,
            FriendlyMessage(code, serverMessage, response.Code),
            httpStatus: response.Code
        );
    }

    private static string? TrimmedPlainText(string raw)
    {
        var trimmed = raw.Trim();
        if (trimmed.Length == 0 || trimmed.Length > 240) return null;
        if (trimmed.StartsWith('{') || trimmed.StartsWith('[') || trimmed.StartsWith('<')) return null;
        return trimmed;
    }

    private static string FriendlyMessage(string? code, string? serverMessage, int httpStatus)
    {
        var lowerMessage = serverMessage?.ToLowerInvariant() ?? "";
        var lowerCode = code?.ToLowerInvariant() ?? "";
        if (lowerMessage.Contains("expired") &&
            (lowerCode.Contains("otp") || lowerMessage.Contains("code") || lowerMessage.Contains("otp")))
        {
            return "That code has expired. Tap Resend to get a new code.";
        }
        switch (code)
        {
            case "INVALID_EMAIL_OR_PASSWORD":
                return "Incorrect email or password. Please try again.";
            case "EMAIL_NOT_VERIFIED":
                return "Please verify your email before signing in.";
            case "USER_ALREADY_EXISTS":
            case "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL":
                return "An account with this email already exists. Sign in instead.";
            case "PASSWORD_TOO_SHORT":
                return "Password must be at least 8 characters long.";
            case "PASSWORD_TOO_LONG":
                return "That password is too long. Please choose a shorter one.";
            case "INVALID_EMAIL":
                return "Please enter a valid email address.";
            case "INVALID_PASSWORD":
                return "Please enter your password.";
            case "INVALID_OTP":
                return "That code isn't right. Check the 6-digit code and try again.";
            case "OTP_EXPIRED":
                return "That code has expired. Tap Resend to get a new code.";
            case "TOO_MANY_ATTEMPTS":
                return "Too many attempts. Please wait a moment, then request a new code.";
            case "EMAIL_ALREADY_VERIFIED":
                return "This email is already verified. You can sign in.";
            case "INVALID_TOKEN":
            case "TOKEN_EXPIRED":
                return "That verification code or link is no longer valid. Request a new code.";
            case "INVALID_ORIGIN":
            case "MISSING_ORIGIN":
            case "MISSING_OR_NULL_ORIGIN":
                return "This app isn't allowed to sign in with the current account configuration.";
            case "EMAIL_PASSWORD_SIGN_UP_DISABLED":
                return "Account sign-up is disabled for this app.";
            case "EMAIL_PASSWORD_SIGN_IN_DISABLED":
                return "Password sign-in isn't available for this app.";
            case "PASSWORD_RESET_DISABLED":
                return "Password reset isn't available for this app.";
            case "FAILED_TO_CREATE_SESSION":
                return "Couldn't start a session. Please try again.";
        }
        if (lowerMessage.Contains("already exists") || lowerMessage.Contains("already registered"))
        {
            return "An account with this email already exists. Sign in instead.";
        }
        if (lowerMessage.Contains("not verified"))
        {
            return "Please verify your email before signing in.";
        }
        if (lowerMessage.Contains("too many"))
        {
            return "Too many attempts. Please wait a moment, then request a new code.";
        }
        if (lowerMessage.Contains("expired") &&
            (lowerMessage.Contains("otp") || lowerMessage.Contains("code")))
        {
            return "That code has expired. Tap Resend to get a new code.";
        }
        if ((lowerMessage.Contains("otp") ||
             lowerMessage.Contains("code") ||
             lowerMessage.Contains("verification")) &&
            (lowerMessage.Contains("invalid") || lowerMessage.Contains("incorrect")))
        {
            return "That code isn't right. Check the 6-digit code and try again.";
        }
        if (lowerMessage.Contains("password") && lowerMessage.Contains("incorrect"))
        {
            return "Incorrect email or password. Please try again.";
        }
        switch (httpStatus)
        {
            case 429:
                return "Too many attempts. Please wait a moment, then request a new code.";
            case 401:
            case 403:
                return "Couldn't sign in with those details. Please try again.";
        }
        if (!string.IsNullOrWhiteSpace(serverMessage)) return serverMessage;
        return "Something went wrong. Please try again.";
    }

    private static JsonElement? ParseJsonObject(string? raw)
    {
        var text = raw?.Trim() ?? "";
        if (text.Length == 0 || text == "null") return null;
        try
        {
            using var document = JsonDocument.Parse(text);
            if (document.RootElement.ValueKind != JsonValueKind.Object) return null;
            return document.RootElement.Clone();
        }
        catch
        {
            return null;
        }
    }

    private static JsonElement? GetObject(JsonElement element, string key)
    {
        if (element.ValueKind != JsonValueKind.Object) return null;
        if (!element.TryGetProperty(key, out var value)) return null;
        return value.ValueKind == JsonValueKind.Object ? value : null;
    }

    private static string? StringValue(JsonElement element, string key)
    {
        if (element.ValueKind != JsonValueKind.Object) return null;
        if (!element.TryGetProperty(key, out var raw)) return null;
        string? value = raw.ValueKind switch
        {
            JsonValueKind.String => raw.GetString(),
            JsonValueKind.Number => raw.GetRawText(),
            JsonValueKind.True => "true",
            JsonValueKind.False => "false",
            _ => null,
        };
        if (value == null) return null;
        var trimmed = value.Trim();
        return trimmed.Length == 0 ? null : trimmed;
    }

    private static AuthUser? ParseUser(JsonElement? element)
    {
        if (!element.HasValue) return null;
        var id = StringValue(element.Value, "id");
        var email = StringValue(element.Value, "email");
        if (id == null || email == null) return null;
        var verified = false;
        if (element.Value.TryGetProperty("emailVerified", out var verifiedElement))
        {
            verified = verifiedElement.ValueKind switch
            {
                JsonValueKind.True => true,
                JsonValueKind.Number => verifiedElement.TryGetInt64(out var number) && number != 0,
                JsonValueKind.String => string.Equals(
                    verifiedElement.GetString(),
                    "true",
                    StringComparison.OrdinalIgnoreCase
                ),
                _ => false,
            };
        }
        return new AuthUser
        {
            Id = id,
            Name = StringValue(element.Value, "name") ?? "",
            Email = email,
            EmailVerified = verified,
        };
    }

    private static string NormalizeEmail(string email) =>
        email.Trim().ToLowerInvariant();

    private static Dictionary<string, string> ApplySetCookies(
        IReadOnlyDictionary<string, string> existing,
        IEnumerable<string> setCookieHeaders)
    {
        var cookies = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (var pair in existing)
        {
            cookies[pair.Key] = pair.Value;
        }
        foreach (var header in setCookieHeaders)
        {
            var parts = header.Split(';');
            if (parts.Length == 0) continue;
            var first = parts[0].Trim();
            var separator = first.IndexOf('=');
            if (separator <= 0) continue;
            var name = first[..separator].Trim();
            var value = first[(separator + 1)..].Trim();
            if (name.Length == 0) continue;

            var expired = value.Length == 0;
            var maxAgeSeen = false;
            foreach (var attribute in parts.Skip(1))
            {
                var trimmed = attribute.Trim();
                var pieces = trimmed.Split('=', 2);
                var key = pieces[0].Trim().ToLowerInvariant();
                var attributeValue = pieces.Length > 1 ? pieces[1].Trim() : "";
                if (key == "max-age")
                {
                    if (long.TryParse(attributeValue, out var maxAge))
                    {
                        maxAgeSeen = true;
                        if (maxAge <= 0) expired = true;
                    }
                }
                else if (key == "expires")
                {
                    if (DateTimeOffset.TryParse(
                            attributeValue,
                            CultureInfo.InvariantCulture,
                            DateTimeStyles.AssumeUniversal,
                            out var expires) &&
                        expires <= DateTimeOffset.UtcNow)
                    {
                        expired = true;
                    }
                }
            }
            if (!maxAgeSeen && value.Length == 0) expired = true;
            if (expired)
            {
                cookies.Remove(name);
            }
            else
            {
                cookies[name] = value;
            }
        }
        return cookies;
    }
}
