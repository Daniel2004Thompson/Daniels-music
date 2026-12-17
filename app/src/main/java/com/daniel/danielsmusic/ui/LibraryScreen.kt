@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daniel.danielsmusic.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daniel.danielsmusic.data.LibraryFilter
import com.daniel.danielsmusic.data.OnlineSource
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.OnlineUiState
import com.daniel.danielsmusic.data.Playlist
import com.daniel.danielsmusic.data.Song
import com.daniel.danielsmusic.data.SortMode
import com.daniel.danielsmusic.data.ThemeMode
import com.daniel.danielsmusic.data.canDownload
import com.daniel.danielsmusic.data.onlineSongId
import com.daniel.danielsmusic.player.PlayerUiState

@Composable
fun LibraryScreen(
    songs: List<Song>,
    query: String,
    sortMode: SortMode,
    libraryFilter: LibraryFilter,
    favoriteIds: Set<Long>,
    playlists: List<Playlist>,
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    isLoading: Boolean,
    errorMessage: String?,
    playerState: PlayerUiState,
    onlineState: OnlineUiState,
    webSearchState: OnlineUiState,
    onlineSource: OnlineSource,
    onlineQuery: String,
    downloadedOnlineIds: Set<String>,
    onlineDownloadProgress: Map<String, Float>,
    onlineHasMore: Boolean,
    isLoadingMoreOnline: Boolean,
    downloadsCount: Int,
    onOpenOnline: () -> Unit,
    onOpenMusicBrainz: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenYouTube: (String, Boolean) -> Unit,
    onOpenMdundo: (String) -> Unit,
    onOpenAudiomack: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onOnlineQueryChange: (String) -> Unit,
    onOnlineTrackClick: (OnlineTrack) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onRetryOnline: () -> Unit,
    onRetryWebSearch: () -> Unit,
    onLoadMoreOnline: () -> Unit,
    onSortModeChange: (SortMode) -> Unit,
    onFilterChange: (LibraryFilter) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onSongClick: (Song) -> Unit,
    onPlayAllShuffled: () -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onAddToPlaylist: (Long, Long) -> Unit,
    onCreatePlaylistWithSong: (String, Long) -> Unit,
    onAddFolder: () -> Unit,
    onRenameSong: (Song, String) -> Unit,
    onOpenPlaylists: () -> Unit,
    onRetry: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
) {
    val context = LocalContext.current
    var addToPlaylistSong by remember { mutableStateOf<Song?>(null) }
    var renameSongTarget by remember { mutableStateOf<Song?>(null) }
    val isOnline = libraryFilter == LibraryFilter.ONLINE
    val activeQuery = if (isOnline) onlineQuery else query
    val onActiveQueryChange: (String) -> Unit = if (isOnline) {
        onOnlineQueryChange
    } else {
        onQueryChange
    }

    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                LibraryHeader(
                    songCount = when {
                        isOnline -> onlineState.tracks.size
                        query.isNotBlank() -> songs.size + webSearchState.tracks.size
                        else -> songs.size
                    },
                    query = activeQuery,
                    sortMode = sortMode,
                    libraryFilter = libraryFilter,
                    themeMode = themeMode,
                    dynamicColor = dynamicColor,
                    onQueryChange = onActiveQueryChange,
                    onSortModeChange = onSortModeChange,
                    onFilterChange = onFilterChange,
                    onThemeModeChange = onThemeModeChange,
                    onDynamicColorChange = onDynamicColorChange,
                    onAddFolder = onAddFolder,
                    onOpenPlaylists = onOpenPlaylists,
                    downloadsCount = downloadsCount,
                    onOpenOnline = onOpenOnline,
                    onOpenMusicBrainz = onOpenMusicBrainz,
                    onOpenDownloads = onOpenDownloads,
                )
            },
            bottomBar = {
                if (playerState.hasCurrentSong) {
                    MiniPlayer(
                        state = playerState,
                        onTogglePlayPause = onTogglePlayPause,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onOpenNowPlaying = onOpenNowPlaying,
                    )
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when {
                    isOnline -> OnlineContent(
                        state = onlineState,
                        source = onlineSource,
                        query = onlineQuery,
                        downloadedIds = downloadedOnlineIds,
                        downloadProgress = onlineDownloadProgress,
                        currentSongId = playerState.currentSongId,
                        isPlaying = playerState.isPlaying,
                        isBuffering = playerState.isBuffering,
                        hasMore = onlineHasMore,
                        isLoadingMore = isLoadingMoreOnline,
                        onTrackClick = onOnlineTrackClick,
                        onTogglePlayPause = onTogglePlayPause,
                        onDownload = onDownloadOnlineTrack,
                        onRetry = onRetryOnline,
                        onClearSearch = { onOnlineQueryChange("") },
                        onLoadMore = onLoadMoreOnline,
                        onOpenYouTube = onOpenYouTube,
                        onOpenMdundo = onOpenMdundo,
                        onOpenAudiomack = onOpenAudiomack,
                    )
                    query.isNotBlank() && libraryFilter != LibraryFilter.ONLINE ->
                        LibrarySearchResults(
                            localSongs = songs,
                            webState = webSearchState,
                            favoriteIds = favoriteIds,
                            currentSongId = playerState.currentSongId,
                            isPlaying = playerState.isPlaying,
                            isBuffering = playerState.isBuffering,
                            downloadedIds = downloadedOnlineIds,
                            downloadProgress = onlineDownloadProgress,
                            onSongClick = onSongClick,
                            onToggleFavorite = onToggleFavorite,
                            onPlayNext = onPlayNext,
                            onAddToQueue = onAddToQueue,
                            onAddToPlaylist = { song -> addToPlaylistSong = song },
                            onRename = { song -> renameSongTarget = song },
                            onShare = { song -> shareSong(context, song) },
                            onOnlineTrackClick = onOnlineTrackClick,
                            onTogglePlayPause = onTogglePlayPause,
                            onDownloadOnlineTrack = onDownloadOnlineTrack,
                            onRetryWeb = onRetryWebSearch,
                            onOpenOnline = onOpenOnline,
                        )
                    isLoading && songs.isEmpty() -> LoadingState()
                    errorMessage != null && songs.isEmpty() -> ErrorState(
                        message = errorMessage,
                        onRetry = onRetry,
                    )
                    query.isNotBlank() && songs.isEmpty() -> NoResultsState(
                        onClearSearch = { onQueryChange("") },
                    )
                    libraryFilter == LibraryFilter.FAVORITES && songs.isEmpty() ->
                        EmptyFavoritesState(onShowAll = { onFilterChange(LibraryFilter.ALL) })
                    songs.isEmpty() -> EmptyLibraryState(onRefresh = onRetry)
                    else -> SongList(
                        songs = songs,
                        favoriteIds = favoriteIds,
                        currentSongId = playerState.currentSongId,
                        isPlaying = playerState.isPlaying,
                        isFavoritesOnly = libraryFilter == LibraryFilter.FAVORITES,
                        onShuffleAll = onPlayAllShuffled,
                        onSongClick = onSongClick,
                        onToggleFavorite = onToggleFavorite,
                        onPlayNext = onPlayNext,
                        onAddToQueue = onAddToQueue,
                        onAddToPlaylist = { song -> addToPlaylistSong = song },
                        onRename = { song -> renameSongTarget = song },
                        onShare = { song -> shareSong(context, song) },
                    )
                }
            }
        }
    }

    addToPlaylistSong?.let { song ->
        AddToPlaylistDialog(
            songTitle = song.title,
            playlists = playlists,
            onDismiss = { addToPlaylistSong = null },
            onAddToPlaylist = { playlistId ->
                onAddToPlaylist(playlistId, song.id)
                addToPlaylistSong = null
            },
            onCreatePlaylist = { name ->
                onCreatePlaylistWithSong(name, song.id)
                addToPlaylistSong = null
            },
        )
    }

    renameSongTarget?.let { song ->
        RenameSongDialog(
            initialName = song.title,
            onDismiss = { renameSongTarget = null },
            onConfirm = { newName ->
                onRenameSong(song, newName)
                renameSongTarget = null
            },
        )
    }
}

