package com.daniel.danielsmusic.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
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
import com.daniel.danielsmusic.viewmodel.MusicViewModel

@Composable
fun DanielsMusicApp(viewModel: MusicViewModel) {
    val hasPermission by viewModel.hasPermission.collectAsStateWithLifecycle()
    val songs by viewModel.songs.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()

    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onPermissionResult(granted)
    }

    var autoRequested by rememberSaveable { mutableStateOf(false) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }

    // Ask for audio access automatically on the first launch. If it is denied, the
    // permission screen stays visible with buttons to try again or open app settings.
    LaunchedEffect(hasPermission) {
        if (!hasPermission && !autoRequested) {
            autoRequested = true
            permissionLauncher.launch(audioPermission())
        }
    }

    LaunchedEffect(playerState.hasCurrentSong) {
        if (!playerState.hasCurrentSong) {
            showNowPlaying = false
        }
    }

    if (!hasPermission) {
        PermissionScreen(
            onRequestPermission = { permissionLauncher.launch(audioPermission()) },
            onOpenSettings = { openAppSettings(context) },
        )
        return
    }

    if (showNowPlaying && playerState.hasCurrentSong) {
        BackHandler {
            showNowPlaying = false
        }
        NowPlayingScreen(
            state = playerState,
            onBack = { showNowPlaying = false },
            onTogglePlayPause = viewModel::togglePlayPause,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onSeek = viewModel::seekTo,
            onToggleShuffle = viewModel::toggleShuffle,
            onCycleRepeat = viewModel::cycleRepeatMode,
        )
    } else {
        LibraryScreen(
            songs = songs,
            isLoading = isLoading,
            errorMessage = errorMessage,
            playerState = playerState,
            onSongClick = viewModel::playSong,
            onRetry = viewModel::loadSongs,
            onTogglePlayPause = viewModel::togglePlayPause,
            onNext = viewModel::skipNext,
            onOpenNowPlaying = { showNowPlaying = true },
        )
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    context.startActivity(intent)
}
