package com.rexmusic.app.audio.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.rexmusic.app.audio.autodj.SilenceAnalysis
import com.rexmusic.app.audio.autodj.TransitionPlan
import com.rexmusic.app.audio.autodj.TransitionScorer
import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.audio.devices.AudioDeviceManager
import com.rexmusic.app.audio.dsp.BiquadFilter
import com.rexmusic.app.audio.dsp.DynamicsProcessingHelper
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.domain.model.AutoDjLiveState
import com.rexmusic.app.domain.model.AutoDjSettings
import com.rexmusic.app.domain.model.DeckId
import com.rexmusic.app.domain.model.DeckSnapshot
import com.rexmusic.app.domain.model.ParametricFilterType
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TransitionPhase
import com.rexmusic.app.domain.model.VisualizerFrame
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared Application-Level Dual-Deck Float32 PCM Mixing Audio Engine.
 *
 * Uses two DecoderDecks feeding a single synchronized AudioTrack mixer thread, applying:
 * - Sample-accurate equal-power crossfade curves + DJ bass-swap low-shelf crossover
 * - Gapless deck promotion with zero silence between tracks
 * - Hard-cut fallback if a secondary deck fails to prepare
 * - Full 12-stage RexDspEngine Float32 processing
 * - 60fps (~16ms) smooth playback position updates for karaoke lyrics
 */
