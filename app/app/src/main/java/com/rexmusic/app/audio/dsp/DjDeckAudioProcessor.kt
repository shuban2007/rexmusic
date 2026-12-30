package com.rexmusic.app.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.rexmusic.app.audio.autodj.TrackVibeClassifier
import com.rexmusic.app.domain.model.ParametricFilterType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Thread-safe real-time DJ deck control state shared between the transition orchestrator
 * and the audio-thread [DjDeckAudioProcessor].
 */
class DjDeckMixControl {
    @Volatile var lowGainDb: Float = 0f          // -36f = full bass kill, 0f = flat
    @Volatile var midGainDb: Float = 0f          // -18f..0f dip for vocal pockets
    @Volatile var highGainDb: Float = 0f
    @Volatile var highPassCutoffHz: Float = 20f  // <= 25f = bypassed; 45..2800Hz = club HPF sweep
    @Volatile var lowPassCutoffHz: Float = 20000f // >= 19000f = bypassed; 450..18000Hz = warm LPF reveal
    @Volatile var echoWetMix: Float = 0f         // 0f = dry, 0..0.9f = tempo-synced dub echo out
    @Volatile var echoFeedback: Float = 0.62f
    @Volatile var echoBeatMs: Float = 375f       // 3/4 beat at ~120 BPM by default
    @Volatile var deckGain: Float = 1f           // Smooth audio-thread ramp target

    // Live analysis telemetry read by Auto DJ UI/orchestrator (no locks needed)
    @Volatile var estimatedBpm: Float = 0f
    @Volatile var liveEnergy: Float = 0f
    @Volatile var bassRatio: Float = 0.33f
    @Volatile var midRatio: Float = 0.34f
    @Volatile var highRatio: Float = 0.33f

    fun resetFlat() {
        lowGainDb = 0f
        midGainDb = 0f
        highGainDb = 0f
        highPassCutoffHz = 20f
        lowPassCutoffHz = 20000f
        echoWetMix = 0f
        deckGain = 1f
    }

    fun resetAnalysis() {
        estimatedBpm = 0f
        liveEnergy = 0f
        bassRatio = 0.33f
        midRatio = 0.34f
        highRatio = 0.33f
    }

    fun snapshotProfile(): TrackVibeClassifier.LiveSpectralProfile =
        TrackVibeClassifier.LiveSpectralProfile(
            bpm = estimatedBpm.takeIf { it in 65f..185f },
            energy = liveEnergy.takeIf { it > 0.01f },
            bassRatio = bassRatio,
            midRatio = midRatio,
            highRatio = highRatio
        )
}

/**
 * Per-deck stereo Float32 DJ DSP processor delivering authentic club transition mechanics
 * directly on decoded ExoPlayer streams (Spotify, YouTube Music & online feeds) with zero
 * audio-thread heap allocations:
 * - 3-band Linkwitz/RBJ isolator EQ (Low <180Hz kill for beat-locked Bass Swap, Mid pocket, High shelf)
 * - Sweeping resonant High-Pass / Low-Pass DJ filters (0-click coefficient ramping)
 * - Tempo-synced stereo dub Echo-Out tail with damped feedback loop
 * - Lightweight real-time BPM (bass onset interval tracking), energy & spectral-band analyzer
 */