@Composable
private fun LibraryHeader(
    songCount: Int,
    query: String,
    sortMode: SortMode,
    libraryFilter: LibraryFilter,
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onQueryChange: (String) -> Unit,
    onSortModeChange: (SortMode) -> Unit,
    onFilterChange: (LibraryFilter) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onAddFolder: () -> Unit,
    onOpenPlaylists: () -> Unit,
    downloadsCount: Int,
    onOpenOnline: () -> Unit,
    onOpenMusicBrainz: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var settingsMenuExpanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BrandMark(size = 44.dp)

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Daniels Music",
                    style = MaterialTheme.typography.headlineSmall,
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        libraryFilter == LibraryFilter.ONLINE && query.isNotBlank() ->
                            "$songCount ${if (songCount == 1) "result" else "results"}"
                        libraryFilter == LibraryFilter.ONLINE ->
                            "$songCount online ${if (songCount == 1) "track" else "tracks"}"
                        query.isNotBlank() ->
                            "$songCount ${if (songCount == 1) "result" else "results"}"
                        libraryFilter == LibraryFilter.FAVORITES ->
                            "$songCount ${if (songCount == 1) "favorite" else "favorites"}"
                        songCount == 1 -> "1 song on this device"
                        else -> "$songCount songs on this device"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }

            GlassIconButton(
                icon = Icons.Rounded.QueueMusic,
                contentDescription = "Playlists",
                onClick = onOpenPlaylists,
                size = 40.dp,
            )

            Spacer(Modifier.width(8.dp))

            Box {
                GlassIconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = "Appearance and settings",
                    onClick = { settingsMenuExpanded = true },
                    size = 40.dp,
                )
                DropdownMenu(
                    expanded = settingsMenuExpanded,
                    onDismissRequest = { settingsMenuExpanded = false },
                ) {
                    Text(
                        text = "THEME",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                        letterSpacing = 1.4.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    ThemeMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label) },
                            onClick = { onThemeModeChange(mode) },
                            trailingIcon = if (themeMode == mode) {
                                { Icon(Icons.Rounded.Check, contentDescription = null) }
                            } else {
                                null
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Dynamic color") },
                        onClick = { onDynamicColorChange(!dynamicColor) },
                        trailingIcon = {
                            Switch(
                                checked = dynamicColor,
                                onCheckedChange = null,
                            )
                        },
                    )
                    HorizontalDivider()
                    Text(
                        text = "LIBRARY",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                        letterSpacing = 1.4.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    DropdownMenuItem(
                        text = { Text("Add folder") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Folder, contentDescription = null)
                        },
                        onClick = {
                            settingsMenuExpanded = false
                            onAddFolder()
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(
                    text = if (libraryFilter == LibraryFilter.ONLINE) {
                        "Search Deezer tracks by name or artist"
                    } else {
                        "Search songs, artists, albums & the internet"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
                unfocusedContainerColor = scheme.surfaceContainerHigh.copy(alpha = 0.52f),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                cursorColor = BrandColors.Magenta,
                focusedLeadingIconColor = scheme.onSurfaceVariant,
                unfocusedLeadingIconColor = scheme.onSurfaceVariant,
                focusedTrailingIconColor = scheme.onSurfaceVariant,
                unfocusedTrailingIconColor = scheme.onSurfaceVariant,
                focusedPlaceholderColor = scheme.onSurfaceVariant.copy(alpha = 0.9f),
                unfocusedPlaceholderColor = scheme.onSurfaceVariant.copy(alpha = 0.9f),
                focusedTextColor = scheme.onSurface,
                unfocusedTextColor = scheme.onSurface,
            ),
        )

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Filter chips scroll horizontally when space is tight, while the
            // sort chip stays pinned and fully visible at the trailing edge.
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibraryFilter.entries.forEach { filter ->
                    PillChip(
                        label = filter.label,
                        selected = libraryFilter == filter,
                        onClick = { onFilterChange(filter) },
                        icon = when (filter) {
                            LibraryFilter.ALL -> Icons.Rounded.LibraryMusic
                            LibraryFilter.FAVORITES -> Icons.Rounded.Favorite
                            LibraryFilter.ONLINE -> Icons.Rounded.Public
                        },
                    )
                }
                Spacer(Modifier.width(2.dp))
            }

            if (libraryFilter != LibraryFilter.ONLINE) {
                Spacer(Modifier.width(8.dp))

                Box {
                    PillChip(
                        label = sortMode.label,
                        selected = false,
                        onClick = { sortMenuExpanded = true },
                        icon = Icons.Rounded.Sort,
                    )
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        Text(
                            text = "SORT BY",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.primary,
                            letterSpacing = 1.4.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        SortMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label) },
                                onClick = {
                                    onSortModeChange(mode)
                                    sortMenuExpanded = false
                                },
                                trailingIcon = if (sortMode == mode) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickActionCard(
                title = "Stream Online",
                subtitle = if (libraryFilter == LibraryFilter.ONLINE) {
                    "Popular & search"
                } else {
                    "Search & download"
                },
                icon = Icons.Rounded.Public,
                colors = BrandColors.Button,
                onClick = onOpenOnline,
                modifier = Modifier.width(154.dp),
            )
            QuickActionCard(
                title = "Downloads",
                subtitle = when (downloadsCount) {
                    0 -> "Saved offline"
                    1 -> "1 track saved"
                    else -> "$downloadsCount tracks saved"
                },
                icon = Icons.Rounded.Download,
                colors = BrandColors.Lagoon,
                onClick = onOpenDownloads,
                modifier = Modifier.width(154.dp),
            )
            QuickActionCard(
                title = "MusicBrainz",
                subtitle = "Search recordings",
                icon = Icons.Rounded.Public,
                colors = BrandColors.Sunset,
                onClick = onOpenMusicBrainz,
                modifier = Modifier.width(154.dp),
            )
        }
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    colors: List<Color>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BrandCard(
        modifier = modifier.height(72.dp),
        shape = RoundedCornerShape(20.dp),
        colors = colors,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LibrarySearchResults(
    localSongs: List<Song>,
    webState: OnlineUiState,
    favoriteIds: Set<Long>,
    currentSongId: Long?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    onSongClick: (Song) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRename: (Song) -> Unit,
    onShare: (Song) -> Unit,
    onOnlineTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onRetryWeb: () -> Unit,
    onOpenOnline: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "search-web-header") {
            SectionLabel(
                title = "From the internet",
                modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                trailing = {
                    if (!webState.isLoading && webState.tracks.isNotEmpty()) {
                        Text(
                            text = "${webState.tracks.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                },
            )
        }

        when {
            webState.isLoading -> {
                item(key = "search-web-loading") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = BrandColors.Magenta,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Searching the internet...",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
            webState.errorMessage != null -> {
                item(key = "search-web-error") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = webState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRetryWeb) {
                            Text("Retry")
                        }
                    }
                }
            }
            webState.tracks.isEmpty() -> {
                item(key = "search-web-empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "No online matches found. Try Stream Online for more sources.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        PillChip(
                            label = "Stream Online",
                            selected = false,
                            icon = Icons.Rounded.Public,
                            onClick = onOpenOnline,
                        )
                    }
                }
            }
            else -> {
                items(items = webState.tracks, key = { track -> "web-${track.id}" }) { track ->
                    OnlineTrackRow(
                        track = track,
                        isCurrent = onlineSongId(track.id) == currentSongId,
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        isDownloaded = track.id in downloadedIds,
                        canDownload = track.canDownload,
                        downloadProgress = downloadProgress[track.id],
                        onClick = { onOnlineTrackClick(track) },
                        onTogglePlayPause = onTogglePlayPause,
                        onDownload = { onDownloadOnlineTrack(track) },
                        onLicenseClick = { url -> openExternalUrl(context, url) },
                    )
                }
            }
        }

        item(key = "search-local-header") {
            SectionLabel(
                title = "On this device",
                modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp),
                trailing = {
                    Text(
                        text = "${localSongs.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                },
            )
        }

        if (localSongs.isEmpty()) {
            item(key = "search-local-empty") {
                Text(
                    text = "No local matches.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
        } else {
            items(items = localSongs, key = { song -> "local-${song.id}" }) { song ->
                SongRow(
                    song = song,
                    isCurrent = song.id == currentSongId,
                    isPlaying = isPlaying,
                    isFavorite = song.id in favoriteIds,
                    onClick = { onSongClick(song) },
                    onToggleFavorite = { onToggleFavorite(song.id) },
                    onPlayNext = { onPlayNext(song) },
                    onAddToQueue = { onAddToQueue(song) },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onRename = { onRename(song) },
                    onShare = { onShare(song) },
                )
            }
        }
    }
}

@Composable
private fun SongList(
    songs: List<Song>,
    favoriteIds: Set<Long>,
    currentSongId: Long?,
    isPlaying: Boolean,
    isFavoritesOnly: Boolean,
    onShuffleAll: () -> Unit,
    onSongClick: (Song) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRename: (Song) -> Unit,
    onShare: (Song) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "hero") {
            LibraryHero(songCount = songs.size, onShuffleAll = onShuffleAll)
        }

        item(key = "section") {
            SectionLabel(
                title = if (isFavoritesOnly) "Your favorites" else "All songs",
                modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                trailing = {
                    Text(
                        text = "${songs.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }

        items(items = songs, key = { song -> song.id }) { song ->
            SongRow(
                song = song,
                isCurrent = song.id == currentSongId,
                isPlaying = isPlaying,
                isFavorite = song.id in favoriteIds,
                onClick = { onSongClick(song) },
                onToggleFavorite = { onToggleFavorite(song.id) },
                onPlayNext = { onPlayNext(song) },
                onAddToQueue = { onAddToQueue(song) },
                onAddToPlaylist = { onAddToPlaylist(song) },
                onRename = { onRename(song) },
                onShare = { onShare(song) },
            )
        }
    }
}

@Composable
private fun LibraryHero(
    songCount: Int,
    onShuffleAll: () -> Unit,
) {
    BrandCard(
        modifier = Modifier
            .fillMaxWidth()
            .height(136.dp),
        shape = RoundedCornerShape(28.dp),
        colors = BrandColors.Button,
        onClick = onShuffleAll,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 40.dp, y = (-52).dp)
                .size(160.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f)),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-30).dp, y = 46.dp)
                .size(96.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f)),
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Overline("Shuffle all")
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (songCount == 1) "Play your song" else "Play $songCount songs",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "A fresh mix, every time",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.82f),
                )
            }

            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle all",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

