package com.daniel.danielsmusic.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.daniel.danielsmusic.data.OnlineSource
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.OnlineUiState
import com.daniel.danielsmusic.data.onlineSongId

@Composable
internal fun OnlineContent(
    state: OnlineUiState,
    source: OnlineSource,
    query: String,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    currentSongId: Long?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onRetry: () -> Unit,
    onClearSearch: () -> Unit,
    onOpenYouTube: (String, Boolean) -> Unit,
    onOpenMdundo: (String) -> Unit,
) {
    val context = LocalContext.current
    when {
        state.clientIdMissing -> OnlineMessageState(
            icon = Icons.Rounded.MusicOff,
            title = "Jamendo unavailable",
            message = "This build doesn't include a Jamendo client ID. You can still use Audius in Stream Online, or set JAMENDO_CLIENT_ID when building.",
            colors = BrandColors.Sunset,
        )
        state.isLoading -> OnlineLoadingState()
        state.errorMessage != null -> OnlineMessageState(
            icon = Icons.Rounded.MusicOff,
            title = "Couldn't load online tracks",
            message = state.errorMessage,
            actionLabel = "Try again",
            onAction = onRetry,
            colors = BrandColors.Sunset,
        )
        state.tracks.isEmpty() && query.isNotBlank() -> OnlineMessageState(
            icon = Icons.Rounded.Search,
            title = "No matching tracks",
            message = when (source) {
                OnlineSource.JAMENDO ->
                    "Jamendo only hosts independent and Creative Commons music, so mainstream songs may not be available here. Try Audius, YouTube, or Mdundo below."
                OnlineSource.AUDIUS ->
                    "No matching Audius tracks. Audius features independent artists, remixes, and artist-uploaded music. Try another search, YouTube, or Mdundo below."
            },
            actionLabel = "Clear search",
            onAction = onClearSearch,
            extraContent = {
                OnlineYouTubeLinks(
                    query = query,
                    onOpenYouTube = onOpenYouTube,
                    onOpenMdundo = onOpenMdundo,
                )
            },
            colors = BrandColors.Lagoon,
        )
        state.tracks.isEmpty() -> OnlineMessageState(
            icon = Icons.Rounded.Search,
            title = "No online tracks",
            message = "Nothing was found right now. Please try again in a moment.",
            actionLabel = "Refresh",
            onAction = onRetry,
            colors = BrandColors.Lagoon,
        )
        else -> OnlineTrackList(
            state = state,
            source = source,
            query = query,
            downloadedIds = downloadedIds,
            downloadProgress = downloadProgress,
            currentSongId = currentSongId,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            onTrackClick = onTrackClick,
            onTogglePlayPause = onTogglePlayPause,
            onDownload = onDownload,
            onLicenseClick = { url -> openExternalUrl(context, url) },
            onOpenYouTube = onOpenYouTube,
            onOpenMdundo = onOpenMdundo,
        )
    }
}

