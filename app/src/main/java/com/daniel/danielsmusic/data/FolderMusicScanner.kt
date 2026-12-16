package com.daniel.danielsmusic.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import java.security.MessageDigest

data class FolderScanResult(
    val songs: List<Song>,
    val skippedCount: Int = 0,
)

/**
 * Recursively scans user-selected SAF folder trees for supported audio files
 * (including .mxx) and reads their tags with [MediaMetadataRetriever].
 */
class FolderMusicScanner(private val context: Context) {

    fun scan(treeUris: List<Uri>): FolderScanResult {
        val songs = mutableListOf<Song>()
        val seenDocuments = mutableSetOf<String>()
        var skippedCount = 0

        for (treeUri in treeUris) {
            val rootDocumentId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (e: Exception) {
                continue
            }

            val pendingDirectories = ArrayDeque<String>()
            pendingDirectories.add(rootDocumentId)
            val visitedDirectories = mutableSetOf<String>()

            while (pendingDirectories.isNotEmpty()) {
                val parentDocumentId = pendingDirectories.removeLast()
                if (!visitedDirectories.add(parentDocumentId)) continue

                val children = readChildren(treeUri, parentDocumentId)
                for (child in children) {
                    if (child.mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                        pendingDirectories.add(child.documentId)
                        continue
                    }

                    val extension = child.displayName.substringAfterLast('.', "").lowercase()
                    if (extension !in SUPPORTED_EXTENSIONS) continue

                    val documentKey = "${treeUri.authority}:${child.documentId}"
                    if (!seenDocuments.add(documentKey)) continue

                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        child.documentId,
                    )
                    val song = readSong(documentUri, child, extension)
                    if (song != null) {
                        songs += song
                    } else {
                        skippedCount += 1
                    }
                }
            }
        }

        return FolderScanResult(songs = songs, skippedCount = skippedCount)
    }

    private fun readChildren(treeUri: Uri, parentDocumentId: String): List<ChildDocument> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            parentDocumentId,
        )
        val cursor = try {
            context.contentResolver.query(childrenUri, PROJECTION, null, null, null)
        } catch (e: Exception) {
            null
        } ?: return emptyList()

        val children = mutableListOf<ChildDocument>()
        try {
            cursor.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idIndex < 0 || nameIndex < 0) return emptyList()

                while (cursor.moveToNext()) {
                    if (cursor.isNull(idIndex) || cursor.isNull(nameIndex)) continue
                    val documentId = cursor.getString(idIndex) ?: continue
                    val displayName = cursor.getString(nameIndex) ?: continue
                    val mimeType = if (mimeIndex >= 0 && !cursor.isNull(mimeIndex)) {
                        cursor.getString(mimeIndex)
                    } else {
                        null
                    }
                    val lastModifiedMs = if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) {
                        cursor.getLong(modifiedIndex)
                    } else {
                        0L
                    }
                    children += ChildDocument(
                        documentId = documentId,
                        displayName = displayName,
                        mimeType = mimeType,
                        lastModifiedMs = lastModifiedMs,
                    )
                }
            }
        } catch (e: Exception) {
            // Stop reading this directory if the provider returns bad data.
        }
        return children
    }

    private fun readSong(
        documentUri: Uri,
        child: ChildDocument,
        extension: String,
    ): Song? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, documentUri)

            val fallbackTitle = child.displayName
                .substringBeforeLast('.', child.displayName)
                .trim()
                .ifEmpty { child.displayName }

            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                .cleanValue()
                ?: fallbackTitle
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                .cleanValue()
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    .cleanValue()
                ?: "Unknown artist"
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                .cleanValue()
                ?: "Unknown album"
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { duration -> duration > 0L }
                ?: 0L

            Song(
                id = folderSongId(documentUri.toString()),
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                uri = documentUri,
                dateAddedSeconds = child.lastModifiedMs / 1000L,
                mimeType = mimeTypeForExtension(extension),
            )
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

    private data class ChildDocument(
        val documentId: String,
        val displayName: String,
        val mimeType: String?,
        val lastModifiedMs: Long,
    )

    private companion object {
        val SUPPORTED_EXTENSIONS = setOf("mxx", "m4a", "mp3", "aac", "ogg", "wav", "flac")

        val PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        fun mimeTypeForExtension(extension: String): String? = when (extension) {
            "mxx" -> "audio/mp4"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            else -> null
        }

        fun folderSongId(uriString: String): Long {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(uriString.toByteArray(Charsets.UTF_8))
            var value = 0L
            for (index in 0 until 8) {
                value = (value shl 8) or (digest[index].toLong() and 0xFF)
            }
            val positive = value and Long.MAX_VALUE
            return -(if (positive == 0L) 1L else positive)
        }
    }
}
