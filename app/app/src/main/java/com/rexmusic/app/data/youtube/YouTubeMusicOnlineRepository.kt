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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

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

    init {
        scope.launch {
            youtubeRepo.sessionEpoch.drop(1).collect {
                clearOnlineSessionCaches()
            }
        }
    }

    fun clearOnlineSessionCaches() {
        cachedSessionFingerprint = null
        _homeFeed.value = OnlineHomeFeed()
        _savedAlbums.value = emptyList()
        _savedArtists.value = emptyList()
        _homeError.value = null
    }

    suspend fun loadOnlineHome(forceRefresh: Boolean = false): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val creds = youtubeRepo.currentCredentialsOrDefault()
            val isAuth = hasUsableCredentials(creds)
            val fingerprint = computeCredsFingerprint(creds, isAuth)
            val sessionChanged = cachedSessionFingerprint != null && cachedSessionFingerprint != fingerprint
            if (sessionChanged) {
                clearOnlineSessionCaches()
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
                        if (isAuth) refreshSavedAlbumsAndArtistsInternal(creds)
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

                cachedSessionFingerprint = fingerprint
                _homeFeed.value = feed
                Result.success(feed)
            } catch (t: Throwable) {
                val msg = t.message ?: "Unable to connect to YouTube Music."
                _homeError.value = msg
                Result.failure(IllegalStateException(msg, t))
            } finally {
                _isLoadingHome.value = false
            }
        }

    suspend fun refreshSavedAlbumsAndArtists(): Unit = withContext(Dispatchers.IO) {
        val creds = youtubeRepo.currentCredentialsOrDefault()
        if (hasUsableCredentials(creds)) {
            refreshSavedAlbumsAndArtistsInternal(creds)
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

        val rawBundle = YouTubeMusicOnlineParser.parseSearchResults(root, trimmed)
        val localLibrary = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()

        Result.success(
            rawBundle.copy(
                topResult = rawBundle.topResult?.let { card ->
                    card.copy(track = card.track?.let { enrichTrackWithLocalMatch(it, localLibrary, matchedMap) })
                },
                songs = rawBundle.songs.map { enrichTrackWithLocalMatch(it, localLibrary, matchedMap) },
                localFolderTracks = localMatches
            )
        )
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

    suspend fun fetchArtistDetail(channelId: String): Result<OnlineArtistDetail> = withContext(Dispatchers.IO) {
        val creds = youtubeRepo.currentCredentialsOrDefault()
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", channelId)
        }
        val root = youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = true)
            .getOrElse { return@withContext Result.failure(it) }
        val detail = YouTubeMusicOnlineParser.parseArtistDetail(root, channelId)
            ?: return@withContext Result.failure(IllegalStateException("Artist page unavailable."))
        val localTracks = libraryRepository.allTracks.first()
        val matchedMap = candidateVideoMatchMap()
        val dedupedTopSongs = detail.topSongs
            .distinctBy { it.videoId.ifBlank { "${it.title.lowercase()}|${it.artist.lowercase()}" } }
            .map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) }
        Result.success(
            detail.copy(topSongs = dedupedTopSongs)
        )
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
            val channelId = candidateCard?.browseId
            if (!channelId.isNullOrBlank()) {
                val fetched = fetchArtistDetail(channelId).getOrNull()
                if (fetched != null) {
                    return@withContext Result.success(
                        if (fetched.artworkUrl.isNullOrBlank() && !candidateCard.artworkUrl.isNullOrBlank()) {
                            fetched.copy(artworkUrl = candidateCard.artworkUrl)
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
            val browseFallback = cardFromAll?.browseId
            if (!browseFallback.isNullOrBlank()) {
                val fetched = fetchArtistDetail(browseFallback).getOrNull()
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
     * Fetches YouTube Music "Up Next" Radio / Watch playlist for endless Auto DJ radio continuation.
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

    private suspend fun refreshSavedAlbumsAndArtistsInternal(creds: YouTubeMusicCredentials) {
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
                for (browseId in listOf("FEmusic_library_corpus_track_artists", "FEmusic_library_corpus_artists")) {
                    val body = buildJsonObject {
                        put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
                        put("browseId", browseId)
                    }
                    youtubeRepo.executeInnerTubePost("browse", creds, body, allowPublicFallback = false)
                        .getOrNull()?.let {
                            list.addAll(YouTubeMusicOnlineParser.parseLibraryCardsPage(it, OnlineItemType.ARTIST).first)
                        }
                }
                list.distinctBy { it.browseId ?: it.title }
            }
            albumsDef.await()?.let { _savedAlbums.value = it }
            artistsDef.await().takeIf { it.isNotEmpty() }?.let { _savedArtists.value = it }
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

    private val fastInnerTubePlayerClient: OkHttpClient by lazy {
        val ipv4FirstDns = Dns { host ->
            val all = Dns.SYSTEM.lookup(host)
            val v4 = all.filterIsInstance<Inet4Address>()
            if (v4.isEmpty()) all else v4 + all.filterNot { it is Inet4Address }
        }
        okHttpClient.newBuilder()
            .apply { interceptors().clear() }
            .dns(ipv4FirstDns)
            .connectionPool(ConnectionPool(10, 2, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    private val fastInnerTubeJsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Direct parallel InnerTube `player` resolver (`ANDROID_VR`, `IOS`, and authenticated `ANDROID_MUSIC` /
     * `TVHTML5_SIMPLY_EMBEDDED_PLAYER`) over a fast pooled IPv4-first client to eliminate serial multi-second delays.
     */
    suspend fun resolveDirectInnerTubePlayerDescriptors(videoId: String): List<AudioCandidateDescriptor> =
        withContext(Dispatchers.IO) {
            val cleanId = videoId.trim()
            if (cleanId.isBlank()) return@withContext emptyList()
            val creds = youtubeRepo.currentCredentialsOrDefault()
            val isAuth = hasUsableCredentials(creds)

            data class ClientProfile(
                val clientName: String,
                val clientVersion: String,
                val userAgent: String,
                val extraContextFields: Map<String, String> = emptyMap(),
                val includeAuthCookies: Boolean = false
            )

            val profiles = buildList {
                add(
                    ClientProfile(
                        clientName = "ANDROID_VR",
                        clientVersion = "1.60.19",
                        userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1)",
                        extraContextFields = mapOf("deviceMake" to "Oculus", "deviceModel" to "Quest 3", "osName" to "Android", "osVersion" to "12L"),
                        includeAuthCookies = false
                    )
                )
                add(
                    ClientProfile(
                        clientName = "IOS",
                        clientVersion = "19.29.1",
                        userAgent = "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)",
                        extraContextFields = mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "17.5.1"),
                        includeAuthCookies = false
                    )
                )
                if (isAuth) {
                    add(
                        ClientProfile(
                            clientName = "ANDROID_MUSIC",
                            clientVersion = "7.16.53",
                            userAgent = "com.google.android.apps.youtube.music/7.16.53 (Linux; U; Android 14) gzip",
                            extraContextFields = mapOf("osName" to "Android", "osVersion" to "14"),
                            includeAuthCookies = true
                        )
                    )
                    add(
                        ClientProfile(
                            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                            clientVersion = "2.0",
                            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                            includeAuthCookies = true
                        )
                    )
                }
            }

            val authHeader = if (isAuth) {
                val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(creds.cookieHeader)
                YouTubeMusicInnerTubeParser.buildAuthorizationHeader(cookieMap)
            } else null

            val results = coroutineScope {
                profiles.map { profile ->
                    async(Dispatchers.IO) {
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
                                            if (creds.visitorData.isNotBlank()) put("visitorData", creds.visitorData)
                                        }
                                    )
                                    if (profile.clientName.startsWith("TVHTML5")) {
                                        put(
                                            "thirdParty",
                                            buildJsonObject {
                                                put("embedUrl", "https://music.youtube.com/")
                                            }
                                        )
                                    }
                                }
                            )
                            put("videoId", cleanId)
                            put("contentCheckOk", true)
                            put("racyCheckOk", true)
                        }

                        val reqBuilder = Request.Builder()
                            .url("${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/youtubei/v1/player?prettyPrint=false")
                            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                            .header("User-Agent", profile.userAgent)
                            .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                            .header("Accept", "application/json")
                        if (creds.visitorData.isNotBlank()) {
                            reqBuilder.header("X-Goog-Visitor-Id", creds.visitorData)
                        }
                        if (profile.includeAuthCookies && isAuth && authHeader != null) {
                            reqBuilder.header("Authorization", authHeader)
                            reqBuilder.header("Cookie", creds.cookieHeader)
                            reqBuilder.header("X-Goog-AuthUser", creds.authUserIndex.ifBlank { "0" })
                        }

                        val clientOut = mutableListOf<AudioCandidateDescriptor>()
                        runCatching {
                            fastInnerTubePlayerClient.newCall(reqBuilder.build()).execute().use { resp ->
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
                        clientOut
                    }
                }.flatMap { it.await() }
            }
            results.distinctBy { it.url }
        }

    /**
     * Reports authenticated playback listening activity back to YouTube Music (`playbackTracking` /
     * `videostatsPlaybackUrl`, matching `sigma67/ytmusicapi.add_history_item`) so YouTube Music
     * recommendations & Up Next stay personalized for the signed-in Google account.
     */
    suspend fun reportPlaybackHistory(videoId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext Result.success(false)
        val creds = youtubeRepo.currentCredentialsOrDefault()
        if (!hasUsableCredentials(creds)) return@withContext Result.success(false)

        val playerBody = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("videoId", cleanId)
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

        val playbackUrlRaw = playerRoot["playbackTracking"]?.asObjectOrNull()
            ?.get("videostatsPlaybackUrl")?.asObjectOrNull()
            ?.get("baseUrl")?.asStringOrNull()
            ?: return@withContext Result.success(false)

        val baseParsed = playbackUrlRaw.toHttpUrlOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Invalid YouTube playback tracking URL."))
        val cpn = buildCpnNonce()
        val finalUrl = baseParsed.newBuilder()
            .setQueryParameter("ver", "2")
            .setQueryParameter("cpn", cpn)
            .setQueryParameter("c", "WEB_REMIX")
            .setQueryParameter(
                "cver",
                creds.clientVersion.ifBlank { YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION }
            )
            .build()

        val req = Request.Builder()
            .url(finalUrl)
            .get()
            .header("Cookie", creds.cookieHeader)
            .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
            .header("Referer", "${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/")
            .header("X-Goog-AuthUser", creds.authUserIndex.ifBlank { "0" })
            .header("User-Agent", ANDROID_MOBILE_CHROME_UA)
            .apply {
                if (creds.pageId.isNotBlank()) header("X-Goog-PageId", creds.pageId)
            }
            .build()

        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful || resp.code == 204
            }
        }
    }

    private fun buildCpnNonce(): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
        return buildString(16) {
            repeat(16) { append(alphabet[Random.nextInt(alphabet.length)]) }
        }
    }

    private fun computeCredsFingerprint(creds: YouTubeMusicCredentials, isAuth: Boolean): String {
        return if (!isAuth) "guest"
        else "${creds.sapisid}|${creds.pageId}|${creds.authUserIndex}"
    }

    private fun enrichTrackWithLocalMatch(
        item: OnlineCatalogTrack,
        localTracks: List<Track>,
        knownVideoMap: Map<String, Long>
    ): OnlineCatalogTrack {
        val localById = knownVideoMap[item.videoId]?.let { id -> localTracks.firstOrNull { it.id == id } }
            ?.takeIf { UnifiedTrackResolver.isStrictVersionAndTitleMatch(item.title, item.artist, item.durationMs, it) }
        val resolvedLocal = localById ?: localTracks.firstOrNull { cand ->
            UnifiedTrackResolver.isStrictVersionAndTitleMatch(item.title, item.artist, item.durationMs, cand)
        }
        return if (resolvedLocal != null) {
            item.copy(
                matchedLocalTrackId = resolvedLocal.id,
                isLocalDownloaded = resolvedLocal.isDownloadedFile,
                localFolderName = resolvedLocal.folderName
            )
        } else {
            item
        }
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
