using System.Windows;

namespace DanielsMusic;

public partial class App : Application
{
    private NeonAuthRepository? _auth;
    private CloudSyncManager? _sync;
    private bool _switchingWindows;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        ShutdownMode = ShutdownMode.OnExplicitShutdown;
        _auth = new NeonAuthRepository();
        _sync = new CloudSyncManager(_auth);

        if (!_auth.IsConfigured)
        {
            ShowMainWindow(user: null, freshSignIn: false);
            return;
        }

        if (_auth.HasStoredSession() && _auth.CachedUser() is AuthUser cached)
        {
            ShowMainWindow(cached, freshSignIn: false);
            _ = RefreshStoredSessionAsync(cached.Id);
            return;
        }

        ShowAuthFlow();
    }

    private void ShowMainWindow(AuthUser? user, bool freshSignIn)
    {
        if (_auth == null || _sync == null) return;
        var window = new MainWindow(_auth, _sync, BeginSignOut);
        window.Closed += (_, _) =>
        {
            if (!_switchingWindows && ReferenceEquals(MainWindow, window))
            {
                Shutdown();
            }
        };
        MainWindow = window;
        window.Show();
        _sync.BindUser(user, freshSignIn);
    }

    private void ShowAuthFlow()
    {
        if (_auth == null || _sync == null)
        {
            Shutdown();
            return;
        }
        _switchingWindows = true;
        if (MainWindow is Window oldWindow)
        {
            MainWindow = null;
            oldWindow.Close();
        }

        var authWindow = new AuthWindow(_auth);
        var authenticated = authWindow.ShowDialog() == true;
        if (authenticated && _auth.CachedUser() is AuthUser user)
        {
            _switchingWindows = false;
            ShowMainWindow(user, freshSignIn: true);
        }
        else
        {
            Shutdown();
        }
    }

    private void BeginSignOut()
    {
        if (_auth == null || _sync == null) return;
        var detachedSession = _auth.DetachLocalSession();
        _sync.BindUser(null, freshSignIn: false);
        if (detachedSession != null)
        {
            _ = _auth.RevokeDetachedSessionAsync(detachedSession);
        }
        ShowAuthFlow();
    }

    private async Task RefreshStoredSessionAsync(string cachedUserId)
    {
        if (_auth == null) return;
        try
        {
            var restored = await _auth.RestoreSessionAsync();
            if (restored == null)
            {
                if (_auth.CachedUser() == null)
                {
                    _sync?.BindUser(null, freshSignIn: false);
                    ShowAuthFlow();
                }
                return;
            }
            if (restored.Id == cachedUserId && _auth.CachedUser() != null)
            {
                // Keep the cloud manager bound to the refreshed user metadata.
                _sync?.BindUser(restored, freshSignIn: false);
            }
        }
        catch (OperationCanceledException)
        {
            // App is shutting down.
        }
        catch (AuthException error)
        {
            // Keep a cached signed-in account during temporary network
            // failures; the rest of the app continues to work offline.
            if (!error.IsNetwork && (error.HttpStatus == 401 || _auth.CachedUser() == null))
            {
                _sync?.BindUser(null, freshSignIn: false);
                ShowAuthFlow();
            }
        }
    }
}
