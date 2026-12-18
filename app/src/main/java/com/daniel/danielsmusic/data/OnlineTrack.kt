package com.daniel.danielsmusic.data

import android.net.Uri

data class OnlineTrack(
    val id: String,
    val name: String,
    val artistName: String,
    val albumName: String,
    val durationMs: Long,
    val audioUrl: String,
    val downloadUrl: String?,
    val licenseCcurl: String?,
    val imageUrl: String?,
    /** Local MediaStore URI once this online track has been downloaded. */
    val localUri: String? = null,
    /** Source shown in the UI, e.g. "Deezer". */
    val sourceLabel: String? = null,
) {
    val licenseLabel: String
        get() = sourceLabel?.takeIf { it.isNotBlank() } ?: creativeCommonsLabel(licenseCcurl)

    fun toSong(): Song = Song(
        id = onlineSongId(id),
        title = name,
        artist = artistName,
        album = albumName,
        durationMs = durationMs,
        uri = Uri.parse(audioUrl),
        mimeType = "audio/mpeg",
        licenseName = licenseLabel,
        licenseUrl = licenseCcurl,
        artworkUri = imageUrl?.let(Uri::parse),
    )
}

const val MUSICBRAINZ_SOURCE_LABEL = "MusicBrainz"
const val MUSICBRAINZ_TRACK_ID_PREFIX = "musicbrainz:track:"

val OnlineTrack.isMusicBrainzTrack: Boolean
    get() = sourceLabel == MUSICBRAINZ_SOURCE_LABEL

const val MDUNDO_SOURCE_LABEL = "Mdundo"
const val MDUNDO_TRACK_ID_PREFIX = "mdundo:track:"

val OnlineTrack.isMdundoTrack: Boolean
    get() = sourceLabel == MDUNDO_SOURCE_LABEL

const val JAMENDO_SOURCE_LABEL = "Jamendo"
const val JAMENDO_TRACK_ID_PREFIX = "jamendo:track:"

val OnlineTrack.isJamendoTrack: Boolean
    get() = sourceLabel == JAMENDO_SOURCE_LABEL

val OnlineTrack.canDownload: Boolean
    get() = !downloadUrl.isNullOrBlank() ||
        isMusicBrainzTrack ||
        (isMdundoTrack && audioUrl.isNotBlank())

enum class OnlineSource(val label: String) {
    DEEZER("Deezer"),
    MUSICBRAINZ("MusicBrainz"),
    MDUNDO("Mdundo"),
}

data class OnlineUiState(
    val tracks: List<OnlineTrack> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val clientIdMissing: Boolean = false,
    val hasLoaded: Boolean = false,
)

fun onlineSongId(trackId: String): Long = stableNegativeId("online:$trackId")

private fun creativeCommonsLabel(licenseUrl: String?): String {
    if (licenseUrl.isNullOrBlank()) return "Creative Commons"
    val path = licenseUrl
        .substringAfter("/licenses/", missingDelimiterValue = "")
        .trim('/')
    if (path.isBlank()) return "Creative Commons"
    val parts = path.split('/').filter { it.isNotBlank() }
    val licenseType = parts.getOrNull(0)?.uppercase()
    val version = parts.getOrNull(1)
    return buildString {
        append("CC")
        if (!licenseType.isNullOrBlank()) {
            append(' ')
            append(licenseType)
        }
        if (!version.isNullOrBlank()) {
            append(' ')
            append(version)
        }
    }
}
