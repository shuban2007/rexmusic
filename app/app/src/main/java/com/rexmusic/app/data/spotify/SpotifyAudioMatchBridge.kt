package com.rexmusic.app.data.spotify

import com.rexmusic.app.data.downloader.YtDlpSearchCandidate
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Validated Spotify-to-yt-dlp playback bridge:
 * - Keeps ALL metadata, playlists, library collections, likes/unlikes & follows on Spotify.
 * - Resolves actual audio via in-app `yt-dlp` (`ytsearch6:`) as primary source, strictly validated
 *   by [SpotifyMatchValidationEngine] against title, version modifiers, multi-artist uploader/channel,
 *   duration sanity, and official Topic/VEVO tags.
 * - Falls back to YouTube Music InnerTube search (using the exact same strict validation engine)
 *   only when `yt-dlp` times out or returns no accepted studio match.
 */
@Singleton
class SpotifyAudioMatchBridge @Inject constructor(
    private val youtubeOnlineRepo: YouTubeMusicOnlineRepository
) {
    private val cache = ConcurrentHashMap<String, String>()

    @Volatile
    private var ytDlpCandidateSearcher: (suspend (query: String, limit: Int) -> List<YtDlpSearchCandidate>)? = null

    fun registerYtDlpCandidateSearcher(
        searcher: suspend (query: String, limit: Int) -> List<YtDlpSearchCandidate>
    ) {
        this.ytDlpCandidateSearcher = searcher
    }

    suspend fun resolveAudioVideoIdForSpotifyTrack(track: Track): Result<String> =
        withContext(Dispatchers.IO) {
            val cacheKey = buildCacheKey(track)
            cache[cacheKey]?.let { return@withContext Result.success(it) }

            val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(track.artist)
            val cleanTitle = SpotifyMatchValidationEngine.stripNonVersionNoise(track.title)
            val asciiArtist = SpotifyMatchValidationEngine.foldDiacritics(primaryArtist)
            val asciiTitle = SpotifyMatchValidationEngine.foldDiacritics(cleanTitle)
            val hasArtist = primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)

            var bestVideoId: String? = null
            var bestScore = 0f

            // Tier 1 (Primary): yt-dlp search validated strictly by SpotifyMatchValidationEngine
            val searcher = ytDlpCandidateSearcher
            if (searcher != null) {
                val ytDlpQueries = buildList {
                    if (hasArtist) {
                        add("$asciiArtist - $asciiTitle")
                        add("$asciiArtist $asciiTitle official audio")
                    } else {
                        add(asciiTitle)
                    }
                }.distinct()
                for (q in ytDlpQueries) {
                    val hits = withTimeoutOrNull(8_000L) {
                        runCatching { searcher.invoke(q, 6) }.getOrDefault(emptyList())
                    }.orEmpty()
                    for (hit in hits) {
                        val candidate = MatchValidationCandidate(
                            videoId = hit.videoId,
                            title = hit.title,
                            artist = hit.artist.ifBlank { hit.uploader },
                            uploader = hit.uploader,
                            album = hit.album,
                            durationMs = hit.durationMs,
                            description = hit.description,
                            sourceLabel = "yt-dlp"
                        )
                        val verdict = SpotifyMatchValidationEngine.validate(track, candidate)
                        if (verdict.accepted && verdict.score > bestScore) {
                            bestScore = verdict.score
                            bestVideoId = hit.videoId
                        }
                    }
                    if (bestScore >= SpotifyMatchValidationEngine.EARLY_EXIT_CONFIDENCE) break
                }
            }

            // Tier 2 (Fallback): InnerTube search validated by the exact same strict validation engine
            if (bestVideoId.isNullOrBlank()) {
                val cleanAlbum = track.album.trim().takeIf {
                    it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true)
                }
                val queryPlans = buildList<Pair<String, OnlineSearchFilter>> {
                    if (hasArtist) {
                        add("$primaryArtist - $cleanTitle" to OnlineSearchFilter.SONGS)
                        if (asciiTitle != cleanTitle || asciiArtist != primaryArtist) {
                            add("$asciiArtist - $asciiTitle" to OnlineSearchFilter.SONGS)
                        }
                        if (cleanAlbum != null) {
                            add("$asciiArtist $asciiTitle ${SpotifyMatchValidationEngine.foldDiacritics(cleanAlbum)}" to OnlineSearchFilter.SONGS)
                        }
                        add("$asciiArtist $asciiTitle official audio" to OnlineSearchFilter.SONGS)
                    } else {
                        add(cleanTitle to OnlineSearchFilter.SONGS)
                        if (asciiTitle != cleanTitle) add(asciiTitle to OnlineSearchFilter.SONGS)
                    }
                }.distinct()

                for ((q, filter) in queryPlans) {
                    val res = youtubeOnlineRepo.searchOnline(q, filter).getOrNull() ?: continue
                    val pool = buildList {
                        addAll(res.songs)
                        if (res.songs.isEmpty()) {
                            res.topResult?.track?.let { topTr ->
                                if (none { it.videoId == topTr.videoId }) add(topTr)
                            }
                        }
                    }
                    for (cand in pool) {
                        val verdict = SpotifyMatchValidationEngine.validate(
                            track,
                            MatchValidationCandidate(
                                videoId = cand.videoId,
                                title = cand.title,
                                artist = cand.artist,
                                uploader = cand.artist,
                                album = cand.album,
                                durationMs = cand.durationMs,
                                sourceLabel = "InnerTube"
                            )
                        )
                        if (verdict.accepted && verdict.score > bestScore) {
                            bestScore = verdict.score
                            bestVideoId = cand.videoId
                        }
                    }
                    if (bestScore >= SpotifyMatchValidationEngine.EARLY_EXIT_CONFIDENCE) break
                }
            }

            val videoId = bestVideoId?.takeIf { it.isNotBlank() && bestScore >= MIN_ACCEPTABLE_SCORE }
                ?: return@withContext Result.failure(
                    IllegalStateException("Couldn't verify an exact audio match for \"${track.title}\"")
                )

            cache[cacheKey] = videoId
            Result.success(videoId)
        }

    internal fun scoreCandidate(target: Track, candidate: OnlineCatalogTrack): Float {
        return SpotifyMatchValidationEngine.validate(
            target,
            MatchValidationCandidate(
                videoId = candidate.videoId,
                title = candidate.title,
                artist = candidate.artist,
                uploader = candidate.artist,
                album = candidate.album,
                durationMs = candidate.durationMs,
                sourceLabel = "test"
            )
        ).score
    }

    fun buildCacheKey(track: Track): String {
        val spId = track.resolvedSpotifyTrackId
        if (!spId.isNullOrBlank()) return "sp_v4:$spId"
        if (!track.isrc.isNullOrBlank()) return "isrc_v4:${track.isrc.uppercase()}"
        return "txt_v4:${SpotifyTrackMatcher.normalizeForMatch(track.artist)}::${SpotifyTrackMatcher.normalizeForMatch(track.title)}"
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        const val MIN_ACCEPTABLE_SCORE = SpotifyMatchValidationEngine.MIN_ACCEPTED_SCORE
        const val EARLY_EXIT_CONFIDENCE = SpotifyMatchValidationEngine.EARLY_EXIT_CONFIDENCE

        fun attachMatchedVideoId(spotifyTrack: Track, matchedVideoId: String): Track = spotifyTrack.copy(
            sourceType = TrackSource.SPOTIFY_STREAM,
            youtubeVideoId = matchedVideoId,
            streamOriginNote = "Spotify • yt-dlp Verified"
        )
    }
}
