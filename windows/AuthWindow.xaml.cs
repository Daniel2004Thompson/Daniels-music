using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;

namespace DanielsMusic;

public partial class AuthWindow : Window
{
    private enum Screen
    {
        SignIn,
        SignUp,
        VerifyEmail,
        VerifySignIn,
        ForgotPassword,
        ResetPassword,
    }

    private readonly NeonAuthRepository _repository;
    private readonly DispatcherTimer _cooldownTimer;
    private Screen _screen = Screen.SignIn;
    private bool _busy;
    private bool _closed;
    private CancellationTokenSource? _authCts;
    private int _cooldown;
    private string _pendingEmail = "";
    private string _pendingName = "";
    private string _pendingPassword = "";
    private OtpType? _pendingPurpose;

    public AuthUser? AuthenticatedUser { get; private set; }

    public AuthWindow(NeonAuthRepository repository)
    {
        _repository = repository;
        InitializeComponent();
        VersionText.Text = $"v{AppConfig.AppVersion} · Neon account";
        _cooldownTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromSeconds(1),
        };
        _cooldownTimer.Tick += CooldownTimer_Tick;
        Closed += AuthWindow_Closed;
        ShowScreen(Screen.SignIn);
    }

    private void AuthWindow_Closed(object? sender, EventArgs e)
    {
        _closed = true;
        _cooldownTimer.Stop();
        _authCts?.Cancel();
    }

    private static bool IsResendScreen(Screen screen) =>
        screen is Screen.VerifyEmail or Screen.VerifySignIn or Screen.ResetPassword;

    private void ShowScreen(Screen screen, string? email = null)
    {
        _screen = screen;
        StopCooldown();
        ClearMessages();

        NamePanel.Visibility = screen == Screen.SignUp ? Visibility.Visible : Visibility.Collapsed;
        EmailPanel.Visibility = screen is Screen.SignIn or Screen.SignUp or Screen.ForgotPassword
            ? Visibility.Visible
            : Visibility.Collapsed;
        PasswordPanel.Visibility = screen is Screen.SignIn or Screen.SignUp or Screen.ResetPassword
            ? Visibility.Visible
            : Visibility.Collapsed;
        ConfirmPanel.Visibility = screen is Screen.SignUp or Screen.ResetPassword
            ? Visibility.Visible
            : Visibility.Collapsed;
        CodePanel.Visibility = screen is Screen.VerifyEmail or Screen.VerifySignIn or Screen.ResetPassword
            ? Visibility.Visible
            : Visibility.Collapsed;

        if (email != null)
        {
            EmailBox.Text = email;
        }
        CodeBox.Text = "";

        switch (screen)
        {
            case Screen.SignIn:
                TitleText.Text = "Sign in";
                SubtitleText.Text = "Enter your email and password. We'll email a 6-digit code to finish signing in.";
                PrimaryButton.Content = "Sign in";
                SecondaryButton.Content = "Create account";
                SecondaryButton.Visibility = Visibility.Visible;
                TertiaryButton.Content = "Forgot password?";
                TertiaryButton.Visibility = Visibility.Visible;
                break;
            case Screen.SignUp:
                TitleText.Text = "Create account";
                SubtitleText.Text = "Sign up with your email. We'll verify your address with a 6-digit code.";
                PrimaryButton.Content = "Create account";
                SecondaryButton.Content = "I already have an account";
                SecondaryButton.Visibility = Visibility.Visible;
                TertiaryButton.Visibility = Visibility.Collapsed;
                break;
            case Screen.VerifyEmail:
                TitleText.Text = "Verify your email";
                SubtitleText.Text = $"Enter the 6-digit verification code sent to {_pendingEmail}.";
                PrimaryButton.Content = "Verify email";
                SecondaryButton.Visibility = Visibility.Visible;
                TertiaryButton.Content = "Back to sign in";
                TertiaryButton.Visibility = Visibility.Visible;
                break;
            case Screen.VerifySignIn:
                TitleText.Text = "Enter sign-in code";
                SubtitleText.Text = $"Password confirmed. Enter the 6-digit sign-in code sent to {_pendingEmail}.";
                PrimaryButton.Content = "Verify and sign in";
                SecondaryButton.Visibility = Visibility.Visible;
                TertiaryButton.Content = "Back to sign in";
                TertiaryButton.Visibility = Visibility.Visible;
                break;
            case Screen.ForgotPassword:
                TitleText.Text = "Reset password";
                SubtitleText.Text = "Enter your email and we'll send a 6-digit reset code.";
                PrimaryButton.Content = "Send reset code";
                SecondaryButton.Visibility = Visibility.Collapsed;
                TertiaryButton.Content = "Back to sign in";
                TertiaryButton.Visibility = Visibility.Visible;
                break;
            case Screen.ResetPassword:
                TitleText.Text = "Choose a new password";
                SubtitleText.Text = $"Enter the 6-digit code sent to {_pendingEmail} and choose a new password.";
                PrimaryButton.Content = "Reset password";
                SecondaryButton.Visibility = Visibility.Visible;
                TertiaryButton.Content = "Back to sign in";
                TertiaryButton.Visibility = Visibility.Visible;
                break;
        }

        UpdateButtons();
        if (screen == Screen.SignUp)
        {
            NameBox.Focus();
        }
        else if (screen is Screen.VerifyEmail or Screen.VerifySignIn or Screen.ResetPassword)
        {
            CodeBox.Focus();
        }
        else if (screen == Screen.ForgotPassword)
        {
            EmailBox.Focus();
        }
        else
        {
            EmailBox.Focus();
        }
    }

    private void UpdateButtons()
    {
        PrimaryButton.IsEnabled = !_busy;
        SecondaryButton.IsEnabled = !_busy && !(IsResendScreen(_screen) && _cooldown > 0);
        TertiaryButton.IsEnabled = !_busy;
        if (IsResendScreen(_screen))
        {
            SecondaryButton.Content = _cooldown > 0
                ? $"Resend code ({_cooldown}s)"
                : "Resend code";
        }
    }

    private void SetBusy(bool value)
    {
        _busy = value;
        UpdateButtons();
    }

    private CancellationTokenSource? BeginRequest()
    {
        if (_busy) return null;
        _authCts?.Cancel();
        _authCts?.Dispose();
        _authCts = new CancellationTokenSource();
        SetBusy(true);
        return _authCts;
    }

    private void FinishRequest(CancellationTokenSource request)
    {
        if (ReferenceEquals(_authCts, request))
        {
            _authCts = null;
        }
        try
        {
            request.Dispose();
        }
        catch
        {
            // Ignore dispose errors.
        }
        if (!_closed)
        {
            SetBusy(false);
        }
    }

    private void ClearMessages()
    {
        InfoText.Text = "";
        InfoText.Visibility = Visibility.Collapsed;
        ErrorText.Text = "";
        ErrorText.Visibility = Visibility.Collapsed;
    }

    private void ShowInfo(string message)
    {
        InfoText.Text = message;
        InfoText.Visibility = Visibility.Visible;
    }

    private void ShowError(string message)
    {
        ErrorText.Text = message;
        ErrorText.Visibility = Visibility.Visible;
    }

    private void ShowException(Exception error)
    {
        if (error is AuthException authError)
        {
            ShowError(authError.Message);
        }
        else
        {
            ShowError("Something went wrong. Please try again.");
        }
    }

    private void StartCooldown(int seconds)
    {
        _cooldown = seconds;
        UpdateButtons();
        if (seconds > 0)
        {
            _cooldownTimer.Start();
        }
    }

    private void StopCooldown()
    {
        _cooldownTimer.Stop();
        _cooldown = 0;
    }

    private void CooldownTimer_Tick(object? sender, EventArgs e)
    {
        if (_cooldown > 0)
        {
            _cooldown--;
        }
        if (_cooldown <= 0)
        {
            _cooldownTimer.Stop();
        }
        UpdateButtons();
    }

    private void CompleteSignIn(AuthUser user)
    {
        StopCooldown();
        _pendingPassword = "";
        ClearPending();
        AuthenticatedUser = user;
        DialogResult = true;
        Close();
    }

    private void ClearPending()
    {
        _pendingEmail = "";
        _pendingName = "";
        _pendingPassword = "";
        _pendingPurpose = null;
    }

    private void BackToSignIn(string? email = null)
    {
        var targetEmail = email
            ?? (_pendingEmail.Length > 0 ? _pendingEmail : EmailBox.Text.Trim());
        ClearPending();
        ShowScreen(Screen.SignIn, targetEmail);
    }

    private static string NormalizeEmail(string email) => email.Trim().ToLowerInvariant();

    private static void EnsureValidEmail(string email)
    {
        var at = email.IndexOf('@');
        if (at <= 0 || at != email.LastIndexOf('@') || email.Any(char.IsWhiteSpace))
        {
            throw new AuthException(null, "Please enter a valid email address.");
        }
        var domain = email[(at + 1)..];
        if (domain.Length < 3 ||
            !domain.Contains('.') ||
            domain.StartsWith('.') ||
            domain.EndsWith('.'))
        {
            throw new AuthException(null, "Please enter a valid email address.");
        }
    }

    private static void EnsureValidPassword(string password)
    {
        if (password.Length == 0)
        {
            throw new AuthException(null, "Please enter your password.");
        }
        if (password.Length < 8)
        {
            throw new AuthException(null, "Password must be at least 8 characters long.");
        }
    }

    private static string EnsureValidCode(string raw)
    {
        var code = raw.Trim();
        if (code.Length != 6 || !code.All(char.IsDigit))
        {
            throw new AuthException(null, "Enter the 6-digit code from your email.");
        }
        return code;
    }

    private async void PrimaryButton_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        var request = BeginRequest();
        if (request == null) return;
        try
        {
            ClearMessages();
            switch (_screen)
            {
                case Screen.SignIn:
                    await SubmitSignInAsync(request.Token);
                    break;
                case Screen.SignUp:
                    await SubmitSignUpAsync(request.Token);
                    break;
                case Screen.VerifyEmail:
                    await SubmitVerifyEmailAsync(request.Token);
                    break;
                case Screen.VerifySignIn:
                    await SubmitVerifySignInAsync(request.Token);
                    break;
                case Screen.ForgotPassword:
                    await SubmitForgotPasswordAsync(request.Token);
                    break;
                case Screen.ResetPassword:
                    await SubmitResetPasswordAsync(request.Token);
                    break;
            }
        }
        catch (OperationCanceledException)
        {
            // Cancelled by sign-out or window close.
        }
        catch (AuthException error)
        {
            ShowError(error.Message);
        }
        catch (Exception error)
        {
            ShowException(error);
        }
        finally
        {
            FinishRequest(request);
        }
    }

    private async Task SubmitSignInAsync(CancellationToken cancellationToken)
    {
        var email = NormalizeEmail(EmailBox.Text);
        EnsureValidEmail(email);
        var password = PasswordBox.Password;
        EnsureValidPassword(password);

        try
        {
            await _repository.VerifyPasswordForSignInCodeAsync(email, password, cancellationToken);
        }
        catch (AuthException error) when (
            error.Code == "EMAIL_NOT_VERIFIED" ||
            error.Message.Contains("verify your email", StringComparison.OrdinalIgnoreCase))
        {
            _pendingEmail = email;
            _pendingPassword = password;
            _pendingName = "";
            _pendingPurpose = OtpType.EmailVerification;
            await _repository.SendVerificationOtpAsync(email, OtpType.EmailVerification, cancellationToken);
            ShowScreen(Screen.VerifyEmail, email);
            ShowInfo($"We sent a new 6-digit verification code to {email}.");
            StartCooldown(60);
            return;
        }

        await _repository.SendVerificationOtpAsync(email, OtpType.SignIn, cancellationToken);
        _pendingEmail = email;
        _pendingPassword = "";
        _pendingName = "";
        _pendingPurpose = OtpType.SignIn;
        ShowScreen(Screen.VerifySignIn, email);
        ShowInfo($"Password confirmed. We sent a 6-digit sign-in code to {email}.");
        StartCooldown(60);
    }

    private async Task SubmitSignUpAsync(CancellationToken cancellationToken)
    {
        var name = NameBox.Text.Trim();
        if (name.Length == 0)
        {
            throw new AuthException(null, "Please enter your name.");
        }
        var email = NormalizeEmail(EmailBox.Text);
        EnsureValidEmail(email);
        var password = PasswordBox.Password;
        if (password.Length < 8)
        {
            throw new AuthException(null, "Password must be at least 8 characters long.");
        }
        var confirm = ConfirmBox.Password;
        if (confirm.Length == 0)
        {
            throw new AuthException(null, "Please confirm your password.");
        }
        if (password != confirm)
        {
            throw new AuthException(null, "Passwords don't match.");
        }

        var outcome = await _repository.SignUpAsync(name, email, password, cancellationToken);
        if (outcome.SignedIn)
        {
            CompleteSignIn(outcome.User);
            return;
        }
        if (outcome.User.EmailVerified)
        {
            ClearPending();
            ShowScreen(Screen.SignIn, email);
            ShowInfo("Email verified. Please sign in to continue.");
            return;
        }
        _pendingEmail = email;
        _pendingName = name;
        _pendingPassword = password;
        _pendingPurpose = OtpType.EmailVerification;
        ShowScreen(Screen.VerifyEmail, email);
        ShowInfo($"We sent a 6-digit verification code to {email}.");
        StartCooldown(60);
    }

    private async Task SubmitVerifyEmailAsync(CancellationToken cancellationToken)
    {
        var code = EnsureValidCode(CodeBox.Text);
        var email = _pendingEmail;
        var outcome = await _repository.VerifyEmailOtpAsync(email, code, cancellationToken);
        if (outcome.SignedIn)
        {
            CompleteSignIn(outcome.User);
            return;
        }

        var transientPassword = _pendingPassword;
        if (transientPassword.Length > 0)
        {
            try
            {
                var user = await _repository.SignInWithPasswordAsync(
                    email,
                    transientPassword,
                    cancellationToken
                );
                CompleteSignIn(user);
                return;
            }
            catch (OperationCanceledException)
            {
                throw;
            }
            catch (AuthException error)
            {
                ClearPending();
                ShowScreen(Screen.SignIn, email);
                ShowInfo("Email verified. Please sign in to continue.");
                if (error.IsNetwork) ShowError(error.Message);
                return;
            }
        }

        ClearPending();
        ShowScreen(Screen.SignIn, email);
        ShowInfo("Email verified. Please sign in to continue.");
    }

    private async Task SubmitVerifySignInAsync(CancellationToken cancellationToken)
    {
        var code = EnsureValidCode(CodeBox.Text);
        var email = _pendingEmail;
        var at = email.IndexOf('@');
        var prefix = at > 0 ? email[..at].Trim() : "";
        var user = await _repository.SignInWithEmailOtpAsync(
            email,
            code,
            prefix.Length > 0 ? prefix : null,
            cancellationToken
        );
        CompleteSignIn(user);
    }

    private async Task SubmitForgotPasswordAsync(CancellationToken cancellationToken)
    {
        var email = NormalizeEmail(EmailBox.Text);
        EnsureValidEmail(email);
        await _repository.RequestPasswordResetOtpAsync(email, cancellationToken);
        _pendingEmail = email;
        _pendingName = "";
        _pendingPassword = "";
        _pendingPurpose = OtpType.ForgetPassword;
        ShowScreen(Screen.ResetPassword, email);
        ShowInfo($"If an account exists for {email}, we sent a 6-digit reset code.");
        StartCooldown(60);
    }

    private async Task SubmitResetPasswordAsync(CancellationToken cancellationToken)
    {
        var code = EnsureValidCode(CodeBox.Text);
        var newPassword = PasswordBox.Password;
        if (newPassword.Length < 8)
        {
            throw new AuthException(null, "Password must be at least 8 characters long.");
        }
        var confirm = ConfirmBox.Password;
        if (confirm.Length == 0)
        {
            throw new AuthException(null, "Please confirm your password.");
        }
        if (newPassword != confirm)
        {
            throw new AuthException(null, "Passwords don't match.");
        }
        var email = _pendingEmail;
        await _repository.ResetPasswordWithOtpAsync(email, code, newPassword, cancellationToken);
        ClearPending();
        PasswordBox.Password = "";
        ConfirmBox.Password = "";
        ShowScreen(Screen.SignIn, email);
        ShowInfo("Password updated. Sign in with your new password.");
    }

    private async void SecondaryButton_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        if (_screen == Screen.SignIn)
        {
            ClearPending();
            ShowScreen(Screen.SignUp, EmailBox.Text.Trim());
            return;
        }
        if (_screen == Screen.SignUp)
        {
            BackToSignIn(EmailBox.Text.Trim());
            return;
        }
        if (!IsResendScreen(_screen) || _cooldown > 0 || _pendingPurpose == null) return;

        var request = BeginRequest();
        if (request == null) return;
        try
        {
            ClearMessages();
            await _repository.SendVerificationOtpAsync(
                _pendingEmail,
                _pendingPurpose.Value,
                request.Token
            );
            ShowInfo($"We sent a new 6-digit code to {_pendingEmail}.");
            StartCooldown(60);
        }
        catch (OperationCanceledException)
        {
            // Cancelled by sign-out or window close.
        }
        catch (AuthException error)
        {
            ShowError(error.Message);
        }
        catch (Exception error)
        {
            ShowException(error);
        }
        finally
        {
            FinishRequest(request);
        }
    }

    private void TertiaryButton_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        if (_screen == Screen.SignIn)
        {
            ClearPending();
            ShowScreen(Screen.ForgotPassword, EmailBox.Text.Trim());
        }
        else
        {
            BackToSignIn();
        }
    }

    private void CodeBox_PreviewTextInput(object sender, TextCompositionEventArgs e)
    {
        e.Handled = e.Text.Any(character => !char.IsDigit(character));
    }

    private void Window_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key != Key.Enter || _busy) return;
        e.Handled = true;
        if (PrimaryButton.IsEnabled)
        {
            PrimaryButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        }
    }
}
