package com.daniel.danielsmusic.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads a Jamendo track into the shared Music collection through MediaStore so it also
 * shows up in the local song list after the next scan.
 */
suspend fun downloadTrackToMusicFolder(
    context: Context,
    track: OnlineTrack,
    downloadUrl: String,
    onProgress: (Float) -> Unit,
) {
    if (!downloadUrl.startsWith("https://", ignoreCase = true)) {
        throw IOException("Only HTTPS downloads are supported")
    }

    val resolver = context.applicationContext.contentResolver
    val connection = try {
        (URL(downloadUrl).openConnection() as? HttpURLConnection)
            ?: throw IOException("Unsupported download URL")
    } catch (e: IOException) {
        throw NoInternetException(e)
    }

    var insertedUri: Uri? = null
    var completed = false
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", "audio/mpeg,audio/*;q=0.9,*/*;q=0.8")

        val responseCode = try {
            connection.responseCode
        } catch (e: IOException) {
            throw NoInternetException(e)
        }
        if (responseCode !in 200..299) {
            throw IOException("Download failed ($responseCode)")
        }

        val totalBytes = connection.contentLengthLong
        val fileName = buildDownloadFileName(track)
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val values = buildContentValues(track, fileName)

        val itemUri = resolver.insert(collection, values)
            ?: throw IOException("Couldn't create Music file")
        insertedUri = itemUri

        val outputStream = resolver.openOutputStream(itemUri, "w")
            ?: throw IOException("Couldn't open Music file")
        outputStream.use { output ->
            val inputStream = try {
                connection.inputStream
            } catch (e: IOException) {
                throw NoInternetException(e)
            }
            inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                var copiedBytes = 0L
                var lastReportedPercent = -1L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    copiedBytes += read
                    val progress = if (totalBytes > 0L) {
                        (copiedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val percent = (progress * 100f).toLong()
                    if (percent != lastReportedPercent) {
                        lastReportedPercent = percent
                        onProgress(progress)
                    }
                }
            }
            output.flush()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val finished = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, finished, null, null)
        }
        completed = true
        onProgress(1f)
    } finally {
        connection.disconnect()
        if (!completed) {
            insertedUri?.let { uri ->
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }
}

private fun buildDownloadFileName(track: OnlineTrack): String {
    val base = "${track.name} - ${track.artistName}"
        .trim()
        .trim('-')
        .trim()
        .ifEmpty { "Jamendo track ${track.id}" }
    val sanitized = buildString {
        for (character in base) {
            val replacement = character == '/' ||
                character == '\\' ||
                character == ':' ||
                character == '*' ||
                character == '?' ||
                character == '"' ||
                character == '<' ||
                character == '>' ||
                character == '|' ||
                character.code < 32
            append(if (replacement) '_' else character)
        }
    }
        .trim()
        .trimEnd('.')
        .take(120)
        .trim()
        .ifEmpty { "jamendo_${track.id}" }
    return "$sanitized.mp3"
}

private fun buildContentValues(track: OnlineTrack, fileName: String): ContentValues =
    ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Audio.Media.TITLE, track.name)
        put(MediaStore.Audio.Media.ARTIST, track.artistName)
        put(MediaStore.Audio.Media.ALBUM, track.albumName)
        put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
        put(MediaStore.Audio.Media.DURATION, track.durationMs)
        put(MediaStore.Audio.Media.IS_MUSIC, 1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        } else {
            @Suppress("DEPRECATION")
            val musicDirectory = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_MUSIC,
            )
            if (!musicDirectory.exists()) {
                musicDirectory.mkdirs()
            }
            @Suppress("DEPRECATION")
            put(MediaStore.Audio.Media.DATA, File(musicDirectory, fileName).absolutePath)
        }
    }
