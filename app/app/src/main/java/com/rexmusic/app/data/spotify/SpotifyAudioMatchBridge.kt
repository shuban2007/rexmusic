package com.rexmusic.app.data.spotify

import com.rexmusic.app.data.lyrics.MetadataNormalizer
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
 * High-precision invisible playback bridge for Spotify tracks (both Free accounts and Premium
 * accounts without the official Spotify app installed).
 *
 * Prevents wrong songs, random beats, type beats, covers, and sped-up/slowed edits by:
 * 1. Querying normalized `"Artist - Title"` (and `"Artist Title Album"` when needed) — never
 *    relying on raw ISRC text searches that return unrelated videos.
 * 2. Matching against ALL credited Spotify artists (primary + featured collaborators).
 * 3. Strongly penalizing covers, karaoke, instrumentals, type beats, remixes, slowed/reverb,
 *    edits, loops, tributes, and mismatched durations when absent from the Spotify title.
 * 4. Enforcing a strict minimum confidence floor ([MIN_ACCEPTABLE_SCORE]) before accepting or
 *    caching any resolved audio stream ID.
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
            val cleanTitle = MetadataNormalizer.normalizeTitle(track.title).ifBlank { track.title.trim() }
            val asciiArtist = foldDiacritics(primaryArtist)
            val asciiTitle = foldDiacritics(cleanTitle)
            val cleanAlbum = track.album.trim().takeIf {
                it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true)
            }
            val hasArtist = primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)

            val queryPlans = buildList<Pair<String, OnlineSearchFilter>> {
                if (hasArtist) {
                    add("$primaryArtist - $cleanTitle" to OnlineSearchFilter.SONGS)
                    if (asciiTitle != cleanTitle || asciiArtist != primaryArtist) {
                        add("$asciiArtist - $asciiTitle" to OnlineSearchFilter.SONGS)
                    }
                    add("$primaryArtist ${track.title}" to OnlineSearchFilter.ALL)
                    if (cleanAlbum != null) {
                        add("$asciiArtist $asciiTitle ${foldDiacritics(cleanAlbum)}" to OnlineSearchFilter.SONGS)
                    }
                    add("$asciiArtist $asciiTitle official audio" to OnlineSearchFilter.SONGS)
                } else {
                    add(cleanTitle to OnlineSearchFilter.SONGS)
                    if (asciiTitle != cleanTitle) add(asciiTitle to OnlineSearchFilter.SONGS)
                    add(track.title to OnlineSearchFilter.ALL)
                }
            }.distinct()

            var bestCandidate: OnlineCatalogTrack? = null
            var bestScore = 0f

            for ((q, filter) in queryPlans) {
                val res = youtubeOnlineRepo.searchOnline(q, filter).getOrNull() ?: continue
                val pool = buildList {
                    addAll(res.songs)
                    if (filter != OnlineSearchFilter.SONGS || res.songs.isEmpty()) {
                        res.topResult?.track?.let { topTr ->
                            if (none { it.videoId == topTr.videoId }) add(topTr)
                        }
                    }
                }
                if (pool.isEmpty()) continue
                val top = pool
                    .map { cand -> cand to scoreCandidate(track, cand) }
                    .maxByOrNull { it.second }
                if (top != null && top.second > bestScore) {
                    bestScore = top.second
                    bestCandidate = top.first
                }
                if (bestScore >= EARLY_EXIT_CONFIDENCE) break
            }

            val videoId = bestCandidate?.videoId?.takeIf { it.isNotBlank() && bestScore >= MIN_ACCEPTABLE_SCORE }
                ?: return@withContext Result.failure(
                    IllegalStateException("Couldn't find an exact official audio match for \"${track.title}\"")
                )

            cache[cacheKey] = videoId
            Result.success(videoId)
        }

    internal fun scoreCandidate(target: Track, candidate: OnlineCatalogTrack): Float {
        val tTitleNorm = SpotifyTrackMatcher.normalizeForMatch(MetadataNormalizer.normalizeTitle(target.title))
            .ifBlank { SpotifyTrackMatcher.normalizeForMatch(target.title) }
        val cTitleNorm = SpotifyTrackMatcher.normalizeForMatch(MetadataNormalizer.normalizeTitle(candidate.title))
            .ifBlank { SpotifyTrackMatcher.normalizeForMatch(candidate.title) }
        val rawTitleSim = SpotifyTrackMatcher.tokenAndEditSimilarity(tTitleNorm, cTitleNorm)

        // Ensure short exact titles match strongly and avoid partial unrelated hits
        val titleSim = when {
            tTitleNorm == cTitleNorm -> 1.0f
            cTitleNorm.startsWith("$tTitleNorm ") || cTitleNorm == tTitleNorm -> rawTitleSim.coerceAtLeast(0.90f)
            else -> rawTitleSim
        }

        val targetArtists = splitArtists(target.artist)
        val candArtistClean = candidate.artist
            .replace(Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""vevo$""", RegexOption.IGNORE_CASE), "")
            .trim()
        val candArtists = splitArtists(candArtistClean)

        val artistSim = if (targetArtists.isEmpty()) {
            0.65f
        } else {
            var bestArt = 0f
            for (ta in targetArtists) {
                for (ca in candArtists) {
                    bestArt = maxOf(bestArt, SpotifyTrackMatcher.tokenAndEditSimilarity(ta, ca))
                }
                // Also reward when the candidate title explicitly names the artist ("Don Toliver - Tore Up")
                val cFullNorm = SpotifyTrackMatcher.normalizeForMatch(candidate.title)
                if (ta.length >= 3 && ta in cFullNorm) {
                    bestArt = maxOf(bestArt, 0.85f)
                }
            }
            bestArt
        }

        val durationScore = if (target.durationMs > 0L && candidate.durationMs > 0L) {
            val diff = abs(target.durationMs - candidate.durationMs)
            when {
                diff <= 2_500L -> 1.0f
                diff <= 5_000L -> 0.86f
                diff <= 10_000L -> 0.56f
                diff <= 16_000L -> 0.15f
                else -> -0.35f
            }
        } else {
            0.55f
        }

        val albumBonus = if (target.album.isNotBlank() &&
            !target.album.equals("Unknown Album", ignoreCase = true) &&
            candidate.album.isNotBlank()
        ) {
            val albSim = SpotifyTrackMatcher.tokenAndEditSimilarity(
                SpotifyTrackMatcher.normalizeForMatch(target.album),
                SpotifyTrackMatcher.normalizeForMatch(candidate.album)
            )
            if (albSim >= 0.78f) 0.10f else 0f
        } else {
            0f
        }

        val officialChannelBonus = if (
            candidate.artist.contains("- topic", ignoreCase = true) ||
            candidate.artist.contains("vevo", ignoreCase = true) ||
            artistSim >= 0.94f
        ) 0.07f else 0f

        // Strongly reject beats, type beats, covers, karaoke, sped-up/slowed edits, remixes & tributes
        // unless the Spotify track title itself asks for that version.
        val targetLower = foldDiacritics("${target.title} ${target.album}").lowercase()
        val candLower = foldDiacritics("${candidate.title} ${candidate.artist}").lowercase()
        val unwantedTags = listOf(
            "karaoke", "cover", "instrumental", "type beat", "free beat", "beat", "remake",
            "reprod", "prod.", "prod by", "live at", "8d audio", "sped up", "speed up",
            "slowed + reverb", "slowed and reverb", "ultra slowed", "super slowed", "slowed",
            "reverb", "nightcore", "bass boosted", "mashup", "parody", "acoustic", "piano version",
            "guitar cover", "lo-fi", "lofi", "phonk", "drill remix", "remix", "bootleg",
            "tribute", "made famous", "in the style", "reaction", "tutorial", "1 hour", "loop",
            "tiktok version", "chipmunk", "pitch shifted", "acapella", "a cappella", "chopped",
            "freestyle", "rework", "flip"
        )
        var penalty = 0f
        for (tag in unwantedTags) {
            if (tag in candLower && tag !in targetLower) {
                penalty += when (tag) {
                    "type beat", "free beat", "instrumental", "karaoke", "remake", "cover",
                    "tribute", "made famous", "in the style", "sped up", "slowed", "reverb",
                    "slowed + reverb", "ultra slowed", "super slowed", "prod by", "prod." -> 0.50f
                    else -> 0.30f
                }
            }
        }

        // Strongly reject completely mismatched artists so a random beat/upload with the same title never wins
        val artistMismatchPenalty = if (targetArtists.isNotEmpty() && artistSim < 0.52f) 0.65f else 0f

        return (titleSim * 0.44f + artistSim * 0.32f + durationScore * 0.24f + albumBonus + officialChannelBonus - penalty - artistMismatchPenalty)
            .coerceIn(0f, 1f)
    }

    private fun foldDiacritics(raw: String): String =
        java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .trim()

    private fun splitArtists(raw: String): List<String> =
        raw.split(Regex("""\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|\bwith\b|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .map { SpotifyTrackMatcher.normalizeForMatch(it) }
            .filter { it.isNotBlank() && it != "unknown artist" }
            .distinct()

    fun buildCacheKey(track: Track): String {
        val spId = track.resolvedSpotifyTrackId
        if (!spId.isNullOrBlank()) return "sp_v3:$spId"
        if (!track.isrc.isNullOrBlank()) return "isrc_v3:${track.isrc.uppercase()}"
        return "txt_v3:${SpotifyTrackMatcher.normalizeForMatch(track.artist)}::${SpotifyTrackMatcher.normalizeForMatch(track.title)}"
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        const val MIN_ACCEPTABLE_SCORE = 0.62f
        const val EARLY_EXIT_CONFIDENCE = 0.90f

        fun attachMatchedVideoId(spotifyTrack: Track, matchedVideoId: String): Track = spotifyTrack.copy(
            sourceType = TrackSource.SPOTIFY_STREAM,
            youtubeVideoId = matchedVideoId,
            streamOriginNote = "Spotify"
        )
    }
}
