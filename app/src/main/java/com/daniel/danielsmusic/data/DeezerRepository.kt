package com.daniel.danielsmusic.data

import com.daniel.danielsmusic.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class DeezerException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class DeezerGenre(
    val id: Long,
    val name: String,
    val pictureMedium: String?,
    val pictureXl: String?,
)

data class DeezerArtist(
    val id: Long,
    val name: String,
    val pictureMedium: String?,
    val pictureXl: String?,
    val albumCount: Int?,
    val fanCount: Long?,
)

data class DeezerAlbum(
    val id: Long,
    val title: String,
    val artistName: String,
    val coverMedium: String?,
    val coverXl: String?,
    val trackCount: Int,
    val releaseDate: String?,
)

data class DeezerPlaylist(
    val id: Long,
    val title: String,
    val creatorName: String?,
    val coverMedium: String?,
    val coverXl: String?,
    val trackCount: Int,
)

data class DeezerPage<T>(
    val items: List<T>,
    val next: String?,
    val total: Int,
)

data class DeezerAlbumDetail(
    val album: DeezerAlbum,
    val tracks: DeezerPage<OnlineTrack>,
)

data class DeezerPlaylistDetail(
    val playlist: DeezerPlaylist,
    val tracks: DeezerPage<OnlineTrack>,
)

/**
 * Deezer public API client (no API key). Responses are cached in memory, requests are limited
 * to 50 per 5 seconds, and only HTTPS URLs are accepted.
 */
class DeezerRepository {

