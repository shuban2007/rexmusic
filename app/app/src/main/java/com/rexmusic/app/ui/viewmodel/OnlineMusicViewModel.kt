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
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.ArtistSummary
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.OnlineAlbumDetail
import com.rexmusic.app.domain.model.OnlineArtistDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineCollectionKind
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlinePlaylistDetail
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.SavedOnlineCollection
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import com.rexmusic.app.service.DownloadWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import javax.inject.Inject

sealed interface OnlineDetailModalState {
    data class Album(val detail: OnlineAlbumDetail) : OnlineDetailModalState
    data class Playlist(val detail: OnlinePlaylistDetail) : OnlineDetailModalState
}

@HiltViewModel
class OnlineMusicViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val onlineRepo: YouTubeMusicOnlineRepository,
    private val youtubeRepo: com.rexmusic.app.data.youtube.YouTubeMusicRepository,
    private val spotifySource: com.rexmusic.app.data.spotify.SpotifySource,
    private val spotifySyncRepo: com.rexmusic.app.data.spotify.SpotifySyncRepository,
    private val spotifyAudioBridge: com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge,
    private val spotifyImportRepo: com.rexmusic.app.data.spotify.SpotifyImportRepository,
    private val spotifyValidationEngine: com.rexmusic.app.data.spotify.SpotifySyncValidationEngine,
    private val spotifyDao: com.rexmusic.app.data.dao.SpotifyImportDao,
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

    val activeOnlineSource: StateFlow<String> = prefsRepo.preferences
        .map { it.activeOnlineSource }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "YOUTUBE_MUSIC")

    val spotifySession: StateFlow<com.rexmusic.app.domain.model.SpotifyUserSession> = prefsRepo.preferences
        .map { it.spotifySession }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.rexmusic.app.domain.model.SpotifyUserSession())

    val streamQuality: StateFlow<OnlineStreamQuality> = prefsRepo.preferences
        .map { it.onlineStreamQuality }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OnlineStreamQuality.HIGH_AAC)

    val youtubeSession: StateFlow<YouTubeMusicAccountSession> = prefsRepo.preferences
        .map { it.youtubeMusicSession }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), YouTubeMusicAccountSession())

    private val _spotifyHomeFeed = MutableStateFlow(OnlineHomeFeed())
    private val _isLoadingSpotifyHome = MutableStateFlow(false)
    private val _spotifyHomeError = MutableStateFlow<String?>(null)

    val homeFeed: StateFlow<OnlineHomeFeed> = combine(
        activeOnlineSource,
        onlineRepo.homeFeed,
        _spotifyHomeFeed
    ) { source, ytFeed, spFeed ->
        if (source == "SPOTIFY") spFeed else ytFeed
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OnlineHomeFeed())

    val isLoadingHome: StateFlow<Boolean> = combine(
        activeOnlineSource,
        onlineRepo.isLoadingHome,
        _isLoadingSpotifyHome
    ) { source, ytLoading, spLoading ->
        if (source == "SPOTIFY") spLoading else ytLoading
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val homeError: StateFlow<String?> = combine(
        activeOnlineSource,
        onlineRepo.homeError,
        _spotifyHomeError
    ) { source, ytErr, spErr ->
        if (source == "SPOTIFY") spErr else ytErr
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val savedAlbums: StateFlow<List<OnlineCatalogCard>> = combine(
        activeOnlineSource,
        onlineRepo.savedAlbums,
        spotifySource.savedAlbums
    ) { source, ytAlb, spAlb ->
        if (source == "SPOTIFY") spAlb else ytAlb
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedArtists: StateFlow<List<OnlineCatalogCard>> = combine(
        activeOnlineSource,
        onlineRepo.savedArtists,
        spotifySource.followedArtists
    ) { source, ytArt, spArt ->
        if (source == "SPOTIFY") spArt else ytArt
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val spotifyRecency: StateFlow<com.rexmusic.app.data.spotify.SpotifyRecencyIndex> =
        spotifySource.recencyIndex

    val syncedSpotifyPlaylists: StateFlow<List<com.rexmusic.app.domain.model.SpotifyPlaylist>> =
        spotifyImportRepo.playlists
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncedSpotifyCandidates: StateFlow<List<com.rexmusic.app.domain.model.SpotifyTrackCandidate>> =
        spotifyImportRepo.allCandidates
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val spotifyImportProgress: StateFlow<com.rexmusic.app.data.spotify.SpotifyImportProgress> =
        spotifyImportRepo.importProgress

    val spotifyDiagnosticReport: StateFlow<com.rexmusic.app.data.spotify.SpotifyDiagnosticReport> =
        spotifyValidationEngine.report

    val spotifyCooldownUntilMs: StateFlow<Long> =
        com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.globalCooldownUntilMsFlow

    fun switchToYouTubeMusic() {
        viewModelScope.launch {
            prefsRepo.setActiveOnlineSource("YOUTUBE_MUSIC")
            prefsRepo.setOnlineModeEnabled(true)
        }
    }

    val ytImportProgress: StateFlow<com.rexmusic.app.domain.model.YouTubeImportProgress> =
        youtubeRepo.importProgress

    val syncedYouTubePlaylists: StateFlow<List<YouTubePlaylist>> = youtubeDao.observePlaylists()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncedYouTubeCandidates: StateFlow<List<YouTubeTrackCandidate>> = youtubeDao.observeCandidates()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val deviceFolderTracks: StateFlow<List<Track>> = libraryRepository.allTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val localArtistsSnapshotFlow: StateFlow<List<ArtistSummary>> = libraryRepository.artists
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

    private var homeLoadJob: kotlinx.coroutines.Job? = null
    private var detailLoadJob: kotlinx.coroutines.Job? = null
    private var artistLoadJob: kotlinx.coroutines.Job? = null
    private val trackAlbumBrowseIdCache = ConcurrentHashMap<String, String>()
    private val trackAlbumCacheOrder = ConcurrentLinkedQueue<String>()
    private val _detailModal = MutableStateFlow<OnlineDetailModalState?>(null)
    val detailModal: StateFlow<OnlineDetailModalState?> = _detailModal.asStateFlow()

    private val _isLoadingDetail = MutableStateFlow(false)
    val isLoadingDetail: StateFlow<Boolean> = _isLoadingDetail.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val activeSpotifyTrackLikes = spotifySession
        .map { it.spotifyUserId }
        .distinctUntilChanged()
        .flatMapLatest { spAccountId -> spotifySyncRepo.observeActiveTrackLikes(spAccountId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val likedSnapshot: StateFlow<com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedStateSnapshot> = combine(
        spotifySession.map { it.spotifyUserId }.distinctUntilChanged(),
        syncedYouTubeCandidates,
        spotifyImportRepo.allCandidates,
        activeSpotifyTrackLikes
    ) { spAccountId, ytList, spCandidates, spSyncLikes ->
        val likedCandidates = spCandidates.filter {
            it.playlistSpotifyId == com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
        }
        val pendingRemoveIds = spSyncLikes
            .filter { it.syncState == com.rexmusic.app.data.spotify.SpotifySyncState.PENDING_REMOVE.name }
            .map { it.trackId }
            .toSet()
        com.rexmusic.app.domain.library.LikedStateSyncEngine.buildSnapshot(
            spotifyAccountId = spAccountId,
            spotifyCandidateRefs = likedCandidates.map {
                com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                    id = it.spotifyTrackId,
                    title = it.title,
                    artist = it.artist,
                    durationMs = it.durationMs
                )
            },
            spotifySyncedOrPendingAddRefs = spSyncLikes
                .filter { it.syncState != com.rexmusic.app.data.spotify.SpotifySyncState.PENDING_REMOVE.name }
                .map {
                    com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                        id = it.trackId,
                        title = it.title,
                        artist = it.artist,
                        durationMs = it.durationMs
                    )
                },
            spotifyPendingRemoveIds = pendingRemoveIds,
            youtubeLikedRefs = ytList
                .filter { it.playlistId == com.rexmusic.app.data.youtube.YouTubeMusicRepository.YTM_LIKED_SONGS_ID }
                .map {
                    com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                        id = it.videoId,
                        title = it.title,
                        artist = it.artist,
                        durationMs = it.durationMs
                    )
                }
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedStateSnapshot.EMPTY
    )

    val likedVideoIds: StateFlow<Set<String>> = likedSnapshot
        .map { snap ->
            buildSet {
                addAll(snap.youtubeIds)
                snap.spotifyIds.forEach { add("sp:$it") }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun isOnlineTrackLiked(track: OnlineCatalogTrack): Boolean {
        val snap = likedSnapshot.value
        return if (track.videoId.startsWith("sp:")) {
            com.rexmusic.app.domain.library.LikedStateSyncEngine.isSpotifyTrackLiked(
                snapshot = snap,
                rawTrackId = track.videoId,
                title = track.title,
                artist = track.artist,
                durationMs = track.durationMs
            )
        } else {
            com.rexmusic.app.domain.library.LikedStateSyncEngine.isYouTubeTrackLiked(
                snapshot = snap,
                rawVideoId = track.videoId,
                title = track.title,
                artist = track.artist,
                durationMs = track.durationMs
            )
        }
    }

    val pinnedAlbums: StateFlow<Map<String, Long>> = prefsRepo.preferences
        .map { it.pinnedAlbums }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val pinnedArtists: StateFlow<Map<String, Long>> = prefsRepo.preferences
        .map { it.pinnedArtists }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val pinnedYtPlaylists: StateFlow<Map<String, Long>> = prefsRepo.preferences
        .map { it.pinnedYtPlaylists }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val favoriteAlbumKeys: StateFlow<Set<String>> = prefsRepo.preferences
        .map { it.favoriteAlbumKeys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favoritePlaylistKeys: StateFlow<Set<String>> = prefsRepo.preferences
        .map { it.favoritePlaylistKeys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val subscribedArtists: StateFlow<Set<String>> = prefsRepo.preferences
        .map { it.subscribedArtists }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val savedOnlineCollections: StateFlow<List<SavedOnlineCollection>> = prefsRepo.preferences
        .map { it.savedOnlineCollections }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val artistBackStack = ArrayDeque<OnlineArtistDetail>()
    private var lastArtistRequestChannelId: String? = null
    private var lastArtistRequestName: String? = null
    private var lastArtistRequestAlbumArtist: String = ""
    private var lastArtistRequestFallbackArt: String? = null

    private val _artistScreenState = MutableStateFlow<OnlineArtistDetail?>(null)
    val artistScreenState: StateFlow<OnlineArtistDetail?> = _artistScreenState.asStateFlow()

    private val _isLoadingArtist = MutableStateFlow(false)
    val isLoadingArtist: StateFlow<Boolean> = _isLoadingArtist.asStateFlow()

    private val _artistError = MutableStateFlow<String?>(null)
    val artistError: StateFlow<String?> = _artistError.asStateFlow()

    private val _artistLoadingHint = MutableStateFlow<Pair<String, String?>?>(null)
    val artistLoadingHint: StateFlow<Pair<String, String?>?> = _artistLoadingHint.asStateFlow()

    private val _artistAllSongsExpanded = MutableStateFlow(false)
    val artistAllSongsExpanded: StateFlow<Boolean> = _artistAllSongsExpanded.asStateFlow()

    private val _artistAllSongsList = MutableStateFlow<List<OnlineCatalogTrack>>(emptyList())
    val artistAllSongsList: StateFlow<List<OnlineCatalogTrack>> = _artistAllSongsList.asStateFlow()

    private val _isLoadingAllArtistSongs = MutableStateFlow(false)
    val isLoadingAllArtistSongs: StateFlow<Boolean> = _isLoadingAllArtistSongs.asStateFlow()

    private val _canPopArtistHistory = MutableStateFlow(false)
    val canPopArtistHistory: StateFlow<Boolean> = _canPopArtistHistory.asStateFlow()

    private val _artistNavigationNonce = MutableStateFlow(0L)
    val artistNavigationNonce: StateFlow<Long> = _artistNavigationNonce.asStateFlow()

    val artistLocalTracks: StateFlow<List<Track>> = combine(
        _artistScreenState,
        deviceFolderTracks
    ) { artistDetail, localAll ->
        val artistName = artistDetail?.name?.trim().orEmpty()
        if (artistName.isBlank()) emptyList()
        else LibraryMetadataEngine.tracksForArtist(localAll, artistName)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val artistLocalAlbums: StateFlow<List<AlbumSummary>> = artistLocalTracks
        .map { tracks -> LibraryMetadataEngine.buildAlbums(tracks) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            runCatching {
                val persistedCd = prefsRepo.getSpotifyRateLimitedUntilMs()
                if (persistedCd > 0L) {
                    com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.hydrateGlobalCooldown(persistedCd)
                }
            }
        }
        viewModelScope.launch {
            runCatching {
                spotifySource.attachDiskCacheDir(appContext.filesDir)
                spotifySource.hydrateDiskCacheIfAvailable()
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
            }
        }
        viewModelScope.launch {
            spotifySyncRepo.syncErrorEvents.collect { msg ->
                if (msg.isNotBlank()) _statusMessage.value = msg
            }
        }
        viewModelScope.launch {
            spotifySyncRepo.likeMutatedEvents.collect {
                likedFollowUpSyncJob?.cancel()
                likedFollowUpSyncJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(1_800L)
                    validateSpotifyLikedSongs(forceFull = false)
                }
            }
        }
        viewModelScope.launch {
            spotifySession.collect { sess ->
                runCatching {
                    if (sess.isConnected && !sess.needsReauth) {
                        com.rexmusic.app.service.SpotifyInboundSyncWorker.schedulePeriodic(appContext)
                    } else {
                        com.rexmusic.app.service.SpotifyInboundSyncWorker.cancelPeriodic(appContext)
                    }
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                }
            }
        }
        viewModelScope.launch {
            spotifySource.cachedHomeFeed.collect { feed ->
                _spotifyHomeFeed.value = feed
            }
        }
        viewModelScope.launch {
            runCatching { youtubeRepo.validateAndReconcileAccountIsolation() }
        }
        viewModelScope.launch {
            var isFirstEmission = true
            youtubeRepo.sessionEpoch.collect {
                if (isFirstEmission) {
                    isFirstEmission = false
                    return@collect
                }
                homeLoadJob?.cancel()
                detailLoadJob?.cancel()
                artistLoadJob?.cancel()
                onlineRepo.clearOnlineSessionCaches()
                streamResolver.clearAll()
                if (activeOnlineSource.value != "SPOTIFY") {
                    playbackManager.clearOnlineSessionPlayback()
                }
                _searchBundle.value = com.rexmusic.app.domain.model.OnlineSearchBundle()
                _searchSuggestions.value = emptyList()
                _searchError.value = null
                _detailModal.value = null
                artistBackStack.clear()
                _canPopArtistHistory.value = false
                _artistScreenState.value = null
                _artistError.value = null
                _artistAllSongsExpanded.value = false
                _artistAllSongsList.value = emptyList()
                if (onlineModeEnabled.value && activeOnlineSource.value != "SPOTIFY") {
                    homeLoadJob = viewModelScope.launch {
                        onlineRepo.loadOnlineHome(forceRefresh = true)
                    }
                }
            }
        }

        viewModelScope.launch {
            spotifyImportRepo.syncEpoch.collect { epoch ->
                if (epoch > 0L) {
                    loadSpotifyHomeInternal(forceRefresh = false)
                }
            }
        }

        viewModelScope.launch {
            combine(onlineModeEnabled, activeOnlineSource) { online, source -> online to source }
                .distinctUntilChanged()
                .collect { (online, source) ->
                    if (!online) return@collect
                    if (source == "SPOTIFY") {
                        viewModelScope.launch { onlineRepo.warmUpPublicVisitorData() }
                        loadSpotifyHomeInternal(forceRefresh = false)
                    } else {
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
                    if (!onlineModeEnabled.value || q.length < 2 || activeOnlineSource.value == "SPOTIFY") {
                        _searchSuggestions.value = emptyList()
                    } else {
                        _searchSuggestions.value = onlineRepo.fetchSearchSuggestions(q)
                    }
                }
        }
    }

    private suspend fun loadSpotifyHomeInternal(forceRefresh: Boolean) {
        val activeCdSec = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds()
        if (activeCdSec > 0 && _spotifyHomeFeed.value.shelves.isEmpty()) {
            _spotifyHomeError.value = com.rexmusic.app.core.error.RexErrorTranslator.spotifyCooldownNotice(activeCdSec).message
            _isLoadingSpotifyHome.value = false
            return
        }
        _isLoadingSpotifyHome.value = true
        _spotifyHomeError.value = null
        spotifySource.loadHomeFeed(forceRefresh = forceRefresh).onSuccess { feed ->
            _spotifyHomeFeed.value = feed
        }.onFailure { err ->
            _spotifyHomeError.value = err.message ?: "Couldn't load your Spotify feed right now."
        }
        _isLoadingSpotifyHome.value = false
    }

    fun syncSpotifyLibrary() {
        if (spotifyImportRepo.importProgress.value.isImporting) return
        val activeCdSec = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds()
        if (activeCdSec > 0) {
            val msg = com.rexmusic.app.core.error.RexErrorTranslator.spotifyCooldownNotice(activeCdSec).message
            _spotifyHomeError.value = msg
            _statusMessage.value = msg
            return
        }
        viewModelScope.launch {
            _spotifyHomeError.value = null
            val report = spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true)
            if (report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.SETUP_BLOCKED ||
                report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NEEDS_REAUTH ||
                report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NETWORK_OFFLINE
            ) {
                _spotifyHomeError.value = report.summary
                _statusMessage.value = report.summary
                return@launch
            }
            spotifyImportRepo.syncLibraryMetadata(includeLikedSongs = true).onSuccess { count ->
                _statusMessage.value = "Synced $count Spotify songs"
                loadSpotifyHomeInternal(forceRefresh = false)
            }.onFailure { err ->
                val msg = err.message ?: "Couldn't sync Spotify library right now."
                _spotifyHomeError.value = msg
                _statusMessage.value = msg
            }
        }
    }

    fun refreshYouTubeLibrary() {
        if (ytImportProgress.value.isSyncing) return
        viewModelScope.launch {
            _statusMessage.value = "Refreshing YouTube Music library..."
            val res = youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = true)
            onlineRepo.refreshSavedAlbumsAndArtists()
            res.onSuccess { count ->
                _statusMessage.value = "Synced $count tracks from YouTube Music"
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Couldn't refresh YouTube Music library."
            }
        }
    }

    fun refreshOnlineHome(forceRefresh: Boolean = true) {
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            if (activeOnlineSource.value == "SPOTIFY") {
                if (forceRefresh && spotifySession.value.isConnected) {
                    val report = spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true)
                    if (report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.SETUP_BLOCKED ||
                        report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NEEDS_REAUTH
                    ) {
                        _spotifyHomeError.value = report.summary
                        return@launch
                    }
                }
                loadSpotifyHomeInternal(forceRefresh = forceRefresh)
            } else {
                onlineRepo.loadOnlineHome(forceRefresh = forceRefresh)
            }
        }
    }

    fun refreshSpotifyHomeIfStale(maxAgeMs: Long = com.rexmusic.app.data.spotify.SpotifySource.HOME_STALE_WINDOW_MS) {
        if (!onlineModeEnabled.value || activeOnlineSource.value != "SPOTIFY") return
        if (_isLoadingSpotifyHome.value) return
        if (spotifySource.isHomeStale(maxAgeMs)) {
            viewModelScope.launch { loadSpotifyHomeInternal(forceRefresh = false) }
        }
    }

    private var playlistArtworkJob: kotlinx.coroutines.Job? = null
    private var likedFollowUpSyncJob: kotlinx.coroutines.Job? = null

    fun validateSpotifyLikedSongs(forceFull: Boolean = false) {
        if (!onlineModeEnabled.value || activeOnlineSource.value != "SPOTIFY") return
        val sess = spotifySession.value
        if (!sess.isConnected || sess.needsReauth) return
        viewModelScope.launch {
            spotifySyncRepo.validateAndSyncLikedSongs(forceFull = forceFull)
        }
    }

    private fun hydrateSpotifyPlaylistArtwork(
        browseId: String,
        spPlaylistId: String,
        playlistCoverUrl: String?,
        tracks: List<com.rexmusic.app.domain.model.SpotifyTrackCandidate>,
        collectionName: String,
        playlistEditable: Boolean,
        canonicalShareUrl: String
    ) {
        val missingIndices = tracks.indices.filter { idx ->
            val art = tracks[idx].artworkUrl
            art.isNullOrBlank() || (!playlistCoverUrl.isNullOrBlank() && art == playlistCoverUrl)
        }
        if (missingIndices.isEmpty()) return
        playlistArtworkJob?.cancel()
        playlistArtworkJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val working = tracks.toMutableList()
            val semaphore = kotlinx.coroutines.sync.Semaphore(8)
            var updatedSinceEmit = 0
            kotlinx.coroutines.coroutineScope {
                missingIndices.take(60).chunked(12).forEach { batch ->
                    val jobs = batch.map { idx ->
                        async {
                            semaphore.withPermit {
                                val t = working[idx]
                                val found = spotifyImportRepo.fetchTrackArtworkViaOembed(t.spotifyTrackId)
                                if (!found.isNullOrBlank()) idx to found else null
                            }
                        }
                    }
                    jobs.awaitAll().filterNotNull().forEach { (idx, url) ->
                        working[idx] = working[idx].copy(artworkUrl = url)
                        playbackManager.updateArtworkBySpotifyId(working[idx].spotifyTrackId, url)
                        updatedSinceEmit++
                    }
                    if (updatedSinceEmit > 0) {
                        updatedSinceEmit = 0
                        val snapshot = working.toList()
                        spotifySource.cachePlaylist(
                            spPlaylistId,
                            com.rexmusic.app.data.spotify.ResolvedSpotifyCollection(
                                collectionId = spPlaylistId,
                                collectionName = collectionName,
                                tracks = snapshot,
                                artworkUrl = playlistCoverUrl,
                                isPlaylist = true
                            )
                        )
                        val cur = _detailModal.value
                        if (cur is OnlineDetailModalState.Playlist && cur.detail.browseId == browseId) {
                            _detailModal.value = OnlineDetailModalState.Playlist(
                                cur.detail.copy(
                                    tracks = snapshot.map { c ->
                                        val cleanArt = c.artworkUrl?.takeUnless { !playlistCoverUrl.isNullOrBlank() && it == playlistCoverUrl }
                                        OnlineCatalogTrack(
                                            videoId = "sp:${c.spotifyTrackId}",
                                            title = c.title,
                                            artist = c.artist,
                                            album = c.album,
                                            durationMs = c.durationMs,
                                            artworkUrl = cleanArt ?: spotifyImportRepo.getCachedTrackArtwork(c.spotifyTrackId),
                                            isrc = c.isrc
                                        )
                                    },
                                    isEditable = playlistEditable,
                                    shareUrl = canonicalShareUrl
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    fun ensureSpotifyLibraryLoaded() {
        if (!onlineModeEnabled.value || activeOnlineSource.value != "SPOTIFY") return
        val sess = spotifySession.value
        if (sess.isConnected && !sess.needsReauth &&
            syncedSpotifyPlaylists.value.isEmpty() &&
            !spotifyImportProgress.value.isImporting &&
            sess.lastSyncedAtMs == 0L
        ) {
            syncSpotifyLibrary()
        }
        viewModelScope.launch {
            spotifySource.ensureLibraryCollectionsLoaded(forceRefresh = false)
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
        val allowed = OnlineSearchFilter.visibleForSource(activeOnlineSource.value == "SPOTIFY")
        val effectiveFilter = if (filter in allowed) filter else {
            _searchFilter.value = OnlineSearchFilter.ALL
            OnlineSearchFilter.ALL
        }
        if (query.isBlank() && effectiveFilter != OnlineSearchFilter.DEVICE_FOLDER) {
            _searchBundle.value = OnlineSearchBundle()
            _searchError.value = null
            _isSearching.value = false
            return
        }
        _isSearching.value = true
        _searchError.value = null
        val res = if (activeOnlineSource.value == "SPOTIFY" && effectiveFilter != OnlineSearchFilter.DEVICE_FOLDER) {
            spotifySource.search(query, effectiveFilter)
        } else {
            onlineRepo.searchOnline(query, effectiveFilter)
        }
        res.onSuccess { bundle ->
            bundle.songs.forEach { cacheTrackAlbumBrowseId(it) }
            bundle.videos.forEach { cacheTrackAlbumBrowseId(it) }
            _searchBundle.value = bundle
        }.onFailure { err ->
            _searchError.value = err.message ?: "Search failed"
        }
        _isSearching.value = false
    }

    fun playCatalogTracks(tracks: List<OnlineCatalogTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        tracks.forEach { cacheTrackAlbumBrowseId(it) }
        // Strict Online/Local isolation: online playlists, mixes, search & artist rows always play online.
        val playable = tracks.map { t ->
            val cachedArt = if (t.videoId.startsWith("sp:") && t.artworkUrl.isNullOrBlank()) {
                spotifyImportRepo.getCachedTrackArtwork(t.videoId)
            } else t.artworkUrl
            t.copy(artworkUrl = cachedArt).toPlayableStreamTrack()
        }
        playbackManager.playTracks(playable, startIndex)
        val missingSp = tracks.filter { it.videoId.startsWith("sp:") && it.artworkUrl.isNullOrBlank() }.take(30)
        if (missingSp.isNotEmpty()) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val sem = kotlinx.coroutines.sync.Semaphore(6)
                missingSp.forEach { t ->
                    launch {
                        sem.withPermit {
                            val spId = t.videoId.removePrefix("sp:")
                            val art = spotifyImportRepo.fetchTrackArtworkViaOembed(spId)
                            if (!art.isNullOrBlank()) {
                                playbackManager.updateArtworkBySpotifyId(spId, art)
                            }
                        }
                    }
                }
            }
        }
    }

    fun playNextUnifiedTrack(track: OnlineCatalogTrack) {
        cacheTrackAlbumBrowseId(track)
        playbackManager.playNext(track.toPlayableStreamTrack())
        _statusMessage.value = "\"${track.title}\" queued next"
    }

    fun addToQueueUnifiedTrack(track: OnlineCatalogTrack) {
        cacheTrackAlbumBrowseId(track)
        playbackManager.addToQueue(track.toPlayableStreamTrack())
        _statusMessage.value = "Added \"${track.title}\" to queue"
    }

    fun playSingleTrackWithRadio(track: OnlineCatalogTrack) {
        cacheTrackAlbumBrowseId(track)
        val playable = track.toPlayableStreamTrack()
        playbackManager.playTracks(listOf(playable), 0)
        if (track.videoId.startsWith("sp:")) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(950L)
                if (playbackManager.uiState.value.currentTrack?.resolvedSpotifyTrackId != playable.resolvedSpotifyTrackId) return@launch
                spotifySource.fetchRadioTracksForTrack(playable).onSuccess { nextTracks ->
                    if (nextTracks.isNotEmpty() &&
                        playbackManager.uiState.value.currentTrack?.resolvedSpotifyTrackId == playable.resolvedSpotifyTrackId
                    ) {
                        nextTracks.forEach { cacheTrackAlbumBrowseId(it) }
                        playbackManager.addAllToQueue(
                            nextTracks.take(15).map { it.toPlayableStreamTrack() },
                            markAsPriority = false
                        )
                    }
                }
            }
            return
        }
        viewModelScope.launch {
            // Yield initial bandwidth briefly so active track extraction & first audio chunk buffer unimpeded
            kotlinx.coroutines.delay(950L)
            if (playbackManager.uiState.value.currentTrack?.resolvedYoutubeVideoId != track.videoId) return@launch
            onlineRepo.fetchWatchRadioTracks(track.videoId).onSuccess { nextTracks ->
                if (nextTracks.isNotEmpty() &&
                    playbackManager.uiState.value.currentTrack?.resolvedYoutubeVideoId == track.videoId
                ) {
                    nextTracks.forEach { cacheTrackAlbumBrowseId(it) }
                    playbackManager.addAllToQueue(
                        nextTracks.take(15).map { it.toPlayableStreamTrack() },
                        markAsPriority = false
                    )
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
        val isSp = activeOnlineSource.value == "SPOTIFY" ||
            card.browseId.orEmpty().startsWith("spotify:") ||
            card.videoId.orEmpty().startsWith("sp:") ||
            card.videoId.orEmpty().startsWith("sp_ep:")
        when (card.itemType) {
            OnlineItemType.SONG, OnlineItemType.VIDEO -> {
                val track = card.track ?: card.videoId?.let { vid ->
                    OnlineCatalogTrack(
                        videoId = vid,
                        title = card.title,
                        artist = card.subtitle.substringBefore(" • ").ifBlank { if (isSp) "Spotify" else "YouTube Music" },
                        durationMs = card.durationMs,
                        artworkUrl = card.artworkUrl,
                        contentType = card.itemType
                    )
                }
                if (track != null) playSingleTrackWithRadio(track)
            }
            OnlineItemType.EPISODE -> {
                val track = card.track ?: card.videoId?.let { vid ->
                    OnlineCatalogTrack(
                        videoId = vid,
                        title = card.title,
                        artist = card.subtitle.substringBefore(" • ").ifBlank { "Podcast" },
                        durationMs = card.durationMs,
                        artworkUrl = card.artworkUrl,
                        contentType = OnlineItemType.EPISODE,
                        showBrowseId = card.browseId
                    )
                }
                if (track != null) {
                    playCatalogTracks(listOf(track), 0)
                } else {
                    card.browseId?.let { openPodcastDetail(it, card.artworkUrl, card.title) }
                }
            }
            OnlineItemType.PODCAST -> {
                val bid = card.browseId ?: card.playlistId
                bid?.let { openPodcastDetail(it, card.artworkUrl, card.title) }
            }
            OnlineItemType.AUDIOBOOK -> {
                card.browseId?.let { openAudiobookDetail(it, card.artworkUrl, card.title) }
            }
            OnlineItemType.ALBUM -> card.browseId?.let { openAlbumDetail(it, card.artworkUrl) }
            OnlineItemType.ARTIST, OnlineItemType.PROFILE -> {
                val ch = card.browseId?.takeIf { it.isNotBlank() }
                if (ch != null) {
                    openArtistDetail(ch, card.artworkUrl, artistNameHint = card.title)
                } else {
                    openArtistByName(card.title, fallbackArtworkUrl = card.artworkUrl)
                }
            }
            OnlineItemType.PLAYLIST -> {
                val bid = card.browseId ?: card.playlistId
                if (bid != null && bid.startsWith("spotify:radio:")) {
                    val parts = bid.removePrefix("spotify:radio:").split(":", limit = 2)
                    val artId = parts.getOrNull(0).orEmpty()
                    val artName = parts.getOrNull(1).orEmpty().ifBlank { card.title.removeSuffix(" Radio") }
                    viewModelScope.launch {
                        _statusMessage.value = "Starting $artName Radio on Spotify..."
                        spotifySource.fetchArtistRadioTracks(artId, artName).onSuccess { list ->
                            playCatalogTracks(list, 0)
                        }.onFailure { err ->
                            _statusMessage.value = err.message ?: "Could not start radio station"
                        }
                    }
                } else {
                    bid?.let { openPlaylistDetail(it, card.artworkUrl, titleHint = card.title) }
                }
            }
        }
    }

    fun openPodcastDetail(browseId: String, fallbackArtworkUrl: String? = null, titleHint: String = "") {
        detailLoadJob?.cancel()
        detailLoadJob = viewModelScope.launch {
            _isLoadingDetail.value = true
            val res = if (browseId.startsWith("spotify:show:")) {
                kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    spotifySource.fetchShowDetail(browseId)
                } ?: Result.failure(IllegalStateException("Podcast details timed out — please retry."))
            } else {
                kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    onlineRepo.fetchPodcastDetail(browseId)
                } ?: Result.failure(IllegalStateException("Podcast details timed out — please retry."))
            }
            res.onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                _detailModal.value = OnlineDetailModalState.Playlist(
                    detail.copy(
                        title = if (detail.title == "Podcast" && titleHint.isNotBlank()) titleHint else detail.title,
                        artworkUrl = resolvedArt,
                        tracks = detail.tracks.map { tr ->
                            if (tr.artworkUrl.isNullOrBlank() && !resolvedArt.isNullOrBlank()) tr.copy(artworkUrl = resolvedArt) else tr
                        }
                    )
                )
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Couldn't load podcast episodes"
            }
            _isLoadingDetail.value = false
        }
    }

    fun openAudiobookDetail(browseId: String, fallbackArtworkUrl: String? = null, titleHint: String = "") {
        detailLoadJob?.cancel()
        detailLoadJob = viewModelScope.launch {
            _isLoadingDetail.value = true
            val res = kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                spotifySource.fetchAudiobookDetail(browseId)
            } ?: Result.failure(IllegalStateException("Audiobook details timed out — please retry."))
            res.onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                _detailModal.value = OnlineDetailModalState.Playlist(
                    detail.copy(
                        title = if (detail.title == "Audiobook" && titleHint.isNotBlank()) titleHint else detail.title,
                        artworkUrl = resolvedArt,
                        tracks = detail.tracks.map { tr ->
                            if (tr.artworkUrl.isNullOrBlank() && !resolvedArt.isNullOrBlank()) tr.copy(artworkUrl = resolvedArt) else tr
                        }
                    )
                )
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Couldn't load audiobook chapters"
            }
            _isLoadingDetail.value = false
        }
    }

    fun openAlbumDetail(browseId: String, fallbackArtworkUrl: String? = null) {
        detailLoadJob?.cancel()
        if (browseId.startsWith("spotify:dz_album:") || browseId.startsWith("spotify:it_album:")) {
            detailLoadJob = viewModelScope.launch {
                _isLoadingDetail.value = true
                val res = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                    if (browseId.startsWith("spotify:it_album:")) {
                        spotifySource.fetchItunesAlbumDetail(browseId)
                    } else {
                        spotifySource.fetchDeezerAlbumDetail(browseId)
                    }
                } ?: Result.failure(IllegalStateException("Album details timed out — please retry."))
                res.onSuccess { detail ->
                    val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                    val repairedTracks = detail.tracks.map { tr ->
                        if (tr.artworkUrl.isNullOrBlank()) tr.copy(artworkUrl = resolvedArt) else tr
                    }
                    repairedTracks.forEach { cacheTrackAlbumBrowseId(it, fallbackBrowseId = browseId) }
                    _detailModal.value = OnlineDetailModalState.Album(
                        detail.copy(
                            artworkUrl = resolvedArt,
                            tracks = repairedTracks
                        )
                    )
                }.onFailure { err ->
                    _statusMessage.value = err.message ?: "Couldn't load album details"
                }
                _isLoadingDetail.value = false
            }
            return
        }
        if (browseId.startsWith("spotify:album:")) {
            detailLoadJob = viewModelScope.launch {
                _isLoadingDetail.value = true
                val res = kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    spotifyImportRepo.resolveShareLinkWithUserToken(browseId)
                        .recoverCatching { spotifyImportRepo.resolveShareLinkAnyMethod(browseId).getOrThrow() }
                } ?: Result.failure(IllegalStateException("Spotify timed out — try again in a moment."))
                res.onSuccess { col ->
                    val resolvedArt = col.artworkUrl ?: fallbackArtworkUrl
                    val tracks = col.tracks.map { c ->
                        OnlineCatalogTrack(
                            videoId = "sp:${c.spotifyTrackId}",
                            title = c.title,
                            artist = c.artist,
                            album = c.album.ifBlank { col.collectionName },
                            albumBrowseId = browseId,
                            durationMs = c.durationMs,
                            artworkUrl = c.artworkUrl ?: resolvedArt,
                            isrc = c.isrc,
                            matchedLocalTrackId = c.matchedLocalTrackId
                        )
                    }
                    tracks.forEach { cacheTrackAlbumBrowseId(it, fallbackBrowseId = browseId) }
                    _detailModal.value = OnlineDetailModalState.Album(
                        OnlineAlbumDetail(
                            browseId = browseId,
                            title = col.collectionName,
                            artist = tracks.firstOrNull()?.artist.orEmpty(),
                            year = col.tracks.firstOrNull()?.releaseYear?.takeIf { it > 0 }?.toString().orEmpty(),
                            artworkUrl = resolvedArt,
                            tracks = tracks
                        )
                    )
                }.onFailure { err ->
                    _statusMessage.value = com.rexmusic.app.core.error.RexErrorTranslator
                        .translateLinkValidationError("Spotify", throwable = err, rawHint = err.message).message
                }
                _isLoadingDetail.value = false
            }
            return
        }
        detailLoadJob = viewModelScope.launch {
            _isLoadingDetail.value = true
            val res = kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                onlineRepo.fetchAlbumDetail(browseId)
            } ?: Result.failure(IllegalStateException("Request timed out — please try again."))
            res.onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl
                val repairedTracks = detail.tracks.map { tr ->
                    if (tr.artworkUrl.isNullOrBlank() && !resolvedArt.isNullOrBlank()) {
                        tr.copy(artworkUrl = resolvedArt)
                    } else tr
                }
                repairedTracks.forEach { cacheTrackAlbumBrowseId(it, fallbackBrowseId = browseId) }
                val repaired = detail.copy(
                    artworkUrl = resolvedArt,
                    tracks = repairedTracks
                )
                _detailModal.value = OnlineDetailModalState.Album(repaired)
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Failed to load album"
            }
            _isLoadingDetail.value = false
        }
    }

    internal fun cacheTrackAlbumBrowseId(track: OnlineCatalogTrack, fallbackBrowseId: String? = null) {
        val albumId = track.albumBrowseId?.trim()?.takeIf { it.isNotBlank() }
            ?: fallbackBrowseId?.trim()?.takeIf { it.isNotBlank() }
            ?: return
        val rawVideoId = track.videoId.trim()
        if (rawVideoId.startsWith("sp:")) {
            val spId = rawVideoId.removePrefix("sp:").trim()
            if (spId.isNotBlank()) putCachedAlbumBrowseId("sp:$spId", albumId)
        } else if (rawVideoId.isNotBlank() && !rawVideoId.startsWith("sp_ep:")) {
            putCachedAlbumBrowseId("yt:$rawVideoId", albumId)
        }
        normalizedTrackAlbumCacheKey(
            artist = track.artist,
            title = track.title,
            album = track.album
        )?.let { putCachedAlbumBrowseId(it, albumId) }
    }

    internal fun lookupCachedAlbumBrowseId(track: Track): String? {
        val candidateKeys = buildList {
            if (track.isSpotifyStream) {
                track.resolvedSpotifyTrackId?.takeIf { it.isNotBlank() }?.let { add("sp:$it") }
            } else {
                track.resolvedYoutubeVideoId?.takeIf { it.isNotBlank() }?.let { add("yt:$it") }
            }
            normalizedTrackAlbumCacheKey(
                artist = track.artist,
                title = track.title,
                album = track.album
            )?.let { add(it) }
            if (track.albumArtist.isNotBlank() && track.albumArtist != track.artist) {
                normalizedTrackAlbumCacheKey(
                    artist = track.albumArtist,
                    title = track.title,
                    album = track.album
                )?.let { add(it) }
            }
        }
        return candidateKeys.firstNotNullOfOrNull { key ->
            val cached = trackAlbumBrowseIdCache[key] ?: return@firstNotNullOfOrNull null
            val validForSource = if (track.isSpotifyStream) {
                cached.startsWith("spotify:")
            } else {
                !cached.startsWith("spotify:")
            }
            cached.takeIf { validForSource }
        }
    }

    internal fun cacheResolvedAlbumBrowseIdForTrack(track: Track, albumBrowseId: String) {
        val cleanId = albumBrowseId.trim()
        if (cleanId.isBlank()) return
        if (track.isSpotifyStream) {
            track.resolvedSpotifyTrackId?.takeIf { it.isNotBlank() }?.let {
                putCachedAlbumBrowseId("sp:$it", cleanId)
            }
        } else {
            track.resolvedYoutubeVideoId?.takeIf { it.isNotBlank() }?.let {
                putCachedAlbumBrowseId("yt:$it", cleanId)
            }
        }
        normalizedTrackAlbumCacheKey(
            artist = track.artist,
            title = track.title,
            album = track.album
        )?.let { putCachedAlbumBrowseId(it, cleanId) }
    }

    private fun putCachedAlbumBrowseId(key: String, browseId: String) {
        if (key.isBlank() || browseId.isBlank()) return
        val previous = trackAlbumBrowseIdCache.put(key, browseId)
        if (previous == null) {
            trackAlbumCacheOrder.offer(key)
            while (trackAlbumBrowseIdCache.size > MAX_TRACK_ALBUM_CACHE_SIZE) {
                val evicted = trackAlbumCacheOrder.poll() ?: break
                trackAlbumBrowseIdCache.remove(evicted)
            }
        }
    }

    private fun normalizedTrackAlbumCacheKey(artist: String, title: String, album: String): String? {
        val normArtist = LibraryMetadataEngine.normalizeMatchKey(
            LibraryMetadataEngine.extractPrimaryArtist(artist)
        )
        val normTitle = LibraryMetadataEngine.normalizeMatchKey(title)
        val normAlbum = LibraryMetadataEngine.normalizeMatchKey(album)
        if (normTitle.isBlank() || normAlbum.isBlank()) return null
        return "meta:$normArtist|$normTitle|$normAlbum"
    }

    internal fun selectBestAlbumMatch(
        albums: List<OnlineCatalogCard>,
        targetAlbum: String,
        targetArtist: String,
        isSpotify: Boolean
    ): OnlineCatalogCard? {
        val eligible = albums.filter { card ->
            val id = card.browseId?.trim().orEmpty()
            if (id.isBlank()) return@filter false
            if (isSpotify) id.startsWith("spotify:") else id.startsWith("MPRE")
        }
        if (eligible.isEmpty()) return null

        val normAlbum = LibraryMetadataEngine.normalizeMatchKey(targetAlbum)
        val normArtist = LibraryMetadataEngine.normalizeMatchKey(targetArtist)

        fun score(card: OnlineCatalogCard): Int {
            val cardTitle = LibraryMetadataEngine.normalizeMatchKey(card.title)
            val cardSubtitle = LibraryMetadataEngine.normalizeMatchKey(card.subtitle)
            val titleScore = when {
                normAlbum.isNotBlank() && cardTitle == normAlbum -> 100
                normAlbum.isNotBlank() && cardTitle.startsWith(normAlbum) -> 75
                normAlbum.isNotBlank() && normAlbum.startsWith(cardTitle) && cardTitle.isNotBlank() -> 65
                normAlbum.isNotBlank() && (cardTitle.contains(normAlbum) || normAlbum.contains(cardTitle)) -> 50
                else -> 0
            }
            val artistScore = when {
                normArtist.isBlank() -> 0
                cardSubtitle.contains(normArtist) -> 30
                else -> 0
            }
            return titleScore + artistScore
        }

        val best = eligible.maxByOrNull { score(it) } ?: return null
        return best.takeIf { score(it) >= 50 }
    }

    fun openAlbumForTrack(track: Track) {
        val albumName = track.album.trim()
        if (albumName.isBlank() || !track.isOnlineStream) return

        val cachedBrowseId = lookupCachedAlbumBrowseId(track)
        if (!cachedBrowseId.isNullOrBlank()) {
            openAlbumDetail(cachedBrowseId, track.artworkUri)
            return
        }

        val isSpotify = track.isSpotifyStream
        if (isSpotify) {
            val activeCdSec = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds()
            if (activeCdSec > 0) {
                _statusMessage.value = com.rexmusic.app.core.error.RexErrorTranslator
                    .spotifyCooldownNotice(activeCdSec).message
                return
            }
        }

        val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(track.artist, track.albumArtist)
            .takeUnless { it.equals("Unknown Artist", ignoreCase = true) }
            .orEmpty()
        val query = listOf(albumName, primaryArtist).filter { it.isNotBlank() }.joinToString(" ")

        detailLoadJob?.cancel()
        detailLoadJob = viewModelScope.launch {
            _isLoadingDetail.value = true
            val searchResult = try {
                if (isSpotify) {
                    spotifySource.search(query, OnlineSearchFilter.ALBUMS)
                } else {
                    onlineRepo.searchOnline(query, OnlineSearchFilter.ALBUMS)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Result.failure(err)
            }

            val matchedId = searchResult.getOrNull()?.let { bundle ->
                selectBestAlbumMatch(
                    albums = bundle.albums,
                    targetAlbum = albumName,
                    targetArtist = primaryArtist,
                    isSpotify = isSpotify
                )?.browseId?.trim()
            }

            if (!matchedId.isNullOrBlank()) {
                cacheResolvedAlbumBrowseIdForTrack(track, matchedId)
                openAlbumDetail(matchedId, track.artworkUri)
                return@launch
            }

            _isLoadingDetail.value = false
            val err = searchResult.exceptionOrNull()
            _statusMessage.value = when {
                isSpotify && err != null -> err.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't open \"$albumName\" on Spotify right now."
                isSpotify -> "Couldn't find \"$albumName\" on Spotify right now."
                err != null -> err.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't find \"$albumName\" on YouTube Music."
                else -> "Album \"$albumName\" wasn't found on YouTube Music."
            }
        }
    }

    fun openArtistDetail(
        channelId: String,
        fallbackArtworkUrl: String? = null,
        pushHistory: Boolean = false,
        artistNameHint: String = ""
    ) {
        if (channelId.startsWith("spotify:dz_artist:")) {
            artistLoadJob?.cancel()
            _detailModal.value = null
            if (!pushHistory) artistBackStack.clear()
            else _artistScreenState.value?.let { existing ->
                if (existing.channelId != channelId) artistBackStack.addLast(existing)
            }
            _canPopArtistHistory.value = artistBackStack.isNotEmpty()
            _artistAllSongsExpanded.value = false
            _artistAllSongsList.value = emptyList()
            _artistError.value = null
            _artistLoadingHint.value = (artistNameHint.ifBlank { "Artist" }) to fallbackArtworkUrl
            _artistScreenState.value = null
            _isLoadingArtist.value = true
            _artistNavigationNonce.value = _artistNavigationNonce.value + 1L
            artistLoadJob = viewModelScope.launch {
                val res = kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    spotifySource.fetchDeezerArtistDetailDirect(channelId, artistNameHint)
                } ?: Result.failure(IllegalStateException("Artist lookup timed out — please retry."))
                res.onSuccess { detail ->
                    _artistLoadingHint.value = null
                    _artistScreenState.value = detail.copy(artworkUrl = detail.artworkUrl ?: fallbackArtworkUrl)
                }.onFailure { err ->
                    _artistLoadingHint.value = null
                    _artistError.value = err.message ?: "Couldn't load artist right now."
                }
                _isLoadingArtist.value = false
            }
            return
        }
        if (channelId.startsWith("spotify:artist:")) {
            artistLoadJob?.cancel()
            _detailModal.value = null
            if (!pushHistory) artistBackStack.clear()
            else _artistScreenState.value?.let { existing ->
                if (existing.channelId != channelId) artistBackStack.addLast(existing)
            }
            _canPopArtistHistory.value = artistBackStack.isNotEmpty()
            _artistAllSongsExpanded.value = false
            _artistAllSongsList.value = emptyList()
            _artistError.value = null
            _artistLoadingHint.value = (artistNameHint.ifBlank { "Artist" }) to fallbackArtworkUrl
            _artistScreenState.value = null
            _isLoadingArtist.value = true
            _artistNavigationNonce.value = _artistNavigationNonce.value + 1L
            artistLoadJob = viewModelScope.launch {
                val res = kotlinx.coroutines.withTimeoutOrNull(13_000L) {
                    spotifySource.fetchArtistDetail(channelId)
                } ?: Result.failure(IllegalStateException("Spotify took too long — please retry."))
                res.onSuccess { detail ->
                    _artistLoadingHint.value = null
                    _artistScreenState.value = detail.copy(artworkUrl = detail.artworkUrl ?: fallbackArtworkUrl)
                }.onFailure { err ->
                    _artistLoadingHint.value = null
                    _artistError.value = err.message ?: "Couldn't load artist right now."
                }
                _isLoadingArtist.value = false
            }
            return
        }
        val cleanChannel = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(channelId)
            ?: channelId.trim()
        if (cleanChannel.isBlank()) {
            if (artistNameHint.isNotBlank()) {
                openArtistByName(artistNameHint, fallbackArtworkUrl = fallbackArtworkUrl, pushHistory = pushHistory)
            }
            return
        }
        _detailModal.value = null
        if (!pushHistory) {
            artistBackStack.clear()
        } else {
            val existing = _artistScreenState.value
            if (existing != null && existing.channelId != cleanChannel) {
                artistBackStack.addLast(existing)
            }
        }
        _canPopArtistHistory.value = artistBackStack.isNotEmpty()
        lastArtistRequestChannelId = cleanChannel
        lastArtistRequestName = artistNameHint.takeIf { it.isNotBlank() }
        lastArtistRequestAlbumArtist = ""
        lastArtistRequestFallbackArt = fallbackArtworkUrl
        _artistAllSongsExpanded.value = false
        _artistAllSongsList.value = emptyList()
        _artistError.value = null

        val cachedArtists = localArtistsSnapshotFlow.value
        val normalizedHint = LibraryMetadataEngine.normalizeMatchKey(artistNameHint)
        val matchedLocalArtist = if (normalizedHint.isNotBlank()) {
            cachedArtists.firstOrNull { LibraryMetadataEngine.normalizeMatchKey(it.artist) == normalizedHint }
        } else null
        val seedArt = fallbackArtworkUrl ?: matchedLocalArtist?.artworkUri

        // In Online Mode, NEVER overwrite the YouTube Music artist page with an old local stub.
        // Show clean YTM loading hero state until the full online artist discography resolves.
        if (onlineModeEnabled.value) {
            _artistLoadingHint.value = (artistNameHint.trim().ifBlank { "Artist" }) to seedArt
            _artistScreenState.value = null
        } else {
            val seedTracks = if (artistNameHint.isNotBlank()) {
                LibraryMetadataEngine.tracksForArtist(deviceFolderTracks.value, artistNameHint)
            } else emptyList()
            val localArtFallback = seedArt ?: seedTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
            val seedAlbums = LibraryMetadataEngine.buildAlbums(seedTracks)
            _artistLoadingHint.value = null
            _artistScreenState.value = if (artistNameHint.isNotBlank()) {
                OnlineArtistDetail(
                    channelId = cleanChannel,
                    name = artistNameHint.trim(),
                    subscribersText = if (seedTracks.isNotEmpty()) "${seedTracks.size} library songs • ${seedAlbums.size} albums" else "",
                    artworkUrl = localArtFallback
                )
            } else null
        }

        _isLoadingArtist.value = true
        _artistNavigationNonce.value = _artistNavigationNonce.value + 1L

        viewModelScope.launch {
            onlineRepo.fetchArtistDetail(cleanChannel, artistNameHint = artistNameHint).onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: fallbackArtworkUrl ?: matchedLocalArtist?.artworkUri
                val resolvedName = detail.name.takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
                    ?: artistNameHint.trim().ifBlank { "Artist" }
                _artistLoadingHint.value = null
                _artistScreenState.value = detail.copy(name = resolvedName, artworkUrl = resolvedArt)
            }.onFailure { err ->
                _artistLoadingHint.value = null
                if (_artistScreenState.value == null) {
                    _artistError.value = err.message ?: "Failed to load artist from YouTube Music"
                }
                _statusMessage.value = err.message ?: "Failed to load artist"
            }
            _isLoadingArtist.value = false
        }
    }

    fun openArtistByName(
        rawArtist: String,
        rawAlbumArtist: String = "",
        fallbackArtworkUrl: String? = null,
        pushHistory: Boolean = false,
        forceFetchOnline: Boolean = false
    ) {
        val cleanName = LibraryMetadataEngine.extractPrimaryArtist(rawArtist, rawAlbumArtist)
            .ifBlank { LibraryMetadataEngine.cleanDisplayText(rawArtist) }
            .ifBlank { rawArtist.trim() }
        if (cleanName.isBlank()) return

        _detailModal.value = null
        if (!pushHistory) {
            artistBackStack.clear()
        } else {
            val existing = _artistScreenState.value
            if (existing != null && !existing.name.equals(cleanName, ignoreCase = true)) {
                artistBackStack.addLast(existing)
            }
        }
        _canPopArtistHistory.value = artistBackStack.isNotEmpty()
        lastArtistRequestChannelId = null
        lastArtistRequestName = cleanName
        lastArtistRequestAlbumArtist = rawAlbumArtist
        lastArtistRequestFallbackArt = fallbackArtworkUrl
        _artistAllSongsExpanded.value = false
        _artistAllSongsList.value = emptyList()
        _artistError.value = null

        val cachedOnlineArtists = savedArtists.value
        val normKey = LibraryMetadataEngine.normalizeMatchKey(cleanName)
        val knownOnlineArtist = cachedOnlineArtists.firstOrNull {
            LibraryMetadataEngine.normalizeMatchKey(it.title) == normKey && !it.browseId.isNullOrBlank()
        }
        val knownLocalArtistArt = localArtistsSnapshotFlow.value.firstOrNull {
            LibraryMetadataEngine.normalizeMatchKey(it.artist) == normKey
        }?.artworkUri
        val knownPortrait = fallbackArtworkUrl ?: knownOnlineArtist?.artworkUrl ?: knownLocalArtistArt

        val isOnlineSession = onlineModeEnabled.value
        if (!isOnlineSession && !forceFetchOnline) {
            val localTracksForArtist = LibraryMetadataEngine.tracksForArtist(deviceFolderTracks.value, cleanName)
            val localAlbumsForArtist = LibraryMetadataEngine.buildAlbums(localTracksForArtist)
            val localPortrait = knownPortrait ?: localTracksForArtist.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
            _artistLoadingHint.value = null
            _artistScreenState.value = OnlineArtistDetail(
                channelId = knownOnlineArtist?.browseId.orEmpty(),
                name = cleanName,
                subscribersText = if (localTracksForArtist.isNotEmpty()) {
                    "${localTracksForArtist.size} songs • ${localAlbumsForArtist.size} albums"
                } else "Local Library Artist",
                artworkUrl = localPortrait
            )
            viewModelScope.launch { libraryRepository.ensureArtistPortrait(cleanName) }
            _isLoadingArtist.value = false
            _artistNavigationNonce.value = _artistNavigationNonce.value + 1L
            return
        }

        // Online Session: strictly isolate Spotify vs YouTube Music artist lookups (never leak YT into Spotify!)
        _artistLoadingHint.value = cleanName to knownPortrait
        _artistScreenState.value = null
        _isLoadingArtist.value = true
        _artistNavigationNonce.value = _artistNavigationNonce.value + 1L

        val isSpotifyMode = onlineModeEnabled.value && activeOnlineSource.value == "SPOTIFY"
        artistLoadJob?.cancel()
        artistLoadJob = viewModelScope.launch {
            val result = if (isSpotifyMode) {
                kotlinx.coroutines.withTimeoutOrNull(13_000L) {
                    val spKnown = knownOnlineArtist?.browseId?.takeIf { it.startsWith("spotify:artist:") }
                    if (spKnown != null) {
                        spotifySource.fetchArtistDetail(spKnown)
                    } else {
                        spotifySource.resolveAndFetchArtistByName(cleanName)
                    }
                } ?: Result.failure(IllegalStateException("Spotify took too long — please retry."))
            } else {
                val knownBrowseId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser
                    .canonicalArtistBrowseId(knownOnlineArtist?.browseId)
                    ?.takeIf { it.isNotBlank() && !it.startsWith("spotify:") }
                if (knownBrowseId != null) {
                    onlineRepo.fetchArtistDetail(knownBrowseId, artistNameHint = cleanName)
                } else {
                    onlineRepo.resolveAndFetchArtistByName(cleanName, rawAlbumArtist)
                }
            }
            result.onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: knownPortrait
                val resolvedName = detail.name.takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
                    ?: cleanName
                lastArtistRequestChannelId = detail.channelId.takeIf { it.isNotBlank() }
                _artistLoadingHint.value = null
                _artistScreenState.value = detail.copy(name = resolvedName, artworkUrl = resolvedArt)
            }.onFailure { err ->
                _artistLoadingHint.value = null
                if (onlineModeEnabled.value) {
                    _artistScreenState.value = null
                    _artistError.value = err.message ?: if (isSpotifyMode) {
                        "Could not load \"$cleanName\" on Spotify"
                    } else {
                        "Could not load \"$cleanName\" on YouTube Music"
                    }
                } else {
                    val localTracksForArtist = LibraryMetadataEngine.tracksForArtist(deviceFolderTracks.value, cleanName)
                    if (localTracksForArtist.isEmpty()) {
                        _artistScreenState.value = null
                        _artistError.value = err.message ?: "Could not open artist page"
                    } else {
                        val localAlbumsForArtist = LibraryMetadataEngine.buildAlbums(localTracksForArtist)
                        _artistScreenState.value = OnlineArtistDetail(
                            channelId = "",
                            name = cleanName,
                            subscribersText = "${localTracksForArtist.size} songs • ${localAlbumsForArtist.size} albums",
                            artworkUrl = knownPortrait
                        )
                    }
                }
            }
            _isLoadingArtist.value = false
        }
    }

    fun exploreCurrentArtistOnline() {
        val current = _artistScreenState.value ?: return
        val ch = current.channelId.takeIf { it.isNotBlank() }
        if (ch != null) {
            openArtistDetail(ch, current.artworkUrl, pushHistory = false, artistNameHint = current.name)
        } else {
            openArtistByName(current.name, fallbackArtworkUrl = current.artworkUrl, pushHistory = false, forceFetchOnline = true)
        }
    }

    fun retryLastArtistLoad() {
        val ch = lastArtistRequestChannelId
        if (!ch.isNullOrBlank()) {
            openArtistDetail(ch, lastArtistRequestFallbackArt, pushHistory = false, artistNameHint = lastArtistRequestName.orEmpty())
        } else {
            val name = lastArtistRequestName ?: _artistScreenState.value?.name ?: return
            openArtistByName(name, lastArtistRequestAlbumArtist, lastArtistRequestFallbackArt, pushHistory = false, forceFetchOnline = true)
        }
    }

    fun popArtistHistory(): Boolean {
        val prev = artistBackStack.removeLastOrNull() ?: return false
        _canPopArtistHistory.value = artistBackStack.isNotEmpty()
        _artistError.value = null
        _artistAllSongsExpanded.value = false
        _artistAllSongsList.value = emptyList()
        _artistScreenState.value = prev
        return true
    }

    fun toggleExpandArtistTopSongs(detail: OnlineArtistDetail) {
        if (_artistAllSongsExpanded.value) {
            _artistAllSongsExpanded.value = false
            return
        }
        _artistAllSongsExpanded.value = true
        val playlistId = detail.songsPlaylistId
        if (_artistAllSongsList.value.isNotEmpty() || playlistId.isNullOrBlank()) return
        if (playlistId.startsWith("spotify:")) {
            _artistAllSongsList.value = detail.topSongs
            return
        }
        viewModelScope.launch {
            _isLoadingAllArtistSongs.value = true
            onlineRepo.fetchPlaylistDetail(playlistId).onSuccess { pl ->
                val filled = pl.tracks.ifEmpty { detail.topSongs }
                _artistAllSongsList.value = filled
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Could not load all artist songs"
            }
            _isLoadingAllArtistSongs.value = false
        }
    }

    fun startArtistRadio(detail: OnlineArtistDetail) {
        if (detail.channelId.startsWith("spotify:artist:") || activeOnlineSource.value == "SPOTIFY") {
            viewModelScope.launch {
                _statusMessage.value = "Starting ${detail.name} Radio on Spotify"
                spotifySource.fetchArtistRadioTracks(detail.channelId, detail.name).onSuccess { list ->
                    playCatalogTracks(list, 0)
                }.onFailure { err ->
                    _statusMessage.value = err.message ?: "Could not start Spotify radio"
                }
            }
            return
        }
        val radioPl = detail.radioPlaylistId?.takeIf { it.isNotBlank() }
        val seed = detail.topSongs.firstOrNull()
        if (seed != null && radioPl != null) {
            cacheTrackAlbumBrowseId(seed)
            playbackManager.playTracks(listOf(seed.toPlayableStreamTrack()), 0)
            viewModelScope.launch {
                onlineRepo.fetchWatchRadioTracks(seed.videoId, playlistId = radioPl).onSuccess { nextTracks ->
                    if (nextTracks.isNotEmpty() &&
                        playbackManager.uiState.value.currentTrack?.resolvedYoutubeVideoId == seed.videoId
                    ) {
                        nextTracks.forEach { cacheTrackAlbumBrowseId(it) }
                        playbackManager.addAllToQueue(nextTracks.take(20).map { it.toPlayableStreamTrack() })
                    }
                }
            }
            _statusMessage.value = "Starting ${detail.name} Radio"
        } else if (seed != null) {
            playSingleTrackWithRadio(seed)
            _statusMessage.value = "Starting ${detail.name} Radio"
        } else {
            val playlistId = radioPl ?: detail.songsPlaylistId
            if (!playlistId.isNullOrBlank()) {
                viewModelScope.launch {
                    onlineRepo.fetchPlaylistDetail(playlistId).onSuccess { pl ->
                        if (pl.tracks.isNotEmpty()) playCatalogTracks(pl.tracks.shuffled(), 0)
                    }.onFailure { err ->
                        _statusMessage.value = err.message ?: "Could not start artist radio"
                    }
                }
            }
        }
    }

    fun openPlaylistDetail(
        browseId: String,
        fallbackArtworkUrl: String? = null,
        titleHint: String = "",
        cachedTracksHint: List<OnlineCatalogTrack> = emptyList()
    ) {
        if (browseId.startsWith("spotify:dz_playlist:")) {
            detailLoadJob?.cancel()
            detailLoadJob = viewModelScope.launch {
                _isLoadingDetail.value = true
                val res = kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    spotifySource.fetchDeezerPlaylistDetail(browseId)
                } ?: Result.failure(IllegalStateException("Playlist lookup timed out — please retry."))
                res.onSuccess { detail ->
                    _detailModal.value = OnlineDetailModalState.Playlist(
                        detail.copy(artworkUrl = detail.artworkUrl ?: fallbackArtworkUrl)
                    )
                }.onFailure { err ->
                    _statusMessage.value = err.message ?: "Couldn't load playlist"
                }
                _isLoadingDetail.value = false
            }
            return
        }
        if (browseId.startsWith("spotify:playlist:")) {
            detailLoadJob?.cancel()
            val spPlaylistId = browseId.removePrefix("spotify:playlist:")
            detailLoadJob = viewModelScope.launch {
                _isLoadingDetail.value = true
                val cached = spotifyDao.getCandidatesForPlaylistSnapshot(spPlaylistId)
                val cachedPl = spotifyDao.getPlaylist(spPlaylistId)
                val memCached = spotifySource.getCachedPlaylist(spPlaylistId)
                val canonicalShareUrl = "https://open.spotify.com/playlist/$spPlaylistId"
                val playlistEditable = cachedPl?.isEditable ?: false

                fun toOnlineTracks(
                    list: List<com.rexmusic.app.domain.model.SpotifyTrackCandidate>,
                    playlistCover: String?
                ): List<OnlineCatalogTrack> = list.map { c ->
                    val realTrackArt = c.artworkUrl
                        ?.takeUnless { !playlistCover.isNullOrBlank() && it == playlistCover }
                        ?: spotifyImportRepo.getCachedTrackArtwork(c.spotifyTrackId)
                    OnlineCatalogTrack(
                        videoId = "sp:${c.spotifyTrackId}",
                        title = c.title,
                        artist = c.artist,
                        album = c.album,
                        durationMs = c.durationMs,
                        artworkUrl = realTrackArt,
                        isrc = c.isrc
                    )
                }

                // Instant open from in-memory editorial/recent cache OR synced Room DB cache
                if (memCached != null && memCached.tracks.isNotEmpty()) {
                    val resolvedArt = memCached.artworkUrl ?: fallbackArtworkUrl ?: cachedPl?.artworkUrl
                    val plTitle = memCached.collectionName.ifBlank { titleHint.ifBlank { "Spotify Playlist" } }
                    _detailModal.value = OnlineDetailModalState.Playlist(
                        OnlinePlaylistDetail(
                            browseId = browseId,
                            title = plTitle,
                            subtitle = "${memCached.tracks.size} tracks • Spotify",
                            artworkUrl = resolvedArt,
                            tracks = toOnlineTracks(memCached.tracks, resolvedArt),
                            isEditable = playlistEditable,
                            shareUrl = canonicalShareUrl
                        )
                    )
                    hydrateSpotifyPlaylistArtwork(
                        browseId = browseId,
                        spPlaylistId = spPlaylistId,
                        playlistCoverUrl = resolvedArt,
                        tracks = memCached.tracks,
                        collectionName = plTitle,
                        playlistEditable = playlistEditable,
                        canonicalShareUrl = canonicalShareUrl
                    )
                    _isLoadingDetail.value = false
                    return@launch
                }

                if (cached.isNotEmpty()) {
                    val resolvedArt = fallbackArtworkUrl ?: cachedPl?.artworkUrl
                    _detailModal.value = OnlineDetailModalState.Playlist(
                        OnlinePlaylistDetail(
                            browseId = browseId,
                            title = titleHint.ifBlank { cachedPl?.name ?: "Spotify Playlist" },
                            subtitle = "${cached.size} tracks • Spotify",
                            artworkUrl = resolvedArt,
                            tracks = toOnlineTracks(cached.map { it.toDomain() }, resolvedArt),
                            isEditable = playlistEditable,
                            shareUrl = canonicalShareUrl
                        )
                    )
                    _isLoadingDetail.value = false
                }

                // Smart routing with separate timeouts so slow/429 Web API calls NEVER starve public embed:
                // - Editorial (37i9dQZF1D*) & non-synced public playlists ("Your Top Mixes") try fast embed FIRST.
                // - User-synced/private playlists try authenticated Web API FIRST, then public embed if not private.
                val preferEmbedFirst = cachedPl == null ||
                    spPlaylistId.startsWith("37i9dQZF1D", ignoreCase = true) ||
                    spPlaylistId.startsWith("37i9dQZF1DW", ignoreCase = true)

                var lastFailureReason: String? = null
                val parsedLink = com.rexmusic.app.data.spotify.ParsedSpotifyLink(
                    type = com.rexmusic.app.data.spotify.SpotifyLinkType.PLAYLIST,
                    id = spPlaylistId,
                    canonicalUrl = canonicalShareUrl
                )

                val live = if (preferEmbedFirst) {
                    val embedResult = kotlinx.coroutines.withTimeoutOrNull(9_000L) {
                        spotifyImportRepo.resolveShareLinkPublicEmbed(parsedLink, includeLocalMatching = false)
                    }
                    val embedCol = embedResult?.getOrNull()?.takeIf { it.tracks.isNotEmpty() }
                    if (embedCol != null) {
                        embedCol
                    } else {
                        lastFailureReason = embedResult?.exceptionOrNull()?.message ?: if (embedResult == null) "Request timed out" else null
                        val tokenResult = kotlinx.coroutines.withTimeoutOrNull(7_000L) {
                            spotifyImportRepo.resolveShareLinkWithUserToken(browseId, includeLocalMatching = false)
                        }
                        val tokenCol = tokenResult?.getOrNull()?.takeIf { it.tracks.isNotEmpty() }
                        if (tokenCol == null && lastFailureReason.isNullOrBlank()) {
                            lastFailureReason = tokenResult?.exceptionOrNull()?.message
                        }
                        tokenCol
                    }
                } else {
                    val tokenResult = kotlinx.coroutines.withTimeoutOrNull(7_000L) {
                        spotifyImportRepo.resolveShareLinkWithUserToken(browseId, includeLocalMatching = false)
                    }
                    val tokenCol = tokenResult?.getOrNull()?.takeIf { it.tracks.isNotEmpty() }
                    if (tokenCol != null) {
                        tokenCol
                    } else {
                        lastFailureReason = tokenResult?.exceptionOrNull()?.message
                        if (!cachedPl.isPrivate) {
                            val embedResult = kotlinx.coroutines.withTimeoutOrNull(9_000L) {
                                spotifyImportRepo.resolveShareLinkPublicEmbed(parsedLink, includeLocalMatching = false)
                            }
                            val embedCol = embedResult?.getOrNull()?.takeIf { it.tracks.isNotEmpty() }
                            if (embedCol == null && lastFailureReason.isNullOrBlank()) {
                                lastFailureReason = embedResult?.exceptionOrNull()?.message
                            }
                            embedCol
                        } else null
                    }
                }

                if (live != null && live.tracks.isNotEmpty()) {
                    spotifySource.cachePlaylist(spPlaylistId, live)
                    val resolvedArt = live.artworkUrl ?: fallbackArtworkUrl ?: cachedPl?.artworkUrl
                    val plTitle = live.collectionName.ifBlank { titleHint.ifBlank { "Spotify Playlist" } }
                    _detailModal.value = OnlineDetailModalState.Playlist(
                        OnlinePlaylistDetail(
                            browseId = browseId,
                            title = plTitle,
                            subtitle = "${live.tracks.size} tracks • Spotify",
                            artworkUrl = resolvedArt,
                            tracks = toOnlineTracks(live.tracks, resolvedArt),
                            isEditable = playlistEditable,
                            shareUrl = canonicalShareUrl
                        )
                    )
                    hydrateSpotifyPlaylistArtwork(
                        browseId = browseId,
                        spPlaylistId = spPlaylistId,
                        playlistCoverUrl = resolvedArt,
                        tracks = live.tracks,
                        collectionName = plTitle,
                        playlistEditable = playlistEditable,
                        canonicalShareUrl = canonicalShareUrl
                    )
                } else if (_detailModal.value == null) {
                    _statusMessage.value = if (
                        com.rexmusic.app.data.spotify.SpotifySource.isUnplayablePersonalizedMixId(spPlaylistId)
                    ) {
                        "Spotify doesn't expose tracks for personalized mixes. Try Daily Curated Playlists, your own playlists, or Artist Radio!"
                    } else {
                        val detailMsg = lastFailureReason?.takeIf { it.isNotBlank() }
                        if (detailMsg != null) {
                            "Couldn't load playlist: $detailMsg. Please try again."
                        } else {
                            "Couldn't load tracks for this playlist right now. Please try again."
                        }
                    }
                }
                _isLoadingDetail.value = false
            }
            return
        }
        val cleanKey = browseId.trim().removePrefix("VL")
        val localMap = deviceFolderTracks.value.associateBy { it.id }
        val syncedSeed = cachedTracksHint.ifEmpty {
            syncedYouTubeCandidates.value
                .filter { it.playlistId.trim().removePrefix("VL") == cleanKey }
                .sortedBy { it.positionInPlaylist }
                .distinctBy { it.videoId.ifBlank { "${it.title.lowercase()}|${it.artist.lowercase()}" } }
                .map { cand ->
                    val matchedLocal = cand.matchedLocalTrackId?.let { localMap[it] }
                    OnlineCatalogTrack(
                        videoId = cand.videoId,
                        title = cand.title,
                        artist = cand.artist,
                        album = cand.album,
                        durationMs = cand.durationMs,
                        artworkUrl = cand.artworkUrl ?: fallbackArtworkUrl,
                        matchedLocalTrackId = matchedLocal?.id,
                        isLocalDownloaded = matchedLocal?.isDownloadedFile == true,
                        localFolderName = matchedLocal?.folderName
                    )
                }
        }
        val syncedSummary = syncedYouTubePlaylists.value.firstOrNull {
            it.youtubePlaylistId.trim().removePrefix("VL") == cleanKey
        }
        val seedArt = fallbackArtworkUrl ?: syncedSummary?.artworkUrl ?: syncedSeed.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        val seedTitle = titleHint.ifBlank { syncedSummary?.title ?: "Playlist" }

        if (syncedSeed.isNotEmpty()) {
            _detailModal.value = OnlineDetailModalState.Playlist(
                OnlinePlaylistDetail(
                    browseId = browseId,
                    title = seedTitle,
                    subtitle = "${syncedSeed.size} tracks • Synced Playlist",
                    artworkUrl = seedArt,
                    tracks = syncedSeed
                )
            )
        }

        viewModelScope.launch {
            _isLoadingDetail.value = true
            onlineRepo.fetchPlaylistDetail(browseId).onSuccess { detail ->
                val resolvedArt = detail.artworkUrl ?: seedArt
                val mergedLiveAndSeed = detail.tracks
                    .ifEmpty { syncedSeed }
                    .distinctBy { it.videoId.ifBlank { "${it.title.lowercase()}|${it.artist.lowercase()}" } }
                val repaired = detail.copy(
                    title = if (detail.title == "Playlist" && seedTitle != "Playlist") seedTitle else detail.title,
                    artworkUrl = resolvedArt,
                    tracks = mergedLiveAndSeed.map { tr ->
                        if (tr.artworkUrl.isNullOrBlank() && !resolvedArt.isNullOrBlank()) {
                            tr.copy(artworkUrl = resolvedArt)
                        } else tr
                    }
                )
                _detailModal.value = OnlineDetailModalState.Playlist(repaired)
            }.onFailure { err ->
                if (_detailModal.value == null) {
                    _statusMessage.value = err.message ?: "Failed to load playlist"
                }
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
        cacheTrackAlbumBrowseId(track)
        playbackManager.playNext(track.toPlayableStreamTrack())
        _statusMessage.value = "\"${track.title}\" queued next"
    }

    fun addToQueue(track: OnlineCatalogTrack) {
        cacheTrackAlbumBrowseId(track)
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
            val isSpList = tracks.any { it.videoId.startsWith("sp:") } || activeOnlineSource.value == "SPOTIFY"
            val playlistKey = "${if (isSpList) "sp_pl_" else "ytm_pl_"}${playlistTitle.hashCode()}"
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
            val storageErr = report.collectionTitle?.takeIf { it.startsWith("INSUFFICIENT_STORAGE:") }
                ?.removePrefix("INSUFFICIENT_STORAGE:")
            if (storageErr != null) {
                _statusMessage.value = storageErr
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
            val storageErr = report.collectionTitle?.takeIf { it.startsWith("INSUFFICIENT_STORAGE:") }
                ?.removePrefix("INSUFFICIENT_STORAGE:")
            if (storageErr != null) {
                _statusMessage.value = storageErr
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

    fun toggleOnlineTrackFavorite(track: OnlineCatalogTrack) {
        val snap = likedSnapshot.value
        val matchedCanonicalId = if (track.videoId.startsWith("sp:")) {
            com.rexmusic.app.domain.library.LikedStateSyncEngine.findMatchingSpotifyLikedId(
                snapshot = snap,
                rawTrackId = track.videoId,
                title = track.title,
                artist = track.artist,
                durationMs = track.durationMs
            )
        } else {
            com.rexmusic.app.domain.library.LikedStateSyncEngine.findMatchingYouTubeLikedId(
                snapshot = snap,
                rawVideoId = track.videoId,
                title = track.title,
                artist = track.artist,
                durationMs = track.durationMs
            )
        }
        val currentlyLiked = track.videoId in likedVideoIds.value || matchedCanonicalId != null
        val nextLiked = !currentlyLiked
        viewModelScope.launch {
            track.matchedLocalTrackId?.let { localId ->
                runCatching { libraryRepository.toggleFavorite(localId, nextLiked) }
            }
            if (track.videoId.startsWith("sp:")) {
                val baseTrack = track.toPlayableStreamTrack()
                val resolvedTarget = if (!nextLiked && !matchedCanonicalId.isNullOrBlank() && matchedCanonicalId != baseTrack.resolvedSpotifyTrackId) {
                    baseTrack.copy(spotifyTrackId = matchedCanonicalId)
                } else baseTrack
                playbackManager.updateFavoriteStateByOnlineId(track.videoId, nextLiked)
                matchedCanonicalId?.let { playbackManager.updateFavoriteStateByOnlineId("sp:$it", nextLiked) }
                val ok = spotifySource.setTrackFavorite(resolvedTarget, nextLiked).getOrDefault(false)
                _statusMessage.value = when {
                    nextLiked && ok -> "Liked \"${track.title}\" on Spotify"
                    nextLiked -> "Liked \"${track.title}\" locally"
                    ok -> "Removed \"${track.title}\" from Spotify Liked Songs"
                    else -> "Removed \"${track.title}\" locally"
                }
                likedFollowUpSyncJob?.cancel()
                likedFollowUpSyncJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(1_800L)
                    spotifySyncRepo.validateAndSyncLikedSongs(forceFull = false)
                }
                return@launch
            }
            val effectiveYtId = if (!nextLiked && !matchedCanonicalId.isNullOrBlank()) matchedCanonicalId else track.videoId
            playbackManager.updateFavoriteStateByOnlineId(track.videoId, nextLiked)
            if (effectiveYtId != track.videoId) {
                playbackManager.updateFavoriteStateByOnlineId(effectiveYtId, nextLiked)
            }
            val res = youtubeRepo.rateTrack(
                videoId = effectiveYtId,
                liked = nextLiked,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                artworkUrl = track.artworkUrl
            )
            res.onSuccess { syncedRemote ->
                _statusMessage.value = when {
                    nextLiked && syncedRemote -> "Liked \"${track.title}\" on YouTube Music"
                    nextLiked -> "Liked \"${track.title}\" locally"
                    syncedRemote -> "Removed \"${track.title}\" from Liked Songs"
                    else -> "Removed \"${track.title}\" from Liked Songs locally"
                }
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Updated locally; YouTube sync will retry"
            }
        }
    }

    fun onlineArtistPinKey(channelId: String, name: String): String =
        LibraryMetadataEngine.normalizeMatchKey(name).ifBlank { "yt_art_${channelId.trim()}" }

    fun onlineArtistSubKey(channelId: String, name: String): String =
        LibraryMetadataEngine.normalizeMatchKey(name).ifBlank { "yt_art_${channelId.trim()}" }

    fun onlineArtistCollectionKey(channelId: String, name: String): String {
        if (channelId.startsWith("spotify:artist:")) return "sp_art_${channelId.removePrefix("spotify:artist:").trim()}"
        val canonicalId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(channelId)
            ?: channelId.trim()
        val key = onlineArtistSubKey(canonicalId, name)
        return "yt_art_${canonicalId.ifBlank { key }}"
    }

    fun onlineAlbumKey(browseId: String): String =
        if (browseId.startsWith("spotify:album:")) "sp_alb_${browseId.removePrefix("spotify:album:").trim()}"
        else "yt_alb_${browseId.trim()}"

    fun onlinePlaylistKey(browseId: String): String =
        if (browseId.startsWith("spotify:playlist:")) "sp_pl_${browseId.removePrefix("spotify:playlist:").trim()}"
        else "yt_pl_${browseId.trim().removePrefix("VL")}"

    fun toggleOnlineArtistSubscribed(detail: OnlineArtistDetail) {
        val subKey = onlineArtistSubKey(detail.channelId, detail.name)
        val colKey = onlineArtistCollectionKey(detail.channelId, detail.name)
        val pinKey = onlineArtistPinKey(detail.channelId, detail.name)
        val canonicalId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(detail.channelId)
            ?: detail.channelId.trim()
        val isSavedInAccount = savedArtists.value.any { card ->
            val cardId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(card.browseId)
                ?: card.browseId.orEmpty()
            (canonicalId.isNotBlank() && cardId == canonicalId) ||
                card.title.equals(detail.name, ignoreCase = true)
        }
        val currentlySubscribed = (subKey in subscribedArtists.value) || detail.isSubscribed || isSavedInAccount
        val nextSubscribed = !currentlySubscribed
        val card = OnlineCatalogCard(
            itemType = OnlineItemType.ARTIST,
            title = detail.name,
            subtitle = detail.monthlyAudienceText.ifBlank { detail.subscribersText }.ifBlank { "Artist" },
            artworkUrl = detail.artworkUrl,
            browseId = canonicalId.ifBlank { detail.channelId }
        )
        val isSpArtist = detail.channelId.startsWith("spotify:artist:") || activeOnlineSource.value == "SPOTIFY"
        viewModelScope.launch {
            prefsRepo.setArtistSubscribed(subKey, nextSubscribed, isYouTubeArtist = !isSpArtist)
            if (nextSubscribed) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = colKey,
                        kind = OnlineCollectionKind.ARTIST,
                        browseId = canonicalId.ifBlank { detail.channelId },
                        title = detail.name,
                        subtitle = card.subtitle,
                        artworkUrl = detail.artworkUrl
                    )
                )
            } else if (!pinnedArtists.value.containsKey(pinKey)) {
                prefsRepo.removeSavedOnlineCollection(colKey)
            }
            _artistScreenState.value = _artistScreenState.value?.let { cur ->
                if (cur.channelId == detail.channelId && cur.name == detail.name) {
                    cur.copy(isSubscribed = nextSubscribed)
                } else cur
            }
            if (isSpArtist) {
                val synced = spotifySource.setArtistFollowed(detail.channelId, nextSubscribed, card).getOrDefault(false)
                _statusMessage.value = when {
                    nextSubscribed && synced -> "Followed ${detail.name} (Library & Spotify)"
                    nextSubscribed -> "Followed ${detail.name} in Library"
                    synced -> "Unfollowed ${detail.name} on Spotify"
                    else -> "Removed ${detail.name} from Library Artists"
                }
            } else {
                val syncRes = onlineRepo.syncArtistSubscription(card, nextSubscribed)
                _statusMessage.value = when {
                    nextSubscribed && syncRes.getOrNull() == true -> "Subscribed to ${detail.name} (Library & YT Music)"
                    nextSubscribed -> "Subscribed to ${detail.name} • Added to Library"
                    syncRes.getOrNull() == true -> "Unsubscribed from ${detail.name}"
                    else -> "Removed ${detail.name} from Library Artists"
                }
            }
        }
    }

    fun toggleOnlineArtistPinned(detail: OnlineArtistDetail) {
        val pinKey = onlineArtistPinKey(detail.channelId, detail.name)
        val currentlyPinned = pinnedArtists.value.containsKey(pinKey)
        val nextPinned = !currentlyPinned
        val collectionKey = onlineArtistCollectionKey(detail.channelId, detail.name)
        val canonicalId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(detail.channelId)
            ?: detail.channelId.trim()
        val isSubscribed = (pinKey in subscribedArtists.value) || detail.isSubscribed
        val isSpArtist = detail.channelId.startsWith("spotify:artist:") || activeOnlineSource.value == "SPOTIFY"
        viewModelScope.launch {
            prefsRepo.setArtistPinned(pinKey, nextPinned, if (nextPinned) System.currentTimeMillis() else 0L, isYouTubeArtist = !isSpArtist)
            if (nextPinned) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = collectionKey,
                        kind = OnlineCollectionKind.ARTIST,
                        browseId = canonicalId,
                        title = detail.name,
                        subtitle = detail.monthlyAudienceText.ifBlank { detail.subscribersText },
                        artworkUrl = detail.artworkUrl
                    )
                )
            } else if (!isSubscribed) {
                prefsRepo.removeSavedOnlineCollection(collectionKey)
            }
            _statusMessage.value = if (nextPinned) "Pinned ${detail.name} to top of Library" else "Unpinned ${detail.name}"
        }
    }

    fun toggleOnlineAlbumFavorite(detail: OnlineAlbumDetail) {
        val key = onlineAlbumKey(detail.browseId)
        val nextFav = key !in favoriteAlbumKeys.value
        val subtitle = listOf(detail.artist, detail.year).filter { it.isNotBlank() }.joinToString(" • ")
        viewModelScope.launch {
            prefsRepo.setAlbumFavorite(key, nextFav)
            if (nextFav) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = key,
                        kind = OnlineCollectionKind.ALBUM,
                        browseId = detail.browseId,
                        title = detail.title,
                        subtitle = subtitle,
                        artworkUrl = detail.artworkUrl,
                        playlistId = detail.audioPlaylistId
                    )
                )
            } else if (!pinnedAlbums.value.containsKey(key)) {
                prefsRepo.removeSavedOnlineCollection(key)
            }
            if (detail.browseId.startsWith("spotify:album:")) {
                val hintCard = OnlineCatalogCard(OnlineItemType.ALBUM, detail.title, subtitle, detail.artworkUrl, detail.browseId)
                val ok = spotifySource.setAlbumSaved(detail.browseId, nextFav, hintCard).getOrDefault(false)
                _statusMessage.value = when {
                    nextFav && ok -> "Saved album to Library & Spotify"
                    nextFav -> "Saved \"${detail.title}\" to Library Favorites"
                    ok -> "Removed \"${detail.title}\" from Spotify Saved Albums"
                    else -> "Removed \"${detail.title}\" from Favorites"
                }
            } else {
                val remoteId = detail.audioPlaylistId ?: detail.browseId
                val syncRes = onlineRepo.syncCollectionFavoriteWithYouTube(remoteId, nextFav)
                _statusMessage.value = when {
                    nextFav && syncRes.getOrNull() == true -> "Saved album to Library & YouTube Music"
                    nextFav -> "Saved \"${detail.title}\" to Library Favorites"
                    else -> "Removed \"${detail.title}\" from Favorites"
                }
            }
        }
    }

    fun toggleOnlineAlbumPinned(detail: OnlineAlbumDetail) {
        val key = onlineAlbumKey(detail.browseId)
        val nextPinned = !pinnedAlbums.value.containsKey(key)
        val subtitle = listOf(detail.artist, detail.year).filter { it.isNotBlank() }.joinToString(" • ")
        viewModelScope.launch {
            prefsRepo.setAlbumPinned(key, nextPinned, if (nextPinned) System.currentTimeMillis() else 0L)
            if (nextPinned) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = key,
                        kind = OnlineCollectionKind.ALBUM,
                        browseId = detail.browseId,
                        title = detail.title,
                        subtitle = subtitle,
                        artworkUrl = detail.artworkUrl,
                        playlistId = detail.audioPlaylistId
                    )
                )
            } else if (key !in favoriteAlbumKeys.value) {
                prefsRepo.removeSavedOnlineCollection(key)
            }
            _statusMessage.value = if (nextPinned) "Pinned \"${detail.title}\" to Library" else "Unpinned \"${detail.title}\""
        }
    }

    fun toggleOnlinePlaylistFavorite(detail: OnlinePlaylistDetail) {
        val rawId = detail.browseId.trim().removePrefix("VL")
        val key = onlinePlaylistKey(rawId)
        val nextFav = key !in favoritePlaylistKeys.value
        viewModelScope.launch {
            prefsRepo.setPlaylistFavorite(key, nextFav)
            if (nextFav) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = key,
                        kind = OnlineCollectionKind.PLAYLIST,
                        browseId = detail.browseId,
                        title = detail.title,
                        subtitle = detail.subtitle.ifBlank { "${detail.tracks.size} tracks" },
                        artworkUrl = detail.artworkUrl,
                        playlistId = rawId
                    )
                )
            } else if (!pinnedYtPlaylists.value.containsKey(rawId)) {
                prefsRepo.removeSavedOnlineCollection(key)
            }
            if (detail.browseId.startsWith("spotify:playlist:")) {
                _statusMessage.value = if (nextFav) "Saved \"${detail.title}\" to Library Favorites" else "Removed \"${detail.title}\" from Favorites"
            } else {
                val syncRes = onlineRepo.syncCollectionFavoriteWithYouTube(rawId, nextFav)
                _statusMessage.value = when {
                    nextFav && syncRes.getOrNull() == true -> "Saved playlist to Library & YouTube Music"
                    nextFav -> "Saved \"${detail.title}\" to Library Favorites"
                    else -> "Removed \"${detail.title}\" from Favorites"
                }
            }
        }
    }

    fun toggleOnlinePlaylistPinned(detail: OnlinePlaylistDetail) {
        val rawId = detail.browseId.trim().removePrefix("VL")
        val key = onlinePlaylistKey(rawId)
        val nextPinned = !pinnedYtPlaylists.value.containsKey(rawId)
        viewModelScope.launch {
            prefsRepo.setYtPlaylistPinned(rawId, nextPinned, if (nextPinned) System.currentTimeMillis() else 0L)
            if (nextPinned) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = key,
                        kind = OnlineCollectionKind.PLAYLIST,
                        browseId = detail.browseId,
                        title = detail.title,
                        subtitle = detail.subtitle.ifBlank { "${detail.tracks.size} tracks" },
                        artworkUrl = detail.artworkUrl,
                        playlistId = rawId
                    )
                )
            } else if (key !in favoritePlaylistKeys.value) {
                prefsRepo.removeSavedOnlineCollection(key)
            }
            _statusMessage.value = if (nextPinned) "Pinned \"${detail.title}\" to Library" else "Unpinned \"${detail.title}\""
        }
    }

    fun sharePlaylistLink(
        title: String,
        browseId: String?,
        explicitShareUrl: String? = null
    ) {
        val url = explicitShareUrl?.takeIf { it.isNotBlank() } ?: when {
            browseId.isNullOrBlank() -> null
            browseId.startsWith("spotify:playlist:") ->
                "https://open.spotify.com/playlist/${browseId.removePrefix("spotify:playlist:")}"
            browseId.startsWith("VL") ->
                "https://music.youtube.com/playlist?list=${browseId.removePrefix("VL")}"
            browseId.startsWith("PL") || browseId.startsWith("OLAK") ->
                "https://music.youtube.com/playlist?list=$browseId"
            else -> null
        }
        val text = if (!url.isNullOrBlank()) {
            "Check out \"$title\" on RexMusic: $url"
        } else {
            "Check out \"$title\" on RexMusic"
        }
        runCatching {
            val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, text)
            }
            val chooser = android.content.Intent.createChooser(sendIntent, "Share Playlist").apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(chooser)
        }.onFailure {
            _statusMessage.value = "Couldn't open share sheet right now."
        }
    }

    fun prefetchVisibleSpotifyTracks(
        tracks: List<OnlineCatalogTrack>,
        scopeKey: String
    ) {
        if (!onlineModeEnabled.value || activeOnlineSource.value != "SPOTIFY") return
        val spotifyCandidates = tracks.asSequence()
            .filter { it.videoId.startsWith("sp:") && it.matchedLocalTrackId == null }
            .map { it.toPlayableStreamTrack() }
            .toList()
        if (spotifyCandidates.isEmpty()) return
        spotifyAudioBridge.prefetchVisibleTracksDebounced(
            tracks = spotifyCandidates,
            scopeKey = scopeKey
        )
    }

    fun dismissDetailModal() {
        detailLoadJob?.cancel()
        detailLoadJob = null
        _isLoadingDetail.value = false
        _detailModal.value = null
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    companion object {
        private const val MAX_TRACK_ALBUM_CACHE_SIZE = 512
    }
}
