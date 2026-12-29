package com.rexmusic.app.data.spotify

import com.rexmusic.app.data.lyrics.MetadataNormalizer
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Deterministic metadata fuzzy matcher comparing Spotify track metadata against local RexMusic tracks.
 */
object SpotifyTrackMatcher {

    data class LocalMatchEvaluation(
        val matchedTrack: Track?,
        val status: MatchStatus,
        val confidence: Float,
        val notes: String
    )

    fun evaluateAgainstLocalLibrary(
        candidate: SpotifyTrackCandidate,
        localTracks: List<Track>
    ): LocalMatchEvaluation {
        if (localTracks.isEmpty()) {
            return LocalMatchEvaluation(
                matchedTrack = null,
                status = MatchStatus.READY_TO_DOWNLOAD,
                confidence = 0f,
                notes = "No local audio match; ready for authorized backend acquisition"
            )
        }

        val targetTitle = normalizeForMatch(MetadataNormalizer.normalizeTitle(candidate.title))
        val targetArtist = normalizeForMatch(MetadataNormalizer.normalizeArtist(candidate.artist))

        var bestTrack: Track? = null
        var bestScore = 0f

        for (local in localTracks) {
            val localTitle = normalizeForMatch(MetadataNormalizer.normalizeTitle(local.title))
            val localArtist = normalizeForMatch(MetadataNormalizer.normalizeArtist(local.artist))

            val titleSim = tokenAndEditSimilarity(targetTitle, localTitle)
            if (titleSim < 0.45f) continue

            val artistSim = tokenAndEditSimilarity(targetArtist, localArtist)
            val durationScore = if (candidate.durationMs > 0L && local.durationMs > 0L) {
                val diffMs = abs(candidate.durationMs - local.durationMs)
                when {
                    diffMs <= 2500L -> 1.0f
                    diffMs <= 6000L -> 0.8f
                    diffMs <= 12000L -> 0.45f
                    else -> 0.1f
                }
            } else 0.7f

            val total = (titleSim * 0.52f + artistSim * 0.33f + durationScore * 0.15f).coerceIn(0f, 1f)
            if (total > bestScore) {
                bestScore = total
                bestTrack = local
            }
        }

        return when {
            bestTrack != null && bestScore >= 0.88f -> LocalMatchEvaluation(
                matchedTrack = bestTrack,
                status = MatchStatus.EXACT_LOCAL,
                confidence = bestScore,
                notes = "Matched local file: ${bestTrack.title}"
            )
            bestTrack != null && bestScore >= 0.66f -> LocalMatchEvaluation(
                matchedTrack = bestTrack,
                status = MatchStatus.FUZZY_LOCAL,
                confidence = bestScore,
                notes = "Close local match (${(bestScore * 100).toInt()}%): ${bestTrack.title}"
            )
            else -> LocalMatchEvaluation(
                matchedTrack = null,
                status = MatchStatus.READY_TO_DOWNLOAD,
                confidence = bestScore,
                notes = "Not in local library; ready for backend queue"
            )
        }
    }

    internal fun normalizeForMatch(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    internal fun tokenAndEditSimilarity(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f

        val tokensA = a.split(' ').filter { it.isNotBlank() }.toSet()
        val tokensB = b.split(' ').filter { it.isNotBlank() }.toSet()
        val intersection = tokensA.intersect(tokensB).size.toFloat()
        val union = tokensA.union(tokensB).size.coerceAtLeast(1).toFloat()
        val jaccard = intersection / union
        val editSim = levenshteinSimilarity(a, b)
        val jwSim = jaroWinklerSimilarity(a, b)

        return maxOf(jaccard * 0.55f + editSim * 0.45f, editSim, jwSim * 0.96f)
    }

    internal fun levenshteinSimilarity(a: String, b: String): Float {
        if (a == b) return 1f
        val maxLen = max(a.length, b.length).coerceAtLeast(1)
        val dist = levenshteinDistance(a, b)
        return (1f - dist.toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
    }

    internal fun jaroWinklerSimilarity(s1: String, s2: String): Float {
        if (s1 == s2) return 1f
        if (s1.isEmpty() || s2.isEmpty()) return 0f

        val matchDistance = (max(s1.length, s2.length) / 2 - 1).coerceAtLeast(0)
        val s1Matches = BooleanArray(s1.length)
        val s2Matches = BooleanArray(s2.length)
        var matches = 0

        for (i in s1.indices) {
            val start = max(0, i - matchDistance)
            val end = min(i + matchDistance + 1, s2.length)
            for (j in start until end) {
                if (s2Matches[j] || s1[i] != s2[j]) continue
                s1Matches[i] = true
                s2Matches[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0f

        var transpositions = 0
        var k = 0
        for (i in s1.indices) {
            if (!s1Matches[i]) continue
            while (!s2Matches[k]) k++
            if (s1[i] != s2[k]) transpositions++
            k++
        }

        val m = matches.toFloat()
        val jaro = ((m / s1.length) + (m / s2.length) + ((m - transpositions / 2f) / m)) / 3f
        var prefix = 0
        val maxPrefix = minOf(4, s1.length, s2.length)
        while (prefix < maxPrefix && s1[prefix] == s2[prefix]) {
            prefix++
        }
        return (jaro + prefix * 0.1f * (1f - jaro)).coerceIn(0f, 1f)
    }

    internal fun levenshteinDistance(s: String, t: String): Int {
        val m = s.length
        val n = t.length
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (s[i - 1] == t[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }
}
