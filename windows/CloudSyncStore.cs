using System.IO;
using System.Text.Json;

namespace DanielsMusic;

/// <summary>
/// Local persistence for pending cloud mutations, the cached remote download
/// list, and sync metadata. Pending operations survive app termination.
/// </summary>
public sealed class CloudSyncStore
{
    private sealed class StoredData
    {
        public StoredData() { }

        public string? UserId { get; set; }
        public bool FullPushPending { get; set; }
        public List<SyncTrackRow> RemoteDownloads { get; set; } = new();
        public long? LastSyncedAtMs { get; set; }
        public List<SyncTrackRow> FavoriteAdds { get; set; } = new();
        public List<string> FavoriteRemoves { get; set; } = new();
        public List<SyncTrackRow> DownloadAdds { get; set; } = new();
        public Dictionary<string, long> PlaylistDirty { get; set; } = new();
        public List<long> PlaylistDeleted { get; set; } = new();
    }

    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        WriteIndented = true,
    };

    private readonly string _path;
    private StoredData _data;

    public CloudSyncStore(string? path = null)
    {
        var appDirectory = new LibraryStore().AppDirectory;
        Directory.CreateDirectory(appDirectory);
        _path = path ?? Path.Combine(appDirectory, "cloud_sync.json");
        _data = Load();
    }

    private StoredData Load()
    {
        try
        {
            if (!File.Exists(_path)) return new StoredData();
            var json = File.ReadAllText(_path);
            var decoded = JsonSerializer.Deserialize<StoredData>(json, JsonOptions);
            if (decoded == null) return new StoredData();
            decoded.RemoteDownloads ??= new();
            decoded.FavoriteAdds ??= new();
            decoded.FavoriteRemoves ??= new();
            decoded.DownloadAdds ??= new();
            decoded.PlaylistDirty ??= new();
            decoded.PlaylistDeleted ??= new();
            return decoded;
        }
        catch
        {
            return new StoredData();
        }
    }

    public string? StoredUserId() => _data.UserId;

    public bool EnsureUser(string userId)
    {
        if (_data.UserId == userId) return false;
        _data = new StoredData { UserId = userId };
        Persist();
        return true;
    }

    public void ClearAll()
    {
        _data = new StoredData();
        Persist();
    }

    public bool IsFullPushPending() => _data.FullPushPending;

    public void SetFullPushPending(bool pending)
    {
        if (_data.FullPushPending == pending) return;
        _data.FullPushPending = pending;
        Persist();
    }

    public List<SyncTrackRow> LoadRemoteDownloads() =>
        _data.RemoteDownloads.ToList();

    public void SaveRemoteDownloads(IReadOnlyList<SyncTrackRow> rows)
    {
        _data.RemoteDownloads = rows.ToList();
        Persist();
    }

    public long? LoadLastSyncedAtMs() =>
        _data.LastSyncedAtMs is > 0 ? _data.LastSyncedAtMs : null;

    public void SaveLastSyncedAtMs(long timestamp)
    {
        _data.LastSyncedAtMs = timestamp;
        Persist();
    }

    public List<SyncTrackRow> PendingFavoriteAdds() => _data.FavoriteAdds.ToList();

    public HashSet<string> PendingFavoriteRemoves() =>
        new(_data.FavoriteRemoves, StringComparer.Ordinal);

    public List<SyncTrackRow> PendingDownloadAdds() => _data.DownloadAdds.ToList();

    public Dictionary<long, long> PendingPlaylistDirty()
    {
        var result = new Dictionary<long, long>();
        foreach (var (key, version) in _data.PlaylistDirty)
        {
            if (long.TryParse(key, out var playlistId) && version > 0)
            {
                result[playlistId] = version;
            }
        }
        return result;
    }

    public HashSet<long> PendingPlaylistDeleted() =>
        new(_data.PlaylistDeleted);

    public int PendingCount() =>
        _data.FavoriteAdds.Count +
        _data.FavoriteRemoves.Count +
        _data.DownloadAdds.Count +
        _data.PlaylistDirty.Count +
        _data.PlaylistDeleted.Count;

    public void QueueFavoriteAdded(SyncTrackRow row)
    {
        _data.FavoriteAdds.RemoveAll(item => item.TrackId == row.TrackId);
        _data.FavoriteAdds.Add(row);
        _data.FavoriteRemoves.RemoveAll(trackId => trackId == row.TrackId);
        Persist();
    }

    public void QueueFavoriteRemoved(string trackId)
    {
        _data.FavoriteAdds.RemoveAll(item => item.TrackId == trackId);
        if (!_data.FavoriteRemoves.Contains(trackId))
        {
            _data.FavoriteRemoves.Add(trackId);
        }
        Persist();
    }

    public void RemoveFavoriteAdded(SyncTrackRow row)
    {
        if (_data.FavoriteAdds.Remove(row)) Persist();
    }

    public void RemoveFavoriteRemoved(string trackId)
    {
        if (_data.FavoriteRemoves.Remove(trackId)) Persist();
    }

    public void QueueDownloadAdded(SyncTrackRow row)
    {
        _data.DownloadAdds.RemoveAll(item => item.TrackId == row.TrackId);
        _data.DownloadAdds.Add(row);
        Persist();
    }

    public void RemoveDownloadAdded(SyncTrackRow row)
    {
        if (_data.DownloadAdds.Remove(row)) Persist();
    }

    public long QueuePlaylistDirty(long playlistId)
    {
        var key = playlistId.ToString();
        var version = (_data.PlaylistDirty.TryGetValue(key, out var current) ? current : 0) + 1;
        _data.PlaylistDirty[key] = version;
        _data.PlaylistDeleted.RemoveAll(id => id == playlistId);
        Persist();
        return version;
    }

    public void ClearPlaylistDirty(long playlistId, long version)
    {
        var key = playlistId.ToString();
        if (_data.PlaylistDirty.TryGetValue(key, out var current) && current == version)
        {
            _data.PlaylistDirty.Remove(key);
            Persist();
        }
    }

    public void QueuePlaylistDeleted(long playlistId)
    {
        if (!_data.PlaylistDeleted.Contains(playlistId))
        {
            _data.PlaylistDeleted.Add(playlistId);
        }
        _data.PlaylistDirty.Remove(playlistId.ToString());
        Persist();
    }

    public void RemovePlaylistDeleted(long playlistId)
    {
        if (_data.PlaylistDeleted.Remove(playlistId)) Persist();
    }

    /// <summary>
    /// Queues every local online favorite, download, and playlist using the
    /// same coalescing rules as normal edits. Used for a fresh sign-in push.
    /// </summary>
    public void EnqueueFullLocal(LocalSyncSnapshot snapshot)
    {
        foreach (var row in snapshot.Favorites)
        {
            _data.FavoriteAdds.RemoveAll(item => item.TrackId == row.TrackId);
            _data.FavoriteAdds.Add(row);
            _data.FavoriteRemoves.RemoveAll(trackId => trackId == row.TrackId);
        }
        foreach (var row in snapshot.Downloads)
        {
            _data.DownloadAdds.RemoveAll(item => item.TrackId == row.TrackId);
            _data.DownloadAdds.Add(row);
        }
        foreach (var playlist in snapshot.Playlists)
        {
            var key = playlist.Id.ToString();
            _data.PlaylistDirty[key] = (_data.PlaylistDirty.TryGetValue(key, out var current) ? current : 0) + 1;
            _data.PlaylistDeleted.RemoveAll(id => id == playlist.Id);
        }
        Persist();
    }

    private void Persist()
    {
        try
        {
            var directory = Path.GetDirectoryName(_path);
            if (!string.IsNullOrEmpty(directory)) Directory.CreateDirectory(directory);
            File.WriteAllText(_path, JsonSerializer.Serialize(_data, JsonOptions));
        }
        catch
        {
            // Sync metadata is best effort; the app keeps working offline.
        }
    }
}
