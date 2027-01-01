package com.rexmusic.app.audio.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import java.io.File
import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.audio.dsp.DeckGainAudioProcessor
import com.rexmusic.app.audio.dsp.RexDspAudioProcessor
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.domain.model.CrossfadeSettings
import com.rexmusic.app.audio.streaming.OnlineStreamResolver
import com.rexmusic.app.audio.streaming.YoutubeChunkedOkHttpDataSource
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.ResolvedAudioStream
import com.rexmusic.app.domain.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared Media3 ExoPlayer audio streaming deck wired directly through [DeckGainAudioProcessor]
 * and [YoutubeChunkedOkHttpDataSource] so streamed YouTube Music tracks buffer cleanly in chunks,
 * share RexDSP 12-stage processing, Per-Device EQ profiles, 60fps Karaoke Lyrics positioning,
 * beat visualizers, seamless equal-power crossfade, and automatic stream fallback recovery.
 */
@UnstableApi
@Singleton
class OnlineExoPlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dspEngine: RexDspEngine,
    private val streamResolver: OnlineStreamResolver,
    private val okHttpClient: OkHttpClient
) {
    sealed class Event {
        data class TrackEnded(val track: Track) : Event()
        data class TrackCrossfaded(val newTrack: Track, val completedTrack: Track) : Event()
        data class PlaybackError(val message: String, val failedTrack: Track) : Event()
        data class StreamInfoReady(val track: Track, val stream: ResolvedAudioStream) : Event()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _playbackReadySignal = MutableStateFlow(0L)
    val playbackReadySignal: StateFlow<Long> = _playbackReadySignal.asStateFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val _isCrossfading = MutableStateFlow(false)
    val isCrossfading: StateFlow<Boolean> = _isCrossfading.asStateFlow()

    private val _crossfadeProgress = MutableStateFlow(0f)
    val crossfadeProgress: StateFlow<Float> = _crossfadeProgress.asStateFlow()

    private val _deckAGain = MutableStateFlow(1f)
    val deckAGain: StateFlow<Float> = _deckAGain.asStateFlow()

    private val _deckBGain = MutableStateFlow(0f)
    val deckBGain: StateFlow<Float> = _deckBGain.asStateFlow()

    private val _standbyTrackFlow = MutableStateFlow<Track?>(null)
    val standbyTrackFlow: StateFlow<Track?> = _standbyTrackFlow.asStateFlow()

    private val _standbyReadyFlow = MutableStateFlow(false)
    val standbyReadyFlow: StateFlow<Boolean> = _standbyReadyFlow.asStateFlow()

    private var deckAGainProcessor = DeckGainAudioProcessor(masterDspEngine = dspEngine)
    private var deckBGainProcessor = DeckGainAudioProcessor(masterDspEngine = dspEngine)

    private var player: ExoPlayer? = null
    private var standbyPlayer: ExoPlayer? = null
    private var progressiveSourceFactory: ProgressiveMediaSource.Factory? = null
    private var positionTickerJob: Job? = null
    private var activeLoadJob: Job? = null
    private var bufferingWatchdogJob: Job? = null
    private var standbyPrepJob: Job? = null
    private var crossfadeJob: Job? = null
    private var activeDeckListener: Player.Listener? = null
    private var finalizeCrossfadeNow: (() -> Unit)? = null
    private var standbyErrorListener: Player.Listener? = null

    @Volatile private var onlineCrossfadeEnabled: Boolean = false
    @Volatile private var onlineCrossfadeDurationMs: Long = 5_000L
    @Volatile private var standbyTrack: Track? = null
    @Volatile private var standbyResolved: ResolvedAudioStream? = null
    @Volatile private var standbyQuality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC
    @Volatile private var standbyPlayerPreparedForVideoId: String? = null
    @Volatile private var crossfadeInProgress: Boolean = false

    fun configureOnlineCrossfade(settings: CrossfadeSettings) {
        val enabled = settings.crossfadeEnabled && settings.crossfadeDurationSec > 0f
        onlineCrossfadeEnabled = enabled
        val durSec = settings.crossfadeDurationSec.coerceIn(1.5f, settings.maxCrossfadeDurationSec)
        onlineCrossfadeDurationMs = (durSec * 1000f).toLong()
        if (!enabled) {
            scope.launch(Dispatchers.Main.immediate) { cancelStandbyAndCrossfade() }
        }
    }

    /**
     * Warms stream metadata/cache for the next queued online track immediately WITHOUT spawning a
     * second decoder yet; the lightweight standby `ExoPlayer` is lazily allocated only ~14s before
     * the crossfade window to keep RAM, CPU, and battery minimal during steady playback.
     */
    suspend fun preloadNextForCrossfade(nextTrack: Track, quality: OnlineStreamQuality) {
        val videoId = nextTrack.resolvedYoutubeVideoId ?: return
        standbyTrack = nextTrack
        _standbyTrackFlow.value = nextTrack
        standbyQuality = quality
        val resolved = runCatching {
            streamResolver.resolveAudioStream(videoId, quality, forceRefresh = false).getOrNull()
        }.getOrNull() ?: return
        if (standbyTrack?.resolvedYoutubeVideoId == videoId) {
            standbyResolved = resolved
            _standbyReadyFlow.value = true
        }
    }

    fun clearStandbyTrack() {
        standbyTrack = null
        standbyResolved = null
        _standbyTrackFlow.value = null
        _standbyReadyFlow.value = false
        scope.launch(Dispatchers.Main.immediate) {
            if (!crossfadeInProgress) {
                cancelStandbyAndCrossfade()
            }
        }
    }

    private fun cancelStandbyAndCrossfade() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        standbyPrepJob?.cancel()
        standbyPrepJob = null
        finalizeCrossfadeNow = null
        crossfadeInProgress = false
        _isCrossfading.value = false
        _crossfadeProgress.value = 0f
        _deckAGain.value = 1f
        _deckBGain.value = 0f
        _standbyReadyFlow.value = false
        standbyPlayerPreparedForVideoId = null
        deckAGainProcessor.control.reset()
        deckBGainProcessor.control.reset()
        runCatching {
            standbyPlayer?.let { aux ->
                standbyErrorListener?.let { aux.removeListener(it) }
                aux.stop()
                aux.clearMediaItems()
                aux.release()
            }
        }
        standbyErrorListener = null
        standbyPlayer = null
        player?.volume = pendingVolume
    }

    private fun createAuxExoPlayer(): ExoPlayer {
        val auxGain = DeckGainAudioProcessor(masterDspEngine = dspEngine).also {
            it.snapGainTo(0f)
            deckBGainProcessor = it
        }
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(auxGain))
                    .build()
            }
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(12_000, 45_000, 250, 750)
            .build()
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        return ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(audioAttrs, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(false)
            .build()
            .also { aux ->
                aux.volume = 0f
                val errListener = object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (player !== aux && !crossfadeInProgress) {
                            standbyPlayerPreparedForVideoId = null
                            _standbyReadyFlow.value = false
                        }
                    }
                }
                standbyErrorListener = errListener
                aux.addListener(errListener)
            }
    }

    private fun maybeWarmStandbyDeck() {
        if (!onlineCrossfadeEnabled || crossfadeInProgress) return
        val next = standbyTrack ?: return
        val resolved = standbyResolved ?: return
        val nextVid = next.resolvedYoutubeVideoId ?: return
        if (standbyPlayerPreparedForVideoId == nextVid && standbyPlayer != null) return
        if (standbyPrepJob?.isActive == true) return
        val sourceFactory = progressiveSourceFactory ?: return
        standbyPrepJob = scope.launch(Dispatchers.Main.immediate) {
            val deckB = standbyPlayer ?: createAuxExoPlayer().also { standbyPlayer = it }
            val uri = Uri.parse(resolved.url)
            val item = MediaItem.Builder()
                .setUri(uri)
                .setMimeType(resolved.mimeType)
                .setCustomCacheKey(stableCacheKeyFromUri(uri))
                .build()
            deckBGainProcessor.snapGainTo(0f)
            deckB.volume = 0f
            deckB.playWhenReady = false
            deckB.setMediaSource(sourceFactory.createMediaSource(item), 0L)
            deckB.prepare()
            standbyPlayerPreparedForVideoId = nextVid
        }
    }

    private fun maybeStartEqualPowerCrossfade() {
        if (!onlineCrossfadeEnabled || crossfadeInProgress) return
        val deckA = player ?: return
        val deckB = standbyPlayer ?: return
        val next = standbyTrack ?: return
        val resolved = standbyResolved ?: return
        val completed = activeTrack ?: return
        if (standbyPlayerPreparedForVideoId != next.resolvedYoutubeVideoId) return
        if (deckB.playbackState != Player.STATE_READY) return

        crossfadeInProgress = true
        _isCrossfading.value = true
        _crossfadeProgress.value = 0f

        val effectiveMs = onlineCrossfadeDurationMs.coerceIn(1_500L, 15_000L)
        val remainingMs = deckA.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?.let { (it - deckA.currentPosition).coerceAtLeast(0L) }
        val xfadeMs = computeClampedCrossfadeDurationMs(effectiveMs, remainingMs)

        val promoted = AtomicBoolean(false)
        val promoteDeckB: () -> Unit = {
            if (promoted.compareAndSet(false, true)) {
                finalizeCrossfadeNow = null
                crossfadeJob?.cancel()
                crossfadeJob = null

                // 1. Transfer audio focus + becoming-noisy to Deck B BEFORE releasing Deck A so Deck B never pauses.
                val focusAttrs = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build()
                standbyErrorListener?.let { deckB.removeListener(it) }
                standbyErrorListener = null
                deckB.setAudioAttributes(focusAttrs, /* handleAudioFocus = */ true)
                deckB.setHandleAudioBecomingNoisy(true)
                deckB.volume = pendingVolume
                if (!userPausedExplicitly && !deckB.playWhenReady) {
                    deckB.playWhenReady = true
                    deckB.play()
                }

                // 2. Detach listener and retire Deck A cleanly.
                activeDeckListener?.let { deckA.removeListener(it) }
                activeDeckListener = null
                player = deckB
                runCatching {
                    deckA.stop()
                    deckA.clearMediaItems()
                    deckA.release()
                }

                // 3. Promote Deck B's gain processor and continue seamlessly from Deck B's live crossfaded position!
                deckBGainProcessor.control.reset()
                deckAGainProcessor = deckBGainProcessor
                deckBGainProcessor = DeckGainAudioProcessor(masterDspEngine = dspEngine)
                attachDeckListener(deckB)

                standbyPlayer = null
                standbyPlayerPreparedForVideoId = null
                standbyTrack = null
                standbyResolved = null
                _standbyTrackFlow.value = null
                _standbyReadyFlow.value = false
                activeTrack = next
                activeResolved = resolved
                activeUrl = resolved.url
                hasReachedReadyForAttempt = true
                crossfadeInProgress = false
                _isCrossfading.value = false
                _crossfadeProgress.value = 0f
                _deckAGain.value = 1f
                _deckBGain.value = 0f

                val livePos = deckB.currentPosition.coerceAtLeast(0L)
                _positionMs.value = livePos
                val dur = deckB.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                    ?: resolved.durationMs.takeIf { it > 0L }
                    ?: next.durationMs
                _durationMs.value = dur
                _isBuffering.value = false
                _events.tryEmit(Event.TrackCrossfaded(newTrack = next, completedTrack = completed))
                _events.tryEmit(Event.StreamInfoReady(next, resolved))
                syncPlayingState(deckB.isPlaying || (deckB.playWhenReady && !userPausedExplicitly))
            }
        }
        finalizeCrossfadeNow = promoteDeckB

        crossfadeJob = scope.launch(Dispatchers.Main.immediate) {
            deckBGainProcessor.snapGainTo(0f)
            deckB.volume = 0f
            deckB.playWhenReady = true
            deckB.play()

            val startAt = android.os.SystemClock.elapsedRealtime()
            while (isActive && !promoted.get()) {
                if (deckA.playbackState == Player.STATE_ENDED) break
                val elapsed = android.os.SystemClock.elapsedRealtime() - startAt
                val t = (elapsed.toFloat() / xfadeMs.toFloat()).coerceIn(0f, 1f)

                val gA = CrossfadeCurve.equalPowerOut(t)
                val gB = CrossfadeCurve.equalPowerIn(t)

                deckAGainProcessor.control.deckGain = gA
                deckBGainProcessor.control.deckGain = gB
                deckA.volume = pendingVolume
                deckB.volume = computeIncomingDeckVolume(pendingVolume, elapsed, t)
                _crossfadeProgress.value = t
                _deckAGain.value = gA
                _deckBGain.value = gB
                if (t >= 1f) break
                delay(33L)
            }

            if (isActive && !promoted.get()) {
                promoteDeckB()
            }
        }
    }

    private var activeTrack: Track? = null
    private var activeResolved: ResolvedAudioStream? = null
    private var activeUrl: String? = null
    private var currentQuality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC
    private var fallbackCursor = 0
    private var freshReextractAttempts = 0
    private val failedClientsThisTrack = LinkedHashSet<String>()
    private var hasReachedReadyForAttempt = false
    private var pendingVolume = 1.0f
    private var requestedAutoPlay = true
    @Volatile private var userPausedExplicitly = false
    private val loadGeneration = AtomicLong(0L)
    private var streamDiskCache: SimpleCache? = null

    private fun getOrCreateStreamCache(): SimpleCache? {
        streamDiskCache?.let { return it }
        return runCatching {
            val cacheDir = File(context.cacheDir, "rex_online_stream_cache").apply { mkdirs() }
            val evictor = LeastRecentlyUsedCacheEvictor(180L * 1024L * 1024L) // 180 MB bounded LRU disk audio cache
            val dbProvider = StandaloneDatabaseProvider(context)
            SimpleCache(cacheDir, evictor, dbProvider).also { streamDiskCache = it }
        }.getOrNull()
    }

    suspend fun warmUpExtractor() {
        streamResolver.warmUp()
    }

    suspend fun prefetchTrackStream(track: Track, quality: OnlineStreamQuality) {
        val videoId = track.resolvedYoutubeVideoId ?: return
        runCatching { streamResolver.resolveAudioStream(videoId, quality, forceRefresh = false) }
    }

    fun updateYouTubeSessionCookies(
        cookieHeader: String,
        sapisid: String = "",
        visitorData: String = "",
        authUserIndex: String = "0"
    ) {
        streamResolver.updateSessionCookies(
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            visitorData = visitorData,
            authUserIndex = authUserIndex
        )
    }

    fun registerStreamFallbackProviders(
        innerTubeProvider: suspend (videoId: String) -> List<com.rexmusic.app.audio.streaming.AudioCandidateDescriptor>,
        ytDlpProvider: suspend (videoId: String) -> List<com.rexmusic.app.audio.streaming.AudioCandidateDescriptor>
    ) {
        streamResolver.registerFallbackProviders(innerTubeProvider, ytDlpProvider)
    }

    fun registerMultiRuntimeStreamProviders(
        primaryInnerTubeProvider: suspend (videoId: String, excludedClients: Set<String>) -> List<com.rexmusic.app.audio.streaming.AudioCandidateDescriptor>,
        secondaryInnerTubeProvider: suspend (videoId: String, excludedClients: Set<String>) -> List<com.rexmusic.app.audio.streaming.AudioCandidateDescriptor>,
        ytDlpProvider: suspend (videoId: String) -> List<com.rexmusic.app.audio.streaming.AudioCandidateDescriptor>
    ) {
        streamResolver.registerMultiRuntimeProviders(
            primaryInnerTubeProvider = primaryInnerTubeProvider,
            secondaryInnerTubeProvider = secondaryInnerTubeProvider,
            ytDlpProvider = ytDlpProvider
        )
    }

    fun isPreparedForTrack(videoId: String): Boolean {
        val exo = player ?: return false
        if (activeTrack?.resolvedYoutubeVideoId != videoId) return false
        return exo.playbackState != Player.STATE_IDLE && exo.playerError == null
    }

    private fun ensurePlayerOnMain(): ExoPlayer {
        player?.let { return it }
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(deckAGainProcessor))
                    .build()
            }
        }

        val chunkedDataSourceFactory = YoutubeChunkedOkHttpDataSource.Factory(
            okHttpClient = okHttpClient,
            userAgent = STREAM_USER_AGENT
        )
        val mediaDataSourceFactory: DataSource.Factory = getOrCreateStreamCache()?.let { cache ->
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(chunkedDataSourceFactory)
                .setCacheKeyFactory(
                    CacheKeyFactory { dataSpec: DataSpec ->
                        dataSpec.key ?: stableCacheKeyFromUri(dataSpec.uri)
                    }
                )
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } ?: chunkedDataSourceFactory

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

        // Fast bounded retry (2 retries on transient I/O/socket timeouts), soft immediate handoff on 403/410
        val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(MAX_LOAD_RETRY_COUNT) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                if (PlaybackExceptionHandler.isHttp403Or410(loadErrorInfo.exception)) {
                    return C.TIME_UNSET // Soft failure: skip retry loop & trigger dynamic URL refresh immediately
                }
                return if (loadErrorInfo.errorCount <= 1) 300L else 800L
            }
        }

        // ProgressiveMediaSource only — disable HLS/DASH adaptive manifests for stable single-file audio streaming
        progressiveSourceFactory = ProgressiveMediaSource.Factory(mediaDataSourceFactory, extractorsFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ LOAD_CONTROL_MIN_BUFFER_MS,
                /* maxBufferMs = */ 150_000,
                /* bufferForPlaybackMs = */ 250,
                /* bufferForPlaybackAfterRebufferMs = */ 900
            )
            .setBackBuffer(
                /* backBufferDurationMs = */ 30_000,
                /* retainBackBufferFromKeyframe = */ true
            )
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(audioAttrs, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also { exo ->
                exo.volume = pendingVolume
                player = exo
                attachDeckListener(exo)
            }
    }

    private fun attachDeckListener(owner: ExoPlayer) {
        activeDeckListener?.let { owner.removeListener(it) }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player !== owner) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        _isBuffering.value = true
                        startBufferingWatchdog(owner)
                    }
                    Player.STATE_READY -> {
                        hasReachedReadyForAttempt = true
                        activeUrl?.let { url ->
                            com.rexmusic.app.audio.streaming.InnerTubeClientHealthTracker.recordClientSuccess(
                                OnlineStreamResolver.clientTagFromUrl(url)
                            )
                        }
                        cancelBufferingWatchdog()
                        _isBuffering.value = false
                        val dur = owner.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        if (dur != null) {
                            _durationMs.value = dur
                        }
                        if (requestedAutoPlay && !userPausedExplicitly && !owner.playWhenReady) {
                            owner.playWhenReady = true
                            owner.play()
                        }
                        _playbackReadySignal.value = _playbackReadySignal.value + 1L
                        syncPlayingState(owner.isPlaying || (requestedAutoPlay && !userPausedExplicitly && owner.playWhenReady))
                    }
                    Player.STATE_ENDED -> {
                        cancelBufferingWatchdog()
                        if (crossfadeInProgress) {
                            // Deck A reached EOF while crossfade is active: promote Deck B right where it is (no 0:00 restart!).
                            finalizeCrossfadeNow?.invoke()
                            return
                        }
                        if (!shouldEmitTrackEnded(crossfadeInProgress = false, isCurrentPlayer = (player === owner))) {
                            return
                        }
                        _isBuffering.value = false
                        syncPlayingState(false)
                        stopTicker()
                        activeTrack?.let { finished ->
                            _events.tryEmit(Event.TrackEnded(finished))
                        }
                    }
                    Player.STATE_IDLE -> {
                        cancelBufferingWatchdog()
                        if (!crossfadeInProgress) {
                            _isBuffering.value = false
                            syncPlayingState(false)
                        }
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (player !== owner) return
                if (isPlaying) cancelBufferingWatchdog()
                if (!crossfadeInProgress) {
                    syncPlayingState(isPlaying)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== owner) return
                cancelBufferingWatchdog()
                if (crossfadeInProgress) {
                    finalizeCrossfadeNow?.invoke()
                    return
                }
                val track = activeTrack ?: return
                val gen = loadGeneration.get()
                val httpCode = PlaybackExceptionHandler.findHttpResponseCode(error)
                val isSoftHttpOrTimeout = httpCode == 403 || httpCode == 410 || httpCode == 416 || hasReachedReadyForAttempt
                scope.launch {
                    if (loadGeneration.get() == gen) {
                        tryRecoverFromStreamError(
                            track = track,
                            expectedGen = gen,
                            error = error,
                            httpCode = httpCode,
                            forceFreshDueToExpiry = isSoftHttpOrTimeout
                        )
                    }
                }
            }
        }
        activeDeckListener = listener
        owner.addListener(listener)
    }

    private fun startBufferingWatchdog(exo: ExoPlayer) {
        if (bufferingWatchdogJob?.isActive == true) return
        val startPos = exo.currentPosition.coerceAtLeast(0L)
        val watchedTrack = activeTrack ?: return
        val watchedGen = loadGeneration.get()
        val timeoutMs = bufferingTimeoutMsForAttempt(
            quality = currentQuality,
            hasReachedReady = hasReachedReadyForAttempt,
            fallbackCursor = fallbackCursor,
            didFreshReextract = freshReextractAttempts > 0
        )
        bufferingWatchdogJob = scope.launch(Dispatchers.Main.immediate) {
            delay(timeoutMs)
            val currentExo = player ?: return@launch
            if (isActive &&
                loadGeneration.get() == watchedGen &&
                currentExo.playbackState == Player.STATE_BUFFERING &&
                currentExo.playWhenReady &&
                activeTrack?.resolvedYoutubeVideoId == watchedTrack.resolvedYoutubeVideoId &&
                kotlin.math.abs(currentExo.currentPosition - startPos) < 500L
            ) {
                tryRecoverFromStreamError(
                    track = watchedTrack,
                    expectedGen = watchedGen,
                    error = IllegalStateException("Stream stalled > 5s while buffering (${currentQuality.label})"),
                    httpCode = null,
                    forceFreshDueToExpiry = true
                )
            }
        }
    }

    private fun cancelBufferingWatchdog() {
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
    }

    /**
     * Immediately halts any previous playback/load synchronously BEFORE off-thread track lookup
     * so rapid track switches never leave a stale track resolving or stalling auto-play.
     */
    fun prepareForIncomingTrack(track: Track, autoPlay: Boolean = true) {
        loadGeneration.incrementAndGet()
        activeLoadJob?.cancel()
        cancelBufferingWatchdog()
        stopTicker()
        scope.launch(Dispatchers.Main.immediate) { cancelStandbyAndCrossfade() }
        standbyTrack = null
        standbyResolved = null
        deckAGainProcessor.snapGainTo(1f)
        deckBGainProcessor.snapGainTo(0f)
        activeTrack = track
        activeResolved = null
        activeUrl = null
        requestedAutoPlay = autoPlay
        userPausedExplicitly = !autoPlay
        fallbackCursor = 0
        hasReachedReadyForAttempt = false
        freshReextractAttempts = 0
        failedClientsThisTrack.clear()
        _positionMs.value = 0L
        _durationMs.value = track.durationMs
        _isPlaying.value = false
        _isBuffering.value = true
        scope.launch(Dispatchers.Main.immediate) {
            player?.let { exo ->
                exo.playWhenReady = false
                exo.stop()
                exo.clearMediaItems()
            }
        }
    }

    suspend fun loadTrack(
        track: Track,
        quality: OnlineStreamQuality,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true
    ) {
        val myGen = loadGeneration.incrementAndGet()
        activeLoadJob?.cancel()
        cancelBufferingWatchdog()
        stopTicker()
        scope.launch(Dispatchers.Main.immediate) { cancelStandbyAndCrossfade() }
        standbyTrack = null
        standbyResolved = null
        currentQuality = quality
        deckAGainProcessor.snapGainTo(1f)
        deckBGainProcessor.snapGainTo(0f)
        activeTrack = track
        activeResolved = null
        activeUrl = null
        requestedAutoPlay = autoPlay
        userPausedExplicitly = !autoPlay
        fallbackCursor = 0
        hasReachedReadyForAttempt = false
        freshReextractAttempts = 0
        failedClientsThisTrack.clear()
        _positionMs.value = startPositionMs.coerceAtLeast(0L)
        _durationMs.value = track.durationMs
        _isPlaying.value = false
        _isBuffering.value = true

        // Stop and clear any previous track audio IMMEDIATELY so Song A never bleeds while resolving Song B
        withContext(Dispatchers.Main.immediate) {
            player?.let { exo ->
                exo.playWhenReady = false
                exo.stop()
                exo.clearMediaItems()
            }
        }

        val videoId = track.resolvedYoutubeVideoId
        if (videoId.isNullOrBlank()) {
            _isBuffering.value = false
            _events.tryEmit(Event.PlaybackError("Missing YouTube track identifier.", track))
            return
        }

        val resolverJob = scope.launch(Dispatchers.IO) {
            val prevPriority = runCatching { android.os.Process.getThreadPriority(android.os.Process.myTid()) }.getOrNull()
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            val resolvedRes = try {
                withTimeoutOrNull(INITIAL_RESOLVE_TIMEOUT_MS) {
                    streamResolver.resolveAudioStream(
                        videoId = videoId,
                        quality = quality,
                        forceRefresh = false,
                        preferYtDlpPrimary = false
                    )
                } ?: Result.failure(java.net.SocketTimeoutException("Timed out resolving audio stream for ${track.title}."))
            } finally {
                if (prevPriority != null) {
                    runCatching { android.os.Process.setThreadPriority(prevPriority) }
                }
            }
            if (loadGeneration.get() != myGen) return@launch
            val resolved = resolvedRes.getOrElse { err ->
                _isBuffering.value = false
                _isPlaying.value = false
                _events.tryEmit(
                    Event.PlaybackError(
                        err.message ?: "Unable to resolve audio stream for ${track.title}.",
                        track
                    )
                )
                return@launch
            }
            if (loadGeneration.get() != myGen || activeTrack?.resolvedYoutubeVideoId != videoId) return@launch

            activeResolved = resolved
            if (resolved.durationMs > 0L) {
                _durationMs.value = resolved.durationMs
            }
            _events.tryEmit(Event.StreamInfoReady(track, resolved))
            playUrlOnExo(resolved.url, resolved.mimeType, startPositionMs, autoPlay, myGen)
        }
        activeLoadJob = resolverJob
    }

    private suspend fun tryRecoverFromStreamError(
        track: Track,
        expectedGen: Long,
        error: Throwable,
        httpCode: Int?,
        forceFreshDueToExpiry: Boolean = false
    ) {
        if (loadGeneration.get() != expectedGen) return
        cancelBufferingWatchdog()
        val exo = player
        val resumePos = exo?.currentPosition?.coerceAtLeast(0L) ?: _positionMs.value
        val shouldPlay = if (resumePos == 0L) requestedAutoPlay else (exo?.playWhenReady ?: requestedAutoPlay)
        val resolved = activeResolved
        val decision = PlaybackExceptionHandler.classifyFailure(
            error = error,
            httpCode = httpCode,
            activeUrl = activeUrl,
            refreshAttemptsUsed = freshReextractAttempts,
            maxRefreshAttempts = MAX_FRESH_REEXTRACT_ATTEMPTS,
            excludeActiveClientOnStall = hasReachedReadyForAttempt || forceFreshDueToExpiry
        )
        if (decision is PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl) {
            decision.clientTagToExclude?.let { badClient ->
                failedClientsThisTrack.add(badClient)
                if (httpCode == 403 || httpCode == 410 || httpCode == 429 || hasReachedReadyForAttempt) {
                    com.rexmusic.app.audio.streaming.InnerTubeClientHealthTracker.recordClient403OrBlock(
                        clientTag = badClient,
                        immediatePenalty = hasReachedReadyForAttempt || httpCode == 429
                    )
                }
            }
        }

        // Discard stalled/expired MediaItem cleanly before swapping source without recreating ExoPlayer
        withContext(Dispatchers.Main.immediate) {
            player?.let { activeExo ->
                activeExo.stop()
                activeExo.clearMediaItems()
            }
        }

        // 1. Instant 0ms client hop: always try any DIFFERENT non-failed, unpenalized client in the current bundle!
        if (resolved != null && fallbackCursor < resolved.fallbackUrls.size) {
            var chosenIndex = -1
            for (idx in fallbackCursor until resolved.fallbackUrls.size) {
                val (candUrl, _) = resolved.fallbackUrls[idx]
                val candClient = OnlineStreamResolver.clientTagFromUrl(candUrl)
                if (candClient.isBlank() || (candClient !in failedClientsThisTrack &&
                        !com.rexmusic.app.audio.streaming.InnerTubeClientHealthTracker.isClientPenalized(candClient))
                ) {
                    chosenIndex = idx
                    break
                }
            }
            if (chosenIndex >= 0) {
                val (nextUrl, nextMime) = resolved.fallbackUrls[chosenIndex]
                fallbackCursor = chosenIndex + 1
                _isBuffering.value = true
                val fallbackLabel = if ("mp4" in nextMime.lowercase()) "M4A AAC Fallback" else "WebM Opus Fallback"
                _events.tryEmit(
                    Event.StreamInfoReady(
                        track,
                        resolved.copy(url = nextUrl, mimeType = nextMime, qualityLabel = fallbackLabel)
                    )
                )
                playUrlOnExo(nextUrl, nextMime, resumePos, shouldPlay, expectedGen)
                return
            }
        }

        // 2. Bounded, single-tier escalating recovery (guaranteed terminal failure instead of silent infinite buffering):
        //    0 -> Primary InnerTube (<= 5s, excluding failed clients)
        //    1 -> Secondary InnerTube Runtime (<= 6s, excluding failed clients)
        //    2 -> Bounded NewPipe + yt-dlp multi-tier (<= 12s, LOW quality)
        val videoId = track.resolvedYoutubeVideoId
        while (!videoId.isNullOrBlank() && freshReextractAttempts < MAX_FRESH_REEXTRACT_ATTEMPTS) {
            val attemptIdx = freshReextractAttempts
            freshReextractAttempts++
            _isBuffering.value = true
            streamResolver.invalidateStream(videoId)
            val fallbackQuality = when {
                attemptIdx == 0 -> currentQuality
                attemptIdx == 1 -> currentQuality.nextFallbackQuality() ?: currentQuality
                else -> OnlineStreamQuality.LOW
            }
            currentQuality = fallbackQuality
            val attemptTimeoutMs = when (attemptIdx) {
                0 -> 5_000L
                1 -> 6_000L
                else -> 12_000L
            }
            val refreshed = withTimeoutOrNull(attemptTimeoutMs) {
                streamResolver.resolveAudioStream(
                    videoId = videoId,
                    quality = fallbackQuality,
                    forceRefresh = true,
                    preferFallbackClients = true,
                    skipInnerTubePrimary = attemptIdx == 2,
                    excludedClients = if (attemptIdx >= 2) emptySet() else failedClientsThisTrack.toSet(),
                    preferYtDlpPrimary = false,
                    useSecondaryInnerTube = attemptIdx == 1,
                    strictSingleTier = attemptIdx < 2
                ).getOrNull()
            }
            if (loadGeneration.get() != expectedGen) return
            if (refreshed != null && activeTrack?.resolvedYoutubeVideoId == videoId) {
                activeResolved = refreshed
                fallbackCursor = 0
                _events.tryEmit(Event.StreamInfoReady(track, refreshed))
                playUrlOnExo(refreshed.url, refreshed.mimeType, resumePos, shouldPlay, expectedGen)
                return
            }
        }

        if (loadGeneration.get() != expectedGen) return
        _isBuffering.value = false
        syncPlayingState(false)
        val fatalMsg = if (decision is PlaybackExceptionHandler.RecoveryDecision.FatalError) {
            decision.message
        } else {
            error.localizedMessage ?: "Stream interrupted on ${track.title}."
        }
        _events.tryEmit(Event.PlaybackError(fatalMsg, track))
    }

    private suspend fun playUrlOnExo(
        url: String,
        mimeType: String,
        startPositionMs: Long,
        autoPlay: Boolean,
        expectedGen: Long
    ) = withContext(Dispatchers.Main.immediate) {
        if (loadGeneration.get() != expectedGen) return@withContext
        hasReachedReadyForAttempt = false
        activeUrl = url
        val exo = ensurePlayerOnMain()
        val sourceFactory = progressiveSourceFactory
            ?: return@withContext
        val cacheKey = stableCacheKeyFromUri(Uri.parse(url))
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMimeType(mimeType)
            .setCustomCacheKey(cacheKey)
            .build()
        val progressiveMediaSource = sourceFactory.createMediaSource(mediaItem)

        PlaybackExceptionHandler.safeExecutePlayerOp(
            onRecoverableException = { ex ->
                activeTrack?.let { tr ->
                    scope.launch {
                        if (loadGeneration.get() == expectedGen) {
                            tryRecoverFromStreamError(
                                track = tr,
                                expectedGen = expectedGen,
                                error = ex,
                                httpCode = PlaybackExceptionHandler.findHttpResponseCode(ex),
                                forceFreshDueToExpiry = true
                            )
                        }
                    }
                }
            }
        ) {
            val shouldPlay = !userPausedExplicitly && autoPlay
            exo.playWhenReady = shouldPlay
            exo.setMediaSource(progressiveMediaSource, startPositionMs.coerceAtLeast(0L))
            exo.prepare()
            if (shouldPlay && !exo.playWhenReady) {
                exo.playWhenReady = true
            }
            syncPlayingState(shouldPlay)
        }
    }

    private fun stableCacheKeyFromUri(uri: Uri): String {
        val vid = uri.getQueryParameter("id") ?: activeTrack?.resolvedYoutubeVideoId ?: ""
        val itag = uri.getQueryParameter("itag") ?: "auto"
        return if (vid.isNotBlank()) "yt_${vid}_itag_$itag" else uri.toString()
    }

    fun play() {
        userPausedExplicitly = false
        requestedAutoPlay = true
        scope.launch {
            player?.let { exo ->
                exo.playWhenReady = true
                exo.play()
                syncPlayingState(true)
            }
        }
    }

    fun pause() {
        userPausedExplicitly = true
        requestedAutoPlay = false
        scope.launch {
            if (crossfadeInProgress) {
                cancelStandbyAndCrossfade()
            }
            player?.let { exo ->
                exo.playWhenReady = false
                exo.pause()
                syncPlayingState(false)
            }
        }
    }

    fun stop() {
        loadGeneration.incrementAndGet()
        activeLoadJob?.cancel()
        cancelBufferingWatchdog()
        requestedAutoPlay = false
        userPausedExplicitly = true
        standbyTrack = null
        standbyResolved = null
        activeTrack = null
        activeResolved = null
        activeUrl = null
        _isBuffering.value = false
        _isPlaying.value = false
        _positionMs.value = 0L
        stopTicker()
        scope.launch {
            cancelStandbyAndCrossfade()
            player?.stop()
            player?.clearMediaItems()
        }
        dspEngine.resetVisualizer()
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        _positionMs.value = clamped
        scope.launch {
            if (crossfadeInProgress) {
                cancelStandbyAndCrossfade()
            }
            player?.seekTo(clamped)
        }
    }

    fun setVolume(vol: Float) {
        pendingVolume = vol.coerceIn(0f, 1f)
        scope.launch {
            player?.volume = pendingVolume
        }
    }

    fun release() {
        stopTicker()
        cancelBufferingWatchdog()
        activeLoadJob?.cancel()
        scope.launch {
            cancelStandbyAndCrossfade()
            player?.let { exo ->
                activeDeckListener?.let { exo.removeListener(it) }
                activeDeckListener = null
                exo.release()
            }
            player = null
            progressiveSourceFactory = null
            runCatching { streamDiskCache?.release() }
            streamDiskCache = null
        }
    }

    private fun syncPlayingState(playing: Boolean) {
        _isPlaying.value = playing
        if (playing) {
            startTicker()
        } else {
            stopTicker()
            player?.let { exo ->
                val pos = exo.currentPosition
                if (pos >= 0L) _positionMs.value = pos
            }
        }
    }

    private fun startTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive && _isPlaying.value) {
                val exo = player
                if (exo != null) {
                    val pos = exo.currentPosition
                    if (pos >= 0L) _positionMs.value = pos
                    val dur = exo.duration
                    if (dur != C.TIME_UNSET && dur > 0L) {
                        _durationMs.value = dur
                        if (onlineCrossfadeEnabled && !crossfadeInProgress && dur > 20_000L && pos > 0L && standbyTrack != null) {
                            val remainingMs = dur - pos
                            val targetXfadeMs = onlineCrossfadeDurationMs.coerceIn(1_500L, 15_000L)
                            if (remainingMs <= targetXfadeMs + 14_000L) {
                                maybeWarmStandbyDeck()
                            }
                            if (remainingMs <= targetXfadeMs && remainingMs > 400L) {
                                maybeStartEqualPowerCrossfade()
                            }
                        }
                    }
                }
                delay(16L)
            }
        }
    }

    private fun stopTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    companion object {
        internal const val HIGH_QUALITY_FAST_FALLBACK_MS = 1_800L
        internal const val INITIAL_BUFFER_TIMEOUT_MS = 5_000L
        internal const val INITIAL_RESOLVE_TIMEOUT_MS = 14_000L
        internal const val INCOMING_DECK_VOLUME_RAMP_MS = 180L
        internal const val BUFFER_STALL_TIMEOUT_MS = 6_000L
        private const val LOAD_CONTROL_MIN_BUFFER_MS = 20_000
        internal const val MAX_LOAD_RETRY_COUNT = 2
        private const val MAX_IN_BUNDLE_FALLBACKS = 2
        internal const val MAX_FRESH_REEXTRACT_ATTEMPTS = 3
        private const val STREAM_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        internal fun computeIncomingDeckVolume(
            pendingVolume: Float,
            elapsedMs: Long,
            t: Float,
            rampMs: Long = INCOMING_DECK_VOLUME_RAMP_MS
        ): Float {
            val safePending = pendingVolume.coerceIn(0f, 1f)
            if (t >= 1f) return safePending
            if (t <= 0f || elapsedMs <= 0L) return 0f
            val timeRamp = (elapsedMs.toFloat() / rampMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            return safePending * timeRamp
        }

        internal fun computeClampedCrossfadeDurationMs(
            effectiveMs: Long,
            remainingMs: Long?
        ): Long {
            if (remainingMs == null || remainingMs <= 0L) return effectiveMs
            val safeCap = (remainingMs - 400L).coerceAtLeast(1_500L)
            return minOf(effectiveMs, safeCap)
        }

        internal fun shouldEmitTrackEnded(
            crossfadeInProgress: Boolean,
            isCurrentPlayer: Boolean
        ): Boolean = !crossfadeInProgress && isCurrentPlayer

        internal fun bufferingTimeoutMsForAttempt(
            quality: OnlineStreamQuality,
            hasReachedReady: Boolean,
            fallbackCursor: Int,
            didFreshReextract: Boolean
        ): Long = when {
            !hasReachedReady &&
                quality.isHighTier &&
                fallbackCursor == 0 &&
                !didFreshReextract -> HIGH_QUALITY_FAST_FALLBACK_MS
            !hasReachedReady -> INITIAL_BUFFER_TIMEOUT_MS
            else -> BUFFER_STALL_TIMEOUT_MS
        }
    }
}
