package com.daniel.danielsmusic.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daniel.danielsmusic.data.DeezerRepository
import com.daniel.danielsmusic.data.FolderMusicScanner
import com.daniel.danielsmusic.data.FolderScanResult
import com.daniel.danielsmusic.data.LibraryFilter
import com.daniel.danielsmusic.data.LibraryPreferences
import com.daniel.danielsmusic.data.MUSICBRAINZ_SOURCE_LABEL
import com.daniel.danielsmusic.data.MUSICBRAINZ_TRACK_ID_PREFIX
import com.daniel.danielsmusic.data.MusicBrainzTrack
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
import com.daniel.danielsmusic.data.canDownload
import com.daniel.danielsmusic.data.downloadTrackToMusicFolder
import com.daniel.danielsmusic.data.findMdundoFullAudioMatch
import com.daniel.danielsmusic.data.hasAudioPermission
import com.daniel.danielsmusic.data.isMdundoTrack
import com.daniel.danielsmusic.data.isMusicBrainzTrack
import com.daniel.danielsmusic.data.legacyWritePermission
import com.daniel.danielsmusic.data.needsLegacyWritePermission
import com.daniel.danielsmusic.data.onlineSongId
import com.daniel.danielsmusic.data.searchMdundoTracks
import com.daniel.danielsmusic.data.searchMusicBrainzTracks
import com.daniel.danielsmusic.player.PlayerConnection
import com.daniel.danielsmusic.player.PlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import okhttp3.OkHttpClient
import java.util.Locale

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MusicRepository(application.applicationContext)
    private val preferences = LibraryPreferences(application.applicationContext)
    private val metadataStore = SongMetadataStore(application.applicationContext)
    private val folderScanner = FolderMusicScanner(application.applicationContext)
    private val deezerRepository = DeezerRepository()
    private val musicBrainzClient = OkHttpClient()
    private val mdundoClient = OkHttpClient()
    private val playerConnection = PlayerConnection(
        context = application.applicationContext,
        initialSpeed = preferences.loadPlaybackSpeed(),
    )

    private val _hasPermission = MutableStateFlow(hasAudioPermission(application))
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    private val _baseSongs = MutableStateFlow<List<Song>>(emptyList())
    private val _customNames = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _savedOnlineTracks = MutableStateFlow<List<OnlineTrack>>(emptyList())
    val allSongs: StateFlow<List<Song>> = combine(
        _baseSongs,
        _customNames,
        _savedOnlineTracks,
    ) { baseSongs, customNames, savedOnlineTracks ->
        val localSongs = baseSongs.map { song ->
            val customName = customNames[song.uri.toString()]
            if (customName.isNullOrBlank()) song else song.copy(title = customName)
        }
        val localIds = localSongs.mapTo(HashSet()) { song -> song.id }
        val onlineSongs = savedOnlineTracks.map { track ->
            val song = track.toSong()
            val customName = customNames[song.uri.toString()]
            if (customName.isNullOrBlank()) song else song.copy(title = customName)
        }.filterNot { song -> song.id in localIds }
        localSongs + onlineSongs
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

    private val _onlineState = MutableStateFlow(OnlineUiState())
    val onlineState: StateFlow<OnlineUiState> = _onlineState.asStateFlow()

    /** Online results shown alongside local matches while searching the library. */
    private val _webSearchState = MutableStateFlow(OnlineUiState())
    val webSearchState: StateFlow<OnlineUiState> = _webSearchState.asStateFlow()

    private val _onlineSource = MutableStateFlow(OnlineSource.DEEZER)
    val onlineSource: StateFlow<OnlineSource> = _onlineSource.asStateFlow()

    private val _onlineQuery = MutableStateFlow("")
    val onlineQuery: StateFlow<String> = _onlineQuery.asStateFlow()

    private val _musicBrainzState = MutableStateFlow(OnlineUiState())
    val musicBrainzState: StateFlow<OnlineUiState> = _musicBrainzState.asStateFlow()

    private val _musicBrainzQuery = MutableStateFlow("")
    val musicBrainzQuery: StateFlow<String> = _musicBrainzQuery.asStateFlow()

    private val _mdundoState = MutableStateFlow(OnlineUiState())
    val mdundoState: StateFlow<OnlineUiState> = _mdundoState.asStateFlow()

    private val _mdundoQuery = MutableStateFlow("")
    val mdundoQuery: StateFlow<String> = _mdundoQuery.asStateFlow()

    private val _onlineHasMore = MutableStateFlow(false)
    val onlineHasMore: StateFlow<Boolean> = _onlineHasMore.asStateFlow()

    private val _isLoadingMoreOnline = MutableStateFlow(false)
    val isLoadingMoreOnline: StateFlow<Boolean> = _isLoadingMoreOnline.asStateFlow()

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
    private var onlineLoadMoreJob: Job? = null
    private var onlineSearchJob: Job? = null
    private var webSearchJob: Job? = null
    private var webSearchVersion = 0
    private var musicBrainzSearchJob: Job? = null
    private var mdundoSearchJob: Job? = null
    private var deezerPlayJob: Job? = null
    private var pendingDownloadTrack: OnlineTrack? = null
    private var nextOnlinePageUrl: String? = null
    private var onlineRequestVersion = 0
    private var musicBrainzRequestVersion = 0
    private var musicBrainzLoadedQuery = ""
    private var mdundoRequestVersion = 0
    private var retriedDeezerSongId: Long? = null
    private var lastPlayedSongs: List<Song> = emptyList()
    private val recentOnlineTracksBySongId = mutableMapOf<Long, OnlineTrack>()
    private val onlineSearchCache =
        LinkedHashMap<String, CachedOnlineSearch>(16, 0.75f, true)
    private val musicBrainzTrackCache =
        LinkedHashMap<String, List<OnlineTrack>>(16, 0.75f, true)
    private val mdundoSearchCache =
        LinkedHashMap<String, List<OnlineTrack>>(16, 0.75f, true)
    private val musicBrainzPreviewCache =
        LinkedHashMap<String, OnlineTrack>(16, 0.75f, true)

    init {
        playerConnection.playbackErrorHandler = { mediaId ->
            handleDeezerPlaybackError(mediaId)
        }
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
            metadataStore.savedOnlineTracks
                .catch { emit(emptyList<OnlineTrack>()) }
                .collect { tracks ->
                    _savedOnlineTracks.value = tracks
                    tracks.forEach { track ->
                        recentOnlineTracksBySongId[onlineSongId(track.id)] = track
                    }
                }
        }
        viewModelScope.launch {
            playerConnection.messages.collect { message -> _messages.emit(message) }
        }
        if (_hasPermission.value) {
            loadSongs()
            if (_libraryFilter.value == LibraryFilter.ONLINE) {
                ensureOnlineLoaded()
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
                ensureOnlineLoaded()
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
                ensureOnlineLoaded()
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
        searchWebTracks(value)
    }

    fun retryWebSearch() {
        searchWebTracks(_query.value, debounce = false)
    }

    private fun searchWebTracks(query: String, debounce: Boolean = true) {
        val trimmed = query.trim()
        val requestVersion = ++webSearchVersion
        webSearchJob?.cancel()
        if (trimmed.isEmpty()) {
            _webSearchState.value = OnlineUiState()
            return
        }
        _webSearchState.value = OnlineUiState(isLoading = true)
        webSearchJob = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            if (!isActive ||
                requestVersion != webSearchVersion ||
                _query.value.trim() != trimmed
            ) {
                return@launch
            }
            val result = deezerRepository.searchTracks(
                query = trimmed,
                limit = DEFAULT_WEB_SEARCH_LIMIT,
            )
            if (!isActive ||
                requestVersion != webSearchVersion ||
                _query.value.trim() != trimmed
            ) {
                return@launch
            }
            val page = result.getOrNull()
            val error = result.exceptionOrNull()
            if (error is CancellationException) throw error
            if (page != null) {
                var items = page.items
                if (items.isEmpty()) {
                    items = searchMusicBrainzFallback(trimmed)
                    if (!isActive ||
                        requestVersion != webSearchVersion ||
                        _query.value.trim() != trimmed
                    ) {
                        return@launch
                    }
                }
                _webSearchState.value = OnlineUiState(
                    tracks = items.take(DEFAULT_WEB_SEARCH_LIMIT),
                    isLoading = false,
                    errorMessage = null,
                    hasLoaded = true,
                )
            } else {
                Log.e("DanielsMusicOnline", "Failed to search online tracks from library", error)
                val message = if (error is NoInternetException) {
                    "No internet connection. Couldn't search online."
                } else {
                    "Couldn't search Daniels Music Search."
                }
                _webSearchState.value = OnlineUiState(
                    tracks = emptyList(),
                    isLoading = false,
                    errorMessage = message,
                    hasLoaded = false,
                )
            }
        }
    }

    fun setSortMode(mode: SortMode) {
        _sortMode.value = mode
        preferences.saveSortMode(mode)
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
        preferences.saveLibraryFilter(filter)
        if (filter == LibraryFilter.ONLINE) {
            ensureOnlineLoaded()
        }
    }

    fun setOnlineQuery(value: String) {
        _onlineQuery.value = value
        onlineRequestVersion += 1
        onlineSearchJob?.cancel()
        onlineLoadJob?.cancel()
        onlineLoadMoreJob?.cancel()
        _isLoadingMoreOnline.value = false
        onlineSearchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            loadOnlineTracks(value)
        }
    }

    fun setOnlineSource(source: OnlineSource) {
        if (_onlineSource.value == source) return
        _onlineSource.value = source
        onlineSearchJob?.cancel()
        loadOnlineTracks(_onlineQuery.value)
    }

    fun openOnlineTracks() {
        ensureOnlineLoaded()
    }

    fun retryOnlineTracks() {
        onlineSearchJob?.cancel()
        loadOnlineTracks(_onlineQuery.value, forceRefresh = true)
    }

    fun setMusicBrainzQuery(value: String) {
        _musicBrainzQuery.value = value
        musicBrainzRequestVersion += 1
        musicBrainzSearchJob?.cancel()
        musicBrainzSearchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            loadMusicBrainzTracks(value)
        }
    }

    fun openMusicBrainzTracks(query: String? = null) {
        if (query != null && query != _musicBrainzQuery.value) {
            _musicBrainzQuery.value = query
        }
        val trimmed = _musicBrainzQuery.value.trim()
        musicBrainzSearchJob?.cancel()
        musicBrainzRequestVersion += 1
        if (trimmed.isEmpty()) {
            musicBrainzLoadedQuery = ""
            _musicBrainzState.value = OnlineUiState(hasLoaded = true)
            return
        }
        if (_musicBrainzState.value.hasLoaded &&
            musicBrainzLoadedQuery == trimmed.lowercase(Locale.ROOT)
        ) {
            return
        }
        musicBrainzSearchJob = viewModelScope.launch {
            loadMusicBrainzTracks(_musicBrainzQuery.value)
        }
    }

    fun retryMusicBrainzTracks() {
        musicBrainzSearchJob?.cancel()
        loadMusicBrainzTracks(_musicBrainzQuery.value, forceRefresh = true)
    }

    fun setMdundoQuery(value: String) {
        _mdundoQuery.value = value
        mdundoRequestVersion += 1
        mdundoSearchJob?.cancel()
        mdundoSearchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            loadMdundoTracks(value)
        }
    }

    fun openMdundoTracks(query: String? = null) {
        if (query != null && query != _mdundoQuery.value) {
            _mdundoQuery.value = query
        }
        mdundoSearchJob?.cancel()
        mdundoRequestVersion += 1
        loadMdundoTracks(_mdundoQuery.value)
    }

    fun submitMdundoSearch() {
        mdundoSearchJob?.cancel()
        mdundoRequestVersion += 1
        loadMdundoTracks(_mdundoQuery.value)
    }

    fun retryMdundoTracks() {
        mdundoSearchJob?.cancel()
        loadMdundoTracks(_mdundoQuery.value, forceRefresh = true)
    }

    fun loadMoreOnlineTracks() {
        val nextUrl = nextOnlinePageUrl ?: return
        if (_isLoadingMoreOnline.value || _onlineState.value.isLoading) return
        val requestVersion = onlineRequestVersion
        val queryAtStart = _onlineQuery.value.trim()
        _isLoadingMoreOnline.value = true
        onlineLoadMoreJob?.cancel()
        onlineLoadMoreJob = viewModelScope.launch {
            try {
                deezerRepository.loadNextTracks(nextUrl)
                    .onSuccess { page ->
                        if (!isActive ||
                            requestVersion != onlineRequestVersion ||
                            _onlineQuery.value.trim() != queryAtStart
                        ) {
                            return@onSuccess
                        }
                        nextOnlinePageUrl = page.next
                        _onlineHasMore.value = page.next != null
                        _onlineState.update { state ->
                            val existingIds = state.tracks.mapTo(HashSet()) { it.id }
                            state.copy(
                                tracks = state.tracks + page.items.filterNot { track ->
                                    track.id in existingIds
                                },
                                isLoading = false,
                                errorMessage = null,
                                hasLoaded = true,
                            )
                        }
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        Log.e(
                            "DanielsMusicOnline",
                            "Failed to load more Deezer tracks",
                            error,
                        )
                        if (requestVersion != onlineRequestVersion ||
                            _onlineQuery.value.trim() != queryAtStart
                        ) {
                            return@onFailure
                        }
                        val message = if (error is NoInternetException) {
                            "No internet connection. Couldn't load more tracks."
                        } else {
                            "Couldn't load more Deezer tracks."
                        }
                        _messages.tryEmit(message)
                    }
            } finally {
                if (requestVersion == onlineRequestVersion) {
                    _isLoadingMoreOnline.value = false
                }
            }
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
        if (track.isMusicBrainzTrack) {
            playMusicBrainzTrack(track)
            return
        }
        if (track.audioUrl.isBlank()) {
            _messages.tryEmit("Preview unavailable for this track")
            return
        }
        val currentTracks = if (track.isMdundoTrack) {
            _mdundoState.value.tracks
        } else {
            _onlineState.value.tracks
        }
        val tracks = if (currentTracks.any { it.id == track.id }) {
            currentTracks
        } else {
            listOf(track)
        }
        val rawTrackId = DeezerRepository.trackIdOf(track)
        if (rawTrackId == null) {
            val queue = tracks.map { onlineTrack -> onlineTrack.toSong() }
            val selectedId = onlineSongId(track.id)
            val selected = queue.firstOrNull { song -> song.id == selectedId } ?: queue.first()
            startPlayback(queue, selected)
            return
        }
        retriedDeezerSongId = null
        deezerPlayJob?.cancel()
        deezerPlayJob = viewModelScope.launch {
            playResolvedDeezerTrack(
                track = track,
                tracks = tracks,
                rawTrackId = rawTrackId,
            )
        }
    }

    private fun playMusicBrainzTrack(track: OnlineTrack) {
        retriedDeezerSongId = null
        deezerPlayJob?.cancel()
        deezerPlayJob = viewModelScope.launch {
            val match = findDeezerMatch(track)
            if (!isActive) return@launch
            if (match == null || match.audioUrl.isBlank()) {
                _messages.tryEmit("Preview unavailable")
                return@launch
            }
            val rawTrackId = DeezerRepository.trackIdOf(match)
            if (rawTrackId == null) {
                _messages.tryEmit("Preview unavailable")
                return@launch
            }
            val fallbackImage = track.imageUrl?.takeIf { it.isNotBlank() }
            val playable = if (match.imageUrl.isNullOrBlank() && fallbackImage != null) {
                match.copy(imageUrl = fallbackImage)
            } else {
                match
            }
            playResolvedDeezerTrack(
                track = playable,
                tracks = listOf(playable),
                rawTrackId = rawTrackId,
                fallbackImageUrl = fallbackImage,
            )
        }
    }

    private suspend fun findDeezerMatch(track: OnlineTrack): OnlineTrack? {
        musicBrainzPreviewCache[track.id]?.let { cached -> return cached }
        val query = "${track.artistName} ${track.name}".trim()
        if (query.isEmpty()) return null
        val result = deezerRepository.searchTracks(query = query, limit = 1)
        val error = result.exceptionOrNull()
        if (error is CancellationException) throw error
        if (error != null) {
            Log.e("DanielsMusicOnline", "Failed to find Deezer match for MusicBrainz track", error)
            return null
        }
        val match = result.getOrNull()?.items?.firstOrNull() ?: return null
        if (match.audioUrl.isNotBlank()) {
            musicBrainzPreviewCache[track.id] = match
            trimCache(musicBrainzPreviewCache)
        }
        return match
    }

    private suspend fun CoroutineScope.playResolvedDeezerTrack(
        track: OnlineTrack,
        tracks: List<OnlineTrack>,
        rawTrackId: String,
        fallbackImageUrl: String? = null,
    ) {
        val fetched = deezerRepository.getTrack(
            trackId = rawTrackId,
            largeArtwork = true,
        ).getOrNull() ?: track
        val fallbackCover = fallbackImageUrl?.takeIf { it.isNotBlank() }
        val resolved = if (fetched.imageUrl.isNullOrBlank() && fallbackCover != null) {
            fetched.copy(imageUrl = fallbackCover)
        } else {
            fetched
        }
        if (!isActive) return
        if (resolved.audioUrl.isBlank()) {
            _messages.tryEmit("Preview unavailable for this track")
            return
        }
        val resolvedSongId = onlineSongId(resolved.id)
        tracks.forEach { onlineTrack ->
            recentOnlineTracksBySongId[onlineSongId(onlineTrack.id)] = onlineTrack
        }
        recentOnlineTracksBySongId[resolvedSongId] = resolved
        persistOnlineTrack(resolved)
        val queue = tracks.map { onlineTrack ->
            if (onlineTrack.id == resolved.id) resolved else onlineTrack
        }.map { onlineTrack -> onlineTrack.toSong() }
        val selected = queue.firstOrNull { song -> song.id == resolvedSongId }
            ?: queue.firstOrNull()
            ?: return
        lastPlayedSongs = queue
        playerConnection.play(queue, selected)
    }

    fun downloadOnlineTrack(track: OnlineTrack) {
        if (track.id in _downloadedOnlineIds.value) return
        if (_onlineDownloadProgress.value.containsKey(track.id)) return
        val app = getApplication<Application>()
        if (needsLegacyWritePermission(app)) {
            pendingDownloadTrack = track
            _permissionRequests.tryEmit(legacyWritePermission())
            return
        }
        beginOnlineDownload(track)
    }

    fun onStoragePermissionResult(granted: Boolean) {
        val track = pendingDownloadTrack ?: return
        pendingDownloadTrack = null
        if (!granted) {
            _messages.tryEmit("Storage permission is needed to download")
            return
        }
        if (track.id in _downloadedOnlineIds.value) return
        beginOnlineDownload(track)
    }

    private fun beginOnlineDownload(track: OnlineTrack) {
        val deezerTrackId = DeezerRepository.trackIdOf(track)
        if (deezerTrackId == null && !track.canDownload) {
            _messages.tryEmit("Download isn't available for this track")
            return
        }
        startOnlineDownload(track, deezerTrackId)
    }

    private fun ensureOnlineLoaded() {
        val state = _onlineState.value
        if (state.isLoading || state.hasLoaded) return
        loadOnlineTracks(_onlineQuery.value)
    }

    private fun loadOnlineTracks(query: String, forceRefresh: Boolean = false) {
        val requestVersion = ++onlineRequestVersion
        val trimmedQuery = query.trim()
        val cacheKey = trimmedQuery.lowercase(Locale.ROOT)
        onlineLoadJob?.cancel()
        onlineLoadMoreJob?.cancel()
        _isLoadingMoreOnline.value = false
        nextOnlinePageUrl = null
        _onlineHasMore.value = false
        if (forceRefresh && trimmedQuery.isNotEmpty()) {
            onlineSearchCache.remove(cacheKey)
        }
        val cached = if (trimmedQuery.isNotEmpty() && !forceRefresh) {
            onlineSearchCache[cacheKey]
        } else {
            null
        }
        if (cached != null) {
            nextOnlinePageUrl = cached.nextUrl
            _onlineHasMore.value = cached.nextUrl != null
            _onlineState.update { state ->
                state.copy(
                    tracks = cached.items,
                    isLoading = false,
                    errorMessage = null,
                    clientIdMissing = false,
                    hasLoaded = true,
                )
            }
            return
        }
        _onlineState.update { state ->
            state.copy(
                tracks = emptyList(),
                isLoading = true,
                errorMessage = null,
                clientIdMissing = false,
            )
        }
        onlineLoadJob = viewModelScope.launch {
            val result = if (trimmedQuery.isEmpty()) {
                deezerRepository.getChartTracks(limit = DEFAULT_ONLINE_LIMIT)
            } else {
                deezerRepository.searchTracks(
                    query = trimmedQuery,
                    limit = DEFAULT_ONLINE_LIMIT,
                )
            }
            if (!isActive ||
                requestVersion != onlineRequestVersion ||
                _onlineQuery.value.trim() != trimmedQuery
            ) {
                return@launch
            }
            val page = result.getOrNull()
            val error = result.exceptionOrNull()
            if (error is CancellationException) throw error
            if (page != null) {
                var items = page.items
                var nextUrl = page.next
                if (trimmedQuery.isNotEmpty() && items.isEmpty()) {
                    items = searchMusicBrainzFallback(trimmedQuery, forceRefresh)
                    nextUrl = null
                    if (!isActive ||
                        requestVersion != onlineRequestVersion ||
                        _onlineQuery.value.trim() != trimmedQuery
                    ) {
                        return@launch
                    }
                }
                if (trimmedQuery.isNotEmpty()) {
                    cacheOnlineSearch(
                        cacheKey,
                        CachedOnlineSearch(items = items, nextUrl = nextUrl),
                    )
                }
                nextOnlinePageUrl = nextUrl
                _onlineHasMore.value = nextUrl != null
                _onlineState.update { state ->
                    state.copy(
                        tracks = items,
                        isLoading = false,
                        errorMessage = null,
                        hasLoaded = true,
                    )
                }
            } else {
                Log.e("DanielsMusicOnline", "Failed to load Deezer tracks", error)
                val baseMessage = when (error) {
                    is NoInternetException ->
                        "No internet connection. Check your connection and try again."
                    else -> "Couldn't load Deezer tracks. Please try again."
                }
                val detail = error?.message?.takeIf { message ->
                    error !is NoInternetException && message.isNotBlank()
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

    private fun loadMusicBrainzTracks(query: String, forceRefresh: Boolean = false) {
        val requestVersion = ++musicBrainzRequestVersion
        val trimmedQuery = query.trim()
        val cacheKey = trimmedQuery.lowercase(Locale.ROOT)
        if (trimmedQuery.isEmpty()) {
            musicBrainzLoadedQuery = ""
            _musicBrainzState.value = OnlineUiState(hasLoaded = true)
            return
        }
        if (forceRefresh) {
            musicBrainzTrackCache.remove(cacheKey)
        } else {
            musicBrainzTrackCache[cacheKey]?.let { cached ->
                musicBrainzLoadedQuery = cacheKey
                _musicBrainzState.update { state ->
                    state.copy(
                        tracks = cached,
                        isLoading = false,
                        errorMessage = null,
                        clientIdMissing = false,
                        hasLoaded = true,
                    )
                }
                return
            }
        }
        _musicBrainzState.update { state ->
            state.copy(
                tracks = emptyList(),
                isLoading = true,
                errorMessage = null,
                clientIdMissing = false,
            )
        }
        musicBrainzSearchJob = viewModelScope.launch {
            val tracks = try {
                fetchMusicBrainzTracks(
                    query = trimmedQuery,
                    forceRefresh = forceRefresh,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("DanielsMusicOnline", "Failed to search MusicBrainz", e)
                if (!isActive ||
                    requestVersion != musicBrainzRequestVersion ||
                    _musicBrainzQuery.value.trim() != trimmedQuery
                ) {
                    return@launch
                }
                _musicBrainzState.update { state ->
                    state.copy(
                        tracks = emptyList(),
                        isLoading = false,
                        errorMessage = "Couldn't load MusicBrainz tracks. Please try again.",
                        hasLoaded = false,
                    )
                }
                return@launch
            }
            if (!isActive ||
                requestVersion != musicBrainzRequestVersion ||
                _musicBrainzQuery.value.trim() != trimmedQuery
            ) {
                return@launch
            }
            musicBrainzLoadedQuery = cacheKey
            _musicBrainzState.update { state ->
                state.copy(
                    tracks = tracks,
                    isLoading = false,
                    errorMessage = null,
                    clientIdMissing = false,
                    hasLoaded = true,
                )
            }
        }
    }

    private fun loadMdundoTracks(query: String, forceRefresh: Boolean = false) {
        val requestVersion = ++mdundoRequestVersion
        val trimmedQuery = query.trim()
        val cacheKey = trimmedQuery.lowercase(Locale.ROOT)
        if (trimmedQuery.isEmpty()) {
            _mdundoState.value = OnlineUiState(hasLoaded = true)
            return
        }
        if (forceRefresh) {
            mdundoSearchCache.remove(cacheKey)
        } else {
            mdundoSearchCache[cacheKey]?.let { cached ->
                _mdundoState.update { state ->
                    state.copy(
                        tracks = cached,
                        isLoading = false,
                        errorMessage = null,
                        clientIdMissing = false,
                        hasLoaded = true,
                    )
                }
                return
            }
        }
        _mdundoState.update { state ->
            state.copy(
                tracks = emptyList(),
                isLoading = true,
                errorMessage = null,
                clientIdMissing = false,
            )
        }
        mdundoSearchJob = viewModelScope.launch {
            val tracks = try {
                searchMdundoTracks(
                    client = mdundoClient,
                    query = trimmedQuery,
                    limit = DEFAULT_MDUNDO_LIMIT,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("DanielsMusicOnline", "Failed to search Mdundo", e)
                if (!isActive ||
                    requestVersion != mdundoRequestVersion ||
                    _mdundoQuery.value.trim() != trimmedQuery
                ) {
                    return@launch
                }
                _mdundoState.update { state ->
                    state.copy(
                        tracks = emptyList(),
                        isLoading = false,
                        errorMessage = "Couldn't load Mdundo songs. Please try again.",
                        hasLoaded = false,
                    )
                }
                return@launch
            }
            if (!isActive ||
                requestVersion != mdundoRequestVersion ||
                _mdundoQuery.value.trim() != trimmedQuery
            ) {
                return@launch
            }
            mdundoSearchCache[cacheKey] = tracks
            trimCache(mdundoSearchCache)
            _mdundoState.update { state ->
                state.copy(
                    tracks = tracks,
                    isLoading = false,
                    errorMessage = null,
                    clientIdMissing = false,
                    hasLoaded = true,
                )
            }
        }
    }

    private suspend fun fetchMusicBrainzTracks(
        query: String,
        forceRefresh: Boolean = false,
    ): List<OnlineTrack> {
        val cacheKey = query.trim().lowercase(Locale.ROOT)
        if (!forceRefresh) {
            musicBrainzTrackCache[cacheKey]?.let { cached -> return cached }
        }
        val tracks = searchMusicBrainzTracks(
            client = musicBrainzClient,
            query = query,
            limit = DEFAULT_MUSICBRAINZ_LIMIT,
        )
        val mapped = tracks.mapNotNull { track -> track.toOnlineTrack() }
            .distinctBy { track -> track.id }
        musicBrainzTrackCache[cacheKey] = mapped
        trimCache(musicBrainzTrackCache)
        return mapped
    }

    private suspend fun searchMusicBrainzFallback(
        query: String,
        forceRefresh: Boolean = false,
    ): List<OnlineTrack> = try {
        fetchMusicBrainzTracks(query = query, forceRefresh = forceRefresh)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("DanielsMusicOnline", "Failed to search MusicBrainz", e)
        emptyList()
    }

    private fun MusicBrainzTrack.toOnlineTrack(): OnlineTrack? {
        val id = recordingId.trim()
        if (id.isEmpty()) return null
        return OnlineTrack(
            id = "$MUSICBRAINZ_TRACK_ID_PREFIX$id",
            name = title.trim().ifEmpty { "Unknown title" },
            artistName = artist.trim().ifEmpty { "Unknown artist" },
            albumName = releaseTitle.trim().ifEmpty { "Single" },
            durationMs = lengthMs.coerceAtLeast(0L),
            audioUrl = "",
            downloadUrl = null,
            licenseCcurl = null,
            imageUrl = coverArtUrl.trim().takeIf { it.isNotEmpty() },
            sourceLabel = MUSICBRAINZ_SOURCE_LABEL,
        )
    }

    private fun cacheOnlineSearch(key: String, value: CachedOnlineSearch) {
        onlineSearchCache[key] = value
        trimCache(onlineSearchCache)
    }

    private fun <K, V> trimCache(cache: LinkedHashMap<K, V>) {
        while (cache.size > MAX_SEARCH_CACHE_ENTRIES) {
            val iterator = cache.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun handleDeezerPlaybackError(mediaId: String?): Boolean {
        val songId = mediaId?.toLongOrNull() ?: return false
        val track = findOnlineTrackBySongId(songId) ?: return false
        val rawTrackId = DeezerRepository.trackIdOf(track) ?: return false
        if (retriedDeezerSongId == songId) return false
        retriedDeezerSongId = songId
        viewModelScope.launch {
            val result = deezerRepository.getTrack(
                trackId = rawTrackId,
                forceRefresh = true,
                largeArtwork = true,
            )
            val error = result.exceptionOrNull()
            if (error is CancellationException) throw error
            val refreshed = result.getOrNull()
            if (!isActive) return@launch
            if (refreshed == null) {
                val message = if (error is NoInternetException) {
                    "No internet connection. Check your connection and try again."
                } else {
                    "Couldn't refresh this preview. Please try again."
                }
                _messages.tryEmit(message)
                return@launch
            }
            if (refreshed.audioUrl.isBlank()) {
                _messages.tryEmit("Preview unavailable for this track")
                return@launch
            }
            if (playerState.value.currentSongId != songId) return@launch
            recentOnlineTracksBySongId[songId] = refreshed
            persistOnlineTrack(refreshed)
            val currentQueue = lastPlayedSongs
            val queue = if (currentQueue.any { song -> song.id == songId }) {
                currentQueue.map { song ->
                    if (song.id == songId) refreshed.toSong() else song
                }
            } else {
                listOf(refreshed.toSong())
            }
            val selected = queue.firstOrNull { song -> song.id == songId }
                ?: queue.firstOrNull()
                ?: return@launch
            lastPlayedSongs = queue
            playerConnection.play(queue, selected)
        }
        return true
    }

    private fun findOnlineTrackBySongId(songId: Long): OnlineTrack? =
        recentOnlineTracksBySongId[songId]
            ?: _savedOnlineTracks.value.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }
            ?: _onlineState.value.tracks.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }

    private fun persistOnlineTrack(track: OnlineTrack) {
        if (DeezerRepository.trackIdOf(track) == null) return
        recentOnlineTracksBySongId[onlineSongId(track.id)] = track
        val existing = _savedOnlineTracks.value.firstOrNull { saved -> saved.id == track.id }
        if (existing == track) return
        _savedOnlineTracks.update { current ->
            listOf(track) + current.filterNot { saved -> saved.id == track.id }
        }
        viewModelScope.launch {
            runCatching { metadataStore.saveOnlineTrack(track) }
                .onFailure { error ->
                    Log.w(
                        "DanielsMusicOnline",
                        "Couldn't save online track metadata",
                        error,
                    )
                }
        }
    }

    private fun startPlayback(
        queue: List<Song>,
        selected: Song,
        shuffle: Boolean? = null,
    ) {
        if (queue.isEmpty()) return
        deezerPlayJob?.cancel()
        retriedDeezerSongId = null
        lastPlayedSongs = queue
        playerConnection.play(queue, selected, shuffle)
    }

    private fun startOnlineDownload(track: OnlineTrack, deezerTrackId: String? = null) {
        viewModelScope.launch {
            _onlineDownloadProgress.update { progress ->
                progress + (track.id to 0f)
            }
            try {
                var downloadTrack = track
                var downloadUrl = track.downloadUrl.orEmpty()
                var isFullLength = track.isMdundoTrack || track.isMusicBrainzTrack
                if (track.isMusicBrainzTrack) {
                    // MusicBrainz has no audio files, so resolve a full song from Mdundo
                    // instead of downloading a Deezer preview.
                    val match = try {
                        findMdundoFullAudioMatch(
                            client = mdundoClient,
                            artist = track.artistName,
                            title = track.name,
                            durationMs = track.durationMs,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(
                            "DanielsMusicOnline",
                            "Failed to find full audio for MusicBrainz track",
                            e,
                        )
                        null
                    }
                    downloadUrl = match?.downloadUrl?.takeIf { it.isNotBlank() }
                        ?: match?.audioUrl?.takeIf { it.isNotBlank() }
                        ?: ""
                    if (downloadUrl.isBlank()) {
                        _messages.tryEmit("Full audio unavailable for this track")
                        return@launch
                    }
                } else if (deezerTrackId != null) {
                    // Preview URLs are signed and expire, so resolve a fresh one first.
                    val resolved = deezerRepository.getTrack(
                        trackId = deezerTrackId,
                        forceRefresh = true,
                    )
                    val resolveError = resolved.exceptionOrNull()
                    if (resolveError is CancellationException) throw resolveError
                    val freshTrack = resolved.getOrNull()
                    if (freshTrack == null) {
                        _messages.tryEmit(downloadFailureMessage(resolveError))
                        return@launch
                    }
                    downloadTrack = freshTrack
                    // Prefer a full-length match when one is available; otherwise save the preview.
                    val fullLengthMatch = try {
                        findMdundoFullAudioMatch(
                            client = mdundoClient,
                            artist = freshTrack.artistName,
                            title = freshTrack.name,
                            durationMs = freshTrack.durationMs,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(
                            "DanielsMusicOnline",
                            "Failed to find full audio for Deezer track",
                            e,
                        )
                        null
                    }
                    val fullLengthUrl = fullLengthMatch?.downloadUrl?.takeIf { it.isNotBlank() }
                        ?: fullLengthMatch?.audioUrl?.takeIf { it.isNotBlank() }
                    if (fullLengthUrl != null) {
                        downloadUrl = fullLengthUrl
                        isFullLength = true
                    } else {
                        downloadUrl = freshTrack.audioUrl
                        if (downloadUrl.isBlank()) {
                            _messages.tryEmit("Preview unavailable for this track")
                            return@launch
                        }
                    }
                }
                if (downloadUrl.isBlank()) {
                    _messages.tryEmit("Download isn't available for this track")
                    return@launch
                }
                val result: Result<Uri> = withContext(Dispatchers.IO) {
                    try {
                        val uri = downloadTrackToMusicFolder(
                            context = getApplication<Application>(),
                            track = downloadTrack,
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
                        val downloadedTrack = downloadTrack.copy(
                            localUri = downloadedUri.toString(),
                        )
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
                        _messages.tryEmit(
                            if (isFullLength) {
                                "Downloaded to Music"
                            } else {
                                "Downloaded preview to Music"
                            },
                        )
                        loadSongs()
                    }
                    .onFailure { error ->
                        Log.e("DanielsMusicOnline", "Failed to download track ${track.id}", error)
                        _messages.tryEmit(downloadFailureMessage(error))
                    }
            } finally {
                _onlineDownloadProgress.update { progress -> progress - track.id }
            }
        }
    }

    private fun downloadFailureMessage(error: Throwable?): String {
        if (error is NoInternetException) {
            return "No internet connection. Couldn't download this track."
        }
        val detail = error?.message?.takeIf { it.isNotBlank() }
        return if (detail != null) {
            "Couldn't download this track ($detail)"
        } else {
            "Couldn't download this track"
        }
    }

    fun toggleFavorite(songId: Long) {
        val adding = songId !in _favoriteIds.value
        _favoriteIds.update { current ->
            val updated = if (songId in current) current - songId else current + songId
            preferences.saveFavoriteIds(updated)
            updated
        }
        if (adding) {
            findOnlineTrackBySongId(songId)?.let(::persistOnlineTrack)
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
        val onlineTrack = findOnlineTrackBySongId(song.id)
        val rawTrackId = onlineTrack?.let { track -> DeezerRepository.trackIdOf(track) }
        if (onlineTrack != null && rawTrackId != null) {
            retriedDeezerSongId = null
            deezerPlayJob?.cancel()
            deezerPlayJob = viewModelScope.launch {
                val resolved = deezerRepository.getTrack(
                    trackId = rawTrackId,
                    largeArtwork = true,
                ).getOrNull() ?: onlineTrack
                if (!isActive) return@launch
                if (resolved.audioUrl.isBlank()) {
                    _messages.tryEmit("Preview unavailable for this track")
                    return@launch
                }
                recentOnlineTracksBySongId[song.id] = resolved
                persistOnlineTrack(resolved)
                val resolvedSong = resolved.toSong()
                val playbackQueue = queue.map { candidate ->
                    if (candidate.id == song.id) resolvedSong else candidate
                }
                val selected = playbackQueue.firstOrNull { candidate ->
                    candidate.id == song.id
                } ?: resolvedSong
                lastPlayedSongs = playbackQueue
                playerConnection.play(playbackQueue, selected)
            }
            return
        }
        startPlayback(queue, song)
    }

    fun playAllShuffled() {
        val visibleSongs = songs.value
        val first = visibleSongs.firstOrNull() ?: return
        startPlayback(visibleSongs, first, shuffle = true)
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
        initialSongId?.let { songId -> findOnlineTrackBySongId(songId)?.let(::persistOnlineTrack) }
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
        var added = false
        updatePlaylists(
            _playlists.value.map { playlist ->
                if (playlist.id == playlistId && songId !in playlist.songIds) {
                    added = true
                    playlist.copy(songIds = playlist.songIds + songId)
                } else {
                    playlist
                }
            },
        )
        if (added) {
            findOnlineTrackBySongId(songId)?.let(::persistOnlineTrack)
        }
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
        startPlayback(songs, startSong)
    }

    fun playPlaylistShuffled(playlistId: Long) {
        val songs = playlistSongs(playlistId)
        val first = songs.firstOrNull() ?: return
        startPlayback(songs, first, shuffle = true)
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

    fun seekBy(deltaMs: Long) {
        playerConnection.seekBy(deltaMs)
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

    private data class CachedOnlineSearch(
        val items: List<OnlineTrack>,
        val nextUrl: String?,
    )

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L
        const val DEFAULT_ONLINE_LIMIT = 25
        const val DEFAULT_WEB_SEARCH_LIMIT = 12
        const val DEFAULT_MUSICBRAINZ_LIMIT = 10
        const val DEFAULT_MDUNDO_LIMIT = 40
        const val MAX_SEARCH_CACHE_ENTRIES = 32
    }
}
