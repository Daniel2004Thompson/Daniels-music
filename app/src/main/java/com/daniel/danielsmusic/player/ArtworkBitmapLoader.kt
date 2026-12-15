package com.daniel.danielsmusic.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.daniel.danielsmusic.data.ArtworkLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Lets Media3 load album art for notifications and lock screen controls.
 *
 * Media items use the song's MediaStore content URI as their artwork URI. Media3's default
 * loader treats that URI as an image file, while the repository's [ArtworkLoader] knows how
 * to ask Android for the audio thumbnail or embedded picture instead.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ArtworkBitmapLoader(context: Context) : BitmapLoader {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "DanielsMusicArtwork").apply { isDaemon = true }
    }

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
        return if (bitmap != null) {
            Futures.immediateFuture<Bitmap>(bitmap)
        } else {
            Futures.immediateFailedFuture<Bitmap>(
                IllegalArgumentException("Unable to decode artwork"),
            )
        }
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        ArtworkLoader.peek(uri)?.let { bitmap ->
            return Futures.immediateFuture<Bitmap>(bitmap)
        }

        val future = SettableFuture.create<Bitmap>()
        try {
            executor.execute {
                try {
                    val bitmap = ArtworkLoader.load(appContext, uri)
                    if (bitmap != null) {
                        future.set(bitmap)
                    } else {
                        future.setException(IllegalStateException("No album art available"))
                    }
                } catch (error: Exception) {
                    future.setException(error)
                }
            }
        } catch (error: RejectedExecutionException) {
            future.setException(error)
        }
        return future
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}
