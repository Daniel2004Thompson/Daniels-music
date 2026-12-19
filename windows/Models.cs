using System.ComponentModel;
using System.Runtime.CompilerServices;

namespace DanielsMusic;

public static class Format
{
    public static string Duration(long milliseconds)
    {
        if (milliseconds <= 0) return "0:00";
        var totalSeconds = milliseconds / 1000;
        var hours = totalSeconds / 3600;
        var minutes = (totalSeconds % 3600) / 60;
        var seconds = totalSeconds % 60;
        return hours > 0
            ? $"{hours}:{minutes:00}:{seconds:00}"
            : $"{minutes}:{seconds:00}";
    }
}

public sealed class Song : INotifyPropertyChanged
{
    public string FilePath { get; init; } = "";
    public string OnlineTrackId { get; init; } = "";
    public string PreviewUrl { get; init; } = "";
    public bool IsOnline => FilePath.Length == 0 && OnlineTrackId.Length > 0;
    public string Title { get; init; } = "";
    public string Artist { get; init; } = "";
    public string Album { get; init; } = "";
    public long DurationMs { get; init; }
    public long DateAddedSeconds { get; init; }
    public string DurationText => Format.Duration(DurationMs);

    private bool _isFavorite;
    public bool IsFavorite
    {
        get => _isFavorite;
        set
        {
            if (_isFavorite == value) return;
            _isFavorite = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(FavoriteMark));
        }
    }

    public string FavoriteMark => IsFavorite ? "♥" : "♡";

    public event PropertyChangedEventHandler? PropertyChanged;

    private void OnPropertyChanged([CallerMemberName] string? name = null) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

public sealed class SavedPlaylist
{
    public string Id { get; set; } = "";
    public string Name { get; set; } = "";
    public List<string> SongPaths { get; set; } = new();
    public List<string> OnlineTrackIds { get; set; } = new();
}

public sealed class StoredOnlineTrack
{
    public string TrackId { get; set; } = "";
    public string Title { get; set; } = "";
    public string Artist { get; set; } = "";
    public string Album { get; set; } = "";
    public long DurationMs { get; set; }
    public string PreviewUrl { get; set; } = "";
}

public sealed class PersistedState
{
    public List<string> Folders { get; set; } = new();
    public List<string> Files { get; set; } = new();
    public List<string> FavoritePaths { get; set; } = new();
    public List<SavedPlaylist> Playlists { get; set; } = new();
    public List<string> OnlineFavoriteIds { get; set; } = new();
    public Dictionary<string, StoredOnlineTrack> OnlineTracks { get; set; } = new();
    public List<string> DownloadedOnlineIds { get; set; } = new();
    public Dictionary<string, string> DownloadedTrackPaths { get; set; } = new();
}

public sealed class OnlineTrack : INotifyPropertyChanged
{
    public long Id { get; init; }
    public string Title { get; init; } = "";
    public string Artist { get; init; } = "";
    public string Album { get; init; } = "";
    public long DurationMs { get; init; }
    public string PreviewUrl { get; init; } = "";
    public string DurationText => Format.Duration(DurationMs);

    private bool _isFavorite;
    public bool IsFavorite
    {
        get => _isFavorite;
        set
        {
            if (_isFavorite == value) return;
            _isFavorite = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(FavoriteMark));
        }
    }

    public string FavoriteMark => IsFavorite ? "♥" : "♡";

    public event PropertyChangedEventHandler? PropertyChanged;

    private void OnPropertyChanged([CallerMemberName] string? name = null) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
