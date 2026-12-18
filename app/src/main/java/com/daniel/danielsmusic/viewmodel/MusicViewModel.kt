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
import com.daniel.danielsmusic.data.MDUNDO_SOURCE_LABEL
import com.daniel.danielsmusic.data.MDUNDO_TRACK_ID_PREFIX
import com.daniel.danielsmusic.data.MUSICBRAINZ_SOURCE_LABEL
import com.daniel.danielsmusic.data.MUSICBRAINZ_TRACK_ID_PREFIX
import com.daniel.danielsmusic.data.MusicBrainzTrack
import com.daniel.danielsmusic.data.MusicRepository
import com.daniel.danielsmusic.data.NoInternetException
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.OnlineUiState
import com.daniel.danielsmusic.data.Playlist
import com.daniel.danielsmusic.data.Song
import com.daniel.danielsmusic.data.SongMetadataStore
import com.daniel.danielsmusic.data.SortMode
import com.daniel.danielsmusic.data.ThemeMode
import com.daniel.danielsmusic.data.WEB_AUDIO_SOURCE_LABEL
import com.daniel.danielsmusic.data.WEB_AUDIO_TRACK_ID_PREFIX
import com.daniel.danielsmusic.data.WebAudioDownload
import com.daniel.danielsmusic.data.auth.AuthUser
import com.daniel.danielsmusic.data.auth.NeonAuthRepository
import com.daniel.danielsmusic.data.canDownload
import com.daniel.danielsmusic.data.downloadTrackToMusicFolder
import com.daniel.danielsmusic.data.findMdundoFullAudioMatch
import com.daniel.danielsmusic.data.hasAudioPermission
import com.daniel.danielsmusic.data.isMdundoTrack
import com.daniel.danielsmusic.data.isMusicBrainzTrack
import com.daniel.danielsmusic.data.isWebAudioTrack
import com.daniel.danielsmusic.data.legacyWritePermission
import com.daniel.danielsmusic.data.needsLegacyWritePermission
import com.daniel.danielsmusic.data.onlineSongId
import com.daniel.danielsmusic.data.searchMdundoTracks
import com.daniel.danielsmusic.data.searchMusicBrainzTracks
import com.daniel.danielsmusic.data.webAudioTrackId
import com.daniel.danielsmusic.data.webAudioUrlFromTrackId
import com.daniel.danielsmusic.data.sync.CloudSyncBridge
import com.daniel.danielsmusic.data.sync.CloudSyncManager
import com.daniel.danielsmusic.data.sync.CloudSyncState
import com.daniel.danielsmusic.data.sync.CloudSyncStatus
import com.daniel.danielsmusic.data.sync.LibraryRestoreUiState
import com.daniel.danielsmusic.data.sync.LocalSyncPlaylist
import com.daniel.danielsmusic.data.sync.LocalSyncSnapshot
import com.daniel.danielsmusic.data.sync.RemoteSyncSnapshot
import com.daniel.danielsmusic.data.sync.SyncTrackRow
import com.daniel.danielsmusic.player.PlayerConnection
import com.daniel.danielsmusic.player.PlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.Locale

