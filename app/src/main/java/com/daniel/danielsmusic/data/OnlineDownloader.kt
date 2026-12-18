package com.daniel.danielsmusic.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private const val TAG = "DanielsMusicDownload"
private const val DEFAULT_DOWNLOAD_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Mobile Safari/537.36"
private val NON_AUDIO_RESPONSE_TYPES = setOf(
    "application/json",
    "application/xml",
    "application/xhtml+xml",
    "application/javascript",
    "application/pdf",
    "application/zip",
)

/**
 * Downloads an online track into the shared Music collection through MediaStore so it also
 * shows up in the local song list after the next scan.
 */
suspend fun downloadTrackToMusicFolder(
    context: Context,
    track: OnlineTrack,
    downloadUrl: String,
    onProgress: (Float) -> Unit,
): Uri {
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
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        connection.setRequestProperty(
            "User-Agent",
            track.downloadUserAgent
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_DOWNLOAD_USER_AGENT,
        )
        track.downloadReferer
            ?.trim()
            ?.takeIf { it.startsWith("http://", ignoreCase = true) ||
                it.startsWith("https://", ignoreCase = true) }
            ?.let { referer -> connection.setRequestProperty("Referer", referer) }

        val responseCode = try {
            connection.responseCode
        } catch (e: IOException) {
            throw NoInternetException(e)
        }
        if (responseCode !in 200..299) {
            throw IOException("Download failed ($responseCode)")
        }

        val responseMime = connection.contentType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if (responseMime.startsWith("text/") ||
            responseMime in NON_AUDIO_RESPONSE_TYPES
        ) {
            throw IOException("That link isn't an audio file")
        }

        val totalBytes = connection.contentLengthLong
        val (extension, mimeType) = audioFormatFor(
            contentType = connection.contentType,
            contentDisposition = connection.getHeaderField("Content-Disposition"),
            sourceUrl = downloadUrl,
        )
        val fileName = buildDownloadFileName(track, extension)
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val values = buildContentValues(track, fileName, mimeType)

        val itemUri = try {
            resolver.insert(collection, values)
        } catch (e: Exception) {
            Log.w(TAG, "Insert into primary Music collection failed; trying legacy collection", e)
            null
        } ?: try {
            // Some devices expose only the generic external audio collection.
            resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        } catch (e: Exception) {
            Log.e(TAG, "Could not create Music file", e)
            throw IOException("Couldn't create Music file", e)
        } ?: throw IOException("Couldn't create Music file")
        insertedUri = itemUri

        val descriptor = resolver.openFileDescriptor(itemUri, "w")
            ?: throw IOException("Couldn't open Music file")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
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
            val updated = resolver.update(itemUri, finished, null, null)
            if (updated <= 0) {
                throw IOException("Couldn't finalize Music file")
            }
        }
        completed = true
        onProgress(1f)
        return itemUri
    } catch (e: Exception) {
        if (e !is CancellationException) {
            Log.e(TAG, "Download failed for track ${track.id}", e)
        }
        throw e
    } finally {
        connection.disconnect()
        if (!completed) {
            insertedUri?.let { uri ->
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }
}

private fun buildDownloadFileName(track: OnlineTrack, extension: String): String {
    val fallbackId = track.id.replace(Regex("[^A-Za-z0-9_-]"), "_")
    val base = "${track.name} - ${track.artistName}"
        .trim()
        .trim('-')
        .trim()
        .ifEmpty { "Online track $fallbackId" }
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
        .ifEmpty { "online_$fallbackId" }
    return "$sanitized.$extension"
}

private fun audioFormatFor(
    contentType: String?,
    contentDisposition: String?,
    sourceUrl: String,
): Pair<String, String> {
    val normalizedType = contentType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)
        .orEmpty()
    val headerExtension = extensionFromContentDisposition(contentDisposition)
    val urlExtension = sourceUrl
        .substringBefore('#')
        .substringBefore('?')
        .substringAfterLast('/')
        .substringAfterLast('.', "")
        .lowercase(Locale.ROOT)
        .takeIf { it in SUPPORTED_AUDIO_EXTENSIONS }
    val fallbackExtension = headerExtension ?: urlExtension
    return when {
        normalizedType == "audio/mpeg" || normalizedType == "audio/mp3" ->
            "mp3" to "audio/mpeg"
        normalizedType in setOf("audio/wav", "audio/wave", "audio/x-wav") ->
            "wav" to "audio/wav"
        normalizedType in setOf("audio/flac", "audio/x-flac") ->
            "flac" to "audio/flac"
        normalizedType == "audio/ogg" || normalizedType == "application/ogg" ->
            "ogg" to "audio/ogg"
        normalizedType in setOf("audio/mp4", "audio/aac", "audio/x-m4a") ->
            "m4a" to "audio/mp4"
        fallbackExtension != null ->
            fallbackExtension to mimeTypeForExtension(fallbackExtension)
        else -> "mp3" to "audio/mpeg"
    }
}

private val SUPPORTED_AUDIO_EXTENSIONS = setOf(
    "mp3", "wav", "flac", "ogg", "oga", "m4a", "aac", "opus", "weba",
)

private fun extensionFromContentDisposition(value: String?): String? {
    if (value.isNullOrBlank()) return null
    val match = Regex(
        "filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?",
        RegexOption.IGNORE_CASE,
    ).find(value) ?: return null
    val extension = match.groupValues[1]
        .substringAfterLast('.')
        .trim()
        .lowercase(Locale.ROOT)
    return extension.takeIf { it in SUPPORTED_AUDIO_EXTENSIONS }
}

private fun mimeTypeForExtension(extension: String): String = when (extension) {
    "wav" -> "audio/wav"
    "flac" -> "audio/flac"
    "ogg", "oga" -> "audio/ogg"
    "opus" -> "audio/opus"
    "weba" -> "audio/webm"
    "m4a", "aac" -> "audio/mp4"
    else -> "audio/mpeg"
}

private fun buildContentValues(
    track: OnlineTrack,
    fileName: String,
    mimeType: String,
): ContentValues =
    ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Audio.Media.TITLE, track.name)
        put(MediaStore.Audio.Media.ARTIST, track.artistName)
        put(MediaStore.Audio.Media.ALBUM, track.albumName)
        put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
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
