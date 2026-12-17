package com.daniel.danielsmusic.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.daniel.danielsmusic.data.Song
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Connects the UI layer to [PlaybackService] through a Media3 [MediaController] and exposes
 * playback state as a [StateFlow].
 */
class PlayerConnection(
    context: Context,
    initialSpeed: Float = 1f,
) {

    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)

    private val _state = MutableStateFlow(PlayerUiState(playbackSpeed = initialSpeed))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingAction: ((MediaController) -> Unit)? = null
    private var released = false

    /**
     * Lets the owner refresh an expiring preview URL and retry before the player skips the
     * failed track. Return true when a retry was started.
     */
    var playbackErrorHandler: ((String?) -> Boolean)? = null

    private var playbackSpeed: Float = initialSpeed.coerceIn(0.5f, 2f)
    private var sleepTimerEndsAtElapsedMs: Long? = null
    private var currentVolume: Float = 1f

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updateState(player)
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(
                "DanielsMusicPlayer",
                "Playback error (${error.errorCode}): ${error.message}",
                error,
            )
            val mediaId = controller?.currentMediaItem?.mediaId
                ?: _state.value.currentSongId?.toString()
            val handled = runCatching { playbackErrorHandler?.invoke(mediaId) }
                .getOrNull() == true
            if (handled) {
                controller?.pause()
                return
            }
            val networkError = error.errorCode ==
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            if (networkError) {
                _messages.tryEmit(NO_INTERNET_MESSAGE)
                controller?.pause()
                return
            }
            _messages.tryEmit(PLAYBACK_ERROR_MESSAGE)
            val mediaController = controller ?: return
            if (mediaController.hasNextMediaItem()) {
                mediaController.seekToNextMediaItem()
                mediaController.prepare()
                mediaController.play()
            } else {
                mediaController.pause()
            }
        }
    }

    init {
        connect()
    }

    private fun connect() {
        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, PlaybackService::class.java),
        )
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()
        controllerFuture = future

        future.addListener(
            {
                if (released) return@addListener
                try {
                    val connectedController = future.get()
                    controller = connectedController
                    connectedController.addListener(playerListener)
                    _state.update { it.copy(connected = true) }

                    connectedController.setPlaybackSpeed(playbackSpeed)

                    val action = pendingAction
                    pendingAction = null
                    if (action != null) {
                        action(connectedController)
                    }
                    updateState(connectedController)
                } catch (e: Exception) {
                    _state.update { it.copy(connected = false) }
                }
            },
            mainExecutor,
        )
    }

    fun play(songs: List<Song>, selectedSong: Song, shuffle: Boolean? = null) {
        if (songs.isEmpty()) return

        val startIndex = songs.indexOfFirst { it.id == selectedSong.id }.coerceAtLeast(0)
        val mediaItems = songs.map(::toMediaItem)

        withController { mediaController ->
            if (shuffle != null) {
                mediaController.setShuffleModeEnabled(shuffle)
            }
            mediaController.setMediaItems(mediaItems, startIndex, 0L)
            mediaController.setPlaybackSpeed(playbackSpeed)
            mediaController.prepare()
            mediaController.play()
        }
    }

    fun togglePlayPause() {
        withController { mediaController ->
            when {
                mediaController.playbackState == Player.STATE_ENDED -> {
                    mediaController.seekTo(0L)
                    mediaController.play()
                }
                mediaController.playWhenReady -> mediaController.pause()
                else -> mediaController.play()
            }
        }
    }

    fun pausePlayback() {
        withController { mediaController ->
            if (mediaController.playWhenReady) mediaController.pause()
        }
    }

    fun seekTo(positionMs: Long) {
        val mediaController = controller ?: return
        val durationMs = resolveDuration(mediaController)
        val target = if (durationMs > 0L) {
            positionMs.coerceIn(0L, durationMs)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        mediaController.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun seekBy(deltaMs: Long) {
        val mediaController = controller ?: return
        seekTo(mediaController.currentPosition.coerceAtLeast(0L) + deltaMs)
    }

    fun skipNext() {
        withController { it.seekToNextMediaItem() }
    }

    fun skipPrevious() {
        withController { it.seekToPreviousMediaItem() }
    }

    fun toggleShuffle() {
        withController { it.setShuffleModeEnabled(!it.shuffleModeEnabled) }
    }

    fun cycleRepeatMode() {
        withController { mediaController ->
            val nextMode = when (mediaController.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            mediaController.setRepeatMode(nextMode)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.coerceIn(0.5f, 2f)
        _state.update { it.copy(playbackSpeed = playbackSpeed) }
        controller?.let { mediaController ->
            mediaController.setPlaybackSpeed(playbackSpeed)
            updateState(mediaController)
        }
    }

    fun playNext(song: Song) {
        withController { mediaController ->
            val item = toMediaItem(song)
            if (mediaController.mediaItemCount == 0) {
                mediaController.setMediaItem(item)
                mediaController.prepare()
                mediaController.play()
            } else {
                val insertIndex = (mediaController.currentMediaItemIndex + 1)
                    .coerceIn(0, mediaController.mediaItemCount)
                mediaController.addMediaItem(insertIndex, item)
            }
        }
    }

    fun addToQueue(song: Song) {
        withController { mediaController ->
            val item = toMediaItem(song)
            if (mediaController.mediaItemCount == 0) {
                mediaController.setMediaItem(item)
                mediaController.prepare()
                mediaController.play()
            } else {
                mediaController.addMediaItem(item)
            }
        }
    }

    fun jumpToQueueItem(index: Int) {
        withController { mediaController ->
            if (index in 0 until mediaController.mediaItemCount) {
                mediaController.seekTo(index, 0L)
                mediaController.play()
            }
        }
    }

    fun removeQueueItem(index: Int) {
        withController { mediaController ->
            if (index in 0 until mediaController.mediaItemCount &&
                mediaController.mediaItemCount > 1
            ) {
                mediaController.removeMediaItem(index)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        withController { mediaController ->
            if (fromIndex in 0 until mediaController.mediaItemCount &&
                toIndex in 0 until mediaController.mediaItemCount &&
                fromIndex != toIndex
            ) {
                mediaController.moveMediaItem(fromIndex, toIndex)
            }
        }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerEndsAtElapsedMs = if (minutes != null && minutes > 0) {
            SystemClock.elapsedRealtime() + minutes * 60_000L
        } else {
            null
        }
        currentVolume = 1f
        controller?.setVolume(1f)
        controller?.let { updateState(it) } ?: _state.update {
            it.copy(sleepTimerRemainingMs = sleepTimerEndsAtElapsedMs?.let { end ->
                (end - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            })
        }
    }

    /** Called periodically while the UI is alive to keep the seek bar advancing. */
    fun refreshProgress() {
        val mediaController = controller ?: return
        val timerEnd = sleepTimerEndsAtElapsedMs
        if (timerEnd != null) {
            val remainingMs = timerEnd - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) {
                sleepTimerEndsAtElapsedMs = null
                mediaController.pause()
                currentVolume = 1f
                mediaController.setVolume(1f)
            } else {
                val fadeWindowMs = 10_000L
                val targetVolume = if (remainingMs < fadeWindowMs) {
                    (remainingMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                if (targetVolume != currentVolume) {
                    currentVolume = targetVolume
                    mediaController.setVolume(targetVolume)
                }
            }
        } else if (currentVolume != 1f) {
            currentVolume = 1f
            mediaController.setVolume(1f)
        }
        updateState(mediaController, rebuildQueue = false)
    }

    fun release() {
        released = true
        pendingAction = null
        controller?.setVolume(1f)
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        _state.update { it.copy(connected = false) }
    }

    private fun withController(action: (MediaController) -> Unit) {
        if (released) return
        val currentController = controller
        if (currentController != null) {
            action(currentController)
            updateState(currentController)
        } else {
            pendingAction = action
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun toMediaItem(song: Song): MediaItem {
        val extras = Bundle().apply {
            song.licenseName?.let { putString(EXTRA_LICENSE_NAME, it) }
            song.licenseUrl?.let { putString(EXTRA_LICENSE_URL, it) }
        }
        return MediaItem.Builder()
            .setMediaId(song.id.toString())
            .setUri(song.uri)
            .setMimeType(song.mimeType)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setDurationMs(song.durationMs)
                    .setArtworkUri(song.artworkUri ?: song.uri)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    private fun updateState(player: Player, rebuildQueue: Boolean = true) {
        val currentItem = player.currentMediaItem
        val metadata = currentItem?.mediaMetadata
        val extras = metadata?.extras
        val durationMs = resolveDuration(player)
        val rawPosition = player.currentPosition.coerceAtLeast(0L)
        val positionMs = if (durationMs > 0L) {
            rawPosition.coerceAtMost(durationMs)
        } else {
            rawPosition
        }
        val playbackState = player.playbackState
        val playbackActive = player.playWhenReady &&
            playbackState != Player.STATE_IDLE &&
            playbackState != Player.STATE_ENDED

        val queue = if (rebuildQueue) {
            buildList {
                for (index in 0 until player.mediaItemCount) {
                    val item = player.getMediaItemAt(index)
                    val itemMetadata = item.mediaMetadata
                    add(
                        QueueItem(
                            mediaId = item.mediaId,
                            title = itemMetadata.title?.toString().orEmpty()
                                .ifBlank { "Unknown title" },
                            artist = itemMetadata.artist?.toString().orEmpty()
                                .ifBlank { "Unknown artist" },
                            durationMs = itemMetadata.durationMs?.takeIf { it > 0L } ?: 0L,
                        ),
                    )
                }
            }
        } else {
            _state.value.queue
        }

        _state.value = PlayerUiState(
            connected = true,
            isPlaying = playbackActive,
            isBuffering = playbackState == Player.STATE_BUFFERING,
            currentSongId = currentItem?.mediaId?.toLongOrNull(),
            title = metadata?.title?.toString().orEmpty(),
            artist = metadata?.artist?.toString().orEmpty(),
            album = metadata?.albumTitle?.toString().orEmpty(),
            artworkUri = metadata?.artworkUri,
            licenseName = extras?.getString(EXTRA_LICENSE_NAME).orEmpty(),
            licenseUrl = extras?.getString(EXTRA_LICENSE_URL),
            positionMs = positionMs,
            durationMs = durationMs,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            hasNext = player.hasNextMediaItem(),
            hasPrevious = player.hasPreviousMediaItem(),
            playbackSpeed = playbackSpeed,
            queue = queue,
            currentQueueIndex = player.currentMediaItemIndex,
            sleepTimerRemainingMs = sleepTimerEndsAtElapsedMs?.let { end ->
                (end - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            },
        )
    }

    private fun resolveDuration(player: Player): Long {
        val playerDuration = player.duration
        if (playerDuration != C.TIME_UNSET && playerDuration > 0L) {
            return playerDuration
        }
        return player.currentMediaItem?.mediaMetadata?.durationMs?.takeIf { it > 0L } ?: 0L
    }

    private companion object {
        const val PLAYBACK_ERROR_MESSAGE = "Can't play this file"
        const val NO_INTERNET_MESSAGE =
            "No internet connection. Check your connection and try again."
        const val EXTRA_LICENSE_NAME = "com.daniel.danielsmusic.LICENSE_NAME"
        const val EXTRA_LICENSE_URL = "com.daniel.danielsmusic.LICENSE_URL"
    }
}
