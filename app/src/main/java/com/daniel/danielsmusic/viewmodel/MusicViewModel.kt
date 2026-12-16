package com.daniel.danielsmusic.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daniel.danielsmusic.data.LibraryFilter
import com.daniel.danielsmusic.data.LibraryPreferences
import com.daniel.danielsmusic.data.MusicRepository
import com.daniel.danielsmusic.data.Playlist
import com.daniel.danielsmusic.data.Song
import com.daniel.danielsmusic.data.SortMode
import com.daniel.danielsmusic.data.ThemeMode
import com.daniel.danielsmusic.data.hasAudioPermission
import com.daniel.danielsmusic.player.PlayerConnection
import com.daniel.danielsmusic.player.PlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MusicRepository(application.applicationContext)
    private val preferences = LibraryPreferences(application.applicationContext)
    private val playerConnection = PlayerConnection(
        context = application.applicationContext,
        initialSpeed = preferences.loadPlaybackSpeed(),
    )

    private val _hasPermission = MutableStateFlow(hasAudioPermission(application))
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    private val _allSongs = MutableStateFlow<List<Song>>(emptyList())
    val allSongs: StateFlow<List<Song>> = _allSongs.asStateFlow()

    private val _playlists = MutableStateFlow(preferences.loadPlaylists())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _sortMode = MutableStateFlow(preferences.loadSortMode())
    val sortMode: StateFlow<SortMode> = _sortMode.asStateFlow()

    private val _libraryFilter = MutableStateFlow(preferences.loadLibraryFilter())
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _favoriteIds = MutableStateFlow(preferences.loadFavoriteIds())
    val favoriteIds: StateFlow<Set<Long>> = _favoriteIds.asStateFlow()

    private val _themeMode = MutableStateFlow(preferences.loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(preferences.loadDynamicColor())
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val songs: StateFlow<List<Song>> = combine(
        _allSongs,
        _query,
        _sortMode,
        _libraryFilter,
        _favoriteIds,
    ) { allSongs, query, sortMode, filter, favorites ->
        var result = allSongs

        if (filter == LibraryFilter.FAVORITES) {
            result = result.filter { song -> song.id in favorites }
        }

        val term = query.trim()
        if (term.isNotEmpty()) {
            result = result.filter { song ->
                song.title.contains(term, ignoreCase = true) ||
                    song.artist.contains(term, ignoreCase = true) ||
                    song.album.contains(term, ignoreCase = true)
            }
        }

        when (sortMode) {
            SortMode.TITLE -> result.sortedBy { song -> song.title.lowercase() }
            SortMode.ARTIST -> result.sortedWith(
                compareBy<Song>({ it.artist.lowercase() }, { it.title.lowercase() }),
            )
            SortMode.ALBUM -> result.sortedWith(
                compareBy<Song>(
                    { it.album.lowercase() },
                    { it.trackNumber },
                    { it.title.lowercase() },
                ),
            )
            SortMode.DURATION -> result.sortedByDescending { song -> song.durationMs }
            SortMode.RECENTLY_ADDED -> result.sortedByDescending { song -> song.dateAddedSeconds }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList(),
    )

    val playerState: StateFlow<PlayerUiState> = playerConnection.state

    private var loadJob: Job? = null

    init {
        if (_hasPermission.value) {
            loadSongs()
        }
        viewModelScope.launch {
            while (isActive) {
                playerConnection.refreshProgress()
                delay(500L)
            }
        }
    }

    /**
     * Re-checks the audio permission whenever the activity resumes, for example after the user
     * returns from the system settings screen.
     */
    fun refreshPermission() {
        val granted = hasAudioPermission(getApplication<Application>())
        val wasGranted = _hasPermission.value
        _hasPermission.value = granted

        if (granted) {
            if (!wasGranted ||
                (_allSongs.value.isEmpty() && !_isLoading.value && _errorMessage.value == null)
            ) {
                loadSongs()
            }
        } else {
            clearLibrary()
        }
    }

    /** Called with the result of the runtime permission dialog. */
    fun onPermissionResult(granted: Boolean) {
        _hasPermission.value = granted
        if (granted) {
            loadSongs()
        } else {
            clearLibrary()
        }
    }

    fun loadSongs() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            val result = withContext(Dispatchers.IO) { repository.loadSongs() }
            result
                .onSuccess { loadedSongs ->
                    _allSongs.value = loadedSongs
                }
                .onFailure {
                    _allSongs.value = emptyList()
                    _errorMessage.value = "Couldn't read your music library. Please try again."
                }
            _isLoading.value = false
        }
    }

    fun setQuery(value: String) {
        _query.value = value
    }

    fun setSortMode(mode: SortMode) {
        _sortMode.value = mode
        preferences.saveSortMode(mode)
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
        preferences.saveLibraryFilter(filter)
    }

    fun toggleFavorite(songId: Long) {
        _favoriteIds.update { current ->
            val updated = if (songId in current) current - songId else current + songId
            preferences.saveFavoriteIds(updated)
            updated
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        preferences.saveThemeMode(mode)
    }

    fun setDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        preferences.saveDynamicColor(enabled)
    }

    fun playSong(song: Song) {
        val visibleSongs = songs.value
        val queue = if (visibleSongs.any { it.id == song.id }) visibleSongs else listOf(song)
        playerConnection.play(queue, song)
    }

    fun playAllShuffled() {
        val visibleSongs = songs.value
        val first = visibleSongs.firstOrNull() ?: return
        playerConnection.play(visibleSongs, first, shuffle = true)
    }

    fun createPlaylist(name: String, initialSongId: Long? = null): Long? {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return null

        var playlistId = System.currentTimeMillis()
        while (_playlists.value.any { playlist -> playlist.id == playlistId }) {
            playlistId += 1L
        }

        val playlist = Playlist(
            id = playlistId,
            name = trimmedName,
            songIds = initialSongId?.let { listOf(it) } ?: emptyList(),
        )
        updatePlaylists(_playlists.value + playlist)
        return playlist.id
    }

    fun renamePlaylist(playlistId: Long, name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        updatePlaylists(
            _playlists.value.map { playlist ->
                if (playlist.id == playlistId) playlist.copy(name = trimmedName) else playlist
            },
        )
    }

    fun deletePlaylist(playlistId: Long) {
        updatePlaylists(_playlists.value.filterNot { it.id == playlistId })
    }

    fun addSongToPlaylist(playlistId: Long, songId: Long) {
        updatePlaylists(
            _playlists.value.map { playlist ->
                if (playlist.id == playlistId && songId !in playlist.songIds) {
                    playlist.copy(songIds = playlist.songIds + songId)
                } else {
                    playlist
                }
            },
        )
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        updatePlaylists(
            _playlists.value.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(songIds = playlist.songIds - songId)
                } else {
                    playlist
                }
            },
        )
    }

    fun playPlaylist(playlistId: Long, startSongId: Long? = null) {
        val songs = playlistSongs(playlistId)
        if (songs.isEmpty()) return
        val startSong = songs.firstOrNull { it.id == startSongId } ?: songs.first()
        playerConnection.play(songs, startSong)
    }

    fun playPlaylistShuffled(playlistId: Long) {
        val songs = playlistSongs(playlistId)
        val first = songs.firstOrNull() ?: return
        playerConnection.play(songs, first, shuffle = true)
    }

    private fun playlistSongs(playlistId: Long): List<Song> {
        val playlist = _playlists.value.firstOrNull { it.id == playlistId } ?: return emptyList()
        val songsById = _allSongs.value.associateBy { it.id }
        return playlist.songIds.mapNotNull { songId -> songsById[songId] }
    }

    private fun updatePlaylists(playlists: List<Playlist>) {
        _playlists.value = playlists
        preferences.savePlaylists(playlists)
    }

    fun playNext(song: Song) {
        playerConnection.playNext(song)
    }

    fun addToQueue(song: Song) {
        playerConnection.addToQueue(song)
    }

    fun jumpToQueueItem(index: Int) {
        playerConnection.jumpToQueueItem(index)
    }

    fun removeQueueItem(index: Int) {
        playerConnection.removeQueueItem(index)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playerConnection.moveQueueItem(fromIndex, toIndex)
    }

    fun togglePlayPause() {
        playerConnection.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playerConnection.seekTo(positionMs)
    }

    fun skipNext() {
        playerConnection.skipNext()
    }

    fun skipPrevious() {
        playerConnection.skipPrevious()
    }

    fun toggleShuffle() {
        playerConnection.toggleShuffle()
    }

    fun cycleRepeatMode() {
        playerConnection.cycleRepeatMode()
    }

    fun setPlaybackSpeed(speed: Float) {
        playerConnection.setPlaybackSpeed(speed)
        preferences.savePlaybackSpeed(speed.coerceIn(0.5f, 2f))
    }

    fun setSleepTimer(minutes: Int?) {
        playerConnection.setSleepTimer(minutes)
    }

    private fun clearLibrary() {
        loadJob?.cancel()
        loadJob = null
        _isLoading.value = false
        _allSongs.value = emptyList()
        _errorMessage.value = null
    }

    override fun onCleared() {
        playerConnection.release()
        super.onCleared()
    }
}
