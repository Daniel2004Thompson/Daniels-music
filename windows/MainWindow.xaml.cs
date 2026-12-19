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

public partial class MainWindow : Window
{
    private readonly LibraryStore _store = new();
    private PersistedState _state;
    private readonly List<Song> _allSongs = new();
    private readonly ObservableCollection<Song> _visibleSongs = new();
    private readonly ObservableCollection<Song> _playlistSongs = new();
    private readonly ObservableCollection<OnlineTrack> _onlineResults = new();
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

    public MainWindow()
    {
        InitializeComponent();
        _state = _store.LoadState();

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

        LibraryList.ItemsSource = _visibleSongs;
        PlaylistSongsList.ItemsSource = _playlistSongs;
        InternetList.ItemsSource = _onlineResults;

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
        return version != null ? $"{version.Major}.{version.Minor}.{version.Build}" : "14.0.1";
    }

    private void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        ReloadLibrary();
        RefreshPlaylists();
        _ready = true;
        UpdateShuffleButton();
        UpdateRepeatButton();
        _timer.Start();
    }

    private void MainWindow_Closed(object? sender, EventArgs e)
    {
        _timer.Stop();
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
        foreach (var song in _allSongs)
        {
            song.IsFavorite = favorites.Contains(song.FilePath);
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
        song.IsFavorite = !song.IsFavorite;
        if (song.IsFavorite)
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
        if (playlist.SongPaths.Contains(song.FilePath, StringComparer.OrdinalIgnoreCase)) return;
        playlist.SongPaths.Add(song.FilePath);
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
        PlaylistsList.ItemsSource = null;
        PlaylistsList.ItemsSource = _state.Playlists;
        PlaylistPicker.ItemsSource = null;
        PlaylistPicker.ItemsSource = _state.Playlists;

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
        var playlist = new SavedPlaylist { Name = name };
        _state.Playlists.Add(playlist);
        NewPlaylistBox.Text = "";
        _store.SaveState(_state);
        RefreshPlaylists(playlist.Id);
    }

    private void DeletePlaylistButton_Click(object sender, RoutedEventArgs e)
    {
        if (PlaylistsList.SelectedItem is not SavedPlaylist playlist) return;
        _state.Playlists.Remove(playlist);
        _store.SaveState(_state);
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
        playlist.SongPaths.RemoveAll(
            path => string.Equals(path, song.FilePath, StringComparison.OrdinalIgnoreCase)
        );
        _store.SaveState(_state);
        RefreshPlaylistSongs(playlist);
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
            if (!_state.Files.Contains(destination, StringComparer.OrdinalIgnoreCase))
            {
                _state.Files.Add(destination);
            }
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
        var song = _currentLocalSong;
        if (song == null) return;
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
        PlayNextInternal(fromEnded: true);
    }

    private void PlayNextInternal(bool fromEnded)
    {
        if (_currentOnlineTrack != null || _queue.Count == 0)
        {
            StopPlayback();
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
        if (_currentOnlineTrack != null || _queue.Count == 0)
        {
            StopPlayback();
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
}
