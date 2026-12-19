using System.Windows.Threading;

namespace DanielsMusic;

/// <summary>
/// Applies a merged remote snapshot to local state. Implementations must union
/// data and never delete local rows because a remote row is absent.
/// </summary>
public interface ICloudSyncBridge
{
    LocalSyncSnapshot BuildLocalSyncSnapshot();
    void ApplyRemoteSyncSnapshot(RemoteSyncSnapshot snapshot, HashSet<long> pendingPlaylistIds);
}

/// <summary>
/// Coordinates pending local mutations with the Neon Data API. Network failures
/// never discard local data; failed pending operations remain queued for retry.
/// </summary>
public sealed class CloudSyncManager
{
    private readonly NeonAuthRepository _authRepository;
    private readonly NeonDataApiRepository _api;
    private readonly CloudSyncStore _store;
    private readonly DispatcherTimer _retryTimer;
    private ICloudSyncBridge? _bridge;

    private AuthUser? _currentUser;
    private CancellationTokenSource? _syncCts;
    private int _runId;
    private bool _running;
    private bool _rerunRequested;
    private bool _pendingFullPush;
    private CloudSyncState _state;

    public CloudSyncState State => _state;
    public event Action<CloudSyncState>? StateChanged;

    public CloudSyncManager(NeonAuthRepository authRepository, ICloudSyncBridge? bridge = null)
    {
        _authRepository = authRepository;
        _bridge = bridge;
        _api = new NeonDataApiRepository(authRepository);
        _store = new CloudSyncStore();
        _state = new CloudSyncState
        {
            Status = CloudSyncStatus.Idle,
            PendingCount = _store.PendingCount(),
            LastSyncedAtMs = _store.LoadLastSyncedAtMs(),
            RemoteDownloads = _store.LoadRemoteDownloads(),
        };

        _retryTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromSeconds(30),
        };
        _retryTimer.Tick += RetryTimer_Tick;
    }

    public void SetBridge(ICloudSyncBridge bridge)
    {
        _bridge = bridge;
    }

    public bool IsConfigured => _api.IsConfigured;

    // ------------------------------------------------------------------
    // Queue mutations (call from the UI thread)
    // ------------------------------------------------------------------

    public void QueueFavoriteAdded(OnlineTrack track)
    {
        QueueFavoriteAdded(new SyncTrackRow(
            track.Id.ToString(),
            track.Title,
            track.Artist
        ));
    }

    public void QueueFavoriteAdded(SyncTrackRow row)
    {
        if (_currentUser == null || !_api.IsConfigured || string.IsNullOrEmpty(row.TrackId)) return;
        _store.EnsureUser(_currentUser.Id);
        _store.QueueFavoriteAdded(row);
        UpdatePendingAndTrigger();
    }

    public void QueueFavoriteRemoved(string trackId)
    {
        if (_currentUser == null || !_api.IsConfigured || string.IsNullOrEmpty(trackId)) return;
        _store.EnsureUser(_currentUser.Id);
        _store.QueueFavoriteRemoved(trackId);
        UpdatePendingAndTrigger();
    }

    public void QueueDownloadAdded(OnlineTrack track)
    {
        QueueDownloadAdded(new SyncTrackRow(
            track.Id.ToString(),
            track.Title,
            track.Artist
        ));
    }

    public void QueueDownloadAdded(SyncTrackRow row)
    {
        if (_currentUser == null || !_api.IsConfigured || string.IsNullOrEmpty(row.TrackId)) return;
        _store.EnsureUser(_currentUser.Id);
        _store.QueueDownloadAdded(row);
        UpdatePendingAndTrigger();
    }

    public void QueuePlaylistDirty(long playlistId)
    {
        if (_currentUser == null || !_api.IsConfigured) return;
        _store.EnsureUser(_currentUser.Id);
        _store.QueuePlaylistDirty(playlistId);
        UpdatePendingAndTrigger();
    }

    public void QueuePlaylistDeleted(long playlistId)
    {
        if (_currentUser == null || !_api.IsConfigured) return;
        _store.EnsureUser(_currentUser.Id);
        _store.QueuePlaylistDeleted(playlistId);
        UpdatePendingAndTrigger();
    }

    // ------------------------------------------------------------------
    // Auth binding
    // ------------------------------------------------------------------

    public void BindUser(AuthUser? user, bool freshSignIn)
    {
        if (user == null)
        {
            var hadUser = _currentUser != null || _store.StoredUserId() != null;
            _currentUser = null;
            CancelTasks();
            _rerunRequested = false;
            _pendingFullPush = false;
            _api.ClearTokenCache();
            if (hadUser) _store.ClearAll();
            SetState(new CloudSyncState());
            return;
        }

        var previous = _currentUser;
        var userChanged = previous?.Id != user.Id;
        _currentUser = user;
        _store.EnsureUser(user.Id);

        if (!_api.IsConfigured)
        {
            CancelTasks();
            _rerunRequested = false;
            _pendingFullPush = false;
            _api.ClearTokenCache();
            SetState(new CloudSyncState
            {
                Status = CloudSyncStatus.NotConfigured,
                StatusMessage = "Cloud sync isn't configured in this build.",
                PendingCount = _store.PendingCount(),
                LastSyncedAtMs = _store.LoadLastSyncedAtMs(),
                RemoteDownloads = _store.LoadRemoteDownloads(),
            });
            return;
        }

        SetState(new CloudSyncState
        {
            Status = _state.Status,
            StatusMessage = _state.StatusMessage,
            PendingCount = _store.PendingCount(),
            LastSyncedAtMs = _store.LoadLastSyncedAtMs(),
            RemoteDownloads = _store.LoadRemoteDownloads(),
        });

        if (userChanged || freshSignIn)
        {
            CancelTasks();
            _rerunRequested = false;
            _pendingFullPush = false;
            _api.ClearTokenCache();
            TriggerSync(freshSignIn || _store.IsFullPushPending());
        }
    }

    public void RetryNow()
    {
        if (_currentUser == null || !_api.IsConfigured) return;
        _retryTimer.Stop();
        TriggerSync(fullPush: false);
    }

    private void UpdatePendingAndTrigger()
    {
        SetState(CopyState(
            _state,
            pendingCount: _store.PendingCount(),
            lastSyncedAtMs: _store.LoadLastSyncedAtMs(),
            remoteDownloads: _store.LoadRemoteDownloads()
        ));
        TriggerSync(fullPush: false);
    }

    // ------------------------------------------------------------------
    // Sync engine
    // ------------------------------------------------------------------

    private void CancelTasks()
    {
        _syncCts?.Cancel();
        _syncCts?.Dispose();
        _syncCts = null;
        _retryTimer.Stop();
        _runId++;
        _running = false;
    }

    private void TriggerSync(bool fullPush)
    {
        if (_currentUser == null || !_api.IsConfigured) return;
        if (fullPush)
        {
            _pendingFullPush = true;
            _store.SetFullPushPending(true);
        }
        if (_running)
        {
            _rerunRequested = true;
            return;
        }
        _retryTimer.Stop();
        _runId++;
        var runId = _runId;
        _syncCts?.Cancel();
        _syncCts?.Dispose();
        _syncCts = new CancellationTokenSource();
        var token = _syncCts.Token;
        _running = true;
        _ = RunSyncLoopAsync(runId, token);
    }

    private async Task RunSyncLoopAsync(int runId, CancellationToken cancellationToken)
    {
        try
        {
            while (true)
            {
                _rerunRequested = false;
                var fullPush = _pendingFullPush || _store.IsFullPushPending();
                if (fullPush)
                {
                    _pendingFullPush = true;
                }
                var success = await PerformSyncAsync(fullPush, cancellationToken);
                if (cancellationToken.IsCancellationRequested ||
                    _runId != runId ||
                    _currentUser == null)
                {
                    return;
                }
                if (!success)
                {
                    ScheduleRetry();
                    return;
                }
                if (fullPush)
                {
                    _pendingFullPush = false;
                    _store.SetFullPushPending(false);
                }
                if (!_rerunRequested) return;
            }
        }
        finally
        {
            if (_runId == runId) _running = false;
        }
    }

    private async Task<bool> PerformSyncAsync(bool fullPush, CancellationToken cancellationToken)
    {
        var userId = _currentUser?.Id;
        if (userId == null) return false;
        try
        {
            SetState(new CloudSyncState
            {
                Status = CloudSyncStatus.Syncing,
                StatusMessage = null,
                PendingCount = _store.PendingCount(),
                LastSyncedAtMs = _state.LastSyncedAtMs,
                RemoteDownloads = _state.RemoteDownloads,
            });
            _store.EnsureUser(userId);

            if (fullPush)
            {
                var remoteBeforePush = await _api.PullAllAsync(cancellationToken);
                EnsureActive(userId, cancellationToken);
                var pendingPlaylistIds = _store.PendingPlaylistDirty().Keys.ToHashSet();
                _bridge?.ApplyRemoteSyncSnapshot(
                    FilterPendingRemote(remoteBeforePush),
                    pendingPlaylistIds
                );
                PublishRemoteDownloads(remoteBeforePush.Downloads);
                var snapshot = _bridge?.BuildLocalSyncSnapshot();
                if (snapshot != null)
                {
                    _store.EnqueueFullLocal(snapshot);
                }
                UpdatePendingCount();
            }

            await FlushPendingAsync(userId, cancellationToken);
            EnsureActive(userId, cancellationToken);
            var remote = await _api.PullAllAsync(cancellationToken);
            EnsureActive(userId, cancellationToken);

            var filtered = FilterPendingRemote(remote);
            var pendingIds = _store.PendingPlaylistDirty().Keys.ToHashSet();
            _bridge?.ApplyRemoteSyncSnapshot(filtered, pendingIds);
            PublishRemoteDownloads(remote.Downloads);
            var now = CurrentMillis();
            _store.SaveLastSyncedAtMs(now);
            SetState(new CloudSyncState
            {
                Status = CloudSyncStatus.Synced,
                StatusMessage = null,
                PendingCount = _store.PendingCount(),
                LastSyncedAtMs = now,
                RemoteDownloads = remote.Downloads,
            });
            return true;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
        catch (Exception)
        {
            if (cancellationToken.IsCancellationRequested || _currentUser?.Id != userId)
            {
                return false;
            }
            SetState(new CloudSyncState
            {
                Status = CloudSyncStatus.Failed,
                StatusMessage = "Sync failed, will retry",
                PendingCount = _store.PendingCount(),
                LastSyncedAtMs = _state.LastSyncedAtMs,
                RemoteDownloads = _state.RemoteDownloads,
            });
            return false;
        }
    }

    private RemoteSyncSnapshot FilterPendingRemote(RemoteSyncSnapshot remote)
    {
        var pendingFavoriteRemoves = _store.PendingFavoriteRemoves();
        var pendingPlaylistDeletes = _store.PendingPlaylistDeleted();
        var pendingPlaylistEdits = _store.PendingPlaylistDirty().Keys.ToHashSet();
        return new RemoteSyncSnapshot
        {
            Favorites = remote.Favorites
                .Where(row => !pendingFavoriteRemoves.Contains(row.TrackId))
                .ToList(),
            Downloads = remote.Downloads.ToList(),
            Playlists = remote.Playlists
                .Where(row =>
                    !pendingPlaylistDeletes.Contains(row.Id) &&
                    !pendingPlaylistEdits.Contains(row.Id))
                .ToList(),
            PlaylistTracks = remote.PlaylistTracks
                .Where(row =>
                    !pendingPlaylistDeletes.Contains(row.PlaylistId) &&
                    !pendingPlaylistEdits.Contains(row.PlaylistId))
                .ToList(),
        };
    }

    private async Task FlushPendingAsync(string userId, CancellationToken cancellationToken)
    {
        var deletedPlaylists = _store.PendingPlaylistDeleted().OrderBy(id => id).ToList();
        foreach (var playlistId in deletedPlaylists)
        {
            EnsureActive(userId, cancellationToken);
            await _api.DeletePlaylistAsync(playlistId, cancellationToken);
            EnsureActive(userId, cancellationToken);
            _store.RemovePlaylistDeleted(playlistId);
            UpdatePendingCount();
        }

        var dirtyPlaylists = _store.PendingPlaylistDirty()
            .OrderBy(pair => pair.Key)
            .ToList();
        foreach (var (playlistId, _) in dirtyPlaylists)
        {
            EnsureActive(userId, cancellationToken);
            var pending = _store.PendingPlaylistDirty();
            if (!pending.TryGetValue(playlistId, out var currentVersion)) continue;
            var snapshot = _bridge?.BuildLocalSyncSnapshot() ?? new LocalSyncSnapshot();
            var playlist = snapshot.Playlists.FirstOrDefault(item => item.Id == playlistId);
            if (playlist == null)
            {
                _store.ClearPlaylistDirty(playlistId, currentVersion);
                UpdatePendingCount();
                continue;
            }
            await _api.UpsertPlaylistAsync(playlist.Id, playlist.Name, cancellationToken);
            EnsureActive(userId, cancellationToken);
            var rows = playlist.Tracks
                .Select((row, index) => new SyncPlaylistTrackRow(
                    playlist.Id,
                    row.TrackId,
                    row.Title,
                    row.Artist,
                    index
                ))
                .ToList();
            await _api.ReplacePlaylistTracksAsync(playlist.Id, rows, cancellationToken);
            EnsureActive(userId, cancellationToken);
            _store.ClearPlaylistDirty(playlistId, currentVersion);
            UpdatePendingCount();
        }

        foreach (var trackId in _store.PendingFavoriteRemoves().ToList())
        {
            EnsureActive(userId, cancellationToken);
            await _api.DeleteFavoriteAsync(trackId, cancellationToken);
            EnsureActive(userId, cancellationToken);
            _store.RemoveFavoriteRemoved(trackId);
            UpdatePendingCount();
        }

        foreach (var row in _store.PendingFavoriteAdds())
        {
            EnsureActive(userId, cancellationToken);
            await _api.PushFavoriteAsync(row, cancellationToken);
            EnsureActive(userId, cancellationToken);
            _store.RemoveFavoriteAdded(row);
            UpdatePendingCount();
        }

        foreach (var row in _store.PendingDownloadAdds())
        {
            EnsureActive(userId, cancellationToken);
            await _api.PushDownloadAsync(row, cancellationToken);
            EnsureActive(userId, cancellationToken);
            _store.RemoveDownloadAdded(row);
            UpdatePendingCount();
        }
    }

    private static void EnsureActive(string userId, CancellationToken cancellationToken)
    {
        if (cancellationToken.IsCancellationRequested)
        {
            throw new OperationCanceledException(cancellationToken);
        }
    }

    private void UpdatePendingCount()
    {
        SetState(CopyState(_state, pendingCount: _store.PendingCount()));
    }

    private void PublishRemoteDownloads(IReadOnlyList<SyncTrackRow> rows)
    {
        _store.SaveRemoteDownloads(rows);
        SetState(CopyState(_state, remoteDownloads: rows.ToList()));
    }

    private void ScheduleRetry()
    {
        if (_currentUser == null) return;
        _retryTimer.Stop();
        _retryTimer.Start();
    }

    private void RetryTimer_Tick(object? sender, EventArgs e)
    {
        _retryTimer.Stop();
        if (_currentUser != null)
        {
            TriggerSync(fullPush: false);
        }
    }

    private void SetState(CloudSyncState state)
    {
        _state = state;
        StateChanged?.Invoke(state);
    }

    private static CloudSyncState CopyState(
        CloudSyncState source,
        CloudSyncStatus? status = null,
        string? statusMessage = null,
        int? pendingCount = null,
        long? lastSyncedAtMs = null,
        List<SyncTrackRow>? remoteDownloads = null) =>
        new()
        {
            Status = status ?? source.Status,
            StatusMessage = statusMessage ?? source.StatusMessage,
            PendingCount = pendingCount ?? source.PendingCount,
            LastSyncedAtMs = lastSyncedAtMs ?? source.LastSyncedAtMs,
            RemoteDownloads = remoteDownloads ?? source.RemoteDownloads,
        };

    private static long CurrentMillis() =>
        DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
}
