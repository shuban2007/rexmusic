package com.rexmusic.app.data.youtube

import com.rexmusic.app.domain.model.OnlineCollectionKind
import com.rexmusic.app.domain.model.SavedOnlineCollection
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Dynamic per-account isolation and validation engine for YouTube Music sessions.
 *
 * Keeps every Google account's Home/Library preferences (pinned YT playlists, saved/pinned YT
 * albums, favorite YT playlists, subscribed/pinned YT artists, and saved YT online collections)
 * isolated in dedicated per-`accountId` buckets while guaranteeing Spotify (`sp_*`, `spotify:*`)
 * and local library (`pl_*`, `*::*`) preferences are NEVER cleared, merged, or overwritten.
 */
object YouTubeSessionIsolationEngine {

    private val isolationJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Serializable
    data class YouTubeAccountPrefsBucket(
        val pinnedYtPlaylists: Map<String, Long> = emptyMap(),
        val ytPinnedAlbums: Map<String, Long> = emptyMap(),
        val ytFavoriteAlbumKeys: Set<String> = emptySet(),
        val ytFavoritePlaylistKeys: Set<String> = emptySet(),
        val ytSubscribedArtistKeys: Set<String> = emptySet(),
        val ytPinnedArtistKeys: Map<String, Long> = emptyMap(),
        val ytSavedCollections: List<SavedOnlineCollection> = emptyList()
    ) {
        fun isEmpty(): Boolean =
            pinnedYtPlaylists.isEmpty() &&
                ytPinnedAlbums.isEmpty() &&
                ytFavoriteAlbumKeys.isEmpty() &&
                ytFavoritePlaylistKeys.isEmpty() &&
                ytSubscribedArtistKeys.isEmpty() &&
                ytPinnedArtistKeys.isEmpty() &&
                ytSavedCollections.isEmpty()
    }

    data class GlobalPreferenceSlices(
        val pinnedYtPlaylists: Map<String, Long> = emptyMap(),
        val pinnedAlbums: Map<String, Long> = emptyMap(),
        val favoriteAlbumKeys: Set<String> = emptySet(),
        val favoritePlaylistKeys: Set<String> = emptySet(),
        val subscribedArtists: Set<String> = emptySet(),
        val pinnedArtists: Map<String, Long> = emptyMap(),
        val savedOnlineCollections: List<SavedOnlineCollection> = emptyList()
    )

    data class IsolationAuditReport(
        val isClean: Boolean,
        val activeAccountId: String,
        val roomOwnerAccountId: String,
        val needsRoomWipe: Boolean,
        val needsOwnerStamp: Boolean,
        val orphanBucketIds: List<String>,
        val danglingActiveAccount: Boolean,
        val issues: List<String>
    )

    fun isSpotifyPinnedPlaylistKey(key: String): Boolean =
        key.trim().startsWith("spotify:")

    fun isYouTubePinnedPlaylistKey(key: String): Boolean =
        key.isNotBlank() && !isSpotifyPinnedPlaylistKey(key)

    fun isYouTubeAlbumKey(key: String): Boolean =
        key.trim().startsWith("yt_alb_")

    fun isYouTubePlaylistFavKey(key: String): Boolean =
        key.trim().startsWith("yt_pl_")

    fun isSpotifyCollection(item: SavedOnlineCollection): Boolean =
        item.browseId.trim().startsWith("spotify:") || item.key.trim().startsWith("sp_")

    fun isYouTubeCollection(item: SavedOnlineCollection): Boolean =
        !isSpotifyCollection(item)

    fun isYouTubeArtistCollectionKey(key: String): Boolean =
        key.trim().startsWith("yt_art_")

    /**
     * Normalized artist keys belonging strictly to Spotify saved collections (so we never drop
     * a Spotify-followed artist who shares a name with a YouTube Music artist).
     */
    private fun spotifyArtistNormalizedKeys(collections: List<SavedOnlineCollection>): Set<String> =
        collections.asSequence()
            .filter { it.kind == OnlineCollectionKind.ARTIST && isSpotifyCollection(it) }
            .map { it.title.trim().lowercase().replace(NON_ALNUM_REGEX, " ").trim() }
            .filter { it.isNotBlank() }
            .toSet()

    private fun normalizeArtistTitle(raw: String): String =
        raw.trim().lowercase().replace(NON_ALNUM_REGEX, " ").trim()

