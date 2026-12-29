package com.rexmusic.app.data.spotify

import com.rexmusic.app.domain.model.Track
import java.text.Normalizer
import kotlin.math.abs

data class MatchValidationCandidate(
    val videoId: String,
    val title: String,
    val artist: String,
    val uploader: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val description: String = "",
    val sourceLabel: String = "yt-dlp"
)

data class MatchValidationResult(
    val accepted: Boolean,
    val score: Float,
    val reason: String
)

/**
 * Strict validation engine ensuring Spotify-session audio playback via yt-dlp matches the exact
 * studio version requested — rejecting sped-up/slowed edits, live recordings, remixes, covers,
 * karaoke, instrumentals, type beats, fan edits, music videos with intro skits, and wrong artists.
 */
object SpotifyMatchValidationEngine {

    const val MIN_ACCEPTED_SCORE = 0.72f
    const val EARLY_EXIT_CONFIDENCE = 0.92f

    private val COMBINING_MARKS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val FEAT_BRACKET_REGEX = Regex(
        """\s*[\(\[](?:feat\.?|ft\.?|featuring)\s+[^)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val NOISE_BRACKET_REGEX = Regex(
        """\s*[\(\[](?:official\s+(?:audio|lyric(?:s)?\s+video|music\s+audio)|audio|explicit|clean|hq|hd|4k|lyrics?|visualizer|remaster(?:ed)?(?:\s+\d{4})?|mono|stereo|album\s+version|original\s+mix)[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_TAIL_REGEX = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*""", RegexOption.IGNORE_CASE)
    private val DASH_REMASTER_REGEX = Regex("""\s+-\s+(?:remaster(?:ed)?(?:\s+\d{4})?|official\s+audio|audio)$""", RegexOption.IGNORE_CASE)
    private val ARTIST_SPLIT_REGEX = Regex("""\s*(?:,|&|/|\bfeat\.?\b|\bft\.?\b|\bwith\b|\bx\b)\s*""", RegexOption.IGNORE_CASE)

    /** Modifiers that MUST match between Spotify target and candidate (hard-reject if extra in candidate). */
    private val HARD_VERSION_MODIFIERS = listOf(
        "sped up", "speed up", "ultra slowed", "super slowed", "slowed + reverb",
        "slowed and reverb", "slowed", "reverb", "nightcore", "karaoke", "cover",
        "instrumental", "type beat", "free beat", "remake", "reprod", "prod by",
        "prod.", "8d audio", "8d", "bass boosted", "mashup", "parody", "tribute",
        "made famous", "in the style", "bootleg", "chopped", "loop", "1 hour",
        "reaction", "tutorial", "tiktok", "shorts", "chipmunk", "pitch shifted",
        "acapella", "a cappella", "lofi", "lo-fi", "phonk", "acoustic",
        "unplugged", "piano version", "guitar cover", "orchestral", "remix",
        "live at", "live from", "live", "demo", "freestyle", "rework", "flip",
        "extended", "radio edit", "music video", "official video", "official music video",
        "beat"
    )

    private val VERSION_SENSITIVE_KEYWORDS = listOf(
        "sped up", "slowed", "remix", "live", "acoustic", "instrumental",
        "deluxe", "radio edit", "extended", "unplugged", "demo", "remaster"
    )

    fun foldDiacritics(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS_REGEX, "")
            .trim()

    /**
     * Strips ONLY non-version noise (`feat.`, `[Official Audio]`, `[Explicit]`, `Remastered YYYY`)
     * while strictly preserving version words (`Live`, `Slowed`, `Sped Up`, `Remix`, `Acoustic`, etc.).
     */
    fun stripNonVersionNoise(raw: String): String = raw
        .replace(FEAT_BRACKET_REGEX, "")
        .replace(NOISE_BRACKET_REGEX, "")
        .replace(DASH_REMASTER_REGEX, "")
        .replace(FEAT_TAIL_REGEX, "")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifBlank { raw.trim() }

    fun validate(target: Track, candidate: MatchValidationCandidate): MatchValidationResult {
        if (candidate.videoId.isBlank()) {
            return MatchValidationResult(false, 0f, "Missing candidate video ID")
        }

        val targetRawLower = foldDiacritics("${target.title} ${target.album}").lowercase()
        val candTitleLower = foldDiacritics(candidate.title).lowercase()
        val candMetaLower = foldDiacritics("${candidate.title} ${candidate.artist} ${candidate.uploader}").lowercase()

        // 1. Hard version-modifier parity gate
        for (mod in HARD_VERSION_MODIFIERS) {
            val regex = Regex("""\b${Regex.escape(mod)}\b""")
            val inCand = if (mod == "beat" || mod == "prod." || mod == "prod by" || mod == "live") {
                regex.containsMatchIn(candTitleLower)
            } else {
                regex.containsMatchIn(candMetaLower)
            }
            if (inCand && !regex.containsMatchIn(targetRawLower)) {
                return MatchValidationResult(false, 0f, "Rejected unwanted modifier \"$mod\" in \"${candidate.title}\"")
            }
        }

        // 2. Title similarity (exact diacritic-folded match; NO blind startsWith boost!)
        val targetCleanTitle = SpotifyTrackMatcher.normalizeForMatch(stripNonVersionNoise(target.title))
            .ifBlank { SpotifyTrackMatcher.normalizeForMatch(target.title) }
        val candTitleForCompare = stripLeadingArtistPrefix(
            rawCandidateTitle = stripNonVersionNoise(candidate.title),
            targetArtistsRaw = target.artist
        )
        val candCleanTitle = SpotifyTrackMatcher.normalizeForMatch(candTitleForCompare)
            .ifBlank { SpotifyTrackMatcher.normalizeForMatch(candidate.title) }
        val titleSim = if (targetCleanTitle == candCleanTitle) {
            1.0f
        } else {
            SpotifyTrackMatcher.tokenAndEditSimilarity(targetCleanTitle, candCleanTitle)
        }
        if (titleSim < 0.72f) {
            return MatchValidationResult(false, 0f, "Title mismatch ($titleSim): \"$targetCleanTitle\" vs \"$candCleanTitle\"")
        }

        // 3. Multi-artist & official uploader verification (never trust artist text inside random video title)
        val isTopicChannel = candidate.uploader.trim().endsWith("- Topic", ignoreCase = true) ||
            candidate.artist.trim().endsWith("- Topic", ignoreCase = true) ||
            candidate.description.contains("Provided to YouTube", ignoreCase = true)
        val isVevoOrOfficial = candidate.uploader.contains("VEVO", ignoreCase = true) ||
            candidate.artist.contains("VEVO", ignoreCase = true)

        val targetArtists = splitNormalizedArtists(target.artist)
        val candArtistFieldClean = listOf(candidate.artist, candidate.uploader)
            .filter { it.isNotBlank() }
            .joinToString(", ") {
                it.replace(Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""vevo$""", RegexOption.IGNORE_CASE), "")
                    .trim()
            }
        val candArtists = splitNormalizedArtists(candArtistFieldClean)

        val artistSim = if (targetArtists.isEmpty()) {
            0.65f
        } else {
            var best = 0f
            for (ta in targetArtists) {
                for (ca in candArtists) {
                    best = maxOf(best, SpotifyTrackMatcher.tokenAndEditSimilarity(ta, ca))
                    if (ta.length >= 4 && (ca == ta || ca.startsWith("$ta ") || ca.endsWith(" $ta"))) {
                        best = maxOf(best, 0.94f)
                    }
                }
            }
            best
        }
        if (targetArtists.isNotEmpty() && artistSim < 0.60f) {
            return MatchValidationResult(false, 0f, "Artist mismatch ($artistSim): \"${target.artist}\" vs \"$candArtistFieldClean\"")
        }

        // 4. Strict duration sanity gate (blocks music videos with skits, radio edits, sped-up/slowed!)
        val durationScore = if (target.durationMs > 0L && candidate.durationMs > 0L) {
            val diff = abs(target.durationMs - candidate.durationMs)
            val isVerifiedOfficial = isTopicChannel || isVevoOrOfficial
            when {
                diff <= 3_000L -> 1.0f
                diff <= 6_000L -> 0.85f
                diff <= 10_000L -> 0.45f
                diff <= 14_000L && isVerifiedOfficial && titleSim >= 0.96f && artistSim >= 0.90f -> 0.25f
                else -> return MatchValidationResult(
                    false,
                    0f,
                    "Duration mismatch (${diff / 1000L}s): target=${target.durationMs / 1000L}s vs cand=${candidate.durationMs / 1000L}s"
                )
            }
        } else {
            0.50f
        }

        // 5. Bonuses for official audio releases, matching album, and matching requested version modifiers
        val officialBonus = when {
            isTopicChannel -> 0.12f
            isVevoOrOfficial -> 0.06f
            else -> 0f
        }
        val albumBonus = if (target.album.isNotBlank() &&
            !target.album.equals("Unknown Album", ignoreCase = true) &&
            candidate.album.isNotBlank()
        ) {
            val albSim = SpotifyTrackMatcher.tokenAndEditSimilarity(
                SpotifyTrackMatcher.normalizeForMatch(target.album),
                SpotifyTrackMatcher.normalizeForMatch(candidate.album)
            )
            if (albSim >= 0.80f) 0.10f else 0f
        } else 0f

        var versionMatchBonus = 0f
        for (kw in VERSION_SENSITIVE_KEYWORDS) {
            if (kw in targetRawLower && kw in candTitleLower) {
                versionMatchBonus += 0.06f
            }
        }

        val totalScore = (titleSim * 0.42f + artistSim * 0.30f + durationScore * 0.28f + officialBonus + albumBonus + versionMatchBonus)
            .coerceIn(0f, 1f)

        return if (totalScore >= MIN_ACCEPTED_SCORE) {
            MatchValidationResult(true, totalScore, "Validated (${(totalScore * 100).toInt()}%) via ${candidate.sourceLabel}")
        } else {
            MatchValidationResult(false, totalScore, "Below threshold (${(totalScore * 100).toInt()}% < ${(MIN_ACCEPTED_SCORE * 100).toInt()}%)")
        }
    }

    private fun stripLeadingArtistPrefix(rawCandidateTitle: String, targetArtistsRaw: String): String {
        val dashIdx = rawCandidateTitle.indexOf(" - ")
        if (dashIdx <= 0) return rawCandidateTitle
        val prefixNorm = SpotifyTrackMatcher.normalizeForMatch(rawCandidateTitle.substring(0, dashIdx))
        val targetArtists = splitNormalizedArtists(targetArtistsRaw)
        val matchesArtist = targetArtists.any { ta ->
            prefixNorm == ta || (ta.length >= 3 && ta in prefixNorm)
        }
        return if (matchesArtist) {
            rawCandidateTitle.substring(dashIdx + 3).trim().ifBlank { rawCandidateTitle }
        } else {
            rawCandidateTitle
        }
    }

    private fun splitNormalizedArtists(raw: String): List<String> =
        raw.split(ARTIST_SPLIT_REGEX)
            .map { SpotifyTrackMatcher.normalizeForMatch(it) }
            .filter { it.isNotBlank() && it != "unknown artist" }
            .distinct()
}