    suspend fun getChartTracks(
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<OnlineTrack>> = deezerCall {
        val root = parseObject(
            requestBody(endpointUrl("/chart/0/tracks", pageParams(index, limit))),
        )
        parseTrackPage(root)
    }

    suspend fun getChartArtists(
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerArtist>> = deezerCall {
        val root = parseObject(
            requestBody(endpointUrl("/chart/0/artists", pageParams(index, limit))),
        )
        parseArtistPage(root)
    }

    suspend fun getChartAlbums(
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerAlbum>> = deezerCall {
        val root = parseObject(
            requestBody(endpointUrl("/chart/0/albums", pageParams(index, limit))),
        )
        parseAlbumPage(root)
    }

    suspend fun getChartPlaylists(
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerPlaylist>> = deezerCall {
        val root = parseObject(
            requestBody(endpointUrl("/chart/0/playlists", pageParams(index, limit))),
        )
        parsePlaylistPage(root)
    }

    suspend fun getGenres(): Result<List<DeezerGenre>> = deezerCall {
        val root = parseObject(requestBody(endpointUrl("/genre")))
        val data = root.optJSONArray("data") ?: JSONArray()
        buildList {
            for (index in 0 until data.length()) {
                val item = data.optJSONObject(index) ?: continue
                parseGenre(item)?.let { genre -> add(genre) }
            }
        }.distinctBy { it.id }
    }

    suspend fun getGenreArtists(
        genreId: Long,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerArtist>> = deezerCall {
        val root = parseObject(
            requestBody(
                endpointUrl("/genre/$genreId/artists", pageParams(index, limit)),
            ),
        )
        parseArtistPage(root)
    }

    suspend fun getEditorialReleases(
        editorialId: Long = 0L,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerAlbum>> = deezerCall {
        val root = parseObject(
            requestBody(
                endpointUrl(
                    "/editorial/$editorialId/releases",
                    pageParams(index, limit),
                ),
            ),
        )
        parseAlbumPage(root)
    }

    suspend fun searchTracks(
        query: String,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<OnlineTrack>> = deezerCall {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            DeezerPage(items = emptyList(), next = null, total = 0)
        } else {
            val root = parseObject(
                requestBody(
                    endpointUrl(
                        "/search",
                        pageParams(index, limit, "q" to trimmed),
                    ),
                ),
            )
            parseTrackPage(root)
        }
    }

    suspend fun searchArtists(
        query: String,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerArtist>> = deezerCall {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            DeezerPage(items = emptyList(), next = null, total = 0)
        } else {
            val root = parseObject(
                requestBody(
                    endpointUrl(
                        "/search/artist",
                        pageParams(index, limit, "q" to trimmed),
                    ),
                ),
            )
            parseArtistPage(root)
        }
    }

    suspend fun searchAlbums(
        query: String,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerAlbum>> = deezerCall {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            DeezerPage(items = emptyList(), next = null, total = 0)
        } else {
            val root = parseObject(
                requestBody(
                    endpointUrl(
                        "/search/album",
                        pageParams(index, limit, "q" to trimmed),
                    ),
                ),
            )
            parseAlbumPage(root)
        }
    }

    suspend fun searchPlaylists(
        query: String,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerPlaylist>> = deezerCall {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            DeezerPage(items = emptyList(), next = null, total = 0)
        } else {
            val root = parseObject(
                requestBody(
                    endpointUrl(
                        "/search/playlist",
                        pageParams(index, limit, "q" to trimmed),
                    ),
                ),
            )
            parsePlaylistPage(root)
        }
    }

    suspend fun getArtist(artistId: Long): Result<DeezerArtist> = deezerCall {
        val root = parseObject(requestBody(endpointUrl("/artist/$artistId")))
        parseArtist(root) ?: throw DeezerException("Artist not found")
    }

    suspend fun getArtistTopTracks(
        artistId: Long,
        limit: Int = 10,
        index: Int = 0,
    ): Result<DeezerPage<OnlineTrack>> = deezerCall {
        val root = parseObject(
            requestBody(
                endpointUrl("/artist/$artistId/top", pageParams(index, limit)),
            ),
        )
        parseTrackPage(root)
    }

    suspend fun getArtistAlbums(
        artistId: Long,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerAlbum>> = deezerCall {
        val root = parseObject(
            requestBody(
                endpointUrl("/artist/$artistId/albums", pageParams(index, limit)),
            ),
        )
        parseAlbumPage(root)
    }

    suspend fun getArtistRelated(
        artistId: Long,
        index: Int = 0,
        limit: Int = DEFAULT_LIMIT,
    ): Result<DeezerPage<DeezerArtist>> = deezerCall {
        val root = parseObject(
            requestBody(
                endpointUrl("/artist/$artistId/related", pageParams(index, limit)),
            ),
        )
        parseArtistPage(root)
    }

    suspend fun getAlbum(albumId: Long): Result<DeezerAlbumDetail> = deezerCall {
        val root = parseObject(requestBody(endpointUrl("/album/$albumId")))
        val album = parseAlbum(root) ?: throw DeezerException("Album not found")
        val tracksRoot = root.optJSONObject("tracks")
        val tracks = if (tracksRoot != null) {
            parseTrackPage(
                root = tracksRoot,
                fallbackAlbumTitle = album.title,
                fallbackArtistName = album.artistName,
                fallbackCoverMedium = album.coverMedium,
                fallbackCoverXl = album.coverXl,
            )
        } else {
            DeezerPage(items = emptyList(), next = null, total = 0)
        }
        DeezerAlbumDetail(album = album, tracks = tracks)
    }

    suspend fun getPlaylist(playlistId: Long): Result<DeezerPlaylistDetail> = deezerCall {
        val root = parseObject(requestBody(endpointUrl("/playlist/$playlistId")))
        val playlist = parsePlaylist(root) ?: throw DeezerException("Playlist not found")
        val tracksRoot = root.optJSONObject("tracks")
        val tracks = if (tracksRoot != null) {
            parseTrackPage(tracksRoot)
        } else {
            DeezerPage(items = emptyList(), next = null, total = 0)
        }
        DeezerPlaylistDetail(playlist = playlist, tracks = tracks)
    }

    suspend fun getTrack(
        trackId: String,
        forceRefresh: Boolean = false,
        largeArtwork: Boolean = false,
    ): Result<OnlineTrack> = deezerCall {
        val rawId = rawTrackId(trackId) ?: throw DeezerException("Invalid Deezer track id")
        val root = parseObject(
            requestBody(
                url = endpointUrl("/track/$rawId"),
                forceRefresh = forceRefresh,
            ),
        )
        parseTrack(root, largeArtwork = largeArtwork)
            ?: throw DeezerException("Track not found")
    }

    suspend fun loadNextTracks(nextUrl: String): Result<DeezerPage<OnlineTrack>> = deezerCall {
        val safeUrl = normalizeNextUrl(nextUrl)
            ?: throw DeezerException("Invalid Deezer page URL")
        parseTrackPage(parseObject(requestBody(safeUrl)))
    }

    suspend fun loadNextArtists(nextUrl: String): Result<DeezerPage<DeezerArtist>> =
        deezerCall {
            val safeUrl = normalizeNextUrl(nextUrl)
                ?: throw DeezerException("Invalid Deezer page URL")
            parseArtistPage(parseObject(requestBody(safeUrl)))
        }

    suspend fun loadNextAlbums(nextUrl: String): Result<DeezerPage<DeezerAlbum>> =
        deezerCall {
            val safeUrl = normalizeNextUrl(nextUrl)
                ?: throw DeezerException("Invalid Deezer page URL")
            parseAlbumPage(parseObject(requestBody(safeUrl)))
        }

    suspend fun loadNextPlaylists(nextUrl: String): Result<DeezerPage<DeezerPlaylist>> =
        deezerCall {
            val safeUrl = normalizeNextUrl(nextUrl)
                ?: throw DeezerException("Invalid Deezer page URL")
            parsePlaylistPage(parseObject(requestBody(safeUrl)))
        }

    private suspend fun <T> deezerCall(block: suspend () -> T): Result<T> = try {
        Result.success(withContext(Dispatchers.IO) { block() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun requestBody(
        url: String,
        forceRefresh: Boolean = false,
    ): String {
        val requestUrl = normalizeUrl(url)
        if (!forceRefresh) {
            readCache(requestUrl)?.let { return it }
        }
        rateLimiter.acquire()
        val body = executeGet(requestUrl)
        if (body.isBlank()) throw DeezerException("Empty response from Deezer")
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw DeezerException("Invalid response from Deezer", e)
        }
        checkError(root)
        writeCache(requestUrl, body)
        return body
    }

    private fun executeGet(requestUrl: String): String {
        val connection = try {
            URL(requestUrl).openConnection() as? HttpURLConnection
                ?: throw DeezerException("Unsupported connection")
        } catch (e: DeezerException) {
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
            val stream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val body = try {
                stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    reader.readText()
                }.orEmpty()
            } catch (e: IOException) {
                throw NoInternetException(e)
            }
            if (responseCode !in 200..299) {
                throw DeezerException(
                    httpErrorMessage(body, responseCode)
                        ?: "Deezer request failed ($responseCode)",
                )
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun httpErrorMessage(body: String, responseCode: Int): String? {
        val error = runCatching { JSONObject(body).opt("error") }.getOrNull()
        val jsonError = error as? JSONObject ?: return null
        val message = jsonError.nullableString("message")
            ?: jsonError.nullableString("type")
            ?: return null
        return "$message (HTTP $responseCode)"
    }

    private fun parseObject(body: String): JSONObject {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw DeezerException("Invalid response from Deezer", e)
        }
        checkError(root)
        return root
    }

    private fun checkError(root: JSONObject) {
        if (!root.has("error") || root.isNull("error")) return
        val error = root.opt("error")
        val jsonError = error as? JSONObject
        val message = jsonError?.nullableString("message")
            ?: jsonError?.nullableString("type")
            ?: (error as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Deezer request failed"
        val code = jsonError?.nullableInt("code")
        throw DeezerException(if (code != null) "$message (code $code)" else message)
    }

    private fun <T> parsePage(
        root: JSONObject,
        mapper: (JSONObject) -> T?,
        keySelector: (T) -> Any?,
    ): DeezerPage<T> {
        val data = root.optJSONArray("data") ?: JSONArray()
        val items = buildList {
            for (index in 0 until data.length()) {
                val item = data.optJSONObject(index) ?: continue
                mapper(item)?.let { value -> add(value) }
            }
        }.distinctBy(keySelector)
        val total = root.nullableInt("total")?.coerceAtLeast(items.size) ?: items.size
        return DeezerPage(
            items = items,
            next = normalizeNextUrl(root.nullableString("next")),
            total = total,
        )
    }

    private fun parseTrackPage(
        root: JSONObject,
        fallbackAlbumTitle: String? = null,
        fallbackArtistName: String? = null,
        fallbackCoverMedium: String? = null,
        fallbackCoverXl: String? = null,
    ): DeezerPage<OnlineTrack> = parsePage(
        root = root,
        mapper = { item ->
            parseTrack(
                item = item,
                fallbackAlbumTitle = fallbackAlbumTitle,
                fallbackArtistName = fallbackArtistName,
                fallbackCoverMedium = fallbackCoverMedium,
                fallbackCoverXl = fallbackCoverXl,
            )
        },
        keySelector = { it.id },
    )

    private fun parseArtistPage(root: JSONObject): DeezerPage<DeezerArtist> = parsePage(
        root = root,
        mapper = ::parseArtist,
        keySelector = { it.id },
    )

    private fun parseAlbumPage(root: JSONObject): DeezerPage<DeezerAlbum> = parsePage(
        root = root,
        mapper = ::parseAlbum,
        keySelector = { it.id },
    )

    private fun parsePlaylistPage(root: JSONObject): DeezerPage<DeezerPlaylist> = parsePage(
        root = root,
        mapper = ::parsePlaylist,
        keySelector = { it.id },
    )

    private fun parseTrack(
        item: JSONObject,
        fallbackAlbumTitle: String? = null,
        fallbackArtistName: String? = null,
        fallbackCoverMedium: String? = null,
        fallbackCoverXl: String? = null,
        largeArtwork: Boolean = false,
    ): OnlineTrack? {
        val rawId = item.nullableLong("id")?.takeIf { it > 0L } ?: return null
        val artist = item.optJSONObject("artist")
        val album = item.optJSONObject("album")
        val title = item.nullableString("title")
            ?: item.nullableString("title_short")
            ?: "Unknown title"
        val artistName = artist?.nullableString("name")
            ?: fallbackArtistName
            ?: "Unknown artist"
        val albumName = album?.nullableString("title")
            ?: fallbackAlbumTitle
            ?: "Single"
        val durationSeconds = item.nullableLong("duration")
            ?.coerceIn(0L, Long.MAX_VALUE / 1000L)
            ?: 0L
        val coverMedium = safeHttpsUrl(album?.nullableString("cover_medium"))
            ?: fallbackCoverMedium
        val coverXl = safeHttpsUrl(album?.nullableString("cover_xl"))
            ?: fallbackCoverXl
        val artwork = if (largeArtwork) {
            coverXl ?: coverMedium
        } else {
            coverMedium ?: coverXl
        }
        val previewUrl = safeHttpsUrl(item.nullableString("preview")).orEmpty()
        return OnlineTrack(
            id = "$TRACK_ID_PREFIX$rawId",
            name = title,
            artistName = artistName,
            albumName = albumName,
            durationMs = durationSeconds * 1000L,
            audioUrl = previewUrl,
            downloadUrl = previewUrl.takeIf { it.isNotBlank() },
            licenseCcurl = null,
            imageUrl = artwork,
            sourceLabel = SOURCE_LABEL,
        )
    }

    private fun parseArtist(item: JSONObject): DeezerArtist? {
        val rawId = item.nullableLong("id")?.takeIf { it > 0L } ?: return null
        return DeezerArtist(
            id = rawId,
            name = item.nullableString("name") ?: "Unknown artist",
            pictureMedium = safeHttpsUrl(item.nullableString("picture_medium")),
            pictureXl = safeHttpsUrl(item.nullableString("picture_xl")),
            albumCount = item.nullableInt("nb_album")?.coerceAtLeast(0),
            fanCount = item.nullableLong("nb_fan")?.coerceAtLeast(0L),
        )
    }

    private fun parseAlbum(item: JSONObject): DeezerAlbum? {
        val rawId = item.nullableLong("id")?.takeIf { it > 0L } ?: return null
        return DeezerAlbum(
            id = rawId,
            title = item.nullableString("title") ?: "Unknown album",
            artistName = item.optJSONObject("artist")?.nullableString("name")
                ?: "Unknown artist",
            coverMedium = safeHttpsUrl(item.nullableString("cover_medium")),
            coverXl = safeHttpsUrl(item.nullableString("cover_xl")),
            trackCount = item.nullableInt("nb_tracks")?.coerceAtLeast(0) ?: 0,
            releaseDate = item.nullableString("release_date"),
        )
    }

    private fun parsePlaylist(item: JSONObject): DeezerPlaylist? {
        val rawId = item.nullableLong("id")?.takeIf { it > 0L } ?: return null
        return DeezerPlaylist(
            id = rawId,
            title = item.nullableString("title") ?: "Unknown playlist",
            creatorName = item.optJSONObject("user")?.nullableString("name"),
            coverMedium = safeHttpsUrl(item.nullableString("picture_medium")),
            coverXl = safeHttpsUrl(item.nullableString("picture_xl")),
            trackCount = item.nullableInt("nb_tracks")?.coerceAtLeast(0) ?: 0,
        )
    }

    private fun parseGenre(item: JSONObject): DeezerGenre? {
        val rawId = item.nullableLong("id") ?: return null
        return DeezerGenre(
            id = rawId,
            name = item.nullableString("name") ?: "Unknown genre",
            pictureMedium = safeHttpsUrl(item.nullableString("picture_medium")),
            pictureXl = safeHttpsUrl(item.nullableString("picture_xl")),
        )
    }

    private fun pageParams(
        index: Int,
        limit: Int,
        vararg extra: Pair<String, Any>,
    ): List<Pair<String, Any>> = buildList {
        add("index" to index.coerceAtLeast(0))
        add("limit" to limit.coerceIn(1, 100))
        addAll(extra)
    }

    private fun endpointUrl(
        path: String,
        params: List<Pair<String, Any>> = emptyList(),
    ): String {
        val query = params.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value.toString())}"
        }
        return if (query.isEmpty()) "$BASE_URL$path" else "$BASE_URL$path?$query"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun normalizeUrl(url: String): String {
        val candidate = when {
            url.startsWith("https://api.deezer.com/", ignoreCase = true) -> url
            url.startsWith("http://api.deezer.com/", ignoreCase = true) ->
                "https://" + url.substring("http://".length)
            url.startsWith("/") -> "$BASE_URL$url"
            else -> "$BASE_URL/$url"
        }
        val parsed = runCatching { URL(candidate) }.getOrNull()
            ?: throw DeezerException("Invalid Deezer URL")
        if (!parsed.protocol.equals("https", ignoreCase = true) ||
            !parsed.host.equals("api.deezer.com", ignoreCase = true)
        ) {
            throw DeezerException("Unsupported Deezer URL")
        }
        return candidate
    }

    private fun normalizeNextUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return when {
            value.startsWith("https://api.deezer.com/", ignoreCase = true) -> value
            value.startsWith("http://api.deezer.com/", ignoreCase = true) ->
                "https://" + value.substring("http://".length)
            else -> null
        }
    }

    private fun safeHttpsUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val normalized = when {
            value.startsWith("https://", ignoreCase = true) -> value
            value.startsWith("http://", ignoreCase = true) ->
                "https://" + value.substring("http://".length)
            else -> return null
        }
        val parsed = runCatching { URL(normalized) }.getOrNull() ?: return null
        return normalized.takeIf { parsed.host.isNotBlank() }
    }

    private fun readCache(key: String): String? = synchronized(cacheLock) {
        val entry = cache[key] ?: return@synchronized null
        if (entry.expiresAtMs <= System.currentTimeMillis()) {
            cache.remove(key)
            null
        } else {
            entry.body
        }
    }

    private fun writeCache(key: String, body: String) {
        synchronized(cacheLock) {
            cache[key] = CacheEntry(
                body = body,
                expiresAtMs = System.currentTimeMillis() + CACHE_TTL_MS,
            )
            while (cache.size > MAX_CACHE_ENTRIES) {
                val iterator = cache.entries.iterator()
                if (!iterator.hasNext()) break
                iterator.next()
                iterator.remove()
            }
        }
    }

    private fun JSONObject.nullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.nullableLong(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return when (val value = opt(key)) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    }

    private fun JSONObject.nullableInt(key: String): Int? =
        nullableLong(key)?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()

    private data class CacheEntry(
        val body: String,
        val expiresAtMs: Long,
    )

    private class DeezerRateLimiter(
        private val maxRequests: Int = 50,
        private val windowMs: Long = 5_000L,
    ) {
        private val mutex = Mutex()
        private val timestamps = ArrayDeque<Long>()

        suspend fun acquire() {
            while (true) {
                val waitMs = mutex.withLock {
                    val now = System.nanoTime() / 1_000_000L
                    while (timestamps.isNotEmpty() && now - timestamps.first() >= windowMs) {
                        timestamps.removeFirst()
                    }
                    if (timestamps.size < maxRequests) {
                        timestamps.addLast(now)
                        0L
                    } else {
                        (windowMs - (now - timestamps.first())).coerceAtLeast(1L)
                    }
                }
                if (waitMs <= 0L) return
                delay(waitMs)
            }
        }
    }

    companion object {
        const val SOURCE_LABEL = "Deezer"

        private const val BASE_URL = "https://api.deezer.com"
        private const val TRACK_ID_PREFIX = "deezer:track:"
        private const val DEFAULT_LIMIT = 25
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_CACHE_ENTRIES = 128

        private val rateLimiter = DeezerRateLimiter()
        private val cache = LinkedHashMap<String, CacheEntry>(16, 0.75f, true)
        private val cacheLock = Any()

        fun trackIdOf(track: OnlineTrack): String? {
            if (track.sourceLabel != SOURCE_LABEL) return null
            return rawTrackId(track.id)
        }

        private fun rawTrackId(id: String): String? {
            val trimmed = id.trim()
            val rawId = trimmed.removePrefix(TRACK_ID_PREFIX)
            if (rawId == trimmed && trimmed.isEmpty()) return null
            return rawId.takeIf { it.isNotEmpty() && it.all { char -> char.isDigit() } }
        }
    }
}
