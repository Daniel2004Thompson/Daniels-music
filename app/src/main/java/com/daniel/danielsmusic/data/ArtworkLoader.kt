package com.daniel.danielsmusic.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import java.net.HttpURLConnection
import java.net.URL

/**
 * Loads and caches album art for a song's MediaStore content URI.
 *
 * Android 10+ provides album art through [android.content.ContentResolver.loadThumbnail].
 * Older versions (and files where the thumbnail provider has no art) fall back to the
 * embedded picture in the audio file.
 */
object ArtworkLoader {
    private const val MAX_ARTWORK_SIZE = 512

    private val memoryCache: LruCache<Uri, Bitmap> = object : LruCache<Uri, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt(),
    ) {
        override fun sizeOf(key: Uri, value: Bitmap): Int = value.byteCount
    }

    /** Returns artwork that is already in memory without doing any I/O. */
    fun peek(uri: Uri): Bitmap? = memoryCache.get(uri)

    /** Loads artwork from disk if needed. Safe to call from a background thread. */
    fun load(context: Context, uri: Uri): Bitmap? {
        memoryCache.get(uri)?.let { return it }

        val bitmap = when (uri.scheme?.lowercase()) {
            "https" -> loadFromNetwork(uri)
            "http" -> null
            else -> loadFromThumbnail(context, uri) ?: loadFromMetadata(context, uri)
        } ?: return null

        memoryCache.put(uri, bitmap)
        return bitmap
    }

    private fun loadFromNetwork(uri: Uri): Bitmap? {
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val connection = try {
            URL(uri.toString()).openConnection() as? HttpURLConnection
        } catch (e: Exception) {
            null
        } ?: return null

        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "image/*")
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { stream ->
                val bitmap = BitmapFactory.decodeStream(stream) ?: return null
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
            }
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun loadFromThumbnail(context: Context, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null

        return try {
            val thumbnail = context.contentResolver.loadThumbnail(
                uri,
                Size(MAX_ARTWORK_SIZE, MAX_ARTWORK_SIZE),
                null,
            ) ?: return null

            // Notifications need a software bitmap; hardware bitmaps cannot be parcelled.
            thumbnail.copy(Bitmap.Config.ARGB_8888, false) ?: thumbnail
        } catch (e: Exception) {
            null
        }
    }

    private fun loadFromMetadata(context: Context, uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val picture = retriever.embeddedPicture ?: return null
            decodeScaled(picture)
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Nothing else to do while releasing the retriever.
            }
        }
    }

    private fun decodeScaled(data: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_ARTWORK_SIZE * 2 ||
            bounds.outHeight / sampleSize > MAX_ARTWORK_SIZE * 2
        ) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }
}