class DjDeckDspProcessor(
    val control: DjDeckMixControl = DjDeckMixControl()
) {
    private var sampleRateHz = 48000
    private val lowShelf = BiquadFilter()
    private val midPeak = BiquadFilter()
    private val highShelf = BiquadFilter()
    private val hpf = BiquadFilter()
    private val lpf = BiquadFilter()

    private var lastLowDb = 0f
    private var lastMidDb = 0f
    private var lastHighDb = 0f
    private var lastHpfHz = 20f
    private var lastLpfHz = 20000f
    private var smoothedGain = 1f

    // Stereo echo ring buffer (up to 1.2s at 48kHz)
    private var echoBufL = FloatArray(57600)
    private var echoBufR = FloatArray(57600)
    private var echoWriteIdx = 0
    private var echoDampL = 0f
    private var echoDampR = 0f

    // Real-time stream analyzer (1-pole bass/mid crossover + onset tracker)
    private var lpBass = 0f
    private var lpMid = 0f
    private var fastBassEnv = 0f
    private var slowBassEnv = 0f
    private var rmsSmoothed = 0f
    private var sampleCounter = 0L
    private var lastBeatSample = -48000L
    private val recentBeatIntervalsMs = FloatArray(10)
    private var beatWriteIdx = 0
    private var beatCount = 0

    // Optional vocal-stem overlay ring buffer (populated by OnDeviceStemSeparator when AI pack is installed)
    @Volatile private var vocalStemPcm: FloatArray? = null
    @Volatile private var vocalStemReadFrame = 0
    @Volatile private var vocalStemFrames = 0
    @Volatile private var vocalStemGain = 0f

    fun loadVocalStemOverlay(interleavedStereoPcm: FloatArray, frameCount: Int) {
        vocalStemPcm = interleavedStereoPcm
        vocalStemFrames = frameCount
        vocalStemReadFrame = 0
        vocalStemGain = 0f
    }

    fun setVocalStemOverlayGain(gain: Float) {
        vocalStemGain = gain.coerceIn(0f, 1.1f)
    }

    fun clearVocalStemOverlay() {
        vocalStemPcm = null
        vocalStemFrames = 0
        vocalStemReadFrame = 0
        vocalStemGain = 0f
    }

    fun configureSampleRate(sr: Int) {
        val safe = sr.coerceIn(8000, 96000)
        if (safe == sampleRateHz) return
        sampleRateHz = safe
        val maxDelay = (safe * 1.25f).toInt().coerceAtLeast(16000)
        if (echoBufL.size < maxDelay) {
            echoBufL = FloatArray(maxDelay)
            echoBufR = FloatArray(maxDelay)
        }
        echoWriteIdx = 0
        echoDampL = 0f
        echoDampR = 0f
        lowShelf.setFlat(0)
        midPeak.setFlat(0)
        highShelf.setFlat(0)
        hpf.setFlat(0)
        lpf.setFlat(0)
        lowShelf.resetState()
        midPeak.resetState()
        highShelf.resetState()
        hpf.resetState()
        lpf.resetState()
        lastLowDb = 0f
        lastMidDb = 0f
        lastHighDb = 0f
        lastHpfHz = 20f
        lastLpfHz = 20000f
    }

    fun resetBuffers() {
        echoBufL.fill(0f)
        echoBufR.fill(0f)
        echoWriteIdx = 0
        echoDampL = 0f
        echoDampR = 0f
        smoothedGain = control.deckGain
        lowShelf.resetState()
        midPeak.resetState()
        highShelf.resetState()
        hpf.resetState()
        lpf.resetState()
        sampleCounter = 0L
        lastBeatSample = -sampleRateHz.toLong()
        beatCount = 0
        beatWriteIdx = 0
        clearVocalStemOverlay()
        control.resetAnalysis()
    }

    fun snapGainTo(gain: Float) {
        val g = gain.coerceIn(0f, 1f)
        control.deckGain = g
        smoothedGain = g
    }

    fun processStereoFloat(buf: FloatArray, frameCount: Int) {
        if (frameCount <= 0) return

        // Update filters cleanly only when target moved noticeably (smooth ~25ms ramp)
        val ramp = (sampleRateHz * 0.025f).toInt()
        val tLow = control.lowGainDb
        val tMid = control.midGainDb
        val tHigh = control.highGainDb
        val tHpf = control.highPassCutoffHz
        val tLpf = control.lowPassCutoffHz

        if (abs(tLow - lastLowDb) > 0.25f) {
            if (abs(tLow) < 0.1f) lowShelf.setFlat(ramp)
            else lowShelf.configure(ParametricFilterType.LOW_SHELF, sampleRateHz, 175f, 0.72f, tLow, ramp)
            lastLowDb = tLow
        }
        if (abs(tMid - lastMidDb) > 0.25f) {
            if (abs(tMid) < 0.1f) midPeak.setFlat(ramp)
            else midPeak.configure(ParametricFilterType.PEAKING, sampleRateHz, 1100f, 0.85f, tMid, ramp)
            lastMidDb = tMid
        }
        if (abs(tHigh - lastHighDb) > 0.25f) {
            if (abs(tHigh) < 0.1f) highShelf.setFlat(ramp)
            else highShelf.configure(ParametricFilterType.HIGH_SHELF, sampleRateHz, 3800f, 0.72f, tHigh, ramp)
            lastHighDb = tHigh
        }
        if (abs(tHpf - lastHpfHz) > 4f) {
            if (tHpf <= 28f) hpf.setFlat(ramp)
            else hpf.configure(ParametricFilterType.HIGH_PASS, sampleRateHz, tHpf.coerceIn(30f, 4500f), 1.35f, 0f, ramp)
            lastHpfHz = tHpf
        }
        if (abs(tLpf - lastLpfHz) > 25f) {
            if (tLpf >= 18500f) lpf.setFlat(ramp)
            else lpf.configure(ParametricFilterType.LOW_PASS, sampleRateHz, tLpf.coerceIn(260f, 18500f), 1.25f, 0f, ramp)
            lastLpfHz = tLpf
        }

        // 1. Live spectral & onset BPM analysis on pre-EQ audio
        analyzeBlock(buf, frameCount)

        // 2. Apply 3-band DJ isolator EQ & resonant HPF/LPF sweeps
        lowShelf.processInterleavedStereo(buf, frameCount)
        midPeak.processInterleavedStereo(buf, frameCount)
        highShelf.processInterleavedStereo(buf, frameCount)
        hpf.processInterleavedStereo(buf, frameCount)
        lpf.processInterleavedStereo(buf, frameCount)

        // 3. Stereo tempo-synced dub Echo-Out + per-deck smooth gain + optional AI vocal stem overlay
        val wet = control.echoWetMix.coerceIn(0f, 0.92f)
        val fb = control.echoFeedback.coerceIn(0f, 0.78f)
        val delaySamples = ((control.echoBeatMs / 1000f) * sampleRateHz).roundToInt()
            .coerceIn(sampleRateHz / 10, echoBufL.size - 1)
        val targetGain = control.deckGain.coerceIn(0f, 1f)
        val gainStep = (targetGain - smoothedGain) / frameCount.toFloat()
        val bufLen = echoBufL.size
        val stem = vocalStemPcm
        val stemLen = vocalStemFrames
        val stemG = vocalStemGain

        var i = 0
        var sIdx = 0
        while (i < frameCount) {
            var l = buf[sIdx]
            var r = buf[sIdx + 1]

            // Record into delay line continuously while echo is enabled OR near-threshold so tails have audio
            val readIdx = (echoWriteIdx - delaySamples + bufLen) % bufLen
            val dL = echoBufL[readIdx]
            val dR = echoBufR[readIdx]
            echoDampL = echoDampL * 0.42f + dL * 0.58f
            echoDampR = echoDampR * 0.42f + dR * 0.58f

            if (wet > 0.005f) {
                echoBufL[echoWriteIdx] = (l + echoDampR * fb).coerceIn(-1.5f, 1.5f)
                echoBufR[echoWriteIdx] = (r + echoDampL * fb).coerceIn(-1.5f, 1.5f)
                val dry = 1f - wet * 0.45f
                l = l * dry + echoDampL * wet
                r = r * dry + echoDampR * wet
            } else {
                echoBufL[echoWriteIdx] = l * 0.6f
                echoBufR[echoWriteIdx] = r * 0.6f
            }
            echoWriteIdx = (echoWriteIdx + 1) % bufLen

            smoothedGain += gainStep
            l *= smoothedGain
            r *= smoothedGain

            // Optional AI-separated vocal stem overlay (rides cleanly over incoming instrumental beat)
            if (stem != null && stemG > 0.005f && vocalStemReadFrame < stemLen) {
                val sf = vocalStemReadFrame * 2
                l += stem[sf] * stemG
                r += stem[sf + 1] * stemG
                vocalStemReadFrame++
            }

            buf[sIdx] = l.coerceIn(-1f, 1f)
            buf[sIdx + 1] = r.coerceIn(-1f, 1f)
            sIdx += 2
            i++
        }
    }

    private fun analyzeBlock(buf: FloatArray, frameCount: Int) {
        val sr = sampleRateHz.toFloat()
        val alphaBass = (1f - exp((-2.0 * PI * 180.0 / sr))).toFloat()
        val alphaMid = (1f - exp((-2.0 * PI * 2800.0 / sr))).toFloat()
        var bassSq = 0f
        var midSq = 0f
        var highSq = 0f
        var totalSq = 0f
        var sIdx = 0
        var i = 0
        while (i < frameCount) {
            val mono = 0.5f * (buf[sIdx] + buf[sIdx + 1])
            lpBass += alphaBass * (mono - lpBass)
            lpMid += alphaMid * (mono - lpMid)
            val midBand = lpMid - lpBass
            val highBand = mono - lpMid
            bassSq += lpBass * lpBass
            midSq += midBand * midBand
            highSq += highBand * highBand
            totalSq += mono * mono
            sIdx += 2
            i++
        }
        val inv = 1f / frameCount.toFloat()
        val bassRms = sqrt(bassSq * inv)
        val midRms = sqrt(midSq * inv)
        val highRms = sqrt(highSq * inv)
        val totalRms = sqrt(totalSq * inv)

        rmsSmoothed = rmsSmoothed * 0.90f + totalRms * 0.10f
        val energy = (rmsSmoothed * 3.1f).coerceIn(0f, 1f)
        control.liveEnergy = energy

        val sumBands = (bassRms + midRms + highRms).coerceAtLeast(1e-4f)
        control.bassRatio = control.bassRatio * 0.92f + (bassRms / sumBands) * 0.08f
        control.midRatio = control.midRatio * 0.92f + (midRms / sumBands) * 0.08f
        control.highRatio = control.highRatio * 0.92f + (highRms / sumBands) * 0.08f

        // Fast vs slow bass onset peak detector for live BPM estimation
        fastBassEnv = fastBassEnv * 0.55f + bassRms * 0.45f
        slowBassEnv = slowBassEnv * 0.96f + bassRms * 0.04f
        val prevSample = sampleCounter
        sampleCounter += frameCount
        val minBeatSamples = (sampleRateHz * 0.31f).toLong() // <= 193 BPM
        val maxBeatSamples = (sampleRateHz * 0.92f).toLong() // >= 65 BPM
        if (fastBassEnv > slowBassEnv * 1.38f &&
            fastBassEnv > 0.08f &&
            (prevSample - lastBeatSample) > minBeatSamples
        ) {
            val deltaSamples = prevSample - lastBeatSample
            lastBeatSample = prevSample
            if (deltaSamples in minBeatSamples..maxBeatSamples) {
                val intervalMs = (deltaSamples * 1000f) / sr
                recentBeatIntervalsMs[beatWriteIdx] = intervalMs
                beatWriteIdx = (beatWriteIdx + 1) % recentBeatIntervalsMs.size
                if (beatCount < recentBeatIntervalsMs.size) beatCount++
                if (beatCount >= 4) {
                    val sorted = FloatArray(beatCount)
                    System.arraycopy(recentBeatIntervalsMs, 0, sorted, 0, beatCount)
                    sorted.sort()
                    val medianMs = sorted[beatCount / 2]
                    var bpm = 60_000f / medianMs
                    while (bpm < 78f) bpm *= 2f
                    while (bpm > 170f) bpm /= 2f
                    control.estimatedBpm = bpm
                }
            }
        }
    }
}