@Composable
private fun OnlineTrackList(
    state: OnlineUiState,
    source: OnlineSource,
    query: String,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    currentSongId: Long?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onLicenseClick: (String) -> Unit,
    onOpenYouTube: (String, Boolean) -> Unit,
    onOpenMdundo: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "online-section") {
            SectionLabel(
                title = if (query.isBlank()) "Popular on ${source.label}" else "Search results",
                modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                trailing = {
                    Text(
                        text = "${state.tracks.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }

        if (query.isNotBlank()) {
            item(key = "online-youtube-links") {
                OnlineYouTubeLinks(
                    query = query,
                    onOpenYouTube = onOpenYouTube,
                    onOpenMdundo = onOpenMdundo,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                )
            }
        }

        items(items = state.tracks, key = { track -> track.id }) { track ->
            OnlineTrackRow(
                track = track,
                isCurrent = onlineSongId(track.id) == currentSongId,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                isDownloaded = track.id in downloadedIds,
                canDownload = !track.downloadUrl.isNullOrBlank(),
                downloadProgress = downloadProgress[track.id],
                onClick = { onTrackClick(track) },
                onTogglePlayPause = onTogglePlayPause,
                onDownload = { onDownload(track) },
                onLicenseClick = onLicenseClick,
            )
        }
    }
}

@Composable
private fun OnlineTrackRow(
    track: OnlineTrack,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isDownloaded: Boolean,
    canDownload: Boolean,
    downloadProgress: Float?,
    onClick: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: () -> Unit,
    onLicenseClick: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val licenseUrl = track.licenseCcurl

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
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(
                artworkUri = track.imageUrl?.let(Uri::parse),
                modifier = Modifier.size(54.dp),
                cornerRadius = 16.dp,
            )

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isCurrent) scheme.primary else scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track.artistName,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = track.licenseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (licenseUrl != null) scheme.primary else scheme.onSurfaceVariant,
                    textDecoration = if (licenseUrl != null) TextDecoration.Underline else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (licenseUrl != null) {
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { onLicenseClick(licenseUrl) }
                            .padding(horizontal = 2.dp)
                    } else {
                        Modifier
                    },
                )
            }

            Spacer(Modifier.width(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (isCurrent && isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = BrandColors.Magenta,
                            strokeWidth = 2.dp,
                        )
                    } else if (isCurrent && isPlaying) {
                        PlayingBars(color = BrandColors.Magenta)
                    } else {
                        Text(
                            text = formatDuration(track.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    DownloadControl(
                        isDownloaded = isDownloaded,
                        canDownload = canDownload,
                        progress = downloadProgress,
                        onDownload = onDownload,
                    )
                }

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(brandBrush())
                        .clickable(onClick = if (isCurrent) onTogglePlayPause else onClick),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isCurrent && isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = if (isCurrent && isPlaying) {
                                Icons.Rounded.Pause
                            } else {
                                Icons.Rounded.PlayArrow
                            },
                            contentDescription = if (isCurrent && isPlaying) {
                                "Pause ${track.name}"
                            } else {
                                "Stream ${track.name}"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadControl(
    isDownloaded: Boolean,
    canDownload: Boolean,
    progress: Float?,
    onDownload: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    when {
        isDownloaded -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Downloaded",
                    tint = BrandColors.Teal,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "Downloaded",
                    style = MaterialTheme.typography.labelSmall,
                    color = BrandColors.Teal,
                )
            }
        }
        progress != null -> {
            val clamped = progress.coerceIn(0f, 1f)
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${(clamped * 100f).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .width(48.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(scheme.surfaceVariant),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clamped)
                            .height(4.dp)
                            .background(BrandColors.Magenta),
                    )
                }
            }
        }
        canDownload -> {
            GlassIconButton(
                icon = Icons.Rounded.Download,
                contentDescription = "Download track",
                onClick = onDownload,
                size = 34.dp,
                tint = scheme.onSurfaceVariant,
            )
        }
        else -> Unit
    }
}

@Composable
private fun OnlineLoadingState() {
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
            text = "Loading online tracks...",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OnlineYouTubeLinks(
    query: String,
    onOpenYouTube: (String, Boolean) -> Unit,
    onOpenMdundo: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Not finding it here? Search inside the app on",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillChip(
                label = "YouTube",
                selected = false,
                icon = Icons.Rounded.Public,
                onClick = { onOpenYouTube(trimmedQuery, false) },
                modifier = Modifier.weight(1f),
            )
            PillChip(
                label = "YouTube Music",
                selected = false,
                icon = Icons.Rounded.Public,
                onClick = { onOpenYouTube(trimmedQuery, true) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        PillChip(
            label = "Mdundo",
            selected = false,
            icon = Icons.Rounded.LibraryMusic,
            onClick = { onOpenMdundo(trimmedQuery) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OnlineMessageState(
    icon: ImageVector,
    title: String,
    message: String,
    colors: List<Color>,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    extraContent: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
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
        if (extraContent != null) {
            Spacer(Modifier.height(20.dp))
            extraContent()
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(24.dp))
            GradientButton(text = actionLabel, onClick = onAction)
        }
    }
}
