@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daniel.danielsmusic.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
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
 * Full-screen Mdundo search page. Search results are parsed from Mdundo's public mobile
 * search page and played directly through the app's existing player.
 */
@Composable
fun MdundoScreen(
    state: OnlineUiState,
    query: String,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onRetry: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenYouTube: (String, Boolean) -> Unit,
    onOpenAudiomack: (String) -> Unit,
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
                        .padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            onClick = onBack,
                        )

                        Spacer(Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mdundo",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onBackground,
                            )
                            Text(
                                text = "Search and stream songs inside Daniels Music",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        GlassIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "Refresh Mdundo songs",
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
                                text = "Search Mdundo by artist or song",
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
                                        contentDescription = "Search",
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
                }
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
                OnlineContent(
                    state = state,
                    source = OnlineSource.MDUNDO,
                    query = query,
                    downloadedIds = downloadedIds,
                    downloadProgress = downloadProgress,
                    currentSongId = playerState.currentSongId,
                    isPlaying = playerState.isPlaying,
                    isBuffering = playerState.isBuffering,
                    hasMore = false,
                    isLoadingMore = false,
                    onTrackClick = onTrackClick,
                    onTogglePlayPause = onTogglePlayPause,
                    onDownload = onDownload,
                    onRetry = onRetry,
                    onClearSearch = { onQueryChange("") },
                    onLoadMore = {},
                    onOpenYouTube = onOpenYouTube,
                    onOpenMdundo = { submitSearch() },
                    onOpenAudiomack = onOpenAudiomack,
                )
            }
        }
    }
}
