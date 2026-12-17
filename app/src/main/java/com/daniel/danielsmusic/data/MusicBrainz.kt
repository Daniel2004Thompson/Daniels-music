package com.daniel.danielsmusic.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val MB_USER_AGENT = "MyMusicApp/1.0.0 (danielkaladathompson@gmail.com)"

data class MusicBrainzTrack(
    val recordingId: String,
    val title: String,
    val artist: String,
    val lengthMs: Long,
    val releaseId: String,
    val releaseTitle: String,
    val firstReleaseDate: String,
    val coverArtUrl: String
)

private val mbMutex = Mutex()
private var mbLastCall = 0L

private suspend fun throttleMusicBrainz() = mbMutex.withLock {
    val wait = 1100L - (System.currentTimeMillis() - mbLastCall)
    if (wait > 0) delay(wait)
    mbLastCall = System.currentTimeMillis()
}

suspend fun searchMusicBrainzTracks(
    client: OkHttpClient,
    query: String,
    limit: Int = 10
): List<MusicBrainzTrack> = withContext(Dispatchers.IO) {
    throttleMusicBrainz()
    val url = "https://musicbrainz.org/ws/2/recording".toHttpUrl()
        .newBuilder()
        .addQueryParameter("query", query)
        .addQueryParameter("fmt", "json")
        .addQueryParameter("limit", limit.toString())
        .build()
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", MB_USER_AGENT)
        .build()
    client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) return@use emptyList<MusicBrainzTrack>()
        val recordings = JSONObject(response.body?.string().orEmpty())
            .optJSONArray("recordings") ?: return@use emptyList<MusicBrainzTrack>()
        List(recordings.length()) { index ->
            val rec = recordings.getJSONObject(index)
            val credits = rec.optJSONArray("artist-credit")
            val artistName = buildString {
                if (credits != null) {
                    for (i in 0 until credits.length()) {
                        val c = credits.getJSONObject(i)
                        append(
                            c.optString("name").ifEmpty {
                                c.optJSONObject("artist")?.optString("name").orEmpty()
                            }
                        )
                        append(c.optString("joinphrase"))
                    }
                }
            }
            val firstRelease = rec.optJSONArray("releases")?.optJSONObject(0)
            val releaseId = firstRelease?.optString("id").orEmpty()
            MusicBrainzTrack(
                recordingId = rec.optString("id"),
                title = rec.optString("title"),
                artist = artistName,
                lengthMs = rec.optLong("length", 0L),
                releaseId = releaseId,
                releaseTitle = firstRelease?.optString("title").orEmpty(),
                firstReleaseDate = rec.optString("first-release-date"),
                coverArtUrl = if (releaseId.isNotEmpty())
                    "https://coverartarchive.org/release/$releaseId/front-250"
                else ""
            )
        }
    }
}
