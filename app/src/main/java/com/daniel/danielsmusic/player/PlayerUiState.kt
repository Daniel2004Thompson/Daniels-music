package com.daniel.danielsmusic.player

import android.net.Uri
import androidx.media3.common.Player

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
    val artworkUri: Uri? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
) {
    val hasCurrentSong: Boolean get() = currentSongId != null
}
