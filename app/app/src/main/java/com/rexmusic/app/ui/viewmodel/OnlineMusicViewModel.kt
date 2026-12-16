package com.rexmusic.app.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.downloader.BatchEnqueueReport
import com.rexmusic.app.data.downloader.DownloadRepository
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.OnlineAlbumDetail
import com.rexmusic.app.domain.model.OnlineArtistDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlinePlaylistDetail
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import com.rexmusic.app.service.DownloadWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface OnlineDetailModalState {
    data class Album(val detail: OnlineAlbumDetail) : OnlineDetailModalState
    data class Artist(val detail: OnlineArtistDetail) : OnlineDetailModalState
    data class Playlist(val detail: OnlinePlaylistDetail) : OnlineDetailModalState
}

@HiltViewModel
class OnlineMusicViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val onlineRepo: YouTubeMusicOnlineRepository,
    private val youtubeRepo: com.rexmusic.app.data.youtube.YouTubeMusicRepository,
    private val streamResolver: com.rexmusic.app.audio.streaming.OnlineStreamResolver,
    private val youtubeDao: YouTubeImportDao,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val playbackManager: RexPlaybackManager,
    private val prefsRepo: UserPreferencesRepository
) : ViewModel() {

    val onlineModeEnabled: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.onlineModeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val streamQuality: StateFlow<OnlineStreamQuality> = prefsRepo.preferences
        .map { it.onlineStreamQuality }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OnlineStreamQuality.LOW_DATA)

    val youtubeSession: StateFlow<YouTubeMusicAccountSession> = prefsRepo.preferences
        .map { it.youtubeMusicSession }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), YouTubeMusicAccountSession())

    val homeFeed: StateFlow<OnlineHomeFeed> = onlineRepo.homeFeed
    val isLoadingHome: StateFlow<Boolean> = onlineRepo.isLoadingHome
    val homeError: StateFlow<String?> = onlineRepo.homeError

    val savedAlbums: StateFlow<List<OnlineCatalogCard>> = onlineRepo.savedAlbums
    val savedArtists: StateFlow<List<OnlineCatalogCard>> = onlineRepo.savedArtists

    val syncedYouTubePlaylists: StateFlow<List<YouTubePlaylist>> = youtubeDao.observePlaylists()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncedYouTubeCandidates: StateFlow<List<YouTubeTrackCandidate>> = youtubeDao.observeCandidates()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val deviceFolderTracks: StateFlow<List<Track>> = libraryRepository.allTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchFilter = MutableStateFlow(OnlineSearchFilter.ALL)
    val searchFilter: StateFlow<OnlineSearchFilter> = _searchFilter.asStateFlow()

    private val _searchBundle = MutableStateFlow(OnlineSearchBundle())
    val searchBundle: StateFlow<OnlineSearchBundle> = _searchBundle.asStateFlow()

    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _detailModal = MutableStateFlow<OnlineDetailModalState?>(null)
    val detailModal: StateFlow<OnlineDetailModalState?> = _detailModal.asStateFlow()

    private val _isLoadingDetail = MutableStateFlow(false)
    val isLoadingDetail: StateFlow<Boolean> = _isLoadingDetail.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    init {
        viewModelScope.launch {
            var isFirstEmission = true
            youtubeRepo.sessionEpoch.collect {
                if (isFirstEmission) {
                    isFirstEmission = false
                    return@collect
                }
                streamResolver.clearAll()
                playbackManager.clearOnlineSessionPlayback()
                _searchBundle.value = com.rexmusic.app.domain.model.OnlineSearchBundle()
                _searchSuggestions.value = emptyList()
                _searchError.value = null
                _detailModal.value = null
                if (onlineModeEnabled.value) {
                    onlineRepo.loadOnlineHome(forceRefresh = true)
                }
            }
        }

        viewModelScope.launch {
            onlineModeEnabled.collect { online ->
                if (online) {
                    onlineRepo.loadOnlineHome(forceRefresh = false)
                }
            }
        }

        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            combine(_searchQuery, _searchFilter) { q, f -> q.trim() to f }
                .debounce(320L)
                .distinctUntilChanged()
                .collect { (q, f) ->
                    if (!onlineModeEnabled.value) return@collect
                    runSearchInternal(q, f)
                }
        }

        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            _searchQuery
                .map { it.trim() }
                .debounce(220L)
                .distinctUntilChanged()
                .collect { q ->
                    if (!onlineModeEnabled.value || q.length < 2) {
                        _searchSuggestions.value = emptyList()
                    } else {
                        _searchSuggestions.value = onlineRepo.fetchSearchSuggestions(q)
                    }
                }
        }
    }

    fun refreshOnlineHome(forceRefresh: Boolean = true) {
        viewModelScope.launch {
            onlineRepo.loadOnlineHome(forceRefresh = forceRefresh)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        if (query.isBlank()) {
            _searchSuggestions.value = emptyList()
            _searchError.value = null
            if (_searchFilter.value == OnlineSearchFilter.DEVICE_FOLDER) {
                viewModelScope.launch { runSearchInternal("", OnlineSearchFilter.DEVICE_FOLDER) }
            } else {
                _searchBundle.value = OnlineSearchBundle()
            }
        }
    }

    fun updateSearchFilter(filter: OnlineSearchFilter) {
        _searchFilter.value = filter
        viewModelScope.launch {
            runSearchInternal(_searchQuery.value.trim(), filter)
        }
    }

    fun submitSearchNow() {
        viewModelScope.launch {
            _searchSuggestions.value = emptyList()
            runSearchInternal(_searchQuery.value.trim(), _searchFilter.value)
        }
    }

    private suspend fun runSearchInternal(query: String, filter: OnlineSearchFilter) {
        if (query.isBlank() && filter != OnlineSearchFilter.DEVICE_FOLDER) {
            _searchBundle.value = OnlineSearchBundle()
            _searchError.value = null
            _isSearching.value = false
            return
        }
        _isSearching.value = true
        _searchError.value = null
        onlineRepo.searchOnline(query, filter).onSuccess { bundle ->
            _searchBundle.value = bundle
        }.onFailure { err ->
            _searchError.value = err.message ?: "Search failed"
        }
        _isSearching.value = false
    }

    fun playCatalogTracks(tracks: List<OnlineCatalogTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val playable = tracks.map { it.toPlayableStreamTrack() }
        playbackManager.playTracks(playable, startIndex)
    }

    fun playSingleTrackWithRadio(track: OnlineCatalogTrack) {
        playbackManager.playTracks(listOf(track.toPlayableStreamTrack()), 0)
        viewModelScope.launch {
            onlineRepo.fetchWatchRadioTracks(track.videoId).onSuccess { nextTracks ->
                if (nextTracks.isNotEmpty() &&
                    playbackManager.uiState.value.currentTrack?.resolvedYoutubeVideoId == track.videoId
                ) {
                    nextTracks.take(15).forEach { nextItem ->
                        playbackManager.addToQueue(nextItem.toPlayableStreamTrack())
                    }
                }
            }
        }
    }

    fun startOnlineRadioMix() {
        val feed = homeFeed.value
        val pool = (feed.historyTracks +
            feed.shelves.flatMap { shelf -> shelf.items.mapNotNull { it.track } })
            .distinctBy { it.videoId }
        if (pool.isNotEmpty()) {
            playCatalogTracks(pool.shuffled(), 0)
        } else {
            val local = deviceFolderTracks.value
            if (local.isNotEmpty()) {
                playbackManager.playTracks(local.shuffled(), 0)
            } else {
                refreshOnlineHome(forceRefresh = true)
            }
        }
    }

    fun openCatalogCard(card: OnlineCatalogCard) {
        when (card.itemType) {
            OnlineItemType.SONG, OnlineItemType.VIDEO -> {
                val track = card.track ?: card.videoId?.let { vid ->
                    OnlineCatalogTrack(
                        videoId = vid,
                        title = card.title,
                        artist = card.subtitle.substringBefore(" • ").ifBlank { "YouTube Music" },
                        durationMs = card.durationMs,
                        artworkUrl = card.artworkUrl
                    )
                }
                if (track != null) playSingleTrackWithRadio(track)
            }
            OnlineItemType.ALBUM -> card.browseId?.let { openAlbumDetail(it, card.artworkUrl) }
            OnlineItemType.ARTIST -> card.browseId?.let { openArtistDetail(it, card.artworkUrl) }
            OnlineItemType.PLAYLIST -> (card.browseId ?: card.playlistId)?.let { openPlaylistDetail(it, card.artworkUrl) }
        }
    }

    fun openAlbumDetail(browseId: String, fallbackArtworkUrl: String? = null) {
        viewModelScope.launch {
            _isLoadingDetail.value = true
            onlineRepo.fetchAlbumDetail(browseId).onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                val repaired = detail.copy(
                    artworkUrl = resolvedArt,
                    tracks = detail.tracks.map { tr ->
                        if (tr.artworkUrl.isNullOrBlank() && !resolvedArt.isNullOrBlank()) {
                            tr.copy(artworkUrl = resolvedArt)
                        } else tr
                    }
                )
                _detailModal.value = OnlineDetailModalState.Album(repaired)
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Failed to load album"
            }
            _isLoadingDetail.value = false
        }
    }

    fun openArtistDetail(channelId: String, fallbackArtworkUrl: String? = null) {
        viewModelScope.launch {
            _isLoadingDetail.value = true
            onlineRepo.fetchArtistDetail(channelId).onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                _detailModal.value = OnlineDetailModalState.Artist(detail.copy(artworkUrl = resolvedArt))
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Failed to load artist"
            }
            _isLoadingDetail.value = false
        }
    }

    fun openArtistByName(rawArtist: String, rawAlbumArtist: String = "") {
        viewModelScope.launch {
            _isLoadingDetail.value = true
            onlineRepo.resolveAndFetchArtistByName(rawArtist, rawAlbumArtist)
                .onSuccess { detail ->
                    _detailModal.value = OnlineDetailModalState.Artist(detail)
                }
                .onFailure { err ->
                    _statusMessage.value = err.message ?: "Could not open artist page"
                }
            _isLoadingDetail.value = false
        }
    }

    fun openPlaylistDetail(browseId: String, fallbackArtworkUrl: String? = null) {
        viewModelScope.launch {
            _isLoadingDetail.value = true
            onlineRepo.fetchPlaylistDetail(browseId).onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                val repaired = detail.copy(
                    artworkUrl = resolvedArt,
                    tracks = detail.tracks.map { tr ->
                        if (tr.artworkUrl.isNullOrBlank() && !resolvedArt.isNullOrBlank()) {
                            tr.copy(artworkUrl = resolvedArt)
                        } else tr
                    }
                )
                _detailModal.value = OnlineDetailModalState.Playlist(repaired)
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Failed to load playlist"
            }
            _isLoadingDetail.value = false
        }
    }

    fun playSyncedYouTubePlaylist(playlistId: String, candidates: List<YouTubeTrackCandidate>, startIndex: Int = 0) {
        val list = candidates.filter { it.playlistId == playlistId }.sortedBy { it.positionInPlaylist }
        if (list.isEmpty()) return
        val localMap = deviceFolderTracks.value.associateBy { it.id }
        val playable = list.map { cand ->
            val matchedLocal = cand.matchedLocalTrackId?.let { id -> localMap[id] }
            OnlineCatalogTrack(
                videoId = cand.videoId,
                title = cand.title,
                artist = cand.artist,
                album = cand.album,
                durationMs = cand.durationMs,
                artworkUrl = cand.artworkUrl,
                matchedLocalTrackId = matchedLocal?.id,
                isLocalDownloaded = matchedLocal?.isDownloadedFile == true,
                localFolderName = matchedLocal?.folderName
            ).toPlayableStreamTrack()
        }
        playbackManager.playTracks(playable, startIndex)
    }

    fun enqueueNext(track: OnlineCatalogTrack) {
        playbackManager.playNext(track.toPlayableStreamTrack())
        _statusMessage.value = "\"${track.title}\" queued next"
    }

    fun addToQueue(track: OnlineCatalogTrack) {
        playbackManager.addToQueue(track.toPlayableStreamTrack())
        _statusMessage.value = "Added \"${track.title}\" to queue"
    }

    fun downloadCatalogTrack(track: OnlineCatalogTrack) {
        viewModelScope.launch {
            val res = downloadRepository.enqueueTrackDownload(
                title = track.title,
                artist = track.artist,
                album = track.album,
                artworkUrl = track.artworkUrl,
                spotifyTrackId = track.videoId
            )
            res.onSuccess {
                DownloadWorker.enqueue(appContext)
                _statusMessage.value = "Queued \"${track.title}\" for download"
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Could not queue download"
            }
        }
    }

    fun downloadCatalogPlaylist(playlistTitle: String, tracks: List<OnlineCatalogTrack>) {
        if (tracks.isEmpty()) {
            _statusMessage.value = "No downloadable tracks in \"$playlistTitle\"."
            return
        }
        viewModelScope.launch {
            val playlistKey = "ytm_pl_${playlistTitle.hashCode()}"
            val candidates = tracks.mapIndexed { idx, tr ->
                YouTubeTrackCandidate(
                    id = "${playlistKey}_${tr.videoId}_$idx",
                    playlistId = playlistKey,
                    positionInPlaylist = idx,
                    videoId = tr.videoId,
                    title = tr.title,
                    artist = tr.artist,
                    album = tr.album,
                    durationMs = tr.durationMs,
                    artworkUrl = tr.artworkUrl,
                    matchedLocalTrackId = tr.matchedLocalTrackId,
                    matchStatus = if (tr.matchedLocalTrackId != null) MatchStatus.EXACT_LOCAL else MatchStatus.READY_TO_DOWNLOAD
                )
            }
            val report = downloadRepository.enqueueApprovedYouTubeCandidatesReport(
                candidates = candidates,
                collectionTitle = playlistTitle
            ).getOrElse { err ->
                _statusMessage.value = err.message ?: "Failed to queue playlist downloads"
                return@launch
            }
            if (report.queuedCount > 0) {
                DownloadWorker.enqueue(appContext)
            }
            _statusMessage.value = formatPlaylistDownloadStatus(playlistTitle, report)
        }
    }

    fun downloadSyncedYouTubePlaylist(playlistId: String, playlistTitle: String, tracks: List<OnlineCatalogTrack>) {
        viewModelScope.launch {
            val report = downloadRepository.enqueueYouTubePlaylistById(playlistId, playlistTitle).getOrElse {
                downloadCatalogPlaylist(playlistTitle, tracks)
                return@launch
            }
            if (report.queuedCount > 0) {
                DownloadWorker.enqueue(appContext)
            }
            _statusMessage.value = formatPlaylistDownloadStatus(playlistTitle, report)
        }
    }

    private fun formatPlaylistDownloadStatus(title: String, report: BatchEnqueueReport): String = buildString {
        when {
            report.queuedCount > 0 -> append("Queued ${report.queuedCount} tracks from \"$title\"")
            report.pausedCount > 0 -> append("Paused ${report.pausedCount} tracks from \"$title\" (waiting for internet)")
            report.alreadyInLibraryCount > 0 -> append("All tracks from \"$title\" are already downloaded")
            else -> append("No new tracks queued from \"$title\"")
        }
        if (report.skippedDuplicateCount > 0) {
            append(" (${report.skippedDuplicateCount} already in queue)")
        }
    }

    fun dismissDetailModal() {
        _detailModal.value = null
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}
