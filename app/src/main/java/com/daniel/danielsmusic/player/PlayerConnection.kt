package com.daniel.danielsmusic.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.daniel.danielsmusic.data.Song
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Connects the UI layer to [PlaybackService] through a Media3 [MediaController] and exposes
 * playback state as a [StateFlow].
 */
class PlayerConnection(context: Context) {

    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingAction: ((MediaController) -> Unit)? = null
    private var released = false

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updateState(player)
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

    fun play(songs: List<Song>, selectedSong: Song) {
        if (songs.isEmpty()) return

        val startIndex = songs.indexOfFirst { it.id == selectedSong.id }.coerceAtLeast(0)
        val mediaItems = songs.map(::toMediaItem)

        withController { mediaController ->
            mediaController.setMediaItems(mediaItems, startIndex, 0L)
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

    /** Called periodically while the UI is alive to keep the seek bar advancing. */
    fun refreshProgress() {
        val mediaController = controller ?: return
        updateState(mediaController)
    }

    fun release() {
        released = true
        pendingAction = null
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

    private fun toMediaItem(song: Song): MediaItem =
        MediaItem.Builder()
            .setMediaId(song.id.toString())
            .setUri(song.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setDurationMs(song.durationMs)
                    .setArtworkUri(song.uri)
                    .build(),
            )
            .build()

    private fun updateState(player: Player) {
        val currentItem = player.currentMediaItem
        val metadata = currentItem?.mediaMetadata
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

        _state.value = PlayerUiState(
            connected = true,
            isPlaying = playbackActive,
            isBuffering = playbackState == Player.STATE_BUFFERING,
            currentSongId = currentItem?.mediaId?.toLongOrNull(),
            title = metadata?.title?.toString().orEmpty(),
            artist = metadata?.artist?.toString().orEmpty(),
            artworkUri = metadata?.artworkUri,
            positionMs = positionMs,
            durationMs = durationMs,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            hasNext = player.hasNextMediaItem(),
            hasPrevious = player.hasPreviousMediaItem(),
        )
    }

    private fun resolveDuration(player: Player): Long {
        val playerDuration = player.duration
        if (playerDuration != C.TIME_UNSET && playerDuration > 0L) {
            return playerDuration
        }
        return player.currentMediaItem?.mediaMetadata?.durationMs?.takeIf { it > 0L } ?: 0L
    }
}