class MusicViewModel(application: Application) :
    AndroidViewModel(application),
    CloudSyncBridge {

    private val repository = MusicRepository(application.applicationContext)
    private val preferences = LibraryPreferences(application.applicationContext)
    private val metadataStore = SongMetadataStore(application.applicationContext)
    private val folderScanner = FolderMusicScanner(application.applicationContext)
    private val deezerRepository = DeezerRepository()
    private val musicBrainzClient = OkHttpClient()
    private val mdundoClient = OkHttpClient()
    private val authRepository = NeonAuthRepository.getInstance(application.applicationContext)
    private val cloudSyncManager = CloudSyncManager(
        context = application.applicationContext,
        scope = viewModelScope,
        authRepository = authRepository,
        bridge = this,
    )
    val cloudSyncState: StateFlow<CloudSyncState> = cloudSyncManager.state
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

    private val _onlineQuery = MutableStateFlow("")
    val onlineQuery: StateFlow<String> = _onlineQuery.asStateFlow()

    private val _onlineState = MutableStateFlow(OnlineUiState())
    val onlineState: StateFlow<OnlineUiState> = _onlineState.asStateFlow()

    private val _onlineHasMore = MutableStateFlow(false)
    val onlineHasMore: StateFlow<Boolean> = _onlineHasMore.asStateFlow()

    private val _isLoadingMoreOnline = MutableStateFlow(false)
    val isLoadingMoreOnline: StateFlow<Boolean> = _isLoadingMoreOnline.asStateFlow()

    private val _musicBrainzState = MutableStateFlow(OnlineUiState())
    val musicBrainzState: StateFlow<OnlineUiState> = _musicBrainzState.asStateFlow()

    private val _musicBrainzQuery = MutableStateFlow("")
    val musicBrainzQuery: StateFlow<String> = _musicBrainzQuery.asStateFlow()

    private val _mdundoState = MutableStateFlow(OnlineUiState())
    val mdundoState: StateFlow<OnlineUiState> = _mdundoState.asStateFlow()

    private val _mdundoQuery = MutableStateFlow("")
    val mdundoQuery: StateFlow<String> = _mdundoQuery.asStateFlow()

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

    private val _restoreUiState = MutableStateFlow(LibraryRestoreUiState())
    val restoreUiState: StateFlow<LibraryRestoreUiState> = _restoreUiState.asStateFlow()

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
    private var musicBrainzSearchJob: Job? = null
    private var mdundoSearchJob: Job? = null
    private var deezerPlayJob: Job? = null
    private var pendingDownloadTrack: OnlineTrack? = null
    private var pendingRestoreTracks: List<SyncTrackRow>? = null
    private var restoreJob: Job? = null
    private var lastAuthUserId: String? = null
    private var lastAuthSessionGeneration = 0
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
        }
        viewModelScope.launch {
            while (isActive) {
                playerConnection.refreshProgress()
                delay(500L)
            }
        }
    }

    /**
     * Bridges auth state changes into cloud sync. A fresh explicit sign-in pushes local
     * data as a union first; an app-start session restore only flushes queued mutations
     * and pulls remote data.
     */
    fun onAuthStateChanged(user: AuthUser?, sessionGeneration: Int) {
        val freshSignIn = user != null &&
            sessionGeneration > 0 &&
            (
                lastAuthUserId != null && lastAuthUserId != user.id ||
                    sessionGeneration != lastAuthSessionGeneration
                )
        cloudSyncManager.bindUser(user, freshSignIn)
        lastAuthUserId = user?.id
        lastAuthSessionGeneration = sessionGeneration
    }

    override fun buildLocalSyncSnapshot(): LocalSyncSnapshot {
        val favorites = _favoriteIds.value.mapNotNull { songId ->
            findOnlineTrackBySongId(songId)?.let { track ->
                SyncTrackRow(
                    trackId = track.id,
                    title = track.name,
                    artist = track.artistName,
                )
            }
        }.distinctBy { row -> row.trackId }

        val downloads = (
            _downloadedOnlineTracks.value +
                _downloadedOnlineIds.value.mapNotNull { trackId ->
                    _savedOnlineTracks.value.firstOrNull { track -> track.id == trackId }
                }
            ).distinctBy { track -> track.id }
            .map { track ->
                SyncTrackRow(
                    trackId = track.id,
                    title = track.name,
                    artist = track.artistName,
                )
            }

        val playlists = _playlists.value.map { playlist ->
            LocalSyncPlaylist(
                id = playlist.id,
                name = playlist.name,
                tracks = playlist.songIds.mapNotNull { songId ->
                    findOnlineTrackBySongId(songId)?.let { track ->
                        SyncTrackRow(
                            trackId = track.id,
                            title = track.name,
                            artist = track.artistName,
                        )
                    }
                }.distinctBy { row -> row.trackId },
            )
        }

        return LocalSyncSnapshot(
            favorites = favorites,
            downloads = downloads,
            playlists = playlists,
        )
    }

    override fun applyRemoteSyncSnapshot(snapshot: RemoteSyncSnapshot) {
        // Ensure every remote favorite and playlist track has metadata so favorites and
        // playlists can render offline. Remote download rows stay in the restore list
        // until their audio file is actually downloaded on this device.
        val referencedTracks = LinkedHashMap<String, SyncTrackRow>()
        snapshot.favorites.forEach { row -> referencedTracks[row.trackId] = row }
        snapshot.playlistTracks.forEach { row ->
            referencedTracks.putIfAbsent(
                row.trackId,
                SyncTrackRow(
                    trackId = row.trackId,
                    title = row.title,
                    artist = row.artist,
                ),
            )
        }
        referencedTracks.values.forEach { row -> ensureRemoteTrack(row) }

        val favoriteIds = _favoriteIds.value.toMutableSet()
        var favoritesChanged = false
        snapshot.favorites.forEach { row ->
            if (favoriteIds.add(onlineSongId(row.trackId))) {
                favoritesChanged = true
            }
        }
        if (favoritesChanged) {
            _favoriteIds.value = favoriteIds
            preferences.saveFavoriteIds(favoriteIds)
        }

        val tracksByPlaylist = snapshot.playlistTracks.groupBy { row -> row.playlistId }
        val updatedPlaylists = _playlists.value.toMutableList()
        var playlistsChanged = false
        snapshot.playlists.forEach { remotePlaylist ->
            val existingIndex = updatedPlaylists.indexOfFirst { playlist ->
                playlist.id == remotePlaylist.id
            }
            val remoteSongIds = tracksByPlaylist[remotePlaylist.id]
                .orEmpty()
                .map { row -> onlineSongId(row.trackId) }
                .distinct()
            if (existingIndex >= 0) {
                val existing = updatedPlaylists[existingIndex]
                val missingSongIds = remoteSongIds.filterNot { songId -> songId in existing.songIds }
                val shouldAdoptName = existing.name != remotePlaylist.name &&
                    !cloudSyncManager.hasPendingPlaylistChange(existing.id)
                if (missingSongIds.isNotEmpty() || shouldAdoptName) {
                    updatedPlaylists[existingIndex] = existing.copy(
                        name = if (shouldAdoptName) remotePlaylist.name else existing.name,
                        songIds = existing.songIds + missingSongIds,
                    )
                    playlistsChanged = true
                }
            } else {
                updatedPlaylists.add(
                    Playlist(
                        id = remotePlaylist.id,
                        name = remotePlaylist.name,
                        songIds = remoteSongIds,
                    ),
                )
                playlistsChanged = true
            }
        }
        if (playlistsChanged) {
            updatePlaylists(updatedPlaylists)
        }
    }

    private fun ensureRemoteTrack(row: SyncTrackRow): OnlineTrack {
        val songId = onlineSongId(row.trackId)
        val existing = findOnlineTrackBySongId(songId)
        if (existing != null) {
            if (_savedOnlineTracks.value.none { track -> track.id == existing.id }) {
                persistOnlineTrack(existing)
            }
            return existing
        }
        val placeholder = OnlineTrack(
            id = row.trackId,
            name = row.title,
            artistName = row.artist,
            albumName = "Single",
            durationMs = 0L,
            audioUrl = "",
            downloadUrl = null,
            licenseCcurl = null,
            imageUrl = null,
            localUri = null,
            sourceLabel = sourceLabelForTrackId(row.trackId),
        )
        persistOnlineTrack(placeholder)
        recentOnlineTracksBySongId[songId] = placeholder
        return placeholder
    }

    fun retryCloudSync() {
        cloudSyncManager.retryNow()
    }

    private fun sourceLabelForTrackId(trackId: String): String? = when {
        trackId.startsWith("deezer:track:") -> DeezerRepository.SOURCE_LABEL
        trackId.startsWith(MDUNDO_TRACK_ID_PREFIX) -> MDUNDO_SOURCE_LABEL
        trackId.startsWith(MUSICBRAINZ_TRACK_ID_PREFIX) -> MUSICBRAINZ_SOURCE_LABEL
        trackId.startsWith(WEB_AUDIO_TRACK_ID_PREFIX) -> WEB_AUDIO_SOURCE_LABEL
        else -> null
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

    fun openOnlineTracks() {
        ensureOnlineLoaded()
    }

    fun openOnlineSearch(query: String) {
        _onlineQuery.value = query
        onlineSearchJob?.cancel()
        loadOnlineTracks(query)
    }

    fun submitOnlineSearch() {
        onlineSearchJob?.cancel()
        loadOnlineTracks(_onlineQuery.value)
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
                            state.copy(
                                tracks = mergeOnlineTracks(
                                    primary = state.tracks,
                                    secondary = page.items,
                                ),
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
                            "Couldn't load more songs. Please try again."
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
        val rawTrackId = DeezerRepository.trackIdOf(track)
        if (track.audioUrl.isBlank()) {
            when {
                rawTrackId != null -> {
                    retriedDeezerSongId = null
                    deezerPlayJob?.cancel()
                    deezerPlayJob = viewModelScope.launch {
                        playResolvedDeezerTrack(
                            track = track,
                            tracks = listOf(track),
                            rawTrackId = rawTrackId,
                        )
                    }
                    return
                }
                track.isMdundoTrack -> {
                    resolveAndPlayMdundoPlaceholder(track)
                    return
                }
                else -> {
                    _messages.tryEmit("Preview unavailable for this track")
                    return
                }
            }
        }
        val currentTracks = if (track.isMdundoTrack) {
            _mdundoState.value.tracks
        } else {
            emptyList()
        }
        val tracks = if (currentTracks.any { it.id == track.id }) {
            currentTracks
        } else {
            listOf(track)
        }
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

    private fun resolveAndPlayMdundoPlaceholder(track: OnlineTrack) {
        deezerPlayJob?.cancel()
        deezerPlayJob = viewModelScope.launch {
            val query = "${track.artistName} ${track.name}".trim()
            val candidates = try {
                searchMdundoTracks(
                    client = mdundoClient,
                    query = query,
                    limit = 40,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("DanielsMusicOnline", "Failed to resolve Mdundo track", e)
                emptyList()
            }
            if (!isActive) return@launch
            val rawId = track.id.removePrefix(MDUNDO_TRACK_ID_PREFIX)
            val match = candidates.firstOrNull { candidate ->
                candidate.id == track.id ||
                    candidate.id.removePrefix(MDUNDO_TRACK_ID_PREFIX) == rawId
            } ?: candidates.firstOrNull { candidate ->
                candidate.name.equals(track.name, ignoreCase = true) &&
                    candidate.artistName.equals(track.artistName, ignoreCase = true)
            }
            val playable = match
                ?.takeIf { candidate -> candidate.audioUrl.isNotBlank() }
                ?.let { found ->
                    found.copy(
                        id = track.id,
                        name = track.name.ifBlank { found.name },
                        artistName = track.artistName.ifBlank { found.artistName },
                        sourceLabel = MDUNDO_SOURCE_LABEL,
                    )
                }
            if (playable == null) {
                _messages.tryEmit("Preview unavailable for this track")
                return@launch
            }
            recentOnlineTracksBySongId[onlineSongId(playable.id)] = playable
            persistOnlineTrack(playable)
            val song = playable.toSong()
            lastPlayedSongs = listOf(song)
            playerConnection.play(listOf(song), song)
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
            pendingRestoreTracks = null
            _permissionRequests.tryEmit(legacyWritePermission())
            return
        }
        beginOnlineDownload(track)
    }

    /**
     * Saves a direct audio URL found in the in-app web search browser. The track ID encodes
     * the URL so cloud-synced downloads can still be restored on another device.
     */
    fun downloadWebAudio(request: WebAudioDownload) {
        val url = request.url.trim()
        if (!url.startsWith("https://", ignoreCase = true)) {
            _messages.tryEmit("Only HTTPS audio downloads are supported")
            return
        }
        val track = createWebAudioTrack(request, url)
        when {
            track.id in _downloadedOnlineIds.value -> {
                _messages.tryEmit("This audio is already downloaded")
            }
            _onlineDownloadProgress.value.containsKey(track.id) -> {
                _messages.tryEmit("Download is already in progress")
            }
            else -> downloadOnlineTrack(track)
        }
    }

    private fun createWebAudioTrack(request: WebAudioDownload, url: String): OnlineTrack {
        val pageUrl = request.pageUrl?.trim()?.takeIf {
            it.startsWith("https://", ignoreCase = true) ||
                it.startsWith("http://", ignoreCase = true)
        }
        val sourceHost = runCatching { Uri.parse(pageUrl ?: url).host }
            .getOrNull()
            .orEmpty()
            .removePrefix("www.")
            .ifBlank { "Internet" }
        val dispositionName = extractContentDispositionName(request.contentDisposition)
        val rawUrlName = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()
        val urlName = rawUrlName
            ?.let { raw -> cleanWebAudioName(raw) }
            ?.takeIf { it.lowercase(Locale.ROOT) !in GENERIC_AUDIO_LABELS }
        val urlAudioName = urlName?.takeIf {
            rawUrlName?.let { raw -> AUDIO_EXTENSION_REGEX.containsMatchIn(raw) } == true
        }
        val labelName = cleanWebAudioName(request.linkLabel)
            ?.takeIf { it.lowercase(Locale.ROOT) !in GENERIC_AUDIO_LABELS }
        val pageName = cleanWebAudioName(request.pageTitle)
        val structuredName = dispositionName ?: labelName ?: urlAudioName
        val splitName = splitWebAudioArtistAndTitle(structuredName)
        val title = splitName?.second
            ?: structuredName
            ?: pageName
            ?: urlName
            ?: sourceHost
        val artist = splitName?.first ?: sourceHost
        return OnlineTrack(
            id = webAudioTrackId(url),
            name = title.take(200),
            artistName = artist.take(120),
            albumName = sourceHost.take(120),
            durationMs = 0L,
            audioUrl = url,
            downloadUrl = url,
            licenseCcurl = null,
            imageUrl = null,
            sourceLabel = WEB_AUDIO_SOURCE_LABEL,
            downloadUserAgent = request.userAgent
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= 512 },
            downloadReferer = pageUrl,
        )
    }

    private fun extractContentDispositionName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = CONTENT_DISPOSITION_STAR.find(header)
            ?: CONTENT_DISPOSITION_PLAIN.find(header)
            ?: return null
        val raw = match.groupValues
            .drop(1)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
            .trim()
            .trim('"')
        if (raw.isBlank()) return null
        val decoded = runCatching {
            java.net.URLDecoder.decode(raw, "UTF-8")
        }.getOrDefault(raw)
        return cleanWebAudioName(decoded)
    }

    private fun cleanWebAudioName(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        var value = trimmed.substringAfterLast('/').substringAfterLast('\\')
        value = value.substringBefore('?').substringBefore('#').trim()
        value = runCatching { Uri.decode(value) }.getOrDefault(value)
        value = value.replace('_', ' ')
        value = WHITESPACE_REGEX.replace(value, " ").trim()
        value = AUDIO_EXTENSION_REGEX.replace(value, "").trim(' ', '.', '-', '_')
        return value.takeIf { it.length >= 2 }
    }

    private fun splitWebAudioArtistAndTitle(value: String?): Pair<String, String>? {
        if (value.isNullOrBlank()) return null
        val match = ARTIST_TITLE_SEPARATOR.find(value) ?: return null
        val left = value.substring(0, match.range.first).trim()
        val right = value.substring(match.range.last + 1).trim()
        if (left.isEmpty() || right.isEmpty()) return null
        val loweredRight = right.lowercase(Locale.ROOT)
        if ("download" in loweredRight || "mp3" in loweredRight) return null
        return left to right
    }

    fun onStoragePermissionResult(granted: Boolean) {
        var handled = false
        pendingRestoreTracks?.let { restoreRows ->
            pendingRestoreTracks = null
            handled = true
            if (!granted) {
                _messages.tryEmit("Storage permission is needed to restore downloads")
            } else {
                startRestore(restoreRows)
            }
        }
        pendingDownloadTrack?.let { track ->
            pendingDownloadTrack = null
            handled = true
            if (!granted) {
                _messages.tryEmit("Storage permission is needed to download")
            } else if (track.id !in _downloadedOnlineIds.value) {
                beginOnlineDownload(track)
            }
        }
        if (!handled && !granted) {
            _messages.tryEmit("Storage permission is needed to download")
        }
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
                    relatedTracks = cached.relatedItems,
                    isLoading = false,
                    isLoadingRelated = cached.isLoadingRelated,
                    errorMessage = null,
                    clientIdMissing = false,
                    hasLoaded = true,
                )
            }
            if (cached.isLoadingRelated) {
                onlineLoadJob = launchRelatedTracks(
                    query = trimmedQuery,
                    primary = cached.items,
                    nextUrl = cached.nextUrl,
                    cacheKey = cacheKey,
                    requestVersion = requestVersion,
                )
            }
            return
        }
        _onlineState.update { state ->
            state.copy(
                tracks = emptyList(),
                relatedTracks = emptyList(),
                isLoading = true,
                isLoadingRelated = false,
                errorMessage = null,
                clientIdMissing = false,
            )
        }
        onlineLoadJob = viewModelScope.launch {
            val musicBrainzJob = if (trimmedQuery.isNotEmpty()) {
                async { searchMusicBrainzFallback(trimmedQuery, forceRefresh) }
            } else {
                null
            }
            val deezerResult = if (trimmedQuery.isEmpty()) {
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
                musicBrainzJob?.cancel()
                return@launch
            }
            val deezerError = deezerResult.exceptionOrNull()
            if (deezerError is CancellationException) {
                musicBrainzJob?.cancel()
                throw deezerError
            }
            val musicBrainzItems = if (musicBrainzJob != null) {
                val items = withTimeoutOrNull(MUSICBRAINZ_COMBINE_TIMEOUT_MS) {
                    musicBrainzJob.await()
                }
                if (items == null) musicBrainzJob.cancel()
                items.orEmpty()
            } else {
                emptyList()
            }
            if (!isActive ||
                requestVersion != onlineRequestVersion ||
                _onlineQuery.value.trim() != trimmedQuery
            ) {
                return@launch
            }
            val page = deezerResult.getOrNull()
            val items = mergeOnlineTracks(
                primary = page?.items.orEmpty(),
                secondary = musicBrainzItems,
            )
            if (page != null || items.isNotEmpty()) {
                val nextUrl = page?.next
                nextOnlinePageUrl = nextUrl
                _onlineHasMore.value = nextUrl != null
                val shouldLoadRelated = trimmedQuery.isNotEmpty() && items.isNotEmpty()
                _onlineState.update { state ->
                    state.copy(
                        tracks = items,
                        relatedTracks = emptyList(),
                        isLoading = false,
                        isLoadingRelated = shouldLoadRelated,
                        errorMessage = null,
                        clientIdMissing = false,
                        hasLoaded = true,
                    )
                }
                if (shouldLoadRelated) {
                    val related = fetchRelatedOnlineTracks(
                        query = trimmedQuery,
                        primary = items,
                    )
                    if (!isActive ||
                        requestVersion != onlineRequestVersion ||
                        _onlineQuery.value.trim() != trimmedQuery
                    ) {
                        return@launch
                    }
                    _onlineState.update { state ->
                        state.copy(
                            relatedTracks = related,
                            isLoadingRelated = false,
                        )
                    }
                    cacheOnlineSearch(
                        cacheKey,
                        CachedOnlineSearch(
                            items = items,
                            nextUrl = nextUrl,
                            relatedItems = related,
                        ),
                    )
                } else if (trimmedQuery.isNotEmpty()) {
                    cacheOnlineSearch(
                        cacheKey,
                        CachedOnlineSearch(items = items, nextUrl = nextUrl),
                    )
                }
            } else {
                Log.e("DanielsMusicOnline", "Failed to load online tracks", deezerError)
                val baseMessage = when (deezerError) {
                    is NoInternetException ->
                        "No internet connection. Check your connection and try again."
                    else -> "Couldn't search songs. Please try again."
                }
                val detail = deezerError?.message?.takeIf { message ->
                    deezerError !is NoInternetException && message.isNotBlank()
                }
                val message = if (detail != null) "$baseMessage ($detail)" else baseMessage
                _onlineState.update { state ->
                    state.copy(
                        tracks = emptyList(),
                        relatedTracks = emptyList(),
                        isLoading = false,
                        isLoadingRelated = false,
                        errorMessage = message,
                        hasLoaded = false,
                    )
                }
            }
        }
    }

    private fun launchRelatedTracks(
        query: String,
        primary: List<OnlineTrack>,
        nextUrl: String?,
        cacheKey: String,
        requestVersion: Int,
    ): Job = viewModelScope.launch {
        val related = try {
            fetchRelatedOnlineTracks(query = query, primary = primary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("DanielsMusicOnline", "Failed to load related songs", e)
            emptyList()
        }
        if (!isActive ||
            requestVersion != onlineRequestVersion ||
            _onlineQuery.value.trim() != query
        ) {
            return@launch
        }
        _onlineState.update { state ->
            state.copy(
                relatedTracks = related,
                isLoadingRelated = false,
            )
        }
        cacheOnlineSearch(
            cacheKey,
            CachedOnlineSearch(
                items = primary,
                nextUrl = nextUrl,
                relatedItems = related,
            ),
        )
    }

    private suspend fun fetchRelatedOnlineTracks(
        query: String,
        primary: List<OnlineTrack>,
    ): List<OnlineTrack> {
        if (primary.isEmpty()) return emptyList()
        val seedArtist = primary
            .firstOrNull { track ->
                track.artistName.isNotBlank() &&
                    !track.artistName.equals("Unknown artist", ignoreCase = true)
            }
            ?.artistName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: query.trim()
        if (seedArtist.isEmpty()) return emptyList()

        val seenIds = primary.mapTo(HashSet()) { track -> track.id }
        val seenKeys = primary.mapNotNullTo(HashSet()) { track ->
            onlineTrackKey(track).takeIf { key -> key.isNotEmpty() }
        }
        val related = ArrayList<OnlineTrack>()

        fun addCandidate(track: OnlineTrack) {
            if (related.size >= RELATED_ONLINE_LIMIT) return
            if (!seenIds.add(track.id)) return
            val key = onlineTrackKey(track)
            if (key.isNotEmpty() && !seenKeys.add(key)) return
            related += track
        }

        val artistId = deezerRepository.searchArtists(seedArtist, limit = 1)
            .getOrNull()
            ?.items
            ?.firstOrNull()
            ?.id
        if (artistId != null) {
            deezerRepository.getArtistTopTracks(
                artistId = artistId,
                limit = DEFAULT_ONLINE_LIMIT,
            ).getOrNull()?.items.orEmpty().forEach { track -> addCandidate(track) }
        }
        if (related.size < RELATED_ONLINE_MIN) {
            deezerRepository.searchTracks(
                query = seedArtist,
                limit = DEFAULT_ONLINE_LIMIT,
            ).getOrNull()?.items.orEmpty().forEach { track -> addCandidate(track) }
        }
        return related.take(RELATED_ONLINE_LIMIT)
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

    private fun mergeOnlineTracks(
        primary: List<OnlineTrack>,
        secondary: List<OnlineTrack>,
    ): List<OnlineTrack> {
        val merged = ArrayList<OnlineTrack>(primary.size + secondary.size)
        val seenIds = HashSet<String>(primary.size + secondary.size)
        val seenKeys = HashSet<String>()
        for (track in primary) {
            if (!seenIds.add(track.id)) continue
            val key = onlineTrackKey(track)
            if (key.isNotEmpty()) seenKeys.add(key)
            merged += track
        }
        for (track in secondary) {
            if (!seenIds.add(track.id)) continue
            val key = onlineTrackKey(track)
            if (key.isNotEmpty() && !seenKeys.add(key)) continue
            merged += track
        }
        return merged
    }

    private fun onlineTrackKey(track: OnlineTrack): String {
        val title = normalizeOnlineMatchText(track.name)
        val artist = normalizeOnlineMatchText(track.artistName)
        return if (title.isEmpty() || artist.isEmpty()) "" else "$title|$artist"
    }

    private fun normalizeOnlineMatchText(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(ONLINE_KEY_NON_WORD, " ")
            .trim()

    private fun cacheOnlineSearch(key: String, value: CachedOnlineSearch) {
        onlineSearchCache[key] = value
        trimCache(onlineSearchCache)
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
            ?: _downloadedOnlineTracks.value.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }
            ?: _onlineState.value.tracks.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }
            ?: _onlineState.value.relatedTracks.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }
            ?: _mdundoState.value.tracks.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }
            ?: _musicBrainzState.value.tracks.firstOrNull { track ->
                onlineSongId(track.id) == songId
            }

    private fun persistOnlineTrack(track: OnlineTrack) {
        if (track.id.isBlank()) return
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

    private suspend fun resolveDeezerPreviewForMusicBrainz(track: OnlineTrack): OnlineTrack? {
        val match = findDeezerMatch(track) ?: return null
        val rawTrackId = DeezerRepository.trackIdOf(match)
            ?: return match.takeIf { it.audioUrl.isNotBlank() }
        val refreshed = deezerRepository.getTrack(
            trackId = rawTrackId,
            forceRefresh = true,
            largeArtwork = true,
        ).getOrNull()
        return (refreshed ?: match).takeIf { it.audioUrl.isNotBlank() }
    }

    private fun startOnlineDownload(track: OnlineTrack, deezerTrackId: String? = null) {
        if (_onlineDownloadProgress.value.containsKey(track.id)) return
        _onlineDownloadProgress.update { progress ->
            progress + (track.id to 0f)
        }
        viewModelScope.launch {
            try {
                var downloadTrack = track
                var downloadUrl = track.downloadUrl.orEmpty()
                var isFullLength = track.isMdundoTrack || track.isWebAudioTrack
                if (track.isMusicBrainzTrack) {
                    // MusicBrainz has no audio files. Prefer a full-length match when one
                    // exists, then fall back to a fresh Deezer preview.
                    val fullLengthMatch = try {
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
                    val fullLengthUrl = fullLengthMatch?.downloadUrl?.takeIf { it.isNotBlank() }
                        ?: fullLengthMatch?.audioUrl?.takeIf { it.isNotBlank() }
                    if (fullLengthUrl != null) {
                        downloadUrl = fullLengthUrl
                        isFullLength = true
                    } else {
                        val previewMatch = try {
                            resolveDeezerPreviewForMusicBrainz(track)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(
                                "DanielsMusicOnline",
                                "Failed to resolve Deezer preview for MusicBrainz track",
                                e,
                            )
                            null
                        }
                        if (previewMatch == null || previewMatch.audioUrl.isBlank()) {
                            _messages.tryEmit("No downloadable audio found for this track")
                            return@launch
                        }
                        downloadUrl = previewMatch.audioUrl
                        downloadTrack = previewMatch.copy(
                            id = track.id,
                            name = track.name.ifBlank { previewMatch.name },
                            artistName = track.artistName.ifBlank { previewMatch.artistName },
                            albumName = track.albumName.ifBlank { previewMatch.albumName },
                            sourceLabel = track.sourceLabel,
                        )
                        isFullLength = false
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
                        cloudSyncManager.queueDownloadAdded(downloadedTrack)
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
        val onlineTrack = findOnlineTrackBySongId(songId)
        _favoriteIds.update { current ->
            val updated = if (songId in current) current - songId else current + songId
            preferences.saveFavoriteIds(updated)
            updated
        }
        if (onlineTrack != null) {
            if (adding) {
                persistOnlineTrack(onlineTrack)
                cloudSyncManager.queueFavoriteAdded(onlineTrack)
            } else {
                cloudSyncManager.queueFavoriteRemoved(onlineTrack.id)
            }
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
        if (onlineTrack != null && rawTrackId == null && onlineTrack.audioUrl.isBlank()) {
            playOnlineTrack(onlineTrack)
            return
        }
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
        cloudSyncManager.queuePlaylistDirty(playlist.id)
        return playlist.id
    }

    fun renamePlaylist(playlistId: Long, name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        if (_playlists.value.none { playlist -> playlist.id == playlistId }) return
        updatePlaylists(
            _playlists.value.map { playlist ->
                if (playlist.id == playlistId) playlist.copy(name = trimmedName) else playlist
            },
        )
        cloudSyncManager.queuePlaylistDirty(playlistId)
    }

    fun deletePlaylist(playlistId: Long) {
        val existed = _playlists.value.any { playlist -> playlist.id == playlistId }
        updatePlaylists(_playlists.value.filterNot { it.id == playlistId })
        if (existed) {
            cloudSyncManager.queuePlaylistDeleted(playlistId)
        }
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
            cloudSyncManager.queuePlaylistDirty(playlistId)
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        var removed = false
        updatePlaylists(
            _playlists.value.map { playlist ->
                if (playlist.id == playlistId && songId in playlist.songIds) {
                    removed = true
                    playlist.copy(songIds = playlist.songIds - songId)
                } else {
                    playlist
                }
            },
        )
        if (removed) {
            cloudSyncManager.queuePlaylistDirty(playlistId)
        }
    }

    fun playPlaylist(playlistId: Long, startSongId: Long? = null) {
        val songs = playlistSongs(playlistId)
        if (songs.isEmpty()) return
        val startSong = songs.firstOrNull { it.id == startSongId } ?: songs.first()
        val startOnline = findOnlineTrackBySongId(startSong.id)
        if (startOnline != null && startOnline.audioUrl.isBlank()) {
            playOnlineTrack(startOnline)
            return
        }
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

    fun restoreAllSyncedDownloads() {
        if (restoreJob?.isActive == true) {
            _messages.tryEmit("Restore is already in progress")
            return
        }
        val syncState = cloudSyncManager.state.value
        val missing = syncState.remoteDownloads.filter { row ->
            row.trackId !in _downloadedOnlineIds.value
        }
        if (missing.isEmpty()) {
            val message = when {
                syncState.remoteDownloads.isNotEmpty() ->
                    "All synced downloads are already on this device"
                syncState.status == CloudSyncStatus.SYNCING ->
                    "Synced downloads are still loading"
                syncState.status == CloudSyncStatus.FAILED ->
                    "Sync failed, will retry. Synced downloads will appear after sync."
                else -> "No synced downloads to restore"
            }
            _messages.tryEmit(message)
            return
        }
        requestRestore(missing)
    }

    fun restoreSyncedDownload(row: SyncTrackRow) {
        if (row.trackId in _downloadedOnlineIds.value) {
            _messages.tryEmit("This download is already on this device")
            return
        }
        if (restoreJob?.isActive == true) {
            _messages.tryEmit("Restore is already in progress")
            return
        }
        requestRestore(listOf(row))
    }

    private fun requestRestore(rows: List<SyncTrackRow>) {
        val app = getApplication<Application>()
        if (needsLegacyWritePermission(app)) {
            pendingRestoreTracks = rows
            pendingDownloadTrack = null
            _permissionRequests.tryEmit(legacyWritePermission())
            return
        }
        startRestore(rows)
    }

    private fun startRestore(rows: List<SyncTrackRow>) {
        restoreJob?.cancel()
        restoreJob = viewModelScope.launch {
            _restoreUiState.value = LibraryRestoreUiState(isRestoring = true)
            var restoredCount = 0
            var failedCount = 0
            try {
                for (row in rows) {
                    if (!isActive) break
                    if (row.trackId in _downloadedOnlineIds.value) continue
                    _restoreUiState.update { state ->
                        state.copy(
                            progress = state.progress + (row.trackId to 0f),
                            errors = state.errors - row.trackId,
                        )
                    }
                    try {
                        val resolved = resolveTrackForRestore(row)
                        val downloadUrl = resolveRestoreDownloadUrl(resolved)
                        if (downloadUrl.isNullOrBlank() ||
                            !downloadUrl.startsWith("https://", ignoreCase = true)
                        ) {
                            throw IOException("This track isn't available to download right now")
                        }
                        val fileTrack = resolved.copy(
                            id = row.trackId,
                            name = resolved.name.ifBlank { row.title },
                            artistName = resolved.artistName.ifBlank { row.artist },
                        )
                        val uri = withContext(Dispatchers.IO) {
                            downloadTrackToMusicFolder(
                                context = getApplication<Application>(),
                                track = fileTrack,
                                downloadUrl = downloadUrl,
                                onProgress = { progress ->
                                    val clamped = progress.coerceIn(0f, 1f)
                                    _restoreUiState.update { state ->
                                        state.copy(
                                            progress = state.progress + (row.trackId to clamped),
                                        )
                                    }
                                },
                            )
                        }
                        val downloadedTrack = fileTrack.copy(
                            localUri = uri.toString(),
                            sourceLabel = sourceLabelForTrackId(row.trackId)
                                ?: fileTrack.sourceLabel,
                        )
                        runCatching { metadataStore.markOnlineTrackDownloaded(row.trackId) }
                        runCatching {
                            metadataStore.saveDownloadedOnlineTrack(downloadedTrack)
                        }
                        recentOnlineTracksBySongId[onlineSongId(row.trackId)] = downloadedTrack
                        _downloadedOnlineIds.update { ids -> ids + row.trackId }
                        _downloadedOnlineTracks.update { tracks ->
                            listOf(downloadedTrack) + tracks.filterNot { existing ->
                                existing.id == row.trackId
                            }
                        }
                        _restoreUiState.update { state ->
                            state.copy(
                                progress = state.progress + (row.trackId to 1f),
                                errors = state.errors - row.trackId,
                            )
                        }
                        restoredCount += 1
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(
                            "DanielsMusicSync",
                            "Failed to restore download ${row.trackId}",
                            e,
                        )
                        failedCount += 1
                        _restoreUiState.update { state ->
                            state.copy(
                                progress = state.progress - row.trackId,
                                errors = state.errors + (
                                    row.trackId to restoreFailureMessage(e)
                                    ),
                            )
                        }
                    }
                }
                if (restoredCount > 0) {
                    _messages.tryEmit(
                        if (restoredCount == 1) {
                            "Restored 1 download"
                        } else {
                            "Restored $restoredCount downloads"
                        },
                    )
                    loadSongs()
                }
                if (failedCount > 0 && restoredCount == 0) {
                    _messages.tryEmit("Couldn't restore synced downloads")
                }
            } finally {
                _restoreUiState.update { state ->
                    state.copy(isRestoring = false, progress = emptyMap())
                }
            }
        }
    }

    private suspend fun resolveTrackForRestore(row: SyncTrackRow): OnlineTrack {
        val saved = findOnlineTrackBySongId(onlineSongId(row.trackId))
            ?: _savedOnlineTracks.value.firstOrNull { track -> track.id == row.trackId }
        if (row.trackId.startsWith(WEB_AUDIO_TRACK_ID_PREFIX)) {
            val url = webAudioUrlFromTrackId(row.trackId)
                ?: throw IOException("This internet audio link isn't available to restore")
            saved?.copy(audioUrl = url, downloadUrl = url)?.let { track -> return track }
            return OnlineTrack(
                id = row.trackId,
                name = row.title.ifBlank { "Internet audio" },
                artistName = row.artist.ifBlank { "Unknown artist" },
                albumName = "Internet",
                durationMs = 0L,
                audioUrl = url,
                downloadUrl = url,
                licenseCcurl = null,
                imageUrl = null,
                sourceLabel = WEB_AUDIO_SOURCE_LABEL,
            )
        }
        if (row.trackId.startsWith("deezer:track:")) {
            val result = deezerRepository.getTrack(
                trackId = row.trackId,
                forceRefresh = true,
                largeArtwork = true,
            )
            val fresh = result.getOrNull()
            if (fresh != null && fresh.audioUrl.isNotBlank()) {
                val fullLengthMatch = try {
                    findMdundoFullAudioMatch(
                        client = mdundoClient,
                        artist = fresh.artistName,
                        title = fresh.name,
                        durationMs = fresh.durationMs,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(
                        "DanielsMusicSync",
                        "Failed to find full audio while restoring Deezer track",
                        e,
                    )
                    null
                }
                val fullLengthUrl = fullLengthMatch?.downloadUrl?.takeIf { it.isNotBlank() }
                    ?: fullLengthMatch?.audioUrl?.takeIf { it.isNotBlank() }
                return if (fullLengthUrl != null) {
                    fresh.copy(downloadUrl = fullLengthUrl)
                } else {
                    fresh
                }
            }
            if (saved != null && saved.audioUrl.isNotBlank()) return saved
            throw result.exceptionOrNull()
                ?: IOException("Preview unavailable for this track")
        }
        if (row.trackId.startsWith(MDUNDO_TRACK_ID_PREFIX)) {
            val rawId = row.trackId.removePrefix(MDUNDO_TRACK_ID_PREFIX)
            val query = "${row.artist} ${row.title}".trim()
            val savedFallback = saved?.takeIf { track ->
                track.audioUrl.isNotBlank() || !track.downloadUrl.isNullOrBlank()
            }
            val candidates = try {
                searchMdundoTracks(
                    client = mdundoClient,
                    query = query,
                    limit = 60,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (savedFallback != null) return savedFallback
                throw e
            }
            val match = candidates.firstOrNull { track ->
                track.id == row.trackId || track.id.removePrefix(MDUNDO_TRACK_ID_PREFIX) == rawId
            } ?: candidates.firstOrNull { track ->
                track.name.equals(row.title, ignoreCase = true) &&
                    track.artistName.equals(row.artist, ignoreCase = true)
            }
            if (match != null && (match.audioUrl.isNotBlank() || !match.downloadUrl.isNullOrBlank())) {
                return match
            }
            if (savedFallback != null) return savedFallback
            throw IOException("This track isn't available to download right now")
        }
        if (row.trackId.startsWith(MUSICBRAINZ_TRACK_ID_PREFIX)) {
            val mdundoMatch = try {
                findMdundoFullAudioMatch(
                    client = mdundoClient,
                    artist = row.artist,
                    title = row.title,
                    durationMs = saved?.durationMs ?: 0L,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(
                    "DanielsMusicSync",
                    "Failed to resolve Mdundo audio while restoring MusicBrainz track",
                    e,
                )
                null
            }
            if (mdundoMatch != null &&
                (mdundoMatch.audioUrl.isNotBlank() || !mdundoMatch.downloadUrl.isNullOrBlank())
            ) {
                return mdundoMatch
            }
            val deezerMatch = try {
                val query = "${row.artist} ${row.title}".trim()
                deezerRepository.searchTracks(query = query, limit = 1)
                    .getOrNull()
                    ?.items
                    ?.firstOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(
                    "DanielsMusicSync",
                    "Failed to resolve Deezer preview while restoring MusicBrainz track",
                    e,
                )
                null
            }
            if (deezerMatch != null && deezerMatch.audioUrl.isNotBlank()) {
                return deezerMatch
            }
            if (saved != null && saved.audioUrl.isNotBlank()) return saved
            throw IOException("Full audio unavailable for this track")
        }
        if (saved != null &&
            (saved.audioUrl.isNotBlank() || !saved.downloadUrl.isNullOrBlank())
        ) {
            return saved
        }
        throw IOException("This track isn't available to restore")
    }

    private fun resolveRestoreDownloadUrl(track: OnlineTrack): String? =
        track.downloadUrl?.takeIf { it.isNotBlank() }
            ?: track.audioUrl.takeIf { it.isNotBlank() }

    private fun restoreFailureMessage(error: Throwable?): String {
        if (error is NoInternetException) return "No internet connection"
        val detail = error?.message?.trim().orEmpty()
        return if (detail.isNotEmpty()) detail.take(90) else "Unavailable"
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
        restoreJob?.cancel()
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
        val relatedItems: List<OnlineTrack> = emptyList(),
        val isLoadingRelated: Boolean = false,
    )

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L
        const val DEFAULT_ONLINE_LIMIT = 25
        const val DEFAULT_MUSICBRAINZ_LIMIT = 10
        const val DEFAULT_MDUNDO_LIMIT = 40
        const val RELATED_ONLINE_LIMIT = 12
        const val RELATED_ONLINE_MIN = 8
        const val MAX_SEARCH_CACHE_ENTRIES = 32
        const val MUSICBRAINZ_COMBINE_TIMEOUT_MS = 3500L
        val ONLINE_KEY_NON_WORD = Regex("[^\\p{L}\\p{N}]+")
        val AUDIO_EXTENSION_REGEX = Regex(
            "\\.(?:mp3|m4a|aac|wav|flac|ogg|oga|opus|weba)$",
            RegexOption.IGNORE_CASE,
        )
        val ARTIST_TITLE_SEPARATOR = Regex("\\s+[-–—]\\s+")
        val WHITESPACE_REGEX = Regex("\\s+")
        val CONTENT_DISPOSITION_STAR = Regex(
            "filename\\*\\s*=\\s*(?:UTF-8'')?([^;]+)",
            RegexOption.IGNORE_CASE,
        )
        val CONTENT_DISPOSITION_PLAIN = Regex(
            "filename\\s*=\\s*(?:\"([^\"]+)\"|([^;]+))",
            RegexOption.IGNORE_CASE,
        )
        val GENERIC_AUDIO_LABELS = setOf(
            "download",
            "download mp3",
            "download audio",
            "free download",
            "play",
            "listen",
            "stream",
            "mp3",
            "audio",
            "here",
        )
    }
}
