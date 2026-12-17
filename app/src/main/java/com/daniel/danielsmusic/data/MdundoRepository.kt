package com.daniel.danielsmusic.data

import android.util.Log
import androidx.core.text.HtmlCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

private const val TAG = "DanielsMusicMdundo"
private const val MDUNDO_SEARCH_URL = "https://play.mdundo.com/search-results"
private const val MIN_FULL_AUDIO_MATCH_SCORE = 90
private val matchNonWordRegex = Regex("[^\\p{L}\\p{N}]+")
private val matchVariantRegex = Regex(
    "(?i)\\b(remix|parody|cover|karaoke|instrumental|slowed|sped up|nightcore|" +
        "mashup|bootleg|review|reaction|teaser|snippet|preview|trailer)\\b",
)
private val ignoredMatchTokens = setOf(
    "the",
    "a",
    "an",
    "feat",
    "ft",
    "featuring",
    "and",
    "with",
    "by",
    "official",
    "audio",
    "video",
    "lyrics",
    "music",
)
private const val MDUNDO_MOBILE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

private val divTagRegex = Regex("""<div\b[^>]*>""", RegexOption.IGNORE_CASE)
private val attributeRegex = Regex("""([A-Za-z0-9:_-]+)\s*=\s*"([^"]*)"""")

/**
 * Searches Mdundo's public mobile search page and maps its song rows to [OnlineTrack].
 * Audio streams are played and downloaded through the app's existing player/downloader.
 */
suspend fun searchMdundoTracks(
    client: OkHttpClient,
    query: String,
    limit: Int = 40,
): List<OnlineTrack> = withContext(Dispatchers.IO) {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty() || limit <= 0) return@withContext emptyList()

    val url = MDUNDO_SEARCH_URL.toHttpUrl()
        .newBuilder()
        .addQueryParameter("term", trimmedQuery)
        .build()
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", MDUNDO_MOBILE_USER_AGENT)
        .header("Accept", "text/html,application/xhtml+xml")
        .header("Accept-Language", "en-US,en;q=0.9")
        .build()

    val html = client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            throw IOException("Mdundo request failed (${response.code})")
        }
        response.body?.string().orEmpty()
    }
    if (html.isBlank()) return@withContext emptyList()

    parseMdundoTracks(html, limit)
}

/**
 * Searches Mdundo for a full-length song matching a MusicBrainz recording. This is kept
 * separate from Deezer so MusicBrainz downloads use their own full-audio source.
 */
suspend fun findMdundoFullAudioMatch(
    client: OkHttpClient,
    artist: String,
    title: String,
    durationMs: Long = 0L,
): OnlineTrack? {
    val query = listOf(artist.trim(), title.trim())
        .filter { value -> value.isNotEmpty() }
        .joinToString(" ")
    if (query.isEmpty()) return null
    val candidates = searchMdundoTracks(
        client = client,
        query = query,
        limit = 60,
    )
    return selectBestMdundoMatch(
        candidates = candidates,
        artist = artist,
        title = title,
        durationMs = durationMs,
    )
}

private fun selectBestMdundoMatch(
    candidates: List<OnlineTrack>,
    artist: String,
    title: String,
    durationMs: Long,
): OnlineTrack? {
    val wantedArtistTokens = matchTokens(artist)
    val wantedTitleTokens = matchTokens(title)
    if (wantedArtistTokens.isEmpty() || wantedTitleTokens.isEmpty()) return null

    val wantedArtistCompact = wantedArtistTokens.joinToString("")
    val wantedTitleCompact = wantedTitleTokens.joinToString("")
    val wantedText = "$artist $title"
    val wantedHasVariant = matchVariantRegex.containsMatchIn(wantedText)

    var bestTrack: OnlineTrack? = null
    var bestScore = 0
    for (track in candidates) {
        if (track.audioUrl.isBlank()) continue
        val candidateTitleTokens = matchTokens(track.name)
        val candidateArtistTokens = matchTokens(track.artistName)
        if (candidateTitleTokens.isEmpty() || candidateArtistTokens.isEmpty()) continue
        val candidateText = "${track.name} ${track.artistName}"
        if (!wantedHasVariant && matchVariantRegex.containsMatchIn(candidateText)) continue
        if (durationMs > 0L && track.durationMs > 0L &&
            abs(track.durationMs - durationMs) > 60_000L
        ) {
            continue
        }

        val candidateTitleCompact = candidateTitleTokens.joinToString("")
        val candidateArtistCompact = candidateArtistTokens.joinToString("")

        val titleExact = candidateTitleCompact == wantedTitleCompact
        val titleContains = !titleExact && candidateTitleCompact.contains(wantedTitleCompact)
        val titleCoverage =
            wantedTitleTokens.count { token -> token in candidateTitleTokens }.toFloat() /
                wantedTitleTokens.size
        if (!titleExact && !titleContains && titleCoverage < 0.5f) continue

        val artistCoverage =
            wantedArtistTokens.count { token -> token in candidateArtistTokens }.toFloat() /
                wantedArtistTokens.size
        if (artistCoverage < 0.5f) continue
        val artistInCandidate = wantedArtistTokens.all { token -> token in candidateArtistTokens }

        var score = when {
            titleExact -> 100
            titleContains -> 70
            else -> (40 * titleCoverage).toInt()
        }
        score += when {
            candidateArtistCompact == wantedArtistCompact -> 60
            artistInCandidate -> 45
            else -> (20 * artistCoverage).toInt()
        }
        if (durationMs > 0L && track.durationMs > 0L) {
            val differenceMs = abs(track.durationMs - durationMs)
            score += when {
                differenceMs <= 5_000L -> 25
                differenceMs <= 15_000L -> 12
                else -> 0
            }
        }
        if (score > bestScore) {
            bestScore = score
            bestTrack = track
        }
    }
    return bestTrack?.takeIf { bestScore >= MIN_FULL_AUDIO_MATCH_SCORE }
}

