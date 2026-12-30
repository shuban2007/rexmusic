package com.rexmusic.app.audio.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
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
import com.rexmusic.app.audio.autodj.AiDjModelManager
import com.rexmusic.app.audio.autodj.TrackVibeClassifier
import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.audio.dsp.DjDeckAudioProcessor
import com.rexmusic.app.audio.dsp.DjDeckDspProcessor
import com.rexmusic.app.audio.dsp.RexDspAudioProcessor
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.domain.model.AutoDjSettings
import com.rexmusic.app.domain.model.DjTransitionStyle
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
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared Media3 ExoPlayer audio streaming deck wired directly through [RexDspAudioProcessor]
 * and [YoutubeChunkedOkHttpDataSource] so streamed YouTube Music tracks buffer cleanly in chunks,
 * share RexDSP 12-stage processing, Per-Device EQ profiles, 60fps Karaoke Lyrics positioning,
 * beat visualizers, and automatic stream fallback recovery.
 */
data class OnlineDjLiveTelemetry(
    val isCrossfading: Boolean = false,
    val progress: Float = 0f,
    val deckAGain: Float = 1f,
    val deckBGain: Float = 0f,
    val standbyReady: Boolean = false,
    val deckALowKill: Boolean = false,
    val deckBLowKill: Boolean = false,
    val filterSweepAmount: Float = 0f,
    val echoWetAmount: Float = 0f,
    val tempoSyncRatio: Float = 1f,
    val activeStyle: DjTransitionStyle = DjTransitionStyle.BASS_SWAP_BLEND,
    val deckABpm: Float? = null,
    val deckBBpm: Float? = null,
    val deckAVibes: List<String> = emptyList(),
    val deckBVibes: List<String> = emptyList(),
    val stemMashupActive: Boolean = false
)

