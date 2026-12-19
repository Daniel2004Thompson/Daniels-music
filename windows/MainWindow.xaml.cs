using System.Collections.ObjectModel;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using Microsoft.Win32;

namespace DanielsMusic;

public partial class MainWindow : Window, ICloudSyncBridge
{
    private readonly LibraryStore _store = new();
    private readonly NeonAuthRepository _auth;
    private readonly CloudSyncManager _sync;
    private readonly Action _signOut;
    private PersistedState _state;
    private readonly List<Song> _allSongs = new();
    private readonly ObservableCollection<Song> _visibleSongs = new();
    private readonly ObservableCollection<Song> _playlistSongs = new();
    private readonly ObservableCollection<OnlineTrack> _onlineResults = new();
    private readonly ObservableCollection<SyncTrackRow> _remoteDownloads = new();
    private readonly MediaPlayer _player = new()
    {
        ScrubbingEnabled = true,
        Volume = 0.8,
    };

    private readonly DispatcherTimer _timer;
    private bool _ready;
    private bool _suppressSeek;
    private bool _isPlaying;
    private Song? _currentLocalSong;
    private OnlineTrack? _currentOnlineTrack;
    private List<Song> _queue = new();
    private int _queueIndex = -1;
    private bool _shuffle;
    private bool _isSwitchingTrack;
    private DateTime _ignoreMediaEndedUntil = DateTime.MinValue;
    private int _repeatMode;
    private float _playbackSpeed = 1f;
    private double _durationMs;
    private DateTime? _sleepAt;
    private readonly Random _random = new();
    private bool _restoringDownload;
    private CancellationTokenSource? _playResolutionCts;

    public MainWindow(NeonAuthRepository auth, CloudSyncManager sync, Action signOut)
    {
        _auth = auth;
        _sync = sync;
        _signOut = signOut;
        InitializeComponent();
        _state = _store.LoadState();
        _sync.SetBridge(this);
        _sync.StateChanged += Sync_StateChanged;

        VersionText.Text = $"v{BuildVersion()} · Windows desktop";

        SortBox.ItemsSource = new[] { "Title", "Artist", "Album", "Duration" };
        FilterBox.ItemsSource = new[] { "All songs", "Favorites" };
        SpeedBox.ItemsSource = new[] { "0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x" };
        SleepBox.ItemsSource = new[]
        {
            "Sleep timer: Off", "5 minutes", "10 minutes", "15 minutes", "30 minutes", "60 minutes",
        };
        SortBox.SelectedIndex = 0;
        FilterBox.SelectedIndex = 0;
        SpeedBox.SelectedIndex = 2;
        SleepBox.SelectedIndex = 0;

        PlaylistsList.DisplayMemberPath = nameof(SavedPlaylist.Name);
        PlaylistPicker.DisplayMemberPath = nameof(SavedPlaylist.Name);
        OnlinePlaylistPicker.DisplayMemberPath = nameof(SavedPlaylist.Name);

        LibraryList.ItemsSource = _visibleSongs;
        PlaylistSongsList.ItemsSource = _playlistSongs;
        InternetList.ItemsSource = _onlineResults;
        RemoteDownloadsList.ItemsSource = _remoteDownloads;
        ApplySyncState(_sync.State);

        _player.MediaOpened += Player_MediaOpened;
        _player.MediaEnded += Player_MediaEnded;
        _player.MediaFailed += Player_MediaFailed;

        _timer = new DispatcherTimer
        {
            Interval = TimeSpan.FromMilliseconds(250),
        };
        _timer.Tick += Timer_Tick;

        Loaded += MainWindow_Loaded;
        Closed += MainWindow_Closed;
    }

    private static string BuildVersion()
    {
        var version = Assembly.GetExecutingAssembly().GetName().Version;
        return version != null ? $"{version.Major}.{version.Minor}.{version.Build}" : "14.1.0";
    }

