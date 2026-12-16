package com.daniel.danielsmusic.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daniel.danielsmusic.BuildConfig
import com.daniel.danielsmusic.data.AudiusRepository
import com.daniel.danielsmusic.data.FolderMusicScanner
import com.daniel.danielsmusic.data.FolderScanResult
import com.daniel.danielsmusic.data.JamendoRepository
import com.daniel.danielsmusic.data.LibraryFilter
import com.daniel.danielsmusic.data.LibraryPreferences
import com.daniel.danielsmusic.data.MusicRepository
import com.daniel.danielsmusic.data.NoInternetException
import com.daniel.danielsmusic.data.OnlineSource
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.OnlineUiState
import com.daniel.danielsmusic.data.Playlist
import com.daniel.danielsmusic.data.Song
import com.daniel.danielsmusic.data.SongMetadataStore
import com.daniel.danielsmusic.data.SortMode
import com.daniel.danielsmusic.data.ThemeMode
import com.daniel.danielsmusic.data.downloadTrackToMusicFolder
import com.daniel.danielsmusic.data.hasAudioPermission
import com.daniel.danielsmusic.data.legacyWritePermission
import com.daniel.danielsmusic.data.needsLegacyWritePermission
import com.daniel.danielsmusic.data.onlineSongId
import com.daniel.danielsmusic.player.PlayerConnection
import com.daniel.danielsmusic.player.PlayerUiState
import kotlinx.coroutines.CancellationException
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
    private val jamendoRepository = JamendoRepository(BuildConfig.JAMENDO_CLIENT_ID)
    private val audiusRepository = AudiusRepository()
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

    private val _onlineState = MutableStateFlow(
        OnlineUiState(clientIdMissing = !jamendoRepository.hasClientId),
    )
    val onlineState: StateFlow<OnlineUiState> = _onlineState.asStateFlow()

    private val _audiusState = MutableStateFlow(OnlineUiState())
    val audiusState: StateFlow<OnlineUiState> = _audiusState.asStateFlow()

    private val _onlineSource = MutableStateFlow(OnlineSource.JAMENDO)
    val onlineSource: StateFlow<OnlineSource> = _onlineSource.asStateFlow()

    private val _onlineQuery = MutableStateFlow("")
    val onlineQuery: StateFlow<String> = _onlineQuery.asStateFlow()

    private val _downloadedOnlineIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadedOnlineIds: StateFlow<Set<String>> = _downloadedOnlineIds.asStateFlow()

    private val _downloadedOnlineTracks = MutableStateFlow<List<OnlineTrack>>(emptyList())
    val downloadedOnlineTracks: StateFlow<List<OnlineTrack>> =
        _downloadedOnlineTracks.asStateFlow()

    private val _onlineDownloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val onlineDownloadProgress: StateFlow<Map<String, Float>> =
        _onlineDownloadProgress.asStateFlow()

    private val _permissionRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val permissionRequests: SharedFlow<String> = _permissionRequests.asSharedFlow()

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
    private var onlineLoadJob: Job? = null
    private var onlineSearchJob: Job? = null
    private var audiusLoadJob: Job? = null
    private var audiusSearchJob: Job? = null
    private var pendingDownloadTrack: OnlineTrack? = null

    init {
        viewModelScope.launch {
            metadataStore.customNames
                .catch { emit(emptyMap<String, String>()) }
                .collect { names -> _customNames.value = names }
        }
        viewModelScope.launch {
            metadataStore.downloadedOnlineTrackIds
                .catch { emit(emptySet<String>()) }
                .collect { ids -> _downloadedOnlineIds.value = ids }
        }
        viewModelScope.launch {
            metadataStore.downloadedOnlineTracks
                .catch { emit(emptyList<OnlineTrack>()) }
                .collect { tracks -> _downloadedOnlineTracks.value = tracks }
        }
        viewModelScope.launch {
            playerConnection.messages.collect { message -> _messages.emit(message) }
        }
        if (_hasPermission.value) {
            loadSongs()
            if (_libraryFilter.value == LibraryFilter.ONLINE) {
                ensureCurrentOnlineLoaded()
            }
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
            if (_libraryFilter.value == LibraryFilter.ONLINE) {
                ensureCurrentOnlineLoaded()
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
            if (_libraryFilter.value == LibraryFilter.ONLINE) {
                ensureCurrentOnlineLoaded()
            }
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
        if (filter == LibraryFilter.ONLINE) {
            ensureCurrentOnlineLoaded()
        }
    }

    fun setOnlineQuery(value: String) {
        _onlineQuery.value = value
        when (_onlineSource.value) {
            OnlineSource.JAMENDO -> {
                if (!jamendoRepository.hasClientId) return
                if (_onlineState.value.clientIdMissing) return
                onlineSearchJob?.cancel()
                onlineSearchJob = viewModelScope.launch {
                    delay(400L)
                    loadOnlineTracks(value)
                }
            }
            OnlineSource.AUDIUS -> {
                audiusSearchJob?.cancel()
                audiusSearchJob = viewModelScope.launch {
                    delay(400L)
                    loadAudiusTracks(value)
                }
            }
        }
    }

    fun setOnlineSource(source: OnlineSource) {
        if (_onlineSource.value == source) return
        _onlineSource.value = source
        onlineSearchJob?.cancel()
        audiusSearchJob?.cancel()
        when (source) {
            OnlineSource.JAMENDO -> loadOnlineTracks(_onlineQuery.value)
            OnlineSource.AUDIUS -> loadAudiusTracks(_onlineQuery.value)
        }
    }

    fun openOnlineTracks() {
        ensureCurrentOnlineLoaded()
    }

    fun retryOnlineTracks() {
        when (_onlineSource.value) {
            OnlineSource.JAMENDO -> loadOnlineTracks(_onlineQuery.value)
            OnlineSource.AUDIUS -> loadAudiusTracks(_onlineQuery.value)
        }
    }

    fun playDownloadedTrack(track: OnlineTrack) {
        val localUri = track.localUri?.let { value ->
            runCatching { Uri.parse(value) }.getOrNull()
        }
        val localMediaId = localUri?.lastPathSegment
        val song = allSongs.value.firstOrNull { candidate ->
            val candidateId = candidate.uri.lastPathSegment
            (localMediaId != null && candidateId == localMediaId) ||
                (candidate.title.equals(track.name, ignoreCase = true) &&
                    candidate.artist.equals(track.artistName, ignoreCase = true))
        }
        if (song != null) {
            playSong(song)
        } else {
            _messages.tryEmit("This download is no longer in your Music library")
        }
    }

    fun playOnlineTrack(track: OnlineTrack) {
        val currentTracks = when (_onlineSource.value) {
            OnlineSource.JAMENDO -> _onlineState.value.tracks
            OnlineSource.AUDIUS -> _audiusState.value.tracks
        }
        val tracks = if (currentTracks.any { it.id == track.id }) {
            currentTracks
        } else {
            listOf(track)
        }
        val queue = tracks.map { onlineTrack -> onlineTrack.toSong() }
        val selectedId = onlineSongId(track.id)
        val selected = queue.firstOrNull { song -> song.id == selectedId } ?: queue.first()
        playerConnection.play(queue, selected)
    }

    fun downloadOnlineTrack(track: OnlineTrack) {
        if (track.id in _downloadedOnlineIds.value) return
        if (_onlineDownloadProgress.value.containsKey(track.id)) return
        val downloadUrl = track.downloadUrl
        if (downloadUrl.isNullOrBlank()) {
            _messages.tryEmit("Download isn't available for this track")
            return
        }
        val app = getApplication<Application>()
        if (needsLegacyWritePermission(app)) {
            pendingDownloadTrack = track
            _permissionRequests.tryEmit(legacyWritePermission())
            return
        }
        startOnlineDownload(track, downloadUrl)
    }

    fun onStoragePermissionResult(granted: Boolean) {
        val track = pendingDownloadTrack ?: return
        pendingDownloadTrack = null
        if (!granted) {
            _messages.tryEmit("Storage permission is needed to download")
            return
        }
        if (track.id in _downloadedOnlineIds.value) return
        val downloadUrl = track.downloadUrl
        if (downloadUrl.isNullOrBlank()) {
            _messages.tryEmit("Download isn't available for this track")
            return
        }
        startOnlineDownload(track, downloadUrl)
    }

    private fun ensureCurrentOnlineLoaded() {
        when (_onlineSource.value) {
            OnlineSource.JAMENDO -> ensureOnlineLoaded()
            OnlineSource.AUDIUS -> ensureAudiusLoaded()
        }
    }

    private fun ensureOnlineLoaded() {
        val state = _onlineState.value
        if (state.clientIdMissing || state.isLoading || state.hasLoaded) return
        loadOnlineTracks(_onlineQuery.value)
    }

    private fun ensureAudiusLoaded() {
        val state = _audiusState.value
        if (state.isLoading || state.hasLoaded) return
        loadAudiusTracks(_onlineQuery.value)
    }

    private fun loadOnlineTracks(query: String) {
        if (!jamendoRepository.hasClientId) {
            _onlineState.value = OnlineUiState(clientIdMissing = true)
            return
        }
        onlineLoadJob?.cancel()
        _onlineState.update { state ->
            state.copy(
                tracks = emptyList(),
                isLoading = true,
                errorMessage = null,
                clientIdMissing = false,
            )
        }
        onlineLoadJob = viewModelScope.launch {
            val result = jamendoRepository.loadTracks(query)
            result
                .onSuccess { tracks ->
                    _onlineState.update { state ->
                        state.copy(
                            tracks = tracks,
                            isLoading = false,
                            errorMessage = null,
                            hasLoaded = true,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    Log.e("DanielsMusicOnline", "Failed to load Jamendo tracks", error)
                    val baseMessage = when (error) {
                        is NoInternetException ->
                            "No internet connection. Check your connection and try again."
                        else -> "Couldn't load online tracks. Please try again."
                    }
                    val detail = error.message?.takeIf {
                        error !is NoInternetException && it.isNotBlank()
                    }
                    val message = if (detail != null) "$baseMessage ($detail)" else baseMessage
                    _onlineState.update { state ->
                        state.copy(
                            tracks = emptyList(),
                            isLoading = false,
                            errorMessage = message,
                            hasLoaded = false,
                        )
                    }
                }
        }
    }

    private fun loadAudiusTracks(query: String) {
        audiusLoadJob?.cancel()
        _audiusState.update { state ->
            state.copy(
                tracks = emptyList(),
                isLoading = true,
                errorMessage = null,
                clientIdMissing = false,
            )
        }
        audiusLoadJob = viewModelScope.launch {
            val result = audiusRepository.loadTracks(query)
            result
                .onSuccess { tracks ->
                    _audiusState.update { state ->
                        state.copy(
                            tracks = tracks,
                            isLoading = false,
                            errorMessage = null,
                            hasLoaded = true,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    Log.e("DanielsMusicOnline", "Failed to load Audius tracks", error)
                    val baseMessage = when (error) {
                        is NoInternetException ->
                            "No internet connection. Check your connection and try again."
                        else -> "Couldn't load Audius tracks. Please try again."
                    }
                    val detail = error.message?.takeIf {
                        error !is NoInternetException && it.isNotBlank()
                    }
                    val message = if (detail != null) "$baseMessage ($detail)" else baseMessage
                    _audiusState.update { state ->
                        state.copy(
                            tracks = emptyList(),
                            isLoading = false,
                            errorMessage = message,
                            hasLoaded = false,
                        )
                    }
                }
        }
    }

    private fun startOnlineDownload(track: OnlineTrack, downloadUrl: String) {
        viewModelScope.launch {
            _onlineDownloadProgress.update { progress ->
                progress + (track.id to 0f)
            }
            try {
                val result: Result<Uri> = withContext(Dispatchers.IO) {
                    try {
                        val uri = downloadTrackToMusicFolder(
                            context = getApplication<Application>(),
                            track = track,
                            downloadUrl = downloadUrl,
                            onProgress = { progress ->
                                _onlineDownloadProgress.update { current ->
                                    current + (track.id to progress)
                                }
                            },
                        )
                        Result.success(uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                result
                    .onSuccess { downloadedUri ->
                        val downloadedTrack = track.copy(localUri = downloadedUri.toString())
                        runCatching { metadataStore.markOnlineTrackDownloaded(track.id) }
                        runCatching {
                            metadataStore.saveDownloadedOnlineTrack(downloadedTrack)
                        }
                        _downloadedOnlineIds.update { ids -> ids + track.id }
                        _downloadedOnlineTracks.update { tracks ->
                            listOf(downloadedTrack) + tracks.filterNot { existing ->
                                existing.id == track.id
                            }
                        }
                        _messages.tryEmit("Downloaded to Music")
                        loadSongs()
                    }
                    .onFailure { error ->
                        Log.e("DanielsMusicOnline", "Failed to download track ${track.id}", error)
                        val message = if (error is NoInternetException) {
                            "No internet connection. Couldn't download this track."
                        } else {
                            val detail = error.message?.takeIf { it.isNotBlank() }
                            if (detail != null) {
                                "Couldn't download this track ($detail)"
                            } else {
                                "Couldn't download this track"
                            }
                        }
                        _messages.tryEmit(message)
                    }
            } finally {
                _onlineDownloadProgress.update { progress -> progress - track.id }
            }
        }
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

    fun pausePlayback() {
        playerConnection.pausePlayback()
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
