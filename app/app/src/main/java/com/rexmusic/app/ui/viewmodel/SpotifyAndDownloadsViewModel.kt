package com.rexmusic.app.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.error.RexUserNotice
import com.rexmusic.app.data.downloader.DownloadRepository
import com.rexmusic.app.data.downloader.ParsedUnifiedLink
import com.rexmusic.app.data.downloader.ResolvedUnifiedLink
import com.rexmusic.app.data.downloader.UnifiedLinkParser
import com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager
import com.rexmusic.app.data.media.DeezerApiEngine
import com.rexmusic.app.data.media.DeezerTrackSearchHit
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyImportProgress
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyPkceAuthManager
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloadJob
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.DownloaderHealthStatus
import com.rexmusic.app.domain.model.DownloaderServerConfig
import com.rexmusic.app.domain.model.SpotifyPlaylist
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.SpotifyUserSession
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import com.rexmusic.app.domain.model.YouTubeImportProgress
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import com.rexmusic.app.service.DownloadWorker
import com.rexmusic.app.service.YouTubeAuthKeepAliveService
import com.rexmusic.app.ui.components.YouTubeBrowserCapturePayload
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SpotifyAndDownloadsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val spotifyAuth: SpotifyPkceAuthManager,
    private val spotifyRepo: SpotifyImportRepository,
    private val spotifyLifecycle: SpotifySessionLifecycleManager,
    private val spotifySource: com.rexmusic.app.data.spotify.SpotifySource,
    private val spotifyValidationEngine: com.rexmusic.app.data.spotify.SpotifySyncValidationEngine,
    private val youtubeRepo: YouTubeMusicRepository,
    private val downloadRepo: DownloadRepository,
    private val libraryRepo: LibraryRepository,
    private val prefsRepo: UserPreferencesRepository,
    private val deezerApiEngine: DeezerApiEngine
) : ViewModel() {

    val spotifyClientId: StateFlow<String> = prefsRepo.preferences
        .map { it.spotifyClientId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val spotifySession: StateFlow<SpotifyUserSession> = prefsRepo.preferences
        .map { it.spotifySession }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SpotifyUserSession())

    val spotifyReloginNotice: StateFlow<RexUserNotice?> = spotifyLifecycle.reloginNotice
    val spotifyDiagnosticReport: StateFlow<com.rexmusic.app.data.spotify.SpotifyDiagnosticReport> =
        spotifyValidationEngine.report
    val hasBuiltInSpotifyClientId: Boolean = spotifyAuth.hasBuiltInClientId()

    private val _linkPreview = MutableStateFlow<ResolvedUnifiedLink?>(null)
    val linkPreview: StateFlow<ResolvedUnifiedLink?> = _linkPreview.asStateFlow()

    private val _isResolvingLink = MutableStateFlow(false)
    val isResolvingLink: StateFlow<Boolean> = _isResolvingLink.asStateFlow()

    private val _linkValidationError = MutableStateFlow<String?>(null)
    val linkValidationError: StateFlow<String?> = _linkValidationError.asStateFlow()

    private var linkPreviewJob: Job? = null

    val spotifyPlaylists: StateFlow<List<SpotifyPlaylist>> = spotifyRepo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val spotifyCandidates: StateFlow<List<SpotifyTrackCandidate>> = spotifyRepo.allCandidates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val importProgress: StateFlow<SpotifyImportProgress> = spotifyRepo.importProgress

    val youtubeSession: StateFlow<YouTubeMusicAccountSession> = prefsRepo.preferences
        .map { it.youtubeMusicSession }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), YouTubeMusicAccountSession())

    val pendingYouTubeAuth: StateFlow<PendingYouTubeAuthState> = prefsRepo.preferences
        .map { it.pendingYouTubeAuth }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PendingYouTubeAuthState())

    val youtubePlaylists: StateFlow<List<YouTubePlaylist>> = youtubeRepo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val youtubeCandidates: StateFlow<List<YouTubeTrackCandidate>> = youtubeRepo.candidates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val youtubeImportProgress: StateFlow<YouTubeImportProgress> = youtubeRepo.importProgress

    private val _youtubeAuthInFlight = MutableStateFlow(false)
    val youtubeAuthInFlight: StateFlow<Boolean> = _youtubeAuthInFlight.asStateFlow()

    private val _youtubeAuthError = MutableStateFlow<String?>(null)
    val youtubeAuthError: StateFlow<String?> = _youtubeAuthError.asStateFlow()

    private val _showYouTubeLoginDialog = MutableStateFlow(false)
    val showYouTubeLoginDialog: StateFlow<Boolean> = _showYouTubeLoginDialog.asStateFlow()

    val downloaderConfig: StateFlow<DownloaderServerConfig> = prefsRepo.preferences
        .map { it.downloaderConfig }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloaderServerConfig())

    val downloaderHealth: StateFlow<DownloaderHealthStatus> = downloadRepo.healthStatus

    val downloadJobs: StateFlow<List<DownloadJob>> = downloadRepo.jobs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _downloadStartedPulse = MutableStateFlow(0L)
    val downloadStartedPulse: StateFlow<Long> = _downloadStartedPulse.asStateFlow()

    private val _deezerSearchHits = MutableStateFlow<List<DeezerTrackSearchHit>>(emptyList())
    val deezerSearchHits: StateFlow<List<DeezerTrackSearchHit>> = _deezerSearchHits.asStateFlow()

    private val _deezerResultsVisible = MutableStateFlow(false)
    val deezerResultsVisible: StateFlow<Boolean> = _deezerResultsVisible.asStateFlow()

    private val _selectedDeezerHitIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedDeezerHitIds: StateFlow<Set<Long>> = _selectedDeezerHitIds.asStateFlow()

    val deezerHitDuplicateFlags: StateFlow<Map<Long, String>> = combine(
        _deezerSearchHits,
        libraryRepo.allTracks,
        downloadRepo.jobs
    ) { hits: List<DeezerTrackSearchHit>, localTracks: List<Track>, jobsList: List<DownloadJob> ->
        if (hits.isEmpty()) return@combine emptyMap()
        val activeJobKeys = jobsList
            .filter { it.status != DownloadJobStatus.CANCELLED && it.status != DownloadJobStatus.FAILED }
            .map {
                LibraryMetadataEngine.normalizeMatchKey(it.title) + "|" +
                    LibraryMetadataEngine.normalizeMatchKey(LibraryMetadataEngine.extractPrimaryArtist(it.artist))
            }
            .toSet()

        buildMap {
            for (hit in hits) {
                val cand = SpotifyTrackCandidate(
                    spotifyTrackId = "deezer_${hit.deezerTrackId}",
                    playlistSpotifyId = "",
                    positionInPlaylist = 0,
                    title = hit.title,
                    artist = hit.artist,
                    album = hit.album,
                    durationMs = hit.durationMs,
                    artworkUrl = hit.artworkUrl
                )
                val localMatch = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(cand, localTracks)
                if (localMatch.matchedTrack != null) {
                    put(hit.deezerTrackId, "In Library")
                    continue
                }
                val key = LibraryMetadataEngine.normalizeMatchKey(hit.title) + "|" +
                    LibraryMetadataEngine.normalizeMatchKey(LibraryMetadataEngine.extractPrimaryArtist(hit.artist))
                if (key in activeJobKeys) {
                    put(hit.deezerTrackId, "In Queue")
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    private val _isDeezerSearching = MutableStateFlow(false)
    val isDeezerSearching: StateFlow<Boolean> = _isDeezerSearching.asStateFlow()

    private val _deezerSearchError = MutableStateFlow<String?>(null)
    val deezerSearchError: StateFlow<String?> = _deezerSearchError.asStateFlow()

    private var deezerSearchJob: Job? = null

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun saveSpotifyClientId(clientId: String) {
        val trimmed = clientId.trim()
        viewModelScope.launch {
            prefsRepo.setSpotifyClientId(trimmed)
            _statusBanner.value = if (trimmed.isBlank()) {
                "Spotify Client ID cleared"
            } else {
                "Spotify Client ID saved"
            }
        }
    }

    fun connectSpotify(activityContext: Context, clientIdOverride: String? = null) {
        viewModelScope.launch {
            _statusBanner.value = null
            if (clientIdOverride != null) {
                val trimmed = clientIdOverride.trim()
                if (trimmed != spotifyClientId.value.trim()) {
                    prefsRepo.setSpotifyClientId(trimmed)
                }
            }
            val res = spotifyAuth.launchAuthorizationFlow(activityContext, forceShowDialog = false)
            res.onFailure { err ->
                _statusBanner.value = err.message ?: "Unable to launch Spotify OAuth"
            }
        }
    }

    fun handleSpotifyCallback(uri: Uri) {
        viewModelScope.launch {
            _statusBanner.value = null
            val res = spotifyAuth.handleRedirectCallback(uri)
            res.onSuccess { name ->
                prefsRepo.setActiveOnlineSource("SPOTIFY")
                prefsRepo.setOnlineModeEnabled(true)
                _statusBanner.value = "Connected Spotify: $name — syncing your library..."
                // Sync library directly (avoids back-to-back multi-probe 429 burst right after OAuth)
                if (!importProgress.value.isImporting) {
                    spotifyRepo.syncLibraryMetadata(includeLikedSongs = true).onSuccess { count ->
                        _statusBanner.value = "Synced $count Spotify songs"
                    }.onFailure { err ->
                        if (!err.message.isNullOrBlank()) _statusBanner.value = err.message
                    }
                }
            }.onFailure { err ->
                if (!err.message.isNullOrBlank()) {
                    _statusBanner.value = err.message
                }
            }
        }
    }

    fun disconnectSpotify() {
        viewModelScope.launch {
            spotifySource.clearCachedSession()
            spotifyRepo.resetProgressState()
            spotifyValidationEngine.resetOnDisconnect()
            spotifyAuth.disconnect()
            _statusBanner.value = "Disconnected Spotify account"
        }
    }

    fun syncSpotifyLibrary() {
        if (importProgress.value.isImporting) return
        viewModelScope.launch {
            val report = spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true)
            if (report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.SETUP_BLOCKED ||
                report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NEEDS_REAUTH ||
                report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NETWORK_OFFLINE
            ) {
                _statusBanner.value = report.summary
                return@launch
            }
            val res = spotifyRepo.syncLibraryMetadata(includeLikedSongs = true)
            res.onFailure { err ->
                _statusBanner.value = err.message
            }
        }
    }

    fun runSpotifyConnectionCheck() {
        viewModelScope.launch {
            val report = spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = true)
            if (report.summary.isNotBlank()) _statusBanner.value = report.summary
        }
    }

    fun rematchSpotifyWithLocal() {
        viewModelScope.launch {
            spotifyRepo.rematchAgainstLocalLibrary()
            _statusBanner.value = "Re-matched Spotify tracks against local library"
        }
    }

    fun setPlaylistSelected(spotifyId: String, selected: Boolean) {
        viewModelScope.launch { spotifyRepo.setPlaylistSelected(spotifyId, selected) }
    }

    fun setAllPlaylistsSelected(selected: Boolean) {
        viewModelScope.launch { spotifyRepo.setAllPlaylistsSelected(selected) }
    }

    fun setCandidateApproved(candidateId: Long, approved: Boolean) {
        viewModelScope.launch { spotifyRepo.setCandidateApproved(candidateId, approved) }
    }

    fun setCandidatesApproved(candidateIds: List<Long>, approved: Boolean) {
        viewModelScope.launch { spotifyRepo.setCandidatesApproved(candidateIds, approved) }
    }

    fun setAllDisplayedCandidatesApproved(
        filterPlaylistId: String?,
        enabledPlaylistIds: Set<String>,
        approved: Boolean
    ) {
        viewModelScope.launch {
            when {
                filterPlaylistId != null ->
                    spotifyRepo.setUnmatchedCandidatesApprovedForPlaylists(listOf(filterPlaylistId), approved)
                enabledPlaylistIds.isNotEmpty() ->
                    spotifyRepo.setUnmatchedCandidatesApprovedForPlaylists(enabledPlaylistIds.toList(), approved)
                else ->
                    spotifyRepo.setAllUnmatchedCandidatesApproved(approved)
            }
        }
    }

    fun enqueueSelectedPlaylists(playlistIds: Set<String>) {
        if (playlistIds.isEmpty()) {
            _statusBanner.value = "Select at least 1 playlist before tapping Add Selected to Queue."
            return
        }
        viewModelScope.launch {
            val res = downloadRepo.enqueueSelectedPlaylistsReport(playlistIds)
            res.onSuccess { report ->
                if (report.queuedCount > 0) {
                    DownloadWorker.enqueue(appContext)
                }
                if (report.queuedCount > 0 || report.pausedCount > 0) {
                    _downloadStartedPulse.value += 1L
                }
                val prefix = report.collectionTitle?.let { "$it: " } ?: ""
                val fmt = downloaderConfig.value.preferredFormat.uppercase()
                _statusBanner.value = buildString {
                    when {
                        report.queuedCount > 0 ->
                            append("Download started — ${prefix}${report.queuedCount} tracks queued ($fmt). Opening Download Queue.")
                        report.pausedCount > 0 ->
                            append("Queued ${prefix}${report.pausedCount} offline tracks ($fmt). Opening Download Queue.")
                        else ->
                            append("${prefix}All tracks in selected playlists are already in your Library or Queue.")
                    }
                    if (report.alreadyInLibraryCount > 0) {
                        append(" • ${report.alreadyInLibraryCount} already in Library")
                    }
                    if (report.skippedDuplicateCount > 0) {
                        append(" • ${report.skippedDuplicateCount} already in Queue")
                    }
                }
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Unable to queue selected playlists"
            }
        }
    }

    fun enqueueApprovedTracks(
        candidates: List<SpotifyTrackCandidate>,
        selectedPlaylistName: String? = null
    ) {
        viewModelScope.launch {
            val selectedToQueue = candidates.filter { it.approvedForDownload && it.matchedLocalTrackId == null }
            if (candidates.none { it.approvedForDownload }) {
                _statusBanner.value = "Select at least 1 song from Selected Songs before tapping Download."
                return@launch
            }
            val report = downloadRepo.enqueueApprovedSpotifyCandidatesReport(
                candidates = candidates,
                collectionTitle = selectedPlaylistName
            )
            if (report.queuedCount > 0) {
                DownloadWorker.enqueue(appContext)
            }
            if (report.queuedCount > 0 || report.pausedCount > 0) {
                _downloadStartedPulse.value += 1L
                val prefix = report.collectionTitle?.let { "$it: " } ?: ""
                val fmt = downloaderConfig.value.preferredFormat.uppercase()
                _statusBanner.value = when {
                    report.queuedCount > 0 ->
                        "Download started — ${prefix}${report.queuedCount} tracks queued ($fmt). Opening Download Queue."
                    else ->
                        "Queued ${report.pausedCount} offline tracks ($fmt). Opening Download Queue."
                }
            } else if (selectedToQueue.isEmpty() && candidates.all { it.matchedLocalTrackId != null }) {
                _statusBanner.value = "All selected songs are already in your local Library."
            } else {
                _statusBanner.value = "Selected songs are already queued or in your local Library."
            }
        }
    }

    fun setPreferredDownloadFormat(format: String) {
        val normalized = format.lowercase().takeIf { it == "flac" || it == "mp3" } ?: "flac"
        viewModelScope.launch {
            prefsRepo.updateDownloaderConfig { cur ->
                cur.copy(
                    preferredFormat = normalized,
                    preferredQuality = if (normalized == "flac") DownloadAudioQuality.HIGH else cur.preferredQuality
                )
            }
        }
    }

    fun setPreferredDownloadQuality(quality: DownloadAudioQuality) {
        viewModelScope.launch {
            prefsRepo.updateDownloaderConfig { cur ->
                cur.copy(
                    preferredQuality = quality,
                    preferredFormat = if (quality == DownloadAudioQuality.LOW) "mp3" else cur.preferredFormat
                )
            }
        }
    }

    fun searchDeezerTop10(title: String, artist: String = "", album: String = "") {
        val t = title.trim()
        val a = artist.trim()
        val alb = album.trim()
        if (t.isBlank() && a.isBlank() && alb.isBlank()) {
            _deezerSearchError.value = "Enter a song name, artist, or album to search."
            return
        }
        deezerSearchJob?.cancel()
        deezerSearchJob = viewModelScope.launch {
            if (!downloadRepo.isNetworkConnected()) {
                _deezerResultsVisible.value = true
                _isDeezerSearching.value = false
                _deezerSearchHits.value = emptyList()
                _selectedDeezerHitIds.value = emptySet()
                _deezerSearchError.value = "No internet connection — connect to Wi-Fi or mobile data to search tracks."
                return@launch
            }
            _deezerResultsVisible.value = true
            _isDeezerSearching.value = true
            _deezerSearchError.value = null
            _selectedDeezerHitIds.value = emptySet()
            val result = deezerApiEngine.searchTracksFuzzy(
                rawTitle = t,
                rawArtist = a,
                rawAlbum = alb,
                limit = 10
            )
            val top10 = result.hits.take(10)
            _deezerSearchHits.value = top10
            _isDeezerSearching.value = false
            _deezerSearchError.value = when {
                result.errorMessage != null -> result.errorMessage
                top10.isEmpty() -> "No matching tracks found for that search. Try a different spelling or fewer fields."
                else -> null
            }
        }
    }

    fun toggleDeezerHitSelection(deezerTrackId: Long) {
        val cur = _selectedDeezerHitIds.value.toMutableSet()
        if (!cur.add(deezerTrackId)) {
            cur.remove(deezerTrackId)
        }
        _selectedDeezerHitIds.value = cur
    }

    fun selectAllDeezerHits() {
        val dupFlags = deezerHitDuplicateFlags.value
        val nonDupIds = _deezerSearchHits.value
            .filter { it.deezerTrackId !in dupFlags }
            .map { it.deezerTrackId }
            .toSet()
        _selectedDeezerHitIds.value = if (nonDupIds.isNotEmpty()) {
            nonDupIds
        } else {
            _deezerSearchHits.value.map { it.deezerTrackId }.toSet()
        }
    }

    fun deselectAllDeezerHits() {
        _selectedDeezerHitIds.value = emptySet()
    }

    fun closeDeezerSearchResults() {
        deezerSearchJob?.cancel()
        _isDeezerSearching.value = false
        _deezerResultsVisible.value = false
        _deezerSearchHits.value = emptyList()
        _selectedDeezerHitIds.value = emptySet()
        _deezerSearchError.value = null
    }

    fun enqueueSelectedDeezerHits() {
        val chosenIds = _selectedDeezerHitIds.value
        val selectedHits = _deezerSearchHits.value.filter { it.deezerTrackId in chosenIds }
        if (selectedHits.isEmpty()) {
            _statusBanner.value = "Select at least 1 song from the search results to download."
            return
        }
        viewModelScope.launch {
            val report = downloadRepo.enqueueDeezerSearchHitsReport(selectedHits)
            if (report.queuedCount > 0) {
                DownloadWorker.enqueue(appContext)
            }
            if (report.queuedCount > 0 || report.pausedCount > 0) {
                _downloadStartedPulse.value += 1L
                closeDeezerSearchResults()
            }
            val fmt = downloaderConfig.value.preferredFormat.uppercase()
            _statusBanner.value = buildString {
                when {
                    report.queuedCount > 0 -> append("Download started — ${report.queuedCount} track(s) queued ($fmt)")
                    report.pausedCount > 0 -> append("Queued ${report.pausedCount} track(s) (waiting for internet)")
                    else -> append("No new tracks queued")
                }
                if (report.alreadyInLibraryCount > 0) {
                    append(" • ${report.alreadyInLibraryCount} already in Library")
                }
                if (report.skippedDuplicateCount > 0) {
                    append(" • ${report.skippedDuplicateCount} already in Queue")
                }
            }
        }
    }

    fun checkBackendHealth() {
        viewModelScope.launch { downloadRepo.checkHealth() }
    }

    fun enqueueManualDownload(title: String, artist: String = "", album: String = "") {
        viewModelScope.launch {
            val res = downloadRepo.enqueueTrackDownload(title = title, artist = artist, album = album)
            res.onSuccess { job ->
                DownloadWorker.enqueue(appContext)
                _downloadStartedPulse.value += 1L
                _statusBanner.value = "Download started — ${job.title} (${job.artist})"
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Could not add $title to queue"
            }
        }
    }

    fun onLinkInputChanged(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            linkPreviewJob?.cancel()
            _isResolvingLink.value = false
            _linkPreview.value = null
            _linkValidationError.value = null
            return
        }
        val parsed = UnifiedLinkParser.parse(trimmed)
        if (parsed == null && !UnifiedLinkParser.isShortSpotifyUrl(trimmed)) {
            _linkPreview.value = null
            _linkValidationError.value = null
            return
        }
        if (_linkPreview.value?.parsed?.originalInput == trimmed) return
        inspectShareLink(trimmed)
    }

    fun inspectShareLink(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return
        linkPreviewJob?.cancel()
        linkPreviewJob = viewModelScope.launch {
            _isResolvingLink.value = true
            _linkValidationError.value = null
            val res = downloadRepo.previewShareLink(trimmed)
            _isResolvingLink.value = false
            res.onSuccess { resolved ->
                _linkPreview.value = resolved
                _linkValidationError.value = null
            }.onFailure { err ->
                _linkPreview.value = null
                _linkValidationError.value = err.message
                    ?: "We couldn’t open that link. Make sure it’s a valid public Spotify, YouTube Music, or YouTube link."
            }
        }
    }

    fun clearLinkPreview() {
        linkPreviewJob?.cancel()
        _isResolvingLink.value = false
        _linkPreview.value = null
        _linkValidationError.value = null
    }

    fun checkSpotifySessionOnForeground() {
        viewModelScope.launch {
            spotifyAuth.checkSessionOnForeground()
        }
    }

    fun enqueueSpotifyShareLink(shareUrl: String) {
        viewModelScope.launch {
            val cachedPreview = _linkPreview.value?.takeIf {
                it.parsed.originalInput.trim() == shareUrl.trim() ||
                    it.parsed.canonicalUrl.trim() == shareUrl.trim()
            }
            _isResolvingLink.value = cachedPreview == null
            _linkValidationError.value = null
            val res = downloadRepo.enqueueUnifiedShareLink(shareUrl, preResolved = cachedPreview)
            _isResolvingLink.value = false
            res.onSuccess { report ->
                val storageErr = report.collectionTitle?.takeIf { it.startsWith("INSUFFICIENT_STORAGE:") }
                    ?.removePrefix("INSUFFICIENT_STORAGE:")
                if (storageErr != null) {
                    _linkValidationError.value = storageErr
                    _statusBanner.value = storageErr
                    return@onSuccess
                }
                _linkPreview.value = null
                if (report.queuedCount > 0) {
                    DownloadWorker.enqueue(appContext)
                }
                if (report.queuedCount > 0 || report.pausedCount > 0) {
                    _downloadStartedPulse.value += 1L
                }
                val titlePrefix = report.collectionTitle?.let { "$it: " } ?: ""
                val msg = buildString {
                    when {
                        report.queuedCount > 0 -> append("Download started — ${titlePrefix}${report.queuedCount} tracks downloading")
                        report.pausedCount > 0 -> append("${titlePrefix}Queued ${report.pausedCount} tracks (waiting for internet)")
                        else -> append("${titlePrefix}Everything here is already saved locally")
                    }
                    if (report.alreadyInLibraryCount > 0) {
                        append(" • ${report.alreadyInLibraryCount} already in library")
                    }
                    if (report.skippedDuplicateCount > 0) {
                        append(" • ${report.skippedDuplicateCount} already in queue")
                    }
                }
                _statusBanner.value = msg
            }.onFailure { err ->
                val msg = err.message ?: "We couldn’t open that link. Make sure it’s valid and public."
                _linkValidationError.value = msg
                _statusBanner.value = msg
            }
        }
    }

    fun enqueuePlaylistFromDownloads(spotifyPlaylistId: String, playlistName: String) {
        viewModelScope.launch {
            val res = downloadRepo.enqueuePlaylistById(spotifyPlaylistId, playlistName)
            res.onSuccess { report ->
                if (report.queuedCount > 0) DownloadWorker.enqueue(appContext)
                if (report.queuedCount > 0 || report.pausedCount > 0) {
                    _downloadStartedPulse.value += 1L
                }
                _statusBanner.value = when {
                    report.queuedCount > 0 -> "Download started — $playlistName: ${report.queuedCount} tracks queued"
                    report.pausedCount > 0 -> "$playlistName: Saved ${report.pausedCount} offline tracks to queue"
                    else -> "$playlistName: All tracks already in library or queue"
                }
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Unable to queue playlist"
            }
        }
    }

    fun pauseDownload(jobId: String) {
        viewModelScope.launch { downloadRepo.pauseJob(jobId) }
    }

    fun pauseAllDownloads() {
        viewModelScope.launch {
            DownloadWorker.cancel(appContext)
            val count = downloadRepo.pauseAllActive()
            if (count > 0) _statusBanner.value = "Paused all $count active/queued downloads at once"
        }
    }

    fun deleteEntireDownloadQueue() {
        viewModelScope.launch {
            DownloadWorker.cancel(appContext)
            val count = downloadRepo.deleteEntireQueue()
            _statusBanner.value = if (count > 0) {
                "Deleted entire download queue ($count items removed)"
            } else {
                "Download queue is already empty"
            }
        }
    }

    fun resumeAllDownloads() {
        viewModelScope.launch {
            val resumed = downloadRepo.resumeAllPausedAndFailed()
            if (resumed > 0) {
                DownloadWorker.enqueue(appContext)
                _statusBanner.value = "Resumed $resumed tracks on device"
            } else if (!downloadRepo.isNetworkConnected()) {
                _statusBanner.value = "No internet connection — connect to Wi-Fi or mobile data to resume"
            }
        }
    }

    fun retryAllFailedDownloads() = resumeAllDownloads()

    fun retryDownload(jobId: String) {
        viewModelScope.launch {
            val res = downloadRepo.resumeOrRetryJob(jobId)
            res.onSuccess {
                DownloadWorker.enqueue(appContext)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "No internet connection — tap Retry once online"
            }
        }
    }

    fun cancelOrDeleteDownload(jobId: String) {
        viewModelScope.launch { downloadRepo.cancelOrDeleteJob(jobId) }
    }

    fun syncDownloadsNow() {
        viewModelScope.launch {
            downloadRepo.checkHealth()
            downloadRepo.resumeAllPausedAndFailed()
            DownloadWorker.enqueue(appContext)
        }
    }

    fun clearFinishedDownloads() {
        viewModelScope.launch { downloadRepo.clearFinished() }
    }

    fun openYouTubeLoginDialog(clearCookies: Boolean = false) {
        _youtubeAuthError.value = null
        _showYouTubeLoginDialog.value = true
        YouTubeAuthKeepAliveService.start(appContext)
        viewModelScope.launch {
            prefsRepo.startPendingYouTubeAuth(
                sourceScreen = PendingYouTubeAuthState.SOURCE_DOWNLOADS,
                clearCookies = clearCookies
            )
        }
    }

    fun restorePendingYouTubeLoginDialog() {
        _showYouTubeLoginDialog.value = true
        YouTubeAuthKeepAliveService.start(appContext)
    }

    fun updatePendingYouTubeAuthUrl(url: String) {
        viewModelScope.launch {
            prefsRepo.updatePendingYouTubeAuthUrl(url)
        }
    }

    fun markPendingYouTubeCookiesCleared() {
        viewModelScope.launch {
            prefsRepo.clearPendingYouTubeCookiesFlag()
        }
    }

    fun closeYouTubeLoginDialog() {
        _youtubeAuthInFlight.value = false
        _youtubeAuthError.value = null
        _showYouTubeLoginDialog.value = false
        YouTubeAuthKeepAliveService.stop(appContext)
        viewModelScope.launch {
            prefsRepo.clearPendingYouTubeAuth()
        }
    }

    @Volatile
    private var youtubeAutoProbeInFlight = false

    fun tryAutoVerifyYouTubeBrowserSession(
        payload: YouTubeBrowserCapturePayload,
        onAuthenticated: () -> Unit = {}
    ) {
        if (_youtubeAuthInFlight.value || youtubeAutoProbeInFlight) return
        youtubeAutoProbeInFlight = true
        viewModelScope.launch {
            try {
                val res = youtubeRepo.completeLoginFromBrowserCapture(
                    rawCookieInput = payload.cookieHeader,
                    visitorData = payload.visitorData,
                    clientVersion = payload.clientVersion,
                    dataSyncId = payload.dataSyncId,
                    authUserIndex = payload.authUserIndex
                )
                if (res.isSuccess) {
                    _youtubeAuthError.value = null
                    YouTubeAuthKeepAliveService.stop(appContext)
                    _showYouTubeLoginDialog.value = false
                    val session = res.getOrNull()
                    _statusBanner.value = "Verified & saved: ${session?.displayName ?: "YouTube Music"} — auto-syncing library..."
                    onAuthenticated()
                    ensureYouTubeAutoSync(forceRefresh = true)
                }
            } finally {
                youtubeAutoProbeInFlight = false
            }
        }
    }

    fun completeYouTubeBrowserLogin(payload: YouTubeBrowserCapturePayload) {
        if (_youtubeAuthInFlight.value) return
        viewModelScope.launch {
            _youtubeAuthInFlight.value = true
            _youtubeAuthError.value = null
            val res = youtubeRepo.completeLoginFromBrowserCapture(
                rawCookieInput = payload.cookieHeader,
                visitorData = payload.visitorData,
                clientVersion = payload.clientVersion,
                dataSyncId = payload.dataSyncId,
                authUserIndex = payload.authUserIndex
            )
            _youtubeAuthInFlight.value = false
            res.onSuccess { acct ->
                _showYouTubeLoginDialog.value = false
                _youtubeAuthError.value = null
                YouTubeAuthKeepAliveService.stop(appContext)
                _statusBanner.value = "Account verified & saved: ${acct.displayName} — auto-syncing library..."
                ensureYouTubeAutoSync(forceRefresh = true)
            }.onFailure { err ->
                _youtubeAuthError.value = err.message ?: "Could not verify your YouTube Music Google session."
            }
        }
    }

    override fun onCleared() {
        YouTubeAuthKeepAliveService.stop(appContext)
        super.onCleared()
    }

    fun ensureYouTubeAutoSync(forceRefresh: Boolean = false) {
        if (youtubeImportProgress.value.isSyncing) return
        viewModelScope.launch {
            val res = youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = forceRefresh)
            res.onSuccess { count ->
                if (forceRefresh && count > 0) {
                    _statusBanner.value = "Auto-synced $count tracks from YouTube Music"
                }
            }.onFailure { err ->
                val msg = err.message
                if (!msg.isNullOrBlank() && (forceRefresh || msg.contains("expired", ignoreCase = true) || msg.contains("reconnect", ignoreCase = true))) {
                    _statusBanner.value = msg
                }
            }
        }
    }

    fun disconnectYouTubeAccount() {
        viewModelScope.launch {
            youtubeRepo.disconnect()
            _statusBanner.value = "Signed out of YouTube Music"
        }
    }

    fun setYouTubePlaylistSelected(youtubePlaylistId: String, selected: Boolean) {
        viewModelScope.launch { youtubeRepo.setPlaylistSelected(youtubePlaylistId, selected) }
    }

    fun setAllYouTubePlaylistsSelected(selected: Boolean) {
        viewModelScope.launch { youtubeRepo.setAllPlaylistsSelected(selected) }
    }

    fun setYouTubeCandidateSelected(candidateId: String, selected: Boolean) {
        viewModelScope.launch { youtubeRepo.setCandidateSelected(candidateId, selected) }
    }

    fun setAllYouTubeCandidatesSelected(playlistId: String?, selected: Boolean) {
        viewModelScope.launch { youtubeRepo.setCandidatesSelectedForPlaylist(playlistId, selected) }
    }

    fun enqueueYouTubePlaylist(youtubePlaylistId: String, playlistName: String) {
        viewModelScope.launch {
            val res = downloadRepo.enqueueYouTubePlaylistById(youtubePlaylistId, playlistName)
            res.onSuccess { report ->
                if (report.queuedCount > 0) DownloadWorker.enqueue(appContext)
                if (report.queuedCount > 0 || report.pausedCount > 0) {
                    _downloadStartedPulse.value += 1L
                }
                _statusBanner.value = formatBatchEnqueueMessage(playlistName, report)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Unable to queue YouTube Music playlist"
            }
        }
    }

    fun enqueueSelectedYouTubePlaylists(playlistIds: Set<String>) {
        viewModelScope.launch {
            val res = downloadRepo.enqueueYouTubePlaylistsReport(playlistIds)
            res.onSuccess { report ->
                if (report.queuedCount > 0) DownloadWorker.enqueue(appContext)
                if (report.queuedCount > 0 || report.pausedCount > 0) {
                    _downloadStartedPulse.value += 1L
                    youtubeRepo.setAllPlaylistsSelected(false)
                }
                _statusBanner.value = formatBatchEnqueueMessage(report.collectionTitle, report)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Unable to queue selected YouTube Music playlists"
            }
        }
    }

    fun enqueueSelectedYouTubeCandidates(selectedCandidates: List<YouTubeTrackCandidate>) {
        if (selectedCandidates.isEmpty()) {
            _statusBanner.value = "Select at least 1 YouTube Music song to download."
            return
        }
        viewModelScope.launch {
            val res = downloadRepo.enqueueApprovedYouTubeCandidatesReport(
                candidates = selectedCandidates,
                collectionTitle = "YT Music Selection"
            )
            res.onSuccess { report ->
                if (report.queuedCount > 0) DownloadWorker.enqueue(appContext)
                if (report.queuedCount > 0 || report.pausedCount > 0) {
                    _downloadStartedPulse.value += 1L
                    youtubeRepo.setCandidatesSelectedForPlaylist(null, false)
                }
                _statusBanner.value = formatBatchEnqueueMessage(report.collectionTitle, report)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Unable to queue selected tracks"
            }
        }
    }

    private fun formatBatchEnqueueMessage(
        prefix: String?,
        report: com.rexmusic.app.data.downloader.BatchEnqueueReport
    ): String = buildString {
        val label = prefix?.takeIf { it.isNotBlank() }?.let { "$it: " } ?: ""
        when {
            report.queuedCount > 0 -> append("Download started — ${label}${report.queuedCount} tracks queued")
            report.pausedCount > 0 -> append("${label}Saved ${report.pausedCount} offline tracks to queue")
            else -> append("${label}All tracks already in library or queue")
        }
        if (report.alreadyInLibraryCount > 0) {
            append(" • ${report.alreadyInLibraryCount} already in library")
        }
        if (report.skippedDuplicateCount > 0) {
            append(" • ${report.skippedDuplicateCount} already in queue")
        }
    }
}
