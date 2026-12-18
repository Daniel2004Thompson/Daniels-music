package com.daniel.danielsmusic.data.sync

import android.util.Base64
import com.daniel.danielsmusic.BuildConfig
import com.daniel.danielsmusic.data.auth.AuthException
import com.daniel.danielsmusic.data.auth.NeonAuthRepository
import com.daniel.danielsmusic.data.stableNegativeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * PostgREST-style Neon Data API client. Every request uses a short-lived Better Auth JWT
 * from [NeonAuthRepository.getJwt] and relies on per-user RLS, so payloads never include
 * user_id.
 */
class NeonDataApiRepository(
    private val authRepository: NeonAuthRepository,
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val baseUrl: String? = normalizeBaseUrl(BuildConfig.NEON_DATA_API_URL)
    private val baseHttpUrl: HttpUrl? = baseUrl?.toHttpUrlOrNull()
    val isConfigured: Boolean get() = baseHttpUrl != null

    @Volatile
    private var cachedJwt: String? = null

    @Volatile
    private var cachedJwtExpiresAtMs: Long = 0L

    fun clearTokenCache() {
        cachedJwt = null
        cachedJwtExpiresAtMs = 0L
    }

    suspend fun pullAll(): RemoteSyncSnapshot {
        val favoritesResponse = execute(
            method = "GET",
            path = "favorites",
            query = listOf("select" to "track_id,title,artist"),
        )
        val downloadsResponse = execute(
            method = "GET",
            path = "downloads",
            query = listOf("select" to "track_id,title,artist"),
        )
        val playlistsResponse = execute(
            method = "GET",
            path = "playlists",
            query = listOf("select" to "id,name"),
        )
        val playlistTracksResponse = execute(
            method = "GET",
            path = "playlist_tracks",
            query = listOf(
                "select" to "playlist_id,track_id,title,artist,position",
                "order" to "playlist_id.asc,position.asc",
            ),
        )

        val favorites = parseTrackRows(parseArray(favoritesResponse.body))
        val downloads = parseTrackRows(parseArray(downloadsResponse.body))

        val playlists = buildList {
            val array = parseArray(playlistsResponse.body)
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.idLong("id") ?: continue
                val name = item.optString("name").trim().ifEmpty { "Playlist" }
                add(SyncPlaylistRow(id = id, name = name))
            }
        }

        val playlistTracks = buildList {
            val array = parseArray(playlistTracksResponse.body)
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val playlistId = item.idLong("playlist_id") ?: continue
                val trackId = item.stringValue("track_id") ?: continue
                add(
                    SyncPlaylistTrackRow(
                        playlistId = playlistId,
                        trackId = trackId,
                        title = item.optString("title").trim().ifEmpty { "Unknown title" },
                        artist = item.optString("artist").trim().ifEmpty { "Unknown artist" },
                        position = item.optInt("position", index),
                    ),
                )
            }
        }.sortedWith(compareBy<SyncPlaylistTrackRow>({ it.playlistId }, { it.position }))

        return RemoteSyncSnapshot(
            favorites = favorites,
            downloads = downloads,
            playlists = playlists,
            playlistTracks = playlistTracks,
        )
    }

    suspend fun pushFavorite(row: SyncTrackRow) {
        pushTrackRow(TABLE_FAVORITES, row)
    }

    suspend fun deleteFavorite(trackId: String) {
        deleteTrackRow(TABLE_FAVORITES, trackId)
    }

    suspend fun pushDownload(row: SyncTrackRow) {
        pushTrackRow(TABLE_DOWNLOADS, row)
    }

    suspend fun upsertPlaylist(playlistId: Long, name: String) {
        val check = execute(
            method = "GET",
            path = TABLE_PLAYLISTS,
            query = listOf(
                "select" to "id",
                "id" to "eq.$playlistId",
                "limit" to "1",
            ),
        )
        val exists = parseArray(check.body).length() > 0
        if (exists) {
            patchPlaylist(playlistId, name)
        } else {
            val body = JSONObject()
                .put("id", playlistId)
                .put("name", name)
            val response = execute(
                method = "POST",
                path = TABLE_PLAYLISTS,
                body = body,
                prefer = "return=minimal",
                allowedStatuses = setOf(409),
            )
            if (response.code == 409) {
                patchPlaylist(playlistId, name)
            }
        }
    }

    suspend fun replacePlaylistTracks(
        playlistId: Long,
        rows: List<SyncPlaylistTrackRow>,
    ) {
        execute(
            method = "DELETE",
            path = TABLE_PLAYLIST_TRACKS,
            query = listOf("playlist_id" to "eq.$playlistId"),
            prefer = "return=minimal",
        )
        if (rows.isEmpty()) return
        val body = JSONArray()
        rows.forEachIndexed { index, row ->
            body.put(
                JSONObject()
                    .put("playlist_id", playlistId)
                    .put("track_id", row.trackId)
                    .put("title", row.title)
                    .put("artist", row.artist)
                    .put("position", if (row.position >= 0) row.position else index),
            )
        }
        execute(
            method = "POST",
            path = TABLE_PLAYLIST_TRACKS,
            body = body,
            prefer = "return=minimal",
        )
    }

    suspend fun deletePlaylist(playlistId: Long) {
        execute(
            method = "DELETE",
            path = TABLE_PLAYLIST_TRACKS,
            query = listOf("playlist_id" to "eq.$playlistId"),
            prefer = "return=minimal",
        )
        execute(
            method = "DELETE",
            path = TABLE_PLAYLISTS,
            query = listOf("id" to "eq.$playlistId"),
            prefer = "return=minimal",
        )
    }

    private suspend fun pushTrackRow(table: String, row: SyncTrackRow) {
        val body = JSONObject()
            .put("track_id", row.trackId)
            .put("title", row.title)
            .put("artist", row.artist)
        val response = execute(
            method = "POST",
            path = table,
            body = body,
            prefer = "return=minimal",
            allowedStatuses = setOf(409),
        )
        if (response.code == 409) {
            // A row already exists for this user/track. Refresh its metadata with a
            // filtered PATCH; RLS still restricts the update to the signed-in user.
            execute(
                method = "PATCH",
                path = table,
                query = listOf("track_id" to "eq.${row.trackId}"),
                body = JSONObject()
                    .put("title", row.title)
                    .put("artist", row.artist),
                prefer = "return=minimal",
            )
        }
    }

    private suspend fun patchPlaylist(playlistId: Long, name: String) {
        execute(
            method = "PATCH",
            path = TABLE_PLAYLISTS,
            query = listOf("id" to "eq.$playlistId"),
            body = JSONObject().put("name", name),
            prefer = "return=minimal",
        )
    }

    private suspend fun deleteTrackRow(table: String, trackId: String) {
        execute(
            method = "DELETE",
            path = table,
            query = listOf("track_id" to "eq.$trackId"),
            prefer = "return=minimal",
        )
    }

    private suspend fun execute(
        method: String,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: Any? = null,
        prefer: String? = null,
        allowedStatuses: Set<Int> = emptySet(),
    ): DataResponse = withContext(Dispatchers.IO) {
        val url = buildUrl(path, query)
            ?: throw SyncException("Cloud sync isn't configured in this build.")
        val token = getToken(forceRefresh = false)
        val firstResponse = performNetworkRequest(
            method = method,
            url = url,
            body = body,
            prefer = prefer,
            token = token,
        )
        val response = if (firstResponse.code == 401) {
            clearTokenCache()
            val refreshedToken = getToken(forceRefresh = true)
            performNetworkRequest(
                method = method,
                url = url,
                body = body,
                prefer = prefer,
                token = refreshedToken,
            )
        } else {
            firstResponse
        }
        if (response.code !in 200..299 && response.code !in allowedStatuses) {
            throw SyncException(
                message = errorMessageFor(response),
                statusCode = response.code,
            )
        }
        response
    }

    private fun performNetworkRequest(
        method: String,
        url: HttpUrl,
        body: Any?,
        prefer: String?,
        token: String,
    ): DataResponse {
        return try {
            performRequest(
                method = method,
                url = url,
                body = body,
                prefer = prefer,
                token = token,
            )
        } catch (e: IOException) {
            throw SyncException(
                message = "No internet connection.",
                isNetwork = true,
                cause = e,
            )
        }
    }

    private suspend fun getToken(forceRefresh: Boolean): String {
        val now = System.currentTimeMillis()
        val cached = cachedJwt
        if (!forceRefresh && cached != null && now < cachedJwtExpiresAtMs - 30_000L) {
            return cached
        }
        val result = authRepository.getJwt()
        val jwt = result.getOrNull()
        if (jwt != null) {
            cachedJwt = jwt
            cachedJwtExpiresAtMs = parseJwtExpiryMillis(jwt) ?: (now + DEFAULT_TOKEN_LIFETIME_MS)
            return jwt
        }
        val error = result.exceptionOrNull()
        val authError = error as? AuthException
        throw SyncException(
            message = error?.message ?: "Couldn't refresh sync session.",
            isNetwork = authError?.isNetwork == true,
            cause = error,
        )
    }

    private fun buildUrl(path: String, query: List<Pair<String, String>>): HttpUrl? {
        val base = baseHttpUrl ?: return null
        val builder = base.newBuilder()
        path.split('/')
            .filter { segment -> segment.isNotEmpty() }
            .forEach { segment -> builder.addPathSegment(segment) }
        query.forEach { (name, value) -> builder.addQueryParameter(name, value) }
        return builder.build()
    }

    private fun performRequest(
        method: String,
        url: HttpUrl,
        body: Any?,
        prefer: String?,
        token: String,
    ): DataResponse {
        val requestBody = when {
            method == "POST" || method == "PATCH" -> {
                (body?.toString() ?: "{}").toRequestBody(JSON_MEDIA_TYPE)
            }
            else -> null
        }
        val builder = Request.Builder()
            .url(url)
            .method(method, requestBody)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("User-Agent", "DanielsMusic/${BuildConfig.VERSION_NAME}")
        if (requestBody != null) {
            builder.header("Content-Type", "application/json")
        }
        if (!prefer.isNullOrBlank()) {
            builder.header("Prefer", prefer)
        }
        client.newCall(builder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            return DataResponse(code = response.code, body = responseBody)
        }
    }

    private fun errorMessageFor(response: DataResponse): String {
        val root = runCatching { JSONObject(response.body) }.getOrNull()
        val serverMessage = root?.optString("message")?.trim()?.takeIf { it.isNotEmpty() }
        return if (serverMessage != null) {
            "Sync request failed (${response.code}): $serverMessage"
        } else {
            "Sync request failed (${response.code})"
        }
    }

    private fun parseArray(raw: String): JSONArray {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null") return JSONArray()
        return runCatching { JSONArray(trimmed) }.getOrElse {
            throw SyncException("Unexpected response from the cloud sync server.")
        }
    }

    private fun parseTrackRows(array: JSONArray): List<SyncTrackRow> = buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val trackId = item.stringValue("track_id") ?: continue
            add(
                SyncTrackRow(
                    trackId = trackId,
                    title = item.optString("title").trim().ifEmpty { "Unknown title" },
                    artist = item.optString("artist").trim().ifEmpty { "Unknown artist" },
                ),
            )
        }
    }.distinctBy { row -> row.trackId }

    private fun JSONObject.stringValue(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val raw = opt(key) ?: return null
        return when (raw) {
            is String -> raw.trim().takeIf { it.isNotEmpty() }
            is Number -> raw.toString()
            else -> raw.toString().trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun JSONObject.idLong(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        val raw = opt(key) ?: return null
        return when (raw) {
            is Number -> raw.toLong()
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) null
                else trimmed.toLongOrNull() ?: stableNegativeId("remote-playlist:$trimmed")
            }
            else -> raw.toString().trim().toLongOrNull()
        }
    }

    private fun parseJwtExpiryMillis(jwt: String): Long? {
        val parts = jwt.split('.')
        if (parts.size < 2) return null
        return runCatching {
            val payload = parts[1]
            val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
            val decoded = Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
            val expSeconds = JSONObject(String(decoded, Charsets.UTF_8)).optLong("exp", 0L)
            if (expSeconds > 0L) expSeconds * 1000L else null
        }.getOrNull()
    }

    private fun normalizeBaseUrl(rawValue: String): String? {
        val parsed = rawValue.trim().toHttpUrlOrNull() ?: return null
        val segments = parsed.pathSegments.filter { segment -> segment.isNotEmpty() }
        val hasRestV1 = segments.size >= 2 &&
            segments[segments.size - 2] == "rest" &&
            segments.last() == "v1"
        val builder = parsed.newBuilder()
            .query(null)
            .fragment(null)
        if (!hasRestV1) {
            builder.addPathSegment("rest")
            builder.addPathSegment("v1")
        }
        return builder.build().toString().trimEnd('/')
    }

    private data class DataResponse(
        val code: Int,
        val body: String,
    )

    private companion object {
        const val TABLE_FAVORITES = "favorites"
        const val TABLE_DOWNLOADS = "downloads"
        const val TABLE_PLAYLISTS = "playlists"
        const val TABLE_PLAYLIST_TRACKS = "playlist_tracks"
        const val DEFAULT_TOKEN_LIFETIME_MS = 10 * 60 * 1000L
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
