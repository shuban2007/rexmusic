package com.rexmusic.app.domain.library

import com.rexmusic.app.domain.model.Track
import kotlin.math.abs

/**
 * Pure, account-isolated liked-state index & reconciliation engine shared by:
 * - Full Player & Mini Player (`RexPlaybackManager`)
 * - Android media notification (`MusicPlaybackService`)
 * - Home Screen widgets (`RexWidgetUpdateCoordinator`)
 * - Catalog/Library/Home/Search/Artist rows (`OnlineMusicViewModel`)
 *
 * Guarantees:
 * - Merges `spotify_track_likes` (`SYNCED` + `PENDING_ADD`, minus `PENDING_REMOVE`) with
 *   `spotify_track_candidates` (`__liked_songs__`) so newly liked, offline-queued, and
 *   already-synced historical likes stay 100% consistent.
 * - Matches exact IDs (`sp:<id>`, `<id>`, YouTube `videoId`) AND safely matches alternate
 *   editions (e.g. Remastered / Deluxe / Explicit / Single / Deezer fallback IDs) by normalized
 *   core title + primary artist with a ±8s duration guard — while keeping Remixes, Live,
 *   Acoustic, Slowed, Sped Up, Instrumental, and Cover versions strictly distinct!
 */
object LikedStateSyncEngine {

    private const val DURATION_TOLERANCE_MS = 8_000L

    data class LikedTrackRef(
        val id: String,
        val title: String,
        val artist: String,
        val durationMs: Long = 0L
    )

    data class LikedStateSnapshot(
        val spotifyAccountId: String = "",
        val spotifyIds: Set<String> = emptySet(),
        val spotifyPendingRemoveIds: Set<String> = emptySet(),
        val spotifyByNormalizedKey: Map<String, List<LikedTrackRef>> = emptyMap(),
        val youtubeIds: Set<String> = emptySet(),
        val youtubeByNormalizedKey: Map<String, List<LikedTrackRef>> = emptyMap()
    ) {
        companion object {
            val EMPTY = LikedStateSnapshot()
        }
    }

