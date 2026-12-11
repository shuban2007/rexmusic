package com.rexmusic.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.dsp.BiquadFilter
import com.rexmusic.app.audio.dsp.DspPresets
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.domain.model.DspPresetType
import com.rexmusic.app.domain.model.LoudnessNormalizationPreset
import com.rexmusic.app.domain.model.ParametricFilterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class DspAndEqualizerMathTest {

    @Test
    fun biquadPeakingFilterBoostsTargetFrequency() {
        val sr = 48000
        val frames = 4096
        val buf1k = FloatArray(frames * 2)
        val buf100 = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s1k = (sin(2.0 * PI * 1000.0 * i / sr) * 0.25).toFloat()
            val s100 = (sin(2.0 * PI * 100.0 * i / sr) * 0.25).toFloat()
            buf1k[i * 2] = s1k
            buf1k[i * 2 + 1] = s1k
            buf100[i * 2] = s100
            buf100[i * 2 + 1] = s100
        }

        val initialRms1k = rms(buf1k)
        val initialRms100 = rms(buf100)

        val filter = BiquadFilter()
        filter.configure(ParametricFilterType.PEAKING, sr, 1000f, 1.4f, +9.0f, rampSamples = 0)
        filter.processInterleavedStereo(buf1k, frames)

        filter.resetState()
        filter.processInterleavedStereo(buf100, frames)

        val outRms1k = rms(buf1k)
        val outRms100 = rms(buf100)

        assertTrue("Expected 1kHz RMS ($outRms1k) to increase substantially over $initialRms1k", outRms1k > initialRms1k * 2.1f)
        assertTrue("Expected 100Hz RMS ($outRms100) to remain near $initialRms100", abs(outRms100 - initialRms100) < 0.03f)
    }

    @Test
    fun dspEngineBypassAndLimiterWorkCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = RexDspEngine(context)
        engine.configureSampleRate(48000)

        val frames = 1024
        val hotSignal = FloatArray(frames * 2) { 1.4f }
        engine.updateSettings(
            DspPresets.forPreset(DspPresetType.FLAT).copy(
                limiterEnabled = true,
                limiterCeilingDb = -0.5f
            ),
            smoothTransitionMs = 0
        )
        engine.processStereoFloat(hotSignal, frames)

        val maxSample = hotSignal.maxOf { abs(it) }
        assertTrue("Brickwall limiter must clamp sample ($maxSample) <= 0.95", maxSample <= 0.96f)

        // Bypass leaves signal untouched
        val bypassBuf = FloatArray(frames * 2) { 0.42f }
        engine.updateSettings(DspPresets.forPreset(DspPresetType.BASS_BOOST).copy(bypassed = true), smoothTransitionMs = 0)
        engine.processStereoFloat(bypassBuf, frames)
        assertEquals(0.42f, bypassBuf[100], 0.0001f)
    }

    @Test
    fun dspPresetsJsonRoundtripMatchesSettings() {
        val original = DspPresets.forPreset(DspPresetType.ELECTRONIC)
        val json = DspPresets.exportToJson(original)
        val restored = DspPresets.importFromJson(json).getOrThrow()
        assertEquals(original, restored)
    }

    @Test
    fun loudnessNormalizationPresetsApplyQuietNormalLoudLevelsCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = RexDspEngine(context)
        engine.configureSampleRate(48000)

        val frames = 16384
        fun measureForPreset(preset: LoudnessNormalizationPreset): Float {
            engine.resetProcessorStates()
            engine.updateSettings(
                DspPresets.forPreset(DspPresetType.FLAT).copy(
                    loudnessEnabled = true,
                    loudnessPreset = preset,
                    loudnessTargetLufs = preset.targetLufs,
                    limiterEnabled = true
                ),
                smoothTransitionMs = 0
            )
            val signal = FloatArray(frames * 2) { i ->
                (sin(2.0 * PI * 440.0 * (i / 2) / 48000.0) * 0.20).toFloat()
            }
            engine.processStereoFloat(signal, frames)
            val tailSlice = signal.copyOfRange(signal.size / 2, signal.size)
            assertTrue("Preset ${preset.label} must not exceed clip ceiling", tailSlice.maxOf { abs(it) } <= 1.0f)
            return rms(tailSlice)
        }

        val quietRms = measureForPreset(LoudnessNormalizationPreset.QUIET)
        val normalRms = measureForPreset(LoudnessNormalizationPreset.NORMAL)
        val loudRms = measureForPreset(LoudnessNormalizationPreset.LOUD)

        assertTrue("Expected Normal ($normalRms) > Quiet ($quietRms)", normalRms > quietRms * 1.15f)
        assertTrue("Expected Loud ($loudRms) > Normal ($normalRms)", loudRms > normalRms * 1.08f)
    }

    private fun rms(interleaved: FloatArray): Float {
        var sum = 0.0
        for (v in interleaved) sum += v * v
        return sqrt(sum / interleaved.size).toFloat()
    }
}
