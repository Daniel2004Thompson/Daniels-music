package com.daniel.danielsmusic.data

data class Playlist(
    val id: Long,
    val name: String,
    val songIds: List<Long> = emptyList(),
)
