package com.daniel.danielsmusic.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daniel.danielsmusic.data.audioPermission
import com.daniel.danielsmusic.data.sync.CloudSyncStatus
import com.daniel.danielsmusic.viewmodel.AuthScreen
import com.daniel.danielsmusic.viewmodel.AuthViewModel
import com.daniel.danielsmusic.viewmodel.MusicViewModel
import kotlinx.coroutines.flow.collect

@Composable
fun DanielsMusicApp(
    viewModel: MusicViewModel,
    authViewModel: AuthViewModel,
) {
    val hasPermission by viewModel.hasPermission.collectAsStateWithLifecycle()
    val authState by authViewModel.uiState.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()
    val restoreUiState by viewModel.restoreUiState.collectAsStateWithLifecycle()
    val songs by viewModel.songs.collectAsStateWithLifecycle()
    val allSongs by viewModel.allSongs.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val sortMode by viewModel.sortMode.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val dynamicColor by viewModel.dynamicColor.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val onlineState by viewModel.onlineState.collectAsStateWithLifecycle()
    val webSearchState by viewModel.webSearchState.collectAsStateWithLifecycle()
    val onlineSource by viewModel.onlineSource.collectAsStateWithLifecycle()
    val onlineQuery by viewModel.onlineQuery.collectAsStateWithLifecycle()
    val musicBrainzState by viewModel.musicBrainzState.collectAsStateWithLifecycle()
    val musicBrainzQuery by viewModel.musicBrainzQuery.collectAsStateWithLifecycle()
    val mdundoState by viewModel.mdundoState.collectAsStateWithLifecycle()
    val mdundoQuery by viewModel.mdundoQuery.collectAsStateWithLifecycle()
    val onlineHasMore by viewModel.onlineHasMore.collectAsStateWithLifecycle()
    val isLoadingMoreOnline by viewModel.isLoadingMoreOnline.collectAsStateWithLifecycle()
    val downloadedOnlineIds by viewModel.downloadedOnlineIds.collectAsStateWithLifecycle()
    val downloadedOnlineTracks by viewModel.downloadedOnlineTracks.collectAsStateWithLifecycle()
    val onlineDownloadProgress by viewModel.onlineDownloadProgress.collectAsStateWithLifecycle()
    val selectedOnlineState = onlineState

    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onPermissionResult(granted)
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onStoragePermissionResult(granted)
    }

    LaunchedEffect(viewModel) {
        viewModel.permissionRequests.collect { permission ->
            storagePermissionLauncher.launch(permission)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = OpenFolderContract,
    ) { uri ->
        if (uri != null) {
            viewModel.addMusicFolder(uri)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    var autoRequested by rememberSaveable { mutableStateOf(false) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showAccount by rememberSaveable { mutableStateOf(false) }
    val authRequired = authState.user == null
    var showMusicBrainz by rememberSaveable { mutableStateOf(false) }
    var showYouTube by rememberSaveable { mutableStateOf(false) }
    var showMdundo by rememberSaveable { mutableStateOf(false) }
    var youtubeInitialQuery by rememberSaveable { mutableStateOf("") }
    var youtubeMusicMode by rememberSaveable { mutableStateOf(false) }
    var openPlaylistId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.LIBRARY.name) }
    val selectedTab = MainTab.entries.firstOrNull { tab -> tab.name == selectedTabName }
        ?: MainTab.LIBRARY
    val selectTab: (MainTab) -> Unit = { tab ->
        selectedTabName = tab.name
        if (tab != MainTab.PLAYLISTS) {
            openPlaylistId = null
        }
    }

    val openInternetSearch: (String?) -> Unit = { searchQuery ->
        val trimmedQuery = searchQuery?.trim().orEmpty()
        if (trimmedQuery.isNotEmpty()) {
            viewModel.openOnlineSearch(trimmedQuery)
        }
        selectTab(MainTab.SEARCH)
    }

    val openYouTube: (String, Boolean) -> Unit = { query, musicOnly ->
        youtubeInitialQuery = query
        youtubeMusicMode = musicOnly
        viewModel.pausePlayback()
        showYouTube = true
    }

    val openMdundo: (String) -> Unit = { query ->
        viewModel.openMdundoTracks(query)
        viewModel.pausePlayback()
        showMdundo = true
    }

    val openMusicBrainz: (String) -> Unit = { query ->
        viewModel.openMusicBrainzTracks(query)
        showMusicBrainz = true
    }

    val openPlaylist = playlists.firstOrNull { playlist -> playlist.id == openPlaylistId }
    val playlistSongs = if (openPlaylist == null) {
        emptyList()
    } else {
        val songsById = allSongs.associateBy { song -> song.id }
        openPlaylist.songIds.mapNotNull { songId -> songsById[songId] }
    }

    // Ask for audio access automatically after sign-in. If it is denied, the
    // permission screen stays visible with buttons to try again or open app settings.
    LaunchedEffect(hasPermission, authRequired) {
        if (!hasPermission && !autoRequested && !authRequired) {
            autoRequested = true
            permissionLauncher.launch(audioPermission())
        }
    }

    LaunchedEffect(playerState.hasCurrentSong) {
        if (!playerState.hasCurrentSong) {
            showNowPlaying = false
            showQueue = false
        }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == MainTab.SEARCH) {
            viewModel.openOnlineTracks()
        }
    }

    LaunchedEffect(authState.user?.id, authState.sessionGeneration) {
        viewModel.onAuthStateChanged(authState.user, authState.sessionGeneration)
    }

    val syncStatusMessage = if (cloudSyncState.status == CloudSyncStatus.FAILED) {
        cloudSyncState.statusMessage ?: "Sync failed, will retry"
    } else {
        null
    }

    if (authRequired) {
        val gateScreen = if (authState.screen == AuthScreen.ACCOUNT) {
            AuthScreen.SIGN_IN
        } else {
            authState.screen
        }
        BackHandler(enabled = gateScreen != AuthScreen.SIGN_IN) {
            authViewModel.showSignIn()
        }
        AccountScreen(
            authState = authState.copy(screen = gateScreen),
            syncState = cloudSyncState,
            restoreState = restoreUiState,
            downloadedOnlineIds = downloadedOnlineIds,
            onBack = { authViewModel.showSignIn() },
            onOpenSignIn = authViewModel::showSignIn,
            onOpenSignUp = authViewModel::showSignUp,
            onOpenForgotPassword = authViewModel::showForgotPassword,
            onBackToAccount = { authViewModel.showSignIn() },
            onBackToSignIn = authViewModel::backToSignIn,
            onSignUp = authViewModel::signUp,
            onSignIn = authViewModel::signIn,
            onRequestEmailCode = authViewModel::requestEmailSignInCode,
            onVerifyOtp = authViewModel::verifyOtp,
            onResendOtp = authViewModel::resendOtp,
            onRequestPasswordReset = authViewModel::requestPasswordReset,
            onResendPasswordResetOtp = authViewModel::resendPasswordResetOtp,
            onResetPassword = authViewModel::resetPassword,
            onClearError = authViewModel::clearError,
            onSignOut = authViewModel::signOut,
            onRetrySync = viewModel::retryCloudSync,
            onRestoreAll = viewModel::restoreAllSyncedDownloads,
            onRestoreTrack = viewModel::restoreSyncedDownload,
            isAuthGate = true,
        )
        return
    }

    if (!hasPermission) {
        PermissionScreen(
            onRequestPermission = { permissionLauncher.launch(audioPermission()) },
            onOpenSettings = { openAppSettings(context) },
        )
        return
    }

    if (showAccount) {
        BackHandler {
            if (authState.screen != AuthScreen.ACCOUNT) {
                authViewModel.handleBack()
            } else {
                showAccount = false
            }
        }
        AccountScreen(
            authState = authState,
            syncState = cloudSyncState,
            restoreState = restoreUiState,
            downloadedOnlineIds = downloadedOnlineIds,
            onBack = { showAccount = false },
            onOpenSignIn = authViewModel::showSignIn,
            onOpenSignUp = authViewModel::showSignUp,
            onOpenForgotPassword = authViewModel::showForgotPassword,
            onBackToAccount = authViewModel::backToAccount,
            onBackToSignIn = authViewModel::backToSignIn,
            onSignUp = authViewModel::signUp,
            onSignIn = authViewModel::signIn,
            onRequestEmailCode = authViewModel::requestEmailSignInCode,
            onVerifyOtp = authViewModel::verifyOtp,
            onResendOtp = authViewModel::resendOtp,
            onRequestPasswordReset = authViewModel::requestPasswordReset,
            onResendPasswordResetOtp = authViewModel::resendPasswordResetOtp,
            onResetPassword = authViewModel::resetPassword,
            onClearError = authViewModel::clearError,
            onSignOut = authViewModel::signOut,
            onRetrySync = viewModel::retryCloudSync,
            onRestoreAll = viewModel::restoreAllSyncedDownloads,
            onRestoreTrack = viewModel::restoreSyncedDownload,
        )
    } else if (showQueue) {
        BackHandler { showQueue = false }
        QueueScreen(
            state = playerState,
            onBack = { showQueue = false },
            onJumpToIndex = viewModel::jumpToQueueItem,
            onRemoveItem = viewModel::removeQueueItem,
            onMoveItem = viewModel::moveQueueItem,
            onTogglePlayPause = viewModel::togglePlayPause,
        )
    } else if (showNowPlaying && playerState.hasCurrentSong) {
        BackHandler { showNowPlaying = false }
        NowPlayingScreen(
            state = playerState,
            isFavorite = playerState.currentSongId?.let { it in favoriteIds } == true,
            onBack = { showNowPlaying = false },
            onOpenQueue = { showQueue = true },
            onToggleFavorite = {
                playerState.currentSongId?.let(viewModel::toggleFavorite)
            },
            onTogglePlayPause = viewModel::togglePlayPause,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onSeek = viewModel::seekTo,
            onSeekBy = viewModel::seekBy,
            onToggleShuffle = viewModel::toggleShuffle,
            onCycleRepeat = viewModel::cycleRepeatMode,
            onSetPlaybackSpeed = viewModel::setPlaybackSpeed,
            onSetSleepTimer = viewModel::setSleepTimer,
        )
    } else if (openPlaylist != null) {
        BackHandler { openPlaylistId = null }
        PlaylistDetailScreen(
            playlist = openPlaylist,
            songs = playlistSongs,
            playerState = playerState,
            onBack = { openPlaylistId = null },
            onPlayAll = { viewModel.playPlaylist(openPlaylist.id) },
            onPlayShuffled = { viewModel.playPlaylistShuffled(openPlaylist.id) },
            onSongClick = { song -> viewModel.playPlaylist(openPlaylist.id, song.id) },
            onRemoveSong = { songId ->
                viewModel.removeSongFromPlaylist(openPlaylist.id, songId)
            },
            onRename = { name -> viewModel.renamePlaylist(openPlaylist.id, name) },
            onDelete = {
                viewModel.deletePlaylist(openPlaylist.id)
                openPlaylistId = null
            },
            onTogglePlayPause = viewModel::togglePlayPause,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onOpenNowPlaying = { showNowPlaying = true },
        )
    } else if (showYouTube) {
        BackHandler { showYouTube = false }
        YouTubeScreen(
            initialQuery = youtubeInitialQuery,
            initialMusicMode = youtubeMusicMode,
            onBack = { showYouTube = false },
        )
    } else if (showMdundo) {
        BackHandler { showMdundo = false }
        MdundoScreen(
            state = mdundoState,
            query = mdundoQuery,
            downloadedIds = downloadedOnlineIds,
            downloadProgress = onlineDownloadProgress,
            playerState = playerState,
            onBack = { showMdundo = false },
            onQueryChange = viewModel::setMdundoQuery,
            onSubmitSearch = viewModel::submitMdundoSearch,
            onTrackClick = viewModel::playOnlineTrack,
            onTogglePlayPause = viewModel::togglePlayPause,
            onDownload = viewModel::downloadOnlineTrack,
            onRetry = viewModel::retryMdundoTracks,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onOpenNowPlaying = { showNowPlaying = true },
            onOpenYouTube = openYouTube,
        )
    } else if (showMusicBrainz) {
        BackHandler { showMusicBrainz = false }
        MusicBrainzScreen(
            state = musicBrainzState,
            query = musicBrainzQuery,
            downloadedIds = downloadedOnlineIds,
            downloadProgress = onlineDownloadProgress,
            playerState = playerState,
            onBack = { showMusicBrainz = false },
            onQueryChange = viewModel::setMusicBrainzQuery,
            onTrackClick = viewModel::playOnlineTrack,
            onTogglePlayPause = viewModel::togglePlayPause,
            onDownload = viewModel::downloadOnlineTrack,
            onRetry = viewModel::retryMusicBrainzTracks,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onOpenNowPlaying = { showNowPlaying = true },
            onOpenYouTube = openYouTube,
            onOpenMdundo = openMdundo,
        )
    } else {
        BackHandler(enabled = selectedTab != MainTab.LIBRARY) {
            selectedTabName = MainTab.LIBRARY.name
        }
        when (selectedTab) {
            MainTab.PLAYLISTS -> PlaylistsScreen(
                playlists = playlists,
                playerState = playerState,
                onOpenPlaylist = { playlistId -> openPlaylistId = playlistId },
                onCreatePlaylist = { name ->
                    viewModel.createPlaylist(name)
                    Unit
                },
                onRenamePlaylist = viewModel::renamePlaylist,
                onDeletePlaylist = viewModel::deletePlaylist,
                onPlayPlaylist = { playlistId -> viewModel.playPlaylist(playlistId) },
                onTogglePlayPause = viewModel::togglePlayPause,
                onPrevious = viewModel::skipPrevious,
                onNext = viewModel::skipNext,
                onOpenNowPlaying = { showNowPlaying = true },
                onSelectTab = selectTab,
            )
            MainTab.SEARCH -> OnlineScreen(
                state = selectedOnlineState,
                source = onlineSource,
                query = onlineQuery,
                downloadedIds = downloadedOnlineIds,
                downloadProgress = onlineDownloadProgress,
                playerState = playerState,
                hasMoreOnline = onlineHasMore,
                isLoadingMoreOnline = isLoadingMoreOnline,
                onSourceChange = viewModel::setOnlineSource,
                onQueryChange = viewModel::setOnlineQuery,
                onSubmitSearch = viewModel::submitOnlineSearch,
                onTrackClick = viewModel::playOnlineTrack,
                onTogglePlayPause = viewModel::togglePlayPause,
                onDownload = viewModel::downloadOnlineTrack,
                onRetry = viewModel::retryOnlineTracks,
                onLoadMoreOnline = viewModel::loadMoreOnlineTracks,
                onPrevious = viewModel::skipPrevious,
                onNext = viewModel::skipNext,
                onOpenNowPlaying = { showNowPlaying = true },
                onOpenYouTube = openYouTube,
                onOpenMusicBrainz = openMusicBrainz,
                onOpenMdundo = openMdundo,
                onSelectTab = selectTab,
            )
            MainTab.DOWNLOADS -> DownloadsScreen(
                tracks = downloadedOnlineTracks,
                playerState = playerState,
                syncStatusMessage = syncStatusMessage,
                onTrackClick = viewModel::playDownloadedTrack,
                onTogglePlayPause = viewModel::togglePlayPause,
                onOpenOnline = { openInternetSearch(null) },
                onPrevious = viewModel::skipPrevious,
                onNext = viewModel::skipNext,
                onOpenNowPlaying = { showNowPlaying = true },
                onSelectTab = selectTab,
            )
            MainTab.LIBRARY -> LibraryScreen(
                songs = songs,
                query = query,
                sortMode = sortMode,
                libraryFilter = libraryFilter,
                favoriteIds = favoriteIds,
                playlists = playlists,
                themeMode = themeMode,
                dynamicColor = dynamicColor,
                isLoading = isLoading,
                errorMessage = errorMessage,
                playerState = playerState,
                webSearchState = webSearchState,
                downloadedOnlineIds = downloadedOnlineIds,
                onlineDownloadProgress = onlineDownloadProgress,
                downloadsCount = downloadedOnlineTracks.size,
                syncStatusMessage = syncStatusMessage,
                onOpenAccount = {
                    authViewModel.openAccount()
                    showAccount = true
                },
                onOpenOnline = { openInternetSearch(query) },
                onQueryChange = viewModel::setQuery,
                onOnlineTrackClick = viewModel::playOnlineTrack,
                onDownloadOnlineTrack = viewModel::downloadOnlineTrack,
                onRetryWebSearch = viewModel::retryWebSearch,
                onSortModeChange = viewModel::setSortMode,
                onFilterChange = viewModel::setLibraryFilter,
                onThemeModeChange = viewModel::setThemeMode,
                onDynamicColorChange = viewModel::setDynamicColor,
                onSongClick = viewModel::playSong,
                onPlayAllShuffled = viewModel::playAllShuffled,
                onToggleFavorite = viewModel::toggleFavorite,
                onPlayNext = viewModel::playNext,
                onAddToQueue = viewModel::addToQueue,
                onAddToPlaylist = viewModel::addSongToPlaylist,
                onCreatePlaylistWithSong = { name, songId ->
                    viewModel.createPlaylist(name, songId)
                    Unit
                },
                onAddFolder = { folderPickerLauncher.launch(Unit) },
                onRenameSong = viewModel::renameSong,
                onOpenPlaylists = { selectTab(MainTab.PLAYLISTS) },
                onRetry = viewModel::loadSongs,
                onTogglePlayPause = viewModel::togglePlayPause,
                onPrevious = viewModel::skipPrevious,
                onNext = viewModel::skipNext,
                onOpenNowPlaying = { showNowPlaying = true },
                onSelectTab = selectTab,
            )
        }
    }
}

private val OpenFolderContract = object : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    context.startActivity(intent)
}