@UnstableApi
@Singleton
class OnlineExoPlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dspEngine: RexDspEngine,
    private val streamResolver: OnlineStreamResolver,
    private val okHttpClient: OkHttpClient,
    private val aiDjModelManager: AiDjModelManager,
    private val stemSeparator: com.rexmusic.app.audio.autodj.OnDeviceStemSeparator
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

    private val _djTelemetry = MutableStateFlow(OnlineDjLiveTelemetry())
    val djTelemetry: StateFlow<OnlineDjLiveTelemetry> = _djTelemetry.asStateFlow()

    private var deckADsp = DjDeckDspProcessor()
    private var deckBDsp = DjDeckDspProcessor()
    private var stemPrepJob: Job? = null
    @Volatile private var stemPreparedForVideoId: String? = null
    @Volatile private var stemVocalLoadedOnDeckB: Boolean = false
    private var lastTelemetryTickMs = 0L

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
    @Volatile private var onlineCrossfadeDurationMs: Long = 8_000L
    @Volatile private var djSettings: AutoDjSettings = AutoDjSettings()
    @Volatile private var standbyTrack: Track? = null
    @Volatile private var standbyResolved: ResolvedAudioStream? = null
    @Volatile private var standbyQuality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC
    @Volatile private var standbyPlayerPreparedForVideoId: String? = null
    @Volatile private var crossfadeInProgress: Boolean = false
    @Volatile private var activeTransitionStyle: DjTransitionStyle = DjTransitionStyle.BASS_SWAP_BLEND
    @Volatile private var lastDeckABpm: Float? = null

    fun configureOnlineAutoDj(settings: AutoDjSettings) {
        djSettings = settings
        val enabled = settings.automixEnabled && (settings.crossfadeEnabled || settings.autoDjEnabled)
        onlineCrossfadeEnabled = enabled
        val durSec = if (settings.autoDjEnabled) settings.crossfadeDurationSec.coerceIn(3f, 18f)
        else settings.crossfadeDurationSec.coerceIn(1.5f, 12f)
        onlineCrossfadeDurationMs = (durSec * 1000f).toLong()
        if (!enabled) {
            scope.launch(Dispatchers.Main.immediate) { cancelStandbyAndCrossfade() }
        }
    }

    fun configureOnlineAutoDj(enabled: Boolean, crossfadeDurationSec: Float) {
        configureOnlineAutoDj(
            djSettings.copy(
                automixEnabled = enabled,
                crossfadeEnabled = enabled,
                crossfadeDurationSec = crossfadeDurationSec
            )
        )
    }

    /**
     * Warms stream metadata/cache for the next queued online track immediately WITHOUT spawning a
     * second decoder yet; the lightweight standby `ExoPlayer` is lazily allocated only ~10s before
     * the crossfade window to keep RAM, CPU, and battery minimal during steady playback.
     */
    suspend fun preloadNextForAutoDj(nextTrack: Track, quality: OnlineStreamQuality) {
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

    /**
     * Triggers an immediate equal-power online crossfade on demand ("Mix Now"), lazily warming
     * the standby deck if not yet prepared so online Auto DJ feels as responsive as offline mode.
     */
    suspend fun triggerManualCrossfadeNow(fallbackNextTrack: Track?, quality: OnlineStreamQuality): Boolean {
        if (crossfadeInProgress) return true
        val target = standbyTrack ?: fallbackNextTrack ?: return false
        val targetVid = target.resolvedYoutubeVideoId ?: return false
        standbyTrack = target
        standbyQuality = quality
        if (standbyResolved == null || standbyPlayerPreparedForVideoId != targetVid) {
            val resolved = runCatching {
                streamResolver.resolveAudioStream(targetVid, quality, forceRefresh = false).getOrNull()
            }.getOrNull() ?: return false
            standbyResolved = resolved
        }
        val prevEnabled = onlineCrossfadeEnabled
        onlineCrossfadeEnabled = true
        withContext(Dispatchers.Main.immediate) {
            maybeWarmStandbyDeck()
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 4_500L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val ready = withContext(Dispatchers.Main.immediate) {
                standbyPlayer?.playbackState == Player.STATE_READY &&
                    standbyPlayerPreparedForVideoId == targetVid
            }
            if (ready) {
                withContext(Dispatchers.Main.immediate) {
                    maybeStartEqualPowerCrossfade()
                }
                onlineCrossfadeEnabled = prevEnabled
                return true
            }
            delay(60L)
        }
        onlineCrossfadeEnabled = prevEnabled
        return false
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

    private fun previewEffectiveCrossfadeMs(): Long {
        val cur = activeTrack
        val nxt = standbyTrack
        val style = if (cur != null && nxt != null) {
            TrackVibeClassifier.selectBestTransitionStyle(
                requested = djSettings.transitionStyle,
                tagsA = TrackVibeClassifier.classify(cur, deckADsp.control.snapshotProfile()),
                tagsB = TrackVibeClassifier.classify(nxt, deckBDsp.control.snapshotProfile()),
                bpmA = (deckADsp.control.estimatedBpm.takeIf { it in 65f..185f } ?: cur.bpm ?: lastDeckABpm),
                bpmB = (deckBDsp.control.estimatedBpm.takeIf { it in 65f..185f } ?: nxt.bpm),
                stemPackReady = aiDjModelManager.isPackInstalled,
                stemMashupEnabled = djSettings.aiStemMashupEnabled
            )
        } else {
            djSettings.transitionStyle
        }
        return computeEffectiveCrossfadeMs(style, onlineCrossfadeDurationMs)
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
        stemPrepJob?.cancel()
        stemPrepJob = null
        stemPreparedForVideoId = null
        stemVocalLoadedOnDeckB = false
        _deckAGain.value = 1f
        _deckBGain.value = 0f
        _standbyReadyFlow.value = false
        standbyPlayerPreparedForVideoId = null
        deckADsp.control.resetFlat()
        deckBDsp.control.resetFlat()
        deckBDsp.clearVocalStemOverlay()
        runCatching {
            player?.setPlaybackParameters(PlaybackParameters.DEFAULT)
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
        emitTelemetry(false, 0f, 1f, 0f, 0f, 0f, 1f, false, false, false)
    }

    private fun emitTelemetry(
        isCrossfading: Boolean,
        progress: Float,
        gA: Float,
        gB: Float,
        filterAmt: Float,
        echoAmt: Float,
        tempoRatio: Float,
        lowKillA: Boolean,
        lowKillB: Boolean,
        stemActive: Boolean
    ) {
        val cur = activeTrack
        val nxt = standbyTrack
        val profA = deckADsp.control.snapshotProfile()
        val profB = deckBDsp.control.snapshotProfile()
        val bpmA = profA.bpm ?: cur?.bpm ?: lastDeckABpm
        val bpmB = profB.bpm ?: nxt?.bpm
        if (profA.bpm != null) lastDeckABpm = profA.bpm
        val vibesA = cur?.let { TrackVibeClassifier.classify(it, profA).map { t -> t.label } }.orEmpty()
        val vibesB = nxt?.let { TrackVibeClassifier.classify(it, profB).map { t -> t.label } }.orEmpty()
        val plannedStyle = if (isCrossfading) {
            activeTransitionStyle
        } else if (cur != null && nxt != null) {
            TrackVibeClassifier.selectBestTransitionStyle(
                requested = djSettings.transitionStyle,
                tagsA = TrackVibeClassifier.classify(cur, profA),
                tagsB = TrackVibeClassifier.classify(nxt, profB),
                bpmA = bpmA,
                bpmB = bpmB,
                stemPackReady = aiDjModelManager.isPackInstalled,
                stemMashupEnabled = djSettings.aiStemMashupEnabled
            )
        } else activeTransitionStyle
        _djTelemetry.value = OnlineDjLiveTelemetry(
            isCrossfading = isCrossfading,
            progress = progress,
            deckAGain = gA,
            deckBGain = gB,
            standbyReady = _standbyReadyFlow.value,
            deckALowKill = lowKillA,
            deckBLowKill = lowKillB,
            filterSweepAmount = filterAmt,
            echoWetAmount = echoAmt,
            tempoSyncRatio = tempoRatio,
            activeStyle = plannedStyle,
            deckABpm = bpmA,
            deckBBpm = bpmB,
            deckAVibes = vibesA,
            deckBVibes = vibesB,
            stemMashupActive = stemActive
        )
    }

    /**
     * When the GitHub AI DJ stem pack is installed, opportunistically fetches & separates the last
     * ~5.9s tail of the outgoing online track on Dispatchers.IO so its isolated vocal acapella can
     * float over Deck B's incoming beat. Fails gracefully to EQ vocal-carve mashup if unavailable.
     */
    private fun maybePrepareOnlineVocalStemTail() {
        if (!djSettings.aiStemMashupEnabled || !aiDjModelManager.isPackInstalled) return
        val cur = activeTrack ?: return
        val curVid = cur.resolvedYoutubeVideoId ?: return
        val curUrl = activeUrl ?: return
        if (stemPreparedForVideoId == curVid || stemPrepJob?.isActive == true) return
        stemPreparedForVideoId = curVid
        stemPrepJob = scope.launch(Dispatchers.IO) {
            val tailBytes = runCatching {
                val rangeReq = okhttp3.Request.Builder()
                    .url(curUrl)
                    .header("User-Agent", STREAM_USER_AGENT)
                    .header("Range", "bytes=-262144")
                    .build()
                okHttpClient.newCall(rangeReq).execute().use { resp ->
                    if (resp.code == 206 || resp.isSuccessful) resp.body.bytes() else null
                }
            }.getOrNull() ?: return@launch
            val tmpFile = File.createTempFile("rex_tail_", ".webm", context.cacheDir)
            try {
                tmpFile.writeBytes(tailBytes)
                val decoded = decodeTailStereo44k(tmpFile) ?: return@launch
                val stems = stemSeparator.separateTransitionWindow(
                    interleavedStereo = decoded.first,
                    frameCount = decoded.second,
                    sampleRate = 44100
                ) ?: return@launch
                if (activeTrack?.resolvedYoutubeVideoId == curVid && !crossfadeInProgress) {
                    deckBDsp.loadVocalStemOverlay(stems.vocalStereoPcm, stems.frameCount)
                    stemVocalLoadedOnDeckB = true
                }
            } finally {
                runCatching { tmpFile.delete() }
            }
        }
    }

    private fun decodeTailStereo44k(file: File): Pair<FloatArray, Int>? {
        val extractor = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var trackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) { trackIdx = i; break }
            }
            if (trackIdx < 0) return null
            val fmt = extractor.getTrackFormat(trackIdx)
            val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(trackIdx)
            codec = android.media.MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val maxFrames = 262_144 // ~5.9s @ 44.1 kHz
            val outPcm = FloatArray(maxFrames * 2)
            var framesWritten = 0
            val info = android.media.MediaCodec.BufferInfo()
            var sawEos = false
            while (!sawEos && framesWritten < maxFrames) {
                val inIdx = codec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx) ?: continue
                    val sz = extractor.readSampleData(buf, 0)
                    if (sz < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        codec.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)?.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    val ch = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val availFrames = info.size / (2 * ch)
                        val take = minOf(availFrames, maxFrames - framesWritten)
                        for (f in 0 until take) {
                            val l = outBuf.short / 32768f
                            val r = if (ch == 2) outBuf.short / 32768f else l
                            outPcm[(framesWritten + f) * 2] = l
                            outPcm[(framesWritten + f) * 2 + 1] = r
                        }
                        framesWritten += take
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) sawEos = true
                }
            }
            if (framesWritten < 44100) null else (outPcm to framesWritten)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun createAuxExoPlayer(): ExoPlayer {
        val auxDsp = DjDeckDspProcessor().also {
            it.snapGainTo(0f)
            deckBDsp = it
        }
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(DjDeckAudioProcessor(auxDsp, dspEngine)))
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
            deckBDsp.snapGainTo(0f)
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

        val profA = deckADsp.control.snapshotProfile()
        val profB = deckBDsp.control.snapshotProfile()
        val tagsA = TrackVibeClassifier.classify(completed, profA)
        val tagsB = TrackVibeClassifier.classify(next, profB)
        val bpmA = (profA.bpm ?: completed.bpm ?: lastDeckABpm)?.takeIf { it in 65f..185f }
        val bpmB = (profB.bpm ?: next.bpm)?.takeIf { it in 65f..185f }
        val style = TrackVibeClassifier.selectBestTransitionStyle(
            requested = djSettings.transitionStyle,
            tagsA = tagsA,
            tagsB = tagsB,
            bpmA = bpmA,
            bpmB = bpmB,
            stemPackReady = aiDjModelManager.isPackInstalled,
            stemMashupEnabled = djSettings.aiStemMashupEnabled
        )
        activeTransitionStyle = style
        val realStemActive = stemVocalLoadedOnDeckB && aiDjModelManager.isPackInstalled

        val targetStartTempo = if (djSettings.tempoSyncEnabled && bpmA != null && bpmB != null) {
            var refBpm = bpmB
            if (refBpm * 1.7f < bpmA) refBpm *= 2f
            else if (refBpm > bpmA * 1.7f) refBpm *= 0.5f
            (bpmA / refBpm).coerceIn(0.90f, 1.12f)
        } else 1f

        val echoBeatMs = if (bpmA != null) ((60_000f / bpmA) * 0.75f).coerceIn(220f, 650f) else 375f
        val dA = deckADsp.control
        val dB = deckBDsp.control
        dA.echoBeatMs = echoBeatMs
        dB.echoBeatMs = echoBeatMs

        val effectiveMs = computeEffectiveCrossfadeMs(style, onlineCrossfadeDurationMs)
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
                deckB.setPlaybackParameters(PlaybackParameters.DEFAULT)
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

                // 3. Promote Deck B's DSP chain and continue seamlessly from Deck B's live crossfaded position!
                deckBDsp.control.resetFlat()
                deckBDsp.clearVocalStemOverlay()
                deckADsp = deckBDsp
                deckBDsp = DjDeckDspProcessor()
                stemPreparedForVideoId = null
                stemVocalLoadedOnDeckB = false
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
                emitTelemetry(false, 0f, 1f, 0f, 0f, 0f, 1f, false, false, false)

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
            deckBDsp.snapGainTo(0f)
            dB.lowGainDb = if (djSettings.bassSwapEnabled) -36f else 0f
            deckB.volume = 0f
            deckB.setPlaybackParameters(PlaybackParameters(targetStartTempo, 1.0f))
            deckB.playWhenReady = true
            deckB.play()

            val startAt = android.os.SystemClock.elapsedRealtime()
            while (isActive && !promoted.get()) {
                if (deckA.playbackState == Player.STATE_ENDED) break
                val elapsed = android.os.SystemClock.elapsedRealtime() - startAt
                val t = (elapsed.toFloat() / xfadeMs.toFloat()).coerceIn(0f, 1f)

                var gA = CrossfadeCurve.equalPowerOut(t)
                var gB = CrossfadeCurve.equalPowerIn(t)
                var filterAmt = 0f
                var echoAmt = 0f
                var lowKillA = false
                var lowKillB = false

                val curTempo = targetStartTempo + (1f - targetStartTempo) * (t * t)
                if (kotlin.math.abs(targetStartTempo - 1f) > 0.008f) {
                    runCatching { deckB.setPlaybackParameters(PlaybackParameters(curTempo, 1.0f)) }
                }

                when (style) {
                    DjTransitionStyle.BASS_SWAP_BLEND -> {
                        if (djSettings.bassSwapEnabled) {
                            val swapped = t >= 0.45f
                            dA.lowGainDb = if (swapped) -36f else (-10f * t)
                            dB.lowGainDb = if (swapped) 0f else -36f
                            lowKillA = swapped
                            lowKillB = !swapped
                        }
                        dA.midGainDb = -4f * t
                        dB.midGainDb = -2f * (1f - t)
                        if (djSettings.filterSweepEnabled && t > 0.55f) {
                            val ft = ((t - 0.55f) / 0.45f).coerceIn(0f, 1f)
                            dA.highPassCutoffHz = 35f + ft * ft * 1600f
                            filterAmt = ft
                        }
                    }
                    DjTransitionStyle.FILTER_SWEEP_DROP -> {
                        filterAmt = t
                        if (djSettings.filterSweepEnabled) {
                            dA.highPassCutoffHz = 35f + t * t * 2400f
                            val lpfOpen = 480f * Math.pow(36.0, t.toDouble()).toFloat()
                            dB.lowPassCutoffHz = lpfOpen.coerceIn(480f, 19500f)
                        }
                        val dropped = t >= 0.50f
                        if (djSettings.bassSwapEnabled) {
                            dA.lowGainDb = if (dropped) -36f else -8f * t
                            dB.lowGainDb = if (dropped) 0f else -36f
                            lowKillA = dropped
                            lowKillB = !dropped
                        }
                        gB = if (t < 0.48f) (t / 0.48f) * 0.72f else 0.72f + ((t - 0.48f) / 0.52f) * 0.28f
                    }
                    DjTransitionStyle.ECHO_OUT_SLAM -> {
                        if (djSettings.echoOutEnabled) {
                            echoAmt = (t * 1.4f).coerceIn(0f, 0.86f)
                            dA.echoWetMix = echoAmt
                            dA.highPassCutoffHz = 40f + t * 1400f
                            filterAmt = t * 0.6f
                        }
                        gA = if (t < 0.40f) 1f else ((1f - t) / 0.60f).coerceIn(0f, 1f)
                        gB = if (t < 0.35f) 0f else ((t - 0.35f) / 0.25f).coerceIn(0f, 1f)
                        dA.lowGainDb = if (t >= 0.35f) -36f else 0f
                        dB.lowGainDb = 0f
                        lowKillA = t >= 0.35f
                    }
                    DjTransitionStyle.PHRASE_SMOOTH_MIX -> {
                        val gentle = t * t * (3f - 2f * t)
                        dA.midGainDb = -5f * gentle
                        dB.midGainDb = -3f * (1f - gentle)
                        if (djSettings.bassSwapEnabled) {
                            dA.lowGainDb = -24f * gentle
                            dB.lowGainDb = -24f * (1f - gentle)
                            lowKillA = gentle > 0.65f
                            lowKillB = gentle < 0.35f
                        }
                    }
                    DjTransitionStyle.STEM_VOCAL_MASHUP -> {
                        if (realStemActive) {
                            deckBDsp.setVocalStemOverlayGain((1f - t) * 0.95f)
                            gA = (1f - t * 1.5f).coerceIn(0f, 1f)
                        } else {
                            dA.highPassCutoffHz = 180f + t * 320f
                            dA.midGainDb = 3f * (1f - t * 0.4f)
                        }
                        dB.midGainDb = -4.5f * (1f - t)
                        filterAmt = t * 0.55f
                        val swap = t >= 0.42f
                        dA.lowGainDb = -36f
                        dB.lowGainDb = if (swap) 0f else -28f
                        lowKillA = true
                        lowKillB = !swap
                        if (djSettings.echoOutEnabled && t > 0.65f) {
                            echoAmt = ((t - 0.65f) / 0.35f) * 0.65f
                            dA.echoWetMix = echoAmt
                        }
                    }
                    DjTransitionStyle.AUTO -> Unit
                }

                dA.deckGain = gA
                dB.deckGain = gB
                deckA.volume = pendingVolume
                deckB.volume = computeIncomingDeckVolume(pendingVolume, elapsed, t)
                _crossfadeProgress.value = t
                _deckAGain.value = gA
                _deckBGain.value = gB
                emitTelemetry(true, t, gA, gB, filterAmt, echoAmt, curTempo, lowKillA, lowKillB, realStemActive)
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
                    .setAudioProcessors(arrayOf(DjDeckAudioProcessor(deckADsp, dspEngine)))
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

        // Exponential retry (4 retries on transient I/O/socket timeouts), soft immediate handoff on 403/410
        val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(MAX_LOAD_RETRY_COUNT) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                if (PlaybackExceptionHandler.isHttp403Or410(loadErrorInfo.exception)) {
                    return C.TIME_UNSET // Soft failure: skip retry loop & trigger dynamic URL refresh immediately
                }
                val shift = (loadErrorInfo.errorCount - 1).coerceIn(0, 5)
                return minOf(500L shl shift, 10_000L)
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
        lastDeckABpm = null
        deckADsp.resetBuffers()
        deckBDsp.resetBuffers()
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
        lastDeckABpm = null
        deckADsp.resetBuffers()
        deckBDsp.resetBuffers()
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
                streamResolver.resolveAudioStream(
                    videoId = videoId,
                    quality = quality,
                    forceRefresh = false,
                    preferYtDlpPrimary = false
                )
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
            maxRefreshAttempts = MAX_FRESH_REEXTRACT_ATTEMPTS
        )
        if (decision is PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl) {
            decision.clientTagToExclude?.let { failedClientsThisTrack.add(it) }
        }

        // Discard stalled/expired MediaItem cleanly before swapping source without recreating ExoPlayer
        withContext(Dispatchers.Main.immediate) {
            player?.let { activeExo ->
                activeExo.stop()
                activeExo.clearMediaItems()
            }
        }

        // 1. Try any non-failed candidate in the current bundle if we didn't get a hard expiry/stall
        if (!forceFreshDueToExpiry && resolved != null && fallbackCursor < minOf(resolved.fallbackUrls.size, MAX_IN_BUNDLE_FALLBACKS + 2)) {
            var chosenIndex = -1
            for (idx in fallbackCursor until resolved.fallbackUrls.size) {
                val (candUrl, _) = resolved.fallbackUrls[idx]
                val candClient = OnlineStreamResolver.clientTagFromUrl(candUrl)
                if (candClient.isBlank() || candClient !in failedClientsThisTrack) {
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

        // 2. Dynamic Stream URL Refresh: re-run racing InnerTube (excluding failed client), then NewPipeExtractor v0.27.1
        val videoId = track.resolvedYoutubeVideoId
        if (!videoId.isNullOrBlank() && freshReextractAttempts < MAX_FRESH_REEXTRACT_ATTEMPTS) {
            val attemptIdx = freshReextractAttempts
            freshReextractAttempts++
            _isBuffering.value = true
            streamResolver.invalidateStream(videoId)
            val fallbackQuality = if (attemptIdx == 0) {
                currentQuality.nextFallbackQuality() ?: currentQuality
            } else {
                OnlineStreamQuality.LOW
            }
            currentQuality = fallbackQuality
            val refreshed = streamResolver.resolveAudioStream(
                videoId = videoId,
                quality = fallbackQuality,
                forceRefresh = true,
                preferFallbackClients = true,
                skipInnerTubePrimary = attemptIdx >= 1,
                excludedClients = failedClientsThisTrack.toSet()
            ).getOrNull()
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
                            val targetXfadeMs = previewEffectiveCrossfadeMs()
                            if (remainingMs <= targetXfadeMs + 14_000L) {
                                maybeWarmStandbyDeck()
                                maybePrepareOnlineVocalStemTail()
                            }
                            if (remainingMs <= targetXfadeMs && remainingMs > 400L) {
                                maybeStartEqualPowerCrossfade()
                            }
                        }
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (!crossfadeInProgress && nowMs - lastTelemetryTickMs >= 450L) {
                            lastTelemetryTickMs = nowMs
                            emitTelemetry(false, 0f, 1f, 0f, 0f, 0f, 1f, false, false, stemVocalLoadedOnDeckB)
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
        internal const val INCOMING_DECK_VOLUME_RAMP_MS = 180L
        private const val BUFFER_STALL_TIMEOUT_MS = 5_000L
        private const val LOAD_CONTROL_MIN_BUFFER_MS = 20_000
        private const val MAX_LOAD_RETRY_COUNT = 4
        private const val MAX_IN_BUNDLE_FALLBACKS = 2
        private const val MAX_FRESH_REEXTRACT_ATTEMPTS = 3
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

        internal fun computeEffectiveCrossfadeMs(
            style: DjTransitionStyle,
            baseMs: Long
        ): Long = when (style) {
            DjTransitionStyle.ECHO_OUT_SLAM -> baseMs.coerceIn(2_000L, 8_000L)
            DjTransitionStyle.FILTER_SWEEP_DROP -> baseMs.coerceIn(2_500L, 12_000L)
            DjTransitionStyle.PHRASE_SMOOTH_MIX -> baseMs.coerceIn(2_500L, 18_000L)
            else -> baseMs.coerceIn(1_500L, 18_000L)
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
