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

private val SEARCH_NOISE_WORDS = setOf(
    "song",
    "songs",
    "music",
    "track",
    "tracks",
    "mp3",
    "audio",
)

private val SEARCH_TOKEN_REGEX = Regex("[^\\p{L}\\p{N}]+")
private val POSSESSIVE_REGEX = Regex("(?i)['’]s\\b")
private val SEARCH_WHITESPACE_REGEX = Regex("\\s+")

class NoInternetException(cause: Throwable? = null) : IOException("No internet connection", cause)

class JamendoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Small Jamendo v3.0 client used for the Online tab. All requests and returned media URLs
 * are restricted to HTTPS.
 */
class JamendoRepository(private val clientId: String) {

    val hasClientId: Boolean get() = clientId.isNotBlank()

    suspend fun loadTracks(query: String): Result<List<OnlineTrack>> =
        withContext(Dispatchers.IO) {
            if (!hasClientId) {
                return@withContext Result.failure(
                    JamendoException("Missing Jamendo client ID"),
                )
            }
            runCatching { requestTracks(query) }
        }

    private fun requestTracks(query: String): List<OnlineTrack> {
        val normalizedQuery = normalizeQuery(query)
        val tracks = requestTrackPage(normalizedQuery)
        if (normalizedQuery.isEmpty()) return tracks
        return filterAndRankSearchResults(tracks, normalizedQuery)
    }

    private fun requestTrackPage(query: String): List<OnlineTrack> {
        val requestUrl = buildUrl(query)
        val connection = try {
            URL(requestUrl).openConnection() as? HttpURLConnection
                ?: throw JamendoException("Unsupported connection")
        } catch (e: NoInternetException) {
            throw e
        } catch (e: JamendoException) {
            throw e
        } catch (e: IOException) {
            throw NoInternetException(e)
        }

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")
            // Request an uncompressed response so the JSON body can be parsed reliably
            // regardless of how a particular Android build handles transparent gzip.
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
                throw JamendoException("Jamendo request failed ($responseCode)")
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

    private fun buildUrl(query: String): String {
        val trimmedQuery = query.trim()
        val params = mutableListOf(
            "client_id" to clientId,
            "format" to "json",
            "limit" to if (trimmedQuery.isEmpty()) "50" else "200",
            "type" to "single albumtrack",
        )
        if (trimmedQuery.isEmpty()) {
            params += "order" to "popularity_total"
        } else {
            params += "search" to trimmedQuery
        }

        val queryString = params.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return "https://api.jamendo.com/v3.0/tracks/?$queryString"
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

    private fun parseTracks(body: String): List<OnlineTrack> {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw JamendoException("Invalid response from Jamendo", e)
        }

        val headers = root.optJSONObject("headers")
        val status = headers?.optString("status")
        if (!status.isNullOrBlank() && status != "success") {
            val message = headers?.optString("error_message")
                ?.takeIf { it.isNotBlank() }
                ?: "Jamendo request failed"
            throw JamendoException(message)
        }

        val results = root.optJSONArray("results") ?: return emptyList()
        val tracks = mutableListOf<OnlineTrack>()
        for (index in 0 until results.length()) {
            val item = results.optJSONObject(index) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty()) continue

            val audioUrl = httpsUrl(item.optString("audio")) ?: continue
            val downloadAllowed = !item.has("audiodownload_allowed") ||
                item.optBoolean("audiodownload_allowed", false)
            val downloadUrl = if (downloadAllowed) {
                httpsUrl(item.optString("audiodownload"))
            } else {
                null
            }
            val licenseUrl = httpsUrl(item.optString("license_ccurl"))
            val image = item.optString("image").trim()
                .ifEmpty { item.optString("album_image").trim() }
            val imageUrl = httpsUrl(image)
            val durationSeconds = item.optLong("duration", 0L).coerceAtLeast(0L)

            tracks += OnlineTrack(
                id = id,
                name = item.optString("name").trim().ifEmpty { "Unknown title" },
                artistName = item.optString("artist_name").trim().ifEmpty { "Unknown artist" },
                albumName = item.optString("album_name").trim().ifEmpty { "Single" },
                durationMs = durationSeconds * 1000L,
                audioUrl = audioUrl,
                downloadUrl = downloadUrl,
                licenseCcurl = licenseUrl,
                imageUrl = imageUrl,
            )
        }
        return tracks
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
}
