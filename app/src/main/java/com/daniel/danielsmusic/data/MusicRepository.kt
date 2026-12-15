package com.daniel.danielsmusic.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/**
 * Reads the device's music library from MediaStore.
 */
class MusicRepository(private val context: Context) {

    fun loadSongs(): Result<List<Song>> = runCatching {
        val songs = mutableListOf<Song>()
        val collection: Uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
        )
        val selection =
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        context.contentResolver
            .query(collection, projection, selection, null, sortOrder)
            ?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn)
                    val title = cursor.getString(titleColumn).cleanValue() ?: "Unknown title"
                    val artist = cursor.getString(artistColumn).cleanValue() ?: "Unknown artist"
                    val durationMs = cursor.getLong(durationColumn)
                    if (durationMs <= 0L) continue

                    songs += Song(
                        id = id,
                        title = title,
                        artist = artist,
                        durationMs = durationMs,
                        uri = ContentUris.withAppendedId(collection, id),
                    )
                }
            }

        songs
    }
}

private fun String?.cleanValue(): String? =
    this?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }
