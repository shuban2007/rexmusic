package com.rexmusic.app.data.youtube

import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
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
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
    private val libraryRepository: LibraryRepository
) {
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

    suspend fun loadOnlineHome(forceRefresh: Boolean = false): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val existing = _homeFeed.value
            val ageMs = System.currentTimeMillis() - existing.loadedAtMs
            if (!forceRefresh && existing.shelves.isNotEmpty() && ageMs in 0L until HOME_CACHE_TTL_MS) {
                return@withContext Result.success(enrichFeedWithLocalMatches(existing))
            }

            _isLoadingHome.value = true
            _homeError.value = null
            try {
                val creds = youtubeRepo.currentCredentialsOrDefault()
                val isAuth = hasUsableCredentials(creds)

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
        Result.success(
            detail.copy(tracks = detail.tracks.map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) })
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
        Result.success(
            detail.copy(topSongs = detail.topSongs.map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) })
        )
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
        Result.success(
            detail.copy(tracks = detail.tracks.map { enrichTrackWithLocalMatch(it, localTracks, matchedMap) })
        )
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

    private fun enrichTrackWithLocalMatch(
        item: OnlineCatalogTrack,
        localTracks: List<Track>,
        knownVideoMap: Map<String, Long>
    ): OnlineCatalogTrack {
        val localById = knownVideoMap[item.videoId]?.let { id -> localTracks.firstOrNull { it.id == id } }
        val resolvedLocal = localById ?: run {
            val probe = SpotifyTrackCandidate(
                spotifyTrackId = item.videoId,
                playlistSpotifyId = "online",
                positionInPlaylist = 0,
                title = item.title,
                artist = item.artist,
                album = item.album,
                durationMs = item.durationMs
            )
            SpotifyTrackMatcher.evaluateAgainstLocalLibrary(probe, localTracks).matchedTrack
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
    }
}
