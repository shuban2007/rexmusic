package com.rexmusic.app.domain.library

import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.ArtistSummary
import com.rexmusic.app.domain.model.GenreTrackSortMode
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.Track
import java.io.File
import java.net.URI
import java.text.Normalizer
import kotlin.math.abs

/**
 * Unified library metadata normalization, deduplication, primary-artist resolution,
 * collaboration/feature matching, and album track-order engine modeled after Spotify's Library model.
 */
object LibraryMetadataEngine {

    // Known band/artist names whose canonical stage name intentionally contains a comma or "&"
    private val KNOWN_COMMA_OR_AMP_ARTISTS = listOf(
        "Tyler, The Creator",
        "Crosby, Stills & Nash",
        "Crosby, Stills, Nash & Young",
        "Earth, Wind & Fire",
        "Emerson, Lake & Palmer",
        "Peter, Bjorn and John",
        "Blood, Sweat & Tears",
        "Simon & Garfunkel",
        "Hall & Oates",
        "Daryl Hall & John Oates",
        "Florence + The Machine",
        "Portugal. The Man",
        "Mumford & Sons",
        "Angus & Julia Stone",
        "Kool & The Gang",
        "Tegan and Sara",
        "Brooks & Dunn",
        "Of Mice & Men",
        "Above & Beyond"
    )

    private val KNOWN_CANONICAL_LOWER_MAP: Map<String, String> =
        KNOWN_COMMA_OR_AMP_ARTISTS.associateBy { it.lowercase() }