/**
 * Media3 AudioProcessor attaching a dedicated [DjDeckDspProcessor] ahead of [RexDspAudioProcessor]
 * on each online ExoPlayer deck (Deck A & Deck B) for real club EQ, filter sweeps, echo outs & live BPM.
 */
class DjDeckAudioProcessor(
    val djDsp: DjDeckDspProcessor,
    private val masterDspEngine: RexDspEngine? = null
) : BaseAudioProcessor() {
    private var floatScratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if ((inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2) ||
            (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
                inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        djDsp.configureSampleRate(inputAudioFormat.sampleRate)
        masterDspEngine?.configureSampleRate(inputAudioFormat.sampleRate)
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate,
            2,
            C.ENCODING_PCM_16BIT
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val inChannels = inputAudioFormat.channelCount.coerceIn(1, 2)
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val frameCount = remaining / (bytesPerSample * inChannels)
        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val stereoCount = frameCount * 2
        if (floatScratch.size < stereoCount) {
            floatScratch = FloatArray(stereoCount)
        }
        val ordered = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        if (inChannels == 2) {
            if (isFloat) {
                for (i in 0 until stereoCount) floatScratch[i] = ordered.float
            } else {
                for (i in 0 until stereoCount) floatScratch[i] = ordered.short / 32768f
            }
        } else {
            var o = 0
            if (isFloat) {
                for (i in 0 until frameCount) {
                    val s = ordered.float
                    floatScratch[o++] = s
                    floatScratch[o++] = s
                }
            } else {
                for (i in 0 until frameCount) {
                    val s = ordered.short / 32768f
                    floatScratch[o++] = s
                    floatScratch[o++] = s
                }
            }
        }
        if (ordered.hasRemaining()) ordered.position(ordered.limit())

        djDsp.processStereoFloat(floatScratch, frameCount)
        masterDspEngine?.let { dsp ->
            dsp.processStereoFloat(floatScratch, frameCount)
            dsp.feedVisualizerSamples(floatScratch, frameCount)
        }

        val outBuf = replaceOutputBuffer(frameCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until stereoCount) {
            outBuf.putShort((floatScratch[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        }
        outBuf.flip()
    }
}
