package com.daniel.danielsmusic.player

import android.net.Uri
import androidx.media3.common.Player

data class QueueItem(
    val mediaId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
)

/**
 * A UI-friendly snapshot of the playback state owned by [PlaybackService].
 */
data class PlayerUiState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentSongId: Long? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUri: Uri? = null,
    val licenseName: String = "",
    val licenseUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val playbackSpeed: Float = 1f,
    val queue: List<QueueItem> = emptyList(),
    val currentQueueIndex: Int = -1,
    val sleepTimerRemainingMs: Long? = null,
) {
    val hasCurrentSong: Boolean get() = currentSongId != null
}