    private val SAFE_EDITION_REGEX = Regex(
        """\s*[\(\[]\s*(?:remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|deluxe(?:\s+edition)?|super\s+deluxe|expanded(?:\s+edition)?|special\s+edition|bonus\s+track(?:\s+version)?|anniversary(?:\s+edition)?|explicit|clean|album\s+version|single\s+version|radio\s+edit|audio|official\s+(?:audio|video|music\s+video|lyric\s+video)|lyrics?|feat\.?[^\)\]]*|ft\.?[^\)\]]*|with\s+[^\)\]]*)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_EDITION_DASH_REGEX = Regex(
        """\s+-\s+(?:remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|deluxe(?:\s+edition)?|bonus\s+track(?:\s+version)?|single(?:\s+version)?|radio\s+edit|album\s+version|explicit|clean|from\s+[^-]+)$""",
        RegexOption.IGNORE_CASE
    )
    private val INLINE_FEAT_REGEX = Regex("""\s+(?:feat\.?|ft\.?)\s+.*$""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")

    // Distinctive recording tags that MUST keep tracks separate so remixes/live/slowed never false-match originals.
    private val DISTINCT_VERSION_TAGS = listOf(
        "remix",
        "slowed",
        "sped up",
        "speed up",
        "nightcore",
        "reverb",
        "acoustic",
        "live",
        "instrumental",
        "karaoke",
        "demo",
        "cover",
        "vip",
        "flip",
        "mashup",
        "edit",
        "stripped",
        "unplugged",
        "orchestral",
        "extended"
    )

    fun normalizeTrackCoreTitle(rawTitle: String): String {
        var cleaned = rawTitle.trim()
        if (cleaned.isBlank()) return ""
        // Strip safe edition markers while preserving distinctive tags like (Remix) / (Slowed) / (Live)
        cleaned = SAFE_EDITION_REGEX.replace(cleaned, " ")
        cleaned = TRAILING_EDITION_DASH_REGEX.replace(cleaned, "")
        cleaned = INLINE_FEAT_REGEX.replace(cleaned, "")
        // Preserve distinctive version words if present
        val lower = cleaned.lowercase()
        val core = NON_ALNUM_REGEX.replace(lower, " ").trim()
        return core
    }

    fun buildNormalizedKey(title: String, artist: String): String {
        val normTitle = normalizeTrackCoreTitle(title)
        val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(artist)
            .lowercase()
            .let { NON_ALNUM_REGEX.replace(it, " ").trim() }
        if (normTitle.length < 2 || primaryArtist.length < 2) return ""
        return "$normTitle|$primaryArtist"
    }

    private fun hasConflictingVersionTag(titleA: String, titleB: String): Boolean {
        val a = titleA.lowercase()
        val b = titleB.lowercase()
        for (tag in DISTINCT_VERSION_TAGS) {
            if (tag == "edit" && ("radio edit" in a || "radio edit" in b)) continue
            val inA = Regex("""\b${Regex.escape(tag)}\b""").containsMatchIn(a)
            val inB = Regex("""\b${Regex.escape(tag)}\b""").containsMatchIn(b)
            if (inA != inB) return true
        }
        return false
    }

    private fun durationCompatible(durA: Long, durB: Long): Boolean {
        if (durA <= 0L || durB <= 0L) return true
        return abs(durA - durB) <= DURATION_TOLERANCE_MS
    }

    fun buildSnapshot(
        spotifyAccountId: String,
        spotifyCandidateRefs: List<LikedTrackRef>,
        spotifySyncedOrPendingAddRefs: List<LikedTrackRef>,
        spotifyPendingRemoveIds: Set<String>,
        youtubeLikedRefs: List<LikedTrackRef>
    ): LikedStateSnapshot {
        val cleanRemovals = spotifyPendingRemoveIds
            .map { it.removePrefix("sp:").removePrefix("spotify:track:").trim() }
            .filter { it.isNotBlank() }
            .toSet()

        val spIdSet = LinkedHashSet<String>()
        val spKeyMap = LinkedHashMap<String, MutableList<LikedTrackRef>>()

        fun addSpotifyRef(ref: LikedTrackRef) {
            val cleanId = ref.id.removePrefix("sp:").removePrefix("spotify:track:").trim()
            if (cleanId.isBlank() || cleanId in cleanRemovals) return
            spIdSet.add(cleanId)
            val key = buildNormalizedKey(ref.title, ref.artist)
            if (key.isNotBlank()) {
                val list = spKeyMap.getOrPut(key) { mutableListOf() }
                if (list.none { it.id == cleanId }) {
                    list.add(ref.copy(id = cleanId))
                }
            }
        }

        // Authoritative sync table first, then playlist candidates cache
        spotifySyncedOrPendingAddRefs.forEach(::addSpotifyRef)
        spotifyCandidateRefs.forEach(::addSpotifyRef)

        val ytIdSet = LinkedHashSet<String>()
        val ytKeyMap = LinkedHashMap<String, MutableList<LikedTrackRef>>()

        for (ref in youtubeLikedRefs) {
            val cleanId = ref.id.trim()
            if (cleanId.isBlank()) continue
            ytIdSet.add(cleanId)
            val key = buildNormalizedKey(ref.title, ref.artist)
            if (key.isNotBlank()) {
                val list = ytKeyMap.getOrPut(key) { mutableListOf() }
                if (list.none { it.id == cleanId }) {
                    list.add(ref.copy(id = cleanId))
                }
            }
        }

        return LikedStateSnapshot(
            spotifyAccountId = spotifyAccountId,
            spotifyIds = spIdSet,
            spotifyPendingRemoveIds = cleanRemovals,
            spotifyByNormalizedKey = spKeyMap,
            youtubeIds = ytIdSet,
            youtubeByNormalizedKey = ytKeyMap
        )
    }

    fun findMatchingSpotifyLikedId(
        snapshot: LikedStateSnapshot,
        rawTrackId: String?,
        title: String,
        artist: String,
        durationMs: Long = 0L
    ): String? {
        val cleanId = rawTrackId?.removePrefix("sp:")?.removePrefix("spotify:track:")?.trim().orEmpty()
        if (cleanId.isNotBlank() && cleanId in snapshot.spotifyPendingRemoveIds) {
            return null
        }
        if (cleanId.isNotBlank() && cleanId in snapshot.spotifyIds) {
            return cleanId
        }
        val key = buildNormalizedKey(title, artist)
        if (key.isBlank()) return null
        val candidates = snapshot.spotifyByNormalizedKey[key] ?: return null
        return candidates.firstOrNull { ref ->
            !hasConflictingVersionTag(title, ref.title) &&
                durationCompatible(durationMs, ref.durationMs)
        }?.id
    }

    fun findMatchingYouTubeLikedId(
        snapshot: LikedStateSnapshot,
        rawVideoId: String?,
        title: String,
        artist: String,
        durationMs: Long = 0L
    ): String? {
        val cleanId = rawVideoId?.trim().orEmpty()
        if (cleanId.isNotBlank() && cleanId in snapshot.youtubeIds) {
            return cleanId
        }
        val key = buildNormalizedKey(title, artist)
        if (key.isBlank()) return null
        val candidates = snapshot.youtubeByNormalizedKey[key] ?: return null
        return candidates.firstOrNull { ref ->
            !hasConflictingVersionTag(title, ref.title) &&
                durationCompatible(durationMs, ref.durationMs)
        }?.id
    }

    fun isSpotifyTrackLiked(
        snapshot: LikedStateSnapshot,
        rawTrackId: String?,
        title: String,
        artist: String,
        durationMs: Long = 0L
    ): Boolean = findMatchingSpotifyLikedId(snapshot, rawTrackId, title, artist, durationMs) != null

    fun isYouTubeTrackLiked(
        snapshot: LikedStateSnapshot,
        rawVideoId: String?,
        title: String,
        artist: String,
        durationMs: Long = 0L
    ): Boolean = findMatchingYouTubeLikedId(snapshot, rawVideoId, title, artist, durationMs) != null

    /**
     * Returns validated liked state for online tracks (`Spotify` / `YouTube Music`), or `null` for
     * pure local offline tracks (whose `isFavorite` stays strictly driven by Room `tracks.isFavorite`).
     */
    fun resolveOnlineTrackLikedState(snapshot: LikedStateSnapshot, track: Track): Boolean? = when {
        track.isSpotifyStream -> isSpotifyTrackLiked(
            snapshot = snapshot,
            rawTrackId = track.resolvedSpotifyTrackId,
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs
        )
        track.isOnlineStream && !track.resolvedYoutubeVideoId.isNullOrBlank() -> isYouTubeTrackLiked(
            snapshot = snapshot,
            rawVideoId = track.resolvedYoutubeVideoId,
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs
        )
        else -> null
    }
}
