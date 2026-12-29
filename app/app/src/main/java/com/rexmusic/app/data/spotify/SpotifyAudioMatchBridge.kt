package com.rexmusic.app.data.spotify

import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Invisible playback bridge for Spotify tracks (both Free accounts and Premium accounts
 * without the official Spotify app installed).
 *
 * Matches a Spotify track using ISRC (when available), normalized title, primary artist,
 * and duration proximity against YouTube Music's existing fast audio pipeline, caching
 * resolved video IDs in memory so replay/seeking is instant.
 */
@Singleton
class SpotifyAudioMatchBridge @Inject constructor(
    private val youtubeOnlineRepo: YouTubeMusicOnlineRepository
) {
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun resolveAudioVideoIdForSpotifyTrack(track: Track): Result<String> =
        withContext(Dispatchers.IO) {
            val cacheKey = buildCacheKey(track)
            cache[cacheKey]?.let { return@withContext Result.success(it) }

            val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(track.artist)
            val queries = buildList {
                if (!track.isrc.isNullOrBlank()) {
                    add("${track.isrc} $primaryArtist")
                }
                if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)) {
                    add("$primaryArtist ${track.title}")
                } else {
                    add(track.title)
                }
            }.distinct()

            var bestCandidate: OnlineCatalogTrack? = null
            var bestScore = 0f

            for (q in queries) {
                val res = youtubeOnlineRepo.searchOnline(q, OnlineSearchFilter.SONGS).getOrNull() ?: continue
                val scored = res.songs.map { cand -> cand to scoreCandidate(track, cand) }
                val top = scored.maxByOrNull { it.second }
                if (top != null && top.second > bestScore) {
                    bestScore = top.second
                    bestCandidate = top.first
                }
                if (bestScore >= 0.86f) break
            }

            val videoId = bestCandidate?.videoId?.takeIf { it.isNotBlank() }
                ?: return@withContext Result.failure(
                    IllegalStateException("No matching audio stream found for \"${track.title}\"")
                )

            cache[cacheKey] = videoId
            Result.success(videoId)
        }

    internal fun scoreCandidate(target: Track, candidate: OnlineCatalogTrack): Float {
        val tTitle = SpotifyTrackMatcher.normalizeForMatch(target.title)
        val cTitle = SpotifyTrackMatcher.normalizeForMatch(candidate.title)
        val titleSim = SpotifyTrackMatcher.tokenAndEditSimilarity(tTitle, cTitle)

        val tArtist = SpotifyTrackMatcher.normalizeForMatch(
            LibraryMetadataEngine.extractPrimaryArtist(target.artist)
        )
        val cArtist = SpotifyTrackMatcher.normalizeForMatch(
            LibraryMetadataEngine.extractPrimaryArtist(candidate.artist)
        )
        val artistSim = if (tArtist.isBlank()) 0.7f else SpotifyTrackMatcher.tokenAndEditSimilarity(tArtist, cArtist)

        val durationScore = if (target.durationMs > 0L && candidate.durationMs > 0L) {
            val diff = abs(target.durationMs - candidate.durationMs)
            when {
                diff <= 2500L -> 1.0f
                diff <= 6000L -> 0.82f
                diff <= 14000L -> 0.50f
                else -> 0.15f
            }
        } else {
            0.70f
        }

        // Slightly penalize unwanted live/karaoke/cover versions when the Spotify title doesn't mention them
        val targetLower = target.title.lowercase()
        val candLower = candidate.title.lowercase()
        val penalty = listOf("karaoke", "cover", "instrumental", "live at", "8d audio", "sped up", "slowed")
            .sumOf { tag -> if (tag in candLower && tag !in targetLower) 0.22 else 0.0 }
            .toFloat()

        return (titleSim * 0.50f + artistSim * 0.30f + durationScore * 0.20f - penalty).coerceIn(0f, 1f)
    }

    fun buildCacheKey(track: Track): String {
        val spId = track.resolvedSpotifyTrackId
        if (!spId.isNullOrBlank()) return "sp:$spId"
        if (!track.isrc.isNullOrBlank()) return "isrc:${track.isrc.uppercase()}"
        return "txt:${SpotifyTrackMatcher.normalizeForMatch(track.artist)}::${SpotifyTrackMatcher.normalizeForMatch(track.title)}"
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        fun attachMatchedVideoId(spotifyTrack: Track, matchedVideoId: String): Track = spotifyTrack.copy(
            sourceType = TrackSource.SPOTIFY_STREAM,
            youtubeVideoId = matchedVideoId,
            streamOriginNote = "Spotify"
        )
    }
}