    private void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        ReloadLibrary();
        RefreshPlaylists();
        RefreshAccountUi();
        _ready = true;
        UpdateShuffleButton();
        UpdateRepeatButton();
        _timer.Start();
    }

    private void MainWindow_Closed(object? sender, EventArgs e)
    {
        _timer.Stop();
        _playResolutionCts?.Cancel();
        _sync.StateChanged -= Sync_StateChanged;
        _store.SaveState(_state);
        try
        {
            _player.Stop();
            _player.Close();
        }
        catch
        {
            // Ignore shutdown playback errors.
        }
    }

    // ---------------------------------------------------------------------
    // Library
    // ---------------------------------------------------------------------

    private void ReloadLibrary()
    {
        var previousPath = _currentLocalSong?.FilePath;
        _allSongs.Clear();
        _allSongs.AddRange(_store.Scan(_state));
        var favorites = new HashSet<string>(_state.FavoritePaths, StringComparer.OrdinalIgnoreCase);
        var onlineFavorites = new HashSet<string>(_state.OnlineFavoriteIds, StringComparer.Ordinal);
        foreach (var song in _allSongs)
        {
            song.IsFavorite = favorites.Contains(song.FilePath) ||
                (song.OnlineTrackId.Length > 0 && onlineFavorites.Contains(song.OnlineTrackId));
        }
        if (previousPath != null)
        {
            _currentLocalSong = _allSongs.FirstOrDefault(
                song => string.Equals(song.FilePath, previousPath, StringComparison.OrdinalIgnoreCase)
            ) ?? _currentLocalSong;
        }
        RefreshVisibleSongs();
    }

    private void RefreshVisibleSongs()
    {
        if (!_ready && LibraryList == null) return;
        var query = SearchBox.Text.Trim();
        IEnumerable<Song> items = _allSongs;

        if (FilterBox.SelectedIndex == 1)
        {
            items = items.Where(song => song.IsFavorite);
            var localOnlineIds = new HashSet<string>(
                _allSongs
                    .Where(song => song.OnlineTrackId.Length > 0 && song.IsFavorite)
                    .Select(song => song.OnlineTrackId),
                StringComparer.Ordinal
            );
            foreach (var trackId in _state.OnlineFavoriteIds)
            {
                if (localOnlineIds.Contains(trackId)) continue;
                if (!_state.OnlineTracks.TryGetValue(trackId, out var stored) || stored == null) continue;
                items = items.Append(MakeOnlineSong(stored, isFavorite: true));
            }
        }
        if (query.Length > 0)
        {
            items = items.Where(song =>
                song.Title.Contains(query, StringComparison.OrdinalIgnoreCase) ||
                song.Artist.Contains(query, StringComparison.OrdinalIgnoreCase) ||
                song.Album.Contains(query, StringComparison.OrdinalIgnoreCase));
        }

        items = SortBox.SelectedIndex switch
        {
            1 => items.OrderBy(song => song.Artist, StringComparer.OrdinalIgnoreCase)
                .ThenBy(song => song.Title, StringComparer.OrdinalIgnoreCase),
            2 => items.OrderBy(song => song.Album, StringComparer.OrdinalIgnoreCase)
                .ThenBy(song => song.Title, StringComparer.OrdinalIgnoreCase),
            3 => items.OrderByDescending(song => song.DurationMs),
            _ => items.OrderBy(song => song.Title, StringComparer.OrdinalIgnoreCase),
        };

        _visibleSongs.Clear();
        foreach (var song in items)
        {
            _visibleSongs.Add(song);
        }
    }

    private static Song MakeOnlineSong(StoredOnlineTrack stored, bool isFavorite)
    {
        return new Song
        {
            FilePath = "",
            OnlineTrackId = stored.TrackId,
            PreviewUrl = stored.PreviewUrl,
            Title = stored.Title,
            Artist = stored.Artist,
            Album = stored.Album,
            DurationMs = stored.DurationMs,
            IsFavorite = isFavorite,
        };
    }

    private void SearchBox_TextChanged(object sender, TextChangedEventArgs e)
    {
        if (_ready) RefreshVisibleSongs();
    }

    private void SortBox_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_ready) RefreshVisibleSongs();
    }

    private void FilterBox_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_ready) RefreshVisibleSongs();
    }

    private void AddFolderButton_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFolderDialog
        {
            Title = "Choose a music folder",
            Multiselect = true,
        };
        if (dialog.ShowDialog(this) != true) return;

        var changed = false;
        foreach (var folder in dialog.FolderNames)
        {
            if (string.IsNullOrWhiteSpace(folder)) continue;
            if (_state.Folders.Contains(folder, StringComparer.OrdinalIgnoreCase)) continue;
            _state.Folders.Add(folder);
            changed = true;
        }
        if (!changed) return;
        _store.SaveState(_state);
        ReloadLibrary();
    }

    private void AddFilesButton_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = "Add music files",
            Multiselect = true,
            Filter = "Audio files|*.mp3;*.wav;*.m4a;*.aac;*.flac;*.ogg;*.opus;*.wma;*.aiff;*.aif|All files|*.*",
        };
        if (dialog.ShowDialog(this) != true) return;

        var changed = false;
        foreach (var file in dialog.FileNames)
        {
            if (string.IsNullOrWhiteSpace(file)) continue;
            if (_state.Files.Contains(file, StringComparer.OrdinalIgnoreCase)) continue;
            _state.Files.Add(file);
            changed = true;
        }
        if (!changed) return;
        _store.SaveState(_state);
        ReloadLibrary();
    }

    private void LibraryList_MouseDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (LibraryList.SelectedItem is Song song)
        {
            var queue = _visibleSongs.ToList();
            PlayFromQueue(queue, IndexOfSong(queue, song), shuffle: false);
        }
    }

    private void PlayAllButton_Click(object sender, RoutedEventArgs e)
    {
        var songs = _visibleSongs.ToList();
        if (songs.Count == 0) return;
        PlayFromQueue(songs, 0, shuffle: false);
    }

    private void ShuffleAllButton_Click(object sender, RoutedEventArgs e)
    {
        var songs = _visibleSongs.ToList();
        if (songs.Count == 0) return;
        PlayFromQueue(songs, _random.Next(songs.Count), shuffle: true);
    }

    private void LibraryFavoriteButton_Click(object sender, RoutedEventArgs e)
    {
        if (LibraryList.SelectedItem is Song song)
        {
            ToggleFavorite(song);
        }
    }

    private void ToggleFavorite(Song song)
    {
        var adding = !song.IsFavorite;
        if (song.FilePath.Length > 0)
        {
            if (adding)
            {
                if (!_state.FavoritePaths.Contains(song.FilePath, StringComparer.OrdinalIgnoreCase))
                {
                    _state.FavoritePaths.Add(song.FilePath);
                }
            }
            else
            {
                _state.FavoritePaths.RemoveAll(
                    path => string.Equals(path, song.FilePath, StringComparison.OrdinalIgnoreCase)
                );
            }
        }
        if (song.OnlineTrackId.Length > 0)
        {
            var trackId = song.OnlineTrackId;
            if (adding)
            {
                if (!_state.OnlineFavoriteIds.Contains(trackId))
                {
                    _state.OnlineFavoriteIds.Add(trackId);
                }
                RememberStoredOnlineTrack(trackId, song.Title, song.Artist, song.Album, song.DurationMs, song.PreviewUrl);
                _sync.QueueFavoriteAdded(new SyncTrackRow(trackId, song.Title, song.Artist));
            }
            else
            {
                _state.OnlineFavoriteIds.RemoveAll(id => id == trackId);
                _sync.QueueFavoriteRemoved(trackId);
            }
        }
        song.IsFavorite = adding;
        _store.SaveState(_state);
        if (FilterBox.SelectedIndex == 1)
        {
            RefreshVisibleSongs();
        }
    }

    private void AddToPlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        if (LibraryList.SelectedItem is not Song song) return;
        if (PlaylistPicker.SelectedItem is not SavedPlaylist playlist) return;
        var changed = false;
        if (song.FilePath.Length > 0 &&
            !playlist.SongPaths.Contains(song.FilePath, StringComparer.OrdinalIgnoreCase))
        {
            playlist.SongPaths.Add(song.FilePath);
            changed = true;
        }
        if (song.OnlineTrackId.Length > 0 &&
            !playlist.OnlineTrackIds.Contains(song.OnlineTrackId))
        {
            playlist.OnlineTrackIds.Add(song.OnlineTrackId);
            RememberStoredOnlineTrack(
                song.OnlineTrackId,
                song.Title,
                song.Artist,
                song.Album,
                song.DurationMs,
                song.PreviewUrl
            );
            changed = true;
            MarkPlaylistDirty(playlist);
        }
        if (!changed) return;
        _store.SaveState(_state);
        var selected = PlaylistsList.SelectedItem as SavedPlaylist;
        if (selected != null && selected.Id == playlist.Id)
        {
            RefreshPlaylistSongs(selected);
        }
    }

    // ---------------------------------------------------------------------
    // Playlists
    // ---------------------------------------------------------------------

    private void RefreshPlaylists(string? selectId = null)
    {
        var previousId = selectId ?? (PlaylistsList.SelectedItem as SavedPlaylist)?.Id;
        var previousOnlineId = (OnlinePlaylistPicker.SelectedItem as SavedPlaylist)?.Id;
        PlaylistsList.ItemsSource = null;
        PlaylistsList.ItemsSource = _state.Playlists;
        PlaylistPicker.ItemsSource = null;
        PlaylistPicker.ItemsSource = _state.Playlists;
        OnlinePlaylistPicker.ItemsSource = null;
        OnlinePlaylistPicker.ItemsSource = _state.Playlists;

        SavedPlaylist? target = null;
        if (previousId != null)
        {
            target = _state.Playlists.FirstOrDefault(item => item.Id == previousId);
        }
        target ??= _state.Playlists.FirstOrDefault();
        if (target != null)
        {
            PlaylistsList.SelectedItem = target;
        }
        var onlineTarget = previousOnlineId != null
            ? _state.Playlists.FirstOrDefault(item => item.Id == previousOnlineId)
            : _state.Playlists.FirstOrDefault();
        onlineTarget ??= _state.Playlists.FirstOrDefault();
        if (onlineTarget != null)
        {
            OnlinePlaylistPicker.SelectedItem = onlineTarget;
        }
        RefreshPlaylistSongs(target);
    }

    private void RefreshPlaylistSongs(SavedPlaylist? playlist)
    {
        PlaylistTitleText.Text = playlist != null ? playlist.Name : "Select a playlist";
        _playlistSongs.Clear();
        if (playlist == null) return;
        foreach (var path in playlist.SongPaths)
        {
            var song = _allSongs.FirstOrDefault(
                item => string.Equals(item.FilePath, path, StringComparison.OrdinalIgnoreCase)
            );
            if (song != null) _playlistSongs.Add(song);
        }
        foreach (var trackId in playlist.OnlineTrackIds)
        {
            var localSong = _allSongs.FirstOrDefault(
                item => item.OnlineTrackId == trackId && item.FilePath.Length > 0
            );
            if (localSong != null)
            {
                if (!_playlistSongs.Contains(localSong)) _playlistSongs.Add(localSong);
                continue;
            }
            if (!_state.OnlineTracks.TryGetValue(trackId, out var stored) || stored == null) continue;
            _playlistSongs.Add(MakeOnlineSong(
                stored,
                _state.OnlineFavoriteIds.Contains(trackId)
            ));
        }
    }

    private void PlaylistsList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_ready) return;
        RefreshPlaylistSongs(PlaylistsList.SelectedItem as SavedPlaylist);
    }

    private void CreatePlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        var name = NewPlaylistBox.Text.Trim();
        if (name.Length == 0) return;
        var playlist = new SavedPlaylist
        {
            Id = CloudSyncIds.NextLocalPlaylistId(_state.Playlists),
            Name = name,
        };
        _state.Playlists.Add(playlist);
        NewPlaylistBox.Text = "";
        _store.SaveState(_state);
        MarkPlaylistDirty(playlist);
        RefreshPlaylists(playlist.Id);
    }

    private void DeletePlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        if (PlaylistsList.SelectedItem is not SavedPlaylist playlist) return;
        var numericId = CloudSyncIds.ParsePlaylistId(playlist.Id);
        _state.Playlists.Remove(playlist);
        _store.SaveState(_state);
        _sync.QueuePlaylistDeleted(numericId);
        RefreshPlaylists();
    }

    private void PlayPlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        var songs = _playlistSongs.ToList();
        if (songs.Count == 0) return;
        PlayFromQueue(songs, 0, shuffle: false);
    }

    private void ShufflePlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        var songs = _playlistSongs.ToList();
        if (songs.Count == 0) return;
        PlayFromQueue(songs, _random.Next(songs.Count), shuffle: true);
    }

    private void PlaylistSongsList_MouseDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (PlaylistSongsList.SelectedItem is not Song song) return;
        var songs = _playlistSongs.ToList();
        PlayFromQueue(songs, IndexOfSong(songs, song), shuffle: false);
    }

    private void RemoveFromPlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        if (PlaylistsList.SelectedItem is not SavedPlaylist playlist) return;
        if (PlaylistSongsList.SelectedItem is not Song song) return;
        var changed = false;
        if (song.FilePath.Length > 0)
        {
            var removed = playlist.SongPaths.RemoveAll(
                path => string.Equals(path, song.FilePath, StringComparison.OrdinalIgnoreCase)
            );
            changed |= removed > 0;
        }
        if (song.OnlineTrackId.Length > 0)
        {
            var removed = playlist.OnlineTrackIds.RemoveAll(id => id == song.OnlineTrackId);
            changed |= removed > 0;
            if (removed > 0) MarkPlaylistDirty(playlist);
        }
        if (!changed) return;
        _store.SaveState(_state);
        RefreshPlaylistSongs(playlist);
    }

    private void MarkPlaylistDirty(SavedPlaylist playlist)
    {
        _sync.QueuePlaylistDirty(CloudSyncIds.ParsePlaylistId(playlist.Id));
    }

    // ---------------------------------------------------------------------
    // Internet search / downloads
    // ---------------------------------------------------------------------

    private async void InternetSearchButton_Click(object sender, RoutedEventArgs e)
    {
        await SearchInternetAsync();
    }

    private async void InternetSearchBox_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key != Key.Enter) return;
        e.Handled = true;
        await SearchInternetAsync();
    }

    private async Task SearchInternetAsync()
    {
        var query = InternetSearchBox.Text.Trim();
        if (query.Length == 0) return;
        InternetStatusText.Text = "Searching Deezer...";
        try
        {
            var results = await DeezerClient.SearchAsync(query);
            _onlineResults.Clear();
            foreach (var track in results)
            {
                _onlineResults.Add(track);
            }
            ApplyOnlineFavoriteMarks();
            InternetStatusText.Text = results.Count == 0
                ? "No results found."
                : $"{results.Count} results. Double-click or press Play preview to stream.";
        }
        catch (Exception error)
        {
            InternetStatusText.Text = "Search failed: " + error.Message;
        }
    }

    private void InternetList_MouseDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (InternetList.SelectedItem is OnlineTrack track)
        {
            PlayOnlineTrack(track);
        }
    }

    private void PlayPreviewButton_Click(object sender, RoutedEventArgs e)
    {
        if (InternetList.SelectedItem is OnlineTrack track)
        {
            PlayOnlineTrack(track);
        }
    }

    private void InternetFavoriteButton_Click(object sender, RoutedEventArgs e)
    {
        if (InternetList.SelectedItem is not OnlineTrack track) return;
        ToggleOnlineFavorite(track);
    }

    private void ToggleOnlineFavorite(OnlineTrack track)
    {
        var trackId = track.Id.ToString();
        var adding = !_state.OnlineFavoriteIds.Contains(trackId);
        if (adding)
        {
            _state.OnlineFavoriteIds.Add(trackId);
            RememberOnlineTrack(track);
            _sync.QueueFavoriteAdded(track);
        }
        else
        {
            _state.OnlineFavoriteIds.RemoveAll(id => id == trackId);
            _sync.QueueFavoriteRemoved(trackId);
        }
        track.IsFavorite = adding;
        _store.SaveState(_state);
        InternetStatusText.Text = adding
            ? $"Added {track.Title} to favorites."
            : $"Removed {track.Title} from favorites.";
        if (FilterBox.SelectedIndex == 1)
        {
            RefreshVisibleSongs();
        }
    }

    private void InternetAddToPlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        if (InternetList.SelectedItem is not OnlineTrack track) return;
        if (OnlinePlaylistPicker.SelectedItem is not SavedPlaylist playlist) return;
        var trackId = track.Id.ToString();
        if (playlist.OnlineTrackIds.Contains(trackId))
        {
            InternetStatusText.Text = $"{track.Title} is already in {playlist.Name}.";
            return;
        }
        playlist.OnlineTrackIds.Add(trackId);
        RememberOnlineTrack(track);
        _store.SaveState(_state);
        MarkPlaylistDirty(playlist);
        var selected = PlaylistsList.SelectedItem as SavedPlaylist;
        if (selected != null && selected.Id == playlist.Id)
        {
            RefreshPlaylistSongs(selected);
        }
        InternetStatusText.Text = $"Added {track.Title} to {playlist.Name}.";
    }

    private void ApplyOnlineFavoriteMarks()
    {
        var favorites = new HashSet<string>(_state.OnlineFavoriteIds, StringComparer.Ordinal);
        foreach (var track in _onlineResults)
        {
            track.IsFavorite = favorites.Contains(track.Id.ToString());
        }
    }

    private async void DownloadPreviewButton_Click(object sender, RoutedEventArgs e)
    {
        if (InternetList.SelectedItem is not OnlineTrack track) return;
        DownloadPreviewButton.IsEnabled = false;
        InternetStatusText.Text = $"Downloading {track.Title}...";
        try
        {
            var fileName = LibraryStore.SanitizeFileName($"{track.Artist} - {track.Title}") + ".mp3";
            var destination = _store.UniqueDestination(fileName);
            await DeezerClient.DownloadAsync(track.PreviewUrl, destination);
            RememberDownloadedTrack(track, destination);
            _store.SaveState(_state);
            ReloadLibrary();
            InternetStatusText.Text = $"Downloaded {track.Title} to your library.";
        }
        catch (Exception error)
        {
            InternetStatusText.Text = "Download failed: " + error.Message;
        }
        finally
        {
            DownloadPreviewButton.IsEnabled = true;
        }
    }

    private void RememberOnlineTrack(OnlineTrack track)
    {
        RememberStoredOnlineTrack(
            track.Id.ToString(),
            track.Title,
            track.Artist,
            track.Album,
            track.DurationMs,
            track.PreviewUrl
        );
    }

    private void RememberDownloadedTrack(OnlineTrack track, string destination)
    {
        var trackId = track.Id.ToString();
        RememberOnlineTrack(track);
        if (!_state.DownloadedOnlineIds.Contains(trackId))
        {
            _state.DownloadedOnlineIds.Add(trackId);
        }
        _state.DownloadedTrackPaths[LibraryStore.PathKey(destination)] = trackId;
        if (!_state.Files.Contains(destination, StringComparer.OrdinalIgnoreCase))
        {
            _state.Files.Add(destination);
        }
        _sync.QueueDownloadAdded(new SyncTrackRow(trackId, track.Title, track.Artist));
    }

    private void RememberStoredOnlineTrack(
        string trackId,
        string title,
        string artist,
        string album,
        long durationMs,
        string previewUrl)
    {
        if (string.IsNullOrWhiteSpace(trackId)) return;
        _state.OnlineTracks.TryGetValue(trackId, out var existing);
        existing ??= new StoredOnlineTrack { TrackId = trackId };
        if (!string.IsNullOrWhiteSpace(title) &&
            !(string.Equals(title, "Unknown title", StringComparison.OrdinalIgnoreCase) &&
              !string.IsNullOrWhiteSpace(existing.Title)))
        {
            existing.Title = title;
        }
        if (!string.IsNullOrWhiteSpace(artist) &&
            !(string.Equals(artist, "Unknown artist", StringComparison.OrdinalIgnoreCase) &&
              !string.IsNullOrWhiteSpace(existing.Artist)))
        {
            existing.Artist = artist;
        }
        if (!string.IsNullOrWhiteSpace(album) &&
            !(string.Equals(album, "Unknown album", StringComparison.OrdinalIgnoreCase) &&
              !string.IsNullOrWhiteSpace(existing.Album)))
        {
            existing.Album = album;
        }
        if (durationMs > 0) existing.DurationMs = durationMs;
        if (!string.IsNullOrWhiteSpace(previewUrl)) existing.PreviewUrl = previewUrl;
        existing.TrackId = trackId;
        if (existing.Title.Length == 0) existing.Title = "Unknown title";
        if (existing.Artist.Length == 0) existing.Artist = "Unknown artist";
        if (existing.Album.Length == 0) existing.Album = "Unknown album";
        _state.OnlineTracks[trackId] = existing;
    }

    // ---------------------------------------------------------------------
    // Playback
    // ---------------------------------------------------------------------

    private static int IndexOfSong(List<Song> songs, Song song)
    {
        for (var index = 0; index < songs.Count; index++)
        {
            if (ReferenceEquals(songs[index], song)) return index;
        }
        return songs.FindIndex(item =>
            item.OnlineTrackId == song.OnlineTrackId &&
            string.Equals(item.FilePath, song.FilePath, StringComparison.OrdinalIgnoreCase));
    }

    private void PlayFromQueue(List<Song> songs, int startIndex, bool shuffle)
    {
        if (songs.Count == 0) return;
        _queue = songs;
        _shuffle = shuffle;
        _queueIndex = startIndex >= 0 && startIndex < songs.Count ? startIndex : 0;
        _currentLocalSong = _queue[_queueIndex];
        _currentOnlineTrack = null;
        UpdateShuffleButton();
        OpenCurrentLocalSong();
    }

    private void OpenCurrentLocalSong()
    {
        _playResolutionCts?.Cancel();
        _playResolutionCts?.Dispose();
        _playResolutionCts = null;
        var song = _currentLocalSong;
        if (song == null) return;
        if (song.IsOnline && string.IsNullOrWhiteSpace(song.PreviewUrl))
        {
            _ = ResolveAndOpenOnlineSongAsync(song);
            return;
        }
        try
        {
            BeginTrackChange();
            _suppressSeek = true;
            _durationMs = song.DurationMs;
            SeekSlider.Maximum = Math.Max(1, _durationMs);
            SeekSlider.Value = 0;
            _suppressSeek = false;
            UpdateNowPlaying(
                song.Title,
                song.IsOnline ? song.Artist + " · Deezer preview" : song.Artist
            );
            // Opening a new source replaces the previous one. Calling Stop()
            // first can raise MediaEnded for the old track, which used to make
            // the queue advance to a different song immediately after a click.
            _player.Open(
                song.IsOnline
                    ? new Uri(song.PreviewUrl)
                    : new Uri(Path.GetFullPath(song.FilePath))
            );
            _player.SpeedRatio = _playbackSpeed;
            _player.Volume = VolumeSlider.Value;
            _player.Play();
            _isPlaying = true;
            PlayPauseButton.Content = "⏸";
        }
        catch (Exception error)
        {
            _isSwitchingTrack = false;
            _isPlaying = false;
            PlayPauseButton.Content = "▶";
            NowArtist.Text = "Couldn't play: " + error.Message;
        }
    }

    private void BeginTrackChange()
    {
        _isSwitchingTrack = true;
        _ignoreMediaEndedUntil = DateTime.UtcNow.AddSeconds(1);
    }

    private async Task ResolveAndOpenOnlineSongAsync(Song song)
    {
        if (!long.TryParse(song.OnlineTrackId, out var numericId) || numericId <= 0)
        {
            NowArtist.Text = "Preview unavailable";
            return;
        }
        var request = new CancellationTokenSource();
        _playResolutionCts = request;
        var cancellationToken = request.Token;
        NowArtist.Text = song.Artist + " · Loading preview...";
        try
        {
            var resolved = await DeezerClient.GetTrackAsync(numericId, cancellationToken);
            if (cancellationToken.IsCancellationRequested) return;
            if (resolved == null || string.IsNullOrWhiteSpace(resolved.PreviewUrl))
            {
                NowArtist.Text = "Preview unavailable for " + song.Title;
                return;
            }
            RememberStoredOnlineTrack(
                resolved.Id.ToString(),
                resolved.Title,
                resolved.Artist,
                resolved.Album,
                resolved.DurationMs,
                resolved.PreviewUrl
            );
            _store.SaveState(_state);
            var updated = MakeOnlineSong(
                _state.OnlineTracks[resolved.Id.ToString()],
                _state.OnlineFavoriteIds.Contains(resolved.Id.ToString()) || song.IsFavorite
            );
            if (_queueIndex >= 0 &&
                _queueIndex < _queue.Count &&
                _queue[_queueIndex].OnlineTrackId == song.OnlineTrackId)
            {
                _queue[_queueIndex] = updated;
            }
            if (_currentLocalSong?.OnlineTrackId == song.OnlineTrackId)
            {
                _currentLocalSong = updated;
                if (ReferenceEquals(_playResolutionCts, request))
                {
                    _playResolutionCts = null;
                }
                request.Dispose();
                OpenCurrentLocalSong();
            }
        }
        catch (OperationCanceledException)
        {
            // A different song was selected.
        }
        catch (Exception)
        {
            if (!cancellationToken.IsCancellationRequested)
            {
                NowArtist.Text = "Preview unavailable for " + song.Title;
            }
        }
    }

    private void PlayOnlineTrack(OnlineTrack track)
    {
        try
        {
            _queue = new List<Song>();
            _queueIndex = -1;
            _currentLocalSong = null;
            _currentOnlineTrack = track;
            BeginTrackChange();
            _suppressSeek = true;
            _durationMs = track.DurationMs;
            SeekSlider.Maximum = Math.Max(1, _durationMs);
            SeekSlider.Value = 0;
            _suppressSeek = false;
            UpdateNowPlaying(track.Title, track.Artist + " · Deezer preview");
            _player.Open(new Uri(track.PreviewUrl));
            _player.SpeedRatio = _playbackSpeed;
            _player.Volume = VolumeSlider.Value;
            _player.Play();
            _isPlaying = true;
            PlayPauseButton.Content = "⏸";
        }
        catch (Exception error)
        {
            _isSwitchingTrack = false;
            _isPlaying = false;
            PlayPauseButton.Content = "▶";
            InternetStatusText.Text = "Playback failed: " + error.Message;
        }
    }

    private void UpdateNowPlaying(string title, string artist)
    {
        NowTitle.Text = title;
        NowArtist.Text = artist;
        Title = $"{title} — Daniels Music";
    }

    private void Player_MediaOpened(object? sender, EventArgs e)
    {
        _isSwitchingTrack = false;
        _ignoreMediaEndedUntil = DateTime.UtcNow.AddMilliseconds(500);
        try
        {
            if (_player.NaturalDuration.HasTimeSpan)
            {
                var total = _player.NaturalDuration.TimeSpan.TotalMilliseconds;
                if (total > 0)
                {
                    _durationMs = total;
                    _suppressSeek = true;
                    SeekSlider.Maximum = Math.Max(1, _durationMs);
                    SeekSlider.Value = 0;
                    _suppressSeek = false;
                }
            }
        }
        catch
        {
            // Keep the metadata duration.
        }
        DurationText.Text = Format.Duration((long)_durationMs);
    }

    private void Player_MediaEnded(object? sender, EventArgs e)
    {
        if (_isSwitchingTrack || DateTime.UtcNow < _ignoreMediaEndedUntil) return;
        HandleTrackEnded();
    }

    private void Player_MediaFailed(object? sender, System.Windows.Media.ExceptionEventArgs e)
    {
        _isSwitchingTrack = false;
        _isPlaying = false;
        PlayPauseButton.Content = "▶";
        NowArtist.Text = "Playback failed";
    }

    private void HandleTrackEnded()
    {
        if (_repeatMode == 2)
        {
            try
            {
                _player.Position = TimeSpan.Zero;
                _player.Play();
                _isPlaying = true;
                PlayPauseButton.Content = "⏸";
            }
            catch
            {
                _isPlaying = false;
                PlayPauseButton.Content = "▶";
            }
            return;
        }
        if (_currentOnlineTrack != null || _currentLocalSong?.IsOnline == true)
        {
            StopPlayback();
            return;
        }
        PlayNextInternal(fromEnded: true);
    }

    private void PlayNextInternal(bool fromEnded)
    {
        if (_currentOnlineTrack != null || _currentLocalSong?.IsOnline == true) return;
        if (_queue.Count == 0)
        {
            if (fromEnded) StopPlayback();
            return;
        }
        if (_shuffle && _queue.Count > 1)
        {
            var nextIndex = _queueIndex;
            while (nextIndex == _queueIndex)
            {
                nextIndex = _random.Next(_queue.Count);
            }
            _queueIndex = nextIndex;
        }
        else if (_queueIndex + 1 < _queue.Count)
        {
            _queueIndex++;
        }
        else if (_repeatMode == 1)
        {
            _queueIndex = 0;
        }
        else
        {
            if (!fromEnded)
            {
                return;
            }
            StopPlayback();
            return;
        }
        _currentLocalSong = _queue[_queueIndex];
        OpenCurrentLocalSong();
    }

    private void StopPlayback()
    {
        _isSwitchingTrack = true;
        _ignoreMediaEndedUntil = DateTime.UtcNow.AddMilliseconds(500);
        try
        {
            _player.Stop();
        }
        catch
        {
            // Ignore stop errors.
        }
        _isSwitchingTrack = false;
        _isPlaying = false;
        PlayPauseButton.Content = "▶";
        _suppressSeek = true;
        SeekSlider.Value = 0;
        _suppressSeek = false;
        PositionText.Text = "0:00";
    }

    private void Timer_Tick(object? sender, EventArgs e)
    {
        if (_sleepAt != null && DateTime.Now >= _sleepAt.Value)
        {
            _sleepAt = null;
            if (_isPlaying)
            {
                _player.Pause();
                _isPlaying = false;
                PlayPauseButton.Content = "▶";
            }
            SleepBox.SelectedIndex = 0;
        }

        if (_currentLocalSong == null && _currentOnlineTrack == null) return;

        var positionMs = 0.0;
        try
        {
            positionMs = _player.Position.TotalMilliseconds;
        }
        catch
        {
            // Keep zero.
        }
        if (positionMs < 0) positionMs = 0;
        if (positionMs > _durationMs) positionMs = _durationMs;

        _suppressSeek = true;
        if (_durationMs > 0)
        {
            SeekSlider.Maximum = Math.Max(1, _durationMs);
            SeekSlider.Value = Math.Clamp(positionMs, 0, _durationMs);
        }
        _suppressSeek = false;
        PositionText.Text = Format.Duration((long)positionMs);
        DurationText.Text = Format.Duration((long)_durationMs);
    }

    private void PlayPauseButton_Click(object sender, RoutedEventArgs e)
    {
        if (_currentLocalSong == null && _currentOnlineTrack == null) return;
        if (_isPlaying)
        {
            _player.Pause();
            _isPlaying = false;
            PlayPauseButton.Content = "▶";
        }
        else
        {
            try
            {
                if (_durationMs > 0 && _player.Position.TotalMilliseconds >= _durationMs - 250)
                {
                    _player.Position = TimeSpan.Zero;
                }
            }
            catch
            {
                // Ignore seek errors before media opens.
            }
            _player.Play();
            _isPlaying = true;
            PlayPauseButton.Content = "⏸";
        }
    }

    private void PrevButton_Click(object sender, RoutedEventArgs e)
    {
        if (_currentOnlineTrack != null ||
            _currentLocalSong?.IsOnline == true ||
            _queue.Count == 0)
        {
            try
            {
                _player.Position = TimeSpan.Zero;
            }
            catch
            {
                // Ignore seek errors before media opens.
            }
            return;
        }
        try
        {
            if (_player.Position.TotalSeconds > 3)
            {
                _player.Position = TimeSpan.Zero;
                return;
            }
        }
        catch
        {
            // Continue with queue navigation.
        }
        if (_shuffle && _queue.Count > 1)
        {
            var prevIndex = _queueIndex;
            while (prevIndex == _queueIndex)
            {
                prevIndex = _random.Next(_queue.Count);
            }
            _queueIndex = prevIndex;
        }
        else if (_queueIndex > 0)
        {
            _queueIndex--;
        }
        else if (_repeatMode == 1)
        {
            _queueIndex = _queue.Count - 1;
        }
        else
        {
            // At the first track with repeat off, Previous restarts it just
            // like the mobile app instead of picking another track.
            try
            {
                _player.Position = TimeSpan.Zero;
            }
            catch
            {
                // Ignore seek errors before media opens.
            }
            return;
        }
        _currentLocalSong = _queue[_queueIndex];
        OpenCurrentLocalSong();
    }

    private void NextButton_Click(object sender, RoutedEventArgs e)
    {
        PlayNextInternal(fromEnded: false);
    }

    private void ShuffleButton_Click(object sender, RoutedEventArgs e)
    {
        _shuffle = !_shuffle;
        UpdateShuffleButton();
    }

    private void UpdateShuffleButton()
    {
        ShuffleButton.Content = _shuffle ? "Shuffle: On" : "Shuffle";
    }

    private void RepeatButton_Click(object sender, RoutedEventArgs e)
    {
        _repeatMode = (_repeatMode + 1) % 3;
        UpdateRepeatButton();
    }

    private void UpdateRepeatButton()
    {
        RepeatButton.Content = _repeatMode switch
        {
            1 => "Repeat: All",
            2 => "Repeat: One",
            _ => "Repeat: Off",
        };
    }

    private void SeekSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (!_ready || _suppressSeek) return;
        if (_currentLocalSong == null && _currentOnlineTrack == null) return;
        try
        {
            _player.Position = TimeSpan.FromMilliseconds(SeekSlider.Value);
            PositionText.Text = Format.Duration((long)SeekSlider.Value);
        }
        catch
        {
            // Ignore seeking before the media is ready.
        }
    }

    private void VolumeSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (!_ready) return;
        _player.Volume = VolumeSlider.Value;
    }

    private void SpeedBox_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_ready) return;
        double[] speeds = { 0.5, 0.75, 1.0, 1.25, 1.5, 2.0 };
        var index = Math.Clamp(SpeedBox.SelectedIndex, 0, speeds.Length - 1);
        _playbackSpeed = (float)speeds[index];
        try
        {
            _player.SpeedRatio = _playbackSpeed;
        }
        catch
        {
            // Ignore speed changes before media opens.
        }
    }

    private void SleepBox_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_ready) return;
        int[] minutes = { 0, 5, 10, 15, 30, 60 };
        var index = Math.Clamp(SleepBox.SelectedIndex, 0, minutes.Length - 1);
        _sleepAt = minutes[index] == 0 ? null : DateTime.Now.AddMinutes(minutes[index]);
    }

    // ---------------------------------------------------------------------
    // Account and cloud sync
    // ---------------------------------------------------------------------

    public LocalSyncSnapshot BuildLocalSyncSnapshot()
    {
        var favorites = DistinctRows(_state.OnlineFavoriteIds.Select(trackId =>
        {
            if (!_state.OnlineTracks.TryGetValue(trackId, out var stored) || stored == null) return null;
            return new SyncTrackRow(trackId, stored.Title, stored.Artist);
        }));

        var downloads = DistinctRows(_state.DownloadedOnlineIds.Select(trackId =>
        {
            if (!_state.OnlineTracks.TryGetValue(trackId, out var stored) || stored == null) return null;
            return new SyncTrackRow(trackId, stored.Title, stored.Artist);
        }));

        var playlists = new List<LocalSyncPlaylist>();
        foreach (var playlist in _state.Playlists)
        {
            var tracks = DistinctRows(playlist.OnlineTrackIds.Select(trackId =>
            {
                if (!_state.OnlineTracks.TryGetValue(trackId, out var stored) || stored == null) return null;
                return new SyncTrackRow(trackId, stored.Title, stored.Artist);
            }));
            playlists.Add(new LocalSyncPlaylist
            {
                Id = CloudSyncIds.ParsePlaylistId(playlist.Id),
                Name = playlist.Name,
                Tracks = tracks,
            });
        }

        return new LocalSyncSnapshot
        {
            Favorites = favorites,
            Downloads = downloads,
            Playlists = playlists,
        };
    }

    private static List<SyncTrackRow> DistinctRows(IEnumerable<SyncTrackRow?> rows)
    {
        var seen = new HashSet<string>(StringComparer.Ordinal);
        var result = new List<SyncTrackRow>();
        foreach (var row in rows)
        {
            if (row == null || string.IsNullOrEmpty(row.TrackId)) continue;
            if (seen.Add(row.TrackId)) result.Add(row);
        }
        return result;
    }

    public void ApplyRemoteSyncSnapshot(
        RemoteSyncSnapshot snapshot,
        HashSet<long> pendingPlaylistIds)
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.Invoke(() => ApplyRemoteSyncSnapshot(snapshot, pendingPlaylistIds));
            return;
        }

        var tracksByPlaylist = snapshot.PlaylistTracks
            .GroupBy(row => row.PlaylistId)
            .ToDictionary(
                group => group.Key,
                group => group.OrderBy(row => row.Position).ToList()
            );

        foreach (var row in snapshot.Favorites)
        {
            RememberStoredOnlineTrack(row.TrackId, row.Title, row.Artist, "", 0, "");
            if (!_state.OnlineFavoriteIds.Contains(row.TrackId))
            {
                _state.OnlineFavoriteIds.Add(row.TrackId);
            }
        }
        foreach (var row in snapshot.Downloads)
        {
            RememberStoredOnlineTrack(row.TrackId, row.Title, row.Artist, "", 0, "");
        }
        foreach (var row in snapshot.PlaylistTracks)
        {
            RememberStoredOnlineTrack(row.TrackId, row.Title, row.Artist, "", 0, "");
        }

        foreach (var remotePlaylist in snapshot.Playlists)
        {
            if (pendingPlaylistIds.Contains(remotePlaylist.Id)) continue;
            var remoteTracks = tracksByPlaylist.TryGetValue(remotePlaylist.Id, out var rows)
                ? rows
                : new List<SyncPlaylistTrackRow>();
            var seenSongIds = new HashSet<string>(StringComparer.Ordinal);
            var remoteTrackIds = new List<string>();
            foreach (var row in remoteTracks)
            {
                if (string.IsNullOrEmpty(row.TrackId)) continue;
                if (seenSongIds.Add(row.TrackId)) remoteTrackIds.Add(row.TrackId);
            }
            var remoteName = string.IsNullOrWhiteSpace(remotePlaylist.Name)
                ? "Playlist"
                : remotePlaylist.Name;
            var existing = _state.Playlists.FirstOrDefault(playlist =>
                CloudSyncIds.ParsePlaylistId(playlist.Id) == remotePlaylist.Id);
            if (existing != null)
            {
                var missing = remoteTrackIds
                    .Where(trackId => !existing.OnlineTrackIds.Contains(trackId))
                    .ToList();
                var adoptName = !string.Equals(existing.Name, remoteName, StringComparison.Ordinal) &&
                    !pendingPlaylistIds.Contains(remotePlaylist.Id);
                if (missing.Count > 0)
                {
                    existing.OnlineTrackIds.AddRange(missing);
                }
                if (adoptName)
                {
                    existing.Name = remoteName;
                }
            }
            else
            {
                _state.Playlists.Add(new SavedPlaylist
                {
                    Id = remotePlaylist.Id.ToString(),
                    Name = remoteName,
                    OnlineTrackIds = remoteTrackIds,
                });
            }
        }

        _store.SaveState(_state);
        ReloadLibrary();
        RefreshPlaylists();
        ApplyOnlineFavoriteMarks();
        RefreshAccountUi();
    }

    private void Sync_StateChanged(CloudSyncState state)
    {
        ApplySyncState(state);
    }

    private void ApplySyncState(CloudSyncState state)
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.Invoke(() => ApplySyncState(state));
            return;
        }
        _remoteDownloads.Clear();
        foreach (var row in state.RemoteDownloads)
        {
            _remoteDownloads.Add(row);
        }
        UpdateAccountStatus(state);
    }

    private void RefreshAccountUi()
    {
        ApplySyncState(_sync.State);
    }

    private void UpdateAccountStatus(CloudSyncState state)
    {
        var user = _auth.CachedUser();
        if (user != null)
        {
            AccountUserText.Text = string.IsNullOrWhiteSpace(user.Name)
                ? "Signed in"
                : user.Name;
            AccountEmailText.Text = user.Email;
        }
        else
        {
            AccountUserText.Text = _auth.IsConfigured ? "Not signed in" : "Account not configured";
            AccountEmailText.Text = _auth.IsConfigured
                ? "Sign in with a Neon account to sync favorites, playlists, and downloads."
                : "Account sign-in isn't configured in this build.";
        }
        SignOutButton.Visibility = user != null ? Visibility.Visible : Visibility.Collapsed;

        var statusText = state.Status switch
        {
            CloudSyncStatus.Syncing => "Syncing...",
            CloudSyncStatus.Synced => "Synced",
            CloudSyncStatus.Failed => state.StatusMessage ?? "Sync failed, will retry",
            CloudSyncStatus.NotConfigured => state.StatusMessage ?? "Cloud sync isn't configured in this build.",
            _ => "Sync idle",
        };
        var parts = new List<string> { statusText };
        if (user != null)
        {
            parts.Add($"{state.PendingCount} pending");
            if (state.LastSyncedAtMs is long lastSynced)
            {
                var localTime = DateTimeOffset.FromUnixTimeMilliseconds(lastSynced).ToLocalTime();
                parts.Add($"Last synced {localTime:g}");
            }
        }
        AccountStatusText.Text = string.Join(" · ", parts);
    }

    private void SyncNowButton_Click(object sender, RoutedEventArgs e)
    {
        if (!_auth.IsConfigured)
        {
            AccountStatusText.Text = "Account sign-in isn't configured in this build.";
            return;
        }
        if (_auth.CachedUser() == null)
        {
            AccountStatusText.Text = "Sign in to sync your online library.";
            return;
        }
        _sync.RetryNow();
        RefreshAccountUi();
    }

    private void SignOutButton_Click(object sender, RoutedEventArgs e)
    {
        _signOut();
    }

    private void RemoteDownloadsList_MouseDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (RemoteDownloadsList.SelectedItem is SyncTrackRow row)
        {
            _ = RestoreRemoteDownloadAsync(row);
        }
    }

    private void RestoreDownloadButton_Click(object sender, RoutedEventArgs e)
    {
        if (RemoteDownloadsList.SelectedItem is SyncTrackRow row)
        {
            _ = RestoreRemoteDownloadAsync(row);
        }
    }

    private async Task RestoreRemoteDownloadAsync(SyncTrackRow row)
    {
        if (_restoringDownload) return;
        _restoringDownload = true;
        AccountStatusText.Text = $"Restoring {row.Title}...";
        try
        {
            if (!long.TryParse(row.TrackId, out var numericId) || numericId <= 0)
            {
                throw new InvalidOperationException("Preview unavailable.");
            }
            OnlineTrack? track = null;
            if (_state.OnlineTracks.TryGetValue(row.TrackId, out var stored) &&
                stored != null &&
                !string.IsNullOrWhiteSpace(stored.PreviewUrl))
            {
                track = new OnlineTrack
                {
                    Id = numericId,
                    Title = stored.Title,
                    Artist = stored.Artist,
                    Album = stored.Album,
                    DurationMs = stored.DurationMs,
                    PreviewUrl = stored.PreviewUrl,
                };
            }
            else
            {
                track = await DeezerClient.GetTrackAsync(numericId);
            }
            if (track == null || string.IsNullOrWhiteSpace(track.PreviewUrl))
            {
                throw new InvalidOperationException("Preview unavailable.");
            }
            var fileName = LibraryStore.SanitizeFileName($"{track.Artist} - {track.Title}") + ".mp3";
            var destination = _store.UniqueDestination(fileName);
            AccountStatusText.Text = $"Downloading {track.Title}...";
            await DeezerClient.DownloadAsync(track.PreviewUrl, destination);
            RememberDownloadedTrack(track, destination);
            _store.SaveState(_state);
            ReloadLibrary();
            RefreshPlaylists();
            UpdateAccountStatus(_sync.State);
            AccountStatusText.Text += $" · Downloaded {track.Title}";
        }
        catch (Exception error)
        {
            UpdateAccountStatus(_sync.State);
            AccountStatusText.Text = "Restore failed: " + error.Message;
        }
        finally
        {
            _restoringDownload = false;
        }
    }
}