    /**
     * Captures the currently active Google account's YouTube Music preferences from global slices,
     * keeping every Spotify and local library entry out of the bucket.
     */
    fun extractYouTubeBucket(
        global: GlobalPreferenceSlices,
        trackedArtistSubKeys: Set<String> = emptySet(),
        trackedArtistPinKeys: Set<String> = emptySet()
    ): YouTubeAccountPrefsBucket {
        val spotifyArtistNames = spotifyArtistNormalizedKeys(global.savedOnlineCollections)
        val ytCols = global.savedOnlineCollections.filter(::isYouTubeCollection)
        val ytColArtistNames = ytCols.asSequence()
            .filter { it.kind == OnlineCollectionKind.ARTIST }
            .map { normalizeArtistTitle(it.title) }
            .filter { it.isNotBlank() }
            .toSet()

        val ytSubArtists = global.subscribedArtists.filterTo(LinkedHashSet()) { key ->
            val norm = normalizeArtistTitle(key)
            val isExplicitYt = isYouTubeArtistCollectionKey(key)
            val isTracked = key in trackedArtistSubKeys
            val isFromYtCol = norm.isNotBlank() && norm in ytColArtistNames && norm !in spotifyArtistNames
            isExplicitYt || isTracked || isFromYtCol
        }
        val ytPinnedArtists = global.pinnedArtists.filter { (key, _) ->
            val norm = normalizeArtistTitle(key)
            val isExplicitYt = isYouTubeArtistCollectionKey(key)
            val isTracked = key in trackedArtistPinKeys
            val isFromYtCol = norm.isNotBlank() && norm in ytColArtistNames && norm !in spotifyArtistNames
            isExplicitYt || isTracked || isFromYtCol
        }

        return YouTubeAccountPrefsBucket(
            pinnedYtPlaylists = global.pinnedYtPlaylists.filterKeys(::isYouTubePinnedPlaylistKey),
            ytPinnedAlbums = global.pinnedAlbums.filterKeys(::isYouTubeAlbumKey),
            ytFavoriteAlbumKeys = global.favoriteAlbumKeys.filterTo(LinkedHashSet(), ::isYouTubeAlbumKey),
            ytFavoritePlaylistKeys = global.favoritePlaylistKeys.filterTo(LinkedHashSet(), ::isYouTubePlaylistFavKey),
            ytSubscribedArtistKeys = ytSubArtists,
            ytPinnedArtistKeys = ytPinnedArtists,
            ytSavedCollections = ytCols
        )
    }

    /**
     * Atomically strips all YouTube Music entries owned by the outgoing account from global slices
     * and applies [incoming] for the newly active account (or empty on full sign-out), preserving
     * every Spotify and local library entry untouched.
     */
    fun swapYouTubeBucket(
        global: GlobalPreferenceSlices,
        outgoing: YouTubeAccountPrefsBucket,
        incoming: YouTubeAccountPrefsBucket?
    ): GlobalPreferenceSlices {
        val spotifyArtistNames = spotifyArtistNormalizedKeys(global.savedOnlineCollections)
        val outgoingArtistNames = outgoing.ytSavedCollections.asSequence()
            .filter { it.kind == OnlineCollectionKind.ARTIST }
            .map { normalizeArtistTitle(it.title) }
            .filter { it.isNotBlank() && it !in spotifyArtistNames }
            .toSet()

        fun isOutgoingYtArtistKey(key: String, trackedSet: Set<String>): Boolean {
            if (isYouTubeArtistCollectionKey(key)) return true
            if (key in trackedSet) return true
            val norm = normalizeArtistTitle(key)
            return norm.isNotBlank() && norm in outgoingArtistNames
        }

        val cleanPinnedYt = LinkedHashMap<String, Long>().apply {
            global.pinnedYtPlaylists.forEach { (k, v) -> if (isSpotifyPinnedPlaylistKey(k)) put(k, v) }
            incoming?.pinnedYtPlaylists?.forEach { (k, v) -> if (isYouTubePinnedPlaylistKey(k)) put(k, v) }
        }
        val cleanPinnedAlbums = LinkedHashMap<String, Long>().apply {
            global.pinnedAlbums.forEach { (k, v) -> if (!isYouTubeAlbumKey(k)) put(k, v) }
            incoming?.ytPinnedAlbums?.forEach { (k, v) -> if (isYouTubeAlbumKey(k)) put(k, v) }
        }
        val cleanFavAlbums = LinkedHashSet<String>().apply {
            global.favoriteAlbumKeys.forEach { k -> if (!isYouTubeAlbumKey(k)) add(k) }
            incoming?.ytFavoriteAlbumKeys?.forEach { k -> if (isYouTubeAlbumKey(k)) add(k) }
        }
        val cleanFavPlaylists = LinkedHashSet<String>().apply {
            global.favoritePlaylistKeys.forEach { k -> if (!isYouTubePlaylistFavKey(k)) add(k) }
            incoming?.ytFavoritePlaylistKeys?.forEach { k -> if (isYouTubePlaylistFavKey(k)) add(k) }
        }
        val cleanSubArtists = LinkedHashSet<String>().apply {
            global.subscribedArtists.forEach { k ->
                if (!isOutgoingYtArtistKey(k, outgoing.ytSubscribedArtistKeys)) add(k)
            }
            incoming?.ytSubscribedArtistKeys?.forEach(::add)
        }
        val cleanPinnedArtists = LinkedHashMap<String, Long>().apply {
            global.pinnedArtists.forEach { (k, v) ->
                if (!isOutgoingYtArtistKey(k, outgoing.ytPinnedArtistKeys.keys)) put(k, v)
            }
            incoming?.ytPinnedArtistKeys?.forEach { (k, v) -> put(k, v) }
        }
        val nonYtCollections = global.savedOnlineCollections.filter(::isSpotifyCollection)
        val mergedCollections = buildList {
            addAll(nonYtCollections)
            val seenKeys = nonYtCollections.mapTo(HashSet()) { it.key }
            incoming?.ytSavedCollections.orEmpty().forEach { col ->
                if (isYouTubeCollection(col) && seenKeys.add(col.key)) {
                    add(col)
                }
            }
        }

        return GlobalPreferenceSlices(
            pinnedYtPlaylists = cleanPinnedYt,
            pinnedAlbums = cleanPinnedAlbums,
            favoriteAlbumKeys = cleanFavAlbums,
            favoritePlaylistKeys = cleanFavPlaylists,
            subscribedArtists = cleanSubArtists,
            pinnedArtists = cleanPinnedArtists,
            savedOnlineCollections = mergedCollections
        )
    }

