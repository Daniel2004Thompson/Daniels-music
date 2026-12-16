package com.daniel.danielsmusic.data

import com.daniel.danielsmusic.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class AudiusException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Small Audius API client for the Online tab. Audius provides independent music with
 * signed streaming URLs and optional artist-enabled downloads.
 */
class AudiusRepository {

    suspend fun loadTracks(query: String): Result<List<OnlineTrack>> =
        withContext(Dispatchers.IO) {
            runCatching { requestTracks(query) }
        }

    private fun requestTracks(query: String): List<OnlineTrack> {
        val normalizedQuery = normalizeQuery(query)
        val tracks = if (normalizedQuery.isEmpty()) {
            requestTrending()
        } else {
            requestSearch(normalizedQuery)
        }
        if (normalizedQuery.isEmpty()) return tracks.take(50)
        return filterAndRankSearchResults(tracks, normalizedQuery)
    }

    private fun requestTrending(): List<OnlineTrack> =
        requestTrackPage(
            path = "/tracks/trending",
            params = listOf("limit" to "50"),
        )

    private fun requestSearch(query: String): List<OnlineTrack> =
        requestTrackPage(
            path = "/tracks/search",
            params = listOf(
                "query" to query,
                "limit" to "50",
            ),
        )

    private fun requestTrackPage(
        path: String,
        params: List<Pair<String, String>>,
    ): List<OnlineTrack> {
        val allParams = listOf("app_name" to APP_NAME) + params
        val queryString = allParams.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        val requestUrl = "https://api.audius.co/v1$path?$queryString"
        val connection = try {
            URL(requestUrl).openConnection() as? HttpURLConnection
                ?: throw AudiusException("Unsupported Audius connection")
        } catch (e: IOException) {
            throw NoInternetException(e)
        }

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty(
                "User-Agent",
                "DanielsMusic/${BuildConfig.VERSION_NAME}",
            )

            val responseCode = try {
                connection.responseCode
            } catch (e: IOException) {
                throw NoInternetException(e)
            }
            if (responseCode !in 200..299) {
                throw AudiusException("Audius request failed ($responseCode)")
            }

            val body = try {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.readText()
                }
            } catch (e: IOException) {
                throw NoInternetException(e)
            }

            return parseTracks(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun parseTracks(body: String): List<OnlineTrack> {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw AudiusException("Invalid response from Audius", e)
        }

        val data = root.optJSONArray("data") ?: return emptyList()
        val tracks = mutableListOf<OnlineTrack>()
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index) ?: continue
            val rawId = item.optString("id").trim()
            if (rawId.isEmpty()) continue
            if (!item.optBoolean("is_available", true)) continue
            if (!item.optBoolean("is_streamable", true)) continue
            if (item.optBoolean("is_stream_gated", false)) continue
            if (item.optBoolean("is_delete", false)) continue
            if (item.optBoolean("is_unlisted", false)) continue
            if (item.optBoolean("is_scheduled_release", false)) continue

            val user = item.optJSONObject("user")
            val artistName = user?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
                ?: user?.optString("handle")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Unknown artist"
            val title = item.optString("title").trim().ifEmpty { "Unknown title" }
            val durationSeconds = item.optLong("duration", 0L).coerceAtLeast(0L)
            val artwork = item.optJSONObject("artwork")
            val imageUrl = httpsUrl(artwork?.optString("480x480"))
                ?: httpsUrl(artwork?.optString("150x150"))
            val downloadObject = item.optJSONObject("download")
            val downloadable = item.optBoolean("is_downloadable", false) &&
                !item.optBoolean("is_download_gated", false) &&
                !downloadObject?.optString("url").isNullOrBlank()
            val downloadUrl = if (downloadable) {
                "https://api.audius.co/v1/tracks/${encode(rawId)}/download" +
                    "?app_name=$APP_NAME"
            } else {
                null
            }
            val genre = item.optString("genre").trim().ifEmpty { "Audius" }

            tracks += OnlineTrack(
                id = "audius:$rawId",
                name = title,
                artistName = artistName,
                albumName = genre,
                durationMs = durationSeconds * 1000L,
                audioUrl = "https://api.audius.co/v1/tracks/${encode(rawId)}/stream" +
                    "?app_name=$APP_NAME",
                downloadUrl = downloadUrl,
                licenseCcurl = null,
                imageUrl = imageUrl,
                sourceLabel = "Audius",
            )
        }
        return tracks
    }

    private fun normalizeQuery(raw: String): String {
        val cleaned = raw.trim()
            .replace(POSSESSIVE_REGEX, "")
            .replace(SEARCH_WHITESPACE_REGEX, " ")
        if (cleaned.isEmpty()) return ""
        val tokens = cleaned.lowercase(Locale.ROOT)
            .split(SEARCH_TOKEN_REGEX)
            .filter { token -> token.isNotEmpty() }
        if (tokens.isEmpty()) return ""
        val meaningful = tokens.filterNot { token -> token in SEARCH_NOISE_WORDS }
        return (meaningful.ifEmpty { tokens }).joinToString(" ")
    }

    private fun filterAndRankSearchResults(
        tracks: List<OnlineTrack>,
        normalizedQuery: String,
    ): List<OnlineTrack> {
        val tokens = normalizedQuery.split(" ").filter { token -> token.isNotEmpty() }
        if (tokens.isEmpty()) return tracks
        val phrase = tokens.joinToString(" ")

        return tracks
            .filter { track ->
                val searchable = buildString {
                    append(track.name.lowercase(Locale.ROOT))
                    append(' ')
                    append(track.artistName.lowercase(Locale.ROOT))
                    append(' ')
                    append(track.albumName.lowercase(Locale.ROOT))
                }
                tokens.all { token -> searchable.contains(token) }
            }
            .sortedWith(
                compareBy<OnlineTrack> { track ->
                    searchRelevance(track, phrase, tokens)
                },
            )
            .distinctBy { track -> track.id }
            .take(50)
    }

    private fun searchRelevance(
        track: OnlineTrack,
        phrase: String,
        tokens: List<String>,
    ): Int {
        val name = track.name.lowercase(Locale.ROOT)
        val artist = track.artistName.lowercase(Locale.ROOT)
        val album = track.albumName.lowercase(Locale.ROOT)
        return when {
            name == phrase || artist == phrase -> 0
            name.startsWith(phrase) || artist.startsWith(phrase) -> 1
            name.contains(phrase) || artist.contains(phrase) -> 2
            album.contains(phrase) -> 3
            tokens.all { token -> artist.contains(token) } -> 4
            tokens.all { token -> name.contains(token) } -> 5
            else -> 6
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun httpsUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return when {
            value.startsWith("https://", ignoreCase = true) -> value
            value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
            else -> null
        }
    }

    private companion object {
        const val APP_NAME = "DanielsMusic"
        val SEARCH_NOISE_WORDS = setOf(
            "song",
            "songs",
            "music",
            "track",
            "tracks",
            "mp3",
            "audio",
        )
        val SEARCH_TOKEN_REGEX = Regex("[^\\p{L}\\p{N}]+")
        val POSSESSIVE_REGEX = Regex("(?i)['’]s\\b")
        val SEARCH_WHITESPACE_REGEX = Regex("\\s+")
    }
}