    private val FEATURE_IN_TITLE_REGEX = Regex(
        """[\(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^\)\]]+)[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val COLLAB_SPLIT_REGEX = Regex(
        """\s*(?:\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b|\bvs\.?\b|\s+x\s+|\s+×\s+|;|\s*/\s*|\s*&\s*|\s*\+\s*)\s*""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_PAREN_FEATURE_REGEX = Regex(
        """\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|with).*?[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val DEDUP_NOISE_BRACKETS_REGEX = Regex(
        """\s*[\(\[]\s*(?:official\s*(?:music\s*)?(?:video|audio|visualizer|lyric\s*video)|lyrics?|explicit|clean|remastered?(?:\s+\d{4})?)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val DEDUP_NOISE_DASH_REGEX = Regex(
        """\s*[-–—]\s*(?:\d{4}\s*remaster(?:ed)?|remastered\s*\d{0,4}|official\s*(?:audio|video)|explicit)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val ACRONYM_DOTS_REGEX = Regex("""\b([a-zA-Z])\.(?=[a-zA-Z])""")

    private val WHITESPACE_REGEX = Regex("""\s+""")

    private val NOISE_ARTISTS = setOf(
        "",
        "unknown",
        "unknown artist",
        "<unknown>",
        "various",
        "various artists",
        "va",
        "spotify"
    )

    private val NOISE_ALBUMS = setOf(
        "",
        "unknown",
        "unknown album",
        "<unknown>",
        "rexmusic downloads"
    )

    fun cleanDisplayText(raw: String?): String =
        raw.orEmpty()
            .replace('\u00A0', ' ')
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    fun normalizeMatchKey(raw: String?): String {
        val decomposed = Normalizer.normalize(cleanDisplayText(raw), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .replace(ACRONYM_DOTS_REGEX, "$1")
            .lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    fun normalizeDeduplicationTitleKey(title: String?): String {
        val cleaned = cleanDisplayText(title)
            .replace(TRAILING_PAREN_FEATURE_REGEX, "")
            .replace(DEDUP_NOISE_BRACKETS_REGEX, "")
            .replace(DEDUP_NOISE_DASH_REGEX, "")
        val normalized = normalizeMatchKey(cleaned)
        return normalized.ifBlank { normalizeMatchKey(title) }
    }

    /**
     * Resolves a single canonical Main Artist for an artist credit or album artist string,
     * stripping secondary collaborations & features (e.g. "The Weeknd, Playboi Carti" -> "The Weeknd").
     * Preserves canonical comma-bearing stage names like "Tyler, The Creator".
     */
    fun extractPrimaryArtist(rawArtist: String, rawAlbumArtist: String = ""): String {
        val cleanedAlbumArtist = cleanDisplayText(rawAlbumArtist)
        if (cleanedAlbumArtist.lowercase() !in NOISE_ARTISTS) {
            return parseFirstCreditedArtist(cleanedAlbumArtist)
        }
        val cleanedArtist = cleanDisplayText(rawArtist)
        if (cleanedArtist.lowercase() in NOISE_ARTISTS) {
            return "Unknown Artist"
        }
        return parseFirstCreditedArtist(cleanedArtist)
    }

    private fun parseFirstCreditedArtist(raw: String): String {
        val stripped = cleanDisplayText(raw)
            .replace(TRAILING_PAREN_FEATURE_REGEX, "")
            .trim()
        if (stripped.isBlank()) return "Unknown Artist"

        val exactKnown = KNOWN_CANONICAL_LOWER_MAP[stripped.lowercase()]
        if (exactKnown != null) return exactKnown

        for (known in KNOWN_COMMA_OR_AMP_ARTISTS) {
            if (stripped.startsWith(known, ignoreCase = true)) {
                val tail = stripped.substring(known.length).trimStart()
                if (tail.isEmpty() || tail.startsWith(",") || tail.startsWith("feat", ignoreCase = true) ||
                    tail.startsWith("ft", ignoreCase = true) || tail.startsWith("&") || tail.startsWith("+") ||
                    tail.startsWith("with", ignoreCase = true) || tail.startsWith("x ", ignoreCase = true)
                ) {
                    return known
                }
            }
        }

        // First split on explicit collaboration markers (feat., ft., with, &, x, /, ;)
        val primarySegment = stripped.split(COLLAB_SPLIT_REGEX, limit = 2).firstOrNull().orEmpty().trim()
        // Then take lead comma-separated artist if not whitelisted above
        val commaSplit = primarySegment.split(',', limit = 2).firstOrNull().orEmpty().trim()
        return commaSplit.ifBlank { stripped }
    }

    /**
     * Extracts every credited artist on a track (Primary Artist + Album Artist + Collaborators + Title Features),
     * preserving known comma-containing names like "Tyler, The Creator".
     */
    fun extractAllArtists(track: Track): List<String> =
        extractAllArtists(track.artist, track.albumArtist, track.title)

    fun extractAllArtists(rawArtist: String, rawAlbumArtist: String = "", trackTitle: String = ""): List<String> {
        val result = linkedMapOf<String, String>()

        fun addSegment(segmentRaw: String) {
            var remaining = cleanDisplayText(segmentRaw)
            if (remaining.lowercase() in NOISE_ARTISTS) return

            // Protect whitelisted artist names before splitting
            val protectedTokens = mutableMapOf<String, String>()
            for ((idx, known) in KNOWN_COMMA_OR_AMP_ARTISTS.withIndex()) {
                val regex = Regex(Regex.escape(known), RegexOption.IGNORE_CASE)
                if (regex.containsMatchIn(remaining)) {
                    val token = "__KNOWN_ARTIST_${idx}__"
                    protectedTokens[token] = known
                    remaining = regex.replace(remaining, token)
                }
            }

            // Replace parenthesized feature wrappers with delimiter commas so inner names are extracted cleanly
            remaining = remaining
                .replace(Regex("""[\(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s*""", RegexOption.IGNORE_CASE), ", ")
                .replace(')', ',')
                .replace(']', ',')

            remaining
                .split(COLLAB_SPLIT_REGEX)
                .flatMap { it.split(',') }
                .map { cleanDisplayText(it) }
                .forEach { piece ->
                    val restored = protectedTokens[piece] ?: piece
                    val key = normalizeMatchKey(restored)
                    if (key.isNotBlank() && restored.lowercase() !in NOISE_ARTISTS) {
                        result.putIfAbsent(key, restored)
                    }
                }
        }

        addSegment(rawAlbumArtist)
        addSegment(rawArtist)
        FEATURE_IN_TITLE_REGEX.findAll(trackTitle).forEach { match ->
            addSegment(match.groupValues[1])
        }

        return result.values.toList().ifEmpty { listOf("Unknown Artist") }
    }

    fun matchesArtist(track: Track, artistName: String): Boolean {
        val targetKey = normalizeMatchKey(artistName)
        if (targetKey.isBlank()) return false
        return extractAllArtists(track).any { normalizeMatchKey(it) == targetKey }
    }

    /**
     * Groups tracks into unique Main Artists only (zero collaboration/feature duplicates in Artists tab).
     * Each artist's trackCount includes both lead tracks and all features/collaborations across the library.
     */
    fun buildArtists(tracks: List<Track>): List<ArtistSummary> {
        val uniqueTracks = deduplicateTracks(tracks)
        if (uniqueTracks.isEmpty()) return emptyList()

        val primaryBuckets = linkedMapOf<String, MutableList<Track>>()
        val displayNamesByKey = mutableMapOf<String, String>()

        for (track in uniqueTracks) {
            val primary = extractPrimaryArtist(track.artist, track.albumArtist)
            val key = normalizeMatchKey(primary).ifBlank { "unknownartist" }
            displayNamesByKey.putIfAbsent(key, primary)
            // Prefer mixed-case capitalization over ALL-CAPS / all-lowercase variants
            val cur = displayNamesByKey[key].orEmpty()
            if (isBetterDisplayCasing(primary, cur)) {
                displayNamesByKey[key] = primary
            }
            primaryBuckets.getOrPut(key) { mutableListOf() }.add(track)
        }

        // Index all tracks per artist credit key once so track/album counts include collaborations in O(N)
        val allAppearanceBuckets = mutableMapOf<String, MutableList<Track>>()
        for (track in uniqueTracks) {
            val creditedKeys = extractAllArtists(track).map { normalizeMatchKey(it) }.distinct()
            for (cKey in creditedKeys) {
                if (cKey.isNotBlank()) {
                    allAppearanceBuckets.getOrPut(cKey) { mutableListOf() }.add(track)
                }
            }
        }

        return primaryBuckets.map { (key, primaryTracks) ->
            val displayName = displayNamesByKey[key] ?: primaryTracks.first().artist
            val allAppearances = allAppearanceBuckets[key] ?: primaryTracks
            val artwork = primaryTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
                ?: allAppearances.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
            val distinctAlbums = allAppearances
                .map { normalizeMatchKey(cleanDisplayText(it.album)) }
                .filter { it.isNotBlank() && it !in NOISE_ALBUMS }
                .distinct()
                .size
                .coerceAtLeast(1)
            ArtistSummary(
                artist = displayName,
                albumCount = distinctAlbums,
                trackCount = allAppearances.size,
                artworkUri = artwork
            )
        }.sortedBy { it.artist.lowercase() }
    }

    fun tracksForArtist(tracks: List<Track>, artistName: String): List<Track> {
        val targetKey = normalizeMatchKey(artistName)
        if (targetKey.isBlank()) return emptyList()

        return deduplicateTracks(tracks)
            .filter { matchesArtist(it, artistName) }
            .sortedWith(
                compareBy<Track>(
                    // Main-artist tracks first, then featured/collab appearances
                    { if (normalizeMatchKey(extractPrimaryArtist(it.artist, it.albumArtist)) == targetKey) 0 else 1 },
                    { if (it.year > 0) -it.year else 0 },
                    { normalizeMatchKey(it.album) },
                    { if (it.discNumber > 0) it.discNumber else 1 },
                    { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE },
                    { it.title.lowercase() }
                )
            )
    }

    /**
     * Consolidates albums using normalized album name + dominant album artist (or compilation detection)
     * so featured artists on different songs of the same album never fragment one album into multiple entries.
     */
    fun buildAlbums(tracks: List<Track>): List<AlbumSummary> {
        val uniqueTracks = deduplicateTracks(tracks)
        if (uniqueTracks.isEmpty()) return emptyList()

        // First collect distinct primary artists and explicit albumArtists per normalized album name
        val artistsPerAlbumTitle = mutableMapOf<String, MutableSet<String>>()
        val explicitAlbumArtists = mutableMapOf<String, MutableMap<String, String>>()
        for (track in uniqueTracks) {
            val albumKey = normalizeMatchKey(track.album)
            if (albumKey.isBlank()) continue
            val primaryKey = normalizeMatchKey(extractPrimaryArtist(track.artist, track.albumArtist))
            artistsPerAlbumTitle.getOrPut(albumKey) { mutableSetOf() }.add(primaryKey)

            val rawAlbArtist = cleanDisplayText(track.albumArtist)
            if (rawAlbArtist.lowercase() !in NOISE_ARTISTS) {
                val canonicalAlbArtist = parseFirstCreditedArtist(rawAlbArtist)
                val aaKey = normalizeMatchKey(canonicalAlbArtist)
                if (aaKey.isNotBlank()) {
                    explicitAlbumArtists.getOrPut(albumKey) { linkedMapOf() }[aaKey] = canonicalAlbArtist
                }
            }
        }

        val grouped = linkedMapOf<Pair<String, String>, MutableList<Track>>()
        val albumDisplayTitle = mutableMapOf<Pair<String, String>, String>()
        val albumDisplayArtist = mutableMapOf<Pair<String, String>, String>()

        for (track in uniqueTracks) {
            val cleanAlbum = cleanDisplayText(track.album).ifBlank { "Unknown Album" }
            val albumKey = normalizeMatchKey(cleanAlbum).ifBlank { "unknownalbum" }
            val isExplicitVarious = track.albumArtist.equals("Various Artists", ignoreCase = true)
            val distinctPrimaryArtists = artistsPerAlbumTitle[albumKey]?.size ?: 1
            val dominantAlbumArtists = explicitAlbumArtists[albumKey]
            val hasSingleDominantAlbumArtist = dominantAlbumArtists?.size == 1 && albumKey !in NOISE_ALBUMS
            val isCompilation = isExplicitVarious ||
                (distinctPrimaryArtists >= 3 && albumKey !in NOISE_ALBUMS && dominantAlbumArtists.isNullOrEmpty())

            val resolvedArtist = when {
                isCompilation -> "Various Artists"
                hasSingleDominantAlbumArtist -> dominantAlbumArtists.values.first()
                else -> extractPrimaryArtist(track.artist, track.albumArtist)
            }
            val artistKey = normalizeMatchKey(resolvedArtist)
            val groupKey = albumKey to artistKey

            val existingTitle = albumDisplayTitle[groupKey]
            if (existingTitle == null || isBetterDisplayCasing(cleanAlbum, existingTitle)) {
                albumDisplayTitle[groupKey] = cleanAlbum
            }
            val existingArtist = albumDisplayArtist[groupKey]
            if (existingArtist == null || isBetterDisplayCasing(resolvedArtist, existingArtist)) {
                albumDisplayArtist[groupKey] = resolvedArtist
            }
            grouped.getOrPut(groupKey) { mutableListOf() }.add(track)
        }

        return grouped.map { (groupKey, rawItems) ->
            val items = sortAlbumTracks(rawItems)
            AlbumSummary(
                album = albumDisplayTitle[groupKey] ?: items.first().album,
                artist = albumDisplayArtist[groupKey] ?: "Unknown Artist",
                year = items.maxOfOrNull { it.year } ?: 0,
                artworkUri = items.firstOrNull { hasUsableArtworkUri(it.artworkUri) }?.artworkUri
                    ?: items.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri,
                trackCount = items.size,
                totalDurationMs = items.sumOf { it.durationMs }
            )
        }.sortedBy { it.album.lowercase() }
    }

    fun sortAlbumTracks(tracks: List<Track>): List<Track> =
        tracks.sortedWith(
            compareBy<Track>(
                { if (it.discNumber > 0) it.discNumber else 1 },
                { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE },
                { it.title.lowercase() }
            )
        )

    fun tracksForAlbum(tracks: List<Track>, albumName: String, albumArtist: String): List<Track> {
        val targetAlbumKey = normalizeMatchKey(albumName)
        val targetArtistKey = normalizeMatchKey(albumArtist)
        if (targetAlbumKey.isBlank()) return emptyList()

        val albumTitleMatches = deduplicateTracks(tracks).filter { normalizeMatchKey(it.album) == targetAlbumKey }
        if (targetArtistKey == normalizeMatchKey("Various Artists")) {
            return sortAlbumTracks(albumTitleMatches)
        }
        val exactArtistMatches = albumTitleMatches.filter { t ->
            val tPrimary = normalizeMatchKey(extractPrimaryArtist(t.artist, t.albumArtist))
            tPrimary == targetArtistKey || matchesArtist(t, albumArtist)
        }
        return sortAlbumTracks(if (exactArtistMatches.isNotEmpty()) exactArtistMatches else albumTitleMatches)
    }

    /**
     * Canonical normalized identity key for detecting duplicate tracks across SAF, MediaStore, and Downloads.
     */
    fun buildCanonicalTrackIdentity(title: String, artist: String, durationMs: Long): String {
        val cleanTitle = normalizeDeduplicationTitleKey(title)
        val primaryArtistKey = normalizeMatchKey(extractPrimaryArtist(artist))
        val durationBucket = if (durationMs > 0L) (durationMs / 3000L).toString() else "0"
        return "$cleanTitle|$primaryArtistKey|$durationBucket"
    }

    fun isSameTrackMetadata(aTitle: String, aArtist: String, aDurationMs: Long, b: Track): Boolean {
        val cleanA = normalizeDeduplicationTitleKey(aTitle)
        val cleanB = normalizeDeduplicationTitleKey(b.title)
        if (cleanA.isBlank() || cleanA != cleanB) return false

        val artistA = normalizeMatchKey(extractPrimaryArtist(aArtist))
        val artistB = normalizeMatchKey(extractPrimaryArtist(b.artist, b.albumArtist))
        val unknownKey = normalizeMatchKey("Unknown Artist")
        if (artistA.isNotBlank() && artistB.isNotBlank() &&
            artistA != unknownKey && artistB != unknownKey &&
            artistA != artistB
        ) {
            return false
        }

        if (aDurationMs > 0L && b.durationMs > 0L && abs(aDurationMs - b.durationMs) > 6000L) {
            return false
        }
        return true
    }

    fun areSameCanonicalTrack(a: Track, b: Track): Boolean {
        if (a.id > 0L && a.id == b.id) return true
        if (a.contentUri == b.contentUri && a.contentUri.isNotBlank()) return true
        if (a.contentHash.isNotBlank() && a.contentHash == b.contentHash) return true
        return isSameTrackMetadata(a.title, a.artist.ifBlank { a.albumArtist }, a.durationMs, b)
    }

    /**
     * Unified deduplication engine for Songs, Recently Played, Recently Added, Favorites, and Playlists:
     * preserves original list order while merging telemetry & choosing the richest playable track copy.
     */
    fun deduplicateTracks(tracks: List<Track>): List<Track> {
        if (tracks.size <= 1) return tracks

        val representatives = ArrayList<Track>(tracks.size)
        val indexByTitleKey = HashMap<String, MutableList<Int>>(tracks.size)
        val indexByHash = HashMap<String, Int>(tracks.size)
        val indexByUri = HashMap<String, Int>(tracks.size)

        for (candidate in tracks) {
            val uriIdx = candidate.contentUri.takeIf { it.isNotBlank() }?.let { indexByUri[it] }
            val hashIdx = candidate.contentHash.takeIf { it.isNotBlank() }?.let { indexByHash[it] }
            val titleKey = normalizeDeduplicationTitleKey(candidate.title)
            val titleMatchIdx = if (uriIdx == null && hashIdx == null && titleKey.isNotBlank()) {
                indexByTitleKey[titleKey]?.firstOrNull { existingIdx ->
                    areSameCanonicalTrack(representatives[existingIdx], candidate)
                }
            } else null

            val existingIdx = uriIdx ?: hashIdx ?: titleMatchIdx
            if (existingIdx != null) {
                val merged = mergeTrackPair(representatives[existingIdx], candidate)
                representatives[existingIdx] = merged
                if (merged.contentHash.isNotBlank()) indexByHash[merged.contentHash] = existingIdx
                if (merged.contentUri.isNotBlank()) indexByUri[merged.contentUri] = existingIdx
            } else {
                val newIdx = representatives.size
                representatives.add(candidate)
                if (candidate.contentUri.isNotBlank()) indexByUri[candidate.contentUri] = newIdx
                if (candidate.contentHash.isNotBlank()) indexByHash[candidate.contentHash] = newIdx
                if (titleKey.isNotBlank()) {
                    indexByTitleKey.getOrPut(titleKey) { mutableListOf() }.add(newIdx)
                }
            }
        }
        return representatives
    }

    fun deduplicatePlaylists(playlists: List<Playlist>): List<Playlist> {
        if (playlists.size <= 1) return playlists
        val kept = ArrayList<Playlist>(playlists.size)
        val bySpotifyId = HashMap<String, Int>()
        val byNameKey = HashMap<String, Int>()

        for (pl in playlists) {
            val spId = pl.spotifyPlaylistId?.trim()?.takeIf { it.isNotBlank() }
            val nameKey = normalizeMatchKey(pl.name)
            val existingIdx = spId?.let { bySpotifyId[it] }
                ?: nameKey.takeIf { it.isNotBlank() }?.let { byNameKey[it] }

            if (existingIdx != null) {
                val cur = kept[existingIdx]
                val winner = if (scorePlaylistRichness(pl) > scorePlaylistRichness(cur)) pl else cur
                val other = if (winner === pl) cur else pl
                val pinned = cur.isPinned || pl.isPinned
                val minPinnedAt = listOf(cur.pinnedAtMs, pl.pinnedAtMs)
                    .filter { it > 0L }
                    .minOrNull() ?: 0L
                kept[existingIdx] = winner.copy(
                    artworkUri = winner.artworkUri?.takeIf { it.isNotBlank() } ?: other.artworkUri,
                    description = winner.description.ifBlank { other.description },
                    spotifyPlaylistId = winner.spotifyPlaylistId ?: other.spotifyPlaylistId,
                    isSpotifySynced = winner.isSpotifySynced || other.isSpotifySynced,
                    isPinned = pinned,
                    pinnedAtMs = if (pinned) minPinnedAt else 0L,
                    trackCount = maxOf(winner.trackCount, other.trackCount),
                    totalDurationMs = maxOf(winner.totalDurationMs, other.totalDurationMs),
                    updatedAtMs = maxOf(cur.updatedAtMs, pl.updatedAtMs)
                )
            } else {
                val idx = kept.size
                kept.add(pl)
                if (spId != null) bySpotifyId[spId] = idx
                if (nameKey.isNotBlank()) byNameKey[nameKey] = idx
            }
        }
        return kept
    }

    fun hasUsableArtworkUri(uriStr: String?): Boolean {
        if (uriStr.isNullOrBlank()) return false
        if (!uriStr.startsWith("file:", ignoreCase = true)) return true
        return runCatching {
            val parsed = URI(uriStr)
            val f = File(parsed)
            f.exists() && f.length() > 0L
        }.getOrElse {
            val stripped = uriStr.removePrefix("file://").removePrefix("file:")
            val candidates = listOfNotNull(
                stripped,
                runCatching { java.net.URLDecoder.decode(stripped, "UTF-8") }.getOrNull()
            )
            candidates.any { path ->
                runCatching { File(path).let { it.exists() && it.length() > 0L } }.getOrDefault(false)
            }
        }
    }

    fun mergeTrackPair(a: Track, b: Track): Track {
        val preferred = if (scoreTrackQuality(b) > scoreTrackQuality(a)) b else a
        val fallback = if (preferred === b) a else b

        val mergedLastPlayed = when {
            a.lastPlayedAtMs != null && b.lastPlayedAtMs != null -> maxOf(a.lastPlayedAtMs, b.lastPlayedAtMs)
            else -> a.lastPlayedAtMs ?: b.lastPlayedAtMs
        }
        val bestArt = preferred.artworkUri?.takeIf { hasUsableArtworkUri(it) }
            ?: fallback.artworkUri?.takeIf { hasUsableArtworkUri(it) }
            ?: preferred.artworkUri
            ?: fallback.artworkUri

        val preferredArtist = cleanDisplayText(preferred.artist)
        val fallbackArtist = cleanDisplayText(fallback.artist)
        val bestArtist = if (preferredArtist.lowercase() !in NOISE_ARTISTS) {
            preferred.artist
        } else {
            fallback.artist
        }

        val preferredAlbum = cleanDisplayText(preferred.album)
        val bestAlbum = if (preferredAlbum.lowercase() !in NOISE_ALBUMS) {
            preferred.album
        } else {
            fallback.album
        }

        return preferred.copy(
            artist = bestArtist,
            album = bestAlbum,
            albumArtist = preferred.albumArtist.ifBlank { fallback.albumArtist },
            durationMs = if (preferred.durationMs > 0L) preferred.durationMs else fallback.durationMs,
            trackNumber = if (preferred.trackNumber > 0) preferred.trackNumber else fallback.trackNumber,
            discNumber = if (preferred.discNumber > 1) preferred.discNumber else fallback.discNumber,
            year = if (preferred.year > 0) preferred.year else fallback.year,
            genre = preferred.genre.ifBlank { fallback.genre },
            artworkUri = bestArt,
            dateAddedSec = maxOf(preferred.dateAddedSec, fallback.dateAddedSec),
            playCount = maxOf(a.playCount, b.playCount),
            lastPlayedAtMs = mergedLastPlayed,
            isFavorite = a.isFavorite || b.isFavorite,
            bpm = preferred.bpm ?: fallback.bpm,
            energy = preferred.energy ?: fallback.energy,
            musicalKey = preferred.musicalKey ?: fallback.musicalKey,
            introEndMs = preferred.introEndMs ?: fallback.introEndMs,
            outroStartMs = preferred.outroStartMs ?: fallback.outroStartMs,
            contentHash = preferred.contentHash.ifBlank { fallback.contentHash }
        )
    }

    fun scoreTrackQuality(track: Track): Int {
        var score = 0
        if (hasUsableArtworkUri(track.artworkUri)) score += 30
        if (!track.folderUri.isNullOrBlank()) score += 20
        if (track.folderUri == "rexmusic://downloads") score += 10
        if (track.mimeType.contains("flac", ignoreCase = true) || track.mimeType.contains("wav", ignoreCase = true)) score += 12
        if (cleanDisplayText(track.album).lowercase() !in NOISE_ALBUMS) score += 8
        if (cleanDisplayText(track.artist).lowercase() !in NOISE_ARTISTS) score += 8
        if (track.albumArtist.isNotBlank()) score += 4
        if (track.genre.isNotBlank()) score += 4
        if (track.year > 0) score += 3
        if (track.trackNumber > 0) score += 2
        if (track.isFavorite) score += 2
        score += (track.playCount.coerceAtMost(50))
        return score
    }

    private fun scorePlaylistRichness(pl: Playlist): Int {
        var score = 0
        if (pl.isPinned) score += 20
        if (pl.isSpotifySynced) score += 12
        if (!pl.artworkUri.isNullOrBlank()) score += 10
        score += pl.trackCount * 3
        return score
    }

    /**
     * Filters library tracks to any selected genres and orders them according to multi-genre sort preference.
     */
    fun filterAndSortTracksByGenres(
        tracks: List<Track>,
        selectedGenres: List<String>,
        sortMode: GenreTrackSortMode
    ): List<Track> {
        val orderedGenreKeys = selectedGenres
            .map { cleanDisplayText(it).lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
        if (orderedGenreKeys.isEmpty() || tracks.isEmpty()) return emptyList()

        val priorityMap = orderedGenreKeys.withIndex().associate { it.value to it.index }
        val filtered = tracks
            .filter { cleanDisplayText(it.genre).lowercase() in priorityMap }
            .distinctBy { it.id }

        if (filtered.isEmpty()) return emptyList()

        return when (sortMode) {
            GenreTrackSortMode.SELECTED_ORDER -> filtered.sortedWith(
                compareBy<Track>(
                    { priorityMap[cleanDisplayText(it.genre).lowercase()] ?: Int.MAX_VALUE },
                    { normalizeMatchKey(extractPrimaryArtist(it.artist, it.albumArtist)) },
                    { it.title.lowercase() }
                )
            )
            GenreTrackSortMode.INTERLEAVE -> {
                val buckets = orderedGenreKeys.map { gKey ->
                    filtered
                        .filter { cleanDisplayText(it.genre).lowercase() == gKey }
                        .sortedBy { it.title.lowercase() }
                }.filter { it.isNotEmpty() }
                val interleaved = ArrayList<Track>(filtered.size)
                val maxBucket = buckets.maxOfOrNull { it.size } ?: 0
                for (i in 0 until maxBucket) {
                    for (bucket in buckets) {
                        if (i < bucket.size) interleaved.add(bucket[i])
                    }
                }
                interleaved
            }
            GenreTrackSortMode.RECENTS -> filtered.sortedWith(
                compareByDescending<Track> { it.lastPlayedAtMs ?: (it.dateAddedSec * 1000L) }
                    .thenBy { priorityMap[cleanDisplayText(it.genre).lowercase()] ?: Int.MAX_VALUE }
                    .thenBy { it.title.lowercase() }
            )
            GenreTrackSortMode.TITLE_ASC -> filtered.sortedWith(
                compareBy<Track>(
                    { it.title.lowercase() },
                    { priorityMap[cleanDisplayText(it.genre).lowercase()] ?: Int.MAX_VALUE }
                )
            )
            GenreTrackSortMode.ARTIST_ASC -> filtered.sortedWith(
                compareBy<Track>(
                    { normalizeMatchKey(extractPrimaryArtist(it.artist, it.albumArtist)) },
                    { priorityMap[cleanDisplayText(it.genre).lowercase()] ?: Int.MAX_VALUE },
                    { it.title.lowercase() }
                )
            )
        }
    }

    private fun isBetterDisplayCasing(candidate: String, current: String): Boolean {
        if (current.isBlank()) return true
        val curAllLowerOrUpper = current == current.lowercase() || current == current.uppercase()
        val candHasMixedCase = candidate != candidate.lowercase() && candidate != candidate.uppercase()
        return curAllLowerOrUpper && candHasMixedCase
    }
}