    fun pruneOrphanBuckets(
        buckets: Map<String, YouTubeAccountPrefsBucket>,
        validAccountIds: Set<String>
    ): Map<String, YouTubeAccountPrefsBucket> =
        buckets.filterKeys { it.isNotBlank() && it in validAccountIds }

    /**
     * Validates cross-account isolation across vault slots, Room owner tag, and preference buckets.
     */
    fun buildAuditReport(
        vault: YouTubeAccountVaultEngine.VaultState,
        roomOwnerAccountId: String,
        hasRoomRows: Boolean,
        buckets: Map<String, YouTubeAccountPrefsBucket>
    ): IsolationAuditReport {
        val issues = mutableListOf<String>()
        val validIds = vault.accounts.mapTo(HashSet()) { it.accountId }
        val activeId = vault.activeAccountId
        val owner = roomOwnerAccountId.trim()

        val danglingActive = activeId.isNotBlank() && activeId !in validIds
        if (danglingActive) {
            issues += "Active accountId '$activeId' is missing from saved vault."
        }

        val orphanBucketIds = buckets.keys.filter { it !in validIds }
        if (orphanBucketIds.isNotEmpty()) {
            issues += "Found ${orphanBucketIds.size} orphan preference bucket(s) from removed accounts."
        }

        val needsRoomWipe = when {
            activeId.isBlank() && hasRoomRows -> {
                issues += "Found leftover YouTube Music Room rows while signed out."
                true
            }
            owner.isNotBlank() && activeId.isNotBlank() && owner != activeId -> {
                issues += "Room YouTube Music tables belong to '$owner' instead of active '$activeId'."
                true
            }
            else -> false
        }

        val needsOwnerStamp = !needsRoomWipe && activeId.isNotBlank() && owner != activeId
        if (needsOwnerStamp) {
            issues += "Room YouTube Music owner tag missing for active '$activeId'; will stamp owner."
        }

        // Duplicate accountIds check
        val dupCount = vault.accounts.size - vault.accounts.map { it.accountId }.toSet().size
        if (dupCount > 0) {
            issues += "Detected $dupCount duplicate vault account entry/entries."
        }

        val isClean = !needsRoomWipe && !danglingActive && orphanBucketIds.isEmpty() && dupCount == 0
        return IsolationAuditReport(
            isClean = isClean,
            activeAccountId = activeId,
            roomOwnerAccountId = owner,
            needsRoomWipe = needsRoomWipe,
            needsOwnerStamp = needsOwnerStamp,
            orphanBucketIds = orphanBucketIds,
            danglingActiveAccount = danglingActive,
            issues = issues
        )
    }

    fun encodeBuckets(buckets: Map<String, YouTubeAccountPrefsBucket>): String =
        runCatching { isolationJson.encodeToString(buckets) }.getOrDefault("{}")

    fun decodeBuckets(raw: String?): Map<String, YouTubeAccountPrefsBucket> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            isolationJson.decodeFromString<Map<String, YouTubeAccountPrefsBucket>>(raw)
        }.getOrDefault(emptyMap())
    }

    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
}
