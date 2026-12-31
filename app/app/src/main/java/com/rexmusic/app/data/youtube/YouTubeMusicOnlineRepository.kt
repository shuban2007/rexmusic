package com.rexmusic.app.data.youtube

import com.rexmusic.app.audio.playback.UnifiedTrackResolver
import com.rexmusic.app.audio.streaming.AudioCandidateDescriptor
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.lyrics.MetadataNormalizer
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.OnlineAlbumDetail
import com.rexmusic.app.domain.model.OnlineArtistDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineHomeShelf
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlinePlaylistDetail
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asObjectOrNull
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asStringOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unofficial YouTube Music Online Catalog & Discovery Repository modeled after `sigma67/ytmusicapi`:
 * fetches personalized Home/History/Explore feeds, saved Albums/Artists, typed Search + Suggestions,
 * Album/Artist/Playlist details, and Watch Radio Up-Next queues — enriching every track with local
 * Downloaded / Saved Folder unification hints.
 */
@Singleton
class YouTubeMusicOnlineRepository @Inject constructor(
    private val youtubeRepo: YouTubeMusicRepository,
    private val youtubeDao: YouTubeImportDao,
    private val libraryRepository: LibraryRepository,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _homeFeed = MutableStateFlow(OnlineHomeFeed())
    val homeFeed: StateFlow<OnlineHomeFeed> = _homeFeed.asStateFlow()

    private val _isLoadingHome = MutableStateFlow(false)
    val isLoadingHome: StateFlow<Boolean> = _isLoadingHome.asStateFlow()

    private val _homeError = MutableStateFlow<String?>(null)
    val homeError: StateFlow<String?> = _homeError.asStateFlow()

    private val _savedAlbums = MutableStateFlow<List<OnlineCatalogCard>>(emptyList())
    val savedAlbums: StateFlow<List<OnlineCatalogCard>> = _savedAlbums.asStateFlow()

    private val _savedArtists = MutableStateFlow<List<OnlineCatalogCard>>(emptyList())
    val savedArtists: StateFlow<List<OnlineCatalogCard>> = _savedArtists.asStateFlow()

    @Volatile
    private var cachedSessionFingerprint: String? = null
    @Volatile
    private var cachedSessionEpoch: Long = -1L
    @Volatile
    private var cachedAccountId: String = ""

    init {
        scope.launch {
            youtubeRepo.sessionEpoch.drop(1).collect {
                clearOnlineSessionCaches()
            }
        }
    }

    fun clearOnlineSessionCaches() {
        cachedSessionFingerprint = null
        cachedSessionEpoch = youtubeRepo.sessionEpoch.value
        cachedAccountId = ""
        _homeFeed.value = OnlineHomeFeed()
        _savedAlbums.value = emptyList()
        _savedArtists.value = emptyList()
        _homeError.value = null
    }

    suspend fun loadOnlineHome(forceRefresh: Boolean = false): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val startEpoch = youtubeRepo.sessionEpoch.value
            val startAccountId = youtubeRepo.currentActiveAccountId()
            val creds = youtubeRepo.currentCredentialsOrDefault()
            val isAuth = hasUsableCredentials(creds)
            val fingerprint = computeCredsFingerprint(startAccountId, creds, isAuth)
            val sessionChanged = (cachedSessionEpoch >= 0L && cachedSessionEpoch != startEpoch) ||
                (cachedAccountId.isNotEmpty() && cachedAccountId != startAccountId) ||
                (cachedSessionFingerprint != null && cachedSessionFingerprint != fingerprint)
            if (sessionChanged) {
                clearOnlineSessionCaches()
                cachedSessionEpoch = startEpoch
                cachedAccountId = startAccountId
            }

            val existing = _homeFeed.value
            val ageMs = System.currentTimeMillis() - existing.loadedAtMs
            if (!forceRefresh && !sessionChanged && existing.shelves.isNotEmpty() && ageMs in 0L until HOME_CACHE_TTL_MS) {
                return@withContext Result.success(enrichFeedWithLocalMatches(existing))
            }

            _isLoadingHome.value = true
            _homeError.value = null
            if (!isAuth) {
                _savedAlbums.value = emptyList()
                _savedArtists.value = emptyList()
            }
            try {
                val feed = coroutineScope {
                    val homeDef = async { fetchBrowseShelves(creds, "FEmusic_home", allowPublic = true) }
                    val exploreDef = async { fetchBrowseShelves(creds, "FEmusic_explore", allowPublic = true) }
                    val historyDef = async {
                        if (isAuth) fetchHistoryTracks(creds) else Result.success(emptyList())
                    }
                    val extrasDef = async {
                        if (isAuth) refreshSavedAlbumsAndArtistsInternal(creds, startEpoch, startAccountId)
                    }

                    val homeRes = homeDef.await()
                    val exploreRes = exploreDef.await()
                    val historyRes = historyDef.await()
                    extrasDef.await()

                    val homeShelves = homeRes.getOrElse { emptyList() }
                    val exploreShelves = exploreRes.getOrElse { emptyList() }

                    if (homeShelves.isEmpty() && exploreShelves.isEmpty()) {
                        val rootErr = homeRes.exceptionOrNull() ?: exploreRes.exceptionOrNull()
                        throw IllegalStateException(
                            rootErr?.message ?: "Could not load YouTube Music online feed. Check internet connection."
                        )
                    }

                    val warning = when {
                        !isAuth -> "Browsing public YouTube Music catalog. Sign in with Google in Settings for your personal Home & History."
                        homeRes.isFailure -> "Showing Explore highlights (${homeRes.exceptionOrNull()?.message})."
                        else -> null
                    }

                    enrichFeedWithLocalMatches(
                        OnlineHomeFeed(
                            shelves = homeShelves,
                            historyTracks = historyRes.getOrDefault(emptyList()),
                            exploreShelves = exploreShelves,
                            isAuthenticatedFeed = isAuth,
                            loadedAtMs = System.currentTimeMillis(),
                            warningMessage = warning
                        )
                    )
                }

                // Fence against account switch occurring mid-fetch so stale Account A home/library never overwrites Account B.
                if (youtubeRepo.sessionEpoch.value != startEpoch || youtubeRepo.currentActiveAccountId() != startAccountId) {
                    return@withContext Result.success(OnlineHomeFeed())
                }

                cachedSessionFingerprint = fingerprint
                cachedSessionEpoch = startEpoch
                cachedAccountId = startAccountId
                _homeFeed.value = feed
                Result.success(feed)
            } catch (t: Throwable) {
                if (youtubeRepo.sessionEpoch.value != startEpoch || youtubeRepo.currentActiveAccountId() != startAccountId) {
                    return@withContext Result.success(OnlineHomeFeed())
                }
                val msg = t.message ?: "Unable to connect to YouTube Music."
                _homeError.value = msg
                Result.failure(IllegalStateException(msg, t))
            } finally {
                if (youtubeRepo.sessionEpoch.value == startEpoch) {
                    _isLoadingHome.value = false
                }
            }
        }

    suspend fun refreshSavedAlbumsAndArtists(): Unit = withContext(Dispatchers.IO) {
        val startEpoch = youtubeRepo.sessionEpoch.value
        val startAccountId = youtubeRepo.currentActiveAccountId()
        val creds = youtubeRepo.currentCredentialsOrDefault()
        if (hasUsableCredentials(creds)) {
            refreshSavedAlbumsAndArtistsInternal(creds, startEpoch, startAccountId)
        } else if (youtubeRepo.sessionEpoch.value == startEpoch) {
            _savedAlbums.value = emptyList()
            _savedArtists.value = emptyList()
        }
    }

    suspend fun searchOnline(
        query: String,
        filter: OnlineSearchFilter = OnlineSearchFilter.ALL
    ): Result<OnlineSearchBundle> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val localMatches = searchDeviceFolderTracks(trimmed)

        if (filter == OnlineSearchFilter.DEVICE_FOLDER || trimmed.isBlank()) {
            return@withContext Result.success(
                OnlineSearchBundle(
                    query = trimmed,
                    localFolderTracks = localMatches
                )
            )
        }

        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("query", trimmed)
            YouTubeMusicOnlineParser.searchParamsFor(filter)?.let { put("params", it) }
        }

        val root = youtubeRepo.executeInnerTubePost(
            endpointWithQuery = "search",
            creds = creds,
            bodyJson = body,
            allowPublicFallback = true
        ).getOrElse { err ->
            return@withContext Result.failure(err)
        }

        val rawBundle = YouTubeMusicOnlineParser.parseSearchResults(root, trimmed, filter)
        val localLibrary = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()

        Result.success(
            rawBundle.copy(
                topResult = rawBundle.topResult?.let { card ->
                    card.copy(track = card.track?.let { enrichTrackWithLocalMatch(it, localLibrary, matchedMap) })
                },
                songs = rawBundle.songs.map { enrichTrackWithLocalMatch(it, localLibrary, matchedMap) },
                videos = rawBundle.videos.map { enrichTrackWithLocalMatch(it, localLibrary, matchedMap) },
                episodes = rawBundle.episodes.map { enrichTrackWithLocalMatch(it, localLibrary, matchedMap) },
                localFolderTracks = localMatches
            )
        )
    }

    suspend fun searchEpisodesFastForMatching(
        query: String,
        maxResults: Int = 8
    ): Result<List<OnlineCatalogTrack>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        val visitorData = getOrRefreshPublicVisitorData()
        suspend fun runQuery(filter: OnlineSearchFilter): List<OnlineCatalogTrack> {
            val body = buildJsonObject {
                put(
                    "context",
                    YouTubeMusicInnerTubeParser.buildInnerTubeContext(
                        YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION,
                        visitorData
                    )
                )
                put("query", trimmed)
                YouTubeMusicOnlineParser.searchParamsFor(filter)?.let { put("params", it) }
            }
            val reqBuilder = Request.Builder()
                .url("${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/youtubei/v1/search?prettyPrint=false")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                .header("Referer", "${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/")
                .header("X-Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                .header("X-Youtube-Client-Name", "67")
                .header("X-Youtube-Client-Version", YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION)
                .header("User-Agent", ANDROID_MOBILE_CHROME_UA)
                .header("Accept", "application/json")
            if (visitorData.isNotBlank()) reqBuilder.header("X-Goog-Visitor-Id", visitorData)
            return fastInnerTubePlayerClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val raw = resp.body.string()
                if (raw.isBlank()) return@use emptyList()
                val root = fastInnerTubeJsonParser.parseToJsonElement(raw).jsonObject
                val parsed = YouTubeMusicOnlineParser.parseSearchResults(root, trimmed, filter)
                (parsed.episodes + parsed.videos + parsed.songs).distinctBy { it.videoId }
            }
        }
        runCatching {
            val epHits = runQuery(OnlineSearchFilter.EPISODES)
            val combined = epHits.ifEmpty { runQuery(OnlineSearchFilter.ALL) }
            combined.take(maxResults.coerceIn(1, 20))
        }
    }

    suspend fun fetchPodcastDetail(browseId: String): Result<OnlinePlaylistDetail> = withContext(Dispatchers.IO) {
        val clean = browseId.trim()
        val normalizedBrowse = when {
            clean.startsWith("MPSP") -> clean
            clean.startsWith("PL") -> "MPSP$clean"
            clean.startsWith("VL") -> "MPSP${clean.removePrefix("VL")}"
            else -> clean
        }
        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", normalizedBrowse)
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = true)
            .getOrElse { return@withContext Result.failure(it) }
        val detail = YouTubeMusicOnlineParser.parsePodcastDetail(root, normalizedBrowse)
            ?: return@withContext Result.failure(IllegalStateException("Podcast episodes unavailable."))
        Result.success(detail)
    }

    /**
     * Ultra-fast anonymous InnerTube `SONGS` search used exclusively by Spotify track matching
     * and bounded on-screen `videoId` pre-caching:
     * - Reuses [fastInnerTubePlayerClient] (IPv4-first DNS, warm keep-alive pool, 4s call cap)
     * - Sends zero Google cookies and performs zero Room DB queries or 429 retry sleeps
     * - Leaves YouTube Music sessions, feeds, and caches completely untouched
     */
    suspend fun searchSongsFastForMatching(
        query: String,
        maxResults: Int = 8
    ): Result<List<OnlineCatalogTrack>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())

        val visitorData = getOrRefreshPublicVisitorData()
        val body = buildJsonObject {
            put(
                "context",
                YouTubeMusicInnerTubeParser.buildInnerTubeContext(
                    YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION,
                    visitorData
                )
            )
            put("query", trimmed)
            YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.SONGS)?.let { put("params", it) }
        }

        val reqBuilder = Request.Builder()
            .url("${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/youtubei/v1/search?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
            .header("Referer", "${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/")
            .header("X-Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
            .header("X-Youtube-Client-Name", "67")
            .header("X-Youtube-Client-Version", YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION)
            .header("User-Agent", ANDROID_MOBILE_CHROME_UA)
            .header("Accept", "application/json")
        if (visitorData.isNotBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        }

        runCatching {
            fastInnerTubePlayerClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Fast InnerTube search HTTP ${resp.code}")
                }
                val raw = resp.body.string()
                if (raw.isBlank()) return@use emptyList()
                val root = fastInnerTubeJsonParser.parseToJsonElement(raw).jsonObject
                val parsed = YouTubeMusicOnlineParser.parseSearchResults(root, trimmed)
                buildList {
                    addAll(parsed.songs)
                    if (parsed.songs.isEmpty()) {
                        parsed.topResult?.track?.let { topTr -> add(topTr) }
                    }
                }.distinctBy { it.videoId }.take(maxResults.coerceIn(1, 20))
            }
        }
    }

    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("input", trimmed)
        }
        val root = youtubeRepo.executeInnerTubePost(
            endpointWithQuery = "music/get_search_suggestions",
            creds = creds,
            bodyJson = body,
            allowPublicFallback = true
        ).getOrNull() ?: return@withContext emptyList()
        YouTubeMusicOnlineParser.parseSearchSuggestions(root)
    }

    suspend fun fetchAlbumDetail(browseId: String): Result<OnlineAlbumDetail> = withContext(Dispatchers.IO) {
        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", browseId)
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = true)
            .getOrElse { return@withContext Result.failure(it) }
        val detail = YouTubeMusicOnlineParser.parseAlbumDetail(root, browseId)
            ?: return@withContext Result.failure(IllegalStateException("Album details unavailable."))
        val localTracks = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()
        val dedupedTracks = detail.tracks
            .distinctBy { it.videoId.ifBlank { "${it.title.lowercase()}|${it.artist.lowercase()}" } }
            .map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) }
        Result.success(
            detail.copy(tracks = dedupedTracks)
        )
    }

    suspend fun fetchArtistDetail(
        channelId: String,
        artistNameHint: String = ""
    ): Result<OnlineArtistDetail> = withContext(Dispatchers.IO) {
        fetchArtistDetailInternal(channelId = channelId, artistNameHint = artistNameHint, allowSearchUpgrade = true)
    }

    private suspend fun fetchArtistDetailInternal(
        channelId: String,
        artistNameHint: String,
        allowSearchUpgrade: Boolean
    ): Result<OnlineArtistDetail> = withContext(Dispatchers.IO) {
        val rawId = channelId.trim()
        val canonicalId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(rawId) ?: rawId
        val creds = youtubeRepo.currentCredentialsOrDefault()

        // If library returned an opaque MPLA* ID that could not be stripped cleanly to a UC* channel,
        // resolve the canonical public YouTube Music artist channel directly by name first.
        if (allowSearchUpgrade && !canonicalId.startsWith("UC") && artistNameHint.isNotBlank()) {
            val upgraded = resolveAndFetchArtistByName(artistNameHint).getOrNull()
            if (upgraded != null) {
                return@withContext Result.success(upgraded)
            }
        }

        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", canonicalId)
        }
        val browseResult = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = true)
        val root = browseResult.getOrNull()
        var detail = root?.let { YouTubeMusicOnlineParser.parseArtistDetail(it, canonicalId, nameHint = artistNameHint) }

        val looksLikeLibraryStubOrIncomplete = detail == null ||
            rawId.startsWith("MPLA") ||
            detail.name.isBlank() ||
            detail.name.equals("Artist", ignoreCase = true) ||
            (detail.monthlyAudienceText.isBlank() &&
                detail.subscribersText.isBlank() &&
                detail.albums.isEmpty() &&
                detail.singles.isEmpty() &&
                detail.videos.isEmpty() &&
                detail.livePerformances.isEmpty() &&
                detail.relatedArtists.isEmpty())

        if (allowSearchUpgrade && looksLikeLibraryStubOrIncomplete) {
            val lookupName = artistNameHint.trim()
                .takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
                ?: detail?.name?.trim()?.takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
                ?: detail?.topSongs?.firstOrNull()?.artist?.let {
                    LibraryMetadataEngine.extractPrimaryArtist(it).ifBlank { it }
                }?.takeIf { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            if (!lookupName.isNullOrBlank()) {
                val resolvedFull = resolveAndFetchArtistByName(lookupName).getOrNull()
                if (resolvedFull != null) {
                    val isFullRicher = detail == null ||
                        resolvedFull.albums.isNotEmpty() ||
                        resolvedFull.singles.isNotEmpty() ||
                        resolvedFull.videos.isNotEmpty() ||
                        resolvedFull.relatedArtists.isNotEmpty() ||
                        resolvedFull.topSongs.size > detail.topSongs.size ||
                        (detail.name.equals("Artist", ignoreCase = true) && !resolvedFull.name.equals("Artist", ignoreCase = true))
                    if (isFullRicher) {
                        val mergedTopSongs = if (resolvedFull.topSongs.isNotEmpty()) resolvedFull.topSongs else detail?.topSongs.orEmpty()
                        return@withContext Result.success(
                            resolvedFull.copy(
                                artworkUrl = resolvedFull.artworkUrl ?: detail?.artworkUrl,
                                topSongs = mergedTopSongs
                            )
                        )
                    }
                }
            }
        }

        val resolvedDetail = detail
            ?: return@withContext Result.failure(browseResult.exceptionOrNull() ?: IllegalStateException("Artist page unavailable."))
        val safeName = resolvedDetail.name.takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
            ?: artistNameHint.trim().ifBlank { "Artist" }

        // Expand truncated Albums / Singles & EPs / Featured On carousels using their "More" browseIds + params
        val (expandedAlbums, expandedSingles, expandedFeatured) = coroutineScope {
            val albDef = if (!resolvedDetail.albumsBrowseId.isNullOrBlank()) {
                async {
                    withTimeoutOrNull(4_500L) {
                        fetchArtistReleaseCollection(creds, resolvedDetail.albumsBrowseId, resolvedDetail.albumsParams, OnlineItemType.ALBUM)
                    }.orEmpty()
                }
            } else null
            val sglDef = if (!resolvedDetail.singlesBrowseId.isNullOrBlank()) {
                async {
                    withTimeoutOrNull(4_500L) {
                        fetchArtistReleaseCollection(creds, resolvedDetail.singlesBrowseId, resolvedDetail.singlesParams, OnlineItemType.ALBUM)
                    }.orEmpty()
                }
            } else null
            val featDef = if (!resolvedDetail.featuredBrowseId.isNullOrBlank()) {
                async {
                    withTimeoutOrNull(4_500L) {
                        fetchArtistReleaseCollection(creds, resolvedDetail.featuredBrowseId, resolvedDetail.featuredParams, OnlineItemType.PLAYLIST)
                    }.orEmpty()
                }
            } else null
            Triple(albDef?.await().orEmpty(), sglDef?.await().orEmpty(), featDef?.await().orEmpty())
        }

        val dedupedTopSongs = resolvedDetail.topSongs
            .distinctBy { it.videoId.ifBlank { "${it.title.lowercase()}|${it.artist.lowercase()}" } }
        val mergedAlbums = (resolvedDetail.albums + expandedAlbums)
            .distinctBy { it.browseId ?: it.title.lowercase() }
        val mergedSingles = (resolvedDetail.singles + expandedSingles)
            .distinctBy { it.browseId ?: it.title.lowercase() }
        val mergedFeatured = (resolvedDetail.featuredOn + expandedFeatured)
            .distinctBy { it.browseId ?: it.playlistId ?: it.title.lowercase() }

        Result.success(
            resolvedDetail.copy(
                name = safeName,
                topSongs = dedupedTopSongs,
                albums = mergedAlbums,
                singles = mergedSingles,
                featuredOn = mergedFeatured
            )
        )
    }

    private suspend fun fetchArtistReleaseCollection(
        creds: YouTubeMusicCredentials,
        browseId: String,
        params: String?,
        expectedType: OnlineItemType
    ): List<OnlineCatalogCard> {
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", browseId)
            if (!params.isNullOrBlank()) put("params", params)
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = true).getOrNull()
            ?: return emptyList()
        val parsed = YouTubeMusicOnlineParser.parseLibraryCardsPage(root, expectedType).first
        return parsed.ifEmpty {
            YouTubeMusicOnlineParser.parseLibraryCardsPage(root, OnlineItemType.ALBUM).first
        }
    }

    /**
     * Resolves an artist name (e.g. from the currently playing online track) via YouTube Music
     * search -> artist channel browse, falling back cleanly to song search results if no dedicated
     * artist channel browseId is returned.
     */
    suspend fun resolveAndFetchArtistByName(
        rawArtist: String,
        rawAlbumArtist: String = ""
    ): Result<OnlineArtistDetail> = withContext(Dispatchers.IO) {
        val primary = LibraryMetadataEngine.extractPrimaryArtist(rawArtist, rawAlbumArtist)
            .ifBlank { rawArtist.trim() }
        val queries = linkedSetOf<String>().apply {
            if (primary.isNotBlank()) add(primary)
            val cleaned = rawArtist.split(",", "&", "feat.", "ft.", "x ", "×")
                .firstOrNull()?.trim().orEmpty()
            if (cleaned.isNotBlank()) add(cleaned)
        }.filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }

        if (queries.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No artist information available for this track."))
        }

        for (q in queries) {
            val artistSearch = searchOnline(q, OnlineSearchFilter.ARTISTS).getOrNull()
            val candidateCard = artistSearch?.artists?.firstOrNull { !it.browseId.isNullOrBlank() }
                ?: artistSearch?.topResult?.takeIf {
                    it.itemType == OnlineItemType.ARTIST && !it.browseId.isNullOrBlank()
                }
            val channelId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(candidateCard?.browseId) ?: candidateCard?.browseId
            if (!channelId.isNullOrBlank()) {
                val fetched = fetchArtistDetailInternal(channelId, artistNameHint = q, allowSearchUpgrade = false).getOrNull()
                if (fetched != null) {
                    val fallbackArt = candidateCard?.artworkUrl
                    return@withContext Result.success(
                        if (fetched.artworkUrl.isNullOrBlank() && !fallbackArt.isNullOrBlank()) {
                            fetched.copy(artworkUrl = fallbackArt)
                        } else fetched
                    )
                }
            }

            // Fallback: check unified search + top songs by artist name
            val allBundle = searchOnline(q, OnlineSearchFilter.ALL).getOrNull()
            val cardFromAll = allBundle?.artists?.firstOrNull { !it.browseId.isNullOrBlank() }
                ?: allBundle?.topResult?.takeIf {
                    it.itemType == OnlineItemType.ARTIST && !it.browseId.isNullOrBlank()
                }
            val browseFallback = YouTubeMusicOnlineParser.canonicalArtistBrowseId(cardFromAll?.browseId) ?: cardFromAll?.browseId
            if (!browseFallback.isNullOrBlank()) {
                val fetched = fetchArtistDetailInternal(browseFallback, artistNameHint = q, allowSearchUpgrade = false).getOrNull()
                if (fetched != null) return@withContext Result.success(fetched)
            }

            val songMatches = allBundle?.songs?.ifEmpty { null }
                ?: searchOnline(q, OnlineSearchFilter.SONGS).getOrNull()?.songs.orEmpty()
            if (songMatches.isNotEmpty()) {
                return@withContext Result.success(
                    OnlineArtistDetail(
                        channelId = "",
                        name = q,
                        subscribersText = "${songMatches.size} YouTube Music tracks",
                        artworkUrl = songMatches.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                        topSongs = songMatches.take(25),
                        albums = allBundle?.albums.orEmpty()
                    )
                )
            }
        }

        Result.failure(IllegalStateException("Could not load \"$primary\" on YouTube Music right now."))
    }

    suspend fun fetchPlaylistDetail(browseId: String): Result<OnlinePlaylistDetail> = withContext(Dispatchers.IO) {
        val normalizedBrowse = if (browseId.startsWith("PL") || browseId.startsWith("RD") || browseId.startsWith("OLAK")) {
            "VL$browseId"
        } else {
            browseId
        }
        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", normalizedBrowse)
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = true)
            .getOrElse { return@withContext Result.failure(it) }
        val detail = YouTubeMusicOnlineParser.parsePlaylistDetail(root, normalizedBrowse)
            ?: return@withContext Result.failure(IllegalStateException("Playlist could not be loaded."))
        val localTracks = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()
        val dedupedTracks = detail.tracks
            .distinctBy { it.videoId.ifBlank { "${it.title.lowercase()}|${it.artist.lowercase()}" } }
            .map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) }
        Result.success(
            detail.copy(tracks = dedupedTracks)
        )
    }

    /**
     * Fetches official synced or plain lyrics from YouTube Music InnerTube (`next` -> Lyrics `browseId` -> `browse`,
     * matching `sigma67/ytmusicapi.get_lyrics`). Works for online tracks directly via `videoId` and resolves local
     * tracks cleanly by song search.
     */
    suspend fun fetchLyricsForTrack(track: Track): LyricsDocument? = withContext(Dispatchers.IO) {
        val trackKey = MetadataNormalizer.buildTrackCacheKey(track.title, track.artist, track.durationMs)
        val creds = youtubeRepo.currentCredentialsOrDefault()

        val videoId = track.resolvedYoutubeVideoId
            ?: resolveBestVideoIdForLyrics(track)
            ?: return@withContext null

        val nextBody = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("videoId", videoId)
            put("isAudioOnly", true)
        }
        val nextRoot = youtubeRepo.executeInnerTubePost("next", creds, nextBody, allowPublicFallback = true)
            .getOrNull() ?: return@withContext null
        val lyricsBrowseId = YouTubeMusicOnlineParser.parseWatchLyricsBrowseId(nextRoot)
            ?: return@withContext null

        val browseBody = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", lyricsBrowseId)
        }
        val browseRoot = youtubeRepo.executeInnerTubePost("browse", creds, browseBody, allowPublicFallback = true)
            .getOrNull() ?: return@withContext null
        YouTubeMusicOnlineParser.parseBrowseLyrics(
            root = browseRoot,
            trackKey = trackKey,
            fallbackDurationMs = track.durationMs
        )
    }

    private suspend fun resolveBestVideoIdForLyrics(track: Track): String? {
        val cleanTitle = MetadataNormalizer.normalizeTitle(track.title).trim()
        if (cleanTitle.isBlank()) return null
        val cleanArtist = MetadataNormalizer.normalizeArtist(track.artist).trim()
        val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() && it != "Unknown Artist" }.joinToString(" ")
        val bundle = searchOnline(query, OnlineSearchFilter.SONGS).getOrNull() ?: return null
        return bundle.songs.firstOrNull()?.videoId
            ?: bundle.topResult?.videoId
            ?: bundle.topResult?.track?.videoId
    }

    /**
     * Fetches YouTube Music "Up Next" Radio / Watch playlist for online radio continuation.
     */
    suspend fun fetchWatchRadioTracks(
        videoId: String,
        playlistId: String? = null
    ): Result<List<OnlineCatalogTrack>> = withContext(Dispatchers.IO) {
        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("videoId", videoId)
            put("playlistId", playlistId ?: "RDAMVM$videoId")
            put("isAudioOnly", true)
        }
        val root = youtubeRepo.executeInnerTubePost("next", creds, body, allowPublicFallback = true)
            .getOrElse { return@withContext Result.failure(it) }
        val tracks = YouTubeMusicOnlineParser.parseWatchPlaylist(root)
            .filterNot { it.videoId == videoId }
        val localTracks = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()
        Result.success(tracks.map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) })
    }

    private suspend fun fetchBrowseShelves(
        creds: YouTubeMusicCredentials,
        browseId: String,
        allowPublic: Boolean
    ): Result<List<OnlineHomeShelf>> {
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", browseId)
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = allowPublic)
            .getOrElse { return Result.failure(it) }
        val (shelves, _) = YouTubeMusicOnlineParser.parseMixedShelves(root, idPrefix = browseId)
        return Result.success(shelves)
    }

    private suspend fun fetchHistoryTracks(creds: YouTubeMusicCredentials): Result<List<OnlineCatalogTrack>> {
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", "FEmusic_history")
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = false)
            .getOrElse { return Result.failure(it) }
        val (shelves, _) = YouTubeMusicOnlineParser.parseMixedShelves(root, idPrefix = "history")
        val tracks = shelves.flatMap { shelf -> shelf.items.mapNotNull { it.track } }
            .distinctBy { it.videoId }
            .take(30)
        return Result.success(tracks)
    }

    private suspend fun refreshSavedAlbumsAndArtistsInternal(
        creds: YouTubeMusicCredentials,
        expectedEpoch: Long,
        expectedAccountId: String
    ) {
        coroutineScope {
            val albumsDef = async {
                val body = buildJsonObject {
                    put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
                    put("browseId", "FEmusic_liked_albums")
                }
                youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = false)
                    .getOrNull()?.let { YouTubeMusicOnlineParser.parseLibraryCardsPage(it, OnlineItemType.ALBUM).first }
            }
            val artistsDef = async {
                val list = mutableListOf<OnlineCatalogCard>()
                var anySucceeded = false
                for (browseId in listOf("FEmusic_library_corpus_track_artists", "FEmusic_library_corpus_artists")) {
                    val body = buildJsonObject {
                        put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
                        put("browseId", browseId)
                    }
                    youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = false)
                        .getOrNull()?.let {
                            anySucceeded = true
                            list.addAll(
                                YouTubeMusicOnlineParser.parseLibraryCardsPage(it, OnlineItemType.ARTIST).first
                                    .map { card ->
                                        val normId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(card.browseId)
                                        if (normId != null && normId != card.browseId) card.copy(browseId = normId) else card
                                    }
                            )
                        }
                }
                if (!anySucceeded) null
                else list.distinctBy { YouTubeMusicOnlineParser.canonicalArtistBrowseId(it.browseId) ?: it.title.lowercase() }
            }
            val albums = albumsDef.await()
            val artists = artistsDef.await()
            if (youtubeRepo.sessionEpoch.value != expectedEpoch || youtubeRepo.currentActiveAccountId() != expectedAccountId) {
                return@coroutineScope
            }
            if (albums != null) _savedAlbums.value = albums
            if (artists != null) _savedArtists.value = artists
        }
    }

    private suspend fun searchDeviceFolderTracks(query: String): List<Track> {
        val all = libraryRepository.allTracks.first()
        if (query.isBlank()) return all.take(40)
        val q = query.lowercase()
        return all.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.artist.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true) ||
                it.folderName.contains(q, ignoreCase = true)
        }
    }

    private suspend fun enrichFeedWithLocalMatches(feed: OnlineHomeFeed): OnlineHomeFeed {
        val localTracks = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()
        return feed.copy(
            shelves = feed.shelves.map { shelf ->
                shelf.copy(items = shelf.items.map { card ->
                    card.copy(track = card.track?.let { enrichTrackWithLocalMatch(it, localTracks, matchedMap) })
                })
            },
            historyTracks = feed.historyTracks.map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) },
            exploreShelves = feed.exploreShelves.map { shelf ->
                shelf.copy(items = shelf.items.map { card ->
                    card.copy(track = card.track?.let { enrichTrackWithLocalMatch(it, localTracks, matchedMap) })
                })
            }
        )
    }

    private suspend fun candidateVideoMatchMap(): Map<String, Long> {
        return youtubeDao.getCandidatesSnapshot()
            .mapNotNull { c -> c.matchedLocalTrackId?.let { c.videoId to it } }
            .toMap()
    }

    suspend fun likedVideoIdsSnapshot(): Set<String> = withContext(Dispatchers.IO) {
        youtubeDao.getVideoIdsForPlaylistSnapshot(YouTubeMusicRepository.YTM_LIKED_SONGS_ID).toSet()
    }

    suspend fun syncTrackFavoriteWithYouTube(track: Track, liked: Boolean): Result<Boolean> {
        val vid = track.resolvedYoutubeVideoId ?: return Result.success(false)
        return youtubeRepo.rateTrack(
            videoId = vid,
            liked = liked,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            artworkUrl = track.artworkUri
        )
    }

    suspend fun syncCollectionFavoriteWithYouTube(playlistOrAlbumId: String, liked: Boolean): Result<Boolean> {
        return youtubeRepo.ratePlaylistOrAlbum(playlistOrAlbumId, liked)
    }

    suspend fun syncArtistSubscription(
        card: OnlineCatalogCard,
        subscribed: Boolean
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val canonicalId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(card.browseId)
            ?: card.browseId?.trim().orEmpty()
        val normalizedCard = if (canonicalId.isNotBlank() && card.browseId != canonicalId) {
            card.copy(browseId = canonicalId)
        } else card

        val curList = _savedArtists.value.toMutableList()
        if (subscribed) {
            val alreadyPresent = curList.any { existing ->
                val exId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(existing.browseId) ?: existing.browseId.orEmpty()
                (canonicalId.isNotBlank() && exId == canonicalId) ||
                    existing.title.equals(normalizedCard.title, ignoreCase = true)
            }
            if (!alreadyPresent) {
                curList.add(0, normalizedCard)
                _savedArtists.value = curList
            }
        } else {
            curList.removeAll { existing ->
                val exId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(existing.browseId) ?: existing.browseId.orEmpty()
                (canonicalId.isNotBlank() && exId == canonicalId) ||
                    existing.title.equals(normalizedCard.title, ignoreCase = true)
            }
            _savedArtists.value = curList
        }

        if (!canonicalId.startsWith("UC")) {
            return@withContext Result.success(false)
        }
        youtubeRepo.subscribeToChannel(canonicalId, subscribed)
    }

    private val fastInnerTubePlayerClient: OkHttpClient by lazy {
        val ipv4FirstDns = Dns { host ->
            val all = Dns.SYSTEM.lookup(host)
            val v4 = all.filterIsInstance<Inet4Address>()
            if (v4.isEmpty()) all else v4 + all.filterNot { it is Inet4Address }
        }
        okHttpClient.newBuilder()
            .apply { interceptors().clear() }
            .dns(ipv4FirstDns)
            .connectionPool(ConnectionPool(16, 3, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(3500, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .callTimeout(4000, TimeUnit.MILLISECONDS)
            .build()
    }

    private val fastInnerTubeJsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    private val visitorDataLock = Any()
    @Volatile private var cachedPublicVisitorData: String = ""
    @Volatile private var cachedVisitorFetchedAtMs: Long = 0L

    suspend fun warmUpPublicVisitorData() = withContext(Dispatchers.IO) {
        getOrRefreshPublicVisitorData()
    }

    private fun getOrRefreshPublicVisitorData(): String {
        val now = System.currentTimeMillis()
        val cached = cachedPublicVisitorData
        if (cached.isNotBlank() && now - cachedVisitorFetchedAtMs < 20L * 60L * 1000L) {
            return cached
        }
        synchronized(visitorDataLock) {
            val recheck = cachedPublicVisitorData
            val nowInner = System.currentTimeMillis()
            if (recheck.isNotBlank() && nowInner - cachedVisitorFetchedAtMs < 20L * 60L * 1000L) {
                return recheck
            }
            val payload = buildJsonObject {
                put(
                    "context",
                    buildJsonObject {
                        put(
                            "client",
                            buildJsonObject {
                                put("clientName", "WEB_REMIX")
                                put("clientVersion", "1.20250312.01.00")
                                put("hl", "en")
                                put("gl", "US")
                            }
                        )
                    }
                )
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                .header("Accept", "application/json")
                .build()
            val fetched = runCatching {
                fastInnerTubePlayerClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use ""
                    val root = fastInnerTubeJsonParser.parseToJsonElement(resp.body.string()).jsonObject
                    root["responseContext"]?.asObjectOrNull()?.get("visitorData")?.asStringOrNull()?.trim().orEmpty()
                }
            }.getOrDefault("")
            if (fetched.isNotBlank()) {
                cachedPublicVisitorData = fetched
                cachedVisitorFetchedAtMs = nowInner
            }
            return cachedPublicVisitorData
        }
    }

    /**
     * Fast racing InnerTube `player` resolver (`VISIONOS`, `ANDROID_MUSIC`, `TVHTML5`, `ANDROID_VR`, `IOS`)
     * returning immediately once un-throttled full-song streams arrive (~200-450ms) instead of blocking or hitting 1MB IOS caps.
     */
    suspend fun resolveDirectInnerTubePlayerDescriptors(
        videoId: String,
        excludedClients: Set<String> = emptySet()
    ): List<AudioCandidateDescriptor> =
        withContext(Dispatchers.IO) {
            val cleanId = videoId.trim()
            if (cleanId.isBlank()) return@withContext emptyList()
            val creds = youtubeRepo.currentCredentialsOrDefault()
            val isAuth = hasUsableCredentials(creds)
            val publicVisitor = getOrRefreshPublicVisitorData()
            val fallbackVisitor = creds.visitorData.ifBlank { publicVisitor }

            data class ClientProfile(
                val endpointOrigin: String,
                val clientName: String,
                val clientVersion: String,
                val headerClientId: String?,
                val userAgent: String,
                val extraContextFields: Map<String, String> = emptyMap(),
                val includeAuthCookies: Boolean = false,
                val visitorDataOverride: String = ""
            )

            val allProfiles = buildList {
                add(
                    ClientProfile(
                        endpointOrigin = "https://www.youtube.com",
                        clientName = "VISIONOS",
                        clientVersion = "0.1",
                        headerClientId = null,
                        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.6 Safari/605.1.15",
                        includeAuthCookies = false,
                        visitorDataOverride = publicVisitor.ifBlank { fallbackVisitor }
                    )
                )
                if (isAuth) {
                    add(
                        ClientProfile(
                            endpointOrigin = YouTubeMusicInnerTubeParser.YTM_ORIGIN,
                            clientName = "ANDROID_MUSIC",
                            clientVersion = "7.16.53",
                            headerClientId = "21",
                            userAgent = "com.google.android.apps.youtube.music/7.16.53 (Linux; U; Android 14) gzip",
                            extraContextFields = mapOf("osName" to "Android", "osVersion" to "14"),
                            includeAuthCookies = true,
                            visitorDataOverride = fallbackVisitor
                        )
                    )
                    add(
                        ClientProfile(
                            endpointOrigin = "https://www.youtube.com",
                            clientName = "TVHTML5",
                            clientVersion = "7.20250312.16.00",
                            headerClientId = "7",
                            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                            includeAuthCookies = true,
                            visitorDataOverride = fallbackVisitor
                        )
                    )
                }
                add(
                    ClientProfile(
                        endpointOrigin = "https://www.youtube.com",
                        clientName = "ANDROID_VR",
                        clientVersion = "1.61.48",
                        headerClientId = null,
                        userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1)",
                        extraContextFields = mapOf("deviceMake" to "Oculus", "deviceModel" to "Quest 3", "osName" to "Android", "osVersion" to "12L"),
                        includeAuthCookies = false,
                        visitorDataOverride = publicVisitor.ifBlank { fallbackVisitor }
                    )
                )
                add(
                    ClientProfile(
                        endpointOrigin = "https://www.youtube.com",
                        clientName = "IOS",
                        clientVersion = "20.10.4",
                        headerClientId = null,
                        userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                        extraContextFields = mapOf(
                            "deviceMake" to "Apple",
                            "deviceModel" to "iPhone16,2",
                            "osName" to "iPhone",
                            "osVersion" to "18.3.2.22D82"
                        ),
                        includeAuthCookies = false,
                        visitorDataOverride = publicVisitor.ifBlank { fallbackVisitor }
                    )
                )
            }

            val nonExcludedProfiles = if (excludedClients.isNotEmpty()) {
                allProfiles.filterNot { it.clientName.uppercase() in excludedClients }
            } else {
                allProfiles
            }
            if (nonExcludedProfiles.isEmpty()) return@withContext emptyList()
            val profiles = nonExcludedProfiles

            val cookieMap = if (isAuth) YouTubeMusicInnerTubeParser.parseCookieInput(creds.cookieHeader) else emptyMap()
            val ytmAuthHeader = if (isAuth) {
                YouTubeMusicInnerTubeParser.buildAuthorizationHeader(cookieMap, origin = YouTubeMusicInnerTubeParser.YTM_ORIGIN)
            } else null
            val wwwAuthHeader = if (isAuth) {
                YouTubeMusicInnerTubeParser.buildAuthorizationHeader(cookieMap, origin = "https://www.youtube.com")
            } else null

            val resultsChannel = Channel<List<AudioCandidateDescriptor>>(profiles.size)
            val collected = mutableListOf<AudioCandidateDescriptor>()

            coroutineScope {
                val jobs = profiles.map { profile ->
                    launch(Dispatchers.IO) {
                        val payload = buildJsonObject {
                            put(
                                "context",
                                buildJsonObject {
                                    put(
                                        "client",
                                        buildJsonObject {
                                            put("clientName", profile.clientName)
                                            put("clientVersion", profile.clientVersion)
                                            put("hl", "en")
                                            put("gl", "US")
                                            profile.extraContextFields.forEach { (k, v) -> put(k, v) }
                                            if (profile.visitorDataOverride.isNotBlank()) put("visitorData", profile.visitorDataOverride)
                                        }
                                    )
                                }
                            )
                            put("videoId", cleanId)
                            put("contentCheckOk", true)
                            put("racyCheckOk", true)
                        }

                        val reqBuilder = Request.Builder()
                            .url("${profile.endpointOrigin}/youtubei/v1/player?prettyPrint=false")
                            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                            .header("User-Agent", profile.userAgent)
                            .header("Origin", profile.endpointOrigin)
                            .header("Accept", "application/json")
                        if (!profile.headerClientId.isNullOrBlank()) {
                            reqBuilder.header("X-Youtube-Client-Name", profile.headerClientId)
                            reqBuilder.header("X-Youtube-Client-Version", profile.clientVersion)
                        }
                        if (profile.visitorDataOverride.isNotBlank()) {
                            reqBuilder.header("X-Goog-Visitor-Id", profile.visitorDataOverride)
                        }
                        val chosenAuth = if (profile.endpointOrigin == YouTubeMusicInnerTubeParser.YTM_ORIGIN) ytmAuthHeader else wwwAuthHeader
                        if (profile.includeAuthCookies && isAuth && chosenAuth != null) {
                            reqBuilder.header("Authorization", chosenAuth)
                            reqBuilder.header("Cookie", creds.cookieHeader)
                            reqBuilder.header("X-Goog-AuthUser", creds.authUserIndex.ifBlank { "0" })
                        }

                        val clientOut = mutableListOf<AudioCandidateDescriptor>()
                        runCatching {
                            fastInnerTubePlayerClient.newCall(reqBuilder.build()).execute().use { resp ->
                                if (resp.code == 429 || resp.code == 403) {
                                    com.rexmusic.app.audio.streaming.InnerTubeClientHealthTracker.recordClient403OrBlock(
                                        profile.clientName,
                                        immediatePenalty = resp.code == 429
                                    )
                                    return@use
                                }
                                if (!resp.isSuccessful) return@use
                                val root = fastInnerTubeJsonParser.parseToJsonElement(resp.body.string()).jsonObject
                                val status = root["playabilityStatus"]?.asObjectOrNull()?.get("status")?.asStringOrNull().orEmpty()
                                if (status != "OK") return@use
                                val adaptive = (root["streamingData"]?.asObjectOrNull()
                                    ?.get("adaptiveFormats") as? kotlinx.serialization.json.JsonArray).orEmpty()
                                for (fmtEl in adaptive) {
                                    val obj = fmtEl.asObjectOrNull() ?: continue
                                    val directUrl = obj["url"]?.asStringOrNull()?.trim().orEmpty()
                                    if (!directUrl.startsWith("http")) continue
                                    val rawMime = obj["mimeType"]?.asStringOrNull().orEmpty()
                                    if (!rawMime.startsWith("audio/", ignoreCase = true)) continue
                                    val cleanMime = rawMime.substringBefore(';').trim().ifBlank { "audio/mp4" }
                                    val kbps = ((obj["bitrate"]?.jsonPrimitive?.content?.toLongOrNull() ?: 128_000L) / 1000L).toInt()
                                    val itagVal = obj["itag"]?.jsonPrimitive?.content?.toIntOrNull()
                                    val isOpus = "webm" in cleanMime.lowercase() || "opus" in rawMime.lowercase()
                                    val isM4a = "mp4" in cleanMime.lowercase() || "mp4a" in rawMime.lowercase()
                                    val fmtName = if (isM4a) "M4A AAC" else if (isOpus) "WebM Opus" else "Audio"
                                    clientOut.add(
                                        AudioCandidateDescriptor(
                                            url = directUrl,
                                            formatName = fmtName,
                                            mimeType = cleanMime,
                                            bitrateKbps = kbps.coerceAtLeast(48),
                                            isProgressiveHttp = true,
                                            isOpusContainer = isOpus,
                                            isM4aContainer = isM4a,
                                            itag = itagVal
                                        )
                                    )
                                }
                            }
                        }
                        resultsChannel.trySend(clientOut)
                    }
                }

                // Collect fast responses without stalling on a hung client: once an unrestricted client
                // (VISIONOS / ANDROID_VR / TVHTML5 / ANDROID_MUSIC) answers cleanly, wait at most 160ms more.
                var completed = 0
                val overallDeadlineMs = 2_000L
                val startTime = System.currentTimeMillis()
                while (completed < profiles.size) {
                    val hasUnrestrictedHit = collected.any { desc ->
                        val cParam = runCatching { android.net.Uri.parse(desc.url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()
                        cParam.isNotBlank() && cParam != "IOS" && cParam != "ANDROID" && cParam !in excludedClients
                    }
                    val elapsed = System.currentTimeMillis() - startTime
                    val waitMs = if (hasUnrestrictedHit) 160L else (overallDeadlineMs - elapsed).coerceAtLeast(1L)
                    if (elapsed >= overallDeadlineMs) break
                    val nextBatch = withTimeoutOrNull(waitMs) { resultsChannel.receive() } ?: break
                    completed++
                    if (nextBatch.isNotEmpty()) {
                        collected.addAll(nextBatch)
                    }
                }
                jobs.forEach { it.cancel() }
            }
            collected.distinctBy { it.url }
        }

    /**
     * Fetches authenticated `playbackTracking` metadata (`videostatsPlaybackUrl`, `videostatsWatchtimeUrl`,
     * and server flush schedule) from the `WEB_REMIX` `/youtubei/v1/player` endpoint.
     *
     * Respects `shareListeningActivity`: returns `false`/`null` with zero network calls when disabled
     * or when the session lacks valid Google auth cookies.
     */
    suspend fun fetchPlaybackTracking(videoId: String): Result<YouTubePlaybackTrackingInfo?> =
        withContext(Dispatchers.IO) {
            val cleanId = videoId.trim()
            if (cleanId.isBlank()) return@withContext Result.success(null)
            if (!youtubeRepo.isShareListeningActivityEnabled()) return@withContext Result.success(null)
            val creds = youtubeRepo.currentCredentialsOrDefault()
            if (!hasUsableCredentials(creds)) return@withContext Result.success(null)

            val playerBody = buildJsonObject {
                put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
                put("videoId", cleanId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put(
                    "playbackContext",
                    buildJsonObject {
                        put(
                            "contentPlaybackContext",
                            buildJsonObject {
                                put("html5Preference", "HTML5_PREF_WANTS")
                            }
                        )
                    }
                )
            }
            val playerRoot = youtubeRepo.executeInnerTubePost("player", creds, playerBody, allowPublicFallback = false)
                .getOrElse { return@withContext Result.failure(it) }

            Result.success(YouTubeMusicPlaybackTrackingHelper.parsePlaybackTracking(cleanId, playerRoot))
        }

    /**
     * Sends an authenticated `/api/stats/playback` ping (`SAPISIDHASH` + Cookie + `X-Goog-AuthUser`
     * + `X-Goog-PageId` + `cpn` + `WEB_REMIX` params) matching YouTube Music web playback.
     */
    suspend fun sendVideostatsPlaybackPing(
        tracking: YouTubePlaybackTrackingInfo,
        params: YouTubePlaybackPingParams
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!youtubeRepo.isShareListeningActivityEnabled()) return@withContext Result.success(false)
        val creds = youtubeRepo.currentCredentialsOrDefault()
        if (!hasUsableCredentials(creds)) return@withContext Result.success(false)

        val finalUrl = YouTubeMusicPlaybackTrackingHelper.buildPlaybackUrl(
            tracking = tracking,
            params = params,
            clientVersion = creds.clientVersion
        ) ?: return@withContext Result.success(false)

        val req = YouTubeMusicPlaybackTrackingHelper.buildAuthenticatedStatsRequest(
            url = finalUrl,
            creds = creds,
            userAgent = ANDROID_MOBILE_CHROME_UA
        ) ?: return@withContext Result.success(false)

        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful || resp.code == 204
            }
        }
    }

    /**
     * Sends an authenticated `/api/stats/watchtime` progress or completion (`final=1`) ping so
     * YouTube Music counts active listening duration toward Watch History and YouTube Music Recap.
     */
    suspend fun sendVideostatsWatchtimePing(
        tracking: YouTubePlaybackTrackingInfo,
        params: YouTubeWatchtimePingParams
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!youtubeRepo.isShareListeningActivityEnabled()) return@withContext Result.success(false)
        val creds = youtubeRepo.currentCredentialsOrDefault()
        if (!hasUsableCredentials(creds)) return@withContext Result.success(false)

        val finalUrl = YouTubeMusicPlaybackTrackingHelper.buildWatchtimeUrl(
            tracking = tracking,
            params = params,
            clientVersion = creds.clientVersion
        ) ?: return@withContext Result.success(false)

        val req = YouTubeMusicPlaybackTrackingHelper.buildAuthenticatedStatsRequest(
            url = finalUrl,
            creds = creds,
            userAgent = ANDROID_MOBILE_CHROME_UA
        ) ?: return@withContext Result.success(false)

        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful || resp.code == 204
            }
        }
    }

    /**
     * Reports authenticated playback listening activity back to YouTube Music (`playbackTracking` /
     * `videostatsPlaybackUrl`, matching `sigma67/ytmusicapi.add_history_item`) so YouTube Music
     * recommendations, History, and Recap stay accurate for the signed-in Google account.
     */
    suspend fun reportPlaybackHistory(videoId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val tracking = fetchPlaybackTracking(videoId)
            .getOrElse { return@withContext Result.failure(it) }
            ?: return@withContext Result.success(false)

        sendVideostatsPlaybackPing(
            tracking = tracking,
            params = YouTubePlaybackPingParams(
                cpn = YouTubeMusicPlaybackTrackingHelper.buildCpnNonce(),
                currentTimeMs = 0L,
                realTimeMs = 0L,
                isPlaying = true
            )
        )
    }

    private fun computeCredsFingerprint(
        accountId: String,
        creds: YouTubeMusicCredentials,
        isAuth: Boolean
    ): String {
        return if (!isAuth) "guest"
        else "$accountId|${creds.sapisid}|${creds.pageId}|${creds.authUserIndex}"
    }

    private fun enrichTrackWithLocalMatch(
        item: OnlineCatalogTrack,
        localTracks: List<Track>,
        knownVideoMap: Map<String, Long>
    ): OnlineCatalogTrack {
        // Strict Online/Local isolation: never replace or tag online catalog tracks with local files.
        return item.copy(
            matchedLocalTrackId = null,
            isLocalDownloaded = false,
            localFolderName = null
        )
    }

    private fun hasUsableCredentials(creds: YouTubeMusicCredentials): Boolean {
        val map = YouTubeMusicInnerTubeParser.parseCookieInput(creds.cookieHeader)
        return YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(map)
    }

    companion object {
        private const val HOME_CACHE_TTL_MS = 10L * 60L * 1000L
        private const val ANDROID_MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
