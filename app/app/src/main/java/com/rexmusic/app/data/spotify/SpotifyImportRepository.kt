package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.PlaylistDao
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.entity.toEntity
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.SpotifyPlaylist
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

data class SpotifyImportProgress(
    val isImporting: Boolean = false,
    val statusText: String = "",
    val completedPlaylists: Int = 0,
    val totalPlaylists: Int = 0,
    val totalTracksFetched: Int = 0,
    val matchedLocalCount: Int = 0,
    val readyToDownloadCount: Int = 0,
    val failedCount: Int = 0,
    val lastError: String? = null
)

enum class SpotifyLinkType {
    TRACK,
    ALBUM,
    PLAYLIST
}

data class ParsedSpotifyLink(
    val type: SpotifyLinkType,
    val id: String,
    val canonicalUrl: String
)

data class ResolvedSpotifyCollection(
    val collectionId: String,
    val collectionName: String,
    val tracks: List<SpotifyTrackCandidate>,
    val artworkUrl: String? = null,
    val description: String = "",
    val isPlaylist: Boolean = false
)

data class EnrichedRemoteTrackMetadata(
    val album: String = "",
    val albumArtist: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val releaseYear: Int = 0,
    val genre: String = "",
    val artworkUrl: String? = null
)

@Singleton
class SpotifyImportRepository @Inject constructor(
    private val authManager: SpotifyPkceAuthManager,
    private val spotifyDao: SpotifyImportDao,
    private val playlistDao: PlaylistDao,
    private val libraryRepository: LibraryRepository,
    private val prefsRepo: UserPreferencesRepository,
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    private val webApi: SpotifyWebApiService by lazy { authManager.authenticatedWebApi }

    private val _importProgress = MutableStateFlow(SpotifyImportProgress())
    val importProgress: StateFlow<SpotifyImportProgress> = _importProgress.asStateFlow()

    private val _syncEpoch = MutableStateFlow(0L)
    val syncEpoch: StateFlow<Long> = _syncEpoch.asStateFlow()

    private val syncMutex = Mutex()

    @Volatile
    private var validationEngine: SpotifySyncValidationEngine? = null

    @Inject
    fun attachValidationEngine(engine: SpotifySyncValidationEngine) {
        this.validationEngine = engine
    }

    fun resetProgressState() {
        _importProgress.value = SpotifyImportProgress()
    }

    private val trackArtworkCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val oEmbedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchTrackArtworkViaOembed(spotifyTrackId: String): String? = withContext(Dispatchers.IO) {
        val cleanId = spotifyTrackId.removePrefix("sp:").removePrefix("spotify:track:").trim()
        if (cleanId.isBlank() || cleanId.startsWith("dz_") || cleanId.startsWith("it_")) return@withContext null
        trackArtworkCache[cleanId]?.let { return@withContext it }
        runCatching {
            val encoded = java.net.URLEncoder.encode("https://open.spotify.com/track/$cleanId", "UTF-8")
            val req = Request.Builder()
                .url("https://open.spotify.com/oembed?url=$encoded")
                .header("User-Agent", "Mozilla/5.0")
                .build()
            oEmbedClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body.string()
                val obj = json.parseToJsonElement(body) as? JsonObject ?: return@use null
                val thumb = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                if (thumb != null) trackArtworkCache[cleanId] = thumb
                thumb
            }
        }.getOrNull()
    }

    fun getCachedTrackArtwork(spotifyTrackId: String): String? {
        val cleanId = spotifyTrackId.removePrefix("sp:").removePrefix("spotify:track:").trim()
        return trackArtworkCache[cleanId]
    }

    val playlists: Flow<List<SpotifyPlaylist>> = spotifyDao.observePlaylists()
        .map { list -> list.map { it.toDomain() } }

    val allCandidates: Flow<List<SpotifyTrackCandidate>> = spotifyDao.observeAllCandidates()
        .map { list -> list.map { it.toDomain() } }

    fun observeCandidatesForPlaylist(playlistId: String): Flow<List<SpotifyTrackCandidate>> =
        spotifyDao.observeCandidatesForPlaylist(playlistId).map { list -> list.map { it.toDomain() } }

    suspend fun getValidAccessTokenOrNull(): String? = authManager.getValidAccessToken().getOrNull()

    suspend fun resolveClientId(): String = authManager.resolveClientId()

    suspend fun syncLibraryMetadata(includeLikedSongs: Boolean = true): Result<Int> = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext Result.success(_importProgress.value.totalTracksFetched)
        }
        try {
            val tokenResult = authManager.getValidAccessToken()
            val token = tokenResult.getOrElse { err ->
                val msg = err.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn’t connect to Spotify — tap Sync Now to retry."
                _importProgress.value = SpotifyImportProgress(isImporting = false, lastError = msg)
                return@withContext Result.failure(IllegalStateException(msg, err))
            }
            val bearer = "Bearer $token"

            _importProgress.value = SpotifyImportProgress(
                isImporting = true,
                statusText = "Fetching Spotify playlists..."
            )

            // Backfill accountId & real profile cleanly if /v1/me transiently failed during OAuth redirect
            val accountId = authManager.activeAccountId()
                ?.takeIf { it.isNotBlank() }
                ?: runCatching { authManager.refreshUserProfileIfMissing() }.getOrDefault("")

            val fetchedPlaylists = mutableListOf<SpotifyPlaylist>()
            var savedErrorNote: String? = null
            var lastFailedEndpoint: String? = null
            var lastFailedHttpCode: Int? = null
            if (includeLikedSongs) {
                val savedHeader = try {
                    executeWithRateLimitRetry {
                        webApi.getSavedTracksRaw(bearer, limit = 1, offset = 0)
                    }
                } catch (t: Throwable) {
                    savedErrorNote = friendlySpotifyThrowable("Liked Songs", t)
                    lastFailedEndpoint = "GET /v1/me/tracks"
                    null
                }
                if (savedHeader != null && !savedHeader.isSuccessful) {
                    val errDetail = SpotifyJsonParser.extractSpotifyErrorMessage(savedHeader)
                    lastFailedEndpoint = "GET /v1/me/tracks"
                    lastFailedHttpCode = savedHeader.code()
                    if (savedHeader.code() == 401) {
                        val msg = friendlySpotifyHttpError(401, "Liked Songs", errDetail)
                        validationEngine?.reportSyncOutcome(
                            succeeded = false,
                            playlistsCount = 0,
                            tracksCount = 0,
                            lastError = msg,
                            lastEndpoint = lastFailedEndpoint,
                            lastHttpCode = 401
                        )
                        throw IllegalStateException(msg)
                    }
                    savedErrorNote = friendlySpotifyHttpError(savedHeader.code(), "Liked Songs", errDetail)
                }
                val savedTotal = if (savedHeader?.isSuccessful == true) {
                    SpotifyJsonParser.parseTrackItemsPage(savedHeader.body()).total
                } else 0
                fetchedPlaylists.add(
                    SpotifyPlaylist(
                        spotifyId = LIKED_SONGS_PLAYLIST_ID,
                        name = "Liked Songs (Spotify)",
                        description = "Your saved Spotify tracks",
                        ownerName = "You",
                        isPrivate = true,
                        totalTracks = savedTotal,
                        selectedForImport = false
                    )
                )
            }

            val playlistMetaById = HashMap<String, SpotifyPlaylistDto>()
            var offset = 0
            var playlistsFetchError: String? = null
            while (true) {
                val pageResp = executeWithRateLimitRetry {
                    webApi.getUserPlaylistsRaw(bearer, limit = 50, offset = offset)
                }
                if (!pageResp.isSuccessful) {
                    val errDetail = SpotifyJsonParser.extractSpotifyErrorMessage(pageResp)
                    lastFailedEndpoint = "GET /v1/me/playlists"
                    lastFailedHttpCode = pageResp.code()
                    val msg = friendlySpotifyHttpError(pageResp.code(), "your playlists", errDetail)
                    if (fetchedPlaylists.size <= (if (includeLikedSongs) 1 else 0)) {
                        validationEngine?.reportSyncOutcome(
                            succeeded = false,
                            playlistsCount = 0,
                            tracksCount = 0,
                            lastError = msg,
                            lastEndpoint = lastFailedEndpoint,
                            lastHttpCode = pageResp.code()
                        )
                        throw IllegalStateException(msg)
                    }
                    playlistsFetchError = msg
                    break
                }
                val page = SpotifyJsonParser.parsePlaylistsPage(pageResp.body())
                for (dto in page.items) {
                    playlistMetaById[dto.id] = dto
                    fetchedPlaylists.add(
                        SpotifyPlaylist(
                            spotifyId = dto.id,
                            name = dto.name.ifBlank { "Untitled Playlist" },
                            description = dto.description.orEmpty(),
                            ownerName = dto.owner?.displayName ?: dto.owner?.id.orEmpty(),
                            isCollaborative = dto.collaborative,
                            isPrivate = dto.isPublic == false,
                            artworkUrl = dto.images.firstOrNull()?.url,
                            totalTracks = dto.resolvedTotalTracks(),
                            selectedForImport = false
                        )
                    )
                }
                val step = page.limit.takeIf { it > 0 } ?: page.items.size
                if (page.next == null || page.items.isEmpty() || step <= 0) break
                offset += step
            }

            // Persist all playlist headers immediately in ONE stable batch so the Library shows
            // every playlist right away (zero mid-import shuffling and no blank Library on long syncs).
            val dedupedPlaylists = fetchedPlaylists.distinctBy { it.spotifyId }
            val existingById = dedupedPlaylists.associate { it.spotifyId to spotifyDao.getPlaylist(it.spotifyId) }
            val syncStartMs = System.currentTimeMillis()
            val enriched = dedupedPlaylists.mapIndexed { idx, pl ->
                val existing = existingById[pl.spotifyId]
                pl.copy(
                    selectedForImport = false,
                    importedTracks = existing?.importedTracks ?: 0,
                    // Stable descending timestamps keep order steady while tracks hydrate
                    lastSyncedAtMs = syncStartMs - idx
                )
            }

            fun toPlaylistEntity(pl: SpotifyPlaylist, totalOverride: Int? = null, importedOverride: Int? = null): com.rexmusic.app.data.entity.SpotifyPlaylistEntity {
                val dto = playlistMetaById[pl.spotifyId]
                val ownerId = dto?.owner?.id.orEmpty()
                val isOwned = accountId.isNotBlank() && ownerId.equals(accountId, ignoreCase = true)
                val editable = pl.spotifyId != LIKED_SONGS_PLAYLIST_ID &&
                    SpotifySyncRepository.isPlaylistEditable(ownerId, accountId, pl.isCollaborative)
                return pl.copy(
                    totalTracks = totalOverride ?: pl.totalTracks,
                    importedTracks = importedOverride ?: pl.importedTracks,
                    selectedForImport = false
                ).toEntity().copy(
                    ownerId = ownerId,
                    isOwnedByUser = isOwned,
                    isEditable = editable,
                    snapshotId = dto?.snapshotId.orEmpty(),
                    isLocallyPinned = existingById[pl.spotifyId]?.isLocallyPinned ?: false,
                    sourceType = "SPOTIFY",
                    accountId = accountId
                )
            }

            val headerEntities = enriched.map { toPlaylistEntity(it) }
            spotifyDao.upsertPlaylistsAndPruneStaleForAccount(accountId, headerEntities)
            if (headerEntities.isNotEmpty()) {
                _syncEpoch.value += 1L
            }

            val localTracks = libraryRepository.allTracks.first()
            val totalPlaylistsCount = enriched.size
            val completedCounter = AtomicInteger(0)
            val fetchedTracksCounter = AtomicInteger(0)
            val matchedCounter = AtomicInteger(0)
            val readyCounter = AtomicInteger(0)
            val failedCounter = AtomicInteger(0)
            val lastErrorRef = java.util.concurrent.atomic.AtomicReference<String?>(playlistsFetchError ?: savedErrorNote)
            val semaphore = Semaphore(PARALLEL_PLAYLIST_CONCURRENCY)

            // Sync playlists with gentle bounded concurrency so we don't trigger Spotify 429 storms
            // while Home & Library collections are loading concurrently.
            coroutineScope {
                enriched.map { playlist ->
                    async {
                        semaphore.withPermit {
                            val fetchOutcome = try {
                                fetchPlaylistTracksInternal(
                                    bearer = bearer,
                                    playlistSpotifyId = playlist.spotifyId,
                                    expectedTotal = playlist.totalTracks,
                                    isPrivate = playlist.isPrivate
                                )
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                PlaylistFetchResult(
                                    tracks = emptyList(),
                                    errorNote = friendlySpotifyThrowable(playlist.name, t)
                                        .ifBlank { "Timed out while loading tracks" }
                                )
                            }
                            val tracks = fetchOutcome.tracks
                            if (fetchOutcome.errorNote != null && tracks.isEmpty()) {
                                failedCounter.incrementAndGet()
                                lastErrorRef.set("${playlist.name}: ${fetchOutcome.errorNote}")
                            } else {
                                var localMatchedInPl = 0
                                var readyInPl = 0
                                val evaluated = tracks.map { cand ->
                                    val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
                                    if (eval.status == MatchStatus.EXACT_LOCAL || eval.status == MatchStatus.FUZZY_LOCAL) {
                                        localMatchedInPl++
                                    } else {
                                        readyInPl++
                                    }
                                    cand.copy(
                                        matchedLocalTrackId = eval.matchedTrack?.id,
                                        matchStatus = eval.status,
                                        matchConfidence = eval.confidence,
                                        matchNotes = eval.notes,
                                        approvedForDownload = false
                                    )
                                }
                                matchedCounter.addAndGet(localMatchedInPl)
                                readyCounter.addAndGet(readyInPl)
                                fetchedTracksCounter.addAndGet(evaluated.size)
                                val plEntity = toPlaylistEntity(
                                    playlist,
                                    totalOverride = evaluated.size,
                                    importedOverride = localMatchedInPl
                                )
                                val candEntities = evaluated.map {
                                    it.toEntity().copy(sourceType = "SPOTIFY", accountId = accountId)
                                }
                                // Persist each playlist immediately so a partial error never wipes other playlists
                                spotifyDao.replaceCandidatesForPlaylistSnapshot(
                                    playlistId = playlist.spotifyId,
                                    accountId = accountId,
                                    playlistEntity = plEntity,
                                    candidates = candEntities
                                )
                                runCatching {
                                    syncLocalPlaylistOrdering(playlist.spotifyId, playlist.name, playlist.description)
                                }
                            }

                            val doneNow = completedCounter.incrementAndGet()
                            _importProgress.value = SpotifyImportProgress(
                                isImporting = true,
                                statusText = "Synced ${playlist.name} ($doneNow/$totalPlaylistsCount)",
                                completedPlaylists = doneNow,
                                totalPlaylists = totalPlaylistsCount,
                                totalTracksFetched = fetchedTracksCounter.get(),
                                matchedLocalCount = matchedCounter.get(),
                                readyToDownloadCount = readyCounter.get(),
                                failedCount = failedCounter.get(),
                                lastError = lastErrorRef.get()
                            )
                        }
                    }
                }.awaitAll()
            }

            val totalFetchedTracks = fetchedTracksCounter.get()
            val matchedCount = matchedCounter.get()
            val readyCount = readyCounter.get()
            val failedPlaylists = failedCounter.get()
            val lastPlaylistError = lastErrorRef.get()

            prefsRepo.updateSpotifySyncTimestamp(System.currentTimeMillis())
            _syncEpoch.value += 1L
            validationEngine?.reportSyncOutcome(
                succeeded = true,
                playlistsCount = enriched.count { it.spotifyId != LIKED_SONGS_PLAYLIST_ID },
                tracksCount = totalFetchedTracks,
                failedPlaylists = failedPlaylists,
                lastError = lastPlaylistError,
                lastEndpoint = lastFailedEndpoint,
                lastHttpCode = lastFailedHttpCode
            )
            _importProgress.value = SpotifyImportProgress(
                isImporting = false,
                statusText = if (failedPlaylists > 0 && totalFetchedTracks == 0) {
                    "Couldn’t load tracks from Spotify right now"
                } else {
                    "Imported $totalFetchedTracks tracks across ${enriched.size} playlists"
                },
                completedPlaylists = enriched.size,
                totalPlaylists = enriched.size,
                totalTracksFetched = totalFetchedTracks,
                matchedLocalCount = matchedCount,
                readyToDownloadCount = readyCount,
                failedCount = failedPlaylists,
                lastError = lastPlaylistError
            )
            Result.success(totalFetchedTracks)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            _importProgress.value = _importProgress.value.copy(isImporting = false)
            throw ce
        } catch (t: Throwable) {
            val friendly = if (t is IllegalStateException && !t.message.isNullOrBlank()) {
                t.message.orEmpty()
            } else {
                friendlySpotifyThrowable("your Spotify library", t)
            }
            validationEngine?.reportSyncOutcome(
                succeeded = false,
                playlistsCount = 0,
                tracksCount = 0,
                lastError = friendly
            )
            _importProgress.value = _importProgress.value.copy(
                isImporting = false,
                lastError = friendly
            )
            Result.failure(IllegalStateException(friendly, t))
        } finally {
            syncMutex.unlock()
        }
    }

    /**
     * Resolves any Spotify share link completely independently without requiring a Spotify Developer Key
     * or user OAuth sign-in. Supports open.spotify.com links, spotify: URIs, and spotify.link short URLs.
     */
    suspend fun resolveShareLinkAnyMethod(
        rawUrl: String,
        includeLocalMatching: Boolean = true
    ): Result<ResolvedSpotifyCollection> = withContext(Dispatchers.IO) {
        val unwrapped = unwrapShortShareLink(rawUrl)
        val parsed = parseSpotifyShareUrl(unwrapped)
            ?: return@withContext Result.failure(IllegalArgumentException("Enter a valid Spotify track, album, or playlist link."))
        return@withContext resolveShareLinkPublicEmbed(parsed, includeLocalMatching = includeLocalMatching)
    }

    suspend fun unwrapShortShareLink(rawUrl: String): String = withContext(Dispatchers.IO) {
        val cleaned = rawUrl.trim()
        if (parseSpotifyShareUrl(cleaned) != null) return@withContext cleaned
        val lower = cleaned.lowercase()
        if ("spotify.link/" !in lower && "spoti.fi/" !in lower && "spotify.app.link/" !in lower) {
            return@withContext cleaned
        }
        return@withContext runCatching {
            val req = Request.Builder()
                .url(cleaned)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
                )
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        }.getOrDefault(cleaned)
    }

    suspend fun resolveShareLinkPublicEmbed(
        parsed: ParsedSpotifyLink,
        includeLocalMatching: Boolean = true
    ): Result<ResolvedSpotifyCollection> =
        withContext(Dispatchers.IO) {
            val embedKind = when (parsed.type) {
                SpotifyLinkType.TRACK -> "track"
                SpotifyLinkType.ALBUM -> "album"
                SpotifyLinkType.PLAYLIST -> "playlist"
            }
            val url = "https://open.spotify.com/embed/$embedKind/${parsed.id}"
            val req = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
                )
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            val embedClient = okHttpClient.newBuilder()
                .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            return@withContext runCatching {
                embedClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("Spotify metadata unavailable (HTTP ${resp.code})")
                    }
                    val html = resp.body.string()
                    val match = NEXT_DATA_REGEX.find(html)
                        ?: error("Could not locate track metadata in Spotify page")
                    val root = json.parseToJsonElement(match.groupValues[1]).jsonObject
                    val entity = root["props"]?.jsonObject
                        ?.get("pageProps")?.jsonObject
                        ?.get("state")?.jsonObject
                        ?.get("data")?.jsonObject
                        ?.get("entity")?.jsonObject
                        ?: error("Unexpected Spotify metadata structure")

                    val collectionName = entity["name"]?.jsonPrimitive?.contentOrNull
                        ?: entity["title"]?.jsonPrimitive?.contentOrNull
                        ?: "Spotify Collection"
                    val collectionCover = extractEmbedImageUrl(entity)
                    val collectionId = when (parsed.type) {
                        SpotifyLinkType.ALBUM -> "album_${parsed.id}"
                        SpotifyLinkType.PLAYLIST -> parsed.id
                        SpotifyLinkType.TRACK -> "link_track_${parsed.id}"
                    }

                    val localTracks = if (includeLocalMatching) {
                        libraryRepository.allTracks.first()
                    } else {
                        emptyList()
                    }
                    val rawTrackList: List<JsonObject> = entity["trackList"]?.jsonArray
                        ?.mapNotNull { it as? JsonObject }
                        ?: if (parsed.type == SpotifyLinkType.TRACK) listOf(entity) else emptyList()

                    val albumTitle = if (parsed.type == SpotifyLinkType.ALBUM) normalizeMetaText(collectionName) else ""
                    val collectionMainArtist = if (parsed.type == SpotifyLinkType.ALBUM) {
                        val headerArtists = entity["artists"]?.jsonArray
                            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                            ?.map { normalizeMetaText(it) }
                            ?.filter { it.isNotBlank() }
                            ?.joinToString(", ")
                            ?.ifBlank { null }
                            ?: normalizeArtistSubtitle(entity["subtitle"]?.jsonPrimitive?.contentOrNull)
                        headerArtists?.let { LibraryMetadataEngine.extractPrimaryArtist(it) }.orEmpty()
                    } else ""
                    val candidates = rawTrackList.mapIndexedNotNull { idx, obj ->
                        val title = normalizeMetaText(
                            obj["title"]?.jsonPrimitive?.contentOrNull
                                ?: obj["name"]?.jsonPrimitive?.contentOrNull
                        )
                        if (title.isBlank()) return@mapIndexedNotNull null
                        val artistsArray = obj["artists"]?.jsonArray
                            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                            ?.map { normalizeMetaText(it) }
                            ?.filter { it.isNotBlank() }
                            ?.joinToString(", ")
                            ?.ifBlank { null }
                        val subtitleArtist = normalizeArtistSubtitle(obj["subtitle"]?.jsonPrimitive?.contentOrNull)
                        val artist = artistsArray ?: subtitleArtist ?: "Unknown Artist"
                        val uri = obj["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val trackId = uri.removePrefix("spotify:track:").takeIf { it.isNotBlank() && it != uri }
                            ?: obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                            ?: "${collectionId}_$idx"
                        val duration = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                        val rawItemAlbum = (obj["album"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                            ?.let(::normalizeMetaText)
                            ?.takeIf { it.isNotBlank() }
                            ?: albumTitle
                        val embedTrackNum = obj["trackNumber"]?.jsonPrimitive?.intOrNull
                            ?: if (parsed.type == SpotifyLinkType.ALBUM) idx + 1 else 0
                        val embedDiscNum = obj["discNumber"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: 1
                        val itunesExtra = if ((rawItemAlbum.isBlank() || embedTrackNum <= 0) &&
                            parsed.type == SpotifyLinkType.TRACK && artist != "Unknown Artist"
                        ) {
                            enrichTrackMetadataViaItunes(title, artist)
                        } else null
                        val resolvedAlbum = rawItemAlbum.ifBlank { itunesExtra?.album.orEmpty() }
                        val resolvedAlbumArtist = collectionMainArtist.ifBlank {
                            itunesExtra?.albumArtist.orEmpty().ifBlank {
                                LibraryMetadataEngine.extractPrimaryArtist(artist)
                            }
                        }
                        val cand = SpotifyTrackCandidate(
                            spotifyTrackId = trackId,
                            playlistSpotifyId = collectionId,
                            positionInPlaylist = idx,
                            title = title,
                            artist = artist,
                            album = resolvedAlbum,
                            albumArtist = resolvedAlbumArtist,
                            trackNumber = if (embedTrackNum > 0) embedTrackNum else (itunesExtra?.trackNumber ?: 0),
                            discNumber = if (embedDiscNum > 1) embedDiscNum else (itunesExtra?.discNumber ?: 1),
                            releaseYear = itunesExtra?.releaseYear ?: 0,
                            genre = itunesExtra?.genre.orEmpty(),
                            durationMs = duration,
                            artworkUrl = extractEmbedImageUrl(obj)
                                ?: trackArtworkCache[trackId]
                                ?: if (parsed.type == SpotifyLinkType.PLAYLIST) null else (collectionCover ?: itunesExtra?.artworkUrl)
                        )
                        if (includeLocalMatching) {
                            val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
                            cand.copy(
                                matchedLocalTrackId = eval.matchedTrack?.id,
                                matchStatus = eval.status,
                                matchConfidence = eval.confidence,
                                matchNotes = eval.notes,
                                approvedForDownload = eval.matchedTrack == null
                            )
                        } else {
                            cand
                        }
                    }
                    if (candidates.isEmpty()) error("No tracks found in Spotify link")
                    ResolvedSpotifyCollection(
                        collectionId = collectionId,
                        collectionName = collectionName,
                        tracks = candidates,
                        artworkUrl = collectionCover ?: candidates.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                        isPlaylist = parsed.type == SpotifyLinkType.PLAYLIST
                    )
                }
            }
        }

    private fun extractEmbedImageUrl(entity: JsonObject): String? {
        fun bestImageFromSources(node: JsonElement?): String? {
            val arr = (node as? JsonObject)?.get("sources") as? JsonArray
                ?: node as? JsonArray
                ?: return null
            val best = arr.mapNotNull { it as? JsonObject }
                .maxByOrNull { obj ->
                    obj["maxWidth"]?.jsonPrimitive?.longOrNull
                        ?: obj["width"]?.jsonPrimitive?.longOrNull
                        ?: 0L
                }
            return best?.get("url")?.jsonPrimitive?.contentOrNull
        }
        return bestImageFromSources(entity["coverArt"])
            ?: bestImageFromSources((entity["visualIdentity"] as? JsonObject)?.get("image"))
    }

    private fun normalizeMetaText(raw: String?): String =
        raw.orEmpty()
            .replace('\u00A0', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun normalizeArtistSubtitle(raw: String?): String? {
        val cleaned = raw.orEmpty()
            .replace('\u00A0', ' ')
            .replace('\r', ' ')
            .replace('\n', ',')
            .replace("•", ",")
            .replace(" · ", ", ")
            .split(',')
            .map { normalizeMetaText(it) }
            .filter { it.isNotBlank() && it != "E" && !it.equals("Explicit", ignoreCase = true) }
            .distinct()
            .joinToString(", ")
        return cleaned.ifBlank { null }
    }

    fun enrichTrackMetadataViaItunes(title: String, artist: String): EnrichedRemoteTrackMetadata? {
        val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(artist)
        val encoded = runCatching {
            java.net.URLEncoder.encode("$primaryArtist $title", "UTF-8")
        }.getOrNull() ?: return null
        return runCatching {
            val fastClient = okHttpClient.newBuilder()
                .callTimeout(2200, java.util.concurrent.TimeUnit.MILLISECONDS)
                .build()
            val req = Request.Builder()
                .url("https://itunes.apple.com/search?term=$encoded&entity=song&limit=4")
                .build()
            fastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body.string().trimStart()
                if (!body.startsWith("{")) return@use null
                val root = json.parseToJsonElement(body) as? JsonObject ?: return@use null
                val results = root["results"] as? JsonArray ?: return@use null
                val normTitle = title.lowercase().replace(Regex("[^a-z0-9]"), "")
                val matched = results.mapNotNull { it as? JsonObject }.firstOrNull { item ->
                    val tName = item["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        .lowercase().replace(Regex("[^a-z0-9]"), "")
                    tName == normTitle || normTitle in tName || tName in normTitle
                } ?: results.firstOrNull() as? JsonObject ?: return@use null

                val albumName = normalizeMetaText(matched["collectionName"]?.jsonPrimitive?.contentOrNull)
                val albumArtistRaw = normalizeMetaText(
                    matched["collectionArtistName"]?.jsonPrimitive?.contentOrNull
                        ?: matched["artistName"]?.jsonPrimitive?.contentOrNull
                )
                val albumArtist = LibraryMetadataEngine.extractPrimaryArtist(albumArtistRaw.ifBlank { primaryArtist })
                val trk = matched["trackNumber"]?.jsonPrimitive?.intOrNull ?: 0
                val dsc = matched["discNumber"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: 1
                val yr = matched["releaseDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull() ?: 0
                val genre = normalizeMetaText(matched["primaryGenreName"]?.jsonPrimitive?.contentOrNull)
                val art = matched["artworkUrl100"]?.jsonPrimitive?.contentOrNull
                    ?.replace("100x100bb", "600x600bb")
                EnrichedRemoteTrackMetadata(
                    album = albumName,
                    albumArtist = albumArtist,
                    trackNumber = trk,
                    discNumber = dsc,
                    releaseYear = yr,
                    genre = genre,
                    artworkUrl = art
                )
            }
        }.getOrNull()
    }

    /**
     * Resolves an open.spotify.com or spotify: share link (Track / Album / Playlist) using
     * the authenticated user's Spotify OAuth PKCE token.
     */
    suspend fun resolveShareLinkWithUserToken(
        rawUrl: String,
        includeLocalMatching: Boolean = true
    ): Result<ResolvedSpotifyCollection> = withContext(Dispatchers.IO) {
        val parsed = parseSpotifyShareUrl(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Enter a valid Spotify track, album, or playlist link."))
        val token = authManager.getValidAccessToken().getOrElse {
            return@withContext Result.failure(it)
        }
        val bearer = "Bearer $token"

        return@withContext try {
            val localTracks = if (includeLocalMatching) {
                libraryRepository.allTracks.first()
            } else {
                emptyList()
            }
            when (parsed.type) {
                SpotifyLinkType.TRACK -> {
                    val resp = executeWithRateLimitRetry { webApi.getTrack(bearer, parsed.id) }
                    val dto = resp.body()
                    if (!resp.isSuccessful || dto == null) {
                        return@withContext Result.failure(IllegalStateException("Spotify track lookup failed (${resp.code()})"))
                    }
                    val cand = dtoToCandidate(dto, "link_track_${parsed.id}", 0)
                    val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
                    val enriched = cand.copy(
                        matchedLocalTrackId = eval.matchedTrack?.id,
                        matchStatus = eval.status,
                        matchConfidence = eval.confidence,
                        matchNotes = eval.notes,
                        approvedForDownload = eval.matchedTrack == null
                    )
                    Result.success(
                        ResolvedSpotifyCollection(
                            collectionId = "link_track_${parsed.id}",
                            collectionName = dto.name,
                            tracks = listOf(enriched),
                            artworkUrl = dto.album?.images?.firstOrNull()?.url,
                            isPlaylist = false
                        )
                    )
                }

                SpotifyLinkType.ALBUM -> {
                    val albumResp = executeWithRateLimitRetry { webApi.getAlbum(bearer, parsed.id) }
                    val albumDto = albumResp.body()
                    if (!albumResp.isSuccessful || albumDto == null) {
                        return@withContext Result.failure(IllegalStateException("Spotify album lookup failed (${albumResp.code()})"))
                    }
                    val albumArt = albumDto.images.firstOrNull()?.url
                    val albumMainArtist = albumDto.artists.firstOrNull()?.name
                        ?.let { LibraryMetadataEngine.extractPrimaryArtist(it) }.orEmpty()
                    val albumYear = albumDto.releaseDate?.take(4)?.toIntOrNull() ?: 0
                    val albumGenre = albumDto.genres.firstOrNull().orEmpty()
                    val tracks = mutableListOf<SpotifyTrackCandidate>()
                    var offset = 0
                    var pos = 0
                    while (true) {
                        val pageResp = executeWithRateLimitRetry {
                            webApi.getAlbumTracks(bearer, parsed.id, limit = 50, offset = offset)
                        }
                        if (!pageResp.isSuccessful) break
                        val body = pageResp.body() ?: break
                        for (t in body.items) {
                            if (t.name.isBlank()) continue
                            val withAlbum = t.copy(
                                album = t.album ?: SpotifyAlbumDto(
                                    id = albumDto.id,
                                    name = albumDto.name,
                                    images = albumDto.images,
                                    artists = albumDto.artists,
                                    releaseDate = albumDto.releaseDate
                                )
                            )
                            val cand = dtoToCandidate(withAlbum, "album_${parsed.id}", pos++).copy(
                                albumArtist = albumMainArtist.ifBlank { LibraryMetadataEngine.extractPrimaryArtist(t.artists.firstOrNull()?.name.orEmpty()) },
                                releaseYear = albumYear,
                                genre = albumGenre,
                                artworkUrl = albumArt ?: withAlbum.album?.images?.firstOrNull()?.url
                            )
                            val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
                            tracks.add(
                                cand.copy(
                                    matchedLocalTrackId = eval.matchedTrack?.id,
                                    matchStatus = eval.status,
                                    matchConfidence = eval.confidence,
                                    matchNotes = eval.notes,
                                    approvedForDownload = eval.matchedTrack == null
                                )
                            )
                        }
                        if (body.next == null || body.items.isEmpty()) break
                        offset += body.limit
                    }
                    Result.success(
                        ResolvedSpotifyCollection(
                            collectionId = "album_${parsed.id}",
                            collectionName = albumDto.name,
                            tracks = tracks,
                            artworkUrl = albumArt,
                            isPlaylist = false
                        )
                    )
                }

                SpotifyLinkType.PLAYLIST -> {
                    val fastMode = !includeLocalMatching
                    val plResp = executeWithRateLimitRetry(fastFailOnRateLimit = fastMode) {
                        webApi.getPlaylistDetails(bearer, parsed.id)
                    }
                    val plDto = plResp.body()
                    val plName = plDto?.name?.takeIf { it.isNotBlank() } ?: "Spotify Playlist"
                    val expected = plDto?.items?.total ?: plDto?.tracks?.total ?: 0
                    val plCover = plDto?.images?.firstOrNull()?.url
                    val plDesc = plDto?.description.orEmpty()
                    val outcome = fetchPlaylistTracksInternal(
                        bearer = bearer,
                        playlistSpotifyId = parsed.id,
                        expectedTotal = expected,
                        isPrivate = plDto?.isPublic == false,
                        includeLocalMatching = includeLocalMatching,
                        fastFailOnRateLimit = fastMode
                    )
                    if (outcome.tracks.isEmpty() && outcome.errorNote != null) {
                        return@withContext Result.failure(IllegalStateException(outcome.errorNote))
                    }
                    val evaluated = if (includeLocalMatching) {
                        outcome.tracks.map { cand ->
                            val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
                            cand.copy(
                                matchedLocalTrackId = eval.matchedTrack?.id,
                                matchStatus = eval.status,
                                matchConfidence = eval.confidence,
                                matchNotes = eval.notes,
                                approvedForDownload = eval.matchedTrack == null
                            )
                        }
                    } else {
                        outcome.tracks
                    }
                    Result.success(
                        ResolvedSpotifyCollection(
                            collectionId = parsed.id,
                            collectionName = plName,
                            tracks = evaluated,
                            artworkUrl = plCover ?: evaluated.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                            description = plDesc,
                            isPlaylist = true
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rematchAgainstLocalLibrary() = withContext(Dispatchers.IO) {
        val localTracks = libraryRepository.allTracks.first()
        val playlistsList = spotifyDao.observePlaylists().first()
        for (pl in playlistsList) {
            val candidates = spotifyDao.getCandidatesForPlaylistSnapshot(pl.spotifyId)
            for (cand in candidates) {
                val domain = cand.toDomain()
                val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(domain, localTracks)
                if (eval.matchedTrack != null) {
                    spotifyDao.updateMatchResult(
                        candidateId = cand.id,
                        trackId = eval.matchedTrack.id,
                        status = eval.status.name,
                        confidence = eval.confidence,
                        notes = eval.notes
                    )
                }
            }
            syncLocalPlaylistOrdering(pl.spotifyId, pl.name, pl.description)
        }
    }

    suspend fun syncLocalPlaylistOrdering(
        spotifyPlaylistId: String,
        playlistName: String,
        description: String = "",
        artworkUrl: String? = null,
        createIfEmpty: Boolean = false
    ) {
        if (spotifyPlaylistId == LIKED_SONGS_PLAYLIST_ID) {
            // Liked Songs download into the root folder & merge into native Liked Songs;
            // never duplicate them into a custom "Liked Songs (Spotify)" playlist.
            playlistDao.getBySpotifyId(spotifyPlaylistId)?.let { playlistDao.deletePlaylist(it.id) }
            return
        }

        val candidates = spotifyDao.getCandidatesForPlaylistSnapshot(spotifyPlaylistId)
        val matchedTrackIds = candidates
            .sortedBy { it.positionInPlaylist }
            .mapNotNull { it.matchedLocalTrackId }
            .distinct()
        if (matchedTrackIds.isEmpty() && !createIfEmpty) return

        val existingLocal = playlistDao.getBySpotifyId(spotifyPlaylistId)
        val resolvedArt = artworkUrl?.takeIf { it.isNotBlank() }
            ?: spotifyDao.getPlaylist(spotifyPlaylistId)?.artworkUrl?.takeIf { it.isNotBlank() }
            ?: existingLocal?.artworkUri
        val localPlaylistId = existingLocal?.id ?: libraryRepository.createPlaylist(
            name = playlistName,
            description = description,
            spotifyId = spotifyPlaylistId,
            artworkUri = resolvedArt
        )
        if (!resolvedArt.isNullOrBlank() && existingLocal != null && existingLocal.artworkUri.isNullOrBlank()) {
            playlistDao.updatePlaylistArtwork(localPlaylistId, resolvedArt)
        }
        if (matchedTrackIds.isNotEmpty()) {
            libraryRepository.replacePlaylistTracks(localPlaylistId, matchedTrackIds)
        }
    }

    suspend fun setPlaylistSelected(spotifyId: String, selected: Boolean) {
        spotifyDao.setPlaylistSelected(spotifyId, selected)
    }

    suspend fun setAllPlaylistsSelected(selected: Boolean) = withContext(Dispatchers.IO) {
        spotifyDao.setAllPlaylistsSelected(selected)
    }

    suspend fun setCandidateApproved(candidateId: Long, approved: Boolean) {
        spotifyDao.setCandidateApproved(candidateId, approved)
    }

    suspend fun setCandidatesApproved(candidateIds: List<Long>, approved: Boolean) = withContext(Dispatchers.IO) {
        spotifyDao.setCandidatesApprovedBatch(candidateIds, approved)
    }

    suspend fun setAllUnmatchedCandidatesApproved(approved: Boolean) = withContext(Dispatchers.IO) {
        spotifyDao.setAllUnmatchedCandidatesApproved(approved)
    }

    suspend fun setUnmatchedCandidatesApprovedForPlaylists(playlistIds: List<String>, approved: Boolean) =
        withContext(Dispatchers.IO) {
            spotifyDao.setUnmatchedCandidatesApprovedForPlaylists(playlistIds, approved)
        }

    private data class PlaylistFetchResult(
        val tracks: List<SpotifyTrackCandidate>,
        val errorNote: String? = null
    )

    private suspend fun fetchPlaylistTracksInternal(
        bearer: String,
        playlistSpotifyId: String,
        expectedTotal: Int = 0,
        isPrivate: Boolean = false,
        includeLocalMatching: Boolean = true,
        fastFailOnRateLimit: Boolean = false
    ): PlaylistFetchResult {
        if (playlistSpotifyId == LIKED_SONGS_PLAYLIST_ID) {
            val list = mutableListOf<SpotifyTrackCandidate>()
            val seenIds = HashSet<String>()
            var offset = 0
            var position = 0
            while (true) {
                val resp = executeWithRateLimitRetry(fastFailOnRateLimit = fastFailOnRateLimit) {
                    webApi.getSavedTracksRaw(bearer, limit = 50, offset = offset)
                }
                if (!resp.isSuccessful) {
                    val errDetail = SpotifyJsonParser.extractSpotifyErrorMessage(resp)
                    return PlaylistFetchResult(
                        list,
                        if (list.isEmpty()) friendlySpotifyHttpError(resp.code(), "Liked Songs", errDetail) else null
                    )
                }
                val page = SpotifyJsonParser.parseTrackItemsPage(resp.body())
                for (t in page.items) {
                    if (t.isLocal || t.name.isBlank()) continue
                    val tid = t.id?.takeIf { it.isNotBlank() } ?: continue
                    if (!seenIds.add(tid)) continue
                    list.add(dtoToCandidate(t, playlistSpotifyId, position++))
                }
                val step = page.limit.takeIf { it > 0 } ?: page.items.size
                if (page.next == null || page.items.isEmpty() || step <= 0) break
                offset += step
            }
            return PlaylistFetchResult(list)
        }

        // Spotify Web API 2026+ uses /v1/playlists/{id}/items with item payloads, while legacy uses /tracks.
        val itemsAttempt = fetchPagedPlaylistEndpoint(bearer, playlistSpotifyId, useItemsEndpoint = true, fastFailOnRateLimit = fastFailOnRateLimit)
        if (itemsAttempt.tracks.isNotEmpty()) {
            return itemsAttempt
        }

        val tracksAttempt = fetchPagedPlaylistEndpoint(bearer, playlistSpotifyId, useItemsEndpoint = false, fastFailOnRateLimit = fastFailOnRateLimit)
        if (tracksAttempt.tracks.isNotEmpty()) {
            return tracksAttempt
        }

        // Fallback to public embed metadata if OAuth Web API playlist endpoints returned empty or restricted
        if (!isPrivate) {
            val embedFallback = resolveShareLinkPublicEmbed(
                ParsedSpotifyLink(
                    type = SpotifyLinkType.PLAYLIST,
                    id = playlistSpotifyId,
                    canonicalUrl = "https://open.spotify.com/playlist/$playlistSpotifyId"
                ),
                includeLocalMatching = includeLocalMatching
            ).getOrNull()
            if (embedFallback != null && embedFallback.tracks.isNotEmpty()) {
                return PlaylistFetchResult(embedFallback.tracks)
            }
        }
        return if (itemsAttempt.errorNote != null) itemsAttempt else tracksAttempt
    }

    private suspend fun fetchPagedPlaylistEndpoint(
        bearer: String,
        playlistSpotifyId: String,
        useItemsEndpoint: Boolean,
        fastFailOnRateLimit: Boolean = false
    ): PlaylistFetchResult {
        val list = mutableListOf<SpotifyTrackCandidate>()
        var offset = 0
        var position = 0
        var errorNote: String? = null

        while (true) {
            val resp = executeWithRateLimitRetry(fastFailOnRateLimit = fastFailOnRateLimit) {
                if (useItemsEndpoint) {
                    webApi.getPlaylistItemsRaw(bearer, playlistSpotifyId, limit = 50, offset = offset)
                } else {
                    webApi.getPlaylistTracksRaw(bearer, playlistSpotifyId, limit = 50, offset = offset)
                }
            }
            if (!resp.isSuccessful) {
                val errDetail = SpotifyJsonParser.extractSpotifyErrorMessage(resp)
                errorNote = friendlySpotifyHttpError(
                    resp.code(),
                    "playlist tracks (${if (useItemsEndpoint) "/items" else "/tracks"})",
                    errDetail
                )
                break
            }
            val page = SpotifyJsonParser.parseTrackItemsPage(resp.body())
            for (t in page.items) {
                if (t.isLocal || t.name.isBlank()) continue
                list.add(dtoToCandidate(t, playlistSpotifyId, position++))
            }
            val step = page.limit.takeIf { it > 0 } ?: page.items.size
            if (page.next == null || page.items.isEmpty() || step <= 0) break
            offset += step
        }
        return PlaylistFetchResult(list, errorNote)
    }

    private fun dtoToCandidate(
        t: SpotifyTrackDto,
        playlistSpotifyId: String,
        position: Int
    ): SpotifyTrackCandidate {
        val joinedArtists = t.artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" }
        val albumArtistRaw = t.album?.artists?.firstOrNull()?.name
            ?.takeIf { it.isNotBlank() }
            ?: LibraryMetadataEngine.extractPrimaryArtist(joinedArtists)
        val releaseYr = t.album?.releaseDate?.take(4)?.toIntOrNull() ?: 0
        return SpotifyTrackCandidate(
            spotifyTrackId = t.id ?: "${playlistSpotifyId}_$position",
            playlistSpotifyId = playlistSpotifyId,
            positionInPlaylist = position,
            title = t.name,
            artist = joinedArtists,
            album = t.album?.name.orEmpty(),
            albumArtist = albumArtistRaw,
            trackNumber = if (t.trackNumber > 0) t.trackNumber else 0,
            discNumber = if (t.discNumber > 0) t.discNumber else 1,
            releaseYear = releaseYr,
            durationMs = t.durationMs,
            artworkUrl = t.album?.images?.firstOrNull()?.url,
            isrc = t.externalIds?.isrc
        )
    }

    private fun friendlySpotifyHttpError(code: Int, context: String, spotifyErrorMessage: String? = null): String =
        com.rexmusic.app.core.error.RexErrorTranslator.translateSpotifySyncError(
            endpointLabel = context,
            httpCode = code,
            spotifyErrorMessage = spotifyErrorMessage
        ).message

    private fun friendlySpotifyThrowable(action: String, t: Throwable): String =
        com.rexmusic.app.core.error.RexErrorTranslator.translateSpotifySyncError(
            endpointLabel = action,
            throwable = t
        ).message

    private suspend fun <T> executeWithRateLimitRetry(
        fastFailOnRateLimit: Boolean = false,
        call: suspend () -> Response<T>
    ): Response<T> {
        var attempt = 0
        while (true) {
            val resp = call()
            if (resp.code() == 429 && attempt < (if (fastFailOnRateLimit) 0 else 2)) {
                val retryAfterSec = resp.headers()["Retry-After"]?.toLongOrNull() ?: (2L shl attempt)
                // Cap wait so a long Retry-After window never freezes library sync for minutes
                delay(retryAfterSec.coerceIn(1L, 5L) * 1000L)
                attempt++
                continue
            }
            return resp
        }
    }

    companion object {
        const val LIKED_SONGS_PLAYLIST_ID = "__liked_songs__"
        private const val PARALLEL_PLAYLIST_CONCURRENCY = 5

        private val NEXT_DATA_REGEX = Regex(
            """<script\s+id="__NEXT_DATA__"[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )

        private val SPOTIFY_URL_REGEX = Regex(
            """(?:https?://open\.spotify\.com/(?:intl-[a-z-]+/)?|spotify:)(track|album|playlist)[/:]([A-Za-z0-9]{10,})""",
            RegexOption.IGNORE_CASE
        )

        fun parseSpotifyShareUrl(raw: String): ParsedSpotifyLink? {
            val match = SPOTIFY_URL_REGEX.find(raw.trim()) ?: return null
            val kind = match.groupValues[1].lowercase()
            val id = match.groupValues[2]
            val type = when (kind) {
                "track" -> SpotifyLinkType.TRACK
                "album" -> SpotifyLinkType.ALBUM
                "playlist" -> SpotifyLinkType.PLAYLIST
                else -> return null
            }
            return ParsedSpotifyLink(
                type = type,
                id = id,
                canonicalUrl = "https://open.spotify.com/$kind/$id"
            )
        }
    }
}
