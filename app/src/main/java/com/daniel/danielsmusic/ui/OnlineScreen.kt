@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daniel.danielsmusic.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.daniel.danielsmusic.data.OnlineSource
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.OnlineUiState
import com.daniel.danielsmusic.player.PlayerUiState

/**
 * Full-screen internet search page for online music sites. Search results can be streamed
 * and downloaded into the local Music library.
 */
@Composable
fun OnlineScreen(
    state: OnlineUiState,
    source: OnlineSource,
    query: String,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    playerState: PlayerUiState,
    hasMoreOnline: Boolean,
    isLoadingMoreOnline: Boolean,
    onSourceChange: (OnlineSource) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onRetry: () -> Unit,
    onLoadMoreOnline: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenYouTube: (String, Boolean) -> Unit,
    onOpenMusicBrainz: (String) -> Unit,
    onOpenMdundo: (String) -> Unit,
    onSelectTab: (MainTab) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val submitSearch: () -> Unit = {
        focusManager.clearFocus()
        onSubmitSearch()
    }

    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Internet Search",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Search songs and download from online sites, or open MusicBrainz, YouTube and Mdundo",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        GlassIconButton(
                            icon = Icons.Rounded.PlayCircle,
                            contentDescription = "Search YouTube in app",
                            onClick = { onOpenYouTube(query, false) },
                        )

                        Spacer(Modifier.width(6.dp))

                        GlassIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "Refresh Internet Search",
                            onClick = onRetry,
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    TextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = "Search songs by name or artist",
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
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { onQueryChange("") }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear search",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                IconButton(onClick = submitSearch) {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = "Search the internet",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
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

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OnlineSource.entries
                            .filter { onlineSource -> onlineSource == OnlineSource.DEEZER }
                            .forEach { onlineSource ->
                                PillChip(
                                    label = onlineSource.label,
                                    selected = onlineSource == source,
                                    icon = Icons.Rounded.Public,
                                    onClick = { onSourceChange(onlineSource) },
                                )
                            }
                        PillChip(
                            label = "MusicBrainz",
                            selected = false,
                            icon = Icons.Rounded.Public,
                            onClick = { onOpenMusicBrainz(query) },
                        )
                        PillChip(
                            label = "YouTube",
                            selected = false,
                            icon = Icons.Rounded.PlayCircle,
                            onClick = { onOpenYouTube(query, false) },
                        )
                        PillChip(
                            label = "YouTube Music",
                            selected = false,
                            icon = Icons.Rounded.PlayCircle,
                            onClick = { onOpenYouTube(query, true) },
                        )
                        PillChip(
                            label = "Mdundo",
                            selected = false,
                            icon = Icons.Rounded.LibraryMusic,
                            onClick = { onOpenMdundo(query) },
                        )
                    }
                }
            },
            bottomBar = {
                MainBottomArea(
                    selectedTab = MainTab.SEARCH,
                    playerState = playerState,
                    onSelectTab = onSelectTab,
                    onTogglePlayPause = onTogglePlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onOpenNowPlaying = onOpenNowPlaying,
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                OnlineContent(
                    state = state,
                    source = source,
                    query = query,
                    downloadedIds = downloadedIds,
                    downloadProgress = downloadProgress,
                    currentSongId = playerState.currentSongId,
                    isPlaying = playerState.isPlaying,
                    isBuffering = playerState.isBuffering,
                    hasMore = hasMoreOnline,
                    isLoadingMore = isLoadingMoreOnline,
                    onTrackClick = onTrackClick,
                    onTogglePlayPause = onTogglePlayPause,
                    onDownload = onDownload,
                    onRetry = onRetry,
                    onClearSearch = { onQueryChange("") },
                    onLoadMore = onLoadMoreOnline,
                    onOpenYouTube = onOpenYouTube,
                    onOpenMdundo = onOpenMdundo,
                )
            }
        }
    }
}
