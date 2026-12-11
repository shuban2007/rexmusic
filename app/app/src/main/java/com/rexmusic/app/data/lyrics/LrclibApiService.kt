package com.rexmusic.app.data.lyrics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

@Serializable
data class LrclibTrackResponse(
    val id: Long = 0L,
    @SerialName("trackName") val trackName: String = "",
    @SerialName("artistName") val artistName: String = "",
    @SerialName("albumName") val albumName: String = "",
    val duration: Double = 0.0,
    val instrumental: Boolean = false,
    @SerialName("plainLyrics") val plainLyrics: String? = null,
    @SerialName("syncedLyrics") val syncedLyrics: String? = null
)

interface LrclibApiService {
    @GET("api/get")
    suspend fun getLyrics(
        @Query("track_name") trackName: String,
        @Query("artist_name") artistName: String,
        @Query("album_name") albumName: String? = null,
        @Query("duration") durationSeconds: Int? = null
    ): Response<LrclibTrackResponse>

    @GET("api/search")
    suspend fun searchLyrics(
        @Query("track_name") trackName: String,
        @Query("artist_name") artistName: String? = null
    ): Response<List<LrclibTrackResponse>>
}

object MetadataNormalizer {
    private val BRACKETED_SUFFIX = Regex(
        """\s*[\(\[](?:feat\.?|ft\.?|featuring|remaster(?:ed)?|deluxe|bonus|live|radio edit|explicit|clean|version|mono|stereo)[^)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val DASH_SUFFIX = Regex(
        """\s+-\s+(?:remaster(?:ed)?|deluxe|radio edit|single version|bonus track|live).*""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_TAIL = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*""", RegexOption.IGNORE_CASE)

    fun normalizeTitle(raw: String): String {
        return raw
            .replace(BRACKETED_SUFFIX, "")
            .replace(DASH_SUFFIX, "")
            .replace(FEAT_TAIL, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { raw.trim() }
    }

    fun normalizeArtist(raw: String): String {
        val primary = raw.split(Regex("""\s*(?:,|&|/|;|\bfeat\.?|\bft\.?|\bfeaturing)\s*""", RegexOption.IGNORE_CASE))
            .firstOrNull()
            .orEmpty()
        return primary.trim().ifBlank { raw.trim() }
    }

    fun buildTrackCacheKey(title: String, artist: String, durationMs: Long): String {
        val cleanT = normalizeTitle(title).lowercase().replace(Regex("[^a-z0-9]"), "")
        val cleanA = normalizeArtist(artist).lowercase().replace(Regex("[^a-z0-9]"), "")
        val durBucket = (durationMs / 2000L)
        return "${cleanA}_${cleanT}_$durBucket"
    }
}