@Singleton
class DualDeckPcmEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dspEngine: RexDspEngine,
    private val deviceManager: AudioDeviceManager
) {
    sealed class EngineEvent {
        data class TrackPromoted(val newTrack: Track, val completedTrack: Track?) : EngineEvent()
        data class TrackEnded(val track: Track) : EngineEvent()
        data class PlaybackError(val message: String, val failedTrack: Track) : EngineEvent()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var deckA = DecoderDeck(DeckId.A, context)
    private var deckB = DecoderDeck(DeckId.B, context)

    @Volatile
    private var primaryDeck: DecoderDeck = deckA

    @Volatile
    private var secondaryDeck: DecoderDeck = deckB

    @Volatile
    private var activeTrack: Track? = null

    @Volatile
    private var nextPreloadedTrack: Track? = null

    @Volatile
    private var activeTransitionPlan: TransitionPlan? = null

    @Volatile
    private var autoDjSettings: AutoDjSettings = AutoDjSettings()

    @Volatile
    private var isPlayingFlag: Boolean = false

    @Volatile
    private var volume: Float = 1.0f

    @Volatile
    private var inCrossfade: Boolean = false

    @Volatile
    private var crossfadeElapsedFrames: Long = 0L

    @Volatile
    private var crossfadeTotalFrames: Long = 0L

    @Volatile
    private var currentSilenceTrackId: Long = -1L

    @Volatile
    private var currentSilenceMap: SilenceAnalysis? = null

    @Volatile
    private var nextSilenceTrackId: Long = -1L

    @Volatile
    private var nextSilenceMap: SilenceAnalysis? = null

    private val skippedGapIndices = HashSet<Int>()

    @Volatile
    private var lastSilenceSeekAtNs: Long = 0L

    @Volatile
    private var lastSeekOrFlushAtNs: Long = 0L

    @Volatile
    private var skipFadeInFramesRemaining: Int = 0

    @Volatile
    private var totalWrittenSinceFlushFrames: Long = 0L

    private val audioTimestamp = AudioTimestamp()

    private val primaryBassFilter = BiquadFilter()
    private val secondaryBassFilter = BiquadFilter()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _autoDjState = MutableStateFlow(AutoDjLiveState())
    val autoDjState: StateFlow<AutoDjLiveState> = _autoDjState.asStateFlow()

    private val _visualizerFrame = MutableStateFlow(VisualizerFrame())
    val visualizerFrame: StateFlow<VisualizerFrame> = _visualizerFrame.asStateFlow()

    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<EngineEvent> = _events.asSharedFlow()

    private var audioTrack: AudioTrack? = null
    private var usingPcm16Fallback: Boolean = false
    private var pcm16Scratch = ShortArray(1024)
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var mixerThread: Thread? = null

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var focusDuckScale: Float = 1.0f
    @Volatile private var resumeOnFocusGain: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isPlayingFlag) {
                pause()
            }
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusDuckScale = 1.0f
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    play()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusDuckScale = 0.25f
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isPlayingFlag) {
                    resumeOnFocusGain = true
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                if (isPlayingFlag) pause()
            }
        }
    }

    @Volatile
    private var running: Boolean = false

    private val engineLock = Any()

    val audioSessionId: Int
        get() = audioTrack?.audioSessionId ?: 0

    private fun requestPlaybackFocus() {
        focusDuckScale = 1.0f
        resumeOnFocusGain = false
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
                .also { focusRequest = it }
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(audioFocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        }
        if (!noisyReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    noisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                noisyReceiverRegistered = true
            }
        }
    }

    fun updateAutoDjSettings(settings: AutoDjSettings) {
        synchronized(engineLock) {
            autoDjSettings = settings
            val cur = activeTrack
            val nxt = nextPreloadedTrack
            if (!settings.automixEnabled && inCrossfade) {
                inCrossfade = false
                crossfadeElapsedFrames = 0L
                secondaryDeck.stopAndReset()
                primaryBassFilter.setFlat(0)
                secondaryBassFilter.setFlat(0)
            }
            if (cur != null && nxt != null && !inCrossfade) {
                activeTransitionPlan = TransitionScorer.buildTransitionPlan(cur, nxt, settings)
            }
            publishLiveState()
        }
    }

    fun setSilenceAnalysis(trackId: Long, analysis: SilenceAnalysis) {
        synchronized(engineLock) {
            if (activeTrack?.id == trackId) {
                currentSilenceTrackId = trackId
                currentSilenceMap = analysis
            }
            if (nextPreloadedTrack?.id == trackId) {
                nextSilenceTrackId = trackId
                nextSilenceMap = analysis
            }
        }
    }

    fun loadTrack(
        track: Track,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        initialSilence: SilenceAnalysis? = null
    ) {
        synchronized(engineLock) {
            ensureMixerStartedLocked()
            inCrossfade = false
            crossfadeElapsedFrames = 0L
            primaryBassFilter.setFlat(0)
            secondaryBassFilter.setFlat(0)
            secondaryDeck.stopAndReset()
            nextPreloadedTrack = null
            nextSilenceTrackId = -1L
            nextSilenceMap = null
            activeTransitionPlan = null
            skippedGapIndices.clear()
            skipFadeInFramesRemaining = 0

            val resolvedSilence = initialSilence ?: if (currentSilenceTrackId == track.id) currentSilenceMap else null
            currentSilenceTrackId = track.id
            currentSilenceMap = resolvedSilence

            val effectiveStartMs = if (startPositionMs <= 0L &&
                autoDjSettings.autoSkipSilenceEnabled &&
                resolvedSilence != null &&
                resolvedSilence.leadingSilenceEndMs > 0L
            ) {
                skippedGapIndices.add(-1)
                skipFadeInFramesRemaining = SKIP_FADE_IN_FRAMES
                resolvedSilence.leadingSilenceEndMs
            } else {
                startPositionMs.coerceAtLeast(0L)
            }

            primaryDeck.prepare(track, effectiveStartMs)
            activeTrack = track
            lastSeekOrFlushAtNs = System.nanoTime()
            totalWrittenSinceFlushFrames = 0L
            runCatching { audioTrack?.flush() }
            _durationMs.value = max(track.durationMs, primaryDeck.durationMs)
            _positionMs.value = effectiveStartMs

            if (primaryDeck.isDecoderError) {
                isPlayingFlag = false
                _isPlaying.value = false
                _events.tryEmit(
                    EngineEvent.PlaybackError(
                        primaryDeck.errorMessage ?: "Unsupported audio format",
                        track
                    )
                )
            } else {
                isPlayingFlag = autoPlay
                _isPlaying.value = autoPlay
                if (autoPlay) {
                    requestPlaybackFocus()
                    runCatching { audioTrack?.play() }
                } else {
                    runCatching { audioTrack?.pause() }
                }
            }
            publishLiveState()
        }
    }

    fun preloadNextTrack(nextTrack: Track?, nextSilence: SilenceAnalysis? = null) {
        synchronized(engineLock) {
            if (nextTrack == null) {
                nextPreloadedTrack = null
                nextSilenceTrackId = -1L
                nextSilenceMap = null
                activeTransitionPlan = null
                if (!inCrossfade) secondaryDeck.stopAndReset()
                publishLiveState()
                return
            }
            if (nextSilence != null) {
                nextSilenceTrackId = nextTrack.id
                nextSilenceMap = nextSilence
            } else if (nextSilenceTrackId != nextTrack.id) {
                nextSilenceTrackId = nextTrack.id
                nextSilenceMap = null
            }
            if (nextPreloadedTrack?.id == nextTrack.id && (secondaryDeck.isPrepared || inCrossfade)) {
                return
            }
            val current = activeTrack
            val plan = if (current != null) {
                TransitionScorer.buildTransitionPlan(current, nextTrack, autoDjSettings)
            } else null

            activeTransitionPlan = plan
            nextPreloadedTrack = nextTrack
            val planEntryMs = if (autoDjSettings.automixEnabled) (plan?.nextEntryOffsetMs ?: 0L) else 0L
            val leadingSilenceSkipMs = if (autoDjSettings.autoSkipSilenceEnabled) {
                nextSilence?.leadingSilenceEndMs ?: 0L
            } else 0L
            val resolvedEntryMs = max(planEntryMs, leadingSilenceSkipMs)
            scope.launch(Dispatchers.IO) {
                secondaryDeck.prepare(nextTrack, startPositionMs = resolvedEntryMs)
                publishLiveState()
            }
        }
    }

    fun triggerManualCrossfadeNow() {
        synchronized(engineLock) {
            val nxt = nextPreloadedTrack ?: return
            if (inCrossfade) return
            if (!secondaryDeck.isPrepared && !secondaryDeck.isDecoderError) {
                secondaryDeck.prepare(nxt, activeTransitionPlan?.nextEntryOffsetMs ?: 0L)
            }
            if (secondaryDeck.isDecoderError) {
                // Hard-cut fallback
                promoteSecondaryDeckLocked()
                return
            }
            val fadeMs = if (autoDjSettings.crossfadeEnabled) {
                (autoDjSettings.crossfadeDurationSec * 1000f).toLong().coerceAtLeast(2500L)
            } else {
                3500L
            }
            startCrossfadeLocked(fadeMs)
        }
    }

    fun play() {
        val trackToRestart: Track?
        synchronized(engineLock) {
            val active = activeTrack ?: return
            if (primaryDeck.isPlaybackFinished || primaryDeck.isDecoderError) {
                trackToRestart = active
            } else {
                ensureMixerStartedLocked()
                requestPlaybackFocus()
                isPlayingFlag = true
                _isPlaying.value = true
                runCatching { audioTrack?.play() }
                publishLiveState()
                trackToRestart = null
            }
        }
        if (trackToRestart != null) {
            loadTrack(trackToRestart, startPositionMs = 0L, autoPlay = true)
        }
    }

    fun pause() {
        synchronized(engineLock) {
            isPlayingFlag = false
            _isPlaying.value = false
            _visualizerFrame.value = VisualizerFrame()
            runCatching { audioTrack?.pause() }
            publishLiveState()
        }
    }

    fun stop() {
        synchronized(engineLock) {
            isPlayingFlag = false
            _isPlaying.value = false
            _visualizerFrame.value = VisualizerFrame()
            inCrossfade = false
            primaryDeck.stopAndReset()
            secondaryDeck.stopAndReset()
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
            }
            _positionMs.value = 0L
            publishLiveState()
        }
    }

    fun seekTo(positionMs: Long) {
        synchronized(engineLock) {
            if (inCrossfade) {
                inCrossfade = false
                secondaryDeck.stopAndReset()
                primaryBassFilter.setFlat(0)
                secondaryBassFilter.setFlat(0)
            }
            val clamped = positionMs.coerceAtLeast(0L)
            skippedGapIndices.clear()
            val sm = currentSilenceMap
            if (sm != null && currentSilenceTrackId == activeTrack?.id) {
                // Respect user scrub inside an intro or mid gap while keeping upcoming gaps auto-skippable
                if (clamped < sm.leadingSilenceEndMs) {
                    skippedGapIndices.add(-1)
                }
                sm.midSilenceRanges.forEachIndexed { idx, gap ->
                    if (clamped >= gap.startMs && clamped <= gap.endMs) {
                        skippedGapIndices.add(idx)
                    }
                }
            }
            primaryDeck.seekTo(clamped)
            lastSeekOrFlushAtNs = System.nanoTime()
            totalWrittenSinceFlushFrames = 0L
            _positionMs.value = clamped
            runCatching { audioTrack?.flush() }
            publishLiveState()
        }
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1f)
    }

    fun release() {
        running = false
        synchronized(engineLock) {
            isPlayingFlag = false
            _isPlaying.value = false
            primaryDeck.stopAndReset()
            secondaryDeck.stopAndReset()
            runCatching { mixerThread?.join(500) }
            mixerThread = null
            deviceManager.detachAudioTrack()
            runCatching { dynamicsProcessing?.release() }
            dynamicsProcessing = null
            runCatching {
                audioTrack?.stop()
                audioTrack?.release()
            }
            audioTrack = null
            totalWrittenSinceFlushFrames = 0L
            if (noisyReceiverRegistered) {
                runCatching { context.unregisterReceiver(noisyReceiver) }
                noisyReceiverRegistered = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { req -> runCatching { audioManager?.abandonAudioFocusRequest(req) } }
            }
        }
    }

    private fun recreateAudioTrackLocked() {
        deviceManager.detachAudioTrack()
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        runCatching {
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
        totalWrittenSinceFlushFrames = 0L
        ensureMixerStartedLocked()
        if (isPlayingFlag) {
            runCatching { audioTrack?.play() }
        }
    }

    private fun ensureMixerStartedLocked() {
        if (audioTrack == null) {
            val sr = DecoderDeck.MIXER_SAMPLE_RATE
            dspEngine.configureSampleRate(sr)
            usingPcm16Fallback = false
            val floatCreated = runCatching {
                val minBuf = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_FLOAT
                ).coerceAtLeast(16384)
                val bufferBytes = max(minBuf * 2, 32768)

                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                    .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
            }.getOrNull()

            val created = floatCreated ?: runCatching {
                usingPcm16Fallback = true
                val minBuf16 = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(8192)
                val bufferBytes16 = max(minBuf16 * 2, 16384)
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes16)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                    .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
            }.getOrNull() ?: return

            audioTrack = created
            deviceManager.attachAudioTrack(created)
            dynamicsProcessing = DynamicsProcessingHelper.tryAttachSession(created.audioSessionId)
            dspEngine.updateRoutedStatus(
                sessionId = created.audioSessionId,
                dynamicsProcessingAttached = dynamicsProcessing != null,
                profileName = deviceManager.activeProfile.value?.profileName ?: "Flat",
                deviceName = deviceManager.activeDevice.value.displayName
            )
        }

        if (!running && audioTrack != null) {
            running = true
            val thread = Thread(::runMixerLoop, "RexDualDeckMixer")
            mixerThread = thread
            thread.start()
        }
    }

    private fun runMixerLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val blockFrames = 512
        val bufA = FloatArray(blockFrames * 2)
        val bufB = FloatArray(blockFrames * 2)
        val mixBuf = FloatArray(blockFrames * 2)
        val visBands = FloatArray(16)
        var visLpBass = 0f
        var visLpMid = 0f
        var envBass = 0f
        var envMid = 0f
        var envHigh = 0f
        var envOverall = 0f
        var lastUiEmitNs = 0L

        while (running) {
            if (!isPlayingFlag) {
                Thread.sleep(15)
                continue
            }

            val pDeck = primaryDeck
            val sDeck = secondaryDeck
            val current = activeTrack

            if (current == null) {
                Thread.sleep(15)
                continue
            }

            val nowCheckNs = System.nanoTime()
            val curPosMs = pDeck.positionMs
            val curDurMs = max(pDeck.durationMs, current.durationMs)
            val silenceMap = if (currentSilenceTrackId == current.id) currentSilenceMap else null

            // Real-time Auto-Skip Silence (intro / mid-track dead silence / silent outro)
            if (autoDjSettings.autoSkipSilenceEnabled && !inCrossfade && silenceMap != null) {
                if ((nowCheckNs - lastSilenceSeekAtNs) > 400_000_000L) {
                    var jumpTargetMs: Long? = null
                    var jumpGapKey = -999
                    if (silenceMap.leadingSilenceEndMs > 0L &&
                        curPosMs < silenceMap.leadingSilenceEndMs - 220L &&
                        !skippedGapIndices.contains(-1)
                    ) {
                        jumpTargetMs = silenceMap.leadingSilenceEndMs
                        jumpGapKey = -1
                    } else {
                        for ((idx, gap) in silenceMap.midSilenceRanges.withIndex()) {
                            if (!skippedGapIndices.contains(idx) && curPosMs >= gap.startMs && curPosMs < gap.endMs - 220L) {
                                jumpTargetMs = gap.endMs
                                jumpGapKey = idx
                                break
                            }
                        }
                    }

                    if (jumpTargetMs != null) {
                        synchronized(engineLock) {
                            skippedGapIndices.add(jumpGapKey)
                            pDeck.seekTo(jumpTargetMs)
                            lastSilenceSeekAtNs = System.nanoTime()
                            lastSeekOrFlushAtNs = lastSilenceSeekAtNs
                            totalWrittenSinceFlushFrames = 0L
                            skipFadeInFramesRemaining = SKIP_FADE_IN_FRAMES
                            runCatching { audioTrack?.flush() }
                            _positionMs.value = jumpTargetMs
                        }
                        publishLiveState()
                        continue
                    }

                    val trailingCut = silenceMap.trailingSilenceStartMs
                    if (trailingCut != null && trailingCut > silenceMap.leadingSilenceEndMs + 500L && curPosMs >= trailingCut) {
                        if (autoDjSettings.automixEnabled && nextPreloadedTrack != null && sDeck.isPrepared && !sDeck.isDecoderError) {
                            promoteSecondaryDeckLocked()
                        } else {
                            isPlayingFlag = false
                            _isPlaying.value = false
                            _events.tryEmit(EngineEvent.TrackEnded(current))
                            publishLiveState()
                        }
                        continue
                    }
                }
            }

            // Check if automatic crossfade window reached (only when Automix is enabled)
            val plan = activeTransitionPlan
            if (autoDjSettings.automixEnabled && !inCrossfade && nextPreloadedTrack != null && plan != null) {
                val effectiveEndMs = if (autoDjSettings.autoSkipSilenceEnabled && silenceMap?.trailingSilenceStartMs != null) {
                    min(curDurMs, silenceMap.trailingSilenceStartMs)
                } else {
                    curDurMs
                }
                val triggerAtMs = if (plan.crossfadeDurationMs > 0L) {
                    min(plan.triggerAtPositionMs, (effectiveEndMs - plan.crossfadeDurationMs).coerceAtLeast(0L))
                } else {
                    plan.triggerAtPositionMs
                }
                if (plan.crossfadeDurationMs > 0L && effectiveEndMs > 0L && curPosMs >= triggerAtMs) {
                    if (sDeck.isPrepared && !sDeck.isDecoderError) {
                        startCrossfadeLocked(plan.crossfadeDurationMs)
                    } else if (sDeck.isDecoderError && curPosMs >= effectiveEndMs - 250L) {
                        // Hard-cut fallback when secondary fails
                        promoteSecondaryDeckLocked()
                        continue
                    }
                }
            }

            val readA = pDeck.readStereoFloat(bufA, blockFrames)
            val isFading = inCrossfade

            if (readA == 0 && pDeck.isDecoderError && !isFading) {
                isPlayingFlag = false
                _isPlaying.value = false
                _events.tryEmit(EngineEvent.PlaybackError(pDeck.errorMessage ?: "Audio decode failed", current))
                publishLiveState()
                continue
            }

            if (readA == 0 && pDeck.isPlaybackFinished && !isFading) {
                // Track ended -> gapless promote ONLY if Automix is enabled, otherwise clean track-by-track completion
                if (autoDjSettings.automixEnabled && nextPreloadedTrack != null && sDeck.isPrepared && !sDeck.isDecoderError) {
                    promoteSecondaryDeckLocked()
                } else {
                    isPlayingFlag = false
                    _isPlaying.value = false
                    _events.tryEmit(EngineEvent.TrackEnded(current))
                    publishLiveState()
                }
                continue
            }

            if (readA < blockFrames) {
                bufA.fill(0f, readA * 2, blockFrames * 2)
            }

            if (isFading) {
                val readB = sDeck.readStereoFloat(bufB, blockFrames)
                if (readB < blockFrames) {
                    bufB.fill(0f, readB * 2, blockFrames * 2)
                }

                val totalFade = crossfadeTotalFrames.coerceAtLeast(1L)
                val progress = (crossfadeElapsedFrames.toFloat() / totalFade.toFloat()).coerceIn(0f, 1f)
                val gainA = CrossfadeCurve.equalPowerOut(progress)
                val gainB = CrossfadeCurve.equalPowerIn(progress)

                if (autoDjSettings.bassSwapEnabled) {
                    val bassOutDb = CrossfadeCurve.bassSwapOutGainDb(progress)
                    val bassInDb = CrossfadeCurve.bassSwapInGainDb(progress)
                    primaryBassFilter.configure(
                        ParametricFilterType.LOW_SHELF,
                        DecoderDeck.MIXER_SAMPLE_RATE,
                        160f,
                        0.75f,
                        bassOutDb,
                        rampSamples = 128
                    )
                    secondaryBassFilter.configure(
                        ParametricFilterType.LOW_SHELF,
                        DecoderDeck.MIXER_SAMPLE_RATE,
                        160f,
                        0.75f,
                        bassInDb,
                        rampSamples = 128
                    )
                    primaryBassFilter.processInterleavedStereo(bufA, blockFrames)
                    secondaryBassFilter.processInterleavedStereo(bufB, blockFrames)
                }

                for (i in 0 until blockFrames * 2) {
                    mixBuf[i] = bufA[i] * gainA + bufB[i] * gainB
                }

                crossfadeElapsedFrames += blockFrames
                if (crossfadeElapsedFrames >= totalFade || (readA == 0 && pDeck.isPlaybackFinished)) {
                    promoteSecondaryDeckLocked()
                }
            } else {
                bufA.copyInto(mixBuf, 0, 0, blockFrames * 2)
            }

            // Smooth 20ms cosine ramp-in immediately following any automatic silence jump
            val fadeInLeft = skipFadeInFramesRemaining
            if (fadeInLeft > 0) {
                val totalRamp = SKIP_FADE_IN_FRAMES
                val alreadyRamped = totalRamp - fadeInLeft
                val framesToRamp = min(blockFrames, fadeInLeft)
                for (f in 0 until framesToRamp) {
                    val frac = (alreadyRamped + f + 1).toFloat() / totalRamp.toFloat()
                    val gain = (0.5f * (1f - cos(PI.toFloat() * frac))).coerceIn(0f, 1f)
                    mixBuf[f * 2] *= gain
                    mixBuf[f * 2 + 1] *= gain
                }
                skipFadeInFramesRemaining = (fadeInLeft - framesToRamp).coerceAtLeast(0)
            }

            // Apply full RexDSP Float32 pipeline
            dspEngine.processStereoFloat(mixBuf, blockFrames)

            // Real-time beat / bass / spectrum analysis prior to master output trim
            var bassSq = 0f
            var midSq = 0f
            var highSq = 0f
            var totalSq = 0f
            var visPhase = 0f
            val nSamples = blockFrames * 2
            var sIdx = 0
            while (sIdx < nSamples) {
                val mono = (mixBuf[sIdx] + mixBuf[sIdx + 1]) * 0.5f
                visLpBass += 0.021f * (mono - visLpBass)
                visLpMid += 0.24f * (mono - visLpMid)
                val mid = visLpMid - visLpBass
                val high = mono - visLpMid
                bassSq += visLpBass * visLpBass
                midSq += mid * mid
                highSq += high * high
                totalSq += mono * mono
                if ((sIdx and 31) == 0) {
                    visPhase += abs(mono)
                }
                sIdx += 2
            }
            val invFrames = 1f / blockFrames.toFloat()
            val rawBass = sqrt((bassSq * invFrames) * 6.8f).coerceIn(0f, 1f)
            val rawMid = sqrt((midSq * invFrames) * 8.2f).coerceIn(0f, 1f)
            val rawHigh = sqrt((highSq * invFrames) * 11.2f).coerceIn(0f, 1f)
            val rawTotal = sqrt((totalSq * invFrames) * 4.8f).coerceIn(0f, 1f)
            envBass = if (rawBass > envBass) envBass + 0.60f * (rawBass - envBass) else envBass + 0.18f * (rawBass - envBass)
            envMid = if (rawMid > envMid) envMid + 0.52f * (rawMid - envMid) else envMid + 0.20f * (rawMid - envMid)
            envHigh = if (rawHigh > envHigh) envHigh + 0.50f * (rawHigh - envHigh) else envHigh + 0.22f * (rawHigh - envHigh)
            envOverall = if (rawTotal > envOverall) envOverall + 0.48f * (rawTotal - envOverall) else envOverall + 0.16f * (rawTotal - envOverall)

            val modPhase = (System.nanoTime() / 1_000_000_000.0 * PI * 3.0).toFloat() + visPhase
            for (b in 0 until 16) {
                val frac = b / 15f
                val target = when {
                    frac < 0.30f -> envBass * (0.95f - frac * 0.4f) + 0.12f * envMid * sin(modPhase + b * 0.7f).coerceAtLeast(0f)
                    frac < 0.70f -> envMid * (0.85f + 0.15f * sin(modPhase * 1.4f + b * 0.9f)) + 0.25f * envBass
                    else -> envHigh * (0.90f + 0.18f * sin(modPhase * 2.1f + b * 1.2f)) + 0.15f * envMid
                }.coerceIn(0f, 1f)
                visBands[b] += 0.42f * (target - visBands[b])
            }

            val masterVol = volume * focusDuckScale
            if (masterVol < 0.999f) {
                for (i in 0 until blockFrames * 2) {
                    mixBuf[i] *= masterVol
                }
            }

            val trackOut = audioTrack
            if (trackOut != null) {
                val sampleCount = blockFrames * 2
                val written = if (usingPcm16Fallback) {
                    if (pcm16Scratch.size < sampleCount) pcm16Scratch = ShortArray(sampleCount)
                    for (i in 0 until sampleCount) {
                        pcm16Scratch[i] = (mixBuf[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    }
                    trackOut.write(pcm16Scratch, 0, sampleCount, AudioTrack.WRITE_BLOCKING)
                } else {
                    trackOut.write(mixBuf, 0, sampleCount, AudioTrack.WRITE_BLOCKING)
                }
                if (written < 0) {
                    synchronized(engineLock) {
                        recreateAudioTrackLocked()
                    }
                    Thread.sleep(15)
                } else {
                    totalWrittenSinceFlushFrames += blockFrames
                }
            }

            val nowNs = System.nanoTime()
            if (nowNs - lastUiEmitNs >= 16_000_000L) {
                lastUiEmitNs = nowNs
                var outputLatencyMs = 0L
                if (trackOut != null && (nowNs - lastSeekOrFlushAtNs) > 250_000_000L) {
                    val hasTs = runCatching { trackOut.getTimestamp(audioTimestamp) }.getOrDefault(false)
                    if (hasTs && audioTimestamp.framePosition >= 0L) {
                        val queuedFrames = (totalWrittenSinceFlushFrames - audioTimestamp.framePosition)
                        if (queuedFrames in 0L..19_200L) {
                            outputLatencyMs = (queuedFrames * 1000L) / DecoderDeck.MIXER_SAMPLE_RATE
                        }
                    }
                }
                val heardPosMs = (pDeck.positionMs - outputLatencyMs).coerceAtLeast(0L)
                _positionMs.value = heardPosMs
                _durationMs.value = max(activeTrack?.durationMs ?: 0L, pDeck.durationMs)
                _visualizerFrame.value = VisualizerFrame(
                    bassEnergy = envBass,
                    midEnergy = envMid,
                    highEnergy = envHigh,
                    overallEnergy = envOverall,
                    bands = List(16) { idx -> visBands[idx] }
                )
                publishLiveState()
            }
        }
    }

    private fun startCrossfadeLocked(fadeMs: Long) {
        crossfadeTotalFrames = ((fadeMs * DecoderDeck.MIXER_SAMPLE_RATE) / 1000L).coerceAtLeast(1024L)
        crossfadeElapsedFrames = 0L
        inCrossfade = true
        publishLiveState()
    }

    private fun promoteSecondaryDeckLocked() {
        val oldTrack = activeTrack
        val newTrack = nextPreloadedTrack
        if (newTrack == null) {
            inCrossfade = false
            return
        }
        val oldPrimary = primaryDeck
        primaryDeck = secondaryDeck
        secondaryDeck = oldPrimary
        secondaryDeck.stopAndReset()

        primaryBassFilter.setFlat(320)
        secondaryBassFilter.setFlat(0)
        inCrossfade = false
        crossfadeElapsedFrames = 0L
        skippedGapIndices.clear()
        if (primaryDeck.positionMs > 0L) {
            skippedGapIndices.add(-1)
        }
        currentSilenceTrackId = newTrack.id
        currentSilenceMap = if (nextSilenceTrackId == newTrack.id) nextSilenceMap else null
        nextSilenceTrackId = -1L
        nextSilenceMap = null
        activeTrack = newTrack
        nextPreloadedTrack = null
        activeTransitionPlan = null
        _durationMs.value = max(newTrack.durationMs, primaryDeck.durationMs)
        _positionMs.value = primaryDeck.positionMs

        _events.tryEmit(EngineEvent.TrackPromoted(newTrack, oldTrack))
        publishLiveState()
    }

    companion object {
        private const val SKIP_FADE_IN_FRAMES = 960 // ~20ms @ 48kHz
    }

    private fun publishLiveState() {
        val pDeck = primaryDeck
        val sDeck = secondaryDeck
        val progress = if (inCrossfade && crossfadeTotalFrames > 0L) {
            (crossfadeElapsedFrames.toFloat() / crossfadeTotalFrames.toFloat()).coerceIn(0f, 1f)
        } else 0f

        val phase = when {
            inCrossfade -> TransitionPhase.CROSSFADING
            nextPreloadedTrack != null && sDeck.isPrepared -> TransitionPhase.PRELOADING
            else -> TransitionPhase.IDLE
        }

        val gainA = if (inCrossfade) CrossfadeCurve.equalPowerOut(progress) else 1f
        val gainB = if (inCrossfade) CrossfadeCurve.equalPowerIn(progress) else 0f

        val pTrack = activeTrack
        val sTrack = nextPreloadedTrack

        _autoDjState.value = AutoDjLiveState(
            phase = phase,
            activeDeck = pDeck.deckId,
            primaryDeck = DeckSnapshot(
                deckId = pDeck.deckId,
                track = pTrack,
                positionMs = pDeck.positionMs,
                durationMs = max(pTrack?.durationMs ?: 0L, pDeck.durationMs),
                gain = gainA,
                bpm = pTrack?.bpm,
                energy = pTrack?.energy,
                musicalKey = pTrack?.musicalKey,
                isPlaying = isPlayingFlag
            ),
            secondaryDeck = DeckSnapshot(
                deckId = sDeck.deckId,
                track = sTrack,
                positionMs = sDeck.positionMs,
                durationMs = max(sTrack?.durationMs ?: 0L, sDeck.durationMs),
                gain = gainB,
                bpm = sTrack?.bpm,
                energy = sTrack?.energy,
                musicalKey = sTrack?.musicalKey,
                isPlaying = inCrossfade && isPlayingFlag
            ),
            transitionProgress = progress,
            compatibilityScore = activeTransitionPlan?.score,
            nextRecommendedTrack = sTrack,
            reason = activeTransitionPlan?.reason ?: if (autoDjSettings.autoDjEnabled) "Auto DJ Ready" else "Manual Queue"
        )
    }
}
