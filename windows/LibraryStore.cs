using System.IO;
using System.Text.Json;

namespace DanielsMusic;

public sealed class LibraryStore
{
    private static readonly HashSet<string> AudioExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp3", ".wav", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wma", ".aiff", ".aif",
    };

    public string AppDirectory { get; }
    public string DownloadsDirectory { get; }
    public string StatePath { get; }

    private readonly JsonSerializerOptions _jsonOptions = new()
    {
        WriteIndented = true,
    };

    public LibraryStore()
    {
        AppDirectory = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "DanielsMusic"
        );
        DownloadsDirectory = Path.Combine(AppDirectory, "Music");
        StatePath = Path.Combine(AppDirectory, "state.json");
        Directory.CreateDirectory(AppDirectory);
        Directory.CreateDirectory(DownloadsDirectory);
    }

    public PersistedState LoadState()
    {
        try
        {
            if (System.IO.File.Exists(StatePath))
            {
                var json = System.IO.File.ReadAllText(StatePath);
                var state = JsonSerializer.Deserialize<PersistedState>(json, _jsonOptions);
                if (state != null)
                {
                    state.Folders ??= new();
                    state.Files ??= new();
                    state.FavoritePaths ??= new();
                    state.Playlists ??= new();
                    state.OnlineFavoriteIds ??= new();
                    state.OnlineTracks ??= new();
                    state.DownloadedOnlineIds ??= new();
                    state.DownloadedTrackPaths ??= new();
                    MigratePlaylistIds(state);
                    return state;
                }
            }
        }
        catch
        {
            // Corrupted state falls back to an empty library.
        }
        return new PersistedState();
    }

    private static void MigratePlaylistIds(PersistedState state)
    {
        var usedIds = new HashSet<long>();
        for (var index = 0; index < state.Playlists.Count; index++)
        {
            var playlist = state.Playlists[index];
            playlist.SongPaths ??= new();
            playlist.OnlineTrackIds ??= new();
            if (!string.IsNullOrWhiteSpace(playlist.Id) &&
                long.TryParse(playlist.Id, out var numericId) &&
                numericId != 0)
            {
                usedIds.Add(numericId);
            }
        }
        for (var index = 0; index < state.Playlists.Count; index++)
        {
            var playlist = state.Playlists[index];
            if (!string.IsNullOrWhiteSpace(playlist.Id) &&
                long.TryParse(playlist.Id, out var numericId) &&
                numericId != 0)
            {
                continue;
            }
            var oldKey = string.IsNullOrWhiteSpace(playlist.Id)
                ? $"legacy-playlist-{index}-{playlist.Name}"
                : playlist.Id;
            var migrated = CloudSyncIds.StablePositivePlaylistId("local-playlist:" + oldKey);
            while (!usedIds.Add(migrated))
            {
                migrated++;
            }
            playlist.Id = migrated.ToString();
        }
    }

    public static string PathKey(string path)
    {
        try
        {
            return Path.GetFullPath(path).ToLowerInvariant();
        }
        catch
        {
            return path.ToLowerInvariant();
        }
    }

    public void SaveState(PersistedState state)
    {
        try
        {
            Directory.CreateDirectory(AppDirectory);
            var json = JsonSerializer.Serialize(state, _jsonOptions);
            System.IO.File.WriteAllText(StatePath, json);
        }
        catch
        {
            // Persistence is best effort; playback keeps working in memory.
        }
    }

    public List<Song> Scan(PersistedState state)
    {
        var paths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        foreach (var folder in state.Folders)
        {
            if (string.IsNullOrWhiteSpace(folder) || !Directory.Exists(folder)) continue;
            try
            {
                foreach (var file in Directory.EnumerateFiles(
                             folder,
                             "*.*",
                             new EnumerationOptions
                             {
                                 RecurseSubdirectories = true,
                                 IgnoreInaccessible = true,
                                 MatchCasing = MatchCasing.CaseInsensitive,
                             }))
                {
                    if (IsAudioFile(file)) paths.Add(file);
                }
            }
            catch
            {
                // Skip folders that cannot be read.
            }
        }

        foreach (var file in state.Files)
        {
            if (!string.IsNullOrWhiteSpace(file) && System.IO.File.Exists(file) && IsAudioFile(file))
            {
                paths.Add(file);
            }
        }

        if (Directory.Exists(DownloadsDirectory))
        {
            foreach (var file in Directory.EnumerateFiles(DownloadsDirectory))
            {
                if (IsAudioFile(file)) paths.Add(file);
            }
        }

        var songs = new List<Song>(paths.Count);
        foreach (var path in paths)
        {
            var song = ReadSong(path);
            if (state.DownloadedTrackPaths.TryGetValue(PathKey(path), out var trackId) &&
                state.OnlineTracks.TryGetValue(trackId, out var onlineTrack))
            {
                song = new Song
                {
                    FilePath = song.FilePath,
                    OnlineTrackId = trackId,
                    PreviewUrl = onlineTrack.PreviewUrl,
                    Title = song.Title,
                    Artist = song.Artist,
                    Album = song.Album,
                    DurationMs = song.DurationMs,
                    DateAddedSeconds = song.DateAddedSeconds,
                };
            }
            songs.Add(song);
        }
        return songs;
    }

    public Song ReadSong(string path)
    {
        var fallback = Path.GetFileNameWithoutExtension(path);
        var title = fallback;
        var artist = "Unknown artist";
        var album = "Unknown album";
        var durationMs = 0L;

        try
        {
            using var tag = TagLib.File.Create(path);
            var tagTitle = Clean(tag.Tag.Title);
            var tagArtist = Clean(tag.Tag.FirstPerformer) ?? Clean(tag.Tag.FirstAlbumArtist);
            var tagAlbum = Clean(tag.Tag.Album);
            if (tagTitle != null) title = tagTitle;
            if (tagArtist != null) artist = tagArtist;
            if (tagAlbum != null) album = tagAlbum;
            durationMs = (long)Math.Max(0, tag.Properties.Duration.TotalMilliseconds);
        }
        catch
        {
            // Files without readable tags fall back to their filename.
        }

        if (artist == "Unknown artist" && fallback.Contains(" - ", StringComparison.Ordinal))
        {
            var parts = fallback.Split(" - ", 2, StringSplitOptions.TrimEntries);
            if (parts.Length == 2 && parts[0].Length > 0 && parts[1].Length > 0)
            {
                artist = parts[0];
                title = parts[1];
            }
        }

        long dateAdded;
        try
        {
            dateAdded = new DateTimeOffset(System.IO.File.GetLastWriteTimeUtc(path))
                .ToUnixTimeSeconds();
        }
        catch
        {
            dateAdded = 0;
        }

        return new Song
        {
            FilePath = path,
            Title = title,
            Artist = artist,
            Album = album,
            DurationMs = durationMs,
            DateAddedSeconds = dateAdded,
        };
    }

    public static bool IsAudioFile(string path) =>
        AudioExtensions.Contains(Path.GetExtension(path));

    public static string SanitizeFileName(string value)
    {
        var invalid = Path.GetInvalidFileNameChars();
        var cleaned = new string(value.Select(ch => invalid.Contains(ch) ? '_' : ch).ToArray()).Trim();
        if (string.IsNullOrWhiteSpace(cleaned)) cleaned = "track";
        return cleaned.Length > 120 ? cleaned[..120] : cleaned;
    }

    public string UniqueDestination(string fileName)
    {
        var baseName = Path.GetFileNameWithoutExtension(fileName);
        var extension = Path.GetExtension(fileName);
        if (string.IsNullOrEmpty(extension)) extension = ".mp3";
        var candidate = Path.Combine(DownloadsDirectory, baseName + extension);
        var counter = 1;
        while (System.IO.File.Exists(candidate))
        {
            candidate = Path.Combine(DownloadsDirectory, $"{baseName} ({counter}){extension}");
            counter++;
        }
        return candidate;
    }

    private static string? Clean(string? value)
    {
        var trimmed = value?.Trim();
        return string.IsNullOrWhiteSpace(trimmed) ? null : trimmed;
    }
}
