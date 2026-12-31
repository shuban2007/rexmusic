package com.rexmusic.app.audio.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.util.UnstableApi
import com.rexmusic.app.audio.autodj.AudioTrackAnalyzer
import com.rexmusic.app.audio.autodj.TransitionScorer
import com.rexmusic.app.audio.engine.DualDeckPcmEngine
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.TrackDao
import com.rexmusic.app.data.downloader.YoutubeDlAudioAcquirer
import com.rexmusic.app.data.lyrics.LyricsRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.AutoDjSettings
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared Application-Level Playback Manager.
 * Single source of truth for playback queue, Auto DJ transitions, shuffle/repeat,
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
    private val libraryRepository: LibraryRepository,
    private val trackDao: TrackDao,
    private val analyzer: AudioTrackAnalyzer,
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
    private val _autoDjState = MutableStateFlow(com.rexmusic.app.domain.model.AutoDjLiveState())
    val autoDjState: StateFlow<com.rexmusic.app.domain.model.AutoDjLiveState> = _autoDjState.asStateFlow()

    private data class OnlineDeckMixSnapshot(
        val isCrossfading: Boolean,
        val progress: Float,
        val deckAGain: Float,
        val deckBGain: Float,
        val standbyReady: Boolean
    )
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

    @Volatile
    private var aiDjModelManagerRef: com.rexmusic.app.audio.autodj.AiDjModelManager? = null

    @Inject
    fun attachAiDjModelManager(manager: com.rexmusic.app.audio.autodj.AiDjModelManager) {
        aiDjModelManagerRef = manager
    }

    @Inject
    fun attachSpotifySource(source: com.rexmusic.app.data.spotify.SpotifySource) {
        spotifySource = source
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

    // Tracks explicitly inserted by user ("Play Next" / queue) that Auto DJ must never reorder/skip
    private val userPriorityTrackIds = HashSet<Long>()
    private val recentlyPlayedIds = ArrayDeque<Long>()

    private var currentAutoDjSettings = AutoDjSettings()
    private var lyricsAutoFetchEnabled = true
    @Volatile private var currentLyricsProvider: LyricsProviderPreference = LyricsProviderPreference.LRCLIB
    @Volatile private var currentActiveOnlineSource: String = "YOUTUBE_MUSIC"
    @Volatile private var currentSpotifyShareListening: Boolean = true
    @Volatile private var isYouTubeSignedIn: Boolean = false
    @Volatile private var latestYtCookieHeader: String = ""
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
                    val cachedSilence = analyzer.getCachedSilence(targetTrack.id, targetTrack.fileSizeBytes)
                    engine.loadTrack(
                        track = targetTrack,
                        startPositionMs = 0L,
                        autoPlay = autoPlay,
                        initialSilence = cachedSilence
                    )
                    if (cachedSilence == null && currentAutoDjSettings.autoSkipSilenceEnabled) {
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

            // Sync active-session liked badge cleanly without slowing track start
            if (track.isSpotifyStream) {
                val likedSpIds = runCatching { spotifySource?.likedTrackIdsSnapshot() }.getOrNull().orEmpty()
                val spId = track.resolvedSpotifyTrackId
                val shouldBeFav = !spId.isNullOrBlank() && spId in likedSpIds
                if (spId != null && shouldBeFav != track.isFavorite) {
                    _queue.update { list ->
                        val idx = _currentIndex.value
                        if (idx in list.indices && list[idx].id == track.id) {
                            list.toMutableList().apply { set(idx, list[idx].copy(isFavorite = shouldBeFav)) }
                        } else list
                    }
                    bumpTimelineSync()
                }
            } else if (track.resolvedYoutubeVideoId != null && !track.isFavorite) {
                val likedYtIds = runCatching { youtubeOnlineRepo.likedVideoIdsSnapshot() }.getOrDefault(emptySet())
                if (track.resolvedYoutubeVideoId in likedYtIds) {
                    _queue.update { list ->
                        val idx = _currentIndex.value
                        if (idx in list.indices && list[idx].id == track.id) {
                            list.toMutableList().apply { set(idx, list[idx].copy(isFavorite = true)) }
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
                analyzer.analyzeSilenceUri(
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
                        !currentAutoDjSettings.automixEnabled -> "Direct PCM"
                        currentAutoDjSettings.autoDjEnabled -> "Auto DJ Dual-Deck"
                        else -> "Dual-Deck Automix"
                    },
                    playbackOrigin = origin,
                    streamSourceLabel = sourceLabel.ifBlank { origin.playerBannerLabel },
                    errorMessage = error
                )
            }.collect { state ->
                _uiState.value = state
            }
        }

        // Unified Dual-Deck Auto DJ live console state (Offline PCM DualDeck OR Online AI Party DJ Decks A ↔ B)
        scope.launch {
            combine(
                _activeEngineOnline,
                engine.autoDjState,
                _uiState,
                _unifiedPositionMs,
                onlineExoPlayer.djTelemetry
            ) { isOnline, localState, ui, posMs, tel ->
                if (!isOnline) {
                    val cur = ui.currentTrack
                    val nxt = localState.nextRecommendedTrack
                    val vibesA = cur?.let { com.rexmusic.app.audio.autodj.TrackVibeClassifier.classify(it).map { t -> t.label } }.orEmpty()
                    val vibesB = nxt?.let { com.rexmusic.app.audio.autodj.TrackVibeClassifier.classify(it).map { t -> t.label } }.orEmpty()
                    val packReady = aiDjModelManagerRef?.isPackInstalled == true
                    localState.copy(
                        primaryDeck = localState.primaryDeck.copy(vibeTags = vibesA),
                        secondaryDeck = localState.secondaryDeck.copy(vibeTags = vibesB),
                        activeStyle = currentAutoDjSettings.transitionStyle.takeUnless {
                            it == com.rexmusic.app.domain.model.DjTransitionStyle.AUTO
                        } ?: com.rexmusic.app.domain.model.DjTransitionStyle.BASS_SWAP_BLEND,
                        aiStemPackInstalled = packReady,
                        isOnlineMode = false
                    )
                } else {
                    val currentTrack = ui.currentTrack
                    val nextIdx = computeNextIndex()
                    val nextTrack = nextIdx?.let { ui.queue.getOrNull(it) }
                    val durMs = ui.durationMs.takeIf { it > 0L } ?: (currentTrack?.durationMs ?: 0L)
                    val packReady = aiDjModelManagerRef?.isPackInstalled == true
                    val phase = when {
                        tel.isCrossfading -> com.rexmusic.app.domain.model.TransitionPhase.CROSSFADING
                        nextTrack != null && (tel.standbyReady || (currentAutoDjSettings.automixEnabled && (currentAutoDjSettings.autoDjEnabled || currentAutoDjSettings.crossfadeEnabled))) ->
                            com.rexmusic.app.domain.model.TransitionPhase.PRELOADING
                        else -> com.rexmusic.app.domain.model.TransitionPhase.IDLE
                    }
                    val reasonText = when {
                        tel.isCrossfading && nextTrack != null ->
                            "${tel.activeStyle.shortLabel} (${(tel.progress * 100).toInt()}%) • → ${nextTrack.title}" +
                                if (tel.stemMashupActive) " • AI Vocal Stem Active" else ""
                        nextTrack != null && tel.standbyReady ->
                            "Deck B preloaded • Next: ${tel.activeStyle.label} into ${nextTrack.title}"
                        nextTrack != null && currentAutoDjSettings.automixEnabled && currentAutoDjSettings.autoDjEnabled ->
                            "AI Party DJ armed (${tel.activeStyle.shortLabel}) • Next: ${nextTrack.title}"
                        nextTrack != null ->
                            "Next in queue: ${nextTrack.title}"
                        else ->
                            "Standby — add another song to the queue to mix"
                    }
                    val compat = if (currentTrack != null && nextTrack != null) {
                        val ta = com.rexmusic.app.audio.autodj.TrackVibeClassifier.classify(currentTrack)
                        val tb = com.rexmusic.app.audio.autodj.TrackVibeClassifier.classify(nextTrack)
                        com.rexmusic.app.audio.autodj.TrackVibeClassifier.tagOverlapScore(ta, tb) * 0.45f + 0.45f
                    } else null
                    com.rexmusic.app.domain.model.AutoDjLiveState(
                        phase = phase,
                        activeDeck = com.rexmusic.app.domain.model.DeckId.A,
                        primaryDeck = com.rexmusic.app.domain.model.DeckSnapshot(
                            deckId = com.rexmusic.app.domain.model.DeckId.A,
                            track = currentTrack,
                            positionMs = posMs,
                            durationMs = durMs,
                            gain = if (tel.isCrossfading) tel.deckAGain else 1f,
                            bpm = tel.deckABpm ?: currentTrack?.bpm,
                            musicalKey = currentTrack?.musicalKey,
                            isPlaying = ui.isPlaying,
                            lowKilled = tel.deckALowKill,
                            vibeTags = tel.deckAVibes.ifEmpty {
                                currentTrack?.let { com.rexmusic.app.audio.autodj.TrackVibeClassifier.classify(it).map { t -> t.label } }.orEmpty()
                            }
                        ),
                        secondaryDeck = com.rexmusic.app.domain.model.DeckSnapshot(
                            deckId = com.rexmusic.app.domain.model.DeckId.B,
                            track = nextTrack,
                            positionMs = 0L,
                            durationMs = nextTrack?.durationMs ?: 0L,
                            gain = if (tel.isCrossfading) tel.deckBGain else 0f,
                            bpm = tel.deckBBpm ?: nextTrack?.bpm,
                            musicalKey = nextTrack?.musicalKey,
                            isPlaying = tel.isCrossfading,
                            lowKilled = tel.deckBLowKill,
                            vibeTags = tel.deckBVibes.ifEmpty {
                                nextTrack?.let { com.rexmusic.app.audio.autodj.TrackVibeClassifier.classify(it).map { t -> t.label } }.orEmpty()
                            }
                        ),
                        transitionProgress = tel.progress,
                        compatibilityScore = compat?.coerceIn(0f, 1f),
                        nextRecommendedTrack = nextTrack,
                        reason = reasonText,
                        activeStyle = tel.activeStyle,
                        filterSweepAmount = tel.filterSweepAmount,
                        echoWetAmount = tel.echoWetAmount,
                        tempoSyncRatio = tel.tempoSyncRatio,
                        aiStemPackInstalled = packReady,
                        stemMashupActive = tel.stemMashupActive,
                        isOnlineMode = true
                    )
                }
            }.collect { live ->
                _autoDjState.value = live
            }
        }

        onlineExoPlayer.registerStreamFallbackProviders(
            innerTubeProvider = { vid -> youtubeOnlineRepo.resolveDirectInnerTubePlayerDescriptors(vid) },
            ytDlpProvider = { vid -> youtubeDlAcquirer.resolveStreamDescriptorsViaYtDlp(vid, latestYtCookieHeader) }
        )

        scope.launch {
            prefsRepo.youtubeCredentials.collect { creds ->
                latestYtCookieHeader = creds.cookieHeader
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
                val wasSkipSilence = currentAutoDjSettings.autoSkipSilenceEnabled
                val wasOnlineMix = currentAutoDjSettings.automixEnabled &&
                    (currentAutoDjSettings.crossfadeEnabled || currentAutoDjSettings.autoDjEnabled)
                currentAutoDjSettings = prefs.autoDjSettings
                val nowOnlineMix = prefs.autoDjSettings.automixEnabled &&
                    (prefs.autoDjSettings.crossfadeEnabled || prefs.autoDjSettings.autoDjEnabled)
                onlineExoPlayer.configureOnlineAutoDj(prefs.autoDjSettings)
                if (!wasOnlineMix && nowOnlineMix && _activeEngineOnline.value) {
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

                engine.updateAutoDjSettings(prefs.autoDjSettings)
                if (!wasSkipSilence && prefs.autoDjSettings.autoSkipSilenceEnabled) {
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
        var changed = false
        _queue.update { curQueue ->
            curQueue.map { item ->
                val matches = if (cleanSp != null) {
                    item.resolvedSpotifyTrackId == cleanSp
                } else {
                    !item.isSpotifyStream && item.resolvedYoutubeVideoId == onlineId
                }
                if (matches && item.isFavorite != isFavorite) {
                    changed = true
                    item.copy(isFavorite = isFavorite)
                } else item
            }
        }
        if (changed) bumpTimelineSync()
    }

    fun setTrackFavorite(trackId: Long, isFavorite: Boolean) {
        val matchedTrack = _queue.value.firstOrNull { it.id == trackId }
        if (isFavorite && trackId in _dislikedTrackIds.value) {
            _dislikedTrackIds.value = _dislikedTrackIds.value - trackId
        }
        _queue.update { curQueue ->
            curQueue.map { item ->
                if (item.id == trackId) item.copy(isFavorite = isFavorite) else item
            }
        }
        scope.launch(Dispatchers.IO) {
            if (trackId > 0L) {
                libraryRepository.toggleFavorite(trackId, isFavorite)
            }
            val target = matchedTrack ?: _queue.value.firstOrNull { it.id == trackId }
            if (target != null && target.isSpotifyStream) {
                runCatching { spotifySource?.setTrackFavorite(target, isFavorite) }
            } else if (target != null && !target.resolvedYoutubeVideoId.isNullOrBlank() && isYouTubeSignedIn) {
                runCatching { youtubeOnlineRepo.syncTrackFavoriteWithYouTube(target, isFavorite) }
            }
        }
    }

    fun toggleCurrentFavorite() {
        val current = _queue.value.getOrNull(_currentIndex.value) ?: return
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
            val cachedSilence = analyzer.getCachedSilence(target.id, target.fileSizeBytes)
            withContext(Dispatchers.IO) {
                engine.loadTrack(
                    track = target,
                    startPositionMs = prefs.lastPositionMs,
                    autoPlay = false,
                    initialSilence = cachedSilence
                )
                if (cachedSilence == null && prefs.autoDjSettings.autoSkipSilenceEnabled) {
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

    fun triggerManualMixNow() {
        if (_activeEngineOnline.value) {
            val nextIdx = computeNextIndex() ?: return
            val nextTrack = _queue.value.getOrNull(nextIdx) ?: return
            scope.launch(Dispatchers.IO) {
                val resolvedNext = runCatching { unifiedResolver.resolveForPlayback(nextTrack) }.getOrNull()
                if (resolvedNext != null && resolvedNext.useOnlineExoEngine) {
                    val mixed = onlineExoPlayer.triggerManualCrossfadeNow(resolvedNext.track, currentOnlineQuality)
                    if (!mixed) {
                        withContext(Dispatchers.Main.immediate) { skipNext() }
                    }
                } else {
                    withContext(Dispatchers.Main.immediate) { skipNext() }
                }
            }
            return
        }
        if (engine.autoDjState.value.nextRecommendedTrack == null) {
            prepareNextForPreload()
        }
        if (engine.autoDjState.value.nextRecommendedTrack != null) {
            engine.triggerManualCrossfadeNow()
        }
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
        if (track.id > 0L) {
            recentlyPlayedIds.addLast(track.id)
            while (recentlyPlayedIds.size > 20) recentlyPlayedIds.removeFirst()
        }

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
                delay(450L)
                analyzeTrackIfNeeded(track)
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
        } else if (endedTrack.isSpotifyStream && currentOnlineModeEnabled == true && currentAutoDjSettings.autoDjEnabled) {
            val spId = endedTrack.resolvedSpotifyTrackId ?: return
            scope.launch(Dispatchers.IO) {
                val radioTracks = spotifySource?.fetchRadioTracksForTrack(endedTrack)?.getOrDefault(emptyList()).orEmpty()
                    .map { it.toPlayableStreamTrack() }
                if (radioTracks.isNotEmpty() && _queue.value.getOrNull(_currentIndex.value)?.resolvedSpotifyTrackId == spId) {
                    val base = _queue.value
                    _queue.value = base + radioTracks
                    val nextTargetIdx = base.size
                    _currentIndex.value = nextTargetIdx
                    loadTrackOffMain(radioTracks.first(), completedPrevious = null, autoPlay = true)
                }
            }
        } else if (endedTrack.isOnlineStream && currentOnlineModeEnabled == true && currentAutoDjSettings.autoDjEnabled) {
            val vid = endedTrack.resolvedYoutubeVideoId ?: return
            scope.launch(Dispatchers.IO) {
                val radioTracks = youtubeOnlineRepo.fetchWatchRadioTracks(vid).getOrDefault(emptyList())
                    .map { it.toPlayableStreamTrack() }
                if (radioTracks.isNotEmpty() && _queue.value.getOrNull(_currentIndex.value)?.resolvedYoutubeVideoId == vid) {
                    val base = _queue.value
                    _queue.value = base + radioTracks
                    val nextTargetIdx = base.size
                    _currentIndex.value = nextTargetIdx
                    loadTrackOffMain(radioTracks.first(), completedPrevious = null, autoPlay = true)
                }
            }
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

        var nextTrack = queue[nextIdx]
        val isManuallyPinned = nextTrack.id in userPriorityTrackIds

        // Only reorder upcoming tracks via TransitionScorer when tracks actually carry local BPM/energy analysis.
        // Never scramble online playlists/mixes where bpm is null (fixes Next jumping to an unexpected track!).
        if (currentAutoDjSettings.automixEnabled &&
            currentAutoDjSettings.autoDjEnabled &&
            !isManuallyPinned &&
            !current.isOnlineStream &&
            current.bpm != null &&
            curIdx + 1 < queue.size - 1
        ) {
            val upcomingPool = queue.subList(curIdx + 1, queue.size)
                .filter { it.id !in userPriorityTrackIds && !it.isOnlineStream && it.bpm != null }
            val picked = TransitionScorer.pickBestCandidate(
                current = current,
                candidates = upcomingPool,
                recentlyPlayedIds = recentlyPlayedIds.toSet(),
                settings = currentAutoDjSettings
            )
            if (picked != null && picked.first.id != nextTrack.id) {
                // Reorder upcoming Auto DJ pool cleanly without touching user-pinned items
                val mutable = queue.toMutableList()
                val oldPos = mutable.indexOfFirst { it.id == picked.first.id }
                if (oldPos > curIdx + 1) {
                    val chosen = mutable.removeAt(oldPos)
                    mutable.add(curIdx + 1, chosen)
                    _queue.value = mutable
                    nextTrack = chosen
                }
            }
        }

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
                // Let the active song reach STATE_READY first before warming up the single next track URL
                // and arming the lazy equal-power Auto DJ standby deck (~10s before crossfade).
                if (resolvedNext.useOnlineExoEngine &&
                    currentAutoDjSettings.automixEnabled &&
                    (currentAutoDjSettings.autoDjEnabled || currentAutoDjSettings.crossfadeEnabled)
                ) {
                    delay(650L)
                    onlineExoPlayer.preloadNextForAutoDj(resolvedNext.track, currentOnlineQuality)
                }
            } else {
                analyzeTrackIfNeeded(resolvedNext.track)
                val refreshed = libraryRepository.getTrackById(resolvedNext.track.id) ?: resolvedNext.track
                val nextSilence = if (currentAutoDjSettings.autoSkipSilenceEnabled) {
                    runCatching {
                        analyzer.analyzeSilenceUri(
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

    private suspend fun analyzeTrackIfNeeded(track: Track) {
        if (track.id <= 0L || track.isOnlineStream) return
        if (track.bpm != null && track.energy != null && track.musicalKey != null) return
        val result = runCatching {
            analyzer.analyzeUri(Uri.parse(track.contentUri), track.durationMs)
        }.getOrNull() ?: return
        if (trackDao.getTrackById(track.id) == null) return
        runCatching {
            trackDao.updateAudioAnalysis(
                trackId = track.id,
                bpm = result.bpm,
                energy = result.energy,
                musicalKey = result.musicalKey,
                introEndMs = result.introEndMs,
                outroStartMs = result.outroStartMs
            )
        }
        // Refresh in-memory queue item with computed BPM/Energy/Key
        _queue.update { list ->
            list.map { item ->
                if (item.id == track.id) {
                    item.copy(
                        bpm = result.bpm,
                        energy = result.energy,
                        musicalKey = result.musicalKey,
                        introEndMs = result.introEndMs,
                        outroStartMs = result.outroStartMs
                    )
                } else item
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
}
