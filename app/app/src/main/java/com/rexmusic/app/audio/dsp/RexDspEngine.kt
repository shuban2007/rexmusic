package com.rexmusic.app.audio.dsp

import android.content.Context
import com.rexmusic.app.domain.model.DspEngineStatus
import com.rexmusic.app.domain.model.DspSettings
import com.rexmusic.app.domain.model.GRAPHIC_EQ_FREQUENCIES_HZ
import com.rexmusic.app.domain.model.ParametricFilterType
import com.rexmusic.app.domain.model.VisualizerFrame
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * RexMusic App-Local 32-bit Float Stereo DSP Pipeline.
 *
 * Implements: Preamp, 10-band Graphic EQ, Parametric EQ, Bass Boost + harmonic warmth,
 * Treble Shelf, LUFS Loudness Normalizer, Dynamic Range Compressor, Bass-Safe Stereo Widener,
 * BS2B Headphone Crossfeed, Schroeder Stereo Reverb, Partitioned FFT Convolver, and Brickwall Limiter.
 * All parameter/EQ transitions smoothly interpolate over ~40ms to prevent clicks.
 */
@Singleton
class RexDspEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val _settings = MutableStateFlow(DspSettings())
    val settings: StateFlow<DspSettings> = _settings.asStateFlow()

    private val _status = MutableStateFlow(DspEngineStatus())
    val status: StateFlow<DspEngineStatus> = _status.asStateFlow()

    private val _visualizerFrame = MutableStateFlow(VisualizerFrame())
    val visualizerFrame: StateFlow<VisualizerFrame> = _visualizerFrame.asStateFlow()

    private val visLock = Any()
    private val visBands = FloatArray(32)
    private var visLpSub = 0f
    private var visLpBass = 0f
    private var visLpMid = 0f
    private var visPhaseClockSec = 0f
    private var envBass = 0f
    private var envMid = 0f
    private var envHigh = 0f
    private var envOverall = 0f
    private var lastVisEmitNs = 0L

    @Volatile
    private var currentSampleRateHz = 48000

    private val graphicFilters = Array(10) { BiquadFilter() }
    private val maxParametricBands = 8
    private val parametricFilters = Array(maxParametricBands) { BiquadFilter() }
    private val bassShelfFilter = BiquadFilter()
    private val trebleShelfFilter = BiquadFilter()
    private val crossfeed = Bs2bCrossfeed()
    private val reverb = StereoReverb()
    private val convolver = ConvolverProcessor()

    // Smoothed linear preamp & width
    private var currentPreampGain = 1.0f
    private var targetPreampGain = 1.0f
    private var currentStereoWidth = 1.0f
    private var targetStereoWidth = 1.0f

    // Bass mono crossover state for Stereo Widener (~180Hz)
    private var sideBassLp = 0f

    // Loudness RMS follower (initialized near typical -14 LUFS power so first frame never surges)
    private var loudnessRmsSq = 0.04f
    private var loudnessGain = 1.0f

    // Compressor envelope state
    private var compEnv = 0f

    // Brickwall limiter state
    private var limiterEnv = 0f
    @Volatile
    private var peakLimiterGrDb = 0f

    private val lock = Any()

    fun configureSampleRate(sampleRateHz: Int) {
        val sr = sampleRateHz.coerceIn(8000, 192000)
        if (sr == currentSampleRateHz) return
        synchronized(lock) {
            currentSampleRateHz = sr
            crossfeed.configure(sr)
            reverb.configure(sr)
            reconfigureFiltersLocked(_settings.value, rampMs = 0)
        }
        _status.update { it.copy(sampleRateHz = sr) }
    }

    fun updateSettings(newSettings: DspSettings, smoothTransitionMs: Int = 40) {
        _settings.value = newSettings
        synchronized(lock) {
            reconfigureFiltersLocked(newSettings, rampMs = smoothTransitionMs)
        }
    }

    fun updateRoutedStatus(
        sessionId: Int,
        dynamicsProcessingAttached: Boolean,
        profileName: String,
        deviceName: String
    ) {
        _status.update {
            it.copy(
                activeAudioSessionId = sessionId,
                dynamicsProcessingAttached = dynamicsProcessingAttached,
                activeProfileName = profileName,
                routedDeviceName = deviceName
            )
        }
    }

    private fun reconfigureFiltersLocked(s: DspSettings, rampMs: Int) {
        val sr = currentSampleRateHz
        val rampSamples = ((sr * rampMs) / 1000).coerceAtLeast(0)

        if (s.bypassed) {
            targetPreampGain = 1.0f
            targetStereoWidth = 1.0f
            graphicFilters.forEach { it.setFlat(rampSamples) }
            parametricFilters.forEach { it.setFlat(rampSamples) }
            bassShelfFilter.setFlat(rampSamples)
            trebleShelfFilter.setFlat(rampSamples)
            return
        }

        targetPreampGain = dbToLinear(s.preampDb.coerceIn(-15f, 15f))
        targetStereoWidth = s.stereoWidth.coerceIn(0f, 2.0f)

        for (i in graphicFilters.indices) {
            val gainDb = s.graphicBandsDb.getOrElse(i) { 0f }.coerceIn(-15f, 15f)
            graphicFilters[i].configure(
                filterType = ParametricFilterType.PEAKING,
                sampleRateHz = sr,
                frequencyHz = GRAPHIC_EQ_FREQUENCIES_HZ[i],
                q = 1.41f,
                gainDb = gainDb,
                rampSamples = rampSamples
            )
        }

        for (i in 0 until maxParametricBands) {
            val band = s.parametricBands.getOrNull(i)
            if (band != null && band.enabled) {
                parametricFilters[i].configure(
                    filterType = band.filterType,
                    sampleRateHz = sr,
                    frequencyHz = band.frequencyHz,
                    q = band.q,
                    gainDb = band.gainDb,
                    rampSamples = rampSamples
                )
            } else {
                parametricFilters[i].setFlat(rampSamples)
            }
        }

        val bassDb = (s.bassBoostStrength.coerceIn(0f, 1f) * 9.0f)
        if (bassDb > 0.05f) {
            bassShelfFilter.configure(
                filterType = ParametricFilterType.LOW_SHELF,
                sampleRateHz = sr,
                frequencyHz = s.bassBoostFreqHz.coerceIn(40f, 180f),
                q = 0.75f,
                gainDb = bassDb,
                rampSamples = rampSamples
            )
        } else {
            bassShelfFilter.setFlat(rampSamples)
        }

        if (abs(s.trebleGainDb) > 0.05f) {
            trebleShelfFilter.configure(
                filterType = ParametricFilterType.HIGH_SHELF,
                sampleRateHz = sr,
                frequencyHz = 8000f,
                q = 0.72f,
                gainDb = s.trebleGainDb.coerceIn(-12f, 12f),
                rampSamples = rampSamples
            )
        } else {
            trebleShelfFilter.setFlat(rampSamples)
        }

        if (s.convolutionEnabled) {
            convolver.ensurePresetOrUriLoaded(
                context = context,
                irName = s.convolutionIrName,
                irUri = s.convolutionIrUri,
                sampleRateHz = sr
            )
        }
    }

    /**
     * Processes stereo Float32 interleaved samples in-place.
     * Safe for real-time audio thread execution.
     */
    fun processStereoFloat(buffer: FloatArray, frameCount: Int) {
        if (frameCount <= 0) return
        val s = _settings.value
        if (s.bypassed) return

        synchronized(lock) {
            val sr = currentSampleRateHz.toFloat()

            // 1A. Loudness Normalization runs BEFORE Preamp/EQ/Bass Boost so target LUFS leveling
            // normalizes input track energy without suppressing the user's manual EQ boosts.
            if (s.loudnessEnabled) {
                val effectiveTarget = if (s.loudnessTargetLufs in -24f..-6f) {
                    s.loudnessTargetLufs
                } else {
                    s.loudnessPreset.targetLufs
                }
                processLoudnessLocked(buffer, frameCount, effectiveTarget, sr)
            } else if (_status.value.loudnessGainDb != 0f) {
                loudnessGain = 1.0f
                _status.update { it.copy(loudnessGainDb = 0f) }
            }

            // 1B. Preamp with smooth 40ms interpolation
            val rampAlpha = (1.0f / (sr * 0.04f)).coerceIn(0.0005f, 0.05f)
            var idx = 0
            for (i in 0 until frameCount) {
                currentPreampGain += (targetPreampGain - currentPreampGain) * rampAlpha
                buffer[idx] *= currentPreampGain
                buffer[idx + 1] *= currentPreampGain
                idx += 2
            }

            // 2. Graphic 10-band EQ
            for (f in graphicFilters) {
                f.processInterleavedStereo(buffer, frameCount)
            }

            // 3. Parametric EQ
            for (f in parametricFilters) {
                f.processInterleavedStereo(buffer, frameCount)
            }

            // 4. Bass Boost shelf + subtle harmonic warmth
            bassShelfFilter.processInterleavedStereo(buffer, frameCount)
            if (s.bassBoostStrength > 0.15f) {
                val drive = s.bassBoostStrength * 0.18f
                idx = 0
                for (i in 0 until frameCount) {
                    val l = buffer[idx]
                    val r = buffer[idx + 1]
                    buffer[idx] = l + drive * (tanh(l * 1.6f) - l) * 0.35f
                    buffer[idx + 1] = r + drive * (tanh(r * 1.6f) - r) * 0.35f
                    idx += 2
                }
            }

            // 5. Treble shelf
            trebleShelfFilter.processInterleavedStereo(buffer, frameCount)

            // 6. Dynamic Range Compressor
            if (s.compressorEnabled) {
                processCompressorLocked(buffer, frameCount, s, sr)
            }

            // 8. Bass-safe Stereo Widener
            processStereoWidenerLocked(buffer, frameCount, sr, rampAlpha)

            // 9. BS2B Crossfeed
            if (s.crossfeedEnabled) {
                crossfeed.processInterleavedStereo(buffer, frameCount, s.crossfeedStrength)
            }

            // 10. Schroeder Stereo Reverb
            if (s.reverbEnabled) {
                reverb.processInterleavedStereo(
                    buffer,
                    frameCount,
                    s.reverbRoomSize,
                    s.reverbDamping,
                    s.reverbWetMix
                )
            }

            // 11. Partitioned FFT Impulse Response Convolution
            if (s.convolutionEnabled) {
                convolver.processInterleavedStereo(buffer, frameCount, s.convolutionWetMix)
            }

            // 12. Brickwall Limiter / Soft Safety Clipper
            if (s.limiterEnabled) {
                processLimiterLocked(buffer, frameCount, s.limiterCeilingDb, sr)
            } else {
                // Hard safety guard against NaN or extreme overflow
                for (i in 0 until frameCount * 2) {
                    val v = buffer[i]
                    buffer[i] = if (v.isNaN()) 0f else v.coerceIn(-1.5f, 1.5f)
                }
            }
        }
    }

    private fun processLoudnessLocked(
        buffer: FloatArray,
        frameCount: Int,
        targetLufs: Float,
        sr: Float
    ) {
        val targetRms = dbToLinear(targetLufs.coerceIn(-24f, -6f))
        val isLoudMode = targetLufs >= -11.8f
        val maxBoost = if (isLoudMode) 3.4f else 2.6f
        val rmsAlpha = (1f - exp(-2.0 * PI * 0.4 / sr)).toFloat()
        val gainAlpha = (1f - exp(-2.0 * PI * 1.2 / sr)).toFloat()

        var idx = 0
        for (i in 0 until frameCount) {
            val l = buffer[idx]
            val r = buffer[idx + 1]
            val power = (l * l + r * r) * 0.5f
            loudnessRmsSq += rmsAlpha * (power - loudnessRmsSq)
            val currentRms = kotlin.math.sqrt(loudnessRmsSq.coerceAtLeast(1e-7f))
            val desiredGain = (targetRms / currentRms).coerceIn(0.28f, maxBoost)
            loudnessGain += gainAlpha * (desiredGain - loudnessGain)

            var outL = l * loudnessGain
            var outR = r * loudnessGain
            if (isLoudMode) {
                // Transparent Spotify-Loud protective soft knee to avoid peak clipping when lifting quiet tracks
                val knee = 0.78f
                if (abs(outL) > knee) {
                    val sign = if (outL >= 0f) 1f else -1f
                    outL = sign * (knee + tanh((abs(outL) - knee) / 0.28f) * 0.19f)
                }
                if (abs(outR) > knee) {
                    val sign = if (outR >= 0f) 1f else -1f
                    outR = sign * (knee + tanh((abs(outR) - knee) / 0.28f) * 0.19f)
                }
            }

            buffer[idx] = outL
            buffer[idx + 1] = outR
            idx += 2
        }
        val gainDb = linearToDb(loudnessGain)
        _status.update { it.copy(loudnessGainDb = gainDb) }
    }

    private fun processCompressorLocked(
        buffer: FloatArray,
        frameCount: Int,
        s: DspSettings,
        sr: Float
    ) {
        val threshold = dbToLinear(s.compressorThresholdDb.coerceIn(-40f, -1f))
        val ratio = s.compressorRatio.coerceIn(1f, 16f)
        val attackCoeff = exp(-1.0 / (sr * (s.compressorAttackMs.coerceIn(1f, 120f) / 1000.0))).toFloat()
        val releaseCoeff = exp(-1.0 / (sr * (s.compressorReleaseMs.coerceIn(15f, 600f) / 1000.0))).toFloat()
        val makeup = dbToLinear(s.compressorMakeupDb.coerceIn(0f, 12f))

        var idx = 0
        for (i in 0 until frameCount) {
            val l = buffer[idx]
            val r = buffer[idx + 1]
            val peak = max(abs(l), abs(r))
            val coeff = if (peak > compEnv) attackCoeff else releaseCoeff
            compEnv = coeff * compEnv + (1f - coeff) * peak

            val gain = if (compEnv > threshold && compEnv > 1e-6f) {
                val envDb = linearToDb(compEnv)
                val threshDb = s.compressorThresholdDb
                val compressedDb = threshDb + (envDb - threshDb) / ratio
                dbToLinear(compressedDb - envDb)
            } else {
                1f
            }

            val totalGain = gain * makeup
            buffer[idx] = l * totalGain
            buffer[idx + 1] = r * totalGain
            idx += 2
        }
    }

    private fun processStereoWidenerLocked(
        buffer: FloatArray,
        frameCount: Int,
        sr: Float,
        rampAlpha: Float
    ) {
        if (abs(currentStereoWidth - 1f) < 0.005f && abs(targetStereoWidth - 1f) < 0.005f) return
        val lpAlpha = (1.0 - exp(-2.0 * PI * 180.0 / sr)).toFloat()

        var idx = 0
        for (i in 0 until frameCount) {
            currentStereoWidth += (targetStereoWidth - currentStereoWidth) * rampAlpha
            val l = buffer[idx]
            val r = buffer[idx + 1]
            val mid = (l + r) * 0.5f
            val side = (l - r) * 0.5f

            // Keep sub-bass below 180Hz focused in the center so widening stays punchy
            sideBassLp += lpAlpha * (side - sideBassLp)
            val sideHigh = side - sideBassLp
            val widenedSide = sideBassLp + sideHigh * currentStereoWidth

            buffer[idx] = mid + widenedSide
            buffer[idx + 1] = mid - widenedSide
            idx += 2
        }
    }

    private fun processLimiterLocked(
        buffer: FloatArray,
        frameCount: Int,
        ceilingDb: Float,
        sr: Float
    ) {
        val ceiling = dbToLinear(ceilingDb.coerceIn(-6f, -0.05f))
        val releaseCoeff = exp(-1.0 / (sr * 0.065)).toFloat()
        var maxGr = 0f

        var idx = 0
        for (i in 0 until frameCount) {
            val l = buffer[idx]
            val r = buffer[idx + 1]
            val peak = max(abs(l), abs(r))
            limiterEnv = if (peak > limiterEnv) peak else releaseCoeff * limiterEnv + (1f - releaseCoeff) * peak

            val gain = if (limiterEnv > ceiling && limiterEnv > 1e-6f) {
                (ceiling / limiterEnv).also { g ->
                    val grDb = -linearToDb(g)
                    if (grDb > maxGr) maxGr = grDb
                }
            } else {
                1f
            }

            buffer[idx] = (l * gain).coerceIn(-ceiling, ceiling)
            buffer[idx + 1] = (r * gain).coerceIn(-ceiling, ceiling)
            idx += 2
        }

        peakLimiterGrDb = maxGr
        _status.update { it.copy(limiterGainReductionDb = maxGr) }
    }

    fun resetProcessorStates() {
        synchronized(lock) {
            graphicFilters.forEach { it.resetState() }
            parametricFilters.forEach { it.resetState() }
            bassShelfFilter.resetState()
            trebleShelfFilter.resetState()
            crossfeed.reset()
            reverb.reset()
            compEnv = 0f
            limiterEnv = 0f
            sideBassLp = 0f
            loudnessRmsSq = 0.04f
            loudnessGain = 1.0f
        }
        _status.update { it.copy(limiterGainReductionDb = 0f, loudnessGainDb = 0f) }
        resetVisualizer()
    }

    fun resetVisualizer() {
        synchronized(visLock) {
            visBands.fill(0f)
            visLpSub = 0f
            visLpBass = 0f
            visLpMid = 0f
            visPhaseClockSec = 0f
            envBass = 0f
            envMid = 0f
            envHigh = 0f
            envOverall = 0f
            lastVisEmitNs = 0L
        }
        _visualizerFrame.value = VisualizerFrame()
    }

    /**
     * Computes real-time bass/mid/high energy and 16-band visualizer envelope from any
     * stereo interleaved Float32 block (shared across DualDeckPcmEngine & Online ExoPlayer).
     */
    fun feedVisualizerSamples(buffer: FloatArray, frameCount: Int) {
        if (frameCount <= 0 || buffer.size < frameCount * 2) return
        val emitFrame: VisualizerFrame? = synchronized(visLock) {
            var subSq = 0f
            var bassSq = 0f
            var midSq = 0f
            var highSq = 0f
            var totalSq = 0f
            val nSamples = frameCount * 2
            var sIdx = 0
            while (sIdx < nSamples) {
                val mono = (buffer[sIdx] + buffer[sIdx + 1]) * 0.5f
                visLpSub += 0.0085f * (mono - visLpSub)
                visLpBass += 0.025f * (mono - visLpBass)
                visLpMid += 0.22f * (mono - visLpMid)
                val bassBand = visLpBass - visLpSub * 0.45f
                val mid = visLpMid - visLpBass
                val high = mono - visLpMid
                subSq += visLpSub * visLpSub
                bassSq += bassBand * bassBand
                midSq += mid * mid
                highSq += high * high
                totalSq += mono * mono
                sIdx += 2
            }
            val invFrames = 1f / frameCount.toFloat()
            val rawSub = sqrt((subSq * invFrames) * 7.8f).coerceIn(0f, 1f)
            val rawBass = sqrt((bassSq * invFrames) * 7.2f).coerceIn(0f, 1f)
            val rawMid = sqrt((midSq * invFrames) * 8.4f).coerceIn(0f, 1f)
            val rawHigh = sqrt((highSq * invFrames) * 11.4f).coerceIn(0f, 1f)
            val rawTotal = sqrt((totalSq * invFrames) * 5.0f).coerceIn(0f, 1f)

            envBass = if (rawBass > envBass) envBass + 0.50f * (rawBass - envBass) else envBass + 0.14f * (rawBass - envBass)
            envMid = if (rawMid > envMid) envMid + 0.46f * (rawMid - envMid) else envMid + 0.15f * (rawMid - envMid)
            envHigh = if (rawHigh > envHigh) envHigh + 0.44f * (rawHigh - envHigh) else envHigh + 0.16f * (rawHigh - envHigh)
            envOverall = if (rawTotal > envOverall) envOverall + 0.42f * (rawTotal - envOverall) else envOverall + 0.13f * (rawTotal - envOverall)

            val dtSec = frameCount.toFloat() / currentSampleRateHz.coerceAtLeast(16000).toFloat()
            visPhaseClockSec = (visPhaseClockSec + dtSec) % 60f
            val modPhase = visPhaseClockSec * (PI.toFloat() * 2.2f)
            val subNorm = rawSub.coerceIn(0f, 1f)

            for (b in 0 until 32) {
                val frac = b / 31f
                val target = when {
                    frac < 0.22f -> subNorm * 0.65f + envBass * (0.50f - frac * 0.35f) + 0.08f * sin(modPhase + b * 0.45f).coerceAtLeast(0f) * envMid
                    frac < 0.48f -> envBass * (0.72f - (frac - 0.22f) * 0.8f) + envMid * (0.42f + 0.14f * sin(modPhase * 1.15f + b * 0.52f))
                    frac < 0.76f -> envMid * (0.82f + 0.14f * sin(modPhase * 1.35f + b * 0.58f)) + envHigh * 0.22f
                    else -> envHigh * (0.88f + 0.14f * sin(modPhase * 1.75f + b * 0.68f)) + envMid * 0.18f
                }.coerceIn(0f, 1f)
                val alpha = if (target > visBands[b]) 0.46f else 0.12f
                visBands[b] += alpha * (target - visBands[b])
            }

            val nowNs = System.nanoTime()
            if (nowNs - lastVisEmitNs >= 15_500_000L) {
                lastVisEmitNs = nowNs
                VisualizerFrame(
                    bassEnergy = envBass,
                    midEnergy = envMid,
                    highEnergy = envHigh,
                    overallEnergy = envOverall,
                    bands = List(32) { idx -> visBands[idx] }
                )
            } else null
        }
        if (emitFrame != null) {
            _visualizerFrame.value = emitFrame
        }
    }

    companion object {
        fun dbToLinear(db: Float): Float = 10.0.pow((db / 20f).toDouble()).toFloat()
        fun linearToDb(linear: Float): Float =
            (20.0 * ln(linear.coerceAtLeast(1e-7f).toDouble()) / ln(10.0)).toFloat()
    }
}