@Composable
private fun SongRow(
    song: Song,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (isCurrent) {
                    Modifier.background(
                        Brush.linearGradient(
                            listOf(
                                scheme.primary.copy(alpha = 0.28f),
                                BrandColors.Magenta.copy(alpha = 0.16f),
                            ),
                        ),
                    )
                } else {
                    Modifier.background(scheme.surfaceContainer.copy(alpha = 0.55f))
                },
            )
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(
                artworkUri = song.uri,
                modifier = Modifier.size(54.dp),
                cornerRadius = 16.dp,
            )

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isCurrent) scheme.primary else scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${song.artist} • ${song.album}",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(6.dp))

            if (isCurrent && isPlaying) {
                PlayingBars(
                    color = BrandColors.Magenta,
                    modifier = Modifier.padding(end = 6.dp),
                )
            } else {
                Text(
                    text = formatDuration(song.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isFavorite) {
                        Icons.Rounded.Favorite
                    } else {
                        Icons.Rounded.FavoriteBorder
                    },
                    contentDescription = if (isFavorite) "Remove favorite" else "Add favorite",
                    tint = if (isFavorite) BrandColors.Magenta else scheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.size(19.dp),
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Song options",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Play next") },
                        leadingIcon = {
                            Icon(Icons.Rounded.PlaylistPlay, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onPlayNext()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Add to queue") },
                        leadingIcon = {
                            Icon(Icons.Rounded.PlaylistAdd, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onAddToQueue()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Add to playlist") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onAddToPlaylist()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Edit, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(if (isFavorite) "Remove favorite" else "Add to favorites")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isFavorite) {
                                    Icons.Rounded.Favorite
                                } else {
                                    Icons.Rounded.FavoriteBorder
                                },
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleFavorite()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Share, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingState() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            color = BrandColors.Magenta,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "Loading your music...",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyArt(
            icon = Icons.Rounded.MusicOff,
            colors = BrandColors.Sunset,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        GradientButton(text = "Try again", onClick = onRetry)
    }
}

@Composable
private fun EmptyLibraryState(onRefresh: () -> Unit) {
    EmptyState(
        icon = Icons.Rounded.LibraryMusic,
        title = "No songs yet",
        message = "Add some music to your phone, then tap Refresh to look again.",
        actionLabel = "Refresh",
        onAction = onRefresh,
    )
}

@Composable
private fun EmptyFavoritesState(onShowAll: () -> Unit) {
    EmptyState(
        icon = Icons.Rounded.FavoriteBorder,
        title = "No favorites yet",
        message = "Tap the heart on any song to keep it here for quick access.",
        actionLabel = "Browse all songs",
        onAction = onShowAll,
        colors = BrandColors.Sunset,
    )
}

@Composable
private fun NoResultsState(onClearSearch: () -> Unit) {
    EmptyState(
        icon = Icons.Rounded.Search,
        title = "No matches",
        message = "Try a different song title, artist, or album.",
        actionLabel = "Clear search",
        onAction = onClearSearch,
        colors = BrandColors.Lagoon,
    )
}

@Composable
private fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    colors: List<Color> = BrandColors.Button,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyArt(icon = icon, colors = colors)
        Spacer(Modifier.height(22.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        GradientButton(text = actionLabel, onClick = onAction)
    }
}

@Composable
private fun EmptyArt(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    colors: List<Color>,
) {
    Box(
        modifier = Modifier
            .size(104.dp)
            .clip(RoundedCornerShape(34.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        colors.first().copy(alpha = 0.28f),
                        colors.last().copy(alpha = 0.16f),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(colors)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
private fun AddToPlaylistDialog(
    songTitle: String,
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onAddToPlaylist: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit,
) {
    var newPlaylistName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Add to playlist") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "Choose a playlist for \"$songTitle\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (playlists.isEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "You don't have any playlists yet. Create one below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    playlists.forEach { playlist ->
                        TextButton(
                            onClick = { onAddToPlaylist(playlist.id) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.Start,
                            ) {
                                Text(
                                    text = playlist.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${playlist.songIds.size} " +
                                        if (playlist.songIds.size == 1) "song" else "songs",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("New playlist name") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                GradientButton(
                    text = "Create playlist & add",
                    onClick = { onCreatePlaylist(newPlaylistName) },
                    enabled = newPlaylistName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}

@Composable
private fun RenameSongDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Rename song") },
        text = {
            Column {
                Text(
                    text = "Only the name shown in the app changes. Your audio file stays untouched.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("Song name") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun shareSong(context: Context, song: Song) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "audio/*"
        putExtra(Intent.EXTRA_STREAM, song.uri)
        putExtra(Intent.EXTRA_TEXT, "${song.title} • ${song.artist}")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        val chooser = Intent.createChooser(shareIntent, "Share song").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }
}
