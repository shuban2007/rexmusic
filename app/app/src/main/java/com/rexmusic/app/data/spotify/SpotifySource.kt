package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.domain.library.LibraryMetadataEngine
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated Spotify implementation of [MusicSourceProvider] built strictly on Spotify's official
 * public Web API (compliant with Feb 2026 Personal/Dev Mode rules):
 * - Cursor-paginated Followed Artists (`me/following`) & paginated Saved Albums (`me/albums`).
 * - Rich personalized Home Feed: Recently Played, Your Top Mixes, Recommended Stations,
 *   On Repeat, Heavy Rotation, Top Artists, Spotify Playlists, Saved Albums, Followed Artists,
 *   All-Time Favorites, and New Drops From Your Artists (no reliance on removed browse endpoints).
 * - Unfiltered paginated Search using Spotify's `limit=10` cap + parallel page 2 merge.
 * - Full Artist Detail (with search fallback if `top-tracks` returns 403/404 in Dev Mode).
 * - Bidirectional Liked Songs, Follow/Unfollow Artists, Save/Unsave Albums, and Spotify-only Radio.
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

    private val localRecentSpotifyTracks = CopyOnWriteArrayList<OnlineCatalogTrack>()

    @Volatile
    var lastHomeLoadedAtMs: Long = 0L
        private set

    @Volatile
    private var collectionsLoadedOnce = false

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
            if (shelves.isEmpty() && history.isEmpty() && albums.isEmpty() && artists.isEmpty()) return@withContext
            if (_savedAlbums.value.isEmpty() && albums.isNotEmpty()) _savedAlbums.value = albums
            if (_followedArtists.value.isEmpty() && artists.isNotEmpty()) _followedArtists.value = artists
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
        localRecentSpotifyTracks.clear()
        lastHomeLoadedAtMs = 0L
        collectionsLoadedOnce = false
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
    }

    suspend fun likedTrackIdsSnapshot(): Set<String> = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        spotifyDao.getLikedSpotifyTrackIdsSnapshot(accountId).toHashSet()
    }

    suspend fun ensureLibraryCollectionsLoaded(forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        if (collectionsLoadedOnce && !forceRefresh && (_followedArtists.value.isNotEmpty() || _savedAlbums.value.isNotEmpty())) {
            return@withContext
        }
        val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext
        val bearer = "Bearer $token"
        coroutineScope {
            val albumsDef = async { fetchAllSavedAlbumsPaginated(bearer) }
            val artistsDef = async { fetchAllFollowedArtistsPaginated(bearer) }
            val albums = albumsDef.await()
            val artists = artistsDef.await()
            if (albums.isNotEmpty() || _savedAlbums.value.isEmpty()) _savedAlbums.value = albums
            if (artists.isNotEmpty() || _followedArtists.value.isEmpty()) _followedArtists.value = artists
            collectionsLoadedOnce = true
        }
    }

    override suspend fun loadHomeFeed(forceRefresh: Boolean): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val token = authManager.getValidAccessToken().getOrNull()
            val bearer = token?.let { "Bearer $it" }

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
            ).map { c ->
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
            var savedAlbumsCards: List<OnlineCatalogCard> = _savedAlbums.value
            var followedArtistCards: List<OnlineCatalogCard> = _followedArtists.value
            var newReleaseCards: List<OnlineCatalogCard> = emptyList()
            var topMixPlaylistCards: List<OnlineCatalogCard> = emptyList()
            val sawRateLimit = AtomicBoolean(false)

            val playlistCards = finalPlaylists
                .filterNot { it.spotifyId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID }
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

            fun assembleFeed(
                mixCards: List<OnlineCatalogCard>,
                dropsCards: List<OnlineCatalogCard>
            ): OnlineHomeFeed {
                val seedStationCards = (topShortArtists + followedArtistCards)
                    .distinctBy { it.browseId ?: it.title.lowercase() }
                    .take(10)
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
                    .take(16)

                val combinedMixes = mixCards.ifEmpty { playlistCards.take(8) }

                val jumpBackInAlbums = (recentTracks.mapNotNull { tr ->
                    val albId = tr.albumBrowseId ?: return@mapNotNull null
                    OnlineCatalogCard(
                        itemType = OnlineItemType.ALBUM,
                        title = tr.album.ifBlank { tr.title },
                        subtitle = tr.artist,
                        artworkUrl = tr.artworkUrl,
                        browseId = albId
                    )
                } + savedAlbumsCards.take(8))
                    .distinctBy { it.browseId }
                    .take(12)

                val shelves = buildList {
                    if (combinedMixes.isNotEmpty()) {
                        add(OnlineHomeShelf(id = "sp_top_mixes", title = "Your Top Mixes", items = combinedMixes))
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
                            if (resp.isSuccessful) parseRecentlyPlayed(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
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

                    recentTracks = recentDef.await()
                    topShortTracks = topShortDef.await()
                    topLongTracks = topLongDef.await()
                    topShortArtists = topShortArtistsDef.await()
                    savedAlbumsCards = savedAlbumsDef.await().ifEmpty { _savedAlbums.value }
                    followedArtistCards = followedDef.await().ifEmpty { _followedArtists.value }
                }

                // Derive Heavy Rotation locally without firing a redundant medium_term request
                topMediumTracks = (topShortTracks + recentTracks).distinctBy { it.videoId }.take(20)
                _savedAlbums.value = savedAlbumsCards
                _followedArtists.value = followedArtistCards
                collectionsLoadedOnce = true

                val gotFreshPersonalData = recentTracks.isNotEmpty() ||
                    topShortTracks.isNotEmpty() ||
                    topLongTracks.isNotEmpty() ||
                    topShortArtists.isNotEmpty()

                if (!gotFreshPersonalData && _cachedHomeFeed.value.shelves.isNotEmpty() && sawRateLimit.get()) {
                    // Keep previously hydrated disk/memory Home feed intact when transiently rate-limited
                    return@withContext Result.success(_cachedHomeFeed.value)
                }

                // Publish Stage 1 immediately so Home UI paints fast while Stage 2 enriches silently
                val stage1Feed = assembleFeed(emptyList(), emptyList())
                lastHomeLoadedAtMs = stage1Feed.loadedAtMs
                _cachedHomeFeed.value = stage1Feed
                persistDiskCache(accountId, stage1Feed, savedAlbumsCards, followedArtistCards)

                // Stage 2: optional lightweight enrichment (max 4 calls, bounded to 4s; skipped on 429)
                val seedArtists = (topShortArtists + followedArtistCards)
                    .distinctBy { it.browseId ?: it.title.lowercase() }
                    .take(2)
                if (!sawRateLimit.get() && seedArtists.isNotEmpty()) {
                    withTimeoutOrNull(4_000L) {
                        coroutineScope {
                            val mixSearches = seedArtists.map { artist ->
                                async {
                                    runCatching {
                                        val resp = authManager.authenticatedWebApi.searchCatalog(
                                            bearer = bearer,
                                            query = "${artist.title} mix",
                                            type = "playlist",
                                            limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                            offset = 0
                                        )
                                        if (resp.code() == 429) sawRateLimit.set(true)
                                        if (resp.isSuccessful) {
                                            parseSpotifySearchPlaylists(resp.body()?.get("playlists") as? JsonObject).take(5)
                                        } else emptyList()
                                    }.getOrDefault(emptyList())
                                }
                            }
                            val artistDropsDef = seedArtists.mapNotNull { card ->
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
                            }

                            topMixPlaylistCards = mixSearches.awaitAll().flatten()
                                .distinctBy { it.browseId ?: it.title.lowercase() }
                                .take(10)
                            newReleaseCards = artistDropsDef.awaitAll().flatten()
                                .distinctBy { it.first.browseId ?: it.first.title.lowercase() }
                                .sortedByDescending { it.second }
                                .map { it.first }
                                .take(12)
                        }
                    }
                }
            }

            val finalFeed = assembleFeed(topMixPlaylistCards, newReleaseCards)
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

        val token = authManager.getValidAccessToken().getOrElse {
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
            else -> "track,artist,album,playlist"
        }

        return@withContext try {
            coroutineScope {
                val page1Def = async {
                    authManager.authenticatedWebApi.searchCatalog(
                        bearer = bearer,
                        query = trimmed,
                        type = typeParam,
                        limit = SPOTIFY_SEARCH_MAX_LIMIT,
                        offset = 0
                    )
                }
                val page2Def = async {
                    runCatching {
                        authManager.authenticatedWebApi.searchCatalog(
                            bearer = bearer,
                            query = trimmed,
                            type = typeParam,
                            limit = SPOTIFY_SEARCH_MAX_LIMIT,
                            offset = SPOTIFY_SEARCH_MAX_LIMIT
                        )
                    }.getOrNull()
                }
                val page1 = page1Def.await()
                if (!page1.isSuccessful) {
                    val code = page1.code()
                    val msg = when (code) {
                        401 -> RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE
                        403 -> "Spotify denied search access. Confirm your account is allowlisted in Spotify Developer Dashboard."
                        429 -> "Spotify is briefly busy — try again in a moment."
                        else -> "Spotify search is unavailable right now (HTTP $code)."
                    }
                    return@coroutineScope Result.failure(IllegalStateException(msg))
                }
                val body1 = page1.body()
                val body2 = page2Def.await()?.takeIf { it.isSuccessful }?.body()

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

                val topResult = songs.firstOrNull()?.toCatalogCard()
                    ?: artists.firstOrNull()
                    ?: albums.firstOrNull()
                    ?: playlists.firstOrNull()

                Result.success(
                    OnlineSearchBundle(
                        query = trimmed,
                        topResult = topResult,
                        songs = songs,
                        artists = artists,
                        albums = albums,
                        playlists = playlists
                    )
                )
            }
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException(RexErrorTranslator.translatePlaybackFailure("Spotify search", t).message, t)
            )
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
            val token = authManager.getValidAccessToken().getOrElse {
                return@withContext Result.failure(it)
            }
            val bearer = "Bearer $token"

            return@withContext withTimeoutOrNull(8_000L) {
                runCatching {
                    coroutineScope {
                        val profileDef = async { authManager.authenticatedWebApi.getArtist(bearer, artistId) }
                        val topDef = async {
                            runCatching { authManager.authenticatedWebApi.getArtistTopTracks(bearer, artistId) }.getOrNull()
                        }
                        // Feb 2026 Personal/Dev Mode cap: /artists/{id}/albums requires limit 1..10.
                        // Lazy pagination: only fetch page 2/3 when the previous response reports `next`.
                        val albumsDef = async { fetchArtistReleasesPaginated(bearer, artistId, "album", maxPages = 3) }
                        val singlesDef = async { fetchArtistReleasesPaginated(bearer, artistId, "single", maxPages = 3) }
                        val appearsOnDef = async { fetchArtistReleasesPaginated(bearer, artistId, "appears_on", maxPages = 1) }

                        val profileResp = profileDef.await()
                        if (profileResp.code() == 429) {
                            error("Spotify is briefly busy — please try again in a few seconds.")
                        }
                        val profileBody = profileResp.body()
                            ?: error("Artist details unavailable on Spotify")
                        val name = profileBody["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Artist" }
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

                        val albums = albumsDef.await()
                        val singles = singlesDef.await()
                        val appearsOn = appearsOnDef.await()

                        val topResp = topDef.await()
                        val collectedSongs = mutableListOf<OnlineCatalogTrack>()
                        if (topResp?.isSuccessful == true) {
                            collectedSongs.addAll(parseTrackArray(topResp.body()?.get("tracks") as? JsonArray))
                        }

                        // Lightweight Dev Mode enrichment: at most 1 search request (avoids 429 bursts)
                        if (collectedSongs.size < 8) {
                            val normTarget = LibraryMetadataEngine.normalizeMatchKey(name)
                            val searchResp = runCatching {
                                authManager.authenticatedWebApi.searchCatalog(
                                    bearer = bearer,
                                    query = "artist:\"$name\"",
                                    type = "track",
                                    limit = SPOTIFY_SEARCH_MAX_LIMIT,
                                    offset = 0
                                )
                            }.getOrNull()
                            if (searchResp?.isSuccessful == true) {
                                val matched = parseSpotifySearchTracks(searchResp.body()?.get("tracks") as? JsonObject)
                                    .filter { tr ->
                                        tr.artistBrowseId == "spotify:artist:$artistId" ||
                                            LibraryMetadataEngine.normalizeMatchKey(tr.artist).contains(normTarget)
                                    }
                                collectedSongs.addAll(matched)
                            }

                            val historyMatches = _cachedHomeFeed.value.historyTracks.filter { tr ->
                                tr.artistBrowseId == "spotify:artist:$artistId" ||
                                    LibraryMetadataEngine.normalizeMatchKey(tr.artist).contains(normTarget)
                            }
                            collectedSongs.addAll(historyMatches)

                            if (collectedSongs.distinctBy { it.videoId }.size < 8 && albums.isNotEmpty()) {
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
                        }

                        val topSongs = collectedSongs
                            .distinctBy { it.videoId }
                            .distinctBy { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 2000L}" }
                            .take(25)

                        val isFollowed = _followedArtists.value.any { it.browseId == "spotify:artist:$artistId" }
                        val subText = if (followers > 0L) "${formatFollowerCount(followers)} followers" else ""
                        OnlineArtistDetail(
                            channelId = "spotify:artist:$artistId",
                            name = name,
                            description = genres,
                            subscribersText = subText,
                            artworkUrl = artUrl,
                            isSubscribed = isFollowed,
                            radioPlaylistId = "spotify:radio:$artistId:$name",
                            topSongs = topSongs,
                            albums = albums,
                            singles = singles,
                            featuredOn = appearsOn
                        )
                    }
                }
            } ?: Result.failure(IllegalStateException("Spotify is taking too long — please retry."))
        }

    private suspend fun fetchArtistReleasesPaginated(
        bearer: String,
        artistId: String,
        includeGroup: String,
        maxPages: Int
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
            val spId = track.resolvedSpotifyTrackId ?: return@withContext Result.success(false)
            val accountId = authManager.activeAccountId().orEmpty()
            // Optimistically keep Room Liked Songs snapshot synced immediately so Player & Library match
            runCatching {
                if (favorite) {
                    spotifyDao.upsertCandidate(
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
            return@withContext runCatching {
                val resp = if (favorite) {
                    authManager.authenticatedWebApi.saveTracks(bearer, spId)
                } else {
                    authManager.authenticatedWebApi.removeSavedTracks(bearer, spId)
                }
                resp.isSuccessful
            }.recover { false }
        }

    suspend fun setArtistFollowed(rawSpotifyArtistId: String, follow: Boolean, cardHint: OnlineCatalogCard? = null): Result<Boolean> =
        withContext(Dispatchers.IO) {
            val artistId = rawSpotifyArtistId.removePrefix("spotify:artist:").trim()
            if (artistId.isBlank()) return@withContext Result.success(false)
            val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext Result.success(false)
            val bearer = "Bearer $token"
            val ok = runCatching {
                val resp = if (follow) {
                    authManager.authenticatedWebApi.followArtists(bearer, "artist", artistId)
                } else {
                    authManager.authenticatedWebApi.unfollowArtists(bearer, "artist", artistId)
                }
                resp.isSuccessful
            }.getOrDefault(false)
            if (ok) {
                val canonical = "spotify:artist:$artistId"
                _followedArtists.value = if (follow) {
                    val toAdd = cardHint ?: OnlineCatalogCard(OnlineItemType.ARTIST, "Artist", "Artist", null, canonical)
                    (_followedArtists.value + toAdd.copy(browseId = canonical)).distinctBy { it.browseId }
                } else {
                    _followedArtists.value.filterNot { it.browseId == canonical }
                }
            }
            Result.success(ok)
        }

    suspend fun setAlbumSaved(rawSpotifyAlbumId: String, save: Boolean, cardHint: OnlineCatalogCard? = null): Result<Boolean> =
        withContext(Dispatchers.IO) {
            val albumId = rawSpotifyAlbumId.removePrefix("spotify:album:").trim()
            if (albumId.isBlank()) return@withContext Result.success(false)
            val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext Result.success(false)
            val bearer = "Bearer $token"
            val ok = runCatching {
                val resp = if (save) {
                    authManager.authenticatedWebApi.saveAlbums(bearer, albumId)
                } else {
                    authManager.authenticatedWebApi.removeSavedAlbums(bearer, albumId)
                }
                resp.isSuccessful
            }.getOrDefault(false)
            if (ok) {
                val canonical = "spotify:album:$albumId"
                _savedAlbums.value = if (save) {
                    val toAdd = cardHint ?: OnlineCatalogCard(OnlineItemType.ALBUM, "Album", "Album", null, canonical)
                    (_savedAlbums.value + toAdd.copy(browseId = canonical)).distinctBy { it.browseId }
                } else {
                    _savedAlbums.value.filterNot { it.browseId == canonical }
                }
            }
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
            val parsed = parseSavedAlbums(body)
            if (parsed.isEmpty()) return all.distinctBy { it.browseId }
            all.addAll(parsed)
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

    private fun parseRecentlyPlayed(root: JsonObject?): List<OnlineCatalogTrack> {
        val items = root?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val trackObj = (el as? JsonObject)?.get("track") as? JsonObject ?: return@mapNotNull null
            parseSingleTrackObject(trackObj)
        }.distinctBy { it.videoId }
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

    private fun formatFollowerCount(count: Long): String = when {
        count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
        count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
        else -> count.toString()
    }

    companion object {
        const val SPOTIFY_SEARCH_MAX_LIMIT = 10
        const val HOME_STALE_WINDOW_MS = 60_000L
        private const val DISK_CACHE_PREFIX = "spotify_home_cache_"
    }
}
