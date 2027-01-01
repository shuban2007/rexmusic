package com.rexmusic.app.audio.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.util.UnstableApi
import com.rexmusic.app.audio.engine.DualDeckPcmEngine
import com.rexmusic.app.audio.silence.SilenceAnalyzer
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.downloader.YoutubeDlAudioAcquirer
import com.rexmusic.app.data.lyrics.LyricsRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.CrossfadeSettings
import com.rexmusic.app.domain.model.GenreTrackSortMode
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsProviderPreference
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.PlaybackOriginType
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.VisualizerFrame
import com.rexmusic.app.service.MusicPlaybackService
import com.rexmusic.app.service.RexBitmapLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared Application-Level Playback Manager.
 * Single source of truth for playback queue, crossfade/gapless transitions, shuffle/repeat,
 * and persistent queue restoration across app restarts.
 */
@Singleton
@OptIn(UnstableApi::class)
class RexPlaybackManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val engine: DualDeckPcmEngine,
    private val onlineExoPlayer: OnlineExoPlayerController,
    private val unifiedResolver: UnifiedTrackResolver,
    private val youtubeOnlineRepo: YouTubeMusicOnlineRepository,
    private val secondaryInnerTubeRuntime: com.rexmusic.app.audio.streaming.SecondaryInnerTubeRuntime,
    private val libraryRepository: LibraryRepository,
    private val silenceAnalyzer: SilenceAnalyzer,
    private val lyricsRepository: LyricsRepository,
    private val youtubeDlAcquirer: YoutubeDlAudioAcquirer,
    private val bitmapLoader: RexBitmapLoader,
    private val prefsRepo: UserPreferencesRepository
) {
    private val scopeErrorHandler = CoroutineExceptionHandler { _, throwable ->
        _errorMessage.value = friendlyPlaybackError(throwable.message, _queue.value.getOrNull(_currentIndex.value))
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + scopeErrorHandler)

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    private val _currentIndex = MutableStateFlow(-1)
    private val _shuffleEnabled = MutableStateFlow(false)
    private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
    private val _errorMessage = MutableStateFlow<String?>(null)

    private val _activeEngineOnline = MutableStateFlow(false)
    private val _playbackOrigin = MutableStateFlow(PlaybackOriginType.DEVICE_FOLDER)
    private val _streamSourceLabel = MutableStateFlow("")
    private val _unifiedPositionMs = MutableStateFlow(0L)
    private val _unifiedIsPlaying = MutableStateFlow(false)
    private val _unifiedDurationMs = MutableStateFlow(0L)

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    private val artworkByteCache = LruCache<Long, ByteArray>(16)
    private val _currentArtwork = MutableStateFlow<Pair<Long, ByteArray?>?>(null)
    val currentArtwork: StateFlow<Pair<Long, ByteArray?>?> = _currentArtwork.asStateFlow()

    private val lyricsMemoryCache = LruCache<Long, LyricsDocument>(24)
    private val _currentLyrics = MutableStateFlow<Pair<Long, LyricsDocument?>?>(null)
    val currentLyrics: StateFlow<Pair<Long, LyricsDocument?>?> = _currentLyrics.asStateFlow()
    private val _isFetchingLyrics = MutableStateFlow(false)
    val isFetchingLyrics: StateFlow<Boolean> = _isFetchingLyrics.asStateFlow()

    val positionMs: StateFlow<Long> = _unifiedPositionMs.asStateFlow()
    private val _isCrossfading = MutableStateFlow(false)
    val isCrossfading: StateFlow<Boolean> = _isCrossfading.asStateFlow()
    val visualizerFrame: StateFlow<VisualizerFrame> = engine.visualizerFrame

    private val _timelineSyncVersion = MutableStateFlow(0L)
    val timelineSyncVersion: StateFlow<Long> = _timelineSyncVersion.asStateFlow()

    private val _dislikedTrackIds = MutableStateFlow<Set<Long>>(emptySet())
    val dislikedTrackIds: StateFlow<Set<Long>> = _dislikedTrackIds.asStateFlow()

    private val _activePlaylistId = MutableStateFlow<String?>(null)
    val activePlaylistId: StateFlow<String?> = _activePlaylistId.asStateFlow()

    private val _activePlaylistTitle = MutableStateFlow<String?>(null)
    val activePlaylistTitle: StateFlow<String?> = _activePlaylistTitle.asStateFlow()

    @Volatile
    private var spotifySource: com.rexmusic.app.data.spotify.SpotifySource? = null

    @Volatile
    private var spotifyAudioBridge: com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge? = null

    private val _likedSnapshot = MutableStateFlow(com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedStateSnapshot.EMPTY)
    private val recentOptimisticFavByTrackId = java.util.concurrent.ConcurrentHashMap<Long, Pair<Boolean, Long>>()
    private var likedObserveJob: Job? = null

    @Inject
    fun attachSpotifySource(source: com.rexmusic.app.data.spotify.SpotifySource) {
        spotifySource = source
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Inject
    fun attachLikedSyncDaos(
        spotifyDao: com.rexmusic.app.data.dao.SpotifyImportDao,
        spotifySyncDao: com.rexmusic.app.data.spotify.SpotifySyncDao,
        youtubeDao: com.rexmusic.app.data.dao.YouTubeImportDao
    ) {
        likedObserveJob?.cancel()
        likedObserveJob = scope.launch(Dispatchers.IO) {
            prefsRepo.preferences
                .map { it.spotifySession.spotifyUserId }
                .distinctUntilChanged()
                .flatMapLatest { spAccountId ->
                    combine(
                        spotifyDao.observeCandidatesForPlaylist(
                            com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
                        ),
                        spotifySyncDao.observeTrackLikesForActiveSession(spAccountId),
                        youtubeDao.observeCandidatesForPlaylist(
                            com.rexmusic.app.data.youtube.YouTubeMusicRepository.YTM_LIKED_SONGS_ID
                        )
                    ) { spCandidates, spLikes, ytCandidates ->
                        val activeCandidates = spCandidates.filter {
                            spAccountId.isBlank() || it.accountId.isBlank() || it.accountId == spAccountId
                        }
                        val pendingRemoveIds = spLikes
                            .filter { it.syncState == com.rexmusic.app.data.spotify.SpotifySyncState.PENDING_REMOVE.name }
                            .map { it.trackId }
                            .toSet()
                        com.rexmusic.app.domain.library.LikedStateSyncEngine.buildSnapshot(
                            spotifyAccountId = spAccountId,
                            spotifyCandidateRefs = activeCandidates.map {
                                com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                                    id = it.spotifyTrackId,
                                    title = it.title,
                                    artist = it.artist,
                                    durationMs = it.durationMs
                                )
                            },
                            spotifySyncedOrPendingAddRefs = spLikes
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
                            youtubeLikedRefs = ytCandidates.map {
                                com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedTrackRef(
                                    id = it.videoId,
                                    title = it.title,
                                    artist = it.artist,
                                    durationMs = it.durationMs
                                )
                            }
                        )
                    }
                }
                .collect { snapshot ->
                    _likedSnapshot.value = snapshot
                    reconcileQueueLikedStates(snapshot)
                }
        }
    }

    internal fun reconcileQueueLikedStates(
        snapshot: com.rexmusic.app.domain.library.LikedStateSyncEngine.LikedStateSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ) {
        var changed = false
        _queue.update { list ->
            list.map { item ->
                val optimistic = recentOptimisticFavByTrackId[item.id]
                if (optimistic != null && nowMs - optimistic.second < OPTIMISTIC_FAV_GRACE_MS) {
                    return@map item
                } else if (optimistic != null) {
                    recentOptimisticFavByTrackId.remove(item.id)
                }
                val resolvedFav = com.rexmusic.app.domain.library.LikedStateSyncEngine
                    .resolveOnlineTrackLikedState(snapshot, item)
                if (resolvedFav != null && item.isFavorite != resolvedFav) {
                    changed = true
                    item.copy(isFavorite = resolvedFav)
                } else {
                    item
                }
            }
        }
        if (changed) bumpTimelineSync()
    }

    @Inject
    fun attachSpotifyAudioBridge(bridge: com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge) {
        spotifyAudioBridge = bridge
        bridge.attachDiskCacheDir(appContext.filesDir)
        scope.launch(Dispatchers.IO) {
            bridge.hydrateDiskCacheIfAvailable()
        }
        bridge.registerYtDlpCandidateSearcher { query, limit ->
            youtubeDlAcquirer.searchCandidatesViaYtDlp(query, limit, latestYtCookieHeader)
        }
    }

    fun setActivePlaylistContext(playlistId: String?, playlistTitle: String?) {
        _activePlaylistId.value = playlistId?.takeIf { it.isNotBlank() }
        _activePlaylistTitle.value = playlistTitle?.takeIf { it.isNotBlank() }
        bumpTimelineSync()
    }

    fun activeNotificationSource(): com.rexmusic.app.domain.source.MusicSourceKind {
        val current = _queue.value.getOrNull(_currentIndex.value)
        return when {
            current?.isSpotifyStream == true -> com.rexmusic.app.domain.source.MusicSourceKind.SPOTIFY
            current?.isOnlineStream == true -> com.rexmusic.app.domain.source.MusicSourceKind.YOUTUBE_MUSIC
            else -> com.rexmusic.app.domain.source.MusicSourceKind.LOCAL
        }
    }

    fun isCurrentTrackDisliked(): Boolean {
        val id = _queue.value.getOrNull(_currentIndex.value)?.id ?: return false
        return id in _dislikedTrackIds.value
    }

    @Volatile
    var hasActivePlayIntent: Boolean = false
        private set

    // Tracks explicitly inserted by user ("Play Next" / queue)
    private val userPriorityTrackIds = HashSet<Long>()

    private var currentCrossfadeSettings = CrossfadeSettings()
    private var lyricsAutoFetchEnabled = true
    @Volatile private var currentLyricsProvider: LyricsProviderPreference = LyricsProviderPreference.LRCLIB
    @Volatile private var currentActiveOnlineSource: String = "YOUTUBE_MUSIC"
    @Volatile private var currentSpotifyShareListening: Boolean = true
    @Volatile private var isYouTubeSignedIn: Boolean = false
    @Volatile private var latestYtCookieHeader: String = ""
    @Volatile private var latestYtAuthUserIndex: String = "0"
    @Volatile private var currentOnlineModeEnabled: Boolean? = null
    @Volatile private var currentOnlineQuality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC

    @Volatile
    var killMusicOnExitEnabled: Boolean = false
        private set
    private val youtubeHistoryReporter by lazy {
        com.rexmusic.app.data.youtube.YouTubeMusicPlaybackHistoryReporter(
            scope = scope,
            isReportingAllowed = {
                val prefs = prefsRepo.preferences.first()
                prefs.onlineModeEnabled &&
                    prefs.shareListeningActivity &&
                    prefs.activeOnlineSource != "SPOTIFY" &&
                    prefs.youtubeMusicSession.isConnected &&
                    !prefs.youtubeMusicSession.needsReauth
            },
            fetchTracking = youtubeOnlineRepo::fetchPlaybackTracking,
            sendPlaybackPing = youtubeOnlineRepo::sendVideostatsPlaybackPing,
            sendWatchtimePing = youtubeOnlineRepo::sendVideostatsWatchtimePing,
            positionProvider = { _unifiedPositionMs.value }
        )
    }

    private var restoredOnce = false
    private var knownTrackIdsSnapshot: Set<Long> = emptySet()
    private var lastFilteredGenreTracks: List<Track> = emptyList()
    private var lastSelectedGenresSnapshot: List<String> = emptyList()
    private var hadActiveGenreFilter = false
    private var consecutivePlaybackErrors = 0
    private var loadJob: Job? = null
    private var artworkJob: Job? = null
    private var lyricsJob: Job? = null
    private var postStartWorkJob: Job? = null
    private var silenceAnalysisJob: Job? = null

    private fun bumpTimelineSync() {
        _timelineSyncVersion.value = _timelineSyncVersion.value + 1L
    }

    fun artworkBytesForTrack(trackId: Long): ByteArray? = artworkByteCache.get(trackId)

    fun clearLyricsMemoryCache() {
        lyricsMemoryCache.evictAll()
        _currentLyrics.value = _currentLyrics.value?.first?.let { it to null }
    }

    private fun ensurePlaybackServiceAlive() {
        runCatching {
            val intent = Intent(appContext, MusicPlaybackService::class.java)
            appContext.startService(intent)
        }
    }

    private fun loadTrackOffMain(track: Track, completedPrevious: Track?, autoPlay: Boolean = true) {
        _errorMessage.value = null
        hasActivePlayIntent = autoPlay
        bitmapLoader.registerTrackArtworkFallback(track, findQueueSiblingArtworkUri(track))
        bumpTimelineSync()

        // Immediately serve ZERO-cost in-memory LRU cache hits; defer network/disk heavy work until playback starts
        val memArt = artworkByteCache.get(track.id)
        _currentArtwork.value = track.id to memArt
        val memLyrics = lyricsMemoryCache.get(track.id)
        _currentLyrics.value = track.id to memLyrics
        _isFetchingLyrics.value = memLyrics == null

        loadJob?.cancel()
        postStartWorkJob?.cancel()
        artworkJob?.cancel()
        lyricsJob?.cancel()
        silenceAnalysisJob?.cancel()

        // Flush active YouTube Music watchtime cleanly before prepareForIncomingTrack resets position to 0
        youtubeHistoryReporter.finishCurrentSession(_unifiedPositionMs.value)

        // Synchronously halt previous track & arm incoming state BEFORE off-thread resolver suspends
        if (track.isOnlineStream || currentOnlineModeEnabled == true) {
            engine.stop()
            onlineExoPlayer.prepareForIncomingTrack(track, autoPlay = autoPlay)
        }

        loadJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val prevPrio = runCatching { android.os.Process.getThreadPriority(android.os.Process.myTid()) }.getOrNull()
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
                val resolved = try {
                    if (autoPlay) ensurePlaybackServiceAlive()
                    unifiedResolver.resolveForPlayback(track)
                } finally {
                    if (prevPrio != null) runCatching { android.os.Process.setThreadPriority(prevPrio) }
                }

                val targetTrack = resolved.track
                _queue.update { list ->
                    val idx = _currentIndex.value
                    if (idx in list.indices) {
                        list.toMutableList().apply { set(idx, targetTrack) }
                    } else list
                }
                _activeEngineOnline.value = resolved.useOnlineExoEngine
                _playbackOrigin.value = resolved.originType
                _streamSourceLabel.value = resolved.sourceLabel
                bumpTimelineSync()

                if (resolved.useOnlineExoEngine) {
                    engine.stop()
                    onlineExoPlayer.loadTrack(
                        track = targetTrack,
                        quality = currentOnlineQuality,
                        startPositionMs = 0L,
                        autoPlay = autoPlay
                    )
                    scheduleDeferredPostStartWork(
                        track = targetTrack,
                        completedPrevious = completedPrevious,
                        needsNetworkLyrics = memLyrics == null,
                        needsNetworkArtwork = memArt == null
                    )
                } else {
                    onlineExoPlayer.stop()
                    val cachedSilence = silenceAnalyzer.getCachedSilence(targetTrack.id, targetTrack.fileSizeBytes)
                    engine.loadTrack(
                        track = targetTrack,
                        startPositionMs = 0L,
                        autoPlay = autoPlay,
                        initialSilence = cachedSilence
                    )
                    if (cachedSilence == null && currentCrossfadeSettings.autoSkipSilenceEnabled) {
                        launchSilenceAnalysisFor(targetTrack)
                    }
                    onTrackStarted(targetTrack, completedPrevious = completedPrevious)
                    scheduleDeferredPostStartWork(
                        track = targetTrack,
                        completedPrevious = completedPrevious,
                        needsNetworkLyrics = memLyrics == null,
                        needsNetworkArtwork = memArt == null
                    )
                }
            }.onFailure { err ->
                hasActivePlayIntent = false
                bumpTimelineSync()
                _errorMessage.value = friendlyPlaybackError(err.message, track)
            }
        }
    }

    /**
     * Keeps 100% of CPU + network bandwidth focused on resolving and buffering the active song first,
     * then gently trickles artwork, lyrics, YT Like/history check, and next-track preloading once audio starts.
     */
    private fun scheduleDeferredPostStartWork(
        track: Track,
        completedPrevious: Track?,
        needsNetworkLyrics: Boolean,
        needsNetworkArtwork: Boolean
    ) {
        postStartWorkJob?.cancel()
        postStartWorkJob = scope.launch(Dispatchers.IO) {
            // Wait until ExoPlayer/PCM starts outputting audio (or max 1.15s startup grace) before spawning extra traffic
            if (_activeEngineOnline.value) {
                kotlinx.coroutines.withTimeoutOrNull(1_150L) {
                    combine(onlineExoPlayer.isPlaying, onlineExoPlayer.isBuffering) { playing, buffering ->
                        playing || !buffering
                    }.first { it }
                }
            } else {
                delay(180L)
            }

            if (_queue.value.getOrNull(_currentIndex.value)?.id != track.id) return@launch

            // Reconcile active-session liked badge (both true AND false!) cleanly without slowing track start
            if (track.isSpotifyStream) {
                val snap = _likedSnapshot.value
                val shouldBeFav = if (snap.spotifyIds.isNotEmpty() || snap.spotifyPendingRemoveIds.isNotEmpty()) {
                    com.rexmusic.app.domain.library.LikedStateSyncEngine.resolveOnlineTrackLikedState(snap, track)
                        ?: false
                } else {
                    val likedSpIds = runCatching { spotifySource?.likedTrackIdsSnapshot() }.getOrNull().orEmpty()
                    val spId = track.resolvedSpotifyTrackId
                    !spId.isNullOrBlank() && spId in likedSpIds
                }
                val optimistic = recentOptimisticFavByTrackId[track.id]
                val insideGrace = optimistic != null && System.currentTimeMillis() - optimistic.second < OPTIMISTIC_FAV_GRACE_MS
                if (!insideGrace && shouldBeFav != track.isFavorite) {
                    _queue.update { list ->
                        val idx = _currentIndex.value
                        if (idx in list.indices && list[idx].id == track.id) {
                            list.toMutableList().apply { set(idx, list[idx].copy(isFavorite = shouldBeFav)) }
                        } else list
                    }
                    bumpTimelineSync()
                }
            } else if (track.resolvedYoutubeVideoId != null) {
                val snap = _likedSnapshot.value
                val shouldBeFav = if (snap.youtubeIds.isNotEmpty()) {
                    com.rexmusic.app.domain.library.LikedStateSyncEngine.resolveOnlineTrackLikedState(snap, track)
                        ?: false
                } else {
                    val likedYtIds = runCatching { youtubeOnlineRepo.likedVideoIdsSnapshot() }.getOrDefault(emptySet())
                    track.resolvedYoutubeVideoId in likedYtIds
                }
                val optimistic = recentOptimisticFavByTrackId[track.id]
                val insideGrace = optimistic != null && System.currentTimeMillis() - optimistic.second < OPTIMISTIC_FAV_GRACE_MS
                if (!insideGrace && shouldBeFav != track.isFavorite) {
                    _queue.update { list ->
                        val idx = _currentIndex.value
                        if (idx in list.indices && list[idx].id == track.id) {
                            list.toMutableList().apply { set(idx, list[idx].copy(isFavorite = shouldBeFav)) }
                        } else list
                    }
                    bumpTimelineSync()
                }
            }

            if (track.isOnlineStream) {
                onTrackStarted(track, completedPrevious = completedPrevious)
            }

            if (needsNetworkArtwork) {
                delay(90L)
                if (_queue.value.getOrNull(_currentIndex.value)?.id == track.id) {
                    loadArtworkForTrackAsync(track)
                }
            }

            if (needsNetworkLyrics) {
                delay(150L)
                if (_queue.value.getOrNull(_currentIndex.value)?.id == track.id) {
                    prefetchLyricsOnly(track, forceLyricsRefresh = false)
                }
            }
        }
    }

    private fun prefetchLyricsOnly(track: Track, forceLyricsRefresh: Boolean) {
        val cachedLyrics = if (!forceLyricsRefresh) lyricsMemoryCache.get(track.id) else null
        if (cachedLyrics != null) {
            _currentLyrics.value = track.id to cachedLyrics
            _isFetchingLyrics.value = false
            return
        }
        _currentLyrics.value = track.id to null
        _isFetchingLyrics.value = true
        lyricsJob?.cancel()
        lyricsJob = scope.launch(Dispatchers.IO) {
            val isSpSession = track.isSpotifyStream || (currentOnlineModeEnabled == true && currentActiveOnlineSource == "SPOTIFY")
            val doc = runCatching {
                lyricsRepository.getLyricsForTrack(
                    track = track,
                    allowNetworkFetch = lyricsAutoFetchEnabled,
                    forceRefresh = forceLyricsRefresh,
                    providerPreference = currentLyricsProvider,
                    isYouTubeSignedIn = isYouTubeSignedIn && !isSpSession,
                    isSpotifySession = isSpSession,
                    youtubeLyricsFetcher = if (isSpSession) null else youtubeOnlineRepo::fetchLyricsForTrack
                )
            }.getOrNull()
            if (doc != null) {
                lyricsMemoryCache.put(track.id, doc)
            }
            if (_queue.value.getOrNull(_currentIndex.value)?.id == track.id) {
                _currentLyrics.value = track.id to doc
                _isFetchingLyrics.value = false
            }
        }
    }

    private fun launchSilenceAnalysisFor(track: Track) {
        silenceAnalysisJob?.cancel()
        silenceAnalysisJob = scope.launch(Dispatchers.IO) {
            val silence = runCatching {
                silenceAnalyzer.analyzeSilenceUri(
                    uri = Uri.parse(track.contentUri),
                    trackId = track.id,
                    fileSizeBytes = track.fileSizeBytes,
                    durationHintMs = track.durationMs
                )
            }.getOrNull() ?: return@launch
            engine.setSilenceAnalysis(track.id, silence)
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    private fun friendlyPlaybackError(rawMessage: String?, track: Track?): String {
        val label = track?.title?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "this song"
        val lower = rawMessage.orEmpty().lowercase()
        return when {
            "permission" in lower || "revoked" in lower || "securityexception" in lower ->
                "Folder access revoked while playing $label — reauthorize or re-add your music folder."
            "missing" in lower || "removed" in lower || "enoent" in lower || "unable to open" in lower ->
                "Stopped $label because the file or its music folder was removed."
            "no audio track" in lower ->
                "Cannot play $label: file has no readable audio stream."
            "429" in lower || "verification" in lower || "recaptcha" in lower ->
                "Online stream rate-limited on this network while loading $label. Try mobile data or Low Data quality in Settings."
            "unknownhost" in lower || "unable to resolve host" in lower || "timeout" in lower || "connect" in lower ->
                "No internet connection while streaming $label. Play downloaded or Saved Folder tracks offline, or reconnect."
            else -> "Playback error on $label: ${rawMessage?.takeIf { it.isNotBlank() } ?: "Audio unavailable."}"
        }
    }

    private fun findQueueSiblingArtworkUri(track: Track): String? {
        val albumKey = LibraryMetadataEngine.normalizeMatchKey(track.album)
        if (albumKey.isBlank()) return null
        val candidates = _queue.value.filter { cand ->
            cand.id != track.id &&
                LibraryMetadataEngine.normalizeMatchKey(cand.album) == albumKey &&
                LibraryMetadataEngine.hasUsableArtworkUri(cand.artworkUri)
        }
        return candidates.firstOrNull {
            !it.artworkUri.orEmpty().startsWith("content://media/external/audio/albumart", ignoreCase = true)
        }?.artworkUri ?: candidates.firstOrNull()?.artworkUri
    }

    private fun ensureCurrentArtworkLoaded(track: Track) {
        val loaded = _currentArtwork.value
        val needsArt = loaded == null || loaded.first != track.id || loaded.second == null
        if (needsArt && artworkJob?.isActive != true) {
            loadArtworkForTrackAsync(track)
        }
    }

    private fun loadArtworkForTrackAsync(track: Track) {
        val queueSiblingArt = findQueueSiblingArtworkUri(track)
        bitmapLoader.registerTrackArtworkFallback(track, queueSiblingArt)
        val cachedArt = artworkByteCache.get(track.id)
        if (cachedArt != null) {
            _currentArtwork.value = track.id to cachedArt
            return
        }
        _currentArtwork.value = track.id to null
        artworkJob?.cancel()
        artworkJob = scope.launch(Dispatchers.IO) {
            val siblingArtUri = queueSiblingArt ?: libraryRepository.findAlbumFallbackArtworkUri(track)
            val result = bitmapLoader.loadArtworkResultForTrack(track, siblingArtUri)
            if (result != null && result.sessionBytes.isNotEmpty()) {
                artworkByteCache.put(track.id, result.sessionBytes)
                if (_queue.value.getOrNull(_currentIndex.value)?.id == track.id) {
                    _currentArtwork.value = track.id to result.sessionBytes
                }
                if (result.shouldPersistHealedArtwork) {
                    libraryRepository.cacheAndPersistHealedArtwork(
                        track = track,
                        rawBytes = result.rawBytesForCache,
                        siblingArtUri = result.siblingArtUriUsed
                    )
                }
            }
        }
    }

    private fun prefetchTrackContextOnChange(track: Track, forceLyricsRefresh: Boolean = false) {
        loadArtworkForTrackAsync(track)

        val cachedLyrics = if (!forceLyricsRefresh) lyricsMemoryCache.get(track.id) else null
        if (cachedLyrics != null) {
            _currentLyrics.value = track.id to cachedLyrics
            _isFetchingLyrics.value = false
        } else {
            _currentLyrics.value = track.id to null
            _isFetchingLyrics.value = true
            lyricsJob?.cancel()
            lyricsJob = scope.launch(Dispatchers.IO) {
                val isSpSession = track.isSpotifyStream || (currentOnlineModeEnabled == true && currentActiveOnlineSource == "SPOTIFY")
                val doc = runCatching {
                    lyricsRepository.getLyricsForTrack(
                        track = track,
                        allowNetworkFetch = lyricsAutoFetchEnabled,
                        forceRefresh = forceLyricsRefresh,
                        providerPreference = currentLyricsProvider,
                        isYouTubeSignedIn = isYouTubeSignedIn && !isSpSession,
                        isSpotifySession = isSpSession,
                        youtubeLyricsFetcher = if (isSpSession) null else youtubeOnlineRepo::fetchLyricsForTrack
                    )
                }.getOrNull()
                if (doc != null) {
                    lyricsMemoryCache.put(track.id, doc)
                }
                if (_queue.value.getOrNull(_currentIndex.value)?.id == track.id) {
                    _currentLyrics.value = track.id to doc
                    _isFetchingLyrics.value = false
                }
            }
        }
    }

    fun refreshLyricsForCurrent(forceRefresh: Boolean = true) {
        val current = _queue.value.getOrNull(_currentIndex.value) ?: return
        prefetchTrackContextOnChange(current, forceLyricsRefresh = forceRefresh)
    }

    fun setLyricsProviderPreference(provider: LyricsProviderPreference) {
        currentLyricsProvider = provider
        lyricsMemoryCache.evictAll()
        scope.launch(Dispatchers.IO) {
            prefsRepo.setLyricsProvider(provider)
        }
        val current = _queue.value.getOrNull(_currentIndex.value) ?: return
        prefetchTrackContextOnChange(current, forceLyricsRefresh = true)
    }

    fun saveCustomLrcForCurrent(rawLrc: String) {
        val current = _queue.value.getOrNull(_currentIndex.value) ?: return
        scope.launch(Dispatchers.IO) {
            val saved = lyricsRepository.saveCustomLrc(current, rawLrc)
            lyricsMemoryCache.put(current.id, saved)
            if (_queue.value.getOrNull(_currentIndex.value)?.id == current.id) {
                _currentLyrics.value = current.id to saved
                _isFetchingLyrics.value = false
            }
        }
    }

    init {
        scope.launch {
            combine(
                _activeEngineOnline,
                engine.positionMs,
                onlineExoPlayer.positionMs
            ) { online, localPos, exoPos -> if (online) exoPos else localPos }
                .collect { _unifiedPositionMs.value = it }
        }
        scope.launch {
            combine(
                _activeEngineOnline,
                engine.isPlaying,
                onlineExoPlayer.isPlaying
            ) { online, localPlay, exoPlay -> if (online) exoPlay else localPlay }
                .collect { playing ->
                    _unifiedIsPlaying.value = playing
                    youtubeHistoryReporter.updatePlayingState(playing, _unifiedPositionMs.value)
                }
        }
        scope.launch {
            combine(
                _activeEngineOnline,
                engine.durationMs,
                onlineExoPlayer.durationMs
            ) { online, localDur, exoDur -> if (online) exoDur else localDur }
                .collect { _unifiedDurationMs.value = it }
        }

        scope.launch {
            combine(
                _queue,
                _currentIndex,
                _unifiedIsPlaying,
                onlineExoPlayer.isBuffering,
                _unifiedDurationMs,
                _shuffleEnabled,
                _repeatMode,
                _errorMessage,
                _activeEngineOnline,
                _playbackOrigin,
                _streamSourceLabel
            ) { values ->
                @Suppress("UNCHECKED_CAST")
                val queue = values[0] as List<Track>
                val idx = values[1] as Int
                val playing = values[2] as Boolean
                val buffering = values[3] as Boolean
                val dur = values[4] as Long
                val shuffle = values[5] as Boolean
                val repeat = values[6] as RepeatMode
                val error = values[7] as String?
                val online = values[8] as Boolean
                val origin = values[9] as PlaybackOriginType
                val sourceLabel = values[10] as String

                val current = queue.getOrNull(idx)
                PlaybackUiState(
                    currentTrack = current,
                    queue = queue,
                    currentIndex = idx,
                    isPlaying = playing,
                    isBuffering = online && buffering,
                    positionMs = _unifiedPositionMs.value,
                    durationMs = dur.takeIf { it > 0L } ?: (current?.durationMs ?: 0L),
                    shuffleEnabled = shuffle,
                    repeatMode = repeat,
                    activeEngineLabel = when {
                        online && current?.isSpotifyStream == true -> "yt-dlp + Media3 ExoPlayer"
                        online -> "NewPipe + Media3 ExoPlayer"
                        !currentCrossfadeSettings.gaplessEnabled && !currentCrossfadeSettings.crossfadeEnabled -> "Direct PCM"
                        else -> "Dual-Deck Crossfade"
                    },
                    playbackOrigin = origin,
                    streamSourceLabel = sourceLabel.ifBlank { origin.playerBannerLabel },
                    errorMessage = error
                )
            }.collect { state ->
                _uiState.value = state
            }
        }

        scope.launch {
            combine(
                _activeEngineOnline,
                engine.isCrossfading,
                onlineExoPlayer.isCrossfading
            ) { isOnline, localFading, onlineFading ->
                if (isOnline) onlineFading else localFading
            }.collect { _isCrossfading.value = it }
        }

        onlineExoPlayer.registerMultiRuntimeStreamProviders(
            primaryInnerTubeProvider = { vid, excluded ->
                youtubeOnlineRepo.resolveDirectInnerTubePlayerDescriptors(vid, excludedClients = excluded)
            },
            secondaryInnerTubeProvider = { vid, excluded ->
                val cookieMap = com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.parseCookieInput(latestYtCookieHeader)
                val authHdr = com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.buildAuthorizationHeader(
                    cookieMap,
                    origin = com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.YTM_ORIGIN
                )
                secondaryInnerTubeRuntime.resolveBackupPlayerDescriptors(
                    videoId = vid,
                    excludedClients = excluded,
                    cookieHeader = latestYtCookieHeader,
                    sapisidAuthHeader = authHdr,
                    authUserIndex = latestYtAuthUserIndex
                )
            },
            ytDlpProvider = { vid -> youtubeDlAcquirer.resolveStreamDescriptorsViaYtDlp(vid, latestYtCookieHeader) }
        )

        scope.launch {
            prefsRepo.youtubeCredentials.collect { creds ->
                latestYtCookieHeader = creds.cookieHeader
                latestYtAuthUserIndex = creds.authUserIndex.ifBlank { "0" }
                onlineExoPlayer.updateYouTubeSessionCookies(
                    cookieHeader = creds.cookieHeader,
                    sapisid = creds.sapisid,
                    visitorData = creds.visitorData,
                    authUserIndex = creds.authUserIndex
                )
            }
        }

        scope.launch {
            prefsRepo.preferences.collect { prefs ->
                val wasSkipSilence = currentCrossfadeSettings.autoSkipSilenceEnabled
                val wasOnlineFade = currentCrossfadeSettings.crossfadeEnabled && currentCrossfadeSettings.crossfadeDurationSec > 0f
                currentCrossfadeSettings = prefs.crossfadeSettings
                val nowOnlineFade = prefs.crossfadeSettings.crossfadeEnabled && prefs.crossfadeSettings.crossfadeDurationSec > 0f
                onlineExoPlayer.configureOnlineCrossfade(prefs.crossfadeSettings)
                if (!wasOnlineFade && nowOnlineFade && _activeEngineOnline.value) {
                    prepareNextForPreload()
                }
                lyricsAutoFetchEnabled = prefs.lyricsAutoFetch
                val prevProvider = currentLyricsProvider
                val prevYtSignedIn = isYouTubeSignedIn
                val prevOnlineSource = currentActiveOnlineSource
                currentLyricsProvider = prefs.lyricsProvider
                currentActiveOnlineSource = prefs.activeOnlineSource
                currentSpotifyShareListening = prefs.spotifyShareListeningActivity
                isYouTubeSignedIn = prefs.youtubeMusicSession.isConnected
                if (prevProvider != prefs.lyricsProvider ||
                    prevYtSignedIn != prefs.youtubeMusicSession.isConnected ||
                    prevOnlineSource != prefs.activeOnlineSource
                ) {
                    lyricsMemoryCache.evictAll()
                    _queue.value.getOrNull(_currentIndex.value)?.let { active ->
                        prefetchTrackContextOnChange(active, forceLyricsRefresh = false)
                    }
                }
                if (prevOnlineSource != prefs.activeOnlineSource && prefs.onlineModeEnabled && currentOnlineModeEnabled == true) {
                    clearOnlineSessionPlayback()
                }
                killMusicOnExitEnabled = prefs.killMusicOnExit
                currentOnlineQuality = prefs.onlineStreamQuality

                val prevOnlineMode = currentOnlineModeEnabled
                currentOnlineModeEnabled = prefs.onlineModeEnabled
                if (prefs.onlineModeEnabled && prevOnlineMode != true) {
                    scope.launch(Dispatchers.IO) {
                        onlineExoPlayer.warmUpExtractor()
                        youtubeOnlineRepo.warmUpPublicVisitorData()
                    }
                }
                if (prevOnlineMode != null && prevOnlineMode != prefs.onlineModeEnabled) {
                    stopPlaybackForOnlineModeSwitch(goingOnline = prefs.onlineModeEnabled)
                }

                engine.updateCrossfadeSettings(prefs.crossfadeSettings)
                if (!wasSkipSilence && prefs.crossfadeSettings.autoSkipSilenceEnabled) {
                    val active = _queue.value.getOrNull(_currentIndex.value)
                    if (active != null && !active.isOnlineStream) {
                        launchSilenceAnalysisFor(active)
                    }
                }
            }
        }

        scope.launch {
            onlineExoPlayer.events.collect { event ->
                when (event) {
                    is OnlineExoPlayerController.Event.StreamInfoReady -> {
                        val cur = _queue.value.getOrNull(_currentIndex.value)
                        if (cur != null && cur.resolvedYoutubeVideoId == event.stream.videoId) {
                            _playbackOrigin.value = PlaybackOriginType.ONLINE_STREAM
                            // Keep online mode clean: zero "Online" / "Matched Audio" badges in players
                            _streamSourceLabel.value = ""
                            if (event.stream.durationMs > 0L && cur.durationMs <= 0L) {
                                _queue.update { list ->
                                    val idx = _currentIndex.value
                                    if (idx in list.indices && list[idx].id == cur.id) {
                                        list.toMutableList().apply { set(idx, cur.copy(durationMs = event.stream.durationMs)) }
                                    } else list
                                }
                            }
                            bumpTimelineSync()
                        }
                    }
                    is OnlineExoPlayerController.Event.TrackCrossfaded -> {
                        consecutivePlaybackErrors = 0
                        val q = _queue.value
                        val newIdx = q.indexOfFirst { it.id == event.newTrack.id }
                            .takeIf { it >= 0 }
                            ?: event.newTrack.resolvedYoutubeVideoId?.let { vid ->
                                q.indexOfFirst { it.resolvedYoutubeVideoId == vid }
                            }
                            ?: -1
                        if (newIdx >= 0) {
                            _currentIndex.value = newIdx
                        }
                        userPriorityTrackIds.remove(event.newTrack.id)
                        bumpTimelineSync()
                        prefetchTrackContextOnChange(event.newTrack)
                        onTrackStarted(event.newTrack, completedPrevious = event.completedTrack)
                    }
                    is OnlineExoPlayerController.Event.TrackEnded -> {
                        consecutivePlaybackErrors = 0
                        onCurrentTrackEnded(event.track)
                    }
                    is OnlineExoPlayerController.Event.PlaybackError -> {
                        handlePlaybackError(event.message, event.failedTrack)
                    }
                }
            }
        }

        // Propagate true ExoPlayer duration & STATE_READY immediately so notification timeline never stays blank
        scope.launch {
            onlineExoPlayer.playbackReadySignal.collect {
                val dur = onlineExoPlayer.durationMs.value
                val cur = _queue.value.getOrNull(_currentIndex.value)
                if (dur > 0L && cur != null && cur.durationMs <= 0L) {
                    _queue.update { list ->
                        val idx = _currentIndex.value
                        if (idx in list.indices && list[idx].id == cur.id) {
                            list.toMutableList().apply { set(idx, cur.copy(durationMs = dur)) }
                        } else list
                    }
                }
                bumpTimelineSync()
            }
        }

        scope.launch {
            engine.events.collect { event ->
                when (event) {
                    is DualDeckPcmEngine.EngineEvent.TrackPromoted -> {
                        consecutivePlaybackErrors = 0
                        val queue = _queue.value
                        val newIdx = queue.indexOfFirst { it.id == event.newTrack.id }
                        if (newIdx >= 0) {
                            _currentIndex.value = newIdx
                        }
                        userPriorityTrackIds.remove(event.newTrack.id)
                        prefetchTrackContextOnChange(event.newTrack)
                        onTrackStarted(event.newTrack, completedPrevious = event.completedTrack)
                    }
                    is DualDeckPcmEngine.EngineEvent.TrackEnded -> {
                        consecutivePlaybackErrors = 0
                        onCurrentTrackEnded(event.track)
                    }
                    is DualDeckPcmEngine.EngineEvent.PlaybackError -> {
                        handlePlaybackError(event.message, event.failedTrack)
                    }
                }
            }
        }

        // Stop/skip gracefully immediately whenever a playing or queued folder is removed
        scope.launch {
            libraryRepository.folderRemovedEvents.collect { removed ->
                handleRemovedFolderOrDeletedTracks(
                    removedFolderUri = removed.folderUri,
                    removedFolderName = removed.folderName,
                    deletedIds = null
                )
            }
        }

        // Synchronize live Room track edits (favorite flag, play count, BPM/key, deletions) back into the active queue
        scope.launch(Dispatchers.IO) {
            libraryRepository.allTracks.collect { dbTracks ->
                val byId = dbTracks.associateBy { it.id }
                val previousIds = knownTrackIdsSnapshot
                knownTrackIdsSnapshot = byId.keys
                val deletedIds = previousIds - byId.keys

                if (_queue.value.isNotEmpty() && deletedIds.isNotEmpty()) {
                    scope.launch {
                        handleRemovedFolderOrDeletedTracks(
                            removedFolderUri = null,
                            removedFolderName = "Removed folder",
                            deletedIds = deletedIds
                        )
                    }
                }

                if (dbTracks.isEmpty() || _queue.value.isEmpty()) return@collect
                _queue.update { curQueue ->
                    var modified = false
                    val refreshed = curQueue.map { item ->
                        val dbTrack = byId[item.id]
                        if (dbTrack != null && dbTrack != item) {
                            modified = true
                            dbTrack
                        } else item
                    }
                    if (modified) refreshed else curQueue
                }
            }
        }

        // Dynamic multi-genre queue synchronization across every page (never auto-starts playback)
        scope.launch {
            combine(
                libraryRepository.allTracks,
                libraryRepository.selectedGenres,
                libraryRepository.genreSortMode
            ) { allTracks, genres, sortMode ->
                Triple(allTracks, genres, sortMode)
            }.collect { (allTracks, genres, sortMode) ->
                if (genres.isNotEmpty()) {
                    val sortedGenrePool = LibraryMetadataEngine.filterAndSortTracksByGenres(
                        tracks = allTracks,
                        selectedGenres = genres,
                        sortMode = sortMode
                    )
                    lastSelectedGenresSnapshot = genres
                    lastFilteredGenreTracks = sortedGenrePool
                    hadActiveGenreFilter = true
                    if (currentOnlineModeEnabled != true && _queue.value.isNotEmpty() && sortedGenrePool.isNotEmpty()) {
                        synchronizeQueueWithSortedPool(sortedGenrePool)
                    }
                } else {
                    lastSelectedGenresSnapshot = emptyList()
                    lastFilteredGenreTracks = emptyList()
                    if (hadActiveGenreFilter) {
                        hadActiveGenreFilter = false
                        if (currentOnlineModeEnabled != true && _queue.value.isNotEmpty() && allTracks.isNotEmpty()) {
                            synchronizeQueueWithSortedPool(allTracks.sortedBy { it.title.lowercase() })
                        }
                    }
                }
            }
        }
    }

    private fun synchronizeQueueWithSortedPool(pool: List<Track>) {
        if (pool.isEmpty() || _queue.value.isEmpty()) return
        val curTrack = _queue.value.getOrNull(_currentIndex.value)
        val priorityQueueTracks = _queue.value.filterIndexed { i, t ->
            i > _currentIndex.value && t.id in userPriorityTrackIds && t.id != curTrack?.id
        }
        val priorityIds = priorityQueueTracks.map { it.id }.toSet()

        val updatedQueue: List<Track>
        val nextIndex: Int

        if (curTrack == null) {
            updatedQueue = if (_shuffleEnabled.value) pool.shuffled() else pool
            nextIndex = 0
        } else if (_shuffleEnabled.value) {
            val rest = pool.filter { it.id != curTrack.id && it.id !in priorityIds }.shuffled()
            updatedQueue = listOf(curTrack) + priorityQueueTracks + rest
            nextIndex = 0
        } else {
            val idxInPool = pool.indexOfFirst { it.id == curTrack.id }
            if (idxInPool >= 0 && priorityQueueTracks.isEmpty()) {
                updatedQueue = pool
                nextIndex = idxInPool
            } else if (idxInPool >= 0) {
                val afterCur = pool.drop(idxInPool + 1).filter { it.id !in priorityIds }
                val beforeCur = pool.take(idxInPool).filter { it.id !in priorityIds }
                updatedQueue = listOf(curTrack) + priorityQueueTracks + afterCur + beforeCur
                nextIndex = 0
            } else {
                val poolFiltered = pool.filter { it.id !in priorityIds }
                updatedQueue = listOf(curTrack) + priorityQueueTracks + poolFiltered
                nextIndex = 0
            }
        }

        if (updatedQueue != _queue.value || nextIndex != _currentIndex.value) {
            _queue.value = updatedQueue
            _currentIndex.value = nextIndex
            prepareNextForPreload()
            persistStateAsync()
        }
    }

    private fun handlePlaybackError(message: String, failedTrack: Track) {
        val friendly = friendlyPlaybackError(message, failedTrack)
        if (failedTrack.isOnlineStream || _activeEngineOnline.value) {
            consecutivePlaybackErrors = 0
            onlineExoPlayer.stop()
            _streamSourceLabel.value = "Stream failed • Tap Play to retry"
            _errorMessage.value = friendly
            persistStateAsync()
            return
        }
        val curQueue = _queue.value
        val curTrack = curQueue.getOrNull(_currentIndex.value)
        if (curTrack?.id != failedTrack.id || curQueue.size <= 1) {
            consecutivePlaybackErrors = 0
            _errorMessage.value = friendly
            return
        }
        consecutivePlaybackErrors++
        val maxAutoSkip = minOf(3, curQueue.size - 1)
        if (consecutivePlaybackErrors <= maxAutoSkip) {
            val removedIdx = _currentIndex.value
            val remaining = curQueue.filterIndexed { i, _ -> i != removedIdx }
            if (remaining.isNotEmpty()) {
                val nextIdx = removedIdx.coerceIn(0, remaining.lastIndex)
                _queue.value = remaining
                _currentIndex.value = nextIdx
                _errorMessage.value = "$friendly Skipped to ${remaining[nextIdx].title}."
                val nextTarget = remaining[nextIdx]
                loadTrackOffMain(nextTarget, completedPrevious = null, autoPlay = true)
                persistStateAsync()
                return
            }
        }
        consecutivePlaybackErrors = 0
        engine.stop()
        _errorMessage.value = friendly
    }

    private fun handleRemovedFolderOrDeletedTracks(
        removedFolderUri: String?,
        removedFolderName: String,
        deletedIds: Set<Long>?
    ) {
        val curQueue = _queue.value
        if (curQueue.isEmpty()) return
        val wasPlaying = _uiState.value.isPlaying
        val curTrack = curQueue.getOrNull(_currentIndex.value)

        fun isAffected(t: Track): Boolean {
            val byFolder = removedFolderUri != null && t.folderUri == removedFolderUri
            val byId = deletedIds != null && t.id in deletedIds
            return byFolder || byId
        }

        val remaining = curQueue.filterNot(::isAffected)
        if (remaining.size == curQueue.size) return

        consecutivePlaybackErrors = 0
        loadJob?.cancel()

        if (remaining.isEmpty()) {
            engine.stop()
            _queue.value = emptyList()
            _currentIndex.value = -1
            _currentArtwork.value = null
            _currentLyrics.value = null
            _isFetchingLyrics.value = false
            persistStateAsync()
            _errorMessage.value = "Playback stopped: \"$removedFolderName\" was removed from your library."
            return
        }

        if (curTrack != null && isAffected(curTrack)) {
            val nextIdx = _currentIndex.value.coerceIn(0, remaining.lastIndex)
            val nextTrack = remaining[nextIdx]
            _queue.value = remaining
            _currentIndex.value = nextIdx
            if (wasPlaying) {
                loadTrackOffMain(nextTrack, completedPrevious = null, autoPlay = true)
                _errorMessage.value = "\"$removedFolderName\" removed — now playing ${nextTrack.title}."
            } else {
                loadTrackOffMain(nextTrack, completedPrevious = null, autoPlay = false)
                _errorMessage.value = "\"$removedFolderName\" removed — loaded next track ${nextTrack.title}."
            }
            persistStateAsync()
        } else {
            _queue.value = remaining
            if (curTrack != null) {
                _currentIndex.value = remaining.indexOfFirst { it.id == curTrack.id }.coerceAtLeast(0)
            }
            prepareNextForPreload()
            persistStateAsync()
        }
    }

    fun updateArtworkBySpotifyId(spotifyTrackId: String, artworkUrl: String) {
        val cleanId = spotifyTrackId.removePrefix("sp:").removePrefix("spotify:track:").trim()
        if (cleanId.isBlank() || artworkUrl.isBlank()) return
        var changed = false
        _queue.update { curQueue ->
            curQueue.map { item ->
                if (item.resolvedSpotifyTrackId == cleanId && item.artworkUri != artworkUrl) {
                    changed = true
                    item.copy(artworkUri = artworkUrl)
                } else item
            }
        }
        if (changed) {
            val cur = _queue.value.getOrNull(_currentIndex.value)
            if (cur?.resolvedSpotifyTrackId == cleanId) {
                loadArtworkForTrackAsync(cur)
            }
            bumpTimelineSync()
        }
    }

    fun updateFavoriteStateByOnlineId(onlineId: String, isFavorite: Boolean) {
        val cleanSp = if (onlineId.startsWith("sp:")) onlineId.removePrefix("sp:") else null
        val now = System.currentTimeMillis()
        var changed = false
        _queue.update { curQueue ->
            curQueue.map { item ->
                val matches = if (cleanSp != null) {
                    item.resolvedSpotifyTrackId == cleanSp
                } else {
                    !item.isSpotifyStream && item.resolvedYoutubeVideoId == onlineId
                }
                if (matches) {
                    recentOptimisticFavByTrackId[item.id] = isFavorite to now
                    if (item.isFavorite != isFavorite) {
                        changed = true
                        item.copy(isFavorite = isFavorite)
                    } else item
                } else item
            }
        }
        if (changed) bumpTimelineSync()
    }

    fun setTrackFavorite(trackId: Long, isFavorite: Boolean) {
        val matchedTrack = _queue.value.firstOrNull { it.id == trackId }
        recentOptimisticFavByTrackId[trackId] = isFavorite to System.currentTimeMillis()
        if (isFavorite && trackId in _dislikedTrackIds.value) {
            _dislikedTrackIds.value = _dislikedTrackIds.value - trackId
        }
        _queue.update { curQueue ->
            curQueue.map { item ->
                if (item.id == trackId) item.copy(isFavorite = isFavorite) else item
            }
        }
        bumpTimelineSync()
        scope.launch(Dispatchers.IO) {
            if (trackId > 0L) {
                libraryRepository.toggleFavorite(trackId, isFavorite)
            }
            val target = matchedTrack ?: _queue.value.firstOrNull { it.id == trackId }
            val snap = _likedSnapshot.value
            if (target != null && target.isSpotifyStream) {
                val canonicalId = com.rexmusic.app.domain.library.LikedStateSyncEngine.findMatchingSpotifyLikedId(
                    snapshot = snap,
                    rawTrackId = target.resolvedSpotifyTrackId,
                    title = target.title,
                    artist = target.artist,
                    durationMs = target.durationMs
                )
                val targetForApi = if (!isFavorite && !canonicalId.isNullOrBlank() && canonicalId != target.resolvedSpotifyTrackId) {
                    target.copy(spotifyTrackId = canonicalId)
                } else target
                runCatching { spotifySource?.setTrackFavorite(targetForApi, isFavorite) }
            } else if (target != null && !target.resolvedYoutubeVideoId.isNullOrBlank() && isYouTubeSignedIn) {
                val canonicalYtId = com.rexmusic.app.domain.library.LikedStateSyncEngine.findMatchingYouTubeLikedId(
                    snapshot = snap,
                    rawVideoId = target.resolvedYoutubeVideoId,
                    title = target.title,
                    artist = target.artist,
                    durationMs = target.durationMs
                )
                val targetForApi = if (!isFavorite && !canonicalYtId.isNullOrBlank() && canonicalYtId != target.resolvedYoutubeVideoId) {
                    target.copy(youtubeVideoId = canonicalYtId)
                } else target
                runCatching { youtubeOnlineRepo.syncTrackFavoriteWithYouTube(targetForApi, isFavorite) }
            }
        }
    }

    fun toggleCurrentFavorite() {
        val current = _queue.value.getOrNull(_currentIndex.value) ?: return
        // Safety guard against stale unliked state: if Room/sync snapshot confirms this song is already liked,
        // heal the badge to true immediately WITHOUT re-sending a brand-new ADD at position 0.
        if (!current.isFavorite) {
            val validatedLiked = com.rexmusic.app.domain.library.LikedStateSyncEngine
                .resolveOnlineTrackLikedState(_likedSnapshot.value, current)
            if (validatedLiked == true) {
                _queue.update { curQueue ->
                    curQueue.map { item ->
                        if (item.id == current.id) item.copy(isFavorite = true) else item
                    }
                }
                bumpTimelineSync()
                return
            }
        }
        setTrackFavorite(current.id, !current.isFavorite)
    }

    fun toggleCurrentDislike() {
        val current = _queue.value.getOrNull(_currentIndex.value) ?: return
        val nextDisliked = current.id !in _dislikedTrackIds.value
        _dislikedTrackIds.value = if (nextDisliked) {
            _dislikedTrackIds.value + current.id
        } else {
            _dislikedTrackIds.value - current.id
        }
        if (nextDisliked && current.isFavorite) {
            setTrackFavorite(current.id, false)
        }
        bumpTimelineSync()
    }

    fun cycleNotificationPlaybackMode() {
        when {
            !_shuffleEnabled.value && _repeatMode.value == RepeatMode.OFF -> {
                toggleShuffle()
            }
            _shuffleEnabled.value -> {
                _shuffleEnabled.value = false
                _repeatMode.value = RepeatMode.ALL
                prepareNextForPreload()
                persistStateAsync()
            }
            _repeatMode.value == RepeatMode.ALL -> {
                _shuffleEnabled.value = false
                _repeatMode.value = RepeatMode.ONE
                prepareNextForPreload()
                persistStateAsync()
            }
            else -> {
                _shuffleEnabled.value = false
                _repeatMode.value = RepeatMode.OFF
                prepareNextForPreload()
                persistStateAsync()
            }
        }
    }

    suspend fun restorePersistedSessionIfEmpty() {
        if (restoredOnce || _queue.value.isNotEmpty()) return
        restoredOnce = true
        runCatching {
            val prefs = withContext(Dispatchers.IO) { prefsRepo.preferences.first() }
            _shuffleEnabled.value = prefs.shuffleEnabled
            _repeatMode.value = prefs.repeatMode

            if (prefs.persistedQueueIds.isEmpty()) return
            val restoredTracks = withContext(Dispatchers.IO) {
                prefs.persistedQueueIds.mapNotNull { id ->
                    runCatching { libraryRepository.getTrackById(id) }.getOrNull()
                }
            }
            if (restoredTracks.isEmpty()) return

            val idx = restoredTracks.indexOfFirst { it.id == prefs.lastTrackId }.coerceAtLeast(0)
            _queue.value = restoredTracks
            _currentIndex.value = idx
            val target = restoredTracks[idx]
            prefetchTrackContextOnChange(target)
            val cachedSilence = silenceAnalyzer.getCachedSilence(target.id, target.fileSizeBytes)
            withContext(Dispatchers.IO) {
                engine.loadTrack(
                    track = target,
                    startPositionMs = prefs.lastPositionMs,
                    autoPlay = false,
                    initialSilence = cachedSilence
                )
                if (cachedSilence == null && prefs.crossfadeSettings.autoSkipSilenceEnabled) {
                    launchSilenceAnalysisFor(target)
                }
            }
            prepareNextForPreload()
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        consecutivePlaybackErrors = 0
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        val chosen = tracks[safeIdx]

        // If multi-genre sorting is active across pages, keep upcoming songs aligned with the sorted genre list
        val genrePool = if (currentOnlineModeEnabled != true &&
            lastSelectedGenresSnapshot.isNotEmpty() &&
            lastFilteredGenreTracks.isNotEmpty()
        ) {
            lastFilteredGenreTracks
        } else null

        val ordered: List<Track>
        val targetIdx: Int
        if (genrePool != null) {
            if (_shuffleEnabled.value) {
                val rest = genrePool.filter { it.id != chosen.id }.shuffled()
                ordered = listOf(chosen) + rest
                targetIdx = 0
            } else {
                val idxInPool = genrePool.indexOfFirst { it.id == chosen.id }
                if (idxInPool >= 0) {
                    ordered = genrePool
                    targetIdx = idxInPool
                } else {
                    ordered = listOf(chosen) + genrePool
                    targetIdx = 0
                }
            }
        } else {
            ordered = if (_shuffleEnabled.value && tracks.size > 1) {
                val rest = tracks.filterIndexed { i, _ -> i != safeIdx }.shuffled()
                listOf(chosen) + rest
            } else {
                tracks
            }
            targetIdx = if (_shuffleEnabled.value) 0 else safeIdx
        }

        _errorMessage.value = null
        _queue.value = ordered
        _currentIndex.value = targetIdx
        val target = ordered[targetIdx]
        loadTrackOffMain(target, completedPrevious = null, autoPlay = true)
    }

    fun playNext(track: Track) {
        val currentQueue = _queue.value.toMutableList()
        if (currentQueue.isEmpty() || _currentIndex.value < 0) {
            playTracks(listOf(track), 0)
            return
        }
        val insertPos = (_currentIndex.value + 1).coerceAtMost(currentQueue.size)
        userPriorityTrackIds.add(track.id)
        currentQueue.add(insertPos, track)
        _queue.value = currentQueue
        prepareNextForPreload()
        persistStateAsync()
    }

    fun addToQueue(track: Track) {
        val currentQueue = _queue.value.toMutableList()
        if (currentQueue.isEmpty()) {
            playTracks(listOf(track), 0)
            return
        }
        userPriorityTrackIds.add(track.id)
        currentQueue.add(track)
        _queue.value = currentQueue
        prepareNextForPreload()
        persistStateAsync()
    }

    fun addAllToQueue(tracks: List<Track>, markAsPriority: Boolean = false) {
        if (tracks.isEmpty()) return
        val currentQueue = _queue.value.toMutableList()
        if (currentQueue.isEmpty()) {
            playTracks(tracks, 0)
            return
        }
        val existingIds = currentQueue.map { it.id }.toHashSet()
        val existingYtVids = currentQueue.mapNotNull { it.resolvedYoutubeVideoId }.toHashSet()
        val existingSpIds = currentQueue.mapNotNull { it.resolvedSpotifyTrackId }.toHashSet()
        val deduped = tracks.filter { t ->
            val vid = t.resolvedYoutubeVideoId
            val spId = t.resolvedSpotifyTrackId
            t.id !in existingIds &&
                (vid == null || vid !in existingYtVids) &&
                (spId == null || spId !in existingSpIds)
        }
        if (deduped.isEmpty()) return
        if (markAsPriority) {
            deduped.forEach { userPriorityTrackIds.add(it.id) }
        }
        currentQueue.addAll(deduped)
        _queue.value = currentQueue
        prepareNextForPreload()
        persistStateAsync()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val list = _queue.value.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val currentTrackId = list.getOrNull(_currentIndex.value)?.id
        val item = list.removeAt(fromIndex)
        userPriorityTrackIds.add(item.id)
        list.add(toIndex, item)
        _queue.value = list
        if (currentTrackId != null) {
            _currentIndex.value = list.indexOfFirst { it.id == currentTrackId }
        }
        prepareNextForPreload()
        persistStateAsync()
    }

    fun removeQueueItem(index: Int) {
        val list = _queue.value.toMutableList()
        if (index !in list.indices) return
        val curIdx = _currentIndex.value
        list.removeAt(index)
        _queue.value = list
        if (list.isEmpty()) {
            _currentIndex.value = -1
            engine.stop()
            return
        }
        if (index < curIdx) {
            _currentIndex.value = curIdx - 1
        } else if (index == curIdx) {
            val nextIdx = curIdx.coerceAtMost(list.lastIndex)
            _currentIndex.value = nextIdx
            val nextTarget = list[nextIdx]
            loadTrackOffMain(nextTarget, completedPrevious = null, autoPlay = _uiState.value.isPlaying)
        }
        prepareNextForPreload()
        persistStateAsync()
    }

    fun togglePlayPause() {
        if (_uiState.value.isPlaying) {
            pause()
        } else {
            val cur = _uiState.value.currentTrack
            if (cur == null && _queue.value.isNotEmpty()) {
                val idx = _currentIndex.value.coerceIn(0, _queue.value.lastIndex)
                loadTrackOffMain(_queue.value[idx], completedPrevious = null, autoPlay = true)
            } else if (cur != null) {
                ensureCurrentArtworkLoaded(cur)
                ensurePlaybackServiceAlive()
                val onlineVid = cur.resolvedYoutubeVideoId
                if (_activeEngineOnline.value && onlineVid != null && !onlineExoPlayer.isPreparedForTrack(onlineVid)) {
                    loadTrackOffMain(cur, completedPrevious = null, autoPlay = true)
                } else {
                    scope.launch(Dispatchers.IO) {
                        if (_activeEngineOnline.value) onlineExoPlayer.play() else engine.play()
                    }
                }
            }
        }
    }

    fun play() {
        val cur = _uiState.value.currentTrack
        cur?.let { ensureCurrentArtworkLoaded(it) }
        val onlineVid = cur?.resolvedYoutubeVideoId
        if (_activeEngineOnline.value && cur != null && onlineVid != null && !onlineExoPlayer.isPreparedForTrack(onlineVid)) {
            loadTrackOffMain(cur, completedPrevious = null, autoPlay = true)
            return
        }
        hasActivePlayIntent = true
        bumpTimelineSync()
        if (_activeEngineOnline.value) onlineExoPlayer.play() else engine.play()
    }

    fun pause() {
        hasActivePlayIntent = false
        bumpTimelineSync()
        engine.pause()
        onlineExoPlayer.pause()
        persistStateAsync()
    }

    fun stopPlaybackOnAppExit() {
        hasActivePlayIntent = false
        loadJob?.cancel()
        postStartWorkJob?.cancel()
        youtubeHistoryReporter.finishCurrentSession(_unifiedPositionMs.value)
        engine.stop()
        onlineExoPlayer.stop()
        persistStateAsync()
    }

    /**
     * Clears active online playback, queue items, and listening-history state when the
     * Google account session logs out or switches to another user.
     */
    fun clearOnlineSessionPlayback() {
        loadJob?.cancel()
        silenceAnalysisJob?.cancel()
        youtubeHistoryReporter.cancelWithoutFlush()
        val cur = _queue.value.getOrNull(_currentIndex.value)
        val hasOnlineQueue = _queue.value.any { it.isOnlineStream }
        if (_activeEngineOnline.value || cur?.isOnlineStream == true || hasOnlineQueue) {
            onlineExoPlayer.stop()
            val remainingLocal = _queue.value.filter { !it.isOnlineStream }
            if (cur?.isOnlineStream == true || _activeEngineOnline.value) {
                engine.stop()
                _queue.value = emptyList()
                _currentIndex.value = -1
                _currentArtwork.value = null
                _currentLyrics.value = null
                _playbackOrigin.value = PlaybackOriginType.DEVICE_FOLDER
                _streamSourceLabel.value = ""
                persistStateAsync()
            } else {
                _queue.value = remainingLocal
                if (cur != null) {
                    _currentIndex.value = remainingLocal.indexOfFirst { it.id == cur.id }.coerceAtLeast(0)
                }
                prepareNextForPreload()
                persistStateAsync()
            }
        }
    }

    private fun stopPlaybackForOnlineModeSwitch(goingOnline: Boolean) {
        loadJob?.cancel()
        silenceAnalysisJob?.cancel()
        youtubeHistoryReporter.cancelWithoutFlush()
        val cur = _queue.value.getOrNull(_currentIndex.value) ?: return
        val shouldStop = if (goingOnline) !cur.isOnlineStream else cur.isOnlineStream
        if (shouldStop || goingOnline) {
            engine.stop()
            onlineExoPlayer.stop()
            _queue.value = emptyList()
            _currentIndex.value = -1
            _currentArtwork.value = null
            _currentLyrics.value = null
            _activeEngineOnline.value = goingOnline
            _playbackOrigin.value = if (goingOnline) PlaybackOriginType.ONLINE_STREAM else PlaybackOriginType.DEVICE_FOLDER
            _streamSourceLabel.value = ""
        }
    }

    fun seekTo(positionMs: Long) {
        val prevPos = _unifiedPositionMs.value
        val clamped = positionMs.coerceAtLeast(0L)
        if (_activeEngineOnline.value) {
            onlineExoPlayer.seekTo(clamped)
        } else {
            engine.seekTo(clamped)
        }
        _unifiedPositionMs.value = clamped
        youtubeHistoryReporter.onSeek(prevPos, clamped)
        bumpTimelineSync()
        persistStateAsync()
    }

    fun skipNext() {
        val queue = _queue.value
        if (queue.isEmpty()) return
        val nextIdx = computeNextIndex()
        if (nextIdx == null) {
            engine.stop()
            return
        }
        _currentIndex.value = nextIdx
        val target = queue[nextIdx]
        loadTrackOffMain(target, completedPrevious = _uiState.value.currentTrack, autoPlay = true)
    }

    fun skipPrevious() {
        val queue = _queue.value
        if (queue.isEmpty()) return
        if (_unifiedPositionMs.value > 3500L) {
            seekTo(0L)
            return
        }
        val prevIdx = if (_currentIndex.value > 0) {
            _currentIndex.value - 1
        } else if (_repeatMode.value == RepeatMode.ALL) {
            queue.lastIndex
        } else {
            engine.seekTo(0L)
            return
        }
        _currentIndex.value = prevIdx
        val target = queue[prevIdx]
        loadTrackOffMain(target, completedPrevious = null, autoPlay = true)
    }

    fun skipToIndex(index: Int) {
        val queue = _queue.value
        if (index !in queue.indices) return
        _currentIndex.value = index
        val target = queue[index]
        loadTrackOffMain(target, completedPrevious = null, autoPlay = true)
    }

    fun toggleShuffle() {
        val next = !_shuffleEnabled.value
        _shuffleEnabled.value = next
        val queue = _queue.value
        val curIdx = _currentIndex.value
        if (next && queue.size > 2 && curIdx in queue.indices) {
            val current = queue[curIdx]
            val rest = queue.filterIndexed { i, _ -> i != curIdx }.shuffled()
            _queue.value = listOf(current) + rest
            _currentIndex.value = 0
        }
        prepareNextForPreload()
        persistStateAsync()
    }

    fun cycleRepeatMode() {
        _repeatMode.value = when (_repeatMode.value) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        prepareNextForPreload()
        persistStateAsync()
    }

    private fun computeNextIndex(): Int? {
        val queue = _queue.value
        val cur = _currentIndex.value
        if (queue.isEmpty() || cur < 0) return null
        if (_repeatMode.value == RepeatMode.ONE) return cur
        if (cur + 1 < queue.size) return cur + 1
        return if (_repeatMode.value == RepeatMode.ALL) 0 else null
    }

    private fun onTrackStarted(track: Track, completedPrevious: Track?) {
        val onlineVid = track.resolvedYoutubeVideoId
        if (track.isSpotifyStream) {
            youtubeHistoryReporter.finishCurrentSession(
                completedPrevious?.durationMs?.takeIf { it > 0L } ?: _unifiedPositionMs.value
            )
            if (currentSpotifyShareListening) {
                spotifySource?.recordLocalListeningEvent(track)
            }
        } else if (track.isOnlineStream && !onlineVid.isNullOrBlank()) {
            youtubeHistoryReporter.startSession(
                videoId = onlineVid,
                durationMs = track.durationMs,
                initialPositionMs = _unifiedPositionMs.value,
                isPlaying = _unifiedIsPlaying.value,
                previousSessionFinalPositionMs = completedPrevious?.durationMs?.takeIf { it > 0L }
            )
        } else {
            youtubeHistoryReporter.finishCurrentSession(
                completedPrevious?.durationMs?.takeIf { it > 0L } ?: _unifiedPositionMs.value
            )
        }

        scope.launch(Dispatchers.IO) {
            if (completedPrevious != null && completedPrevious.id > 0L && !completedPrevious.isOnlineStream) {
                libraryRepository.recordPlayback(completedPrevious.id, completedPrevious.durationMs, completed = true)
            }
            if (track.id > 0L && !track.isOnlineStream) {
                libraryRepository.recordPlayback(track.id, 0L, completed = false)
            }
            prepareNextForPreload()
        }
        persistStateAsync()
    }

    private fun onCurrentTrackEnded(endedTrack: Track) {
        if (endedTrack.isOnlineStream && !endedTrack.isSpotifyStream) {
            youtubeHistoryReporter.finishCurrentSession(
                endedTrack.durationMs.takeIf { it > 0L } ?: _unifiedPositionMs.value
            )
        }
        val nextIdx = computeNextIndex()
        if (nextIdx != null) {
            val target = _queue.value[nextIdx]
            _currentIndex.value = nextIdx
            loadTrackOffMain(target, completedPrevious = endedTrack, autoPlay = true)
        } else {
            if (endedTrack.id > 0L && !endedTrack.isOnlineStream) {
                scope.launch(Dispatchers.IO) {
                    libraryRepository.recordPlayback(endedTrack.id, endedTrack.durationMs, completed = true)
                }
            }
            persistStateAsync()
        }
    }

    private fun prepareNextForPreload() {
        val queue = _queue.value
        val curIdx = _currentIndex.value
        val current = queue.getOrNull(curIdx) ?: run {
            engine.preloadNextTrack(null)
            onlineExoPlayer.clearStandbyTrack()
            return
        }

        // Always respect RepeatMode.ONE and user-prioritized Play Next items first
        val nextIdx = computeNextIndex()
        if (nextIdx == null) {
            engine.preloadNextTrack(null)
            onlineExoPlayer.clearStandbyTrack()
            return
        }

        val nextTrack = queue[nextIdx]

        scope.launch(Dispatchers.IO) {
            if (nextTrack.isSpotifyStream || (currentOnlineModeEnabled == true && currentActiveOnlineSource == "SPOTIFY")) {
                val upcomingSpotify = queue.subList(nextIdx, minOf(queue.size, nextIdx + 2))
                    .filter { it.isSpotifyStream }
                if (upcomingSpotify.isNotEmpty()) {
                    spotifyAudioBridge?.prefetchQueueLookahead(upcomingSpotify)
                }
            }
            val resolvedNext = unifiedResolver.resolveForPlayback(nextTrack)
            if (resolvedNext.useOnlineExoEngine || _activeEngineOnline.value) {
                engine.preloadNextTrack(null)
                // Let the active song reach STATE_READY first before warming up the next track URL
                // and arming the lazy equal-power crossfade standby deck (~14s before crossfade).
                if (resolvedNext.useOnlineExoEngine &&
                    currentCrossfadeSettings.crossfadeEnabled &&
                    currentCrossfadeSettings.crossfadeDurationSec > 0f
                ) {
                    delay(650L)
                    onlineExoPlayer.preloadNextForCrossfade(resolvedNext.track, currentOnlineQuality)
                }
            } else {
                val refreshed = libraryRepository.getTrackById(resolvedNext.track.id) ?: resolvedNext.track
                val nextSilence = if (currentCrossfadeSettings.autoSkipSilenceEnabled) {
                    runCatching {
                        silenceAnalyzer.analyzeSilenceUri(
                            uri = Uri.parse(refreshed.contentUri),
                            trackId = refreshed.id,
                            fileSizeBytes = refreshed.fileSizeBytes,
                            durationHintMs = refreshed.durationMs
                        )
                    }.getOrNull()
                } else null
                engine.preloadNextTrack(refreshed, nextSilence)
            }
            val artTarget = resolvedNext.track
            delay(250L)
            if (artworkByteCache.get(artTarget.id) == null) {
                val nextSiblingArt = findQueueSiblingArtworkUri(artTarget)
                    ?: libraryRepository.findAlbumFallbackArtworkUri(artTarget)
                bitmapLoader.loadArtworkBytesForTrack(artTarget, nextSiblingArt)?.let { bytes ->
                    artworkByteCache.put(artTarget.id, bytes)
                }
            }
            delay(250L)
            if (lyricsMemoryCache.get(artTarget.id) == null) {
                runCatching {
                    val isSpSession = artTarget.isSpotifyStream || (currentOnlineModeEnabled == true && currentActiveOnlineSource == "SPOTIFY")
                    lyricsRepository.getLyricsForTrack(
                        track = artTarget,
                        allowNetworkFetch = lyricsAutoFetchEnabled,
                        forceRefresh = false,
                        providerPreference = currentLyricsProvider,
                        isYouTubeSignedIn = isYouTubeSignedIn && !isSpSession,
                        isSpotifySession = isSpSession,
                        youtubeLyricsFetcher = if (isSpSession) null else youtubeOnlineRepo::fetchLyricsForTrack
                    )
                }.getOrNull()?.let { doc ->
                    lyricsMemoryCache.put(artTarget.id, doc)
                }
            }
        }
    }

    private fun persistStateAsync() {
        val localQueueIds = _queue.value.filter { it.id > 0L && !it.isOnlineStream }.map { it.id }
        val curTrack = _queue.value.getOrNull(_currentIndex.value)
        val curId = curTrack?.takeIf { it.id > 0L && !it.isOnlineStream }?.id
        val pos = _unifiedPositionMs.value
        val shuffle = _shuffleEnabled.value
        val repeat = _repeatMode.value
        scope.launch(Dispatchers.IO) {
            prefsRepo.savePlaybackState(localQueueIds, curId, pos, shuffle, repeat)
        }
    }

    companion object {
        private const val OPTIMISTIC_FAV_GRACE_MS = 2_500L
    }
}
