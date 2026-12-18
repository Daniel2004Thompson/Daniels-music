package com.daniel.danielsmusic.data

import android.net.Uri
import android.util.Base64

/** A direct audio URL discovered while browsing the open web in Internet Search. */
data class WebAudioDownload(
    val url: String,
    val pageTitle: String? = null,
    val pageUrl: String? = null,
    val contentDisposition: String? = null,
    val mimeType: String? = null,
    val userAgent: String? = null,
    val linkLabel: String? = null,
)

const val WEB_AUDIO_SOURCE_LABEL = "Internet"
const val WEB_AUDIO_TRACK_ID_PREFIX = "web:audio:"

/**
 * Encodes the source URL into the track ID so the same web download can be restored on
 * another signed-in device from the synced downloads row.
 */
fun webAudioTrackId(url: String): String {
    val encoded = Base64.encodeToString(
        url.trim().toByteArray(Charsets.UTF_8),
        Base64.URL_SAFE or Base64.NO_WRAP,
    )
    return "$WEB_AUDIO_TRACK_ID_PREFIX$encoded"
}

fun webAudioUrlFromTrackId(trackId: String): String? {
    if (!trackId.startsWith(WEB_AUDIO_TRACK_ID_PREFIX)) return null
    val encoded = trackId.removePrefix(WEB_AUDIO_TRACK_ID_PREFIX)
    val decoded = runCatching {
        String(
            Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP),
            Charsets.UTF_8,
        )
    }.getOrNull()?.trim().orEmpty()
    return decoded.takeIf { it.startsWith("https://", ignoreCase = true) }
}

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
    /** Source shown in the UI, e.g. "Internet". */
    val sourceLabel: String? = null,
    /** Browser User-Agent captured when a direct web audio download was started. */
    val downloadUserAgent: String? = null,
    /** Page URL captured when a direct web audio download was started. */
    val downloadReferer: String? = null,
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

val OnlineTrack.isWebAudioTrack: Boolean
    get() = sourceLabel == WEB_AUDIO_SOURCE_LABEL

val OnlineTrack.isDeezerTrack: Boolean
    get() = sourceLabel == DeezerRepository.SOURCE_LABEL

val OnlineTrack.canDownload: Boolean
    get() = !downloadUrl.isNullOrBlank() ||
        isMusicBrainzTrack ||
        isDeezerTrack ||
        (isMdundoTrack && audioUrl.isNotBlank())

enum class OnlineSource(val label: String) {
    DEEZER("Deezer"),
    MUSICBRAINZ("MusicBrainz"),
    MDUNDO("Mdundo"),
}

data class OnlineUiState(
    val tracks: List<OnlineTrack> = emptyList(),
    val relatedTracks: List<OnlineTrack> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingRelated: Boolean = false,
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
