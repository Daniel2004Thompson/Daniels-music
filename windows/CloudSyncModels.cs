using System.Security.Cryptography;
using System.Text;

namespace DanielsMusic;

public sealed record SyncTrackRow(string TrackId, string Title, string Artist);

public sealed record SyncPlaylistRow(long Id, string Name);

public sealed record SyncPlaylistTrackRow(
    long PlaylistId,
    string TrackId,
    string Title,
    string Artist,
    int Position
);

public sealed class RemoteSyncSnapshot
{
    public List<SyncTrackRow> Favorites { get; set; } = new();
    public List<SyncTrackRow> Downloads { get; set; } = new();
    public List<SyncPlaylistRow> Playlists { get; set; } = new();
    public List<SyncPlaylistTrackRow> PlaylistTracks { get; set; } = new();
}

public sealed class LocalSyncPlaylist
{
    public long Id { get; init; }
    public string Name { get; init; } = "";
    public List<SyncTrackRow> Tracks { get; init; } = new();
}

public sealed class LocalSyncSnapshot
{
    public List<SyncTrackRow> Favorites { get; set; } = new();
    public List<SyncTrackRow> Downloads { get; set; } = new();
    public List<LocalSyncPlaylist> Playlists { get; set; } = new();
}

public enum CloudSyncStatus
{
    Idle,
    Syncing,
    Synced,
    Failed,
    NotConfigured,
}

public sealed class CloudSyncState
{
    public CloudSyncStatus Status { get; init; } = CloudSyncStatus.Idle;
    public string? StatusMessage { get; init; }
    public int PendingCount { get; init; }
    public long? LastSyncedAtMs { get; init; }
    public List<SyncTrackRow> RemoteDownloads { get; init; } = new();
}

public sealed class SyncException : Exception
{
    public bool IsNetwork { get; }
    public int? StatusCode { get; }

    public SyncException(string message, bool isNetwork = false, int? statusCode = null)
        : base(message)
    {
        IsNetwork = isNetwork;
        StatusCode = statusCode;
    }
}

public static class CloudSyncIds
{
    private static ulong Sha256PrefixUInt64(string key)
    {
        var digest = SHA256.HashData(Encoding.UTF8.GetBytes(key));
        ulong value = 0;
        for (var index = 0; index < 8 && index < digest.Length; index++)
        {
            value = (value << 8) | digest[index];
        }
        return value;
    }

    /// <summary>
    /// Same stable negative Long id used by Android and iOS for remote
    /// playlist ids that are not numeric.
    /// </summary>
    public static long StableNegativeSyncId(string key)
    {
        var positive = (long)(Sha256PrefixUInt64(key) & (ulong)long.MaxValue);
        return positive == 0 ? -1 : -positive;
    }

    /// <summary>
    /// Stable positive numeric id used when migrating old local GUID
    /// playlists so they can be stored in the cloud tables.
    /// </summary>
    public static long StablePositivePlaylistId(string key)
    {
        var positive = (long)(Sha256PrefixUInt64(key) & (ulong)long.MaxValue);
        return positive == 0 ? 1 : positive;
    }

    public static long ParsePlaylistId(string localId)
    {
        if (long.TryParse(localId, out var numeric) && numeric != 0)
        {
            return numeric;
        }
        return StablePositivePlaylistId("local-playlist:" + localId);
    }

    public static string NextLocalPlaylistId(IEnumerable<SavedPlaylist> playlists)
    {
        long highest = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        foreach (var playlist in playlists)
        {
            if (long.TryParse(playlist.Id, out var id) && id > highest)
            {
                highest = id;
            }
        }
        return (highest + 1).ToString();
    }
}
