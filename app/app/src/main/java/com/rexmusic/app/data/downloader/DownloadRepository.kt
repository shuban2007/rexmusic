package com.rexmusic.app.data.downloader

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.DownloadJobDao
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.entity.DownloadJobEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.entity.toEntity
import com.rexmusic.app.data.lyrics.LyricsRepository
import com.rexmusic.app.data.media.DeezerApiEngine
import com.rexmusic.app.data.media.DeezerTrackSearchHit
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloadJob
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.DownloaderHealthStatus
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.SpotifyPlaylist
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import com.yausername.youtubedl_android.YoutubeDL
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class BatchEnqueueReport(
    val queuedCount: Int,
    val pausedCount: Int,
    val skippedDuplicateCount: Int,
    val alreadyInLibraryCount: Int,
    val collectionTitle: String? = null
)

@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadJobDao,
    private val spotifyDao: SpotifyImportDao,
    private val youtubeDao: YouTubeImportDao,
    private val libraryRepository: LibraryRepository,
    private val spotifyImportRepository: SpotifyImportRepository,
    private val youtubeRepo: YouTubeMusicRepository,
    private val lyricsRepository: LyricsRepository,
    private val prefsRepo: UserPreferencesRepository,
    private val onDeviceAcquirer: OnDeviceAudioAcquirer
) {
    @Volatile
    private var deezerApiEngine: DeezerApiEngine? = null

    @Volatile
    private var unifiedLinkResolver: UnifiedLinkResolver? = null

    @Volatile
    private var storageSpaceChecker: com.rexmusic.app.core.storage.StorageSpaceChecker? = null

    @Inject
    fun attachDeezerApiEngine(engine: DeezerApiEngine) {
        deezerApiEngine = engine
    }

    @Inject
    fun attachUnifiedLinkResolver(resolver: UnifiedLinkResolver) {
        unifiedLinkResolver = resolver
    }

    @Inject
    fun attachStorageSpaceChecker(checker: com.rexmusic.app.core.storage.StorageSpaceChecker) {
        storageSpaceChecker = checker
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueMutex = Mutex()
    private val pausedOrCancelledIds = ConcurrentHashMap.newKeySet<String>()

    private val _healthStatus = MutableStateFlow(DownloaderHealthStatus())
    val healthStatus: StateFlow<DownloaderHealthStatus> = _healthStatus.asStateFlow()

    val jobs: Flow<List<DownloadJob>> = downloadDao.observeAllJobs()
        .map { list -> list.map { it.toDomain() } }

    private var activeQueueJob: Job? = null

    @Volatile
    private var pauseAllBarrier: Boolean = false

    internal val initialRecoveryJob: Job = scope.launch {
        recoverInterruptedJobsOnLaunch()
        refreshDeviceNetworkStatus()
    }

    private suspend fun recoverInterruptedJobsOnLaunch() {
        val stale = downloadDao.observeAllJobs().first().filter { entity ->
            entity.status in ACTIVE_STATUS_NAMES
        }
        val now = System.currentTimeMillis()
        for (entity in stale) {
            if (entity.status != DownloadJobStatus.QUEUED.name) {
                downloadDao.upsertJob(
                    entity.copy(
                        status = DownloadJobStatus.PAUSED.name,
                        message = "Paused on close • Tap Resume to continue",
                        errorMessage = null,
                        updatedAtMs = now
                    )
                )
            }
        }
    }

    fun isNetworkConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun refreshDeviceNetworkStatus(): DownloaderHealthStatus {
        val online = isNetworkConnected()
        val activeCount = downloadDao.observeAllJobs().first().count {
            it.status in RUNNING_STATUS_NAMES
        }
        val queuedCount = downloadDao.observeAllJobs().first().count {
            it.status == DownloadJobStatus.QUEUED.name
        }
        val status = DownloaderHealthStatus(
            reachable = online,
            spotdlVersion = "On-Device Audio Engine",
            ffmpegAvailable = true,
            denoAvailable = true,
            activeJobs = activeCount,
            queuedJobs = queuedCount,
            error = if (online) null else "Offline — downloads will start once connected"
        )
        _healthStatus.value = status
        return status
    }

    suspend fun checkHealth(): DownloaderHealthStatus = refreshDeviceNetworkStatus()

    suspend fun enqueueTrackDownload(
        title: String,
        artist: String,
        album: String = "",
        artworkUrl: String? = null,
        spotifyTrackId: String? = null,
        playlistSpotifyId: String? = null,
        spotifyUrl: String? = null
    ): Result<DownloadJob> = withContext(Dispatchers.IO) {
        var cleanTitle = title.trim()
        var cleanArtist = artist.trim().ifBlank { "Unknown Artist" }
        var cleanAlbum = album.trim()
        var resolvedArtwork = artworkUrl
        if (cleanTitle.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a track title."))
        }

        // Enrich optional artist/album/artwork using cached fuzzy Deezer search when missing or querying by song name alone
        val online = isNetworkConnected()
        val deezerEngine = deezerApiEngine
        if (online && deezerEngine != null && (artist.trim().isBlank() || resolvedArtwork.isNullOrBlank())) {
            runCatching {
                deezerEngine.searchTracksFuzzy(
                    rawTitle = cleanTitle,
                    rawArtist = artist.trim(),
                    rawAlbum = cleanAlbum,
                    limit = 8
                ).hits.firstOrNull { it.matchConfidence >= 0.58f }
            }.getOrNull()?.let { bestHit ->
                if (cleanArtist == "Unknown Artist" || artist.trim().isBlank()) {
                    cleanArtist = bestHit.artist
                }
                if (cleanTitle.length <= bestHit.title.length + 12) {
                    cleanTitle = bestHit.title
                }
                if (cleanAlbum.isBlank()) {
                    cleanAlbum = bestHit.album
                }
                if (resolvedArtwork.isNullOrBlank()) {
                    resolvedArtwork = bestHit.artworkUrl
                }
            }
        }

        val candidate = SpotifyTrackCandidate(
            spotifyTrackId = spotifyTrackId ?: "manual_${UUID.randomUUID()}",
            playlistSpotifyId = playlistSpotifyId.orEmpty(),
            positionInPlaylist = 0,
            title = cleanTitle,
            artist = cleanArtist,
            album = cleanAlbum,
            durationMs = 0L,
            artworkUrl = resolvedArtwork
        )
        val localTracks = libraryRepository.allTracks.first()
        val localMatch = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(candidate, localTracks)
        if (localMatch.matchedTrack != null) {
            return@withContext Result.failure(
                IllegalStateException("\"$cleanTitle\" is already in your RexMusic library.")
            )
        }

        val existingJobs = downloadDao.observeAllJobs().first()
        val key = buildTrackKey(cleanTitle, cleanArtist, spotifyTrackId)
        val duplicate = existingJobs.firstOrNull { j ->
            j.status != DownloadJobStatus.CANCELLED.name &&
                j.status != DownloadJobStatus.FAILED.name &&
                buildTrackKey(j.title, j.artist, j.spotifyTrackId) == key
        }
        if (duplicate != null) {
            return@withContext Result.success(duplicate.toDomain())
        }

        val dlConfig = prefsRepo.preferences.first().downloaderConfig
        val quality = dlConfig.preferredQuality
        val format = if (quality == DownloadAudioQuality.LOW) {
            "mp3"
        } else {
            dlConfig.preferredFormat.lowercase().let { if (it in ALLOWED_FORMATS) it else "flac" }
        }

        val now = System.currentTimeMillis()
        val jobId = "dl_${UUID.randomUUID()}"
        pausedOrCancelledIds.remove(jobId)
        if (online) pauseAllBarrier = false

        val hasExplicitArtist = cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true)
        val searchQuery = if (hasExplicitArtist) "$cleanArtist - $cleanTitle" else cleanTitle
        val job = DownloadJob(
            id = jobId,
            spotifyTrackId = spotifyTrackId,
            playlistSpotifyId = playlistSpotifyId,
            title = cleanTitle,
            artist = cleanArtist,
            album = cleanAlbum,
            artworkUrl = resolvedArtwork,
            query = searchQuery,
            format = format,
            quality = quality,
            status = if (online) DownloadJobStatus.QUEUED else DownloadJobStatus.PAUSED,
            progress = 0f,
            message = if (online) "Queued on device" else "Waiting for internet connection",
            errorMessage = null,
            createdAtMs = now,
            updatedAtMs = now
        )
        downloadDao.upsertJob(job.toEntity())
        if (online) {
            startOnDeviceQueue()
        }
        refreshDeviceNetworkStatus()
        Result.success(job)
    }

    suspend fun previewShareLink(rawUrl: String): Result<ResolvedUnifiedLink> =
        withContext(Dispatchers.IO) {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException(
                        com.rexmusic.app.core.error.RexErrorTranslator
                            .translateLinkValidationError(rawHint = "valid").message
                    )
                )
            }
            if (!isNetworkConnected()) {
                return@withContext Result.failure(
                    IllegalStateException("You’re offline right now. Connect to the internet to preview this link.")
                )
            }
            val resolver = unifiedLinkResolver
            if (resolver != null) {
                return@withContext resolver.resolve(trimmed)
            }
            // Fallback for lightweight unit test constructors without UnifiedLinkResolver attached
            val unwrapped = spotifyImportRepository.unwrapShortShareLink(trimmed)
            val parsedSp = SpotifyImportRepository.parseSpotifyShareUrl(unwrapped)
                ?: return@withContext Result.failure(
                    IllegalArgumentException(
                        com.rexmusic.app.core.error.RexErrorTranslator
                            .translateLinkValidationError(rawHint = "unsupported").message
                    )
                )
            val col = spotifyImportRepository.resolveShareLinkAnyMethod(parsedSp.canonicalUrl)
                .getOrElse { err ->
                    return@withContext Result.failure(
                        IllegalStateException(
                            com.rexmusic.app.core.error.RexErrorTranslator
                                .translateLinkValidationError("Spotify", throwable = err, rawHint = err.message).message
                        )
                    )
                }
            val unifiedParsed = ParsedUnifiedLink(
                platform = LinkPlatform.SPOTIFY,
                contentType = when (parsedSp.type) {
                    com.rexmusic.app.data.spotify.SpotifyLinkType.TRACK -> LinkContentType.TRACK
                    com.rexmusic.app.data.spotify.SpotifyLinkType.ALBUM -> LinkContentType.ALBUM
                    com.rexmusic.app.data.spotify.SpotifyLinkType.PLAYLIST -> LinkContentType.PLAYLIST
                },
                id = parsedSp.id,
                canonicalUrl = parsedSp.canonicalUrl,
                originalInput = trimmed
            )
            Result.success(
                ResolvedUnifiedLink(
                    parsed = unifiedParsed,
                    collection = col,
                    alreadyInLibraryCount = col.tracks.count { it.matchedLocalTrackId != null }
                )
            )
        }

    /**
     * Resolves any Spotify, YouTube Music, or YouTube shareable URL 100% on-device using the phone's
     * internet & hardware, checks free storage space, skips local/queue duplicates, and starts
     * downloading cleanly.
     */
    suspend fun enqueueSpotifyShareLink(shareUrl: String): Result<BatchEnqueueReport> =
        enqueueUnifiedShareLink(shareUrl)

    suspend fun enqueueUnifiedShareLink(
        shareUrl: String,
        preResolved: ResolvedUnifiedLink? = null
    ): Result<BatchEnqueueReport> =
        withContext(Dispatchers.IO) {
            val trimmed = shareUrl.trim()
            if (trimmed.isBlank() && preResolved == null) {
                return@withContext Result.failure(
                    IllegalArgumentException(
                        com.rexmusic.app.core.error.RexErrorTranslator
                            .translateLinkValidationError(rawHint = "valid").message
                    )
                )
            }

            if (!isNetworkConnected()) {
                return@withContext Result.failure(
                    IllegalStateException("You’re offline right now. Connect to the internet to start downloading.")
                )
            }

            val resolved = preResolved ?: previewShareLink(trimmed).getOrElse { err ->
                return@withContext Result.failure(err)
            }
            val resolvedCollection = resolved.collection

            val config = prefsRepo.preferences.first().downloaderConfig
            val existingJobs = downloadDao.observeAllJobs().first().map { it.toDomain() }
            val localTracks = libraryRepository.allTracks.first()

            val tracksToDownloadCount = resolvedCollection.tracks.count { it.matchedLocalTrackId == null }
            if (tracksToDownloadCount > 0) {
                storageSpaceChecker?.let { checker ->
                    val space = checker.checkForDownload(
                        trackCount = tracksToDownloadCount,
                        format = config.preferredFormat,
                        isLowQuality = config.preferredQuality == DownloadAudioQuality.LOW
                    )
                    if (!space.hasEnoughSpace) {
                        val notice = com.rexmusic.app.core.error.RexErrorTranslator
                            .translateInsufficientStorage(space.requiredMb, space.availableMb)
                        return@withContext Result.failure(IllegalStateException(notice.message))
                    }
                }
            }

            if (resolvedCollection.isPlaylist && resolved.parsed.platform == LinkPlatform.SPOTIFY) {
                registerSpotifyPlaylistCollection(resolvedCollection)
            }

            val report = enqueueCandidatesDeduplicated(
                candidates = resolvedCollection.tracks,
                existingJobs = existingJobs,
                localTracks = localTracks,
                preferredFormat = config.preferredFormat,
                preferredQuality = config.preferredQuality,
                collectionTitle = resolvedCollection.collectionName
            )
            Result.success(report)
        }

    private suspend fun registerSpotifyPlaylistCollection(
        collection: com.rexmusic.app.data.spotify.ResolvedSpotifyCollection
    ) {
        val now = System.currentTimeMillis()
        val matchedCount = collection.tracks.count { it.matchedLocalTrackId != null }
        val spPlaylist = SpotifyPlaylist(
            spotifyId = collection.collectionId,
            name = collection.collectionName,
            description = collection.description,
            ownerName = "Spotify",
            artworkUrl = collection.artworkUrl,
            totalTracks = collection.tracks.size,
            importedTracks = matchedCount,
            selectedForImport = true,
            lastSyncedAtMs = now
        )
        spotifyDao.upsertPlaylists(listOf(spPlaylist.toEntity()))
        spotifyDao.clearCandidatesForPlaylist(collection.collectionId)
        spotifyDao.upsertCandidates(collection.tracks.map { it.toEntity() })
        spotifyImportRepository.syncLocalPlaylistOrdering(
            spotifyPlaylistId = collection.collectionId,
            playlistName = collection.collectionName,
            description = collection.description,
            artworkUrl = collection.artworkUrl,
            createIfEmpty = true
        )
    }

    suspend fun enqueuePlaylistById(spotifyPlaylistId: String, playlistName: String): Result<BatchEnqueueReport> =
        withContext(Dispatchers.IO) {
            val candidates = spotifyDao.getCandidatesForPlaylistSnapshot(spotifyPlaylistId).map { it.toDomain() }
            if (candidates.isEmpty()) {
                if (spotifyPlaylistId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID) {
                    return@withContext Result.failure(
                        IllegalStateException("Liked Songs not synced yet — tap Sync in the Spotify Account section first.")
                    )
                }
                return@withContext enqueueSpotifyShareLink("https://open.spotify.com/playlist/$spotifyPlaylistId")
            }

            if (spotifyPlaylistId != SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID) {
                val pl = spotifyDao.getPlaylist(spotifyPlaylistId)
                spotifyImportRepository.syncLocalPlaylistOrdering(
                    spotifyPlaylistId = spotifyPlaylistId,
                    playlistName = pl?.name ?: playlistName,
                    description = pl?.description.orEmpty(),
                    artworkUrl = pl?.artworkUrl,
                    createIfEmpty = true
                )
            } else {
                // Clean up any accidental custom "Liked Songs (Spotify)" playlist row
                spotifyImportRepository.syncLocalPlaylistOrdering(
                    spotifyPlaylistId = spotifyPlaylistId,
                    playlistName = playlistName
                )
            }

            val config = prefsRepo.preferences.first().downloaderConfig
            val existingJobs = downloadDao.observeAllJobs().first().map { it.toDomain() }
            val localTracks = libraryRepository.allTracks.first()

            val report = enqueueCandidatesDeduplicated(
                candidates = candidates,
                existingJobs = existingJobs,
                localTracks = localTracks,
                preferredFormat = config.preferredFormat,
                preferredQuality = config.preferredQuality,
                collectionTitle = playlistName
            )
            Result.success(report)
        }

    suspend fun enqueueApprovedSpotifyCandidatesReport(
        candidates: List<SpotifyTrackCandidate>,
        collectionTitle: String? = null
    ): BatchEnqueueReport = withContext(Dispatchers.IO) {
        val approved = candidates.filter { it.approvedForDownload && it.matchedLocalTrackId == null }
        if (approved.isEmpty()) {
            return@withContext BatchEnqueueReport(
                queuedCount = 0,
                pausedCount = 0,
                skippedDuplicateCount = 0,
                alreadyInLibraryCount = candidates.count { it.matchedLocalTrackId != null },
                collectionTitle = collectionTitle
            )
        }

        // Mirror every dedicated (non-liked) Spotify playlist into Library right away
        val distinctPlaylists = approved
            .map { it.playlistSpotifyId }
            .distinct()
            .filter {
                it.isNotBlank() &&
                    !it.startsWith("album_") &&
                    !it.startsWith("link_track_")
            }
        for (plId in distinctPlaylists) {
            val pl = spotifyDao.getPlaylist(plId)
            if (pl != null) {
                spotifyImportRepository.syncLocalPlaylistOrdering(
                    spotifyPlaylistId = pl.spotifyId,
                    playlistName = pl.name,
                    description = pl.description,
                    artworkUrl = pl.artworkUrl,
                    createIfEmpty = true
                )
            } else if (plId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID) {
                spotifyImportRepository.syncLocalPlaylistOrdering(plId, "Liked Songs")
            }
        }

        val config = prefsRepo.preferences.first().downloaderConfig
        val existingJobs = downloadDao.observeAllJobs().first().map { it.toDomain() }
        val localTracks = libraryRepository.allTracks.first()

        enqueueCandidatesDeduplicated(
            candidates = approved,
            existingJobs = existingJobs,
            localTracks = localTracks,
            preferredFormat = config.preferredFormat,
            preferredQuality = config.preferredQuality,
            collectionTitle = collectionTitle
        )
    }

    suspend fun enqueueApprovedSpotifyCandidates(candidates: List<SpotifyTrackCandidate>): Int =
        enqueueApprovedSpotifyCandidatesReport(candidates).let { it.queuedCount + it.pausedCount }

    /**
     * Queues multiple user-selected Deezer search hits atomically while running robust
     * local-library & download-queue deduplication and preserving all rich track metadata.
     */
    suspend fun enqueueDeezerSearchHitsReport(hits: List<DeezerTrackSearchHit>): BatchEnqueueReport =
        withContext(Dispatchers.IO) {
            if (hits.isEmpty()) {
                return@withContext BatchEnqueueReport(
                    queuedCount = 0,
                    pausedCount = 0,
                    skippedDuplicateCount = 0,
                    alreadyInLibraryCount = 0,
                    collectionTitle = "Search Results"
                )
            }
            val candidates = hits.distinctBy { it.deezerTrackId }.mapIndexed { idx, hit ->
                SpotifyTrackCandidate(
                    spotifyTrackId = "deezer_${hit.deezerTrackId}",
                    playlistSpotifyId = "",
                    positionInPlaylist = idx,
                    title = hit.title,
                    artist = hit.artist,
                    album = hit.album,
                    albumArtist = LibraryMetadataEngine.extractPrimaryArtist(hit.artist),
                    trackNumber = hit.trackNumber,
                    discNumber = hit.discNumber.coerceAtLeast(1),
                    durationMs = hit.durationMs,
                    artworkUrl = hit.artworkUrl,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD,
                    approvedForDownload = true
                )
            }
            val config = prefsRepo.preferences.first().downloaderConfig
            val existingJobs = downloadDao.observeAllJobs().first().map { it.toDomain() }
            val localTracks = libraryRepository.allTracks.first()
            enqueueCandidatesDeduplicated(
                candidates = candidates,
                existingJobs = existingJobs,
                localTracks = localTracks,
                preferredFormat = config.preferredFormat,
                preferredQuality = config.preferredQuality,
                collectionTitle = "Search Selection"
            )
        }

    /**
     * Queues all unmatched tracks across multiple user-checked Spotify playlists atomically,
     * preserving dedicated local playlist folders & deduplicating against Library and Queue.
     */
    suspend fun enqueueSelectedPlaylistsReport(playlistIds: Set<String>): Result<BatchEnqueueReport> =
        withContext(Dispatchers.IO) {
            if (playlistIds.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Select at least 1 playlist before tapping Add Selected to Queue.")
                )
            }
            val gathered = mutableListOf<SpotifyTrackCandidate>()
            val selectedNames = mutableListOf<String>()
            for (plId in playlistIds) {
                val pl = spotifyDao.getPlaylist(plId)
                if (pl != null) selectedNames.add(pl.name)
                if (plId != SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID) {
                    if (pl != null) {
                        spotifyImportRepository.syncLocalPlaylistOrdering(
                            spotifyPlaylistId = plId,
                            playlistName = pl.name,
                            description = pl.description,
                            artworkUrl = pl.artworkUrl,
                            createIfEmpty = true
                        )
                    }
                } else {
                    spotifyImportRepository.syncLocalPlaylistOrdering(plId, "Liked Songs")
                }
                gathered.addAll(spotifyDao.getCandidatesForPlaylistSnapshot(plId).map { it.toDomain() })
            }
            if (gathered.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Checked playlists have no synced tracks yet — tap Sync Library first.")
                )
            }
            val config = prefsRepo.preferences.first().downloaderConfig
            val existingJobs = downloadDao.observeAllJobs().first().map { it.toDomain() }
            val localTracks = libraryRepository.allTracks.first()
            val label = when {
                selectedNames.size == 1 -> selectedNames.first()
                else -> "${selectedNames.size} playlists"
            }
            val report = enqueueCandidatesDeduplicated(
                candidates = gathered,
                existingJobs = existingJobs,
                localTracks = localTracks,
                preferredFormat = config.preferredFormat,
                preferredQuality = config.preferredQuality,
                collectionTitle = label
            )
            Result.success(report)
        }

    private suspend fun enqueueCandidatesDeduplicated(
        candidates: List<SpotifyTrackCandidate>,
        existingJobs: List<DownloadJob>,
        localTracks: List<Track>,
        preferredFormat: String,
        preferredQuality: DownloadAudioQuality = DownloadAudioQuality.HIGH,
        collectionTitle: String?
    ): BatchEnqueueReport {
        val seenKeys = existingJobs
            .filter { it.status != DownloadJobStatus.CANCELLED && it.status != DownloadJobStatus.FAILED }
            .map { buildTrackKey(it.title, it.artist, it.spotifyTrackId) }
            .toMutableSet()

        var skippedDupes = 0
        var alreadyInLibrary = 0
        val toEnqueue = mutableListOf<SpotifyTrackCandidate>()

        for (cand in candidates) {
            if (cand.matchedLocalTrackId != null) {
                alreadyInLibrary++
                continue
            }
            val localMatch = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
            if (localMatch.matchedTrack != null) {
                alreadyInLibrary++
                continue
            }
            val key = buildTrackKey(cand.title, cand.artist, cand.spotifyTrackId)
            if (!seenKeys.add(key)) {
                skippedDupes++
                continue
            }
            toEnqueue.add(cand)
        }

        if (toEnqueue.isEmpty()) {
            return BatchEnqueueReport(
                queuedCount = 0,
                pausedCount = 0,
                skippedDuplicateCount = skippedDupes,
                alreadyInLibraryCount = alreadyInLibrary,
                collectionTitle = collectionTitle
            )
        }

        val online = isNetworkConnected()
        storageSpaceChecker?.let { checker ->
            val space = checker.checkForDownload(
                trackCount = toEnqueue.size,
                format = preferredFormat,
                isLowQuality = preferredQuality == DownloadAudioQuality.LOW
            )
            if (!space.hasEnoughSpace) {
                val notice = com.rexmusic.app.core.error.RexErrorTranslator
                    .translateInsufficientStorage(space.requiredMb, space.availableMb)
                return BatchEnqueueReport(
                    queuedCount = 0,
                    pausedCount = 0,
                    skippedDuplicateCount = skippedDupes,
                    alreadyInLibraryCount = alreadyInLibrary,
                    collectionTitle = "INSUFFICIENT_STORAGE:${notice.message}"
                )
            }
        }
        val fmt = if (preferredQuality == DownloadAudioQuality.LOW) {
            "mp3"
        } else {
            preferredFormat.lowercase().let { if (it in ALLOWED_FORMATS) it else "flac" }
        }
        val now = System.currentTimeMillis()
        val entities = toEnqueue.mapIndexed { idx, cand ->
            val jobId = "dl_${UUID.randomUUID()}"
            pausedOrCancelledIds.remove(jobId)
            DownloadJob(
                id = jobId,
                spotifyTrackId = cand.spotifyTrackId,
                playlistSpotifyId = cand.playlistSpotifyId.ifBlank { null },
                title = cand.title,
                artist = cand.artist,
                album = cand.album,
                albumArtist = cand.albumArtist.ifBlank { LibraryMetadataEngine.extractPrimaryArtist(cand.artist) },
                trackNumber = cand.trackNumber,
                discNumber = cand.discNumber.coerceAtLeast(1),
                releaseYear = cand.releaseYear,
                genre = cand.genre,
                artworkUrl = cand.artworkUrl,
                query = "${cand.artist} - ${cand.title}",
                format = fmt,
                quality = preferredQuality,
                status = if (online) DownloadJobStatus.QUEUED else DownloadJobStatus.PAUSED,
                progress = 0f,
                message = if (online) "Queued on device" else "Waiting for internet connection",
                errorMessage = null,
                createdAtMs = now + idx,
                updatedAtMs = now
            ).toEntity()
        }
        downloadDao.upsertJobs(entities)
        if (online) {
            pauseAllBarrier = false
            startOnDeviceQueue()
        }
        refreshDeviceNetworkStatus()

        return BatchEnqueueReport(
            queuedCount = if (online) entities.size else 0,
            pausedCount = if (online) 0 else entities.size,
            skippedDuplicateCount = skippedDupes,
            alreadyInLibraryCount = alreadyInLibrary,
            collectionTitle = collectionTitle
        )
    }

    suspend fun enqueueYouTubePlaylistById(
        youtubePlaylistId: String,
        playlistTitle: String
    ): Result<BatchEnqueueReport> = enqueueYouTubePlaylistsReport(setOf(youtubePlaylistId), playlistTitle)

    suspend fun enqueueYouTubePlaylistsReport(
        playlistIds: Set<String>,
        overrideTitle: String? = null
    ): Result<BatchEnqueueReport> = withContext(Dispatchers.IO) {
        if (playlistIds.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Select at least 1 YouTube Music playlist before adding to queue.")
            )
        }
        val gathered = mutableListOf<YouTubeTrackCandidate>()
        val selectedNames = mutableListOf<String>()
        for (pid in playlistIds) {
            val pl = youtubeDao.getPlaylist(pid)
            if (pl != null) selectedNames.add(pl.title)
            val cands = youtubeDao.getCandidatesForPlaylistSnapshot(pid)
                .filter { it.matchedLocalTrackId == null }
                .map { it.toDomain() }
            gathered.addAll(cands)
        }
        if (gathered.isEmpty()) {
            return@withContext Result.success(
                BatchEnqueueReport(
                    queuedCount = 0,
                    pausedCount = 0,
                    skippedDuplicateCount = 0,
                    alreadyInLibraryCount = 1,
                    collectionTitle = overrideTitle ?: selectedNames.firstOrNull() ?: "YouTube Music"
                )
            )
        }
        val titleLabel = overrideTitle ?: when {
            selectedNames.size == 1 -> selectedNames.first()
            selectedNames.size > 1 -> "${selectedNames.size} YT Music Playlists"
            else -> "YouTube Music"
        }
        enqueueApprovedYouTubeCandidatesReport(gathered, collectionTitle = titleLabel)
    }

    suspend fun enqueueApprovedYouTubeCandidatesReport(
        candidates: List<YouTubeTrackCandidate>,
        collectionTitle: String? = null
    ): Result<BatchEnqueueReport> = withContext(Dispatchers.IO) {
        val approved = candidates.filter { it.matchedLocalTrackId == null }
        if (approved.isEmpty()) {
            return@withContext Result.success(
                BatchEnqueueReport(
                    queuedCount = 0,
                    pausedCount = 0,
                    skippedDuplicateCount = 0,
                    alreadyInLibraryCount = candidates.size,
                    collectionTitle = collectionTitle ?: "YouTube Music"
                )
            )
        }
        val adapted = approved.map { item ->
            SpotifyTrackCandidate(
                spotifyTrackId = "ytm_${item.videoId}",
                playlistSpotifyId = item.playlistId,
                positionInPlaylist = item.positionInPlaylist,
                title = item.title,
                artist = item.artist,
                album = item.album,
                albumArtist = LibraryMetadataEngine.extractPrimaryArtist(item.artist),
                trackNumber = item.positionInPlaylist + 1,
                discNumber = 1,
                durationMs = item.durationMs,
                artworkUrl = item.artworkUrl,
                matchStatus = item.matchStatus,
                approvedForDownload = true
            )
        }
        val config = prefsRepo.preferences.first().downloaderConfig
        val existingJobs = downloadDao.observeAllJobs().first().map { it.toDomain() }
        val localTracks = libraryRepository.allTracks.first()
        Result.success(
            enqueueCandidatesDeduplicated(
                candidates = adapted,
                existingJobs = existingJobs,
                localTracks = localTracks,
                preferredFormat = config.preferredFormat,
                preferredQuality = config.preferredQuality,
                collectionTitle = collectionTitle
            )
        )
    }

    fun startOnDeviceQueue() {
        if (activeQueueJob?.isActive == true) return
        activeQueueJob = scope.launch {
            processPendingQueue()
        }
    }

    /**
     * Executes all queued downloads natively on device hardware with bounded concurrency,
     * exponential retry for transient network drops, and clean cancellation/pause safety.
     */
    suspend fun processPendingQueue() = withContext(Dispatchers.IO) {
        queueMutex.withLock {
            val semaphore = Semaphore(MAX_CONCURRENT_ON_DEVICE)
            while (true) {
                if (pauseAllBarrier) break
                val queuedJobs = downloadDao.observeAllJobs().first()
                    .filter { it.status == DownloadJobStatus.QUEUED.name }
                    .map { it.toDomain() }
                if (queuedJobs.isEmpty()) break

                if (!isNetworkConnected()) {
                    val now = System.currentTimeMillis()
                    queuedJobs.forEach { j ->
                        downloadDao.upsertJob(
                            j.copy(
                                status = DownloadJobStatus.PAUSED,
                                message = "Paused — waiting for internet connection",
                                errorMessage = null,
                                updatedAtMs = now
                            ).toEntity()
                        )
                    }
                    break
                }

                coroutineScope {
                    queuedJobs.map { job ->
                        async {
                            semaphore.withPermit {
                                if (!pauseAllBarrier && !pausedOrCancelledIds.contains(job.id)) {
                                    executeSingleJobWithRetry(job)
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
            refreshDeviceNetworkStatus()
        }
    }

    private suspend fun executeSingleJobWithRetry(initialJob: DownloadJob) {
        var current = downloadDao.getJobById(initialJob.id)?.toDomain() ?: return
        if (current.status != DownloadJobStatus.QUEUED) return

        val workDir = File(context.filesDir, "rex_dl_work/${current.id}")
        val maxAttempts = 3
        val backoffMs = longArrayOf(1200L, 2800L)

        try {
            current = enrichJobMetadataIfNeeded(current)
            for (attempt in 0 until maxAttempts) {
                if (pausedOrCancelledIds.contains(current.id)) return
                try {
                    val audioFile = onDeviceAcquirer.acquireAudioFile(
                        job = current,
                        workDir = workDir
                    ) { prog, st, msg ->
                        updateJobProgressSafe(current.id, st, prog, msg)
                    }

                    if (pausedOrCancelledIds.contains(current.id)) return
                    importAcquiredFileToLibrary(current, audioFile)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: YoutubeDL.CanceledException) {
                    return
                } catch (e: InterruptedException) {
                    return
                } catch (e: Exception) {
                    if (pausedOrCancelledIds.contains(current.id)) return
                    val msg = e.message.orEmpty()
                    val transient = isTransientNetworkError(e)
                    val isVerificationGate = "not a bot" in msg.lowercase() || "sign in to confirm" in msg.lowercase()

                    if (transient && attempt < maxAttempts - 1 && isNetworkConnected()) {
                        updateJobProgressSafe(
                            current.id,
                            DownloadJobStatus.MATCHING,
                            0.10f,
                            "Network blip — retrying (${attempt + 2}/$maxAttempts)..."
                        )
                        delay(backoffMs[attempt.coerceAtMost(backoffMs.lastIndex)])
                        current = downloadDao.getJobById(current.id)?.toDomain() ?: return
                        if (current.status == DownloadJobStatus.PAUSED || current.status == DownloadJobStatus.CANCELLED) return
                    } else {
                        val friendlyError = com.rexmusic.app.core.error.RexErrorTranslator
                            .translateDownloadFailure(
                                trackTitle = current.title,
                                throwable = e,
                                rawMessage = msg
                            ).message
                        val finalStatus = if (!isNetworkConnected()) DownloadJobStatus.PAUSED else DownloadJobStatus.FAILED
                        downloadDao.upsertJob(
                            current.copy(
                                status = finalStatus,
                                progress = 0f,
                                message = if (finalStatus == DownloadJobStatus.PAUSED) "Paused offline" else "Download failed",
                                errorMessage = if (finalStatus == DownloadJobStatus.FAILED) friendlyError else null,
                                updatedAtMs = System.currentTimeMillis()
                            ).toEntity()
                        )
                        return
                    }
                }
            }
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    private suspend fun updateJobProgressSafe(
        jobId: String,
        status: DownloadJobStatus,
        progress: Float,
        message: String
    ) {
        if (pausedOrCancelledIds.contains(jobId)) return
        val latest = downloadDao.getJobById(jobId) ?: return
        if (latest.status == DownloadJobStatus.PAUSED.name ||
            latest.status == DownloadJobStatus.CANCELLED.name ||
            latest.status == DownloadJobStatus.COMPLETED.name
        ) {
            return
        }
        downloadDao.upsertJob(
            latest.copy(
                status = status.name,
                progress = progress.coerceIn(0f, 0.99f),
                message = message,
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    private suspend fun importAcquiredFileToLibrary(job: DownloadJob, audioFile: File) {
        updateJobProgressSafe(job.id, DownloadJobStatus.PROCESSING, 0.95f, "Importing into RexMusic Library...")

        val ext = audioFile.extension.lowercase().ifBlank { job.format.lowercase() }
        val mime = when (ext) {
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            else -> "audio/mpeg"
        }

        val plSpotifyId = job.playlistSpotifyId
        val isYtmCollection = plSpotifyId?.startsWith("ytm_") == true
        val isLikedSongs = plSpotifyId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID ||
            plSpotifyId == YouTubeMusicRepository.YTM_LIKED_SONGS_ID
        val sourcePlaylist = if (!isYtmCollection) {
            plSpotifyId
                ?.takeIf { !isLikedSongs && !it.startsWith("album_") && !it.startsWith("link_track_") }
                ?.let { spotifyDao.getPlaylist(it) }
        } else {
            null
        }
        val ytmSourcePlaylist = if (!isLikedSongs && plSpotifyId?.startsWith("ytm_") == true) {
            youtubeDao.getPlaylist(plSpotifyId)
        } else {
            null
        }
        val playlistSubfolder = if (isLikedSongs) {
            null
        } else {
            (sourcePlaylist?.name ?: ytmSourcePlaylist?.title)?.takeIf { it.isNotBlank() }
        }

        val cachedArtworkBytes = job.artworkUrl?.takeIf { it.startsWith("http") }?.let { url ->
            onDeviceAcquirer.fetchArtworkBytes(url)
        }
        val importedTrack = libraryRepository.importLocalAudioFile(
            file = audioFile,
            mimeType = mime,
            targetTitle = job.title,
            targetArtist = job.artist,
            targetAlbum = job.album,
            targetAlbumArtist = job.albumArtist,
            targetTrackNumber = job.trackNumber,
            targetDiscNumber = job.discNumber,
            targetYear = job.releaseYear,
            targetGenre = job.genre,
            targetArtworkBytes = cachedArtworkBytes,
            playlistSubfolder = playlistSubfolder,
            markAsFavorite = isLikedSongs
        )

        if (importedTrack == null) {
            downloadDao.upsertJob(
                job.copy(
                    status = DownloadJobStatus.FAILED,
                    progress = 0f,
                    message = "Save failed",
                    errorMessage = "Could not save audio file to storage. Check free space or re-authorize your music folder in Library -> Folders.",
                    updatedAtMs = System.currentTimeMillis()
                ).toEntity()
            )
            return
        }

        val latest = downloadDao.getJobById(job.id)?.toDomain() ?: job
        val savedLabel = if (playlistSubfolder != null) {
            "Saved to $playlistSubfolder (${ext.uppercase()})"
        } else if (isLikedSongs) {
            "Saved to Liked Songs (${ext.uppercase()})"
        } else {
            "Saved to Library (${ext.uppercase()})"
        }
        downloadDao.upsertJob(
            latest.copy(
                status = DownloadJobStatus.COMPLETED,
                progress = 1f,
                message = savedLabel,
                errorMessage = null,
                localContentUri = importedTrack.contentUri,
                importedTrackId = importedTrack.id,
                updatedAtMs = System.currentTimeMillis()
            ).toEntity()
        )

        // Pre-fetch karaoke lyrics automatically cleanly
        runCatching {
            lyricsRepository.getLyricsForTrack(importedTrack, allowNetworkFetch = true)
        }

        // Preserve playlist organization & order cleanly for dedicated playlists;
        // Liked Songs stay directly in root storage + Liked Songs without creating a custom playlist.
        if (!plSpotifyId.isNullOrBlank()) {
            if (isYtmCollection) {
                val rawVideoId = job.spotifyTrackId?.removePrefix("ytm_").orEmpty()
                val cands = youtubeDao.getCandidatesForPlaylistSnapshot(plSpotifyId)
                val matchedCand = cands.firstOrNull {
                    (rawVideoId.isNotBlank() && it.videoId == rawVideoId) ||
                        LibraryMetadataEngine.normalizeMatchKey(it.title) == LibraryMetadataEngine.normalizeMatchKey(job.title)
                }
                if (matchedCand != null) {
                    youtubeDao.updateMatchResult(
                        candidateId = matchedCand.id,
                        trackId = importedTrack.id,
                        status = MatchStatus.COMPLETED.name,
                        confidence = 1f,
                        notes = if (isLikedSongs) "Saved to Liked Songs" else "Downloaded from YT Music"
                    )
                }
                if (!isLikedSongs) {
                    val pl = ytmSourcePlaylist ?: youtubeDao.getPlaylist(plSpotifyId)
                    if (pl != null) {
                        youtubeRepo.syncLocalPlaylistOrdering(
                            youtubePlaylistId = pl.youtubePlaylistId,
                            playlistName = pl.title,
                            description = pl.subtitle,
                            artworkUrl = pl.artworkUrl,
                            createIfEmpty = true
                        )
                    }
                }
            } else {
                val cands = spotifyDao.getCandidatesForPlaylistSnapshot(plSpotifyId)
                val matchedCand = cands.firstOrNull {
                    (!job.spotifyTrackId.isNullOrBlank() && it.spotifyTrackId == job.spotifyTrackId) ||
                        LibraryMetadataEngine.normalizeMatchKey(it.title) == LibraryMetadataEngine.normalizeMatchKey(job.title)
                }
                if (matchedCand != null) {
                    spotifyDao.updateMatchResult(
                        candidateId = matchedCand.id,
                        trackId = importedTrack.id,
                        status = MatchStatus.COMPLETED.name,
                        confidence = 1f,
                        notes = if (isLikedSongs) "Saved to Liked Songs" else "Downloaded on device"
                    )
                }
                if (!isLikedSongs) {
                    val pl = sourcePlaylist ?: spotifyDao.getPlaylist(plSpotifyId)
                    if (pl != null) {
                        spotifyImportRepository.syncLocalPlaylistOrdering(
                            spotifyPlaylistId = pl.spotifyId,
                            playlistName = pl.name,
                            description = pl.description,
                            artworkUrl = pl.artworkUrl,
                            createIfEmpty = true
                        )
                    }
                }
            }
        }
    }

    private suspend fun enrichJobMetadataIfNeeded(job: DownloadJob): DownloadJob {
        val needsMetadata = job.album.isBlank() || job.trackNumber <= 0 || job.releaseYear <= 0 || job.genre.isBlank()
        if (!needsMetadata || !isNetworkConnected() || job.artist.isBlank() || job.artist == "Unknown Artist") {
            return job
        }
        val extra = runCatching {
            spotifyImportRepository.enrichTrackMetadataViaItunes(job.title, job.artist)
        }.getOrNull() ?: return job

        val upgraded = job.copy(
            album = job.album.ifBlank { extra.album },
            albumArtist = job.albumArtist.ifBlank {
                extra.albumArtist.ifBlank { LibraryMetadataEngine.extractPrimaryArtist(job.artist) }
            },
            trackNumber = if (job.trackNumber > 0) job.trackNumber else extra.trackNumber,
            discNumber = if (job.discNumber > 1) job.discNumber else extra.discNumber.coerceAtLeast(1),
            releaseYear = if (job.releaseYear > 0) job.releaseYear else extra.releaseYear,
            genre = job.genre.ifBlank { extra.genre },
            artworkUrl = job.artworkUrl?.takeIf { it.isNotBlank() } ?: extra.artworkUrl
        )
        if (upgraded != job) {
            downloadDao.upsertJob(upgraded.toEntity())
        }
        return upgraded
    }

    suspend fun pauseJob(jobId: String) = withContext(Dispatchers.IO) {
        pausedOrCancelledIds.add(jobId)
        onDeviceAcquirer.cancelAcquisition(jobId)
        val job = downloadDao.getJobById(jobId)?.toDomain() ?: return@withContext
        downloadDao.upsertJob(
            job.copy(
                status = DownloadJobStatus.PAUSED,
                message = "Paused by user",
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            ).toEntity()
        )
        refreshDeviceNetworkStatus()
    }

    suspend fun pauseAllActive(): Int = withContext(Dispatchers.IO) {
        pauseAllBarrier = true
        val active = downloadDao.getActiveJobs()
        if (active.isEmpty()) {
            activeQueueJob?.cancel()
            activeQueueJob = null
            refreshDeviceNetworkStatus()
            return@withContext 0
        }
        active.forEach { pausedOrCancelledIds.add(it.id) }
        val updatedCount = downloadDao.pauseAllActiveJobs(System.currentTimeMillis())
        activeQueueJob?.cancel()
        activeQueueJob = null
        active.forEach { entity ->
            runCatching { onDeviceAcquirer.cancelAcquisition(entity.id) }
        }
        refreshDeviceNetworkStatus()
        updatedCount.coerceAtLeast(active.size)
    }

    suspend fun deleteEntireQueue(): Int = withContext(Dispatchers.IO) {
        pauseAllBarrier = true
        val allJobs = downloadDao.getAllJobsSnapshot()
        allJobs.forEach { pausedOrCancelledIds.add(it.id) }
        val deletedRows = downloadDao.deleteAllJobs()
        activeQueueJob?.cancel()
        activeQueueJob = null
        allJobs.forEach { entity ->
            runCatching { onDeviceAcquirer.cancelAcquisition(entity.id) }
        }
        runCatching { File(context.filesDir, "rex_dl_work").deleteRecursively() }
        refreshDeviceNetworkStatus()
        allJobs.size.coerceAtLeast(deletedRows)
    }

    suspend fun resumeOrRetryJob(jobId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val job = downloadDao.getJobById(jobId)?.toDomain()
            ?: return@withContext Result.failure(IllegalStateException("Download item not found"))
        if (!isNetworkConnected()) {
            return@withContext Result.failure(IllegalStateException("Connect to the internet to resume downloading."))
        }
        pauseAllBarrier = false
        pausedOrCancelledIds.remove(jobId)
        val cfg = prefsRepo.preferences.first().downloaderConfig
        val fmt = if (cfg.preferredQuality == DownloadAudioQuality.LOW) {
            "mp3"
        } else {
            cfg.preferredFormat
                .lowercase()
                .let { if (it in ALLOWED_FORMATS) it else if (job.format.lowercase() in ALLOWED_FORMATS) job.format.lowercase() else "flac" }
        }

        downloadDao.upsertJob(
            job.copy(
                format = fmt,
                quality = cfg.preferredQuality,
                status = DownloadJobStatus.QUEUED,
                progress = 0f,
                message = "Queued for retry",
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            ).toEntity()
        )
        startOnDeviceQueue()
        refreshDeviceNetworkStatus()
        Result.success(Unit)
    }

    suspend fun retryJob(jobId: String): Result<Unit> = resumeOrRetryJob(jobId)

    suspend fun resumeAllPausedAndFailed(): Int = withContext(Dispatchers.IO) {
        if (!isNetworkConnected()) return@withContext 0
        val pending = downloadDao.observeAllJobs().first().filter {
            it.status == DownloadJobStatus.PAUSED.name ||
                it.status == DownloadJobStatus.FAILED.name ||
                it.status == DownloadJobStatus.CANCELLED.name
        }
        if (pending.isEmpty()) return@withContext 0

        pauseAllBarrier = false
        val cfg = prefsRepo.preferences.first().downloaderConfig
        val effectiveFmt = if (cfg.preferredQuality == DownloadAudioQuality.LOW) {
            "mp3"
        } else {
            cfg.preferredFormat.lowercase().let { if (it in ALLOWED_FORMATS) it else "flac" }
        }
        val now = System.currentTimeMillis()
        val updated = pending.map { entity ->
            pausedOrCancelledIds.remove(entity.id)
            entity.copy(
                format = effectiveFmt,
                quality = cfg.preferredQuality.name,
                status = DownloadJobStatus.QUEUED.name,
                progress = 0f,
                message = "Queued on device",
                errorMessage = null,
                updatedAtMs = now
            )
        }
        downloadDao.upsertJobs(updated)
        startOnDeviceQueue()
        refreshDeviceNetworkStatus()
        updated.size
    }

    suspend fun retryAllFailed(): Int = resumeAllPausedAndFailed()

    suspend fun cancelOrDeleteJob(jobId: String) = withContext(Dispatchers.IO) {
        pausedOrCancelledIds.add(jobId)
        onDeviceAcquirer.cancelAcquisition(jobId)
        downloadDao.deleteJob(jobId)
        runCatching { File(context.filesDir, "rex_dl_work/$jobId").deleteRecursively() }
        refreshDeviceNetworkStatus()
    }

    suspend fun clearFinished() = withContext(Dispatchers.IO) {
        downloadDao.clearFinishedJobs()
        refreshDeviceNetworkStatus()
    }

    internal fun closeForTest() {
        pauseAllBarrier = true
        activeQueueJob?.cancel()
        activeQueueJob = null
        scope.cancel()
    }

    suspend fun syncAllFromBackend() = processPendingQueue()

    private fun isTransientNetworkError(e: Exception): Boolean {
        if (e is UnknownHostException || e is SocketTimeoutException || e is ConnectException || e is IOException) {
            return true
        }
        val m = e.message.orEmpty().lowercase()
        return "timed out" in m || "timeout" in m || "unable to resolve host" in m ||
            "connection reset" in m || "429" in m || "503" in m || "temporarily unavailable" in m
    }

    private fun buildTrackKey(title: String, artist: String, spotifyTrackId: String?): String {
        val sid = spotifyTrackId?.trim().orEmpty()
        if (SPOTIFY_TRACK_ID_REGEX.matches(sid)) {
            return "sid:$sid"
        }
        val cleanTitle = title.lowercase()
            .replace(Regex("""\([^)]*\)|\[[^]]*]"""), "")
            .replace(Regex("""[^a-z0-9]"""), "")
        val cleanArtist = artist.lowercase().replace(Regex("""[^a-z0-9]"""), "")
        return "txt:${cleanArtist}::${cleanTitle}"
    }

    companion object {
        private const val MAX_CONCURRENT_ON_DEVICE = 2
        private val SPOTIFY_TRACK_ID_REGEX = Regex("^[A-Za-z0-9]{15,30}$")
        private val ALLOWED_FORMATS = setOf("flac", "mp3")
        private val ACTIVE_STATUS_NAMES = setOf(
            DownloadJobStatus.QUEUED.name,
            DownloadJobStatus.MATCHING.name,
            DownloadJobStatus.DOWNLOADING.name,
            DownloadJobStatus.PROCESSING.name
        )
        private val RUNNING_STATUS_NAMES = setOf(
            DownloadJobStatus.MATCHING.name,
            DownloadJobStatus.DOWNLOADING.name,
            DownloadJobStatus.PROCESSING.name
        )
    }
}
