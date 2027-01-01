package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.OnlineAlbumDetail
import com.rexmusic.app.domain.model.OnlineArtistDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineHomeShelf
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.domain.source.MusicSourceProvider
import com.rexmusic.app.domain.source.SourcePlaybackResolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class SpotifyRecencyIndex(
    val tracksMs: Map<String, Long> = emptyMap(),
    val albumsMs: Map<String, Long> = emptyMap(),
    val artistsMs: Map<String, Long> = emptyMap(),
    val playlistsMs: Map<String, Long> = emptyMap()
)

data class DeezerArtistCatalogFallback(
    val artistId: Long = 0L,
    val fansText: String = "",
    val artworkUrl: String? = null,
    val topSongs: List<OnlineCatalogTrack> = emptyList(),
    val albums: List<OnlineCatalogCard> = emptyList(),
    val singles: List<OnlineCatalogCard> = emptyList(),
    val compilations: List<OnlineCatalogCard> = emptyList(),
    val relatedArtists: List<OnlineCatalogCard> = emptyList()
)

private data class SpotifyRecentlyPlayedBatch(
    val tracks: List<OnlineCatalogTrack> = emptyList(),
    val tracksMs: Map<String, Long> = emptyMap(),
    val albumsMs: Map<String, Long> = emptyMap(),
    val artistsMs: Map<String, Long> = emptyMap(),
    val playlistsMs: Map<String, Long> = emptyMap()
)

/**
 * Isolated Spotify implementation of [MusicSourceProvider] built strictly on Spotify's official
 * public Web API (compliant with Feb 2026 Personal/Dev Mode rules):
 * - Unified `/v1/me/library` PUT/DELETE (`uris=`) for artists, albums & tracks (with legacy fallback on 404/405).
 * - Recency index built from `recently-played` `played_at` + `context.uri`, Saved Albums `added_at`,
 *   and live RexMusic playback events, persisted atomically per account.
 * - Complete Artist Detail with multi-layer release fallbacks (direct `include_groups`, unfiltered
 *   `/artists/{id}/albums`, Spotify album Search, track-derived albums/features) and optional
 *   public Deezer fan-count / Wikipedia bio enrichment when Spotify Dev Mode omits followers/genres.
 * - Zero YouTube Music metadata or lyrics leakage.
 */