private fun matchTokens(value: String): List<String> =
    value.lowercase(Locale.ROOT)
        .replace(matchNonWordRegex, " ")
        .trim()
        .split(' ')
        .filter { token -> token.isNotEmpty() && token !in ignoredMatchTokens }

private fun parseMdundoTracks(html: String, limit: Int): List<OnlineTrack> {
    val tracks = mutableListOf<OnlineTrack>()
    val seenIds = HashSet<String>()

    for (tagMatch in divTagRegex.findAll(html)) {
        val attributes = attributeRegex.findAll(tagMatch.value).associate { match ->
            match.groupValues[1].lowercase(Locale.ROOT) to match.groupValues[2]
        }
        val classes = attributes["class"].orEmpty().split(Regex("\\s+"))
        if ("md-playlist-song-item" !in classes) continue

        val rawId = attributes["data-id"]?.trim().orEmpty()
        val audioUrl = normalizeMdundoUrl(attributes["data-url-play"]) ?: continue
        val songId = rawId.ifEmpty { audioUrl.substringAfterLast('/') }
        if (songId.isBlank() || !seenIds.add(songId)) continue

        val title = decodeHtml(attributes["data-title"]).trim().ifEmpty { "Unknown title" }
        val artist = decodeHtml(attributes["data-artist"]).trim().ifEmpty { "Unknown artist" }
        val imageUrl = normalizeMdundoUrl(attributes["data-image"])
            ?.takeUnless { url -> url.contains("ablank", ignoreCase = true) }
        val durationMs = attributes["data-duration-seconds"]
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { seconds -> seconds > 0L }
            ?.times(1000L)
            ?: parseMdundoDuration(attributes["data-duration"])

        tracks += OnlineTrack(
            id = "$MDUNDO_TRACK_ID_PREFIX$songId",
            name = title,
            artistName = artist,
            albumName = "Mdundo",
            durationMs = durationMs,
            audioUrl = audioUrl,
            downloadUrl = audioUrl,
            licenseCcurl = null,
            imageUrl = imageUrl,
            sourceLabel = MDUNDO_SOURCE_LABEL,
        )
        if (tracks.size >= limit) break
    }
    Log.d(TAG, "Parsed ${tracks.size} Mdundo tracks")
    return tracks
}

private fun normalizeMdundoUrl(rawValue: String?): String? {
    val value = decodeHtml(rawValue).trim()
    if (value.isEmpty()) return null
    return when {
        value.startsWith("https://", ignoreCase = true) -> value
        value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
        value.startsWith("//") -> "https:$value"
        value.startsWith("/") -> "https://mdundo.com$value"
        else -> null
    }
}

private fun decodeHtml(value: String?): String {
    val raw = value?.trim().orEmpty()
    if (raw.isEmpty() || !raw.contains('&')) return raw
    return HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
}

private fun parseMdundoDuration(value: String?): Long {
    val parts = value?.trim().orEmpty().split(':').mapNotNull { part ->
        part.toLongOrNull()
    }
    if (parts.isEmpty()) return 0L
    var seconds = 0L
    for (part in parts) {
        seconds = seconds * 60L + part
    }
    return seconds.coerceAtLeast(0L) * 1000L
}
