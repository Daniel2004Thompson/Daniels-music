package com.daniel.danielsmusic.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daniel.danielsmusic.data.MusicRepository
import com.daniel.danielsmusic.data.Song
import com.daniel.danielsmusic.data.hasAudioPermission
import com.daniel.danielsmusic.player.PlayerConnection
import com.daniel.danielsmusic.player.PlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MusicRepository(application.applicationContext)
    private val playerConnection = PlayerConnection(application.applicationContext)

    private val _hasPermission = MutableStateFlow(hasAudioPermission(application))
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val playerState: StateFlow<PlayerUiState> = playerConnection.state

    private var loadJob: Job? = null

    init {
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
     * Re-checks the audio permission whenever the activity resumes, for example after the user
     * returns from the system settings screen.
     */
    fun refreshPermission() {
        val granted = hasAudioPermission(getApplication<Application>())
        val wasGranted = _hasPermission.value
        _hasPermission.value = granted

        if (granted) {
            if (!wasGranted ||
                (_songs.value.isEmpty() && !_isLoading.value && _errorMessage.value == null)
            ) {
                loadSongs()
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
        } else {
            clearLibrary()
        }
    }

    fun loadSongs() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            val result = withContext(Dispatchers.IO) { repository.loadSongs() }
            result
                .onSuccess { loadedSongs ->
                    _songs.value = loadedSongs
                }
                .onFailure {
                    _songs.value = emptyList()
                    _errorMessage.value = "Couldn't read your music library. Please try again."
                }
            _isLoading.value = false
        }
    }

    fun playSong(song: Song) {
        playerConnection.play(_songs.value, song)
    }

    fun togglePlayPause() {
        playerConnection.togglePlayPause()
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

    private fun clearLibrary() {
        loadJob?.cancel()
        loadJob = null
        _isLoading.value = false
        _songs.value = emptyList()
        _errorMessage.value = null
    }

    override fun onCleared() {
        playerConnection.release()
        super.onCleared()
    }
}