@Singleton
class SpotifySource @Inject constructor(
    private val authManager: SpotifyPkceAuthManager,
    private val spotifyImportRepo: SpotifyImportRepository,
    private val spotifyDao: SpotifyImportDao,
    private val audioBridge: SpotifyAudioMatchBridge
) : MusicSourceProvider {

    override val kind: MusicSourceKind = MusicSourceKind.SPOTIFY

    private val _savedAlbums = MutableStateFlow<List<OnlineCatalogCard>>(emptyList())
    val savedAlbums: StateFlow<List<OnlineCatalogCard>> = _savedAlbums.asStateFlow()

    private val _followedArtists = MutableStateFlow<List<OnlineCatalogCard>>(emptyList())
    val followedArtists: StateFlow<List<OnlineCatalogCard>> = _followedArtists.asStateFlow()

    private val _cachedHomeFeed = MutableStateFlow(OnlineHomeFeed())
    val cachedHomeFeed: StateFlow<OnlineHomeFeed> = _cachedHomeFeed.asStateFlow()

    private val _recencyIndex = MutableStateFlow(SpotifyRecencyIndex())
    val recencyIndex: StateFlow<SpotifyRecencyIndex> = _recencyIndex.asStateFlow()

    private val localRecentSpotifyTracks = CopyOnWriteArrayList<OnlineCatalogTrack>()
    private val locallyUnfollowedArtistIds = ConcurrentHashMap.newKeySet<String>()
    private val publicMetaCache = ConcurrentHashMap<String, Pair<String, String>>()
    private val deezerCatalogCache = ConcurrentHashMap<String, DeezerArtistCatalogFallback>()
    private val deezerAlbumDetailCache = ConcurrentHashMap<String, OnlineAlbumDetail>()
    private val itunesCatalogCache = ConcurrentHashMap<String, DeezerArtistCatalogFallback>()
    private val itunesAlbumDetailCache = ConcurrentHashMap<String, OnlineAlbumDetail>()
    private val editorialCoverCache = ConcurrentHashMap<String, Pair<String?, Int>>()
    private val editorialPlaylistCache = ConcurrentHashMap<String, Pair<Long, ResolvedSpotifyCollection>>()
    private val artistDetailCache = ConcurrentHashMap<String, Pair<Long, OnlineArtistDetail>>()

    fun getCachedPlaylist(playlistId: String): ResolvedSpotifyCollection? {
        val entry = editorialPlaylistCache[playlistId] ?: return null
        if (System.currentTimeMillis() - entry.first > PLAYLIST_CACHE_TTL_MS) {
            editorialPlaylistCache.remove(playlistId)
            return null
        }
        return entry.second.takeIf { it.tracks.isNotEmpty() }
    }

    fun cachePlaylist(playlistId: String, collection: ResolvedSpotifyCollection) {
        if (collection.tracks.isEmpty()) return
        if (editorialPlaylistCache.size >= 24 && !editorialPlaylistCache.containsKey(playlistId)) {
            val oldest = editorialPlaylistCache.entries.minByOrNull { it.value.first }?.key
            if (oldest != null) editorialPlaylistCache.remove(oldest)
        }
        editorialPlaylistCache[playlistId] = System.currentTimeMillis() to collection
        editorialCoverCache[playlistId] = collection.artworkUrl to collection.tracks.size
    }

    @Volatile
    private var syncRepository: SpotifySyncRepository? = null

    @Inject
    fun attachSyncRepository(repo: SpotifySyncRepository) {
        this.syncRepository = repo
    }

    internal var publicMetadataFetcher: (suspend (String) -> Pair<String, String>?)? = null
    internal var deezerCatalogFallbackFetcher: (suspend (String) -> DeezerArtistCatalogFallback?)? = null
    internal var itunesCatalogFallbackFetcher: (suspend (String) -> DeezerArtistCatalogFallback?)? = null

    private val publicMetaClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    var lastHomeLoadedAtMs: Long = 0L
        private set

    @Volatile
    private var collectionsLoadedOnce = false

    @Volatile
    private var lastCollectionsLoadedAtMs = 0L

    @Volatile
    private var diskCacheDir: File? = null

    private val cacheJson = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun isConnected(): Boolean =
        authManager.getValidAccessToken().isSuccess

    override suspend fun activeAccountId(): String? = authManager.activeAccountId()

    fun attachDiskCacheDir(dir: File) {
        diskCacheDir = dir
    }

    suspend fun hydrateDiskCacheIfAvailable() = withContext(Dispatchers.IO) {
        val dir = diskCacheDir ?: return@withContext
        val accountId = authManager.activeAccountId().orEmpty().ifBlank { return@withContext }
        val file = cacheFileForAccount(dir, accountId)
        if (!file.exists() || file.length() <= 0L) return@withContext
        runCatching {
            val root = cacheJson.parseToJsonElement(file.readText()).jsonObject
            val cachedAccount = root["accountId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (cachedAccount != accountId) return@withContext
            val loadedAtMs = root["loadedAtMs"]?.jsonPrimitive?.longOrNull ?: 0L
            val shelves = (root["shelves"] as? JsonArray)?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val items = (obj["items"] as? JsonArray)?.mapNotNull { decodeCatalogCard(it as? JsonObject) }.orEmpty()
                if (items.isEmpty()) null else OnlineHomeShelf(id = id, title = title, items = items)
            }.orEmpty()
            val history = (root["historyTracks"] as? JsonArray)?.mapNotNull { decodeCatalogTrack(it as? JsonObject) }.orEmpty()
            val albums = (root["savedAlbums"] as? JsonArray)?.mapNotNull { decodeCatalogCard(it as? JsonObject) }.orEmpty()
            val artists = (root["followedArtists"] as? JsonArray)?.mapNotNull { decodeCatalogCard(it as? JsonObject) }.orEmpty()
            val collectionsLoadedAt = root["collectionsLoadedAtMs"]?.jsonPrimitive?.longOrNull ?: loadedAtMs
            val recencyObj = root["recencyIndex"] as? JsonObject
            val hydratedRecency = if (recencyObj != null) {
                SpotifyRecencyIndex(
                    tracksMs = decodeLongMap(recencyObj["tracksMs"] as? JsonObject),
                    albumsMs = decodeLongMap(recencyObj["albumsMs"] as? JsonObject),
                    artistsMs = decodeLongMap(recencyObj["artistsMs"] as? JsonObject),
                    playlistsMs = decodeLongMap(recencyObj["playlistsMs"] as? JsonObject)
                )
            } else {
                SpotifyRecencyIndex()
            }
            if (shelves.isEmpty() && history.isEmpty() && albums.isEmpty() && artists.isEmpty()) return@withContext
            if (_savedAlbums.value.isEmpty() && albums.isNotEmpty()) _savedAlbums.value = albums
            if (_followedArtists.value.isEmpty() && artists.isNotEmpty()) _followedArtists.value = artists
            if (albums.isNotEmpty() || artists.isNotEmpty()) {
                collectionsLoadedOnce = true
                lastCollectionsLoadedAtMs = collectionsLoadedAt
            }
            if (hydratedRecency != SpotifyRecencyIndex()) {
                _recencyIndex.value = mergeRecency(_recencyIndex.value, hydratedRecency)
            }
            if (_cachedHomeFeed.value.shelves.isEmpty() && _cachedHomeFeed.value.historyTracks.isEmpty()) {
                lastHomeLoadedAtMs = loadedAtMs
                _cachedHomeFeed.value = OnlineHomeFeed(
                    shelves = shelves,
                    historyTracks = history,
                    isAuthenticatedFeed = true,
                    loadedAtMs = loadedAtMs
                )
            }
        }
    }

    fun isHomeStale(maxAgeMs: Long = HOME_STALE_WINDOW_MS): Boolean =
        lastHomeLoadedAtMs == 0L || (System.currentTimeMillis() - lastHomeLoadedAtMs) >= maxAgeMs

    fun clearCachedSession() {
        _savedAlbums.value = emptyList()
        _followedArtists.value = emptyList()
        _cachedHomeFeed.value = OnlineHomeFeed()
        _recencyIndex.value = SpotifyRecencyIndex()
        localRecentSpotifyTracks.clear()
        locallyUnfollowedArtistIds.clear()
        publicMetaCache.clear()
        deezerCatalogCache.clear()
        deezerAlbumDetailCache.clear()
        itunesCatalogCache.clear()
        itunesAlbumDetailCache.clear()
        editorialCoverCache.clear()
        editorialPlaylistCache.clear()
        artistDetailCache.clear()
        lastHomeLoadedAtMs = 0L
        collectionsLoadedOnce = false
        lastCollectionsLoadedAtMs = 0L
        SpotifyRateLimitInterceptor.resetGlobalCooldown()
        audioBridge.clearCache()
        runCatching {
            diskCacheDir?.listFiles { f ->
                f.isFile && f.name.startsWith(DISK_CACHE_PREFIX) &&
                    (f.name.endsWith(".json") || f.name.endsWith(".tmp"))
            }?.forEach { it.delete() }
        }
    }

    fun recordLocalListeningEvent(track: Track) {
        val spId = track.resolvedSpotifyTrackId ?: return
        val nowMs = System.currentTimeMillis()
        val item = OnlineCatalogTrack(
            videoId = "sp:$spId",
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            artworkUrl = track.artworkUri
        )
        localRecentSpotifyTracks.removeAll { it.videoId == item.videoId }
        localRecentSpotifyTracks.add(0, item)
        while (localRecentSpotifyTracks.size > 25) {
            localRecentSpotifyTracks.removeAt(localRecentSpotifyTracks.lastIndex)
        }
        val normArtist = LibraryMetadataEngine.normalizeMatchKey(
            LibraryMetadataEngine.extractPrimaryArtist(track.artist, track.albumArtist)
        )
        val normAlbum = LibraryMetadataEngine.normalizeMatchKey(track.album)
        _recencyIndex.value = mergeRecency(
            _recencyIndex.value,
            SpotifyRecencyIndex(
                tracksMs = mapOf("sp:$spId" to nowMs),
                albumsMs = buildMap {
                    if (normAlbum.isNotBlank()) put("album_name:$normAlbum", nowMs)
                    val matchHist = _cachedHomeFeed.value.historyTracks.firstOrNull { it.videoId == "sp:$spId" }
                    matchHist?.albumBrowseId?.let { put(it, nowMs) }
                },
                artistsMs = buildMap {
                    if (normArtist.isNotBlank()) put(normArtist, nowMs)
                    val matchHist = _cachedHomeFeed.value.historyTracks.firstOrNull { it.videoId == "sp:$spId" }
                    matchHist?.artistBrowseId?.let { put(it, nowMs) }
                }
            )
        )
    }

    suspend fun likedTrackIdsSnapshot(): Set<String> = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        val candidateIds = spotifyDao.getLikedSpotifyTrackIdsSnapshot(accountId).toHashSet()
        val syncLikes = runCatching {
            syncRepository?.getTrackLikesSnapshotForActiveSession(accountId).orEmpty()
        }.getOrDefault(emptyList())
        val pendingRemoveIds = syncLikes
            .filter { it.syncState == SpotifySyncState.PENDING_REMOVE.name }
            .map { it.trackId }
            .toSet()
        syncLikes
            .filter { it.syncState != SpotifySyncState.PENDING_REMOVE.name }
            .forEach { candidateIds.add(it.trackId) }
        candidateIds.removeAll(pendingRemoveIds)
        candidateIds
    }

    suspend fun findCanonicalSpotifyLikedId(track: Track): String? = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        val candidates = spotifyDao.getCandidatesForPlaylistSnapshot(
            SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
        ).filter { accountId.isBlank() || it.accountId.isBlank() || it.accountId == accountId }
        val syncLikes = runCatching {
            syncRepository?.getTrackLikesSnapshotForActiveSession(accountId).orEmpty()
        }.getOrDefault(emptyList())
        val snapshot = com.rexmusic.app.domain.library.LikedStateSyncEngine.buildSnapshot(
            spotifyAccountId = accountId,
            spotifyCandidateRefs = candidates.map {
                com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                    id = it.spotifyTrackId,
                    title = it.title,
                    artist = it.artist,
                    durationMs = it.durationMs
                )
            },
            spotifySyncedOrPendingAddRefs = syncLikes
                .filter { it.syncState != SpotifySyncState.PENDING_REMOVE.name }
                .map {
                    com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                        id = it.trackId,
                        title = it.title,
                        artist = it.artist,
                        durationMs = it.durationMs
                    )
                },
            spotifyPendingRemoveIds = syncLikes
                .filter { it.syncState == SpotifySyncState.PENDING_REMOVE.name }
                .map { it.trackId }
                .toSet(),
            youtubeLikedRefs = emptyList()
        )
        com.rexmusic.app.domain.library.LikedStateSyncEngine.findMatchingSpotifyLikedId(
            snapshot = snapshot,
            rawTrackId = track.resolvedSpotifyTrackId,
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs
        )
    }

    suspend fun ensureLibraryCollectionsLoaded(forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val collectionsFresh = collectionsLoadedOnce &&
            (now - lastCollectionsLoadedAtMs) in 0L until COLLECTIONS_CACHE_TTL_MS &&
            (_followedArtists.value.isNotEmpty() || _savedAlbums.value.isNotEmpty())
        if (!forceRefresh && collectionsFresh) {
            return@withContext
        }
        if (SpotifyRateLimitInterceptor.activeCooldownSeconds(now) > 0) {
            return@withContext
        }
        val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext
        val bearer = "Bearer $token"
        val rateLimited = AtomicBoolean(false)
        coroutineScope {
            val albumsDef = async { fetchAllSavedAlbumsPaginated(bearer, rateLimitFlag = rateLimited) }
            val artistsDef = async { fetchAllFollowedArtistsPaginated(bearer, rateLimitFlag = rateLimited) }
            val albums = albumsDef.await()
            val artists = artistsDef.await()
                .filterNot { isLocallyUnfollowed(it.browseId) }
            if (albums.isNotEmpty() || _savedAlbums.value.isEmpty()) _savedAlbums.value = albums
            if (artists.isNotEmpty() || _followedArtists.value.isEmpty()) _followedArtists.value = artists
            collectionsLoadedOnce = !rateLimited.get() && (albums.isNotEmpty() || artists.isNotEmpty())
            if (collectionsLoadedOnce) lastCollectionsLoadedAtMs = System.currentTimeMillis()
        }
    }

    override suspend fun loadHomeFeed(forceRefresh: Boolean): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val token = authManager.getValidAccessToken().getOrNull()
            val bearer = token?.let { "Bearer $it" }

            // Avoid duplicate or unnecessary Home fetches when disk/memory cache is fresh (< 30 min)
            if (!forceRefresh &&
                _cachedHomeFeed.value.shelves.isNotEmpty() &&
                (System.currentTimeMillis() - lastHomeLoadedAtMs) in 0L until HOME_STALE_WINDOW_MS
            ) {
                return@withContext Result.success(_cachedHomeFeed.value)
            }
            val activeCdSec = SpotifyRateLimitInterceptor.activeCooldownSeconds()
            if (activeCdSec > 0) {
                if (_cachedHomeFeed.value.shelves.isNotEmpty()) {
                    return@withContext Result.success(_cachedHomeFeed.value)
                }
                return@withContext Result.failure(
                    IllegalStateException(RexErrorTranslator.spotifyCooldownNotice(activeCdSec).message)
                )
            }

            val cachedPlaylists = (if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else emptyList()).ifEmpty { spotifyDao.observePlaylists().first() }.map { it.toDomain() }

            if (forceRefresh && bearer != null) {
                runCatching { spotifyImportRepo.syncLibraryMetadata(includeLikedSongs = true) }
            }

            val finalPlaylists = (if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else emptyList()).ifEmpty { spotifyDao.observePlaylists().first() }.map { it.toDomain() }.ifEmpty { cachedPlaylists }

            val likedTracks = spotifyDao.getCandidatesForPlaylistSnapshot(
                SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
            )
                .distinctBy { it.spotifyTrackId }
                .map { c ->
                    OnlineCatalogTrack(
                        videoId = "sp:${c.spotifyTrackId}",
                        title = c.title,
                        artist = c.artist,
                        album = c.album,
                        durationMs = c.durationMs,
                        artworkUrl = c.artworkUrl,
                        matchedLocalTrackId = c.matchedLocalTrackId
                    )
                }

            var recentTracks: List<OnlineCatalogTrack> = emptyList()
            var topShortTracks: List<OnlineCatalogTrack> = emptyList()
            var topMediumTracks: List<OnlineCatalogTrack> = emptyList()
            var topLongTracks: List<OnlineCatalogTrack> = emptyList()
            var topShortArtists: List<OnlineCatalogCard> = emptyList()
            var topLongArtists: List<OnlineCatalogCard> = emptyList()
            var savedAlbumsCards: List<OnlineCatalogCard> = _savedAlbums.value
            var followedArtistCards: List<OnlineCatalogCard> = _followedArtists.value
            var newReleaseCards: List<OnlineCatalogCard> = emptyList()
            var topMixPlaylistCards: List<OnlineCatalogCard> = emptyList()
            var curatedEditorialCards: List<OnlineCatalogCard> = emptyList()
            val sawRateLimit = AtomicBoolean(false)

            val playlistCards = finalPlaylists
                .filterNot { it.spotifyId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID }
                .filterNot { isUnplayablePersonalizedMixId(it.spotifyId) }
                .map { pl ->
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = pl.name,
                        subtitle = "${pl.totalTracks} songs",
                        artworkUrl = pl.artworkUrl,
                        browseId = "spotify:playlist:${pl.spotifyId}",
                        playlistId = pl.spotifyId
                    )
                }

            fun buildSeedEditorialCards(): List<OnlineCatalogCard> =
                CURATED_EDITORIAL_PLAYLISTS.map { (id, title, mood) ->
                    val cachedMeta = editorialCoverCache[id]
                    val subtitle = cachedMeta?.second?.takeIf { it > 0 }?.let { "$it songs • $mood" } ?: mood
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = title,
                        subtitle = subtitle,
                        artworkUrl = cachedMeta?.first,
                        browseId = "spotify:playlist:$id",
                        playlistId = id
                    )
                }

            fun assembleFeed(
                mixCards: List<OnlineCatalogCard>,
                dropsCards: List<OnlineCatalogCard>,
                editorialCards: List<OnlineCatalogCard>
            ): OnlineHomeFeed {
                val recentArtistCards = (recentTracks + likedTracks).mapNotNull { tr ->
                    val artName = LibraryMetadataEngine.extractPrimaryArtist(tr.artist, "").ifBlank { return@mapNotNull null }
                    val rawId = tr.artistBrowseId?.removePrefix("spotify:artist:")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    OnlineCatalogCard(
                        itemType = OnlineItemType.ARTIST,
                        title = artName,
                        subtitle = "Artist",
                        artworkUrl = tr.artworkUrl,
                        browseId = "spotify:artist:$rawId"
                    )
                }
                val seedStationCards = (topShortArtists + topLongArtists + followedArtistCards + recentArtistCards)
                    .distinctBy { it.browseId ?: it.title.lowercase() }
                    .take(18)
                    .mapNotNull { art ->
                        val rawId = art.browseId?.removePrefix("spotify:artist:")?.takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        OnlineCatalogCard(
                            itemType = OnlineItemType.PLAYLIST,
                            title = "${art.title} Radio",
                            subtitle = "Station • Based on ${art.title}",
                            artworkUrl = art.artworkUrl,
                            browseId = "spotify:radio:$rawId:${art.title}"
                        )
                    }

                val combinedStations = seedStationCards
                    .distinctBy { it.browseId ?: it.title.lowercase() }
                    .take(18)

                // Strictly keep ONLY playable playlists in "Your Top Mixes" (never 37i9dQZF1E* personalized mixes!)
                val playableMixPool = (mixCards + playlistCards)
                    .filterNot { card ->
                        isUnplayablePersonalizedMixId(card.playlistId ?: card.browseId)
                    }
                    .distinctBy { it.browseId ?: it.title.lowercase() }
                val finalEditorial = editorialCards.ifEmpty { buildSeedEditorialCards() }
                // Avoid duplicating Daily Curated Playlists into Your Top Mixes when no personal playlists exist yet
                val combinedMixes = playableMixPool

                val jumpBackInAlbums = (recentTracks.mapNotNull { tr ->
                    val albId = tr.albumBrowseId ?: return@mapNotNull null
                    OnlineCatalogCard(
                        itemType = OnlineItemType.ALBUM,
                        title = tr.album.ifBlank { tr.title },
                        subtitle = tr.artist,
                        artworkUrl = tr.artworkUrl,
                        browseId = albId
                    )
                } + savedAlbumsCards.take(10))
                    .distinctBy { it.browseId }
                    .take(14)

                val shelves = buildList {
                    if (combinedMixes.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_top_mixes", title = "Your Top Mixes", items = combinedMixes.take(12)))
                    }
                    if (finalEditorial.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_daily_curated", title = "Daily Curated Playlists", items = finalEditorial))
                    }
                    if (combinedStations.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_recommended_stations", title = "Recommended Stations", items = combinedStations))
                    }
                    if (topShortTracks.isNotEmpty()) {
                        add(
                            OnlineHomeShelf(
                                id = "sp_on_repeat",
                                title = "On Repeat (Wrapped Highlights)",
                                items = topShortTracks.map { it.toCatalogCard() }
                            )
                        )
                    }
                    if (jumpBackInAlbums.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_jump_back_in", title = "Jump Back In", items = jumpBackInAlbums))
                    }
                    if (playlistCards.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_playlists", title = "Your Spotify Playlists", items = playlistCards))
                    }
                    if (topMediumTracks.isNotEmpty()) {
                        add(
                            OnlineHomeShelf(
                                id = "sp_heavy_rotation",
                                title = "Your Heavy Rotation",
                                items = topMediumTracks.map { it.toCatalogCard() }
                            )
                        )
                    }
                    if (topShortArtists.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_top_artists", title = "Your Top Artists", items = topShortArtists))
                    }
                    if (topLongArtists.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_all_time_artists", title = "All-Time Top Artists", items = topLongArtists))
                    }
                    if (followedArtistCards.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_followed_artists", title = "Followed Artists", items = followedArtistCards))
                    }
                    if (savedAlbumsCards.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_saved_albums", title = "Saved Albums", items = savedAlbumsCards))
                    }
                    if (topLongTracks.isNotEmpty()) {
                        add(
                            OnlineHomeShelf(
                                id = "sp_all_time",
                                title = "All-Time Favorites",
                                items = topLongTracks.map { it.toCatalogCard() }
                            )
                        )
                    }
                    if (dropsCards.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_new_releases", title = "New Drops From Your Artists", items = dropsCards))
                    }
                }

                val historyCombined = (localRecentSpotifyTracks.toList() + recentTracks + topShortTracks + likedTracks)
                    .distinctBy { it.videoId }
                    .take(30)

                return OnlineHomeFeed(
                    shelves = shelves,
                    historyTracks = historyCombined,
                    isAuthenticatedFeed = bearer != null || finalPlaylists.isNotEmpty(),
                    loadedAtMs = System.currentTimeMillis()
                )
            }

            if (bearer != null) {
                // Stage 1: lean 6-call personal profile fetch (avoids Dev Mode 429 request storms)
                coroutineScope {
                    val recentDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getRecentlyPlayed(bearer, 30)
                            if (resp.code() == 429) sawRateLimit.set(true)
                            if (resp.isSuccessful) parseRecentlyPlayedBatch(resp.body()) else SpotifyRecentlyPlayedBatch()
                        }.getOrDefault(SpotifyRecentlyPlayedBatch())
                    }
                    val topShortDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopTracks(bearer, "short_term", 20)
                            if (resp.code() == 429) sawRateLimit.set(true)
                            if (resp.isSuccessful) parseTrackListItems(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val topLongDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopTracks(bearer, "long_term", 20)
                            if (resp.code() == 429) sawRateLimit.set(true)
                            if (resp.isSuccessful) parseTrackListItems(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val topShortArtistsDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopArtists(bearer, "short_term", 20)
                            if (resp.code() == 429) sawRateLimit.set(true)
                            if (resp.isSuccessful) parseArtistCards(resp.body()?.get("items") as? JsonArray) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val savedAlbumsDef = async { fetchAllSavedAlbumsPaginated(bearer, maxPages = 1, rateLimitFlag = sawRateLimit) }
                    val followedDef = async { fetchAllFollowedArtistsPaginated(bearer, maxPages = 1, rateLimitFlag = sawRateLimit) }
                    val topMediumDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopTracks(bearer, "medium_term", 20)
                            if (resp.code() == 429) sawRateLimit.set(true)
                            if (resp.isSuccessful) parseTrackListItems(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val topLongArtistsDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopArtists(bearer, "long_term", 20)
                            if (resp.code() == 429) sawRateLimit.set(true)
                            if (resp.isSuccessful) parseArtistCards(resp.body()?.get("items") as? JsonArray) else emptyList()
                        }.getOrDefault(emptyList())
                    }

                    val recentBatch = recentDef.await()
                    recentTracks = recentBatch.tracks
                    if (recentBatch.tracks.isNotEmpty() || recentBatch.playlistsMs.isNotEmpty()) {
                        _recencyIndex.value = mergeRecency(
                            _recencyIndex.value,
                            SpotifyRecencyIndex(
                                tracksMs = recentBatch.tracksMs,
                                albumsMs = recentBatch.albumsMs,
                                artistsMs = recentBatch.artistsMs,
                                playlistsMs = recentBatch.playlistsMs
                            )
                        )
                    }
                    topShortTracks = topShortDef.await()
                    topLongTracks = topLongDef.await()
                    topShortArtists = topShortArtistsDef.await()
                    topMediumTracks = topMediumDef.await()
                        .ifEmpty { (topShortTracks + recentTracks).distinctBy { it.videoId }.take(20) }
                    topLongArtists = topLongArtistsDef.await()
                    savedAlbumsCards = savedAlbumsDef.await().ifEmpty { _savedAlbums.value }
                    followedArtistCards = followedDef.await()
                        .filterNot { isLocallyUnfollowed(it.browseId) }
                        .ifEmpty {
                            _followedArtists.value.filterNot { isLocallyUnfollowed(it.browseId) }
                        }
                }

                _savedAlbums.value = savedAlbumsCards
                _followedArtists.value = followedArtistCards
                collectionsLoadedOnce = !sawRateLimit.get() && (savedAlbumsCards.isNotEmpty() || followedArtistCards.isNotEmpty())
                if (collectionsLoadedOnce) lastCollectionsLoadedAtMs = System.currentTimeMillis()

                val gotFreshPersonalData = recentTracks.isNotEmpty() ||
                    topShortTracks.isNotEmpty() ||
                    topLongTracks.isNotEmpty() ||
                    topShortArtists.isNotEmpty()

                if (!gotFreshPersonalData && _cachedHomeFeed.value.shelves.isNotEmpty() && sawRateLimit.get()) {
                    return@withContext Result.success(_cachedHomeFeed.value)
                }

                val stage1Feed = assembleFeed(emptyList(), emptyList(), emptyList())
                lastHomeLoadedAtMs = stage1Feed.loadedAtMs
                _cachedHomeFeed.value = stage1Feed
                persistDiskCache(accountId, stage1Feed, savedAlbumsCards, followedArtistCards)

                val seedArtists = (topShortArtists + followedArtistCards)
                    .distinctBy { it.browseId ?: it.title.lowercase() }
                    .take(1)
                withTimeoutOrNull(4_500L) {
                    coroutineScope {
                        val editorialDef = if (authManager.apiBaseUrlOverride == null) {
                            async { hydrateEditorialCuratedCards() }
                        } else null
                        val inCooldown = sawRateLimit.get() || SpotifyRateLimitInterceptor.activeCooldownSeconds() > 0
                        val fetchExtras = !inCooldown && (forceRefresh || playlistCards.isEmpty())
                        val mixSearches = if (fetchExtras) seedArtists.map { artist ->
                            async {
                                runCatching {
                                    val resp = authManager.authenticatedWebApi.searchCatalog(
                                        bearer = bearer,
                                        query = "${artist.title} playlist",
                                        type = "playlist",
                                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                        offset = 0
                                    )
                                    if (resp.code() == 429) sawRateLimit.set(true)
                                    if (resp.isSuccessful) {
                                        parseSpotifySearchPlaylists(resp.body()?.get("playlists") as? JsonObject)
                                            .filterNot { isUnplayablePersonalizedMixId(it.playlistId ?: it.browseId) }
                                            .take(5)
                                    } else emptyList()
                                }.getOrDefault(emptyList())
                            }
                        } else emptyList()
                        val artistDropsDef = if (fetchExtras) seedArtists.mapNotNull { card ->
                            val rawId = card.browseId?.removePrefix("spotify:artist:")?.takeIf { it.isNotBlank() }
                                ?: return@mapNotNull null
                            async {
                                runCatching {
                                    val resp = authManager.authenticatedWebApi.getArtistAlbums(
                                        bearer = bearer,
                                        artistId = rawId,
                                        includeGroups = "album,single",
                                        limit = 4
                                    )
                                    if (resp.code() == 429) sawRateLimit.set(true)
                                    if (resp.isSuccessful) {
                                        parseAlbumCardsWithDates(resp.body()?.get("items") as? JsonArray)
                                    } else emptyList()
                                }.getOrDefault(emptyList())
                            }
                        } else emptyList()

                        topMixPlaylistCards = mixSearches.awaitAll().flatten()
                            .filterNot { isUnplayablePersonalizedMixId(it.playlistId ?: it.browseId) }
                            .distinctBy { it.browseId ?: it.title.lowercase() }
                            .take(10)
                        newReleaseCards = artistDropsDef.awaitAll().flatten()
                            .distinctBy { it.first.browseId ?: it.first.title.lowercase() }
                            .sortedByDescending { it.second }
                            .map { it.first }
                            .take(12)
                        curatedEditorialCards = editorialDef?.await().orEmpty()
                    }
                }
            }

            val finalFeed = assembleFeed(topMixPlaylistCards, newReleaseCards, curatedEditorialCards)
            lastHomeLoadedAtMs = finalFeed.loadedAtMs
            _cachedHomeFeed.value = finalFeed
            if (finalFeed.shelves.isNotEmpty() || finalFeed.historyTracks.isNotEmpty()) {
                persistDiskCache(accountId, finalFeed, savedAlbumsCards, followedArtistCards)
            }
            Result.success(finalFeed)
        }

    /**
     * Queries Spotify Search using Spotify's Feb 2026 Personal/Dev Mode cap (`limit=10` per type)
     * and merges page 1 + page 2 in parallel without artificially filtering out any results.
     */
    override suspend fun search(
        query: String,
        filter: OnlineSearchFilter
    ): Result<OnlineSearchBundle> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(OnlineSearchBundle())

        val supportsDeezerFallback = filter in setOf(
            OnlineSearchFilter.ALL,
            OnlineSearchFilter.SONGS,
            OnlineSearchFilter.ARTISTS,
            OnlineSearchFilter.ALBUMS,
            OnlineSearchFilter.PLAYLISTS
        )

        val activeCdSec = SpotifyRateLimitInterceptor.activeCooldownSeconds()
        if (activeCdSec > 0 && supportsDeezerFallback) {
            val waitLabel = SpotifyRateLimitInterceptor.formatDuration(activeCdSec)
            return@withContext searchViaDeezerFallback(
                query = trimmed,
                filter = filter,
                fallbackNotice = "Spotify search is temporarily paused by Spotify's rate limit (~$waitLabel). Showing results from Deezer — playback and browsing still work normally, and likes/playlists sync in the background once unlocked."
            )
        }

        val token = authManager.getValidAccessToken().getOrElse {
            if (supportsDeezerFallback) {
                return@withContext searchViaDeezerFallback(
                    query = trimmed,
                    filter = filter,
                    fallbackNotice = "Spotify is temporarily unavailable right now. Showing search results from Deezer."
                )
            }
            return@withContext Result.failure(
                IllegalStateException("Connect your Spotify account in Settings to search Spotify.")
            )
        }
        val bearer = "Bearer $token"
        val typeParam = when (filter) {
            OnlineSearchFilter.SONGS -> "track"
            OnlineSearchFilter.ARTISTS -> "artist"
            OnlineSearchFilter.ALBUMS -> "album"
            OnlineSearchFilter.PLAYLISTS -> "playlist"
            OnlineSearchFilter.PODCASTS -> "show"
            OnlineSearchFilter.EPISODES -> "episode"
            OnlineSearchFilter.AUDIOBOOKS -> "audiobook"
            OnlineSearchFilter.VIDEOS, OnlineSearchFilter.PROFILES ->
                return@withContext Result.success(OnlineSearchBundle(query = trimmed))
            else -> "track,artist,album,playlist,show,episode,audiobook"
        }

        return@withContext try {
            coroutineScope {
                var effectiveType = typeParam
                var page1 = authManager.authenticatedWebApi.searchCatalog(
                    bearer = bearer,
                    query = trimmed,
                    type = effectiveType,
                    limit = SPOTIFY_SEARCH_MAX_LIMIT,
                    offset = 0
                )
                // Some regions / Personal tiers reject `audiobook` with HTTP 400 — step down cleanly
                if (page1.code() == 400 && effectiveType.contains("audiobook") && effectiveType.contains(",")) {
                    effectiveType = "track,artist,album,playlist,show,episode"
                    page1 = authManager.authenticatedWebApi.searchCatalog(
                        bearer = bearer,
                        query = trimmed,
                        type = effectiveType,
                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                        offset = 0
                    )
                }
                if (page1.code() == 400 && effectiveType.contains("show") && effectiveType.contains(",")) {
                    effectiveType = "track,artist,album,playlist"
                    page1 = authManager.authenticatedWebApi.searchCatalog(
                        bearer = bearer,
                        query = trimmed,
                        type = effectiveType,
                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                        offset = 0
                    )
                }
                if (!page1.isSuccessful) {
                    val code = page1.code()
                    if (supportsDeezerFallback && (code == 429 || code >= 500)) {
                        val reason = if (code == 429) {
                            "Spotify's rate limit is active right now"
                        } else {
                            "Spotify returned HTTP $code"
                        }
                        return@coroutineScope searchViaDeezerFallback(
                            query = trimmed,
                            filter = filter,
                            fallbackNotice = "Spotify search is temporarily unavailable ($reason). Showing results from Deezer — playback still works normally and edits cache in the background."
                        )
                    }
                    val msg = when (code) {
                        401 -> RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE
                        403 -> "Spotify denied search access. Confirm your account is allowlisted in Spotify Developer Dashboard."
                        429 -> "Spotify is briefly busy — try again in a moment."
                        400 -> if (filter == OnlineSearchFilter.AUDIOBOOKS) {
                            "Spotify audiobooks aren't available in your account's region."
                        } else {
                            "Spotify search rejected this query (HTTP 400)."
                        }
                        else -> "Spotify search is unavailable right now (HTTP $code)."
                    }
                    return@coroutineScope Result.failure(IllegalStateException(msg))
                }
                val body1 = page1.body()
                val body2 = runCatching {
                    authManager.authenticatedWebApi.searchCatalog(
                        bearer = bearer,
                        query = trimmed,
                        type = effectiveType,
                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                        offset = SPOTIFY_SEARCH_MAX_LIMIT
                    )
                }.getOrNull()?.takeIf { it.isSuccessful }?.body()

                val songs = (parseSpotifySearchTracks(body1?.get("tracks") as? JsonObject) +
                    parseSpotifySearchTracks(body2?.get("tracks") as? JsonObject))
                    .distinctBy { it.videoId }
                val artists = (parseArtistCards((body1?.get("artists") as? JsonObject)?.get("items") as? JsonArray) +
                    parseArtistCards((body2?.get("artists") as? JsonObject)?.get("items") as? JsonArray))
                    .distinctBy { it.browseId }
                val albums = (parseAlbumCards((body1?.get("albums") as? JsonObject)?.get("items") as? JsonArray) +
                    parseAlbumCards((body2?.get("albums") as? JsonObject)?.get("items") as? JsonArray))
                    .distinctBy { it.browseId }
                val playlists = (parseSpotifySearchPlaylists(body1?.get("playlists") as? JsonObject) +
                    parseSpotifySearchPlaylists(body2?.get("playlists") as? JsonObject))
                    .distinctBy { it.browseId }
                val podcasts = (SpotifyJsonParser.parseShowsPage(body1?.get("shows") as? JsonObject).items +
                    SpotifyJsonParser.parseShowsPage(body2?.get("shows") as? JsonObject).items)
                    .distinctBy { it.browseId }
                val episodes = (SpotifyJsonParser.parseEpisodesPage(body1?.get("episodes") as? JsonObject).items +
                    SpotifyJsonParser.parseEpisodesPage(body2?.get("episodes") as? JsonObject).items)
                    .distinctBy { it.videoId }
                val audiobooks = (SpotifyJsonParser.parseAudiobooksPage(body1?.get("audiobooks") as? JsonObject).items +
                    SpotifyJsonParser.parseAudiobooksPage(body2?.get("audiobooks") as? JsonObject).items)
                    .distinctBy { it.browseId }

                val topResult = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.computeBestTopResult(
                    query = trimmed,
                    fallbackTop = null,
                    songs = songs,
                    artists = artists,
                    albums = albums,
                    playlists = playlists,
                    podcasts = podcasts,
                    episodes = episodes,
                    audiobooks = audiobooks
                )

                Result.success(
                    OnlineSearchBundle(
                        query = trimmed,
                        topResult = topResult,
                        songs = songs,
                        podcasts = podcasts,
                        episodes = episodes,
                        artists = artists,
                        albums = albums,
                        playlists = playlists,
                        audiobooks = audiobooks
                    )
                )
            }
        } catch (t: Throwable) {
            if (supportsDeezerFallback && RexErrorTranslator.isTransientNetwork(t)) {
                return@withContext searchViaDeezerFallback(
                    query = trimmed,
                    filter = filter,
                    fallbackNotice = "Spotify search is temporarily unreachable. Showing results from Deezer."
                )
            }
            Result.failure(
                IllegalStateException(RexErrorTranslator.translatePlaybackFailure("Spotify search", t).message, t)
            )
        }
    }

    internal suspend fun searchViaDeezerFallback(
        query: String,
        filter: OnlineSearchFilter,
        fallbackNotice: String,
        deezerBaseUrl: String = "https://api.deezer.com"
    ): Result<OnlineSearchBundle> = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val wantSongs = filter == OnlineSearchFilter.ALL || filter == OnlineSearchFilter.SONGS
        val wantArtists = filter == OnlineSearchFilter.ALL || filter == OnlineSearchFilter.ARTISTS
        val wantAlbums = filter == OnlineSearchFilter.ALL || filter == OnlineSearchFilter.ALBUMS
        val wantPlaylists = filter == OnlineSearchFilter.ALL || filter == OnlineSearchFilter.PLAYLISTS

        val fetchFailed = AtomicBoolean(false)

        suspend fun fetchArray(path: String): JsonArray? = runCatching {
            val req = Request.Builder()
                .url("$deezerBaseUrl$path")
                .header("Accept", "application/json")
                .build()
            publicMetaClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    fetchFailed.set(true)
                    return@use null
                }
                val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                if (root.containsKey("error")) {
                    fetchFailed.set(true)
                    return@use null
                }
                root["data"] as? JsonArray
            }
        }.onFailure {
            fetchFailed.set(true)
        }.getOrNull()

        return@withContext coroutineScope {
            val tracksDef = if (wantSongs) async { fetchArray("/search/track?q=$enc&limit=20") } else null
            val artistsDef = if (wantArtists) async { fetchArray("/search/artist?q=$enc&limit=12") } else null
            val albumsDef = if (wantAlbums) async { fetchArray("/search/album?q=$enc&limit=12") } else null
            val playlistsDef = if (wantPlaylists) async { fetchArray("/search/playlist?q=$enc&limit=12") } else null

            val songs = tracksDef?.await()?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val tid = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val artObj = obj["artist"] as? JsonObject
                val artistName = artObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Artist" }
                val artId = artObj?.get("id")?.jsonPrimitive?.longOrNull
                val albObj = obj["album"] as? JsonObject
                val albTitle = albObj?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
                val albId = albObj?.get("id")?.jsonPrimitive?.longOrNull
                val albArt = albObj?.get("cover_big")?.jsonPrimitive?.contentOrNull
                    ?: albObj?.get("cover_xl")?.jsonPrimitive?.contentOrNull
                    ?: albObj?.get("cover_medium")?.jsonPrimitive?.contentOrNull
                val durMs = (obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L
                OnlineCatalogTrack(
                    videoId = "sp:dz_$tid",
                    title = title,
                    artist = artistName,
                    album = albTitle,
                    durationMs = durMs,
                    artworkUrl = albArt,
                    artistBrowseId = artId?.let { "spotify:dz_artist:$it" },
                    albumBrowseId = albId?.let { "spotify:dz_album:$it" }
                )
            }.orEmpty().distinctBy { it.videoId }

            val artists = artistsDef?.await()?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val aid = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val pic = obj["picture_big"]?.jsonPrimitive?.contentOrNull
                    ?: obj["picture_xl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["picture_medium"]?.jsonPrimitive?.contentOrNull
                val fans = obj["nb_fan"]?.jsonPrimitive?.longOrNull ?: 0L
                val fansLabel = when {
                    fans >= 1_000_000L -> String.format(java.util.Locale.US, "%.1fM", fans / 1_000_000.0)
                    fans >= 1_000L -> "${fans / 1_000L}K"
                    fans > 0L -> fans.toString()
                    else -> ""
                }
                OnlineCatalogCard(
                    itemType = OnlineItemType.ARTIST,
                    title = name,
                    subtitle = if (fansLabel.isNotBlank()) "$fansLabel fans • Deezer" else "Artist • Deezer",
                    artworkUrl = pic,
                    browseId = "spotify:dz_artist:$aid"
                )
            }.orEmpty().distinctBy { it.browseId }

            val albums = albumsDef?.await()?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val alid = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val artistName = (obj["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val cover = obj["cover_big"]?.jsonPrimitive?.contentOrNull
                    ?: obj["cover_xl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["cover_medium"]?.jsonPrimitive?.contentOrNull
                OnlineCatalogCard(
                    itemType = OnlineItemType.ALBUM,
                    title = title,
                    subtitle = listOf(artistName, "Deezer").filter { it.isNotBlank() }.joinToString(" • "),
                    artworkUrl = cover,
                    browseId = "spotify:dz_album:$alid"
                )
            }.orEmpty().distinctBy { it.browseId }

            val playlists = playlistsDef?.await()?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val pid = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val creator = (obj["user"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val count = obj["nb_tracks"]?.jsonPrimitive?.longOrNull ?: 0L
                val cover = obj["picture_big"]?.jsonPrimitive?.contentOrNull
                    ?: obj["picture_xl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["picture_medium"]?.jsonPrimitive?.contentOrNull
                OnlineCatalogCard(
                    itemType = OnlineItemType.PLAYLIST,
                    title = title,
                    subtitle = listOfNotNull(
                        creator.takeIf { it.isNotBlank() },
                        if (count > 0L) "$count tracks" else null,
                        "Deezer"
                    ).joinToString(" • "),
                    artworkUrl = cover,
                    browseId = "spotify:dz_playlist:$pid"
                )
            }.orEmpty().distinctBy { it.browseId }

            if (songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && fetchFailed.get()) {
                return@coroutineScope Result.failure(
                    IllegalStateException("Spotify is rate-limited and Deezer fallback search couldn't be reached right now.")
                )
            }

            val topResult = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.computeBestTopResult(
                query = query,
                fallbackTop = null,
                songs = songs,
                artists = artists,
                albums = albums,
                playlists = playlists
            )

            Result.success(
                OnlineSearchBundle(
                    query = query,
                    topResult = topResult,
                    songs = songs,
                    artists = artists,
                    albums = albums,
                    playlists = playlists,
                    sourceFallbackNotice = fallbackNotice
                )
            )
        }
    }

    suspend fun fetchShowDetail(rawShowId: String): Result<com.rexmusic.app.domain.model.OnlinePlaylistDetail> =
        withContext(Dispatchers.IO) {
            val showId = rawShowId.removePrefix("spotify:show:").trim()
            if (showId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Podcast ID unavailable."))
            val token = authManager.getValidAccessToken().getOrElse {
                return@withContext Result.failure(it)
            }
            val bearer = "Bearer $token"
            return@withContext runCatching {
                coroutineScope {
                    val showDef = async { authManager.authenticatedWebApi.getShowRaw(bearer, showId) }
                    val epsPage1Def = async { authManager.authenticatedWebApi.getShowEpisodesRaw(bearer, showId, limit = 20, offset = 0) }
                    val epsPage2Def = async {
                        runCatching { authManager.authenticatedWebApi.getShowEpisodesRaw(bearer, showId, limit = 20, offset = 20) }.getOrNull()
                    }
                    val showResp = showDef.await()
                    if (!showResp.isSuccessful) {
                        val apiMsg = SpotifyJsonParser.extractSpotifyErrorMessage(showResp)
                        throw IllegalStateException(
                            RexErrorTranslator.translateSpotifySyncError(
                                endpointLabel = "podcast",
                                httpCode = showResp.code(),
                                spotifyErrorMessage = apiMsg
                            ).message
                        )
                    }
                    val showObj = showResp.body()
                    val eps1 = epsPage1Def.await().takeIf { it.isSuccessful }?.body()
                    val eps2 = epsPage2Def.await()?.takeIf { it.isSuccessful }?.body()
                    val base = SpotifyJsonParser.parseShowDetail(showObj, eps1)
                        ?: throw IllegalStateException("Podcast details unavailable.")
                    val extraEps = SpotifyJsonParser.parseEpisodesPage(
                        obj = eps2,
                        fallbackShowName = base.title,
                        fallbackShowId = showId,
                        fallbackArt = base.artworkUrl
                    ).items
                    base.copy(tracks = (base.tracks + extraEps).distinctBy { it.videoId })
                }
            }
        }

    suspend fun fetchAudiobookDetail(rawBookId: String): Result<com.rexmusic.app.domain.model.OnlinePlaylistDetail> =
        withContext(Dispatchers.IO) {
            val bookId = rawBookId.removePrefix("spotify:audiobook:").trim()
            if (bookId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Audiobook ID unavailable."))
            val token = authManager.getValidAccessToken().getOrElse {
                return@withContext Result.failure(it)
            }
            val bearer = "Bearer $token"
            return@withContext runCatching {
                coroutineScope {
                    val bookDef = async { authManager.authenticatedWebApi.getAudiobookRaw(bearer, bookId) }
                    val chapDef = async {
                        runCatching { authManager.authenticatedWebApi.getAudiobookChaptersRaw(bearer, bookId, limit = 20, offset = 0) }.getOrNull()
                    }
                    val bookResp = bookDef.await()
                    if (!bookResp.isSuccessful) {
                        val apiMsg = SpotifyJsonParser.extractSpotifyErrorMessage(bookResp)
                        throw IllegalStateException(
                            RexErrorTranslator.translateSpotifySyncError(
                                endpointLabel = "audiobook",
                                httpCode = bookResp.code(),
                                spotifyErrorMessage = apiMsg
                            ).message
                        )
                    }
                    val chapObj = chapDef.await()?.takeIf { it.isSuccessful }?.body()
                    SpotifyJsonParser.parseAudiobookDetail(bookResp.body(), chapObj)
                        ?: throw IllegalStateException("Audiobook details unavailable.")
                }
            }
        }

    suspend fun resolveAndFetchArtistByName(rawArtistName: String): Result<OnlineArtistDetail> =
        withContext(Dispatchers.IO) {
            val clean = LibraryMetadataEngine.extractPrimaryArtist(rawArtistName, "")
                .ifBlank { rawArtistName.trim() }
            if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("Artist unavailable"))
            val searchRes = search(clean, OnlineSearchFilter.ARTISTS).getOrElse { return@withContext Result.failure(it) }
            val normTarget = LibraryMetadataEngine.normalizeMatchKey(clean)
            val best = searchRes.artists.firstOrNull {
                LibraryMetadataEngine.normalizeMatchKey(it.title) == normTarget
            } ?: searchRes.artists.firstOrNull()
                ?: return@withContext Result.failure(IllegalStateException("Couldn't find \"$clean\" on Spotify."))
            val artistId = best.browseId ?: return@withContext Result.failure(IllegalStateException("Artist ID unavailable."))
            fetchArtistDetail(artistId)
        }

    suspend fun fetchArtistDetail(rawSpotifyArtistId: String): Result<OnlineArtistDetail> =
        withContext(Dispatchers.IO) {
            val artistId = rawSpotifyArtistId.removePrefix("spotify:artist:").trim()
            if (artistId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Artist unavailable"))
            val cachedArtist = artistDetailCache[artistId]
            if (cachedArtist != null && (System.currentTimeMillis() - cachedArtist.first) in 0L until ARTIST_DETAIL_CACHE_TTL_MS) {
                val canonical = "spotify:artist:$artistId"
                val liveSubscribed = artistId !in locallyUnfollowedArtistIds &&
                    (cachedArtist.second.isSubscribed || _followedArtists.value.any { it.browseId == canonical })
                return@withContext Result.success(
                    if (liveSubscribed != cachedArtist.second.isSubscribed) {
                        cachedArtist.second.copy(isSubscribed = liveSubscribed)
                    } else {
                        cachedArtist.second
                    }
                )
            }
            val token = authManager.getValidAccessToken().getOrElse {
                return@withContext Result.failure(it)
            }
            val bearer = "Bearer $token"

            return@withContext withTimeoutOrNull(12_000L) {
                runCatching {
                    coroutineScope {
                        val sawRateLimit = AtomicBoolean(false)
                        val profileDef = async { authManager.authenticatedWebApi.getArtist(bearer, artistId) }
                        val topDef = async {
                            runCatching {
                                val r = authManager.authenticatedWebApi.getArtistTopTracks(bearer, artistId)
                                if (r.code() == 429) sawRateLimit.set(true)
                                r
                            }.getOrNull()
                        }
                        // Feb 2026 Personal/Dev Mode cap: /artists/{id}/albums requires limit 1..10.
                        // Paginate across album, single, appears_on & compilation for a complete discography.
                        val albumsDef = async { fetchArtistReleasesPaginated(bearer, artistId, "album", maxPages = 5, rateLimitFlag = sawRateLimit) }
                        val singlesDef = async { fetchArtistReleasesPaginated(bearer, artistId, "single", maxPages = 5, rateLimitFlag = sawRateLimit) }
                        val appearsOnDef = async { fetchArtistReleasesPaginated(bearer, artistId, "appears_on", maxPages = 3, rateLimitFlag = sawRateLimit) }
                        val compilationsDef = async { fetchArtistReleasesPaginated(bearer, artistId, "compilation", maxPages = 2, rateLimitFlag = sawRateLimit) }

                        val profileResp = profileDef.await()
                        if (profileResp.code() == 429) {
                            error("Spotify is briefly busy — please try again in a few seconds.")
                        }
                        val profileBody = profileResp.body()
                            ?: error("Artist details unavailable on Spotify")
                        val name = profileBody["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Artist" }
                        val normTarget = LibraryMetadataEngine.normalizeMatchKey(name)
                        val artUrl = (profileBody["images"] as? JsonArray)
                            ?.firstOrNull()
                            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                        val followers = (profileBody["followers"] as? JsonObject)
                            ?.get("total")?.jsonPrimitive?.longOrNull ?: 0L
                        val genres = (profileBody["genres"] as? JsonArray)
                            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                            ?.take(3)
                            ?.joinToString(" • ")
                            .orEmpty()

                        // Fetch public bio/fan stats in parallel if Spotify Dev Mode omitted followers/genres
                        val publicMetaDef = if (followers == 0L || genres.isBlank()) {
                            async {
                                withTimeoutOrNull(3_000L) {
                                    val fetcher = publicMetadataFetcher
                                    if (fetcher != null) fetcher(name)
                                    else if (authManager.apiBaseUrlOverride == null) defaultFetchPublicArtistBioAndStats(name)
                                    else null
                                }
                            }
                        } else null

                        var albums = albumsDef.await()
                        var singles = singlesDef.await()
                        var appearsOn = (appearsOnDef.await() + compilationsDef.await())
                            .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                        var relatedArtists: List<OnlineCatalogCard> = emptyList()
                        var playlistsByArtist: List<OnlineCatalogCard> = emptyList()

                        val artistPlaylistsDef = if (!sawRateLimit.get()) {
                            async {
                                withTimeoutOrNull(3_500L) {
                                    runCatching {
                                        val pResp = authManager.authenticatedWebApi.searchCatalog(
                                            bearer = bearer,
                                            query = "This Is $name",
                                            type = "playlist",
                                            limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                            offset = 0
                                        )
                                        if (pResp.isSuccessful) {
                                            parseSpotifySearchPlaylists(pResp.body()?.get("playlists") as? JsonObject)
                                                .filterNot { isUnplayablePersonalizedMixId(it.playlistId ?: it.browseId) }
                                                .take(10)
                                        } else emptyList()
                                    }.getOrDefault(emptyList())
                                }.orEmpty()
                            }
                        } else null

                        // Layer 2: if all 3 filtered calls came back empty, try 1 unfiltered call (no include_groups)
                        if (albums.isEmpty() && singles.isEmpty() && appearsOn.isEmpty() && !sawRateLimit.get()) {
                            val unfiltered = runCatching {
                                authManager.authenticatedWebApi.getArtistAlbums(
                                    bearer = bearer,
                                    artistId = artistId,
                                    includeGroups = null,
                                    limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                    offset = 0
                                )
                            }.getOrNull()
                            if (unfiltered?.code() == 429) sawRateLimit.set(true)
                            if (unfiltered?.isSuccessful == true) {
                                val partitioned = partitionArtistReleaseItems(
                                    items = unfiltered.body()?.get("items") as? JsonArray,
                                    artistId = artistId,
                                    normArtistName = normTarget
                                )
                                albums = partitioned.first
                                singles = partitioned.second
                                appearsOn = partitioned.third
                            }
                        }

                        // Layer 3: Spotify Search album fallback (keeps 100% real spotify:album:* URIs!)
                        if ((albums.isEmpty() || singles.isEmpty()) && !sawRateLimit.get()) {
                            val searchAlbItems = buildList {
                                val p1 = runCatching {
                                    authManager.authenticatedWebApi.searchCatalog(
                                        bearer = bearer,
                                        query = "artist:\"$name\"",
                                        type = "album",
                                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                        offset = 0
                                    )
                                }.getOrNull()
                                if (p1?.code() == 429) sawRateLimit.set(true)
                                val body1 = p1?.takeIf { it.isSuccessful }?.body()
                                val arr1 = (body1?.get("albums") as? JsonObject)?.get("items") as? JsonArray
                                if (arr1 != null) addAll(arr1)
                                val hasNext = !(body1?.get("albums") as? JsonObject)?.get("next")?.jsonPrimitive?.contentOrNull.isNullOrBlank()
                                if (hasNext && !sawRateLimit.get()) {
                                    val p2 = runCatching {
                                        authManager.authenticatedWebApi.searchCatalog(
                                            bearer = bearer,
                                            query = "artist:\"$name\"",
                                            type = "album",
                                            limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                            offset = SPOTIFY_SEARCH_MAX_LIMIT
                                        )
                                    }.getOrNull()
                                    if (p2?.code() == 429) sawRateLimit.set(true)
                                    val arr2 = (p2?.takeIf { it.isSuccessful }?.body()?.get("albums") as? JsonObject)?.get("items") as? JsonArray
                                    if (arr2 != null) addAll(arr2)
                                }
                            }
                            if (searchAlbItems.isNotEmpty()) {
                                val partitioned = partitionArtistReleaseItems(
                                    items = JsonArray(searchAlbItems),
                                    artistId = artistId,
                                    normArtistName = normTarget
                                )
                                if (albums.isEmpty()) albums = partitioned.first
                                if (singles.isEmpty()) singles = partitioned.second
                                if (appearsOn.isEmpty()) appearsOn = partitioned.third
                            }
                        }

                        val topResp = topDef.await()
                        val collectedSongs = mutableListOf<OnlineCatalogTrack>()
                        if (topResp?.isSuccessful == true) {
                            collectedSongs.addAll(parseTrackArray(topResp.body()?.get("tracks") as? JsonArray))
                        }

                        // Layer 4: enrich Top Songs up to ~15–25 tracks so "See all" meaningfully expands
                        if (collectedSongs.distinctBy { it.videoId }.size < 12 && !sawRateLimit.get()) {
                            val s1 = runCatching {
                                authManager.authenticatedWebApi.searchCatalog(
                                    bearer = bearer,
                                    query = "artist:\"$name\"",
                                    type = "track",
                                    limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                    offset = 0
                                )
                            }.getOrNull()
                            if (s1?.code() == 429) sawRateLimit.set(true)
                            if (s1?.isSuccessful == true) {
                                collectedSongs.addAll(
                                    parseSpotifySearchTracks(s1.body()?.get("tracks") as? JsonObject)
                                        .filter { tr ->
                                            tr.artistBrowseId == "spotify:artist:$artistId" ||
                                                LibraryMetadataEngine.normalizeMatchKey(tr.artist).contains(normTarget)
                                        }
                                )
                            }
                            if (collectedSongs.distinctBy { it.videoId }.size < 12 && !sawRateLimit.get()) {
                                val s2 = runCatching {
                                    authManager.authenticatedWebApi.searchCatalog(
                                        bearer = bearer,
                                        query = "artist:\"$name\"",
                                        type = "track",
                                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                        offset = SPOTIFY_SEARCH_MAX_LIMIT
                                    )
                                }.getOrNull()
                                if (s2?.code() == 429) sawRateLimit.set(true)
                                if (s2?.isSuccessful == true) {
                                    collectedSongs.addAll(
                                        parseSpotifySearchTracks(s2.body()?.get("tracks") as? JsonObject)
                                            .filter { tr ->
                                                tr.artistBrowseId == "spotify:artist:$artistId" ||
                                                    LibraryMetadataEngine.normalizeMatchKey(tr.artist).contains(normTarget)
                                            }
                                    )
                                }
                            }
                        }

                        val historyMatches = _cachedHomeFeed.value.historyTracks.filter { tr ->
                            tr.artistBrowseId == "spotify:artist:$artistId" ||
                                LibraryMetadataEngine.normalizeMatchKey(tr.artist).contains(normTarget)
                        }
                        collectedSongs.addAll(historyMatches)

                        if (collectedSongs.distinctBy { it.videoId }.size < 12 && albums.isNotEmpty() && !sawRateLimit.get()) {
                            val latestAlbId = albums.first().browseId?.removePrefix("spotify:album:").orEmpty()
                            if (latestAlbId.isNotBlank()) {
                                val albTracksResp = runCatching {
                                    authManager.authenticatedWebApi.getAlbumTracks(bearer, latestAlbId, limit = 20, offset = 0)
                                }.getOrNull()
                                if (albTracksResp?.isSuccessful == true) {
                                    val albArt = albums.first().artworkUrl
                                    val albTitle = albums.first().title
                                    albTracksResp.body()?.items.orEmpty().forEach { dto ->
                                        val artStr = dto.artists.joinToString(", ") { it.name }.ifBlank { name }
                                        collectedSongs.add(
                                            OnlineCatalogTrack(
                                                videoId = "sp:${dto.id}",
                                                title = dto.name,
                                                artist = artStr,
                                                album = albTitle,
                                                durationMs = dto.durationMs,
                                                artworkUrl = albArt,
                                                artistBrowseId = "spotify:artist:$artistId",
                                                albumBrowseId = "spotify:album:$latestAlbId",
                                                isrc = dto.externalIds?.isrc
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        val topSongs = collectedSongs
                            .distinctBy { it.videoId }
                            .distinctBy { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 2000L}" }
                            .take(25)

                        // Layer 5: guarantee tappable Albums / Featured On cards from track metadata if API returned empty
                        if (albums.isEmpty() || appearsOn.isEmpty()) {
                            val derivedOwn = mutableListOf<OnlineCatalogCard>()
                            val derivedCollabs = mutableListOf<OnlineCatalogCard>()
                            topSongs.forEach { tr ->
                                val albBid = tr.albumBrowseId?.takeIf { it.startsWith("spotify:album:") } ?: return@forEach
                                val albName = tr.album.takeIf { it.isNotBlank() } ?: return@forEach
                                val card = OnlineCatalogCard(
                                    itemType = OnlineItemType.ALBUM,
                                    title = albName,
                                    subtitle = tr.artist,
                                    artworkUrl = tr.artworkUrl,
                                    browseId = albBid
                                )
                                val isPrimary = tr.artistBrowseId == "spotify:artist:$artistId" ||
                                    LibraryMetadataEngine.normalizeMatchKey(
                                        LibraryMetadataEngine.extractPrimaryArtist(tr.artist, "")
                                    ) == normTarget
                                if (isPrimary) derivedOwn.add(card) else derivedCollabs.add(card)
                            }
                            if (albums.isEmpty() && derivedOwn.isNotEmpty()) {
                                albums = derivedOwn.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                            }
                            if (appearsOn.isEmpty() && derivedCollabs.isNotEmpty()) {
                                appearsOn = derivedCollabs.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                            }
                        }

                        val publicMeta = publicMetaDef?.await()
                        var finalArtUrl = artUrl
                        var finalTopSongs = topSongs
                        var finalAlbums = albums
                        var finalSingles = singles
                        var finalAppearsOn = appearsOn
                        var subText = when {
                            followers > 0L -> "${formatFollowerCount(followers)} followers"
                            publicMeta != null && publicMeta.first.isNotBlank() -> publicMeta.first
                            else -> ""
                        }
                        val descriptionText = when {
                            publicMeta != null && publicMeta.second.isNotBlank() && genres.isNotBlank() ->
                                "$genres\n\n${publicMeta.second}"
                            publicMeta != null && publicMeta.second.isNotBlank() -> publicMeta.second
                            else -> genres
                        }

                        // ArtistCompletenessEngine: verify every section loaded AND merge missing
                        // songs/albums/singles/EPs/compilations/related artists via Deezer's open public API.
                        val needsSongs = finalTopSongs.size < 10
                        val needsAlbums = finalAlbums.size < 6
                        val needsSingles = finalSingles.size < 6
                        val needsRelated = relatedArtists.isEmpty()
                        val needsArtwork = finalArtUrl.isNullOrBlank()
                        val needsStats = subText.isBlank()
                        if (needsSongs || needsAlbums || needsSingles || needsRelated || needsArtwork || needsStats) {
                            val dzFallback = withTimeoutOrNull(4_500L) {
                                val custom = deezerCatalogFallbackFetcher
                                if (custom != null) custom(name)
                                else if (authManager.apiBaseUrlOverride == null) {
                                    defaultFetchDeezerArtistCatalogFallback(
                                        artistName = name,
                                        spotifyArtistId = artistId,
                                        includeSongs = needsSongs,
                                        includeReleases = needsAlbums || needsSingles
                                    )
                                } else null
                            }
                            if (dzFallback != null) {
                                if (finalArtUrl.isNullOrBlank() && !dzFallback.artworkUrl.isNullOrBlank()) {
                                    finalArtUrl = dzFallback.artworkUrl
                                }
                                if (subText.isBlank() && dzFallback.fansText.isNotBlank()) {
                                    subText = dzFallback.fansText
                                }
                                if (needsSongs && dzFallback.topSongs.isNotEmpty()) {
                                    finalTopSongs = (finalTopSongs + dzFallback.topSongs)
                                        .distinctBy { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 2000L}" }
                                        .take(30)
                                }
                                if (needsAlbums && dzFallback.albums.isNotEmpty()) {
                                    finalAlbums = (finalAlbums + dzFallback.albums)
                                        .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                                }
                                if (needsSingles && dzFallback.singles.isNotEmpty()) {
                                    finalSingles = (finalSingles + dzFallback.singles)
                                        .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                                }
                                if (dzFallback.compilations.isNotEmpty()) {
                                    finalAppearsOn = (finalAppearsOn + dzFallback.compilations)
                                        .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                                }
                                if (needsRelated && dzFallback.relatedArtists.isNotEmpty()) {
                                    relatedArtists = dzFallback.relatedArtists
                                }
                            }
                        }

                        // Tertiary fallback: iTunes Search API (zero regional UMG blocks — rescues artists
                        // like The Weeknd, Doja Cat, Rihanna & Dua Lipa when Deezer returns empty data:[]).
                        val stillNeedsSongs = finalTopSongs.size < 10
                        val stillNeedsAlbums = finalAlbums.size < 6
                        val stillNeedsSingles = finalSingles.size < 6
                        if (stillNeedsSongs || stillNeedsAlbums || stillNeedsSingles) {
                            val itFallback = withTimeoutOrNull(4_500L) {
                                val custom = itunesCatalogFallbackFetcher
                                if (custom != null) custom(name)
                                else if (authManager.apiBaseUrlOverride == null) {
                                    defaultFetchItunesArtistCatalogFallback(
                                        artistName = name,
                                        spotifyArtistId = artistId,
                                        includeSongs = stillNeedsSongs,
                                        includeReleases = stillNeedsAlbums || stillNeedsSingles
                                    )
                                } else null
                            }
                            if (itFallback != null) {
                                if (finalArtUrl.isNullOrBlank() && !itFallback.artworkUrl.isNullOrBlank()) {
                                    finalArtUrl = itFallback.artworkUrl
                                }
                                if (stillNeedsSongs && itFallback.topSongs.isNotEmpty()) {
                                    finalTopSongs = (finalTopSongs + itFallback.topSongs)
                                        .distinctBy { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 2000L}" }
                                        .take(30)
                                }
                                if (stillNeedsAlbums && itFallback.albums.isNotEmpty()) {
                                    finalAlbums = (finalAlbums + itFallback.albums)
                                        .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                                }
                                if (stillNeedsSingles && itFallback.singles.isNotEmpty()) {
                                    finalSingles = (finalSingles + itFallback.singles)
                                        .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                                }
                                if (itFallback.compilations.isNotEmpty()) {
                                    finalAppearsOn = (finalAppearsOn + itFallback.compilations)
                                        .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.title) }
                                }
                            }
                        }

                        playlistsByArtist = artistPlaylistsDef?.await().orEmpty()

                        val isFollowed = artistId !in locallyUnfollowedArtistIds &&
                            _followedArtists.value.any { it.browseId == "spotify:artist:$artistId" }
                        val detailResult = OnlineArtistDetail(
                            channelId = "spotify:artist:$artistId",
                            name = name,
                            description = descriptionText,
                            subscribersText = subText,
                            artworkUrl = finalArtUrl,
                            isSubscribed = isFollowed,
                            radioPlaylistId = "spotify:radio:$artistId:$name",
                            topSongs = finalTopSongs,
                            albums = finalAlbums,
                            singles = finalSingles,
                            featuredOn = finalAppearsOn,
                            playlistsByArtist = playlistsByArtist,
                            relatedArtists = relatedArtists
                        )
                        if (artistDetailCache.size >= 24 && !artistDetailCache.containsKey(artistId)) {
                            val oldestKey = artistDetailCache.entries.minByOrNull { it.value.first }?.key
                            if (oldestKey != null) artistDetailCache.remove(oldestKey)
                        }
                        artistDetailCache[artistId] = System.currentTimeMillis() to detailResult
                        detailResult
                    }
                }
            } ?: Result.failure(IllegalStateException("Spotify is taking too long — please retry."))
        }

    private suspend fun fetchArtistReleasesPaginated(
        bearer: String,
        artistId: String,
        includeGroup: String,
        maxPages: Int,
        rateLimitFlag: AtomicBoolean? = null
    ): List<OnlineCatalogCard> {
        val collected = mutableListOf<Pair<OnlineCatalogCard, String>>()
        for (pageIdx in 0 until maxPages) {
            val resp = runCatching {
                authManager.authenticatedWebApi.getArtistAlbums(
                    bearer = bearer,
                    artistId = artistId,
                    includeGroups = includeGroup,
                    limit = SPOTIFY_SEARCH_MAX_LIMIT,
                    offset = pageIdx * SPOTIFY_SEARCH_MAX_LIMIT
                )
            }.getOrNull() ?: break
            if (resp.code() == 429) {
                rateLimitFlag?.set(true)
                break
            }
            if (!resp.isSuccessful) break
            val body = resp.body() ?: break
            val pageItems = parseAlbumCardsWithDates(body["items"] as? JsonArray)
            if (pageItems.isEmpty()) break
            collected.addAll(pageItems)
            val nextUrl = body["next"]?.jsonPrimitive?.contentOrNull
            if (nextUrl.isNullOrBlank()) break
        }
        return collected
            .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun partitionArtistReleaseItems(
        items: JsonArray?,
        artistId: String,
        normArtistName: String
    ): Triple<List<OnlineCatalogCard>, List<OnlineCatalogCard>, List<OnlineCatalogCard>> {
        val albums = mutableListOf<Pair<OnlineCatalogCard, String>>()
        val singles = mutableListOf<Pair<OnlineCatalogCard, String>>()
        val appearsOn = mutableListOf<Pair<OnlineCatalogCard, String>>()
        items?.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val card = parseSingleAlbumObject(obj) ?: return@forEach
            val date = obj["release_date"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val group = obj["album_group"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val type = obj["album_type"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val artistsArr = obj["artists"] as? JsonArray
            val isArtistListed = artistsArr?.any { a ->
                val ao = a as? JsonObject ?: return@any false
                ao["id"]?.jsonPrimitive?.contentOrNull == artistId ||
                    LibraryMetadataEngine.normalizeMatchKey(ao["name"]?.jsonPrimitive?.contentOrNull.orEmpty()) == normArtistName
            } == true
            val isPrimary = artistsArr?.firstOrNull()?.let { a ->
                val ao = a as? JsonObject ?: return@let false
                ao["id"]?.jsonPrimitive?.contentOrNull == artistId ||
                    LibraryMetadataEngine.normalizeMatchKey(ao["name"]?.jsonPrimitive?.contentOrNull.orEmpty()) == normArtistName
            } == true
            when {
                group == "appears_on" || (group.isBlank() && !isPrimary && isArtistListed) ->
                    appearsOn.add(card to date)
                group == "single" || type == "single" ->
                    singles.add(card to date)
                group == "album" || type == "album" ->
                    albums.add(card to date)
                isArtistListed ->
                    appearsOn.add(card to date)
            }
        }
        return Triple(
            albums.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first },
            singles.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first },
            appearsOn.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first }
        )
    }

    private suspend fun defaultFetchPublicArtistBioAndStats(artistName: String): Pair<String, String>? {
        val clean = artistName.trim()
        if (clean.isBlank()) return null
        val cacheKey = LibraryMetadataEngine.normalizeMatchKey(clean)
        publicMetaCache[cacheKey]?.let { return it }

        val result = coroutineScope {
            val fansDef = async {
                runCatching {
                    val enc = URLEncoder.encode(clean, "UTF-8")
                    val req = Request.Builder().url("https://api.deezer.com/search/artist?q=$enc&limit=3").build()
                    publicMetaClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use ""
                        val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                        val data = root["data"] as? JsonArray ?: return@use ""
                        val match = data.firstOrNull { el ->
                            val nm = (el as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                            LibraryMetadataEngine.normalizeMatchKey(nm) == cacheKey
                        } as? JsonObject ?: return@use ""
                        val fans = match["nb_fan"]?.jsonPrimitive?.longOrNull ?: 0L
                        if (fans > 0L) "${formatFollowerCount(fans)} fans" else ""
                    }
                }.getOrDefault("")
            }
            val bioDef = async {
                runCatching {
                    val wikiTitle = URLEncoder.encode(clean.replace(' ', '_'), "UTF-8")
                    val req = Request.Builder()
                        .url("https://en.wikipedia.org/api/rest_v1/page/summary/$wikiTitle")
                        .header("User-Agent", "RexMusic/1.0 (https://github.com/shuban2007/rexmusic)")
                        .build()
                    publicMetaClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use ""
                        val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                        val type = root["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (type == "disambiguation") return@use ""
                        val extract = root["extract"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                        val lower = extract.lowercase()
                        val isMusicBio = listOf(
                            "singer", "rapper", "musician", "band", "songwriter",
                            "record producer", "producer", "vocalist", "artist", "dj", "hip-hop", "album"
                        ).any { lower.contains(it) }
                        if (isMusicBio && extract.length > 30) extract else ""
                    }
                }.getOrDefault("")
            }
            val fans = fansDef.await()
            val bio = bioDef.await()
            if (fans.isBlank() && bio.isBlank()) null else (fans to bio)
        }
        if (result != null) publicMetaCache[cacheKey] = result
        return result
    }

    private suspend fun defaultFetchDeezerArtistCatalogFallback(
        artistName: String,
        spotifyArtistId: String,
        includeSongs: Boolean,
        includeReleases: Boolean
    ): DeezerArtistCatalogFallback? {
        val clean = artistName.trim()
        if (clean.isBlank()) return null
        val cacheKey = LibraryMetadataEngine.normalizeMatchKey(clean)
        deezerCatalogCache[cacheKey]?.let { cached ->
            val hasNeededSongs = !includeSongs || cached.topSongs.isNotEmpty()
            val hasNeededReleases = !includeReleases || cached.albums.isNotEmpty() || cached.singles.isNotEmpty()
            if (hasNeededSongs && hasNeededReleases) return cached
        }

        val enc = URLEncoder.encode(clean, "UTF-8")
        val matchedArtist = runCatching {
            val req = Request.Builder().url("https://api.deezer.com/search/artist?q=$enc&limit=5").build()
            publicMetaClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                val data = root["data"] as? JsonArray ?: return@use null
                data.firstOrNull { el ->
                    val nm = (el as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    LibraryMetadataEngine.normalizeMatchKey(nm) == cacheKey
                } as? JsonObject
            }
        }.getOrNull() ?: return null

        val dzId = matchedArtist["id"]?.jsonPrimitive?.longOrNull ?: return null
        val fans = matchedArtist["nb_fan"]?.jsonPrimitive?.longOrNull ?: 0L
        val fansText = if (fans > 0L) "${formatFollowerCount(fans)} fans" else ""
        val artUrl = matchedArtist["picture_xl"]?.jsonPrimitive?.contentOrNull
            ?: matchedArtist["picture_big"]?.jsonPrimitive?.contentOrNull
            ?: matchedArtist["picture_medium"]?.jsonPrimitive?.contentOrNull

        val (topSongs, albumsTriple, relatedArtistsList) = coroutineScope {
            val songsDef = if (includeSongs) {
                async {
                    runCatching {
                        val req = Request.Builder().url("https://api.deezer.com/artist/$dzId/top?limit=25").build()
                        publicMetaClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use emptyList()
                            val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                            val data = root["data"] as? JsonArray ?: return@use emptyList()
                            data.mapNotNull { el ->
                                val obj = el as? JsonObject ?: return@mapNotNull null
                                val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                                val contribArr = obj["contributors"] as? JsonArray
                                val artistStr = contribArr
                                    ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                                    ?.distinct()
                                    ?.joinToString(", ")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: (obj["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                                    ?: clean
                                val albObj = obj["album"] as? JsonObject
                                val albId = albObj?.get("id")?.jsonPrimitive?.longOrNull
                                val albTitle = albObj?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
                                val albArt = albObj?.get("cover_big")?.jsonPrimitive?.contentOrNull
                                    ?: albObj?.get("cover_xl")?.jsonPrimitive?.contentOrNull
                                    ?: albObj?.get("cover_medium")?.jsonPrimitive?.contentOrNull
                                val durMs = (obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L
                                OnlineCatalogTrack(
                                    videoId = "sp:dz_$id",
                                    title = title,
                                    artist = artistStr,
                                    album = albTitle,
                                    durationMs = durMs,
                                    artworkUrl = albArt ?: artUrl,
                                    artistBrowseId = "spotify:artist:$spotifyArtistId",
                                    albumBrowseId = albId?.let { "spotify:dz_album:$it" }
                                )
                            }
                        }
                    }.getOrDefault(emptyList())
                }
            } else null

            val releasesDef = if (includeReleases) {
                async {
                    runCatching {
                        val req = Request.Builder().url("https://api.deezer.com/artist/$dzId/albums?limit=50").build()
                        publicMetaClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use Triple(emptyList(), emptyList(), emptyList())
                            val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                            val data = root["data"] as? JsonArray ?: return@use Triple(emptyList(), emptyList(), emptyList())
                            val albumsList = mutableListOf<Pair<OnlineCatalogCard, String>>()
                            val singlesList = mutableListOf<Pair<OnlineCatalogCard, String>>()
                            val compsList = mutableListOf<Pair<OnlineCatalogCard, String>>()
                            data.forEach { el ->
                                val obj = el as? JsonObject ?: return@forEach
                                val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@forEach
                                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                                val date = obj["release_date"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val year = date.take(4)
                                val recordType = obj["record_type"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                                val cover = obj["cover_big"]?.jsonPrimitive?.contentOrNull
                                    ?: obj["cover_xl"]?.jsonPrimitive?.contentOrNull
                                    ?: obj["cover_medium"]?.jsonPrimitive?.contentOrNull
                                val card = OnlineCatalogCard(
                                    itemType = OnlineItemType.ALBUM,
                                    title = title,
                                    subtitle = listOf(clean, year).filter { it.isNotBlank() }.joinToString(" • "),
                                    artworkUrl = cover,
                                    browseId = "spotify:dz_album:$id"
                                )
                                when (recordType) {
                                    "single", "ep" -> singlesList.add(card to date)
                                    "compile", "compilation" -> compsList.add(card to date)
                                    else -> albumsList.add(card to date)
                                }
                            }
                            Triple(
                                albumsList.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first },
                                singlesList.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first },
                                compsList.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first }
                            )
                        }
                    }.getOrDefault(Triple(emptyList(), emptyList(), emptyList()))
                }
            } else null

            val relatedDef = async {
                runCatching {
                    val req = Request.Builder().url("https://api.deezer.com/artist/$dzId/related?limit=15").build()
                    publicMetaClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use emptyList()
                        val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                        val data = root["data"] as? JsonArray ?: return@use emptyList()
                        data.mapNotNull { el ->
                            val obj = el as? JsonObject ?: return@mapNotNull null
                            val rName = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                            val rPic = obj["picture_big"]?.jsonPrimitive?.contentOrNull
                                ?: obj["picture_xl"]?.jsonPrimitive?.contentOrNull
                                ?: obj["picture_medium"]?.jsonPrimitive?.contentOrNull
                            OnlineCatalogCard(
                                itemType = OnlineItemType.ARTIST,
                                title = rName,
                                subtitle = "Artist",
                                artworkUrl = rPic,
                                browseId = null
                            )
                        }
                    }
                }.getOrDefault(emptyList())
            }

            Triple(
                songsDef?.await().orEmpty(),
                releasesDef?.await() ?: Triple(emptyList(), emptyList(), emptyList()),
                relatedDef.await()
            )
        }

        val fallback = DeezerArtistCatalogFallback(
            artistId = dzId,
            fansText = fansText,
            artworkUrl = artUrl,
            topSongs = topSongs,
            albums = albumsTriple.first,
            singles = albumsTriple.second,
            compilations = albumsTriple.third,
            relatedArtists = relatedArtistsList
        )
        deezerCatalogCache[cacheKey] = fallback
        return fallback
    }

    suspend fun fetchDeezerAlbumDetail(rawBrowseId: String): Result<OnlineAlbumDetail> = withContext(Dispatchers.IO) {
        val dzAlbumId = rawBrowseId.removePrefix("spotify:dz_album:").trim()
        if (dzAlbumId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Album unavailable"))
        deezerAlbumDetailCache[dzAlbumId]?.let { return@withContext Result.success(it) }
        return@withContext runCatching {
            val req = Request.Builder().url("https://api.deezer.com/album/$dzAlbumId").build()
            publicMetaClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Couldn't load album details right now.")
                val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                val title = root["title"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Album" }
                val artist = (root["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val year = root["release_date"]?.jsonPrimitive?.contentOrNull?.take(4).orEmpty()
                val cover = root["cover_xl"]?.jsonPrimitive?.contentOrNull
                    ?: root["cover_big"]?.jsonPrimitive?.contentOrNull
                    ?: root["cover_medium"]?.jsonPrimitive?.contentOrNull
                val tracksData = (root["tracks"] as? JsonObject)?.get("data") as? JsonArray
                val tracks = tracksData?.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val tid = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    val tTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val tArtist = (obj["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull ?: artist
                    val durMs = (obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L
                    OnlineCatalogTrack(
                        videoId = "sp:dz_$tid",
                        title = tTitle,
                        artist = tArtist,
                        album = title,
                        durationMs = durMs,
                        artworkUrl = cover,
                        albumBrowseId = "spotify:dz_album:$dzAlbumId"
                    )
                }.orEmpty()
                val detail = OnlineAlbumDetail(
                    browseId = "spotify:dz_album:$dzAlbumId",
                    title = title,
                    artist = artist,
                    year = year,
                    artworkUrl = cover,
                    tracks = tracks
                )
                deezerAlbumDetailCache[dzAlbumId] = detail
                detail
            }
        }
    }

    suspend fun fetchDeezerPlaylistDetail(rawBrowseId: String): Result<com.rexmusic.app.domain.model.OnlinePlaylistDetail> = withContext(Dispatchers.IO) {
        val dzPlaylistId = rawBrowseId.removePrefix("spotify:dz_playlist:").trim()
        if (dzPlaylistId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Playlist unavailable"))
        return@withContext runCatching {
            val req = Request.Builder().url("https://api.deezer.com/playlist/$dzPlaylistId").build()
            publicMetaClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Couldn't load playlist details from Deezer right now.")
                val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                val title = root["title"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Playlist" }
                val creator = (root["creator"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val cover = root["picture_xl"]?.jsonPrimitive?.contentOrNull
                    ?: root["picture_big"]?.jsonPrimitive?.contentOrNull
                    ?: root["picture_medium"]?.jsonPrimitive?.contentOrNull
                val tracksData = (root["tracks"] as? JsonObject)?.get("data") as? JsonArray
                val tracks = tracksData?.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val tid = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    val tTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val tArtist = (obj["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val tAlbum = (obj["album"] as? JsonObject)?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val tArt = (obj["album"] as? JsonObject)?.get("cover_big")?.jsonPrimitive?.contentOrNull
                        ?: (obj["album"] as? JsonObject)?.get("cover_medium")?.jsonPrimitive?.contentOrNull
                        ?: cover
                    val durMs = (obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L
                    OnlineCatalogTrack(
                        videoId = "sp:dz_$tid",
                        title = tTitle,
                        artist = tArtist,
                        album = tAlbum,
                        durationMs = durMs,
                        artworkUrl = tArt
                    )
                }.orEmpty()
                com.rexmusic.app.domain.model.OnlinePlaylistDetail(
                    browseId = "spotify:dz_playlist:$dzPlaylistId",
                    title = title,
                    subtitle = listOf(creator, "${tracks.size} tracks", "Deezer").filter { it.isNotBlank() }.joinToString(" • "),
                    artworkUrl = cover,
                    tracks = tracks
                )
            }
        }
    }

    suspend fun fetchDeezerArtistDetailDirect(rawBrowseId: String, artistNameHint: String): Result<OnlineArtistDetail> =
        withContext(Dispatchers.IO) {
            val dzArtistId = rawBrowseId.removePrefix("spotify:dz_artist:").trim()
            val resolvedName = if (artistNameHint.isNotBlank()) artistNameHint else runCatching {
                val req = Request.Builder().url("https://api.deezer.com/artist/$dzArtistId").build()
                publicMetaClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) ""
                    else cacheJson.parseToJsonElement(resp.body.string()).jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                }
            }.getOrDefault("")
            if (resolvedName.isBlank()) return@withContext Result.failure(IllegalStateException("Artist unavailable on Deezer right now."))
            val fb = defaultFetchDeezerArtistCatalogFallback(
                artistName = resolvedName,
                spotifyArtistId = "dz_$dzArtistId",
                includeSongs = true,
                includeReleases = true
            ) ?: return@withContext Result.failure(IllegalStateException("Artist details unavailable on Deezer right now."))
            Result.success(
                OnlineArtistDetail(
                    channelId = "spotify:dz_artist:$dzArtistId",
                    name = resolvedName,
                    subscribersText = fb.fansText,
                    artworkUrl = fb.artworkUrl,
                    topSongs = fb.topSongs,
                    albums = fb.albums,
                    singles = fb.singles,
                    featuredOn = fb.compilations,
                    relatedArtists = fb.relatedArtists
                )
            )
        }

    private suspend fun defaultFetchItunesArtistCatalogFallback(
        artistName: String,
        spotifyArtistId: String,
        includeSongs: Boolean,
        includeReleases: Boolean
    ): DeezerArtistCatalogFallback? {
        val clean = artistName.trim()
        if (clean.isBlank()) return null
        val cacheKey = LibraryMetadataEngine.normalizeMatchKey(clean)
        itunesCatalogCache[cacheKey]?.let { cached ->
            val hasNeededSongs = !includeSongs || cached.topSongs.isNotEmpty()
            val hasNeededReleases = !includeReleases || cached.albums.isNotEmpty() || cached.singles.isNotEmpty()
            if (hasNeededSongs && hasNeededReleases) return cached
        }

        val enc = URLEncoder.encode(clean, "UTF-8")
        val (songs, albumsTriple) = coroutineScope {
            val songsDef = if (includeSongs) {
                async {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://itunes.apple.com/search?term=$enc&media=music&entity=song&limit=25")
                            .build()
                        publicMetaClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use emptyList()
                            val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                            val results = root["results"] as? JsonArray ?: return@use emptyList()
                            results.mapNotNull { el ->
                                val obj = el as? JsonObject ?: return@mapNotNull null
                                val tArtist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val normArt = LibraryMetadataEngine.normalizeMatchKey(tArtist)
                                if (!normArt.contains(cacheKey)) return@mapNotNull null
                                val id = obj["trackId"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                                val title = obj["trackName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                                    ?: return@mapNotNull null
                                val colId = obj["collectionId"]?.jsonPrimitive?.longOrNull
                                val colName = obj["collectionName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val durMs = obj["trackTimeMillis"]?.jsonPrimitive?.longOrNull ?: 0L
                                val art = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull
                                    ?.replace("100x100bb", "600x600bb")
                                OnlineCatalogTrack(
                                    videoId = "sp:it_$id",
                                    title = title,
                                    artist = tArtist,
                                    album = colName,
                                    durationMs = durMs,
                                    artworkUrl = art,
                                    artistBrowseId = "spotify:artist:$spotifyArtistId",
                                    albumBrowseId = colId?.let { "spotify:it_album:$it" }
                                )
                            }
                                .distinctBy { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 2000L}" }
                                .take(25)
                        }
                    }.getOrDefault(emptyList())
                }
            } else null

            val releasesDef = if (includeReleases) {
                async {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://itunes.apple.com/search?term=$enc&media=music&entity=album&limit=35")
                            .build()
                        publicMetaClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use Triple(emptyList(), emptyList(), emptyList())
                            val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                            val results = root["results"] as? JsonArray ?: return@use Triple(emptyList(), emptyList(), emptyList())
                            val albumsList = mutableListOf<Pair<OnlineCatalogCard, String>>()
                            val singlesList = mutableListOf<Pair<OnlineCatalogCard, String>>()
                            val featuredList = mutableListOf<Pair<OnlineCatalogCard, String>>()
                            results.forEach { el ->
                                val obj = el as? JsonObject ?: return@forEach
                                val colArtist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val normColArt = LibraryMetadataEngine.normalizeMatchKey(colArtist)
                                if (!normColArt.contains(cacheKey)) return@forEach
                                val colId = obj["collectionId"]?.jsonPrimitive?.longOrNull ?: return@forEach
                                val colTitle = obj["collectionName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                                    ?: return@forEach
                                val date = obj["releaseDate"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val year = date.take(4)
                                val trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0
                                val art = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull
                                    ?.replace("100x100bb", "600x600bb")
                                val cleanTitle = colTitle
                                    .removeSuffix(" - Single")
                                    .removeSuffix(" - EP")
                                val card = OnlineCatalogCard(
                                    itemType = OnlineItemType.ALBUM,
                                    title = cleanTitle,
                                    subtitle = listOf(colArtist, year).filter { it.isNotBlank() }.joinToString(" • "),
                                    artworkUrl = art,
                                    browseId = "spotify:it_album:$colId"
                                )
                                val isPrimary = normColArt == cacheKey ||
                                    LibraryMetadataEngine.normalizeMatchKey(
                                        LibraryMetadataEngine.extractPrimaryArtist(colArtist, "")
                                    ) == cacheKey
                                when {
                                    !isPrimary -> featuredList.add(card to date)
                                    colTitle.endsWith(" - Single", ignoreCase = true) ||
                                        colTitle.endsWith(" - EP", ignoreCase = true) ||
                                        (trackCount in 1..6) -> singlesList.add(card to date)
                                    else -> albumsList.add(card to date)
                                }
                            }
                            Triple(
                                albumsList.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first },
                                singlesList.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first },
                                featuredList.distinctBy { LibraryMetadataEngine.normalizeMatchKey(it.first.title) }.sortedByDescending { it.second }.map { it.first }
                            )
                        }
                    }.getOrDefault(Triple(emptyList(), emptyList(), emptyList()))
                }
            } else null

            (songsDef?.await().orEmpty()) to (releasesDef?.await() ?: Triple(emptyList(), emptyList(), emptyList()))
        }

        if (songs.isEmpty() && albumsTriple.first.isEmpty() && albumsTriple.second.isEmpty() && albumsTriple.third.isEmpty()) {
            return null
        }
        val fallback = DeezerArtistCatalogFallback(
            topSongs = songs,
            albums = albumsTriple.first,
            singles = albumsTriple.second,
            compilations = albumsTriple.third
        )
        itunesCatalogCache[cacheKey] = fallback
        return fallback
    }

    suspend fun fetchItunesAlbumDetail(rawBrowseId: String): Result<OnlineAlbumDetail> = withContext(Dispatchers.IO) {
        val collectionId = rawBrowseId.removePrefix("spotify:it_album:").trim()
        if (collectionId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Album unavailable"))
        itunesAlbumDetailCache[collectionId]?.let { return@withContext Result.success(it) }
        return@withContext runCatching {
            val req = Request.Builder().url("https://itunes.apple.com/lookup?id=$collectionId&entity=song").build()
            publicMetaClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Couldn't load album details right now.")
                val root = cacheJson.parseToJsonElement(resp.body.string()).jsonObject
                val results = root["results"] as? JsonArray ?: error("Album tracks unavailable.")
                var title = "Album"
                var artist = ""
                var year = ""
                var cover: String? = null
                val tracks = mutableListOf<OnlineCatalogTrack>()
                results.forEach { el ->
                    val obj = el as? JsonObject ?: return@forEach
                    val wrapper = obj["wrapperType"]?.jsonPrimitive?.contentOrNull
                    if (wrapper == "collection") {
                        title = obj["collectionName"]?.jsonPrimitive?.contentOrNull
                            ?.removeSuffix(" - Single")
                            ?.removeSuffix(" - EP")
                            .orEmpty().ifBlank { "Album" }
                        artist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        year = obj["releaseDate"]?.jsonPrimitive?.contentOrNull?.take(4).orEmpty()
                        cover = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.replace("100x100bb", "600x600bb")
                    } else if (wrapper == "track") {
                        val tid = obj["trackId"]?.jsonPrimitive?.longOrNull ?: return@forEach
                        val tTitle = obj["trackName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                        val tArtist = obj["artistName"]?.jsonPrimitive?.contentOrNull ?: artist
                        val durMs = obj["trackTimeMillis"]?.jsonPrimitive?.longOrNull ?: 0L
                        val tArt = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.replace("100x100bb", "600x600bb") ?: cover
                        tracks.add(
                            OnlineCatalogTrack(
                                videoId = "sp:it_$tid",
                                title = tTitle,
                                artist = tArtist,
                                album = title,
                                durationMs = durMs,
                                artworkUrl = tArt,
                                albumBrowseId = "spotify:it_album:$collectionId"
                            )
                        )
                    }
                }
                val detail = OnlineAlbumDetail(
                    browseId = "spotify:it_album:$collectionId",
                    title = title,
                    artist = artist,
                    year = year,
                    artworkUrl = cover,
                    tracks = tracks
                )
                itunesAlbumDetailCache[collectionId] = detail
                detail
            }
        }
    }

    suspend fun fetchArtistRadioTracks(artistId: String, artistName: String): Result<List<OnlineCatalogTrack>> =
        withContext(Dispatchers.IO) {
            val cleanArtistId = artistId.removePrefix("spotify:artist:").trim()
            val detail = if (cleanArtistId.isNotBlank()) {
                fetchArtistDetail("spotify:artist:$cleanArtistId").getOrNull()
            } else null
            val seedSongs = detail?.topSongs.orEmpty()
            val extra = if (artistName.isNotBlank()) {
                search(artistName, OnlineSearchFilter.SONGS).getOrNull()?.songs.orEmpty()
            } else emptyList()
            val combined = (seedSongs + extra).distinctBy { it.videoId }.take(25)
            if (combined.isNotEmpty()) Result.success(combined.shuffled())
            else Result.failure(IllegalStateException("Couldn't start Spotify radio for $artistName"))
        }

    suspend fun fetchRadioTracksForTrack(track: Track): Result<List<OnlineCatalogTrack>> =
        withContext(Dispatchers.IO) {
            val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(track.artist, track.albumArtist)
                .ifBlank { track.artist.trim() }
            val query = primaryArtist.ifBlank { track.title }
            val matches = search(query, OnlineSearchFilter.SONGS).getOrNull()?.songs.orEmpty()
                .filterNot { it.videoId == "sp:${track.resolvedSpotifyTrackId}" }
            val fallback = _cachedHomeFeed.value.historyTracks
                .filterNot { it.videoId == "sp:${track.resolvedSpotifyTrackId}" }
            val pool = (matches + fallback).distinctBy { it.videoId }.take(20)
            Result.success(pool)
        }

    override suspend fun getSavedPlaylists(): Result<List<OnlineCatalogCard>> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val list = (if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else emptyList()).ifEmpty { spotifyDao.observePlaylists().first() }
            Result.success(
                list.map { pl ->
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = pl.name,
                        subtitle = "${pl.totalTracks} songs",
                        artworkUrl = pl.artworkUrl,
                        browseId = "spotify:playlist:${pl.spotifyId}",
                        playlistId = pl.spotifyId
                    )
                }
            )
        }

    override suspend fun getSavedTracks(): Result<List<OnlineCatalogTrack>> =
        withContext(Dispatchers.IO) {
            val list = spotifyDao.getCandidatesForPlaylistSnapshot(
                SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
            )
            Result.success(
                list.map { c ->
                    OnlineCatalogTrack(
                        videoId = "sp:${c.spotifyTrackId}",
                        title = c.title,
                        artist = c.artist,
                        album = c.album,
                        durationMs = c.durationMs,
                        artworkUrl = c.artworkUrl,
                        matchedLocalTrackId = c.matchedLocalTrackId
                    )
                }
            )
        }

    override suspend fun setTrackFavorite(track: Track, favorite: Boolean): Result<Boolean> =
        withContext(Dispatchers.IO) {
            var spId = track.resolvedSpotifyTrackId ?: return@withContext Result.success(false)
            val accountId = authManager.activeAccountId().orEmpty()
            if (spId.startsWith("dz_") || spId.startsWith("it_")) {
                val canonical = findCanonicalSpotifyLikedId(track) ?: return@withContext Result.success(false)
                spId = canonical
            }
            if (spId.startsWith("ep:")) {
                val epId = spId.removePrefix("ep:").trim()
                if (epId.isBlank()) return@withContext Result.success(false)
                val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext Result.success(false)
                val bearer = "Bearer $token"
                val uri = "spotify:episode:$epId"
                return@withContext runCatching {
                    val resp = if (favorite) {
                        authManager.authenticatedWebApi.saveLibraryUris(bearer, uri)
                    } else {
                        authManager.authenticatedWebApi.removeLibraryUris(bearer, uri)
                    }
                    resp.isSuccessful
                }.recover { false }
            }
            val syncRepo = syncRepository
            if (syncRepo != null) {
                // Single authoritative writer: enqueueTrackLike atomically deduplicates & inserts at position 0
                syncRepo.enqueueTrackLike(
                    trackId = spId,
                    liked = favorite,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    artworkUrl = track.artworkUri,
                    localTrackId = track.id.takeIf { it > 0L }
                )
                return@withContext Result.success(true)
            }
            // Fallback direct DB write when syncRepository is unavailable (e.g. unit tests)
            runCatching {
                if (favorite) {
                    spotifyDao.upsertLikedCandidateAtTop(
                        SpotifyTrackCandidateEntity(
                            spotifyTrackId = spId,
                            playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                            positionInPlaylist = 0,
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            albumArtist = track.albumArtist,
                            trackNumber = track.trackNumber,
                            discNumber = track.discNumber,
                            releaseYear = track.year,
                            genre = track.genre,
                            durationMs = track.durationMs,
                            artworkUrl = track.artworkUri,
                            isrc = null,
                            matchedLocalTrackId = track.id.takeIf { it > 0L },
                            matchStatus = if (track.id > 0L) "EXACT_LOCAL" else "READY_TO_DOWNLOAD",
                            matchConfidence = if (track.id > 0L) 1f else 0f,
                            matchNotes = "",
                            approvedForDownload = false,
                            sourceType = "SPOTIFY",
                            accountId = accountId
                        )
                    )
                } else {
                    spotifyDao.deleteCandidateFromPlaylist(
                        SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        spId
                    )
                }
            }
            val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext Result.success(false)
            val bearer = "Bearer $token"
            val uri = "spotify:track:$spId"
            return@withContext runCatching {
                val resp = if (favorite) {
                    authManager.authenticatedWebApi.saveLibraryUris(bearer, uri)
                } else {
                    authManager.authenticatedWebApi.removeLibraryUris(bearer, uri)
                }
                if (resp.isSuccessful) {
                    true
                } else if (resp.code() == 404 || resp.code() == 405) {
                    val legacy = if (favorite) {
                        authManager.authenticatedWebApi.saveTracks(bearer, spId)
                    } else {
                        authManager.authenticatedWebApi.removeSavedTracks(bearer, spId)
                    }
                    legacy.isSuccessful
                } else {
                    false
                }
            }.recover { false }
        }

    suspend fun setArtistFollowed(rawSpotifyArtistId: String, follow: Boolean, cardHint: OnlineCatalogCard? = null): Result<Boolean> =
        withContext(Dispatchers.IO) {
            val artistId = rawSpotifyArtistId.removePrefix("spotify:artist:").trim()
            if (artistId.isBlank()) return@withContext Result.success(false)
            val canonical = "spotify:artist:$artistId"

            // Update local state + disk cache IMMEDIATELY so UI flips Follow/Following deterministically
            if (follow) {
                locallyUnfollowedArtistIds.remove(artistId)
                val toAdd = cardHint ?: OnlineCatalogCard(OnlineItemType.ARTIST, "Artist", "Artist", null, canonical)
                _followedArtists.value = (_followedArtists.value + toAdd.copy(browseId = canonical)).distinctBy { it.browseId }
            } else {
                locallyUnfollowedArtistIds.add(artistId)
                _followedArtists.value = _followedArtists.value.filterNot { it.browseId == canonical }
            }
            artistDetailCache.remove(artistId)
            val acctId = authManager.activeAccountId().orEmpty()
            if (acctId.isNotBlank()) {
                persistDiskCache(acctId, _cachedHomeFeed.value, _savedAlbums.value, _followedArtists.value)
            }

            val syncRepo = syncRepository
            if (syncRepo != null) {
                syncRepo.enqueueArtistFollow(
                    rawArtistId = artistId,
                    follow = follow,
                    name = cardHint?.title.orEmpty(),
                    artworkUrl = cardHint?.artworkUrl
                )
                return@withContext Result.success(true)
            }
            val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext Result.success(false)
            val bearer = "Bearer $token"
            val ok = runCatching {
                val resp = if (follow) {
                    authManager.authenticatedWebApi.saveLibraryUris(bearer, canonical)
                } else {
                    authManager.authenticatedWebApi.removeLibraryUris(bearer, canonical)
                }
                if (resp.isSuccessful) {
                    true
                } else if (resp.code() == 404 || resp.code() == 405) {
                    val legacy = if (follow) {
                        authManager.authenticatedWebApi.followArtists(bearer, "artist", artistId)
                    } else {
                        authManager.authenticatedWebApi.unfollowArtists(bearer, "artist", artistId)
                    }
                    legacy.isSuccessful
                } else {
                    false
                }
            }.getOrDefault(false)
            Result.success(ok)
        }

    suspend fun setAlbumSaved(rawSpotifyAlbumId: String, save: Boolean, cardHint: OnlineCatalogCard? = null): Result<Boolean> =
        withContext(Dispatchers.IO) {
            val albumId = rawSpotifyAlbumId.removePrefix("spotify:album:").trim()
            if (albumId.isBlank()) return@withContext Result.success(false)
            val canonical = "spotify:album:$albumId"

            if (save) {
                val toAdd = cardHint ?: OnlineCatalogCard(OnlineItemType.ALBUM, "Album", "Album", null, canonical)
                _savedAlbums.value = (_savedAlbums.value + toAdd.copy(browseId = canonical)).distinctBy { it.browseId }
                _recencyIndex.value = mergeRecency(
                    _recencyIndex.value,
                    SpotifyRecencyIndex(albumsMs = mapOf(canonical to System.currentTimeMillis()))
                )
            } else {
                _savedAlbums.value = _savedAlbums.value.filterNot { it.browseId == canonical }
            }
            val acctId = authManager.activeAccountId().orEmpty()
            if (acctId.isNotBlank()) {
                persistDiskCache(acctId, _cachedHomeFeed.value, _savedAlbums.value, _followedArtists.value)
            }

            if (albumId.startsWith("spotify:dz_album:") || albumId.startsWith("dz_") ||
                albumId.startsWith("spotify:it_album:") || albumId.startsWith("it_")
            ) {
                return@withContext Result.success(false)
            }
            val syncRepo = syncRepository
            if (syncRepo != null) {
                syncRepo.enqueueAlbumSave(rawAlbumId = albumId, save = save)
                return@withContext Result.success(true)
            }
            val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext Result.success(false)
            val bearer = "Bearer $token"
            val ok = runCatching {
                val resp = if (save) {
                    authManager.authenticatedWebApi.saveLibraryUris(bearer, canonical)
                } else {
                    authManager.authenticatedWebApi.removeLibraryUris(bearer, canonical)
                }
                if (resp.isSuccessful) {
                    true
                } else if (resp.code() == 404 || resp.code() == 405) {
                    val legacy = if (save) {
                        authManager.authenticatedWebApi.saveAlbums(bearer, albumId)
                    } else {
                        authManager.authenticatedWebApi.removeSavedAlbums(bearer, albumId)
                    }
                    legacy.isSuccessful
                } else {
                    false
                }
            }.getOrDefault(false)
            Result.success(ok)
        }

    override suspend fun resolveForPlayback(track: Track): Result<SourcePlaybackResolution> =
        withContext(Dispatchers.IO) {
            val alreadyMatchedVideoId = track.resolvedYoutubeVideoId
            if (!alreadyMatchedVideoId.isNullOrBlank()) {
                return@withContext Result.success(
                    SourcePlaybackResolution(
                        playableTrack = SpotifyAudioMatchBridge.attachMatchedVideoId(track, alreadyMatchedVideoId),
                        resolvedViaFallback = true,
                        sourceBadge = "Spotify Playback"
                    )
                )
            }
            val matchedVideoId = audioBridge.resolveAudioVideoIdForSpotifyTrack(track).getOrElse { err ->
                val notice = RexErrorTranslator.translatePlaybackFailure(track.title, err)
                return@withContext Result.failure(IllegalStateException(notice.message, err))
            }
            Result.success(
                SourcePlaybackResolution(
                    playableTrack = SpotifyAudioMatchBridge.attachMatchedVideoId(track, matchedVideoId),
                    resolvedViaFallback = true,
                    sourceBadge = "Spotify Playback"
                )
            )
        }

    private suspend fun fetchAllFollowedArtistsPaginated(
        bearer: String,
        maxPages: Int = 4,
        rateLimitFlag: AtomicBoolean? = null
    ): List<OnlineCatalogCard> {
        val all = mutableListOf<OnlineCatalogCard>()
        var afterCursor: String? = null
        repeat(maxPages) {
            val resp = runCatching {
                authManager.authenticatedWebApi.getFollowedArtists(bearer, "artist", 50, afterCursor)
            }.getOrNull() ?: return all.distinctBy { it.browseId }
            if (resp.code() == 429) rateLimitFlag?.set(true)
            if (!resp.isSuccessful) return all.distinctBy { it.browseId }
            val artistsObj = resp.body()?.get("artists") as? JsonObject ?: return all.distinctBy { it.browseId }
            val items = artistsObj["items"] as? JsonArray ?: return all.distinctBy { it.browseId }
            val parsed = parseArtistCards(items)
            if (parsed.isEmpty()) return all.distinctBy { it.browseId }
            all.addAll(parsed)
            val nextCursor = (artistsObj["cursors"] as? JsonObject)?.get("after")?.jsonPrimitive?.contentOrNull
            if (nextCursor.isNullOrBlank() || nextCursor == afterCursor) return all.distinctBy { it.browseId }
            afterCursor = nextCursor
        }
        return all.distinctBy { it.browseId }
    }

    private suspend fun fetchAllSavedAlbumsPaginated(
        bearer: String,
        maxPages: Int = 4,
        rateLimitFlag: AtomicBoolean? = null
    ): List<OnlineCatalogCard> {
        val all = mutableListOf<OnlineCatalogCard>()
        var offset = 0
        repeat(maxPages) {
            val resp = runCatching {
                authManager.authenticatedWebApi.getSavedAlbums(bearer, 50, offset)
            }.getOrNull() ?: return all.distinctBy { it.browseId }
            if (resp.code() == 429) rateLimitFlag?.set(true)
            if (!resp.isSuccessful) return all.distinctBy { it.browseId }
            val body = resp.body() ?: return all.distinctBy { it.browseId }
            val parsedPairs = parseSavedAlbumsWithTimestamps(body)
            if (parsedPairs.isEmpty()) return all.distinctBy { it.browseId }
            val addedMap = mutableMapOf<String, Long>()
            parsedPairs.forEach { (card, addedMs) ->
                all.add(card)
                val bid = card.browseId
                if (!bid.isNullOrBlank() && addedMs > 0L) {
                    addedMap[bid] = maxOf(addedMap[bid] ?: 0L, addedMs)
                }
            }
            if (addedMap.isNotEmpty()) {
                _recencyIndex.value = mergeRecency(_recencyIndex.value, SpotifyRecencyIndex(albumsMs = addedMap))
            }
            val nextUrl = body["next"]?.jsonPrimitive?.contentOrNull
            if (nextUrl.isNullOrBlank()) return all.distinctBy { it.browseId }
            offset += 50
        }
        return all.distinctBy { it.browseId }
    }

    private fun cacheFileForAccount(dir: File, accountId: String): File {
        val safe = accountId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
        return File(dir, "${DISK_CACHE_PREFIX}${safe}.json")
    }

    private fun persistDiskCache(
        accountId: String,
        feed: OnlineHomeFeed,
        albums: List<OnlineCatalogCard>,
        artists: List<OnlineCatalogCard>
    ) {
        val dir = diskCacheDir ?: return
        if (accountId.isBlank()) return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val payload = buildJsonObject {
                put("accountId", accountId)
                put("loadedAtMs", feed.loadedAtMs)
                put("collectionsLoadedAtMs", lastCollectionsLoadedAtMs)
                put("shelves", buildJsonArray {
                    feed.shelves.forEach { shelf ->
                        add(buildJsonObject {
                            put("id", shelf.id)
                            put("title", shelf.title)
                            put("items", buildJsonArray {
                                shelf.items.forEach { add(encodeCatalogCard(it)) }
                            })
                        })
                    }
                })
                put("historyTracks", buildJsonArray {
                    feed.historyTracks.forEach { add(encodeCatalogTrack(it)) }
                })
                put("savedAlbums", buildJsonArray {
                    albums.forEach { add(encodeCatalogCard(it)) }
                })
                put("followedArtists", buildJsonArray {
                    artists.forEach { add(encodeCatalogCard(it)) }
                })
                val rec = _recencyIndex.value
                put("recencyIndex", buildJsonObject {
                    put("tracksMs", encodeLongMap(rec.tracksMs))
                    put("albumsMs", encodeLongMap(rec.albumsMs))
                    put("artistsMs", encodeLongMap(rec.artistsMs))
                    put("playlistsMs", encodeLongMap(rec.playlistsMs))
                })
            }.toString()
            val target = cacheFileForAccount(dir, accountId)
            val tmp = File(dir, "${target.name}.tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(target)) {
                target.writeText(payload)
                tmp.delete()
            }
        }
    }

    private fun encodeCatalogTrack(t: OnlineCatalogTrack): JsonObject = buildJsonObject {
        put("videoId", t.videoId)
        put("title", t.title)
        put("artist", t.artist)
        put("album", t.album)
        put("durationMs", t.durationMs)
        t.artworkUrl?.let { put("artworkUrl", it) }
        t.artistBrowseId?.let { put("artistBrowseId", it) }
        t.albumBrowseId?.let { put("albumBrowseId", it) }
        t.isrc?.let { put("isrc", it) }
        t.matchedLocalTrackId?.let { put("matchedLocalTrackId", it) }
    }

    private fun decodeCatalogTrack(obj: JsonObject?): OnlineCatalogTrack? {
        if (obj == null) return null
        val vid = obj["videoId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return OnlineCatalogTrack(
            videoId = vid,
            title = title,
            artist = obj["artist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            album = obj["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            durationMs = obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            artworkUrl = obj["artworkUrl"]?.jsonPrimitive?.contentOrNull,
            artistBrowseId = obj["artistBrowseId"]?.jsonPrimitive?.contentOrNull,
            albumBrowseId = obj["albumBrowseId"]?.jsonPrimitive?.contentOrNull,
            isrc = obj["isrc"]?.jsonPrimitive?.contentOrNull,
            matchedLocalTrackId = obj["matchedLocalTrackId"]?.jsonPrimitive?.longOrNull
        )
    }

    private fun encodeCatalogCard(c: OnlineCatalogCard): JsonObject = buildJsonObject {
        put("itemType", c.itemType.name)
        put("title", c.title)
        put("subtitle", c.subtitle)
        c.artworkUrl?.let { put("artworkUrl", it) }
        c.browseId?.let { put("browseId", it) }
        c.videoId?.let { put("videoId", it) }
        c.playlistId?.let { put("playlistId", it) }
        put("durationMs", c.durationMs)
        c.track?.let { put("track", encodeCatalogTrack(it)) }
    }

    private fun decodeCatalogCard(obj: JsonObject?): OnlineCatalogCard? {
        if (obj == null) return null
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val typeStr = obj["itemType"]?.jsonPrimitive?.contentOrNull ?: OnlineItemType.SONG.name
        val type = runCatching { OnlineItemType.valueOf(typeStr) }.getOrDefault(OnlineItemType.SONG)
        return OnlineCatalogCard(
            itemType = type,
            title = title,
            subtitle = obj["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            artworkUrl = obj["artworkUrl"]?.jsonPrimitive?.contentOrNull,
            browseId = obj["browseId"]?.jsonPrimitive?.contentOrNull,
            videoId = obj["videoId"]?.jsonPrimitive?.contentOrNull,
            playlistId = obj["playlistId"]?.jsonPrimitive?.contentOrNull,
            durationMs = obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            track = decodeCatalogTrack(obj["track"] as? JsonObject)
        )
    }

    private fun OnlineCatalogTrack.toCatalogCard(): OnlineCatalogCard = OnlineCatalogCard(
        itemType = OnlineItemType.SONG,
        title = title,
        subtitle = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" • "),
        artworkUrl = artworkUrl,
        videoId = videoId,
        durationMs = durationMs,
        track = this
    )

    private fun parseRecentlyPlayedBatch(root: JsonObject?): SpotifyRecentlyPlayedBatch {
        val items = root?.get("items") as? JsonArray ?: return SpotifyRecentlyPlayedBatch()
        val tracks = mutableListOf<OnlineCatalogTrack>()
        val tracksMs = mutableMapOf<String, Long>()
        val albumsMs = mutableMapOf<String, Long>()
        val artistsMs = mutableMapOf<String, Long>()
        val playlistsMs = mutableMapOf<String, Long>()
        val fallbackBase = System.currentTimeMillis()
        items.forEachIndexed { idx, el ->
            val obj = el as? JsonObject ?: return@forEachIndexed
            val playedAtMs = parseIsoTimestampMs(obj["played_at"]?.jsonPrimitive?.contentOrNull)
                ?: (fallbackBase - idx * 1000L)
            val ctxUri = (obj["context"] as? JsonObject)?.get("uri")?.jsonPrimitive?.contentOrNull.orEmpty()
            when {
                ctxUri.startsWith("spotify:playlist:") -> {
                    val plId = ctxUri.removePrefix("spotify:playlist:")
                    playlistsMs[ctxUri] = maxOf(playlistsMs[ctxUri] ?: 0L, playedAtMs)
                    playlistsMs[plId] = maxOf(playlistsMs[plId] ?: 0L, playedAtMs)
                }
                ctxUri.startsWith("spotify:album:") ->
                    albumsMs[ctxUri] = maxOf(albumsMs[ctxUri] ?: 0L, playedAtMs)
                ctxUri.startsWith("spotify:artist:") ->
                    artistsMs[ctxUri] = maxOf(artistsMs[ctxUri] ?: 0L, playedAtMs)
            }
            val trackObj = obj["track"] as? JsonObject ?: return@forEachIndexed
            val parsed = parseSingleTrackObject(trackObj) ?: return@forEachIndexed
            tracks.add(parsed)
            tracksMs[parsed.videoId] = maxOf(tracksMs[parsed.videoId] ?: 0L, playedAtMs)
            parsed.albumBrowseId?.let { albumsMs[it] = maxOf(albumsMs[it] ?: 0L, playedAtMs) }
            val normAlb = LibraryMetadataEngine.normalizeMatchKey(parsed.album)
            if (normAlb.isNotBlank()) albumsMs["album_name:$normAlb"] = maxOf(albumsMs["album_name:$normAlb"] ?: 0L, playedAtMs)
            parsed.artistBrowseId?.let { artistsMs[it] = maxOf(artistsMs[it] ?: 0L, playedAtMs) }
            val normArt = LibraryMetadataEngine.normalizeMatchKey(LibraryMetadataEngine.extractPrimaryArtist(parsed.artist, ""))
            if (normArt.isNotBlank()) artistsMs[normArt] = maxOf(artistsMs[normArt] ?: 0L, playedAtMs)
        }
        return SpotifyRecentlyPlayedBatch(
            tracks = tracks.distinctBy { it.videoId },
            tracksMs = tracksMs,
            albumsMs = albumsMs,
            artistsMs = artistsMs,
            playlistsMs = playlistsMs
        )
    }

    private fun parseSavedAlbumsWithTimestamps(root: JsonObject?): List<Pair<OnlineCatalogCard, Long>> {
        val items = root?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val albumObj = obj["album"] as? JsonObject ?: return@mapNotNull null
            val card = parseSingleAlbumObject(albumObj) ?: return@mapNotNull null
            val addedMs = parseIsoTimestampMs(obj["added_at"]?.jsonPrimitive?.contentOrNull) ?: 0L
            card to addedMs
        }
    }

    private fun parseIsoTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw.trim()).toEpochMilli() }.getOrNull()
    }

    private fun mergeRecency(base: SpotifyRecencyIndex, incoming: SpotifyRecencyIndex): SpotifyRecencyIndex {
        fun merge(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> {
            if (b.isEmpty()) return a
            val out = HashMap(a)
            b.forEach { (k, v) ->
                if (v > (out[k] ?: 0L)) out[k] = v
            }
            return out
        }
        return SpotifyRecencyIndex(
            tracksMs = merge(base.tracksMs, incoming.tracksMs),
            albumsMs = merge(base.albumsMs, incoming.albumsMs),
            artistsMs = merge(base.artistsMs, incoming.artistsMs),
            playlistsMs = merge(base.playlistsMs, incoming.playlistsMs)
        )
    }

    private fun encodeLongMap(map: Map<String, Long>): JsonObject = buildJsonObject {
        map.entries.take(200).forEach { (k, v) -> put(k, v) }
    }

    private fun decodeLongMap(obj: JsonObject?): Map<String, Long> {
        if (obj == null) return emptyMap()
        return obj.entries.mapNotNull { (k, v) ->
            v.jsonPrimitive.longOrNull?.let { k to it }
        }.toMap()
    }

    private fun parseTrackListItems(root: JsonObject?): List<OnlineCatalogTrack> =
        parseTrackArray(root?.get("items") as? JsonArray)

    private fun parseTrackArray(items: JsonArray?): List<OnlineCatalogTrack> =
        items?.mapNotNull { parseSingleTrackObject(it as? JsonObject) }.orEmpty()

    private fun parseSingleTrackObject(obj: JsonObject?): OnlineCatalogTrack? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artistsArr = obj["artists"] as? JsonArray
        val artists = artistsArr
            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
            ?.joinToString(", ")
            .orEmpty()
            .ifBlank { "Unknown Artist" }
        val primaryArtistId = artistsArr
            ?.firstOrNull()
            ?.let { (it as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull }
            ?.takeIf { it.isNotBlank() }
            ?.let { "spotify:artist:$it" }
        val albumObj = obj["album"] as? JsonObject
        val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val albumId = albumObj?.get("id")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?.let { "spotify:album:$it" }
        val artUrl = (albumObj?.get("images") as? JsonArray)
            ?.firstOrNull()
            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
        val durationMs = obj["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        val isrc = (obj["external_ids"] as? JsonObject)?.get("isrc")?.jsonPrimitive?.contentOrNull
        return OnlineCatalogTrack(
            videoId = "sp:$id",
            title = title,
            artist = artists,
            album = albumName,
            durationMs = durationMs,
            artworkUrl = artUrl,
            artistBrowseId = primaryArtistId,
            albumBrowseId = albumId,
            isrc = isrc
        )
    }

    private fun parseSpotifySearchTracks(tracksNode: JsonObject?): List<OnlineCatalogTrack> =
        parseTrackArray(tracksNode?.get("items") as? JsonArray)

    private fun parseSavedAlbums(root: JsonObject?): List<OnlineCatalogCard> {
        val items = root?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val albumObj = (el as? JsonObject)?.get("album") as? JsonObject ?: return@mapNotNull null
            parseSingleAlbumObject(albumObj)
        }
    }

    private fun parseAlbumCards(items: JsonArray?): List<OnlineCatalogCard> =
        items?.mapNotNull { parseSingleAlbumObject(it as? JsonObject) }.orEmpty()

    private fun parseAlbumCardsWithDates(items: JsonArray?): List<Pair<OnlineCatalogCard, String>> =
        items?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val card = parseSingleAlbumObject(obj) ?: return@mapNotNull null
            val date = obj["release_date"]?.jsonPrimitive?.contentOrNull.orEmpty()
            card to date
        }.orEmpty()

    private fun parseSingleAlbumObject(obj: JsonObject?): OnlineCatalogCard? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artist = (obj["artists"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
            ?.joinToString(", ")
            .orEmpty()
        val year = obj["release_date"]?.jsonPrimitive?.contentOrNull?.take(4).orEmpty()
        val artUrl = (obj["images"] as? JsonArray)
            ?.firstOrNull()
            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
        val subtitle = listOf(artist, year).filter { it.isNotBlank() }.joinToString(" • ")
        return OnlineCatalogCard(
            itemType = OnlineItemType.ALBUM,
            title = title,
            subtitle = subtitle.ifBlank { "Album" },
            artworkUrl = artUrl,
            browseId = "spotify:album:$id"
        )
    }

    private fun parseArtistCards(items: JsonArray?): List<OnlineCatalogCard> {
        if (items == null) return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artUrl = (obj["images"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            val followers = (obj["followers"] as? JsonObject)
                ?.get("total")?.jsonPrimitive?.longOrNull ?: 0L
            val subtitle = if (followers > 0L) "${formatFollowerCount(followers)} followers" else "Artist"
            OnlineCatalogCard(
                itemType = OnlineItemType.ARTIST,
                title = name,
                subtitle = subtitle,
                artworkUrl = artUrl,
                browseId = "spotify:artist:$id"
            )
        }
    }

    private fun parseSpotifySearchPlaylists(plNode: JsonObject?): List<OnlineCatalogCard> {
        val items = plNode?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val owner = (obj["owner"] as? JsonObject)?.get("display_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val artUrl = (obj["images"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            val total = (obj["tracks"] as? JsonObject)?.get("total")?.jsonPrimitive?.intOrNull
                ?: (obj["items"] as? JsonObject)?.get("total")?.jsonPrimitive?.intOrNull
            val sub = buildString {
                if (owner.isNotBlank()) append(owner)
                if (total != null && total > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("$total songs")
                }
            }
            OnlineCatalogCard(
                itemType = OnlineItemType.PLAYLIST,
                title = title,
                subtitle = sub.ifBlank { "Spotify Playlist" },
                artworkUrl = artUrl,
                browseId = "spotify:playlist:$id",
                playlistId = id
            )
        }
    }

    private suspend fun hydrateEditorialCuratedCards(): List<OnlineCatalogCard> = coroutineScope {
        CURATED_EDITORIAL_PLAYLISTS.map { (id, fallbackTitle, mood) ->
            async {
                val cachedPlaylist = getCachedPlaylist(id)
                if (cachedPlaylist != null) {
                    val subtitle = "${cachedPlaylist.tracks.size} songs • $mood"
                    return@async OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = cachedPlaylist.collectionName.ifBlank { fallbackTitle },
                        subtitle = subtitle,
                        artworkUrl = cachedPlaylist.artworkUrl ?: editorialCoverCache[id]?.first,
                        browseId = "spotify:playlist:$id",
                        playlistId = id
                    )
                }
                val resolved = withTimeoutOrNull(4_500L) {
                    spotifyImportRepo.resolveShareLinkPublicEmbed(
                        ParsedSpotifyLink(
                            type = SpotifyLinkType.PLAYLIST,
                            id = id,
                            canonicalUrl = "https://open.spotify.com/playlist/$id"
                        ),
                        includeLocalMatching = false
                    ).getOrNull()
                }
                if (resolved != null && resolved.tracks.isNotEmpty()) {
                    cachePlaylist(id, resolved)
                    val art = resolved.artworkUrl
                    val cnt = resolved.tracks.size
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = resolved.collectionName.ifBlank { fallbackTitle },
                        subtitle = "$cnt songs • $mood",
                        artworkUrl = art,
                        browseId = "spotify:playlist:$id",
                        playlistId = id
                    )
                } else {
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = fallbackTitle,
                        subtitle = mood,
                        artworkUrl = editorialCoverCache[id]?.first,
                        browseId = "spotify:playlist:$id",
                        playlistId = id
                    )
                }
            }
        }.awaitAll()
    }

    private fun isLocallyUnfollowed(browseId: String?): Boolean {
        val raw = browseId?.removePrefix("spotify:artist:")?.trim()
        return !raw.isNullOrEmpty() && raw in locallyUnfollowedArtistIds
    }

    private fun formatFollowerCount(count: Long): String = when {
        count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
        count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
        else -> count.toString()
    }

    companion object {
        const val SPOTIFY_SEARCH_MAX_LIMIT = 10
        const val HOME_STALE_WINDOW_MS = 30L * 60L * 1000L
        private const val COLLECTIONS_CACHE_TTL_MS = 30L * 60L * 1000L
        private const val ARTIST_DETAIL_CACHE_TTL_MS = 15L * 60L * 1000L
        private const val PLAYLIST_CACHE_TTL_MS = 30L * 60L * 1000L
        private const val DISK_CACHE_PREFIX = "spotify_home_cache_"

        /**
         * Official Spotify editorial playlists live-verified to expose full tracklists (50-100 tracks)
         * via `open.spotify.com/embed/playlist/{id}` even in Personal/Dev Mode.
         */
        val CURATED_EDITORIAL_PLAYLISTS: List<Triple<String, String, String>> = listOf(
            Triple("37i9dQZF1DXcBWIGoYBM5M", "Today’s Top Hits", "Global Curated"),
            Triple("37i9dQZF1DX0XUfTFmNBRM", "Hot Hits Hindi", "Daily Picks"),
            Triple("37i9dQZF1DX0XUsuxWHRQd", "RapCaviar", "Hip-Hop Curated"),
            Triple("37i9dQZF1DX4WYpdgoIcn6", "Chill Hits", "Mood Curated"),
            Triple("37i9dQZF1DWUa8ZRTfalHk", "Pop Rising", "Fresh Drops"),
            Triple("37i9dQZF1DX4SBhb3fqCJd", "RNB X", "R&B Curated"),
            Triple("37i9dQZF1DXaXB8fQg7xif", "Dance Party", "Energy Mix"),
            Triple("37i9dQZF1DX76Wlfdnj7AP", "Beast Mode", "Workout Mix"),
            Triple("37i9dQZF1DWWQRwui0ExPn", "lofi beats", "Focus & Study"),
            Triple("37i9dQZF1DWXRqgorJj26U", "Rock Classics", "Timeless Rock"),
            Triple("37i9dQZF1DXbITWG1ZJKYt", "Jazz Classics", "Smooth Jazz"),
            Triple("37i9dQZF1DX10zKzsJ2jva", "Viva Latino", "Latin Hits"),
            Triple("37i9dQZF1DX0vHZ8elq0UK", "Energy Booster: Pop", "Upbeat Pop"),
            Triple("37i9dQZF1DX4sWSpwq3LiO", "Peaceful Piano", "Calm Curated")
        )

        /**
         * Spotify personalized algorithmic mixes (`37i9dQZF1E...`) return 0 tracks on both
         * the Web API and Spotify's public embed endpoint — always exclude them from Home shelves.
         */
        fun isUnplayablePersonalizedMixId(rawId: String?): Boolean {
            if (rawId.isNullOrBlank()) return false
            val id = rawId.removePrefix("spotify:playlist:").trim()
            return id.startsWith("37i9dQZF1E", ignoreCase = true)
        }
    }
}
