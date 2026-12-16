package com.daniel.danielsmusic.data

import android.net.Uri

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String = "Unknown album",
    val durationMs: Long,
    val uri: Uri,
    val trackNumber: Int = 0,
    val dateAddedSeconds: Long = 0L,
    val mimeType: String? = null,
    val licenseName: String? = null,
    val licenseUrl: String? = null,
    val artworkUri: Uri? = null,
)
