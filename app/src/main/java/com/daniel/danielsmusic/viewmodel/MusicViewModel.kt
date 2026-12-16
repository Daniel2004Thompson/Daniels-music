package com.daniel.danielsmusic.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daniel.danielsmusic.data.FolderMusicScanner
import com.daniel.danielsmusic.data.FolderScanResult
import com.daniel.danielsmusic.data.LibraryFilter
import com.daniel.danielsmusic.data.LibraryPreferences
import com.daniel.danielsmusic.data.MusicRepository
import com.daniel.danielsmusic.data.Playlist
import com.daniel.danielsmusic.data.Song
import com.daniel.danielsmusic.data.SongMetadataStore
import com.daniel.danielsmusic.data.SortMode
import com.daniel.danielsmusic.data.ThemeMode
import com.daniel.danielsmusic.data.hasAudioPermission
import com.daniel.danielsmusic.player.PlayerConnection
import com.daniel.danielsmusic.player.PlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MusicRepository(application.applicationContext)
    private val preferences = LibraryPreferences(application.applicationContext)
    private val metadataStore = SongMetadataStore(application.applicationContext)
    private val folderScanner = FolderMusicScanner(application.applicationContext)
    private val playerConnection = PlayerConnection(
        context = application.applicationContext,
        initialSpeed = preferences.loadPlaybackSpeed(),
    )

    private val _hasPermission = MutableStateFlow(hasAudioPermission(application))
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    private val _baseSongs = MutableStateFlow<List<Song>>(emptyList())
    private val _customNames = MutableStateFlow<Map<String, String>>(emptyMap())
    val allSongs: StateFlow<List<Song>> = combine(
        _baseSongs,
        _customNames,
    ) { baseSongs, customNames ->
        baseSongs.map { song ->
            val customName = customNames[song.uri.toString()]
            if (customName.isNullOrBlank()) song else song.copy(title = customName)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList(),
    )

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

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val songs: StateFlow<List<Song>> = combine(
        allSongs,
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
        viewModelScope.launch {
            metadataStore.customNames
                .catch { emit(emptyMap<String, String>()) }
                .collect { names -> _customNames.value = names }
        }
        viewModelScope.launch {
            playerConnection.messages.collect { message -> _messages.emit(message) }
        }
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
     * returns from the system settings screen, and rescans the library.
     */
    fun refreshPermission() {
        val granted = hasAudioPermission(getApplication<Application>())
        _hasPermission.value = granted

        if (granted) {
            loadSongs()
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

            val outcome = withContext(Dispatchers.IO) {
                val mediaSongs = repository.loadSongs().getOrNull()
                val folderUris = runCatching { metadataStore.loadFolderUris() }
                    .getOrDefault(emptyList())
                    .mapNotNull { value ->
                        runCatching { Uri.parse(value) }.getOrNull()
                    }
                val scanResult = if (folderUris.isEmpty()) {
                    FolderScanResult(emptyList())
                } else {
                    runCatching { folderScanner.scan(folderUris) }
                        .getOrDefault(FolderScanResult(emptyList()))
                }
                LoadOutcome(mediaSongs = mediaSongs, scan = scanResult)
            }

            if (outcome.mediaSongs == null && outcome.scan.songs.isEmpty()) {
                _baseSongs.value = emptyList()
                _errorMessage.value = "Couldn't read your music library. Please try again."
            } else {
                _baseSongs.value = outcome.mediaSongs.orEmpty() + outcome.scan.songs
            }
            if (outcome.scan.skippedCount > 0) {
                _messages.tryEmit("Can't play this file")
            }
            _isLoading.value = false
        }
    }

    fun addMusicFolder(treeUri: Uri) {
        viewModelScope.launch {
            val permissionSaved = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }.isSuccess
            }
            if (!permissionSaved) {
                _messages.tryEmit("Couldn't save access to that folder")
            }
            runCatching { metadataStore.addFolderUri(treeUri.toString()) }
                .onFailure { _messages.tryEmit("Couldn't save that folder") }
            loadSongs()
        }
    }

    fun renameSong(song: Song, newName: String) {
        val trimmedName = newName.trim()
        if (trimmedName.isEmpty()) return
        val songKey = song.uri.toString()
        _customNames.update { current -> current + (songKey to trimmedName) }
        viewModelScope.launch {
            runCatching { metadataStore.setCustomName(songKey, trimmedName) }
                .onFailure { _messages.tryEmit("Couldn't save the new name") }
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
        val songsById = allSongs.value.associateBy { it.id }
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
        _baseSongs.value = emptyList()
        _errorMessage.value = null
    }

    override fun onCleared() {
        playerConnection.release()
        super.onCleared()
    }

    private data class LoadOutcome(
        val mediaSongs: List<Song>?,
        val scan: FolderScanResult,
    )
}
