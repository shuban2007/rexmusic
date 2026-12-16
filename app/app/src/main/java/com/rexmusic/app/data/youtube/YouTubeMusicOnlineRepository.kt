package com.rexmusic.app.data.youtube

import com.rexmusic.app.audio.playback.UnifiedTrackResolver
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.repository.LibraryRepository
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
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
