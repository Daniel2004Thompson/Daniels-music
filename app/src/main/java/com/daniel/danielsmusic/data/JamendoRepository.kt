package com.daniel.danielsmusic.data

import com.daniel.danielsmusic.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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
        val params = mutableListOf(
            "client_id" to clientId,
            "format" to "json",
            "limit" to "50",
            "type" to "single albumtrack",
        )
        val trimmedQuery = query.trim()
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
