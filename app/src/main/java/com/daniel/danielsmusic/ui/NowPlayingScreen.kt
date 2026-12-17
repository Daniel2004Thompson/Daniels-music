@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daniel.danielsmusic.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.daniel.danielsmusic.player.PlayerUiState

@Composable
fun NowPlayingScreen(
    state: PlayerUiState,
    isFavorite: Boolean,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
) {
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1f else 0.94f,
        label = "artworkScale",
    )
    val background = MaterialTheme.colorScheme.background
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background),
    ) {
        if (state.artworkUri != null) {
            AlbumArt(
                artworkUri = state.artworkUri,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(72.dp),
                cornerRadius = 0.dp,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            background.copy(alpha = 0.58f),
                            background.copy(alpha = 0.90f),
                            background,
                        ),
                    ),
                )
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                BrandColors.Violet.copy(alpha = 0.22f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.18f),
                            radius = size.width * 0.95f,
                        ),
                        radius = size.width * 0.95f,
                        center = Offset(size.width * 0.5f, size.height * 0.18f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                BrandColors.Magenta.copy(alpha = 0.12f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.9f, size.height * 0.72f),
                            radius = size.width * 0.8f,
                        ),
                        radius = size.width * 0.8f,
                        center = Offset(size.width * 0.9f, size.height * 0.72f),
                    )
                },
        )

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                    )

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "NOW PLAYING",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onSurfaceVariant,
                            letterSpacing = 1.8.sp,
                        )
                    }

                    GlassIconButton(
                        icon = if (isFavorite) {
                            Icons.Rounded.Favorite
                        } else {
                            Icons.Rounded.FavoriteBorder
                        },
                        contentDescription = if (isFavorite) {
                            "Remove favorite"
                        } else {
                            "Add favorite"
                        },
                        onClick = onToggleFavorite,
                        tint = if (isFavorite) BrandColors.Magenta else scheme.onSurface,
                        containerColor = if (isFavorite) {
                            BrandColors.Magenta.copy(alpha = 0.18f)
                        } else {
                            scheme.surfaceContainerHigh.copy(alpha = 0.6f)
                        },
                    )

                    Spacer(Modifier.width(8.dp))

                    GlassIconButton(
                        icon = Icons.Rounded.QueueMusic,
                        contentDescription = "Open queue",
                        onClick = onOpenQueue,
                    )
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        }
                        .shadow(
                            elevation = 30.dp,
                            shape = RoundedCornerShape(36.dp),
                            ambientColor = BrandColors.Violet.copy(alpha = 0.55f),
                            spotColor = BrandColors.Magenta.copy(alpha = 0.55f),
                        )
                        .clip(RoundedCornerShape(36.dp))
                        .background(Brush.linearGradient(BrandColors.Aurora))
                        .pointerInput(state.currentSongId, state.hasNext, state.hasPrevious) {
                            var dragTotal = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragTotal = 0f },
                                onDragEnd = {
                                    if (dragTotal < -120.dp.toPx() && state.hasNext) {
                                        onNext()
                                    } else if (dragTotal > 120.dp.toPx() && state.hasPrevious) {
                                        onPrevious()
                                    }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    dragTotal += dragAmount
                                },
                            )
                        }
                        .padding(3.dp),
                ) {
                    AlbumArt(
                        artworkUri = state.artworkUri,
                        modifier = Modifier.fillMaxSize(),
                        cornerRadius = 33.dp,
                    )
                }

                Spacer(Modifier.height(26.dp))

                Text(
                    text = state.title.ifBlank { "Nothing playing" },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onBackground,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    text = state.artist.ifBlank { "Unknown artist" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (state.album.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.6f))
                            .border(
                                width = 1.dp,
                                color = scheme.outlineVariant.copy(alpha = 0.4f),
                                shape = RoundedCornerShape(50),
                            )
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = state.album,
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (state.licenseName.isNotBlank()) {
                    val licenseUrl = state.licenseUrl
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (licenseUrl != null) {
                                    BrandColors.Magenta.copy(alpha = 0.14f)
                                } else {
                                    scheme.surfaceContainerHigh.copy(alpha = 0.6f)
                                },
                            )
                            .border(
                                width = 1.dp,
                                color = if (licenseUrl != null) {
                                    BrandColors.Magenta.copy(alpha = 0.35f)
                                } else {
                                    scheme.outlineVariant.copy(alpha = 0.4f)
                                },
                                shape = RoundedCornerShape(50),
                            )
                            .then(
                                if (licenseUrl != null) {
                                    Modifier.clickable {
                                        openExternalUrl(context, licenseUrl)
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = state.licenseName,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (licenseUrl != null) {
                                BrandColors.Magenta
                            } else {
                                scheme.onSurfaceVariant
                            },
                            textDecoration = if (licenseUrl != null) {
                                TextDecoration.Underline
                            } else {
                                null
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                SeekBar(
                    songId = state.currentSongId,
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    onSeek = onSeek,
                )

                Spacer(Modifier.height(12.dp))

                SkipSecondsControls(onSeekBy = onSeekBy)

                Spacer(Modifier.height(10.dp))

                PlayerControls(
                    state = state,
                    onTogglePlayPause = onTogglePlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                )

                Spacer(Modifier.height(16.dp))

                ExtraControls(
                    state = state,
                    onSetPlaybackSpeed = onSetPlaybackSpeed,
                    onSetSleepTimer = onSetSleepTimer,
                )

                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun SeekBar(
    songId: Long?,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    val duration = durationMs.coerceAtLeast(1L)
    var isSeeking by remember(songId) { mutableStateOf(false) }
    var seekValue by remember(songId) { mutableStateOf(0f) }

    val sliderValue = if (isSeeking) {
        seekValue
    } else {
        positionMs.coerceIn(0L, duration).toFloat()
    }
    val displayPositionMs = if (isSeeking) seekValue.toLong() else positionMs
    val scheme = MaterialTheme.colorScheme

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = sliderValue.coerceIn(0f, duration.toFloat()),
            onValueChange = { newValue ->
                isSeeking = true
                seekValue = newValue
            },
            onValueChangeFinished = {
                val target = seekValue.toLong().coerceIn(0L, duration)
                onSeek(target)
                isSeeking = false
            },
            valueRange = 0f..duration.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = BrandColors.Magenta,
                activeTrackColor = BrandColors.Violet,
                inactiveTrackColor = scheme.surfaceVariant.copy(alpha = 0.85f),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDuration(displayPositionMs),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = formatDuration(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SkipSecondsControls(onSeekBy: (Long) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkipSecondsRow(
            icon = Icons.Rounded.FastRewind,
            label = "Rewind",
            description = "Rewind",
            seconds = listOf(10, 20, 30),
            onSeek = { seconds -> onSeekBy(-seconds * 1000L) },
        )
        SkipSecondsRow(
            icon = Icons.Rounded.FastForward,
            label = "Forward",
            description = "Fast forward",
            seconds = listOf(10, 20, 30),
            onSeek = { seconds -> onSeekBy(seconds * 1000L) },
        )
    }
}

@Composable
private fun SkipSecondsRow(
    icon: ImageVector,
    label: String,
    description: String,
    seconds: List<Int>,
    onSeek: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.width(82.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        seconds.forEach { value ->
            val shape = RoundedCornerShape(50)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.6f))
                    .border(1.dp, scheme.outlineVariant.copy(alpha = 0.35f), shape)
                    .semantics { contentDescription = "$description $value seconds" }
                    .clickable { onSeek(value) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${value}s",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun PlayerControls(
    state: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val inactiveTint = scheme.onSurfaceVariant

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = Icons.Rounded.Shuffle,
            contentDescription = if (state.shuffleEnabled) "Shuffle on" else "Shuffle off",
            onClick = onToggleShuffle,
            size = 42.dp,
            tint = if (state.shuffleEnabled) scheme.primary else inactiveTint,
            containerColor = if (state.shuffleEnabled) {
                scheme.primary.copy(alpha = 0.22f)
            } else {
                scheme.surfaceContainerHigh.copy(alpha = 0.6f)
            },
        )

        IconButton(
            onClick = onPrevious,
            enabled = state.hasPrevious,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipPrevious,
                contentDescription = "Previous",
                modifier = Modifier.size(36.dp),
                tint = if (state.hasPrevious) {
                    scheme.onBackground
                } else {
                    inactiveTint.copy(alpha = 0.35f)
                },
            )
        }

        Box(
            modifier = Modifier
                .size(78.dp)
                .shadow(
                    elevation = 18.dp,
                    shape = CircleShape,
                    ambientColor = BrandColors.Violet.copy(alpha = 0.6f),
                    spotColor = BrandColors.Magenta.copy(alpha = 0.6f),
                )
                .clip(CircleShape)
                .background(Brush.linearGradient(BrandColors.Button))
                .clickable(onClick = onTogglePlayPause),
            contentAlignment = Alignment.Center,
        ) {
            if (state.isBuffering && state.isPlaying) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    color = Color.White,
                    strokeWidth = 3.dp,
                )
            } else {
                Icon(
                    imageVector = if (state.isPlaying) {
                        Icons.Rounded.Pause
                    } else {
                        Icons.Rounded.PlayArrow
                    },
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(40.dp),
                )
            }
        }

        IconButton(
            onClick = onNext,
            enabled = state.hasNext,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = "Next",
                modifier = Modifier.size(36.dp),
                tint = if (state.hasNext) {
                    scheme.onBackground
                } else {
                    inactiveTint.copy(alpha = 0.35f)
                },
            )
        }

        GlassIconButton(
            icon = if (state.repeatMode == Player.REPEAT_MODE_ONE) {
                Icons.Rounded.RepeatOne
            } else {
                Icons.Rounded.Repeat
            },
            contentDescription = when (state.repeatMode) {
                Player.REPEAT_MODE_ONE -> "Repeat one"
                Player.REPEAT_MODE_ALL -> "Repeat all"
                else -> "Repeat off"
            },
            onClick = onCycleRepeat,
            size = 42.dp,
            tint = if (state.repeatMode == Player.REPEAT_MODE_OFF) inactiveTint else scheme.primary,
            containerColor = if (state.repeatMode == Player.REPEAT_MODE_OFF) {
                scheme.surfaceContainerHigh.copy(alpha = 0.6f)
            } else {
                scheme.primary.copy(alpha = 0.22f)
            },
        )
    }
}

@Composable
private fun ExtraControls(
    state: PlayerUiState,
    onSetPlaybackSpeed: (Float) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
) {
    val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    val timerMinutes = listOf(5, 10, 15, 30, 60)
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var timerMenuExpanded by remember { mutableStateOf(false) }
    val timerActive = state.sleepTimerRemainingMs != null

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            OptionPill(
                icon = Icons.Rounded.Speed,
                label = formatSpeed(state.playbackSpeed),
                onClick = { speedMenuExpanded = true },
                active = state.playbackSpeed != 1f,
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(
                expanded = speedMenuExpanded,
                onDismissRequest = { speedMenuExpanded = false },
            ) {
                speeds.forEach { speed ->
                    DropdownMenuItem(
                        text = { Text(formatSpeed(speed)) },
                        onClick = {
                            onSetPlaybackSpeed(speed)
                            speedMenuExpanded = false
                        },
                        trailingIcon = if (state.playbackSpeed == speed) {
                            { Icon(Icons.Rounded.Check, contentDescription = null) }
                        } else {
                            null
                        },
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            OptionPill(
                icon = Icons.Rounded.Timer,
                label = state.sleepTimerRemainingMs?.let { remaining ->
                    "Timer ${formatDuration(remaining)}"
                } ?: "Sleep timer",
                onClick = { timerMenuExpanded = true },
                active = timerActive,
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(
                expanded = timerMenuExpanded,
                onDismissRequest = { timerMenuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Off") },
                    onClick = {
                        onSetSleepTimer(null)
                        timerMenuExpanded = false
                    },
                    trailingIcon = if (state.sleepTimerRemainingMs == null) {
                        { Icon(Icons.Rounded.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
                timerMinutes.forEach { minutes ->
                    DropdownMenuItem(
                        text = { Text("$minutes minutes") },
                        onClick = {
                            onSetSleepTimer(minutes)
                            timerMenuExpanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun OptionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (active) scheme.tertiary else scheme.onSurfaceVariant
    val shape = RoundedCornerShape(50)
    val container = if (active) {
        scheme.tertiary.copy(alpha = 0.16f)
    } else {
        scheme.surfaceContainerHigh.copy(alpha = 0.55f)
    }
    val borderColor = if (active) {
        scheme.tertiary.copy(alpha = 0.45f)
    } else {
        scheme.outlineVariant.copy(alpha = 0.35f)
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(container)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) {
        "${speed.toInt()}x"
    } else {
        "${speed}x"
    }
